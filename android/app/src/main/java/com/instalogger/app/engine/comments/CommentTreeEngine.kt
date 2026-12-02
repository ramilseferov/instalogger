package com.instalogger.app.engine.comments

import com.instalogger.app.data.local.PostCommentEntity
import com.instalogger.app.data.local.PostEntity
import java.math.BigInteger
import java.util.Calendar
import java.util.Locale

enum class CommentSortOrder {
    MOST_LIKED,
    NEWEST,
    OLDEST,
    MOST_REPLIES,
    AUTHOR_AZ,
    RECENTLY_DELETED
}

enum class CommentFilterMode {
    ALL,
    DELETED_ONLY,
    WITH_REPLIES,
    REPLIES_ONLY,
    TOP_LEVEL_ONLY,
    VERIFIED_ONLY,
    PINNED_ONLY
}

data class CommentQueryOptions(
    val searchQuery: String = "",
    val sortOrder: CommentSortOrder = CommentSortOrder.NEWEST,
    val filterMode: CommentFilterMode = CommentFilterMode.ALL,
    val minLikes: Int = 0,
    val authorFilter: String? = null,
    val postIdFilter: String? = null
)

data class CommentThreadNode(
    val comment: PostCommentEntity,
    val replies: List<PostCommentEntity> = emptyList(),
    val matchedSelf: Boolean = false,
    val matchedReplyCount: Int = 0
) {
    val totalReplyCount: Int
        get() = maxOf(comment.replyCount, replies.size)

    val deletedReplyCount: Int
        get() = replies.count { it.isDeleted }
}

data class CommentTreeStats(
    val totalCount: Int,
    val topLevelCount: Int,
    val replyCount: Int,
    val uniqueAuthorsCount: Int,
    val collectionStatus: String, // "complete", "partial", or "empty"
    val deletedCount: Int = 0,
    val activeCount: Int = totalCount - deletedCount,
    val pinnedCount: Int = 0
)

data class CommentChainMeta(
    val commentId: String,
    val rootCommentId: String,
    val parentCommentId: String?,
    val threadDepth: Int,
    val replyToUsername: String?,
    val replyPath: String
)

data class CommentAuthorInsight(
    val username: String,
    val fullName: String,
    val avatarUrl: String?,
    val isVerified: Boolean,
    val totalComments: Int,
    val topLevelCount: Int,
    val replyCount: Int,
    val deletedCount: Int,
    val totalLikes: Int,
    val postsCommentedCount: Int,
    val lastCommentAt: Long
)

data class CommentPostBreakdown(
    val postId: String,
    val caption: String,
    val thumbPath: String?,
    val totalComments: Int,
    val activeComments: Int,
    val deletedComments: Int,
    val repliesCount: Int,
    val uniqueAuthors: Int,
    val lastActivityAt: Long
)

data class CommentAnalyticsSummary(
    val totalComments: Int,
    val activeComments: Int,
    val deletedComments: Int,
    val topLevelCount: Int,
    val repliesCount: Int,
    val uniqueAuthorsCount: Int,
    val totalLikes: Int,
    val verifiedCommentsCount: Int,
    val pinnedCount: Int,
    val topAuthors: List<CommentAuthorInsight>,
    val postBreakdowns: List<CommentPostBreakdown>,
    val hourlyActivity: List<Int> // 24 buckets [0..23]
)

object CommentTreeEngine {

    private const val IG_SHORTCODE_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun shortcodeToMediaId(shortcode: String): String? {
        val clean = shortcode.trim().substringBefore('/').substringBefore('?')
        if (clean.isBlank()) return null
        val base = if (clean.length > 11 && clean.length <= 28) clean.take(11) else clean
        var id = BigInteger.ZERO
        val radix = BigInteger.valueOf(64L)
        for (ch in base) {
            val idx = IG_SHORTCODE_ALPHABET.indexOf(ch)
            if (idx < 0) return null
            id = id.multiply(radix).add(BigInteger.valueOf(idx.toLong()))
        }
        return if (id > BigInteger.ZERO) id.toString() else null
    }

    /**
     * Resolves exact hierarchical chain metadata (root ID, thread depth, replied-to username,
     * and readable reply path like `@root > @mid > @leaf`) for every comment in [comments].
     */
    fun resolveChainMeta(comments: List<PostCommentEntity>): Map<String, CommentChainMeta> {
        if (comments.isEmpty()) return emptyMap()
        val byId = comments.associateBy { it.id }
        val result = HashMap<String, CommentChainMeta>(comments.size)

        for (c in comments) {
            val chain = mutableListOf<PostCommentEntity>()
            val visited = hashSetOf<String>()
            var cur: PostCommentEntity? = c
            while (cur != null && visited.add(cur.id)) {
                chain.add(cur)
                val pid = cur.parentCommentId?.takeIf { it.isNotBlank() && it != cur.id }
                cur = if (pid != null) byId[pid] else null
            }
            chain.reverse() // root -> ... -> self
            val root = chain.first()
            val directParent = c.parentCommentId?.takeIf { it.isNotBlank() && it != c.id }?.let { byId[it] }
            val depth = if (chain.size > 1) {
                chain.size - 1
            } else if (!c.parentCommentId.isNullOrBlank() && c.parentCommentId != c.id) {
                maxOf(1, c.threadDepth)
            } else {
                0
            }
            val replyTo = c.replyToUsername?.takeIf { it.isNotBlank() }
                ?: directParent?.authorUsername?.takeIf { it.isNotBlank() }
            val path = chain.joinToString(" > ") { "@${it.authorUsername}" }

            result[c.id] = CommentChainMeta(
                commentId = c.id,
                rootCommentId = root.id,
                parentCommentId = c.parentCommentId?.takeIf { it.isNotBlank() && it != c.id },
                threadDepth = depth,
                replyToUsername = replyTo,
                replyPath = path
            )
        }
        return result
    }

    fun buildCommentTree(comments: List<PostCommentEntity>): List<CommentThreadNode> {
        if (comments.isEmpty()) return emptyList()

        val byId = LinkedHashMap<String, PostCommentEntity>(comments.size)
        for (c in comments) {
            byId[c.id] = c
        }

        val repliesByParent = LinkedHashMap<String, MutableList<PostCommentEntity>>()
        val roots = mutableListOf<PostCommentEntity>()

        for (c in byId.values) {
            val parentId = c.parentCommentId?.takeIf { it.isNotBlank() && it != c.id }
            if (parentId != null && byId.containsKey(parentId)) {
                repliesByParent.getOrPut(parentId) { mutableListOf() }.add(c)
            } else {
                roots.add(c)
            }
        }

        return roots.map { root ->
            val collected = mutableListOf<PostCommentEntity>()
            val queue = ArrayDeque<String>()
            queue.add(root.id)
            val visited = hashSetOf(root.id)
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                val direct = repliesByParent[cur].orEmpty()
                for (child in direct) {
                    if (visited.add(child.id)) {
                        collected.add(child)
                        queue.add(child.id)
                    }
                }
            }
            CommentThreadNode(
                comment = root,
                replies = collected.sortedBy { it.createdAt }
            )
        }
    }

    fun computeStats(
        comments: List<PostCommentEntity>,
        reportedTotalCount: Int = 0
    ): CommentTreeStats {
        if (comments.isEmpty()) {
            return CommentTreeStats(
                totalCount = 0,
                topLevelCount = 0,
                replyCount = 0,
                uniqueAuthorsCount = 0,
                collectionStatus = "empty",
                deletedCount = 0,
                activeCount = 0,
                pinnedCount = 0
            )
        }
        val byId = comments.associateBy { it.id }
        var topLevel = 0
        var replies = 0
        var deleted = 0
        var pinned = 0
        val authors = HashSet<String>()
        var anyPartial = false

        for (c in byId.values) {
            val isReply = !c.parentCommentId.isNullOrBlank() && c.parentCommentId != c.id
            if (isReply) replies++ else topLevel++
            if (c.isDeleted) deleted++
            if (c.isPinned) pinned++
            if (c.authorUsername.isNotBlank()) {
                authors.add(c.authorUsername.lowercase(Locale.ROOT))
            }
            if (c.collectionStatus.equals("partial", ignoreCase = true)) {
                anyPartial = true
            }
        }

        val active = byId.size - deleted
        val status = when {
            anyPartial -> "partial"
            reportedTotalCount > 0 && active < reportedTotalCount -> "partial"
            else -> "complete"
        }

        return CommentTreeStats(
            totalCount = byId.size,
            topLevelCount = topLevel,
            replyCount = replies,
            uniqueAuthorsCount = authors.size,
            collectionStatus = status,
            deletedCount = deleted,
            activeCount = active,
            pinnedCount = pinned
        )
    }

    fun computeAnalytics(
        comments: List<PostCommentEntity>,
        posts: List<PostEntity> = emptyList()
    ): CommentAnalyticsSummary {
        if (comments.isEmpty()) {
            return CommentAnalyticsSummary(
                totalComments = 0,
                activeComments = 0,
                deletedComments = 0,
                topLevelCount = 0,
                repliesCount = 0,
                uniqueAuthorsCount = 0,
                totalLikes = 0,
                verifiedCommentsCount = 0,
                pinnedCount = 0,
                topAuthors = emptyList(),
                postBreakdowns = emptyList(),
                hourlyActivity = List(24) { 0 }
            )
        }

        val byId = comments.associateBy { it.id }.values.toList()
        val hourly = IntArray(24)
        val cal = Calendar.getInstance()

        var deleted = 0
        var replies = 0
        var topLevel = 0
        var totalLikes = 0
        var verifiedCount = 0
        var pinnedCount = 0

        data class AuthorAcc(
            val username: String,
            var fullName: String,
            var avatarUrl: String?,
            var isVerified: Boolean,
            var total: Int = 0,
            var top: Int = 0,
            var reply: Int = 0,
            var deleted: Int = 0,
            var likes: Int = 0,
            val postIds: HashSet<String> = HashSet(),
            var lastAt: Long = 0L
        )

        val authorMap = HashMap<String, AuthorAcc>()
        val commentsByPost = HashMap<String, MutableList<PostCommentEntity>>()

        for (c in byId) {
            val isReply = !c.parentCommentId.isNullOrBlank() && c.parentCommentId != c.id
            if (isReply) replies++ else topLevel++
            if (c.isDeleted) deleted++
            if (c.isAuthorVerified) verifiedCount++
            if (c.isPinned) pinnedCount++
            totalLikes += c.likeCount

            if (c.createdAt > 0L) {
                cal.timeInMillis = c.createdAt
                val h = cal.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
                hourly[h]++
            }

            val key = c.authorUsername.trim().lowercase(Locale.ROOT).ifBlank { "unknown" }
            val acc = authorMap.getOrPut(key) {
                AuthorAcc(
                    username = c.authorUsername.trim().ifBlank { "unknown" },
                    fullName = c.authorFullName,
                    avatarUrl = c.authorAvatarUrl,
                    isVerified = c.isAuthorVerified
                )
            }
            acc.total++
            if (isReply) acc.reply++ else acc.top++
            if (c.isDeleted) acc.deleted++
            acc.likes += c.likeCount
            acc.postIds.add(c.postId)
            if (c.createdAt > acc.lastAt) acc.lastAt = c.createdAt
            if (acc.avatarUrl.isNullOrBlank() && !c.authorAvatarUrl.isNullOrBlank()) acc.avatarUrl = c.authorAvatarUrl
            if (acc.fullName.isBlank() && c.authorFullName.isNotBlank()) acc.fullName = c.authorFullName
            if (c.isAuthorVerified) acc.isVerified = true

            commentsByPost.getOrPut(c.postId) { mutableListOf() }.add(c)
        }

        val topAuthors = authorMap.values
            .sortedWith(
                compareByDescending<AuthorAcc> { it.total }
                    .thenByDescending { it.likes }
                    .thenByDescending { it.lastAt }
            )
            .map {
                CommentAuthorInsight(
                    username = it.username,
                    fullName = it.fullName,
                    avatarUrl = it.avatarUrl,
                    isVerified = it.isVerified,
                    totalComments = it.total,
                    topLevelCount = it.top,
                    replyCount = it.reply,
                    deletedCount = it.deleted,
                    totalLikes = it.likes,
                    postsCommentedCount = it.postIds.size,
                    lastCommentAt = it.lastAt
                )
            }

        val postsById = posts.associateBy { it.id }
        val postBreakdowns = commentsByPost.entries.map { (postId, list) ->
            val p = postsById[postId]
            val delCnt = list.count { it.isDeleted }
            val repCnt = list.count { !it.parentCommentId.isNullOrBlank() && it.parentCommentId != it.id }
            val authorsCnt = list.map { it.authorUsername.lowercase(Locale.ROOT) }.toSet().size
            CommentPostBreakdown(
                postId = postId,
                caption = p?.caption.orEmpty(),
                thumbPath = p?.localThumbPath?.takeIf { it.isNotBlank() }
                    ?: p?.localPath?.takeIf { it.isNotBlank() }
                    ?: p?.displayUrl,
                totalComments = list.size,
                activeComments = list.size - delCnt,
                deletedComments = delCnt,
                repliesCount = repCnt,
                uniqueAuthors = authorsCnt,
                lastActivityAt = list.maxOfOrNull { maxOf(it.createdAt, it.deletedAt ?: 0L) } ?: 0L
            )
        }.sortedWith(
            compareByDescending<CommentPostBreakdown> { it.deletedComments }
                .thenByDescending { it.totalComments }
        )

        return CommentAnalyticsSummary(
            totalComments = byId.size,
            activeComments = byId.size - deleted,
            deletedComments = deleted,
            topLevelCount = topLevel,
            repliesCount = replies,
            uniqueAuthorsCount = authorMap.size,
            totalLikes = totalLikes,
            verifiedCommentsCount = verifiedCount,
            pinnedCount = pinnedCount,
            topAuthors = topAuthors,
            postBreakdowns = postBreakdowns,
            hourlyActivity = hourly.toList()
        )
    }

    fun queryTree(
        comments: List<PostCommentEntity>,
        options: CommentQueryOptions
    ): List<CommentThreadNode> {
        val scopedComments = if (!options.postIdFilter.isNullOrBlank()) {
            comments.filter { it.postId == options.postIdFilter }
        } else {
            comments
        }
        val rawTree = buildCommentTree(scopedComments)
        if (rawTree.isEmpty()) return emptyList()

        val q = options.searchQuery.trim().lowercase(Locale.ROOT)
        val authorQ = options.authorFilter?.trim()?.trimStart('@')?.lowercase(Locale.ROOT).orEmpty()
        val hasTextQuery = q.isNotBlank()
        val hasAuthorFilter = authorQ.isNotBlank()

        fun matchesItem(c: PostCommentEntity): Boolean {
            if (options.minLikes > 0 && c.likeCount < options.minLikes) return false
            if (options.filterMode == CommentFilterMode.VERIFIED_ONLY && !c.isAuthorVerified) return false
            if (options.filterMode == CommentFilterMode.DELETED_ONLY && !c.isDeleted) return false
            if (options.filterMode == CommentFilterMode.PINNED_ONLY && !c.isPinned) return false
            if (hasAuthorFilter && !c.authorUsername.equals(authorQ, ignoreCase = true)) return false
            if (hasTextQuery) {
                val cleanQ = q.removePrefix("@")
                val hit = c.text.lowercase(Locale.ROOT).contains(q) ||
                    c.authorUsername.lowercase(Locale.ROOT).contains(cleanQ) ||
                    c.authorFullName.lowercase(Locale.ROOT).contains(q) ||
                    (c.authorId?.lowercase(Locale.ROOT)?.contains(q) == true) ||
                    (c.replyToUsername?.lowercase(Locale.ROOT)?.contains(cleanQ) == true) ||
                    c.id.lowercase(Locale.ROOT).contains(q)
                if (!hit) return false
            }
            return true
        }

        val filtered = mutableListOf<CommentThreadNode>()

        for (node in rawTree) {
            if (options.filterMode == CommentFilterMode.WITH_REPLIES && node.replies.isEmpty() && node.comment.replyCount == 0) {
                continue
            }
            if (options.filterMode == CommentFilterMode.REPLIES_ONLY && node.replies.isEmpty()) {
                continue
            }

            val parentMatches = matchesItem(node.comment)
            val candidateReplies = if (options.filterMode == CommentFilterMode.TOP_LEVEL_ONLY) {
                emptyList()
            } else {
                node.replies
            }

            val matchingReplies = candidateReplies.filter { matchesItem(it) }
            val anyItemConstraint = hasTextQuery ||
                hasAuthorFilter ||
                options.minLikes > 0 ||
                options.filterMode == CommentFilterMode.VERIFIED_ONLY ||
                options.filterMode == CommentFilterMode.DELETED_ONLY ||
                options.filterMode == CommentFilterMode.PINNED_ONLY

            val includeNode = when {
                options.filterMode == CommentFilterMode.REPLIES_ONLY -> matchingReplies.isNotEmpty()
                !anyItemConstraint -> true
                parentMatches -> true
                matchingReplies.isNotEmpty() -> true
                else -> false
            }

            if (!includeNode) continue

            val shownReplies = when {
                options.filterMode == CommentFilterMode.TOP_LEVEL_ONLY -> emptyList()
                options.filterMode == CommentFilterMode.REPLIES_ONLY -> matchingReplies
                options.filterMode == CommentFilterMode.DELETED_ONLY -> {
                    if (parentMatches && matchingReplies.isEmpty()) emptyList() else matchingReplies
                }
                !anyItemConstraint -> candidateReplies
                parentMatches && !hasAuthorFilter && options.minLikes == 0 &&
                    options.filterMode != CommentFilterMode.VERIFIED_ONLY &&
                    options.filterMode != CommentFilterMode.PINNED_ONLY -> {
                    candidateReplies
                }
                matchingReplies.isNotEmpty() -> matchingReplies
                else -> emptyList()
            }

            val sortedReplies = when (options.sortOrder) {
                CommentSortOrder.MOST_LIKED -> shownReplies.sortedWith(
                    compareByDescending<PostCommentEntity> { it.likeCount }.thenBy { it.createdAt }
                )
                CommentSortOrder.NEWEST -> shownReplies.sortedByDescending { it.createdAt }
                CommentSortOrder.RECENTLY_DELETED -> shownReplies.sortedByDescending { it.deletedAt ?: 0L }
                else -> shownReplies.sortedBy { it.createdAt }
            }

            filtered.add(
                CommentThreadNode(
                    comment = node.comment,
                    replies = sortedReplies,
                    matchedSelf = (hasTextQuery || options.filterMode == CommentFilterMode.DELETED_ONLY) && parentMatches,
                    matchedReplyCount = if (anyItemConstraint || options.filterMode == CommentFilterMode.REPLIES_ONLY) {
                        matchingReplies.size
                    } else 0
                )
            )
        }

        val comparator: Comparator<CommentThreadNode> = when (options.sortOrder) {
            CommentSortOrder.MOST_LIKED -> compareByDescending<CommentThreadNode> { it.comment.likeCount }
                .thenByDescending { it.comment.createdAt }
            CommentSortOrder.NEWEST -> compareByDescending<CommentThreadNode> { it.comment.createdAt }
            CommentSortOrder.OLDEST -> compareBy<CommentThreadNode> { it.comment.createdAt }
            CommentSortOrder.MOST_REPLIES -> compareByDescending<CommentThreadNode> { it.totalReplyCount }
                .thenByDescending { it.comment.likeCount }
            CommentSortOrder.AUTHOR_AZ -> compareBy<CommentThreadNode> { it.comment.authorUsername.lowercase(Locale.ROOT) }
                .thenByDescending { it.comment.createdAt }
            CommentSortOrder.RECENTLY_DELETED -> compareByDescending<CommentThreadNode> { node ->
                maxOf(node.comment.deletedAt ?: 0L, node.replies.maxOfOrNull { it.deletedAt ?: 0L } ?: 0L)
            }.thenByDescending { it.comment.createdAt }
        }

        return filtered.sortedWith(comparator)
    }
}
