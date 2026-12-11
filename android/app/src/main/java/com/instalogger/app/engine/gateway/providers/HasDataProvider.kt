package com.instalogger.app.engine.gateway.providers

import com.google.gson.JsonObject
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

class HasDataProvider : GatewayProviderAdapter {
    override val providerId: GatewayProviderId = GatewayProviderId.HASDATA

    private fun get(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        path: String,
        params: Map<String, String>,
        globalBaseUrl: String
    ): Pair<HttpRawResult, JsonObject?> {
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
        val parsed = ProviderHttpHelper.parseJson(raw.body)?.takeIf { it.isJsonObject }?.asJsonObject
        return raw to parsed
    }

    override fun fetchUserInfo(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String
    ): ProviderCallOutcome<InstagramProfileSnapshot?> {
        val clean = RelayGatewayClient.sanitizeUsername(username)
        val (raw, obj) = get(client, slot, apiKey, "/scrape/instagram/profile", mapOf("handle" to clean), globalBaseUrl)
        if (raw.networkError != null || raw.code !in 200..299 || obj == null) {
            return ProviderHttpHelper.classifyFailure(raw, obj, null)
        }
        val u = obj.jObj("profile") ?: obj.jObj("user") ?: obj.jObj("data") ?: obj
        val avatar = ProviderHttpHelper.sanitizeMediaUrl(
            u.jStr("profilePicUrlHd") ?: u.jStr("profilePicUrl") ?: u.jStr("avatarUrl")
        ).ifBlank { null }
        val snap = InstagramProfileSnapshot(
            username = u.jStr("username") ?: clean,
            instagramId = u.jStr("id") ?: u.jStr("pk"),
            fullName = (u.jStr("fullName") ?: u.jStr("full_name") ?: "").cleanDisplayText(),
            biography = (u.jStr("biography") ?: u.jStr("bio") ?: "").cleanDisplayText(),
            isPrivate = u.jBool("isPrivate") || u.jBool("private"),
            followedByViewer = false,
            followersCount = u.jLong("followersCount") ?: u.jLong("followers") ?: 0L,
            followingCount = u.jLong("followsCount") ?: u.jLong("followingCount") ?: u.jLong("following") ?: 0L,
            mediaCount = u.jLong("postsCount") ?: u.jLong("mediaCount") ?: 0L,
            profilePicUrl = avatar,
            latestStoryAt = 0L
        )
        return ProviderCallOutcome(
            status = GatewayCallStatus.SUCCESS,
            data = snap,
            httpCode = raw.code,
            latencyMs = raw.latencyMs,
            creditsUsed = 10
        )
    }

    private fun fetchMedia(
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
        params["handle"] = clean
        if (!cursor.isNullOrBlank()) params["nextPageToken"] = cursor
        val (raw, obj) = get(client, slot, apiKey, path, params, globalBaseUrl)
        if (raw.networkError != null || raw.code !in 200..299 || obj == null) {
            return ProviderHttpHelper.classifyFailure(raw, obj, emptyList())
        }
        val arr = obj.jArr("posts") ?: obj.jArr("reels") ?: obj.jArr("items") ?: obj.jArr("data")
        val nextTok = (obj.jStr("nextPageToken") ?: obj.jObj("pagination")?.jStr("nextPageToken"))
            ?.takeIf { it.isNotBlank() && it != cursor }
        val out = mutableListOf<InstagramPostItem>()
        val seen = HashSet<String>()
        arr?.forEach { el ->
            if (!el.isJsonObject) return@forEach
            val item = el.asJsonObject
            val code = item.jStr("shortCode") ?: item.jStr("shortcode") ?: item.jStr("code") ?: return@forEach
            if (!seen.add(code)) return@forEach
            val vid = ProviderHttpHelper.sanitizeMediaUrl(item.jStr("videoUrl")).ifBlank { null }
            val img = ProviderHttpHelper.sanitizeMediaUrl(item.jStr("displayUrl") ?: item.jStr("thumbnailUrl") ?: item.jStr("imageUrl") ?: vid)
            val slides = mutableListOf<CarouselSlideHint>()
            item.jArr("childPosts")?.forEachIndexed { idx, chEl ->
                if (!chEl.isJsonObject) return@forEachIndexed
                val ch = chEl.asJsonObject
                val cVid = ProviderHttpHelper.sanitizeMediaUrl(ch.jStr("videoUrl")).ifBlank { null }
                val cImg = ProviderHttpHelper.sanitizeMediaUrl(ch.jStr("displayUrl") ?: ch.jStr("imageUrl") ?: cVid)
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
            val isVid = vid != null || (item.jStr("type") ?: "").lowercase(Locale.ROOT).contains("video")
            out.add(
                InstagramPostItem(
                    id = item.jStr("id") ?: code,
                    shortcode = code,
                    mediaType = if (slides.size > 1) "carousel" else if (isVid) "video" else "image",
                    displayUrl = img,
                    videoUrl = vid,
                    caption = (item.jStr("caption") ?: "").cleanDisplayText(),
                    timestamp = TimestampNormalizer.extractTimestampMillis(item, "timestamp", "takenAt", fallbackMs = 0L),
                    likeCount = (item.jLong("likesCount") ?: 0L).toInt().coerceAtLeast(0),
                    commentCount = (item.jLong("commentsCount") ?: 0L).toInt().coerceAtLeast(0),
                    slides = slides
                )
            )
        }
        val status = when {
            out.isEmpty() -> GatewayCallStatus.EMPTY
            !nextTok.isNullOrBlank() -> GatewayCallStatus.PARTIAL
            else -> GatewayCallStatus.SUCCESS
        }
        return ProviderCallOutcome(
            status = status,
            data = out,
            httpCode = raw.code,
            latencyMs = raw.latencyMs,
            creditsUsed = 10,
            hasNextPage = !nextTok.isNullOrBlank(),
            nextCursor = nextTok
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
        fetchMedia(client, slot, apiKey, "/scrape/instagram/posts", username, globalBaseUrl, cursor)

    override fun fetchReels(
        client: OkHttpClient,
        slot: GatewayKeySlot,
        apiKey: String,
        username: String,
        globalBaseUrl: String,
        cursor: String?,
        limit: Int
    ): ProviderCallOutcome<List<InstagramPostItem>> =
        fetchMedia(client, slot, apiKey, "/scrape/instagram/reels", username, globalBaseUrl, cursor)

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
        params["includeMusic"] = "false"
        if (!cursor.isNullOrBlank()) params["nextPageToken"] = cursor
        val (raw, obj) = get(
            client, slot, apiKey, "/scrape/instagram/comments",
            params,
            globalBaseUrl
        )
        if (raw.networkError != null || raw.code !in 200..299 || obj == null) {
            return ProviderHttpHelper.classifyFailure(raw, obj, emptyList())
        }
        val arr = obj.jArr("comments") ?: obj.jArr("items")
        val nextTok = (obj.jStr("nextPageToken") ?: obj.jObj("pagination")?.jStr("nextPageToken"))
            ?.takeIf { it.isNotBlank() && it != cursor }
        val out = mutableListOf<InstagramCommentItem>()
        val seen = HashSet<String>()
        fun appendComment(c: com.google.gson.JsonObject, fallbackParentId: String?) {
            val cid = c.jStr("id") ?: c.jStr("pk") ?: return
            if (!seen.add(cid)) return
            val owner = c.jObj("owner") ?: c.jObj("user") ?: c.jObj("author")
            val media = ProviderHttpHelper.extractCommentMedia(c)
            val avatarUrl = ProviderHttpHelper.extractCommentAvatarUrl(c, owner)
            out.add(
                InstagramCommentItem(
                    id = cid,
                    parentCommentId = c.jStr("parentCommentId") ?: c.jStr("parent_comment_id") ?: fallbackParentId,
                    authorUsername = c.jStr("ownerUsername") ?: owner?.jStr("username") ?: c.jStr("username") ?: "instagram_user",
                    authorId = c.jStr("ownerId") ?: owner?.jStr("id") ?: owner?.jStr("pk"),
                    authorFullName = (c.jStr("ownerFullName") ?: owner?.jStr("full_name") ?: owner?.jStr("fullName") ?: "").cleanDisplayText(),
                    authorAvatarUrl = avatarUrl,
                    isAuthorVerified = c.jBool("ownerIsVerified") || owner?.jBool("is_verified") == true || owner?.jBool("isVerified") == true,
                    text = (c.jStr("text") ?: "").cleanDisplayText(),
                    likeCount = (c.jLong("likesCount") ?: c.jLong("likeCount") ?: 0L).toInt().coerceAtLeast(0),
                    replyCount = (c.jLong("repliesCount") ?: c.jLong("replyCount") ?: 0L).toInt().coerceAtLeast(0),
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
        arr?.forEach { el ->
            if (el.isJsonObject) appendComment(el.asJsonObject, null)
        }
        val status = when {
            out.isEmpty() -> GatewayCallStatus.EMPTY
            !nextTok.isNullOrBlank() -> GatewayCallStatus.PARTIAL
            else -> GatewayCallStatus.SUCCESS
        }
        return ProviderCallOutcome(
            status = status,
            data = out,
            httpCode = raw.code,
            latencyMs = raw.latencyMs,
            creditsUsed = 10,
            hasNextPage = !nextTok.isNullOrBlank(),
            nextCursor = nextTok
        )
    }
}
