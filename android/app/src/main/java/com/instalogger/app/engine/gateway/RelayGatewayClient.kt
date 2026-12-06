package com.instalogger.app.engine.gateway

import android.os.SystemClock
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.instalogger.app.engine.InstagramCommentItem
import com.instalogger.app.engine.InstagramHighlight
import com.instalogger.app.engine.InstagramHighlightItem
import com.instalogger.app.engine.InstagramPostItem
import com.instalogger.app.engine.InstagramProfileSnapshot
import com.instalogger.app.engine.InstagramUserSummary
import com.instalogger.app.engine.media.CarouselSlideHint
import com.instalogger.app.util.AppLogger
import com.instalogger.app.util.TimestampNormalizer
import com.instalogger.app.util.cleanDisplayText
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class GatewayCallStatus {
    SUCCESS,
    EMPTY,
    PARTIAL,
    NOT_FOUND,
    RATE_LIMITED,
    AUTH_ERROR,
    NETWORK_ERROR,
    API_ERROR;

    val isAuthoritative: Boolean
        get() = this == SUCCESS || this == EMPTY

    val hasUsableData: Boolean
        get() = this == SUCCESS || this == PARTIAL
}

data class GatewayCallResult<T>(
    val status: GatewayCallStatus,
    val data: T,
    val hasNextPage: Boolean = false,
    val errorMessage: String? = null,
    val latencyMs: Long = 0L,
    val httpCode: Int = 0
)

data class GatewayStoryMedia(
    val id: String,
    val mediaType: String, // "image" or "video"
    val mediaUrl: String,
    val thumbnailUrl: String? = null,
    val audioUrl: String? = null,
    val takenAtSec: Long = 0L,
    val takenAtMs: Long = TimestampNormalizer.toEpochMillis(takenAtSec),
    val durationSec: Double = 0.0
)

data class GatewayTestReport(
    val ok: Boolean,
    val status: GatewayCallStatus,
    val latencyMs: Long,
    val httpCode: Int,
    val message: String,
    val sampleUsername: String? = null
)

/**
 * Provider-agnostic HTTPS JSON relay client for public Instagram data.
 * Sends Authorization: Bearer strictly to the validated Gateway endpoint with redirects disabled.
 */
class RelayGatewayClient(
    val manager: RelayGatewayManager,
    httpClient: OkHttpClient? = null
) {
    private val gson = Gson()
    private val paceLock = Any()

    // Short-TTL in-memory response cache to prevent accidental double-billing of API key credits
    private data class CachedGatewayResult(val storedAtMs: Long, val result: GatewayCallResult<*>)
    private val responseCache = ConcurrentHashMap<String, CachedGatewayResult>()

    @Volatile
    private var lastRequestAtMs: Long = 0L

    private val client: OkHttpClient = httpClient ?: OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    @Suppress("UNCHECKED_CAST")
    private fun <T> getCached(cacheKey: String, ttlMs: Long): GatewayCallResult<T>? {
        val entry = responseCache[cacheKey] ?: return null
        val ageMs = System.currentTimeMillis() - entry.storedAtMs
        if (ageMs in 0L until ttlMs) {
            AppLogger.d(TAG, "Gateway CACHE HIT key=$cacheKey age=${ageMs / 1000}s (0 API credits spent)")
            return entry.result as? GatewayCallResult<T>
        }
        responseCache.remove(cacheKey)
        return null
    }

    private fun <T> putCached(cacheKey: String, res: GatewayCallResult<T>): GatewayCallResult<T> {
        if (res.status == GatewayCallStatus.SUCCESS || res.status == GatewayCallStatus.EMPTY || res.status == GatewayCallStatus.PARTIAL || res.status == GatewayCallStatus.NOT_FOUND) {
            responseCache[cacheKey] = CachedGatewayResult(System.currentTimeMillis(), res)
        }
        return res
    }

    fun invalidateCacheForUser(username: String) {
        val clean = sanitizeUsername(username)
        responseCache.keys.removeIf { it.endsWith(":$clean") }
    }

    fun fetchUserInfo(username: String, bypassCache: Boolean = false): GatewayCallResult<InstagramProfileSnapshot?> {
        val clean = sanitizeUsername(username)
        val cacheKey = "userInfo:$clean"
        if (!bypassCache) {
            getCached<InstagramProfileSnapshot?>(cacheKey, USER_INFO_CACHE_TTL_MS)?.let { return it }
        }
        val raw = executePost("userInfo", mapOf("username" to clean))
        if (!raw.isHttpOk) {
            val errRes = raw.toErrorResult<InstagramProfileSnapshot?>(null)
            return if (errRes.status == GatewayCallStatus.NOT_FOUND) putCached(cacheKey, errRes) else errRes
        }
        if (looksLikeNotFoundPayload(raw.root)) {
            AppLogger.w(TAG, "Gateway /userInfo(@$clean) explicitly reported NOT_FOUND")
            return putCached(
                cacheKey,
                GatewayCallResult(
                    GatewayCallStatus.NOT_FOUND,
                    null,
                    errorMessage = "Profile @$clean does not exist",
                    latencyMs = raw.latencyMs,
                    httpCode = raw.httpCode
                )
            )
        }
        val parsed = parseUserInfo(raw.root, clean)
        return if (parsed != null) {
            putCached(cacheKey, GatewayCallResult(GatewayCallStatus.SUCCESS, parsed, latencyMs = raw.latencyMs, httpCode = raw.httpCode))
        } else {
            AppLogger.w(TAG, "Gateway /userInfo(@$clean) returned empty user object -> treating as NOT_FOUND")
            GatewayCallResult(
                GatewayCallStatus.NOT_FOUND,
                null,
                errorMessage = "Profile payload missing user data",
                latencyMs = raw.latencyMs,
                httpCode = raw.httpCode
            )
        }
    }

    fun fetchStories(username: String, bypassCache: Boolean = false): GatewayCallResult<List<GatewayStoryMedia>> {
        val clean = sanitizeUsername(username)
        val cacheKey = "stories:$clean"
        if (!bypassCache) {
            getCached<List<GatewayStoryMedia>>(cacheKey, STORIES_CACHE_TTL_MS)?.let { return it }
        }
        val raw = executePost("stories", mapOf("username" to clean))
        if (!raw.isHttpOk) return raw.toErrorResult(emptyList())
        return putCached(cacheKey, parseStoriesEnvelope(raw.root, raw.latencyMs, raw.httpCode))
    }

    fun fetchHighlights(username: String, bypassCache: Boolean = false): GatewayCallResult<List<InstagramHighlight>> {
        val clean = sanitizeUsername(username)
        val cacheKey = "highlights:$clean"
        if (!bypassCache) {
            getCached<List<InstagramHighlight>>(cacheKey, HIGHLIGHTS_CACHE_TTL_MS)?.let { return it }
        }
        val raw = executePost("highlights", mapOf("username" to clean))
        if (!raw.isHttpOk) return raw.toErrorResult(emptyList())
        return putCached(cacheKey, parseHighlightsEnvelope(raw.root, raw.latencyMs, raw.httpCode))
    }

    fun fetchHighlightStories(highlightId: String, bypassCache: Boolean = false): GatewayCallResult<List<InstagramHighlightItem>> {
        val normalizedId = normalizeHighlightId(highlightId)
        val cacheKey = "highlightStories:$normalizedId"
        if (!bypassCache) {
            getCached<List<InstagramHighlightItem>>(cacheKey, HIGHLIGHT_ITEMS_CACHE_TTL_MS)?.let { return it }
        }
        val raw = executePost("highlightStories", mapOf("highlightId" to normalizedId))
        if (!raw.isHttpOk) return raw.toErrorResult(emptyList())
        val storiesRes = parseStoriesEnvelope(raw.root, raw.latencyMs, raw.httpCode)
        val mapped = storiesRes.data.map { item ->
            val resolvedMs = TimestampNormalizer.toEpochMillis(
                item.takenAtMs.takeIf { it > 0L } ?: item.takenAtSec,
                fallbackMs = 0L
            )
            InstagramHighlightItem(
                id = item.id,
                highlightId = normalizedId,
                mediaType = item.mediaType,
                mediaUrl = item.mediaUrl,
                takenAt = resolvedMs
            )
        }
        return putCached(
            cacheKey,
            GatewayCallResult(
                status = storiesRes.status,
                data = mapped,
                hasNextPage = storiesRes.hasNextPage,
                errorMessage = storiesRes.errorMessage,
                latencyMs = raw.latencyMs,
                httpCode = raw.httpCode
            )
        )
    }

    fun fetchPosts(username: String, bypassCache: Boolean = false): GatewayCallResult<List<InstagramPostItem>> {
        val clean = sanitizeUsername(username)
        val cacheKey = "posts:$clean"
        if (!bypassCache) {
            getCached<List<InstagramPostItem>>(cacheKey, POSTS_CACHE_TTL_MS)?.let { return it }
        }
        return putCached(cacheKey, fetchMediaCollection("posts", clean))
    }

    fun fetchReels(username: String, bypassCache: Boolean = false): GatewayCallResult<List<InstagramPostItem>> {
        val clean = sanitizeUsername(username)
        val cacheKey = "reels:$clean"
        if (!bypassCache) {
            getCached<List<InstagramPostItem>>(cacheKey, POSTS_CACHE_TTL_MS)?.let { return it }
        }
        return putCached(cacheKey, fetchMediaCollection("reels", clean))
    }

    fun fetchTaggedPosts(username: String): GatewayCallResult<List<InstagramPostItem>> =
        fetchMediaCollection("taggedPosts", sanitizeUsername(username))

    fun fetchFollowers(username: String): GatewayCallResult<List<InstagramUserSummary>> =
        fetchUserCollection("followers", sanitizeUsername(username))

    fun fetchFollowings(username: String): GatewayCallResult<List<InstagramUserSummary>> =
        fetchUserCollection("followings", sanitizeUsername(username))

    fun fetchComments(shortcode: String): GatewayCallResult<List<InstagramCommentItem>> {
        val clean = shortcode.trim()
        if (clean.isEmpty()) {
            return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Empty shortcode")
        }
        val raw = executePost("comments", mapOf("shortcode" to clean))
        if (!raw.isHttpOk) return raw.toErrorResult(emptyList())
        return parseCommentsEnvelope(raw.root, raw.latencyMs, raw.httpCode)
    }

    fun fetchLikers(shortcode: String): GatewayCallResult<List<InstagramUserSummary>> {
        val clean = shortcode.trim()
        if (clean.isEmpty()) {
            return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Empty shortcode")
        }
        val raw = executePost("likers", mapOf("shortcode" to clean))
        if (!raw.isHttpOk) return raw.toErrorResult(emptyList())
        return parseUsersEnvelope(raw.root, raw.latencyMs, raw.httpCode)
    }

    fun testConnection(probeUsername: String = "instagram"): GatewayTestReport {
        val apiKey = manager.getApiKey()
        if (apiKey.isBlank()) {
            return GatewayTestReport(
                ok = false,
                status = GatewayCallStatus.AUTH_ERROR,
                latencyMs = 0L,
                httpCode = 0,
                message = "API key is not configured"
            )
        }
        val res = fetchUserInfo(probeUsername.ifBlank { "instagram" }, bypassCache = true)
        val ok = res.status == GatewayCallStatus.SUCCESS && res.data != null
        val message = when {
            ok -> "Connected (@${res.data?.username})"
            res.status == GatewayCallStatus.AUTH_ERROR -> res.errorMessage ?: "Invalid or unauthorized API key"
            res.status == GatewayCallStatus.RATE_LIMITED -> res.errorMessage ?: "Rate limit or monthly quota reached"
            else -> res.errorMessage ?: "Connection check failed (${res.status.name})"
        }
        return GatewayTestReport(
            ok = ok,
            status = res.status,
            latencyMs = res.latencyMs,
            httpCode = res.httpCode,
            message = message,
            sampleUsername = res.data?.username
        )
    }

    private fun fetchMediaCollection(endpoint: String, username: String): GatewayCallResult<List<InstagramPostItem>> {
        val raw = executePost(endpoint, mapOf("username" to username))
        if (!raw.isHttpOk) return raw.toErrorResult(emptyList())
        return parsePostsEnvelope(raw.root, raw.latencyMs, raw.httpCode)
    }

    private fun fetchUserCollection(endpoint: String, username: String): GatewayCallResult<List<InstagramUserSummary>> {
        val raw = executePost(endpoint, mapOf("username" to username))
        if (!raw.isHttpOk) return raw.toErrorResult(emptyList())
        return parseUsersEnvelope(raw.root, raw.latencyMs, raw.httpCode)
    }

    private data class RawResponse(
        val isHttpOk: Boolean,
        val status: GatewayCallStatus,
        val root: JsonObject? = null,
        val httpCode: Int = 0,
        val latencyMs: Long = 0L,
        val errorMessage: String? = null
    ) {
        fun <T> toErrorResult(emptyValue: T): GatewayCallResult<T> = GatewayCallResult(
            status = status,
            data = emptyValue,
            errorMessage = errorMessage,
            latencyMs = latencyMs,
            httpCode = httpCode
        )
    }

    private fun executePost(endpoint: String, payload: Map<String, Any>): RawResponse {
        val state = manager.state.value
        val apiKey = manager.getApiKey()
        if (apiKey.isBlank()) {
            return RawResponse(false, GatewayCallStatus.AUTH_ERROR, errorMessage = "API key not configured")
        }
        val baseUrl = state.baseUrl.trimEnd('/')
        val urlError = RelayGatewayManager.validateBaseUrl(baseUrl)
        if (urlError != null) {
            manager.recordHealthOnly("error", 0L, urlError)
            return RawResponse(false, GatewayCallStatus.API_ERROR, errorMessage = urlError)
        }
        if (state.isDailyQuotaExceeded) {
            val msg = "Daily request cap reached (${state.todayUsed}/${state.dailyLimit})"
            manager.recordHealthOnly("rate_limited", 0L, msg)
            AppLogger.w(TAG, "Gateway /$endpoint BLOCKED: $msg payload=${payload.values.joinToString(",")}")
            return RawResponse(false, GatewayCallStatus.RATE_LIMITED, errorMessage = msg)
        }
        if (state.isQuotaExceeded) {
            val msg = "Monthly request budget reached (${state.monthlyUsed}/${state.monthlyLimit})"
            manager.recordHealthOnly("rate_limited", 0L, msg)
            AppLogger.w(TAG, "Gateway /$endpoint BLOCKED: $msg payload=${payload.values.joinToString(",")}")
            return RawResponse(false, GatewayCallStatus.RATE_LIMITED, errorMessage = msg)
        }

        paceRequest(state.plan.minIntervalMs)

        val targetUrl = "$baseUrl/$endpoint"
        val bodyJson = gson.toJson(payload)
        val subjectLabel = payload.entries.joinToString(",") { "${it.key}=${it.value}" }
        val request = Request.Builder()
            .url(targetUrl)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("User-Agent", "InstaLogger-Relay/1.0")
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val startedAt = SystemClock.elapsedRealtime()
        return try {
            client.newCall(request).execute().use { response ->
                val latency = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(1L)
                val code = response.code
                val rawBody = response.body?.string().orEmpty()

                if (code == 401 || code == 403) {
                    val msg = extractErrorMessage(rawBody) ?: "HTTP $code authentication rejected"
                    manager.recordRequestUsage("auth_error", latency, msg, endpoint)
                    val st = manager.state.value
                    AppLogger.w(TAG, "Gateway /$endpoint ($subjectLabel) AUTH_ERROR HTTP $code (${latency}ms, quota=${st.todayUsed}d/${st.monthlyUsed}m): $msg")
                    return RawResponse(false, GatewayCallStatus.AUTH_ERROR, httpCode = code, latencyMs = latency, errorMessage = msg)
                }
                if (code == 404) {
                    val msg = extractErrorMessage(rawBody) ?: "HTTP 404 not found"
                    manager.recordRequestUsage("not_found", latency, msg, endpoint)
                    val st = manager.state.value
                    AppLogger.w(TAG, "Gateway /$endpoint ($subjectLabel) NOT_FOUND HTTP 404 (${latency}ms, quota=${st.todayUsed}d/${st.monthlyUsed}m): $msg")
                    return RawResponse(false, GatewayCallStatus.NOT_FOUND, httpCode = code, latencyMs = latency, errorMessage = msg)
                }
                if (code == 429) {
                    val msg = extractErrorMessage(rawBody) ?: "HTTP 429 rate limited"
                    manager.recordRequestUsage("rate_limited", latency, msg, endpoint)
                    val st = manager.state.value
                    AppLogger.w(TAG, "Gateway /$endpoint ($subjectLabel) RATE_LIMITED HTTP 429 (${latency}ms, quota=${st.todayUsed}d/${st.monthlyUsed}m): $msg")
                    return RawResponse(false, GatewayCallStatus.RATE_LIMITED, httpCode = code, latencyMs = latency, errorMessage = msg)
                }
                if (code !in 200..299) {
                    val msg = extractErrorMessage(rawBody) ?: "HTTP $code from gateway"
                    val isNotFoundMsg = isNotFoundErrorText(msg)
                    manager.recordRequestUsage(if (isNotFoundMsg) "not_found" else "error", latency, msg, endpoint)
                    val st = manager.state.value
                    AppLogger.w(TAG, "Gateway /$endpoint ($subjectLabel) HTTP $code (${latency}ms, quota=${st.todayUsed}d/${st.monthlyUsed}m): $msg")
                    return RawResponse(
                        false,
                        if (isNotFoundMsg) GatewayCallStatus.NOT_FOUND else GatewayCallStatus.API_ERROR,
                        httpCode = code,
                        latencyMs = latency,
                        errorMessage = msg
                    )
                }

                val parsedRoot = runCatching { gson.fromJson(rawBody, JsonElement::class.java)?.asJsonObject }.getOrNull()
                if (parsedRoot == null) {
                    val msg = "Invalid JSON response from gateway"
                    manager.recordRequestUsage("error", latency, msg, endpoint)
                    AppLogger.w(TAG, "Gateway /$endpoint ($subjectLabel) non-JSON (${latency}ms, len=${rawBody.length})")
                    return RawResponse(false, GatewayCallStatus.API_ERROR, httpCode = code, latencyMs = latency, errorMessage = msg)
                }

                val explicitError = parsedRoot.get("error")?.takeIf { !it.isJsonNull }?.let { errEl ->
                    if (errEl.isJsonPrimitive) errEl.asString
                    else if (errEl.isJsonObject) errEl.asJsonObject.str("message") ?: errEl.toString()
                    else null
                }
                if (!explicitError.isNullOrBlank()) {
                    val isNf = isNotFoundErrorText(explicitError)
                    manager.recordRequestUsage(if (isNf) "not_found" else "error", latency, explicitError, endpoint)
                    val st = manager.state.value
                    AppLogger.w(TAG, "Gateway /$endpoint ($subjectLabel) explicit error (${latency}ms, quota=${st.todayUsed}d/${st.monthlyUsed}m): $explicitError")
                    return RawResponse(
                        false,
                        if (isNf) GatewayCallStatus.NOT_FOUND else GatewayCallStatus.API_ERROR,
                        httpCode = code,
                        latencyMs = latency,
                        errorMessage = explicitError
                    )
                }

                manager.recordRequestUsage("ok", latency, null, endpoint)
                val st = manager.state.value
                AppLogger.i(TAG, "Gateway /$endpoint ($subjectLabel) OK HTTP $code (${latency}ms, ${rawBody.length}B, quota=${st.todayUsed}d/${st.monthlyUsed}/${st.monthlyLimit})")
                RawResponse(true, GatewayCallStatus.SUCCESS, root = parsedRoot, httpCode = code, latencyMs = latency)
            }
        } catch (ioe: IOException) {
            val latency = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(1L)
            val msg = ioe.message?.take(140) ?: "Network error"
            manager.recordHealthOnly("network_error", latency, msg)
            AppLogger.w(TAG, "Gateway /$endpoint network error: $msg")
            RawResponse(false, GatewayCallStatus.NETWORK_ERROR, latencyMs = latency, errorMessage = msg)
        } catch (ex: Exception) {
            val latency = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(1L)
            val msg = ex.message?.take(140) ?: "Unexpected gateway error"
            manager.recordHealthOnly("error", latency, msg)
            AppLogger.w(TAG, "Gateway /$endpoint exception: $msg")
            RawResponse(false, GatewayCallStatus.API_ERROR, latencyMs = latency, errorMessage = msg)
        }
    }

    private fun paceRequest(minIntervalMs: Long) {
        synchronized(paceLock) {
            val now = SystemClock.elapsedRealtime()
            val waitMs = (lastRequestAtMs + minIntervalMs) - now
            if (waitMs > 0L) {
                try {
                    Thread.sleep(waitMs.coerceAtMost(3000L))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            lastRequestAtMs = SystemClock.elapsedRealtime()
        }
    }

    private fun extractErrorMessage(body: String): String? {
        if (body.isBlank()) return null
        val obj = runCatching { gson.fromJson(body, JsonObject::class.java) }.getOrNull() ?: return null
        return obj.str("message") ?: obj.str("error") ?: obj.str("detail")
    }

    companion object {
        private const val TAG = "RelayGateway"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val USER_INFO_CACHE_TTL_MS = 55_000L
        private const val STORIES_CACHE_TTL_MS = 90_000L
        private const val HIGHLIGHTS_CACHE_TTL_MS = 3L * 60_000L
        private const val HIGHLIGHT_ITEMS_CACHE_TTL_MS = 5L * 60_000L
        private const val POSTS_CACHE_TTL_MS = 5L * 60_000L

        internal fun isNotFoundErrorText(raw: String?): Boolean {
            if (raw.isNullOrBlank()) return false
            val low = raw.lowercase(Locale.ROOT)
            return low.contains("not found") ||
                low.contains("not_found") ||
                low.contains("user_not_found") ||
                low.contains("doesn't exist") ||
                low.contains("does not exist") ||
                low.contains("no user") ||
                low.contains("invalid username")
        }

        internal fun looksLikeNotFoundPayload(root: JsonObject?): Boolean {
            if (root == null) return false
            val topCandidates = listOf(
                root.str("error"),
                root.str("code"),
                root.str("message"),
                root.str("detail"),
                root.str("statusMessage"),
                root.obj("error")?.str("message"),
                root.obj("error")?.str("code"),
                root.obj("error")?.str("detail")
            )
            if (topCandidates.any { isNotFoundErrorText(it) }) return true
            val resEl = root.get("result") ?: root.get("data")
            if (resEl != null && resEl.isJsonNull) return true
            if (resEl != null && resEl.isJsonObject) {
                val resObj = resEl.asJsonObject
                val userEl = resObj.get("user")
                if (userEl != null && userEl.isJsonNull) return true
                val resCandidates = listOf(
                    resObj.str("message"),
                    resObj.str("error"),
                    resObj.str("code"),
                    resObj.str("detail")
                )
                if (resCandidates.any { isNotFoundErrorText(it) }) return true
            }
            return false
        }

        fun sanitizeUsername(username: String): String =
            username.trim().removePrefix("@").lowercase(Locale.ROOT)

        fun normalizeHighlightId(rawId: String): String {
            val trimmed = rawId.trim()
            return if (trimmed.startsWith("highlight:")) trimmed else "highlight:$trimmed"
        }

        internal fun unwrapResult(root: JsonObject?): JsonObject? {
            if (root == null) return null
            val res = root.get("result")
            if (res != null && res.isJsonObject) return res.asJsonObject
            val data = root.get("data")
            if (data != null && data.isJsonObject) return data.asJsonObject
            return root
        }

        internal fun hasNextPage(container: JsonObject?): Boolean {
            if (container == null) return false
            val pageInfo = container.obj("pageInfo") ?: container.obj("page_info")
            if (pageInfo != null) {
                return pageInfo.bool("hasNextPage") || pageInfo.bool("has_next_page")
            }
            return container.bool("hasNextPage") || container.bool("has_next_page") || container.bool("more_available")
        }

        internal fun parseUserInfo(root: JsonObject?, fallbackUsername: String): InstagramProfileSnapshot? {
            val res = unwrapResult(root) ?: return null
            val u = res.obj("user") ?: res.obj("owner") ?: res.obj("profile") ?: res
            val returnedUsername = u.str("username")?.trim()?.removePrefix("@")
            if (!returnedUsername.isNullOrBlank() && fallbackUsername.isNotBlank() &&
                !returnedUsername.equals(fallbackUsername, ignoreCase = true)
            ) {
                return null
            }
            val username = returnedUsername?.takeIf { it.isNotBlank() } ?: fallbackUsername
            val igId = u.str("userId") ?: u.str("id") ?: u.str("pk")
            val fullName = (u.str("fullName") ?: u.str("full_name") ?: "").cleanDisplayText()
            val bio = (u.str("biography") ?: u.str("bio") ?: "").cleanDisplayText()
            val avatar = u.str("avatarUrl")
                ?: u.str("profilePicUrlHd")
                ?: u.str("profile_pic_url_hd")
                ?: u.str("profilePicUrl")
                ?: u.str("profile_pic_url")
            val followers = u.longVal("followersCount")
                ?: u.longVal("followerCount")
                ?: u.longVal("follower_count")
                ?: u.obj("edge_followed_by")?.longVal("count")
                ?: 0L
            val following = u.longVal("followingsCount")
                ?: u.longVal("followingCount")
                ?: u.longVal("following_count")
                ?: u.obj("edge_follow")?.longVal("count")
                ?: 0L
            val mediaCount = u.longVal("postsCount")
                ?: u.longVal("mediaCount")
                ?: u.longVal("media_count")
                ?: u.obj("edge_owner_to_timeline_media")?.longVal("count")
                ?: 0L
            val isPrivate = u.bool("isPrivate") || u.bool("is_private")
            val parsedStoryMs = TimestampNormalizer.extractTimestampMillis(
                u,
                "latestStoryAt",
                "latest_story_at",
                "latestReelMedia",
                "latest_reel_media",
                "latestStoryTimestamp",
                fallbackMs = 0L
            )
            val hasStoriesFlag = u.bool("hasStories") || u.bool("has_stories") || u.bool("hasActiveStory") || u.bool("has_active_story")
            val latestStoryAtMs = when {
                parsedStoryMs > 0L -> parsedStoryMs
                hasStoriesFlag -> System.currentTimeMillis()
                else -> 0L
            }

            // Guard against completely empty object masquerading as user
            if (igId.isNullOrBlank() && avatar.isNullOrBlank() && followers == 0L && mediaCount == 0L && fullName.isEmpty() && bio.isEmpty()) {
                return null
            }

            return InstagramProfileSnapshot(
                username = username,
                instagramId = igId,
                fullName = fullName,
                biography = bio,
                isPrivate = isPrivate,
                followedByViewer = false,
                followersCount = followers,
                followingCount = following,
                mediaCount = mediaCount,
                profilePicUrl = avatar,
                latestStoryAt = latestStoryAtMs
            )
        }

        internal fun parseStoriesEnvelope(
            root: JsonObject?,
            latencyMs: Long = 0L,
            httpCode: Int = 200
        ): GatewayCallResult<List<GatewayStoryMedia>> {
            val container = unwrapResult(root)
                ?: return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Missing result object", latencyMs = latencyMs, httpCode = httpCode)
            val arr = container.arr("items")
                ?: container.arr("stories")
                ?: container.arr("reels")
                ?: root?.arr("items")
                ?: return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Missing stories items array", latencyMs = latencyMs, httpCode = httpCode)

            val parsed = mutableListOf<GatewayStoryMedia>()
            val seen = HashSet<String>()
            for (el in arr) {
                if (!el.isJsonObject) continue
                val obj = el.asJsonObject
                val id = obj.str("id") ?: obj.str("pk") ?: continue
                if (!seen.add(id)) continue
                val rawType = (obj.str("type") ?: obj.str("mediaType") ?: "").lowercase(Locale.ROOT)
                val isVideo = rawType.contains("video") || obj.longVal("media_type") == 2L || obj.bool("hasAudio") || !obj.str("videoUrl").isNullOrBlank()
                val primaryUrl = obj.str("url")
                    ?: (if (isVideo) obj.str("videoUrl") ?: obj.str("video_url") else null)
                    ?: firstVersionUrl(obj.arr("versions"))
                    ?: firstVersionUrl(obj.arr("video_versions"))
                    ?: obj.str("thumbnailUrl")
                    ?: obj.str("displayUrl")
                    ?: continue
                val thumbUrl = obj.str("thumbnailUrl") ?: obj.str("thumbnail_url") ?: obj.str("displayUrl")
                val audioUrl = obj.obj("audio")?.str("url") ?: obj.str("audioUrl")
                val takenAtMs = TimestampNormalizer.extractTimestampMillis(
                    obj,
                    "takenAt",
                    "taken_at",
                    "taken_at_timestamp",
                    "takenAtTimestamp",
                    "createdAt",
                    "created_at",
                    "timestamp",
                    "publishedAt",
                    "published_at",
                    "date",
                    "device_timestamp",
                    fallbackMs = 0L
                )
                val takenAtSec = if (takenAtMs > 0L) takenAtMs / 1000L else 0L
                val duration = obj.doubleVal("duration") ?: 0.0
                parsed.add(
                    GatewayStoryMedia(
                        id = id,
                        mediaType = if (isVideo) "video" else "image",
                        mediaUrl = primaryUrl,
                        thumbnailUrl = thumbUrl,
                        audioUrl = audioUrl,
                        takenAtSec = takenAtSec,
                        takenAtMs = takenAtMs,
                        durationSec = duration
                    )
                )
            }
            val more = hasNextPage(container)
            val status = when {
                parsed.isEmpty() -> GatewayCallStatus.EMPTY
                more -> GatewayCallStatus.PARTIAL
                else -> GatewayCallStatus.SUCCESS
            }
            return GatewayCallResult(status, parsed, hasNextPage = more, latencyMs = latencyMs, httpCode = httpCode)
        }

        internal fun parseHighlightsEnvelope(
            root: JsonObject?,
            latencyMs: Long = 0L,
            httpCode: Int = 200
        ): GatewayCallResult<List<InstagramHighlight>> {
            val container = unwrapResult(root)
                ?: return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Missing result object", latencyMs = latencyMs, httpCode = httpCode)
            val arr = container.arr("items")
                ?: container.arr("highlights")
                ?: container.arr("tray")
                ?: root?.arr("items")
                ?: return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Missing highlights array", latencyMs = latencyMs, httpCode = httpCode)

            val parsed = mutableListOf<InstagramHighlight>()
            val seen = HashSet<String>()
            for (el in arr) {
                if (!el.isJsonObject) continue
                val obj = el.asJsonObject
                val rawId = obj.str("highlightId") ?: obj.str("id") ?: obj.str("pk") ?: continue
                val fullId = normalizeHighlightId(rawId)
                if (!seen.add(fullId)) continue
                val title = (obj.str("title") ?: "Highlight").cleanDisplayText().ifBlank { "Highlight" }
                val cover = obj.str("coverUrl")
                    ?: obj.str("cover_url")
                    ?: obj.str("thumbnailUrl")
                    ?: obj.str("url")
                    ?: obj.obj("cover_media")?.obj("cropped_image_version")?.str("url")
                val count = (obj.longVal("mediaCount") ?: obj.longVal("media_count") ?: obj.longVal("itemsCount") ?: 0L).toInt()
                parsed.add(InstagramHighlight(id = fullId, title = title, coverUrl = cover, mediaCount = count))
            }
            val more = hasNextPage(container)
            val status = when {
                parsed.isEmpty() -> GatewayCallStatus.EMPTY
                more -> GatewayCallStatus.PARTIAL
                else -> GatewayCallStatus.SUCCESS
            }
            return GatewayCallResult(status, parsed, hasNextPage = more, latencyMs = latencyMs, httpCode = httpCode)
        }

        internal fun parsePostsEnvelope(
            root: JsonObject?,
            latencyMs: Long = 0L,
            httpCode: Int = 200
        ): GatewayCallResult<List<InstagramPostItem>> {
            val container = unwrapResult(root)
                ?: return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Missing result object", latencyMs = latencyMs, httpCode = httpCode)
            val arr = container.arr("items")
                ?: container.arr("posts")
                ?: container.arr("reels")
                ?: root?.arr("items")
                ?: return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Missing posts array", latencyMs = latencyMs, httpCode = httpCode)

            val parsed = mutableListOf<InstagramPostItem>()
            val seen = HashSet<String>()
            for (el in arr) {
                if (!el.isJsonObject) continue
                val obj = el.asJsonObject
                val shortcode = obj.str("shortcode") ?: obj.str("code") ?: continue
                if (!seen.add(shortcode)) continue
                val id = obj.str("id") ?: obj.str("pk") ?: shortcode

                val childrenArr = obj.arr("children") ?: obj.arr("carouselMedia") ?: obj.arr("carousel_media") ?: obj.arr("items")
                val slides = mutableListOf<CarouselSlideHint>()
                if (childrenArr != null && childrenArr.size() > 0) {
                    childrenArr.forEachIndexed { idx, childEl ->
                        if (!childEl.isJsonObject) return@forEachIndexed
                        val c = childEl.asJsonObject
                        val cType = (c.str("type") ?: c.str("mediaType") ?: "").lowercase(Locale.ROOT)
                        val cVideo = cType.contains("video") || !c.str("videoUrl").isNullOrBlank()
                        val cVideoUrl = if (cVideo) c.str("videoUrl") ?: c.str("video_url") ?: c.str("url") else null
                        val cDisplay = c.str("thumbnailUrl") ?: c.str("displayUrl") ?: c.str("url") ?: cVideoUrl ?: return@forEachIndexed
                        slides.add(
                            CarouselSlideHint(
                                position = idx,
                                mediaType = if (cVideo) "video" else "image",
                                displayUrl = cDisplay,
                                videoUrl = cVideoUrl,
                                width = (c.longVal("width") ?: 0L).toInt(),
                                height = (c.longVal("height") ?: 0L).toInt()
                            )
                        )
                    }
                }

                val rawType = (obj.str("type") ?: obj.str("mediaType") ?: "").lowercase(Locale.ROOT)
                val mediaType = when {
                    slides.size > 1 || rawType.contains("carousel") || rawType.contains("sidecar") -> "carousel"
                    rawType.contains("video") || rawType.contains("reel") || !obj.str("videoUrl").isNullOrBlank() -> "video"
                    else -> "image"
                }
                val videoUrl = if (mediaType == "video") {
                    obj.str("videoUrl") ?: obj.str("video_url") ?: obj.str("url") ?: firstVersionUrl(obj.arr("versions"))
                } else {
                    null
                }
                val displayUrl = obj.str("thumbnailUrl")
                    ?: obj.str("displayUrl")
                    ?: obj.str("display_url")
                    ?: obj.str("url")
                    ?: slides.firstOrNull()?.displayUrl
                    ?: videoUrl
                    ?: ""
                val caption = (
                    obj.str("caption")
                        ?: obj.obj("caption")?.str("text")
                        ?: ""
                    ).cleanDisplayText()
                val takenAtMs = TimestampNormalizer.extractTimestampMillis(
                    obj,
                    "takenAt",
                    "taken_at",
                    "taken_at_timestamp",
                    "takenAtTimestamp",
                    "createdAt",
                    "created_at",
                    "timestamp",
                    "publishedAt",
                    "published_at",
                    "date",
                    fallbackMs = 0L
                )
                val likes = (obj.longVal("likesCount") ?: obj.longVal("likeCount") ?: obj.longVal("like_count") ?: 0L).toInt()
                val comments = (obj.longVal("commentsCount") ?: obj.longVal("commentCount") ?: obj.longVal("comment_count") ?: 0L).toInt()

                parsed.add(
                    InstagramPostItem(
                        id = id,
                        shortcode = shortcode,
                        mediaType = mediaType,
                        displayUrl = displayUrl,
                        videoUrl = videoUrl,
                        caption = caption,
                        timestamp = takenAtMs,
                        likeCount = likes,
                        commentCount = comments,
                        slides = slides
                    )
                )
            }
            val more = hasNextPage(container)
            val status = when {
                parsed.isEmpty() -> GatewayCallStatus.EMPTY
                more -> GatewayCallStatus.PARTIAL
                else -> GatewayCallStatus.SUCCESS
            }
            return GatewayCallResult(status, parsed, hasNextPage = more, latencyMs = latencyMs, httpCode = httpCode)
        }

        internal fun parseUsersEnvelope(
            root: JsonObject?,
            latencyMs: Long = 0L,
            httpCode: Int = 200
        ): GatewayCallResult<List<InstagramUserSummary>> {
            val container = unwrapResult(root)
                ?: return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Missing result object", latencyMs = latencyMs, httpCode = httpCode)
            val arr = container.arr("items")
                ?: container.arr("users")
                ?: container.arr("followers")
                ?: container.arr("followings")
                ?: root?.arr("items")
                ?: return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Missing users array", latencyMs = latencyMs, httpCode = httpCode)

            val parsed = mutableListOf<InstagramUserSummary>()
            val seen = HashSet<String>()
            for (el in arr) {
                if (!el.isJsonObject) continue
                val u = el.asJsonObject
                val username = u.str("username")?.trim()?.takeIf { it.isNotBlank() } ?: continue
                val id = u.str("userId") ?: u.str("id") ?: u.str("pk") ?: username
                if (!seen.add(username.lowercase(Locale.ROOT))) continue
                parsed.add(
                    InstagramUserSummary(
                        id = id,
                        username = username,
                        fullName = (u.str("fullName") ?: u.str("full_name") ?: "").cleanDisplayText(),
                        profilePicUrl = u.str("avatarUrl") ?: u.str("profilePicUrl") ?: u.str("profile_pic_url"),
                        isPrivate = u.bool("isPrivate") || u.bool("is_private"),
                        isVerified = u.bool("isVerified") || u.bool("is_verified")
                    )
                )
            }
            val more = hasNextPage(container)
            val status = when {
                parsed.isEmpty() -> GatewayCallStatus.EMPTY
                more -> GatewayCallStatus.PARTIAL
                else -> GatewayCallStatus.SUCCESS
            }
            return GatewayCallResult(status, parsed, hasNextPage = more, latencyMs = latencyMs, httpCode = httpCode)
        }

        internal fun parseCommentsEnvelope(
            root: JsonObject?,
            latencyMs: Long = 0L,
            httpCode: Int = 200
        ): GatewayCallResult<List<InstagramCommentItem>> {
            val container = unwrapResult(root)
                ?: return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Missing result object", latencyMs = latencyMs, httpCode = httpCode)
            val arr = container.arr("items")
                ?: container.arr("comments")
                ?: root?.arr("items")
                ?: return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Missing comments array", latencyMs = latencyMs, httpCode = httpCode)

            val parsed = mutableListOf<InstagramCommentItem>()
            val seen = HashSet<String>()
            for (el in arr) {
                if (!el.isJsonObject) continue
                val c = el.asJsonObject
                val id = c.str("id") ?: c.str("pk") ?: continue
                if (!seen.add(id)) continue
                val author = c.obj("owner") ?: c.obj("user") ?: c.obj("author")
                val username = author?.str("username") ?: c.str("username") ?: c.str("authorUsername") ?: "unknown"
                val text = (c.str("text") ?: c.str("comment") ?: "").cleanDisplayText()
                val createdAtMs = TimestampNormalizer.extractTimestampMillis(
                    c,
                    "createdAt",
                    "created_at",
                    "takenAt",
                    "taken_at",
                    "timestamp",
                    "date",
                    fallbackMs = System.currentTimeMillis()
                )
                parsed.add(
                    InstagramCommentItem(
                        id = id,
                        parentCommentId = c.str("parentCommentId") ?: c.str("parent_comment_id"),
                        authorUsername = username,
                        authorId = author?.str("userId") ?: author?.str("id") ?: author?.str("pk"),
                        authorFullName = (author?.str("fullName") ?: author?.str("full_name") ?: "").cleanDisplayText(),
                        authorAvatarUrl = author?.str("avatarUrl") ?: author?.str("profilePicUrl") ?: author?.str("profile_pic_url"),
                        isAuthorVerified = author?.bool("isVerified") == true || author?.bool("is_verified") == true,
                        text = text,
                        likeCount = (c.longVal("likesCount") ?: c.longVal("likeCount") ?: c.longVal("comment_like_count") ?: 0L).toInt(),
                        replyCount = (c.longVal("repliesCount") ?: c.longVal("replyCount") ?: c.longVal("child_comment_count") ?: 0L).toInt(),
                        createdAt = createdAtMs,
                        isPinned = c.bool("isPinned") || c.bool("is_pinned")
                    )
                )
            }
            val more = hasNextPage(container)
            val status = when {
                parsed.isEmpty() -> GatewayCallStatus.EMPTY
                more -> GatewayCallStatus.PARTIAL
                else -> GatewayCallStatus.SUCCESS
            }
            return GatewayCallResult(status, parsed, hasNextPage = more, latencyMs = latencyMs, httpCode = httpCode)
        }

        private fun normalizeEpochSeconds(raw: Long): Long =
            if (raw > 1_000_000_000_000L) raw / 1000L else raw

        private fun firstVersionUrl(arr: JsonArray?): String? {
            if (arr == null || arr.size() == 0) return null
            for (el in arr) {
                if (el.isJsonObject) {
                    val u = el.asJsonObject.str("url")
                    if (!u.isNullOrBlank()) return u
                }
            }
            return null
        }

        private fun JsonObject.str(key: String): String? {
            val el = get(key) ?: return null
            if (el.isJsonNull || !el.isJsonPrimitive) return null
            return runCatching { el.asString }.getOrNull()?.takeIf { it.isNotBlank() }
        }

        private fun JsonObject.longVal(key: String): Long? {
            val el = get(key) ?: return null
            if (el.isJsonNull || !el.isJsonPrimitive) return null
            return runCatching {
                val p = el.asJsonPrimitive
                if (p.isNumber) p.asLong else p.asString.trim().toLongOrNull()
            }.getOrNull()
        }

        private fun JsonObject.doubleVal(key: String): Double? {
            val el = get(key) ?: return null
            if (el.isJsonNull || !el.isJsonPrimitive) return null
            return runCatching { el.asDouble }.getOrNull()
        }

        private fun JsonObject.bool(key: String): Boolean {
            val el = get(key) ?: return false
            if (el.isJsonNull || !el.isJsonPrimitive) return false
            return runCatching { el.asBoolean }.getOrDefault(false)
        }

        private fun JsonObject.obj(key: String): JsonObject? {
            val el = get(key) ?: return null
            return if (el.isJsonObject) el.asJsonObject else null
        }

        private fun JsonObject.arr(key: String): JsonArray? {
            val el = get(key) ?: return null
            return if (el.isJsonArray) el.asJsonArray else null
        }
    }
}
