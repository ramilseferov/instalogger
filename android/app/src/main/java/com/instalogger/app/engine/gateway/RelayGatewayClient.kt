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
    UNSUPPORTED,
    QUOTA_EXCEEDED,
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
    val httpCode: Int = 0,
    val nextCursor: String? = null,
    val provider: GatewayProviderId? = null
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
    private val lastRequestByKeyMs = ConcurrentHashMap<String, Long>()
    private val keyPaceLocks = ConcurrentHashMap<String, Any>()

    private val client: OkHttpClient = httpClient ?: com.instalogger.app.engine.network.NetworkTransportFactory.buildOrFallback(
        category = com.instalogger.app.engine.network.TrafficCategory.GATEWAY_AND_UPDATES,
        connectTimeoutSeconds = 20,
        readTimeoutSeconds = 180,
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
        responseCache.keys.removeIf { it.endsWith(":$clean") || it.contains(":$clean:") }
    }

    fun fetchUserInfo(username: String, bypassCache: Boolean = false): GatewayCallResult<InstagramProfileSnapshot?> {
        val clean = sanitizeUsername(username)
        return executeRouted(
            capability = "profiles",
            endpointTag = "userInfo",
            targetLabel = "@$clean",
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
            targetLabel = "@$clean",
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
            targetLabel = "@$clean",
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
            targetLabel = normalizedId,
            cacheKey = if (bypassCache) null else "highlightStories:$normalizedId",
            ttlMs = HIGHLIGHT_ITEMS_CACHE_TTL_MS,
            emptyValue = emptyList()
        ) { adapter, slot, apiKey, globalBase ->
            adapter.fetchHighlightStories(client, slot, apiKey, normalizedId, globalBase)
        }
    }

    fun fetchPosts(
        username: String,
        bypassCache: Boolean = false,
        maxPosts: Int = 0,
        onPage: ((List<InstagramPostItem>) -> Unit)? = null
    ): GatewayCallResult<List<InstagramPostItem>> {
        val clean = sanitizeUsername(username)
        val effectiveLimit = if (maxPosts <= 0) 5_000 else maxPosts.coerceIn(1, 5_000)
        return executePaginated(
            capability = "posts",
            endpointTag = "posts",
            targetLabel = "@$clean",
            cacheKey = if (bypassCache) null else "posts:$clean:$effectiveLimit",
            ttlMs = POSTS_CACHE_TTL_MS,
            maxItems = effectiveLimit,
            maxPages = ((effectiveLimit + 11) / 12 + 2).coerceIn(1, 120),
            itemKey = { it.shortcode },
            onPage = onPage
        ) { adapter, slot, apiKey, globalBase, cursor, limit ->
            adapter.fetchPosts(client, slot, apiKey, clean, globalBase, cursor, limit)
        }
    }

    fun fetchReels(
        username: String,
        bypassCache: Boolean = false,
        maxPosts: Int = 0,
        onPage: ((List<InstagramPostItem>) -> Unit)? = null
    ): GatewayCallResult<List<InstagramPostItem>> {
        val clean = sanitizeUsername(username)
        val effectiveLimit = if (maxPosts <= 0) 5_000 else maxPosts.coerceIn(1, 5_000)
        return executePaginated(
            capability = "reels",
            endpointTag = "reels",
            targetLabel = "@$clean",
            cacheKey = if (bypassCache) null else "reels:$clean:$effectiveLimit",
            ttlMs = POSTS_CACHE_TTL_MS,
            maxItems = effectiveLimit,
            maxPages = ((effectiveLimit + 11) / 12 + 2).coerceIn(1, 120),
            itemKey = { it.shortcode },
            onPage = onPage
        ) { adapter, slot, apiKey, globalBase, cursor, limit ->
            adapter.fetchReels(client, slot, apiKey, clean, globalBase, cursor, limit)
        }
    }

    fun fetchTaggedPosts(
        username: String,
        maxPosts: Int = 0,
        onPage: ((List<InstagramPostItem>) -> Unit)? = null
    ): GatewayCallResult<List<InstagramPostItem>> {
        val clean = sanitizeUsername(username)
        val effectiveLimit = if (maxPosts <= 0) 1_000 else maxPosts.coerceIn(1, 5_000)
        return executePaginated(
            capability = "tagged_posts",
            endpointTag = "taggedPosts",
            targetLabel = "@$clean",
            cacheKey = "taggedPosts:$clean:$effectiveLimit",
            ttlMs = POSTS_CACHE_TTL_MS,
            maxItems = effectiveLimit,
            maxPages = ((effectiveLimit + 11) / 12 + 2).coerceIn(1, 80),
            itemKey = { it.shortcode },
            onPage = onPage
        ) { adapter, slot, apiKey, globalBase, cursor, limit ->
            adapter.fetchTaggedPosts(client, slot, apiKey, clean, globalBase, cursor, limit)
        }
    }

    fun fetchFollowers(username: String): GatewayCallResult<List<InstagramUserSummary>> {
        val clean = sanitizeUsername(username)
        return executeRouted(
            capability = "audience",
            endpointTag = "followers",
            targetLabel = "@$clean",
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
            targetLabel = "@$clean",
            cacheKey = null,
            ttlMs = 0L,
            emptyValue = emptyList()
        ) { adapter, slot, apiKey, globalBase ->
            adapter.fetchFollowings(client, slot, apiKey, clean, globalBase)
        }
    }

    fun fetchComments(
        shortcode: String,
        maxComments: Int = 0,
        bypassCache: Boolean = false,
        onPage: ((List<InstagramCommentItem>) -> Unit)? = null
    ): GatewayCallResult<List<InstagramCommentItem>> {
        val clean = shortcode.trim()
        if (clean.isEmpty()) {
            return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyList(), errorMessage = "Empty shortcode")
        }
        val effectiveLimit = if (maxComments <= 0) 20_000 else maxComments.coerceIn(1, 50_000)
        return executePaginated(
            capability = "comments",
            endpointTag = "comments",
            targetLabel = clean,
            cacheKey = if (bypassCache) null else "comments:$clean:$effectiveLimit",
            ttlMs = HIGHLIGHT_ITEMS_CACHE_TTL_MS,
            maxItems = effectiveLimit,
            maxPages = ((effectiveLimit + 11) / 12 + 2).coerceIn(1, 250),
            itemKey = { it.id },
            onPage = onPage
        ) { adapter, slot, apiKey, globalBase, cursor, limit ->
            adapter.fetchComments(client, slot, apiKey, clean, globalBase, cursor, limit)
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
            targetLabel = clean,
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
            targetLabel = "@$clean",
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
            res.status == GatewayCallStatus.QUOTA_EXCEEDED -> res.errorMessage ?: "Monthly quota exhausted"
            res.status == GatewayCallStatus.RATE_LIMITED -> res.errorMessage ?: "Temporarily rate limited (HTTP 429)"
            res.status == GatewayCallStatus.UNSUPPORTED -> res.errorMessage ?: "Operation not supported by ${slot.provider.displayName}"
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

    private fun <T> executePaginated(
        capability: String,
        endpointTag: String,
        targetLabel: String,
        cacheKey: String?,
        ttlMs: Long,
        maxItems: Int,
        maxPages: Int,
        itemKey: (T) -> String,
        onPage: ((List<T>) -> Unit)? = null,
        invokePage: (GatewayProviderAdapter, GatewayKeySlot, String, String, String?, Int) -> ProviderCallOutcome<List<T>>
    ): GatewayCallResult<List<T>> {
        if (cacheKey != null && ttlMs > 0L) {
            getCached<List<T>>(cacheKey, ttlMs)?.let { cached ->
                if (cached.data.isNotEmpty()) onPage?.invoke(cached.data)
                return cached
            }
        }

        val collected = mutableListOf<T>()
        val seenKeys = HashSet<String>()
        val seenCursors = HashSet<String>()
        var cursor: String? = null
        var pinnedProvider: GatewayProviderId? = null
        var totalLatencyMs = 0L
        var lastHttpCode = 0
        var lastError: String? = null
        var hasMore = false
        var interrupted = false

        val excludedProviders = HashSet<GatewayProviderId>()
        for (page in 0 until maxPages) {
            val remaining = (maxItems - collected.size).coerceAtLeast(1)
            val pageRes = executeRouted(
                capability = capability,
                endpointTag = endpointTag,
                targetLabel = if (page == 0) targetLabel else "$targetLabel#p${page + 1}",
                cacheKey = null,
                ttlMs = 0L,
                emptyValue = emptyList(),
                requiredProvider = pinnedProvider,
                excludedProviders = excludedProviders
            ) { adapter, slot, apiKey, globalBase ->
                invokePage(adapter, slot, apiKey, globalBase, cursor, remaining)
            }
            totalLatencyMs += pageRes.latencyMs
            if (pageRes.httpCode != 0) lastHttpCode = pageRes.httpCode
            if (page == 0 && pinnedProvider == null) pinnedProvider = pageRes.provider

            if (!pageRes.status.hasUsableData) {
                if (collected.isEmpty()) {
                    return if (cacheKey != null && ttlMs > 0L) putCached(cacheKey, pageRes) else pageRes
                }
                if (pageRes.status != GatewayCallStatus.EMPTY) {
                    interrupted = true
                    lastError = pageRes.errorMessage
                } else {
                    hasMore = false
                }
                break
            }

            val added = mutableListOf<T>()
            for (item in pageRes.data) {
                if (seenKeys.add(itemKey(item))) {
                    collected.add(item)
                    added.add(item)
                    if (collected.size >= maxItems) break
                }
            }
            if (added.isNotEmpty()) onPage?.invoke(added)

            val nextCur = pageRes.nextCursor?.takeIf { it.isNotBlank() }
            hasMore = pageRes.hasNextPage
            if (collected.size >= maxItems) break
            if (!pageRes.hasNextPage || nextCur == null) {
                if (pageRes.status == GatewayCallStatus.PARTIAL) {
                    interrupted = true
                    // If a cursor-less provider (e.g., Apify free tier capped at 15) returned PARTIAL on page 0,
                    // attempt a different capable provider in the pool to retrieve the full list.
                    val cappedProvider = pageRes.provider
                    if (page == 0 && cappedProvider != null && excludedProviders.add(cappedProvider)) {
                        val hasAltProvider = manager.selectCandidateKeys(
                            preferredKeyId = null,
                            includeInactiveFallback = false,
                            capability = capability
                        ).any { it.first.provider !in excludedProviders }
                        if (hasAltProvider) {
                            pinnedProvider = null
                            cursor = null
                            continue
                        }
                    }
                }
                break
            }
            if (added.isEmpty() || !seenCursors.add(nextCur)) {
                hasMore = false
                break
            }
            cursor = nextCur
            if (page + 1 >= maxPages) {
                interrupted = true
            }
        }

        val finalStatus = when {
            collected.isEmpty() -> GatewayCallStatus.EMPTY
            interrupted || (hasMore && collected.size < maxItems) -> GatewayCallStatus.PARTIAL
            else -> GatewayCallStatus.SUCCESS
        }
        val finalResult = GatewayCallResult<List<T>>(
            status = finalStatus,
            data = collected.toList(),
            hasNextPage = hasMore && collected.size < maxItems,
            errorMessage = lastError,
            latencyMs = totalLatencyMs,
            httpCode = lastHttpCode,
            nextCursor = cursor,
            provider = pinnedProvider
        )
        return if (cacheKey != null && ttlMs > 0L) putCached(cacheKey, finalResult) else finalResult
    }

    private fun <T> executeRouted(
        capability: String,
        endpointTag: String,
        targetLabel: String,
        cacheKey: String?,
        ttlMs: Long,
        emptyValue: T,
        preferredKeyId: String? = null,
        requiredProvider: GatewayProviderId? = null,
        excludedProviders: Set<GatewayProviderId> = emptySet(),
        invoke: (GatewayProviderAdapter, GatewayKeySlot, String, String) -> ProviderCallOutcome<T>
    ): GatewayCallResult<T> {
        if (cacheKey != null && ttlMs > 0L && preferredKeyId == null) {
            getCached<T>(cacheKey, ttlMs)?.let { return it }
        }
        val state = manager.state.value
        if (preferredKeyId == null && state.isDailyQuotaExceeded) {
            val msg = "Daily request cap reached (${state.todayUsed}/${state.dailyLimit})"
            manager.recordHealthOnly("rate_limited", 0L, msg)
            AppLogger.rateLimitedWarn("gateway_daily_cap", 10L * 60_000L, TAG, "Gateway paused for $capability($targetLabel): $msg")
            return GatewayCallResult(GatewayCallStatus.RATE_LIMITED, emptyValue, errorMessage = msg)
        }

        val rawCandidates = manager.selectCandidateKeys(
            preferredKeyId = preferredKeyId,
            includeInactiveFallback = false,
            capability = capability
        )
        val candidates = rawCandidates.filter { (slot, _) ->
            (requiredProvider == null || slot.provider == requiredProvider) &&
                slot.provider !in excludedProviders
        }
        if (candidates.isEmpty()) {
            if (preferredKeyId == null && state.mode == GatewayRoutingMode.OFF) {
                return GatewayCallResult(GatewayCallStatus.API_ERROR, emptyValue, errorMessage = "Cloud API Gateway is disabled")
            }
            val nowMs = System.currentTimeMillis()
            val capableSlots = state.keys.filter { it.supports(capability) }
            val coolingCapable = capableSlots.count { it.status == GatewayKeyStatus.ACTIVE && !it.isQuotaReached && !it.isDailyLimitReached && it.isInCooldown(nowMs) }
            val dailyLimitedCapable = capableSlots.count { it.status == GatewayKeyStatus.ACTIVE && !it.isQuotaReached && it.isDailyLimitReached }
            val exhaustedCapable = capableSlots.count { it.isQuotaReached }
            val (emptyStatus, msg) = when {
                !state.hasKey -> GatewayCallStatus.AUTH_ERROR to "No API key configured"
                capableSlots.isEmpty() -> {
                    val activeProviders = state.keys
                        .filter { it.status == GatewayKeyStatus.ACTIVE && !it.isQuotaReached && !it.isDailyLimitReached }
                        .map { it.provider.key }.distinct().joinToString(",")
                    GatewayCallStatus.UNSUPPORTED to
                        "No configured provider supports '$capability' (active=[${activeProviders.ifEmpty { "none" }}])"
                }
                coolingCapable > 0 ->
                    GatewayCallStatus.RATE_LIMITED to
                        "Capable keys for '$capability' are cooling down after burst 429 ($coolingCapable cooling)"
                dailyLimitedCapable > 0 && dailyLimitedCapable + exhaustedCapable == capableSlots.size ->
                    GatewayCallStatus.RATE_LIMITED to
                        "Daily request cap reached for '$capability' keys ($dailyLimitedCapable daily-capped)"
                exhaustedCapable == capableSlots.size ->
                    GatewayCallStatus.QUOTA_EXCEEDED to
                        "All '$capability'-capable API keys exhausted ($exhaustedCapable/${capableSlots.size})"
                state.activeKeyCount > 0 -> {
                    val activeProviders = state.keys
                        .filter { it.status == GatewayKeyStatus.ACTIVE && !it.isQuotaReached && !it.isDailyLimitReached }
                        .map { it.provider.key }.distinct().joinToString(",")
                    GatewayCallStatus.UNSUPPORTED to
                        "Active keys ([${activeProviders}]) do not support '$capability'"
                }
                state.invalidKeyCount > 0 ->
                    GatewayCallStatus.AUTH_ERROR to
                        "All Cloud API keys are invalid (${state.invalidKeyCount}/${state.keys.size})"
                else ->
                    GatewayCallStatus.AUTH_ERROR to "No active API keys available for '$capability'"
            }
            if (preferredKeyId == null) {
                if (emptyStatus == GatewayCallStatus.UNSUPPORTED) {
                    AppLogger.d(TAG, "Gateway skip $capability($targetLabel): $msg")
                } else {
                    AppLogger.rateLimitedWarn("gateway_no_cap_$capability", 5L * 60_000L, TAG, "Gateway $capability($targetLabel) -> $emptyStatus: $msg")
                }
            }
            return GatewayCallResult(emptyStatus, emptyValue, errorMessage = msg)
        }

        val globalBase = state.baseUrl
        var lastFailure: GatewayCallResult<T>? = null

        for ((idx, pair) in candidates.withIndex()) {
            val (slot, apiKey) = pair
            val hasNext = idx + 1 < candidates.size
            val nextDesc = if (hasNext) {
                val nextSlot = candidates[idx + 1].first
                "failing over to [${nextSlot.provider.key}:${nextSlot.label}]"
            } else {
                "no capable keys left"
            }
            val adapter = adapterFor(slot.provider)
            val metricEndpoint = "${slot.provider.key}:$endpointTag"
            paceKeyRequest(slot)

            val outcome = invoke(adapter, slot, apiKey, globalBase)
            val safeErr = outcome.errorMessage?.let { com.instalogger.app.engine.media.LogSanitizer.redact(it) }

            if (outcome.markQuotaExceeded || outcome.status == GatewayCallStatus.QUOTA_EXCEEDED) {
                manager.recordKeyOutcome(
                    keyId = slot.id,
                    status = "quota_exceeded",
                    latencyMs = outcome.latencyMs,
                    errorMessage = safeErr ?: "Monthly quota reached",
                    endpoint = metricEndpoint,
                    countUsage = false,
                    markQuotaExceeded = true,
                    remoteRemaining = outcome.remoteRemaining,
                    remoteLimit = outcome.remoteLimit
                )
                AppLogger.w(
                    TAG,
                    "Gateway [${slot.provider.key}:${slot.label}] $capability($targetLabel) -> QUOTA_EXCEEDED (HTTP ${outcome.httpCode}, ${outcome.latencyMs}ms): ${safeErr ?: "quota reached"} | $nextDesc"
                )
                lastFailure = GatewayCallResult(
                    GatewayCallStatus.QUOTA_EXCEEDED,
                    emptyValue,
                    errorMessage = safeErr,
                    latencyMs = outcome.latencyMs,
                    httpCode = outcome.httpCode
                )
                continue
            }

            if (outcome.markInvalidKey) {
                manager.recordKeyOutcome(
                    keyId = slot.id,
                    status = "auth_error",
                    latencyMs = outcome.latencyMs,
                    errorMessage = safeErr ?: "Invalid API key",
                    endpoint = metricEndpoint,
                    countUsage = false,
                    markInvalidKey = true
                )
                AppLogger.w(
                    TAG,
                    "Gateway [${slot.provider.key}:${slot.label}] $capability($targetLabel) -> AUTH_ERROR (HTTP ${outcome.httpCode}, ${outcome.latencyMs}ms): ${safeErr ?: "unauthorized"} | $nextDesc"
                )
                lastFailure = GatewayCallResult(
                    GatewayCallStatus.AUTH_ERROR,
                    emptyValue,
                    errorMessage = safeErr,
                    latencyMs = outcome.latencyMs,
                    httpCode = outcome.httpCode
                )
                continue
            }

            if (outcome.status == GatewayCallStatus.RATE_LIMITED) {
                val coolMs = if (outcome.retryAfterMs > 0L) outcome.retryAfterMs else BURST_COOLDOWN_MS
                manager.recordKeyOutcome(
                    keyId = slot.id,
                    status = "rate_limited",
                    latencyMs = outcome.latencyMs,
                    errorMessage = safeErr ?: "HTTP 429 rate limited",
                    endpoint = metricEndpoint,
                    countUsage = false,
                    cooldownMs = coolMs,
                    remoteRemaining = outcome.remoteRemaining
                )
                AppLogger.w(
                    TAG,
                    "Gateway [${slot.provider.key}:${slot.label}] $capability($targetLabel) -> RATE_LIMITED (HTTP ${outcome.httpCode}, ${outcome.latencyMs}ms, cooldown=${coolMs / 1000}s): ${safeErr ?: "burst limit"} | $nextDesc"
                )
                lastFailure = GatewayCallResult(
                    GatewayCallStatus.RATE_LIMITED,
                    emptyValue,
                    errorMessage = safeErr,
                    latencyMs = outcome.latencyMs,
                    httpCode = outcome.httpCode
                )
                continue
            }

            if (outcome.status == GatewayCallStatus.UNSUPPORTED) {
                AppLogger.d(
                    TAG,
                    "Gateway [${slot.provider.key}:${slot.label}] $capability($targetLabel) -> UNSUPPORTED: ${safeErr ?: "unsupported"} | $nextDesc"
                )
                lastFailure = GatewayCallResult(GatewayCallStatus.UNSUPPORTED, emptyValue, errorMessage = safeErr, latencyMs = outcome.latencyMs, httpCode = outcome.httpCode)
                if (hasNext) continue
                return lastFailure
            }

            if (outcome.status == GatewayCallStatus.NETWORK_ERROR || outcome.status == GatewayCallStatus.API_ERROR) {
                manager.recordKeyOutcome(
                    keyId = slot.id,
                    status = if (outcome.status == GatewayCallStatus.NETWORK_ERROR) "network_error" else "error",
                    latencyMs = outcome.latencyMs,
                    errorMessage = safeErr,
                    endpoint = metricEndpoint,
                    countUsage = outcome.creditsUsed > 0,
                    creditsUsed = outcome.creditsUsed,
                    remoteRemaining = outcome.remoteRemaining
                )
                AppLogger.w(
                    TAG,
                    "Gateway [${slot.provider.key}:${slot.label}] $capability($targetLabel) -> ${outcome.status} (HTTP ${outcome.httpCode}, ${outcome.latencyMs}ms): ${safeErr ?: "unknown error"} | $nextDesc"
                )
                lastFailure = GatewayCallResult(
                    outcome.status,
                    emptyValue,
                    errorMessage = safeErr,
                    latencyMs = outcome.latencyMs,
                    httpCode = outcome.httpCode
                )
                if (hasNext) continue
                return lastFailure
            }

            // SUCCESS / EMPTY / PARTIAL / NOT_FOUND
            manager.recordKeyOutcome(
                keyId = slot.id,
                status = if (outcome.status == GatewayCallStatus.NOT_FOUND) "not_found" else "ok",
                latencyMs = outcome.latencyMs,
                errorMessage = if (outcome.status == GatewayCallStatus.NOT_FOUND) safeErr else null,
                endpoint = metricEndpoint,
                countUsage = outcome.creditsUsed > 0,
                creditsUsed = outcome.creditsUsed,
                remoteRemaining = outcome.remoteRemaining,
                remoteLimit = outcome.remoteLimit
            )
            val updatedSlot = manager.state.value.keys.firstOrNull { it.id == slot.id }
            val usedStr = if (updatedSlot != null) {
                val rem = updatedSlot.remoteRemaining ?: (updatedSlot.monthlyLimit - updatedSlot.monthlyUsed).coerceAtLeast(0)
                "used=${updatedSlot.monthlyUsed}/${updatedSlot.monthlyLimit}, rem=$rem"
            } else {
                "cr=${outcome.creditsUsed}"
            }
            AppLogger.clearThrottleKey("gateway_no_cap_$capability")
            AppLogger.i(
                TAG,
                "Gateway [${slot.provider.key}:${slot.label}] $capability($targetLabel) -> ${outcome.status} (HTTP ${outcome.httpCode}, ${outcome.latencyMs}ms, cr=${outcome.creditsUsed}, $usedStr)"
            )

            val callResult = GatewayCallResult(
                status = outcome.status,
                data = outcome.data,
                hasNextPage = outcome.hasNextPage,
                errorMessage = safeErr,
                latencyMs = outcome.latencyMs,
                httpCode = outcome.httpCode,
                nextCursor = outcome.nextCursor,
                provider = slot.provider
            )
            return if (cacheKey != null && ttlMs > 0L && preferredKeyId == null) {
                putCached(cacheKey, callResult)
            } else {
                callResult
            }
        }

        return lastFailure ?: GatewayCallResult(GatewayCallStatus.QUOTA_EXCEEDED, emptyValue, errorMessage = "No usable API keys available")
    }

    private fun paceKeyRequest(slot: GatewayKeySlot) {
        val minIntervalMs = maxOf(
            slot.plan.minIntervalMs,
            if (slot.provider == GatewayProviderId.EXTRACTO) 900L else 600L
        )
        val lock = keyPaceLocks.computeIfAbsent(slot.id) { Any() }
        synchronized(lock) {
            val now = SystemClock.elapsedRealtime()
            val last = lastRequestByKeyMs[slot.id] ?: 0L
            val waitMs = (last + minIntervalMs) - now
            if (waitMs > 0L) {
                try {
                    Thread.sleep(waitMs.coerceAtMost(3_000L))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            lastRequestByKeyMs[slot.id] = SystemClock.elapsedRealtime()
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

        internal fun extractNextCursor(container: JsonObject?): String? {
            if (container == null) return null
            val pageInfo = container.obj("pageInfo") ?: container.obj("page_info") ?: container.obj("pagination")
            val fromPageInfo = pageInfo?.let {
                it.str("endCursor")
                    ?: it.str("end_cursor")
                    ?: it.str("nextCursor")
                    ?: it.str("next_cursor")
                    ?: it.str("nextPageToken")
                    ?: it.str("cursor")
                    ?: it.str("next_max_id")
            }
            if (!fromPageInfo.isNullOrBlank()) return fromPageInfo
            return container.str("endCursor")
                ?: container.str("end_cursor")
                ?: container.str("nextCursor")
                ?: container.str("next_cursor")
                ?: container.str("nextPageToken")
                ?: container.str("next_max_id")
                ?: container.str("cursor")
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
            val nextCur = extractNextCursor(container)
            val more = hasNextPage(container) || !nextCur.isNullOrBlank()
            val status = when {
                parsed.isEmpty() -> GatewayCallStatus.EMPTY
                more -> GatewayCallStatus.PARTIAL
                else -> GatewayCallStatus.SUCCESS
            }
            return GatewayCallResult(status, parsed, hasNextPage = more, latencyMs = latencyMs, httpCode = httpCode, nextCursor = nextCur)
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
            val nextCur = extractNextCursor(container)
            val more = hasNextPage(container) || !nextCur.isNullOrBlank()
            val status = when {
                parsed.isEmpty() -> GatewayCallStatus.EMPTY
                more -> GatewayCallStatus.PARTIAL
                else -> GatewayCallStatus.SUCCESS
            }
            return GatewayCallResult(status, parsed, hasNextPage = more, latencyMs = latencyMs, httpCode = httpCode, nextCursor = nextCur)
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
            val nextCur = extractNextCursor(container)
            val more = hasNextPage(container) || !nextCur.isNullOrBlank()
            val status = when {
                parsed.isEmpty() -> GatewayCallStatus.EMPTY
                more -> GatewayCallStatus.PARTIAL
                else -> GatewayCallStatus.SUCCESS
            }
            return GatewayCallResult(status, parsed, hasNextPage = more, latencyMs = latencyMs, httpCode = httpCode, nextCursor = nextCur)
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
            val nextCur = extractNextCursor(container)
            val more = hasNextPage(container) || !nextCur.isNullOrBlank()
            val status = when {
                parsed.isEmpty() -> GatewayCallStatus.EMPTY
                more -> GatewayCallStatus.PARTIAL
                else -> GatewayCallStatus.SUCCESS
            }
            return GatewayCallResult(status, parsed, hasNextPage = more, latencyMs = latencyMs, httpCode = httpCode, nextCursor = nextCur)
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
            fun appendComment(c: JsonObject, fallbackParentId: String?) {
                val id = c.str("id") ?: c.str("pk") ?: return
                if (!seen.add(id)) return
                val author = c.obj("owner") ?: c.obj("user") ?: c.obj("author")
                val username = author?.str("username") ?: c.str("ownerUsername") ?: c.str("username") ?: c.str("authorUsername") ?: "unknown"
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
                val avatarUrl = com.instalogger.app.engine.gateway.providers.ProviderHttpHelper.extractCommentAvatarUrl(c, author)
                val media = com.instalogger.app.engine.gateway.providers.ProviderHttpHelper.extractCommentMedia(c)
                parsed.add(
                    InstagramCommentItem(
                        id = id,
                        parentCommentId = c.str("parentCommentId") ?: c.str("parent_comment_id") ?: fallbackParentId,
                        authorUsername = username,
                        authorId = author?.str("userId") ?: author?.str("id") ?: author?.str("pk") ?: c.str("ownerId"),
                        authorFullName = (author?.str("fullName") ?: author?.str("full_name") ?: c.str("ownerFullName") ?: "").cleanDisplayText(),
                        authorAvatarUrl = avatarUrl,
                        isAuthorVerified = author?.bool("isVerified") == true || author?.bool("is_verified") == true || c.bool("ownerIsVerified"),
                        text = text,
                        likeCount = (c.longVal("likesCount") ?: c.longVal("likeCount") ?: c.longVal("comment_like_count") ?: 0L).toInt().coerceAtLeast(0),
                        replyCount = (c.longVal("repliesCount") ?: c.longVal("replyCount") ?: c.longVal("child_comment_count") ?: 0L).toInt().coerceAtLeast(0),
                        createdAt = createdAtMs,
                        isPinned = c.bool("isPinned") || c.bool("is_pinned"),
                        hasGifOrMedia = media.hasMedia,
                        mediaAttachmentKey = media.key,
                        mediaAttachmentType = media.type,
                        mediaAttachmentUrl = media.url,
                        mediaPreviewUrl = media.previewUrl,
                        mediaWidth = media.width,
                        mediaHeight = media.height,
                        mediaTitle = media.title
                    )
                )
                (c.arr("replies") ?: c.arr("preview_child_comments"))?.forEach { repEl ->
                    if (repEl.isJsonObject) appendComment(repEl.asJsonObject, id)
                }
            }
            for (el in arr) {
                if (el.isJsonObject) appendComment(el.asJsonObject, null)
            }
            val nextCur = extractNextCursor(container)
            val more = hasNextPage(container) || !nextCur.isNullOrBlank()
            val status = when {
                parsed.isEmpty() -> GatewayCallStatus.EMPTY
                more -> GatewayCallStatus.PARTIAL
                else -> GatewayCallStatus.SUCCESS
            }
            return GatewayCallResult(status, parsed, hasNextPage = more, latencyMs = latencyMs, httpCode = httpCode, nextCursor = nextCur)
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
