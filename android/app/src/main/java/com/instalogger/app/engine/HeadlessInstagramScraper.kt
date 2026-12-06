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
                        databaseEnabled = true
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
                    databaseEnabled = true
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
                    databaseEnabled = true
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
                    databaseEnabled = true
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
        val safeTarget = if (maxPosts <= 0) 1000 else maxPosts.coerceIn(12, 2000)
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
                    databaseEnabled = true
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

    // Headless WebView Post/Reel Comments & Threaded Replies Network Interceptor.
    suspend fun scrapePostComments(
        shortcode: String,
        cookieString: String?,
        maxComments: Int = 500,
        onBatch: ((List<InstagramCommentItem>) -> Unit)? = null
    ): List<InstagramCommentItem> {
        val cleanCode = shortcode.trim().substringBefore('/').substringBefore('?')
        if (cleanCode.isBlank()) return emptyList()
        return commentSemaphore.withPermit {
            cookieMutex.withLock {
                withTimeoutOrNull(COMMENTS_TIMEOUT_MS) {
                    scrapePostCommentsOnce(cleanCode, cookieString, maxComments, onBatch)
                } ?: emptyList()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private suspend fun scrapePostCommentsOnce(
        shortcode: String,
        cookieString: String?,
        maxComments: Int,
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
                    databaseEnabled = true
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
                                        (prev.mediaAttachmentUrl.isNullOrBlank() && !item.mediaAttachmentUrl.isNullOrBlank())
                                    ) {
                                        val merged = prev.copy(
                                            parentCommentId = prev.parentCommentId ?: item.parentCommentId,
                                            likeCount = maxOf(prev.likeCount, item.likeCount),
                                            replyCount = maxOf(prev.replyCount, item.replyCount),
                                            authorAvatarUrl = prev.authorAvatarUrl ?: item.authorAvatarUrl,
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
                            if (staleSteps >= 5) {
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

        private fun buildProfileNetworkHookJs(targetUsername: String): String {
            val safeTarget = targetUsername.replace("'", "").lowercase()
            return """
                (function() {
                    if (window.__igProfileHookInstalled) return;
                    window.__igProfileHookInstalled = true;
                    const TARGET = '$safeTarget';

                    function scoreUser(o) {
                        let s = 0;
                        if (o.pk && /^\d+$/.test(String(o.pk))) s += 4;
                        if (o.follower_count !== undefined || (o.edge_followed_by && o.edge_followed_by.count !== undefined)) s += 5;
                        if (o.following_count !== undefined || (o.edge_follow && o.edge_follow.count !== undefined)) s += 3;
                        if (o.media_count !== undefined || (o.edge_owner_to_timeline_media && o.edge_owner_to_timeline_media.count !== undefined)) s += 2;
                        if (o.hd_profile_pic_url_info || o.profile_pic_url_hd || o.profile_pic_url) s += 2;
                        if (o.full_name !== undefined) s += 1;
                        return s;
                    }

                    function inspectJsonText(text, source) {
                        if (!text || text.length < 40) return;
                        try {
                            const cleaned = String(text).replace(/^\s*for\s*\(\s*;\s*;\s*\)\s*;\s*/, '').trim();
                            const root = JSON.parse(cleaned);
                            let best = null;
                            let bestScore = -1;
                            const hlFound = [];
                            const hlSeen = new Set();
                            function pushHl(node) {
                                if (!node || typeof node !== 'object') return;
                                const rawId = String(node.id || node.pk || '').trim();
                                if (!rawId) return;
                                if (rawId.indexOf('highlight:') !== 0 && node.reel_type !== 'highlight_reel') return;
                                if (hlSeen.has(rawId)) return;
                                hlSeen.add(rawId);
                                const cover = node.cover_media_cropped_thumbnail_url ||
                                    (node.cover_media && node.cover_media.cropped_image_version && node.cover_media.cropped_image_version.url) ||
                                    (node.cover_media && node.cover_media.thumbnail_src) ||
                                    (node.cover_media_cropped_thumbnail && node.cover_media_cropped_thumbnail.url) || '';
                                hlFound.push({
                                    id: rawId,
                                    title: node.title || 'Highlight',
                                    coverUrl: cover,
                                    mediaCount: Number(node.media_count || 0) || 0
                                });
                            }
                            function walk(n) {
                                if (!n || typeof n !== 'object') return;
                                if (Array.isArray(n)) { n.forEach(walk); return; }
                                if (typeof n.username === 'string' && n.username.trim().toLowerCase() === TARGET) {
                                    const sc = scoreUser(n);
                                    if (sc > bestScore) { bestScore = sc; best = n; }
                                }
                                if (n.lox_highlights_connection && Array.isArray(n.lox_highlights_connection.edges)) {
                                    n.lox_highlights_connection.edges.forEach(function(e) { if (e && e.node) pushHl(e.node); });
                                }
                                if (n.edge_highlight_reels && Array.isArray(n.edge_highlight_reels.edges)) {
                                    n.edge_highlight_reels.edges.forEach(function(e) { if (e && e.node) pushHl(e.node); });
                                }
                                if (n.highlights && Array.isArray(n.highlights.edges)) {
                                    n.highlights.edges.forEach(function(e) { if (e && e.node) pushHl(e.node); });
                                }
                                if (Array.isArray(n.tray)) {
                                    n.tray.forEach(pushHl);
                                }
                                Object.keys(n).forEach(function(k) { walk(n[k]); });
                            }
                            walk(root);
                            if (hlFound.length > 0 && window.ProfileBridge && window.ProfileBridge.onHighlightsPayload) {
                                window.ProfileBridge.onHighlightsPayload(JSON.stringify({ items: hlFound }));
                            }
                            if (best && bestScore >= 4 && window.ProfileBridge) {
                                const pk = (best.pk && /^\d+$/.test(String(best.pk))) ? String(best.pk) : ((best.id && /^\d+$/.test(String(best.id))) ? String(best.id) : '');
                                const followers = Number(best.follower_count !== undefined ? best.follower_count : (best.edge_followed_by ? best.edge_followed_by.count : 0)) || 0;
                                const following = Number(best.following_count !== undefined ? best.following_count : (best.edge_follow ? best.edge_follow.count : 0)) || 0;
                                const mediaCount = Number(best.media_count !== undefined ? best.media_count : (best.edge_owner_to_timeline_media ? best.edge_owner_to_timeline_media.count : 0)) || 0;
                                const picUrl = (best.hd_profile_pic_url_info && best.hd_profile_pic_url_info.url) || best.profile_pic_url_hd || best.profile_pic_url || '';
                                const followedByViewer = !!(best.followed_by_viewer || (best.friendship_status && best.friendship_status.following));
                                window.ProfileBridge.onProfilePayload(JSON.stringify({
                                    status: 'ok',
                                    source: source,
                                    username: TARGET,
                                    pk: pk,
                                    fullName: best.full_name || '',
                                    biography: best.biography || '',
                                    isPrivate: !!best.is_private,
                                    followedByViewer: followedByViewer,
                                    followers: followers,
                                    following: following,
                                    mediaCount: mediaCount,
                                    picUrl: picUrl,
                                    latestStorySec: Number(best.latest_reel_media || 0) || 0
                                }));
                            }
                        } catch (_) {}
                    }

                    window.__igInspectProfileJson = inspectJsonText;

                    const origFetch = window.fetch;
                    if (origFetch) {
                        window.fetch = function() {
                            const url = (arguments[0] && typeof arguments[0] === 'string') ? arguments[0] : (arguments[0] && arguments[0].url ? arguments[0].url : '');
                            return origFetch.apply(this, arguments).then(function(resp) {
                                try {
                                    if (url.indexOf('graphql') !== -1 || url.indexOf('web_profile_info') !== -1 || url.indexOf('users/') !== -1 || url.indexOf('highlights') !== -1) {
                                        resp.clone().text().then(function(t) { inspectJsonText(t, 'fetch_json'); }).catch(function(){});
                                    }
                                } catch (_) {}
                                return resp;
                            });
                        };
                    }

                    const origOpen = XMLHttpRequest.prototype.open;
                    const origSend = XMLHttpRequest.prototype.send;
                    XMLHttpRequest.prototype.open = function(method, url) {
                        this.__igProfUrl = String(url || '');
                        return origOpen.apply(this, arguments);
                    };
                    XMLHttpRequest.prototype.send = function() {
                        this.addEventListener('load', function() {
                            try {
                                const u = this.__igProfUrl || '';
                                if (u.indexOf('graphql') !== -1 || u.indexOf('web_profile_info') !== -1 || u.indexOf('users/') !== -1 || u.indexOf('highlights') !== -1) {
                                    inspectJsonText(this.responseText || '', 'xhr_json');
                                }
                            } catch (_) {}
                        });
                        return origSend.apply(this, arguments);
                    };
                })();
            """.trimIndent()
        }

        private fun buildHighlightsNetworkHookJs(targetUsername: String): String {
            val safeTarget = targetUsername.replace("'", "").lowercase()
            return """
                (function() {
                    if (window.__igHlHookInstalled) return;
                    window.__igHlHookInstalled = true;
                    const TARGET = '$safeTarget';

                    function parsePayloads(raw) {
                        const cleaned = String(raw || '').replace(/^\s*for\s*\(\s*;\s*;\s*\)\s*;\s*/, '').trim();
                        if (!cleaned) return [];
                        try { return [JSON.parse(cleaned)]; } catch (_) {}
                        const out = [];
                        cleaned.split(/\r?\n/).forEach(function(line) {
                            const l = line.trim();
                            if (l.length > 2 && l[0] === '{') {
                                try { out.push(JSON.parse(l)); } catch (_) {}
                            }
                        });
                        return out;
                    }

                    function inspectHighlightText(text, source) {
                        if (!text || text.length < 30) return;
                        const hasHlSignal = text.indexOf('highlight:') !== -1 ||
                            text.indexOf('highlights_tray') !== -1 ||
                            text.indexOf('lox_highlights_connection') !== -1 ||
                            text.indexOf('edge_highlight_reels') !== -1 ||
                            text.indexOf('highlight_reel') !== -1;
                        if (!hasHlSignal) return;
                        const payloads = parsePayloads(text);
                        const found = [];
                        const seen = new Set();
                        let sawHighlightTrayField = false;

                        function pushNode(node) {
                            if (!node || typeof node !== 'object') return;
                            const rawId = String(node.id || node.pk || '').trim();
                            if (!rawId) return;
                            const isHl = rawId.indexOf('highlight:') === 0 || node.reel_type === 'highlight_reel' || /^\d{15,22}$/.test(rawId);
                            if (!isHl) return;
                            const normId = rawId.indexOf('highlight:') === 0 ? rawId : ('highlight:' + rawId);
                            if (seen.has(normId)) return;
                            seen.add(normId);
                            const cover = node.cover_media_cropped_thumbnail_url ||
                                (node.cover_media && node.cover_media.cropped_image_version && node.cover_media.cropped_image_version.url) ||
                                (node.cover_media && node.cover_media.full_image_version && node.cover_media.full_image_version.url) ||
                                (node.cover_media && node.cover_media.thumbnail_src) ||
                                (node.cover_media_cropped_thumbnail && node.cover_media_cropped_thumbnail.url) || '';
                            found.push({
                                id: normId,
                                title: node.title || 'Highlight',
                                coverUrl: cover,
                                mediaCount: Number(node.media_count || 0) || 0
                            });
                        }

                        function walk(n) {
                            if (!n || typeof n !== 'object') return;
                            if (Array.isArray(n)) { n.forEach(walk); return; }
                            const edgeKeys = ['lox_highlights_connection', 'edge_highlight_reels', 'highlights', 'xdt_api__v1__highlights__highlights_tray__connection'];
                            for (let i = 0; i < edgeKeys.length; i++) {
                                const conn = n[edgeKeys[i]];
                                if (conn && Array.isArray(conn.edges)) {
                                    sawHighlightTrayField = true;
                                    conn.edges.forEach(function(e) { if (e && e.node) pushNode(e.node); });
                                }
                            }
                            if (n.xdt_api__v1__highlights__highlights_tray && Array.isArray(n.xdt_api__v1__highlights__highlights_tray.tray)) {
                                sawHighlightTrayField = true;
                                n.xdt_api__v1__highlights__highlights_tray.tray.forEach(pushNode);
                            }
                            if (Array.isArray(n.tray)) {
                                n.tray.forEach(function(it) {
                                    if (it && (String(it.id || '').indexOf('highlight:') === 0 || it.reel_type === 'highlight_reel')) {
                                        sawHighlightTrayField = true;
                                        pushNode(it);
                                    }
                                });
                            }
                            Object.keys(n).forEach(function(k) { walk(n[k]); });
                        }

                        payloads.forEach(function(p) { try { walk(p); } catch (_) {} });
                        if ((found.length > 0 || sawHighlightTrayField) && window.HighlightsBridge) {
                            window.HighlightsBridge.onHighlightsPayload(JSON.stringify({
                                status: 'ok',
                                source: source,
                                items: found
                            }));
                        }
                    }

                    window.__igInspectHighlightJson = inspectHighlightText;

                    const origFetch = window.fetch;
                    if (origFetch) {
                        window.fetch = function() {
                            const url = (arguments[0] && typeof arguments[0] === 'string') ? arguments[0] : (arguments[0] && arguments[0].url ? arguments[0].url : '');
                            return origFetch.apply(this, arguments).then(function(resp) {
                                try {
                                    if (url.indexOf('graphql') !== -1 || url.indexOf('highlights') !== -1 || url.indexOf('web_profile_info') !== -1) {
                                        resp.clone().text().then(function(t) { inspectHighlightText(t, 'network_json'); }).catch(function(){});
                                    }
                                } catch (_) {}
                                return resp;
                            });
                        };
                    }

                    const origOpen = XMLHttpRequest.prototype.open;
                    const origSend = XMLHttpRequest.prototype.send;
                    XMLHttpRequest.prototype.open = function(method, url) {
                        this.__igHlUrl = String(url || '');
                        return origOpen.apply(this, arguments);
                    };
                    XMLHttpRequest.prototype.send = function() {
                        this.addEventListener('load', function() {
                            try {
                                const u = this.__igHlUrl || '';
                                if (u.indexOf('graphql') !== -1 || u.indexOf('highlights') !== -1 || u.indexOf('web_profile_info') !== -1) {
                                    inspectHighlightText(this.responseText || '', 'network_json');
                                }
                            } catch (_) {}
                        });
                        return origSend.apply(this, arguments);
                    };
                })();
            """.trimIndent()
        }

        private fun buildHighlightsExtractJs(targetUsername: String): String {
            val safeTarget = targetUsername.replace("'", "").lowercase()
            return """
                (function() {
                    try {
                        const href = window.location.href || '';
                        if (href.indexOf('/accounts/login') !== -1) {
                            if (window.HighlightsBridge) window.HighlightsBridge.onHighlightsPayload(JSON.stringify({ status: 'login_wall', items: [] }));
                            return;
                        }
                        const bodyText = (document.body && document.body.innerText) ? document.body.innerText : '';
                        if (/this account is private|bu hesab gizlidir|это закрытый аккаунт|follow to see their photos/i.test(bodyText)) {
                            if (window.HighlightsBridge) window.HighlightsBridge.onHighlightsPayload(JSON.stringify({ status: 'private', items: [] }));
                            return;
                        }
                        // Dismiss cookie consent or guest login modal overlays if present
                        try {
                            document.querySelectorAll('button, div[role="button"]').forEach(function(b) {
                                const txt = (b.innerText || b.getAttribute('aria-label') || '').trim().toLowerCase();
                                if (txt === 'allow all cookies' || txt === 'decline optional cookies' || txt === 'not now' || txt === 'close') {
                                    b.click();
                                }
                            });
                        } catch (_) {}
                        if (typeof window.__igInspectHighlightJson === 'function') {
                            document.querySelectorAll('script[type="application/json"]').forEach(function(s) {
                                const t = s.textContent || '';
                                if (t.indexOf('highlight') !== -1) {
                                    window.__igInspectHighlightJson(t, 'ssr_script');
                                }
                            });
                        }
                        // Also scan rendered highlight links in DOM
                        const domItems = [];
                        const seen = new Set();
                        document.querySelectorAll('a[href*="/stories/highlights/"]').forEach(function(a) {
                            const h = a.getAttribute('href') || '';
                            const m = h.match(/\/stories\/highlights\/(\d+)/);
                            if (!m) return;
                            const id = 'highlight:' + m[1];
                            if (seen.has(id)) return;
                            seen.add(id);
                            const img = a.querySelector('img');
                            const cover = img ? (img.currentSrc || img.src || '') : '';
                            const rawText = (a.innerText || (img && img.alt) || '').trim();
                            const title = rawText ? rawText.split(/\r?\n/)[0].trim().slice(0, 48) : 'Highlight';
                            domItems.push({ id: id, title: title || 'Highlight', coverUrl: cover, mediaCount: 0 });
                        });
                        if (domItems.length > 0 && window.HighlightsBridge) {
                            window.HighlightsBridge.onHighlightsPayload(JSON.stringify({ status: 'ok', source: 'dom_links', items: domItems }));
                        }
                    } catch (_) {}
                })();
            """.trimIndent()
        }

        private fun buildProfileExtractJs(targetUsername: String): String {
            val safeTarget = targetUsername.replace("'", "").lowercase()
            return """
                (function() {
                    try {
                        const href = window.location.href || '';
                        if (href.indexOf('/accounts/login') !== -1) {
                            if (window.ProfileBridge) window.ProfileBridge.onProfilePayload(JSON.stringify({ status: 'login_wall' }));
                            return;
                        }
                        if (typeof window.__igInspectProfileJson === 'function') {
                            document.querySelectorAll('script[type="application/json"]').forEach(function(s) {
                                const t = s.textContent || '';
                                if (t.toLowerCase().indexOf('$safeTarget') !== -1) {
                                    window.__igInspectProfileJson(t, 'ssr_script');
                                }
                            });
                        }
                    } catch (_) {}
                })();
            """.trimIndent()
        }
        private const val VIEWPORT_WIDTH = 1080
        private const val VIEWPORT_HEIGHT = 1920
        private const val DESKTOP_VIEWPORT_WIDTH = 1366
        private const val DESKTOP_VIEWPORT_HEIGHT = 900
        private const val MOBILE_CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val DESKTOP_CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private fun buildPostsNetworkHookJs(targetUsername: String): String {
            val safeTarget = targetUsername.replace("'", "").trim().trimStart('@').lowercase()
            return """
            (function() {
                if (window.__igPostsHookInstalled) return;
                window.__igPostsHookInstalled = true;
                const TARGET = '$safeTarget';

                function hasNonEmptyValue(v) {
                    if (v === null || v === undefined || v === false || v === 0 || v === '') return false;
                    if (Array.isArray(v)) return v.length > 0;
                    if (typeof v === 'object') return Object.keys(v).length > 0;
                    return true;
                }

                function isAdOrSponsored(n) {
                    if (!n || typeof n !== 'object') return true;
                    if (n.ad_id || n.fb_ad_id || n.ad_action || n.is_ad === true || n.is_sponsored === true ||
                        n.dr_ad_type || n.ad_link_type || n.sponsored_label || n.ad_header_style ||
                        n.ad_expiry_timestamp_in_millis || n.ad_cta || n.click_id ||
                        hasNonEmptyValue(n.injected) || hasNonEmptyValue(n.ad_metadata) || hasNonEmptyValue(n.ad_intent_data)) {
                        return true;
                    }
                    const pType = String(n.product_type || '').toLowerCase();
                    if (pType === 'ad' || pType === 'sponsored') return true;
                    const comm = String(n.commerciality_status || '').toLowerCase();
                    if (comm === 'ads' || comm === 'sponsored') return true;
                    const label = String(n.label || '').toLowerCase();
                    if (label.indexOf('sponsored') !== -1 || label.indexOf('reklam') !== -1 || label.indexOf('реклама') !== -1) return true;
                    return false;
                }

                function ownerMatchesTarget(n, requireExplicitOwner) {
                    if (!TARGET) return true;
                    const u = n.user || n.owner || null;
                    const ownerName = u && u.username ? String(u.username).trim().toLowerCase() : '';
                    if (ownerName) {
                        if (ownerName === TARGET) return true;
                        if (Array.isArray(n.coauthor_producers)) {
                            for (let i = 0; i < n.coauthor_producers.length; i++) {
                                const co = n.coauthor_producers[i];
                                if (co && co.username && String(co.username).trim().toLowerCase() === TARGET) return true;
                            }
                        }
                        return false;
                    }
                    return !requireExplicitOwner;
                }

                function parseJsonPayloads(raw) {
                    const cleaned = String(raw || '').replace(/^\s*for\s*\(\s*;\s*;\s*\)\s*;\s*/, '').trim();
                    if (!cleaned) return [];
                    try { return [JSON.parse(cleaned)]; } catch (_) {}
                    const out = [];
                    const lines = cleaned.split(/\r?\n/);
                    for (let i = 0; i < lines.length; i++) {
                        const line = lines[i].trim();
                        if (line.length < 2 || line[0] !== '{') continue;
                        try { out.push(JSON.parse(line)); } catch (_) {}
                    }
                    return out;
                }

                function extractPostsFromText(text, sourceHint) {
                    if (!text || text.length < 60) return;
                    if (text.indexOf('polaris_ordered_timeline_connection') === -1 &&
                        text.indexOf('user_timeline_graphql_connection') === -1 &&
                        text.indexOf('edge_owner_to_timeline_media') === -1 &&
                        text.indexOf('clips__user__connection') === -1 &&
                        text.indexOf('"code"') === -1 &&
                        text.indexOf('"shortcode"') === -1) return;
                    const payloads = parseJsonPayloads(text);
                    if (payloads.length === 0) return;
                    const batch = [];
                    const seen = new Set();
                    let adSkipped = 0;
                    let ownerSkipped = 0;
                    function pushNode(n, requireExplicitOwner) {
                        if (!n || typeof n !== 'object') return;
                        if (isAdOrSponsored(n)) { adSkipped++; return; }
                        if (!ownerMatchesTarget(n, requireExplicitOwner)) { ownerSkipped++; return; }
                        const sc = n.code || n.shortcode || '';
                        if (!sc || seen.has(sc)) return;
                        seen.add(sc);
                        const isCar = n.media_type === 8 || String(n.__typename || '').indexOf('Carousel') !== -1 || String(n.__typename || '').indexOf('Sidecar') !== -1 || (Array.isArray(n.carousel_media) && n.carousel_media.length > 1);
                        const isVid = n.media_type === 2 || n.is_video === true || String(n.__typename || '').indexOf('Video') !== -1;
                        const img = n.display_uri || n.display_url || (n.image_versions2 && Array.isArray(n.image_versions2.candidates) && n.image_versions2.candidates[0] ? n.image_versions2.candidates[0].url : '') || '';
                        const vid = n.video_url || (Array.isArray(n.video_versions) && n.video_versions[0] ? n.video_versions[0].url : '') || '';
                        const cap = (n.caption && n.caption.text) ? n.caption.text : (n.edge_media_to_caption && n.edge_media_to_caption.edges && n.edge_media_to_caption.edges[0] && n.edge_media_to_caption.edges[0].node ? n.edge_media_to_caption.edges[0].node.text : '');
                        const likes = Number(n.like_count || (n.edge_media_preview_like && n.edge_media_preview_like.count) || 0);
                        const comments = Number(n.comment_count || (n.edge_media_to_comment && n.edge_media_to_comment.count) || 0);
                        const ts = Number(n.taken_at || n.taken_at_timestamp || 0);
                        batch.push({
                            shortcode: sc,
                            mediaType: isCar ? 'carousel' : (isVid ? 'video' : 'image'),
                            displayUrl: img,
                            videoUrl: vid,
                            caption: cap || '',
                            likes: likes,
                            comments: comments,
                            takenAt: ts
                        });
                    }
                    function walk(node) {
                        if (!node || typeof node !== 'object') return;
                        if (Array.isArray(node)) { node.forEach(walk); return; }
                        if (hasNonEmptyValue(node.ad) || hasNonEmptyValue(node.injected) || hasNonEmptyValue(node.explore_story) || node.ad_id) return;
                        const connKeys = [
                            'polaris_ordered_timeline_connection',
                            'xdt_api__v1__feed__user_timeline_graphql_connection',
                            'edge_owner_to_timeline_media',
                            'xdt_api__v1__clips__user__connection_v2'
                        ];
                        for (let ci = 0; ci < connKeys.length; ci++) {
                            const conn = node[connKeys[ci]];
                            if (conn && Array.isArray(conn.edges)) {
                                conn.edges.forEach(function(e) {
                                    const candidate = e && e.node ? (e.node.media || e.node) : null;
                                    if (candidate) pushNode(candidate, false);
                                });
                            }
                        }
                        if (Array.isArray(node.items)) {
                            node.items.forEach(function(it) {
                                const candidate = it && (it.media || it);
                                if (candidate && (candidate.code || candidate.shortcode)) pushNode(candidate, true);
                            });
                        }
                        Object.keys(node).forEach(function(k) {
                            if (k === 'ad' || k === 'ads' || k === 'injected' || k === 'feed_items' || k === 'xdt_api__v1__feed__timeline__connection') return;
                            walk(node[k]);
                        });
                    }
                    for (let pi = 0; pi < payloads.length; pi++) {
                        try { walk(payloads[pi]); } catch (_) {}
                    }
                    if (window.PaginatedPostsBridge) {
                        if (batch.length > 0 || adSkipped > 0 || ownerSkipped > 0) {
                            window.PaginatedPostsBridge.onDebugLog((sourceHint || 'json') + ': accepted=' + batch.length + ' adSkip=' + adSkipped + ' ownerSkip=' + ownerSkipped);
                        }
                        if (batch.length > 0) {
                            window.PaginatedPostsBridge.onPostBatch(JSON.stringify({ status: 'ok', items: batch }));
                        }
                    }
                }

                window.__igExtractPostsFromText = extractPostsFromText;

                const origFetch = window.fetch;
                if (origFetch) {
                    window.fetch = function() {
                        const url = (arguments[0] && typeof arguments[0] === 'string') ? arguments[0] : (arguments[0] && arguments[0].url ? arguments[0].url : '');
                        return origFetch.apply(this, arguments).then(function(resp) {
                            try {
                                if (url.indexOf('feed/timeline') === -1 && url.indexOf('reels_tray') === -1 &&
                                    (url.indexOf('graphql') !== -1 || url.indexOf('feed/user') !== -1 || url.indexOf('clips/user') !== -1 || url.indexOf('web_profile_info') !== -1)) {
                                    resp.clone().text().then(function(t) { extractPostsFromText(t, 'fetch'); }).catch(function(){});
                                }
                            } catch (_) {}
                            return resp;
                        });
                    };
                }

                const origOpen = XMLHttpRequest.prototype.open;
                const origSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open = function(method, url) {
                    this.__igPostUrl = String(url || '');
                    return origOpen.apply(this, arguments);
                };
                XMLHttpRequest.prototype.send = function() {
                    this.addEventListener('load', function() {
                        try {
                            const u = this.__igPostUrl || '';
                            if (u.indexOf('feed/timeline') === -1 && u.indexOf('reels_tray') === -1 &&
                                (u.indexOf('graphql') !== -1 || u.indexOf('feed/user') !== -1 || u.indexOf('clips/user') !== -1 || u.indexOf('web_profile_info') !== -1)) {
                                extractPostsFromText(this.responseText || '', 'xhr');
                            }
                        } catch (_) {}
                    });
                    return origSend.apply(this, arguments);
                };
            })();
            """.trimIndent()
        }

        private fun buildPostsScrollExtractJs(targetUsername: String): String {
            val safeTarget = targetUsername.replace("'", "").trim().trimStart('@').lowercase()
            return """
            (function() {
                try {
                    const TARGET = '$safeTarget';
                    const href = window.location.href || '';
                    const path = (window.location.pathname || '').toLowerCase();
                    if (href.indexOf('/accounts/login') !== -1) {
                        if (window.PaginatedPostsBridge) window.PaginatedPostsBridge.onPostBatch(JSON.stringify({ status: 'login_wall', items: [] }));
                        return;
                    }
                    if (TARGET && path.indexOf('/' + TARGET) !== 0) return;

                    const bodyText = (document.body && document.body.innerText) ? document.body.innerText : '';
                    if (/this account is private|bu hesab gizlidir|это закрытый аккаунт|follow to see their photos/i.test(bodyText)) {
                        if (window.PaginatedPostsBridge) {
                            window.PaginatedPostsBridge.onDebugLog('Detected private account gate in DOM');
                            window.PaginatedPostsBridge.onPostBatch(JSON.stringify({ status: 'private', items: [] }));
                        }
                        return;
                    }
                    if (/no posts yet|hələ paylaşım yoxdur|публикаций пока нет/i.test(bodyText)) {
                        if (window.PaginatedPostsBridge) {
                            window.PaginatedPostsBridge.onDebugLog('Detected empty profile (no posts yet)');
                            window.PaginatedPostsBridge.onPostBatch(JSON.stringify({ status: 'empty', items: [] }));
                        }
                        return;
                    }

                    // Scan embedded SSR JSON scripts once to capture preloaded initial posts
                    if (!window.__igPostsSsrScanned && typeof window.__igExtractPostsFromText === 'function') {
                        window.__igPostsSsrScanned = true;
                        document.querySelectorAll('script[type="application/json"]').forEach(function(s) {
                            const txt = s.textContent || '';
                            if (txt.indexOf('polaris_ordered_timeline_connection') !== -1 ||
                                txt.indexOf('user_timeline_graphql_connection') !== -1 ||
                                txt.indexOf('edge_owner_to_timeline_media') !== -1 ||
                                txt.indexOf('clips__user__connection') !== -1) {
                                window.__igExtractPostsFromText(txt, 'ssr_script');
                            }
                        });
                    }

                    // Dismiss login modal overlay if it blocks scrolling on guest mode
                    try {
                        const closeBtns = document.querySelectorAll('div[role="dialog"] button, svg[aria-label="Close"]');
                        closeBtns.forEach(function(el) {
                            const btn = el.closest('button') || el;
                            if (btn && btn.click) btn.click();
                        });
                    } catch (_) {}

                    const batch = [];
                    const seen = new Set();
                    const selector = 'main a[href*="/p/"], main a[href*="/reel/"], div[role="main"] a[href*="/p/"], div[role="main"] a[href*="/reel/"]';
                    const anchors = document.querySelectorAll(selector);
                    anchors.forEach(function(a) {
                        if (a.closest('aside, nav, header, footer, [role="dialog"]')) return;
                        const h = a.getAttribute('href') || '';
                        const userScoped = h.match(/^\/([A-Za-z0-9._]+)\/(p|reel)\/([A-Za-z0-9_-]+)/i);
                        if (userScoped && TARGET && userScoped[1].toLowerCase() !== TARGET) return;
                        const m = h.match(/\/(p|reel)\/([A-Za-z0-9_-]+)/);
                        if (!m) return;
                        // Only check single-card <article> or the link itself, never the whole profile <section>
                        const ownText = ((a.innerText || '') + ' ' + (a.getAttribute('aria-label') || '')).trim();
                        if (/\b(sponsored|reklam|реклама)\b/i.test(ownText)) return;
                        const singleArticle = a.closest('article');
                        if (singleArticle && singleArticle.querySelectorAll('a[href*="/p/"], a[href*="/reel/"]').length <= 2) {
                            const artText = singleArticle.innerText || '';
                            if (/\b(sponsored|reklam|реклама)\b/i.test(artText)) return;
                        }
                        const sc = m[2];
                        if (seen.has(sc)) return;
                        seen.add(sc);
                        const img = a.querySelector('img');
                        const src = img ? (img.currentSrc || img.src || '') : '';
                        const alt = img ? (img.alt || '') : '';
                        const isVid = h.indexOf('/reel/') !== -1 || a.querySelector('svg[aria-label*="Video"], svg[aria-label*="Reel"], svg[aria-label*="Clip"]') !== null;
                        const isCar = a.querySelector('svg[aria-label*="Carousel"]') !== null;
                        batch.push({
                            shortcode: sc,
                            mediaType: isCar ? 'carousel' : (isVid ? 'video' : 'image'),
                            displayUrl: src,
                            videoUrl: '',
                            caption: alt,
                            likes: 0,
                            comments: 0,
                            takenAt: 0
                        });
                    });
                    if (!window.__igDomDiagLogged && window.PaginatedPostsBridge) {
                        window.__igDomDiagLogged = true;
                        window.PaginatedPostsBridge.onDebugLog('dom_scan: path=' + path + ' anchors=' + anchors.length + ' accepted=' + batch.length);
                    }
                    if (batch.length > 0 && window.PaginatedPostsBridge) {
                        window.PaginatedPostsBridge.onPostBatch(JSON.stringify({ status: 'ok', items: batch }));
                    }
                    window.scrollTo(0, document.body.scrollHeight);
                } catch (_) {}
            })();
            """.trimIndent()
        }

        private fun buildStoryNetworkHookJs(
            expectedUsername: String,
            expectedUserId: String,
            highlightId: String
        ): String {
            val safeUser = expectedUsername.replace("'", "").trim().trimStart('@').lowercase()
            val safeUid = expectedUserId.replace("'", "").trim()
            val isHighlight = highlightId.startsWith("highlight:")
            val hlNum = if (isHighlight) highlightId.removePrefix("highlight:").replace("'", "").trim() else ""
            return """
            (function() {
                if (window.__igStoryHookInstalled) return;
                window.__igStoryHookInstalled = true;
                const EXP_USER = '$safeUser';
                const EXP_UID = '$safeUid';
                const IS_HL = ${if (isHighlight) "true" else "false"};
                const HL_NUM = '$hlNum';

                function isAdItem(it) {
                    if (!it || typeof it !== 'object') return true;
                    return !!(it.ad_id || it.fb_ad_id || it.is_ad === true || it.is_sponsored === true || it.injected);
                }

                function matchesTargetReel(reelNode) {
                    if (!reelNode || typeof reelNode !== 'object') return false;
                    const rid = String(reelNode.id || reelNode.pk || '');
                    if (IS_HL) {
                        if (HL_NUM && (rid === ('highlight:' + HL_NUM) || rid === HL_NUM || rid.indexOf(HL_NUM) !== -1)) return true;
                        if (reelNode.reel_type === 'highlight_reel' && (!HL_NUM || rid.indexOf(HL_NUM) !== -1)) return true;
                        return false;
                    }
                    // Active story mode: reject highlight reels and unrelated users
                    if (rid.indexOf('highlight:') === 0 || reelNode.reel_type === 'highlight_reel') return false;
                    const u = reelNode.user || reelNode.owner || null;
                    const uname = (u && u.username) ? String(u.username).trim().toLowerCase() : '';
                    const uid = String((u && (u.pk || u.id)) || rid || '');
                    if (EXP_USER && uname) {
                        return uname === EXP_USER;
                    }
                    if (EXP_UID && uid) {
                        return uid === EXP_UID;
                    }
                    return false;
                }

                function itemMatchesTarget(it) {
                    if (IS_HL) return true;
                    const u = it.user || it.owner || null;
                    const uname = (u && u.username) ? String(u.username).trim().toLowerCase() : '';
                    const uid = String((u && (u.pk || u.id)) || '');
                    if (EXP_USER && uname) return uname === EXP_USER;
                    if (EXP_UID && uid) return uid === EXP_UID;
                    return false;
                }

                function parsePayloads(raw) {
                    const cleaned = String(raw || '').replace(/^\s*for\s*\(\s*;\s*;\s*\)\s*;\s*/, '').trim();
                    if (!cleaned) return [];
                    try { return [JSON.parse(cleaned)]; } catch (_) {}
                    const out = [];
                    cleaned.split(/\r?\n/).forEach(function(line) {
                        const l = line.trim();
                        if (l.length > 2 && l[0] === '{') {
                            try { out.push(JSON.parse(l)); } catch (_) {}
                        }
                    });
                    return out;
                }

                function extractItemsFromJsonText(text, endpoint) {
                    if (!text || text.length < 40) return;
                    if (endpoint && (endpoint.indexOf('feed/timeline') !== -1 || endpoint.indexOf('reels_tray') !== -1)) return;
                    if (text.indexOf('video_versions') === -1 &&
                        text.indexOf('image_versions2') === -1 &&
                        text.indexOf('reels_media') === -1 &&
                        text.indexOf('display_url') === -1) return;
                    try {
                        const payloads = parsePayloads(text);
                        if (!payloads.length) return;
                        const found = [];
                        const seen = new Set();
                        let skippedForeign = 0;

                        function pushItem(it) {
                            if (!it || typeof it !== 'object' || isAdItem(it)) return;
                            const pk = String(it.pk || it.id || '');
                            const vid = (Array.isArray(it.video_versions) && it.video_versions[0] && it.video_versions[0].url) ? it.video_versions[0].url
                                : (Array.isArray(it.video_resources) && it.video_resources[0] && it.video_resources[0].src) ? it.video_resources[0].src
                                : (it.video_url || '');
                            const img = (it.image_versions2 && Array.isArray(it.image_versions2.candidates) && it.image_versions2.candidates[0] && it.image_versions2.candidates[0].url) ? it.image_versions2.candidates[0].url
                                : (it.display_url || it.display_uri || '');
                            const isVid = !!vid || it.media_type === 2 || it.is_video === true;
                            const url = isVid && vid ? vid : img;
                            if (!url) return;
                            const key = pk || url;
                            if (seen.has(key)) return;
                            seen.add(key);
                            found.push({
                                id: pk || ('item_' + found.length),
                                type: isVid ? 'video' : 'image',
                                url: url,
                                takenAt: Number(it.taken_at || it.taken_at_timestamp || 0)
                            });
                        }

                        function walk(node) {
                            if (!node || typeof node !== 'object') return;
                            if (Array.isArray(node)) { node.forEach(walk); return; }
                            const conn = node.xdt_api__v1__feed__reels_media__connection;
                            if (conn && Array.isArray(conn.edges)) {
                                conn.edges.forEach(function(e) {
                                    const n = e && e.node;
                                    if (n && Array.isArray(n.items)) {
                                        if (matchesTargetReel(n)) {
                                            n.items.forEach(pushItem);
                                        } else {
                                            n.items.forEach(function(it) {
                                                if (it && typeof it === 'object' && itemMatchesTarget(it)) pushItem(it);
                                            });
                                        }
                                    }
                                });
                            }
                            if (Array.isArray(node.items)) {
                                if (matchesTargetReel(node)) {
                                    node.items.forEach(pushItem);
                                } else {
                                    let anyMatched = false;
                                    node.items.forEach(function(it) {
                                        if (it && typeof it === 'object' && itemMatchesTarget(it)) {
                                            anyMatched = true;
                                            pushItem(it);
                                        }
                                    });
                                    if (!anyMatched && node.items.length > 0) skippedForeign += node.items.length;
                                }
                            }
                            Object.keys(node).forEach(function(k) {
                                if (k === 'feed_items' || k === 'xdt_api__v1__feed__timeline__connection') return;
                                walk(node[k]);
                            });
                        }
                        payloads.forEach(function(p) { try { walk(p); } catch (_) {} });
                        if (found.length > 0 && window.StoryBridge) {
                            window.StoryBridge.onDebugLog('Intercepted ' + found.length + ' target item(s) (foreignSkip=' + skippedForeign + ') from ' + endpoint);
                            window.StoryBridge.onStoryPayload(JSON.stringify({ status: 'ok', source: 'network_json', items: found }));
                        } else if (skippedForeign > 0 && window.StoryBridge) {
                            window.StoryBridge.onDebugLog('Rejected ' + skippedForeign + ' unrelated story item(s) from ' + endpoint);
                        }
                    } catch (_) {}
                }

                window.__igExtractStoryJson = extractItemsFromJsonText;

                const origFetch = window.fetch;
                if (origFetch) {
                    window.fetch = function() {
                        const url = (arguments[0] && typeof arguments[0] === 'string') ? arguments[0] : (arguments[0] && arguments[0].url ? arguments[0].url : '');
                        return origFetch.apply(this, arguments).then(function(resp) {
                            try {
                                if (url.indexOf('reels_tray') === -1 && url.indexOf('feed/timeline') === -1 &&
                                    (url.indexOf('graphql') !== -1 || url.indexOf('reels_media') !== -1 || url.indexOf('story') !== -1 || url.indexOf('stories') !== -1 || url.indexOf('highlight') !== -1)) {
                                    resp.clone().text().then(function(t) { extractItemsFromJsonText(t, url.slice(0, 80)); }).catch(function(){});
                                }
                            } catch (_) {}
                            return resp;
                        });
                    };
                }

                const origOpen = XMLHttpRequest.prototype.open;
                const origSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open = function(method, url) {
                    this.__igUrl = String(url || '');
                    return origOpen.apply(this, arguments);
                };
                XMLHttpRequest.prototype.send = function() {
                    this.addEventListener('load', function() {
                        try {
                            const u = this.__igUrl || '';
                            if (u.indexOf('reels_tray') === -1 && u.indexOf('feed/timeline') === -1 &&
                                (u.indexOf('graphql') !== -1 || u.indexOf('reels_media') !== -1 || u.indexOf('story') !== -1 || u.indexOf('stories') !== -1 || u.indexOf('highlight') !== -1)) {
                                extractItemsFromJsonText(this.responseText || '', u.slice(0, 80));
                            }
                        } catch (_) {}
                    });
                    return origSend.apply(this, arguments);
                };
            })();
            """.trimIndent()
        }

        private fun buildStoryExtractJs(
            expectedUsername: String,
            expectedUserId: String,
            highlightId: String
        ): String {
            val safeUser = expectedUsername.replace("'", "").trim().trimStart('@').lowercase()
            val isHighlight = highlightId.startsWith("highlight:")
            val hlNum = if (isHighlight) highlightId.removePrefix("highlight:").replace("'", "").trim() else ""
            return """
            (function() {
                try {
                    const EXP_USER = '$safeUser';
                    const IS_HL = ${if (isHighlight) "true" else "false"};
                    const HL_NUM = '$hlNum';
                    const href = window.location.href || '';
                    const path = (window.location.pathname || '').toLowerCase();
                    if (href.indexOf('/accounts/login') !== -1) {
                        if (window.StoryBridge) window.StoryBridge.onStoryPayload(JSON.stringify({ status: 'login_wall', items: [] }));
                        return;
                    }
                    const bodyText = (document.body && document.body.innerText) ? document.body.innerText : '';
                    if (/this account is private|bu hesab gizlidir|это закрытый аккаунт/i.test(bodyText)) {
                        if (window.StoryBridge) window.StoryBridge.onStoryPayload(JSON.stringify({ status: 'private', items: [] }));
                        return;
                    }
                    // Verify we are still on the target story/highlight URL; if redirected away -> no active story
                    if (!IS_HL) {
                        if (path.indexOf('/stories/') !== 0 || (EXP_USER && path.indexOf('/stories/' + EXP_USER) !== 0)) {
                            if (window.StoryBridge) window.StoryBridge.onStoryPayload(JSON.stringify({ status: 'no_story', items: [] }));
                            return;
                        }
                    } else if (HL_NUM && path.indexOf('/stories/highlights/' + HL_NUM) !== 0 && path.indexOf('/stories/') !== 0) {
                        return;
                    }

                    // Click "View story" / cookie consent buttons if Instagram shows an interstitial gate
                    try {
                        const buttons = document.querySelectorAll('button, div[role="button"]');
                        for (let i = 0; i < buttons.length; i++) {
                            const txt = (buttons[i].innerText || '').trim().toLowerCase();
                            if (txt === 'view story' || txt === 'watch story' || txt === 'continue' ||
                                txt === 'allow all cookies' || txt === 'decline optional cookies' ||
                                txt.indexOf('view story') !== -1) {
                                buttons[i].click();
                                break;
                            }
                        }
                    } catch (_) {}

                    // 1. Scan embedded JSON scripts using the strict ownership-filtered extractor
                    if (typeof window.__igExtractStoryJson === 'function') {
                        document.querySelectorAll('script[type="application/json"]').forEach(function(s) {
                            const txt = s.textContent || '';
                            if (txt.indexOf('reels_media') !== -1 || txt.indexOf('video_versions') !== -1 || txt.indexOf('image_versions2') !== -1) {
                                window.__igExtractStoryJson(txt, 'ssr_script');
                            }
                        });
                    }

                    // 2. Scan rendered <video> and story <img> elements ONLY while URL matches target story/highlight
                    const seen = new Set();
                    const domItems = [];
                    document.querySelectorAll('video').forEach(function(v) {
                        const src = v.currentSrc || v.src || (v.querySelector('source') ? v.querySelector('source').src : '');
                        if (src && src.indexOf('http') === 0 && !seen.has(src)) {
                            seen.add(src);
                            domItems.push({ id: 'dom_v_' + domItems.length, type: 'video', url: src, takenAt: Math.floor(Date.now() / 1000) });
                        }
                    });
                    document.querySelectorAll('section img, main img').forEach(function(img) {
                        const src = img.currentSrc || img.src || '';
                        const rect = img.getBoundingClientRect();
                        if (!src || src.indexOf('http') !== 0) return;
                        if (src.indexOf('s150x150') !== -1 || src.indexOf('static.cdninstagram.com') !== -1) return;
                        if (rect.width < 180 || rect.height < 240) return;
                        if (!seen.has(src)) {
                            seen.add(src);
                            domItems.push({ id: 'dom_i_' + domItems.length, type: 'image', url: src, takenAt: Math.floor(Date.now() / 1000) });
                        }
                    });
                    if (domItems.length > 0 && window.StoryBridge) {
                        window.StoryBridge.onStoryPayload(JSON.stringify({ status: 'ok', source: 'dom_media', items: domItems }));
                    }
                } catch (e) {
                    if (window.StoryBridge) window.StoryBridge.onDebugLog('extract error: ' + String(e));
                }
            })();
            """.trimIndent()
        }

        private fun buildExtractionJs(targetUsername: String): String {
            val safeTarget = targetUsername.replace("'", "").trim().trimStart('@').lowercase()
            return """
            (function() {
                try {
                    const TARGET = '$safeTarget';
                    const hrefNow = window.location.href || '';
                    const pathNow = (window.location.pathname || '').toLowerCase();
                    if (hrefNow.includes('/accounts/login')) {
                        if (window.AndroidBridge) {
                            window.AndroidBridge.onExtractionResult(JSON.stringify({ status: 'login_wall', items: [] }));
                        }
                        return;
                    }
                    if (TARGET && pathNow.indexOf('/' + TARGET) !== 0) {
                        if (window.AndroidBridge) {
                            window.AndroidBridge.onExtractionResult(JSON.stringify({ status: 'pending', items: [] }));
                        }
                        return;
                    }
                    const bodyText = (document.body && document.body.innerText) ? document.body.innerText : '';
                    if (/this account is private/i.test(bodyText) || /bu hesab gizlidir/i.test(bodyText)) {
                        if (window.AndroidBridge) {
                            window.AndroidBridge.onExtractionResult(JSON.stringify({ status: 'private', items: [] }));
                        }
                        return;
                    }
                    if (/no posts yet|hələ paylaşım yoxdur|публикаций пока нет/i.test(bodyText)) {
                        if (window.AndroidBridge) {
                            window.AndroidBridge.onExtractionResult(JSON.stringify({ status: 'ok', items: [] }));
                        }
                        return;
                    }
                    const items = [];
                    const seen = new Set();

                    // 1. Parse embedded SSR Relay JSON scripts (polaris_ordered_timeline_connection)
                    try {
                        const scripts = document.querySelectorAll('script[type="application/json"]');
                        function walkJson(node) {
                            if (!node || typeof node !== 'object') return;
                            if (Array.isArray(node)) { node.forEach(walkJson); return; }
                            if (node.ad || node.injected || node.ad_id) return;
                            const conn = node.polaris_ordered_timeline_connection || node.edge_owner_to_timeline_media;
                            if (conn && Array.isArray(conn.edges)) {
                                conn.edges.forEach(function(e) {
                                    const n = e && e.node;
                                    if (!n || n.ad_id || n.is_ad || n.injected || n.ad_action || String(n.product_type || '').toLowerCase() === 'ad') return;
                                    const u = n.user || n.owner || null;
                                    const ownerName = u && u.username ? String(u.username).trim().toLowerCase() : '';
                                    if (ownerName && TARGET && ownerName !== TARGET) {
                                        const isCo = Array.isArray(n.coauthor_producers) && n.coauthor_producers.some(function(c) { return c && c.username && String(c.username).toLowerCase() === TARGET; });
                                        if (!isCo) return;
                                    }
                                    const sc = n.code || n.shortcode || '';
                                    if (!sc || seen.has(sc)) return;
                                    seen.add(sc);
                                    const isVid = n.media_type === 2 || n.is_video === true || String(n.__typename || '').indexOf('Video') !== -1;
                                    const cap = (n.caption && n.caption.text) ? n.caption.text : (n.accessibility_caption || '');
                                    items.push({
                                        shortcode: sc,
                                        displayUrl: n.display_uri || n.display_url || '',
                                        caption: cap,
                                        isVideo: isVid
                                    });
                                });
                            }
                            Object.keys(node).forEach(function(k) { walkJson(node[k]); });
                        }
                        scripts.forEach(function(s) {
                            const txt = s.textContent || '';
                            if (txt.indexOf('polaris_ordered_timeline_connection') !== -1 || txt.indexOf('edge_owner_to_timeline_media') !== -1) {
                                try { walkJson(JSON.parse(txt)); } catch (_) {}
                            }
                        });
                    } catch (_) {}

                    // 2. Also scan rendered DOM anchor links inside profile main container
                    const links = document.querySelectorAll('main a[href*="/p/"], main a[href*="/reel/"], div[role="main"] a[href*="/p/"], div[role="main"] a[href*="/reel/"]');
                    links.forEach(function(a) {
                        if (a.closest('aside, nav, header, footer, [role="dialog"]')) return;
                        const href = a.getAttribute('href') || '';
                        const userScoped = href.match(/^\/([A-Za-z0-9._]+)\/(p|reel)\/([A-Za-z0-9_-]+)/i);
                        if (userScoped && TARGET && userScoped[1].toLowerCase() !== TARGET) return;
                        const m = href.match(/\/(p|reel)\/([A-Za-z0-9_-]+)/);
                        if (!m) return;
                        const ownText = ((a.innerText || '') + ' ' + (a.getAttribute('aria-label') || '')).trim();
                        if (/\b(sponsored|reklam|реклама)\b/i.test(ownText)) return;
                        const singleArticle = a.closest('article');
                        if (singleArticle && singleArticle.querySelectorAll('a[href*="/p/"], a[href*="/reel/"]').length <= 2) {
                            const artText = singleArticle.innerText || '';
                            if (/\b(sponsored|reklam|реклама)\b/i.test(artText)) return;
                        }
                        const sc = m[2];
                        if (seen.has(sc)) return;
                        seen.add(sc);
                        const img = a.querySelector('img');
                        let src = '';
                        if (img) {
                            src = img.currentSrc || img.src || img.getAttribute('src') || '';
                            if (!src && img.srcset) {
                                const parts = img.srcset.split(',');
                                if (parts.length > 0) {
                                    src = parts[parts.length - 1].trim().split(' ')[0];
                                }
                            }
                        }
                        const alt = img ? (img.alt || '') : '';
                        const isVideo = href.includes('/reel/') ||
                            a.querySelector('svg[aria-label*="Video"], svg[aria-label*="Reel"], svg[aria-label*="Clip"]') !== null;
                        items.push({
                            shortcode: sc,
                            displayUrl: src,
                            caption: alt,
                            isVideo: isVideo
                        });
                    });
                    const status = items.length > 0 ? 'ok' : 'pending';
                    if (window.AndroidBridge) {
                        window.AndroidBridge.onExtractionResult(JSON.stringify({ status: status, items: items }));
                    }
                } catch (e) {
                    if (window.AndroidBridge) {
                        window.AndroidBridge.onExtractionResult(JSON.stringify({ status: 'error', error: String(e), items: [] }));
                    }
                }
            })();
            """.trimIndent()
        }

        private val COMMENTS_NETWORK_HOOK_JS = """
            (function() {
                if (window.__igCommentsHookInstalled) return;
                window.__igCommentsHookInstalled = true;

                function pushNode(out, seen, node, fallbackParentId) {
                    if (!node || typeof node !== 'object') return;
                    const id = String(node.pk || node.id || '');
                    const txt = typeof node.text === 'string' ? node.text : '';
                    const user = node.user || node.owner || null;
                    const uname = user && user.username ? String(user.username) : '';
                    if (!id || (!txt && !uname)) return;
                    if (!seen.has(id)) {
                        seen.add(id);
                        const parentId = node.parent_comment_id
                            ? String(node.parent_comment_id)
                            : (fallbackParentId || '');
                        const likes = Number(
                            node.comment_like_count !== undefined
                                ? node.comment_like_count
                                : (node.edge_liked_by && node.edge_liked_by.count !== undefined ? node.edge_liked_by.count : 0)
                        ) || 0;
                        const replyCnt = Number(
                            node.child_comment_count !== undefined
                                ? node.child_comment_count
                                : (node.edge_threaded_comments && node.edge_threaded_comments.count !== undefined ? node.edge_threaded_comments.count : 0)
                        ) || 0;
                        const created = Number(node.created_at_utc || node.created_at || 0) || 0;
                        let gifId = node.gif_media_id ? String(node.gif_media_id) : '';
                        let mediaUrl = '';
                        let previewUrl = '';
                        let mediaType = '';
                        let mediaTitle = '';
                        let mediaW = 0;
                        let mediaH = 0;
                        const giphy = node.giphy_media_info || node.giphy_media || null;
                        if (giphy && typeof giphy === 'object') {
                            mediaType = 'gif';
                            if (!gifId && giphy.id) gifId = String(giphy.id);
                            mediaTitle = String(giphy.title || giphy.username || '');
                            const imgs = giphy.images || {};
                            const keys = ['fixed_height', 'fixed_width', 'downsized_medium', 'downsized', 'original', 'preview_gif'];
                            for (let i = 0; i < keys.length; i++) {
                                const v = imgs[keys[i]];
                                if (v && (v.url || v.webp)) {
                                    mediaUrl = String(v.url || v.webp);
                                    mediaW = Number(v.width || 0) || 0;
                                    mediaH = Number(v.height || 0) || 0;
                                    break;
                                }
                            }
                            const stillKeys = ['fixed_height_still', 'fixed_width_still', 'original_still', '480w_still'];
                            for (let i = 0; i < stillKeys.length; i++) {
                                const v = imgs[stillKeys[i]];
                                if (v && v.url) { previewUrl = String(v.url); break; }
                            }
                            if (!mediaUrl && (giphy.url || giphy.gif_url)) {
                                mediaUrl = String(giphy.url || giphy.gif_url);
                            }
                        }
                        if (gifId && !mediaUrl) {
                            mediaType = 'gif';
                            mediaUrl = 'https://media.giphy.com/media/' + gifId + '/giphy.gif';
                        }
                        if (gifId && !previewUrl) {
                            previewUrl = 'https://media.giphy.com/media/' + gifId + '/200_s.gif';
                        }
                        out.push({
                            id: id,
                            parentCommentId: parentId,
                            authorUsername: uname,
                            authorId: user ? String(user.pk || user.id || '') : '',
                            authorFullName: user && user.full_name ? String(user.full_name) : '',
                            authorAvatarUrl: user && user.profile_pic_url ? String(user.profile_pic_url) : '',
                            isVerified: !!(user && user.is_verified),
                            text: txt,
                            likeCount: likes,
                            replyCount: replyCnt,
                            createdAt: created,
                            hasGifOrMedia: !!(mediaUrl || node.giphy_media_info || node.gif_media_id),
                            gifId: gifId,
                            mediaAttachmentType: mediaType,
                            mediaAttachmentUrl: mediaUrl,
                            mediaPreviewUrl: previewUrl || mediaUrl,
                            mediaWidth: mediaW,
                            mediaHeight: mediaH,
                            mediaTitle: mediaTitle
                        });
                    }
                    // Extract inline preview_child_comments / child_comments / edge_threaded_comments
                    const previewChildren = node.preview_child_comments || node.child_comments;
                    if (Array.isArray(previewChildren)) {
                        previewChildren.forEach(function(ch) { pushNode(out, seen, ch, id); });
                    }
                    if (node.edge_threaded_comments && Array.isArray(node.edge_threaded_comments.edges)) {
                        node.edge_threaded_comments.edges.forEach(function(e) {
                            if (e && e.node) pushNode(out, seen, e.node, id);
                        });
                    }
                }

                function parseCommentsJson(text, urlHint) {
                    if (!text || text.length < 30) return;
                    const cleaned = String(text).replace(/^\s*for\s*\(\s*;\s*;\s*\)\s*;\s*/, '').trim();
                    if (cleaned.indexOf('comment_like_count') === -1 &&
                        cleaned.indexOf('child_comment_count') === -1 &&
                        cleaned.indexOf('child_comments') === -1 &&
                        cleaned.indexOf('edge_media_to_parent_comment') === -1 &&
                        cleaned.indexOf('edge_media_preview_comment') === -1 &&
                        cleaned.indexOf('edge_threaded_comments') === -1 &&
                        cleaned.indexOf('xdt_shortcode_media') === -1 &&
                        cleaned.indexOf('comments__connection') === -1) return;
                    try {
                        const root = JSON.parse(cleaned);
                        const out = [];
                        const seen = new Set();
                        let urlParent = '';
                        const pm = String(urlHint || '').match(/comments\/(\d+)\/child_comments/);
                        if (pm) urlParent = pm[1];

                        function walk(n, inheritedParent) {
                            if (!n || typeof n !== 'object') return;
                            if (Array.isArray(n)) { n.forEach(function(x) { walk(x, inheritedParent); }); return; }

                            if (Array.isArray(n.comments)) {
                                n.comments.forEach(function(c) { pushNode(out, seen, c, inheritedParent); });
                            }
                            if (Array.isArray(n.child_comments)) {
                                const p = n.parent_comment && (n.parent_comment.pk || n.parent_comment.id)
                                    ? String(n.parent_comment.pk || n.parent_comment.id)
                                    : (n.pk || n.id ? String(n.pk || n.id) : (urlParent || inheritedParent));
                                n.child_comments.forEach(function(c) { pushNode(out, seen, c, p); });
                            }
                            const connKeys = [
                                'xdt_api__v1__media__media_id__comments__connection',
                                'xdt_api__v1__media__media_id__comments__parent_comment_id__child_comments__connection',
                                'edge_media_to_parent_comment',
                                'edge_media_to_comment',
                                'edge_media_preview_comment'
                            ];
                            connKeys.forEach(function(k) {
                                const c = n[k];
                                if (c && Array.isArray(c.edges)) {
                                    c.edges.forEach(function(e) {
                                        if (e && e.node) pushNode(out, seen, e.node, inheritedParent);
                                    });
                                }
                            });
                            Object.keys(n).forEach(function(k) { walk(n[k], inheritedParent); });
                        }
                        walk(root, urlParent);
                        if (out.length > 0 && window.CommentsBridge) {
                            window.__igCommentsFoundCount = (window.__igCommentsFoundCount || 0) + out.length;
                            if (window.CommentsBridge.onDiagnostic) {
                                window.CommentsBridge.onDiagnostic('hook_captured ' + out.length + ' from ' + String(urlHint || '').slice(0, 80));
                            }
                            window.CommentsBridge.onCommentBatch(JSON.stringify({ status: 'ok', items: out }));
                        }
                    } catch (_) {}
                }

                const origFetch = window.fetch;
                if (origFetch) {
                    window.fetch = function() {
                        const url = (arguments[0] && typeof arguments[0] === 'string') ? arguments[0] : (arguments[0] && arguments[0].url ? arguments[0].url : '');
                        return origFetch.apply(this, arguments).then(function(resp) {
                            try {
                                if (url.indexOf('graphql') !== -1 || url.indexOf('comments') !== -1 || url.indexOf('/api/v1/media/') !== -1) {
                                    resp.clone().text().then(function(t) { parseCommentsJson(t, url); }).catch(function(){});
                                }
                            } catch (_) {}
                            return resp;
                        });
                    };
                }

                const origOpen = XMLHttpRequest.prototype.open;
                const origSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open = function(method, url) {
                    this.__igUrl = String(url || '');
                    return origOpen.apply(this, arguments);
                };
                XMLHttpRequest.prototype.send = function() {
                    this.addEventListener('load', function() {
                        try {
                            const u = this.__igUrl || '';
                            if (u.indexOf('graphql') !== -1 || u.indexOf('comments') !== -1 || u.indexOf('/api/v1/media/') !== -1) {
                                parseCommentsJson(this.responseText || '', u);
                            }
                        } catch (_) {}
                    });
                    return origSend.apply(this, arguments);
                };
            })();
        """.trimIndent()

        private val COMMENTS_SCROLL_AND_EXPAND_JS = """
            (function() {
                try {
                    window.__igExpandTick = (window.__igExpandTick || 0) + 1;
                    const href = window.location.href || '';
                    if (href.indexOf('/accounts/login') !== -1) {
                        if (window.CommentsBridge) window.CommentsBridge.onCommentBatch(JSON.stringify({ status: 'login_wall', items: [] }));
                        return;
                    }

                    // Auto-dismiss cookie consent & guest login popups
                    try {
                        const dismissBtns = document.querySelectorAll('button, div[role="button"]');
                        for (let i = 0; i < dismissBtns.length; i++) {
                            const b = dismissBtns[i];
                            if (b.__igDismissed) continue;
                            const txt = ((b.innerText || '') + ' ' + (b.getAttribute('aria-label') || '')).trim().toLowerCase();
                            const inDialog = !!b.closest('div[role="dialog"]');
                            if (txt === 'allow all cookies' || txt === 'only allow essential cookies' ||
                                txt === 'decline optional cookies' || txt === 'accept all' ||
                                (inDialog && (txt === 'not now' || txt === 'close' || txt === 'bağla' || txt === 'indi yox'))) {
                                b.__igDismissed = true;
                                b.click();
                                if (window.CommentsBridge && window.CommentsBridge.onDiagnostic) {
                                    window.CommentsBridge.onDiagnostic('dismissed_modal: ' + txt.slice(0, 40));
                                }
                            }
                        }
                    } catch (_) {}

                    // Parse embedded SSR JSON scripts once
                    if (!window.__igCommentsSsrScanned) {
                        window.__igCommentsSsrScanned = true;
                        document.querySelectorAll('script[type="application/json"]').forEach(function(s) {
                            const txt = s.textContent || '';
                            if (txt.indexOf('comments__connection') !== -1 ||
                                txt.indexOf('edge_media_to_parent_comment') !== -1 ||
                                txt.indexOf('edge_media_preview_comment') !== -1 ||
                                txt.indexOf('xdt_shortcode_media') !== -1 ||
                                txt.indexOf('comment_like_count') !== -1) {
                                try {
                                    const root = JSON.parse(txt);
                                    const out = [];
                                    const seen = new Set();
                                    function addNode(node, parentId) {
                                        if (!node || typeof node !== 'object') return;
                                        const id = String(node.pk || node.id || '');
                                        const t = typeof node.text === 'string' ? node.text : '';
                                        const u = node.user || node.owner || null;
                                        const un = u && u.username ? String(u.username) : '';
                                        if (!id || (!t && !un) || seen.has(id)) return;
                                        seen.add(id);
                                        let gifId = node.gif_media_id ? String(node.gif_media_id) : '';
                                        let mediaUrl = '';
                                        let previewUrl = '';
                                        let mediaType = '';
                                        let mediaTitle = '';
                                        let mediaW = 0;
                                        let mediaH = 0;
                                        const giphy = node.giphy_media_info || node.giphy_media || null;
                                        if (giphy && typeof giphy === 'object') {
                                            mediaType = 'gif';
                                            if (!gifId && giphy.id) gifId = String(giphy.id);
                                            mediaTitle = String(giphy.title || giphy.username || '');
                                            const imgs = giphy.images || {};
                                            ['fixed_height', 'fixed_width', 'downsized_medium', 'downsized', 'original', 'preview_gif'].some(function(k) {
                                                const v = imgs[k];
                                                if (v && (v.url || v.webp)) {
                                                    mediaUrl = String(v.url || v.webp);
                                                    mediaW = Number(v.width || 0) || 0;
                                                    mediaH = Number(v.height || 0) || 0;
                                                    return true;
                                                }
                                                return false;
                                            });
                                            ['fixed_height_still', 'fixed_width_still', 'original_still'].some(function(k) {
                                                const v = imgs[k];
                                                if (v && v.url) { previewUrl = String(v.url); return true; }
                                                return false;
                                            });
                                        }
                                        if (gifId && !mediaUrl) {
                                            mediaType = 'gif';
                                            mediaUrl = 'https://media.giphy.com/media/' + gifId + '/giphy.gif';
                                        }
                                        if (gifId && !previewUrl) {
                                            previewUrl = 'https://media.giphy.com/media/' + gifId + '/200_s.gif';
                                        }
                                        out.push({
                                            id: id,
                                            parentCommentId: node.parent_comment_id ? String(node.parent_comment_id) : (parentId || ''),
                                            authorUsername: un,
                                            authorId: u ? String(u.pk || u.id || '') : '',
                                            authorFullName: u && u.full_name ? String(u.full_name) : '',
                                            authorAvatarUrl: u && u.profile_pic_url ? String(u.profile_pic_url) : '',
                                            isVerified: !!(u && u.is_verified),
                                            text: t,
                                            likeCount: Number(node.comment_like_count || (node.edge_liked_by && node.edge_liked_by.count) || 0) || 0,
                                            replyCount: Number(node.child_comment_count || (node.edge_threaded_comments && node.edge_threaded_comments.count) || 0) || 0,
                                            createdAt: Number(node.created_at_utc || node.created_at || 0) || 0,
                                            hasGifOrMedia: !!(mediaUrl || node.giphy_media_info || node.gif_media_id),
                                            gifId: gifId,
                                            mediaAttachmentType: mediaType,
                                            mediaAttachmentUrl: mediaUrl,
                                            mediaPreviewUrl: previewUrl || mediaUrl,
                                            mediaWidth: mediaW,
                                            mediaHeight: mediaH,
                                            mediaTitle: mediaTitle
                                        });
                                        (node.preview_child_comments || node.child_comments || []).forEach(function(ch) { addNode(ch, id); });
                                        if (node.edge_threaded_comments && Array.isArray(node.edge_threaded_comments.edges)) {
                                            node.edge_threaded_comments.edges.forEach(function(e) { if (e && e.node) addNode(e.node, id); });
                                        }
                                    }
                                    function walk(n) {
                                        if (!n || typeof n !== 'object') return;
                                        if (Array.isArray(n)) { n.forEach(walk); return; }
                                        ['xdt_api__v1__media__media_id__comments__connection', 'edge_media_to_parent_comment', 'edge_media_to_comment', 'edge_media_preview_comment'].forEach(function(k) {
                                            if (n[k] && Array.isArray(n[k].edges)) {
                                                n[k].edges.forEach(function(e) { if (e && e.node) addNode(e.node, ''); });
                                            }
                                        });
                                        Object.keys(n).forEach(function(k) { walk(n[k]); });
                                    }
                                    walk(root);
                                    if (out.length > 0 && window.CommentsBridge) {
                                        window.__igCommentsFoundCount = (window.__igCommentsFoundCount || 0) + out.length;
                                        if (window.CommentsBridge.onDiagnostic) {
                                            window.CommentsBridge.onDiagnostic('ssr_captured ' + out.length);
                                        }
                                        window.CommentsBridge.onCommentBatch(JSON.stringify({ status: 'ok', items: out }));
                                    }
                                } catch (_) {}
                            }
                        });
                    }

                    // Click "Load more comments" or "View replies" buttons (up to 4 clicks per tick)
                    let clicks = 0;
                    const btns = document.querySelectorAll('button, div[role="button"], span[role="button"]');
                    for (let i = 0; i < btns.length && clicks < 4; i++) {
                        const b = btns[i];
                        if (b.__igClicked) continue;
                        const label = ((b.innerText || '') + ' ' + (b.getAttribute('aria-label') || '')).trim().toLowerCase();
                        if (label.indexOf('view replies') !== -1 ||
                            (label.indexOf('view all') !== -1 && label.indexOf('repl') !== -1) ||
                            label.indexOf('load more comments') !== -1 ||
                            label.indexOf('view all comments') !== -1 ||
                            label.indexOf('cavabları göstər') !== -1 ||
                            label.indexOf('daha çox şərh') !== -1) {
                            b.__igClicked = true;
                            b.click();
                            clicks++;
                        }
                    }

                    // DOM fallback comment extractor if network/SSR hooks yielded nothing by tick 2+
                    if ((window.__igCommentsFoundCount || 0) === 0 && window.__igExpandTick >= 2) {
                        const domItems = [];
                        const domSeen = new Set();
                        const reserved = new Set(['p', 'reel', 'reels', 'explore', 'accounts', 'direct', 'stories', 'tv', 'about', 'legal']);
                        const candidates = document.querySelectorAll('article ul li, main ul li, div[role="presentation"] ul li');
                        candidates.forEach(function(li) {
                            try {
                                const timeEl = li.querySelector('time[datetime]');
                                const links = li.querySelectorAll('a[href^="/"]');
                                let author = '';
                                for (let j = 0; j < links.length; j++) {
                                    const m = (links[j].getAttribute('href') || '').match(/^\/([A-Za-z0-9._]{2,32})\/?$/);
                                    if (m && !reserved.has(m[1].toLowerCase())) {
                                        author = m[1];
                                        break;
                                    }
                                }
                                if (!author) return;
                                const spans = Array.from(li.querySelectorAll('span[dir="auto"], span'));
                                let bestText = '';
                                for (let k = 0; k < spans.length; k++) {
                                    const s = spans[k];
                                    if (s.closest('a') || s.closest('button')) continue;
                                    const t = (s.innerText || '').trim();
                                    if (t.length > bestText.length && t.toLowerCase() !== author.toLowerCase() && !/^\d+[smhdw]$/.test(t) && !/^reply$/i.test(t) && !/^\d+\s+likes?$/i.test(t)) {
                                        bestText = t;
                                    }
                                }
                                if (!bestText) return;
                                const dtStr = timeEl ? (timeEl.getAttribute('datetime') || '') : '';
                                const ts = dtStr ? Math.floor(Date.parse(dtStr) / 1000) || 0 : 0;
                                const sig = author.toLowerCase() + '|' + bestText.slice(0, 64) + '|' + ts;
                                if (domSeen.has(sig)) return;
                                domSeen.add(sig);
                                // Stable synthetic hash ID
                                let h = 2166136261;
                                for (let c = 0; c < sig.length; c++) {
                                    h ^= sig.charCodeAt(c);
                                    h = Math.imul(h, 16777619);
                                }
                                const synId = 'dom_' + (h >>> 0).toString(16);
                                const imgEl = li.querySelector('img[src]');
                                domItems.push({
                                    id: synId,
                                    parentCommentId: '',
                                    authorUsername: author,
                                    authorId: '',
                                    authorFullName: '',
                                    authorAvatarUrl: imgEl ? (imgEl.getAttribute('src') || '') : '',
                                    isVerified: false,
                                    text: bestText,
                                    likeCount: 0,
                                    replyCount: 0,
                                    createdAt: ts,
                                    hasGifOrMedia: false,
                                    gifId: '',
                                    mediaAttachmentType: '',
                                    mediaAttachmentUrl: '',
                                    mediaPreviewUrl: '',
                                    mediaWidth: 0,
                                    mediaHeight: 0,
                                    mediaTitle: ''
                                });
                            } catch (_) {}
                        });
                        if (domItems.length > 0 && window.CommentsBridge) {
                            window.__igCommentsFoundCount = (window.__igCommentsFoundCount || 0) + domItems.length;
                            if (window.CommentsBridge.onDiagnostic) {
                                window.CommentsBridge.onDiagnostic('dom_fallback_captured ' + domItems.length);
                            }
                            window.CommentsBridge.onCommentBatch(JSON.stringify({ status: 'ok', items: domItems }));
                        }
                    }

                    // Scroll any scrollable comment containers + main window
                    document.querySelectorAll('ul, div').forEach(function(el) {
                        if (el.scrollHeight > el.clientHeight + 60 && el.clientHeight > 180) {
                            el.scrollTop = el.scrollHeight;
                        }
                    });
                    window.scrollTo(0, document.body.scrollHeight);
                } catch (_) {}
            })();
        """.trimIndent()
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
                        databaseEnabled = true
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

    private fun buildRepostsNetworkHookJs(): String {
        return """
            (function() {
                if (window.__igRepostHookInstalled) return;
                window.__igRepostHookInstalled = true;
                function extractRepostsFromPayload(text) {
                    if (!text || text.indexOf('{') === -1) return;
                    try {
                        var root = JSON.parse(text);
                        var out = [];
                        var seen = {};
                        function pushMedia(m, tsOverride) {
                            if (!m || typeof m !== 'object') return;
                            var sc = m.code || m.shortcode || '';
                            if (!sc || typeof sc !== 'string' || seen[sc]) return;
                            seen[sc] = true;
                            var owner = m.user || m.owner || {};
                            var isVid = !!(m.is_video || m.media_type === 2 || (Array.isArray(m.video_versions) && m.video_versions.length > 0));
                            var isCar = !!(m.media_type === 8 || (Array.isArray(m.carousel_media) && m.carousel_media.length > 0));
                            var thumb = m.display_url || m.thumbnail_src || '';
                            if (!thumb && m.image_versions2 && Array.isArray(m.image_versions2.candidates) && m.image_versions2.candidates.length > 0) {
                                thumb = m.image_versions2.candidates[0].url || '';
                            }
                            var vidUrl = m.video_url || '';
                            if (!vidUrl && Array.isArray(m.video_versions) && m.video_versions.length > 0) {
                                vidUrl = m.video_versions[0].url || '';
                            }
                            var cap = '';
                            if (m.caption && typeof m.caption === 'object' && m.caption.text) cap = String(m.caption.text);
                            else if (typeof m.caption === 'string') cap = m.caption;
                            else if (m.edge_media_to_caption && Array.isArray(m.edge_media_to_caption.edges) && m.edge_media_to_caption.edges[0]) {
                                cap = String(m.edge_media_to_caption.edges[0].node.text || '');
                            }
                            var likeCnt = Number(
                                m.like_count ||
                                (m.edge_media_preview_like && m.edge_media_preview_like.count) ||
                                (m.edge_liked_by && m.edge_liked_by.count) || 0
                            ) || 0;
                            var commentCnt = Number(
                                m.comment_count ||
                                (m.edge_media_to_comment && m.edge_media_to_comment.count) ||
                                (m.edge_media_to_parent_comment && m.edge_media_to_parent_comment.count) || 0
                            ) || 0;
                            var ts = Number(tsOverride || m.reposted_at || m.taken_at || m.taken_at_timestamp || 0) || 0;
                            out.push({
                                shortcode: sc,
                                mediaId: String(m.pk || m.id || ''),
                                authorUsername: String(owner.username || ''),
                                authorFullName: String(owner.full_name || ''),
                                authorAvatarUrl: String(owner.profile_pic_url || ''),
                                mediaType: isVid ? 'video' : (isCar ? 'carousel' : 'image'),
                                caption: cap,
                                thumbnailUrl: thumb,
                                videoUrl: vidUrl,
                                likeCount: likeCnt,
                                commentCount: commentCnt,
                                repostedAt: ts
                            });
                        }
                        var hasNextPage = false;
                        function walk(n, depth) {
                            if (!n || typeof n !== 'object' || depth > 14) return;
                            if (Array.isArray(n)) {
                                for (var i = 0; i < n.length; i++) walk(n[i], depth + 1);
                                return;
                            }
                            var keys = Object.keys(n);
                            for (var k = 0; k < keys.length; k++) {
                                var key = keys[k];
                                var low = key.toLowerCase();
                                var val = n[key];
                                if (low.indexOf('repost') !== -1 && val && typeof val === 'object') {
                                    if (val.page_info && val.page_info.has_next_page === true) {
                                        hasNextPage = true;
                                    }
                                    if (val.more_available === true) {
                                        hasNextPage = true;
                                    }
                                    if (Array.isArray(val.edges)) {
                                        val.edges.forEach(function(e) {
                                            if (e && e.node) {
                                                var node = e.node;
                                                pushMedia(node.media || node.reposted_media || node, node.created_at || node.reposted_at || 0);
                                            }
                                        });
                                    } else if (Array.isArray(val.items)) {
                                        val.items.forEach(function(it) {
                                            pushMedia(it.media || it.reposted_media || it, it.created_at || it.reposted_at || 0);
                                        });
                                    } else if (val.media || val.code || val.shortcode) {
                                        pushMedia(val.media || val, val.created_at || val.reposted_at || 0);
                                    }
                                }
                                walk(val, depth + 1);
                            }
                        }
                        walk(root, 0);
                        if (out.length > 0 && window.RepostsBridge) {
                            window.RepostsBridge.onRepostBatch(JSON.stringify({ status: 'ok', authoritative: !hasNextPage, hasNextPage: hasNextPage, items: out }));
                        }
                    } catch (_) {}
                }
                var origFetch = window.fetch;
                if (origFetch) {
                    window.fetch = function() {
                        return origFetch.apply(this, arguments).then(function(resp) {
                            try {
                                var url = String((arguments[0] && arguments[0].url) || arguments[0] || '');
                                if (url.indexOf('graphql') !== -1 || url.indexOf('repost') !== -1) {
                                    resp.clone().text().then(extractRepostsFromPayload).catch(function(){});
                                }
                            } catch (_) {}
                            return resp;
                        });
                    };
                }
                var origSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.send = function() {
                    this.addEventListener('load', function() {
                        try {
                            var url = String(this.responseURL || '');
                            if (url.indexOf('graphql') !== -1 || url.indexOf('repost') !== -1) {
                                extractRepostsFromPayload(this.responseText || '');
                            }
                        } catch (_) {}
                    });
                    return origSend.apply(this, arguments);
                };
            })();
        """.trimIndent()
    }

    private fun buildRepostsDomExtractJs(username: String): String {
        return """
            (function() {
                try {
                    if (!window.RepostsBridge) return;
                    var path = String(window.location.pathname || '').toLowerCase();
                    if (path.indexOf('/accounts/login') !== -1) {
                        window.RepostsBridge.onRepostBatch(JSON.stringify({ status: 'login_wall' }));
                        return;
                    }
                    var bodyText = (document.body && document.body.innerText || '').toLowerCase();
                    if (bodyText.indexOf('this account is private') !== -1 ||
                        bodyText.indexOf('bu hesab gizlidir') !== -1 ||
                        bodyText.indexOf('это закрытый аккаунт') !== -1) {
                        window.RepostsBridge.onRepostBatch(JSON.stringify({ status: 'private' }));
                        return;
                    }

                    // Parse embedded JSON scripts for reposts connections
                    var out = [];
                    var seen = {};
                    function pushMedia(m, tsOverride) {
                        if (!m || typeof m !== 'object') return;
                        var sc = m.code || m.shortcode || '';
                        if (!sc || typeof sc !== 'string' || seen[sc]) return;
                        seen[sc] = true;
                        var owner = m.user || m.owner || {};
                        var isVid = !!(m.is_video || m.media_type === 2 || (Array.isArray(m.video_versions) && m.video_versions.length > 0));
                        var isCar = !!(m.media_type === 8 || (Array.isArray(m.carousel_media) && m.carousel_media.length > 0));
                        var thumb = m.display_url || m.thumbnail_src || '';
                        if (!thumb && m.image_versions2 && Array.isArray(m.image_versions2.candidates) && m.image_versions2.candidates[0]) {
                            thumb = m.image_versions2.candidates[0].url || '';
                        }
                        var vidUrl = m.video_url || '';
                        if (!vidUrl && Array.isArray(m.video_versions) && m.video_versions[0]) {
                            vidUrl = m.video_versions[0].url || '';
                        }
                        var cap = '';
                        if (m.caption && typeof m.caption === 'object' && m.caption.text) cap = String(m.caption.text);
                        else if (typeof m.caption === 'string') cap = m.caption;
                        var likeCnt = Number(
                            m.like_count ||
                            (m.edge_media_preview_like && m.edge_media_preview_like.count) ||
                            (m.edge_liked_by && m.edge_liked_by.count) || 0
                        ) || 0;
                        var commentCnt = Number(
                            m.comment_count ||
                            (m.edge_media_to_comment && m.edge_media_to_comment.count) ||
                            (m.edge_media_to_parent_comment && m.edge_media_to_parent_comment.count) || 0
                        ) || 0;
                        out.push({
                            shortcode: sc,
                            mediaId: String(m.pk || m.id || ''),
                            authorUsername: String(owner.username || ''),
                            authorFullName: String(owner.full_name || ''),
                            authorAvatarUrl: String(owner.profile_pic_url || ''),
                            mediaType: isVid ? 'video' : (isCar ? 'carousel' : 'image'),
                            caption: cap,
                            thumbnailUrl: thumb,
                            videoUrl: vidUrl,
                            likeCount: likeCnt,
                            commentCount: commentCnt,
                            repostedAt: Number(tsOverride || m.reposted_at || m.taken_at || 0) || 0
                        });
                    }
                    var hasNextPage = false;
                    document.querySelectorAll('script[type="application/json"]').forEach(function(scEl) {
                        var txt = scEl.textContent || '';
                        if (txt.toLowerCase().indexOf('repost') === -1) return;
                        try {
                            var obj = JSON.parse(txt);
                            (function walk(n, d) {
                                if (!n || typeof n !== 'object' || d > 12) return;
                                if (Array.isArray(n)) { n.forEach(function(x){ walk(x, d+1); }); return; }
                                Object.keys(n).forEach(function(k) {
                                    var v = n[k];
                                    if (k.toLowerCase().indexOf('repost') !== -1 && v && typeof v === 'object') {
                                        if (v.page_info && v.page_info.has_next_page === true) hasNextPage = true;
                                        if (v.more_available === true) hasNextPage = true;
                                        if (Array.isArray(v.edges)) v.edges.forEach(function(e){ if (e && e.node) pushMedia(e.node.media || e.node, e.node.created_at || 0); });
                                        if (Array.isArray(v.items)) v.items.forEach(function(it){ pushMedia(it.media || it, it.created_at || 0); });
                                    }
                                    walk(v, d+1);
                                });
                            })(obj, 0);
                        } catch (_) {}
                    });

                    // DOM anchor fallback ONLY when we are confirmed on the /reposts route
                    var onRepostsPath = path.indexOf('/reposts') !== -1;
                    var usedDomFallback = false;
                    if (onRepostsPath) {
                        var anchors = document.querySelectorAll('main a[href*="/p/"], main a[href*="/reel/"], article a[href*="/p/"], article a[href*="/reel/"]');
                        anchors.forEach(function(a) {
                            var href = a.getAttribute('href') || '';
                            var match = href.match(/\/(p|reel)\/([A-Za-z0-9_-]+)/);
                            if (!match) return;
                            var kind = match[1];
                            var sc = match[2];
                            if (seen[sc]) return;
                            seen[sc] = true;
                            usedDomFallback = true;
                            var img = a.querySelector('img');
                            var thumb = img ? (img.getAttribute('src') || '') : '';
                            var alt = img ? (img.getAttribute('alt') || '') : '';
                            var hasVideoSvg = !!a.querySelector('svg[aria-label*="Reel"], svg[aria-label*="Video"], svg[aria-label*="Clip"]');
                            out.push({
                                shortcode: sc,
                                mediaId: '',
                                authorUsername: '',
                                authorFullName: '',
                                authorAvatarUrl: '',
                                mediaType: (kind === 'reel' || hasVideoSvg) ? 'video' : 'image',
                                caption: alt,
                                thumbnailUrl: thumb,
                                videoUrl: '',
                                likeCount: 0,
                                commentCount: 0,
                                repostedAt: 0
                            });
                        });
                    }

                    if (out.length > 0) {
                        var canScrollMore = (document.documentElement.scrollHeight - window.scrollY - window.innerHeight) > 350;
                        window.RepostsBridge.onRepostBatch(JSON.stringify({
                            status: 'ok',
                            authoritative: onRepostsPath && !hasNextPage && !canScrollMore && !usedDomFallback,
                            hasNextPage: hasNextPage || canScrollMore,
                            items: out
                        }));
                    } else if (onRepostsPath && (
                        bodyText.indexOf('no reposts') !== -1 ||
                        bodyText.indexOf('repostlar yoxdur') !== -1 ||
                        bodyText.indexOf('henüz repost yok') !== -1 ||
                        bodyText.indexOf('нет репостов') !== -1 ||
                        bodyText.indexOf('sin repost') !== -1 ||
                        bodyText.indexOf('keine reposts') !== -1 ||
                        bodyText.indexOf('aucun repost') !== -1 ||
                        bodyText.indexOf('share posts you like') !== -1
                    )) {
                        window.RepostsBridge.onRepostBatch(JSON.stringify({ status: 'empty' }));
                    }

                    window.scrollBy(0, 700);
                } catch (_) {}
            })();
        """.trimIndent()
    }
}
