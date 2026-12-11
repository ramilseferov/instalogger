package com.instalogger.app.engine.gateway.providers

import android.os.SystemClock
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.instalogger.app.engine.InstagramCommentItem
import com.instalogger.app.engine.InstagramHighlight
import com.instalogger.app.engine.InstagramHighlightItem
import com.instalogger.app.engine.InstagramPostItem
import com.instalogger.app.engine.InstagramProfileSnapshot
import com.instalogger.app.engine.InstagramUserSummary
import com.instalogger.app.engine.gateway.GatewayCallStatus
import com.instalogger.app.engine.gateway.GatewayKeySlot
import com.instalogger.app.engine.gateway.GatewayProviderId
import com.instalogger.app.engine.gateway.GatewayStoryMedia
import com.instalogger.app.engine.gateway.RelayGatewayManager
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

data class QuotaSyncSnapshot(
    val remaining: Int?,
    val used: Int?,
    val limit: Int?,
    val plan: String? = null
)

data class ProviderCallOutcome<T>(
    val status: GatewayCallStatus,
    val data: T,
    val httpCode: Int = 0,
    val latencyMs: Long = 0L,
    val errorMessage: String? = null,
    val creditsUsed: Int = 0,
    val remoteRemaining: Int? = null,
    val remoteUsed: Int? = null,
    val remoteLimit: Int? = null,
    val hasNextPage: Boolean = false,
    val nextCursor: String? = null,
    val markQuotaExceeded: Boolean = false,
    val markInvalidKey: Boolean = false,
    val zeroCredit: Boolean = false,
    val retryAfterMs: Long = 0L
)

interface GatewayProviderAdapter {
    val providerId: GatewayProviderId

    fun supports(capability: String): Boolean = providerId.capabilities.contains(capability)

    fun resolveBaseUrl(slot: GatewayKeySlot, globalBaseUrl: String): String {
        val custom = slot.baseUrl?.trim()?.trimEnd('/')
        if (!custom.isNullOrBlank() && RelayGatewayManager.validateBaseUrl(custom) == null) {
            return custom
        }
        if ((providerId == GatewayProviderId.SCRAPERAPI || providerId == GatewayProviderId.CUSTOM) &&
            globalBaseUrl.isNotBlank() && RelayGatewayManager.validateBaseUrl(globalBaseUrl) == null
        ) {
            return globalBaseUrl.trimEnd('/')
        }
        return providerId.defaultBaseUrl
    }

    fun fetchUserInfo(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<InstagramProfileSnapshot?> = unsupported(null, "profiles")

    fun fetchPosts(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String,
        cursor: String? = null,
        limit: Int = 0
    ): ProviderCallOutcome<List<InstagramPostItem>> = unsupported(emptyList(), "posts")

    fun fetchReels(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String,
        cursor: String? = null,
        limit: Int = 0
    ): ProviderCallOutcome<List<InstagramPostItem>> = unsupported(emptyList(), "reels")

    fun fetchStories(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<GatewayStoryMedia>> = unsupported(emptyList(), "stories")

    fun fetchHighlights(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<InstagramHighlight>> = unsupported(emptyList(), "highlights")

    fun fetchHighlightStories(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        highlightId: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<InstagramHighlightItem>> = unsupported(emptyList(), "highlight_items")

    fun fetchComments(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        shortcode: String,
        globalBaseUrl: String,
        cursor: String? = null,
        limit: Int = 0
    ): ProviderCallOutcome<List<InstagramCommentItem>> = unsupported(emptyList(), "comments")

    fun fetchTaggedPosts(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String,
        cursor: String? = null,
        limit: Int = 0
    ): ProviderCallOutcome<List<InstagramPostItem>> = unsupported(emptyList(), "tagged_posts")

    fun fetchFollowers(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<InstagramUserSummary>> = unsupported(emptyList(), "audience")

    fun fetchFollowings(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<InstagramUserSummary>> = unsupported(emptyList(), "audience")

    fun fetchLikers(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        shortcode: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<InstagramUserSummary>> = unsupported(emptyList(), "audience")

    fun syncQuota(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<QuotaSyncSnapshot?> = unsupported(null, "sync_quota")

    fun <T> unsupported(emptyValue: T, cap: String): ProviderCallOutcome<T> = ProviderCallOutcome(
        status = GatewayCallStatus.UNSUPPORTED,
        data = emptyValue,
        errorMessage = "Provider ${providerId.key} does not support $cap"
    )
}

internal data class HttpRawResult(
    val code: Int,
    val body: String,
    val headers: Map<String, String>,
    val latencyMs: Long,
    val networkError: String? = null
)

internal object ProviderHttpHelper {
    val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val ALLOWED_MEDIA_SUFFIXES = listOf(
        ".cdninstagram.com",
        ".fbcdn.net",
        ".fbsbx.com",
        ".instagram.com",
        ".giphy.com",
        ".tenor.com"
    )
    private val ALLOWED_MEDIA_EXACT = setOf(
        "cdninstagram.com",
        "fbcdn.net",
        "fbsbx.com",
        "instagram.com",
        "giphy.com",
        "media.giphy.com",
        "i.giphy.com",
        "tenor.com",
        "media.tenor.com"
    )

    private val GIPHY_ID_REGEX = Regex(
        """(?:giphy\.com/(?:gifs|media|embed|stickers)/.*?([A-Za-z0-9]{8,24})(?:[/?#]|$)|media\d*\.giphy\.com/media/(?:v1\.[^/]+/)?([A-Za-z0-9]{8,24})/)""",
        RegexOption.IGNORE_CASE
    )

    data class ExtractedGatewayMedia(
        val key: String?,
        val type: String?,
        val url: String?,
        val previewUrl: String?,
        val width: Int = 0,
        val height: Int = 0,
        val title: String? = null
    ) {
        val hasMedia: Boolean get() = !url.isNullOrBlank() || !previewUrl.isNullOrBlank()
    }

    fun isAllowedMediaUrl(raw: String?): Boolean {
        val candidate = raw?.trim().orEmpty()
        if (!candidate.startsWith("https://", ignoreCase = true)) return false
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return false
        if (!uri.userInfo.isNullOrBlank()) return false
        val host = uri.host?.lowercase(Locale.ROOT)?.trim('[', ']') ?: return false
        if (host in ALLOWED_MEDIA_EXACT) return true
        return ALLOWED_MEDIA_SUFFIXES.any { host.endsWith(it) }
    }

    fun sanitizeMediaUrl(raw: String?): String =
        if (isAllowedMediaUrl(raw)) raw!!.trim() else ""

    fun extractGiphyId(raw: String?): String? {
        val candidate = raw?.trim().orEmpty()
        if (candidate.isBlank()) return null
        // Pure alphanumeric Giphy ID
        if (candidate.matches(Regex("^[A-Za-z0-9]{8,24}$"))) return candidate
        val match = GIPHY_ID_REGEX.find(candidate) ?: return null
        val extracted = match.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: return null
        return extracted.substringAfterLast('-').takeIf { it.length in 8..24 && it.all(Char::isLetterOrDigit) }
    }

    /**
     * Normalizes Giphy HTML page URLs (`https://giphy.com/gifs/slug-AbCd1234`) into direct
     * loadable image URLs (`https://media.giphy.com/media/AbCd1234/giphy.gif`) while preserving
     * direct CDN URLs (media.giphy.com, cdninstagram.com, fbcdn.net, fbsbx.com, tenor.com).
     */
    fun normalizeCommentMediaUrl(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) return ""
        val sanitized = sanitizeMediaUrl(trimmed)
        if (sanitized.isBlank()) return ""
        val lower = sanitized.lowercase(Locale.ROOT)
        val isGiphyHtmlPage = (lower.contains("://giphy.com/") || lower.contains("://www.giphy.com/")) &&
            !lower.endsWith(".gif") && !lower.endsWith(".webp") && !lower.endsWith(".mp4")
        if (isGiphyHtmlPage) {
            val giphyId = extractGiphyId(sanitized)
            if (!giphyId.isNullOrBlank()) {
                return "https://media.giphy.com/media/$giphyId/giphy.gif"
            }
        }
        return sanitized
    }

    fun extractCommentAvatarUrl(comment: JsonObject, author: JsonObject? = null): String? {
        val candidates = listOf(
            comment.jStr("ownerProfilePicUrl"),
            comment.jStr("ownerProfilePicUrlHD"),
            comment.jStr("owner_profile_pic_url"),
            comment.jStr("ownerAvatarUrl"),
            comment.jStr("owner_avatar_url"),
            comment.jStr("authorAvatarUrl"),
            comment.jStr("author_avatar_url"),
            comment.jStr("profilePicUrl"),
            comment.jStr("profilePicUrlHD"),
            comment.jStr("profile_pic_url"),
            comment.jStr("avatarUrl"),
            comment.jStr("avatar_url"),
            author?.jStr("profilePicUrlHD"),
            author?.jStr("profilePicUrl"),
            author?.jStr("profile_pic_url_hd"),
            author?.jStr("profile_pic_url"),
            author?.jStr("avatarUrl"),
            author?.jStr("avatar_url"),
            author?.jStr("profile_picture")
        )
        for (raw in candidates) {
            val clean = sanitizeMediaUrl(raw)
            if (clean.isNotBlank()) return clean
        }
        return null
    }

    fun extractCommentMedia(comment: JsonObject): ExtractedGatewayMedia {
        var remoteUrl: String? = null
        var previewUrl: String? = null
        var mediaType: String? = null
        var width = (comment.jLong("gifWidth") ?: comment.jLong("mediaWidth") ?: 0L).toInt().coerceAtLeast(0)
        var height = (comment.jLong("gifHeight") ?: comment.jLong("mediaHeight") ?: 0L).toInt().coerceAtLeast(0)
        var title = comment.jStr("gifTitle") ?: comment.jStr("mediaTitle")
        var giphyId = comment.jStr("gif_media_id")
            ?: comment.jStr("gifMediaId")
            ?: comment.jStr("gifId")
            ?: comment.jStr("gif_id")
            ?: comment.jStr("giphyId")
            ?: comment.jStr("giphy_id")

        fun acceptUrl(raw: String?, typeHint: String? = null) {
            val norm = normalizeCommentMediaUrl(raw)
            if (norm.isBlank()) return
            if (remoteUrl.isNullOrBlank()) {
                remoteUrl = norm
                if (mediaType == null) {
                    mediaType = typeHint ?: when {
                        norm.contains("giphy.com", ignoreCase = true) || norm.contains("tenor.com", ignoreCase = true) ||
                            norm.contains(".gif", ignoreCase = true) -> "gif"
                        norm.contains("fbsbx.com", ignoreCase = true) -> "sticker"
                        else -> "image"
                    }
                }
            }
            if (giphyId.isNullOrBlank() && norm.contains("giphy.com", ignoreCase = true)) {
                giphyId = extractGiphyId(norm)
            }
        }

        fun acceptPreview(raw: String?) {
            val norm = normalizeCommentMediaUrl(raw)
            if (norm.isNotBlank() && previewUrl.isNullOrBlank()) {
                previewUrl = norm
            }
        }

        // 1) Top-level string fields across Apify / Extracto / HasData / ApiSh / ScraperAPI
        for (k in listOf("gifUrl", "gif_url", "giphyUrl", "giphy_url", "stickerUrl", "sticker_url", "mediaUrl", "media_url", "attachmentUrl", "attachment_url")) {
            val v = comment.jStr(k)
            if (!v.isNullOrBlank()) {
                val hint = if (k.contains("sticker", ignoreCase = true)) "sticker" else if (k.contains("gif", ignoreCase = true)) "gif" else null
                acceptUrl(v, hint)
            }
        }
        for (k in listOf("gifPreviewUrl", "gif_preview_url", "mediaPreviewUrl", "media_preview_url", "thumbnailUrl", "thumbnail_url")) {
            acceptPreview(comment.jStr(k))
        }

        // 2) Nested media / giphy / sticker objects
        fun inspectMediaObj(obj: JsonObject?, typeHint: String? = null) {
            if (obj == null) return
            if (giphyId.isNullOrBlank()) {
                giphyId = obj.jStr("id") ?: obj.jStr("gif_media_id") ?: obj.jStr("gifId")
            }
            if (title.isNullOrBlank()) {
                title = obj.jStr("title") ?: obj.jStr("alt_text") ?: obj.jStr("accessibility_caption")
            }
            val images = obj.jObj("images")
            if (images != null) {
                for (variant in listOf("fixed_height", "fixed_width", "downsized", "original", "downsized_medium")) {
                    val vObj = images.jObj(variant) ?: continue
                    val u = vObj.jStr("url") ?: vObj.jStr("webp")
                    if (!u.isNullOrBlank()) {
                        acceptUrl(u, typeHint ?: "gif")
                        if (width <= 0) width = (vObj.jLong("width") ?: 0L).toInt().coerceAtLeast(0)
                        if (height <= 0) height = (vObj.jLong("height") ?: 0L).toInt().coerceAtLeast(0)
                        break
                    }
                }
                for (still in listOf("fixed_height_still", "fixed_width_still", "downsized_still", "original_still", "480w_still")) {
                    val sObj = images.jObj(still) ?: continue
                    acceptPreview(sObj.jStr("url"))
                }
            }
            for (k in listOf("gifUrl", "gif_url", "giphyUrl", "giphy_url", "url", "image_url", "display_url", "sticker_url", "media_url")) {
                acceptUrl(obj.jStr(k), typeHint)
            }
            for (k in listOf("preview_url", "previewUrl", "still_url", "thumbnail_url", "thumbnailUrl")) {
                acceptPreview(obj.jStr(k))
            }
            val candidates = obj.jObj("image_versions2")?.jArr("candidates")
            if (candidates != null && candidates.size() > 0) {
                val first = candidates[0]?.takeIf { it.isJsonObject }?.asJsonObject
                if (first != null) {
                    acceptUrl(first.jStr("url"), typeHint ?: "image")
                    if (width <= 0) width = (first.jLong("width") ?: 0L).toInt().coerceAtLeast(0)
                    if (height <= 0) height = (first.jLong("height") ?: 0L).toInt().coerceAtLeast(0)
                }
            }
            if (width <= 0) width = (obj.jLong("width") ?: 0L).toInt().coerceAtLeast(0)
            if (height <= 0) height = (obj.jLong("height") ?: 0L).toInt().coerceAtLeast(0)
        }

        inspectMediaObj(comment.jObj("giphy_media_info") ?: comment.jObj("giphyMediaInfo"), "gif")
        inspectMediaObj(comment.jObj("giphy_media") ?: comment.jObj("giphyMedia"), "gif")
        inspectMediaObj(comment.jObj("gif") ?: comment.jObj("gifInfo"), "gif")
        inspectMediaObj(comment.jObj("sticker") ?: comment.jObj("sticker_info"), "sticker")
        inspectMediaObj(comment.jObj("media") ?: comment.jObj("comment_media") ?: comment.jObj("media_info") ?: comment.jObj("attachment"), null)

        // 3) Synthesize canonical Giphy CDN URL if we only received a gif_media_id
        val cleanGiphyId = extractGiphyId(giphyId)
        val explicitGiphyId = giphyId?.trim()?.takeIf { it.matches(Regex("^[A-Za-z0-9_-]{1,32}$")) }
        val effectiveGiphyId = cleanGiphyId ?: explicitGiphyId
        if (remoteUrl.isNullOrBlank() && !cleanGiphyId.isNullOrBlank()) {
            remoteUrl = "https://media.giphy.com/media/$cleanGiphyId/giphy.gif"
            mediaType = "gif"
        }
        if (previewUrl.isNullOrBlank()) {
            previewUrl = if (!cleanGiphyId.isNullOrBlank()) {
                "https://media.giphy.com/media/$cleanGiphyId/200_s.gif"
            } else {
                remoteUrl
            }
        }

        val finalUrl = remoteUrl
        val key = when {
            !effectiveGiphyId.isNullOrBlank() -> "gif_$effectiveGiphyId"
            !finalUrl.isNullOrBlank() -> "${mediaType ?: "media"}_${sha256Short(finalUrl)}"
            else -> null
        }
        return ExtractedGatewayMedia(
            key = key,
            type = if (finalUrl != null) (mediaType ?: "gif") else null,
            url = finalUrl,
            previewUrl = previewUrl,
            width = width,
            height = height,
            title = title
        )
    }

    fun expectedHost(baseUrl: String): String =
        runCatching { URI(baseUrl).host?.lowercase(Locale.ROOT).orEmpty() }.getOrDefault("")

    fun deterministicIdempotencyKey(vararg parts: String): String {
        val bucket = (System.currentTimeMillis() / 1000L) / 300L
        val raw = (parts.toList() + bucket.toString()).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    fun execute(
        client: OkHttpClient,
        method: String,
        url: String,
        expectedHost: String,
        authHeaders: Map<String, String>,
        queryParams: Map<String, String> = emptyMap(),
        jsonBody: String? = null,
        extraHeaders: Map<String, String> = emptyMap()
    ): HttpRawResult {
        val validationError = RelayGatewayManager.validateBaseUrl(url)
        if (validationError != null) {
            return HttpRawResult(0, "", emptyMap(), 0L, validationError)
        }
        val parsedUrl = url.toHttpUrlOrNull()
            ?: return HttpRawResult(0, "", emptyMap(), 0L, "Invalid URL")
        if (expectedHost.isNotBlank() && !parsedUrl.host.equals(expectedHost, ignoreCase = true)) {
            return HttpRawResult(0, "", emptyMap(), 0L, "Host pin mismatch: refusing to send credentials")
        }

        val urlBuilder = parsedUrl.newBuilder()
        for ((k, v) in queryParams) {
            if (v.isNotBlank()) urlBuilder.addQueryParameter(k, v)
        }
        val finalUrl = urlBuilder.build()

        val reqBuilder = Request.Builder()
            .url(finalUrl)
            .header("Accept", "application/json")
            .header("User-Agent", "InstaLogger-Gateway/3.0")
        for ((k, v) in extraHeaders) {
            if (k.isNotBlank() && v.isNotBlank()) reqBuilder.header(k, v)
        }
        for ((k, v) in authHeaders) {
            if (k.isNotBlank() && v.isNotBlank()) reqBuilder.header(k, v)
        }
        when (method.uppercase(Locale.ROOT)) {
            "POST" -> reqBuilder.post((jsonBody ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            else -> reqBuilder.get()
        }

        val started = SystemClock.elapsedRealtime()
        return try {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val latency = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
                val code = resp.code
                val hdrs = LinkedHashMap<String, String>()
                for (name in resp.headers.names()) {
                    hdrs[name.lowercase(Locale.ROOT)] = resp.headers[name].orEmpty()
                }
                if (code in 300..399) {
                    return HttpRawResult(code, "", hdrs, latency, "Redirects are blocked for credential safety")
                }
                val rawBody = resp.body?.string().orEmpty()
                HttpRawResult(code, rawBody, hdrs, latency, null)
            }
        } catch (ioe: IOException) {
            val latency = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
            HttpRawResult(0, "", emptyMap(), latency, ioe.message?.take(160) ?: "Network error")
        } catch (ex: Exception) {
            val latency = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
            HttpRawResult(0, "", emptyMap(), latency, ex.message?.take(160) ?: "Unexpected gateway error")
        }
    }

    fun parseJson(raw: String): JsonElement? {
        val t = raw.trim()
        if (t.isEmpty() || (!t.startsWith("{") && !t.startsWith("["))) return null
        return runCatching { JsonParser.parseString(t) }.getOrNull()
    }

    fun extractError(el: JsonElement?, fallback: String, rawBody: String = ""): String {
        var primary: String? = null
        var validationDetail: String? = null
        if (el != null && el.isJsonObject) {
            val o = el.asJsonObject
            for (k in listOf("message", "error", "detail", "errorDescription")) {
                val child = o.get(k) ?: continue
                if (child.isJsonPrimitive) {
                    val s = runCatching { child.asString }.getOrNull()?.trim()
                    if (!s.isNullOrBlank()) {
                        primary = s
                        break
                    }
                } else if (child.isJsonObject) {
                    val co = child.asJsonObject
                    for (ik in listOf("message", "detail", "type")) {
                        val ic = co.get(ik)
                        if (ic != null && ic.isJsonPrimitive) {
                            val s = runCatching { ic.asString }.getOrNull()?.trim()
                            if (!s.isNullOrBlank()) {
                                primary = s
                                break
                            }
                        }
                    }
                    if (primary != null) break
                }
            }
            val errorsObj = o.get("errors")?.takeIf { it.isJsonObject }?.asJsonObject
            if (errorsObj != null) {
                for ((field, v) in errorsObj.entrySet()) {
                    val firstMsg = when {
                        v.isJsonArray && v.asJsonArray.size() > 0 && v.asJsonArray[0].isJsonPrimitive ->
                            runCatching { v.asJsonArray[0].asString }.getOrNull()?.trim()
                        v.isJsonPrimitive -> runCatching { v.asString }.getOrNull()?.trim()
                        else -> null
                    }
                    if (!firstMsg.isNullOrBlank()) {
                        validationDetail = "$field: $firstMsg"
                        break
                    }
                }
            }
        }
        val assembled = when {
            !primary.isNullOrBlank() && !validationDetail.isNullOrBlank() && !primary!!.contains(validationDetail!!, ignoreCase = true) ->
                "$primary ($validationDetail)"
            !primary.isNullOrBlank() -> primary!!
            !validationDetail.isNullOrBlank() -> validationDetail!!
            rawBody.isNotBlank() -> {
                val snippet = rawBody.replace(Regex("\\s+"), " ").trim().take(160)
                if (snippet.isNotBlank()) "$fallback — $snippet" else fallback
            }
            else -> fallback
        }
        return com.instalogger.app.engine.media.LogSanitizer.redact(assembled).take(220)
    }

    fun parseRetryAfterMs(headers: Map<String, String>, defaultMs: Long = 15_000L): Long {
        val raw = headers["retry-after"]?.trim() ?: return defaultMs
        val sec = raw.toLongOrNull() ?: return defaultMs
        return (sec * 1000L).coerceIn(5_000L, 60_000L)
    }

    fun <T> classifyFailure(
        raw: HttpRawResult,
        parsed: JsonElement?,
        emptyValue: T,
        zeroCredit: Boolean = false
    ): ProviderCallOutcome<T> {
        if (raw.networkError != null) {
            return ProviderCallOutcome(
                status = GatewayCallStatus.NETWORK_ERROR,
                data = emptyValue,
                httpCode = raw.code,
                latencyMs = raw.latencyMs,
                errorMessage = com.instalogger.app.engine.media.LogSanitizer.redact(raw.networkError).take(200),
                creditsUsed = 0,
                zeroCredit = zeroCredit
            )
        }
        val msg = extractError(parsed, "HTTP ${raw.code} from gateway", raw.body)
        if (raw.code == 402 || (raw.code in listOf(400, 403, 429) && RelayGatewayManager.isQuotaExceededError(raw.code, msg))) {
            return ProviderCallOutcome(
                status = GatewayCallStatus.QUOTA_EXCEEDED,
                data = emptyValue,
                httpCode = raw.code,
                latencyMs = raw.latencyMs,
                errorMessage = msg,
                creditsUsed = 0,
                markQuotaExceeded = true,
                zeroCredit = zeroCredit
            )
        }
        if (raw.code == 401 || raw.code == 403) {
            return ProviderCallOutcome(
                status = GatewayCallStatus.AUTH_ERROR,
                data = emptyValue,
                httpCode = raw.code,
                latencyMs = raw.latencyMs,
                errorMessage = msg,
                creditsUsed = 0,
                markInvalidKey = true,
                zeroCredit = zeroCredit
            )
        }
        if (raw.code == 429) {
            return ProviderCallOutcome(
                status = GatewayCallStatus.RATE_LIMITED,
                data = emptyValue,
                httpCode = raw.code,
                latencyMs = raw.latencyMs,
                errorMessage = msg,
                creditsUsed = 0,
                zeroCredit = zeroCredit,
                retryAfterMs = parseRetryAfterMs(raw.headers)
            )
        }
        if (raw.code == 404) {
            return ProviderCallOutcome(
                status = GatewayCallStatus.NOT_FOUND,
                data = emptyValue,
                httpCode = raw.code,
                latencyMs = raw.latencyMs,
                errorMessage = msg,
                creditsUsed = 0,
                zeroCredit = zeroCredit
            )
        }
        return ProviderCallOutcome(
            status = GatewayCallStatus.API_ERROR,
            data = emptyValue,
            httpCode = raw.code,
            latencyMs = raw.latencyMs,
            errorMessage = msg,
            creditsUsed = 0,
            zeroCredit = zeroCredit
        )
    }
}

internal fun JsonObject.jStr(key: String): String? {
    val el = get(key) ?: return null
    if (el.isJsonNull || !el.isJsonPrimitive) return null
    return runCatching { el.asString }.getOrNull()?.takeIf { it.isNotBlank() }
}

internal fun JsonObject.jLong(key: String): Long? {
    val el = get(key) ?: return null
    if (el.isJsonNull || !el.isJsonPrimitive) return null
    return runCatching {
        val p = el.asJsonPrimitive
        if (p.isNumber) p.asLong else p.asString.trim().toDoubleOrNull()?.toLong()
    }.getOrNull()
}

internal fun JsonObject.jDouble(key: String): Double? {
    val el = get(key) ?: return null
    if (el.isJsonNull || !el.isJsonPrimitive) return null
    return runCatching { el.asDouble }.getOrNull()
}

internal fun JsonObject.jBool(key: String): Boolean {
    val el = get(key) ?: return false
    if (el.isJsonNull || !el.isJsonPrimitive) return false
    return runCatching { el.asBoolean }.getOrDefault(false)
}

internal fun JsonObject.jObj(key: String): JsonObject? {
    val el = get(key) ?: return null
    return if (el.isJsonObject) el.asJsonObject else null
}

internal fun JsonObject.jArr(key: String): JsonArray? {
    val el = get(key) ?: return null
    return if (el.isJsonArray) el.asJsonArray else null
}
