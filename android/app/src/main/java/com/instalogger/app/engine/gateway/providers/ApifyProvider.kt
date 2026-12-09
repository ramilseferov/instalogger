package com.instalogger.app.engine.gateway.providers

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.instalogger.app.engine.InstagramCommentItem
import com.instalogger.app.engine.InstagramPostItem
import com.instalogger.app.engine.InstagramProfileSnapshot
import com.instalogger.app.engine.gateway.GatewayCallStatus
import com.instalogger.app.engine.gateway.GatewayKeySlot
import com.instalogger.app.engine.gateway.GatewayProviderId
import com.instalogger.app.engine.gateway.RelayGatewayClient
import com.instalogger.app.engine.media.CarouselSlideHint
import com.instalogger.app.util.TimestampNormalizer
import com.instalogger.app.util.cleanDisplayText
import okhttp3.OkHttpClient
import java.util.Locale
import kotlin.math.roundToInt

class ApifyProvider : GatewayProviderAdapter {
    override val providerId: GatewayProviderId = GatewayProviderId.APIFY
    private val gson = Gson()

    private fun runActor(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        actorInput: Map<String, Any>,
        globalBaseUrl: String,
        timeoutSec: Int = 60
    ): ProviderCallOutcome<JsonArray> {
        val base = resolveBaseUrl(slot, globalBaseUrl)
        val url = "$base/acts/apify~instagram-scraper/run-sync-get-dataset-items"
        val raw = ProviderHttpHelper.execute(
            client = client,
            method = "POST",
            url = url,
            expectedHost = ProviderHttpHelper.expectedHost(base),
            authHeaders = mapOf("Authorization" to "Bearer $apiKey"),
            queryParams = mapOf("timeout" to timeoutSec.coerceIn(30, 150).toString(), "memory" to "512"),
            jsonBody = gson.toJson(actorInput)
        )
        val parsed = ProviderHttpHelper.parseJson(raw.body)
        if (raw.networkError != null || raw.code !in 200..299 || parsed == null) {
            return ProviderHttpHelper.classifyFailure(raw, parsed, JsonArray())
        }
        val items = when {
            parsed.isJsonArray -> parsed.asJsonArray
            parsed.isJsonObject -> parsed.asJsonObject.jArr("items") ?: JsonArray()
            else -> JsonArray()
        }
        val estCents = if (items.size() > 0) maxOf(1, (items.size() * 0.27).roundToInt()) else 0
        return ProviderCallOutcome(
            status = GatewayCallStatus.SUCCESS,
            data = items,
            httpCode = raw.code,
            latencyMs = raw.latencyMs,
            creditsUsed = estCents
        )
    }

    override fun syncQuota(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<QuotaSyncSnapshot?> {
        val base = resolveBaseUrl(slot, globalBaseUrl)
        val url = "$base/users/me/limits"
        val raw = ProviderHttpHelper.execute(
            client = client,
            method = "GET",
            url = url,
            expectedHost = ProviderHttpHelper.expectedHost(base),
            authHeaders = mapOf("Authorization" to "Bearer $apiKey")
        )
        val parsed = ProviderHttpHelper.parseJson(raw.body)
        if (raw.networkError != null || raw.code !in 200..299 || parsed == null || !parsed.isJsonObject) {
            return ProviderHttpHelper.classifyFailure(raw, parsed, null, zeroCredit = true)
        }
        val root = parsed.asJsonObject
        val data = root.jObj("data") ?: root
        val limits = data.jObj("limits")
        val current = data.jObj("current")
        val maxUsd = limits?.jDouble("maxMonthlyUsageUsd")
        val usedUsd = current?.jDouble("monthlyUsageUsd")
        val limitCents = maxUsd?.let { (it * 100.0).roundToInt().coerceAtLeast(0) }
        val usedCents = usedUsd?.let { (it * 100.0).roundToInt().coerceAtLeast(0) }
        val remCents = if (limitCents != null && usedCents != null) (limitCents - usedCents).coerceAtLeast(0) else null
        return ProviderCallOutcome(
            status = GatewayCallStatus.SUCCESS,
            data = QuotaSyncSnapshot(remCents, usedCents, limitCents),
            httpCode = raw.code,
            latencyMs = raw.latencyMs,
            creditsUsed = 0,
            remoteRemaining = remCents,
            remoteUsed = usedCents,
            remoteLimit = limitCents,
            zeroCredit = true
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
        val run = runActor(
            client, slot, apiKey,
            mapOf(
                "directUrls" to listOf("https://www.instagram.com/$clean/"),
                "resultsType" to "details",
                "resultsLimit" to 1,
                "addProfileStatistics" to true
            ),
            globalBaseUrl
        )
        if (run.status != GatewayCallStatus.SUCCESS) {
            return ProviderCallOutcome(
                status = run.status,
                data = null,
                httpCode = run.httpCode,
                latencyMs = run.latencyMs,
                errorMessage = run.errorMessage,
                creditsUsed = run.creditsUsed,
                markQuotaExceeded = run.markQuotaExceeded,
                markInvalidKey = run.markInvalidKey
            )
        }
        val u = run.data.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return ProviderCallOutcome(
                status = GatewayCallStatus.NOT_FOUND,
                data = null,
                httpCode = run.httpCode,
                latencyMs = run.latencyMs,
                creditsUsed = run.creditsUsed
            )
        val avatar = ProviderHttpHelper.sanitizeMediaUrl(
            u.jStr("profilePicUrlHD") ?: u.jStr("profilePicUrl")
        ).ifBlank { null }
        val snap = InstagramProfileSnapshot(
            username = u.jStr("username") ?: clean,
            instagramId = u.jStr("id") ?: u.jStr("fbid"),
            fullName = (u.jStr("fullName") ?: "").cleanDisplayText(),
            biography = (u.jStr("biography") ?: "").cleanDisplayText(),
            isPrivate = u.jBool("private") || u.jBool("isPrivate"),
            followedByViewer = false,
            followersCount = u.jLong("followersCount") ?: 0L,
            followingCount = u.jLong("followsCount") ?: 0L,
            mediaCount = u.jLong("postsCount") ?: 0L,
            profilePicUrl = avatar,
            latestStoryAt = 0L
        )
        return ProviderCallOutcome(
            status = GatewayCallStatus.SUCCESS,
            data = snap,
            httpCode = run.httpCode,
            latencyMs = run.latencyMs,
            creditsUsed = run.creditsUsed
        )
    }

    private fun fetchMedia(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        resultsType: String,
        globalBaseUrl: String,
        limit: Int = 0
    ): ProviderCallOutcome<List<InstagramPostItem>> {
        val clean = RelayGatewayClient.sanitizeUsername(username)
        val safeLimit = if (limit <= 0) 500 else limit.coerceIn(1, 2_000)
        val timeoutSec = if (safeLimit >= 200) 150 else 90
        val run = runActor(
            client, slot, apiKey,
            mapOf(
                "directUrls" to listOf("https://www.instagram.com/$clean/"),
                "resultsType" to resultsType,
                "resultsLimit" to safeLimit
            ),
            globalBaseUrl,
            timeoutSec = timeoutSec
        )
        if (run.status != GatewayCallStatus.SUCCESS) {
            return ProviderCallOutcome(
                status = run.status,
                data = emptyList(),
                httpCode = run.httpCode,
                latencyMs = run.latencyMs,
                errorMessage = run.errorMessage,
                creditsUsed = run.creditsUsed,
                markQuotaExceeded = run.markQuotaExceeded,
                markInvalidKey = run.markInvalidKey
            )
        }
        val out = mutableListOf<InstagramPostItem>()
        val seen = HashSet<String>()
        for (el in run.data) {
            if (!el.isJsonObject) continue
            val obj = el.asJsonObject
            val code = obj.jStr("shortCode") ?: obj.jStr("shortcode") ?: obj.jStr("code") ?: continue
            if (!seen.add(code)) continue
            val vid = ProviderHttpHelper.sanitizeMediaUrl(obj.jStr("videoUrl")).ifBlank { null }
            val img = ProviderHttpHelper.sanitizeMediaUrl(obj.jStr("displayUrl") ?: obj.jStr("thumbnailUrl") ?: vid)
            val slides = mutableListOf<CarouselSlideHint>()
            obj.jArr("childPosts")?.forEachIndexed { idx, chEl ->
                if (!chEl.isJsonObject) return@forEachIndexed
                val ch = chEl.asJsonObject
                val cVid = ProviderHttpHelper.sanitizeMediaUrl(ch.jStr("videoUrl")).ifBlank { null }
                val cImg = ProviderHttpHelper.sanitizeMediaUrl(ch.jStr("displayUrl") ?: cVid)
                if (cImg.isNotBlank() || cVid != null) {
                    slides.add(
                        CarouselSlideHint(
                            position = idx,
                            mediaType = if (cVid != null) "video" else "image",
                            displayUrl = cImg.ifBlank { cVid.orEmpty() },
                            videoUrl = cVid
                        )
                    )
                }
            }
            val isVid = vid != null || (obj.jStr("type") ?: "").lowercase(Locale.ROOT).contains("video")
            // Apify returns -1 when likes are hidden -> clamp to 0
            val likes = (obj.jLong("likesCount") ?: 0L).coerceAtLeast(0L).toInt()
            val comments = (obj.jLong("commentsCount") ?: 0L).coerceAtLeast(0L).toInt()
            out.add(
                InstagramPostItem(
                    id = obj.jStr("id") ?: code,
                    shortcode = code,
                    mediaType = if (slides.size > 1) "carousel" else if (isVid) "video" else "image",
                    displayUrl = img,
                    videoUrl = vid,
                    caption = (obj.jStr("caption") ?: "").cleanDisplayText(),
                    timestamp = TimestampNormalizer.extractTimestampMillis(obj, "timestamp", fallbackMs = 0L),
                    likeCount = likes,
                    commentCount = comments,
                    slides = slides
                )
            )
        }
        return ProviderCallOutcome(
            status = if (out.isEmpty()) GatewayCallStatus.EMPTY else GatewayCallStatus.SUCCESS,
            data = out,
            httpCode = run.httpCode,
            latencyMs = run.latencyMs,
            creditsUsed = run.creditsUsed
        )
    }

    override fun fetchPosts(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String,
        cursor: String?,
        limit: Int
    ): ProviderCallOutcome<List<InstagramPostItem>> =
        fetchMedia(client, slot, apiKey, username, "posts", globalBaseUrl, limit)

    override fun fetchReels(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String,
        cursor: String?,
        limit: Int
    ): ProviderCallOutcome<List<InstagramPostItem>> =
        fetchMedia(client, slot, apiKey, username, "reels", globalBaseUrl, limit)

    override fun fetchTaggedPosts(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String,
        cursor: String?,
        limit: Int
    ): ProviderCallOutcome<List<InstagramPostItem>> =
        fetchMedia(client, slot, apiKey, username, "mentions", globalBaseUrl, limit)

    override fun fetchComments(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        shortcode: String,
        globalBaseUrl: String,
        cursor: String?,
        limit: Int
    ): ProviderCallOutcome<List<InstagramCommentItem>> {
        val clean = shortcode.trim().substringBefore('/').substringBefore('?')
        val safeLimit = if (limit <= 0) 2_000 else limit.coerceIn(1, 5_000)
        val timeoutSec = if (safeLimit >= 200) 150 else 90
        val run = runActor(
            client, slot, apiKey,
            mapOf(
                "directUrls" to listOf("https://www.instagram.com/p/$clean/"),
                "resultsType" to "comments",
                "resultsLimit" to safeLimit
            ),
            globalBaseUrl,
            timeoutSec = timeoutSec
        )
        if (run.status != GatewayCallStatus.SUCCESS) {
            return ProviderCallOutcome(
                status = run.status,
                data = emptyList(),
                httpCode = run.httpCode,
                latencyMs = run.latencyMs,
                errorMessage = run.errorMessage,
                creditsUsed = run.creditsUsed,
                markQuotaExceeded = run.markQuotaExceeded,
                markInvalidKey = run.markInvalidKey
            )
        }
        val out = mutableListOf<InstagramCommentItem>()
        val seen = HashSet<String>()
        for (el in run.data) {
            if (!el.isJsonObject) continue
            val c = el.asJsonObject
            val cid = c.jStr("id") ?: continue
            if (!seen.add(cid)) continue
            val owner = c.jObj("owner")
            out.add(
                InstagramCommentItem(
                    id = cid,
                    parentCommentId = null,
                    authorUsername = c.jStr("ownerUsername") ?: owner?.jStr("username") ?: "instagram_user",
                    authorId = owner?.jStr("id"),
                    authorFullName = (owner?.jStr("full_name") ?: "").cleanDisplayText(),
                    isAuthorVerified = owner?.jBool("is_verified") == true,
                    text = (c.jStr("text") ?: "").cleanDisplayText(),
                    likeCount = (c.jLong("likesCount") ?: 0L).coerceAtLeast(0L).toInt(),
                    replyCount = (c.jLong("repliesCount") ?: 0L).coerceAtLeast(0L).toInt(),
                    createdAt = TimestampNormalizer.extractTimestampMillis(c, "timestamp", fallbackMs = System.currentTimeMillis())
                )
            )
        }
        val likelyTruncated = out.size == 15 && safeLimit > 15
        val status = when {
            out.isEmpty() -> GatewayCallStatus.EMPTY
            likelyTruncated -> GatewayCallStatus.PARTIAL
            else -> GatewayCallStatus.SUCCESS
        }
        return ProviderCallOutcome(
            status = status,
            data = out,
            httpCode = run.httpCode,
            latencyMs = run.latencyMs,
            creditsUsed = run.creditsUsed,
            hasNextPage = likelyTruncated
        )
    }
}
