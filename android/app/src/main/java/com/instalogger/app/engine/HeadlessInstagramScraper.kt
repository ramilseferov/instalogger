package com.instalogger.app.engine

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.instalogger.app.util.AppLogger
import com.instalogger.app.util.cleanDisplayText
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

sealed class HeadlessScrapeResult {
    data class Success(val posts: List<InstagramPostItem>) : HeadlessScrapeResult()
    object PrivateAccount : HeadlessScrapeResult()
    object LoginWall : HeadlessScrapeResult()
    object RateLimited : HeadlessScrapeResult()
    data class Failed(val reason: String) : HeadlessScrapeResult()
}

data class StoryScrapeResult(
    val items: List<InstagramHighlightItem>,
    val authoritative: Boolean = false
)

data class HighlightTrayScrapeResult(
    val highlights: List<InstagramHighlight>,
    val authoritative: Boolean = false
)

data class InstagramRepostItem(
    val shortcode: String,
    val mediaId: String? = null,
    val originalAuthorUsername: String = "",
    val originalAuthorFullName: String = "",
    val originalAuthorAvatarUrl: String? = null,
    val mediaType: String = "image",
    val caption: String? = null,
    val thumbnailUrl: String = "",
    val videoUrl: String? = null,
    val likeCount: Int = 0,
    val commentCount: Int = 0,
    val repostedAt: Long = System.currentTimeMillis()
)

data class RepostScrapeResult(
    val items: List<InstagramRepostItem>,
    val authoritative: Boolean = false,
    val isPrivate: Boolean = false,
    val requiresSession: Boolean = false,
    val hasMorePages: Boolean = false,
    val confirmedEmpty: Boolean = false
)

class HeadlessInstagramScraper(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val gson = Gson()
    private val postScrapeMutex = Mutex()
    private val cookieMutex = Mutex()
    private val repostSemaphore = Semaphore(1)
    private val storySemaphore = Semaphore(2)
    private val profileSemaphore = Semaphore(2)
    private val commentSemaphore = Semaphore(1)
    private val cachedProfileHighlights = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<InstagramHighlight>>>()

    private fun applyWebViewCookies(cm: CookieManager, cookieString: String?) {
        cm.setAcceptCookie(true)
        if (!cookieString.isNullOrBlank()) {
            for (pair in cookieString.split(";")) {
                val trimmed = pair.trim()
                if (trimmed.contains("=")) {
                    cm.setCookie("https://www.instagram.com", "$trimmed; Path=/; Domain=.instagram.com; Secure")
                }
            }
        } else {
            for (stale in listOf("sessionid", "ds_user_id", "rur")) {
                cm.setCookie(
                    "https://www.instagram.com",
                    "$stale=; Path=/; Domain=.instagram.com; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Secure"
                )
            }
        }
        cm.flush()
    }

    fun getCachedHighlights(username: String, maxAgeMs: Long = 10L * 60L * 1000L): List<InstagramHighlight>? {
        val clean = username.trim().trimStart('@').lowercase()
        val entry = cachedProfileHighlights[clean] ?: return null
        if (System.currentTimeMillis() - entry.first > maxAgeMs) return null
        return entry.second
    }

    fun clearCachedHighlights(username: String) {
        val clean = username.trim().trimStart('@').lowercase()
        cachedProfileHighlights.remove(clean)
    }

    suspend fun scrapePublicPosts(username: String, limit: Int = 24): HeadlessScrapeResult {
        val cleanUser = username.trim().trimStart('@').lowercase()
        if (cleanUser.isBlank()) return HeadlessScrapeResult.Failed("Empty username")

        return postScrapeMutex.withLock {
            cookieMutex.withLock {
                withTimeoutOrNull(TOTAL_TIMEOUT_MS) {
                    scrapeOnce(cleanUser, limit)
                } ?: HeadlessScrapeResult.Failed("Headless WebView timeout")
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private suspend fun scrapeOnce(username: String, limit: Int): HeadlessScrapeResult =
        suspendCancellableCoroutine { cont ->
            val finished = AtomicBoolean(false)
            val scheduledCallbacks = mutableListOf<Runnable>()
            var webViewRef: WebView? = null

            fun destroyWebViewOnMain() {
                scheduledCallbacks.forEach { mainHandler.removeCallbacks(it) }
                scheduledCallbacks.clear()
                val wv = webViewRef ?: return
                webViewRef = null
                try {
                    wv.stopLoading()
                    wv.removeJavascriptInterface(BRIDGE_NAME)
                    wv.webViewClient = WebViewClient()
                    wv.loadUrl("about:blank")
                    wv.clearHistory()
                    wv.removeAllViews()
                    wv.destroy()
                } catch (e: Exception) {
                    Log.w(TAG, "Error destroying headless WebView: ${e.message}")
                }
            }

            fun finish(result: HeadlessScrapeResult) {
                if (!finished.compareAndSet(false, true)) return
                mainHandler.post { destroyWebViewOnMain() }
                if (cont.isActive) {
                    cont.resume(result)
                }
            }

            cont.invokeOnCancellation {
                finished.set(true)
                mainHandler.post { destroyWebViewOnMain() }
            }

            mainHandler.post {
                if (finished.get()) return@post
                try {
                    val wv = WebView(appContext).apply {
                        visibility = View.INVISIBLE
                        layoutParams = ViewGroup.LayoutParams(VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
                        measure(
                            View.MeasureSpec.makeMeasureSpec(VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY)
                        )
                        layout(0, 0, VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
                    }
                    webViewRef = wv

                    val cm = CookieManager.getInstance()
                    applyWebViewCookies(cm, null)
                    cm.setAcceptThirdPartyCookies(wv, true)

                    wv.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        loadsImagesAutomatically = true
                        blockNetworkImage = false
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        cacheMode = WebSettings.LOAD_DEFAULT
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        userAgentString = MOBILE_CHROME_UA
                    }

                    val bridge = object {
                        @JavascriptInterface
                        fun onExtractionResult(jsonPayload: String) {
                            if (finished.get()) return
                            try {
                                val obj = gson.fromJson(jsonPayload, JsonObject::class.java) ?: return
                                val status = obj.get("status")?.asString ?: "error"
                                when (status) {
                                    "private" -> finish(HeadlessScrapeResult.PrivateAccount)
                                    "login_wall" -> finish(HeadlessScrapeResult.LoginWall)
                                    "ok" -> {
                                        val arr = obj.getAsJsonArray("items")
                                        val posts = mutableListOf<InstagramPostItem>()
                                        val now = System.currentTimeMillis()
                                        if (arr != null) {
                                            for (el in arr) {
                                                if (posts.size >= limit) break
                                                val item = el.asJsonObject ?: continue
                                                val sc = item.get("shortcode")?.asString?.trim().orEmpty()
                                                if (sc.isBlank()) continue
                                                val rawUrl = item.get("displayUrl")?.asString?.trim().orEmpty()
                                                val caption = item.get("caption")?.asString?.cleanDisplayText().orEmpty()
                                                val isVideo = item.get("isVideo")?.asBoolean ?: false
                                                val resolvedDisplayUrl = rawUrl.ifBlank {
                                                    "https://www.instagram.com/p/$sc/media/?size=l"
                                                }
                                                posts.add(
                                                    InstagramPostItem(
                                                        id = sc,
                                                        shortcode = sc,
                                                        mediaType = if (isVideo) "video" else "image",
                                                        displayUrl = resolvedDisplayUrl,
                                                        videoUrl = null,
                                                        caption = caption,
                                                        timestamp = now - (posts.size * 1000L),
                                                        likeCount = 0,
                                                        commentCount = 0
                                                    )
                                                )
                                            }
                                        }
                                        if (posts.isNotEmpty()) {
                                            finish(HeadlessScrapeResult.Success(posts))
                                        }
                                    }
                                    "error" -> {
                                        val errMsg = obj.get("error")?.asString ?: "JS error"
                                        Log.w(TAG, "JS extraction error for @$username: $errMsg")
                                    }
                                }
                            } catch (e: Exception) {
                                Log.w(TAG, "Failed parsing bridge payload: ${e.message}")
                            }
                        }
                    }

                    wv.addJavascriptInterface(bridge, BRIDGE_NAME)

                    var pollsScheduled = false
                    fun scheduleExtractionPolls() {
                        if (pollsScheduled || finished.get()) return
                        pollsScheduled = true
                        val delays = longArrayOf(900L, 2100L, 3800L, 6000L)
                        delays.forEach { delayMs ->
                            val r = Runnable {
                                if (!finished.get()) {
                                    webViewRef?.evaluateJavascript(buildExtractionJs(username), null)
                                }
                            }
                            scheduledCallbacks.add(r)
                            mainHandler.postDelayed(r, delayMs)
                        }
                        val finalTimeout = Runnable {
                            finish(HeadlessScrapeResult.Failed("No posts found in rendered DOM"))
                        }
                        scheduledCallbacks.add(finalTimeout)
                        mainHandler.postDelayed(finalTimeout, 8500L)
                    }

                    wv.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val scheme = request?.url?.scheme?.lowercase() ?: return false
                            return scheme != "http" && scheme != "https"
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: WebResourceResponse?
                        ) {
                            super.onReceivedHttpError(view, request, errorResponse)
                            if (request?.isForMainFrame == true && errorResponse?.statusCode == 429) {
                                finish(HeadlessScrapeResult.RateLimited)
                            }
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            super.onReceivedError(view, request, error)
                            if (request?.isForMainFrame == true) {
                                finish(HeadlessScrapeResult.Failed("WebView main frame error: ${error?.description}"))
                            }
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            if (finished.get()) return
                            if (url != null && url.contains("/accounts/login")) {
                                finish(HeadlessScrapeResult.LoginWall)
                                return
                            }
                            scheduleExtractionPolls()
                        }
                    }

                    wv.loadUrl("https://www.instagram.com/$username/")
                } catch (e: Exception) {
                    AppLogger.e(TAG, "Unable to initialize headless WebView for @$username", e)
                    finish(HeadlessScrapeResult.Failed(e.message ?: "WebView init failed"))
                }
            }
        }

    suspend fun scrapeStoriesOrHighlight(
        targetUrl: String,
        highlightId: String,
        cookieString: String?,
        expectedUsername: String? = null,
        expectedUserId: String? = null
    ): List<InstagramHighlightItem> = scrapeStoriesOrHighlightDetailed(
        targetUrl = targetUrl,
        highlightId = highlightId,
        cookieString = cookieString,
        expectedUsername = expectedUsername,
        expectedUserId = expectedUserId
    ).items

    suspend fun scrapeStoriesOrHighlightDetailed(
        targetUrl: String,
        highlightId: String,
        cookieString: String?,
        expectedUsername: String? = null,
        expectedUserId: String? = null
    ): StoryScrapeResult {
        AppLogger.i(TAG, "WebView story/highlight intercept start: $targetUrl (id=$highlightId)")
        return storySemaphore.withPermit {
            cookieMutex.withLock {
                withTimeoutOrNull(STORY_TIMEOUT_MS) {
                    scrapeStoriesOnce(targetUrl, highlightId, cookieString, expectedUsername, expectedUserId)
                } ?: run {
                    AppLogger.w(TAG, "WebView story/highlight intercept timed out for $highlightId")
                    StoryScrapeResult(emptyList(), authoritative = false)
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private suspend fun scrapeStoriesOnce(
        targetUrl: String,
        highlightId: String,
        cookieString: String?,
        expectedUsername: String?,
        expectedUserId: String?
    ): StoryScrapeResult = suspendCancellableCoroutine { cont ->
        val finished = AtomicBoolean(false)
        val scheduledCallbacks = mutableListOf<Runnable>()
        val collected = linkedMapOf<String, InstagramHighlightItem>()
        var webViewRef: WebView? = null
        val cleanExpectedUser = expectedUsername?.trim()?.trimStart('@')?.lowercase().orEmpty()
        val cleanExpectedUid = expectedUserId?.trim().orEmpty()
        val storyHookJs = buildStoryNetworkHookJs(cleanExpectedUser, cleanExpectedUid, highlightId)
        val storyExtractJs = buildStoryExtractJs(cleanExpectedUser, cleanExpectedUid, highlightId)

        fun destroyWebViewOnMain() {
            scheduledCallbacks.forEach { mainHandler.removeCallbacks(it) }
            scheduledCallbacks.clear()
            val wv = webViewRef ?: return
            webViewRef = null
            try {
                wv.stopLoading()
                wv.removeJavascriptInterface(STORY_BRIDGE_NAME)
                wv.webViewClient = WebViewClient()
                wv.loadUrl("about:blank")
                wv.clearHistory()
                wv.removeAllViews()
                wv.destroy()
            } catch (_: Exception) {
            }
        }

        fun finish(items: List<InstagramHighlightItem>, reason: String, authoritative: Boolean = items.isNotEmpty()) {
            if (!finished.compareAndSet(false, true)) return
            AppLogger.i(TAG, "WebView story/highlight finish ($highlightId): ${items.size} item(s) auth=$authoritative [$reason]")
            mainHandler.post { destroyWebViewOnMain() }
            if (cont.isActive) {
                cont.resume(StoryScrapeResult(items, authoritative))
            }
        }

        cont.invokeOnCancellation {
            finished.set(true)
            mainHandler.post { destroyWebViewOnMain() }
        }

        mainHandler.post {
            if (finished.get()) return@post
            try {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                val hasSessionCookie = !cookieString.isNullOrBlank()
                if (hasSessionCookie) {
                    for (pair in cookieString!!.split(";")) {
                        val trimmed = pair.trim()
                        if (trimmed.contains("=")) {
                            cm.setCookie("https://www.instagram.com", "$trimmed; Path=/; Domain=.instagram.com; Secure")
                        }
                    }
                    cm.flush()
                } else {
                    for (stale in listOf("sessionid", "ds_user_id", "rur")) {
                        cm.setCookie(
                            "https://www.instagram.com",
                            "$stale=; Path=/; Domain=.instagram.com; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT"
                        )
                    }
                    cm.flush()
                }

                val vpW = if (hasSessionCookie) VIEWPORT_WIDTH else DESKTOP_VIEWPORT_WIDTH
                val vpH = if (hasSessionCookie) VIEWPORT_HEIGHT else DESKTOP_VIEWPORT_HEIGHT
                val wv = WebView(appContext).apply {
                    visibility = View.INVISIBLE
                    layoutParams = ViewGroup.LayoutParams(vpW, vpH)
                    measure(
                        View.MeasureSpec.makeMeasureSpec(vpW, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(vpH, View.MeasureSpec.EXACTLY)
                    )
                    layout(0, 0, vpW, vpH)
                }
                webViewRef = wv
                cm.setAcceptThirdPartyCookies(wv, true)

                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    loadsImagesAutomatically = false // Intercepted via network_json -> skip off-screen image decode for 2x speed
                    blockNetworkImage = true
                    mediaPlaybackRequiresUserGesture = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    cacheMode = WebSettings.LOAD_DEFAULT
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    userAgentString = DESKTOP_CHROME_UA
                }

                val bridge = object {
                    @JavascriptInterface
                    fun onStoryPayload(jsonPayload: String) {
                        if (finished.get()) return
                        try {
                            val obj = gson.fromJson(jsonPayload, JsonObject::class.java) ?: return
                            val status = obj.get("status")?.asString.orEmpty()
                            if (status == "login_wall") {
                                finish(emptyList(), "login_wall", authoritative = false)
                                return
                            }
                            if (status == "no_story") {
                                // Never mark redirect/no_story as authoritative: IG redirects on throttles & SPA hydration!
                                finish(emptyList(), "redirected_no_story", authoritative = false)
                                return
                            }
                            if (status == "private") {
                                finish(emptyList(), "private_account", authoritative = false)
                                return
                            }
                            val arr = obj.getAsJsonArray("items") ?: return
                            val now = System.currentTimeMillis()
                            for (el in arr) {
                                val item = el.asJsonObject ?: continue
                                val url = item.get("url")?.asString?.trim().orEmpty()
                                if (url.isBlank() || !url.startsWith("http")) continue
                                val id = item.get("id")?.asString?.trim().orEmpty().ifBlank { "wv_${url.hashCode()}" }
                                val type = item.get("type")?.asString?.trim().orEmpty().ifBlank { "image" }
                                val takenAtSec = item.get("takenAt")?.asLong ?: (now / 1000L)
                                val takenAtMs = if (takenAtSec > 10_000_000_000L) takenAtSec else takenAtSec * 1000L
                                if (!collected.containsKey(id)) {
                                    collected[id] = InstagramHighlightItem(
                                        id = id,
                                        highlightId = highlightId,
                                        mediaType = type,
                                        mediaUrl = url,
                                        takenAt = takenAtMs
                                    )
                                }
                            }
                            val source = obj.get("source")?.asString ?: "unknown"
                            if (collected.isNotEmpty() && source == "network_json") {
                                // Structured network JSON gives the entire reel at once — finish cleanly
                                finish(collected.values.toList(), "network_json", authoritative = true)
                            }
                        } catch (e: Exception) {
                            AppLogger.w(TAG, "Story bridge parse error: ${e.message}")
                        }
                    }

                    @JavascriptInterface
                    fun onDebugLog(msg: String) {
                        AppLogger.d(TAG, "WV[$highlightId]: $msg")
                    }
                }

                wv.addJavascriptInterface(bridge, STORY_BRIDGE_NAME)

                var pollsScheduled = false
                fun schedulePolls() {
                    if (pollsScheduled || finished.get()) return
                    pollsScheduled = true
                    val delays = longArrayOf(1200L, 2600L, 4500L, 6800L)
                    delays.forEach { delayMs ->
                        val r = Runnable {
                            if (!finished.get()) {
                                webViewRef?.evaluateJavascript(storyExtractJs, null)
                            }
                        }
                        scheduledCallbacks.add(r)
                        mainHandler.postDelayed(r, delayMs)
                    }
                    val finalTimeout = Runnable {
                        // DOM fallback only sees the currently visible slide, never the full reel -> NEVER authoritative
                        finish(
                            collected.values.toList(),
                            if (collected.isNotEmpty()) "dom_fallback" else "timeout_empty",
                            authoritative = false
                        )
                    }
                    scheduledCallbacks.add(finalTimeout)
                    mainHandler.postDelayed(finalTimeout, 9500L)
                }

                wv.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val scheme = request?.url?.scheme?.lowercase() ?: return false
                        return scheme != "http" && scheme != "https"
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        view?.evaluateJavascript(storyHookJs, null)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (finished.get()) return
                        if (url != null && url.contains("/accounts/login")) {
                            finish(emptyList(), "redirected_to_login", authoritative = false)
                            return
                        }
                        // Instagram frequently redirects /stories/<user>/ on soft rate limits or SPA hydration -> NEVER authoritative
                        if (highlightId.startsWith("active_story:") && url != null && !url.lowercase().contains("/stories/")) {
                            finish(emptyList(), "redirected_no_story", authoritative = false)
                            return
                        }
                        view?.evaluateJavascript(storyHookJs, null)
                        schedulePolls()
                    }
                }

                wv.loadUrl(targetUrl)
            } catch (e: Exception) {
                AppLogger.e(TAG, "WebView story/highlight init failed", e)
                finish(emptyList(), "init_exception", authoritative = false)
            }
        }
    }

    suspend fun scrapeProfile(
        username: String,
        cookieString: String?
    ): InstagramProfileSnapshot? {
        val cleanUser = username.trim().trimStart('@').lowercase()
        if (cleanUser.isBlank()) return null
        AppLogger.i(TAG, "WebView profile intercept start: @$cleanUser")
        return profileSemaphore.withPermit {
            cookieMutex.withLock {
                withTimeoutOrNull(PROFILE_TIMEOUT_MS) {
                    scrapeProfileOnce(cleanUser, cookieString)
                } ?: run {
                    AppLogger.w(TAG, "WebView profile intercept timed out for @$cleanUser")
                    null
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private suspend fun scrapeProfileOnce(
        username: String,
        cookieString: String?
    ): InstagramProfileSnapshot? = suspendCancellableCoroutine { cont ->
        val finished = AtomicBoolean(false)
        val scheduledCallbacks = mutableListOf<Runnable>()
        var webViewRef: WebView? = null
        var bestSnapshot: InstagramProfileSnapshot? = null

        fun destroyWebViewOnMain() {
            scheduledCallbacks.forEach { mainHandler.removeCallbacks(it) }
            scheduledCallbacks.clear()
            val wv = webViewRef ?: return
            webViewRef = null
            try {
                wv.stopLoading()
                wv.removeJavascriptInterface(PROFILE_BRIDGE_NAME)
                wv.webViewClient = WebViewClient()
                wv.loadUrl("about:blank")
                wv.clearHistory()
                wv.removeAllViews()
                wv.destroy()
            } catch (_: Exception) {
            }
        }

        fun finish(result: InstagramProfileSnapshot?, reason: String) {
            if (!finished.compareAndSet(false, true)) return
            AppLogger.i(TAG, "WebView profile finish (@$username): ok=${result != null} pk=${result?.instagramId ?: "-"} private=${result?.isPrivate} followers=${result?.followersCount ?: 0} posts=${result?.mediaCount ?: 0} [$reason]")
            mainHandler.post { destroyWebViewOnMain() }
            if (cont.isActive) {
                cont.resume(result)
            }
        }

        cont.invokeOnCancellation {
            finished.set(true)
            mainHandler.post { destroyWebViewOnMain() }
        }

        mainHandler.post {
            if (finished.get()) return@post
            try {
                val cm = CookieManager.getInstance()
                applyWebViewCookies(cm, cookieString)

                val wv = WebView(appContext).apply {
                    visibility = View.INVISIBLE
                    layoutParams = ViewGroup.LayoutParams(VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
                    measure(
                        View.MeasureSpec.makeMeasureSpec(VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY)
                    )
                    layout(0, 0, VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
                }
                webViewRef = wv
                cm.setAcceptThirdPartyCookies(wv, true)

                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    loadsImagesAutomatically = false
                    blockNetworkImage = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    cacheMode = WebSettings.LOAD_DEFAULT
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    userAgentString = MOBILE_CHROME_UA
                }

                val hookJs = buildProfileNetworkHookJs(username)
                val extractJs = buildProfileExtractJs(username)

                val bridge = object {
                    @JavascriptInterface
                    fun onProfilePayload(jsonPayload: String) {
                        if (finished.get()) return
                        try {
                            val obj = gson.fromJson(jsonPayload, JsonObject::class.java) ?: return
                            val status = obj.get("status")?.asString.orEmpty()
                            if (status == "login_wall") {
                                finish(null, "login_wall")
                                return
                            }
                            if (status != "ok") return
                            val returnedUser = obj.get("username")?.asString?.trim()?.lowercase().orEmpty()
                            if (returnedUser != username) return

                            val pk = obj.get("pk")?.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotBlank() }
                            val fullName = obj.get("fullName")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText().orEmpty()
                            val bio = obj.get("biography")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText().orEmpty()
                            val isPrivate = obj.get("isPrivate")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                            val followedByViewer = obj.get("followedByViewer")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                            val followers = obj.get("followers")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
                            val following = obj.get("following")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
                            val mediaCount = obj.get("mediaCount")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
                            val picUrl = obj.get("picUrl")?.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.startsWith("http") }
                            val latestReelSec = obj.get("latestStorySec")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
                            val latestStoryAt = if (latestReelSec > 10_000_000_000L) latestReelSec else if (latestReelSec > 0L) latestReelSec * 1000L else 0L

                            val snap = InstagramProfileSnapshot(
                                username = username,
                                instagramId = pk,
                                fullName = fullName,
                                biography = bio,
                                isPrivate = isPrivate,
                                followedByViewer = followedByViewer,
                                followersCount = followers,
                                followingCount = following,
                                mediaCount = mediaCount,
                                profilePicUrl = picUrl,
                                latestStoryAt = latestStoryAt
                            )
                            bestSnapshot = snap
                            val hasStats = followers > 0L || following > 0L || mediaCount > 0L || isPrivate
                            if (!pk.isNullOrBlank() && hasStats) {
                                finish(snap, obj.get("source")?.asString ?: "network_json")
                            }
                        } catch (e: Exception) {
                            AppLogger.w(TAG, "Profile bridge parse error: ${e.message}")
                        }
                    }

                    @JavascriptInterface
                    fun onHighlightsPayload(jsonPayload: String) {
                        try {
                            val obj = gson.fromJson(jsonPayload, JsonObject::class.java) ?: return
                            val arr = obj.getAsJsonArray("items") ?: return
                            val parsed = parseHighlightArrayFromBridge(arr)
                            if (parsed.isNotEmpty()) {
                                cachedProfileHighlights[username] = System.currentTimeMillis() to parsed
                            }
                        } catch (_: Exception) {
                        }
                    }
                }

                wv.addJavascriptInterface(bridge, PROFILE_BRIDGE_NAME)

                var pollsScheduled = false
                fun schedulePolls() {
                    if (pollsScheduled || finished.get()) return
                    pollsScheduled = true
                    val delays = longArrayOf(900L, 2200L, 4200L, 6500L)
                    delays.forEach { d ->
                        val r = Runnable {
                            if (!finished.get()) {
                                webViewRef?.evaluateJavascript(extractJs, null)
                            }
                        }
                        scheduledCallbacks.add(r)
                        mainHandler.postDelayed(r, d)
                    }
                    val finalTimeout = Runnable {
                        finish(bestSnapshot, if (bestSnapshot != null) "best_partial" else "timeout_empty")
                    }
                    scheduledCallbacks.add(finalTimeout)
                    mainHandler.postDelayed(finalTimeout, 9000L)
                }

                wv.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val scheme = request?.url?.scheme?.lowercase() ?: return false
                        return scheme != "http" && scheme != "https"
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        view?.evaluateJavascript(hookJs, null)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (finished.get()) return
                        if (url != null && url.contains("/accounts/login")) {
                            finish(null, "redirected_to_login")
                            return
                        }
                        view?.evaluateJavascript(hookJs, null)
                        schedulePolls()
                    }
                }

                wv.loadUrl("https://www.instagram.com/$username/")
            } catch (e: Exception) {
                AppLogger.e(TAG, "WebView profile init failed for @$username", e)
                finish(null, "init_exception")
            }
        }
    }

    private fun parseHighlightArrayFromBridge(arr: com.google.gson.JsonArray): List<InstagramHighlight> {
        val list = mutableListOf<InstagramHighlight>()
        val seen = hashSetOf<String>()
        for (el in arr) {
            val o = el.asJsonObject ?: continue
            val rawId = o.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            if (rawId.isBlank()) continue
            val normalizedId = if (rawId.startsWith("highlight:")) rawId else "highlight:$rawId"
            if (!seen.add(normalizedId)) continue
            val title = o.get("title")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText()?.ifBlank { "Highlight" } ?: "Highlight"
            val coverUrl = o.get("coverUrl")?.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.startsWith("http") }
            val count = o.get("mediaCount")?.takeIf { !it.isJsonNull }?.asInt ?: 0
            list.add(
                InstagramHighlight(
                    id = normalizedId,
                    title = title,
                    coverUrl = coverUrl,
                    mediaCount = count
                )
            )
        }
        return list
    }

    suspend fun scrapeHighlights(
        username: String,
        cookieString: String?
    ): HighlightTrayScrapeResult {
        val cleanUser = username.trim().trimStart('@').lowercase()
        if (cleanUser.isBlank()) return HighlightTrayScrapeResult(emptyList(), authoritative = false)
        AppLogger.i(TAG, "WebView highlights tray intercept start: @$cleanUser")
        return profileSemaphore.withPermit {
            cookieMutex.withLock {
                withTimeoutOrNull(HIGHLIGHT_TRAY_TIMEOUT_MS) {
                    scrapeHighlightsOnce(cleanUser, cookieString)
                } ?: run {
                    AppLogger.w(TAG, "WebView highlights tray timed out for @$cleanUser")
                    HighlightTrayScrapeResult(emptyList(), authoritative = false)
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private suspend fun scrapeHighlightsOnce(
        username: String,
        cookieString: String?
    ): HighlightTrayScrapeResult = suspendCancellableCoroutine { cont ->
        val finished = AtomicBoolean(false)
        val scheduledCallbacks = mutableListOf<Runnable>()
        val collected = linkedMapOf<String, InstagramHighlight>()
        var webViewRef: WebView? = null
        var sawTrayNetworkResponse = false

        fun destroyWebViewOnMain() {
            scheduledCallbacks.forEach { mainHandler.removeCallbacks(it) }
            scheduledCallbacks.clear()
            val wv = webViewRef ?: return
            webViewRef = null
            try {
                wv.stopLoading()
                wv.removeJavascriptInterface(HIGHLIGHTS_BRIDGE_NAME)
                wv.webViewClient = WebViewClient()
                wv.loadUrl("about:blank")
                wv.clearHistory()
                wv.removeAllViews()
                wv.destroy()
            } catch (_: Exception) {
            }
        }

        fun finish(items: List<InstagramHighlight>, authoritative: Boolean, reason: String) {
            if (!finished.compareAndSet(false, true)) return
            if (items.isNotEmpty()) {
                cachedProfileHighlights[username] = System.currentTimeMillis() to items
            }
            AppLogger.i(TAG, "WebView highlights finish (@$username): ${items.size} tray(s) auth=$authoritative [$reason]")
            mainHandler.post { destroyWebViewOnMain() }
            if (cont.isActive) {
                cont.resume(HighlightTrayScrapeResult(items, authoritative))
            }
        }

        cont.invokeOnCancellation {
            finished.set(true)
            mainHandler.post { destroyWebViewOnMain() }
        }

        mainHandler.post {
            if (finished.get()) return@post
            try {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                val hasSessionCookie = !cookieString.isNullOrBlank()
                if (hasSessionCookie) {
                    for (pair in cookieString!!.split(";")) {
                        val trimmed = pair.trim()
                        if (trimmed.contains("=")) {
                            cm.setCookie("https://www.instagram.com", "$trimmed; Path=/; Domain=.instagram.com; Secure")
                        }
                    }
                    cm.flush()
                } else {
                    for (stale in listOf("sessionid", "ds_user_id", "rur")) {
                        cm.setCookie(
                            "https://www.instagram.com",
                            "$stale=; Path=/; Domain=.instagram.com; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT"
                        )
                    }
                    cm.flush()
                }

                val wv = WebView(appContext).apply {
                    visibility = View.INVISIBLE
                    layoutParams = ViewGroup.LayoutParams(DESKTOP_VIEWPORT_WIDTH, DESKTOP_VIEWPORT_HEIGHT)
                    measure(
                        View.MeasureSpec.makeMeasureSpec(DESKTOP_VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(DESKTOP_VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY)
                    )
                    layout(0, 0, DESKTOP_VIEWPORT_WIDTH, DESKTOP_VIEWPORT_HEIGHT)
                }
                webViewRef = wv
                cm.setAcceptThirdPartyCookies(wv, true)

                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    loadsImagesAutomatically = false
                    blockNetworkImage = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    cacheMode = WebSettings.LOAD_DEFAULT
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    userAgentString = DESKTOP_CHROME_UA
                }

                val hookJs = buildHighlightsNetworkHookJs(username)
                val extractJs = buildHighlightsExtractJs(username)

                val bridge = object {
                    @JavascriptInterface
                    fun onHighlightsPayload(jsonPayload: String) {
                        if (finished.get()) return
                        try {
                            val obj = gson.fromJson(jsonPayload, JsonObject::class.java) ?: return
                            val status = obj.get("status")?.asString.orEmpty()
                            if (status == "login_wall") {
                                finish(emptyList(), authoritative = false, reason = "login_wall")
                                return
                            }
                            if (status == "private") {
                                finish(emptyList(), authoritative = false, reason = "private_account")
                                return
                            }
                            val source = obj.get("source")?.asString.orEmpty()
                            val arr = obj.getAsJsonArray("items")
                            if (arr != null) {
                                val parsed = parseHighlightArrayFromBridge(arr)
                                synchronized(collected) {
                                    for (hl in parsed) {
                                        val prev = collected[hl.id]
                                        if (prev == null) {
                                            collected[hl.id] = hl
                                        } else {
                                            collected[hl.id] = prev.copy(
                                                title = if (prev.title == "Highlight" && hl.title != "Highlight") hl.title else prev.title,
                                                coverUrl = prev.coverUrl ?: hl.coverUrl,
                                                mediaCount = maxOf(prev.mediaCount, hl.mediaCount)
                                            )
                                        }
                                    }
                                }
                            }
                            if (source == "network_json") {
                                sawTrayNetworkResponse = true
                                val snap = synchronized(collected) { collected.values.toList() }
                                if (snap.isNotEmpty()) {
                                    finish(snap, authoritative = true, reason = "network_json")
                                }
                            }
                        } catch (e: Exception) {
                            AppLogger.w(TAG, "Highlights bridge parse error: ${e.message}")
                        }
                    }
                }

                wv.addJavascriptInterface(bridge, HIGHLIGHTS_BRIDGE_NAME)

                var pollsScheduled = false
                fun schedulePolls() {
                    if (pollsScheduled || finished.get()) return
                    pollsScheduled = true
                    val delays = longArrayOf(1200L, 2600L, 4400L)
                    delays.forEach { d ->
                        val r = Runnable {
                            if (!finished.get()) {
                                webViewRef?.evaluateJavascript(extractJs, null)
                            }
                        }
                        scheduledCallbacks.add(r)
                        mainHandler.postDelayed(r, d)
                    }
                    val finalTimeout = Runnable {
                        val snap = synchronized(collected) { collected.values.toList() }
                        val auth = snap.isNotEmpty() || sawTrayNetworkResponse
                        finish(snap, authoritative = auth, reason = if (snap.isNotEmpty()) "dom_or_ssr" else if (sawTrayNetworkResponse) "confirmed_empty" else "timeout_empty")
                    }
                    scheduledCallbacks.add(finalTimeout)
                    mainHandler.postDelayed(finalTimeout, 6200L)
                }

                wv.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val scheme = request?.url?.scheme?.lowercase() ?: return false
                        return scheme != "http" && scheme != "https"
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        view?.evaluateJavascript(hookJs, null)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (finished.get()) return
                        if (url != null && url.contains("/accounts/login")) {
                            finish(emptyList(), authoritative = false, reason = "redirected_to_login")
                            return
                        }
                        view?.evaluateJavascript(hookJs, null)
                        schedulePolls()
                    }
                }

                wv.loadUrl("https://www.instagram.com/$username/")
            } catch (e: Exception) {
                AppLogger.e(TAG, "WebView highlights init failed for @$username", e)
                finish(emptyList(), authoritative = false, reason = "init_exception")
            }
        }
    }

    suspend fun scrapePaginatedPosts(
        username: String,
        maxPosts: Int,
        cookieString: String?,
        scrollIntervalMs: Long = 1000L,
        onBatch: (List<InstagramPostItem>) -> Unit = {}
    ): HeadlessScrapeResult {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val safeTarget = if (maxPosts <= 0) 2000 else maxPosts.coerceIn(12, 5000)
        AppLogger.i(TAG, "WebView infinite-scroll pagination start: @$cleanUser (targetMax=$safeTarget)")
        return postScrapeMutex.withLock {
            cookieMutex.withLock {
                withTimeoutOrNull(PAGINATED_TIMEOUT_MS) {
                    scrapePaginatedOnce(cleanUser, safeTarget, cookieString, scrollIntervalMs, onBatch)
                } ?: run {
                    AppLogger.w(TAG, "WebView paginated scroll reached timeout for @$cleanUser")
                    HeadlessScrapeResult.Failed("timeout")
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private suspend fun scrapePaginatedOnce(
        username: String,
        maxPosts: Int,
        cookieString: String?,
        scrollIntervalMs: Long,
        onBatch: (List<InstagramPostItem>) -> Unit
    ): HeadlessScrapeResult = suspendCancellableCoroutine { cont ->
        val finished = AtomicBoolean(false)
        val scheduledCallbacks = mutableListOf<Runnable>()
        val collected = linkedMapOf<String, InstagramPostItem>()
        var webViewRef: WebView? = null
        var staleScrolls = 0
        var lastCount = 0

        fun destroyWebViewOnMain() {
            scheduledCallbacks.forEach { mainHandler.removeCallbacks(it) }
            scheduledCallbacks.clear()
            val wv = webViewRef ?: return
            webViewRef = null
            try {
                wv.stopLoading()
                wv.removeJavascriptInterface(PAGINATED_BRIDGE_NAME)
                wv.webViewClient = WebViewClient()
                wv.loadUrl("about:blank")
                wv.clearHistory()
                wv.removeAllViews()
                wv.destroy()
            } catch (_: Exception) {
            }
        }

        fun finish(reason: String, explicitResult: HeadlessScrapeResult? = null) {
            if (!finished.compareAndSet(false, true)) return
            val items = synchronized(collected) { collected.values.toList() }
            val result = explicitResult ?: if (items.isNotEmpty()) {
                HeadlessScrapeResult.Success(items)
            } else {
                HeadlessScrapeResult.Failed(reason)
            }
            AppLogger.i(TAG, "WebView pagination finish (@$username): ${items.size} posts [$reason]")
            mainHandler.post { destroyWebViewOnMain() }
            if (cont.isActive) {
                cont.resume(result)
            }
        }

        cont.invokeOnCancellation {
            finished.set(true)
            mainHandler.post { destroyWebViewOnMain() }
        }

        mainHandler.post {
            if (finished.get()) return@post
            try {
                val cm = CookieManager.getInstance()
                applyWebViewCookies(cm, cookieString)

                val wv = WebView(appContext).apply {
                    visibility = View.INVISIBLE
                    layoutParams = ViewGroup.LayoutParams(VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
                    measure(
                        View.MeasureSpec.makeMeasureSpec(VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY)
                    )
                    layout(0, 0, VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
                }
                webViewRef = wv
                cm.setAcceptThirdPartyCookies(wv, true)

                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    loadsImagesAutomatically = false
                    blockNetworkImage = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    cacheMode = WebSettings.LOAD_DEFAULT
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    userAgentString = MOBILE_CHROME_UA
                }

                val bridge = object {
                    @JavascriptInterface
                    fun onDebugLog(msg: String) {
                        AppLogger.d(TAG, "WV-Posts[@$username]: $msg")
                    }

                    @JavascriptInterface
                    fun onPostBatch(jsonPayload: String) {
                        if (finished.get()) return
                        try {
                            val obj = gson.fromJson(jsonPayload, JsonObject::class.java) ?: return
                            val status = obj.get("status")?.asString.orEmpty()
                            when (status) {
                                "login_wall" -> {
                                    finish("login_wall", HeadlessScrapeResult.LoginWall)
                                    return
                                }
                                "private" -> {
                                    finish("private_account", HeadlessScrapeResult.PrivateAccount)
                                    return
                                }
                                "empty" -> {
                                    finish("no_posts_yet", HeadlessScrapeResult.Success(emptyList()))
                                    return
                                }
                            }
                            val arr = obj.getAsJsonArray("items") ?: return
                            val newlyAdded = mutableListOf<InstagramPostItem>()
                            val now = System.currentTimeMillis()
                            synchronized(collected) {
                                for (el in arr) {
                                    if (collected.size >= maxPosts) break
                                    val it = el.asJsonObject ?: continue
                                    val sc = it.get("shortcode")?.asString?.trim().orEmpty()
                                    if (sc.isBlank()) continue
                                    val displayUrl = it.get("displayUrl")?.asString?.trim().orEmpty()
                                        .ifBlank { "https://www.instagram.com/p/$sc/media/?size=l" }
                                    val videoUrl = it.get("videoUrl")?.asString?.trim()?.takeIf { u -> u.isNotBlank() }
                                    val mediaType = it.get("mediaType")?.asString?.trim().orEmpty().ifBlank { "image" }
                                    val caption = it.get("caption")?.asString?.cleanDisplayText().orEmpty()
                                    val likes = it.get("likes")?.asInt ?: 0
                                    val comments = it.get("comments")?.asInt ?: 0
                                    val takenAtSec = it.get("takenAt")?.asLong ?: 0L
                                    val ts = if (takenAtSec > 0L) takenAtSec * 1000L else (now - collected.size * 1000L)

                                    val existing = collected[sc]
                                    if (existing == null) {
                                        val item = InstagramPostItem(
                                            id = sc,
                                            shortcode = sc,
                                            mediaType = mediaType,
                                            displayUrl = displayUrl,
                                            videoUrl = videoUrl,
                                            caption = caption,
                                            timestamp = ts,
                                            likeCount = likes,
                                            commentCount = comments
                                        )
                                        collected[sc] = item
                                        newlyAdded.add(item)
                                    } else if (existing.likeCount == 0 && likes > 0) {
                                        val enriched = existing.copy(
                                            likeCount = likes,
                                            commentCount = comments,
                                            caption = caption.ifBlank { existing.caption },
                                            timestamp = if (takenAtSec > 0L) ts else existing.timestamp,
                                            videoUrl = videoUrl ?: existing.videoUrl
                                        )
                                        collected[sc] = enriched
                                        newlyAdded.add(enriched)
                                    }
                                }
                            }
                            if (newlyAdded.isNotEmpty()) {
                                staleScrolls = 0
                                onBatch(newlyAdded)
                                if (collected.size >= maxPosts) {
                                    finish("reached_max_$maxPosts")
                                }
                            }
                        } catch (e: Exception) {
                            AppLogger.w(TAG, "Paginated batch parse error: ${e.message}")
                        }
                    }
                }

                wv.addJavascriptInterface(bridge, PAGINATED_BRIDGE_NAME)

                var scrollingStarted = false
                fun startScrollLoop() {
                    if (scrollingStarted || finished.get()) return
                    scrollingStarted = true
                    val stepRunnable = object : Runnable {
                        override fun run() {
                            if (finished.get()) return
                            val curCount = synchronized(collected) { collected.size }
                            if (curCount >= maxPosts) {
                                finish("reached_max_$maxPosts")
                                return
                            }
                            if (curCount == lastCount) {
                                staleScrolls++
                            } else {
                                lastCount = curCount
                                staleScrolls = 0
                            }
                            if (staleScrolls >= 6) {
                                finish("end_of_feed")
                                return
                            }
                            webViewRef?.evaluateJavascript(buildPostsScrollExtractJs(username), null)
                            mainHandler.postDelayed(this, scrollIntervalMs.coerceIn(600L, 2500L))
                        }
                    }
                    scheduledCallbacks.add(stepRunnable)
                    mainHandler.postDelayed(stepRunnable, 1100L)
                }

                val postsHookJs = buildPostsNetworkHookJs(username)
                wv.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val scheme = request?.url?.scheme?.lowercase() ?: return false
                        return scheme != "http" && scheme != "https"
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?
                    ) {
                        super.onReceivedHttpError(view, request, errorResponse)
                        if (request?.isForMainFrame == true && errorResponse?.statusCode == 429) {
                            finish("http_429", HeadlessScrapeResult.RateLimited)
                        }
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        view?.evaluateJavascript(postsHookJs, null)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (finished.get()) return
                        if (url != null && url.contains("/accounts/login")) {
                            finish("redirected_to_login", HeadlessScrapeResult.LoginWall)
                            return
                        }
                        view?.evaluateJavascript(postsHookJs, null)
                        startScrollLoop()
                    }
                }

                wv.loadUrl("https://www.instagram.com/$username/")
            } catch (e: Exception) {
                AppLogger.e(TAG, "WebView pagination init failed for @$username", e)
                finish("init_exception")
            }
        }
    }

    suspend fun scrapePostComments(
        shortcode: String,
        cookieString: String?,
        maxComments: Int = 500,
        onBatch: ((List<InstagramCommentItem>) -> Unit)? = null
    ): List<InstagramCommentItem> {
        val cleanCode = shortcode.trim().substringBefore('/').substringBefore('?')
        if (cleanCode.isBlank()) return emptyList()
        val effectiveMax = if (maxComments <= 0) 20_000 else maxComments.coerceIn(1, 50_000)
        val dynamicTimeoutMs = when {
            effectiveMax >= 1_000 -> 180_000L
            effectiveMax >= 300 -> 110_000L
            else -> 55_000L
        }
        return commentSemaphore.withPermit {
            cookieMutex.withLock {
                withTimeoutOrNull(dynamicTimeoutMs) {
                    scrapePostCommentsOnce(cleanCode, cookieString, effectiveMax, dynamicTimeoutMs, onBatch)
                } ?: emptyList()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private suspend fun scrapePostCommentsOnce(
        shortcode: String,
        cookieString: String?,
        maxComments: Int,
        timeoutMs: Long,
        onBatch: ((List<InstagramCommentItem>) -> Unit)?
    ): List<InstagramCommentItem> = suspendCancellableCoroutine { cont ->
        val finished = AtomicBoolean(false)
        val scheduledCallbacks = mutableListOf<Runnable>()
        val collected = java.util.Collections.synchronizedMap(LinkedHashMap<String, InstagramCommentItem>())
        var webViewRef: WebView? = null
        var scrollStarted = false
        var lastCount = 0
        var staleSteps = 0

        fun destroyWebViewOnMain() {
            scheduledCallbacks.forEach { mainHandler.removeCallbacks(it) }
            scheduledCallbacks.clear()
            val wv = webViewRef ?: return
            webViewRef = null
            try {
                wv.stopLoading()
                wv.removeJavascriptInterface(COMMENTS_BRIDGE_NAME)
                wv.webViewClient = WebViewClient()
                wv.loadUrl("about:blank")
                wv.clearHistory()
                wv.removeAllViews()
                wv.destroy()
            } catch (e: Exception) {
                Log.w(TAG, "Error destroying comments WebView: ${e.message}")
            }
        }

        fun finish(reason: String) {
            if (!finished.compareAndSet(false, true)) return
            val result = synchronized(collected) { collected.values.toList() }
            AppLogger.i(TAG, "WebView comments finish ($shortcode): ${result.size} comments [$reason]")
            mainHandler.post { destroyWebViewOnMain() }
            if (cont.isActive) cont.resume(result)
        }

        cont.invokeOnCancellation {
            finished.set(true)
            mainHandler.post { destroyWebViewOnMain() }
        }

        mainHandler.post {
            if (finished.get()) return@post
            try {
                val isSessionless = cookieString.isNullOrBlank()
                val vpWidth = if (isSessionless) DESKTOP_VIEWPORT_WIDTH else VIEWPORT_WIDTH
                val vpHeight = if (isSessionless) DESKTOP_VIEWPORT_HEIGHT else VIEWPORT_HEIGHT
                val wv = WebView(appContext).apply {
                    visibility = View.INVISIBLE
                    layoutParams = ViewGroup.LayoutParams(vpWidth, vpHeight)
                    measure(
                        View.MeasureSpec.makeMeasureSpec(vpWidth, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(vpHeight, View.MeasureSpec.EXACTLY)
                    )
                    layout(0, 0, vpWidth, vpHeight)
                }
                webViewRef = wv

                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(wv, true)
                if (!isSessionless) {
                    cookieString!!.split(";").forEach { rawPair ->
                        val pair = rawPair.trim()
                        if (pair.contains("=")) {
                            cm.setCookie("https://www.instagram.com", "$pair; Domain=.instagram.com; Path=/; Secure")
                        }
                    }
                    cm.flush()
                } else {
                    // Expire any stale auth cookies so WebView never triggers an expired-session /accounts/login redirect
                    cm.setCookie("https://www.instagram.com", "sessionid=; Domain=.instagram.com; Path=/; Max-Age=0; Secure")
                    cm.setCookie("https://www.instagram.com", "ds_user_id=; Domain=.instagram.com; Path=/; Max-Age=0; Secure")
                    cm.setCookie("https://www.instagram.com", "rur=; Domain=.instagram.com; Path=/; Max-Age=0; Secure")
                    cm.flush()
                }

                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    loadsImagesAutomatically = false
                    blockNetworkImage = true
                    cacheMode = WebSettings.LOAD_DEFAULT
                    userAgentString = if (isSessionless) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                }

                val bridge = object {
                    @JavascriptInterface
                    fun onDiagnostic(message: String) {
                        if (finished.get()) return
                        AppLogger.d(TAG, "WebView[$shortcode] $message")
                    }

                    @JavascriptInterface
                    fun onCommentBatch(jsonPayload: String) {
                        if (finished.get()) return
                        try {
                            val root = gson.fromJson(jsonPayload, JsonObject::class.java) ?: return
                            val status = root.get("status")?.asString ?: ""
                            if (status == "login_wall") {
                                AppLogger.w(TAG, "WebView[$shortcode] hit login wall (sessionless=$isSessionless)")
                                finish("login_wall")
                                return
                            }
                            val arr = root.getAsJsonArray("items") ?: return
                            val newlyAdded = mutableListOf<InstagramCommentItem>()
                            synchronized(collected) {
                                for (el in arr) {
                                    if (collected.size >= maxComments) break
                                    val o = el.asJsonObject ?: continue
                                    val cid = o.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                    val text = o.get("text")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText().orEmpty()
                                    val author = o.get("authorUsername")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                    if (cid.isBlank() || (text.isBlank() && author.isBlank())) continue
                                    val parentId = o.get("parentCommentId")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                                    val authorId = o.get("authorId")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                                    val fullName = o.get("authorFullName")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText().orEmpty()
                                    val avatar = o.get("authorAvatarUrl")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                                    val verified = o.get("isVerified")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                                    val likes = o.get("likeCount")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                                    val replyCnt = o.get("replyCount")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                                    val createdSec = o.get("createdAt")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
                                    val createdMs = when {
                                        createdSec > 10_000_000_000L -> createdSec
                                        createdSec > 0L -> createdSec * 1000L
                                        else -> System.currentTimeMillis()
                                    }
                                    val hasMedia = o.get("hasGifOrMedia")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                                    val gifId = o.get("gifId")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                                    val mediaType = o.get("mediaAttachmentType")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                                    val mediaUrl = o.get("mediaAttachmentUrl")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                                    val mediaPreviewUrl = o.get("mediaPreviewUrl")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                                    val mediaWidth = o.get("mediaWidth")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                                    val mediaHeight = o.get("mediaHeight")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                                    val mediaTitle = o.get("mediaTitle")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                                    val mediaKey = InstagramEngine.computeCommentMediaDedupKey(gifId, mediaUrl)
                                    val item = InstagramCommentItem(
                                        id = cid,
                                        parentCommentId = parentId,
                                        authorUsername = author.ifBlank { "instagram_user" },
                                        authorId = authorId,
                                        authorFullName = fullName,
                                        authorAvatarUrl = avatar,
                                        isAuthorVerified = verified,
                                        text = text,
                                        likeCount = likes,
                                        replyCount = replyCnt,
                                        createdAt = createdMs,
                                        hasGifOrMedia = hasMedia || !mediaUrl.isNullOrBlank(),
                                        mediaAttachmentKey = mediaKey,
                                        mediaAttachmentType = mediaType ?: if (!mediaUrl.isNullOrBlank()) "gif" else null,
                                        mediaAttachmentUrl = mediaUrl,
                                        mediaPreviewUrl = mediaPreviewUrl ?: mediaUrl,
                                        mediaWidth = mediaWidth,
                                        mediaHeight = mediaHeight,
                                        mediaTitle = mediaTitle
                                    )
                                    val prev = collected[cid]
                                    if (prev == null) {
                                        collected[cid] = item
                                        newlyAdded.add(item)
                                    } else if (
                                        item.likeCount > prev.likeCount ||
                                        item.replyCount > prev.replyCount ||
                                        (prev.parentCommentId == null && item.parentCommentId != null) ||
                                        (prev.authorAvatarUrl.isNullOrBlank() && !item.authorAvatarUrl.isNullOrBlank()) ||
                                        (prev.authorFullName.isBlank() && item.authorFullName.isNotBlank()) ||
                                        (prev.authorId.isNullOrBlank() && !item.authorId.isNullOrBlank()) ||
                                        (prev.mediaAttachmentUrl.isNullOrBlank() && !item.mediaAttachmentUrl.isNullOrBlank()) ||
                                        (prev.mediaPreviewUrl.isNullOrBlank() && !item.mediaPreviewUrl.isNullOrBlank())
                                    ) {
                                        val merged = prev.copy(
                                            parentCommentId = prev.parentCommentId ?: item.parentCommentId,
                                            likeCount = maxOf(prev.likeCount, item.likeCount),
                                            replyCount = maxOf(prev.replyCount, item.replyCount),
                                            authorId = prev.authorId?.ifBlank { null } ?: item.authorId,
                                            authorFullName = prev.authorFullName.ifBlank { item.authorFullName },
                                            authorAvatarUrl = prev.authorAvatarUrl?.ifBlank { null } ?: item.authorAvatarUrl,
                                            isAuthorVerified = prev.isAuthorVerified || item.isAuthorVerified,
                                            hasGifOrMedia = prev.hasGifOrMedia || item.hasGifOrMedia,
                                            mediaAttachmentKey = prev.mediaAttachmentKey ?: item.mediaAttachmentKey,
                                            mediaAttachmentType = prev.mediaAttachmentType ?: item.mediaAttachmentType,
                                            mediaAttachmentUrl = prev.mediaAttachmentUrl ?: item.mediaAttachmentUrl,
                                            mediaPreviewUrl = prev.mediaPreviewUrl ?: item.mediaPreviewUrl,
                                            mediaWidth = if (prev.mediaWidth > 0) prev.mediaWidth else item.mediaWidth,
                                            mediaHeight = if (prev.mediaHeight > 0) prev.mediaHeight else item.mediaHeight,
                                            mediaTitle = prev.mediaTitle ?: item.mediaTitle
                                        )
                                        collected[cid] = merged
                                        newlyAdded.add(merged)
                                    }
                                }
                            }
                            if (newlyAdded.isNotEmpty()) {
                                staleSteps = 0
                                onBatch?.invoke(newlyAdded)
                                if (collected.size >= maxComments) {
                                    finish("reached_max_$maxComments")
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
                wv.addJavascriptInterface(bridge, COMMENTS_BRIDGE_NAME)
                AppLogger.i(TAG, "WebView comments intercept start: $shortcode (max=$maxComments)")

                fun startExpandLoop() {
                    if (scrollStarted || finished.get()) return
                    scrollStarted = true
                    val stepRunnable = object : Runnable {
                        override fun run() {
                            if (finished.get()) return
                            val curCount = collected.size
                            if (curCount >= maxComments) {
                                finish("reached_max_$maxComments")
                                return
                            }
                            if (curCount == lastCount) {
                                staleSteps++
                            } else {
                                lastCount = curCount
                                staleSteps = 0
                            }
                            val maxStale = if (curCount == 0) 7 else 5
                            if (staleSteps >= maxStale) {
                                finish("end_of_comments")
                                return
                            }
                            webViewRef?.evaluateJavascript(COMMENTS_SCROLL_AND_EXPAND_JS, null)
                            mainHandler.postDelayed(this, 1100L)
                        }
                    }
                    scheduledCallbacks.add(stepRunnable)
                    mainHandler.postDelayed(stepRunnable, 1200L)
                }

                wv.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val scheme = request?.url?.scheme?.lowercase() ?: return false
                        return scheme != "http" && scheme != "https"
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        view?.evaluateJavascript(COMMENTS_NETWORK_HOOK_JS, null)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (finished.get()) return
                        AppLogger.d(TAG, "WebView[$shortcode] onPageFinished: $url")
                        if (url != null && url.contains("/accounts/login")) {
                            AppLogger.w(TAG, "WebView[$shortcode] redirected to /accounts/login")
                            finish("redirected_to_login")
                            return
                        }
                        view?.evaluateJavascript(COMMENTS_NETWORK_HOOK_JS, null)
                        startExpandLoop()
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: android.webkit.WebResourceError?
                    ) {
                        super.onReceivedError(view, request, error)
                        if (request?.isForMainFrame == true) {
                            AppLogger.w(TAG, "WebView[$shortcode] main-frame error: ${error?.errorCode} ${error?.description}")
                        }
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: android.webkit.WebResourceResponse?
                    ) {
                        super.onReceivedHttpError(view, request, errorResponse)
                        val reqUrl = request?.url?.toString().orEmpty()
                        if (request?.isForMainFrame == true || reqUrl.contains("graphql") || reqUrl.contains("/api/v1/")) {
                            AppLogger.w(TAG, "WebView[$shortcode] HTTP ${errorResponse?.statusCode} on $reqUrl")
                        }
                    }
                }

                val deadlineRunnable = Runnable { finish("timeout") }
                scheduledCallbacks.add(deadlineRunnable)
                mainHandler.postDelayed(deadlineRunnable, (timeoutMs - 1_500L).coerceAtLeast(10_000L))
                wv.loadUrl("https://www.instagram.com/p/$shortcode/")
            } catch (e: Exception) {
                AppLogger.e(TAG, "WebView comments init failed for $shortcode", e)
                finish("init_exception")
            }
        }
    }

    companion object {
        private const val TAG = "HeadlessIGScraper"
        private const val BRIDGE_NAME = "AndroidBridge"
        private const val STORY_BRIDGE_NAME = "StoryBridge"
        private const val PAGINATED_BRIDGE_NAME = "PaginatedPostsBridge"
        private const val PROFILE_BRIDGE_NAME = "ProfileBridge"
        private const val HIGHLIGHTS_BRIDGE_NAME = "HighlightsBridge"
        private const val COMMENTS_BRIDGE_NAME = "CommentsBridge"
        private const val TOTAL_TIMEOUT_MS = 22_000L
        private const val STORY_TIMEOUT_MS = 16_000L
        private const val PROFILE_TIMEOUT_MS = 15_000L
        private const val HIGHLIGHT_TRAY_TIMEOUT_MS = 11_000L
        private const val PAGINATED_TIMEOUT_MS = 95_000L
        private const val COMMENTS_TIMEOUT_MS = 38_000L

        private fun buildProfileNetworkHookJs(targetUsername: String): String =
            HeadlessScraperScripts.buildProfileNetworkHookJs(targetUsername)

        private fun buildHighlightsNetworkHookJs(targetUsername: String): String =
            HeadlessScraperScripts.buildHighlightsNetworkHookJs(targetUsername)

        private fun buildHighlightsExtractJs(targetUsername: String): String =
            HeadlessScraperScripts.buildHighlightsExtractJs(targetUsername)

        private fun buildProfileExtractJs(targetUsername: String): String =
            HeadlessScraperScripts.buildProfileExtractJs(targetUsername)

        private const val VIEWPORT_WIDTH = 1080
        private const val VIEWPORT_HEIGHT = 1920
        private const val DESKTOP_VIEWPORT_WIDTH = 1366
        private const val DESKTOP_VIEWPORT_HEIGHT = 900
        private const val MOBILE_CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val DESKTOP_CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private fun buildPostsNetworkHookJs(targetUsername: String): String =
            HeadlessScraperScripts.buildPostsNetworkHookJs(targetUsername)

        private fun buildPostsScrollExtractJs(targetUsername: String): String =
            HeadlessScraperScripts.buildPostsScrollExtractJs(targetUsername)

        private fun buildStoryNetworkHookJs(
            expectedUsername: String,
            expectedUserId: String,
            highlightId: String
        ): String = HeadlessScraperScripts.buildStoryNetworkHookJs(
            expectedUsername = expectedUsername,
            expectedUserId = expectedUserId,
            highlightId = highlightId
        )

        private fun buildStoryExtractJs(
            expectedUsername: String,
            expectedUserId: String,
            highlightId: String
        ): String = HeadlessScraperScripts.buildStoryExtractJs(
            expectedUsername = expectedUsername,
            expectedUserId = expectedUserId,
            highlightId = highlightId
        )

        private fun buildExtractionJs(targetUsername: String): String =
            HeadlessScraperScripts.buildExtractionJs(targetUsername)

        private val COMMENTS_NETWORK_HOOK_JS: String
            get() = HeadlessScraperScripts.COMMENTS_NETWORK_HOOK_JS

        private val COMMENTS_SCROLL_AND_EXPAND_JS: String
            get() = HeadlessScraperScripts.COMMENTS_SCROLL_AND_EXPAND_JS
    }

    suspend fun scrapeUserReposts(
        username: String,
        cookieString: String? = null,
        limit: Int = 40,
        onItemDiscovered: ((InstagramRepostItem) -> Unit)? = null
    ): RepostScrapeResult {
        val cleanUser = username.trim().trimStart('@').lowercase()
        if (cleanUser.isBlank()) return RepostScrapeResult(emptyList(), authoritative = false)

        return repostSemaphore.withPermit {
            cookieMutex.withLock {
                withTimeoutOrNull(22_000L) {
                    scrapeUserRepostsOnce(cleanUser, cookieString, limit, onItemDiscovered)
                } ?: RepostScrapeResult(emptyList(), authoritative = false)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private suspend fun scrapeUserRepostsOnce(
        username: String,
        cookieString: String?,
        limit: Int,
        onItemDiscovered: ((InstagramRepostItem) -> Unit)? = null
    ): RepostScrapeResult =
        suspendCancellableCoroutine { cont ->
            val finished = AtomicBoolean(false)
            val scheduled = mutableListOf<Runnable>()
            var webViewRef: WebView? = null
            val collected = linkedMapOf<String, InstagramRepostItem>()
            var sawAuthoritativeTab = false
            var sawEmptyReposts = false
            var sawHasNextPage = false

            fun destroyOnMain() {
                scheduled.forEach { mainHandler.removeCallbacks(it) }
                scheduled.clear()
                val wv = webViewRef ?: return
                webViewRef = null
                try {
                    wv.stopLoading()
                    wv.removeJavascriptInterface("RepostsBridge")
                    wv.webViewClient = WebViewClient()
                    wv.loadUrl("about:blank")
                    wv.clearHistory()
                    wv.removeAllViews()
                    wv.destroy()
                } catch (_: Exception) {}
            }

            fun finish(result: RepostScrapeResult) {
                if (!finished.compareAndSet(false, true)) return
                mainHandler.post { destroyOnMain() }
                if (cont.isActive) cont.resume(result)
            }

            cont.invokeOnCancellation {
                finished.set(true)
                mainHandler.post { destroyOnMain() }
            }

            mainHandler.post {
                if (finished.get()) return@post
                try {
                    val wv = WebView(appContext).apply {
                        visibility = View.INVISIBLE
                        layoutParams = ViewGroup.LayoutParams(VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
                        measure(
                            View.MeasureSpec.makeMeasureSpec(VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY)
                        )
                        layout(0, 0, VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
                    }
                    webViewRef = wv

                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(wv, true)
                    if (!cookieString.isNullOrBlank()) {
                        cookieString.split(';').forEach { rawPair ->
                            val pair = rawPair.trim()
                            if (pair.contains('=')) {
                                cm.setCookie("https://www.instagram.com", "$pair; Domain=.instagram.com; Path=/; Secure")
                            }
                        }
                    } else {
                        cm.setCookie("https://www.instagram.com", "sessionid=; Domain=.instagram.com; Path=/; Max-Age=0; Secure")
                        cm.setCookie("https://www.instagram.com", "ds_user_id=; Domain=.instagram.com; Path=/; Max-Age=0; Secure")
                        cm.setCookie("https://www.instagram.com", "rur=; Domain=.instagram.com; Path=/; Max-Age=0; Secure")
                    }
                    cm.flush()

                    wv.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        loadsImagesAutomatically = false
                        blockNetworkImage = true
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        cacheMode = WebSettings.LOAD_DEFAULT
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        userAgentString = MOBILE_CHROME_UA
                    }

                    val bridge = object {
                        @JavascriptInterface
                        fun onRepostBatch(jsonPayload: String) {
                            if (finished.get()) return
                            try {
                                val obj = gson.fromJson(jsonPayload, JsonObject::class.java) ?: return
                                when (obj.get("status")?.asString ?: "") {
                                    "private" -> {
                                        finish(RepostScrapeResult(emptyList(), authoritative = false, isPrivate = true))
                                        return
                                    }
                                    "login_wall" -> {
                                        finish(RepostScrapeResult(emptyList(), authoritative = false, requiresSession = true))
                                        return
                                    }
                                    "empty" -> {
                                        sawAuthoritativeTab = true
                                        sawEmptyReposts = true
                                    }
                                    "ok" -> {
                                        if (obj.get("authoritative")?.asBoolean == true) {
                                            sawAuthoritativeTab = true
                                        }
                                        if (obj.get("hasNextPage")?.asBoolean == true) {
                                            sawHasNextPage = true
                                        }
                                        val arr = obj.getAsJsonArray("items") ?: return
                                        val now = System.currentTimeMillis()
                                        val newlyEmitted = mutableListOf<InstagramRepostItem>()
                                        synchronized(collected) {
                                            for (el in arr) {
                                                if (collected.size >= limit) break
                                                val item = el.asJsonObject ?: continue
                                                val sc = item.get("shortcode")?.asString?.trim().orEmpty()
                                                if (sc.isBlank() || sc.length < 5) continue
                                                val mediaId = item.get("mediaId")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                                                val authorUser = item.get("authorUsername")?.takeIf { !it.isJsonNull }?.asString?.trim()?.trimStart('@').orEmpty()
                                                val authorName = item.get("authorFullName")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText().orEmpty()
                                                val authorAvatar = item.get("authorAvatarUrl")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                                                val mType = item.get("mediaType")?.takeIf { !it.isJsonNull }?.asString?.lowercase()?.takeIf { it.isNotBlank() } ?: "image"
                                                val cap = item.get("caption")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText()?.ifBlank { null }
                                                val thumb = item.get("thumbnailUrl")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                                    .ifBlank { "https://www.instagram.com/p/$sc/media/?size=l" }
                                                val vid = item.get("videoUrl")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                                                val likeCnt = item.get("likeCount")?.takeIf { !it.isJsonNull }?.asInt?.coerceAtLeast(0) ?: 0
                                                val commentCnt = item.get("commentCount")?.takeIf { !it.isJsonNull }?.asInt?.coerceAtLeast(0) ?: 0
                                                val tsRaw = item.get("repostedAt")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
                                                val repostedAtMs = when {
                                                    tsRaw > 10_000_000_000L -> tsRaw
                                                    tsRaw > 0L -> tsRaw * 1000L
                                                    else -> now - (collected.size * 1000L)
                                                }

                                                val existing = collected[sc]
                                                if (existing == null) {
                                                    val created = InstagramRepostItem(
                                                        shortcode = sc,
                                                        mediaId = mediaId,
                                                        originalAuthorUsername = authorUser,
                                                        originalAuthorFullName = authorName,
                                                        originalAuthorAvatarUrl = authorAvatar,
                                                        mediaType = mType,
                                                        caption = cap,
                                                        thumbnailUrl = thumb,
                                                        videoUrl = vid,
                                                        likeCount = likeCnt,
                                                        commentCount = commentCnt,
                                                        repostedAt = repostedAtMs
                                                    )
                                                    collected[sc] = created
                                                    newlyEmitted.add(created)
                                                } else {
                                                    // Enrich DOM stub with richer GraphQL metadata if arrived later
                                                    val updated = existing.copy(
                                                        mediaId = existing.mediaId ?: mediaId,
                                                        originalAuthorUsername = existing.originalAuthorUsername.ifBlank { authorUser },
                                                        originalAuthorFullName = existing.originalAuthorFullName.ifBlank { authorName },
                                                        originalAuthorAvatarUrl = existing.originalAuthorAvatarUrl ?: authorAvatar,
                                                        mediaType = if (existing.mediaType == "image" && mType != "image") mType else existing.mediaType,
                                                        caption = existing.caption ?: cap,
                                                        thumbnailUrl = if (existing.thumbnailUrl.contains("/media/?size=")) thumb else existing.thumbnailUrl,
                                                        videoUrl = existing.videoUrl ?: vid,
                                                        likeCount = maxOf(existing.likeCount, likeCnt),
                                                        commentCount = maxOf(existing.commentCount, commentCnt)
                                                    )
                                                    collected[sc] = updated
                                                    if (updated != existing) {
                                                        newlyEmitted.add(updated)
                                                    }
                                                }
                                            }
                                        }
                                        // Stream each discovered item immediately for live one-by-one indexing
                                        if (onItemDiscovered != null) {
                                            for (emitted in newlyEmitted) {
                                                try {
                                                    onItemDiscovered.invoke(emitted)
                                                } catch (_: Exception) {}
                                            }
                                        }
                                    }
                                }
                            } catch (e: Exception) {
                                Log.w(TAG, "Repost bridge parse error: ${e.message}")
                            }
                        }
                    }

                    wv.addJavascriptInterface(bridge, "RepostsBridge")

                    val hookJs = buildRepostsNetworkHookJs()
                    val extractJs = buildRepostsDomExtractJs(username)
                    var pollsScheduled = false

                    fun schedulePolls() {
                        if (pollsScheduled || finished.get()) return
                        pollsScheduled = true
                        val delays = longArrayOf(1400L, 3200L, 5800L, 8600L)
                        delays.forEach { d ->
                            val r = Runnable {
                                if (!finished.get()) {
                                    webViewRef?.evaluateJavascript(extractJs, null)
                                }
                            }
                            scheduled.add(r)
                            mainHandler.postDelayed(r, d)
                        }
                        val done = Runnable {
                            val items = synchronized(collected) { collected.values.toList() }
                            val truncated = sawHasNextPage || items.size >= limit
                            val auth = (sawEmptyReposts && items.isEmpty()) ||
                                (sawAuthoritativeTab && items.isNotEmpty() && !truncated)
                            finish(
                                RepostScrapeResult(
                                    items = items,
                                    authoritative = auth,
                                    hasMorePages = truncated,
                                    confirmedEmpty = sawEmptyReposts && items.isEmpty()
                                )
                            )
                        }
                        scheduled.add(done)
                        mainHandler.postDelayed(done, 11_000L)
                    }

                    wv.webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                            super.onPageStarted(view, url, favicon)
                            if (url != null && url.contains("/accounts/login")) {
                                finish(RepostScrapeResult(emptyList(), authoritative = false, requiresSession = true))
                                return
                            }
                            view?.evaluateJavascript(hookJs, null)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            if (url != null && url.contains("/accounts/login")) {
                                finish(RepostScrapeResult(emptyList(), authoritative = false, requiresSession = true))
                                return
                            }
                            view?.evaluateJavascript(hookJs, null)
                            schedulePolls()
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: WebResourceResponse?
                        ) {
                            super.onReceivedHttpError(view, request, errorResponse)
                            if (request?.isForMainFrame == true && errorResponse?.statusCode == 429) {
                                finish(RepostScrapeResult(emptyList(), authoritative = false))
                            }
                        }
                    }

                    wv.loadUrl("https://www.instagram.com/$username/reposts/")
                } catch (e: Exception) {
                    Log.w(TAG, "scrapeUserReposts init error: ${e.message}")
                    finish(RepostScrapeResult(emptyList(), authoritative = false))
                }
            }
        }

    private fun buildRepostsNetworkHookJs(): String =
        HeadlessScraperScripts.buildRepostsNetworkHookJs()

    private fun buildRepostsDomExtractJs(username: String): String =
        HeadlessScraperScripts.buildRepostsDomExtractJs(username)
}
