package com.instalogger.app.engine.gateway.providers

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.instalogger.app.engine.InstagramCommentItem
import com.instalogger.app.engine.InstagramHighlight
import com.instalogger.app.engine.InstagramHighlightItem
import com.instalogger.app.engine.InstagramPostItem
import com.instalogger.app.engine.InstagramProfileSnapshot
import com.instalogger.app.engine.InstagramUserSummary
import com.instalogger.app.engine.gateway.GatewayCallResult
import com.instalogger.app.engine.gateway.GatewayCallStatus
import com.instalogger.app.engine.gateway.GatewayKeySlot
import com.instalogger.app.engine.gateway.GatewayProviderId
import com.instalogger.app.engine.gateway.GatewayStoryMedia
import com.instalogger.app.engine.gateway.RelayGatewayClient
import com.instalogger.app.engine.gateway.RelayGatewayManager
import com.instalogger.app.util.TimestampNormalizer
import okhttp3.OkHttpClient

class ScraperApiProvider(
    override val providerId: GatewayProviderId = GatewayProviderId.SCRAPERAPI
) : GatewayProviderAdapter {
    private val gson = Gson()

    private fun post(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        endpoint: String,
        payload: Map<String, Any>,
        globalBaseUrl: String
    ): ProviderCallOutcome<JsonObject?> {
        val base = resolveBaseUrl(slot, globalBaseUrl)
        val url = "$base/$endpoint"
        val raw = ProviderHttpHelper.execute(
            client = client,
            method = "POST",
            url = url,
            expectedHost = ProviderHttpHelper.expectedHost(base),
            authHeaders = mapOf("Authorization" to "Bearer $apiKey"),
            jsonBody = gson.toJson(payload)
        )
        val parsed = ProviderHttpHelper.parseJson(raw.body)
        if (raw.networkError != null) {
            return ProviderHttpHelper.classifyFailure<JsonObject?>(raw, parsed, null)
        }
        if (raw.code !in 200..299) {
            val baseFail = ProviderHttpHelper.classifyFailure<JsonObject?>(raw, parsed, null)
            if (baseFail.status == GatewayCallStatus.API_ERROR && RelayGatewayClient.isNotFoundErrorText(baseFail.errorMessage)) {
                return baseFail.copy(status = GatewayCallStatus.NOT_FOUND, creditsUsed = 1)
            }
            return baseFail.copy(creditsUsed = if (raw.code == 404 || (raw.code in 400..499 && !baseFail.markQuotaExceeded && !baseFail.markInvalidKey && raw.code != 429)) 1 else 0)
        }
        if (parsed == null || !parsed.isJsonObject) {
            return ProviderCallOutcome(
                status = GatewayCallStatus.API_ERROR,
                data = null,
                httpCode = raw.code,
                latencyMs = raw.latencyMs,
                errorMessage = "Invalid JSON response from gateway",
                creditsUsed = 1
            )
        }
        val root = parsed.asJsonObject
        val explicitErr = root.get("error")?.takeIf { !it.isJsonNull }?.let { errEl ->
            if (errEl.isJsonPrimitive) runCatching { errEl.asString }.getOrNull()
            else if (errEl.isJsonObject) errEl.asJsonObject.jStr("message") ?: errEl.toString()
            else null
        }
        if (!explicitErr.isNullOrBlank()) {
            if (RelayGatewayManager.isQuotaExceededError(raw.code, explicitErr)) {
                return ProviderCallOutcome(
                    status = GatewayCallStatus.QUOTA_EXCEEDED,
                    data = null,
                    httpCode = raw.code,
                    latencyMs = raw.latencyMs,
                    errorMessage = explicitErr,
                    creditsUsed = 0,
                    markQuotaExceeded = true
                )
            }
            val isNf = RelayGatewayClient.isNotFoundErrorText(explicitErr)
            return ProviderCallOutcome(
                status = if (isNf) GatewayCallStatus.NOT_FOUND else GatewayCallStatus.API_ERROR,
                data = null,
                httpCode = raw.code,
                latencyMs = raw.latencyMs,
                errorMessage = explicitErr,
                creditsUsed = 1
            )
        }
        return ProviderCallOutcome(
            status = GatewayCallStatus.SUCCESS,
            data = root,
            httpCode = raw.code,
            latencyMs = raw.latencyMs,
            creditsUsed = 1
        )
    }

    private fun <T> adapt(
        rawOutcome: ProviderCallOutcome<JsonObject?>,
        emptyValue: T,
        parser: (JsonObject, Long, Int) -> GatewayCallResult<T>
    ): ProviderCallOutcome<T> {
        val root = rawOutcome.data
        if (rawOutcome.status != GatewayCallStatus.SUCCESS || root == null) {
            return ProviderCallOutcome(
                status = rawOutcome.status,
                data = emptyValue,
                httpCode = rawOutcome.httpCode,
                latencyMs = rawOutcome.latencyMs,
                errorMessage = rawOutcome.errorMessage,
                creditsUsed = rawOutcome.creditsUsed,
                markQuotaExceeded = rawOutcome.markQuotaExceeded,
                markInvalidKey = rawOutcome.markInvalidKey,
                retryAfterMs = rawOutcome.retryAfterMs
            )
        }
        val parsed = parser(root, rawOutcome.latencyMs, rawOutcome.httpCode)
        return ProviderCallOutcome(
            status = parsed.status,
            data = parsed.data,
            httpCode = parsed.httpCode,
            latencyMs = parsed.latencyMs,
            errorMessage = parsed.errorMessage,
            creditsUsed = rawOutcome.creditsUsed,
            hasNextPage = parsed.hasNextPage,
            nextCursor = parsed.nextCursor
        )
    }

    override fun fetchUserInfo(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<InstagramProfileSnapshot?> {
        val clean = RelayGatewayClient.sanitizeUsername(username)
        val raw = post(client, slot, apiKey, "userInfo", mapOf("username" to clean), globalBaseUrl)
        val root = raw.data
        if (raw.status != GatewayCallStatus.SUCCESS || root == null) {
            return ProviderCallOutcome(
                status = raw.status,
                data = null,
                httpCode = raw.httpCode,
                latencyMs = raw.latencyMs,
                errorMessage = raw.errorMessage,
                creditsUsed = raw.creditsUsed,
                markQuotaExceeded = raw.markQuotaExceeded,
                markInvalidKey = raw.markInvalidKey,
                retryAfterMs = raw.retryAfterMs
            )
        }
        if (RelayGatewayClient.looksLikeNotFoundPayload(root)) {
            return ProviderCallOutcome(
                status = GatewayCallStatus.NOT_FOUND,
                data = null,
                httpCode = raw.httpCode,
                latencyMs = raw.latencyMs,
                errorMessage = "Profile @$clean does not exist",
                creditsUsed = raw.creditsUsed
            )
        }
        val parsed = RelayGatewayClient.parseUserInfo(root, clean)
        return if (parsed != null) {
            ProviderCallOutcome(
                status = GatewayCallStatus.SUCCESS,
                data = parsed,
                httpCode = raw.httpCode,
                latencyMs = raw.latencyMs,
                creditsUsed = raw.creditsUsed
            )
        } else {
            ProviderCallOutcome(
                status = GatewayCallStatus.NOT_FOUND,
                data = null,
                httpCode = raw.httpCode,
                latencyMs = raw.latencyMs,
                errorMessage = "Profile payload missing user data",
                creditsUsed = raw.creditsUsed
            )
        }
    }

    override fun fetchStories(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<GatewayStoryMedia>> {
        val clean = RelayGatewayClient.sanitizeUsername(username)
        return adapt(
            post(client, slot, apiKey, "stories", mapOf("username" to clean), globalBaseUrl),
            emptyList()
        ) { root, lat, code -> RelayGatewayClient.parseStoriesEnvelope(root, lat, code) }
    }

    override fun fetchHighlights(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<InstagramHighlight>> {
        val clean = RelayGatewayClient.sanitizeUsername(username)
        return adapt(
            post(client, slot, apiKey, "highlights", mapOf("username" to clean), globalBaseUrl),
            emptyList()
        ) { root, lat, code -> RelayGatewayClient.parseHighlightsEnvelope(root, lat, code) }
    }

    override fun fetchHighlightStories(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        highlightId: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<InstagramHighlightItem>> {
        val normalizedId = RelayGatewayClient.normalizeHighlightId(highlightId)
        val raw = post(client, slot, apiKey, "highlightStories", mapOf("highlightId" to normalizedId), globalBaseUrl)
        return adapt(raw, emptyList()) { root, lat, code ->
            val st = RelayGatewayClient.parseStoriesEnvelope(root, lat, code)
            val mapped = st.data.map { item ->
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
            GatewayCallResult(st.status, mapped, st.hasNextPage, st.errorMessage, lat, code)
        }
    }

    override fun fetchPosts(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String,
        cursor: String?,
        limit: Int
    ): ProviderCallOutcome<List<InstagramPostItem>> {
        val clean = RelayGatewayClient.sanitizeUsername(username)
        val payload = LinkedHashMap<String, Any>()
        payload["username"] = clean
        if (!cursor.isNullOrBlank()) payload["endCursor"] = cursor
        return adapt(
            post(client, slot, apiKey, "posts", payload, globalBaseUrl),
            emptyList()
        ) { root, lat, code -> RelayGatewayClient.parsePostsEnvelope(root, lat, code) }
    }

    override fun fetchReels(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String,
        cursor: String?,
        limit: Int
    ): ProviderCallOutcome<List<InstagramPostItem>> {
        val clean = RelayGatewayClient.sanitizeUsername(username)
        val payload = LinkedHashMap<String, Any>()
        payload["username"] = clean
        if (!cursor.isNullOrBlank()) payload["endCursor"] = cursor
        return adapt(
            post(client, slot, apiKey, "reels", payload, globalBaseUrl),
            emptyList()
        ) { root, lat, code -> RelayGatewayClient.parsePostsEnvelope(root, lat, code) }
    }

    override fun fetchTaggedPosts(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String,
        cursor: String?,
        limit: Int
    ): ProviderCallOutcome<List<InstagramPostItem>> {
        val clean = RelayGatewayClient.sanitizeUsername(username)
        val payload = LinkedHashMap<String, Any>()
        payload["username"] = clean
        if (!cursor.isNullOrBlank()) payload["endCursor"] = cursor
        return adapt(
            post(client, slot, apiKey, "taggedPosts", payload, globalBaseUrl),
            emptyList()
        ) { root, lat, code -> RelayGatewayClient.parsePostsEnvelope(root, lat, code) }
    }

    override fun fetchFollowers(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<InstagramUserSummary>> {
        val clean = RelayGatewayClient.sanitizeUsername(username)
        return adapt(
            post(client, slot, apiKey, "followers", mapOf("username" to clean), globalBaseUrl),
            emptyList()
        ) { root, lat, code -> RelayGatewayClient.parseUsersEnvelope(root, lat, code) }
    }

    override fun fetchFollowings(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<InstagramUserSummary>> {
        val clean = RelayGatewayClient.sanitizeUsername(username)
        return adapt(
            post(client, slot, apiKey, "followings", mapOf("username" to clean), globalBaseUrl),
            emptyList()
        ) { root, lat, code -> RelayGatewayClient.parseUsersEnvelope(root, lat, code) }
    }

    override fun fetchComments(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        shortcode: String,
        globalBaseUrl: String,
        cursor: String?,
        limit: Int
    ): ProviderCallOutcome<List<InstagramCommentItem>> {
        val clean = shortcode.trim()
        val payload = LinkedHashMap<String, Any>()
        payload["shortcode"] = clean
        if (!cursor.isNullOrBlank()) payload["endCursor"] = cursor
        return adapt(
            post(client, slot, apiKey, "comments", payload, globalBaseUrl),
            emptyList()
        ) { root, lat, code -> RelayGatewayClient.parseCommentsEnvelope(root, lat, code) }
    }

    override fun fetchLikers(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        shortcode: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<InstagramUserSummary>> {
        val clean = shortcode.trim()
        return adapt(
            post(client, slot, apiKey, "likers", mapOf("shortcode" to clean), globalBaseUrl),
            emptyList()
        ) { root, lat, code -> RelayGatewayClient.parseUsersEnvelope(root, lat, code) }
    }
}
