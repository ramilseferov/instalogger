package com.instalogger.app.engine

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.instalogger.app.util.TimestampNormalizer
import com.instalogger.app.util.cleanDisplayText
import java.util.regex.Pattern

/**
 * Pure JSON, SSR HTML, and embed HTML parsers for Instagram highlights, stories,
 * comments (with media/GIF attachments), reposts, and best-resolution HD avatars.
 */
internal object InstagramContentParsers {
    private const val TAG = "InstagramParsers"
    private val gson = Gson()

    fun parseHighlightsFromJsonText(raw: String): List<InstagramHighlight> {
        val list = mutableListOf<InstagramHighlight>()
        val seenIds = hashSetOf<String>()

        fun pushNode(node: JsonObject) {
            val rawId = node.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim()
                ?: node.get("pk")?.takeIf { !it.isJsonNull }?.asString?.trim()
                ?: return
            if (rawId.isBlank()) return
            val normalizedId = if (rawId.startsWith("highlight:")) rawId else "highlight:$rawId"
            if (!seenIds.add(normalizedId)) return

            val title = node.get("title")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText()?.ifBlank { "Highlight" } ?: "Highlight"
            val coverUrl = node.get("cover_media_cropped_thumbnail_url")?.takeIf { !it.isJsonNull }?.asString
                ?: node.getAsJsonObject("cover_media")?.get("thumbnail_src")?.takeIf { !it.isJsonNull }?.asString
                ?: node.getAsJsonObject("cover_media")?.getAsJsonObject("cropped_image_version")?.get("url")?.takeIf { !it.isJsonNull }?.asString
                ?: node.getAsJsonObject("cover_media")?.getAsJsonObject("full_image_version")?.get("url")?.takeIf { !it.isJsonNull }?.asString
                ?: node.getAsJsonObject("cover_media_cropped_thumbnail")?.get("url")?.takeIf { !it.isJsonNull }?.asString
            val count = node.get("media_count")?.takeIf { !it.isJsonNull }?.asInt ?: 0
            list.add(
                InstagramHighlight(
                    id = normalizedId,
                    title = title,
                    coverUrl = coverUrl,
                    mediaCount = count
                )
            )
        }

        fun walk(elem: JsonElement?) {
            if (elem == null) return
            when {
                elem.isJsonObject -> {
                    val obj = elem.asJsonObject
                    val connKeys = listOf(
                        "lox_highlights_connection",
                        "edge_highlight_reels",
                        "xdt_api__v1__highlights__highlights_tray__connection",
                        "highlights"
                    )
                    for (k in connKeys) {
                        val conn = obj.get(k)?.takeIf { it.isJsonObject }?.asJsonObject
                        conn?.getAsJsonArray("edges")?.forEach { edgeEl ->
                            edgeEl.takeIf { it.isJsonObject }?.asJsonObject
                                ?.get("node")?.takeIf { it.isJsonObject }?.asJsonObject
                                ?.let(::pushNode)
                        }
                    }
                    obj.get("xdt_api__v1__highlights__highlights_tray")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?.getAsJsonArray("tray")?.forEach { el ->
                            el.takeIf { it.isJsonObject }?.asJsonObject?.let(::pushNode)
                        }
                    obj.get("tray")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { el ->
                        val node = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                        val idStr = node.get("id")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val rType = node.get("reel_type")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        if (idStr.startsWith("highlight:") || rType == "highlight_reel") {
                            pushNode(node)
                        }
                    }
                    for ((_, v) in obj.entrySet()) {
                        walk(v)
                    }
                }
                elem.isJsonArray -> {
                    for (child in elem.asJsonArray) {
                        walk(child)
                    }
                }
            }
        }

        val cleaned = raw.trim().removePrefix("for (;;);").trim()
        val parsedWhole = try {
            walk(gson.fromJson(cleaned, JsonElement::class.java))
            true
        } catch (_: Exception) {
            false
        }
        if (!parsedWhole) {
            for (line in cleaned.lineSequence()) {
                val trimmed = line.trim()
                if (!trimmed.startsWith("{")) continue
                try {
                    walk(gson.fromJson(trimmed, JsonElement::class.java))
                } catch (_: Exception) {
                }
            }
        }
        return list
    }

    fun parseHighlightsFromSsrHtml(html: String): List<InstagramHighlight> {
        val list = mutableListOf<InstagramHighlight>()
        val seenIds = hashSetOf<String>()

        val scriptPattern = Pattern.compile("<script[^>]*type=\"application/json\"[^>]*>(.*?)</script>", Pattern.DOTALL)
        val matcher = scriptPattern.matcher(html)
        while (matcher.find()) {
            val raw = matcher.group(1) ?: continue
            if (!raw.contains("lox_highlights_connection") &&
                !raw.contains("edge_highlight_reels") &&
                !raw.contains("highlights_tray") &&
                !raw.contains("highlight:")
            ) continue
            for (hl in parseHighlightsFromJsonText(raw)) {
                if (seenIds.add(hl.id)) {
                    list.add(hl)
                }
            }
        }

        return list
    }


    fun parseReelsMediaJson(body: String, highlightId: String, reelKey: String): List<InstagramHighlightItem> {
        val list = mutableListOf<InstagramHighlightItem>()
        val root = gson.fromJson(body, JsonObject::class.java) ?: return emptyList()

        // Format A: { "reels": { "highlight:123": { "items": [...] } } }
        val reelsObj = root.getAsJsonObject("reels")
        val targetReel = reelsObj?.getAsJsonObject(reelKey)
            ?: reelsObj?.entrySet()?.firstOrNull()?.value?.asJsonObject
        targetReel?.getAsJsonArray("items")?.forEach { el ->
            el.asJsonObject?.let { parseSingleStoryNode(it, highlightId)?.let(list::add) }
        }
        if (list.isNotEmpty()) return list

        // Format B: { "reels_media": [ { "items": [...] } ] }
        root.getAsJsonArray("reels_media")?.forEach { reelEl ->
            reelEl.asJsonObject?.getAsJsonArray("items")?.forEach { el ->
                el.asJsonObject?.let { parseSingleStoryNode(it, highlightId)?.let(list::add) }
            }
        }
        if (list.isNotEmpty()) return list

        // Format C: { "reel": { "items": [...] } }
        root.getAsJsonObject("reel")?.getAsJsonArray("items")?.forEach { el ->
            el.asJsonObject?.let { parseSingleStoryNode(it, highlightId)?.let(list::add) }
        }
        return list
    }

    fun parseStoriesFromJsonElement(raw: String, highlightId: String): List<InstagramHighlightItem> {
        val list = mutableListOf<InstagramHighlightItem>()
        val seenIds = hashSetOf<String>()

        fun collectItems(arr: com.google.gson.JsonArray?) {
            arr?.forEach { itemEl ->
                val itemObj = itemEl.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                val parsed = parseSingleStoryNode(itemObj, highlightId)
                if (parsed != null && seenIds.add(parsed.id)) {
                    list.add(parsed)
                }
            }
        }

        fun walk(elem: JsonElement?) {
            if (elem == null) return
            when {
                elem.isJsonObject -> {
                    val obj = elem.asJsonObject
                    obj.get("xdt_api__v1__feed__reels_media__connection")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?.getAsJsonArray("edges")?.forEach { edgeEl ->
                            collectItems(edgeEl.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonObject("node")?.getAsJsonArray("items"))
                        }
                    obj.get("xdt_api__v1__feed__reels_media")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?.getAsJsonArray("reels_media")?.forEach { reelEl ->
                            collectItems(reelEl.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonArray("items"))
                        }
                    obj.get("reels_media")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { reelEl ->
                        collectItems(reelEl.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonArray("items"))
                    }
                    obj.get("reels")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.forEach { (_, v) ->
                        collectItems(v.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonArray("items"))
                    }
                    obj.get("reel")?.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonArray("items")?.let(::collectItems)
                    for ((_, v) in obj.entrySet()) {
                        walk(v)
                    }
                }
                elem.isJsonArray -> {
                    for (child in elem.asJsonArray) {
                        walk(child)
                    }
                }
            }
        }

        val cleaned = raw.trim().removePrefix("for (;;);").trim()
        val parsedWhole = try {
            walk(gson.fromJson(cleaned, JsonElement::class.java))
            true
        } catch (_: Exception) {
            false
        }
        if (!parsedWhole) {
            for (line in cleaned.lineSequence()) {
                val trimmed = line.trim()
                if (!trimmed.startsWith("{")) continue
                try {
                    walk(gson.fromJson(trimmed, JsonElement::class.java))
                } catch (_: Exception) {
                }
            }
        }
        return list
    }

    fun parseHighlightStoriesFromSsrHtml(html: String, highlightId: String): List<InstagramHighlightItem> {
        val list = mutableListOf<InstagramHighlightItem>()
        val seenIds = hashSetOf<String>()

        val scriptPattern = Pattern.compile("<script[^>]*type=\"application/json\"[^>]*>(.*?)</script>", Pattern.DOTALL)
        val matcher = scriptPattern.matcher(html)
        while (matcher.find()) {
            val raw = matcher.group(1) ?: continue
            if (!raw.contains("xdt_api__v1__feed__reels_media__connection") &&
                !raw.contains("xdt_api__v1__feed__reels_media") &&
                !raw.contains("reels_media")
            ) continue
            for (item in parseStoriesFromJsonElement(raw, highlightId)) {
                if (seenIds.add(item.id)) {
                    list.add(item)
                }
            }
        }
        return list
    }

    fun parseSingleStoryNode(obj: JsonObject, highlightId: String): InstagramHighlightItem? {
        val id = obj.get("pk")?.takeIf { !it.isJsonNull }?.asString
            ?: obj.get("id")?.takeIf { !it.isJsonNull }?.asString
            ?: return null

        val vidUrl = obj.getAsJsonArray("video_versions")?.firstOrNull()?.asJsonObject?.get("url")?.takeIf { !it.isJsonNull }?.asString
            ?: obj.getAsJsonArray("video_resources")?.firstOrNull()?.asJsonObject?.get("src")?.takeIf { !it.isJsonNull }?.asString
            ?: obj.get("video_url")?.takeIf { !it.isJsonNull }?.asString

        val imgUrl = obj.getAsJsonObject("image_versions2")?.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject?.get("url")?.takeIf { !it.isJsonNull }?.asString
            ?: obj.get("display_url")?.takeIf { !it.isJsonNull }?.asString
            ?: obj.get("display_uri")?.takeIf { !it.isJsonNull }?.asString

        val isVideo = !vidUrl.isNullOrBlank() ||
            (obj.get("is_video")?.takeIf { !it.isJsonNull }?.asBoolean == true) ||
            (obj.get("media_type")?.takeIf { !it.isJsonNull }?.asInt == 2)

        val cdnUrl = if (isVideo && !vidUrl.isNullOrBlank()) vidUrl else (imgUrl ?: "")
        if (cdnUrl.isBlank()) return null

        val takenAtMs = TimestampNormalizer.extractTimestampMillis(
            obj,
            "taken_at",
            "takenAt",
            "taken_at_timestamp",
            "created_at",
            "createdAt",
            "device_timestamp",
            fallbackMs = System.currentTimeMillis()
        )

        return InstagramHighlightItem(
            id = id,
            highlightId = highlightId,
            mediaType = if (isVideo) "video" else "image",
            mediaUrl = cdnUrl,
            takenAt = takenAtMs
        )
    }


    private fun JsonObject.safeObj(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.safeArr(key: String): com.google.gson.JsonArray? =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonObject.safeStr(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.safeInt(key: String): Int? =
        runCatching { get(key)?.takeIf { it.isJsonPrimitive }?.asInt }.getOrNull()

    private fun JsonObject.safeLong(key: String): Long? =
        runCatching { get(key)?.takeIf { it.isJsonPrimitive }?.asLong }.getOrNull()

    private fun JsonObject.safeBool(key: String): Boolean? =
        runCatching { get(key)?.takeIf { it.isJsonPrimitive }?.asBoolean }.getOrNull()

    fun extractCommentsPageInfo(jsonBody: String): Pair<Boolean, String?> {
        var foundHasNext = false
        var foundCursor: String? = null
        val primaryConnKeys = setOf(
            "xdt_api__v1__media__media_id__comments__connection",
            "edge_media_to_parent_comment",
            "edge_media_to_comment"
        )

        fun inspectConn(conn: JsonObject) {
            val pageInfo = conn.safeObj("page_info") ?: conn.safeObj("pageInfo")
            val hasNext = pageInfo?.safeBool("has_next_page")
                ?: pageInfo?.safeBool("hasNextPage")
                ?: conn.safeBool("has_more_comments")
                ?: conn.safeBool("has_more_headload_comments")
                ?: false
            val cursor = pageInfo?.safeStr("end_cursor")
                ?: pageInfo?.safeStr("endCursor")
                ?: conn.safeStr("next_min_id")
                ?: conn.safeStr("next_max_id")
            if (hasNext && !cursor.isNullOrBlank()) {
                foundHasNext = true
                foundCursor = cursor
            }
        }

        fun walk(elem: JsonElement?) {
            if (elem == null || elem.isJsonNull || foundHasNext) return
            when {
                elem.isJsonObject -> {
                    val obj = elem.asJsonObject
                    for (k in primaryConnKeys) {
                        obj.safeObj(k)?.let { inspectConn(it) }
                        if (foundHasNext) return
                    }
                    for ((k, v) in obj.entrySet()) {
                        if (v != null && v.isJsonObject &&
                            k.contains("comment", ignoreCase = true) &&
                            !k.contains("child", ignoreCase = true) &&
                            !k.contains("threaded", ignoreCase = true)
                        ) {
                            inspectConn(v.asJsonObject)
                            if (foundHasNext) return
                        }
                    }
                    for ((_, v) in obj.entrySet()) {
                        walk(v)
                        if (foundHasNext) return
                    }
                }
                elem.isJsonArray -> {
                    for (item in elem.asJsonArray) {
                        walk(item)
                        if (foundHasNext) return
                    }
                }
            }
        }

        runCatching {
            val cleaned = jsonBody.removePrefix("for (;;);").trimStart()
            if (cleaned.startsWith("{") || cleaned.startsWith("[")) {
                walk(com.google.gson.JsonParser.parseString(cleaned))
            }
        }
        return foundHasNext to foundCursor
    }

    fun parseCommentsFromGenericJson(jsonBody: String): List<InstagramCommentItem> {
        val out = LinkedHashMap<String, InstagramCommentItem>()
        fun collect(node: JsonObject, fallbackParentId: String?) {
            val parsed = parseCommentNode(node, fallbackParentId) ?: return
            out.putIfAbsent(parsed.id, parsed)
            parseInlineChildComments(node, parsed.id).forEach { child ->
                out.putIfAbsent(child.id, child)
            }
        }
        fun looksLikeStandaloneCommentNode(obj: JsonObject): Boolean {
            // Reject media/post/user containers
            if (obj.has("shortcode") || obj.has("code") || obj.has("display_url") ||
                obj.has("image_versions2") || obj.has("video_versions") || obj.has("carousel_media")
            ) return false
            val hasId = !obj.safeStr("pk").isNullOrBlank() || !obj.safeStr("id").isNullOrBlank()
            if (!hasId) return false
            val hasAuthor = obj.safeObj("user") != null || obj.safeObj("owner") != null
            if (!hasAuthor) return false
            val hasText = obj.safeStr("text") != null
            val hasCommentSignal = obj.has("comment_like_count") ||
                obj.has("edge_liked_by") ||
                obj.has("child_comment_count") ||
                obj.has("parent_comment_id") ||
                obj.has("edge_threaded_comments") ||
                obj.has("giphy_media_info") ||
                obj.has("gif_media_id") ||
                (hasText && (obj.has("created_at_utc") || obj.has("created_at")))
            return hasCommentSignal && (hasText || obj.has("giphy_media_info") || obj.has("gif_media_id"))
        }
        fun walk(elem: JsonElement?) {
            if (elem == null || elem.isJsonNull) return
            when {
                elem.isJsonObject -> {
                    val obj = elem.asJsonObject
                    val connKeys = listOf(
                        "xdt_api__v1__media__media_id__comments__connection",
                        "xdt_api__v1__media__media_id__comments__parent_comment_id__child_comments__connection",
                        "edge_media_to_parent_comment",
                        "edge_media_to_comment",
                        "edge_media_preview_comment",
                        "edge_media_to_hoisted_comment"
                    )
                    for (k in connKeys) {
                        obj.safeObj(k)?.safeArr("edges")?.forEach { edgeEl ->
                            edgeEl?.takeIf { it.isJsonObject }?.asJsonObject
                                ?.safeObj("node")?.let { collect(it, null) }
                        }
                    }
                    // Also check any dynamic Relay connection keys containing "comment" + "edges"
                    for ((k, v) in obj.entrySet()) {
                        if (v != null && v.isJsonObject && k.contains("comment", ignoreCase = true)) {
                            val sub = v.asJsonObject
                            sub.safeArr("edges")?.forEach { edgeEl ->
                                edgeEl?.takeIf { it.isJsonObject }?.asJsonObject
                                    ?.safeObj("node")?.let { collect(it, null) }
                            }
                            sub.safeArr("nodes")?.forEach { nodeEl ->
                                nodeEl?.takeIf { it.isJsonObject }?.asJsonObject?.let { collect(it, null) }
                            }
                        }
                    }
                    listOf("comments", "preview_comments", "top_likers_comments", "child_comments").forEach { k ->
                        obj.safeArr(k)?.forEach { cEl ->
                            cEl?.takeIf { it.isJsonObject }?.asJsonObject?.let { collect(it, null) }
                        }
                    }
                    if (looksLikeStandaloneCommentNode(obj)) {
                        collect(obj, null)
                    }
                    for ((_, v) in obj.entrySet()) walk(v)
                }
                elem.isJsonArray -> {
                    for (child in elem.asJsonArray) walk(child)
                }
            }
        }
        val cleaned = jsonBody.trim().removePrefix("for (;;);").trim()
        if (cleaned.isEmpty()) return emptyList()
        val parsedWhole = try {
            walk(gson.fromJson(cleaned, JsonElement::class.java))
            true
        } catch (_: Exception) {
            false
        }
        if (!parsedWhole) {
            for (line in cleaned.lineSequence()) {
                val trimmed = line.trim()
                if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) continue
                try {
                    walk(gson.fromJson(trimmed, JsonElement::class.java))
                } catch (_: Exception) {
                }
            }
        }
        return out.values.toList()
    }

    fun parseCommentsFromEmbedHtml(html: String): List<InstagramCommentItem> {
        val out = LinkedHashMap<String, InstagramCommentItem>()
        val addMatcher = Pattern.compile("window\\.__additionalDataLoaded\\([^,]+,\\s*(\\{.*?\\})\\s*\\);", Pattern.DOTALL).matcher(html)
        while (addMatcher.find()) {
            val raw = addMatcher.group(1) ?: continue
            parseCommentsFromGenericJson(raw).forEach { out.putIfAbsent(it.id, it) }
        }
        // Modern Instagram /embed/captioned/ stores post & preview comments inside escaped "contextJSON":"{...}"
        if (out.isEmpty()) {
            val ctxMatcher = Pattern.compile("\"contextJSON\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"", Pattern.DOTALL).matcher(html)
            while (ctxMatcher.find()) {
                val escaped = ctxMatcher.group(1) ?: continue
                val unescaped = runCatching { gson.fromJson("\"$escaped\"", String::class.java) }.getOrNull() ?: continue
                parseCommentsFromGenericJson(unescaped).forEach { out.putIfAbsent(it.id, it) }
            }
        }
        if (out.isEmpty()) {
            val gqlMatcher = Pattern.compile("\"gql_data\"\\s*:\\s*(\\{.*?\"shortcode_media\".*?\\})\\s*,\\s*\"[a-z_]+\"", Pattern.DOTALL).matcher(html)
            if (gqlMatcher.find()) {
                gqlMatcher.group(1)?.let { raw ->
                    parseCommentsFromGenericJson(raw).forEach { out.putIfAbsent(it.id, it) }
                }
            }
        }
        if (out.isEmpty()) {
            parseCommentsFromSsrHtml(html).forEach { out.putIfAbsent(it.id, it) }
        }
        return out.values.toList()
    }

    fun parseCommentsFromSsrHtml(html: String): List<InstagramCommentItem> {
        val out = LinkedHashMap<String, InstagramCommentItem>()
        val scriptPattern = Pattern.compile("<script[^>]*type=[\"']application/json[\"'][^>]*>(.*?)</script>", Pattern.DOTALL)
        val matcher = scriptPattern.matcher(html)

        while (matcher.find()) {
            val raw = matcher.group(1) ?: continue
            if (!raw.contains("comments__connection") &&
                !raw.contains("edge_media_to_parent_comment") &&
                !raw.contains("edge_media_to_comment") &&
                !raw.contains("edge_media_preview_comment") &&
                !raw.contains("preview_comments") &&
                !raw.contains("comment_like_count") &&
                !raw.contains("xdt_shortcode_media") &&
                !raw.contains("shortcode_media")
            ) continue
            parseCommentsFromGenericJson(raw).forEach { out.putIfAbsent(it.id, it) }
        }
        return out.values.toList()
    }

    private data class ExtractedCommentMedia(
        val key: String?,
        val type: String?,
        val url: String?,
        val previewUrl: String?,
        val width: Int = 0,
        val height: Int = 0,
        val title: String? = null
    )

    private fun extractCommentMediaAttachment(obj: JsonObject): ExtractedCommentMedia? {
        var gifId = obj.safeStr("gif_media_id")?.trim().orEmpty()
        val giphyObj = obj.safeObj("giphy_media_info") ?: obj.safeObj("giphy_media")

        var mediaUrl: String? = null
        var previewUrl: String? = null
        var mediaType: String? = null
        var title: String? = null
        var width = 0
        var height = 0

        if (giphyObj != null) {
            mediaType = "gif"
            if (gifId.isBlank()) {
                gifId = giphyObj.safeStr("id")?.trim().orEmpty()
            }
            title = giphyObj.safeStr("title")?.trim()?.ifBlank { null }
                ?: giphyObj.safeStr("username")?.trim()?.ifBlank { null }
            val images = giphyObj.safeObj("images")
            if (images != null) {
                for (variantKey in listOf("fixed_height", "fixed_width", "downsized_medium", "downsized", "original", "preview_gif")) {
                    val v = images.safeObj(variantKey) ?: continue
                    val cand = v.safeStr("url")?.trim() ?: v.safeStr("webp")?.trim()
                    if (!cand.isNullOrBlank() && cand.startsWith("http")) {
                        mediaUrl = cand
                        width = v.safeStr("width")?.toIntOrNull() ?: 0
                        height = v.safeStr("height")?.toIntOrNull() ?: 0
                        break
                    }
                }
                for (stillKey in listOf("fixed_height_still", "fixed_width_still", "original_still", "480w_still")) {
                    val v = images.safeObj(stillKey) ?: continue
                    val cand = v.safeStr("url")?.trim()
                    if (!cand.isNullOrBlank() && cand.startsWith("http")) {
                        previewUrl = cand
                        break
                    }
                }
            }
            if (mediaUrl.isNullOrBlank()) {
                val direct = giphyObj.safeStr("url")?.trim() ?: giphyObj.safeStr("gif_url")?.trim()
                if (!direct.isNullOrBlank() && direct.startsWith("http") &&
                    (direct.contains("giphy", ignoreCase = true) || direct.endsWith(".gif", true) || direct.endsWith(".webp", true))
                ) {
                    mediaUrl = com.instalogger.app.engine.gateway.providers.ProviderHttpHelper.normalizeCommentMediaUrl(direct).ifBlank { direct }
                }
            }
        }

        if (mediaUrl.isNullOrBlank()) {
            for (topKey in listOf("gifUrl", "gif_url", "giphyUrl", "giphy_url", "stickerUrl", "sticker_url")) {
                val direct = obj.safeStr(topKey)?.trim()
                if (!direct.isNullOrBlank() && direct.startsWith("http")) {
                    val norm = com.instalogger.app.engine.gateway.providers.ProviderHttpHelper.normalizeCommentMediaUrl(direct).ifBlank { direct }
                    mediaUrl = norm
                    mediaType = if (topKey.contains("sticker", ignoreCase = true)) "sticker" else "gif"
                    if (gifId.isBlank()) {
                        gifId = com.instalogger.app.engine.gateway.providers.ProviderHttpHelper.extractGiphyId(norm).orEmpty()
                    }
                    break
                }
            }
        }

        if (gifId.isNotBlank() && mediaUrl.isNullOrBlank()) {
            mediaType = "gif"
            mediaUrl = "https://media.giphy.com/media/$gifId/giphy.gif"
        }
        if (gifId.isNotBlank() && previewUrl.isNullOrBlank()) {
            previewUrl = "https://media.giphy.com/media/$gifId/200_s.gif"
        }

        if (mediaUrl.isNullOrBlank()) {
            for (fieldKey in listOf("comment_media", "media_info", "sticker", "attachment")) {
                val att = obj.safeObj(fieldKey) ?: continue
                var cand = att.safeStr("url")?.trim()
                    ?: att.safeStr("image_url")?.trim()
                    ?: att.safeStr("display_url")?.trim()
                if (cand.isNullOrBlank()) {
                    val firstCand = att.safeObj("image_versions2")?.safeArr("candidates")?.firstOrNull()
                        ?.takeIf { it.isJsonObject }?.asJsonObject
                    cand = firstCand?.safeStr("url")?.trim()
                    width = firstCand?.safeInt("width") ?: width
                    height = firstCand?.safeInt("height") ?: height
                }
                if (!cand.isNullOrBlank() && cand.startsWith("http")) {
                    mediaUrl = cand
                    previewUrl = previewUrl ?: cand
                    mediaType = when {
                        cand.contains(".gif", ignoreCase = true) -> "gif"
                        fieldKey == "sticker" -> "sticker"
                        else -> "image"
                    }
                    title = title ?: att.safeStr("title")?.trim()?.ifBlank { null }
                    break
                }
            }
        }

        if (mediaUrl.isNullOrBlank()) return null
        val dedupKey = InstagramEngine.computeCommentMediaDedupKey(gifId.ifBlank { null }, mediaUrl)
        return ExtractedCommentMedia(
            key = dedupKey,
            type = mediaType ?: "gif",
            url = mediaUrl,
            previewUrl = previewUrl ?: mediaUrl,
            width = width.coerceAtLeast(0),
            height = height.coerceAtLeast(0),
            title = title?.take(160)
        )
    }

    fun parseCommentNode(obj: JsonObject, fallbackParentId: String?): InstagramCommentItem? {
        val id = obj.safeStr("pk")?.trim()?.takeIf { it.isNotBlank() }
            ?: obj.safeStr("id")?.trim()?.takeIf { it.isNotBlank() }
            ?: return null
        val text = obj.safeStr("text")?.cleanDisplayText().orEmpty()
        val userObj = obj.safeObj("user") ?: obj.safeObj("owner")
        val authorUsername = userObj?.safeStr("username")?.trim().orEmpty()
        val mediaAttachment = extractCommentMediaAttachment(obj)
        if (text.isBlank() && authorUsername.isBlank() && mediaAttachment == null) return null

        val parentId = obj.safeStr("parent_comment_id")?.trim()?.ifBlank { null }
            ?: fallbackParentId
        val authorId = userObj?.safeStr("pk")?.trim()?.ifBlank { null }
            ?: userObj?.safeStr("id")?.trim()?.ifBlank { null }
        val authorFullName = userObj?.safeStr("full_name")?.cleanDisplayText().orEmpty()
        val authorAvatar = userObj?.safeStr("profile_pic_url")?.trim()?.ifBlank { null }
        val isVerified = userObj?.safeBool("is_verified") ?: false
        val likes = obj.safeInt("comment_like_count")
            ?: obj.safeObj("edge_liked_by")?.safeInt("count")
            ?: 0
        val replyCount = obj.safeInt("child_comment_count")
            ?: obj.safeObj("edge_threaded_comments")?.safeInt("count")
            ?: 0
        val createdRaw = obj.safeLong("created_at_utc")
            ?: obj.safeLong("created_at")
            ?: 0L
        val createdAtMs = when {
            createdRaw > 10_000_000_000L -> createdRaw
            createdRaw > 0L -> createdRaw * 1000L
            else -> System.currentTimeMillis()
        }
        val hasGif = mediaAttachment != null ||
            obj.safeObj("giphy_media_info") != null ||
            !obj.safeStr("gif_media_id").isNullOrBlank()
        val isPinned = obj.safeBool("is_pinned")
            ?: obj.safeBool("pinned")
            ?: false
        val explicitReplyToUser = obj.safeObj("replied_to_user")?.safeStr("username")?.trim()
            ?.removePrefix("@")?.takeIf { it.isNotBlank() }
        val leadingMentionReplyTo = if (!parentId.isNullOrBlank()) {
            Regex("^@([A-Za-z0-9._]{1,30})\\b").find(text.trim())?.groupValues?.getOrNull(1)
        } else null
        val replyToUsername = explicitReplyToUser ?: leadingMentionReplyTo

        val extraMeta = JsonObject()
        listOf(
            "status",
            "content_type",
            "type",
            "bit_flags",
            "did_report_as_spam",
            "share_enabled",
            "has_liked_comment",
            "is_ranked_comment",
            "private_reply_status",
            "replied_to_comment_id",
            "is_covered",
            "inline_composer_display_condition",
            "has_translation"
        ).forEach { key ->
            val v = obj.get(key)
            if (v != null && !v.isJsonNull) {
                extraMeta.add(key, v)
            }
        }
        val rawMetadataJson = if (extraMeta.size() > 0) extraMeta.toString() else null

        return InstagramCommentItem(
            id = id,
            parentCommentId = parentId,
            authorUsername = authorUsername.ifBlank { "instagram_user" },
            authorId = authorId,
            authorFullName = authorFullName,
            authorAvatarUrl = authorAvatar,
            isAuthorVerified = isVerified,
            text = text,
            likeCount = likes,
            replyCount = replyCount,
            createdAt = createdAtMs,
            hasGifOrMedia = hasGif,
            isPinned = isPinned,
            replyToUsername = replyToUsername,
            rawMetadataJson = rawMetadataJson,
            mediaAttachmentKey = mediaAttachment?.key,
            mediaAttachmentType = mediaAttachment?.type,
            mediaAttachmentUrl = mediaAttachment?.url,
            mediaPreviewUrl = mediaAttachment?.previewUrl,
            mediaWidth = mediaAttachment?.width ?: 0,
            mediaHeight = mediaAttachment?.height ?: 0,
            mediaTitle = mediaAttachment?.title
        )
    }

    fun parseInlineChildComments(obj: JsonObject, parentId: String): List<InstagramCommentItem> {
        val children = mutableListOf<InstagramCommentItem>()
        val previewArr = obj.safeArr("preview_child_comments") ?: obj.safeArr("child_comments")
        previewArr?.forEach { el ->
            el?.takeIf { it.isJsonObject }?.asJsonObject
                ?.let { parseCommentNode(it, fallbackParentId = parentId)?.let(children::add) }
        }
        obj.safeObj("edge_threaded_comments")?.safeArr("edges")?.forEach { edgeEl ->
            edgeEl?.takeIf { it.isJsonObject }?.asJsonObject
                ?.safeObj("node")
                ?.let { parseCommentNode(it, fallbackParentId = parentId)?.let(children::add) }
        }
        return children
    }


    fun parseRepostsFromSsrHtml(html: String, limit: Int): List<InstagramRepostItem> {
        val out = linkedMapOf<String, InstagramRepostItem>()
        val scriptRegex = Regex("""<script[^>]*type="application/json"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
        val now = System.currentTimeMillis()

        fun walkJson(el: com.google.gson.JsonElement?, depth: Int) {
            if (el == null || el.isJsonNull || depth > 12 || out.size >= limit) return
            if (el.isJsonArray) {
                el.asJsonArray.forEach { walkJson(it, depth + 1) }
                return
            }
            if (!el.isJsonObject) return
            val obj = el.asJsonObject
            for (key in obj.keySet()) {
                val child = obj.get(key)
                if (key.contains("repost", ignoreCase = true) && child != null && child.isJsonObject) {
                    val childObj = child.asJsonObject
                    val edges = childObj.getAsJsonArray("edges")
                    edges?.forEach { edgeEl ->
                        val node = edgeEl.asJsonObject?.getAsJsonObject("node") ?: return@forEach
                        val media = node.getAsJsonObject("media")
                            ?: node.getAsJsonObject("reposted_media")
                            ?: node
                        parseRepostMediaNode(media, node, now - out.size * 1000L)?.let { item ->
                            out.putIfAbsent(item.shortcode, item)
                        }
                    }
                    val itemsArr = childObj.getAsJsonArray("items")
                    itemsArr?.forEach { itemEl ->
                        val node = itemEl.asJsonObject ?: return@forEach
                        val media = node.getAsJsonObject("media")
                            ?: node.getAsJsonObject("reposted_media")
                            ?: node
                        parseRepostMediaNode(media, node, now - out.size * 1000L)?.let { item ->
                            out.putIfAbsent(item.shortcode, item)
                        }
                    }
                }
                walkJson(child, depth + 1)
            }
        }

        for (match in scriptRegex.findAll(html)) {
            val body = match.groupValues.getOrNull(1).orEmpty()
            if (!body.contains("repost", ignoreCase = true)) continue
            runCatching {
                val root = gson.fromJson(body, com.google.gson.JsonElement::class.java)
                walkJson(root, 0)
            }
            if (out.size >= limit) break
        }
        return out.values.toList()
    }

    fun parseRepostMediaNode(
        media: JsonObject,
        wrapper: JsonObject,
        fallbackTs: Long
    ): InstagramRepostItem? {
        val sc = media.get("code")?.takeIf { !it.isJsonNull }?.asString?.trim()
            ?: media.get("shortcode")?.takeIf { !it.isJsonNull }?.asString?.trim()
            ?: return null
        if (sc.length < 5) return null

        val mediaId = media.get("pk")?.takeIf { !it.isJsonNull }?.asString
            ?: media.get("id")?.takeIf { !it.isJsonNull }?.asString
        val owner = media.getAsJsonObject("user") ?: media.getAsJsonObject("owner")
        val authorUsername = owner?.get("username")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
        val authorFullName = owner?.get("full_name")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText().orEmpty()
        val authorAvatar = owner?.get("profile_pic_url")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }

        val videoUrl = media.get("video_url")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
            ?: media.getAsJsonArray("video_versions")?.firstOrNull()?.asJsonObject?.get("url")?.asString?.trim()?.ifBlank { null }
        val isVideo = media.get("is_video")?.takeIf { !it.isJsonNull }?.asBoolean == true ||
            media.get("media_type")?.takeIf { !it.isJsonNull }?.asInt == 2 ||
            !videoUrl.isNullOrBlank()
        val isCarousel = media.get("media_type")?.takeIf { !it.isJsonNull }?.asInt == 8 ||
            (media.getAsJsonArray("carousel_media")?.size() ?: 0) > 0
        val mediaType = when {
            isVideo -> "video"
            isCarousel -> "carousel"
            else -> "image"
        }

        val thumb = media.get("display_url")?.takeIf { !it.isJsonNull }?.asString?.trim()
            ?: media.get("thumbnail_src")?.takeIf { !it.isJsonNull }?.asString?.trim()
            ?: media.getAsJsonObject("image_versions2")?.getAsJsonArray("candidates")
                ?.firstOrNull()?.asJsonObject?.get("url")?.asString?.trim()
            ?: "https://www.instagram.com/p/$sc/media/?size=l"

        val capEl = media.get("caption")
        val caption = when {
            capEl != null && capEl.isJsonObject -> capEl.asJsonObject.get("text")?.takeIf { !it.isJsonNull }?.asString?.cleanDisplayText()
            capEl != null && capEl.isJsonPrimitive -> capEl.asString.cleanDisplayText()
            else -> media.getAsJsonObject("edge_media_to_caption")?.getAsJsonArray("edges")
                ?.firstOrNull()?.asJsonObject?.getAsJsonObject("node")?.get("text")?.asString?.cleanDisplayText()
        }?.ifBlank { null }

        val tsRaw = wrapper.get("reposted_at")?.takeIf { !it.isJsonNull }?.asLong
            ?: wrapper.get("created_at")?.takeIf { !it.isJsonNull }?.asLong
            ?: media.get("taken_at")?.takeIf { !it.isJsonNull }?.asLong
            ?: media.get("taken_at_timestamp")?.takeIf { !it.isJsonNull }?.asLong
            ?: 0L
        val repostedAtMs = when {
            tsRaw > 10_000_000_000L -> tsRaw
            tsRaw > 0L -> tsRaw * 1000L
            else -> fallbackTs
        }

        val likeCnt = media.get("like_count")?.takeIf { !it.isJsonNull }?.asInt
            ?: media.getAsJsonObject("edge_media_preview_like")?.get("count")?.takeIf { !it.isJsonNull }?.asInt
            ?: media.getAsJsonObject("edge_liked_by")?.get("count")?.takeIf { !it.isJsonNull }?.asInt
            ?: 0
        val commentCnt = media.get("comment_count")?.takeIf { !it.isJsonNull }?.asInt
            ?: media.getAsJsonObject("edge_media_to_comment")?.get("count")?.takeIf { !it.isJsonNull }?.asInt
            ?: media.getAsJsonObject("edge_media_to_parent_comment")?.get("count")?.takeIf { !it.isJsonNull }?.asInt
            ?: 0

        return InstagramRepostItem(
            shortcode = sc,
            mediaId = mediaId,
            originalAuthorUsername = authorUsername,
            originalAuthorFullName = authorFullName,
            originalAuthorAvatarUrl = authorAvatar,
            mediaType = mediaType,
            caption = caption,
            thumbnailUrl = thumb,
            videoUrl = videoUrl,
            likeCount = likeCnt.coerceAtLeast(0),
            commentCount = commentCnt.coerceAtLeast(0),
            repostedAt = repostedAtMs
        )
    }

    /**
     * Picks the highest-resolution 1:1 profile picture URL available in an Instagram user JSON object.
     * Prefers hd_profile_pic_url_info (often 1080x1080) and the largest hd_profile_pic_versions candidate
     * before falling back to profile_pic_url_hd (usually 320x320) or profile_pic_url (150x150).
     */
    fun extractBestProfilePicUrl(user: JsonObject): String? {
        var bestUrl: String? = null
        var bestScore = -1L

        fun consider(url: String?, width: Int = 0, height: Int = 0, bonus: Long = 0L) {
            val clean = url?.trim()?.takeIf { it.startsWith("http") } ?: return
            val dimScore = if (width > 0 && height > 0) width.toLong() * height.toLong() else 0L
            // Heuristic bonus when CDN URL does not carry tiny 150x150 / s150x150 / s320x320 crop flags
            val urlQualityBonus = when {
                clean.contains("s150x150") || clean.contains("p150x150") -> 150L * 150L
                clean.contains("s320x320") || clean.contains("p320x320") -> 320L * 320L
                clean.contains("s640x640") || clean.contains("p640x640") -> 640L * 640L
                else -> 1080L * 1080L
            }
            val score = (if (dimScore > 0L) dimScore else urlQualityBonus) + bonus
            if (score > bestScore) {
                bestScore = score
                bestUrl = clean
            }
        }

        user.getAsJsonObject("hd_profile_pic_url_info")?.let { info ->
            val u = info.get("url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString
            val w = info.get("width")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt ?: 0
            val h = info.get("height")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt ?: 0
            consider(u, w, h, bonus = 10_000L)
        }

        user.getAsJsonArray("hd_profile_pic_versions")?.forEach { el ->
            val obj = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val u = obj.get("url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString
            val w = obj.get("width")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt ?: 0
            val h = obj.get("height")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt ?: 0
            consider(u, w, h, bonus = 5_000L)
        }

        consider(
            user.get("profile_pic_url_hd")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString,
            bonus = 1_000L
        )
        consider(
            user.get("profile_pic_url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString,
            bonus = 0L
        )
        return bestUrl
    }
}
