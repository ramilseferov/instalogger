package com.instalogger.app.engine.gateway.providers

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.instalogger.app.engine.InstagramCommentItem
import com.instalogger.app.engine.InstagramHighlight
import com.instalogger.app.engine.InstagramHighlightItem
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

class ApiShProvider : GatewayProviderAdapter {
    override val providerId: GatewayProviderId = GatewayProviderId.APISH

    private data class RawGet(
        val ok: Boolean,
        val raw: HttpRawResult,
        val parsed: JsonElement?,
        val creditsUsed: Int,
        val remoteRemaining: Int?
    )

    private fun get(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        path: String,
        params: Map<String, String>,
        globalBaseUrl: String,
        zeroCredit: Boolean = false
    ): RawGet {
        val base = resolveBaseUrl(slot, globalBaseUrl)
        val url = "$base/${path.trimStart('/')}"
        val raw = ProviderHttpHelper.execute(
            client = client,
            method = "GET",
            url = url,
            expectedHost = ProviderHttpHelper.expectedHost(base),
            authHeaders = mapOf("x-api-key" to apiKey),
            queryParams = params
        )
        val parsed = ProviderHttpHelper.parseJson(raw.body)
        val hdrUsed = raw.headers["x-credits-used"]?.trim()?.toDoubleOrNull()?.toInt()?.coerceAtLeast(0)
        val hdrRem = raw.headers["x-credits-remaining"]?.trim()?.toDoubleOrNull()?.toInt()?.coerceAtLeast(0)
        val ok = raw.networkError == null && raw.code in 200..299 && parsed != null
        val spent = when {
            zeroCredit -> 0
            !ok && (raw.code >= 500 || raw.code in listOf(0, 401, 402, 403, 429)) -> 0
            ok -> hdrUsed ?: 1
            else -> hdrUsed ?: 0
        }
        return RawGet(ok, raw, parsed, spent, hdrRem)
    }

    override fun syncQuota(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<QuotaSyncSnapshot?> {
        val res = get(client, slot, apiKey, "/v1/account", emptyMap(), globalBaseUrl, zeroCredit = true)
        if (!res.ok || res.parsed == null || !res.parsed.isJsonObject) {
            return ProviderHttpHelper.classifyFailure(res.raw, res.parsed, null, zeroCredit = true)
        }
        val root = res.parsed.asJsonObject
        val creditsObj = root.jObj("credits") ?: root
        var rem = (creditsObj.jLong("remaining") ?: creditsObj.jLong("credits_remaining"))?.toInt()?.coerceAtLeast(0)
        var used = (creditsObj.jLong("used") ?: creditsObj.jLong("credits_used"))?.toInt()?.coerceAtLeast(0)
        val limit = (creditsObj.jLong("limit") ?: creditsObj.jLong("monthly_limit") ?: creditsObj.jLong("quota"))?.toInt()?.coerceAtLeast(0)
        if (rem == null && limit != null && used != null) rem = (limit - used).coerceAtLeast(0)
        if (used == null && limit != null && rem != null) used = (limit - rem).coerceAtLeast(0)
        val plan = root.jStr("plan") ?: creditsObj.jStr("plan")
        val finalRem = rem ?: res.remoteRemaining
        return ProviderCallOutcome(
            status = GatewayCallStatus.SUCCESS,
            data = QuotaSyncSnapshot(finalRem, used, limit, plan),
            httpCode = res.raw.code,
            latencyMs = res.raw.latencyMs,
            creditsUsed = 0,
            remoteRemaining = finalRem,
            remoteUsed = used,
            remoteLimit = limit,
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
        val res = get(
            client, slot, apiKey, "/instagram/v1/user",
            mapOf("username" to clean, "raw" to "0"),
            globalBaseUrl
        )
        if (!res.ok || res.parsed == null || !res.parsed.isJsonObject) {
            return ProviderHttpHelper.classifyFailure(res.raw, res.parsed, null)
        }
        val root = res.parsed.asJsonObject
        val u = unwrapObj(root, listOf("user", "data", "profile")) ?: root
        val uid = u.jStr("id") ?: u.jStr("pk") ?: u.jStr("user_id")
        val uname = u.jStr("username") ?: clean
        val fullName = (u.jStr("full_name") ?: u.jStr("fullName") ?: "").cleanDisplayText()
        val bio = (u.jStr("biography") ?: u.jStr("bio") ?: "").cleanDisplayText()
        val avatar = ProviderHttpHelper.sanitizeMediaUrl(
            u.jStr("profile_pic_url_hd") ?: u.jStr("profile_pic_url") ?: u.jStr("avatar_url") ?: u.jStr("avatarUrl")
        ).ifBlank { null }
        val followers = u.jLong("follower_count") ?: u.jLong("followers_count") ?: u.jLong("followers")
            ?: u.jObj("edge_followed_by")?.jLong("count") ?: 0L
        val following = u.jLong("following_count") ?: u.jLong("followings_count") ?: u.jLong("following")
            ?: u.jObj("edge_follow")?.jLong("count") ?: 0L
        val postsCnt = u.jLong("media_count") ?: u.jLong("posts_count") ?: u.jLong("posts")
            ?: u.jObj("edge_owner_to_timeline_media")?.jLong("count") ?: 0L
        val isPrivate = u.jBool("is_private") || u.jBool("isPrivate")

        if (uid.isNullOrBlank() && avatar == null && followers == 0L && postsCnt == 0L && fullName.isEmpty() && bio.isEmpty()) {
            return ProviderCallOutcome(
                status = GatewayCallStatus.NOT_FOUND,
                data = null,
                httpCode = res.raw.code,
                latencyMs = res.raw.latencyMs,
                errorMessage = "Empty profile returned",
                creditsUsed = res.creditsUsed,
                remoteRemaining = res.remoteRemaining
            )
        }
        return ProviderCallOutcome(
            status = GatewayCallStatus.SUCCESS,
            data = InstagramProfileSnapshot(
                username = uname,
                instagramId = uid,
                fullName = fullName,
                biography = bio,
                isPrivate = isPrivate,
                followedByViewer = false,
                followersCount = followers,
                followingCount = following,
                mediaCount = postsCnt,
                profilePicUrl = avatar,
                latestStoryAt = 0L
            ),
            httpCode = res.raw.code,
            latencyMs = res.raw.latencyMs,
            creditsUsed = res.creditsUsed,
            remoteRemaining = res.remoteRemaining
        )
    }

    private fun parseMediaList(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        path: String,
        username: String,
        globalBaseUrl: String,
        cursor: String? = null
    ): ProviderCallOutcome<List<InstagramPostItem>> {
        val clean = RelayGatewayClient.sanitizeUsername(username)
        val params = LinkedHashMap<String, String>()
        params["username"] = clean
        params["raw"] = "0"
        if (!cursor.isNullOrBlank()) params["cursor"] = cursor
        val res = get(client, slot, apiKey, path, params, globalBaseUrl)
        if (!res.ok || res.parsed == null) {
            return ProviderHttpHelper.classifyFailure(res.raw, res.parsed, emptyList())
        }
        val container = if (res.parsed.isJsonObject) {
            val o = res.parsed.asJsonObject
            o.jObj("data") ?: o
        } else null
        val arr = when {
            container != null -> container.jArr("items") ?: container.jArr("posts") ?: container.jArr("reels") ?: container.jArr("edges")
            res.parsed.isJsonArray -> res.parsed.asJsonArray
            else -> null
        }
        val rawNextCur = container?.jStr("next_cursor")
            ?: container?.jStr("end_cursor")
            ?: container?.jObj("pagination")?.jStr("next_cursor")
            ?: container?.jObj("page_info")?.jStr("end_cursor")
            ?: container?.jStr("cursor")
        val nextCur = rawNextCur?.takeIf { it.isNotBlank() && it != cursor }
        val hasMore = (container?.jBool("has_more") == true || container?.jBool("has_next_page") == true || !nextCur.isNullOrBlank()) && !nextCur.isNullOrBlank()

        val out = mutableListOf<InstagramPostItem>()
        val seen = HashSet<String>()
        if (arr != null) {
            for (el in arr) {
                if (!el.isJsonObject) continue
                val rawObj = el.asJsonObject
                val obj = rawObj.jObj("node") ?: rawObj
                val code = obj.jStr("shortcode") ?: obj.jStr("code") ?: continue
                if (!seen.add(code)) continue
                val id = obj.jStr("id") ?: obj.jStr("pk") ?: code
                val rawType = (obj.jStr("media_type") ?: obj.jStr("type") ?: obj.jStr("__typename") ?: "").lowercase(Locale.ROOT)
                val videoUrl = ProviderHttpHelper.sanitizeMediaUrl(obj.jStr("video_url") ?: obj.jStr("videoUrl")).ifBlank { null }
                val displayUrl = ProviderHttpHelper.sanitizeMediaUrl(
                    obj.jStr("display_url") ?: obj.jStr("thumbnail_url") ?: obj.jStr("image_url") ?: obj.jStr("url") ?: videoUrl
                )
                val slides = mutableListOf<CarouselSlideHint>()
                val chArr = obj.jArr("children") ?: obj.jArr("carousel_media")
                chArr?.forEachIndexed { idx, chEl ->
                    if (!chEl.isJsonObject) return@forEachIndexed
                    val c = chEl.asJsonObject
                    val cVid = ProviderHttpHelper.sanitizeMediaUrl(c.jStr("video_url") ?: c.jStr("videoUrl")).ifBlank { null }
                    val cImg = ProviderHttpHelper.sanitizeMediaUrl(c.jStr("display_url") ?: c.jStr("image_url") ?: c.jStr("url") ?: cVid)
                    if (cImg.isNotBlank() || cVid != null) {
                        slides.add(
                            CarouselSlideHint(
                                position = idx,
                                mediaType = if (cVid != null || c.jBool("is_video")) "video" else "image",
                                displayUrl = cImg.ifBlank { cVid.orEmpty() },
                                videoUrl = cVid,
                                width = (c.jLong("width") ?: 0L).toInt(),
                                height = (c.jLong("height") ?: 0L).toInt()
                            )
                        )
                    }
                }
                val isVid = obj.jBool("is_video") || rawType.contains("video") || rawType.contains("reel") || videoUrl != null
                val mediaType = when {
                    slides.size > 1 || rawType.contains("carousel") || rawType.contains("sidecar") -> "carousel"
                    isVid -> "video"
                    else -> "image"
                }
                val caption = (obj.jStr("caption") ?: obj.jObj("caption")?.jStr("text") ?: "").cleanDisplayText()
                val takenAtMs = TimestampNormalizer.extractTimestampMillis(
                    obj, "taken_at", "taken_at_timestamp", "timestamp", "created_at", fallbackMs = 0L
                )
                val likes = (obj.jLong("like_count") ?: obj.jLong("likes") ?: obj.jLong("likes_count") ?: 0L).toInt().coerceAtLeast(0)
                val comments = (obj.jLong("comment_count") ?: obj.jLong("comments") ?: obj.jLong("comments_count") ?: 0L).toInt().coerceAtLeast(0)

                out.add(
                    InstagramPostItem(
                        id = id,
                        shortcode = code,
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
        }
        val status = when {
            out.isEmpty() -> GatewayCallStatus.EMPTY
            hasMore -> GatewayCallStatus.PARTIAL
            else -> GatewayCallStatus.SUCCESS
        }
        return ProviderCallOutcome(
            status = status,
            data = out,
            httpCode = res.raw.code,
            latencyMs = res.raw.latencyMs,
            creditsUsed = res.creditsUsed,
            remoteRemaining = res.remoteRemaining,
            hasNextPage = hasMore,
            nextCursor = nextCur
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
        parseMediaList(client, slot, apiKey, "/instagram/v1/user/posts", username, globalBaseUrl, cursor)

    override fun fetchReels(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String,
        cursor: String?,
        limit: Int
    ): ProviderCallOutcome<List<InstagramPostItem>> =
        parseMediaList(client, slot, apiKey, "/instagram/v1/user/reels", username, globalBaseUrl, cursor)

    override fun fetchHighlights(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<InstagramHighlight>> {
        val clean = RelayGatewayClient.sanitizeUsername(username)
        val res = get(client, slot, apiKey, "/instagram/v1/user/highlights", mapOf("username" to clean, "raw" to "0"), globalBaseUrl)
        if (!res.ok || res.parsed == null) {
            return ProviderHttpHelper.classifyFailure(res.raw, res.parsed, emptyList())
        }
        val container = if (res.parsed.isJsonObject) {
            val o = res.parsed.asJsonObject
            o.jObj("data") ?: o
        } else null
        val arr = when {
            container != null -> container.jArr("highlights") ?: container.jArr("items") ?: container.jArr("tray")
            res.parsed.isJsonArray -> res.parsed.asJsonArray
            else -> null
        }
        val out = mutableListOf<InstagramHighlight>()
        val seen = HashSet<String>()
        arr?.forEach { el ->
            if (!el.isJsonObject) return@forEach
            val obj = el.asJsonObject
            val rawId = obj.jStr("id") ?: obj.jStr("highlight_id") ?: obj.jStr("pk") ?: return@forEach
            val fullId = RelayGatewayClient.normalizeHighlightId(rawId)
            if (!seen.add(fullId)) return@forEach
            val cover = ProviderHttpHelper.sanitizeMediaUrl(
                obj.jStr("cover_url") ?: obj.jStr("coverUrl") ?: obj.jStr("thumbnail_url")
            ).ifBlank { null }
            out.add(
                InstagramHighlight(
                    id = fullId,
                    title = (obj.jStr("title") ?: "Highlight").cleanDisplayText().ifBlank { "Highlight" },
                    coverUrl = cover,
                    mediaCount = (obj.jLong("media_count") ?: obj.jLong("count") ?: 0L).toInt().coerceAtLeast(0)
                )
            )
        }
        return ProviderCallOutcome(
            status = if (out.isEmpty()) GatewayCallStatus.EMPTY else GatewayCallStatus.SUCCESS,
            data = out,
            httpCode = res.raw.code,
            latencyMs = res.raw.latencyMs,
            creditsUsed = res.creditsUsed,
            remoteRemaining = res.remoteRemaining
        )
    }

    override fun fetchHighlightStories(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        highlightId: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<List<InstagramHighlightItem>> {
        val fullId = RelayGatewayClient.normalizeHighlightId(highlightId)
        val numericId = fullId.removePrefix("highlight:")
        val res = get(client, slot, apiKey, "/instagram/v1/highlight", mapOf("id" to numericId, "raw" to "0"), globalBaseUrl)
        if (!res.ok || res.parsed == null) {
            return ProviderHttpHelper.classifyFailure(res.raw, res.parsed, emptyList())
        }
        val container = if (res.parsed.isJsonObject) {
            val o = res.parsed.asJsonObject
            o.jObj("data") ?: o
        } else null
        val arr = when {
            container != null -> container.jArr("items") ?: container.jArr("stories")
            res.parsed.isJsonArray -> res.parsed.asJsonArray
            else -> null
        }
        val out = mutableListOf<InstagramHighlightItem>()
        val seen = HashSet<String>()
        arr?.forEach { el ->
            if (!el.isJsonObject) return@forEach
            val obj = el.asJsonObject
            val sid = obj.jStr("id") ?: obj.jStr("pk") ?: return@forEach
            if (!seen.add(sid)) return@forEach
            val vid = ProviderHttpHelper.sanitizeMediaUrl(obj.jStr("video_url") ?: obj.jStr("videoUrl"))
            val img = ProviderHttpHelper.sanitizeMediaUrl(obj.jStr("image_url") ?: obj.jStr("display_url") ?: obj.jStr("thumbnail_url") ?: obj.jStr("url"))
            val isVid = obj.jBool("is_video") || vid.isNotBlank() || obj.jStr("media_type")?.lowercase(Locale.ROOT) in listOf("video", "2")
            val primary = if (isVid && vid.isNotBlank()) vid else img.ifBlank { vid }
            if (primary.isBlank()) return@forEach
            val takenMs = TimestampNormalizer.extractTimestampMillis(obj, "taken_at", "timestamp", fallbackMs = 0L)
            out.add(
                InstagramHighlightItem(
                    id = sid,
                    highlightId = fullId,
                    mediaType = if (isVid) "video" else "image",
                    mediaUrl = primary,
                    takenAt = takenMs
                )
            )
        }
        return ProviderCallOutcome(
            status = if (out.isEmpty()) GatewayCallStatus.EMPTY else GatewayCallStatus.SUCCESS,
            data = out,
            httpCode = res.raw.code,
            latencyMs = res.raw.latencyMs,
            creditsUsed = res.creditsUsed,
            remoteRemaining = res.remoteRemaining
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
        val params = LinkedHashMap<String, String>()
        params["url"] = "https://www.instagram.com/p/$clean/"
        params["raw"] = "0"
        if (!cursor.isNullOrBlank()) params["cursor"] = cursor
        val res = get(
            client, slot, apiKey, "/instagram/v1/comments",
            params,
            globalBaseUrl
        )
        if (!res.ok || res.parsed == null) {
            return ProviderHttpHelper.classifyFailure(res.raw, res.parsed, emptyList())
        }
        val container = if (res.parsed.isJsonObject) {
            val o = res.parsed.asJsonObject
            o.jObj("data") ?: o
        } else null
        val arr = when {
            container != null -> container.jArr("comments") ?: container.jArr("items")
            res.parsed.isJsonArray -> res.parsed.asJsonArray
            else -> null
        }
        val rawNextCur = container?.jStr("next_cursor")
            ?: container?.jStr("end_cursor")
            ?: container?.jObj("pagination")?.jStr("next_cursor")
            ?: container?.jObj("page_info")?.jStr("end_cursor")
            ?: container?.jStr("cursor")
        val nextCur = rawNextCur?.takeIf { it.isNotBlank() && it != cursor }
        val hasMore = (container?.jBool("has_more") == true || container?.jBool("has_next_page") == true || !nextCur.isNullOrBlank()) && !nextCur.isNullOrBlank()

        val out = mutableListOf<InstagramCommentItem>()
        val seen = HashSet<String>()
        fun appendComment(c: JsonObject, fallbackParentId: String?) {
            val cid = c.jStr("id") ?: c.jStr("pk") ?: return
            if (!seen.add(cid)) return
            val author = c.jObj("user") ?: c.jObj("owner") ?: c.jObj("author")
            val uname = author?.jStr("username") ?: c.jStr("ownerUsername") ?: c.jStr("username") ?: "instagram_user"
            val createdMs = TimestampNormalizer.extractTimestampMillis(c, "created_at", "timestamp", fallbackMs = System.currentTimeMillis())
            val media = ProviderHttpHelper.extractCommentMedia(c)
            val avatarUrl = ProviderHttpHelper.extractCommentAvatarUrl(c, author)
            out.add(
                InstagramCommentItem(
                    id = cid,
                    parentCommentId = c.jStr("parent_comment_id") ?: c.jStr("parentCommentId") ?: fallbackParentId,
                    authorUsername = uname,
                    authorId = author?.jStr("id") ?: author?.jStr("pk") ?: c.jStr("ownerId"),
                    authorFullName = (author?.jStr("full_name") ?: author?.jStr("fullName") ?: c.jStr("ownerFullName") ?: "").cleanDisplayText(),
                    authorAvatarUrl = avatarUrl,
                    isAuthorVerified = author?.jBool("is_verified") == true || author?.jBool("isVerified") == true || c.jBool("ownerIsVerified"),
                    text = (c.jStr("text") ?: "").cleanDisplayText(),
                    likeCount = (c.jLong("like_count") ?: c.jLong("likes") ?: c.jLong("likesCount") ?: 0L).toInt().coerceAtLeast(0),
                    replyCount = (c.jLong("reply_count") ?: c.jLong("replies_count") ?: c.jLong("repliesCount") ?: 0L).toInt().coerceAtLeast(0),
                    createdAt = createdMs,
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
            (c.jArr("replies") ?: c.jArr("preview_child_comments"))?.forEach { replyEl ->
                if (replyEl.isJsonObject) appendComment(replyEl.asJsonObject, cid)
            }
        }
        arr?.forEach { el ->
            if (el.isJsonObject) appendComment(el.asJsonObject, null)
        }
        val status = when {
            out.isEmpty() -> GatewayCallStatus.EMPTY
            hasMore -> GatewayCallStatus.PARTIAL
            else -> GatewayCallStatus.SUCCESS
        }
        return ProviderCallOutcome(
            status = status,
            data = out,
            httpCode = res.raw.code,
            latencyMs = res.raw.latencyMs,
            creditsUsed = res.creditsUsed,
            remoteRemaining = res.remoteRemaining,
            hasNextPage = hasMore,
            nextCursor = nextCur
        )
    }

    private fun unwrapObj(root: JsonObject, keys: List<String>): JsonObject? {
        var cur: JsonObject = root
        repeat(2) {
            var matched = false
            for (k in keys) {
                val child = cur.jObj(k)
                if (child != null) {
                    cur = child
                    matched = true
                    break
                }
            }
            if (!matched) return cur
        }
        return cur
    }
}
