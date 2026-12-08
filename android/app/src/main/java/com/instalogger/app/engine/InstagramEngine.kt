package com.instalogger.app.engine

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.instalogger.app.engine.gateway.GatewayCallStatus
import com.instalogger.app.engine.gateway.GatewayFeature
import com.instalogger.app.engine.gateway.RelayGatewayClient
import com.instalogger.app.engine.media.CarouselSlideHint
import com.instalogger.app.engine.media.ExtractedPostMetadata
import com.instalogger.app.util.AppLogger
import com.instalogger.app.util.TimestampNormalizer
import com.instalogger.app.util.cleanDisplayText
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

class ProfileNotFoundException(
    val username: String,
    message: String
) : Exception(message)

class AnonymousRateLimitException(
    val username: String,
    message: String
) : Exception(message)

data class InstagramProfileSnapshot(
    val username: String,
    val instagramId: String? = null,
    val fullName: String = "",
    val biography: String = "",
    val isPrivate: Boolean = false,
    val followedByViewer: Boolean = false,
    val followersCount: Long = 0,
    val followingCount: Long = 0,
    val mediaCount: Long = 0,
    val profilePicUrl: String? = null,
    val avatarHash: String? = null,
    val profileHash: String? = null,
    val latestStoryAt: Long = 0L,
    val biographyAvailable: Boolean = true
)

data class InstagramUserSummary(
    val id: String,
    val username: String,
    val fullName: String = "",
    val profilePicUrl: String? = null,
    val isPrivate: Boolean = false,
    val isVerified: Boolean = false
)

data class InstagramHighlight(
    val id: String,
    val title: String,
    val coverUrl: String?,
    val mediaCount: Int = 0
)

data class InstagramHighlightItem(
    val id: String,
    val highlightId: String,
    val mediaType: String, // "image" or "video"
    val mediaUrl: String,
    val takenAt: Long = 0L
)

data class InstagramPostItem(
    val id: String,
    val shortcode: String,
    val mediaType: String, // "image", "video", or "carousel"
    val displayUrl: String,
    val videoUrl: String? = null,
    val caption: String = "",
    val timestamp: Long = 0L,
    val likeCount: Int = 0,
    val commentCount: Int = 0,
    val slides: List<CarouselSlideHint> = emptyList()
)

data class PostMediaDetails(
    val slides: List<CarouselSlideHint>,
    val metadata: ExtractedPostMetadata? = null
)

enum class PostExistenceStatus {
    EXISTS,
    CONFIRMED_DELETED,
    UNKNOWN
}

sealed class PostFetchResult {
    data class Success(
        val posts: List<InstagramPostItem>,
        val isCompleteFeed: Boolean = false
    ) : PostFetchResult()
    object RequiresSession : PostFetchResult()
    object RateLimited : PostFetchResult()
    data class Error(val message: String) : PostFetchResult()
}

data class InstagramCommentItem(
    val id: String,
    val parentCommentId: String? = null,
    val authorUsername: String,
    val authorId: String? = null,
    val authorFullName: String = "",
    val authorAvatarUrl: String? = null,
    val isAuthorVerified: Boolean = false,
    val text: String,
    val likeCount: Int = 0,
    val replyCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val hasGifOrMedia: Boolean = false,
    val isPinned: Boolean = false,
    val replyToUsername: String? = null,
    val rawMetadataJson: String? = null,
    val mediaAttachmentKey: String? = null,
    val mediaAttachmentType: String? = null,
    val mediaAttachmentUrl: String? = null,
    val mediaPreviewUrl: String? = null,
    val mediaWidth: Int = 0,
    val mediaHeight: Int = 0,
    val mediaTitle: String? = null
)

data class CommentFetchResult(
    val comments: List<InstagramCommentItem>,
    val mediaId: String? = null,
    val collectionStatus: String = "complete", // "complete" or "partial"
    val source: String = "none",
    val rateLimited: Boolean = false,
    val errorMessage: String? = null
)

class InstagramEngine(
    private val context: Context? = null,
    private val relayGatewayClient: RelayGatewayClient? = null
) {

    private val headlessScraper: HeadlessInstagramScraper? = context?.let { HeadlessInstagramScraper(it) }
    private val guestCookieLock = Any()

    fun getExtraAllowedMediaHost(): String? = relayGatewayClient?.getConfiguredHost()

    fun isGatewayOperational(feature: GatewayFeature, profileGatewayPolicy: String? = null): Boolean {
        val gw = relayGatewayClient ?: return false
        if (gw.manager.isExplicitlyDisabled(profileGatewayPolicy)) return false
        return gw.manager.isOperational(feature, profileGatewayPolicy)
    }
    @Volatile
    private var cachedGuestCookies: String? = null
    @Volatile
    private var cachedGuestLsd: String? = null
    @Volatile
    private var cachedGuestDocIds: List<String> = emptyList()
    @Volatile
    private var guestCookiesFetchedAt: Long = 0L

    private val client = com.instalogger.app.engine.network.NetworkTransportFactory.buildOrFallback(
        category = com.instalogger.app.engine.network.TrafficCategory.INSTAGRAM_API,
        connectTimeoutSeconds = 15,
        readTimeoutSeconds = 20,
        followRedirects = false
    ).build()

    private val clientWithRedirects = com.instalogger.app.engine.network.NetworkTransportFactory.buildOrFallback(
        category = com.instalogger.app.engine.network.TrafficCategory.INSTAGRAM_API,
        connectTimeoutSeconds = 15,
        readTimeoutSeconds = 20,
        followRedirects = true
    ).build()

    // Dedicated CDN media download client with generous timeouts to avoid highlight/story timeout storms
    private val mediaDownloadClient = com.instalogger.app.engine.network.NetworkTransportFactory.buildOrFallback(
        category = com.instalogger.app.engine.network.TrafficCategory.MEDIA_DOWNLOAD,
        connectTimeoutSeconds = 20,
        readTimeoutSeconds = 45,
        writeTimeoutSeconds = 20,
        followRedirects = true
    )
        .retryOnConnectionFailure(true)
        .build()

    private val gson = Gson()

    private fun extractCsrfToken(cookieString: String?): String? {
        if (cookieString.isNullOrBlank()) return null
        val matcher = Pattern.compile("(?:^|;\\s*)csrftoken=([^;\\s]+)").matcher(cookieString)
        return if (matcher.find()) matcher.group(1) else null
    }

    internal fun extractDsUserId(cookieString: String?): String? {
        if (cookieString.isNullOrBlank()) return null
        val matcher = Pattern.compile("(?:^|;\\s*)ds_user_id=(\\d+)").matcher(cookieString)
        return if (matcher.find()) matcher.group(1) else null
    }

    private fun applyAuthenticatedApiHeaders(
        builder: Request.Builder,
        cookieString: String,
        referer: String,
        userAgent: String = DESKTOP_CHROME_UA
    ): Request.Builder {
        builder
            .header("User-Agent", userAgent)
            .header("X-IG-App-ID", APP_ID)
            .header("X-ASBD-ID", ASBD_ID)
            .header("X-IG-WWW-Claim", "0")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Origin", "https://www.instagram.com")
            .header("Referer", referer)
            .header("Accept", "*/*")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Sec-Fetch-Dest", "empty")
            .header("Sec-Fetch-Mode", "cors")
            .header("Sec-Fetch-Site", "same-origin")
            .header("Cookie", cookieString)
        extractCsrfToken(cookieString)?.let { builder.header("X-CSRFToken", it) }
        return builder
    }

    private fun extractLsdFromHtml(html: String): String? {
        if (html.isBlank()) return null
        val lsdPatterns = listOf(
            Pattern.compile("\"LSD\"\\s*,\\s*\\[\\]\\s*,\\s*\\{\"token\"\\s*:\\s*\"([^\"]+)\""),
            Pattern.compile("\"lsd\"\\s*:\\s*\"([^\"]+)\""),
            Pattern.compile("name=\"lsd\"\\s+value=\"([^\"]+)\"")
        )
        for (pat in lsdPatterns) {
            val m = pat.matcher(html)
            if (m.find()) {
                val tok = m.group(1)?.trim()
                if (!tok.isNullOrBlank()) return tok
            }
        }
        return null
    }

    private fun extractPolarisDocIdsFromHtml(html: String): List<String> {
        if (html.isBlank()) return emptyList()
        val found = LinkedHashSet<String>()
        val patterns = listOf(
            Pattern.compile("\"(?:PolarisPostCommentsQuery|PolarisPostRootQuery|PolarisPostActionLoadPostQueryQuery|PolarisMediaCommentsQuery)[^\"]*\"[^\\d]{0,120}\"(?:queryID|id|doc_id)\"\\s*:\\s*\"(\\d{14,20})\""),
            Pattern.compile("\"(?:queryID|doc_id)\"\\s*:\\s*\"(\\d{14,20})\"[^\\}]{0,120}\"(?:PolarisPostComments|PolarisPostRoot|PolarisMediaComments)")
        )
        for (pat in patterns) {
            val m = pat.matcher(html)
            while (m.find()) {
                m.group(1)?.trim()?.takeIf { it.length in 14..20 }?.let(found::add)
            }
        }
        return found.toList()
    }

    private fun applyGuestBrowserHeaders(builder: Request.Builder, referer: String? = null): Request.Builder {
        builder
            .header("User-Agent", DESKTOP_CHROME_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Sec-Ch-Ua", "\"Google Chrome\";v=\"131\", \"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\"")
            .header("Sec-Ch-Ua-Mobile", "?0")
            .header("Sec-Ch-Ua-Platform", "\"Windows\"")
            .header("Sec-Fetch-Dest", "document")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", if (referer.isNullOrBlank()) "none" else "same-origin")
            .header("Sec-Fetch-User", "?1")
            .header("Upgrade-Insecure-Requests", "1")
        if (!referer.isNullOrBlank()) {
            builder.header("Referer", referer)
        }
        return builder
    }

    private fun getOrFetchGuestCookies(seedShortcode: String? = null, forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        val cached = cachedGuestCookies
        if (!forceRefresh && !cached.isNullOrBlank() && !cachedGuestLsd.isNullOrBlank() && (now - guestCookiesFetchedAt) < GUEST_COOKIE_TTL_MS) {
            return cached
        }
        synchronized(guestCookieLock) {
            val rechecked = cachedGuestCookies
            if (!forceRefresh && !rechecked.isNullOrBlank() && !cachedGuestLsd.isNullOrBlank() && (System.currentTimeMillis() - guestCookiesFetchedAt) < GUEST_COOKIE_TTL_MS) {
                return rechecked
            }
            val cookieMap = linkedMapOf<String, String>()
            cachedGuestCookies?.split(";")?.forEach { raw ->
                val pair = raw.trim()
                val idx = pair.indexOf('=')
                if (idx > 0) {
                    val k = pair.substring(0, idx).trim()
                    val v = pair.substring(idx + 1).trim()
                    if (k.isNotBlank() && v.isNotBlank() && k != "sessionid" && k != "ds_user_id") {
                        cookieMap[k] = v
                    }
                }
            }
            val harvestedDocIds = LinkedHashSet<String>(cachedGuestDocIds)
            var foundLsd: String? = cachedGuestLsd

            val seedUrls = buildList {
                if (!seedShortcode.isNullOrBlank()) {
                    add("https://www.instagram.com/p/${seedShortcode.trim()}/")
                }
                add("https://www.instagram.com/")
                add("https://www.instagram.com/explore/")
            }

            for (seedUrl in seedUrls) {
                try {
                    val reqBuilder = applyGuestBrowserHeaders(Request.Builder().url(seedUrl))
                    if (cookieMap.isNotEmpty()) {
                        reqBuilder.header("Cookie", cookieMap.entries.joinToString("; ") { "${it.key}=${it.value}" })
                    }
                    clientWithRedirects.newCall(reqBuilder.build()).execute().use { response ->
                        for (setCookie in response.headers("Set-Cookie")) {
                            val pair = setCookie.substringBefore(";").trim()
                            val eqIdx = pair.indexOf('=')
                            if (eqIdx > 0) {
                                val name = pair.substring(0, eqIdx).trim()
                                val value = pair.substring(eqIdx + 1).trim()
                                if (value.isNotBlank() && value != "\"\"" && name != "sessionid" && name != "ds_user_id") {
                                    cookieMap[name] = value
                                }
                            }
                        }
                        val html = response.body?.string().orEmpty()
                        if (!cookieMap.containsKey("csrftoken")) {
                            val csrfMatcher = Pattern.compile("\"csrf_token\"\\s*:\\s*\"([^\"]+)\"").matcher(html)
                            if (csrfMatcher.find()) {
                                csrfMatcher.group(1)?.takeIf { it.isNotBlank() }?.let { cookieMap["csrftoken"] = it }
                            }
                        }
                        if (!cookieMap.containsKey("ig_did")) {
                            val didMatcher = Pattern.compile("\"device_id\"\\s*:\\s*\"([^\"]+)\"").matcher(html)
                            if (didMatcher.find()) {
                                didMatcher.group(1)?.takeIf { it.isNotBlank() }?.let { cookieMap["ig_did"] = it }
                            }
                        }
                        if (!cookieMap.containsKey("mid")) {
                            val midMatcher = Pattern.compile("\"mid\"\\s*:\\s*\"([^\"]+)\"").matcher(html)
                            if (midMatcher.find()) {
                                midMatcher.group(1)?.takeIf { it.isNotBlank() }?.let { cookieMap["mid"] = it }
                            }
                        }
                        extractLsdFromHtml(html)?.let { foundLsd = it }
                        harvestedDocIds.addAll(extractPolarisDocIdsFromHtml(html))
                    }
                    if (cookieMap.containsKey("csrftoken") && !foundLsd.isNullOrBlank()) {
                        break
                    }
                } catch (e: Exception) {
                    AppLogger.w(TAG, "Guest handshake failed on $seedUrl: ${e.message}")
                }
            }

            if (!foundLsd.isNullOrBlank()) {
                cachedGuestLsd = foundLsd
            }
            if (harvestedDocIds.isNotEmpty()) {
                cachedGuestDocIds = harvestedDocIds.toList()
            }
            val joined = cookieMap.entries.joinToString("; ") { "${it.key}=${it.value}" }
            return if (joined.isNotBlank()) {
                cachedGuestCookies = joined
                guestCookiesFetchedAt = System.currentTimeMillis()
                AppLogger.i(
                    TAG,
                    "Guest handshake OK: keys=${cookieMap.keys.joinToString(",")}, hasLsd=${!foundLsd.isNullOrBlank()}, docIds=${harvestedDocIds.size}"
                )
                joined
            } else {
                AppLogger.w(TAG, "Guest handshake returned no cookies (hasLsd=${!foundLsd.isNullOrBlank()})")
                null
            }
        }
    }

    private fun getOrFetchGuestSession(): Pair<String?, String?> {
        val cookies = getOrFetchGuestCookies()
        return cookies to cachedGuestLsd
    }

    private fun getOrFetchGuestSessionForPost(shortcode: String, forceRefresh: Boolean = false): Triple<String?, String?, List<String>> {
        val cookies = getOrFetchGuestCookies(seedShortcode = shortcode, forceRefresh = forceRefresh)
        return Triple(cookies, cachedGuestLsd, cachedGuestDocIds)
    }

    fun clearProfileCaches(username: String) {
        val clean = username.trim().trimStart('@').lowercase(Locale.ROOT)
        headlessScraper?.clearCachedHighlights(clean)
        relayGatewayClient?.invalidateCacheForUser(clean)
        embedPostsCache.remove(clean)
    }

    private fun buildNotFoundError(username: String): ProfileNotFoundException {
        val msg = context?.let {
            runCatching {
                com.instalogger.app.util.LanguageManager.getString(
                    it,
                    com.instalogger.app.R.string.error_profile_not_found,
                    username
                )
            }.getOrNull()
        } ?: "@$username profile not found on Instagram."
        return ProfileNotFoundException(username, msg)
    }

    private fun buildAnonymousRateLimitError(username: String): AnonymousRateLimitException {
        val msg = context?.let {
            runCatching {
                com.instalogger.app.util.LanguageManager.getString(
                    it,
                    com.instalogger.app.R.string.error_profile_anonymous_rate_limited
                )
            }.getOrNull()
        } ?: "Instagram temporarily limited anonymous requests from this network (login wall). Wait for cooldown, switch Wi-Fi/mobile data, link a session, or enable Cloud API."
        return AnonymousRateLimitException(username, msg)
    }

    fun fetchProfile(
        username: String,
        cookieString: String?,
        profileGatewayPolicy: String? = null
    ): Result<InstagramProfileSnapshot> {
        val cleanUsername = username.trim().trimStart('@').lowercase(Locale.ROOT)
        if (!isValidInstagramUsername(cleanUsername)) {
            AppLogger.w(TAG, "fetchProfile(@$cleanUsername) REJECTED: invalid username syntax")
            return Result.failure(buildNotFoundError(cleanUsername))
        }
        val hasSession = !cookieString.isNullOrBlank()
        val nowMs = System.currentTimeMillis()
        val gw = relayGatewayClient
        val gwDisabled = gw == null || gw.manager.isExplicitlyDisabled(profileGatewayPolicy)
        val gwDecision = gw?.manager?.explainDecision(GatewayFeature.PROFILES, profileGatewayPolicy) ?: "off"
        val diag = mutableListOf<String>()

        AppLogger.i(TAG, "fetchProfile(@$cleanUsername) start (hasSession=$hasSession, gw=$gwDecision)")

        // 0. Cloud API Gateway priority path (ONLY when effective mode is PRIORITY)
        if (!gwDisabled && gw!!.manager.shouldTryFirst(GatewayFeature.PROFILES, hasSession, profileGatewayPolicy)) {
            val gwRes = gw.fetchUserInfo(cleanUsername)
            when {
                gwRes.status == GatewayCallStatus.NOT_FOUND -> {
                    AppLogger.w(TAG, "fetchProfile(@$cleanUsername) CloudGateway confirmed NOT_FOUND (${gwRes.latencyMs}ms)")
                    return Result.failure(buildNotFoundError(cleanUsername))
                }
                gwRes.status == GatewayCallStatus.SUCCESS && isPlausibleProfileSnapshot(gwRes.data) -> {
                    val d = gwRes.data!!
                    AppLogger.i(TAG, "fetchProfile(@$cleanUsername) T0-CloudGateway OK: pk=${d.instagramId} private=${d.isPrivate} followers=${d.followersCount} following=${d.followingCount} posts=${d.mediaCount} (${gwRes.latencyMs}ms)")
                    return Result.success(d)
                }
                else -> diag.add("T0_gw:${gwRes.status.name}")
            }
        }

        // 1. First attempt: ZERO-LOGIN Multi-Profile Anonymous SSR HTML (Mobile Safari -> OpenGraph -> Desktop Chrome)
        var bestSnapshot: InstagramProfileSnapshot? = null
        val skipAnonSsr = nowMs < anonymousSsrRleUntilMs
        if (!skipAnonSsr) {
            try {
                val (htmlSnapshot, htmlTag) = fetchViaHtmlWithReason(
                    username = cleanUsername,
                    singleCanaryOnRle = anonymousSsrRleStrikes > 0
                )
                if (htmlSnapshot != null && isPlausibleProfileSnapshot(htmlSnapshot)) {
                    clearAnonymousRleSuccess()
                    bestSnapshot = htmlSnapshot
                    AppLogger.i(
                        TAG,
                        "fetchProfile(@$cleanUsername) T1-ZeroLoginSSR($htmlTag) OK: pk=${htmlSnapshot.instagramId} private=${htmlSnapshot.isPrivate} followers=${htmlSnapshot.followersCount} following=${htmlSnapshot.followingCount} posts=${htmlSnapshot.mediaCount} story=${htmlSnapshot.latestStoryAt > 0L} pic=${!htmlSnapshot.profilePicUrl.isNullOrBlank()}"
                    )
                    if (!htmlSnapshot.instagramId.isNullOrBlank() &&
                        (htmlSnapshot.followersCount > 0L || htmlSnapshot.followingCount > 0L || htmlSnapshot.fullName.isNotBlank() || !htmlSnapshot.profilePicUrl.isNullOrBlank())
                    ) {
                        return Result.success(htmlSnapshot)
                    }
                    diag.add("T1_ssr:partial")
                } else {
                    diag.add("T1_ssr:$htmlTag")
                }
            } catch (nf: ProfileNotFoundException) {
                AppLogger.w(TAG, "fetchProfile(@$cleanUsername) T1-ZeroLoginSSR confirmed NOT_FOUND: ${nf.message}")
                return Result.failure(buildNotFoundError(cleanUsername))
            } catch (e: Exception) {
                diag.add("T1_ssr:err(${e.javaClass.simpleName})")
                AppLogger.w(TAG, "fetchProfile(@$cleanUsername) T1-ZeroLoginSSR error: ${e.message}")
            }
        } else {
            val remSec = getAnonymousRleRemainingMs(nowMs) / 1000L
            diag.add("T1_ssr:rle_cooldown(${remSec}s)")
        }

        // 1b. Zero-Login Public Embed fallback (/<username>/embed/) — works for public accounts even while IP SSR is in is_from_rle
        var embedAttempted = false
        if (!hasSession) {
            embedAttempted = true
            try {
                val (embedSnap, embedPosts) = fetchViaProfileEmbed(cleanUsername)
                if (embedSnap != null && isPlausibleProfileSnapshot(embedSnap)) {
                    AppLogger.i(
                        TAG,
                        "fetchProfile(@$cleanUsername) T1b-ProfileEmbed OK: pk=${embedSnap.instagramId} private=${embedSnap.isPrivate} followers=${embedSnap.followersCount} posts=${embedSnap.mediaCount} embedPosts=${embedPosts.size} pic=${!embedSnap.profilePicUrl.isNullOrBlank()}"
                    )
                    return Result.success(embedSnap)
                }
                diag.add("T1b_embed:unavailable")
            } catch (e: Exception) {
                diag.add("T1b_embed:err(${e.javaClass.simpleName})")
                AppLogger.w(TAG, "fetchProfile(@$cleanUsername) T1b-ProfileEmbed error: ${e.message}")
            }
        }

        if (hasSession && nowMs >= mobileApiBlockedUntilMs) {
            try {
                val mobileSnap = fetchViaMobileUsernameInfo(cleanUsername, cookieString!!)
                if (mobileSnap != null && isPlausibleProfileSnapshot(mobileSnap)) {
                    mobileApiBlockedUntilMs = 0L
                    AppLogger.i(TAG, "fetchProfile(@$cleanUsername) T2-MobileApi OK: pk=${mobileSnap.instagramId} private=${mobileSnap.isPrivate} followers=${mobileSnap.followersCount} posts=${mobileSnap.mediaCount}")
                    return Result.success(mobileSnap)
                }
                diag.add("T2_mobile:null")
            } catch (nf: ProfileNotFoundException) {
                AppLogger.w(TAG, "fetchProfile(@$cleanUsername) T2-MobileApi confirmed NOT_FOUND: ${nf.message}")
                return Result.failure(buildNotFoundError(cleanUsername))
            } catch (e: Exception) {
                diag.add("T2_mobile:err(${e.javaClass.simpleName})")
                AppLogger.w(TAG, "fetchProfile(@$cleanUsername) T2-MobileApi error: ${e.message}")
            }
        }

        if (hasSession && headlessScraper != null) {
            try {
                val wvSnap = runBlocking { headlessScraper.scrapeProfile(cleanUsername, cookieString) }
                if (wvSnap != null && isPlausibleProfileSnapshot(wvSnap)) {
                    AppLogger.i(TAG, "fetchProfile(@$cleanUsername) T3-WebView OK: pk=${wvSnap.instagramId} private=${wvSnap.isPrivate} followers=${wvSnap.followersCount} posts=${wvSnap.mediaCount}")
                    return Result.success(wvSnap)
                }
                diag.add("T3_wv:null")
            } catch (e: Exception) {
                diag.add("T3_wv:err(${e.javaClass.simpleName})")
                AppLogger.w(TAG, "fetchProfile(@$cleanUsername) T3-WebView error: ${e.message}")
            }
        }

        // 4. Fallback: Web Profile Info API (guest + auth) & GraphQL Hash
        if (System.currentTimeMillis() < guestWebApiBlockedUntilMs) {
            diag.add("T4_guestApi:cooldown")
        } else {
            try {
                val guestApiSnapshot = fetchViaWebApi(cleanUsername, cookieString = null)
                if (guestApiSnapshot != null && isPlausibleProfileSnapshot(guestApiSnapshot)) {
                    guestWebApiBlockedUntilMs = 0L
                    AppLogger.i(TAG, "fetchProfile(@$cleanUsername) T4-GuestWebApi OK: pk=${guestApiSnapshot.instagramId} private=${guestApiSnapshot.isPrivate} followers=${guestApiSnapshot.followersCount}")
                    return Result.success(guestApiSnapshot)
                }
                diag.add("T4_guestApi:null")
            } catch (nf: ProfileNotFoundException) {
                AppLogger.w(TAG, "fetchProfile(@$cleanUsername) T4-GuestWebApi confirmed NOT_FOUND: ${nf.message}")
                return Result.failure(buildNotFoundError(cleanUsername))
            } catch (e: Exception) {
                diag.add("T4_guestApi:err(${e.javaClass.simpleName})")
                AppLogger.w(TAG, "fetchProfile(@$cleanUsername) T4-GuestWebApi error: ${e.message}")
            }
        }

        if (hasSession) {
            try {
                val authApiSnapshot = fetchViaWebApi(cleanUsername, cookieString = cookieString)
                if (authApiSnapshot != null && isPlausibleProfileSnapshot(authApiSnapshot)) {
                    AppLogger.i(TAG, "fetchProfile(@$cleanUsername) T4-AuthWebApi OK: pk=${authApiSnapshot.instagramId} private=${authApiSnapshot.isPrivate} followers=${authApiSnapshot.followersCount}")
                    return Result.success(authApiSnapshot)
                }
                diag.add("T4_authApi:null")
            } catch (nf: ProfileNotFoundException) {
                AppLogger.w(TAG, "fetchProfile(@$cleanUsername) T4-AuthWebApi confirmed NOT_FOUND: ${nf.message}")
                return Result.failure(buildNotFoundError(cleanUsername))
            } catch (e: Exception) {
                diag.add("T4_authApi:err(${e.javaClass.simpleName})")
                AppLogger.w(TAG, "fetchProfile(@$cleanUsername) T4-AuthWebApi error: ${e.message}")
            }
        }

        if (!hasSession && System.currentTimeMillis() < guestGqlHashBlockedUntilMs) {
            diag.add("T5_gql:cooldown")
        } else {
            try {
                val hashSnapshot = fetchViaGraphQLHash(cleanUsername, cookieString)
                if (hashSnapshot != null && isPlausibleProfileSnapshot(hashSnapshot)) {
                    guestGqlHashBlockedUntilMs = 0L
                    AppLogger.i(TAG, "fetchProfile(@$cleanUsername) T5-GraphQL OK: pk=${hashSnapshot.instagramId}")
                    return Result.success(hashSnapshot)
                }
                diag.add("T5_gql:null")
            } catch (e: Exception) {
                diag.add("T5_gql:err(${e.javaClass.simpleName})")
                AppLogger.w(TAG, "fetchProfile(@$cleanUsername) T5-GraphQL error: ${e.message}")
            }
        }

        if (bestSnapshot != null && isPlausibleProfileSnapshot(bestSnapshot)) {
            return Result.success(bestSnapshot)
        }

        // Public embed fallback if authenticated tiers failed (e.g. expired session on a public profile)
        if (!embedAttempted) {
            try {
                val (embedSnap, embedPosts) = fetchViaProfileEmbed(cleanUsername)
                if (embedSnap != null && isPlausibleProfileSnapshot(embedSnap)) {
                    AppLogger.i(
                        TAG,
                        "fetchProfile(@$cleanUsername) T1b-ProfileEmbed-Fallback OK: pk=${embedSnap.instagramId} followers=${embedSnap.followersCount} posts=${embedSnap.mediaCount} embedPosts=${embedPosts.size}"
                    )
                    return Result.success(embedSnap)
                }
                diag.add("T1b_embed:unavailable")
            } catch (e: Exception) {
                diag.add("T1b_embed:err(${e.javaClass.simpleName})")
            }
        }

        if (!gwDisabled && !gw!!.manager.shouldTryFirst(GatewayFeature.PROFILES, hasSession, profileGatewayPolicy) &&
            gw.manager.shouldTryAsFallback(GatewayFeature.PROFILES, profileGatewayPolicy)
        ) {
            val gwRes = gw.fetchUserInfo(cleanUsername)
            when {
                gwRes.status == GatewayCallStatus.NOT_FOUND -> {
                    AppLogger.w(TAG, "fetchProfile(@$cleanUsername) T6-CloudGateway-Fallback confirmed NOT_FOUND")
                    return Result.failure(buildNotFoundError(cleanUsername))
                }
                gwRes.status == GatewayCallStatus.SUCCESS && isPlausibleProfileSnapshot(gwRes.data) -> {
                    val d = gwRes.data!!
                    AppLogger.i(TAG, "fetchProfile(@$cleanUsername) T6-CloudGateway-Fallback OK: pk=${d.instagramId} private=${d.isPrivate} followers=${d.followersCount} (${gwRes.latencyMs}ms)")
                    return Result.success(d)
                }
                else -> diag.add("T6_gwFallback:${gwRes.status.name}")
            }
        } else if (!gwDisabled) {
            diag.add("T6_gwFallback:skip($gwDecision)")
        }

        AppLogger.e(TAG, "fetchProfile(@$cleanUsername) FAILED: all tiers exhausted [${diag.joinToString(" | ")}]")
        val hitAnonLoginWall = !hasSession && gwDisabled && diag.any {
            it == "T1_ssr:login_wall" || it.startsWith("T1_ssr:rle_cooldown")
        }
        if (hitAnonLoginWall) {
            return Result.failure(buildAnonymousRateLimitError(cleanUsername))
        }
        val msg = context?.let {
            com.instalogger.app.util.LanguageManager.getString(
                it,
                com.instalogger.app.R.string.error_profile_fetch_failed
            )
        } ?: "Failed to retrieve profile data. Please check your internet connection or Instagram rate limit."
        return Result.failure(Exception(msg))
    }

    private fun fetchViaMobileUsernameInfo(username: String, cookieString: String): InstagramProfileSnapshot? {
        val url = "https://i.instagram.com/api/v1/users/$username/usernameinfo/"
        val reqBuilder = applyAuthenticatedApiHeaders(
            builder = Request.Builder().url(url),
            cookieString = cookieString,
            referer = "https://www.instagram.com/$username/",
            userAgent = IG_ANDROID_APP_UA
        )
        clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.code == 404 && (body.contains("User not found", ignoreCase = true) || body.contains("user_not_found", ignoreCase = true))) {
                throw ProfileNotFoundException(username, "Mobile API HTTP 404 user_not_found")
            }
            if (resp.code == 403 || resp.code == 401) {
                mobileApiBlockedUntilMs = System.currentTimeMillis() + 30L * 60L * 1000L
                AppLogger.w(TAG, "fetchViaMobileUsernameInfo(@$username) HTTP ${resp.code}; cooling down Mobile API for 30m")
                return null
            }
            if (!resp.isSuccessful || !body.trimStart().startsWith("{")) {
                AppLogger.w(TAG, "fetchViaMobileUsernameInfo(@$username) HTTP ${resp.code} body=${body.take(100)}")
                return null
            }
            val root = gson.fromJson(body, JsonObject::class.java) ?: return null
            val user = root.getAsJsonObject("user") ?: return null
            val returnedUsername = user.get("username")?.takeIf { !it.isJsonNull }?.asString?.trim()
            if (!returnedUsername.isNullOrBlank() && !returnedUsername.equals(username, ignoreCase = true)) {
                AppLogger.w(TAG, "usernameinfo mismatch: requested=@$username got=@$returnedUsername")
                return null
            }
            val pk = user.get("pk")?.takeIf { !it.isJsonNull }?.asString
                ?: user.get("id")?.takeIf { !it.isJsonNull }?.asString
            val fullName = user.get("full_name")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText().orEmpty()
            val bio = user.get("biography")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText().orEmpty()
            val isPrivate = user.get("is_private")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
            val followedByViewer = (user.get("followed_by_viewer")?.takeIf { !it.isJsonNull }?.asBoolean == true) ||
                (user.getAsJsonObject("friendship_status")?.get("following")?.takeIf { !it.isJsonNull }?.asBoolean == true)
            val followers = user.get("follower_count")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
            val following = user.get("following_count")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
            val mediaCount = user.get("media_count")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
            val picUrl = extractBestProfilePicUrl(user)
            val latestReelSec = user.get("latest_reel_media")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
            return InstagramProfileSnapshot(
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
                latestStoryAt = if (latestReelSec > 0L) latestReelSec * 1000L else 0L
            )
        }
    }

    internal fun parseProfileFromSsrHtml(html: String, targetUsername: String): InstagramProfileSnapshot? {
        val cleanTarget = targetUsername.trim().trimStart('@').lowercase()
        var matchedUser: JsonObject? = null
        var bestScore = -1

        fun scoreUserObj(obj: JsonObject): Int {
            var score = 0
            if (obj.has("pk")) score += 4
            if (obj.has("follower_count") || obj.has("edge_followed_by")) score += 4
            if (obj.has("following_count") || obj.has("edge_follow")) score += 2
            if (obj.has("full_name")) score += 2
            if (obj.has("biography")) score += 2
            if (obj.has("profile_pic_url_hd") || obj.has("hd_profile_pic_url_info") || obj.has("profile_pic_url")) score += 2
            if (obj.has("latest_reel_media")) score += 2
            if (obj.has("media_count") || obj.has("edge_owner_to_timeline_media")) score += 1
            return score
        }

        fun walk(elem: JsonElement?) {
            if (elem == null) return
            when {
                elem.isJsonObject -> {
                    val obj = elem.asJsonObject
                    val uName = obj.get("username")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()?.lowercase()
                    if (uName == cleanTarget) {
                        val s = scoreUserObj(obj)
                        if (s > bestScore) {
                            bestScore = s
                            matchedUser = obj
                        }
                    }
                    for ((_, v) in obj.entrySet()) {
                        walk(v)
                    }
                }
                elem.isJsonArray -> {
                    for (child in elem.asJsonArray) {
                        walk(child)
                    }
                }
            }
        }

        val scriptPattern = Pattern.compile("<script[^>]*type=\"application/json\"[^>]*>(.*?)</script>", Pattern.DOTALL)
        val matcher = scriptPattern.matcher(html)
        while (matcher.find()) {
            val raw = matcher.group(1) ?: continue
            if (!raw.contains(cleanTarget, ignoreCase = true)) continue
            try {
                walk(gson.fromJson(raw, JsonElement::class.java))
            } catch (_: Exception) {
            }
        }

        val user = matchedUser ?: return null
        val pk = user.get("pk")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.takeIf { it.all(Char::isDigit) }
        val fallbackId = user.get("id")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.takeIf { it.all(Char::isDigit) }
        val resolvedId = pk ?: fallbackId

        val fullName = user.get("full_name")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.cleanDisplayText().orEmpty()
        val bio = user.get("biography")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.cleanDisplayText().orEmpty()
        val isPrivate = user.get("is_private")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asBoolean ?: false
        val followers = user.get("follower_count")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asLong
            ?: user.getAsJsonObject("edge_followed_by")?.get("count")?.takeIf { !it.isJsonNull }?.asLong
            ?: 0L
        val following = user.get("following_count")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asLong
            ?: user.getAsJsonObject("edge_follow")?.get("count")?.takeIf { !it.isJsonNull }?.asLong
            ?: 0L
        val mediaCount = user.get("media_count")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asLong
            ?: user.getAsJsonObject("edge_owner_to_timeline_media")?.get("count")?.takeIf { !it.isJsonNull }?.asLong
            ?: 0L
        val picUrl = extractBestProfilePicUrl(user)
        val latestReelSec = user.get("latest_reel_media")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asLong ?: 0L

        return InstagramProfileSnapshot(
            username = targetUsername,
            instagramId = resolvedId,
            fullName = fullName,
            biography = bio,
            isPrivate = isPrivate,
            followersCount = followers,
            followingCount = following,
            mediaCount = mediaCount,
            profilePicUrl = picUrl,
            latestStoryAt = if (latestReelSec > 0L) latestReelSec * 1000L else 0L
        )
    }

    private fun fetchViaHtml(username: String): InstagramProfileSnapshot? =
        fetchViaHtmlWithReason(username).first

    private fun fetchViaHtmlWithReason(
        username: String,
        singleCanaryOnRle: Boolean = false
    ): Pair<InstagramProfileSnapshot?, String> {
        val url = "https://www.instagram.com/$username/"
        val attemptOrder = ssrProfileOrder(preferredSsrProfileIndex)
        var lastReason = "empty"
        var allLoginWall = true

        for ((attemptIdx, profileIdx) in attemptOrder.withIndex()) {
            val profile = SSR_PROFILES[profileIdx]
            if (attemptIdx > 0) {
                // Break any stale rate-limited HTTP/2 socket before trying an alternate SSR profile
                runCatching { client.connectionPool.evictAll() }
                try {
                    Thread.sleep(350L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }

            val requestBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", profile.userAgent)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")

            if (profile.sendSecFetch) {
                requestBuilder
                    .header("Sec-Fetch-Dest", "document")
                    .header("Sec-Fetch-Mode", "navigate")
                    .header("Sec-Fetch-Site", "none")
            }
            if (attemptIdx > 0) {
                requestBuilder.header("Connection", "close")
            }

            // Strictly zero-login: NEVER attach logged-in user cookies to HTML profile scraping
            val outcome: Pair<InstagramProfileSnapshot?, String> = client.newCall(requestBuilder.build()).execute().use { response ->
                if (response.code == 404) {
                    AppLogger.w(TAG, "fetchViaHtml(@$username, ${profile.name}) HTTP 404 -> profile not found")
                    throw ProfileNotFoundException(username, "Instagram returned HTTP 404 for @$username")
                }
                if (response.code != 200) {
                    val loc = response.header("Location") ?: "-"
                    val isLoginWall = response.code == 302 && (loc.contains("is_from_rle") || loc.contains("/accounts/login"))
                    if (!isLoginWall) allLoginWall = false
                    AppLogger.w(TAG, "fetchViaHtml(@$username, ${profile.name}) HTTP ${response.code} location=$loc")
                    return@use null to if (isLoginWall) "login_wall" else "http_${response.code}"
                }
                val html = response.body?.string()
                if (html.isNullOrBlank()) {
                    allLoginWall = false
                    return@use null to "empty"
                }
                if (isHtmlNotFoundPage(html)) {
                    AppLogger.w(TAG, "fetchViaHtml(@$username, ${profile.name}) HTTP 200 not-found marker -> profile not found")
                    throw ProfileNotFoundException(username, "Instagram page not available for @$username")
                }

                val parsed = parseSsrProfileHtmlFull(html, username)
                if (parsed == null) {
                    allLoginWall = false
                    AppLogger.d(TAG, "fetchViaHtml(@$username, ${profile.name}) HTTP 200 contained no user metadata (len=${html.length}); discarding empty shell")
                    return@use null to "empty_shell"
                }
                parsed to profile.name
            }

            if (outcome.first != null) {
                preferredSsrProfileIndex = profileIdx
                return outcome
            }
            lastReason = outcome.second

            // When this IP already has an active RLE strike, stop after 1 canary probe instead of sending 3 back-to-back 302s
            if (lastReason == "login_wall" && (singleCanaryOnRle || anonymousSsrRleStrikes > 0)) {
                break
            }
        }

        if (allLoginWall || lastReason == "login_wall") {
            val cooldownMs = recordAnonymousRleHit()
            AppLogger.w(
                TAG,
                "fetchViaHtml(@$username) IP login_wall confirmed (strike #$anonymousSsrRleStrikes); pausing anonymous SSR for ${cooldownMs / 60_000L}m"
            )
        }
        return null to lastReason
    }

    internal fun parseProfileAndPostsFromEmbedHtml(
        html: String,
        targetUsername: String
    ): Pair<InstagramProfileSnapshot?, List<InstagramPostItem>> {
        if (html.isBlank()) return null to emptyList()
        val cleanTarget = targetUsername.trim().trimStart('@').lowercase(Locale.ROOT)
        if (!isValidInstagramUsername(cleanTarget)) return null to emptyList()

        // Instagram /<username>/embed/ embeds structured JSON inside "contextJSON":"{...}"
        val ctxMatcher = EMBED_CONTEXT_JSON_PATTERN.matcher(html)
        if (!ctxMatcher.find()) return null to emptyList()
        val rawEscaped = ctxMatcher.group(1) ?: return null to emptyList()

        val decodedJson = try {
            gson.fromJson("\"$rawEscaped\"", String::class.java)
        } catch (_: Exception) {
            null
        } ?: return null to emptyList()

        val root = try {
            gson.fromJson(decodedJson, JsonObject::class.java)
        } catch (_: Exception) {
            null
        } ?: return null to emptyList()

        val ctx = root.getAsJsonObject("context") ?: root
        val returnedUser = ctx.get("username")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
            ?.asString?.trim()?.lowercase(Locale.ROOT)

        val mediaArray = ctx.getAsJsonArray("graphql_media")
        val firstOwner = mediaArray?.firstOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject
            ?.getAsJsonObject("shortcode_media")
            ?.getAsJsonObject("owner")
        val ownerUser = firstOwner?.get("username")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
            ?.asString?.trim()?.lowercase(Locale.ROOT)

        val effectiveUser = returnedUser ?: ownerUser
        if (effectiveUser.isNullOrBlank() || effectiveUser != cleanTarget) {
            AppLogger.w(TAG, "parseProfileAndPostsFromEmbedHtml username mismatch: requested=@$cleanTarget got=@$effectiveUser")
            return null to emptyList()
        }

        val ownerId = ctx.get("owner_id")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
            ?.takeIf { it.isNotBlank() && it.all(Char::isDigit) }
            ?: firstOwner?.get("id")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
                ?.takeIf { it.isNotBlank() && it.all(Char::isDigit) }

        val fullName = ctx.get("full_name")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
            ?.asString?.cleanDisplayText().orEmpty()
        val picUrl = ctx.get("profile_pic_url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
            ?.asString?.trim()?.takeIf { it.startsWith("http") }
            ?: firstOwner?.get("profile_pic_url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
                ?.asString?.trim()?.takeIf { it.startsWith("http") }
        val followers = ctx.get("followers_count")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asLong
            ?: firstOwner?.getAsJsonObject("edge_followed_by")?.get("count")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asLong
            ?: 0L
        val postsCount = ctx.get("posts_count")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asLong
            ?: firstOwner?.getAsJsonObject("edge_owner_to_timeline_media")?.get("count")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asLong
            ?: 0L
        val isPrivate = firstOwner?.get("is_private")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asBoolean
            ?: ctx.get("is_private")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asBoolean
            ?: false

        val snapshot = InstagramProfileSnapshot(
            username = cleanTarget,
            instagramId = ownerId,
            fullName = fullName,
            biography = "",
            isPrivate = isPrivate,
            followersCount = followers,
            followingCount = 0L,
            mediaCount = postsCount,
            profilePicUrl = picUrl,
            latestStoryAt = 0L,
            biographyAvailable = false
        )
        if (!isPlausibleProfileSnapshot(snapshot)) return null to emptyList()

        val posts = mutableListOf<InstagramPostItem>()
        val seenCodes = hashSetOf<String>()
        mediaArray?.forEach { elem ->
            val sm = elem?.takeIf { it.isJsonObject }?.asJsonObject
                ?.getAsJsonObject("shortcode_media") ?: return@forEach
            if (isSponsoredOrForeignPostNode(sm, cleanTarget)) return@forEach
            val shortcode = sm.get("shortcode")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim().orEmpty()
            if (shortcode.isBlank() || !seenCodes.add(shortcode)) return@forEach

            val isVideo = sm.get("is_video")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asBoolean ?: false
            val displayUrl = sm.get("display_url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim().orEmpty()
                .ifBlank {
                    sm.getAsJsonArray("display_resources")
                        ?.lastOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
                        ?.get("src")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim().orEmpty()
                }
                .ifBlank { "https://www.instagram.com/p/$shortcode/media/?size=l" }
            val videoUrl = if (isVideo) {
                sm.get("video_url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
            } else null
            val slides = extractSidecarSlides(sm)
            val resolvedType = when {
                slides.size > 1 -> "carousel"
                isVideo -> "video"
                else -> "image"
            }
            val captionEdges = sm.getAsJsonObject("edge_media_to_caption")?.getAsJsonArray("edges")
            val caption = captionEdges?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
                ?.getAsJsonObject("node")?.get("text")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
                ?.asString?.cleanDisplayText().orEmpty()
            val likes = sm.getAsJsonObject("edge_liked_by")?.get("count")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt
                ?: sm.getAsJsonObject("edge_media_preview_like")?.get("count")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt
                ?: 0
            val comments = sm.getAsJsonObject("edge_media_to_comment")?.get("count")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt
                ?: sm.get("commenter_count")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt
                ?: 0
            val takenAtSec = sm.get("taken_at_timestamp")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asLong
                ?: (System.currentTimeMillis() / 1000L)

            posts.add(
                InstagramPostItem(
                    id = shortcode,
                    shortcode = shortcode,
                    mediaType = resolvedType,
                    displayUrl = displayUrl,
                    videoUrl = videoUrl,
                    caption = caption,
                    timestamp = takenAtSec * 1000L,
                    likeCount = likes.coerceAtLeast(0),
                    commentCount = comments.coerceAtLeast(0),
                    slides = slides
                )
            )
        }

        return snapshot to posts
    }

    private fun fetchViaProfileEmbed(username: String): Pair<InstagramProfileSnapshot?, List<InstagramPostItem>> {
        val cleanUser = username.trim().trimStart('@').lowercase(Locale.ROOT)
        val url = "https://www.instagram.com/$cleanUser/embed/"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", MOBILE_SAFARI_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()

        // NEVER throw ProfileNotFoundException here: Instagram renders EmbedBrokenMedia for private accounts too!
        return client.newCall(req).execute().use { response ->
            if (response.code != 200) {
                AppLogger.d(TAG, "fetchViaProfileEmbed(@$cleanUser) HTTP ${response.code}")
                return@use null to emptyList()
            }
            val html = response.body?.string().orEmpty()
            if (html.isBlank()) return@use null to emptyList()
            val parsed = parseProfileAndPostsFromEmbedHtml(html, cleanUser)
            if (parsed.second.isNotEmpty()) {
                embedPostsCache[cleanUser] = System.currentTimeMillis() to parsed.second
            }
            parsed
        }
    }

    private fun getCachedOrFetchEmbedPosts(username: String, limit: Int): List<InstagramPostItem> {
        val cleanUser = username.trim().trimStart('@').lowercase(Locale.ROOT)
        val now = System.currentTimeMillis()
        val cached = embedPostsCache[cleanUser]
        if (cached != null && (now - cached.first) < EMBED_POSTS_CACHE_TTL_MS && cached.second.isNotEmpty()) {
            return cached.second.take(limit)
        }
        return try {
            fetchViaProfileEmbed(cleanUser).second.take(limit)
        } catch (e: Exception) {
            AppLogger.w(TAG, "Profile embed posts fallback failed for @$cleanUser: ${e.message}")
            emptyList()
        }
    }

    private fun parseSsrProfileHtmlFull(html: String, username: String): InstagramProfileSnapshot? {
        // Prefer exact structured SSR user JSON matched strictly by target username
        val structured = parseProfileFromSsrHtml(html, username)

        var followers = structured?.followersCount ?: 0L
        var following = structured?.followingCount ?: 0L
        var posts = structured?.mediaCount ?: 0L
        var id: String? = structured?.instagramId
        var fullName = structured?.fullName.orEmpty()
        var bio = structured?.biography.orEmpty()
        var isPrivate = structured?.isPrivate ?: false
        var picUrl: String? = structured?.profilePicUrl
        var latestStoryAt = structured?.latestStoryAt ?: 0L

        if (structured == null) {
            // 1. Extract follower_count
            val followerMatcher = Pattern.compile("\"follower_count\":\\s*(\\d+)").matcher(html)
            if (followerMatcher.find()) {
                followers = followerMatcher.group(1)?.toLongOrNull() ?: 0L
            }

            // 2. Extract following_count
            val followingMatcher = Pattern.compile("\"following_count\":\\s*(\\d+)").matcher(html)
            if (followingMatcher.find()) {
                following = followingMatcher.group(1)?.toLongOrNull() ?: 0L
            }

            // 3. Extract pk / ID (multi-pattern fallback)
            val pkPatterns = listOf(
                Pattern.compile("\"pk\":\\s*\"?(\\d+)\"?"),
                Pattern.compile("\"profile_id\":\\s*\"?(\\d+)\"?"),
                Pattern.compile("<meta\\s+property=\"instapp:owner_user_id\"\\s+content=\"(\\d+)\""),
                Pattern.compile("<meta\\s+property=\"al:ios:url\"\\s+content=\"instagram://user\\?id=(\\d+)\""),
                Pattern.compile("instagram://user\\?id=(\\d+)"),
                Pattern.compile("\"owner\":\\s*\\{\\s*\"id\":\\s*\"?(\\d+)\"?")
            )
            for (p in pkPatterns) {
                val m = p.matcher(html)
                if (m.find()) {
                    id = m.group(1)
                    if (!id.isNullOrBlank()) break
                }
            }

            // 4. Extract is_private
            val privateMatcher = Pattern.compile("\"is_private\":\\s*(true|false)").matcher(html)
            if (privateMatcher.find()) {
                isPrivate = privateMatcher.group(1).equals("true", ignoreCase = true)
            }

            // 5. Extract full_name
            val nameMatcher = Pattern.compile("\"full_name\":\\s*\"([^\"]*)\"").matcher(html)
            if (nameMatcher.find()) {
                fullName = unescapeJson(nameMatcher.group(1) ?: "")
            }

            // 6. Extract biography
            val bioMatcher = Pattern.compile("\"biography\":\\s*\"([^\"]*)\"").matcher(html)
            if (bioMatcher.find()) {
                bio = unescapeJson(bioMatcher.group(1) ?: "")
            }

            // 7. Extract profile_pic_url
            val picMatcher = Pattern.compile("\"profile_pic_url_hd\":\"([^\"]+)\"|\"profile_pic_url\":\"([^\"]+)\"").matcher(html)
            if (picMatcher.find()) {
                val rawUrl = picMatcher.group(1) ?: picMatcher.group(2)
                if (rawUrl != null) {
                    picUrl = unescapeJson(rawUrl)
                }
            }
        }

        // 8. Extract media / post count if still missing
        if (posts == 0L) {
            val mediaPatterns = listOf(
                Pattern.compile("\"edge_owner_to_timeline_media\":\\s*\\{\\s*\"count\":\\s*(\\d+)"),
                Pattern.compile("\"media_count\":\\s*(\\d+)"),
                Pattern.compile("\"posts_count\":\\s*(\\d+)"),
                Pattern.compile("\"edge_felix_video_timeline\":\\s*\\{\\s*\"count\":\\s*(\\d+)")
            )
            for (p in mediaPatterns) {
                val m = p.matcher(html)
                if (m.find()) {
                    val countVal = m.group(1)?.toLongOrNull() ?: 0L
                    if (countVal > 0L) {
                        posts = countVal
                        break
                    }
                }
            }
        }

        // 9. Fallback og:description if posts or followers are missing
        if (posts == 0L || (followers == 0L && following == 0L)) {
            val descPatterns = listOf(
                Pattern.compile("<meta\\s+(?:name|property)=\"(?:description|og:description)\"\\s+content=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE),
                Pattern.compile("\"description\":\\s*\"([^\"]+)\"")
            )
            for (dp in descPatterns) {
                val descMatcher = dp.matcher(html)
                if (descMatcher.find()) {
                    val desc = decodeHtmlEntities(descMatcher.group(1) ?: "")
                    val countPattern = Pattern.compile("([\\d,.]+[KkMmBb]?)\\s+(?:Followers|Takipçi|Подписчик|İzləyici)[^,;]*[,;]\\s*([\\d,.]+[KkMmBb]?)\\s+(?:Following|Takip|Подписк|İzlənilən)[^,;]*[,;]\\s*([\\d,.]+[KkMmBb]?)\\s+(?:Posts|Gönderi|Публикац|Paylaşım)", Pattern.CASE_INSENSITIVE)
                    val countMatcher = countPattern.matcher(desc)
                    if (countMatcher.find()) {
                        if (followers == 0L) followers = parseFormattedNumber(countMatcher.group(1) ?: "0")
                        if (following == 0L) following = parseFormattedNumber(countMatcher.group(2) ?: "0")
                        if (posts == 0L) posts = parseFormattedNumber(countMatcher.group(3) ?: "0")
                        break
                    } else {
                        val genericPattern = Pattern.compile("([\\d,.]+[KkMmBb]?)\\s+[^,;]+[,;]\\s*([\\d,.]+[KkMmBb]?)\\s+[^,;]+[,;]\\s*([\\d,.]+[KkMmBb]?)\\s+", Pattern.CASE_INSENSITIVE)
                        val gm = genericPattern.matcher(desc)
                        if (gm.find()) {
                            if (followers == 0L) followers = parseFormattedNumber(gm.group(1) ?: "0")
                            if (following == 0L) following = parseFormattedNumber(gm.group(2) ?: "0")
                            if (posts == 0L) posts = parseFormattedNumber(gm.group(3) ?: "0")
                            break
                        }
                    }
                }
            }
        }

        if (fullName.isBlank()) {
            val titleMatcher = Pattern.compile("<meta\\s+property=\"og:title\"\\s+content=\"([^\"]+)\"").matcher(html)
            if (titleMatcher.find()) {
                val title = decodeHtmlEntities(titleMatcher.group(1) ?: "")
                val candidate = title.substringBefore("(").trim()
                if (candidate.isNotBlank() &&
                    !candidate.equals("Instagram", ignoreCase = true) &&
                    !candidate.contains("Page Not Found", ignoreCase = true) &&
                    !candidate.contains("Login", ignoreCase = true)
                ) {
                    fullName = candidate.cleanDisplayText()
                }
            }
        }

        // 10. Extract active 24h story signal if structured payload omitted it
        if (latestStoryAt == 0L && structured == null) {
            val storyMatcher = Pattern.compile("\"latest_reel_media\"\\s*:\\s*(\\d+)").matcher(html)
            if (storyMatcher.find()) {
                val sec = storyMatcher.group(1)?.toLongOrNull() ?: 0L
                if (sec > 0L) {
                    latestStoryAt = sec * 1000L
                }
            }
        }

        val candidate = InstagramProfileSnapshot(
            username = username,
            instagramId = id,
            fullName = fullName,
            biography = bio,
            isPrivate = isPrivate,
            followersCount = followers,
            followingCount = following,
            mediaCount = posts,
            profilePicUrl = picUrl,
            latestStoryAt = latestStoryAt
        )
        // NEVER return an empty shell HTML response as a fake open 0/0 profile
        return if (isPlausibleProfileSnapshot(candidate)) candidate else null
    }

    private fun fetchViaWebApi(username: String, cookieString: String?): InstagramProfileSnapshot? {
        val url = "https://www.instagram.com/api/v1/users/web_profile_info/?username=$username"
        val effectiveCookie = if (!cookieString.isNullOrBlank()) cookieString else getOrFetchGuestCookies()
        val requestBuilder = Request.Builder().url(url)

        if (!effectiveCookie.isNullOrBlank()) {
            applyAuthenticatedApiHeaders(
                builder = requestBuilder,
                cookieString = effectiveCookie,
                referer = "https://www.instagram.com/$username/"
            )
        } else {
            requestBuilder
                .header("User-Agent", DESKTOP_CHROME_UA)
                .header("X-IG-App-ID", APP_ID)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Referer", "https://www.instagram.com/$username/")
                .header("Accept", "*/*")
        }

        clientWithRedirects.newCall(requestBuilder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val isAuth = !cookieString.isNullOrBlank()
            if (!response.isSuccessful) {
                if (isAuth && response.code == 404 && (body.contains("user_not_found", ignoreCase = true) || body.contains("User not found", ignoreCase = true))) {
                    throw ProfileNotFoundException(username, "Auth web_profile_info HTTP 404 user_not_found")
                }
                if (!isAuth && response.code in listOf(401, 403, 404, 429)) {
                    guestWebApiBlockedUntilMs = System.currentTimeMillis() + 15L * 60L * 1000L
                }
                AppLogger.d(TAG, "fetchViaWebApi(@$username, auth=$isAuth) HTTP ${response.code}")
                return null
            }
            if (!body.startsWith("{")) {
                AppLogger.d(TAG, "fetchViaWebApi(@$username, auth=$isAuth) non-JSON (len=${body.length})")
                return null
            }

            val root = gson.fromJson(body, JsonObject::class.java) ?: return null
            val data = root.getAsJsonObject("data") ?: return null
            val userEl = data.get("user")
            if (userEl != null && userEl.isJsonNull && root.get("status")?.takeIf { it.isJsonPrimitive }?.asString == "ok") {
                throw ProfileNotFoundException(username, "web_profile_info returned data.user=null (status=ok)")
            }
            val user = userEl?.takeIf { it.isJsonObject }?.asJsonObject ?: return null

            // Strict identity guard: reject any response whose username does not match requested target
            val returnedUsername = user.get("username")?.takeIf { !it.isJsonNull }?.asString?.trim()
            if (!returnedUsername.isNullOrBlank() && !returnedUsername.equals(username, ignoreCase = true)) {
                AppLogger.w(TAG, "web_profile_info username mismatch: requested=@$username got=@$returnedUsername; discarding")
                return null
            }

            val id = user.get("id")?.takeIf { !it.isJsonNull }?.asString
            val fullName = user.get("full_name")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText() ?: ""
            val bio = user.get("biography")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText() ?: ""
            val isPrivate = user.get("is_private")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
            val followedByViewer = (user.get("followed_by_viewer")?.takeIf { !it.isJsonNull }?.asBoolean == true) ||
                (user.getAsJsonObject("friendship_status")?.get("following")?.takeIf { !it.isJsonNull }?.asBoolean == true)
            val followers = user.getAsJsonObject("edge_followed_by")?.get("count")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
            val following = user.getAsJsonObject("edge_follow")?.get("count")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
            val mediaCount = user.getAsJsonObject("edge_owner_to_timeline_media")?.get("count")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
            val picUrl = extractBestProfilePicUrl(user)
            val latestReelSec = user.get("latest_reel_media")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
            val latestStoryAt = if (latestReelSec > 0L) latestReelSec * 1000L else 0L

            return InstagramProfileSnapshot(
                username = username,
                instagramId = id,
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
        }
    }

    private fun fetchViaGraphQLHash(username: String, cookieString: String?): InstagramProfileSnapshot? {
        val url = "https://www.instagram.com/graphql/query/?query_hash=69cba40317214236af40e7efa697781d&variables=%7B%22user_name%22%3A%22$username%22%7D"
        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36")
            .header("X-IG-App-ID", APP_ID)
            .header("Referer", "https://www.instagram.com/$username/")
            .header("Accept", "*/*")

        if (!cookieString.isNullOrBlank()) {
            requestBuilder.header("Cookie", cookieString)
        }

        return try {
            clientWithRedirects.newCall(requestBuilder.build()).execute().use { response ->
                val isGuest = cookieString.isNullOrBlank()
                if (!response.isSuccessful) {
                    if (isGuest && response.code in listOf(400, 401, 403, 404, 429)) {
                        guestGqlHashBlockedUntilMs = System.currentTimeMillis() + 30L * 60L * 1000L
                    }
                    return null
                }
                val body = response.body?.string()?.trimStart() ?: return null
                if (!body.startsWith("{")) {
                    if (isGuest) guestGqlHashBlockedUntilMs = System.currentTimeMillis() + 30L * 60L * 1000L
                    return null
                }
                val root = gson.fromJson(body, JsonObject::class.java) ?: return null
                val data = root.getAsJsonObject("data") ?: return null
                val user = data.getAsJsonObject("user") ?: return null

                val returnedUsername = user.get("username")?.takeIf { !it.isJsonNull }?.asString?.trim()
                if (!returnedUsername.isNullOrBlank() && !returnedUsername.equals(username, ignoreCase = true)) {
                    return null
                }

                val id = user.get("id")?.asString
                val fullName = user.get("full_name")?.asString ?: ""
                val bio = user.get("biography")?.asString ?: ""
                val isPrivate = user.get("is_private")?.asBoolean ?: false
                val followers = user.getAsJsonObject("edge_followed_by")?.get("count")?.asLong ?: 0L
                val following = user.getAsJsonObject("edge_follow")?.get("count")?.asLong ?: 0L
                val mediaCount = user.getAsJsonObject("edge_owner_to_timeline_media")?.get("count")?.asLong ?: 0L
                val picUrl = extractBestProfilePicUrl(user)

                InstagramProfileSnapshot(
                    username = username,
                    instagramId = id,
                    fullName = fullName,
                    biography = bio,
                    isPrivate = isPrivate,
                    followersCount = followers,
                    followingCount = following,
                    mediaCount = mediaCount,
                    profilePicUrl = picUrl
                )
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "GraphQL hash query failed for @$username: ${e.message}")
            null
        }
    }

    private fun unescapeJson(input: String): String {
        val sb = StringBuilder()
        var i = 0
        val len = input.length
        while (i < len) {
            val c = input[i]
            if (c == '\\' && i + 1 < len) {
                val next = input[i + 1]
                when (next) {
                    'u' -> {
                        if (i + 5 < len) {
                            try {
                                val hex = input.substring(i + 2, i + 6)
                                sb.append(hex.toInt(16).toChar())
                                i += 6
                                continue
                            } catch (_: Exception) {
                                sb.append(c)
                            }
                        }
                    }
                    'n' -> {
                        sb.append('\n')
                        i += 2
                        continue
                    }
                    'r' -> {
                        sb.append('\r')
                        i += 2
                        continue
                    }
                    't' -> {
                        sb.append('\t')
                        i += 2
                        continue
                    }
                    'b' -> {
                        sb.append('\b')
                        i += 2
                        continue
                    }
                    'f' -> {
                        sb.append('\u000c')
                        i += 2
                        continue
                    }
                    '/' -> {
                        sb.append('/')
                        i += 2
                        continue
                    }
                    '\\' -> {
                        sb.append('\\')
                        i += 2
                        continue
                    }
                    '\"' -> {
                        sb.append('\"')
                        i += 2
                        continue
                    }
                    '\'' -> {
                        sb.append('\'')
                        i += 2
                        continue
                    }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString().cleanDisplayText()
    }

    private fun parseFormattedNumber(text: String): Long {
        val raw = text.trim()
        if (raw.isBlank()) return 0L
        return try {
            val upper = raw.uppercase(Locale.ROOT)
            when {
                upper.endsWith("K") -> {
                    val num = upper.removeSuffix("K").replace(",", ".").trim().toDoubleOrNull() ?: 0.0
                    (num * 1_000.0).toLong()
                }
                upper.endsWith("M") -> {
                    val num = upper.removeSuffix("M").replace(",", ".").trim().toDoubleOrNull() ?: 0.0
                    (num * 1_000_000.0).toLong()
                }
                upper.endsWith("B") -> {
                    val num = upper.removeSuffix("B").replace(",", ".").trim().toDoubleOrNull() ?: 0.0
                    (num * 1_000_000_000.0).toLong()
                }
                else -> {
                    val clean = raw.replace(",", "").replace(".", "").trim()
                    clean.toLongOrNull() ?: 0L
                }
            }
        } catch (_: Exception) {
            0L
        }
    }

    fun downloadImage(url: String, destFile: File): Long {
        destFile.parentFile?.mkdirs()
        val attempts = listOf(
            Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_CHROME_UA)
                .header("Referer", "https://www.instagram.com/")
                .header("Accept", "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8")
                .build(),
            Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_CHROME_UA)
                .header("Accept", "image/*,*/*;q=0.8")
                .build()
        )
        for ((idx, request) in attempts.withIndex()) {
            try {
                clientWithRedirects.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        AppLogger.w(TAG, "downloadImage attempt#${idx + 1} HTTP ${response.code} for ${destFile.name}")
                        return@use
                    }
                    val bytes = response.body?.bytes() ?: return@use
                    if (bytes.isEmpty()) return@use
                    FileOutputStream(destFile).use { it.write(bytes) }
                    AppLogger.d(TAG, "downloadImage OK (${bytes.size} B) -> ${destFile.name}")
                    return bytes.size.toLong()
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "downloadImage attempt#${idx + 1} error for ${destFile.name}: ${e.message}")
            }
        }
        AppLogger.e(TAG, "downloadImage FAILED for ${destFile.name}")
        return 0L
    }

    data class FriendshipListResult(
        val users: List<InstagramUserSummary>,
        val reachedEnd: Boolean,
        val rateLimited: Boolean = false
    )

    private fun fetchFriendshipListPaginatedDetailed(
        userId: String,
        kind: String, // "followers" or "following"
        cookieString: String?,
        limit: Int = 500
    ): FriendshipListResult {
        val cleanId = userId.trim()
        if (cleanId.isBlank() || !cleanId.all { it.isDigit() }) {
            AppLogger.w(TAG, "fetchFriendshipListPaginated($kind) skipped: non-numeric userId='$cleanId'")
            return FriendshipListResult(emptyList(), reachedEnd = false)
        }
        val nowMs = System.currentTimeMillis()
        if (nowMs < friendshipsRateLimitUntilMs) {
            return FriendshipListResult(emptyList(), reachedEnd = false, rateLimited = true)
        }
        val targetLimit = limit.coerceIn(1, 2500)
        val hasSession = !cookieString.isNullOrBlank()
        val seen = LinkedHashMap<String, InstagramUserSummary>()

        // Tier 1: Authenticated Mobile (i.instagram.com) + Web (www.instagram.com) v1 REST with next_max_id pagination
        if (hasSession) {
            var nextMaxId: String? = null
            var reachedEndCleanly = false
            val maxPages = ((targetLimit + 49) / 50).coerceIn(1, 50)
            for (page in 1..maxPages) {
                if (seen.size >= targetLimit) break
                val pageSize = (targetLimit - seen.size).coerceAtMost(100)
                val maxQ = if (!nextMaxId.isNullOrBlank()) "&max_id=${URLEncoder.encode(nextMaxId, "UTF-8")}" else ""
                val searchQ = if (kind == "followers") "&search_surface=follow_list_page" else ""
                val referer = "https://www.instagram.com/"
                val candidates = buildList {
                    if (System.currentTimeMillis() >= mobileApiBlockedUntilMs) {
                        add("https://i.instagram.com/api/v1/friendships/$cleanId/$kind/?count=$pageSize$maxQ" to IG_ANDROID_APP_UA)
                    }
                    add("https://www.instagram.com/api/v1/friendships/$cleanId/$kind/?count=$pageSize$searchQ$maxQ" to DESKTOP_CHROME_UA)
                }

                var pageOk = false
                var rateLimited = false
                var pageNextCursor: String? = null
                val beforeSize = seen.size

                for ((url, ua) in candidates) {
                    try {
                        val reqBuilder = applyAuthenticatedApiHeaders(
                            builder = Request.Builder().url(url),
                            cookieString = cookieString!!,
                            referer = referer,
                            userAgent = ua
                        )
                        clientWithRedirects.newCall(reqBuilder.build()).execute().use { response ->
                            val body = response.body?.string()?.trimStart().orEmpty()
                            if (response.isSuccessful && body.startsWith("{")) {
                                val parsed = parseUsersList(body)
                                if (parsed.isNotEmpty() || body.contains("\"users\"")) {
                                    pageOk = true
                                    for (u in parsed) {
                                        if (seen.size >= targetLimit) break
                                        val key = u.id.takeIf { it.isNotBlank() && it.all(Char::isDigit) } ?: u.username.lowercase()
                                        seen.putIfAbsent(key, u)
                                    }
                                    val root = try { gson.fromJson(body, JsonObject::class.java) } catch (_: Exception) { null }
                                    pageNextCursor = root?.get("next_max_id")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                                }
                            } else {
                                if (response.code == 429) {
                                    friendshipsRateLimitUntilMs = System.currentTimeMillis() + 15L * 60L * 1000L
                                    rateLimited = true
                                    AppLogger.w(TAG, "friendships/$kind HTTP 429; cooling down friendship list sync for 15m")
                                } else if ((response.code == 403 || response.code == 401) && url.startsWith("https://i.instagram.com/")) {
                                    mobileApiBlockedUntilMs = System.currentTimeMillis() + 30L * 60L * 1000L
                                    AppLogger.d(TAG, "friendships/$kind i.instagram.com HTTP ${response.code}; cooling down Mobile API for 30m")
                                } else {
                                    AppLogger.d(TAG, "friendships/$kind page#$page HTTP ${response.code} (${url.substringBefore("?")})")
                                }
                            }
                        }
                    } catch (e: Exception) {
                        AppLogger.w(TAG, "friendships/$kind page#$page error: ${e.message}")
                    }
                    if (pageOk || rateLimited) break
                }

                if (rateLimited) {
                    return FriendshipListResult(seen.values.toList(), reachedEnd = false, rateLimited = true)
                }
                if (!pageOk) {
                    // Mid-pagination failure: list is partial, do NOT claim reachedEnd!
                    return FriendshipListResult(seen.values.toList(), reachedEnd = false)
                }
                if (pageNextCursor.isNullOrBlank()) {
                    // API explicitly returned no further pages
                    reachedEndCleanly = true
                    break
                }
                if (pageNextCursor == nextMaxId || seen.size == beforeSize) {
                    // Stalled cursor while more pages might exist
                    reachedEndCleanly = false
                    break
                }
                nextMaxId = pageNextCursor
                try { Thread.sleep(220L) } catch (_: InterruptedException) { break }
            }

            if (seen.isNotEmpty()) {
                AppLogger.i(TAG, "fetchFriendshipListPaginated($kind, uid=$cleanId) Tier1 OK: ${seen.size} users (reachedEnd=$reachedEndCleanly)")
                return FriendshipListResult(seen.values.toList(), reachedEnd = reachedEndCleanly)
            }
        }

        // Skip legacy GraphQL if rate-limited or legacy query_hash endpoint is known dead
        if (System.currentTimeMillis() < friendshipsRateLimitUntilMs || System.currentTimeMillis() < highlightsGraphqlDeadUntilMs) {
            return FriendshipListResult(emptyList(), reachedEnd = false)
        }

        // Tier 2: GraphQL cursor pagination fallback
        val qHash = if (kind == "followers") "5aedd8a53048e9663c401fa0098046e7" else "d04b0a864b4b54837c0d870b0e77e076"
        val edgeKey = if (kind == "followers") "edge_followed_by" else "edge_follow"
        var cursor: String? = null
        var gqlReachedEnd = false
        for (page in 1..15) {
            if (seen.size >= targetLimit) break
            val vars = if (cursor.isNullOrBlank()) {
                """{"id":"$cleanId","first":${(targetLimit - seen.size).coerceAtMost(50)}}"""
            } else {
                """{"id":"$cleanId","first":${(targetLimit - seen.size).coerceAtMost(50)},"after":"$cursor"}"""
            }
            val gqlUrl = "https://www.instagram.com/graphql/query/?query_hash=$qHash&variables=${URLEncoder.encode(vars, "UTF-8")}"
            val gqlReq = Request.Builder().url(gqlUrl)
            if (hasSession) {
                applyAuthenticatedApiHeaders(gqlReq, cookieString!!, "https://www.instagram.com/", DESKTOP_CHROME_UA)
            } else {
                gqlReq
                    .header("User-Agent", DESKTOP_CHROME_UA)
                    .header("X-IG-App-ID", APP_ID)
                    .header("Referer", "https://www.instagram.com/")
                    .header("Accept", "*/*")
            }

            var hasNext = false
            var nextCursor: String? = null
            var gqlPageOk = false
            val beforeSize = seen.size
            try {
                clientWithRedirects.newCall(gqlReq.build()).execute().use { response ->
                    val body = response.body?.string()?.trimStart().orEmpty()
                    if (response.code == 429) {
                        friendshipsRateLimitUntilMs = System.currentTimeMillis() + 15L * 60L * 1000L
                        AppLogger.w(TAG, "GraphQL $kind HTTP 429; cooling down friendship sync for 15m")
                        return FriendshipListResult(seen.values.toList(), reachedEnd = false, rateLimited = true)
                    }
                    if (response.isSuccessful && body.startsWith("{")) {
                        gqlPageOk = true
                        val parsed = parseGraphQLUsersList(body, edgeKey)
                        for (u in parsed) {
                            if (seen.size >= targetLimit) break
                            val key = u.id.takeIf { it.isNotBlank() && it.all(Char::isDigit) } ?: u.username.lowercase()
                            seen.putIfAbsent(key, u)
                        }
                        val root = try { gson.fromJson(body, JsonObject::class.java) } catch (_: Exception) { null }
                        val pageInfo = root?.getAsJsonObject("data")?.getAsJsonObject("user")
                            ?.getAsJsonObject(edgeKey)?.getAsJsonObject("page_info")
                        hasNext = pageInfo?.get("has_next_page")?.takeIf { !it.isJsonNull }?.asBoolean == true
                        nextCursor = pageInfo?.get("end_cursor")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                    }
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "GraphQL $kind page#$page failed: ${e.message}")
                break
            }
            if (!gqlPageOk) break
            if (!hasNext) {
                gqlReachedEnd = true
                break
            }
            if (nextCursor.isNullOrBlank() || seen.size == beforeSize) break
            cursor = nextCursor
            try { Thread.sleep(250L) } catch (_: InterruptedException) { break }
        }

        return FriendshipListResult(seen.values.toList(), reachedEnd = gqlReachedEnd)
    }

    fun fetchFollowersListDetailed(
        userId: String,
        cookieString: String?,
        limit: Int = 1200,
        username: String? = null,
        profileGatewayPolicy: String? = null
    ): FriendshipListResult {
        val hasSession = !cookieString.isNullOrBlank()
        val cleanUser = username?.trim()?.trimStart('@').orEmpty()
        val gw = relayGatewayClient
        if (gw != null && cleanUser.isNotBlank() && gw.manager.shouldTryFirst(GatewayFeature.AUDIENCE, hasSession, profileGatewayPolicy)) {
            val res = gw.fetchFollowers(cleanUser)
            if (res.status.hasUsableData || res.status == GatewayCallStatus.EMPTY) {
                AppLogger.i(TAG, "fetchFollowers(@$cleanUser) T0-CloudGateway OK (${res.data.size} users, partial=${res.hasNextPage})")
                return FriendshipListResult(res.data.take(limit), reachedEnd = !res.hasNextPage)
            }
        }
        val direct = fetchFriendshipListPaginatedDetailed(userId, "followers", cookieString, limit)
        if (direct.users.isNotEmpty() || gw == null || cleanUser.isBlank()) return direct
        if (!gw.manager.shouldTryFirst(GatewayFeature.AUDIENCE, hasSession, profileGatewayPolicy) &&
            gw.manager.shouldTryAsFallback(GatewayFeature.AUDIENCE, profileGatewayPolicy)
        ) {
            val res = gw.fetchFollowers(cleanUser)
            if (res.status.hasUsableData) {
                AppLogger.i(TAG, "fetchFollowers(@$cleanUser) CloudGateway-Fallback OK (${res.data.size} users)")
                return FriendshipListResult(res.data.take(limit), reachedEnd = !res.hasNextPage)
            }
        }
        return direct
    }

    fun fetchFollowingListDetailed(
        userId: String,
        cookieString: String?,
        limit: Int = 1200,
        username: String? = null,
        profileGatewayPolicy: String? = null
    ): FriendshipListResult {
        val hasSession = !cookieString.isNullOrBlank()
        val cleanUser = username?.trim()?.trimStart('@').orEmpty()
        val gw = relayGatewayClient
        if (gw != null && cleanUser.isNotBlank() && gw.manager.shouldTryFirst(GatewayFeature.AUDIENCE, hasSession, profileGatewayPolicy)) {
            val res = gw.fetchFollowings(cleanUser)
            if (res.status.hasUsableData || res.status == GatewayCallStatus.EMPTY) {
                AppLogger.i(TAG, "fetchFollowing(@$cleanUser) T0-CloudGateway OK (${res.data.size} users, partial=${res.hasNextPage})")
                return FriendshipListResult(res.data.take(limit), reachedEnd = !res.hasNextPage)
            }
        }
        val direct = fetchFriendshipListPaginatedDetailed(userId, "following", cookieString, limit)
        if (direct.users.isNotEmpty() || gw == null || cleanUser.isBlank()) return direct
        if (!gw.manager.shouldTryFirst(GatewayFeature.AUDIENCE, hasSession, profileGatewayPolicy) &&
            gw.manager.shouldTryAsFallback(GatewayFeature.AUDIENCE, profileGatewayPolicy)
        ) {
            val res = gw.fetchFollowings(cleanUser)
            if (res.status.hasUsableData) {
                AppLogger.i(TAG, "fetchFollowing(@$cleanUser) CloudGateway-Fallback OK (${res.data.size} users)")
                return FriendshipListResult(res.data.take(limit), reachedEnd = !res.hasNextPage)
            }
        }
        return direct
    }

    fun fetchFollowersList(userId: String, cookieString: String?, limit: Int = 500): List<InstagramUserSummary> {
        return fetchFriendshipListPaginatedDetailed(userId, "followers", cookieString, limit).users
    }

    fun fetchFollowingList(userId: String, cookieString: String?, limit: Int = 500): List<InstagramUserSummary> {
        return fetchFriendshipListPaginatedDetailed(userId, "following", cookieString, limit).users
    }

    private fun parseGraphQLUsersList(jsonBody: String, edgeKey: String): List<InstagramUserSummary> {
        val list = mutableListOf<InstagramUserSummary>()
        try {
            val root = gson.fromJson(jsonBody, JsonObject::class.java) ?: return emptyList()
            val data = root.getAsJsonObject("data") ?: return emptyList()
            val user = data.getAsJsonObject("user") ?: return emptyList()
            val edge = user.getAsJsonObject(edgeKey) ?: return emptyList()
            val edges = edge.getAsJsonArray("edges") ?: return emptyList()
            for (item in edges) {
                val node = item.asJsonObject?.getAsJsonObject("node") ?: continue
                val id = node.get("id")?.asString ?: continue
                val username = node.get("username")?.asString ?: continue
                val fullName = node.get("full_name")?.asString ?: ""
                val picUrl = node.get("profile_pic_url")?.asString
                val isPrivate = node.get("is_private")?.asBoolean ?: false
                val isVerified = node.get("is_verified")?.asBoolean ?: false
                list.add(
                    InstagramUserSummary(
                        id = id,
                        username = username,
                        fullName = fullName,
                        profilePicUrl = picUrl,
                        isPrivate = isPrivate,
                        isVerified = isVerified
                    )
                )
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "Error parsing GraphQL users list: ${e.message}")
        }
        return list
    }

    private fun parseUsersList(jsonBody: String): List<InstagramUserSummary> {
        val list = mutableListOf<InstagramUserSummary>()
        try {
            val root = gson.fromJson(jsonBody, JsonObject::class.java) ?: return emptyList()
            val users = root.getAsJsonArray("users") ?: return emptyList()
            for (u in users) {
                val obj = u.asJsonObject ?: continue
                val id = obj.get("pk")?.asString ?: obj.get("id")?.asString ?: continue
                val username = obj.get("username")?.asString ?: continue
                val fullName = obj.get("full_name")?.asString ?: ""
                val picUrl = obj.get("profile_pic_url")?.asString
                val isPrivate = obj.get("is_private")?.asBoolean ?: false
                val isVerified = obj.get("is_verified")?.asBoolean ?: false
                list.add(
                    InstagramUserSummary(
                        id = id,
                        username = username,
                        fullName = fullName,
                        profilePicUrl = picUrl,
                        isPrivate = isPrivate,
                        isVerified = isVerified
                    )
                )
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "Error parsing users list: ${e.message}")
        }
        return list
    }

    fun downloadMedia(
        url: String,
        destFile: File,
        isCancelled: () -> Boolean = { false },
        onByteProgress: (downloadedBytes: Long, totalBytes: Long, speedBytesPerSec: Long, etaSeconds: Long) -> Unit = { _, _, _, _ -> }
    ): Long {
        destFile.parentFile?.mkdirs()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://www.instagram.com/")
            .header("Accept", "*/*")
            .build()

        mediaDownloadClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return 0L
            val body = response.body ?: return 0L
            val totalBytes = body.contentLength()
            val buffer = ByteArray(16 * 1024)
            var downloaded = 0L
            val startMs = System.currentTimeMillis()
            var lastReportMs = startMs
            var lastWindowBytes = 0L

            body.byteStream().use { input ->
                FileOutputStream(destFile).use { output ->
                    while (true) {
                        if (isCancelled()) {
                            return -1L
                        }
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read

                        val now = System.currentTimeMillis()
                        val deltaMs = now - lastReportMs
                        if (deltaMs >= 120L) {
                            val windowBytes = downloaded - lastWindowBytes
                            val instantSpeed = if (deltaMs > 0L) (windowBytes * 1000L) / deltaMs else 0L
                            val avgElapsed = (now - startMs).coerceAtLeast(1L)
                            val avgSpeed = (downloaded * 1000L) / avgElapsed
                            val smoothedSpeed = if (instantSpeed > 0L) (instantSpeed * 7L + avgSpeed * 3L) / 10L else avgSpeed
                            val etaSec = if (totalBytes > downloaded && smoothedSpeed > 0L) {
                                ((totalBytes - downloaded) / smoothedSpeed).coerceAtLeast(0L)
                            } else -1L
                            onByteProgress(downloaded, totalBytes, smoothedSpeed, etaSec)
                            lastReportMs = now
                            lastWindowBytes = downloaded
                        }
                    }
                    output.flush()
                }
            }
            val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val finalSpeed = (downloaded * 1000L) / elapsedMs
            onByteProgress(downloaded, if (totalBytes > 0L) totalBytes else downloaded, finalSpeed, 0L)
            return downloaded
        }
    }

    data class HighlightTrayResult(
        val highlights: List<InstagramHighlight>,
        val authoritative: Boolean
    )

    data class StoryFeedResult(
        val stories: List<InstagramHighlightItem>,
        val authoritative: Boolean
    )

    fun fetchUserHighlights(
        userId: String?,
        cookieString: String?,
        username: String? = null,
        isPrivate: Boolean = false
    ): List<InstagramHighlight> = fetchUserHighlightsDetailed(userId, cookieString, username, isPrivate).highlights

    fun fetchUserHighlightsDetailed(
        userId: String?,
        cookieString: String?,
        username: String? = null,
        isPrivate: Boolean = false,
        profileGatewayPolicy: String? = null,
        forceFresh: Boolean = false
    ): HighlightTrayResult {
        val cleanUser = username?.trim()?.trimStart('@')?.lowercase().orEmpty()
        val hasSession = !cookieString.isNullOrBlank()
        val nowMs = System.currentTimeMillis()
        val gw = relayGatewayClient
        val gwDisabled = gw == null || gw.manager.isExplicitlyDisabled(profileGatewayPolicy)
        val gwDecision = gw?.manager?.explainDecision(GatewayFeature.HIGHLIGHTS, profileGatewayPolicy) ?: "off"
        val diag = mutableListOf<String>()

        AppLogger.i(TAG, "fetchUserHighlights(@$cleanUser, uid=$userId, private=$isPrivate, forceFresh=$forceFresh) start (hasSession=$hasSession, gw=$gwDecision)")

        // Cloud API Gateway priority path for public highlights
        if (!isPrivate && cleanUser.isNotBlank() && gw != null &&
            gw.manager.shouldTryFirst(GatewayFeature.HIGHLIGHTS, hasSession, profileGatewayPolicy)
        ) {
            val gwRes = gw.fetchHighlights(cleanUser, bypassCache = forceFresh)
            if (gwRes.status.isAuthoritative || gwRes.status == GatewayCallStatus.PARTIAL) {
                AppLogger.i(TAG, "fetchUserHighlights(@$cleanUser) T0-CloudGateway OK (${gwRes.data.size} trays, status=${gwRes.status})")
                return HighlightTrayResult(gwRes.data, authoritative = gwRes.status.isAuthoritative)
            }
            diag.add("T0_gw:${gwRes.status.name}")
        }

        // Fast-path: highlights captured during recent WebView profile scrape (skip on forceFresh/Private->Public)
        if (!forceFresh && cleanUser.isNotBlank()) {
            val cached = headlessScraper?.getCachedHighlights(cleanUser)
            if (!cached.isNullOrEmpty()) {
                AppLogger.i(TAG, "fetchUserHighlights(@$cleanUser) WebView-ProfileCache OK (${cached.size} trays)")
                return HighlightTrayResult(cached, authoritative = true)
            }
        } else if (forceFresh && cleanUser.isNotBlank()) {
            headlessScraper?.clearCachedHighlights(cleanUser)
        }

        // Tier 1 (Public Zero-Login First): Desktop SSR Polaris highlights + guest cookies
        var harvestedProfileLsd: String? = null
        var harvestedHighlightDocIds: List<String> = emptyList()
        if (!isPrivate && cleanUser.isNotBlank() && nowMs >= anonymousSsrRleUntilMs) {
            try {
                val profileUrl = "https://www.instagram.com/$cleanUser/"
                val guestCookie = getOrFetchGuestCookies()
                val reqBuilder = applyGuestBrowserHeaders(Request.Builder().url(profileUrl))
                if (!guestCookie.isNullOrBlank()) {
                    reqBuilder.header("Cookie", guestCookie)
                }

                val html = clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else {
                        AppLogger.d(TAG, "fetchUserHighlights(@$cleanUser) Tier1-SSR HTTP ${resp.code}")
                        ""
                    }
                }
                if (html.isNotBlank()) {
                    harvestedProfileLsd = extractLsdFromHtml(html)
                    harvestedHighlightDocIds = extractStoryPolarisDocIdsFromHtml(html, isTray = true)
                    val ssrHighlights = parseHighlightsFromSsrHtml(html)
                    if (ssrHighlights.isNotEmpty()) {
                        AppLogger.i(TAG, "fetchUserHighlights(@$cleanUser) Tier1-SSR OK (${ssrHighlights.size} trays)")
                        return HighlightTrayResult(ssrHighlights, authoritative = true)
                    }
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "Zero-login Desktop SSR highlights extraction failed for @$cleanUser: ${e.message}")
            }
        }

        // Tier 1.5 (Public/Session Polaris GraphQL Highlights Tray POST)
        if (!userId.isNullOrBlank() && (hasSession || (!isPrivate && nowMs >= anonymousSsrRleUntilMs))) {
            val activeCookie = cookieString?.takeIf { it.isNotBlank() } ?: getOrFetchGuestCookies()
            val activeLsd = harvestedProfileLsd ?: cachedGuestLsd
            if (!activeCookie.isNullOrBlank() && !activeLsd.isNullOrBlank()) {
                val trayDocIds = (harvestedHighlightDocIds + listOf("8198469583554901", "7898261790222653")).distinct()
                val polarisTrays = fetchHighlightsTrayViaPolarisGraphql(
                    userId = userId,
                    cleanUser = cleanUser,
                    cookieString = activeCookie,
                    lsd = activeLsd,
                    docIds = trayDocIds
                )
                if (polarisTrays.isNotEmpty()) {
                    AppLogger.i(TAG, "fetchUserHighlights(@$cleanUser) Tier1.5-Polaris OK (${polarisTrays.size} trays)")
                    return HighlightTrayResult(polarisTrays, authoritative = true)
                }
            }
        }

        // Tier 2: Authenticated Mobile (i.instagram.com) + Web (www.instagram.com) v1 REST Highlights Tray API
        if (!userId.isNullOrBlank() && hasSession && nowMs >= highlightsTrayRestCooldownUntilMs) {
            val referer = if (cleanUser.isNotBlank()) "https://www.instagram.com/$cleanUser/" else "https://www.instagram.com/"
            val trayEndpoints = buildList {
                if (nowMs >= mobileApiBlockedUntilMs) {
                    add("https://i.instagram.com/api/v1/highlights/$userId/highlights_tray/" to IG_ANDROID_APP_UA)
                }
                add("https://www.instagram.com/api/v1/highlights/$userId/highlights_tray/" to DESKTOP_CHROME_UA)
            }
            var sawRestBlocked = false
            for ((trayUrl, ua) in trayEndpoints) {
                try {
                    val reqBuilder = applyAuthenticatedApiHeaders(
                        builder = Request.Builder().url(trayUrl),
                        cookieString = cookieString!!,
                        referer = referer,
                        userAgent = ua
                    )
                    clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val body = resp.body?.string().orEmpty()
                            if (body.trimStart().startsWith("{")) {
                                val root = gson.fromJson(body, JsonObject::class.java)
                                val tray = root?.getAsJsonArray("tray")
                                if (tray != null) {
                                    if (tray.size() == 0) {
                                        AppLogger.d(TAG, "v1 highlights_tray confirmed 0 highlights for user $userId")
                                        return HighlightTrayResult(emptyList(), authoritative = true)
                                    }
                                    val results = mutableListOf<InstagramHighlight>()
                                    for (el in tray) {
                                        val obj = el.asJsonObject ?: continue
                                        val id = obj.get("id")?.takeIf { !it.isJsonNull }?.asString ?: continue
                                        val title = obj.get("title")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText()?.ifBlank { "Highlight" } ?: "Highlight"
                                        val coverMedia = obj.getAsJsonObject("cover_media")
                                        val coverUrl = coverMedia?.getAsJsonObject("cropped_image_version")?.get("url")?.takeIf { !it.isJsonNull }?.asString
                                            ?: coverMedia?.getAsJsonObject("full_image_version")?.get("url")?.takeIf { !it.isJsonNull }?.asString
                                        val count = obj.get("media_count")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                                        results.add(
                                            InstagramHighlight(
                                                id = id,
                                                title = title,
                                                coverUrl = coverUrl,
                                                mediaCount = count
                                            )
                                        )
                                    }
                                    if (results.isNotEmpty()) {
                                        return HighlightTrayResult(results, authoritative = true)
                                    }
                                }
                            }
                        } else {
                            if ((resp.code == 403 || resp.code == 401) && trayUrl.startsWith("https://i.instagram.com/")) {
                                mobileApiBlockedUntilMs = System.currentTimeMillis() + 30L * 60L * 1000L
                            }
                            if (resp.code == 403 || resp.code == 404) {
                                sawRestBlocked = true
                            }
                            AppLogger.d(TAG, "v1 highlights_tray HTTP ${resp.code} ($trayUrl) for user $userId")
                        }
                    }
                } catch (e: Exception) {
                    AppLogger.w(TAG, "v1 highlights tray failed ($trayUrl) for user $userId: ${e.message}")
                }
            }
            if (sawRestBlocked && headlessScraper != null) {
                highlightsTrayRestCooldownUntilMs = System.currentTimeMillis() + 30L * 60L * 1000L
                AppLogger.i(TAG, "v1 highlights_tray REST blocked (403/404); routing to WebView highlights interceptor for 30m")
            }
        }

        // Tier 2.5: Headless WebView Highlights Tray Interceptor (works for both authenticated AND public sessionless accounts)
        if ((hasSession || !isPrivate) && headlessScraper != null && cleanUser.isNotBlank()) {
            try {
                val wvTray = runBlocking { headlessScraper.scrapeHighlights(cleanUser, cookieString) }
                if (wvTray.highlights.isNotEmpty() || wvTray.authoritative) {
                    AppLogger.i(TAG, "fetchUserHighlights(@$cleanUser) Tier2.5-WebView OK (${wvTray.highlights.size} trays, auth=${wvTray.authoritative}, hasSession=$hasSession)")
                    return HighlightTrayResult(wvTray.highlights, authoritative = wvTray.authoritative)
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "fetchUserHighlights(@$cleanUser) Tier2.5-WebView error: ${e.message}")
            }
        }

        // Tier 3: Authenticated Desktop SSR HTML
        if (hasSession && cleanUser.isNotBlank()) {
            try {
                val reqBuilder = Request.Builder()
                    .url("https://www.instagram.com/$cleanUser/")
                    .header("User-Agent", DESKTOP_CHROME_UA)
                    .header("Cookie", cookieString!!)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .header("Sec-Fetch-Dest", "document")
                    .header("Sec-Fetch-Mode", "navigate")
                    .header("Sec-Fetch-Site", "none")

                val html = clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
                if (html.isNotBlank()) {
                    val ssrHighlights = parseHighlightsFromSsrHtml(html)
                    if (ssrHighlights.isNotEmpty()) {
                        return HighlightTrayResult(ssrHighlights, authoritative = true)
                    }
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "Auth Desktop SSR highlights failed for @$cleanUser: ${e.message}")
            }
        }

        // Tier 4: Legacy GraphQL fallback (never returns early so CloudGateway-Fallback always gets a turn)
        val list = mutableListOf<InstagramHighlight>()
        if (!userId.isNullOrBlank() && System.currentTimeMillis() >= highlightsGraphqlDeadUntilMs) {
            val url = "https://www.instagram.com/graphql/query/?query_hash=d4d88dc1500312af6f937f7b804c68c3&variables=%7B%22user_id%22%3A%22$userId%22%2C%22include_highlight_reels%22%3Atrue%7D"
            val requestBuilder = Request.Builder().url(url)
            if (hasSession) {
                applyAuthenticatedApiHeaders(requestBuilder, cookieString!!, "https://www.instagram.com/")
            } else {
                requestBuilder
                    .header("User-Agent", DESKTOP_CHROME_UA)
                    .header("X-IG-App-ID", APP_ID)
                    .header("Referer", "https://www.instagram.com/")
                    .header("Accept", "*/*")
            }

            try {
                clientWithRedirects.newCall(requestBuilder.build()).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string()?.trimStart().orEmpty()
                        if (!body.startsWith("{")) {
                            highlightsGraphqlDeadUntilMs = System.currentTimeMillis() + 12L * 60L * 60L * 1000L
                            diag.add("T4_gql:html")
                            AppLogger.d(TAG, "Highlights legacy GraphQL returned HTML (len=${body.length}); cooling down for 12h")
                        } else {
                            val root = gson.fromJson(body, JsonObject::class.java)
                            val edges = root?.getAsJsonObject("data")
                                ?.getAsJsonObject("user")
                                ?.getAsJsonObject("edge_highlight_reels")
                                ?.getAsJsonArray("edges")
                            if (edges != null) {
                                for (edge in edges) {
                                    val node = edge.asJsonObject?.getAsJsonObject("node") ?: continue
                                    val id = node.get("id")?.asString ?: continue
                                    val title = node.get("title")?.asString?.cleanDisplayText()?.ifBlank { "Highlight" } ?: "Highlight"
                                    val coverUrl = node.getAsJsonObject("cover_media")?.get("thumbnail_src")?.asString
                                        ?: node.getAsJsonObject("cover_media_cropped_thumbnail")?.get("url")?.asString
                                    val count = node.get("media_count")?.asInt ?: 0
                                    list.add(
                                        InstagramHighlight(
                                            id = id,
                                            title = title,
                                            coverUrl = coverUrl,
                                            mediaCount = count
                                        )
                                    )
                                }
                                if (list.isNotEmpty()) {
                                    AppLogger.i(TAG, "fetchUserHighlights(@$cleanUser) T4-LegacyGQL OK (${list.size} trays)")
                                    return HighlightTrayResult(list, authoritative = true)
                                }
                            }
                            diag.add("T4_gql:empty")
                        }
                    } else {
                        diag.add("T4_gql:http${response.code}")
                    }
                }
            } catch (e: Exception) {
                diag.add("T4_gql:err(${e.javaClass.simpleName})")
                AppLogger.w(TAG, "Highlights GraphQL query failed for user $userId: ${e.message}")
            }
        } else {
            diag.add("T4_gql:skip")
        }

        // Tier 5: Cloud API Gateway Fallback (now ALWAYS reachable even when Legacy GraphQL is in cooldown or userId is null!)
        if (list.isEmpty() && !isPrivate && cleanUser.isNotBlank() && !gwDisabled &&
            !gw!!.manager.shouldTryFirst(GatewayFeature.HIGHLIGHTS, hasSession, profileGatewayPolicy) &&
            gw.manager.shouldTryAsFallback(GatewayFeature.HIGHLIGHTS, profileGatewayPolicy)
        ) {
            val gwRes = gw.fetchHighlights(cleanUser, bypassCache = forceFresh)
            if (gwRes.status.isAuthoritative || gwRes.status == GatewayCallStatus.PARTIAL) {
                AppLogger.i(TAG, "fetchUserHighlights(@$cleanUser) T5-CloudGateway-Fallback OK (${gwRes.data.size} trays, status=${gwRes.status})")
                return HighlightTrayResult(gwRes.data, authoritative = gwRes.status.isAuthoritative)
            }
            diag.add("T5_gwFallback:${gwRes.status.name}")
        } else if (!gwDisabled) {
            diag.add("T5_gwFallback:skip($gwDecision)")
        }
        AppLogger.w(TAG, "fetchUserHighlights(@$cleanUser) yielded 0 trays [${diag.joinToString(" | ")}]")
        return HighlightTrayResult(list, authoritative = list.isNotEmpty())
    }

    private fun extractStoryPolarisDocIdsFromHtml(html: String, isTray: Boolean): List<String> {
        if (html.isBlank()) return emptyList()
        val found = LinkedHashSet<String>()
        val queryNames = if (isTray) {
            "PolarisProfileHighlightsTrayQuery|PolarisHighlightsTrayQuery|PolarisProfileStoryHighlights"
        } else {
            "PolarisStoriesV3HighlightsPageQuery|PolarisStoriesV3ReelPageGalleryQuery|PolarisStoriesV3ReelPageStandaloneQuery|PolarisStoriesV3TrayQuery"
        }
        val patterns = listOf(
            Pattern.compile("\"(?:$queryNames)[^\"]*\"[^\\d]{0,140}\"(?:queryID|id|doc_id)\"\\s*:\\s*\"(\\d{14,20})\""),
            Pattern.compile("\"(?:queryID|doc_id)\"\\s*:\\s*\"(\\d{14,20})\"[^\\}]{0,140}\"(?:$queryNames)")
        )
        for (pat in patterns) {
            val m = pat.matcher(html)
            while (m.find()) {
                m.group(1)?.trim()?.takeIf { it.length in 14..20 }?.let(found::add)
            }
        }
        return found.toList()
    }

    private fun fetchHighlightsTrayViaPolarisGraphql(
        userId: String,
        cleanUser: String,
        cookieString: String,
        lsd: String,
        docIds: List<String>
    ): List<InstagramHighlight> {
        val referer = if (cleanUser.isNotBlank()) "https://www.instagram.com/$cleanUser/" else "https://www.instagram.com/"
        val varsJson = """{"user_id":"$userId","include_chaining":false,"include_reel":true,"include_suggested_users":false,"include_logged_out_extras":true,"include_live_status":false}"""
        for (docId in docIds) {
            try {
                val formBody = FormBody.Builder()
                    .add("av", "0")
                    .add("__d", "www")
                    .add("lsd", lsd)
                    .add("fb_api_caller_class", "RelayModern")
                    .add("fb_api_req_friendly_name", "PolarisProfileHighlightsTrayQuery")
                    .add("variables", varsJson)
                    .add("server_timestamps", "true")
                    .add("doc_id", docId)
                    .build()
                val req = applyAuthenticatedApiHeaders(
                    builder = Request.Builder().url("https://www.instagram.com/graphql/query").post(formBody),
                    cookieString = cookieString,
                    referer = referer
                )
                    .header("Origin", "https://www.instagram.com")
                    .header("X-FB-LSD", lsd)
                    .header("X-FB-Friendly-Name", "PolarisProfileHighlightsTrayQuery")
                    .header("X-ASBD-ID", "129477")
                    .header("Sec-Fetch-Dest", "empty")
                    .header("Sec-Fetch-Mode", "cors")
                    .header("Sec-Fetch-Site", "same-origin")
                    .build()
                clientWithRedirects.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty().replaceFirst(Regex("^\\s*for\\s*\\(\\s*;\\s*;\\s*\\)\\s*;\\s*"), "")
                    if (resp.isSuccessful && raw.trimStart().startsWith("{")) {
                        val parsed = parseHighlightsFromJsonText(raw)
                        if (parsed.isNotEmpty()) return parsed
                    }
                }
            } catch (e: Exception) {
                AppLogger.d(TAG, "Polaris highlights tray doc_id=$docId failed: ${e.message}")
            }
        }
        return emptyList()
    }

    private fun fetchReelsViaPolarisGraphql(
        reelIds: List<String>,
        highlightId: String,
        referer: String,
        cookieString: String,
        lsd: String,
        docIds: List<String>
    ): List<InstagramHighlightItem> {
        val idsArrayJson = reelIds.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }
        val varsJson = """{"reel_ids_arr":$idsArrayJson,"reel_ids":$idsArrayJson,"initial_reel_id":"${reelIds.first()}","first":20}"""
        val friendlyName = if (highlightId.startsWith("highlight:")) {
            "PolarisStoriesV3HighlightsPageQuery"
        } else {
            "PolarisStoriesV3ReelPageGalleryQuery"
        }
        for (docId in docIds) {
            try {
                val formBody = FormBody.Builder()
                    .add("av", "0")
                    .add("__d", "www")
                    .add("lsd", lsd)
                    .add("fb_api_caller_class", "RelayModern")
                    .add("fb_api_req_friendly_name", friendlyName)
                    .add("variables", varsJson)
                    .add("server_timestamps", "true")
                    .add("doc_id", docId)
                    .build()
                val req = applyAuthenticatedApiHeaders(
                    builder = Request.Builder().url("https://www.instagram.com/graphql/query").post(formBody),
                    cookieString = cookieString,
                    referer = referer
                )
                    .header("Origin", "https://www.instagram.com")
                    .header("X-FB-LSD", lsd)
                    .header("X-FB-Friendly-Name", friendlyName)
                    .header("X-ASBD-ID", "129477")
                    .header("Sec-Fetch-Dest", "empty")
                    .header("Sec-Fetch-Mode", "cors")
                    .header("Sec-Fetch-Site", "same-origin")
                    .build()
                clientWithRedirects.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty().replaceFirst(Regex("^\\s*for\\s*\\(\\s*;\\s*;\\s*\\)\\s*;\\s*"), "")
                    if (resp.isSuccessful && raw.isNotBlank()) {
                        for (line in raw.lineSequence()) {
                            val trimmed = line.trim()
                            if (!trimmed.startsWith("{")) continue
                            val parsed = parseStoriesFromJsonElement(trimmed, highlightId)
                            if (parsed.isNotEmpty()) return parsed
                        }
                    }
                }
            } catch (e: Exception) {
                AppLogger.d(TAG, "Polaris stories doc_id=$docId ($highlightId) failed: ${e.message}")
            }
        }
        return emptyList()
    }

    private fun parseHighlightsFromJsonText(raw: String): List<InstagramHighlight> {
        val list = mutableListOf<InstagramHighlight>()
        val seenIds = hashSetOf<String>()

        fun pushNode(node: JsonObject) {
            val rawId = node.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim()
                ?: node.get("pk")?.takeIf { !it.isJsonNull }?.asString?.trim()
                ?: return
            if (rawId.isBlank()) return
            val normalizedId = if (rawId.startsWith("highlight:")) rawId else "highlight:$rawId"
            if (!seenIds.add(normalizedId)) return

            val title = node.get("title")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText()?.ifBlank { "Highlight" } ?: "Highlight"
            val coverUrl = node.get("cover_media_cropped_thumbnail_url")?.takeIf { !it.isJsonNull }?.asString
                ?: node.getAsJsonObject("cover_media")?.get("thumbnail_src")?.takeIf { !it.isJsonNull }?.asString
                ?: node.getAsJsonObject("cover_media")?.getAsJsonObject("cropped_image_version")?.get("url")?.takeIf { !it.isJsonNull }?.asString
                ?: node.getAsJsonObject("cover_media")?.getAsJsonObject("full_image_version")?.get("url")?.takeIf { !it.isJsonNull }?.asString
                ?: node.getAsJsonObject("cover_media_cropped_thumbnail")?.get("url")?.takeIf { !it.isJsonNull }?.asString
            val count = node.get("media_count")?.takeIf { !it.isJsonNull }?.asInt ?: 0
            list.add(
                InstagramHighlight(
                    id = normalizedId,
                    title = title,
                    coverUrl = coverUrl,
                    mediaCount = count
                )
            )
        }

        fun walk(elem: JsonElement?) {
            if (elem == null) return
            when {
                elem.isJsonObject -> {
                    val obj = elem.asJsonObject
                    val connKeys = listOf(
                        "lox_highlights_connection",
                        "edge_highlight_reels",
                        "xdt_api__v1__highlights__highlights_tray__connection",
                        "highlights"
                    )
                    for (k in connKeys) {
                        val conn = obj.get(k)?.takeIf { it.isJsonObject }?.asJsonObject
                        conn?.getAsJsonArray("edges")?.forEach { edgeEl ->
                            edgeEl.takeIf { it.isJsonObject }?.asJsonObject
                                ?.get("node")?.takeIf { it.isJsonObject }?.asJsonObject
                                ?.let(::pushNode)
                        }
                    }
                    obj.get("xdt_api__v1__highlights__highlights_tray")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?.getAsJsonArray("tray")?.forEach { el ->
                            el.takeIf { it.isJsonObject }?.asJsonObject?.let(::pushNode)
                        }
                    obj.get("tray")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { el ->
                        val node = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                        val idStr = node.get("id")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val rType = node.get("reel_type")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        if (idStr.startsWith("highlight:") || rType == "highlight_reel") {
                            pushNode(node)
                        }
                    }
                    for ((_, v) in obj.entrySet()) {
                        walk(v)
                    }
                }
                elem.isJsonArray -> {
                    for (child in elem.asJsonArray) {
                        walk(child)
                    }
                }
            }
        }

        val cleaned = raw.trim().removePrefix("for (;;);").trim()
        val parsedWhole = try {
            walk(gson.fromJson(cleaned, JsonElement::class.java))
            true
        } catch (_: Exception) {
            false
        }
        if (!parsedWhole) {
            for (line in cleaned.lineSequence()) {
                val trimmed = line.trim()
                if (!trimmed.startsWith("{")) continue
                try {
                    walk(gson.fromJson(trimmed, JsonElement::class.java))
                } catch (_: Exception) {
                }
            }
        }
        return list
    }

    internal fun parseHighlightsFromSsrHtml(html: String): List<InstagramHighlight> {
        val list = mutableListOf<InstagramHighlight>()
        val seenIds = hashSetOf<String>()

        val scriptPattern = Pattern.compile("<script[^>]*type=\"application/json\"[^>]*>(.*?)</script>", Pattern.DOTALL)
        val matcher = scriptPattern.matcher(html)
        while (matcher.find()) {
            val raw = matcher.group(1) ?: continue
            if (!raw.contains("lox_highlights_connection") &&
                !raw.contains("edge_highlight_reels") &&
                !raw.contains("highlights_tray") &&
                !raw.contains("highlight:")
            ) continue
            for (hl in parseHighlightsFromJsonText(raw)) {
                if (seenIds.add(hl.id)) {
                    list.add(hl)
                }
            }
        }

        return list
    }

    fun fetchHighlightStories(
        highlightId: String,
        cookieString: String?,
        username: String? = null,
        profileGatewayPolicy: String? = null,
        forceFresh: Boolean = false
    ): List<InstagramHighlightItem> {
        val numericId = highlightId.removePrefix("highlight:").trim()
        if (numericId.isBlank()) return emptyList()
        val reelKey = "highlight:$numericId"
        val hasSession = !cookieString.isNullOrBlank()
        val cleanUser = username?.trim()?.trimStart('@')?.lowercase().orEmpty()
        val gw = relayGatewayClient
        val gwDisabled = gw == null || gw.manager.isExplicitlyDisabled(profileGatewayPolicy)
        val gwDecision = gw?.manager?.explainDecision(GatewayFeature.HIGHLIGHTS, profileGatewayPolicy) ?: "off"
        val diag = mutableListOf<String>()

        AppLogger.i(TAG, "fetchHighlightStories($highlightId, @$cleanUser) start (hasSession=$hasSession, gw=$gwDecision)")

        if (!hasSession && !isGatewayOperational(GatewayFeature.HIGHLIGHTS, profileGatewayPolicy)) {
            val nowCheck = System.currentTimeMillis()
            if (!forceFresh || nowCheck < anonymousSsrRleUntilMs || nowCheck < anonymousStoryMediaUnavailableUntilMs) {
                AppLogger.d(
                    TAG,
                    "fetchHighlightStories($highlightId, @$cleanUser) skipped: highlight media requires a linked session or Cloud API (hasSession=false, gw=$gwDecision)"
                )
                return emptyList()
            }
        }

        if (gw != null && gw.manager.shouldTryFirst(GatewayFeature.HIGHLIGHTS, hasSession, profileGatewayPolicy)) {
            val gwRes = gw.fetchHighlightStories(reelKey, bypassCache = forceFresh)
            if (gwRes.status.hasUsableData || gwRes.status == GatewayCallStatus.EMPTY) {
                AppLogger.i(TAG, "fetchHighlightStories($highlightId) T0-CloudGateway OK (${gwRes.data.size} items, status=${gwRes.status})")
                return gwRes.data
            }
            diag.add("T0_gw:${gwRes.status.name}")
        }

        // Tier 1: Mobile Private API (i.instagram.com) + Web v1 REST reels_media
        val nowMs = System.currentTimeMillis()
        val tryRestTier1 = !hasSession || headlessScraper == null || nowMs >= reelsMediaApiCooldownUntilMs
        if (tryRestTier1) {
            val encodedReelId = URLEncoder.encode(reelKey, "UTF-8")
            val referer = "https://www.instagram.com/stories/highlights/$numericId/"
            val v1Candidates = buildList {
                if (hasSession && nowMs >= mobileApiBlockedUntilMs) {
                    add("https://i.instagram.com/api/v1/feed/reels_media/?reel_ids=$encodedReelId" to IG_ANDROID_APP_UA)
                }
                add("https://www.instagram.com/api/v1/feed/reels_media/?reel_ids=$encodedReelId" to DESKTOP_CHROME_UA)
            }

            var sawApiBroken = false
            for ((v1Url, ua) in v1Candidates) {
                if (hasSession && headlessScraper != null && System.currentTimeMillis() < reelsMediaApiCooldownUntilMs) {
                    break
                }
                try {
                    val reqBuilder = Request.Builder().url(v1Url)
                    if (hasSession) {
                        applyAuthenticatedApiHeaders(reqBuilder, cookieString!!, referer, ua)
                    } else {
                        val guestCookie = getOrFetchGuestCookies()
                        if (!guestCookie.isNullOrBlank()) {
                            applyAuthenticatedApiHeaders(reqBuilder, guestCookie, referer, ua)
                        } else {
                            reqBuilder
                                .header("User-Agent", ua)
                                .header("X-IG-App-ID", APP_ID)
                                .header("X-Requested-With", "XMLHttpRequest")
                                .header("Referer", referer)
                                .header("Accept", "*/*")
                        }
                    }

                    clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (resp.isSuccessful && body.trimStart().startsWith("{")) {
                            val parsed = parseReelsMediaJson(body, highlightId, reelKey)
                            if (parsed.isNotEmpty()) {
                                reelsMediaApiCooldownUntilMs = 0L
                                AppLogger.i(TAG, "fetchHighlightStories($highlightId) Tier1 OK (${parsed.size} items via ${v1Url.substringBefore("?")})")
                                return parsed
                            }
                            sawApiBroken = true
                            AppLogger.w(TAG, "fetchHighlightStories($highlightId) Tier1 HTTP 200 but 0 items: ${body.take(140)}")
                        } else {
                            if (resp.code == 403 && v1Url.contains("i.instagram.com")) {
                                mobileApiBlockedUntilMs = System.currentTimeMillis() + 30L * 60L * 1000L
                            }
                            if (resp.code >= 500 || resp.code == 429) sawApiBroken = true
                            AppLogger.w(TAG, "fetchHighlightStories($highlightId) Tier1 HTTP ${resp.code} (${v1Url.substringBefore("?")}) body=${body.take(120)}")
                        }
                    }
                } catch (e: Exception) {
                    AppLogger.w(TAG, "fetchHighlightStories($highlightId) Tier1 error: ${e.message}")
                }
                if (sawApiBroken && hasSession && headlessScraper != null) {
                    reelsMediaApiCooldownUntilMs = System.currentTimeMillis() + 30L * 60L * 1000L
                    AppLogger.i(TAG, "reels_media REST returned 500/empty — routing directly to WebView interceptor for 30m")
                    break
                }
            }
        }

        // Tier 2: Headless WebView Interceptor (works for both authenticated AND public sessionless accounts)
        if (headlessScraper != null) {
            try {
                val wvItems = runBlocking {
                    headlessScraper.scrapeStoriesOrHighlight(
                        targetUrl = "https://www.instagram.com/stories/highlights/$numericId/",
                        highlightId = highlightId,
                        cookieString = cookieString,
                        expectedUsername = cleanUser.ifBlank { null }
                    )
                }
                if (wvItems.isNotEmpty()) {
                    AppLogger.i(TAG, "fetchHighlightStories($highlightId) Tier2-WebView OK (${wvItems.size} items, hasSession=$hasSession)")
                    return wvItems
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "fetchHighlightStories($highlightId) Tier2-WebView error: ${e.message}")
            }
        }

        // Tier 2.5: Desktop SSR on /stories/highlights/<numericId>/ with guest cookies + Chrome headers
        var harvestedHlLsd: String? = null
        var harvestedHlDocs: List<String> = emptyList()
        try {
            val ssrUrl = "https://www.instagram.com/stories/highlights/$numericId/"
            val effectiveSsrCookie = cookieString?.takeIf { it.isNotBlank() } ?: getOrFetchGuestCookies()
            val reqBuilder = applyGuestBrowserHeaders(
                Request.Builder().url(ssrUrl),
                referer = if (cleanUser.isNotBlank()) "https://www.instagram.com/$cleanUser/" else "https://www.instagram.com/"
            )
            if (!effectiveSsrCookie.isNullOrBlank()) {
                reqBuilder.header("Cookie", effectiveSsrCookie)
            }

            val html = clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else {
                    AppLogger.d(TAG, "fetchHighlightStories($highlightId) Tier2.5-SSR HTTP ${resp.code}")
                    ""
                }
            }
            if (html.isNotBlank()) {
                harvestedHlLsd = extractLsdFromHtml(html)
                harvestedHlDocs = extractStoryPolarisDocIdsFromHtml(html, isTray = false)
                val parsed = parseHighlightStoriesFromSsrHtml(html, highlightId)
                if (parsed.isNotEmpty()) {
                    AppLogger.i(TAG, "fetchHighlightStories($highlightId) Tier2.5-SSR OK (${parsed.size} items)")
                    return parsed
                }
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "Desktop SSR highlight stories failed for $highlightId: ${e.message}")
        }

        // Tier 2.75: Polaris GraphQL POST for highlight stories
        val polarisCookie = cookieString?.takeIf { it.isNotBlank() } ?: getOrFetchGuestCookies()
        val polarisLsd = harvestedHlLsd ?: cachedGuestLsd
        if (!polarisCookie.isNullOrBlank() && !polarisLsd.isNullOrBlank()) {
            val docIds = (harvestedHlDocs + listOf("25317500907894419", "7177001612403437")).distinct()
            val polarisItems = fetchReelsViaPolarisGraphql(
                reelIds = listOf(reelKey),
                highlightId = highlightId,
                referer = "https://www.instagram.com/stories/highlights/$numericId/",
                cookieString = polarisCookie,
                lsd = polarisLsd,
                docIds = docIds
            )
            if (polarisItems.isNotEmpty()) {
                AppLogger.i(TAG, "fetchHighlightStories($highlightId) Tier2.75-Polaris OK (${polarisItems.size} items)")
                return polarisItems
            }
        }

        // Tier 3: Legacy GraphQL query_hash fallback (never returns early so CloudGateway-Fallback always gets a turn)
        val list = mutableListOf<InstagramHighlightItem>()
        if (System.currentTimeMillis() >= highlightsGraphqlDeadUntilMs) {
            val encodedId = URLEncoder.encode("[\"$reelKey\"]", "UTF-8")
            val url = "https://www.instagram.com/graphql/query/?query_hash=452461bc5c9e67e8280862c4335b390c&variables=%7B%22highlight_reel_ids%22%3A$encodedId%7D"
            val requestBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_CHROME_UA)
                .header("X-IG-App-ID", APP_ID)
                .header("Referer", "https://www.instagram.com/")
                .header("Accept", "*/*")

            if (hasSession) {
                requestBuilder.header("Cookie", cookieString!!)
                extractCsrfToken(cookieString)?.let { requestBuilder.header("X-CSRFToken", it) }
            }

            try {
                clientWithRedirects.newCall(requestBuilder.build()).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string()?.trimStart().orEmpty()
                        if (!body.startsWith("{")) {
                            highlightsGraphqlDeadUntilMs = System.currentTimeMillis() + 12L * 60L * 60L * 1000L
                            diag.add("T3_gql:html")
                            AppLogger.d(TAG, "Highlight stories legacy GraphQL returned HTML (len=${body.length}); cooling down for 12h")
                        } else {
                            val root = gson.fromJson(body, JsonObject::class.java)
                            val reelsMedia = root?.getAsJsonObject("data")?.getAsJsonArray("reels_media")
                            reelsMedia?.forEach { reel ->
                                val items = reel.asJsonObject?.getAsJsonArray("items") ?: return@forEach
                                for (item in items) {
                                    val obj = item.asJsonObject ?: continue
                                    parseSingleStoryNode(obj, highlightId)?.let { list.add(it) }
                                }
                            }
                            if (list.isEmpty()) diag.add("T3_gql:empty")
                        }
                    } else {
                        diag.add("T3_gql:http${response.code}")
                    }
                }
            } catch (e: Exception) {
                diag.add("T3_gql:err(${e.javaClass.simpleName})")
                AppLogger.w(TAG, "Highlight stories GraphQL query failed for $highlightId: ${e.message}")
            }
        } else {
            diag.add("T3_gql:cooldown")
        }

        // Tier 4: Cloud API Gateway Fallback (ALWAYS reachable even when Legacy GraphQL is dead/cooled down!)
        if (list.isEmpty() && !gwDisabled &&
            !gw!!.manager.shouldTryFirst(GatewayFeature.HIGHLIGHTS, hasSession, profileGatewayPolicy) &&
            gw.manager.shouldTryAsFallback(GatewayFeature.HIGHLIGHTS, profileGatewayPolicy)
        ) {
            val gwRes = gw.fetchHighlightStories(reelKey, bypassCache = forceFresh)
            if (gwRes.status.hasUsableData) {
                AppLogger.i(TAG, "fetchHighlightStories($highlightId) T4-CloudGateway-Fallback OK (${gwRes.data.size} items)")
                return gwRes.data
            }
            diag.add("T4_gwFallback:${gwRes.status.name}")
        } else if (list.isEmpty() && !gwDisabled) {
            diag.add("T4_gwFallback:skip($gwDecision)")
        }
        if (list.isEmpty()) {
            if (!hasSession && !isGatewayOperational(GatewayFeature.HIGHLIGHTS, profileGatewayPolicy)) {
                anonymousStoryMediaUnavailableUntilMs = System.currentTimeMillis() + 30L * 60L * 1000L
            }
            AppLogger.w(TAG, "fetchHighlightStories($highlightId, @$cleanUser) yielded 0 items [${diag.joinToString(" | ")}]")
        }
        return list
    }

    internal fun parseReelsMediaJson(body: String, highlightId: String, reelKey: String): List<InstagramHighlightItem> {
        val list = mutableListOf<InstagramHighlightItem>()
        val root = gson.fromJson(body, JsonObject::class.java) ?: return emptyList()

        // Format A: { "reels": { "highlight:123": { "items": [...] } } }
        val reelsObj = root.getAsJsonObject("reels")
        val targetReel = reelsObj?.getAsJsonObject(reelKey)
            ?: reelsObj?.entrySet()?.firstOrNull()?.value?.asJsonObject
        targetReel?.getAsJsonArray("items")?.forEach { el ->
            el.asJsonObject?.let { parseSingleStoryNode(it, highlightId)?.let(list::add) }
        }
        if (list.isNotEmpty()) return list

        // Format B: { "reels_media": [ { "items": [...] } ] }
        root.getAsJsonArray("reels_media")?.forEach { reelEl ->
            reelEl.asJsonObject?.getAsJsonArray("items")?.forEach { el ->
                el.asJsonObject?.let { parseSingleStoryNode(it, highlightId)?.let(list::add) }
            }
        }
        if (list.isNotEmpty()) return list

        // Format C: { "reel": { "items": [...] } }
        root.getAsJsonObject("reel")?.getAsJsonArray("items")?.forEach { el ->
            el.asJsonObject?.let { parseSingleStoryNode(it, highlightId)?.let(list::add) }
        }
        return list
    }

    private fun parseStoriesFromJsonElement(raw: String, highlightId: String): List<InstagramHighlightItem> {
        val list = mutableListOf<InstagramHighlightItem>()
        val seenIds = hashSetOf<String>()

        fun collectItems(arr: com.google.gson.JsonArray?) {
            arr?.forEach { itemEl ->
                val itemObj = itemEl.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                val parsed = parseSingleStoryNode(itemObj, highlightId)
                if (parsed != null && seenIds.add(parsed.id)) {
                    list.add(parsed)
                }
            }
        }

        fun walk(elem: JsonElement?) {
            if (elem == null) return
            when {
                elem.isJsonObject -> {
                    val obj = elem.asJsonObject
                    obj.get("xdt_api__v1__feed__reels_media__connection")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?.getAsJsonArray("edges")?.forEach { edgeEl ->
                            collectItems(edgeEl.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonObject("node")?.getAsJsonArray("items"))
                        }
                    obj.get("xdt_api__v1__feed__reels_media")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?.getAsJsonArray("reels_media")?.forEach { reelEl ->
                            collectItems(reelEl.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonArray("items"))
                        }
                    obj.get("reels_media")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { reelEl ->
                        collectItems(reelEl.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonArray("items"))
                    }
                    obj.get("reels")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.forEach { (_, v) ->
                        collectItems(v.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonArray("items"))
                    }
                    obj.get("reel")?.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonArray("items")?.let(::collectItems)
                    for ((_, v) in obj.entrySet()) {
                        walk(v)
                    }
                }
                elem.isJsonArray -> {
                    for (child in elem.asJsonArray) {
                        walk(child)
                    }
                }
            }
        }

        val cleaned = raw.trim().removePrefix("for (;;);").trim()
        val parsedWhole = try {
            walk(gson.fromJson(cleaned, JsonElement::class.java))
            true
        } catch (_: Exception) {
            false
        }
        if (!parsedWhole) {
            for (line in cleaned.lineSequence()) {
                val trimmed = line.trim()
                if (!trimmed.startsWith("{")) continue
                try {
                    walk(gson.fromJson(trimmed, JsonElement::class.java))
                } catch (_: Exception) {
                }
            }
        }
        return list
    }

    internal fun parseHighlightStoriesFromSsrHtml(html: String, highlightId: String): List<InstagramHighlightItem> {
        val list = mutableListOf<InstagramHighlightItem>()
        val seenIds = hashSetOf<String>()

        val scriptPattern = Pattern.compile("<script[^>]*type=\"application/json\"[^>]*>(.*?)</script>", Pattern.DOTALL)
        val matcher = scriptPattern.matcher(html)
        while (matcher.find()) {
            val raw = matcher.group(1) ?: continue
            if (!raw.contains("xdt_api__v1__feed__reels_media__connection") &&
                !raw.contains("xdt_api__v1__feed__reels_media") &&
                !raw.contains("reels_media")
            ) continue
            for (item in parseStoriesFromJsonElement(raw, highlightId)) {
                if (seenIds.add(item.id)) {
                    list.add(item)
                }
            }
        }
        return list
    }

    private fun parseSingleStoryNode(obj: JsonObject, highlightId: String): InstagramHighlightItem? {
        val id = obj.get("pk")?.takeIf { !it.isJsonNull }?.asString
            ?: obj.get("id")?.takeIf { !it.isJsonNull }?.asString
            ?: return null

        val vidUrl = obj.getAsJsonArray("video_versions")?.firstOrNull()?.asJsonObject?.get("url")?.takeIf { !it.isJsonNull }?.asString
            ?: obj.getAsJsonArray("video_resources")?.firstOrNull()?.asJsonObject?.get("src")?.takeIf { !it.isJsonNull }?.asString
            ?: obj.get("video_url")?.takeIf { !it.isJsonNull }?.asString

        val imgUrl = obj.getAsJsonObject("image_versions2")?.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject?.get("url")?.takeIf { !it.isJsonNull }?.asString
            ?: obj.get("display_url")?.takeIf { !it.isJsonNull }?.asString
            ?: obj.get("display_uri")?.takeIf { !it.isJsonNull }?.asString

        val isVideo = !vidUrl.isNullOrBlank() ||
            (obj.get("is_video")?.takeIf { !it.isJsonNull }?.asBoolean == true) ||
            (obj.get("media_type")?.takeIf { !it.isJsonNull }?.asInt == 2)

        val cdnUrl = if (isVideo && !vidUrl.isNullOrBlank()) vidUrl else (imgUrl ?: "")
        if (cdnUrl.isBlank()) return null

        val takenAtMs = TimestampNormalizer.extractTimestampMillis(
            obj,
            "taken_at",
            "takenAt",
            "taken_at_timestamp",
            "created_at",
            "createdAt",
            "device_timestamp",
            fallbackMs = System.currentTimeMillis()
        )

        return InstagramHighlightItem(
            id = id,
            highlightId = highlightId,
            mediaType = if (isVideo) "video" else "image",
            mediaUrl = cdnUrl,
            takenAt = takenAtMs
        )
    }

    fun fetchActiveUserStories(
        userId: String?,
        username: String,
        cookieString: String?
    ): List<InstagramHighlightItem> = fetchActiveUserStoriesDetailed(userId, username, cookieString).stories

    fun fetchActiveUserStoriesDetailed(
        userId: String?,
        username: String,
        cookieString: String?,
        profileGatewayPolicy: String? = null,
        forceFresh: Boolean = false
    ): StoryFeedResult {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val virtualHighlightId = "active_story:$cleanUser"
        val hasSession = !cookieString.isNullOrBlank()
        val viewerDsUserId = extractDsUserId(cookieString)
        var authoritativeEmpty = false

        // Ensure userId is valid and NOT poisoned by the logged-in viewer's own ds_user_id
        var resolvedUserId = userId?.trim()?.takeIf { it.isNotBlank() }
        if (resolvedUserId.isNullOrBlank() || (viewerDsUserId != null && resolvedUserId == viewerDsUserId)) {
            val freshSnap = try { fetchViaHtml(cleanUser) } catch (_: Exception) { null }
                ?: try { fetchViaWebApi(cleanUser, cookieString = null) } catch (_: Exception) { null }
            if (!freshSnap?.instagramId.isNullOrBlank()) {
                resolvedUserId = freshSnap!!.instagramId
            }
        }

        val gw = relayGatewayClient
        val gwDecision = gw?.manager?.explainDecision(GatewayFeature.STORIES, profileGatewayPolicy) ?: "off"
        AppLogger.i(TAG, "fetchActiveUserStories(@$cleanUser, uid=$resolvedUserId) start (hasSession=$hasSession, gw=$gwDecision)")

        // Instagram strictly requires an authenticated session or Cloud API to serve active 24h story media.
        // Running anonymous REST + WebView loops against /stories/<user>/ yields 0 items and triggers IP-wide is_from_rle.
        if (!hasSession && !isGatewayOperational(GatewayFeature.STORIES, profileGatewayPolicy)) {
            AppLogger.i(
                TAG,
                "fetchActiveUserStories(@$cleanUser) skipped: active stories require a linked session or Cloud API (hasSession=false, gw=$gwDecision)"
            )
            return StoryFeedResult(emptyList(), authoritative = false)
        }

        // Tier 0: Cloud API Gateway (ONLY when effective mode is PRIORITY)
        if (gw != null && gw.manager.shouldTryFirst(GatewayFeature.STORIES, hasSession, profileGatewayPolicy)) {
            val gwRes = gw.fetchStories(cleanUser, bypassCache = forceFresh)
            if (gwRes.status.isAuthoritative || gwRes.status == GatewayCallStatus.PARTIAL) {
                val nowMsFallback = System.currentTimeMillis()
                val mapped = gwRes.data.map { item ->
                    val normalizedMs = TimestampNormalizer.toEpochMillis(
                        item.takenAtMs.takeIf { it > 0L } ?: item.takenAtSec,
                        fallbackMs = nowMsFallback
                    )
                    InstagramHighlightItem(
                        id = item.id,
                        highlightId = virtualHighlightId,
                        mediaType = item.mediaType,
                        mediaUrl = item.mediaUrl,
                        takenAt = normalizedMs
                    )
                }
                AppLogger.i(TAG, "fetchActiveUserStories(@$cleanUser) T0-CloudGateway OK (${mapped.size} items, status=${gwRes.status})")
                return StoryFeedResult(mapped, authoritative = gwRes.status.isAuthoritative)
            }
        }

        // Tier 1A & 1B: Mobile API (i.instagram.com) + Web v1 REST endpoints (supports both authenticated and guest cookies)
        val nowMs = System.currentTimeMillis()
        val tryStoryRest = !hasSession || headlessScraper == null || nowMs >= reelsMediaApiCooldownUntilMs
        if (!resolvedUserId.isNullOrBlank() && tryStoryRest) {
            val encodedId = URLEncoder.encode(resolvedUserId, "UTF-8")
            val storyCandidates = buildList {
                if (hasSession && nowMs >= mobileApiBlockedUntilMs) {
                    add("https://i.instagram.com/api/v1/feed/reels_media/?reel_ids=$encodedId" to IG_ANDROID_APP_UA)
                    add("https://i.instagram.com/api/v1/feed/user/$encodedId/story/" to IG_ANDROID_APP_UA)
                }
                add("https://www.instagram.com/api/v1/feed/reels_media/?reel_ids=$encodedId" to DESKTOP_CHROME_UA)
                add("https://www.instagram.com/api/v1/feed/user/$encodedId/story/" to DESKTOP_CHROME_UA)
            }
            val referer = "https://www.instagram.com/stories/$cleanUser/"
            val effectiveRestCookie = cookieString?.takeIf { it.isNotBlank() } ?: getOrFetchGuestCookies()
            var sawApiBroken = false
            for ((v1Url, ua) in storyCandidates) {
                try {
                    val reqBuilder = if (!effectiveRestCookie.isNullOrBlank()) {
                        applyAuthenticatedApiHeaders(
                            builder = Request.Builder().url(v1Url),
                            cookieString = effectiveRestCookie,
                            referer = referer,
                            userAgent = ua
                        )
                    } else {
                        Request.Builder()
                            .url(v1Url)
                            .header("User-Agent", ua)
                            .header("X-IG-App-ID", APP_ID)
                            .header("X-Requested-With", "XMLHttpRequest")
                            .header("Referer", referer)
                            .header("Accept", "*/*")
                    }
                    clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (resp.isSuccessful && body.trimStart().startsWith("{")) {
                            val parsed = parseReelsMediaJson(body, virtualHighlightId, resolvedUserId)
                            if (parsed.isNotEmpty()) {
                                reelsMediaApiCooldownUntilMs = 0L
                                AppLogger.i(TAG, "fetchActiveUserStories(@$cleanUser) Tier1 OK (${parsed.size} items, hasSession=$hasSession)")
                                return StoryFeedResult(parsed, authoritative = hasSession)
                            }
                            sawApiBroken = true
                            AppLogger.d(TAG, "fetchActiveUserStories(@$cleanUser) REST HTTP 200 but 0 items: ${body.take(120)}")
                        } else {
                            if (resp.code == 403 || resp.code == 404 || resp.code >= 500) {
                                sawApiBroken = true
                            }
                            if ((resp.code == 403 || resp.code == 401) && v1Url.startsWith("https://i.instagram.com/")) {
                                mobileApiBlockedUntilMs = System.currentTimeMillis() + 30L * 60L * 1000L
                            }
                            AppLogger.d(TAG, "fetchActiveUserStories(@$cleanUser) HTTP ${resp.code} (${v1Url.substringBefore("?")}) hasSession=$hasSession")
                        }
                    }
                } catch (e: Exception) {
                    AppLogger.w(TAG, "fetchActiveUserStories(@$cleanUser) Tier1 error: ${e.message}")
                }
            }
            if (sawApiBroken && hasSession && headlessScraper != null) {
                reelsMediaApiCooldownUntilMs = System.currentTimeMillis() + 30L * 60L * 1000L
                AppLogger.i(TAG, "Active stories REST unavailable (403/500/empty); routing directly to WebView for 30m")
            }
        }

        // Tier 2: Headless WebView live web player (runs for BOTH authenticated and public sessionless accounts)
        if (headlessScraper != null) {
            try {
                val wvResult = runBlocking {
                    headlessScraper.scrapeStoriesOrHighlightDetailed(
                        targetUrl = "https://www.instagram.com/stories/$cleanUser/",
                        highlightId = virtualHighlightId,
                        cookieString = cookieString,
                        expectedUsername = cleanUser,
                        expectedUserId = resolvedUserId
                    )
                }
                if (wvResult.items.isNotEmpty()) {
                    // Without a session, WebView often captures only a partial preview stub (e.g. 1-4 items).
                    // If Cloud API Gateway is available as fallback, prefer/merge it so no live stories are missed.
                    if (!hasSession && gw != null && gw.manager.shouldTryAsFallback(GatewayFeature.STORIES, profileGatewayPolicy)) {
                        val gwRes = gw.fetchStories(cleanUser, bypassCache = forceFresh)
                        if (gwRes.status.hasUsableData && gwRes.data.size >= wvResult.items.size) {
                            val nowMsGw = System.currentTimeMillis()
                            val mapped = gwRes.data.map { item ->
                                val normalizedMs = TimestampNormalizer.toEpochMillis(
                                    item.takenAtMs.takeIf { it > 0L } ?: item.takenAtSec,
                                    fallbackMs = nowMsGw
                                )
                                InstagramHighlightItem(
                                    id = item.id,
                                    highlightId = virtualHighlightId,
                                    mediaType = item.mediaType,
                                    mediaUrl = item.mediaUrl,
                                    takenAt = normalizedMs
                                )
                            }
                            AppLogger.i(TAG, "fetchActiveUserStories(@$cleanUser) upgraded partial WebView (${wvResult.items.size}) -> CloudGateway (${mapped.size} items)")
                            return StoryFeedResult(mapped, authoritative = gwRes.status.isAuthoritative)
                        }
                    }
                    AppLogger.i(TAG, "fetchActiveUserStories(@$cleanUser) Tier2-WebView OK (${wvResult.items.size} items, auth=${wvResult.authoritative}, hasSession=$hasSession)")
                    return StoryFeedResult(wvResult.items, authoritative = hasSession && wvResult.authoritative)
                }
                if (hasSession && wvResult.authoritative) {
                    AppLogger.i(TAG, "fetchActiveUserStories(@$cleanUser) Tier2-WebView confirmed 0 active stories")
                    return StoryFeedResult(emptyList(), authoritative = true)
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "fetchActiveUserStories(@$cleanUser) Tier2-WebView error: ${e.message}")
            }
        }

        // Tier 3: Desktop SSR on /stories/<username>/ with full Chrome headers + guest cookies
        var harvestedStoryLsd: String? = null
        var harvestedStoryDocs: List<String> = emptyList()
        try {
            val ssrUrl = "https://www.instagram.com/stories/$cleanUser/"
            val reqBuilder = applyGuestBrowserHeaders(
                Request.Builder().url(ssrUrl),
                referer = "https://www.instagram.com/$cleanUser/"
            )
            val effectiveSsrCookie = cookieString?.takeIf { it.isNotBlank() } ?: getOrFetchGuestCookies()
            if (!effectiveSsrCookie.isNullOrBlank()) {
                reqBuilder.header("Cookie", effectiveSsrCookie)
            }

            val html = clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else {
                    AppLogger.d(TAG, "fetchActiveUserStories(@$cleanUser) Tier3-SSR HTTP ${resp.code}")
                    ""
                }
            }
            if (html.isNotBlank()) {
                harvestedStoryLsd = extractLsdFromHtml(html)
                harvestedStoryDocs = extractStoryPolarisDocIdsFromHtml(html, isTray = false)
                val parsed = parseHighlightStoriesFromSsrHtml(html, virtualHighlightId)
                if (parsed.isNotEmpty()) {
                    AppLogger.i(TAG, "fetchActiveUserStories(@$cleanUser) Tier3-SSR OK (${parsed.size} items)")
                    return StoryFeedResult(parsed, authoritative = false)
                }
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "Desktop SSR active stories failed for @$cleanUser: ${e.message}")
        }

        // Tier 3.5: Polaris GraphQL POST for active stories
        if (!resolvedUserId.isNullOrBlank()) {
            val polarisCookie = cookieString?.takeIf { it.isNotBlank() } ?: getOrFetchGuestCookies()
            val polarisLsd = harvestedStoryLsd ?: cachedGuestLsd
            if (!polarisCookie.isNullOrBlank() && !polarisLsd.isNullOrBlank()) {
                val docIds = (harvestedStoryDocs + listOf("25317500907894419", "7177001612403437")).distinct()
                val polarisItems = fetchReelsViaPolarisGraphql(
                    reelIds = listOf(resolvedUserId),
                    highlightId = virtualHighlightId,
                    referer = "https://www.instagram.com/stories/$cleanUser/",
                    cookieString = polarisCookie,
                    lsd = polarisLsd,
                    docIds = docIds
                )
                if (polarisItems.isNotEmpty()) {
                    AppLogger.i(TAG, "fetchActiveUserStories(@$cleanUser) Tier3.5-Polaris OK (${polarisItems.size} items)")
                    return StoryFeedResult(polarisItems, authoritative = false)
                }
            }
        }

        // Tier 4: Legacy GraphQL query_hash fallback
        if (!resolvedUserId.isNullOrBlank() && hasSession && System.currentTimeMillis() >= highlightsGraphqlDeadUntilMs) {
            try {
                val encodedIds = URLEncoder.encode("[\"$resolvedUserId\"]", "UTF-8")
                val gqlUrl = "https://www.instagram.com/graphql/query/?query_hash=452461bc5c9e67e8280862c4335b390c&variables=%7B%22reel_ids%22%3A$encodedIds%2C%22precomposed_overlay%22%3Afalse%7D"
                val reqBuilder = applyAuthenticatedApiHeaders(
                    builder = Request.Builder().url(gqlUrl),
                    cookieString = cookieString!!,
                    referer = "https://www.instagram.com/stories/$cleanUser/"
                )

                clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string()?.trimStart().orEmpty()
                        if (!body.startsWith("{")) {
                            highlightsGraphqlDeadUntilMs = System.currentTimeMillis() + 60L * 60L * 1000L
                            return StoryFeedResult(emptyList(), authoritative = false)
                        }
                        val root = gson.fromJson(body, JsonObject::class.java)
                        val reelsMedia = root?.getAsJsonObject("data")?.getAsJsonArray("reels_media")
                        val items = mutableListOf<InstagramHighlightItem>()
                        reelsMedia?.forEach { reelEl ->
                            reelEl.asJsonObject?.getAsJsonArray("items")?.forEach { el ->
                                el.asJsonObject?.let { parseSingleStoryNode(it, virtualHighlightId)?.let(items::add) }
                            }
                        }
                        if (items.isNotEmpty()) return StoryFeedResult(items, authoritative = true)
                    }
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "GraphQL active stories fallback failed for @$cleanUser: ${e.message}")
            }
        }

        if (gw != null &&
            !gw.manager.shouldTryFirst(GatewayFeature.STORIES, hasSession, profileGatewayPolicy) &&
            gw.manager.shouldTryAsFallback(GatewayFeature.STORIES, profileGatewayPolicy)
        ) {
            val gwRes = gw.fetchStories(cleanUser, bypassCache = forceFresh)
            if (gwRes.status.isAuthoritative || gwRes.status == GatewayCallStatus.PARTIAL) {
                val nowMsFallback = System.currentTimeMillis()
                val mapped = gwRes.data.map { item ->
                    val normalizedMs = TimestampNormalizer.toEpochMillis(
                        item.takenAtMs.takeIf { it > 0L } ?: item.takenAtSec,
                        fallbackMs = nowMsFallback
                    )
                    InstagramHighlightItem(
                        id = item.id,
                        highlightId = virtualHighlightId,
                        mediaType = item.mediaType,
                        mediaUrl = item.mediaUrl,
                        takenAt = normalizedMs
                    )
                }
                AppLogger.i(TAG, "fetchActiveUserStories(@$cleanUser) T5-CloudGateway-Fallback OK (${mapped.size} items, status=${gwRes.status})")
                return StoryFeedResult(mapped, authoritative = gwRes.status.isAuthoritative)
            }
        }

        return StoryFeedResult(emptyList(), authoritative = authoritativeEmpty)
    }

    suspend fun fetchRecentPostsDetailed(
        userId: String?,
        username: String,
        cookieString: String?,
        limit: Int = 24,
        isPrivate: Boolean = false,
        profileGatewayPolicy: String? = null,
        forceFresh: Boolean = false
    ): PostFetchResult {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val hasRealSession = !cookieString.isNullOrBlank()

        // Private accounts require a valid user session to view timeline posts
        if (isPrivate && !hasRealSession) {
            return PostFetchResult.RequiresSession
        }

        val gw = relayGatewayClient
        if (!isPrivate && gw != null && gw.manager.shouldTryFirst(GatewayFeature.POSTS, hasRealSession, profileGatewayPolicy)) {
            val gwRes = gw.fetchPosts(cleanUser, bypassCache = forceFresh)
            if (gwRes.status == GatewayCallStatus.SUCCESS || gwRes.status == GatewayCallStatus.PARTIAL) {
                AppLogger.i(TAG, "fetchRecentPostsDetailed(@$cleanUser) CloudGateway-Priority OK (${gwRes.data.size} items)")
                return PostFetchResult.Success(gwRes.data.take(limit), isCompleteFeed = !gwRes.hasNextPage && gwRes.data.size < limit)
            }
            if (gwRes.status == GatewayCallStatus.EMPTY) {
                AppLogger.i(TAG, "fetchRecentPostsDetailed(@$cleanUser) CloudGateway-Priority confirmed 0 posts")
                return PostFetchResult.Success(emptyList(), isCompleteFeed = true)
            }
        }

        val list = mutableListOf<InstagramPostItem>()
        var sawRateLimit = false

        // Public Zero-Login First: Desktop SSR Relay JSON Extraction (skip during IP RLE cooldown)
        if (!isPrivate && (hasRealSession || System.currentTimeMillis() >= anonymousSsrRleUntilMs)) {
            try {
                val ssrPosts = fetchPostsViaDesktopSsr(cleanUser, cookieString = null, limit = limit)
                if (ssrPosts.isNotEmpty()) {
                    return PostFetchResult.Success(ssrPosts)
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "Zero-login Desktop SSR post extraction failed for @$cleanUser: ${e.message}")
            }
        }

        // Public Zero-Login Embed Fallback (/<username>/embed/) — works even while IP SSR is in is_from_rle
        if (!isPrivate && !hasRealSession) {
            val embedPosts = getCachedOrFetchEmbedPosts(cleanUser, limit)
            if (embedPosts.isNotEmpty()) {
                AppLogger.i(TAG, "fetchRecentPostsDetailed(@$cleanUser) T1b-ProfileEmbed OK (${embedPosts.size} items)")
                return PostFetchResult.Success(embedPosts)
            }
        }

        val webApiCookies = if (!isPrivate) {
            val guestCookie = if (System.currentTimeMillis() >= guestWebApiBlockedUntilMs) getOrFetchGuestCookies() else null
            listOfNotNull(guestCookie, cookieString?.takeIf { it.isNotBlank() }).distinct()
        } else {
            listOfNotNull(cookieString?.takeIf { it.isNotBlank() })
        }
        for (effectiveCookie in webApiCookies) {
            try {
                val url = "https://www.instagram.com/api/v1/users/web_profile_info/?username=$cleanUser"
                val req = applyAuthenticatedApiHeaders(
                    builder = Request.Builder().url(url),
                    cookieString = effectiveCookie,
                    referer = "https://www.instagram.com/$cleanUser/"
                )

                clientWithRedirects.newCall(req.build()).execute().use { response ->
                    when (response.code) {
                        429 -> sawRateLimit = true
                        401, 403 -> {
                            if (isPrivate && !hasRealSession) return PostFetchResult.RequiresSession
                        }
                        200 -> {
                            val body = response.body?.string()
                            if (body != null && body.startsWith("{")) {
                                val needsLogin = body.contains("/accounts/login/") || body.contains("login_required")
                                if (!needsLogin) {
                                    val root = gson.fromJson(body, JsonObject::class.java)
                                    val userObj = root?.getAsJsonObject("data")?.getAsJsonObject("user")
                                    val returnedUsername = userObj?.get("username")?.takeIf { !it.isJsonNull }?.asString?.trim()
                                    if (!returnedUsername.isNullOrBlank() && !returnedUsername.equals(cleanUser, ignoreCase = true)) {
                                        return@use
                                    }
                                    val apiPrivate = userObj?.get("is_private")?.asBoolean ?: isPrivate
                                    if (apiPrivate && !hasRealSession) {
                                        return PostFetchResult.RequiresSession
                                    }
                                    val timelineObj = userObj?.getAsJsonObject("edge_owner_to_timeline_media")
                                    val edges = timelineObj?.getAsJsonArray("edges")
                                    val hasNextPage = timelineObj?.getAsJsonObject("page_info")
                                        ?.get("has_next_page")?.takeIf { !it.isJsonNull }?.asBoolean ?: true
                                    if (edges != null && edges.size() > 0) {
                                        for (edge in edges) {
                                            if (list.size >= limit) break
                                            val node = edge.asJsonObject?.getAsJsonObject("node") ?: continue
                                            val id = node.get("id")?.asString ?: continue
                                            val shortcode = node.get("shortcode")?.asString ?: id
                                            val isVideo = node.get("is_video")?.asBoolean ?: false
                                            val displayUrl = node.get("display_url")?.asString ?: ""
                                            val videoUrl = if (isVideo) node.get("video_url")?.asString else null
                                            val slides = extractSidecarSlides(node)
                                            val resolvedMediaType = when {
                                                slides.size > 1 -> "carousel"
                                                isVideo -> "video"
                                                else -> "image"
                                            }
                                            val captionEdges = node.getAsJsonObject("edge_media_to_caption")?.getAsJsonArray("edges")
                                            val caption = if (captionEdges != null && captionEdges.size() > 0) {
                                                captionEdges[0].asJsonObject?.getAsJsonObject("node")?.get("text")?.asString?.cleanDisplayText() ?: ""
                                            } else ""
                                            val likes = node.getAsJsonObject("edge_media_preview_like")?.get("count")?.asInt
                                                ?: node.getAsJsonObject("edge_liked_by")?.get("count")?.asInt ?: 0
                                            val comments = node.getAsJsonObject("edge_media_to_comment")?.get("count")?.asInt ?: 0
                                            val timestamp = node.get("taken_at_timestamp")?.asLong ?: (System.currentTimeMillis() / 1000L)

                                            list.add(
                                                InstagramPostItem(
                                                    id = shortcode,
                                                    shortcode = shortcode,
                                                    mediaType = resolvedMediaType,
                                                    displayUrl = displayUrl,
                                                    videoUrl = videoUrl,
                                                    caption = caption.cleanDisplayText(),
                                                    timestamp = timestamp * 1000L,
                                                    likeCount = likes,
                                                    commentCount = comments,
                                                    slides = slides
                                                )
                                            )
                                        }
                                        val isComplete = !hasNextPage && edges.size() < limit
                                        return PostFetchResult.Success(list, isCompleteFeed = isComplete)
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "Web profile info posts query failed: ${e.message}")
            }
        }

        if (hasRealSession) {
            try {
                val feedUrl = "https://www.instagram.com/api/v1/feed/user/$cleanUser/username/?count=$limit"
                val req = applyAuthenticatedApiHeaders(
                    builder = Request.Builder().url(feedUrl),
                    cookieString = cookieString!!,
                    referer = "https://www.instagram.com/$cleanUser/"
                )
                clientWithRedirects.newCall(req.build()).execute().use { response ->
                    if (response.code == 429) sawRateLimit = true
                    if (response.isSuccessful) {
                        val body = response.body?.string().orEmpty()
                        if (body.startsWith("{")) {
                            val root = gson.fromJson(body, JsonObject::class.java)
                            val items = root?.getAsJsonArray("items")
                            if (items != null && items.size() > 0) {
                                for (itemEl in items) {
                                    if (list.size >= limit) break
                                    val node = itemEl.asJsonObject ?: continue
                                    if (isSponsoredOrForeignPostNode(node, cleanUser)) continue
                                    val code = node.get("code")?.takeIf { !it.isJsonNull }?.asString ?: continue
                                    val mediaTypeInt = node.get("media_type")?.takeIf { !it.isJsonNull }?.asInt ?: 1
                                    val slides = extractPolarisCarouselSlides(node)
                                    val isCarousel = mediaTypeInt == 8 || slides.size > 1
                                    val isVideo = mediaTypeInt == 2
                                    val resolvedType = when {
                                        isCarousel -> "carousel"
                                        isVideo -> "video"
                                        else -> "image"
                                    }
                                    val displayUrl = node.getAsJsonObject("image_versions2")
                                        ?.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject?.get("url")?.asString
                                        ?: slides.firstOrNull()?.displayUrl
                                        ?: ""
                                    val videoUrl = node.getAsJsonArray("video_versions")
                                        ?.firstOrNull()?.asJsonObject?.get("url")?.asString
                                    val caption = node.getAsJsonObject("caption")?.get("text")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText().orEmpty()
                                    val likes = node.get("like_count")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                                    val comments = node.get("comment_count")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                                    val takenAtSec = node.get("taken_at")?.takeIf { !it.isJsonNull }?.asLong ?: (System.currentTimeMillis() / 1000L)
                                    list.add(
                                        InstagramPostItem(
                                            id = code,
                                            shortcode = code,
                                            mediaType = resolvedType,
                                            displayUrl = displayUrl.ifBlank { "https://www.instagram.com/p/$code/media/?size=l" },
                                            videoUrl = videoUrl,
                                            caption = caption,
                                            timestamp = takenAtSec * 1000L,
                                            likeCount = likes,
                                            commentCount = comments,
                                            slides = slides
                                        )
                                    )
                                }
                                if (list.isNotEmpty()) {
                                    val moreAvailable = root.get("more_available")?.takeIf { !it.isJsonNull }?.asBoolean ?: true
                                    val isComplete = !moreAvailable && items.size() < limit
                                    return PostFetchResult.Success(list, isCompleteFeed = isComplete)
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "v1 feed/user/username failed for @$cleanUser: ${e.message}")
            }
        }

        // 2. Tier B: GraphQL query hash if user_id is provided and real session cookie exists
        if (!userId.isNullOrBlank() && hasRealSession) {
            try {
                val gqlUrl = "https://www.instagram.com/graphql/query/?query_hash=e7465275e4878740f5b475ab0877917b&variables=%7B%22id%22%3A%22$userId%22%2C%22first%22%3A$limit%7D"
                val req = Request.Builder()
                    .url(gqlUrl)
                    .header("User-Agent", USER_AGENT)
                    .header("X-IG-App-ID", APP_ID)
                    .header("Referer", "https://www.instagram.com/")
                    .header("Accept", "*/*")
                    .header("Cookie", cookieString!!)

                clientWithRedirects.newCall(req.build()).execute().use { response ->
                    if (response.code == 429) sawRateLimit = true
                    if (response.code in listOf(401, 403) && isPrivate) return PostFetchResult.RequiresSession
                    if (response.isSuccessful) {
                        val body = response.body?.string() ?: ""
                        val root = gson.fromJson(body, JsonObject::class.java)
                        val timelineObj = root?.getAsJsonObject("data")
                            ?.getAsJsonObject("user")
                            ?.getAsJsonObject("edge_owner_to_timeline_media")
                        val edges = timelineObj?.getAsJsonArray("edges")
                        val hasNextPage = timelineObj?.getAsJsonObject("page_info")
                            ?.get("has_next_page")?.takeIf { !it.isJsonNull }?.asBoolean ?: true
                        if (edges != null && edges.size() > 0) {
                            for (edge in edges) {
                                if (list.size >= limit) break
                                val node = edge.asJsonObject?.getAsJsonObject("node") ?: continue
                                val id = node.get("id")?.asString ?: continue
                                val shortcode = node.get("shortcode")?.asString ?: id
                                val isVideo = node.get("is_video")?.asBoolean ?: false
                                val displayUrl = node.get("display_url")?.asString ?: ""
                                val videoUrl = if (isVideo) node.get("video_url")?.asString else null
                                val slides = extractSidecarSlides(node)
                                val resolvedMediaType = when {
                                    slides.size > 1 -> "carousel"
                                    isVideo -> "video"
                                    else -> "image"
                                }
                                val captionEdges = node.getAsJsonObject("edge_media_to_caption")?.getAsJsonArray("edges")
                                val caption = if (captionEdges != null && captionEdges.size() > 0) {
                                    captionEdges[0].asJsonObject?.getAsJsonObject("node")?.get("text")?.asString?.cleanDisplayText() ?: ""
                                } else ""
                                val likes = node.getAsJsonObject("edge_media_preview_like")?.get("count")?.asInt ?: 0
                                val comments = node.getAsJsonObject("edge_media_to_comment")?.get("count")?.asInt ?: 0
                                val timestamp = node.get("taken_at_timestamp")?.asLong ?: (System.currentTimeMillis() / 1000L)

                                list.add(
                                    InstagramPostItem(
                                        id = shortcode,
                                        shortcode = shortcode,
                                        mediaType = resolvedMediaType,
                                        displayUrl = displayUrl,
                                        videoUrl = videoUrl,
                                        caption = caption.cleanDisplayText(),
                                        timestamp = timestamp * 1000L,
                                        likeCount = likes,
                                        commentCount = comments,
                                        slides = slides
                                    )
                                )
                            }
                            val isComplete = !hasNextPage && edges.size() < limit
                            return PostFetchResult.Success(list, isCompleteFeed = isComplete)
                        }
                    }
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "GraphQL timeline posts query failed: ${e.message}")
            }
        }

        if (!isPrivate && System.currentTimeMillis() >= anonymousSsrRleUntilMs) {
            try {
                val htmlUrl = "https://www.instagram.com/$cleanUser/"
                val htmlReq = Request.Builder()
                    .url(htmlUrl)
                    .header("User-Agent", DESKTOP_CHROME_UA)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .header("Sec-Fetch-Dest", "document")
                    .header("Sec-Fetch-Mode", "navigate")
                    .header("Sec-Fetch-Site", "none")

                clientWithRedirects.newCall(htmlReq.build()).execute().use { resp ->
                    if (resp.code == 429) {
                        sawRateLimit = true
                    } else if (resp.isSuccessful) {
                        val html = resp.body?.string() ?: ""
                        if (html.contains("\"is_private\":true") && !hasRealSession) {
                            return PostFetchResult.RequiresSession
                        }
                        val parsed = parsePostsFromSsrHtml(html, limit = limit, targetUsername = cleanUser)
                        if (parsed.isNotEmpty()) return PostFetchResult.Success(parsed)
                    }
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "HTML post parsing fallback failed: ${e.message}")
            }
        }

        if (list.isNotEmpty()) return PostFetchResult.Success(list)

        // Final public embed fallback (for authenticated runs whose session expired on a public account)
        if (!isPrivate && hasRealSession) {
            val embedPosts = getCachedOrFetchEmbedPosts(cleanUser, limit)
            if (embedPosts.isNotEmpty()) {
                AppLogger.i(TAG, "fetchRecentPostsDetailed(@$cleanUser) T1b-ProfileEmbed-Fallback OK (${embedPosts.size} items)")
                return PostFetchResult.Success(embedPosts)
            }
        }

        // Cloud API Gateway fallback for public accounts when native/SSR tiers failed or returned empty
        if (!isPrivate && gw != null &&
            !gw.manager.shouldTryFirst(GatewayFeature.POSTS, hasRealSession, profileGatewayPolicy) &&
            gw.manager.shouldTryAsFallback(GatewayFeature.POSTS, profileGatewayPolicy)
        ) {
            val gwRes = gw.fetchPosts(cleanUser, bypassCache = forceFresh)
            if (gwRes.status == GatewayCallStatus.SUCCESS || gwRes.status == GatewayCallStatus.PARTIAL) {
                AppLogger.i(TAG, "fetchRecentPostsDetailed(@$cleanUser) CloudGateway-Fallback OK (${gwRes.data.size} items)")
                return PostFetchResult.Success(gwRes.data.take(limit), isCompleteFeed = !gwRes.hasNextPage && gwRes.data.size < limit)
            }
            if (gwRes.status == GatewayCallStatus.EMPTY) {
                return PostFetchResult.Success(emptyList(), isCompleteFeed = true)
            }
        }

        if (isPrivate && !hasRealSession) return PostFetchResult.RequiresSession
        if (sawRateLimit) return PostFetchResult.RateLimited
        return PostFetchResult.Error("No posts returned")
    }

    private fun fetchPostsViaDesktopSsr(
        username: String,
        cookieString: String?,
        limit: Int
    ): List<InstagramPostItem> {
        val url = "https://www.instagram.com/$username/"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_CHROME_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Sec-Fetch-Dest", "document")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", "none")

        if (!cookieString.isNullOrBlank()) {
            req.header("Cookie", cookieString)
        }

        val html = clientWithRedirects.newCall(req.build()).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string().orEmpty()
        }
        if (html.isBlank()) return emptyList()

        return parsePostsFromSsrHtml(html, limit, targetUsername = username)
    }

    internal fun isSponsoredOrForeignPostNode(node: JsonObject, targetUsername: String?): Boolean {
        val adKeys = listOf(
            "ad_id", "fb_ad_id", "ad_action", "is_ad", "injected", "dr_ad_type",
            "ad_link_type", "ad_metadata", "sponsored_label", "is_sponsored",
            "ad_header_style", "ad_expiry_timestamp_in_millis", "ad_cta",
            "click_id", "ad_intent_data"
        )
        for (key in adKeys) {
            val el = node.get(key)
            if (el != null && !el.isJsonNull) {
                when {
                    el.isJsonPrimitive -> {
                        val p = el.asJsonPrimitive
                        if ((p.isBoolean && p.asBoolean) || (p.isString && p.asString.isNotBlank()) || (p.isNumber && p.asLong != 0L)) {
                            return true
                        }
                    }
                    el.isJsonObject -> if (el.asJsonObject.size() > 0) return true
                    el.isJsonArray -> if (el.asJsonArray.size() > 0) return true
                }
            }
        }
        val productType = node.get("product_type")?.takeIf { !it.isJsonNull }?.asString?.lowercase(Locale.ROOT).orEmpty()
        if (productType == "ad" || productType == "sponsored") return true

        val commerciality = node.get("commerciality_status")?.takeIf { !it.isJsonNull }?.asString?.lowercase(Locale.ROOT).orEmpty()
        if (commerciality == "ads" || commerciality == "sponsored") return true

        val label = node.get("label")?.takeIf { !it.isJsonNull }?.asString?.lowercase(Locale.ROOT).orEmpty()
        if (label.contains("sponsored") || label.contains("reklam") || label.contains("реклама")) return true

        val cleanTarget = targetUsername?.trim()?.trimStart('@')?.lowercase(Locale.ROOT).orEmpty()
        if (cleanTarget.isNotBlank()) {
            val ownerObj = node.getAsJsonObject("user") ?: node.getAsJsonObject("owner")
            val ownerName = ownerObj?.get("username")?.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (ownerName.isNotBlank() && ownerName != cleanTarget) {
                val isCoAuthor = node.getAsJsonArray("coauthor_producers")?.any { coEl ->
                    coEl.asJsonObject?.get("username")?.takeIf { !it.isJsonNull }?.asString?.trim()?.equals(cleanTarget, ignoreCase = true) == true
                } == true
                if (!isCoAuthor) return true
            }
        }
        return false
    }

    private fun hasNonEmptyField(obj: JsonObject, key: String): Boolean {
        val el = obj.get(key) ?: return false
        if (el.isJsonNull) return false
        return when {
            el.isJsonPrimitive -> {
                val p = el.asJsonPrimitive
                (p.isBoolean && p.asBoolean) || (p.isString && p.asString.isNotBlank()) || (p.isNumber && p.asLong != 0L)
            }
            el.isJsonObject -> el.asJsonObject.size() > 0
            el.isJsonArray -> el.asJsonArray.size() > 0
            else -> false
        }
    }

    internal fun parsePostsFromSsrHtml(
        html: String,
        limit: Int = 24,
        targetUsername: String? = null
    ): List<InstagramPostItem> {
        val results = mutableListOf<InstagramPostItem>()
        val seenCodes = hashSetOf<String>()
        val now = System.currentTimeMillis()

        val scriptPattern = Pattern.compile("<script[^>]*type=\"application/json\"[^>]*>(.*?)</script>", Pattern.DOTALL)
        val matcher = scriptPattern.matcher(html)

        fun collectEdgesFromJson(elem: JsonElement?) {
            if (elem == null || results.size >= limit) return
            when {
                elem.isJsonObject -> {
                    val obj = elem.asJsonObject
                    if (hasNonEmptyField(obj, "ad_id") || hasNonEmptyField(obj, "injected") || hasNonEmptyField(obj, "explore_story")) return
                    val connectionKeys = listOf(
                        "polaris_ordered_timeline_connection",
                        "xdt_api__v1__feed__user_timeline_graphql_connection",
                        "edge_owner_to_timeline_media"
                    )
                    for (connKey in connectionKeys) {
                        val edges = obj.getAsJsonObject(connKey)?.getAsJsonArray("edges") ?: continue
                        for (edgeEl in edges) {
                            if (results.size >= limit) break
                            val node = edgeEl.asJsonObject?.getAsJsonObject("node") ?: continue
                            if (isSponsoredOrForeignPostNode(node, targetUsername)) continue
                            val code = node.get("code")?.takeIf { !it.isJsonNull }?.asString
                                ?: node.get("shortcode")?.takeIf { !it.isJsonNull }?.asString
                                ?: continue
                            if (code.isBlank() || !seenCodes.add(code)) continue

                            val typename = node.get("__typename")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                            val mediaTypeInt = node.get("media_type")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                            val carouselCount = node.get("carousel_media_count")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                            val sidecarSlides = extractSidecarSlides(node)
                            val carouselSlides = extractPolarisCarouselSlides(node)
                            val slides = if (carouselSlides.isNotEmpty()) carouselSlides else sidecarSlides

                            val isCarousel = typename.contains("Carousel", ignoreCase = true) ||
                                typename.contains("Sidecar", ignoreCase = true) ||
                                mediaTypeInt == 8 ||
                                carouselCount > 1 ||
                                slides.size > 1
                            val isVideo = typename.contains("Video", ignoreCase = true) ||
                                mediaTypeInt == 2 ||
                                (node.get("is_video")?.takeIf { !it.isJsonNull }?.asBoolean == true)

                            val resolvedType = when {
                                isCarousel -> "carousel"
                                isVideo -> "video"
                                else -> "image"
                            }

                            val displayUrl = node.get("display_uri")?.takeIf { !it.isJsonNull }?.asString
                                ?: node.get("display_url")?.takeIf { !it.isJsonNull }?.asString
                                ?: node.getAsJsonObject("image_versions2")
                                    ?.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject?.get("url")?.asString
                                ?: ""
                            val videoUrl = node.get("video_url")?.takeIf { !it.isJsonNull }?.asString
                                ?: node.getAsJsonArray("video_versions")?.firstOrNull()?.asJsonObject?.get("url")?.asString

                            val caption = node.getAsJsonObject("caption")?.get("text")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText()
                                ?: node.getAsJsonObject("edge_media_to_caption")?.getAsJsonArray("edges")
                                    ?.firstOrNull()?.asJsonObject?.getAsJsonObject("node")?.get("text")?.asString?.cleanDisplayText()
                                ?: ""

                            val likes = node.get("like_count")?.takeIf { !it.isJsonNull }?.asInt
                                ?: node.getAsJsonObject("edge_media_preview_like")?.get("count")?.asInt
                                ?: 0
                            val comments = node.get("comment_count")?.takeIf { !it.isJsonNull }?.asInt
                                ?: node.getAsJsonObject("edge_media_to_comment")?.get("count")?.asInt
                                ?: 0
                            val takenAtSec = node.get("taken_at")?.takeIf { !it.isJsonNull }?.asLong
                                ?: node.get("taken_at_timestamp")?.takeIf { !it.isJsonNull }?.asLong
                            val timestampMs = if (takenAtSec != null && takenAtSec > 0L) {
                                takenAtSec * 1000L
                            } else {
                                now - (results.size * 1000L)
                            }

                            results.add(
                                InstagramPostItem(
                                    id = code,
                                    shortcode = code,
                                    mediaType = resolvedType,
                                    displayUrl = displayUrl.ifBlank { "https://www.instagram.com/p/$code/media/?size=l" },
                                    videoUrl = videoUrl,
                                    caption = caption,
                                    timestamp = timestampMs,
                                    likeCount = likes,
                                    commentCount = comments,
                                    slides = slides
                                )
                            )
                        }
                    }

                    for ((_, value) in obj.entrySet()) {
                        if (results.size >= limit) break
                        collectEdgesFromJson(value)
                    }
                }
                elem.isJsonArray -> {
                    for (child in elem.asJsonArray) {
                        if (results.size >= limit) break
                        collectEdgesFromJson(child)
                    }
                }
            }
        }

        while (matcher.find() && results.size < limit) {
            val rawJson = matcher.group(1) ?: continue
            if (!rawJson.contains("polaris_ordered_timeline_connection") &&
                !rawJson.contains("xdt_api__v1__feed__user_timeline_graphql_connection") &&
                !rawJson.contains("edge_owner_to_timeline_media")
            ) {
                continue
            }
            try {
                val parsed = gson.fromJson(rawJson, JsonElement::class.java)
                collectEdgesFromJson(parsed)
            } catch (_: Exception) {
                // Skip non-standard script payload
            }
        }

        return results
    }

    private fun extractPolarisCarouselSlides(node: JsonObject): List<CarouselSlideHint> {
        val arr = node.getAsJsonArray("carousel_media") ?: return emptyList()
        val slides = mutableListOf<CarouselSlideHint>()
        arr.forEachIndexed { idx, el ->
            val cObj = el.asJsonObject ?: return@forEachIndexed
            val vidUrl = cObj.getAsJsonArray("video_versions")?.firstOrNull()?.asJsonObject?.get("url")?.asString
                ?: cObj.get("video_url")?.takeIf { !it.isJsonNull }?.asString
            val imgObj = cObj.getAsJsonObject("image_versions2")?.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
            val imgUrl = imgObj?.get("url")?.asString
                ?: cObj.get("display_uri")?.takeIf { !it.isJsonNull }?.asString
                ?: cObj.get("display_url")?.takeIf { !it.isJsonNull }?.asString
                ?: ""
            val w = imgObj?.get("width")?.asInt ?: cObj.get("original_width")?.takeIf { !it.isJsonNull }?.asInt ?: 0
            val h = imgObj?.get("height")?.asInt ?: cObj.get("original_height")?.takeIf { !it.isJsonNull }?.asInt ?: 0
            val isVid = !vidUrl.isNullOrBlank() || (cObj.get("media_type")?.takeIf { !it.isJsonNull }?.asInt == 2)
            if (imgUrl.isNotBlank() || !vidUrl.isNullOrBlank()) {
                slides.add(
                    CarouselSlideHint(
                        position = idx,
                        mediaType = if (isVid) "video" else "image",
                        displayUrl = imgUrl,
                        videoUrl = vidUrl,
                        width = w,
                        height = h
                    )
                )
            }
        }
        return slides
    }

    internal fun parsePostDetailsFromSsrHtml(html: String, shortcode: String): PostMediaDetails? {
        val scriptPattern = Pattern.compile("<script[^>]*type=\"application/json\"[^>]*>(.*?)</script>", Pattern.DOTALL)
        val matcher = scriptPattern.matcher(html)

        var foundNode: JsonObject? = null
        fun findMediaObject(elem: JsonElement?) {
            if (elem == null || foundNode != null) return
            when {
                elem.isJsonObject -> {
                    val obj = elem.asJsonObject
                    val code = obj.get("code")?.takeIf { !it.isJsonNull }?.asString
                    val hasPayload = obj.has("carousel_media") || obj.has("image_versions2") || obj.has("video_versions")
                    if (code.equals(shortcode, ignoreCase = true) && hasPayload) {
                        foundNode = obj
                        return
                    }
                    val polaris = obj.getAsJsonObject("xig_polaris_media")?.getAsJsonObject("if_not_gated_logged_out")
                    if (polaris != null) {
                        foundNode = polaris
                        return
                    }
                    for ((_, v) in obj.entrySet()) {
                        if (foundNode != null) return
                        findMediaObject(v)
                    }
                }
                elem.isJsonArray -> {
                    for (child in elem.asJsonArray) {
                        if (foundNode != null) return
                        findMediaObject(child)
                    }
                }
            }
        }

        while (matcher.find() && foundNode == null) {
            val raw = matcher.group(1) ?: continue
            if (!raw.contains("xig_polaris_media") && !raw.contains("carousel_media")) continue
            try {
                val parsed = gson.fromJson(raw, JsonElement::class.java)
                findMediaObject(parsed)
            } catch (_: Exception) {
            }
        }

        val mediaObj = foundNode ?: return null
        val carouselSlides = extractPolarisCarouselSlides(mediaObj)
        val slides = if (carouselSlides.isNotEmpty()) {
            carouselSlides
        } else {
            val vidUrl = mediaObj.getAsJsonArray("video_versions")?.firstOrNull()?.asJsonObject?.get("url")?.asString
            val imgObj = mediaObj.getAsJsonObject("image_versions2")?.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
            val imgUrl = imgObj?.get("url")?.asString
                ?: mediaObj.get("display_uri")?.takeIf { !it.isJsonNull }?.asString
                ?: ""
            if (imgUrl.isNotBlank() || !vidUrl.isNullOrBlank()) {
                listOf(
                    CarouselSlideHint(
                        position = 0,
                        mediaType = if (!vidUrl.isNullOrBlank()) "video" else "image",
                        displayUrl = imgUrl,
                        videoUrl = vidUrl,
                        width = imgObj?.get("width")?.asInt ?: 0,
                        height = imgObj?.get("height")?.asInt ?: 0
                    )
                )
            } else emptyList()
        }

        if (slides.isEmpty()) return null

        val caption = mediaObj.getAsJsonObject("caption")?.get("text")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText()
        val likes = mediaObj.get("like_count")?.takeIf { !it.isJsonNull }?.asInt
        val comments = mediaObj.get("comment_count")?.takeIf { !it.isJsonNull }?.asInt
        val takenAt = mediaObj.get("taken_at")?.takeIf { !it.isJsonNull }?.asLong?.let { it * 1000L }
        val duration = mediaObj.get("video_duration")?.takeIf { !it.isJsonNull }?.asDouble?.toInt()

        return PostMediaDetails(
            slides = slides,
            metadata = ExtractedPostMetadata(
                caption = caption?.ifBlank { null },
                likeCount = likes,
                commentCount = comments,
                postedAtMillis = takenAt,
                durationSeconds = duration,
                displayUrl = slides.first().displayUrl.ifBlank { null }
            )
        )
    }

    // Extracts ordered carousel slides from an Instagram timeline/post GraphQL node.
    private fun extractSidecarSlides(node: JsonObject): List<CarouselSlideHint> {
        val edges = node.getAsJsonObject("edge_sidecar_to_children")?.getAsJsonArray("edges") ?: return emptyList()
        val slides = mutableListOf<CarouselSlideHint>()
        edges.forEachIndexed { idx, elem ->
            val child = elem.asJsonObject?.getAsJsonObject("node") ?: return@forEachIndexed
            val isVid = child.get("is_video")?.asBoolean ?: false
            val disp = child.get("display_url")?.asString ?: ""
            val vid = if (isVid) child.get("video_url")?.asString else null
            val dims = child.getAsJsonObject("dimensions")
            val w = dims?.get("width")?.asInt ?: 0
            val h = dims?.get("height")?.asInt ?: 0
            if (disp.isNotBlank() || !vid.isNullOrBlank()) {
                slides.add(
                    CarouselSlideHint(
                        position = idx,
                        mediaType = if (isVid) "video" else "image",
                        displayUrl = disp,
                        videoUrl = vid,
                        width = w,
                        height = h
                    )
                )
            }
        }
        return slides
    }

    fun fetchPostMediaDetails(
        shortcode: String,
        cookieString: String?,
        fallbackDisplayUrl: String = "",
        fallbackVideoUrl: String? = null,
        isVideoHint: Boolean = false
    ): PostMediaDetails? {
        val cleanCode = shortcode.trim()

        // 0. Zero-Login First: Desktop SSR HTML on /p/<shortcode>/ (NEVER sends session cookie,
        // returns full Carousel slides, HD URLs, likes, comments & taken_at for public posts)
        try {
            val postPageUrl = "https://www.instagram.com/p/$cleanCode/"
            val req = Request.Builder()
                .url(postPageUrl)
                .header("User-Agent", DESKTOP_CHROME_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Sec-Fetch-Dest", "document")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Site", "none")

            clientWithRedirects.newCall(req.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val html = resp.body?.string().orEmpty()
                    val parsed = parsePostDetailsFromSsrHtml(html, cleanCode)
                    if (parsed != null && parsed.slides.isNotEmpty()) {
                        return parsed
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Zero-login Post Desktop SSR fetch skipped for $cleanCode: ${e.message}")
        }

        val effectiveCookie = cookieString?.takeIf { it.isNotBlank() } ?: getOrFetchGuestCookies()

        // Try Instagram post JSON endpoint (?__a=1&__d=dis) — mainly for private posts / fallback
        try {
            val url = "https://www.instagram.com/p/$cleanCode/?__a=1&__d=dis"
            val req = Request.Builder().url(url)
            if (!effectiveCookie.isNullOrBlank()) {
                applyAuthenticatedApiHeaders(req, effectiveCookie, "https://www.instagram.com/p/$cleanCode/")
            } else {
                req.header("User-Agent", DESKTOP_CHROME_UA)
                    .header("X-IG-App-ID", APP_ID)
                    .header("X-Requested-With", "XMLHttpRequest")
                    .header("Referer", "https://www.instagram.com/p/$cleanCode/")
                    .header("Accept", "*/*")
            }

            clientWithRedirects.newCall(req.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    if (body.startsWith("{")) {
                        val root = gson.fromJson(body, JsonObject::class.java)
                        val mediaNode = root?.getAsJsonObject("graphql")?.getAsJsonObject("shortcode_media")
                        if (mediaNode != null) {
                            val sidecar = extractSidecarSlides(mediaNode)
                            val isVid = mediaNode.get("is_video")?.asBoolean ?: false
                            val disp = mediaNode.get("display_url")?.asString ?: fallbackDisplayUrl
                            val vid = if (isVid) mediaNode.get("video_url")?.asString else null
                            val slides = if (sidecar.isNotEmpty()) {
                                sidecar
                            } else if (disp.isNotBlank() || !vid.isNullOrBlank()) {
                                listOf(
                                    CarouselSlideHint(
                                        position = 0,
                                        mediaType = if (isVid) "video" else "image",
                                        displayUrl = disp,
                                        videoUrl = vid
                                    )
                                )
                            } else emptyList()

                            val capEdges = mediaNode.getAsJsonObject("edge_media_to_caption")?.getAsJsonArray("edges")
                            val caption = capEdges?.firstOrNull()?.asJsonObject?.getAsJsonObject("node")?.get("text")?.asString?.cleanDisplayText()
                            val likes = mediaNode.getAsJsonObject("edge_media_preview_like")?.get("count")?.asInt
                            val comments = mediaNode.getAsJsonObject("edge_media_to_comment")?.get("count")?.asInt
                            val ts = mediaNode.get("taken_at_timestamp")?.asLong?.let { it * 1000L }

                            if (slides.isNotEmpty()) {
                                return PostMediaDetails(
                                    slides = slides,
                                    metadata = ExtractedPostMetadata(
                                        caption = caption?.ifBlank { null },
                                        likeCount = likes,
                                        commentCount = comments,
                                        postedAtMillis = ts,
                                        displayUrl = disp.ifBlank { null }
                                    )
                                )
                            }
                        }

                        // v2 items[] schema (carousel_media / image_versions2 / video_versions)
                        val item = root?.getAsJsonArray("items")?.firstOrNull()?.asJsonObject
                        if (item != null) {
                            val slides = mutableListOf<CarouselSlideHint>()
                            val carouselArr = item.getAsJsonArray("carousel_media")
                            if (carouselArr != null && carouselArr.size() > 0) {
                                carouselArr.forEachIndexed { idx, el ->
                                    val cObj = el.asJsonObject ?: return@forEachIndexed
                                    val vidUrl = cObj.getAsJsonArray("video_versions")?.firstOrNull()?.asJsonObject?.get("url")?.asString
                                    val imgObj = cObj.getAsJsonObject("image_versions2")?.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
                                    val imgUrl = imgObj?.get("url")?.asString ?: ""
                                    val w = imgObj?.get("width")?.asInt ?: 0
                                    val h = imgObj?.get("height")?.asInt ?: 0
                                    if (imgUrl.isNotBlank() || !vidUrl.isNullOrBlank()) {
                                        slides.add(
                                            CarouselSlideHint(
                                                position = idx,
                                                mediaType = if (!vidUrl.isNullOrBlank()) "video" else "image",
                                                displayUrl = imgUrl,
                                                videoUrl = vidUrl,
                                                width = w,
                                                height = h
                                            )
                                        )
                                    }
                                }
                            } else {
                                val vidUrl = item.getAsJsonArray("video_versions")?.firstOrNull()?.asJsonObject?.get("url")?.asString
                                val imgObj = item.getAsJsonObject("image_versions2")?.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
                                val imgUrl = imgObj?.get("url")?.asString ?: fallbackDisplayUrl
                                if (imgUrl.isNotBlank() || !vidUrl.isNullOrBlank()) {
                                    slides.add(
                                        CarouselSlideHint(
                                            position = 0,
                                            mediaType = if (!vidUrl.isNullOrBlank()) "video" else "image",
                                            displayUrl = imgUrl,
                                            videoUrl = vidUrl,
                                            width = imgObj?.get("width")?.asInt ?: 0,
                                            height = imgObj?.get("height")?.asInt ?: 0
                                        )
                                    )
                                }
                            }
                            if (slides.isNotEmpty()) {
                                val caption = item.getAsJsonObject("caption")?.get("text")?.asString?.cleanDisplayText()
                                val likes = item.get("like_count")?.asInt
                                val comments = item.get("comment_count")?.asInt
                                val ts = item.get("taken_at")?.asLong?.let { it * 1000L }
                                val duration = item.get("video_duration")?.asDouble?.toInt()
                                return PostMediaDetails(
                                    slides = slides,
                                    metadata = ExtractedPostMetadata(
                                        caption = caption?.ifBlank { null },
                                        likeCount = likes,
                                        commentCount = comments,
                                        postedAtMillis = ts,
                                        durationSeconds = duration,
                                        displayUrl = slides.first().displayUrl.ifBlank { null }
                                    )
                                )
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Post JSON detail fetch skipped for $cleanCode: ${e.message}")
        }

        try {
            val postPageUrl = "https://www.instagram.com/p/$cleanCode/"
            val req = Request.Builder()
                .url(postPageUrl)
                .header("User-Agent", DESKTOP_CHROME_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Sec-Fetch-Dest", "document")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Site", "none")

            if (!effectiveCookie.isNullOrBlank()) {
                req.header("Cookie", effectiveCookie)
            }

            clientWithRedirects.newCall(req.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val html = resp.body?.string().orEmpty()
                    val parsed = parsePostDetailsFromSsrHtml(html, cleanCode)
                    if (parsed != null && parsed.slides.isNotEmpty()) {
                        return parsed
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Post Desktop SSR fetch skipped for $cleanCode: ${e.message}")
        }

        // 2. Fallback to Embed enrichment
        val enriched = enrichPostViaEmbed(
            InstagramPostItem(
                id = cleanCode,
                shortcode = cleanCode,
                mediaType = if (isVideoHint) "video" else "image",
                displayUrl = fallbackDisplayUrl,
                videoUrl = fallbackVideoUrl
            )
        )
        return if (enriched.displayUrl.isNotBlank() || !enriched.videoUrl.isNullOrBlank()) {
            PostMediaDetails(
                slides = listOf(
                    CarouselSlideHint(
                        position = 0,
                        mediaType = enriched.mediaType,
                        displayUrl = enriched.displayUrl,
                        videoUrl = enriched.videoUrl
                    )
                ),
                metadata = ExtractedPostMetadata(
                    caption = enriched.caption.ifBlank { null },
                    likeCount = enriched.likeCount.takeIf { it > 0 },
                    commentCount = enriched.commentCount.takeIf { it > 0 },
                    postedAtMillis = enriched.timestamp.takeIf { it > 0L },
                    displayUrl = enriched.displayUrl.ifBlank { null }
                )
            )
        } else null
    }

    fun enrichPostViaEmbed(post: InstagramPostItem): InstagramPostItem {
        var displayUrl = post.displayUrl
        var videoUrl = post.videoUrl
        var mediaType = post.mediaType
        var caption = post.caption
        var timestamp = post.timestamp
        var likeCount = post.likeCount
        var commentCount = post.commentCount

        val embedUrls = if (post.mediaType == "video") {
            listOf(
                "https://www.instagram.com/reel/${post.shortcode}/embed/captioned/",
                "https://www.instagram.com/p/${post.shortcode}/embed/captioned/"
            )
        } else {
            listOf("https://www.instagram.com/p/${post.shortcode}/embed/captioned/")
        }

        for (embedUrl in embedUrls) {
            try {
                val req = Request.Builder()
                    .url(embedUrl)
                    .header("User-Agent", DESKTOP_CHROME_UA)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .header("Referer", "https://www.instagram.com/")
                    .build()

                clientWithRedirects.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val html = resp.body?.string() ?: return@use

                    // 1. High-res image URL
                    val imgPatterns = listOf(
                        Pattern.compile("\"display_url\"\\s*:\\s*\"([^\"]+)\""),
                        Pattern.compile("class=\"EmbeddedMediaImage\"[^>]*?src=\"([^\"]+)\"")
                    )
                    for (p in imgPatterns) {
                        val m = p.matcher(html)
                        if (m.find()) {
                            val raw = m.group(1)
                            if (!raw.isNullOrBlank()) {
                                val cleaned = unescapeHtml(unescapeJson(raw))
                                if (cleaned.startsWith("http")) {
                                    displayUrl = cleaned
                                    break
                                }
                            }
                        }
                    }

                    // 2. Video URL
                    val vidPatterns = listOf(
                        Pattern.compile("\"video_url\"\\s*:\\s*\"([^\"]+)\""),
                        Pattern.compile("<video[^>]*?src=\"([^\"]+)\"")
                    )
                    for (p in vidPatterns) {
                        val m = p.matcher(html)
                        if (m.find()) {
                            val raw = m.group(1)
                            if (!raw.isNullOrBlank()) {
                                val cleaned = unescapeHtml(unescapeJson(raw))
                                if (cleaned.startsWith("http")) {
                                    videoUrl = cleaned
                                    mediaType = "video"
                                    break
                                }
                            }
                        }
                    }

                    // 3. Full caption
                    val jsonCapMatcher = Pattern.compile(
                        "\"edge_media_to_caption\"\\s*:\\s*\\{\\s*\"edges\"\\s*:\\s*\\[\\s*\\{\\s*\"node\"\\s*:\\s*\\{\\s*\"text\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\""
                    ).matcher(html)
                    if (jsonCapMatcher.find()) {
                        val extracted = unescapeJson(jsonCapMatcher.group(1) ?: "").cleanDisplayText()
                        if (extracted.isNotBlank()) caption = extracted
                    } else {
                        val divCapMatcher = Pattern.compile(
                            "<div[^>]*class=\"[^\"]*Caption[^\"]*\"[^>]*>(.*?)</div>",
                            Pattern.DOTALL or Pattern.CASE_INSENSITIVE
                        ).matcher(html)
                        if (divCapMatcher.find()) {
                            val inner = divCapMatcher.group(1) ?: ""
                            val stripped = inner
                                .replace(Regex("<a[^>]*class=\"[^\"]*CaptionUsername[^\"]*\"[^>]*>.*?</a>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
                                .replace(Regex("<div[^>]*class=\"[^\"]*CaptionComments[^\"]*\"[^>]*>.*?</div>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
                                .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                                .replace(Regex("<[^>]+>"), " ")
                            val cleaned = unescapeHtml(stripped).replace(Regex("[ \\t]+"), " ").trim().cleanDisplayText()
                            if (cleaned.isNotBlank()) caption = cleaned
                        }
                    }

                    // 4. Timestamp
                    val tsMatcher = Pattern.compile("\"taken_at_timestamp\"\\s*:\\s*(\\d+)").matcher(html)
                    if (tsMatcher.find()) {
                        val sec = tsMatcher.group(1)?.toLongOrNull()
                        if (sec != null && sec > 0L) timestamp = sec * 1000L
                    } else {
                        val timeMatcher = Pattern.compile("<time[^>]*datetime=\"([^\"]+)\"").matcher(html)
                        if (timeMatcher.find()) {
                            parseIsoTimestamp(timeMatcher.group(1) ?: "")?.let { timestamp = it }
                        }
                    }

                    // 5. Likes & Comments
                    if (likeCount == 0) {
                        val likeMatcher = Pattern.compile("\"edge_media_preview_like\"\\s*:\\s*\\{\\s*\"count\"\\s*:\\s*(\\d+)").matcher(html)
                        if (likeMatcher.find()) {
                            likeCount = likeMatcher.group(1)?.toIntOrNull() ?: 0
                        }
                    }
                    if (commentCount == 0) {
                        val comMatcher = Pattern.compile("\"edge_media_to_comment\"\\s*:\\s*\\{\\s*\"count\"\\s*:\\s*(\\d+)").matcher(html)
                        if (comMatcher.find()) {
                            commentCount = comMatcher.group(1)?.toIntOrNull() ?: 0
                        }
                    }

                    return@use
                }
                if (caption.isNotBlank() || !videoUrl.isNullOrBlank()) break
            } catch (e: Exception) {
                AppLogger.w(TAG, "Embed fetch failed for ${post.shortcode}: ${e.message}")
            }
        }

        if (caption.isBlank() || displayUrl.isBlank() || displayUrl.contains("/media/?size=")) {
            try {
                val encodedPostUrl = URLEncoder.encode("https://www.instagram.com/p/${post.shortcode}/", "UTF-8")
                val oembedUrls = listOf(
                    "https://api.instagram.com/oembed/?url=$encodedPostUrl",
                    "https://www.instagram.com/api/v1/oembed/?url=$encodedPostUrl"
                )
                for (oUrl in oembedUrls) {
                    val req = Request.Builder()
                        .url(oUrl)
                        .header("User-Agent", DESKTOP_CHROME_UA)
                        .header("Accept", "application/json")
                        .build()
                    clientWithRedirects.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val body = resp.body?.string() ?: return@use
                            val json = gson.fromJson(body, JsonObject::class.java) ?: return@use
                            val thumb = json.get("thumbnail_url")?.asString
                            val title = json.get("title")?.asString?.cleanDisplayText()
                            if (!thumb.isNullOrBlank() && (displayUrl.isBlank() || displayUrl.contains("/media/?size="))) {
                                displayUrl = thumb
                            }
                            if (!title.isNullOrBlank() && caption.isBlank()) {
                                caption = title
                            }
                        }
                    }
                    if (caption.isNotBlank() && displayUrl.isNotBlank() && !displayUrl.contains("/media/?size=")) break
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "OEmbed fallback failed for ${post.shortcode}: ${e.message}")
            }
        }

        return post.copy(
            mediaType = mediaType,
            displayUrl = displayUrl,
            videoUrl = videoUrl,
            caption = caption,
            timestamp = timestamp,
            likeCount = likeCount,
            commentCount = commentCount
        )
    }

    private fun parseIsoTimestamp(raw: String): Long? {
        if (raw.isBlank()) return null
        val formats = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssZ"
        )
        for (fmt in formats) {
            try {
                val sdf = SimpleDateFormat(fmt, Locale.US)
                sdf.timeZone = TimeZone.getTimeZone("UTC")
                val parsed = sdf.parse(raw)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {}
        }
        return null
    }

    private fun unescapeHtml(input: String): String {
        var out = input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
        val hexEntity = Pattern.compile("&#x([0-9a-fA-F]+);")
        val hm = hexEntity.matcher(out)
        val sbHex = StringBuffer()
        while (hm.find()) {
            val code = hm.group(1)?.toIntOrNull(16)
            hm.appendReplacement(sbHex, if (code != null) String(Character.toChars(code)) else "")
        }
        hm.appendTail(sbHex)
        out = sbHex.toString()

        val decEntity = Pattern.compile("&#(\\d+);")
        val dm = decEntity.matcher(out)
        val sbDec = StringBuffer()
        while (dm.find()) {
            val code = dm.group(1)?.toIntOrNull()
            dm.appendReplacement(sbDec, if (code != null) String(Character.toChars(code)) else "")
        }
        dm.appendTail(sbDec)
        return sbDec.toString()
    }

    fun fetchRecentPosts(userId: String?, username: String, cookieString: String?, limit: Int = 24): List<InstagramPostItem> {
        return runBlocking {
            when (val res = fetchRecentPostsDetailed(userId, username, cookieString, limit)) {
                is PostFetchResult.Success -> res.posts
                else -> emptyList()
            }
        }
    }

    suspend fun fetchAllPostsPaginated(
        userId: String?,
        username: String,
        cookieString: String?,
        maxPosts: Int = 0, // 0 = Unlimited (fetch all)
        expectedTotal: Long = 0L,
        isPrivate: Boolean = false,
        pageDelayMs: Long = 250L,
        profileGatewayPolicy: String? = null,
        onPageDiscovered: suspend (List<InstagramPostItem>, Int) -> Unit = { _, _ -> }
    ): PostFetchResult {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val hasRealSession = !cookieString.isNullOrBlank()
        if (isPrivate && !hasRealSession) return PostFetchResult.RequiresSession

        val targetLimit = when {
            maxPosts > 0 -> maxPosts
            expectedTotal > 0L -> expectedTotal.coerceAtMost(2000L).toInt()
            else -> 1000
        }
        val allByCode = linkedMapOf<String, InstagramPostItem>()
        var sawRateLimit = false
        var v1ReachedEnd = false
        var v1HadPageFailure = false
        var truncatedByLimit = false

        suspend fun emitNew(items: List<InstagramPostItem>) {
            val fresh = mutableListOf<InstagramPostItem>()
            for (item in items) {
                if (allByCode.size >= targetLimit) {
                    if (!allByCode.containsKey(item.shortcode)) {
                        truncatedByLimit = true
                    }
                    break
                }
                val prev = allByCode[item.shortcode]
                if (prev == null) {
                    allByCode[item.shortcode] = item
                    fresh.add(item)
                } else if (prev.likeCount == 0 && item.likeCount > 0) {
                    val merged = prev.copy(
                        likeCount = item.likeCount,
                        commentCount = item.commentCount,
                        caption = item.caption.ifBlank { prev.caption },
                        timestamp = if (item.timestamp > 0L) item.timestamp else prev.timestamp,
                        slides = if (item.slides.isNotEmpty()) item.slides else prev.slides,
                        videoUrl = item.videoUrl ?: prev.videoUrl
                    )
                    allByCode[item.shortcode] = merged
                    fresh.add(merged)
                }
            }
            if (fresh.isNotEmpty()) {
                onPageDiscovered(fresh, allByCode.size)
            }
        }

        val gw = relayGatewayClient
        val gwDecision = gw?.manager?.explainDecision(GatewayFeature.POSTS, profileGatewayPolicy) ?: "off"
        AppLogger.i(TAG, "fetchAllPostsPaginated(@$cleanUser) start: targetLimit=$targetLimit expected=$expectedTotal hasSession=$hasRealSession gw=$gwDecision")

        // Stage 0: Cloud API Gateway posts (ONLY when PRIORITY mode & POSTS feature enabled; avoids extra /reels credit burn unless /posts empty)
        if (!isPrivate && gw != null && gw.manager.shouldTryFirst(GatewayFeature.POSTS, hasRealSession, profileGatewayPolicy)) {
            val postsRes = gw.fetchPosts(cleanUser)
            if (postsRes.status.hasUsableData) {
                emitNew(postsRes.data)
            }
            if (allByCode.isEmpty() && postsRes.status != GatewayCallStatus.RATE_LIMITED && postsRes.status != GatewayCallStatus.AUTH_ERROR) {
                val reelsRes = gw.fetchReels(cleanUser)
                if (reelsRes.status.hasUsableData) {
                    emitNew(reelsRes.data)
                }
            }
            if (allByCode.isNotEmpty() || postsRes.status == GatewayCallStatus.EMPTY) {
                val complete = !postsRes.hasNextPage && !truncatedByLimit && (maxPosts == 0)
                AppLogger.i(TAG, "fetchAllPostsPaginated(@$cleanUser) T0-CloudGateway OK (${allByCode.size} items, complete=$complete)")
                return PostFetchResult.Success(allByCode.values.toList(), isCompleteFeed = complete)
            }
        }

        // Stage 1: Instant Zero-Login Desktop SSR Page 1 (public profiles)
        if (!isPrivate && System.currentTimeMillis() >= anonymousSsrRleUntilMs) {
            try {
                val page1 = fetchPostsViaDesktopSsr(cleanUser, cookieString = null, limit = 24)
                if (page1.isNotEmpty()) {
                    emitNew(page1)
                    AppLogger.i(TAG, "fetchAllPostsPaginated(@$cleanUser) Stage1-SSR: ${page1.size} posts")
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "fetchAllPostsPaginated(@$cleanUser) Stage1-SSR error: ${e.message}")
            }
        }

        // Stage 1b: Public Profile Embed posts fallback (works even during IP SSR is_from_rle cooldown)
        if (!isPrivate && allByCode.isEmpty()) {
            val embedPosts = getCachedOrFetchEmbedPosts(cleanUser, targetLimit.coerceAtMost(24))
            if (embedPosts.isNotEmpty()) {
                emitNew(embedPosts)
                AppLogger.i(TAG, "fetchAllPostsPaginated(@$cleanUser) Stage1b-ProfileEmbed: ${embedPosts.size} posts")
            }
        }

        // If we already captured all expected posts, stop immediately (not marked isCompleteFeed since SSR is unpaginated)
        if (expectedTotal > 0L && allByCode.size.toLong() >= expectedTotal) {
            return PostFetchResult.Success(allByCode.values.toList(), isCompleteFeed = false)
        }

        // Stage 2: Fast Authenticated v1 Feed Cursor Pagination (33 posts/page via next_max_id)
        if (hasRealSession && allByCode.size < targetLimit) {
            val viewerDsId = extractDsUserId(cookieString)
            var resolvedUid = userId?.takeIf { it.isNotBlank() && it != viewerDsId }
            if (resolvedUid == null) {
                resolvedUid = try {
                    if (System.currentTimeMillis() >= mobileApiBlockedUntilMs) fetchViaMobileUsernameInfo(cleanUser, cookieString!!)?.instagramId else null
                } catch (_: Exception) { null }
                    ?: try { if (System.currentTimeMillis() >= anonymousSsrRleUntilMs) fetchViaHtml(cleanUser)?.instagramId else null } catch (_: Exception) { null }
            }

            var nextMaxId: String? = null
            var pageNum = 0
            val maxPages = ((targetLimit + 32) / 33).coerceIn(1, 65)

            while (pageNum < maxPages && allByCode.size < targetLimit) {
                pageNum++
                val cursorQuery = if (!nextMaxId.isNullOrBlank()) "&max_id=${URLEncoder.encode(nextMaxId, "UTF-8")}" else ""
                val candidates = buildList {
                    if (!resolvedUid.isNullOrBlank() && System.currentTimeMillis() >= mobileApiBlockedUntilMs) {
                        add("https://i.instagram.com/api/v1/feed/user/$resolvedUid/?count=33$cursorQuery" to IG_ANDROID_APP_UA)
                    }
                    if (!resolvedUid.isNullOrBlank()) {
                        add("https://www.instagram.com/api/v1/feed/user/$resolvedUid/?count=33$cursorQuery" to DESKTOP_CHROME_UA)
                    }
                    add("https://www.instagram.com/api/v1/feed/user/$cleanUser/username/?count=33$cursorQuery" to DESKTOP_CHROME_UA)
                }

                var pageItems: List<InstagramPostItem> = emptyList()
                var pageMore = false
                var pageNextCursor: String? = null
                var pageSucceeded = false

                for ((feedUrl, ua) in candidates) {
                    try {
                        val req = applyAuthenticatedApiHeaders(
                            builder = Request.Builder().url(feedUrl),
                            cookieString = cookieString!!,
                            referer = "https://www.instagram.com/$cleanUser/",
                            userAgent = ua
                        )
                        clientWithRedirects.newCall(req.build()).execute().use { resp ->
                            if (resp.code == 429) {
                                sawRateLimit = true
                                AppLogger.w(TAG, "fetchAllPostsPaginated(@$cleanUser) Stage2 page#$pageNum HTTP 429")
                                return@use
                            }
                            if (resp.isSuccessful) {
                                val body = resp.body?.string()?.trimStart().orEmpty()
                                if (body.startsWith("{")) {
                                    val root = gson.fromJson(body, JsonObject::class.java)
                                    val itemsArr = root?.getAsJsonArray("items")
                                    if (itemsArr != null) {
                                        pageSucceeded = true
                                        val parsed = mutableListOf<InstagramPostItem>()
                                        for (itemEl in itemsArr) {
                                            val node = itemEl.asJsonObject ?: continue
                                            if (isSponsoredOrForeignPostNode(node, cleanUser)) continue
                                            val code = node.get("code")?.takeIf { !it.isJsonNull }?.asString ?: continue
                                            val mediaTypeInt = node.get("media_type")?.takeIf { !it.isJsonNull }?.asInt ?: 1
                                            val slides = extractPolarisCarouselSlides(node)
                                            val isCarousel = mediaTypeInt == 8 || slides.size > 1
                                            val isVideo = mediaTypeInt == 2
                                            val displayUrl = node.getAsJsonObject("image_versions2")
                                                ?.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject?.get("url")?.asString
                                                ?: slides.firstOrNull()?.displayUrl
                                                ?: ""
                                            val videoUrl = node.getAsJsonArray("video_versions")
                                                ?.firstOrNull()?.asJsonObject?.get("url")?.asString
                                            val caption = node.getAsJsonObject("caption")?.get("text")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText().orEmpty()
                                            val likes = node.get("like_count")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                                            val comments = node.get("comment_count")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                                            val takenAtSec = node.get("taken_at")?.takeIf { !it.isJsonNull }?.asLong ?: (System.currentTimeMillis() / 1000L)
                                            parsed.add(
                                                InstagramPostItem(
                                                    id = code,
                                                    shortcode = code,
                                                    mediaType = when {
                                                        isCarousel -> "carousel"
                                                        isVideo -> "video"
                                                        else -> "image"
                                                    },
                                                    displayUrl = displayUrl.ifBlank { "https://www.instagram.com/p/$code/media/?size=l" },
                                                    videoUrl = videoUrl,
                                                    caption = caption,
                                                    timestamp = takenAtSec * 1000L,
                                                    likeCount = likes,
                                                    commentCount = comments,
                                                    slides = slides
                                                )
                                            )
                                        }
                                        pageItems = parsed
                                        pageMore = root.get("more_available")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                                        pageNextCursor = root.get("next_max_id")?.takeIf { !it.isJsonNull }?.asString
                                    }
                                }
                            } else {
                                AppLogger.d(TAG, "fetchAllPostsPaginated(@$cleanUser) Stage2 page#$pageNum HTTP ${resp.code}")
                            }
                        }
                    } catch (e: Exception) {
                        AppLogger.w(TAG, "fetchAllPostsPaginated(@$cleanUser) Stage2 page#$pageNum error: ${e.message}")
                    }
                    if (pageSucceeded) break
                }

                if (!pageSucceeded) {
                    v1HadPageFailure = true
                    break
                }
                if (pageItems.isNotEmpty()) {
                    emitNew(pageItems)
                    AppLogger.i(TAG, "fetchAllPostsPaginated(@$cleanUser) Stage2 page#$pageNum: +${pageItems.size} (total=${allByCode.size}/$targetLimit)")
                }

                if (!pageMore || pageNextCursor.isNullOrBlank()) {
                    v1ReachedEnd = true
                    break
                }
                nextMaxId = pageNextCursor
                if (pageDelayMs > 0L) {
                    kotlinx.coroutines.delay(pageDelayMs)
                }
            }
        }

        val stillMissingPages = allByCode.size < targetLimit &&
            !v1ReachedEnd &&
            (expectedTotal == 0L || allByCode.size.toLong() < expectedTotal) &&
            (allByCode.size <= 12 || expectedTotal > allByCode.size.toLong())
        if (stillMissingPages && headlessScraper != null && (!isPrivate || hasRealSession)) {
            try {
                val scrollDelay = (pageDelayMs * 3L).coerceIn(700L, 1800L)
                when (
                    val scrapeResult = headlessScraper.scrapePaginatedPosts(
                        username = cleanUser,
                        maxPosts = targetLimit,
                        cookieString = if (hasRealSession) cookieString else null,
                        scrollIntervalMs = scrollDelay
                    ) { batch ->
                        runBlocking { emitNew(batch) }
                    }
                ) {
                    is HeadlessScrapeResult.Success -> {
                        if (scrapeResult.posts.isNotEmpty()) {
                            emitNew(scrapeResult.posts)
                        } else if (allByCode.isEmpty()) {
                            return PostFetchResult.Success(emptyList(), isCompleteFeed = false)
                        }
                    }
                    is HeadlessScrapeResult.PrivateAccount -> {
                        if (allByCode.isEmpty()) return PostFetchResult.RequiresSession
                    }
                    is HeadlessScrapeResult.RateLimited -> {
                        sawRateLimit = true
                    }
                    is HeadlessScrapeResult.LoginWall -> {
                        if (allByCode.isEmpty() && isPrivate) return PostFetchResult.RequiresSession
                    }
                    is HeadlessScrapeResult.Failed -> Unit
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "fetchAllPostsPaginated(@$cleanUser) Stage3-WebView error: ${e.message}")
            }
        }

        // Stage 4: Fallback to Cloud API Gateway when empty OR when SSR returned fewer/stale items than expectedTotal sessionless
        val needsGatewayPostsSupplement = allByCode.isEmpty() ||
            (!hasRealSession && expectedTotal > 0L && allByCode.size.toLong() < expectedTotal)
        if (needsGatewayPostsSupplement && !isPrivate && gw != null &&
            !gw.manager.shouldTryFirst(GatewayFeature.POSTS, hasRealSession, profileGatewayPolicy) &&
            gw.manager.shouldTryAsFallback(GatewayFeature.POSTS, profileGatewayPolicy)
        ) {
            val postsRes = gw.fetchPosts(cleanUser, bypassCache = expectedTotal > allByCode.size.toLong())
            if (postsRes.status.hasUsableData) {
                emitNew(postsRes.data)
            }
            if (allByCode.isNotEmpty() && postsRes.status.hasUsableData) {
                AppLogger.i(TAG, "fetchAllPostsPaginated(@$cleanUser) Stage4-CloudGateway-Fallback OK (merged total=${allByCode.size} items)")
                return PostFetchResult.Success(allByCode.values.toList(), isCompleteFeed = !postsRes.hasNextPage && allByCode.size.toLong() >= expectedTotal)
            }
        }
        if (allByCode.isEmpty()) {
            return fetchRecentPostsDetailed(
                userId = userId,
                username = cleanUser,
                cookieString = cookieString,
                limit = 24,
                isPrivate = isPrivate,
                profileGatewayPolicy = profileGatewayPolicy
            )
        }

        val isCompleteFeed = (maxPosts == 0) &&
            v1ReachedEnd &&
            !v1HadPageFailure &&
            !sawRateLimit &&
            !truncatedByLimit
        AppLogger.i(TAG, "fetchAllPostsPaginated(@$cleanUser) DONE: total=${allByCode.size} posts discovered (isCompleteFeed=$isCompleteFeed)")
        return PostFetchResult.Success(allByCode.values.toList(), isCompleteFeed = isCompleteFeed)
    }

    /**
     * Authoritative multi-tier check to verify whether a specific Instagram post shortcode
     * still exists or has genuinely been deleted/archived.
     *
     * Rules:
     * - If ANY tier observes the post alive, immediately returns [PostExistenceStatus.EXISTS].
     * - Rate limits (429), login redirects, auth errors (401/403), or network errors NEVER
     *   count as deletion and result in [PostExistenceStatus.UNKNOWN].
     * - Public posts require at least 2 independent deletion confirmations (e.g. embed + oEmbed,
     *   or authenticated media/info + embed/page 404) to return [PostExistenceStatus.CONFIRMED_DELETED].
     * - Private posts with a valid session require explicit v1 media/info "Media not found"
     *   (or 2 authenticated 404 signals) to return [PostExistenceStatus.CONFIRMED_DELETED].
     */
    suspend fun verifyPostExistence(
        shortcode: String,
        username: String,
        cookieString: String?,
        isPrivate: Boolean
    ): PostExistenceStatus {
        val code = shortcode.trim().substringBefore('/').substringBefore('?')
        if (code.isBlank() ||
            !code.matches(Regex("^[A-Za-z0-9_-]{5,45}$")) ||
            code.contains("_slide_") ||
            code.endsWith("_thumb", ignoreCase = true)
        ) {
            return PostExistenceStatus.UNKNOWN
        }

        val cleanUser = username.trim().trimStart('@').lowercase(Locale.ROOT)
        val hasSession = !cookieString.isNullOrBlank()
        val mediaId = com.instalogger.app.engine.comments.CommentTreeEngine.shortcodeToMediaId(
            if (code.length > 11) code.take(11) else code
        )

        var apiMediaNotFound = false
        var webPost404 = false
        var embedSaysDeleted = false
        var oembed404 = false
        var publicPage404 = false

        // Tier 1: Authenticated v1 media/{mediaId}/info/ (works for both public & followed private accounts)
        if (hasSession && !mediaId.isNullOrBlank()) {
            try {
                val infoUrl = "https://www.instagram.com/api/v1/media/$mediaId/info/"
                val req = applyAuthenticatedApiHeaders(
                    builder = Request.Builder().url(infoUrl),
                    cookieString = cookieString!!,
                    referer = "https://www.instagram.com/$cleanUser/"
                )
                client.newCall(req.build()).execute().use { resp ->
                    val codeHttp = resp.code
                    val body = resp.body?.string().orEmpty()
                    val bodyLower = body.lowercase(Locale.ROOT)
                    val isAuthOrLimit = codeHttp == 429 || codeHttp == 401 || codeHttp == 403 ||
                        codeHttp in 300..399 ||
                        bodyLower.contains("login_required") ||
                        bodyLower.contains("checkpoint_required") ||
                        bodyLower.contains("challenge_required") ||
                        bodyLower.contains("please wait") ||
                        bodyLower.contains("not authorized")

                    if (!isAuthOrLimit && body.trimStart().startsWith("{")) {
                        val json = try { gson.fromJson(body, JsonObject::class.java) } catch (_: Exception) { null }
                        val items = json?.getAsJsonArray("items")
                        if (codeHttp == 200 && items != null && items.size() > 0) {
                            return PostExistenceStatus.EXISTS
                        }
                        val msg = json?.get("message")?.takeIf { !it.isJsonNull }?.asString?.lowercase(Locale.ROOT).orEmpty()
                        val statusStr = json?.get("status")?.takeIf { !it.isJsonNull }?.asString?.lowercase(Locale.ROOT).orEmpty()
                        if ((codeHttp == 400 || codeHttp == 404 || statusStr == "fail") &&
                            (msg.contains("media not found") || msg.contains("has been deleted") || msg.contains("media is unavailable"))
                        ) {
                            apiMediaNotFound = true
                        }
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "verifyPostExistence($code) Tier1 error: ${e.message}")
            }
        }

        // Tier 2: Authenticated post JSON endpoint (?__a=1&__d=dis) without following login redirects
        if (hasSession) {
            try {
                val webUrl = "https://www.instagram.com/p/$code/?__a=1&__d=dis"
                val req = applyAuthenticatedApiHeaders(
                    builder = Request.Builder().url(webUrl),
                    cookieString = cookieString!!,
                    referer = "https://www.instagram.com/$cleanUser/"
                )
                client.newCall(req.build()).execute().use { resp ->
                    val codeHttp = resp.code
                    val location = resp.header("Location").orEmpty()
                    val body = resp.body?.string().orEmpty()
                    val bodyLower = body.lowercase(Locale.ROOT)
                    val isLoginOrLimit = codeHttp == 429 || codeHttp == 401 || codeHttp == 403 ||
                        location.contains("/accounts/login") ||
                        location.contains("/challenge") ||
                        bodyLower.contains("login_required") ||
                        bodyLower.contains("please wait")

                    if (!isLoginOrLimit) {
                        if (codeHttp == 200) {
                            if (body.contains("\"shortcode\":\"$code\"") ||
                                body.contains("\"code\":\"$code\"") ||
                                body.contains("\"items\":[{") ||
                                (body.contains("xdt_shortcode_media") && !body.contains("\"xdt_shortcode_media\":null"))
                            ) {
                                return PostExistenceStatus.EXISTS
                            }
                        } else if (codeHttp == 404) {
                            webPost404 = true
                        }
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "verifyPostExistence($code) Tier2 error: ${e.message}")
            }
        }

        // Tier 3: Public Embed Check (/p/{code}/embed/captioned/ and /reel/{code}/embed/)
        if (!isPrivate) {
            var pEmbedDeleted = false
            var reelEmbedDeleted = false
            val embedChecks = listOf(
                "https://www.instagram.com/p/$code/embed/captioned/" to true,
                "https://www.instagram.com/reel/$code/embed/" to false
            )
            for ((embedUrl, isPostPath) in embedChecks) {
                try {
                    val req = Request.Builder()
                        .url(embedUrl)
                        .header("User-Agent", DESKTOP_CHROME_UA)
                        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                        .header("Accept-Language", "en-US,en;q=0.9")
                        .build()
                    clientWithRedirects.newCall(req).execute().use { resp ->
                        val finalPath = resp.request.url.encodedPath
                        if (finalPath.contains("/accounts/login") || finalPath.contains("/challenge")) {
                            return@use
                        }
                        if (resp.code == 429 || resp.code == 401 || resp.code == 403 || resp.code >= 500) {
                            return@use
                        }
                        val html = resp.body?.string().orEmpty()
                        if (resp.code == 200) {
                            val hasLiveMedia = html.contains("EmbeddedMediaImage") ||
                                html.contains("EmbeddedMediaVideo") ||
                                html.contains("EmbedVideo") ||
                                html.contains("CaptionUsername") ||
                                html.contains("edge_shortcode_media") ||
                                html.contains("\"shortcode\":\"$code\"") ||
                                html.contains("\"shortcode\": \"$code\"")
                            if (hasLiveMedia) {
                                return PostExistenceStatus.EXISTS
                            }
                            val hasRemovedMarker = html.contains("BrokenMedia") ||
                                html.contains("This post is unavailable", ignoreCase = true) ||
                                html.contains("post may have been removed", ignoreCase = true) ||
                                html.contains("link you followed may be broken", ignoreCase = true) ||
                                html.contains("Sorry, this page isn't available", ignoreCase = true)
                            if (hasRemovedMarker && !html.contains("loginForm")) {
                                if (isPostPath) pEmbedDeleted = true else reelEmbedDeleted = true
                            }
                        } else if (resp.code == 404) {
                            if (isPostPath) pEmbedDeleted = true else reelEmbedDeleted = true
                        }
                    }
                } catch (e: Exception) {
                    Log.d(TAG, "verifyPostExistence($code) Tier3($embedUrl) error: ${e.message}")
                }
                // Only check /reel/ fallback if /p/ suggested deleted (otherwise /p/ was inconclusive)
                if (isPostPath && !pEmbedDeleted) break
            }
            if (pEmbedDeleted && reelEmbedDeleted) {
                embedSaysDeleted = true
            }
        }

        // Tier 4: Public oEmbed API (independent confirmation for public posts)
        if (!isPrivate) {
            try {
                val encodedPostUrl = URLEncoder.encode("https://www.instagram.com/p/$code/", "UTF-8")
                val oembedUrls = listOf(
                    "https://www.instagram.com/api/v1/oembed/?url=$encodedPostUrl",
                    "https://api.instagram.com/oembed/?url=$encodedPostUrl"
                )
                for (oUrl in oembedUrls) {
                    val reqBuilder = Request.Builder()
                        .url(oUrl)
                        .header("User-Agent", DESKTOP_CHROME_UA)
                        .header("Accept", "application/json")
                    val effCookie = cookieString?.takeIf { it.isNotBlank() } ?: getOrFetchGuestCookies()
                    if (!effCookie.isNullOrBlank() && oUrl.contains("www.instagram.com")) {
                        reqBuilder.header("Cookie", effCookie)
                    }
                    clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                        val finalPath = resp.request.url.encodedPath
                        if (finalPath.contains("/accounts/login") || finalPath.contains("/challenge")) {
                            return@use
                        }
                        if (resp.code == 429 || resp.code == 401 || resp.code == 403 || resp.code >= 500) {
                            return@use
                        }
                        val body = resp.body?.string().orEmpty()
                        val bodyLower = body.lowercase(Locale.ROOT)
                        if (resp.code == 200 && body.trimStart().startsWith("{")) {
                            val json = try { gson.fromJson(body, JsonObject::class.java) } catch (_: Exception) { null }
                            val hasFields = !json?.get("media_id")?.takeIf { !it.isJsonNull }?.asString.isNullOrBlank() ||
                                !json?.get("author_name")?.takeIf { !it.isJsonNull }?.asString.isNullOrBlank() ||
                                !json?.get("thumbnail_url")?.takeIf { !it.isJsonNull }?.asString.isNullOrBlank()
                            if (hasFields) {
                                return PostExistenceStatus.EXISTS
                            }
                        } else if (resp.code == 404 &&
                            !bodyLower.contains("login_required") &&
                            !bodyLower.contains("please wait") &&
                            !bodyLower.contains("loginform")
                        ) {
                            oembed404 = true
                        }
                    }
                    if (oembed404) break
                }
            } catch (e: Exception) {
                Log.d(TAG, "verifyPostExistence($code) Tier4 error: ${e.message}")
            }
        }

        // Tier 5: Public desktop post page corroboration (only if we already have 1 deleted signal and need a 2nd)
        val interimSignals = listOf(apiMediaNotFound, webPost404, embedSaysDeleted, oembed404).count { it }
        if (!isPrivate && interimSignals == 1) {
            try {
                val pageUrl = "https://www.instagram.com/p/$code/"
                val req = Request.Builder()
                    .url(pageUrl)
                    .header("User-Agent", DESKTOP_CHROME_UA)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .build()
                clientWithRedirects.newCall(req).execute().use { resp ->
                    val finalPath = resp.request.url.encodedPath
                    if (!finalPath.contains("/accounts/login") && !finalPath.contains("/challenge") &&
                        resp.code != 429 && resp.code != 401 && resp.code != 403 && resp.code < 500
                    ) {
                        val html = resp.body?.string().orEmpty()
                        if (resp.code == 200) {
                            if (html.contains("\"shortcode\":\"$code\"") ||
                                html.contains("\"code\":\"$code\"") ||
                                (html.contains("og:image") && (html.contains("cdninstagram.com") || html.contains("fbcdn.net")))
                            ) {
                                return PostExistenceStatus.EXISTS
                            }
                            if ((html.contains("Sorry, this page isn't available", ignoreCase = true) ||
                                    html.contains("link you followed may be broken", ignoreCase = true)) &&
                                !html.contains("loginForm")
                            ) {
                                publicPage404 = true
                            }
                        } else if (resp.code == 404 && !html.contains("loginForm")) {
                            publicPage404 = true
                        }
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "verifyPostExistence($code) Tier5 error: ${e.message}")
            }
        }

        val totalDeletedSignals = listOf(apiMediaNotFound, webPost404, embedSaysDeleted, oembed404, publicPage404).count { it }
        AppLogger.d(
            TAG,
            "verifyPostExistence($code, private=$isPrivate): signals=$totalDeletedSignals " +
                "(apiNotFound=$apiMediaNotFound, web404=$webPost404, embed=$embedSaysDeleted, oembed=$oembed404, page404=$publicPage404)"
        )

        return when {
            totalDeletedSignals >= 2 -> PostExistenceStatus.CONFIRMED_DELETED
            isPrivate && hasSession && apiMediaNotFound -> PostExistenceStatus.CONFIRMED_DELETED
            else -> PostExistenceStatus.UNKNOWN
        }
    }

    suspend fun fetchPostComments(
        shortcode: String,
        cookieString: String?,
        maxComments: Int = 500,
        reportedTotalCount: Int = 0,
        pageDelayMs: Long = 280L,
        profileGatewayPolicy: String? = null,
        onBatchDiscovered: suspend (List<InstagramCommentItem>, Int) -> Unit = { _, _ -> }
    ): CommentFetchResult {
        val cleanCode = shortcode.trim().substringBefore('/').substringBefore('?')
        if (cleanCode.isBlank()) {
            return CommentFetchResult(emptyList(), errorMessage = "Empty shortcode")
        }
        val mediaId = com.instalogger.app.engine.comments.CommentTreeEngine.shortcodeToMediaId(cleanCode)
        val hasSession = !cookieString.isNullOrBlank()
        val byId = LinkedHashMap<String, InstagramCommentItem>()
        var sawRateLimit = false
        var wasTruncated = false
        var sawExplicitEnd = false
        var source = "none"

        suspend fun mergeBatch(items: List<InstagramCommentItem>) {
            val fresh = mutableListOf<InstagramCommentItem>()
            for (item in items) {
                if (byId.size >= maxComments && !byId.containsKey(item.id)) {
                    wasTruncated = true
                    break
                }
                val prev = byId[item.id]
                if (prev == null) {
                    byId[item.id] = item
                    fresh.add(item)
                } else {
                    val needsUpdate = item.likeCount > prev.likeCount ||
                        item.replyCount > prev.replyCount ||
                        (prev.parentCommentId == null && item.parentCommentId != null) ||
                        (prev.mediaAttachmentUrl.isNullOrBlank() && !item.mediaAttachmentUrl.isNullOrBlank()) ||
                        (prev.mediaAttachmentKey.isNullOrBlank() && !item.mediaAttachmentKey.isNullOrBlank())
                    if (needsUpdate) {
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
                        byId[item.id] = merged
                        fresh.add(merged)
                    }
                }
            }
            if (fresh.isNotEmpty()) {
                onBatchDiscovered(fresh, byId.size)
            }
        }

        val diagnostics = mutableListOf<String>()
        var guestCookies: String? = null
        var guestLsd: String? = null
        var guestDocIds: List<String> = emptyList()
        if (!hasSession) {
            val (gCookies, gLsd, gDocs) = getOrFetchGuestSessionForPost(cleanCode)
            guestCookies = gCookies
            guestLsd = gLsd
            guestDocIds = gDocs
            diagnostics.add("guest(cookies=${!guestCookies.isNullOrBlank()},lsd=${!guestLsd.isNullOrBlank()},docs=${guestDocIds.size})")
        }
        val effectiveApiCookie = if (hasSession) cookieString!! else guestCookies

        val gw = relayGatewayClient
        AppLogger.i(TAG, "fetchPostComments($cleanCode, mediaId=$mediaId) start (hasSession=$hasSession, hasGuest=${!guestCookies.isNullOrBlank()}, hasLsd=${!guestLsd.isNullOrBlank()}, max=$maxComments)")

        // Tier 0: Cloud API Gateway comments (ONLY when effective mode is PRIORITY & COMMENTS feature enabled)
        if (gw != null && gw.manager.shouldTryFirst(GatewayFeature.COMMENTS, hasSession, profileGatewayPolicy)) {
            val gwRes = gw.fetchComments(cleanCode)
            if (gwRes.status.hasUsableData || gwRes.status == GatewayCallStatus.EMPTY) {
                source = "cloud_gateway"
                if (gwRes.data.isNotEmpty()) {
                    mergeBatch(gwRes.data)
                }
                if (!gwRes.hasNextPage) sawExplicitEnd = true
                diagnostics.add("T0_gateway:${gwRes.status.name}(${gwRes.data.size})")
                val finalList = byId.values.toList()
                val partial = gwRes.hasNextPage || wasTruncated || (reportedTotalCount > 0 && finalList.size < reportedTotalCount)
                AppLogger.i(TAG, "fetchPostComments($cleanCode) CloudGateway OK (${finalList.size} comments, partial=$partial)")
                return CommentFetchResult(
                    comments = finalList,
                    mediaId = mediaId,
                    collectionStatus = if (partial) "partial" else "complete",
                    source = source,
                    rateLimited = false,
                    errorMessage = null
                )
            } else {
                diagnostics.add("T0_gateway:${gwRes.status.name}")
                if (gwRes.status == GatewayCallStatus.RATE_LIMITED) sawRateLimit = true
            }
        }

        // Tier 1: v1 REST Comments + Child Replies pagination (runs authenticated AND with guest cookies when sessionless)
        if (!effectiveApiCookie.isNullOrBlank() && !mediaId.isNullOrBlank()) {
            var nextMinId: String? = null
            var page = 0
            val maxPages = if (hasSession) ((maxComments + 19) / 20).coerceIn(1, 35) else ((maxComments + 19) / 20).coerceIn(1, 8)
            val parentsNeedingReplies = mutableListOf<InstagramCommentItem>()

            while (page < maxPages && byId.size < maxComments) {
                page++
                val cursorParam = if (!nextMinId.isNullOrBlank()) {
                    "&min_id=${URLEncoder.encode(nextMinId, "UTF-8")}"
                } else ""
                val url = "https://www.instagram.com/api/v1/media/$mediaId/comments/?can_support_threading=true&permalink_enabled=false$cursorParam"
                try {
                    val req = applyAuthenticatedApiHeaders(
                        builder = Request.Builder().url(url),
                        cookieString = effectiveApiCookie,
                        referer = "https://www.instagram.com/p/$cleanCode/"
                    )
                    var shouldStop = false
                    var retryAfterMs = 0L
                    clientWithRedirects.newCall(req.build()).execute().use { resp ->
                        if (resp.code == 429) {
                            sawRateLimit = true
                            val retrySec = resp.header("Retry-After")?.toLongOrNull() ?: 3L
                            retryAfterMs = (retrySec * 1000L).coerceIn(1500L, 6000L)
                            AppLogger.w(TAG, "fetchPostComments($cleanCode) Tier1 page#$page HTTP 429 (Retry-After=${retrySec}s)")
                            shouldStop = true
                            return@use
                        }
                        if (!resp.isSuccessful) {
                            AppLogger.d(TAG, "fetchPostComments($cleanCode) Tier1 page#$page HTTP ${resp.code}")
                            shouldStop = true
                            return@use
                        }
                        val body = resp.body?.string()?.trimStart().orEmpty()
                        if (!body.startsWith("{")) {
                            shouldStop = true
                            return@use
                        }
                        val root = gson.fromJson(body, JsonObject::class.java)
                        val arr = root?.getAsJsonArray("comments")
                        if (arr == null || arr.size() == 0) {
                            if (root?.get("status")?.takeIf { !it.isJsonNull }?.asString == "ok") {
                                sawExplicitEnd = true
                            }
                            shouldStop = true
                            return@use
                        }
                        val pageBatch = mutableListOf<InstagramCommentItem>()
                        for (el in arr) {
                            val obj = el.asJsonObject ?: continue
                            val parsed = parseCommentNode(obj, fallbackParentId = null) ?: continue
                            pageBatch.add(parsed)
                            val previewChildren = parseInlineChildComments(obj, parsed.id)
                            pageBatch.addAll(previewChildren)
                            if (parsed.replyCount > previewChildren.size) {
                                parentsNeedingReplies.add(parsed)
                            }
                        }
                        if (pageBatch.isNotEmpty()) {
                            source = if (hasSession) "rest_v1" else "guest_rest_v1"
                            runBlocking { mergeBatch(pageBatch) }
                        }
                        val hasMore = root.get("has_more_comments")?.takeIf { !it.isJsonNull }?.asBoolean
                            ?: root.get("has_more_headload_comments")?.takeIf { !it.isJsonNull }?.asBoolean
                            ?: false
                        val cursor = root.get("next_min_id")?.takeIf { !it.isJsonNull }?.asString
                            ?: root.get("next_max_id")?.takeIf { !it.isJsonNull }?.asString
                        if (!hasMore || cursor.isNullOrBlank()) {
                            sawExplicitEnd = true
                            shouldStop = true
                        } else {
                            nextMinId = cursor
                        }
                    }
                    if (retryAfterMs > 0L) {
                        kotlinx.coroutines.delay(retryAfterMs)
                    }
                    if (shouldStop) break
                    if (pageDelayMs > 0L) kotlinx.coroutines.delay(pageDelayMs)
                } catch (e: Exception) {
                    AppLogger.w(TAG, "fetchPostComments($cleanCode) Tier1 page#$page error: ${e.message}")
                    break
                }
            }

            // Fetch full threaded replies for parent comments that have unexpanded child comments
            for (parent in parentsNeedingReplies) {
                if (byId.size >= maxComments || sawRateLimit) {
                    wasTruncated = true
                    break
                }
                var childCursor: String? = null
                var childPage = 0
                while (childPage < 10 && byId.size < maxComments) {
                    childPage++
                    val cursorQ = if (!childCursor.isNullOrBlank()) {
                        "?max_id=${URLEncoder.encode(childCursor, "UTF-8")}"
                    } else ""
                    val childUrl = "https://www.instagram.com/api/v1/media/$mediaId/comments/${parent.id}/child_comments/$cursorQ"
                    try {
                        val req = applyAuthenticatedApiHeaders(
                            builder = Request.Builder().url(childUrl),
                            cookieString = effectiveApiCookie,
                            referer = "https://www.instagram.com/p/$cleanCode/"
                        )
                        var stopChildren = false
                        clientWithRedirects.newCall(req.build()).execute().use { resp ->
                            if (resp.code == 429) {
                                sawRateLimit = true
                                stopChildren = true
                                return@use
                            }
                            if (!resp.isSuccessful) {
                                stopChildren = true
                                return@use
                            }
                            val body = resp.body?.string()?.trimStart().orEmpty()
                            if (!body.startsWith("{")) {
                                stopChildren = true
                                return@use
                            }
                            val root = gson.fromJson(body, JsonObject::class.java)
                            val arr = root?.getAsJsonArray("child_comments")
                            if (arr == null || arr.size() == 0) {
                                stopChildren = true
                                return@use
                            }
                            val replies = mutableListOf<InstagramCommentItem>()
                            for (el in arr) {
                                el.asJsonObject?.let { parseCommentNode(it, fallbackParentId = parent.id)?.let(replies::add) }
                            }
                            if (replies.isNotEmpty()) {
                                runBlocking { mergeBatch(replies) }
                            }
                            val hasMoreChild = root.get("has_more_tail_child_comments")?.takeIf { !it.isJsonNull }?.asBoolean
                                ?: root.get("has_more_head_child_comments")?.takeIf { !it.isJsonNull }?.asBoolean
                                ?: false
                            val nextChild = root.get("next_max_child_cursor")?.takeIf { !it.isJsonNull }?.asString
                                ?: root.get("next_min_child_cursor")?.takeIf { !it.isJsonNull }?.asString
                            if (!hasMoreChild || nextChild.isNullOrBlank()) {
                                stopChildren = true
                            } else {
                                childCursor = nextChild
                            }
                        }
                        if (stopChildren) break
                        if (pageDelayMs > 0L) kotlinx.coroutines.delay(pageDelayMs)
                    } catch (e: Exception) {
                        AppLogger.w(TAG, "child_comments(${parent.id}) error: ${e.message}")
                        break
                    }
                }
            }
        }

        suspend fun runPolarisGraphqlPost(activeLsd: String, extraDocIds: List<String>, label: String) {
            val shortcodeVars = """{"shortcode":"$cleanCode","fetch_tagged_user_count":null,"hoisted_comment_id":null,"hoisted_reply_id":null}"""
            val docQueries = buildList {
                for (dynDoc in extraDocIds.distinct()) {
                    add(Triple(dynDoc, "PolarisPostActionLoadPostQueryQuery", shortcodeVars))
                    if (!mediaId.isNullOrBlank()) {
                        add(Triple(dynDoc, "PolarisPostCommentsQuery", """{"media_id":"$mediaId","first":${minOf(50, maxComments)},"sort_order":"popular"}"""))
                    }
                }
                add(Triple("8845758582119845", "PolarisPostActionLoadPostQueryQuery", shortcodeVars))
                add(Triple("9496392173716084", "PolarisPostRootQuery", shortcodeVars))
                add(Triple("24852649951017035", "PolarisPostActionLoadPostQueryQuery", shortcodeVars))
                if (!mediaId.isNullOrBlank()) {
                    add(Triple("7666785636679494", "PolarisPostCommentsQuery", """{"media_id":"$mediaId","first":${minOf(50, maxComments)},"sort_order":"popular"}"""))
                    add(Triple("7845112025596672", "PolarisPostCommentsQuery", """{"media_id":"$mediaId","first":${minOf(50, maxComments)}}"""))
                }
            }.distinctBy { "${it.first}:${it.third}" }

            for ((docId, friendlyName, varsJson) in docQueries) {
                if (byId.isNotEmpty()) break
                try {
                    val formBody = FormBody.Builder()
                        .add("av", "0")
                        .add("__d", "www")
                        .add("__user", "0")
                        .add("__a", "1")
                        .add("lsd", activeLsd)
                        .add("fb_api_caller_class", "RelayModern")
                        .add("fb_api_req_friendly_name", friendlyName)
                        .add("doc_id", docId)
                        .add("variables", varsJson)
                        .add("server_timestamps", "true")
                        .build()
                    val reqBuilder = Request.Builder()
                        .url("https://www.instagram.com/graphql/query")
                        .post(formBody)
                        .header("X-FB-LSD", activeLsd)
                        .header("X-FB-Friendly-Name", friendlyName)
                        .header("X-BLOKS-VERSION-ID", "5f56efad68e1edec7801f630b5c122704ec5378adbee6609a448f105f34a9c73")
                        .header("Sec-Ch-Ua", "\"Google Chrome\";v=\"131\", \"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\"")
                        .header("Sec-Ch-Ua-Mobile", "?0")
                        .header("Sec-Ch-Ua-Platform", "\"Windows\"")
                    if (!effectiveApiCookie.isNullOrBlank()) {
                        applyAuthenticatedApiHeaders(reqBuilder, effectiveApiCookie, "https://www.instagram.com/p/$cleanCode/")
                    } else {
                        reqBuilder
                            .header("User-Agent", DESKTOP_CHROME_UA)
                            .header("X-IG-App-ID", APP_ID)
                            .header("X-ASBD-ID", ASBD_ID)
                            .header("Origin", "https://www.instagram.com")
                            .header("Referer", "https://www.instagram.com/p/$cleanCode/")
                            .header("Accept", "*/*")
                            .header("Sec-Fetch-Dest", "empty")
                            .header("Sec-Fetch-Mode", "cors")
                            .header("Sec-Fetch-Site", "same-origin")
                    }
                    clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                        if (resp.code == 429) {
                            sawRateLimit = true
                            diagnostics.add("$label($docId):429")
                            AppLogger.w(TAG, "fetchPostComments($cleanCode) $label($docId) HTTP 429")
                            return@use
                        }
                        val body = resp.body?.string()?.trimStart().orEmpty()
                        val cleanedBody = body.removePrefix("for (;;);").trimStart()
                        if (resp.isSuccessful && cleanedBody.startsWith("{")) {
                            val parsed = parseCommentsFromGenericJson(cleanedBody)
                            if (parsed.isNotEmpty()) {
                                source = "graphql_post"
                                runBlocking { mergeBatch(parsed) }
                                diagnostics.add("$label($docId):ok(${parsed.size})")
                                AppLogger.i(TAG, "fetchPostComments($cleanCode) $label($docId) OK: ${parsed.size} comments")
                            } else {
                                diagnostics.add("$label($docId):200_empty")
                            }
                        } else {
                            diagnostics.add("$label($docId):http_${resp.code}")
                        }
                    }
                } catch (e: Exception) {
                    diagnostics.add("$label($docId):err_${e.javaClass.simpleName}")
                    AppLogger.d(TAG, "fetchPostComments($cleanCode) $label($docId) error: ${e.message}")
                }
            }
        }

        // Tier 2A: Sessionless / Public Polaris GraphQL POST (/graphql/query with RelayModern + X-FB-LSD + doc_id)
        if (byId.isEmpty() && !guestLsd.isNullOrBlank()) {
            runPolarisGraphqlPost(guestLsd, guestDocIds, "T2A_gql_post")
        } else if (byId.isEmpty() && !hasSession) {
            diagnostics.add("T2A_gql_post:skipped_no_lsd")
        }

        // Tier 2B: Paginated Public GraphQL GET (query_hash + child replies query_hash)
        if (byId.isEmpty()) {
            val gqlHashes = listOf(
                "bc3296d1ce80a24b1b6e40b1e72903f5",
                "9f8827793ef34641b2fb195d4d41151c",
                "2b0673e0dc4580674a88d426fe00ea90"
            )
            var t2bLastCode = 0
            for (qHash in gqlHashes) {
                if (byId.isNotEmpty()) break
                var afterCursor: String? = null
                val gqlParentsNeedingReplies = mutableListOf<String>()
                var gqlPage = 0
                while (gqlPage < 8 && byId.size < maxComments) {
                    gqlPage++
                    val varsObj = JsonObject().apply {
                        addProperty("shortcode", cleanCode)
                        addProperty("first", minOf(50, maxComments))
                        if (!afterCursor.isNullOrBlank()) addProperty("after", afterCursor)
                    }
                    val gqlUrl = "https://www.instagram.com/graphql/query/?query_hash=$qHash&variables=${URLEncoder.encode(varsObj.toString(), "UTF-8")}"
                    try {
                        val reqBuilder = Request.Builder().url(gqlUrl)
                        if (!effectiveApiCookie.isNullOrBlank()) {
                            applyAuthenticatedApiHeaders(reqBuilder, effectiveApiCookie, "https://www.instagram.com/p/$cleanCode/")
                        } else {
                            reqBuilder
                                .header("User-Agent", DESKTOP_CHROME_UA)
                                .header("X-IG-App-ID", APP_ID)
                                .header("X-ASBD-ID", ASBD_ID)
                                .header("Referer", "https://www.instagram.com/p/$cleanCode/")
                                .header("Accept", "*/*")
                                .header("Sec-Fetch-Dest", "empty")
                                .header("Sec-Fetch-Mode", "cors")
                                .header("Sec-Fetch-Site", "same-origin")
                        }
                        if (!guestLsd.isNullOrBlank()) reqBuilder.header("X-FB-LSD", guestLsd)
                        var stopGql = false
                        clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                            t2bLastCode = resp.code
                            if (resp.code == 429) {
                                sawRateLimit = true
                                stopGql = true
                                return@use
                            }
                            if (!resp.isSuccessful) {
                                stopGql = true
                                return@use
                            }
                            val body = resp.body?.string()?.trimStart().orEmpty()
                            if (!body.startsWith("{")) {
                                stopGql = true
                                return@use
                            }
                            val root = gson.fromJson(body, JsonObject::class.java)
                            val sm = root?.getAsJsonObject("data")?.getAsJsonObject("shortcode_media")
                            val conn = sm?.getAsJsonObject("edge_media_to_parent_comment")
                                ?: sm?.getAsJsonObject("edge_media_to_comment")
                            val edges = conn?.getAsJsonArray("edges")
                            if (edges == null || edges.size() == 0) {
                                val fallbackParsed = parseCommentsFromGenericJson(body)
                                if (fallbackParsed.isNotEmpty()) {
                                    source = "graphql_get"
                                    runBlocking { mergeBatch(fallbackParsed) }
                                }
                                stopGql = true
                                return@use
                            }
                            val pageBatch = mutableListOf<InstagramCommentItem>()
                            for (edgeEl in edges) {
                                val node = edgeEl.asJsonObject?.getAsJsonObject("node") ?: continue
                                val parsed = parseCommentNode(node, fallbackParentId = null) ?: continue
                                pageBatch.add(parsed)
                                val inlineChildren = parseInlineChildComments(node, parsed.id)
                                pageBatch.addAll(inlineChildren)
                                if (parsed.replyCount > inlineChildren.size) {
                                    gqlParentsNeedingReplies.add(parsed.id)
                                }
                            }
                            if (pageBatch.isNotEmpty()) {
                                source = "graphql_get"
                                runBlocking { mergeBatch(pageBatch) }
                            }
                            val pageInfo = conn.getAsJsonObject("page_info")
                            val hasNext = pageInfo?.get("has_next_page")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                            val endCursor = pageInfo?.get("end_cursor")?.takeIf { !it.isJsonNull }?.asString
                            if (!hasNext || endCursor.isNullOrBlank()) {
                                sawExplicitEnd = true
                                stopGql = true
                            } else {
                                afterCursor = endCursor
                            }
                        }
                        if (stopGql) break
                        if (pageDelayMs > 0L) kotlinx.coroutines.delay(pageDelayMs)
                    } catch (e: Exception) {
                        AppLogger.d(TAG, "fetchPostComments($cleanCode) Tier2B-GraphQL GET($qHash) error: ${e.message}")
                        break
                    }
                }

                // Fetch missing threaded child replies via GraphQL child query_hash
                for (parentCid in gqlParentsNeedingReplies.take(15)) {
                    if (byId.size >= maxComments || sawRateLimit) break
                    try {
                        val cVars = """{"comment_id":"$parentCid","first":24}"""
                        val cUrl = "https://www.instagram.com/graphql/query/?query_hash=51fdd02b67508306ad4484ff574a0b62&variables=${URLEncoder.encode(cVars, "UTF-8")}"
                        val reqBuilder = Request.Builder().url(cUrl)
                        if (!effectiveApiCookie.isNullOrBlank()) {
                            applyAuthenticatedApiHeaders(reqBuilder, effectiveApiCookie, "https://www.instagram.com/p/$cleanCode/")
                        } else {
                            reqBuilder.header("User-Agent", DESKTOP_CHROME_UA).header("X-IG-App-ID", APP_ID)
                        }
                        clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                            if (resp.isSuccessful) {
                                val body = resp.body?.string()?.trimStart().orEmpty()
                                if (body.startsWith("{")) {
                                    val cEdges = gson.fromJson(body, JsonObject::class.java)
                                        ?.getAsJsonObject("data")
                                        ?.getAsJsonObject("comment")
                                        ?.getAsJsonObject("edge_threaded_comments")
                                        ?.getAsJsonArray("edges")
                                    val replies = mutableListOf<InstagramCommentItem>()
                                    cEdges?.forEach { ce ->
                                        ce.asJsonObject?.getAsJsonObject("node")?.let {
                                            parseCommentNode(it, fallbackParentId = parentCid)?.let(replies::add)
                                        }
                                    }
                                    if (replies.isNotEmpty()) runBlocking { mergeBatch(replies) }
                                }
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            }
            diagnostics.add("T2B_gql_get:${if (byId.isNotEmpty()) "ok(${byId.size})" else "http_$t2bLastCode"}")
        }

        // Tier 3A: Public JSON /p/<code>/?__a=1&__d=dis
        if (byId.isEmpty()) {
            try {
                val reqBuilder = Request.Builder().url("https://www.instagram.com/p/$cleanCode/?__a=1&__d=dis")
                if (!effectiveApiCookie.isNullOrBlank()) {
                    applyAuthenticatedApiHeaders(reqBuilder, effectiveApiCookie, "https://www.instagram.com/p/$cleanCode/")
                } else {
                    reqBuilder
                        .header("User-Agent", DESKTOP_CHROME_UA)
                        .header("X-IG-App-ID", APP_ID)
                        .header("X-ASBD-ID", ASBD_ID)
                        .header("Accept", "*/*")
                        .header("Referer", "https://www.instagram.com/p/$cleanCode/")
                }
                clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                    val body = if (resp.isSuccessful) resp.body?.string()?.trimStart().orEmpty() else ""
                    if (resp.isSuccessful && body.startsWith("{")) {
                        val parsed = parseCommentsFromGenericJson(body)
                        if (parsed.isNotEmpty()) {
                            source = "public_json"
                            runBlocking { mergeBatch(parsed) }
                            diagnostics.add("T3A_json:ok(${parsed.size})")
                        } else {
                            diagnostics.add("T3A_json:200_empty")
                        }
                    } else {
                        diagnostics.add("T3A_json:http_${resp.code}")
                    }
                }
            } catch (e: Exception) {
                diagnostics.add("T3A_json:err_${e.javaClass.simpleName}")
                AppLogger.d(TAG, "fetchPostComments($cleanCode) Tier3A ?__a=1 error: ${e.message}")
            }
        }

        // Tier 3B: Public Embed Captioned (/p/<code>/embed/captioned/)
        if (byId.isEmpty()) {
            try {
                val req = applyGuestBrowserHeaders(
                    Request.Builder().url("https://www.instagram.com/p/$cleanCode/embed/captioned/"),
                    referer = "https://www.instagram.com/"
                )
                    .apply { if (!effectiveApiCookie.isNullOrBlank()) header("Cookie", effectiveApiCookie) }
                    .build()
                var embedCode = 0
                val html = clientWithRedirects.newCall(req).execute().use { resp ->
                    embedCode = resp.code
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
                if (html.isNotBlank()) {
                    val embedComments = parseCommentsFromEmbedHtml(html)
                    if (embedComments.isNotEmpty()) {
                        source = "embed_captioned"
                        mergeBatch(embedComments)
                        diagnostics.add("T3B_embed:ok(${embedComments.size})")
                    } else {
                        diagnostics.add("T3B_embed:200_empty")
                    }
                } else {
                    diagnostics.add("T3B_embed:http_$embedCode")
                }
            } catch (e: Exception) {
                diagnostics.add("T3B_embed:err_${e.javaClass.simpleName}")
                AppLogger.d(TAG, "fetchPostComments($cleanCode) Tier3B embed error: ${e.message}")
            }
        }

        // Tier 3C: Desktop SSR HTML (/p/<code>/) with full Chrome Sec-Fetch headers + opportunistic Polaris retry
        if (byId.isEmpty() && !(hasSession && System.currentTimeMillis() < anonymousSsrRleUntilMs)) {
            try {
                val req = applyGuestBrowserHeaders(
                    Request.Builder().url("https://www.instagram.com/p/$cleanCode/"),
                    referer = "https://www.instagram.com/"
                )
                    .apply { if (!effectiveApiCookie.isNullOrBlank()) header("Cookie", effectiveApiCookie) }
                    .build()
                var ssrCode = 0
                var finalUrl = ""
                val html = clientWithRedirects.newCall(req).execute().use { resp ->
                    ssrCode = resp.code
                    finalUrl = resp.request.url.toString()
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
                if (finalUrl.contains("/accounts/login")) {
                    diagnostics.add("T3C_ssr:login_redirect")
                    AppLogger.w(TAG, "fetchPostComments($cleanCode) Tier3C-SSR redirected to login wall")
                } else if (html.isNotBlank()) {
                    val freshLsd = extractLsdFromHtml(html)
                    val freshDocIds = extractPolarisDocIdsFromHtml(html)
                    if (!freshLsd.isNullOrBlank()) cachedGuestLsd = freshLsd
                    if (freshDocIds.isNotEmpty()) cachedGuestDocIds = (cachedGuestDocIds + freshDocIds).distinct()

                    val ssrComments = parseCommentsFromSsrHtml(html)
                    if (ssrComments.isNotEmpty()) {
                        source = "desktop_ssr"
                        mergeBatch(ssrComments)
                        diagnostics.add("T3C_ssr:ok(${ssrComments.size})")
                    } else {
                        diagnostics.add("T3C_ssr:200_empty(len=${html.length})")
                        if (!freshLsd.isNullOrBlank() && (freshLsd != guestLsd || freshDocIds.isNotEmpty())) {
                            runPolarisGraphqlPost(freshLsd, freshDocIds, "T3C_retry_gql")
                        }
                    }
                } else {
                    diagnostics.add("T3C_ssr:http_$ssrCode")
                }
            } catch (e: Exception) {
                diagnostics.add("T3C_ssr:err_${e.javaClass.simpleName}")
                AppLogger.w(TAG, "fetchPostComments($cleanCode) Tier3C-SSR error: ${e.message}")
            }
        }

        // Tier 4: Headless Chromium WebView Comment & Reply Interceptor (Desktop 1366px UA when sessionless)
        val needWebViewFallback = byId.isEmpty() ||
            (reportedTotalCount > 0 && byId.size < minOf(reportedTotalCount, maxComments) && source != "rest_v1" && source != "graphql_get")
        if (needWebViewFallback && headlessScraper != null) {
            try {
                AppLogger.i(TAG, "fetchPostComments($cleanCode) launching Tier4-WebView fallback (hasSession=$hasSession, current=${byId.size})")
                val wvComments = headlessScraper.scrapePostComments(
                    shortcode = cleanCode,
                    cookieString = cookieString,
                    maxComments = maxComments
                ) { batch ->
                    runBlocking { mergeBatch(batch) }
                }
                if (wvComments.isNotEmpty()) {
                    source = if (source == "none") "webview_graphql" else "$source+webview"
                    mergeBatch(wvComments)
                    diagnostics.add("T4_webview:ok(${wvComments.size})")
                } else {
                    diagnostics.add("T4_webview:empty")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                diagnostics.add("T4_webview:err_${e.javaClass.simpleName}")
                AppLogger.w(TAG, "fetchPostComments($cleanCode) Tier4-WebView error: ${e.message}")
            }
        } else if (needWebViewFallback) {
            diagnostics.add("T4_webview:unavailable")
        }

        // Tier 5: Cloud API Gateway fallback when direct tiers yielded 0 comments
        if (byId.isEmpty() && gw != null &&
            !gw.manager.shouldTryFirst(GatewayFeature.COMMENTS, hasSession, profileGatewayPolicy) &&
            gw.manager.shouldTryAsFallback(GatewayFeature.COMMENTS, profileGatewayPolicy)
        ) {
            val gwRes = gw.fetchComments(cleanCode)
            if (gwRes.status.hasUsableData || gwRes.status == GatewayCallStatus.EMPTY) {
                source = "cloud_gateway"
                if (gwRes.data.isNotEmpty()) mergeBatch(gwRes.data)
                if (!gwRes.hasNextPage) sawExplicitEnd = true
                diagnostics.add("T5_gateway:${gwRes.status.name}(${gwRes.data.size})")
            } else {
                diagnostics.add("T5_gateway:${gwRes.status.name}")
            }
        }

        val finalList = byId.values.toList()
        val isPartial = sawRateLimit ||
            wasTruncated ||
            (reportedTotalCount > 0 && finalList.size < reportedTotalCount) ||
            (!hasSession && !sawExplicitEnd && finalList.isEmpty())
        val status = if (isPartial) "partial" else "complete"
        val diagSummary = diagnostics.joinToString(" | ")

        val diagnosticError = when {
            finalList.isNotEmpty() -> null
            sawRateLimit -> "Instagram rate limit (HTTP 429) prevented loading comments. [$diagSummary]"
            !hasSession && !sawExplicitEnd -> "Instagram blocked anonymous/guest comment access for this post (all tiers returned 0 comments). Try signing in or retrying later. [$diagSummary]"
            hasSession && !sawExplicitEnd && reportedTotalCount > 0 -> "No comments could be fetched despite post reporting $reportedTotalCount comments. [$diagSummary]"
            else -> null
        }

        if (diagnosticError != null) {
            AppLogger.w(TAG, "fetchPostComments($cleanCode) EMPTY/WARN: $diagnosticError")
        } else {
            AppLogger.i(TAG, "fetchPostComments($cleanCode) DONE: ${finalList.size} comments (status=$status, source=$source, diag=$diagSummary)")
        }
        return CommentFetchResult(
            comments = finalList,
            mediaId = mediaId,
            collectionStatus = status,
            source = source,
            rateLimited = sawRateLimit,
            errorMessage = diagnosticError
        )
    }

    internal fun parseCommentsFromGenericJson(jsonBody: String): List<InstagramCommentItem> {
        val out = LinkedHashMap<String, InstagramCommentItem>()
        fun collect(node: JsonObject, fallbackParentId: String?) {
            val parsed = parseCommentNode(node, fallbackParentId) ?: return
            out.putIfAbsent(parsed.id, parsed)
            parseInlineChildComments(node, parsed.id).forEach { child ->
                out.putIfAbsent(child.id, child)
            }
        }
        fun walk(elem: JsonElement?) {
            if (elem == null || elem.isJsonNull) return
            when {
                elem.isJsonObject -> {
                    val obj = elem.asJsonObject
                    val connKeys = listOf(
                        "xdt_api__v1__media__media_id__comments__connection",
                        "xdt_api__v1__media__media_id__comments__parent_comment_id__child_comments__connection",
                        "edge_media_to_parent_comment",
                        "edge_media_to_comment",
                        "edge_media_preview_comment"
                    )
                    for (k in connKeys) {
                        obj.getAsJsonObject(k)?.getAsJsonArray("edges")?.forEach { edgeEl ->
                            edgeEl.asJsonObject?.getAsJsonObject("node")?.let { collect(it, null) }
                        }
                    }
                    listOf("comments", "preview_comments").forEach { k ->
                        obj.getAsJsonArray(k)?.forEach { cEl ->
                            cEl.asJsonObject?.let { collect(it, null) }
                        }
                    }
                    for ((_, v) in obj.entrySet()) walk(v)
                }
                elem.isJsonArray -> {
                    for (child in elem.asJsonArray) walk(child)
                }
            }
        }
        try {
            walk(gson.fromJson(jsonBody, JsonElement::class.java))
        } catch (_: Exception) {
        }
        return out.values.toList()
    }

    internal fun parseCommentsFromEmbedHtml(html: String): List<InstagramCommentItem> {
        val out = LinkedHashMap<String, InstagramCommentItem>()
        val addMatcher = Pattern.compile("window\\.__additionalDataLoaded\\([^,]+,\\s*(\\{.*?\\})\\s*\\);", Pattern.DOTALL).matcher(html)
        while (addMatcher.find()) {
            val raw = addMatcher.group(1) ?: continue
            parseCommentsFromGenericJson(raw).forEach { out.putIfAbsent(it.id, it) }
        }
        if (out.isEmpty()) {
            val gqlMatcher = Pattern.compile("\"gql_data\"\\s*:\\s*(\\{.*?\"shortcode_media\".*?\\})\\s*,\\s*\"[a-z_]+\"", Pattern.DOTALL).matcher(html)
            if (gqlMatcher.find()) {
                gqlMatcher.group(1)?.let { raw ->
                    parseCommentsFromGenericJson(raw).forEach { out.putIfAbsent(it.id, it) }
                }
            }
        }
        return out.values.toList()
    }

    internal fun parseCommentsFromSsrHtml(html: String): List<InstagramCommentItem> {
        val out = LinkedHashMap<String, InstagramCommentItem>()
        val scriptPattern = Pattern.compile("<script[^>]*type=\"application/json\"[^>]*>(.*?)</script>", Pattern.DOTALL)
        val matcher = scriptPattern.matcher(html)

        while (matcher.find()) {
            val raw = matcher.group(1) ?: continue
            if (!raw.contains("comments__connection") &&
                !raw.contains("edge_media_to_parent_comment") &&
                !raw.contains("comment_like_count")
            ) continue
            parseCommentsFromGenericJson(raw).forEach { out.putIfAbsent(it.id, it) }
        }
        return out.values.toList()
    }

    private data class ExtractedCommentMedia(
        val key: String?,
        val type: String?,
        val url: String?,
        val previewUrl: String?,
        val width: Int = 0,
        val height: Int = 0,
        val title: String? = null
    )

    private fun extractCommentMediaAttachment(obj: JsonObject): ExtractedCommentMedia? {
        var gifId = obj.get("gif_media_id")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim().orEmpty()
        val giphyObj = obj.get("giphy_media_info")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: obj.get("giphy_media")?.takeIf { it.isJsonObject }?.asJsonObject

        var mediaUrl: String? = null
        var previewUrl: String? = null
        var mediaType: String? = null
        var title: String? = null
        var width = 0
        var height = 0

        if (giphyObj != null) {
            mediaType = "gif"
            if (gifId.isBlank()) {
                gifId = giphyObj.get("id")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim().orEmpty()
            }
            title = giphyObj.get("title")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()?.ifBlank { null }
                ?: giphyObj.get("username")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()?.ifBlank { null }
            val images = giphyObj.get("images")?.takeIf { it.isJsonObject }?.asJsonObject
            if (images != null) {
                for (variantKey in listOf("fixed_height", "fixed_width", "downsized_medium", "downsized", "original", "preview_gif")) {
                    val v = images.get(variantKey)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val cand = v.get("url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
                        ?: v.get("webp")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
                    if (!cand.isNullOrBlank() && cand.startsWith("http")) {
                        mediaUrl = cand
                        width = v.get("width")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.toIntOrNull() ?: 0
                        height = v.get("height")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.toIntOrNull() ?: 0
                        break
                    }
                }
                for (stillKey in listOf("fixed_height_still", "fixed_width_still", "original_still", "480w_still")) {
                    val v = images.get(stillKey)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val cand = v.get("url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
                    if (!cand.isNullOrBlank() && cand.startsWith("http")) {
                        previewUrl = cand
                        break
                    }
                }
            }
            if (mediaUrl.isNullOrBlank()) {
                val direct = giphyObj.get("url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
                    ?: giphyObj.get("gif_url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
                if (!direct.isNullOrBlank() && direct.startsWith("http") &&
                    (direct.contains("giphy", ignoreCase = true) || direct.endsWith(".gif", true) || direct.endsWith(".webp", true))
                ) {
                    mediaUrl = direct
                }
            }
        }

        if (gifId.isNotBlank() && mediaUrl.isNullOrBlank()) {
            mediaType = "gif"
            mediaUrl = "https://media.giphy.com/media/$gifId/giphy.gif"
        }
        if (gifId.isNotBlank() && previewUrl.isNullOrBlank()) {
            previewUrl = "https://media.giphy.com/media/$gifId/200_s.gif"
        }

        if (mediaUrl.isNullOrBlank()) {
            for (fieldKey in listOf("comment_media", "media_info", "sticker", "attachment")) {
                val att = obj.get(fieldKey)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                var cand = att.get("url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
                    ?: att.get("image_url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
                    ?: att.get("display_url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
                if (cand.isNullOrBlank()) {
                    val firstCand = att.getAsJsonObject("image_versions2")?.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
                    cand = firstCand?.get("url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
                    width = firstCand?.get("width")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt ?: width
                    height = firstCand?.get("height")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt ?: height
                }
                if (!cand.isNullOrBlank() && cand.startsWith("http")) {
                    mediaUrl = cand
                    previewUrl = previewUrl ?: cand
                    mediaType = when {
                        cand.contains(".gif", ignoreCase = true) -> "gif"
                        fieldKey == "sticker" -> "sticker"
                        else -> "image"
                    }
                    title = title ?: att.get("title")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()?.ifBlank { null }
                    break
                }
            }
        }

        if (mediaUrl.isNullOrBlank()) return null
        val dedupKey = computeCommentMediaDedupKey(gifId.ifBlank { null }, mediaUrl)
        return ExtractedCommentMedia(
            key = dedupKey,
            type = mediaType ?: "gif",
            url = mediaUrl,
            previewUrl = previewUrl ?: mediaUrl,
            width = width.coerceAtLeast(0),
            height = height.coerceAtLeast(0),
            title = title?.take(160)
        )
    }

    private fun parseCommentNode(obj: JsonObject, fallbackParentId: String?): InstagramCommentItem? {
        val id = obj.get("pk")?.takeIf { !it.isJsonNull }?.asString
            ?: obj.get("id")?.takeIf { !it.isJsonNull }?.asString
            ?: return null
        val text = obj.get("text")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText().orEmpty()
        val userObj = obj.getAsJsonObject("user") ?: obj.getAsJsonObject("owner")
        val authorUsername = userObj?.get("username")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
        val mediaAttachment = extractCommentMediaAttachment(obj)
        if (text.isBlank() && authorUsername.isBlank() && mediaAttachment == null) return null

        val parentId = obj.get("parent_comment_id")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
            ?: fallbackParentId
        val authorId = userObj?.get("pk")?.takeIf { !it.isJsonNull }?.asString
            ?: userObj?.get("id")?.takeIf { !it.isJsonNull }?.asString
        val authorFullName = userObj?.get("full_name")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText().orEmpty()
        val authorAvatar = userObj?.get("profile_pic_url")?.takeIf { !it.isJsonNull }?.asString
        val isVerified = userObj?.get("is_verified")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
        val likes = obj.get("comment_like_count")?.takeIf { !it.isJsonNull }?.asInt
            ?: obj.getAsJsonObject("edge_liked_by")?.get("count")?.takeIf { !it.isJsonNull }?.asInt
            ?: 0
        val replyCount = obj.get("child_comment_count")?.takeIf { !it.isJsonNull }?.asInt
            ?: obj.getAsJsonObject("edge_threaded_comments")?.get("count")?.takeIf { !it.isJsonNull }?.asInt
            ?: 0
        val createdRaw = obj.get("created_at_utc")?.takeIf { !it.isJsonNull }?.asLong
            ?: obj.get("created_at")?.takeIf { !it.isJsonNull }?.asLong
            ?: 0L
        val createdAtMs = when {
            createdRaw > 10_000_000_000L -> createdRaw
            createdRaw > 0L -> createdRaw * 1000L
            else -> System.currentTimeMillis()
        }
        val hasGif = mediaAttachment != null ||
            (obj.has("giphy_media_info") && !obj.get("giphy_media_info").isJsonNull) ||
            (obj.has("gif_media_id") && !obj.get("gif_media_id").isJsonNull)
        val isPinned = obj.get("is_pinned")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asBoolean
            ?: obj.get("pinned")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asBoolean
            ?: false
        val explicitReplyToUser = obj.getAsJsonObject("replied_to_user")?.get("username")?.takeIf { !it.isJsonNull }?.asString?.trim()
            ?.removePrefix("@")?.takeIf { it.isNotBlank() }
        val leadingMentionReplyTo = if (!parentId.isNullOrBlank()) {
            Regex("^@([A-Za-z0-9._]{1,30})\\b").find(text.trim())?.groupValues?.getOrNull(1)
        } else null
        val replyToUsername = explicitReplyToUser ?: leadingMentionReplyTo

        val extraMeta = JsonObject()
        listOf(
            "status",
            "content_type",
            "type",
            "bit_flags",
            "did_report_as_spam",
            "share_enabled",
            "has_liked_comment",
            "is_ranked_comment",
            "private_reply_status",
            "replied_to_comment_id",
            "is_covered",
            "inline_composer_display_condition",
            "has_translation"
        ).forEach { key ->
            val v = obj.get(key)
            if (v != null && !v.isJsonNull) {
                extraMeta.add(key, v)
            }
        }
        val rawMetadataJson = if (extraMeta.size() > 0) extraMeta.toString() else null

        return InstagramCommentItem(
            id = id,
            parentCommentId = parentId,
            authorUsername = authorUsername.ifBlank { "instagram_user" },
            authorId = authorId,
            authorFullName = authorFullName,
            authorAvatarUrl = authorAvatar,
            isAuthorVerified = isVerified,
            text = text,
            likeCount = likes,
            replyCount = replyCount,
            createdAt = createdAtMs,
            hasGifOrMedia = hasGif,
            isPinned = isPinned,
            replyToUsername = replyToUsername,
            rawMetadataJson = rawMetadataJson,
            mediaAttachmentKey = mediaAttachment?.key,
            mediaAttachmentType = mediaAttachment?.type,
            mediaAttachmentUrl = mediaAttachment?.url,
            mediaPreviewUrl = mediaAttachment?.previewUrl,
            mediaWidth = mediaAttachment?.width ?: 0,
            mediaHeight = mediaAttachment?.height ?: 0,
            mediaTitle = mediaAttachment?.title
        )
    }

    private fun parseInlineChildComments(obj: JsonObject, parentId: String): List<InstagramCommentItem> {
        val children = mutableListOf<InstagramCommentItem>()
        val previewArr = obj.getAsJsonArray("preview_child_comments") ?: obj.getAsJsonArray("child_comments")
        previewArr?.forEach { el ->
            el.asJsonObject?.let { parseCommentNode(it, fallbackParentId = parentId)?.let(children::add) }
        }
        obj.getAsJsonObject("edge_threaded_comments")?.getAsJsonArray("edges")?.forEach { edgeEl ->
            edgeEl.asJsonObject?.getAsJsonObject("node")?.let { parseCommentNode(it, fallbackParentId = parentId)?.let(children::add) }
        }
        return children
    }

    /**
     * Metadata-only Reposts tab fetcher for /<username>/reposts/.
     * NEVER downloads full videos or photos — only collects lightweight repost index metadata.
     */
    suspend fun fetchUserRepostsDetailed(
        userId: String?,
        username: String,
        cookieString: String?,
        limit: Int = 40,
        onItemDiscovered: ((InstagramRepostItem) -> Unit)? = null
    ): RepostScrapeResult {
        val cleanUser = username.trim().trimStart('@').lowercase()
        if (cleanUser.isBlank()) return RepostScrapeResult(emptyList(), authoritative = false)

        // 1. Fast SSR HTML probe on /<username>/reposts/ (metadata only, uses guest cookies when sessionless)
        try {
            val url = "https://www.instagram.com/$cleanUser/reposts/"
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_CHROME_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
            val effectiveCookie = cookieString?.takeIf { it.isNotBlank() } ?: getOrFetchGuestCookies()
            if (!effectiveCookie.isNullOrBlank()) {
                reqBuilder.header("Cookie", effectiveCookie)
            }

            clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val html = resp.body?.string().orEmpty()
                    if (html.isNotBlank() && !html.contains("accounts/login", ignoreCase = true)) {
                        val parsed = parseRepostsFromSsrHtml(html, limit)
                        if (parsed.isNotEmpty()) {
                            if (onItemDiscovered != null) {
                                for (item in parsed) {
                                    try { onItemDiscovered.invoke(item) } catch (_: Exception) {}
                                }
                            }
                            // SSR HTML only contains the initial subset of reposts (never guaranteed complete pagination).
                            // Never treat SSR alone as authoritative for marking older reposts vanished!
                            return RepostScrapeResult(items = parsed, authoritative = false, hasMorePages = true)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "SSR reposts probe skipped for @$cleanUser: ${e.message}")
        }

        // 2. Resilient Headless WebView /<username>/reposts/ GraphQL + DOM extraction (strictly respecting per-target session policy)
        return headlessScraper?.scrapeUserReposts(
            username = cleanUser,
            cookieString = cookieString,
            limit = limit,
            onItemDiscovered = onItemDiscovered
        ) ?: RepostScrapeResult(items = emptyList(), authoritative = false)
    }

    private fun parseRepostsFromSsrHtml(html: String, limit: Int): List<InstagramRepostItem> {
        val out = linkedMapOf<String, InstagramRepostItem>()
        val scriptRegex = Regex("""<script[^>]*type="application/json"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
        val now = System.currentTimeMillis()

        fun walkJson(el: com.google.gson.JsonElement?, depth: Int) {
            if (el == null || el.isJsonNull || depth > 12 || out.size >= limit) return
            if (el.isJsonArray) {
                el.asJsonArray.forEach { walkJson(it, depth + 1) }
                return
            }
            if (!el.isJsonObject) return
            val obj = el.asJsonObject
            for (key in obj.keySet()) {
                val child = obj.get(key)
                if (key.contains("repost", ignoreCase = true) && child != null && child.isJsonObject) {
                    val childObj = child.asJsonObject
                    val edges = childObj.getAsJsonArray("edges")
                    edges?.forEach { edgeEl ->
                        val node = edgeEl.asJsonObject?.getAsJsonObject("node") ?: return@forEach
                        val media = node.getAsJsonObject("media")
                            ?: node.getAsJsonObject("reposted_media")
                            ?: node
                        parseRepostMediaNode(media, node, now - out.size * 1000L)?.let { item ->
                            out.putIfAbsent(item.shortcode, item)
                        }
                    }
                    val itemsArr = childObj.getAsJsonArray("items")
                    itemsArr?.forEach { itemEl ->
                        val node = itemEl.asJsonObject ?: return@forEach
                        val media = node.getAsJsonObject("media")
                            ?: node.getAsJsonObject("reposted_media")
                            ?: node
                        parseRepostMediaNode(media, node, now - out.size * 1000L)?.let { item ->
                            out.putIfAbsent(item.shortcode, item)
                        }
                    }
                }
                walkJson(child, depth + 1)
            }
        }

        for (match in scriptRegex.findAll(html)) {
            val body = match.groupValues.getOrNull(1).orEmpty()
            if (!body.contains("repost", ignoreCase = true)) continue
            runCatching {
                val root = gson.fromJson(body, com.google.gson.JsonElement::class.java)
                walkJson(root, 0)
            }
            if (out.size >= limit) break
        }
        return out.values.toList()
    }

    private fun parseRepostMediaNode(
        media: JsonObject,
        wrapper: JsonObject,
        fallbackTs: Long
    ): InstagramRepostItem? {
        val sc = media.get("code")?.takeIf { !it.isJsonNull }?.asString?.trim()
            ?: media.get("shortcode")?.takeIf { !it.isJsonNull }?.asString?.trim()
            ?: return null
        if (sc.length < 5) return null

        val mediaId = media.get("pk")?.takeIf { !it.isJsonNull }?.asString
            ?: media.get("id")?.takeIf { !it.isJsonNull }?.asString
        val owner = media.getAsJsonObject("user") ?: media.getAsJsonObject("owner")
        val authorUsername = owner?.get("username")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
        val authorFullName = owner?.get("full_name")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText().orEmpty()
        val authorAvatar = owner?.get("profile_pic_url")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }

        val videoUrl = media.get("video_url")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
            ?: media.getAsJsonArray("video_versions")?.firstOrNull()?.asJsonObject?.get("url")?.asString?.trim()?.ifBlank { null }
        val isVideo = media.get("is_video")?.takeIf { !it.isJsonNull }?.asBoolean == true ||
            media.get("media_type")?.takeIf { !it.isJsonNull }?.asInt == 2 ||
            !videoUrl.isNullOrBlank()
        val isCarousel = media.get("media_type")?.takeIf { !it.isJsonNull }?.asInt == 8 ||
            (media.getAsJsonArray("carousel_media")?.size() ?: 0) > 0
        val mediaType = when {
            isVideo -> "video"
            isCarousel -> "carousel"
            else -> "image"
        }

        val thumb = media.get("display_url")?.takeIf { !it.isJsonNull }?.asString?.trim()
            ?: media.get("thumbnail_src")?.takeIf { !it.isJsonNull }?.asString?.trim()
            ?: media.getAsJsonObject("image_versions2")?.getAsJsonArray("candidates")
                ?.firstOrNull()?.asJsonObject?.get("url")?.asString?.trim()
            ?: "https://www.instagram.com/p/$sc/media/?size=l"

        val capEl = media.get("caption")
        val caption = when {
            capEl != null && capEl.isJsonObject -> capEl.asJsonObject.get("text")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText()
            capEl != null && capEl.isJsonPrimitive -> capEl.asString.cleanDisplayText()
            else -> media.getAsJsonObject("edge_media_to_caption")?.getAsJsonArray("edges")
                ?.firstOrNull()?.asJsonObject?.getAsJsonObject("node")?.get("text")?.asString?.cleanDisplayText()
        }?.ifBlank { null }

        val tsRaw = wrapper.get("reposted_at")?.takeIf { !it.isJsonNull }?.asLong
            ?: wrapper.get("created_at")?.takeIf { !it.isJsonNull }?.asLong
            ?: media.get("taken_at")?.takeIf { !it.isJsonNull }?.asLong
            ?: media.get("taken_at_timestamp")?.takeIf { !it.isJsonNull }?.asLong
            ?: 0L
        val repostedAtMs = when {
            tsRaw > 10_000_000_000L -> tsRaw
            tsRaw > 0L -> tsRaw * 1000L
            else -> fallbackTs
        }

        val likeCnt = media.get("like_count")?.takeIf { !it.isJsonNull }?.asInt
            ?: media.getAsJsonObject("edge_media_preview_like")?.get("count")?.takeIf { !it.isJsonNull }?.asInt
            ?: media.getAsJsonObject("edge_liked_by")?.get("count")?.takeIf { !it.isJsonNull }?.asInt
            ?: 0
        val commentCnt = media.get("comment_count")?.takeIf { !it.isJsonNull }?.asInt
            ?: media.getAsJsonObject("edge_media_to_comment")?.get("count")?.takeIf { !it.isJsonNull }?.asInt
            ?: media.getAsJsonObject("edge_media_to_parent_comment")?.get("count")?.takeIf { !it.isJsonNull }?.asInt
            ?: 0

        return InstagramRepostItem(
            shortcode = sc,
            mediaId = mediaId,
            originalAuthorUsername = authorUsername,
            originalAuthorFullName = authorFullName,
            originalAuthorAvatarUrl = authorAvatar,
            mediaType = mediaType,
            caption = caption,
            thumbnailUrl = thumb,
            videoUrl = videoUrl,
            likeCount = likeCnt.coerceAtLeast(0),
            commentCount = commentCnt.coerceAtLeast(0),
            repostedAt = repostedAtMs
        )
    }

    /**
     * Picks the highest-resolution 1:1 profile picture URL available in an Instagram user JSON object.
     * Prefers hd_profile_pic_url_info (often 1080x1080) and the largest hd_profile_pic_versions candidate
     * before falling back to profile_pic_url_hd (usually 320x320) or profile_pic_url (150x150).
     */
    private fun extractBestProfilePicUrl(user: JsonObject): String? {
        var bestUrl: String? = null
        var bestScore = -1L

        fun consider(url: String?, width: Int = 0, height: Int = 0, bonus: Long = 0L) {
            val clean = url?.trim()?.takeIf { it.startsWith("http") } ?: return
            val dimScore = if (width > 0 && height > 0) width.toLong() * height.toLong() else 0L
            // Heuristic bonus when CDN URL does not carry tiny 150x150 / s150x150 / s320x320 crop flags
            val urlQualityBonus = when {
                clean.contains("s150x150") || clean.contains("p150x150") -> 150L * 150L
                clean.contains("s320x320") || clean.contains("p320x320") -> 320L * 320L
                clean.contains("s640x640") || clean.contains("p640x640") -> 640L * 640L
                else -> 1080L * 1080L
            }
            val score = (if (dimScore > 0L) dimScore else urlQualityBonus) + bonus
            if (score > bestScore) {
                bestScore = score
                bestUrl = clean
            }
        }

        user.getAsJsonObject("hd_profile_pic_url_info")?.let { info ->
            val u = info.get("url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString
            val w = info.get("width")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt ?: 0
            val h = info.get("height")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt ?: 0
            consider(u, w, h, bonus = 10_000L)
        }

        user.getAsJsonArray("hd_profile_pic_versions")?.forEach { el ->
            val obj = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val u = obj.get("url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString
            val w = obj.get("width")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt ?: 0
            val h = obj.get("height")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt ?: 0
            consider(u, w, h, bonus = 5_000L)
        }

        consider(
            user.get("profile_pic_url_hd")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString,
            bonus = 1_000L
        )
        consider(
            user.get("profile_pic_url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString,
            bonus = 0L
        )
        return bestUrl
    }

    /**
     * Fetches the highest-resolution HD profile picture URL (up to 1080x1080) on demand
     * for the full-screen profile photo viewer.
     */
    suspend fun fetchBestHdAvatarUrl(
        username: String,
        userId: String?,
        cookieString: String?
    ): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val cleanUser = username.trim().trimStart('@')
        val cleanId = userId?.trim()?.takeIf { it.all(Char::isDigit) && it.isNotBlank() }

        // 1. Mobile /api/v1/users/{id}/info/ returns true 1080x1080 hd_profile_pic_url_info
        if (cleanId != null && !cookieString.isNullOrBlank()) {
            try {
                val req = applyAuthenticatedApiHeaders(
                    builder = Request.Builder().url("https://i.instagram.com/api/v1/users/$cleanId/info/"),
                    cookieString = cookieString,
                    referer = "https://www.instagram.com/$cleanUser/"
                ).header("User-Agent", IG_ANDROID_APP_UA)
                clientWithRedirects.newCall(req.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string()?.trimStart().orEmpty()
                        if (body.startsWith("{")) {
                            val user = gson.fromJson(body, JsonObject::class.java)?.getAsJsonObject("user")
                            val url = user?.let { extractBestProfilePicUrl(it) }
                            if (!url.isNullOrBlank()) return@withContext url
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        // 2. Web /api/v1/users/web_profile_info/ fallback
        if (cleanUser.isNotBlank()) {
            try {
                val reqBuilder = Request.Builder()
                    .url("https://www.instagram.com/api/v1/users/web_profile_info/?username=${URLEncoder.encode(cleanUser, "UTF-8")}")
                    .header("User-Agent", DESKTOP_CHROME_UA)
                    .header("X-IG-App-ID", APP_ID)
                    .header("Referer", "https://www.instagram.com/$cleanUser/")
                    .header("Accept", "*/*")
                if (!cookieString.isNullOrBlank()) {
                    applyAuthenticatedApiHeaders(reqBuilder, cookieString, "https://www.instagram.com/$cleanUser/")
                }
                clientWithRedirects.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string()?.trimStart().orEmpty()
                        if (body.startsWith("{")) {
                            val user = gson.fromJson(body, JsonObject::class.java)
                                ?.getAsJsonObject("data")
                                ?.getAsJsonObject("user")
                            val url = user?.let { extractBestProfilePicUrl(it) }
                            if (!url.isNullOrBlank()) return@withContext url
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        null
    }

    companion object {
        private const val TAG = "InstagramEngine"
        private const val APP_ID = "936619743392459"
        private const val ASBD_ID = "129477"
        private const val GUEST_COOKIE_TTL_MS = 20 * 60 * 1000L
        private const val DESKTOP_CHROME_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val MOBILE_SAFARI_UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1"
        private const val META_OG_UA = "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)"
        private const val WEBVIEW_MOBILE_UA = "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.200 Mobile Safari/537.36"
        private const val IG_ANDROID_APP_UA = "Instagram 350.0.0.0.0 Android (34/14; 420dpi; 1080x2400; Google; Pixel 8; shiba; zuma; en_US; 634000000)"
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private val USERNAME_REGEX = Regex("^[a-zA-Z0-9._]{1,30}$")

        private data class SsrRequestProfile(
            val name: String,
            val userAgent: String,
            val sendSecFetch: Boolean
        )

        private val SSR_PROFILES = listOf(
            SsrRequestProfile("mobile_safari", MOBILE_SAFARI_UA, sendSecFetch = false),
            SsrRequestProfile("opengraph", META_OG_UA, sendSecFetch = false),
            SsrRequestProfile("desktop_chrome", DESKTOP_CHROME_UA, sendSecFetch = true)
        )

        internal fun ssrProfileOrder(preferredIndex: Int, count: Int = SSR_PROFILES.size): List<Int> {
            if (count <= 0) return emptyList()
            val start = preferredIndex.coerceIn(0, count - 1)
            return buildList(count) {
                add(start)
                for (i in 0 until count) {
                    if (i != start) add(i)
                }
            }
        }

        internal fun decodeHtmlEntities(raw: String): String {
            if (!raw.contains('&')) return raw
            var out = raw
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&#039;", "'")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&bull;", "•")
                .replace("&nbsp;", " ")
            out = Regex("&#x([0-9a-fA-F]{1,6});").replace(out) { m ->
                val cp = m.groupValues[1].toIntOrNull(16)
                if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
            }
            out = Regex("&#(\\d{1,7});").replace(out) { m ->
                val cp = m.groupValues[1].toIntOrNull()
                if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
            }
            return out
        }

        fun isValidInstagramUsername(raw: String?): Boolean {
            val clean = raw?.trim()?.trimStart('@').orEmpty()
            if (clean.isEmpty() || clean.length > 30) return false
            if (clean.startsWith('.') || clean.endsWith('.') || clean.contains("..")) return false
            return USERNAME_REGEX.matches(clean)
        }

        fun isPlausibleProfileSnapshot(snap: InstagramProfileSnapshot?): Boolean {
            if (snap == null) return false
            if (!isValidInstagramUsername(snap.username)) return false
            val hasId = !snap.instagramId.isNullOrBlank() && snap.instagramId.all(Char::isDigit)
            val hasAvatar = !snap.profilePicUrl.isNullOrBlank()
            val hasCounts = snap.followersCount > 0L || snap.followingCount > 0L || snap.mediaCount > 0L
            val trimmedName = snap.fullName.trim()
            val isGenericPlaceholderName = trimmedName.equals("Instagram", ignoreCase = true) ||
                trimmedName.equals("Login • Instagram", ignoreCase = true) ||
                trimmedName.equals("Page Not Found • Instagram", ignoreCase = true) ||
                trimmedName.equals("Page not found", ignoreCase = true)
            val hasText = (trimmedName.isNotEmpty() && !isGenericPlaceholderName) || snap.biography.isNotBlank()
            return hasId || hasAvatar || hasCounts || hasText
        }

        internal fun isHtmlNotFoundPage(html: String): Boolean {
            if (html.isBlank()) return false
            return html.contains("Sorry, this page isn't available", ignoreCase = true) ||
                html.contains("Sorry, this page isn&#039;t available", ignoreCase = true) ||
                html.contains("The link you followed may be broken", ignoreCase = true) ||
                html.contains("Page Not Found &bull; Instagram", ignoreCase = true) ||
                html.contains("Page Not Found • Instagram", ignoreCase = true) ||
                html.contains("\"httpErrorCode\":404", ignoreCase = true) ||
                html.contains("Profile isn't available", ignoreCase = true) ||
                html.contains("Profile isn&#039;t available", ignoreCase = true)
        }

        fun computeCommentMediaDedupKey(gifId: String?, mediaUrl: String?): String? {
            val cleanGid = gifId?.trim()?.replace(Regex("[^A-Za-z0-9_-]"), "").orEmpty()
            if (cleanGid.isNotBlank()) return "giphy_$cleanGid"
            val rawUrl = mediaUrl?.trim().orEmpty()
            if (rawUrl.isBlank()) return null
            val normalized = try {
                val uri = URI(rawUrl)
                val host = (uri.host ?: "").lowercase(Locale.ROOT)
                val path = uri.path ?: ""
                val giphyMatch = Regex("/media/(?:[^/]+/)?([A-Za-z0-9_-]{6,32})/").find(path)
                if (host.contains("giphy.com") && giphyMatch != null) {
                    return "giphy_${giphyMatch.groupValues[1]}"
                }
                "${(uri.scheme ?: "https").lowercase(Locale.ROOT)}://$host$path"
            } catch (_: Exception) {
                rawUrl.substringBefore('?').substringBefore('#')
            }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(normalized.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(24)
            return "url_$digest"
        }

        // Process-wide shared cooldowns so every engine instance / background worker honors rate limits
        private const val EMBED_POSTS_CACHE_TTL_MS = 5L * 60L * 1000L
        private val EMBED_CONTEXT_JSON_PATTERN: Pattern = Pattern.compile("\"contextJSON\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        private val embedPostsCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<InstagramPostItem>>>()

        @Volatile
        private var preferredSsrProfileIndex: Int = 0
        @Volatile
        private var reelsMediaApiCooldownUntilMs: Long = 0L
        @Volatile
        private var anonymousSsrRleUntilMs: Long = 0L
        @Volatile
        private var anonymousSsrRleStrikes: Int = 0
        @Volatile
        private var anonymousStoryMediaUnavailableUntilMs: Long = 0L
        @Volatile
        private var guestWebApiBlockedUntilMs: Long = 0L
        @Volatile
        private var guestGqlHashBlockedUntilMs: Long = 0L
        @Volatile
        private var mobileApiBlockedUntilMs: Long = 0L
        @Volatile
        private var highlightsGraphqlDeadUntilMs: Long = 0L
        @Volatile
        private var friendshipsRateLimitUntilMs: Long = 0L
        @Volatile
        private var highlightsTrayRestCooldownUntilMs: Long = 0L

        internal fun computeAnonymousRleCooldownMs(strikes: Int): Long {
            val n = strikes.coerceAtLeast(1)
            // Progressive shared IP silence window: 5m -> 10m -> 20m -> 30m (cap)
            return (5L * 60_000L shl (n - 1).coerceAtMost(3)).coerceAtMost(30L * 60_000L)
        }

        fun getAnonymousRleRemainingMs(nowMs: Long = System.currentTimeMillis()): Long =
            (anonymousSsrRleUntilMs - nowMs).coerceAtLeast(0L)

        fun getAnonymousRleStrikes(): Int = anonymousSsrRleStrikes

        internal fun recordAnonymousRleHit(nowMs: Long = System.currentTimeMillis()): Long {
            val nextStrikes = (anonymousSsrRleStrikes + 1).coerceAtMost(6)
            anonymousSsrRleStrikes = nextStrikes
            val cooldownMs = computeAnonymousRleCooldownMs(nextStrikes)
            anonymousSsrRleUntilMs = nowMs + cooldownMs
            return cooldownMs
        }

        internal fun clearAnonymousRleSuccess() {
            anonymousSsrRleUntilMs = 0L
            anonymousSsrRleStrikes = 0
        }

        /**
         * Allows a single canary anonymous SSR probe on manual refresh without discarding
         * the IP strike counter (so if the IP is still in is_from_rle, only 1 probe fires instead of 3).
         */
        fun allowSingleAnonymousProbe() {
            val wasInRle = anonymousSsrRleUntilMs > System.currentTimeMillis() || anonymousSsrRleStrikes > 0
            anonymousSsrRleUntilMs = 0L
            if (wasInRle && anonymousSsrRleStrikes == 0) {
                anonymousSsrRleStrikes = 1
            }
            guestWebApiBlockedUntilMs = 0L
            guestGqlHashBlockedUntilMs = 0L
        }

        fun clearAnonymousCooldowns() {
            anonymousSsrRleUntilMs = 0L
            anonymousSsrRleStrikes = 0
            anonymousStoryMediaUnavailableUntilMs = 0L
            guestWebApiBlockedUntilMs = 0L
            guestGqlHashBlockedUntilMs = 0L
        }
    }
}
