package com.instalogger.app.engine.gateway.providers

import android.os.SystemClock
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.instalogger.app.engine.InstagramCommentItem
import com.instalogger.app.engine.InstagramPostItem
import com.instalogger.app.engine.InstagramProfileSnapshot
import com.instalogger.app.engine.gateway.GatewayCallStatus
import com.instalogger.app.engine.gateway.GatewayKeySlot
import com.instalogger.app.engine.gateway.GatewayProviderId
import com.instalogger.app.engine.gateway.GatewayStoryMedia
import com.instalogger.app.engine.gateway.RelayGatewayClient
import com.instalogger.app.util.TimestampNormalizer
import com.instalogger.app.util.cleanDisplayText
import okhttp3.OkHttpClient
import java.util.Locale

class ExtractoProvider : GatewayProviderAdapter {
    override val providerId: GatewayProviderId = GatewayProviderId.EXTRACTO
    private val gson = Gson()

    private fun request(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        method: String,
        path: String,
        params: Map<String, String> = emptyMap(),
        body: Any? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        globalBaseUrl: String
    ): Pair<HttpRawResult, JsonElement?> {
        val base = resolveBaseUrl(slot, globalBaseUrl)
        val url = "$base/${path.trimStart('/')}"
        val raw = ProviderHttpHelper.execute(
            client = client,
            method = method,
            url = url,
            expectedHost = ProviderHttpHelper.expectedHost(base),
            authHeaders = mapOf("X-API-KEY" to apiKey),
            queryParams = params,
            jsonBody = body?.let { gson.toJson(it) },
            extraHeaders = extraHeaders
        )
        return raw to ProviderHttpHelper.parseJson(raw.body)
    }

    private fun runParser(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        tool: String,
        payload: Map<String, Any>,
        globalBaseUrl: String,
        maxWaitMs: Long = 90_000L,
        maxItems: Int = 100
    ): ProviderCallOutcome<JsonArray> {
        val started = SystemClock.elapsedRealtime()
        val wrappedBody = mapOf("input" to payload)
        val idemKey = ProviderHttpHelper.deterministicIdempotencyKey("extracto", tool, gson.toJson(wrappedBody))
        val (qRaw, qParsed) = request(
            client = client,
            slot = slot,
            apiKey = apiKey,
            method = "POST",
            path = "/parsers/$tool/queue",
            body = wrappedBody,
            extraHeaders = mapOf("Idempotency-Key" to idemKey),
            globalBaseUrl = globalBaseUrl
        )
        if (qRaw.networkError != null || qRaw.code !in 200..299 || qParsed == null || !qParsed.isJsonObject) {
            return ProviderHttpHelper.classifyFailure(qRaw, qParsed, JsonArray())
        }
        val qObj = qParsed.asJsonObject
        val meta = qObj.jObj("meta")
        var creditsUsed = (meta?.jLong("credits_used") ?: qObj.jLong("credits_used") ?: 0L).toInt().coerceAtLeast(0)
        var creditsRem = (meta?.jLong("credits_remaining") ?: qObj.jLong("credits_remaining"))?.toInt()?.coerceAtLeast(0)

        val directItems = qObj.jArr("results") ?: qObj.jArr("data")
        if (directItems != null) {
            return ProviderCallOutcome(
                status = GatewayCallStatus.SUCCESS,
                data = directItems,
                httpCode = qRaw.code,
                latencyMs = qRaw.latencyMs,
                creditsUsed = if (directItems.size() > 0) maxOf(1, creditsUsed) else creditsUsed,
                remoteRemaining = creditsRem
            )
        }

        val runObj = qObj.jObj("run") ?: qObj
        val runId = runObj.jStr("id") ?: runObj.jStr("run_id")
            ?: return ProviderCallOutcome(
                status = GatewayCallStatus.API_ERROR,
                data = JsonArray(),
                httpCode = qRaw.code,
                latencyMs = qRaw.latencyMs,
                errorMessage = "Extracto queue response missing run.id"
            )

        var backoffMs = 1500L
        val deadline = started + maxWaitMs
        var finalStatus = (runObj.jStr("status") ?: "queued").lowercase(Locale.ROOT)
        var runErrorDetail: String? = null
        val terminalSuccess = setOf("ok", "partial", "completed", "succeeded", "done", "ready", "finished")
        val terminalFailure = setOf("failed", "error", "cancelled", "canceled")
        val terminalAll = terminalSuccess + terminalFailure
        while (finalStatus !in terminalAll) {
            val now = SystemClock.elapsedRealtime()
            if (now >= deadline) {
                return ProviderCallOutcome(
                    status = GatewayCallStatus.NETWORK_ERROR,
                    data = JsonArray(),
                    httpCode = 408,
                    latencyMs = (now - started).coerceAtLeast(1L),
                    errorMessage = "Extracto run $runId timed out (last status='$finalStatus')"
                )
            }
            try {
                Thread.sleep(minOf(backoffMs, (deadline - now).coerceAtLeast(200L)))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
            backoffMs = minOf(4000L, (backoffMs * 1.35).toLong())
            val (pRaw, pParsed) = request(
                client = client,
                slot = slot,
                apiKey = apiKey,
                method = "GET",
                path = "/parser-runs/$runId",
                params = mapOf("include_result" to "0"),
                globalBaseUrl = globalBaseUrl
            )
            if (pRaw.networkError != null || pRaw.code !in 200..299 || pParsed == null || !pParsed.isJsonObject) {
                return ProviderHttpHelper.classifyFailure(pRaw, pParsed, JsonArray())
            }
            val pObj = pParsed.asJsonObject
            val rObj = pObj.jObj("run") ?: pObj
            val pMeta = pObj.jObj("meta")
            finalStatus = (rObj.jStr("status") ?: "").lowercase(Locale.ROOT)
            runErrorDetail = rObj.jStr("error") ?: rObj.jStr("error_message") ?: rObj.jStr("message") ?: pObj.jStr("message")
            (pMeta?.jLong("credits_used") ?: rObj.jLong("credits_used"))?.let { creditsUsed = it.toInt().coerceAtLeast(0) }
            (pMeta?.jLong("credits_remaining") ?: rObj.jLong("credits_remaining"))?.let { creditsRem = it.toInt().coerceAtLeast(0) }
        }

        val elapsed = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
        if (finalStatus in terminalFailure) {
            val detailSuffix = runErrorDetail?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
            return ProviderCallOutcome(
                status = GatewayCallStatus.API_ERROR,
                data = JsonArray(),
                httpCode = 500,
                latencyMs = elapsed,
                errorMessage = "Extracto run $runId ended with '$finalStatus'$detailSuffix",
                creditsUsed = creditsUsed,
                remoteRemaining = creditsRem
            )
        }

        val accumulated = JsonArray()
        val seenCursors = HashSet<String>()
        var cursor: String? = null
        var lastHttpCode = 200
        var partialResults = finalStatus == "partial"
        val maxResultPages = if (maxItems <= 0) 250 else ((maxItems + 99) / 100 + 2).coerceIn(1, 250)

        for (page in 0 until maxResultPages) {
            val resParams = LinkedHashMap<String, String>()
            resParams["limit"] = "100"
            if (!cursor.isNullOrBlank()) resParams["cursor"] = cursor

            val (resRaw, resParsed) = request(
                client = client,
                slot = slot,
                apiKey = apiKey,
                method = "GET",
                path = "/parser-runs/$runId/results",
                params = resParams,
                globalBaseUrl = globalBaseUrl
            )
            if (resRaw.networkError != null || resRaw.code !in 200..299 || resParsed == null) {
                if (accumulated.size() > 0) {
                    partialResults = true
                    break
                }
                return ProviderHttpHelper.classifyFailure(resRaw, resParsed, JsonArray())
            }
            lastHttpCode = resRaw.code
            var nextCursor: String? = null
            val pageItems = when {
                resParsed.isJsonArray -> resParsed.asJsonArray
                resParsed.isJsonObject -> {
                    val o = resParsed.asJsonObject
                    o.jObj("meta")?.let { rm ->
                        rm.jLong("credits_used")?.let { creditsUsed = maxOf(creditsUsed, it.toInt().coerceAtLeast(0)) }
                        rm.jLong("credits_remaining")?.let { creditsRem = it.toInt().coerceAtLeast(0) }
                    }
                    nextCursor = o.jStr("next_cursor")
                        ?: o.jStr("nextCursor")
                        ?: o.jObj("pagination")?.jStr("next_cursor")
                        ?: o.jObj("pagination")?.jStr("nextCursor")
                        ?: o.jObj("meta")?.jStr("next_cursor")
                        ?: o.jObj("meta")?.jStr("nextCursor")
                    o.jArr("results") ?: o.jArr("items") ?: o.jArr("data") ?: JsonArray()
                }
                else -> JsonArray()
            }
            for (el in pageItems) {
                accumulated.add(el)
                if (maxItems > 0 && accumulated.size() >= maxItems) break
            }
            if (maxItems > 0 && accumulated.size() >= maxItems) break
            if (pageItems.size() == 0 || nextCursor.isNullOrBlank() || !seenCursors.add(nextCursor)) break
            cursor = nextCursor
        }

        val totalMs = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
        return ProviderCallOutcome(
            status = if (partialResults && accumulated.size() > 0) GatewayCallStatus.PARTIAL else GatewayCallStatus.SUCCESS,
            data = accumulated,
            httpCode = lastHttpCode,
            latencyMs = totalMs,
            creditsUsed = if (creditsUsed > 0) creditsUsed else if (accumulated.size() > 0) 1 else 0,
            remoteRemaining = creditsRem
        )
    }

    override fun syncQuota(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<QuotaSyncSnapshot?> {
        val (raw, parsed) = request(client, slot, apiKey, "GET", "/limits", globalBaseUrl = globalBaseUrl)
        if (raw.networkError != null || raw.code !in 200..299 || parsed == null || !parsed.isJsonObject) {
            return ProviderHttpHelper.classifyFailure(raw, parsed, null, zeroCredit = true)
        }
        val root = parsed.asJsonObject
        val data = root.jObj("data") ?: root
        val creditsObj = data.jObj("credits") ?: data
        var rem = (creditsObj.jLong("remaining") ?: creditsObj.jLong("credits_remaining"))?.toInt()?.coerceAtLeast(0)
        var used = (creditsObj.jLong("used") ?: creditsObj.jLong("credits_used"))?.toInt()?.coerceAtLeast(0)
        val limit = (creditsObj.jLong("limit") ?: creditsObj.jLong("monthly_limit") ?: creditsObj.jLong("total"))?.toInt()?.coerceAtLeast(0)
        if (rem == null && limit != null && used != null) rem = (limit - used).coerceAtLeast(0)
        if (used == null && limit != null && rem != null) used = (limit - rem).coerceAtLeast(0)
        return ProviderCallOutcome(
            status = GatewayCallStatus.SUCCESS,
            data = QuotaSyncSnapshot(rem, used, limit),
            httpCode = raw.code,
            latencyMs = raw.latencyMs,
            creditsUsed = 0,
            remoteRemaining = rem,
            remoteUsed = used,
            remoteLimit = limit,
            zeroCredit = true
        )
    }

    override fun fetchStories(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<GatewayStoryMedia>> {
        val clean = RelayGatewayClient.sanitizeUsername(username)
        val run = runParser(client, slot, apiKey, "instagram-stories", mapOf("usernames" to listOf(clean)), globalBaseUrl)
        if (run.status != GatewayCallStatus.SUCCESS) {
            return ProviderCallOutcome(
                status = run.status,
                data = emptyList(),
                httpCode = run.httpCode,
                latencyMs = run.latencyMs,
                errorMessage = run.errorMessage,
                creditsUsed = run.creditsUsed,
                remoteRemaining = run.remoteRemaining,
                markQuotaExceeded = run.markQuotaExceeded,
                markInvalidKey = run.markInvalidKey,
                retryAfterMs = run.retryAfterMs
            )
        }
        val out = mutableListOf<GatewayStoryMedia>()
        val seen = HashSet<String>()
        for (entryEl in run.data) {
            if (!entryEl.isJsonObject) continue
            val entry = entryEl.asJsonObject
            val sub = entry.jArr("stories") ?: entry.jArr("items")
            val candidates = if (sub != null) sub.toList() else listOf(entryEl)
            for (cEl in candidates) {
                if (!cEl.isJsonObject) continue
                val obj = cEl.asJsonObject
                val sid = obj.jStr("id") ?: obj.jStr("storyId") ?: obj.jStr("pk") ?: continue
                if (!seen.add(sid)) continue
                val vid = ProviderHttpHelper.sanitizeMediaUrl(obj.jStr("videoUrl") ?: obj.jStr("video_url"))
                val img = ProviderHttpHelper.sanitizeMediaUrl(
                    obj.jStr("imageUrl") ?: obj.jStr("image_url") ?: obj.jStr("displayUrl") ?: obj.jStr("thumbnailUrl") ?: obj.jStr("url")
                )
                val isVid = vid.isNotBlank() || (obj.jStr("mediaType") ?: obj.jStr("type") ?: "").lowercase(Locale.ROOT).contains("video")
                val primary = if (isVid && vid.isNotBlank()) vid else img.ifBlank { vid }
                if (primary.isBlank()) continue
                val takenMs = TimestampNormalizer.extractTimestampMillis(obj, "takenAt", "taken_at", "timestamp", fallbackMs = 0L)
                out.add(
                    GatewayStoryMedia(
                        id = sid,
                        mediaType = if (isVid) "video" else "image",
                        mediaUrl = primary,
                        thumbnailUrl = img.ifBlank { primary },
                        audioUrl = ProviderHttpHelper.sanitizeMediaUrl(obj.jStr("audioUrl")).ifBlank { null },
                        takenAtSec = if (takenMs > 0L) takenMs / 1000L else 0L,
                        takenAtMs = takenMs
                    )
                )
            }
        }
        return ProviderCallOutcome(
            status = if (out.isEmpty()) GatewayCallStatus.EMPTY else GatewayCallStatus.SUCCESS,
            data = out,
            httpCode = run.httpCode,
            latencyMs = run.latencyMs,
            creditsUsed = run.creditsUsed,
            remoteRemaining = run.remoteRemaining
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
        val run = runParser(client, slot, apiKey, "instagram-profile", mapOf("usernames" to listOf(clean)), globalBaseUrl)
        if (run.status != GatewayCallStatus.SUCCESS) {
            return ProviderCallOutcome(
                status = run.status,
                data = null,
                httpCode = run.httpCode,
                latencyMs = run.latencyMs,
                errorMessage = run.errorMessage,
                creditsUsed = run.creditsUsed,
                remoteRemaining = run.remoteRemaining,
                markQuotaExceeded = run.markQuotaExceeded,
                markInvalidKey = run.markInvalidKey,
                retryAfterMs = run.retryAfterMs
            )
        }
        val first = run.data.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return ProviderCallOutcome(
                status = GatewayCallStatus.NOT_FOUND,
                data = null,
                httpCode = run.httpCode,
                latencyMs = run.latencyMs,
                creditsUsed = run.creditsUsed,
                remoteRemaining = run.remoteRemaining
            )
        val avatar = ProviderHttpHelper.sanitizeMediaUrl(
            first.jStr("profilePicUrlHd") ?: first.jStr("profilePicUrl") ?: first.jStr("avatarUrl")
        ).ifBlank { null }
        val snap = InstagramProfileSnapshot(
            username = first.jStr("username") ?: clean,
            instagramId = first.jStr("id") ?: first.jStr("userId") ?: first.jStr("pk"),
            fullName = (first.jStr("fullName") ?: first.jStr("full_name") ?: "").cleanDisplayText(),
            biography = (first.jStr("biography") ?: first.jStr("bio") ?: "").cleanDisplayText(),
            isPrivate = first.jBool("private") || first.jBool("isPrivate") || first.jBool("is_private"),
            followedByViewer = false,
            followersCount = first.jLong("followersCount") ?: first.jLong("followers") ?: 0L,
            followingCount = first.jLong("followsCount") ?: first.jLong("followingCount") ?: first.jLong("following") ?: 0L,
            mediaCount = first.jLong("postsCount") ?: first.jLong("mediaCount") ?: 0L,
            profilePicUrl = avatar,
            latestStoryAt = 0L
        )
        return ProviderCallOutcome(
            status = GatewayCallStatus.SUCCESS,
            data = snap,
            httpCode = run.httpCode,
            latencyMs = run.latencyMs,
            creditsUsed = run.creditsUsed,
            remoteRemaining = run.remoteRemaining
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
    ): ProviderCallOutcome<List<InstagramPostItem>> {
        val clean = RelayGatewayClient.sanitizeUsername(username)
        val baseLimit = if (limit <= 0) 500 else limit.coerceIn(1, 2_000)
        val knownRemaining = slot.remoteRemaining
        val safeLimit = if (knownRemaining != null && knownRemaining in 1 until baseLimit) {
            (knownRemaining - 2).coerceAtLeast(1)
        } else {
            baseLimit
        }
        val waitMs = when {
            safeLimit >= 200 -> 240_000L
            safeLimit >= 50 -> 150_000L
            else -> 90_000L
        }
        val run = runParser(
            client = client,
            slot = slot,
            apiKey = apiKey,
            tool = "instagram-posts",
            payload = mapOf(
                "directUrls" to listOf("https://www.instagram.com/$clean/"),
                "resultsType" to "posts",
                "resultsLimit" to safeLimit,
                "addParentData" to false
            ),
            globalBaseUrl = globalBaseUrl,
            maxWaitMs = waitMs,
            maxItems = safeLimit
        )
        if (!run.status.hasUsableData) {
            val preserveRemainingCredits =
                run.status == GatewayCallStatus.QUOTA_EXCEEDED && knownRemaining != null && knownRemaining > 5
            return ProviderCallOutcome(
                status = if (preserveRemainingCredits) GatewayCallStatus.API_ERROR else run.status,
                data = emptyList(),
                httpCode = run.httpCode,
                latencyMs = run.latencyMs,
                errorMessage = run.errorMessage,
                creditsUsed = run.creditsUsed,
                remoteRemaining = run.remoteRemaining,
                markQuotaExceeded = if (preserveRemainingCredits) false else run.markQuotaExceeded,
                markInvalidKey = run.markInvalidKey,
                retryAfterMs = run.retryAfterMs
            )
        }
        val out = mutableListOf<InstagramPostItem>()
        val seen = HashSet<String>()
        for (el in run.data) {
            if (!el.isJsonObject) continue
            val obj = el.asJsonObject
            val code = obj.jStr("shortCode") ?: obj.jStr("shortcode") ?: obj.jStr("code") ?: continue
            if (!seen.add(code)) continue
            val vid = ProviderHttpHelper.sanitizeMediaUrl(obj.jStr("videoUrl") ?: obj.jStr("video_url")).ifBlank { null }
            val img = ProviderHttpHelper.sanitizeMediaUrl(obj.jStr("displayUrl") ?: obj.jStr("thumbnailUrl") ?: obj.jStr("url") ?: vid)
            val isVid = vid != null || (obj.jStr("type") ?: "").lowercase(Locale.ROOT).contains("video")
            out.add(
                InstagramPostItem(
                    id = obj.jStr("id") ?: code,
                    shortcode = code,
                    mediaType = if (isVid) "video" else "image",
                    displayUrl = img,
                    videoUrl = vid,
                    caption = (obj.jStr("caption") ?: "").cleanDisplayText(),
                    timestamp = TimestampNormalizer.extractTimestampMillis(obj, "timestamp", "takenAt", fallbackMs = 0L),
                    likeCount = (obj.jLong("likesCount") ?: 0L).toInt().coerceAtLeast(0),
                    commentCount = (obj.jLong("commentsCount") ?: 0L).toInt().coerceAtLeast(0)
                )
            )
        }
        val status = when {
            out.isEmpty() -> GatewayCallStatus.EMPTY
            run.status == GatewayCallStatus.PARTIAL -> GatewayCallStatus.PARTIAL
            else -> GatewayCallStatus.SUCCESS
        }
        return ProviderCallOutcome(
            status = status,
            data = out,
            httpCode = run.httpCode,
            latencyMs = run.latencyMs,
            creditsUsed = run.creditsUsed,
            remoteRemaining = run.remoteRemaining
        )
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
        val clean = shortcode.trim().substringBefore('/').substringBefore('?')
        val baseMax = if (limit <= 0 || limit >= 10_000) 0 else limit.coerceIn(1, 10_000)
        val knownRemaining = slot.remoteRemaining
        val requestedMax = if (knownRemaining != null && knownRemaining > 0 && (baseMax == 0 || baseMax > knownRemaining)) {
            (knownRemaining - 2).coerceAtLeast(1)
        } else {
            baseMax
        }
        val waitMs = when {
            requestedMax == 0 || requestedMax >= 500 -> 240_000L
            requestedMax >= 150 -> 150_000L
            else -> 90_000L
        }
        val maxItems = if (requestedMax == 0) 25_000 else requestedMax
        val run = runParser(
            client = client,
            slot = slot,
            apiKey = apiKey,
            tool = "instagram-comments-scraper",
            payload = mapOf("shortcodes" to listOf(clean), "maxCommentsPerPost" to requestedMax),
            globalBaseUrl = globalBaseUrl,
            maxWaitMs = waitMs,
            maxItems = maxItems
        )
        if (!run.status.hasUsableData) {
            val preserveRemainingCredits =
                run.status == GatewayCallStatus.QUOTA_EXCEEDED && knownRemaining != null && knownRemaining > 5
            return ProviderCallOutcome(
                status = if (preserveRemainingCredits) GatewayCallStatus.API_ERROR else run.status,
                data = emptyList(),
                httpCode = run.httpCode,
                latencyMs = run.latencyMs,
                errorMessage = run.errorMessage,
                creditsUsed = run.creditsUsed,
                remoteRemaining = run.remoteRemaining,
                markQuotaExceeded = if (preserveRemainingCredits) false else run.markQuotaExceeded,
                markInvalidKey = run.markInvalidKey,
                retryAfterMs = run.retryAfterMs
            )
        }
        val out = mutableListOf<InstagramCommentItem>()
        val seen = HashSet<String>()
        fun appendComment(c: com.google.gson.JsonObject, fallbackParentId: String?) {
            val cid = c.jStr("id") ?: c.jStr("commentId") ?: c.jStr("pk") ?: return
            if (!seen.add(cid)) return
            val owner = c.jObj("owner") ?: c.jObj("user") ?: c.jObj("author")
            val media = ProviderHttpHelper.extractCommentMedia(c)
            val avatarUrl = ProviderHttpHelper.extractCommentAvatarUrl(c, owner)
            out.add(
                InstagramCommentItem(
                    id = cid,
                    parentCommentId = c.jStr("parentCommentId") ?: c.jStr("parent_comment_id") ?: fallbackParentId,
                    authorUsername = c.jStr("ownerUsername") ?: owner?.jStr("username") ?: c.jStr("username") ?: "instagram_user",
                    authorId = c.jStr("ownerId") ?: owner?.jStr("id") ?: owner?.jStr("pk") ?: c.jStr("userId"),
                    authorFullName = (c.jStr("ownerFullName") ?: owner?.jStr("full_name") ?: owner?.jStr("fullName") ?: c.jStr("fullName") ?: "").cleanDisplayText(),
                    authorAvatarUrl = avatarUrl,
                    isAuthorVerified = c.jBool("ownerIsVerified") || owner?.jBool("is_verified") == true || owner?.jBool("isVerified") == true || c.jBool("isVerified"),
                    text = (c.jStr("text") ?: "").cleanDisplayText(),
                    likeCount = (c.jLong("likesCount") ?: c.jLong("likeCount") ?: 0L).toInt().coerceAtLeast(0),
                    replyCount = (c.jLong("repliesCount") ?: 0L).toInt().coerceAtLeast(0),
                    createdAt = TimestampNormalizer.extractTimestampMillis(c, "timestamp", "createdAt", fallbackMs = System.currentTimeMillis()),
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
            c.jArr("replies")?.forEach { replyEl ->
                if (replyEl.isJsonObject) appendComment(replyEl.asJsonObject, cid)
            }
        }
        for (el in run.data) {
            if (el.isJsonObject) appendComment(el.asJsonObject, null)
        }
        val status = when {
            out.isEmpty() -> GatewayCallStatus.EMPTY
            run.status == GatewayCallStatus.PARTIAL -> GatewayCallStatus.PARTIAL
            else -> GatewayCallStatus.SUCCESS
        }
        return ProviderCallOutcome(
            status = status,
            data = out,
            httpCode = run.httpCode,
            latencyMs = run.latencyMs,
            creditsUsed = run.creditsUsed,
            remoteRemaining = run.remoteRemaining
        )
    }
}
