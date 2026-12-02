package com.instalogger.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PostCommentDao {
    @Query("SELECT * FROM post_comments WHERE postId = :postId ORDER BY createdAt ASC")
    fun getCommentsForPostFlow(postId: String): Flow<List<PostCommentEntity>>

    @Query("SELECT * FROM post_comments WHERE postId = :postId ORDER BY createdAt ASC")
    suspend fun getCommentsForPost(postId: String): List<PostCommentEntity>

    @Query("SELECT * FROM post_comments WHERE postId IN (:postIds) ORDER BY createdAt ASC")
    suspend fun getCommentsForPosts(postIds: List<String>): List<PostCommentEntity>

    @Query("SELECT COUNT(*) FROM post_comments WHERE postId = :postId")
    fun getCommentsCountForPostFlow(postId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM post_comments WHERE postId = :postId")
    suspend fun getCommentsCountForPost(postId: String): Int

    @Query(
        """
        SELECT * FROM post_comments
        WHERE LOWER(username) = LOWER(:username)
          AND postId IN (SELECT id FROM posts WHERE LOWER(username) = LOWER(:username))
        ORDER BY createdAt DESC
        """
    )
    fun getCommentsForTargetFlow(username: String): Flow<List<PostCommentEntity>>

    @Query(
        """
        SELECT * FROM post_comments
        WHERE LOWER(username) = LOWER(:username)
          AND postId IN (SELECT id FROM posts WHERE LOWER(username) = LOWER(:username))
        ORDER BY createdAt DESC
        """
    )
    suspend fun getCommentsForTarget(username: String): List<PostCommentEntity>

    @Query(
        """
        SELECT * FROM post_comments
        WHERE LOWER(username) = LOWER(:username)
          AND isDeleted = 1
          AND postId IN (SELECT id FROM posts WHERE LOWER(username) = LOWER(:username))
        ORDER BY deletedAt DESC, createdAt DESC
        """
    )
    fun getDeletedCommentsForTargetFlow(username: String): Flow<List<PostCommentEntity>>

    @Query(
        """
        SELECT COUNT(*) FROM post_comments
        WHERE LOWER(username) = LOWER(:username)
          AND postId IN (SELECT id FROM posts WHERE LOWER(username) = LOWER(:username))
        """
    )
    fun getTotalCommentsCountForTargetFlow(username: String): Flow<Int>

    @Query(
        """
        SELECT COUNT(*) FROM post_comments
        WHERE LOWER(username) = LOWER(:username)
          AND isDeleted = 1
          AND postId IN (SELECT id FROM posts WHERE LOWER(username) = LOWER(:username))
        """
    )
    fun getDeletedCommentsCountForTargetFlow(username: String): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertComments(comments: List<PostCommentEntity>)

    @Query("UPDATE post_comments SET isDeleted = 1, deletedAt = :deletedAt WHERE id IN (:ids) AND isDeleted = 0")
    suspend fun markCommentsDeleted(ids: List<String>, deletedAt: Long)

    @Query("UPDATE post_comments SET isDeleted = 0, deletedAt = NULL, lastSeenAt = :lastSeenAt WHERE id IN (:ids)")
    suspend fun markCommentsActive(ids: List<String>, lastSeenAt: Long)

    @Query("DELETE FROM post_comments WHERE postId = :postId")
    suspend fun deleteCommentsForPost(postId: String)

    @Query("DELETE FROM post_comments WHERE LOWER(username) = LOWER(:username)")
    suspend fun deleteCommentsForUser(username: String)

    @Query(
        """
        DELETE FROM post_comments
        WHERE LOWER(username) = '__repost_cache__'
           OR (
               postId IN (SELECT originalShortcode FROM target_reposts)
               AND postId NOT IN (SELECT id FROM posts WHERE LOWER(posts.username) = LOWER(post_comments.username))
           )
        """
    )
    suspend fun deleteOrphanedRepostComments(): Int
}
