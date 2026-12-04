package com.instalogger.app.engine.comments

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.instalogger.app.data.local.PostCommentEntity
import com.instalogger.app.data.local.PostEntity
import com.instalogger.app.util.ArchiveDirectoryManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class CommentExportFormat(
    val extension: String,
    val mimeType: String,
    val label: String
) {
    JSON("json", "application/json", "JSON (Lossless Tree)"),
    CSV("csv", "text/csv", "CSV (Excel UTF-8)"),
    JSONL("jsonl", "application/x-ndjson", "JSONL (NDJSON)"),
    MARKDOWN("md", "text/markdown", "Markdown (.md)"),
    TXT("txt", "text/plain", "TXT (Tree)")
}

data class CommentExportResult(
    val archiveFile: File,
    val shareUri: Uri,
    val mimeType: String,
    val exportedCount: Int,
    val postCount: Int = 1,
    val savedToDownloads: Boolean = false
)

data class PostCommentBundle(
    val post: PostEntity?,
    val shortcode: String,
    val mediaId: String?,
    val nodes: List<CommentThreadNode>,
    val stats: CommentTreeStats,
    val chainMeta: Map<String, CommentChainMeta>
)

object CommentExporter {

    private const val EXPORT_SCHEMA_VERSION = "2.0"
    private val prettyGson = GsonBuilder().setPrettyPrinting().serializeNulls().disableHtmlEscaping().create()
    private val compactGson = GsonBuilder().serializeNulls().disableHtmlEscaping().create()

    private fun isoTimestamp(epochMs: Long?): String {
        if (epochMs == null || epochMs <= 0L) return ""
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(epochMs))
    }

    private fun humanTimestamp(epochMs: Long?): String {
        if (epochMs == null || epochMs <= 0L) return "-"
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return sdf.format(Date(epochMs))
    }

    private fun parseRawMetadata(rawJson: String?): JsonElement {
        if (rawJson.isNullOrBlank()) return JsonNull.INSTANCE
        return runCatching { JsonParser.parseString(rawJson) }.getOrElse { JsonNull.INSTANCE }
    }

    private fun buildBundleFromNodes(
        shortcode: String,
        mediaId: String?,
        post: PostEntity?,
        nodes: List<CommentThreadNode>,
        stats: CommentTreeStats
    ): PostCommentBundle {
        val flat = nodes.flatMap { listOf(it.comment) + it.replies }
        val chainMeta = CommentTreeEngine.resolveChainMeta(flat)
        return PostCommentBundle(
            post = post,
            shortcode = shortcode,
            mediaId = mediaId ?: flat.firstOrNull()?.mediaId ?: CommentTreeEngine.shortcodeToMediaId(shortcode),
            nodes = nodes,
            stats = stats,
            chainMeta = chainMeta
        )
    }

    fun buildBundlesForBatch(
        selectedPosts: List<PostEntity>,
        allComments: List<PostCommentEntity>,
        includeDeleted: Boolean = true
    ): List<PostCommentBundle> {
        val filtered = if (includeDeleted) allComments else allComments.filter { !it.isDeleted }
        val grouped = filtered.groupBy { it.postId }
        val postMap = selectedPosts.associateBy { it.id }

        val orderedPostIds = if (selectedPosts.isNotEmpty()) {
            selectedPosts.map { it.id }
        } else {
            grouped.keys.toList()
        }

        return orderedPostIds.mapNotNull { postId ->
            val postComments = grouped[postId].orEmpty()
            val post = postMap[postId]
            if (postComments.isEmpty() && post == null) return@mapNotNull null
            val nodes = CommentTreeEngine.buildCommentTree(postComments)
            val stats = CommentTreeEngine.computeStats(postComments, post?.commentCount ?: 0)
            buildBundleFromNodes(
                shortcode = postId,
                mediaId = postComments.firstOrNull()?.mediaId,
                post = post,
                nodes = nodes,
                stats = stats
            )
        }
    }

    fun render(
        shortcode: String,
        mediaId: String?,
        targetUsername: String,
        nodes: List<CommentThreadNode>,
        stats: CommentTreeStats,
        format: CommentExportFormat,
        post: PostEntity? = null,
        includeRawMetadata: Boolean = true
    ): String {
        val bundle = buildBundleFromNodes(shortcode, mediaId, post, nodes, stats)
        return renderBatch(
            targetUsername = targetUsername,
            bundles = listOf(bundle),
            format = format,
            includeRawMetadata = includeRawMetadata
        )
    }

    fun renderBatch(
        targetUsername: String,
        bundles: List<PostCommentBundle>,
        format: CommentExportFormat,
        includeRawMetadata: Boolean = true
    ): String {
        return when (format) {
            CommentExportFormat.JSON -> renderBatchJson(targetUsername, bundles, includeRawMetadata)
            CommentExportFormat.CSV -> renderBatchCsv(bundles)
            CommentExportFormat.JSONL -> renderBatchJsonl(targetUsername, bundles, includeRawMetadata)
            CommentExportFormat.MARKDOWN -> renderBatchMarkdown(targetUsername, bundles)
            CommentExportFormat.TXT -> renderBatchTxt(targetUsername, bundles)
        }
    }

    fun renderJson(
        shortcode: String,
        mediaId: String?,
        targetUsername: String,
        nodes: List<CommentThreadNode>,
        stats: CommentTreeStats,
        post: PostEntity? = null,
        includeRawMetadata: Boolean = true
    ): String {
        val bundle = buildBundleFromNodes(shortcode, mediaId, post, nodes, stats)
        return renderBatchJson(targetUsername, listOf(bundle), includeRawMetadata)
    }

    private fun buildCommentJsonObject(
        c: PostCommentEntity,
        bundle: PostCommentBundle,
        totalReplyCount: Int,
        includeRawMetadata: Boolean
    ): JsonObject {
        val chain = bundle.chainMeta[c.id]
        val depth = chain?.threadDepth ?: c.threadDepth
        val rootId = chain?.rootCommentId ?: c.id
        val replyTo = chain?.replyToUsername ?: c.replyToUsername
        val replyPath = chain?.replyPath ?: "@${c.authorUsername}"

        return JsonObject().apply {
            addProperty("comment_id", c.id)
            addProperty("post_shortcode", c.postId)
            addProperty("media_id", c.mediaId ?: bundle.mediaId ?: "")
            addProperty("post_url", "https://www.instagram.com/p/${c.postId}/")
            if (c.parentCommentId.isNullOrBlank()) {
                add("parent_comment_id", JsonNull.INSTANCE)
            } else {
                addProperty("parent_comment_id", c.parentCommentId)
            }
            addProperty("root_comment_id", rootId)
            addProperty("thread_depth", depth)
            if (replyTo.isNullOrBlank()) {
                add("reply_to_username", JsonNull.INSTANCE)
            } else {
                addProperty("reply_to_username", replyTo)
            }
            addProperty("reply_path", replyPath)
            addProperty("author_username", c.authorUsername)
            addProperty("author_id", c.authorId ?: "")
            addProperty("author_full_name", c.authorFullName)
            addProperty("author_avatar_url", c.authorAvatarUrl ?: "")
            addProperty("is_verified", c.isAuthorVerified)
            addProperty("is_pinned", c.isPinned)
            addProperty("text", c.text)
            addProperty("like_count", c.likeCount)
            addProperty("reply_count", totalReplyCount)
            addProperty("has_gif_or_media", c.hasGifOrMedia || !c.mediaAttachmentUrl.isNullOrBlank())
            if (!c.mediaAttachmentUrl.isNullOrBlank() || !c.mediaAttachmentKey.isNullOrBlank()) {
                add("media_attachment", JsonObject().apply {
                    addProperty("dedup_key", c.mediaAttachmentKey ?: "")
                    addProperty("type", c.mediaAttachmentType ?: "gif")
                    addProperty("url", c.mediaAttachmentUrl ?: "")
                    addProperty("preview_url", c.mediaPreviewUrl ?: "")
                    addProperty("width", c.mediaWidth)
                    addProperty("height", c.mediaHeight)
                    addProperty("title", c.mediaTitle ?: "")
                })
            } else {
                add("media_attachment", JsonNull.INSTANCE)
            }
            addProperty("status", if (c.isDeleted) "deleted" else "active")
            addProperty("is_deleted", c.isDeleted)
            if (c.deletedAt != null && c.deletedAt > 0L) {
                addProperty("deleted_at_iso", isoTimestamp(c.deletedAt))
                addProperty("deleted_at_epoch_ms", c.deletedAt)
            } else {
                add("deleted_at_iso", JsonNull.INSTANCE)
                add("deleted_at_epoch_ms", JsonNull.INSTANCE)
            }
            addProperty("created_at_iso", isoTimestamp(c.createdAt))
            addProperty("created_at_epoch_ms", c.createdAt)
            addProperty("first_seen_at_iso", isoTimestamp(c.firstSeenAt))
            addProperty("first_seen_at_epoch_ms", c.firstSeenAt)
            addProperty("last_seen_at_iso", isoTimestamp(c.lastSeenAt))
            addProperty("last_seen_at_epoch_ms", c.lastSeenAt)
            addProperty("archived_at_iso", isoTimestamp(c.archivedAt))
            addProperty("collection_status", c.collectionStatus)
            if (includeRawMetadata) {
                add("raw_metadata", parseRawMetadata(c.rawMetadataJson))
            }
        }
    }

    private fun renderBatchJson(
        targetUsername: String,
        bundles: List<PostCommentBundle>,
        includeRawMetadata: Boolean
    ): String {
        val now = System.currentTimeMillis()
        val allFlat = bundles.flatMap { b -> b.nodes.flatMap { listOf(it.comment) + it.replies } }
        val overallStats = CommentTreeEngine.computeStats(allFlat)

        val root = JsonObject()
        root.addProperty("schema_version", EXPORT_SCHEMA_VERSION)
        root.addProperty("target_username", targetUsername.trim().trimStart('@'))
        root.addProperty("exported_at_iso", isoTimestamp(now))
        root.addProperty("exported_at_epoch_ms", now)
        root.addProperty("posts_exported", bundles.size)

        // Single-post backward-compatible top-level keys when exporting 1 post
        if (bundles.size == 1) {
            val single = bundles.first()
            root.addProperty("shortcode", single.shortcode)
            root.addProperty("media_id", single.mediaId ?: "")
            root.addProperty("collection_status", single.stats.collectionStatus)
        }

        val summaryObj = JsonObject().apply {
            addProperty("total_comments", overallStats.totalCount)
            addProperty("active_comments", overallStats.activeCount)
            addProperty("deleted_comments", overallStats.deletedCount)
            addProperty("top_level_comments", overallStats.topLevelCount)
            addProperty("replies", overallStats.replyCount)
            addProperty("pinned_comments", overallStats.pinnedCount)
            addProperty("unique_authors", overallStats.uniqueAuthorsCount)
        }
        root.add("summary", summaryObj)

        val postsArr = JsonArray()
        for (bundle in bundles) {
            val postObj = JsonObject().apply {
                addProperty("shortcode", bundle.shortcode)
                addProperty("media_id", bundle.mediaId ?: "")
                addProperty("post_url", "https://www.instagram.com/p/${bundle.shortcode}/")
                addProperty("media_type", bundle.post?.mediaType ?: "unknown")
                addProperty("caption", bundle.post?.caption ?: "")
                addProperty("post_like_count", bundle.post?.likeCount ?: 0)
                addProperty("reported_comment_count", bundle.post?.commentCount ?: 0)
                addProperty("post_taken_at_iso", isoTimestamp(bundle.post?.postedAt))
                addProperty("post_is_vanished", bundle.post?.isVanished ?: false)
                addProperty("collection_status", bundle.stats.collectionStatus)
                add("stats", JsonObject().apply {
                    addProperty("total_comments", bundle.stats.totalCount)
                    addProperty("active_comments", bundle.stats.activeCount)
                    addProperty("deleted_comments", bundle.stats.deletedCount)
                    addProperty("top_level_comments", bundle.stats.topLevelCount)
                    addProperty("replies", bundle.stats.replyCount)
                    addProperty("unique_authors", bundle.stats.uniqueAuthorsCount)
                })
            }

            val commentsArr = JsonArray()
            for (node in bundle.nodes) {
                val cObj = buildCommentJsonObject(
                    c = node.comment,
                    bundle = bundle,
                    totalReplyCount = node.totalReplyCount,
                    includeRawMetadata = includeRawMetadata
                )
                val repliesArr = JsonArray()
                for (r in node.replies) {
                    repliesArr.add(
                        buildCommentJsonObject(
                            c = r,
                            bundle = bundle,
                            totalReplyCount = r.replyCount,
                            includeRawMetadata = includeRawMetadata
                        )
                    )
                }
                cObj.add("replies", repliesArr)
                commentsArr.add(cObj)
            }
            postObj.add("comments", commentsArr)
            postsArr.add(postObj)
        }
        root.add("posts", postsArr)
        return prettyGson.toJson(root)
    }

    private fun renderBatchJsonl(
        targetUsername: String,
        bundles: List<PostCommentBundle>,
        includeRawMetadata: Boolean
    ): String {
        val sb = StringBuilder()
        val cleanTarget = targetUsername.trim().trimStart('@')
        for (bundle in bundles) {
            for (node in bundle.nodes) {
                val parentObj = buildCommentJsonObject(
                    c = node.comment,
                    bundle = bundle,
                    totalReplyCount = node.totalReplyCount,
                    includeRawMetadata = includeRawMetadata
                ).apply {
                    addProperty("target_username", cleanTarget)
                    addProperty("record_type", "comment")
                }
                sb.append(compactGson.toJson(parentObj)).append('\n')

                for (r in node.replies) {
                    val replyObj = buildCommentJsonObject(
                        c = r,
                        bundle = bundle,
                        totalReplyCount = r.replyCount,
                        includeRawMetadata = includeRawMetadata
                    ).apply {
                        addProperty("target_username", cleanTarget)
                        addProperty("record_type", "reply")
                    }
                    sb.append(compactGson.toJson(replyObj)).append('\n')
                }
            }
        }
        return sb.toString()
    }

    fun renderCsv(nodes: List<CommentThreadNode>): String {
        val first = nodes.firstOrNull()?.comment
        val bundle = buildBundleFromNodes(
            shortcode = first?.postId.orEmpty(),
            mediaId = first?.mediaId,
            post = null,
            nodes = nodes,
            stats = CommentTreeEngine.computeStats(nodes.flatMap { listOf(it.comment) + it.replies })
        )
        return renderBatchCsv(listOf(bundle))
    }

    private fun renderBatchCsv(bundles: List<PostCommentBundle>): String {
        val sb = StringBuilder()
        // UTF-8 BOM for proper Azerbaijani/Turkish/Cyrillic/Emoji rendering in Excel & Numbers
        sb.append('\uFEFF')
        sb.append(
            "post_shortcode,media_id,post_url,comment_id,parent_comment_id,root_comment_id,thread_depth," +
                "reply_to_username,reply_path,status,is_deleted,deleted_at,author_username,author_id," +
                "author_full_name,is_verified,is_pinned,created_at,first_seen_at,last_seen_at," +
                "like_count,reply_count,has_gif_or_media,media_attachment_key,media_attachment_type,media_attachment_url,collection_status,text\n"
        )

        fun esc(raw: String?): String {
            val s = raw.orEmpty()
            return if (s.contains(',') || s.contains('"') || s.contains('\n') || s.contains('\r')) {
                "\"" + s.replace("\"", "\"\"") + "\""
            } else {
                s
            }
        }

        fun appendRow(c: PostCommentEntity, bundle: PostCommentBundle, replyCountOverride: Int) {
            val chain = bundle.chainMeta[c.id]
            val depth = chain?.threadDepth ?: c.threadDepth
            val rootId = chain?.rootCommentId ?: c.id
            val replyTo = chain?.replyToUsername ?: c.replyToUsername.orEmpty()
            val replyPath = chain?.replyPath ?: "@${c.authorUsername}"

            sb.append(esc(c.postId)).append(',')
                .append(esc(c.mediaId ?: bundle.mediaId ?: "")).append(',')
                .append(esc("https://www.instagram.com/p/${c.postId}/")).append(',')
                .append(esc(c.id)).append(',')
                .append(esc(c.parentCommentId ?: "")).append(',')
                .append(esc(rootId)).append(',')
                .append(depth).append(',')
                .append(esc(replyTo)).append(',')
                .append(esc(replyPath)).append(',')
                .append(if (c.isDeleted) "deleted" else "active").append(',')
                .append(c.isDeleted).append(',')
                .append(esc(isoTimestamp(c.deletedAt))).append(',')
                .append(esc(c.authorUsername)).append(',')
                .append(esc(c.authorId ?: "")).append(',')
                .append(esc(c.authorFullName)).append(',')
                .append(c.isAuthorVerified).append(',')
                .append(c.isPinned).append(',')
                .append(esc(isoTimestamp(c.createdAt))).append(',')
                .append(esc(isoTimestamp(c.firstSeenAt))).append(',')
                .append(esc(isoTimestamp(c.lastSeenAt))).append(',')
                .append(c.likeCount).append(',')
                .append(replyCountOverride).append(',')
                .append(c.hasGifOrMedia || !c.mediaAttachmentUrl.isNullOrBlank()).append(',')
                .append(esc(c.mediaAttachmentKey)).append(',')
                .append(esc(c.mediaAttachmentType)).append(',')
                .append(esc(c.mediaAttachmentUrl)).append(',')
                .append(esc(c.collectionStatus)).append(',')
                .append(esc(c.text)).append('\n')
        }

        for (bundle in bundles) {
            for (node in bundle.nodes) {
                appendRow(node.comment, bundle, node.totalReplyCount)
                for (r in node.replies) {
                    appendRow(r, bundle, r.replyCount)
                }
            }
        }
        return sb.toString()
    }

    private fun renderBatchTxt(
        targetUsername: String,
        bundles: List<PostCommentBundle>
    ): String {
        val sb = StringBuilder()
        val allFlat = bundles.flatMap { b -> b.nodes.flatMap { listOf(it.comment) + it.replies } }
        val overall = CommentTreeEngine.computeStats(allFlat)

        sb.append("InstaLogger Lossless Comment Archive (Schema v$EXPORT_SCHEMA_VERSION)\n")
        sb.append("Profile: @").append(targetUsername.trimStart('@')).append(" | Posts: ").append(bundles.size).append('\n')
        sb.append("Summary: total=").append(overall.totalCount)
            .append(", active=").append(overall.activeCount)
            .append(", deleted=").append(overall.deletedCount)
            .append(", top_level=").append(overall.topLevelCount)
            .append(", replies=").append(overall.replyCount)
            .append(", authors=").append(overall.uniqueAuthorsCount).append('\n')
        sb.append("======================================================================\n\n")

        for (bundle in bundles) {
            sb.append("### POST: https://www.instagram.com/p/").append(bundle.shortcode).append("/\n")
            if (!bundle.post?.caption.isNullOrBlank()) {
                sb.append("Caption: ").append(bundle.post?.caption?.replace("\n", " ")?.take(140)).append('\n')
            }
            sb.append("Post Stats: total=").append(bundle.stats.totalCount)
                .append(", deleted=").append(bundle.stats.deletedCount)
                .append(", replies=").append(bundle.stats.replyCount)
                .append(", status=").append(bundle.stats.collectionStatus).append("\n\n")

            for (node in bundle.nodes) {
                val c = node.comment
                sb.append("@").append(c.authorUsername)
                if (c.isAuthorVerified) sb.append(" [VERIFIED]")
                if (c.isPinned) sb.append(" [PINNED]")
                if (c.isDeleted) sb.append(" [DELETED @ ").append(humanTimestamp(c.deletedAt)).append("]")
                sb.append("  |  ").append(humanTimestamp(c.createdAt))
                sb.append("  |  likes: ").append(c.likeCount)
                if (node.totalReplyCount > 0) sb.append("  |  replies: ").append(node.totalReplyCount)
                sb.append("  |  id: ").append(c.id).append('\n')
                sb.append("  ").append(c.text.replace("\n", "\n  ")).append('\n')
                if (!c.mediaAttachmentUrl.isNullOrBlank()) {
                    sb.append("  [").append((c.mediaAttachmentType ?: "GIF").uppercase(Locale.US))
                        .append("]: ").append(c.mediaAttachmentUrl).append('\n')
                }

                node.replies.forEachIndexed { idx, r ->
                    val chain = bundle.chainMeta[r.id]
                    val branch = if (idx == node.replies.lastIndex) "└─" else "├─"
                    sb.append("  ").append(branch).append(" @").append(r.authorUsername)
                    if (!chain?.replyToUsername.isNullOrBlank()) {
                        sb.append(" ↳ @").append(chain?.replyToUsername)
                    }
                    if (r.isAuthorVerified) sb.append(" [VERIFIED]")
                    if (r.isDeleted) sb.append(" [DELETED @ ").append(humanTimestamp(r.deletedAt)).append("]")
                    sb.append(" (").append(humanTimestamp(r.createdAt))
                        .append(", likes: ").append(r.likeCount)
                        .append(", id: ").append(r.id).append(")\n")
                    val pad = if (idx == node.replies.lastIndex) "     " else "  │  "
                    sb.append(pad).append(r.text.replace("\n", "\n$pad")).append('\n')
                    if (!r.mediaAttachmentUrl.isNullOrBlank()) {
                        sb.append(pad).append("[").append((r.mediaAttachmentType ?: "GIF").uppercase(Locale.US))
                            .append("]: ").append(r.mediaAttachmentUrl).append('\n')
                    }
                }
                sb.append('\n')
            }
            sb.append("----------------------------------------------------------------------\n\n")
        }
        return sb.toString()
    }

    private fun renderBatchMarkdown(
        targetUsername: String,
        bundles: List<PostCommentBundle>
    ): String {
        val sb = StringBuilder()
        val allFlat = bundles.flatMap { b -> b.nodes.flatMap { listOf(it.comment) + it.replies } }
        val overall = CommentTreeEngine.computeStats(allFlat)

        sb.append("# Comment Forensic Report — @").append(targetUsername.trimStart('@')).append("\n\n")
        sb.append("- **Posts Included:** ").append(bundles.size).append('\n')
        sb.append("- **Total Comments:** ").append(overall.totalCount)
            .append(" (Active: ").append(overall.activeCount)
            .append(", Deleted: ").append(overall.deletedCount)
            .append(", Top-level: ").append(overall.topLevelCount)
            .append(", Replies: ").append(overall.replyCount)
            .append(", Authors: ").append(overall.uniqueAuthorsCount).append(")\n")
        sb.append("- **Exported At:** ").append(isoTimestamp(System.currentTimeMillis())).append("\n\n---\n\n")

        for (bundle in bundles) {
            sb.append("## Post `").append(bundle.shortcode).append("`\n")
            sb.append("- **URL:** https://www.instagram.com/p/").append(bundle.shortcode).append("/\n")
            sb.append("- **Comments:** ").append(bundle.stats.totalCount)
                .append(" (Deleted: ").append(bundle.stats.deletedCount)
                .append(", Replies: ").append(bundle.stats.replyCount)
                .append(", Status: `").append(bundle.stats.collectionStatus).append("`)\n\n")

            for (node in bundle.nodes) {
                val c = node.comment
                val badges = buildList {
                    if (c.isAuthorVerified) add("`verified`")
                    if (c.isPinned) add("`pinned`")
                    if (c.isDeleted) add("`DELETED ${humanTimestamp(c.deletedAt)}`")
                }.joinToString(" ")
                sb.append("### @").append(c.authorUsername)
                if (badges.isNotBlank()) sb.append(' ').append(badges)
                sb.append('\n')
                sb.append("*").append(humanTimestamp(c.createdAt)).append(" · ")
                    .append(c.likeCount).append(" likes · ID `").append(c.id).append("`*\n\n")
                sb.append(c.text).append("\n\n")
                if (!c.mediaAttachmentUrl.isNullOrBlank()) {
                    val label = (c.mediaAttachmentType ?: "GIF").uppercase(Locale.US)
                    sb.append("![$label](").append(c.mediaAttachmentUrl).append(")\n\n")
                }

                for (r in node.replies) {
                    val chain = bundle.chainMeta[r.id]
                    val rBadges = buildList {
                        if (r.isAuthorVerified) add("`verified`")
                        if (r.isDeleted) add("`DELETED ${humanTimestamp(r.deletedAt)}`")
                    }.joinToString(" ")
                    val replyTarget = chain?.replyToUsername?.let { " → `@$it`" }.orEmpty()
                    sb.append("> **@").append(r.authorUsername).append("**").append(replyTarget)
                    if (rBadges.isNotBlank()) sb.append(' ').append(rBadges)
                    sb.append(" · *").append(humanTimestamp(r.createdAt))
                        .append(" · ").append(r.likeCount).append(" likes · ID `").append(r.id).append("`*\n")
                    r.text.lines().forEach { line ->
                        sb.append("> ").append(line).append('\n')
                    }
                    if (!r.mediaAttachmentUrl.isNullOrBlank()) {
                        val rLabel = (r.mediaAttachmentType ?: "GIF").uppercase(Locale.US)
                        sb.append("> ![$rLabel](").append(r.mediaAttachmentUrl).append(")\n")
                    }
                    sb.append("\n")
                }
                sb.append("---\n\n")
            }
        }
        return sb.toString()
    }

    fun exportToShareableFile(
        context: Context,
        shortcode: String,
        mediaId: String?,
        targetUsername: String,
        nodes: List<CommentThreadNode>,
        stats: CommentTreeStats,
        format: CommentExportFormat,
        post: PostEntity? = null,
        includeRawMetadata: Boolean = true
    ): CommentExportResult {
        val bundle = buildBundleFromNodes(shortcode, mediaId, post, nodes, stats)
        return exportBundlesToShareableFile(
            context = context,
            targetUsername = targetUsername,
            bundles = listOf(bundle),
            format = format,
            includeRawMetadata = includeRawMetadata
        )
    }

    fun exportBundlesToShareableFile(
        context: Context,
        targetUsername: String,
        bundles: List<PostCommentBundle>,
        format: CommentExportFormat,
        includeRawMetadata: Boolean = true
    ): CommentExportResult {
        val cleanUser = targetUsername.trim().trimStart('@').lowercase(Locale.ROOT).ifBlank { "unknown" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val baseName = if (bundles.size == 1) {
            val cleanCode = bundles.first().shortcode.replace(Regex("[^A-Za-z0-9_-]"), "_")
            "${cleanUser}_${cleanCode}_comments"
        } else {
            "${cleanUser}_${bundles.size}posts_comments_$stamp"
        }
        val fileName = "$baseName.${format.extension}"
        val content = renderBatch(cleanUser, bundles, format, includeRawMetadata)

        // 1. Save persistent archive copy inside user's archive directory
        val archiveDir = File(ArchiveDirectoryManager.getArchiveDirectory(context), "$cleanUser/comments").apply { mkdirs() }
        val archiveFile = File(archiveDir, fileName)
        archiveFile.writeText(content, Charsets.UTF_8)

        // 2. Save to public Downloads/InstaLogger/comments via MediaStore (zero permission on API 29+)
        val savedToDownloads = saveTextToDownloads(context, fileName, format.mimeType, content)

        // 3. Write temporary shareable copy inside FileProvider's playback_tmp dir
        val shareDir = File(context.cacheDir, "playback_tmp").apply { mkdirs() }
        val shareFile = File(shareDir, fileName)
        shareFile.writeText(content, Charsets.UTF_8)
        val shareUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shareFile)

        val count = bundles.sumOf { b -> b.nodes.sumOf { 1 + it.replies.size } }
        return CommentExportResult(
            archiveFile = archiveFile,
            shareUri = shareUri,
            mimeType = format.mimeType,
            exportedCount = count,
            postCount = bundles.size,
            savedToDownloads = savedToDownloads
        )
    }

    private fun saveTextToDownloads(
        context: Context,
        fileName: String,
        mimeType: String,
        content: String
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/InstaLogger/comments")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                } ?: return false
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true
            } catch (_: Exception) {
                false
            }
        } else {
            try {
                val dlDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "InstaLogger/comments")
                if (dlDir.exists() || dlDir.mkdirs()) {
                    File(dlDir, fileName).writeText(content, Charsets.UTF_8)
                    true
                } else {
                    false
                }
            } catch (_: Exception) {
                false
            }
        }
    }
}
