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
        ".instagram.com",
        ".giphy.com"
    )
    private val ALLOWED_MEDIA_EXACT = setOf(
        "cdninstagram.com",
        "fbcdn.net",
        "instagram.com",
        "giphy.com",
        "media.giphy.com",
        "i.giphy.com"
    )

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
