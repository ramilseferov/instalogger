package com.instalogger.app.engine.gateway

import android.os.SystemClock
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
import com.instalogger.app.engine.gateway.providers.ApiShProvider
import com.instalogger.app.engine.gateway.providers.ApifyProvider
import com.instalogger.app.engine.gateway.providers.ExtractoProvider
import com.instalogger.app.engine.gateway.providers.GatewayProviderAdapter
import com.instalogger.app.engine.gateway.providers.HasDataProvider
import com.instalogger.app.engine.gateway.providers.ProviderCallOutcome
import com.instalogger.app.engine.gateway.providers.ScraperApiProvider
import okhttp3.OkHttpClient
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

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
    val sampleUsername: String? = null,
    val provider: GatewayProviderId? = null,
    val zeroCredit: Boolean = false,
    val remoteRemaining: Int? = null
)

data class GatewayQuotaSyncItem(
    val keyId: String,
    val provider: GatewayProviderId,
    val ok: Boolean,
    val skipped: Boolean,
    val remaining: Int? = null,
    val used: Int? = null,
    val limit: Int? = null,
    val message: String
)

/**
 * Multi-provider HTTPS Cloud API Gateway client for public Instagram data.
 * Routes each capability to the best configured provider adapter with host-pinned credentials,
 * redirects disabled, automatic cross-provider failover, and 0-credit quota synchronization.
 */
class RelayGatewayClient(
    val manager: RelayGatewayManager,
    httpClient: OkHttpClient? = null
) {
    private val paceLock = Any()

    private val adapters: Map<GatewayProviderId, GatewayProviderAdapter> = mapOf(
        GatewayProviderId.APISH to ApiShProvider(),
        GatewayProviderId.EXTRACTO to ExtractoProvider(),
        GatewayProviderId.HASDATA to HasDataProvider(),
        GatewayProviderId.APIFY to ApifyProvider(),
        GatewayProviderId.SCRAPERAPI to ScraperApiProvider(GatewayProviderId.SCRAPERAPI),
        GatewayProviderId.CUSTOM to ScraperApiProvider(GatewayProviderId.CUSTOM)
    )

    private fun adapterFor(provider: GatewayProviderId): GatewayProviderAdapter =
        adapters[provider] ?: adapters.getValue(GatewayProviderId.SCRAPERAPI)

    fun getConfiguredHost(): String? {
        return runCatching {
            val base = manager.state.value.baseUrl.trim()
            if (base.isBlank()) null else java.net.URI(base).host?.lowercase(Locale.ROOT)
        }.getOrNull()
    }

    // Short-TTL in-memory response cache to prevent accidental double-billing of API key credits
    private data class CachedGatewayResult(val storedAtMs: Long, val result: GatewayCallResult<*>)
    private val responseCache = ConcurrentHashMap<String, CachedGatewayResult>()

    @Volatile
    private var lastRequestAtMs: Long = 0L

    private val client: OkHttpClient = httpClient ?: com.instalogger.app.engine.network.NetworkTransportFactory.buildOrFallback(
        category = com.instalogger.app.engine.network.TrafficCategory.GATEWAY_AND_UPDATES,
        connectTimeoutSeconds = 20,
        readTimeoutSeconds = 120,
        writeTimeoutSeconds = 20,
        followRedirects = false
    ).build()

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
        if (res.status == GatewayCallStatus.SUCCESS || res.status == GatewayCallStatus.EMPTY ||
            res.status == GatewayCallStatus.PARTIAL || res.status == GatewayCallStatus.NOT_FOUND
        ) {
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
        return executeRouted(
            capability = "profiles",
            endpointTag = "userInfo",
            cacheKey = if (bypassCache) null else "userInfo:$clean",
            ttlMs = USER_INFO_CACHE_TTL_MS,
            emptyValue = null
        ) { adapter, slot, apiKey, globalBase ->
            adapter.fetchUserInfo(client, slot, apiKey, clean, globalBase)
        }
    }

    fun fetchStories(username: String, bypassCache: Boolean = false): GatewayCallResult<List<GatewayStoryMedia>> {
        val clean = sanitizeUsername(username)
        return executeRouted(
            capability = "stories",
            endpointTag = "stories",
            cacheKey = if (bypassCache) null else "stories:$clean",
            ttlMs = STORIES_CACHE_TTL_MS,
            emptyValue = emptyList()
        ) { adapter, slot, apiKey, globalBase ->
            adapter.fetchStories(client, slot, apiKey, clean, globalBase)
        }
    }

    fun fetchHighlights(username: String, bypassCache: Boolean = false): GatewayCallResult<List<InstagramHighlight>> {
        val clean = sanitizeUsername(username)
        return executeRouted(
            capability = "highlights",
            endpointTag = "highlights",
            cacheKey = if (bypassCache) null else "highlights:$clean",
            ttlMs = HIGHLIGHTS_CACHE_TTL_MS,
            emptyValue = emptyList()
        ) { adapter, slot, apiKey, globalBase ->
            adapter.fetchHighlights(client, slot, apiKey, clean, globalBase)
        }
    }

    fun fetchHighlightStories(highlightId: String, bypassCache: Boolean = false): GatewayCallResult<List<InstagramHighlightItem>> {
        val normalizedId = normalizeHighlightId(highlightId)
        return executeRouted(
            capability = "highlight_items",
            endpointTag = "highlightStories",
            cacheKey = if (bypassCache) null else "highlightStories:$normalizedId",
            ttlMs = HIGHLIGHT_ITEMS_CACHE_TTL_MS,
            emptyValue = emptyList()
        ) { adapter, slot, apiKey, globalBase ->
            adapter.fetchHighlightStories(client, slot, apiKey, normalizedId, globalBase)
        }
    }

    fun fetchPosts(username: String, bypassCache: Boolean = false): GatewayCallResult<List<InstagramPostItem>> {
        val clean = sanitizeUsername(username)
        return executeRouted(
            capability = "posts",
            endpointTag = "posts",
            cacheKey = if (bypassCache) null else "posts:$clean",
            ttlMs = POSTS_CACHE_TTL_MS,
            emptyValue = emptyList()
        ) { adapter, slot, apiKey, globalBase ->
            adapter.fetchPosts(client, slot, apiKey, clean, globalBase)
        }
    }

    fun fetchReels(username: String, bypassCache: Boolean = false): GatewayCallResult<List<InstagramPostItem>> {
        val clean = sanitizeUsername(username)
        return executeRouted(
            capability = "reels",
            endpointTag = "reels",
            cacheKey = if (bypassCache) null else "reels:$clean",
            ttlMs = POSTS_CACHE_TTL_MS,
            emptyValue = emptyList()
        ) { adapter, slot, apiKey, globalBase ->
            adapter.fetchReels(client, slot, apiKey, clean, globalBase)
        }
    }

    fun fetchTaggedPosts(username: String): GatewayCallResult<List<InstagramPostItem>> {
        val clean = sanitizeUsername(username)
        return executeRouted(
            capability = "tagged_posts",
            endpointTag = "taggedPosts",
            cacheKey = "taggedPosts:$clean",
            ttlMs = POSTS_CACHE_TTL_MS,
            emptyValue = emptyList()
        ) { adapter, slot, apiKey, globalBase ->
            adapter.fetchTaggedPosts(client, slot, apiKey, clean, globalBase)
        }
    }

    fun fetchFollowers(username: String): GatewayCallResult<List<InstagramUserSummary>> {
        val clean = sanitizeUsername(username)
        return executeRouted(
            capability = "audience",
            endpointTag = "followers",
            cacheKey = null,
            ttlMs = 0L,
            emptyValue = emptyList()
        ) { adapter, slot, apiKey, globalBase ->
            adapter.fetchFollowers(client, slot, apiKey, clean, globalBase)
        }
    }

    fun fetchFollowings(username: String): GatewayCallResult<List<InstagramUserSummary>> {
        val clean = sanitizeUsername(username)
        return executeRouted(
            capability = "audience",
            endpointTag = "followings",
            cacheKey = null,
            ttlMs = 0L,
            emptyValue = emptyList()
        ) { adapter, slot, apiKey, globalBase ->
            adapter.fetchFollowings(client, slot, apiKey, clean, globalBase)
        }
    }

    fun fetchComments(shortcode: String): GatewayCallResult<List<InstagramCommentItem>> {
        val clean = shortcode.trim()
        if (clean.isEmpty()) {
            return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Empty shortcode")
        }
        return executeRouted(
            capability = "comments",
            endpointTag = "comments",
            cacheKey = "comments:$clean",
            ttlMs = HIGHLIGHT_ITEMS_CACHE_TTL_MS,
            emptyValue = emptyList()
        ) { adapter, slot, apiKey, globalBase ->
            adapter.fetchComments(client, slot, apiKey, clean, globalBase)
        }
    }

    fun fetchLikers(shortcode: String): GatewayCallResult<List<InstagramUserSummary>> {
        val clean = shortcode.trim()
        if (clean.isEmpty()) {
            return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Empty shortcode")
        }
        return executeRouted(
            capability = "audience",
            endpointTag = "likers",
            cacheKey = null,
            ttlMs = 0L,
            emptyValue = emptyList()
        ) { adapter, slot, apiKey, globalBase ->
            adapter.fetchLikers(client, slot, apiKey, clean, globalBase)
        }
    }

    fun syncQuotas(keyId: String? = null): List<GatewayQuotaSyncItem> {
        val state = manager.state.value
        val globalBase = state.baseUrl
        val candidates = manager.selectCandidateKeys(preferredKeyId = keyId, includeInactiveFallback = true)
        val results = mutableListOf<GatewayQuotaSyncItem>()

        for ((slot, apiKey) in candidates) {
            if (!slot.provider.supportsZeroCreditSync) {
                results.add(
                    GatewayQuotaSyncItem(
                        keyId = slot.id,
                        provider = slot.provider,
                        ok = false,
                        skipped = true,
                        remaining = slot.remoteRemaining,
                        used = slot.monthlyUsed,
                        limit = slot.monthlyLimit,
                        message = "Local counter only"
                    )
                )
                continue
            }
            val adapter = adapterFor(slot.provider)
            val outcome = adapter.syncQuota(client, slot, apiKey, globalBase)
            if (outcome.status == GatewayCallStatus.SUCCESS && outcome.data != null) {
                val snap = outcome.data
                manager.updateKeyQuotaSync(
                    keyId = slot.id,
                    remoteRemaining = snap.remaining,
                    remoteUsed = snap.used,
                    remoteLimit = snap.limit,
                    latencyMs = outcome.latencyMs
                )
                results.add(
                    GatewayQuotaSyncItem(
                        keyId = slot.id,
                        provider = slot.provider,
                        ok = true,
                        skipped = false,
                        remaining = snap.remaining,
                        used = snap.used,
                        limit = snap.limit,
                        message = "Synced (0 credits)"
                    )
                )
            } else {
                if (outcome.markInvalidKey) {
                    manager.recordKeyOutcome(
                        keyId = slot.id,
                        status = "auth_error",
                        latencyMs = outcome.latencyMs,
                        errorMessage = outcome.errorMessage,
                        countUsage = false,
                        markInvalidKey = true
                    )
                }
                results.add(
                    GatewayQuotaSyncItem(
                        keyId = slot.id,
                        provider = slot.provider,
                        ok = false,
                        skipped = false,
                        message = outcome.errorMessage ?: outcome.status.name
                    )
                )
            }
        }
        return results
    }

    fun testConnection(probeUsername: String = "instagram", liveProbe: Boolean = false): GatewayTestReport {
        val candidates = manager.selectCandidateKeys(includeInactiveFallback = false)
        if (candidates.isEmpty()) {
            val st = manager.state.value
            val msg = when {
                !st.hasKey -> "API key is not configured"
                st.exhaustedKeyCount > 0 -> "All configured API keys have reached their monthly quota"
                st.invalidKeyCount > 0 -> "All configured API keys are invalid"
                else -> "No active API keys available"
            }
            return GatewayTestReport(
                ok = false,
                status = if (st.exhaustedKeyCount > 0) GatewayCallStatus.RATE_LIMITED else GatewayCallStatus.AUTH_ERROR,
                latencyMs = 0L,
                httpCode = 0,
                message = msg
            )
        }
        return testKey(candidates.first().first.id, probeUsername, liveProbe)
    }

    fun testKey(keyId: String, probeUsername: String = "instagram", liveProbe: Boolean = false): GatewayTestReport {
        val candidates = manager.selectCandidateKeys(preferredKeyId = keyId, includeInactiveFallback = true)
        val pair = candidates.firstOrNull()
            ?: return GatewayTestReport(
                ok = false,
                status = GatewayCallStatus.AUTH_ERROR,
                latencyMs = 0L,
                httpCode = 0,
                message = "API key not found"
            )
        val (slot, apiKey) = pair
        val adapter = adapterFor(slot.provider)
        val globalBase = manager.state.value.baseUrl

        if (!liveProbe && slot.provider.supportsZeroCreditSync) {
            val sync = adapter.syncQuota(client, slot, apiKey, globalBase)
            val ok = sync.status == GatewayCallStatus.SUCCESS
            if (ok && sync.data != null) {
                manager.updateKeyQuotaSync(
                    keyId = slot.id,
                    remoteRemaining = sync.data.remaining,
                    remoteUsed = sync.data.used,
                    remoteLimit = sync.data.limit,
                    latencyMs = sync.latencyMs
                )
            } else {
                manager.recordKeyOutcome(
                    keyId = slot.id,
                    status = if (sync.markInvalidKey) "auth_error" else "error",
                    latencyMs = sync.latencyMs,
                    errorMessage = sync.errorMessage,
                    countUsage = false,
                    markInvalidKey = sync.markInvalidKey
                )
            }
            val remNote = sync.remoteRemaining?.let { " · $it remaining" }.orEmpty()
            return GatewayTestReport(
                ok = ok,
                status = sync.status,
                latencyMs = sync.latencyMs,
                httpCode = sync.httpCode,
                message = if (ok) "${slot.provider.displayName} verified (0 cr$remNote)" else (sync.errorMessage ?: "Verification failed"),
                provider = slot.provider,
                zeroCredit = true,
                remoteRemaining = sync.remoteRemaining
            )
        }

        val clean = sanitizeUsername(probeUsername.ifBlank { "instagram" })
        val res = executeRouted(
            capability = "profiles",
            endpointTag = "userInfo",
            cacheKey = null,
            ttlMs = 0L,
            emptyValue = null,
            preferredKeyId = keyId
        ) { ad, sl, key, base ->
            ad.fetchUserInfo(client, sl, key, clean, base)
        }
        val ok = res.status == GatewayCallStatus.SUCCESS && res.data != null
        val msg = when {
            ok -> "Connected via ${slot.provider.displayName} (@${res.data!!.username})"
            res.status == GatewayCallStatus.AUTH_ERROR -> res.errorMessage ?: "Invalid or unauthorized API key"
            res.status == GatewayCallStatus.RATE_LIMITED -> res.errorMessage ?: "Rate limit or monthly quota reached"
            else -> res.errorMessage ?: "Connection check failed (${res.status.name})"
        }
        return GatewayTestReport(
            ok = ok,
            status = res.status,
            latencyMs = res.latencyMs,
            httpCode = res.httpCode,
            message = msg,
            sampleUsername = res.data?.username,
            provider = slot.provider,
            zeroCredit = false
        )
    }

    private fun <T> executeRouted(
        capability: String,
        endpointTag: String,
        cacheKey: String?,
        ttlMs: Long,
        emptyValue: T,
        preferredKeyId: String? = null,
        invoke: (GatewayProviderAdapter, GatewayKeySlot, String, String) -> ProviderCallOutcome<T>
    ): GatewayCallResult<T> {
        if (cacheKey != null && ttlMs > 0L && preferredKeyId == null) {
            getCached<T>(cacheKey, ttlMs)?.let { return it }
        }
        val state = manager.state.value
        if (preferredKeyId == null && state.isDailyQuotaExceeded) {
            val msg = "Daily request cap reached (${state.todayUsed}/${state.dailyLimit})"
            manager.recordHealthOnly("rate_limited", 0L, msg)
            AppLogger.rateLimitedWarn("gateway_daily_cap", 10L * 60_000L, TAG, "Gateway paused: $msg")
            return GatewayCallResult(GatewayCallStatus.RATE_LIMITED, emptyValue, errorMessage = msg)
        }

        val candidates = manager.selectCandidateKeys(
            preferredKeyId = preferredKeyId,
            includeInactiveFallback = false,
            capability = capability
        )
        if (candidates.isEmpty()) {
            if (preferredKeyId == null && state.mode == GatewayRoutingMode.OFF) {
                return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyValue, errorMessage = "Cloud API Gateway is disabled")
            }
            val msg = when {
                !state.hasKey -> "No API key configured"
                state.activeKeyCount == 0 && state.exhaustedKeyCount > 0 ->
                    "All Cloud API keys have reached their quota (${state.exhaustedKeyCount}/${state.keys.size})"
                state.activeKeyCount == 0 && state.invalidKeyCount > 0 ->
                    "All Cloud API keys are invalid (${state.invalidKeyCount}/${state.keys.size})"
                else -> "No active API key supports '$capability'"
            }
            if (preferredKeyId == null) {
                AppLogger.rateLimitedWarn("gateway_no_cap_$capability", 10L * 60_000L, TAG, msg)
            }
            return GatewayCallResult(
                if (state.exhaustedKeyCount > 0) GatewayCallStatus.RATE_LIMITED else GatewayCallStatus.AUTH_ERROR,
                emptyValue,
                errorMessage = msg
            )
        }

        val globalBase = state.baseUrl
        var lastFailure: GatewayCallResult<T>? = null

        for ((idx, pair) in candidates.withIndex()) {
            val (slot, apiKey) = pair
            val hasNext = idx + 1 < candidates.size
            val adapter = adapterFor(slot.provider)
            paceRequest(maxOf(slot.plan.minIntervalMs, 450L))

            val outcome = invoke(adapter, slot, apiKey, globalBase)

            if (outcome.markQuotaExceeded) {
                manager.recordKeyOutcome(
                    keyId = slot.id,
                    status = "quota_exceeded",
                    latencyMs = outcome.latencyMs,
                    errorMessage = outcome.errorMessage ?: "Monthly quota reached",
                    endpoint = endpointTag,
                    countUsage = false,
                    markQuotaExceeded = true,
                    remoteRemaining = outcome.remoteRemaining,
                    remoteLimit = outcome.remoteLimit
                )
                AppLogger.w(TAG, "Key [${slot.provider.key}:${slot.label}] quota exhausted — ${if (hasNext) "failing over" else "no keys left"}")
                lastFailure = GatewayCallResult(GatewayCallStatus.RATE_LIMITED, emptyValue, errorMessage = outcome.errorMessage, latencyMs = outcome.latencyMs, httpCode = outcome.httpCode)
                continue
            }

            if (outcome.markInvalidKey) {
                manager.recordKeyOutcome(
                    keyId = slot.id,
                    status = "auth_error",
                    latencyMs = outcome.latencyMs,
                    errorMessage = outcome.errorMessage ?: "Invalid API key",
                    endpoint = endpointTag,
                    countUsage = false,
                    markInvalidKey = true
                )
                AppLogger.w(TAG, "Key [${slot.provider.key}:${slot.label}] auth rejected — ${if (hasNext) "failing over" else "no keys left"}")
                lastFailure = GatewayCallResult(GatewayCallStatus.AUTH_ERROR, emptyValue, errorMessage = outcome.errorMessage, latencyMs = outcome.latencyMs, httpCode = outcome.httpCode)
                continue
            }

            if (outcome.status == GatewayCallStatus.RATE_LIMITED) {
                manager.recordKeyOutcome(
                    keyId = slot.id,
                    status = "rate_limited",
                    latencyMs = outcome.latencyMs,
                    errorMessage = outcome.errorMessage ?: "HTTP 429 rate limited",
                    endpoint = endpointTag,
                    countUsage = false,
                    cooldownMs = BURST_COOLDOWN_MS,
                    remoteRemaining = outcome.remoteRemaining
                )
                AppLogger.w(TAG, "Key [${slot.provider.key}:${slot.label}] burst rate-limited — ${if (hasNext) "failing over" else "cooling down"}")
                lastFailure = GatewayCallResult(GatewayCallStatus.RATE_LIMITED, emptyValue, errorMessage = outcome.errorMessage, latencyMs = outcome.latencyMs, httpCode = outcome.httpCode)
                continue
            }

            if (outcome.status == GatewayCallStatus.NETWORK_ERROR || outcome.status == GatewayCallStatus.API_ERROR) {
                manager.recordKeyOutcome(
                    keyId = slot.id,
                    status = if (outcome.status == GatewayCallStatus.NETWORK_ERROR) "network_error" else "error",
                    latencyMs = outcome.latencyMs,
                    errorMessage = outcome.errorMessage,
                    endpoint = endpointTag,
                    countUsage = outcome.creditsUsed > 0,
                    creditsUsed = outcome.creditsUsed,
                    remoteRemaining = outcome.remoteRemaining
                )
                AppLogger.w(TAG, "Gateway $capability [${slot.provider.key}:${slot.label}] ${outcome.status}: ${outcome.errorMessage}")
                lastFailure = GatewayCallResult(outcome.status, emptyValue, errorMessage = outcome.errorMessage, latencyMs = outcome.latencyMs, httpCode = outcome.httpCode)
                if (hasNext) continue
                return lastFailure
            }

            // SUCCESS / EMPTY / PARTIAL / NOT_FOUND
            manager.recordKeyOutcome(
                keyId = slot.id,
                status = if (outcome.status == GatewayCallStatus.NOT_FOUND) "not_found" else "ok",
                latencyMs = outcome.latencyMs,
                errorMessage = if (outcome.status == GatewayCallStatus.NOT_FOUND) outcome.errorMessage else null,
                endpoint = endpointTag,
                countUsage = outcome.creditsUsed > 0,
                creditsUsed = outcome.creditsUsed,
                remoteRemaining = outcome.remoteRemaining,
                remoteLimit = outcome.remoteLimit
            )
            AppLogger.clearThrottleKey("gateway_no_cap_$capability")
            AppLogger.i(TAG, "Gateway $capability [${slot.provider.key}:${slot.label}] ${outcome.status} (${outcome.latencyMs}ms, ${outcome.creditsUsed} cr)")

            val callResult = GatewayCallResult(
                status = outcome.status,
                data = outcome.data,
                hasNextPage = outcome.hasNextPage,
                errorMessage = outcome.errorMessage,
                latencyMs = outcome.latencyMs,
                httpCode = outcome.httpCode
            )
            return if (cacheKey != null && ttlMs > 0L && preferredKeyId == null) {
                putCached(cacheKey, callResult)
            } else {
                callResult
            }
        }

        return lastFailure ?: GatewayCallResult(GatewayCallStatus.RATE_LIMITED, emptyValue, errorMessage = "No usable API keys available")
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

    companion object {
        private const val TAG = "RelayGateway"
        private const val BURST_COOLDOWN_MS = 12_000L
        private const val USER_INFO_CACHE_TTL_MS = 45_000L
        private const val STORIES_CACHE_TTL_MS = 45_000L
        private const val HIGHLIGHTS_CACHE_TTL_MS = 3L * 60_000L
        private const val HIGHLIGHT_ITEMS_CACHE_TTL_MS = 5L * 60_000L
        private const val POSTS_CACHE_TTL_MS = 2L * 60_000L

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
