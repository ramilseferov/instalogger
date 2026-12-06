package com.instalogger.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RepostDao {
    @Query("SELECT * FROM target_reposts WHERE LOWER(targetUsername) = LOWER(:username) ORDER BY isVanished ASC, repostedAt DESC, firstSeenAt DESC")
    fun getRepostsForUser(username: String): Flow<List<RepostEntity>>

    @Query("SELECT * FROM target_reposts WHERE LOWER(targetUsername) = LOWER(:username) ORDER BY isVanished ASC, repostedAt DESC, firstSeenAt DESC")
    suspend fun getRepostsListForUser(username: String): List<RepostEntity>

    @Query("SELECT * FROM target_reposts WHERE LOWER(targetUsername) = LOWER(:username) AND isVanished = 0")
    suspend fun getActiveRepostsForUser(username: String): List<RepostEntity>

    @Query("SELECT * FROM target_reposts WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): RepostEntity?

    @Query("SELECT * FROM target_reposts WHERE id = :id LIMIT 1")
    fun getByIdFlow(id: String): Flow<RepostEntity?>

    @Query("SELECT * FROM target_reposts WHERE originalShortcode = :shortcode ORDER BY isVanished ASC, lastSeenAt DESC LIMIT 1")
    suspend fun findByShortcode(shortcode: String): RepostEntity?

    @Query("SELECT * FROM target_reposts WHERE originalShortcode = :shortcode AND cacheLocalPath IS NOT NULL LIMIT 1")
    suspend fun findCachedByShortcode(shortcode: String): RepostEntity?

    @Query(
        """
        UPDATE target_reposts
        SET likeCount = CASE WHEN :likeCount > 0 THEN :likeCount ELSE likeCount END,
            commentCount = CASE WHEN :commentCount > 0 THEN :commentCount ELSE commentCount END,
            caption = CASE WHEN :caption IS NOT NULL AND :caption != '' THEN :caption ELSE caption END,
            originalAuthorUsername = CASE WHEN :authorUsername != '' AND originalAuthorUsername = '' THEN :authorUsername ELSE originalAuthorUsername END,
            videoUrl = COALESCE(:videoUrl, videoUrl)
        WHERE id = :id
        """
    )
    suspend fun updateEngagementMetadata(
        id: String,
        likeCount: Int,
        commentCount: Int,
        caption: String?,
        authorUsername: String,
        videoUrl: String?
    )

    @Query("SELECT COUNT(*) FROM target_reposts WHERE LOWER(targetUsername) = LOWER(:username)")
    suspend fun getTotalCountForUser(username: String): Int

    @Query("SELECT COUNT(*) FROM target_reposts WHERE LOWER(targetUsername) = LOWER(:username) AND isVanished = 0")
    suspend fun getActiveCountForUser(username: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRepost(repost: RepostEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReposts(reposts: List<RepostEntity>)

    @Query("UPDATE target_reposts SET isVanished = 1, vanishedAt = :vanishedAt WHERE id = :id")
    suspend fun markVanished(id: String, vanishedAt: Long)

    @Query("UPDATE target_reposts SET isVanished = 0, vanishedAt = NULL, lastSeenAt = :seenAt WHERE id = :id")
    suspend fun markRestored(id: String, seenAt: Long)

    @Query("UPDATE target_reposts SET lastAccessedAt = :accessedAt WHERE id = :id")
    suspend fun touchAccessed(id: String, accessedAt: Long)

    @Query(
        """
        UPDATE target_reposts
        SET cacheLocalPath = :localPath,
            cacheThumbPath = :thumbPath,
            cacheSizeBytes = :sizeBytes,
            cachedAt = :cachedAt,
            lastAccessedAt = :accessedAt
        WHERE id = :id
        """
    )
    suspend fun updateCacheInfo(
        id: String,
        localPath: String?,
        thumbPath: String?,
        sizeBytes: Long,
        cachedAt: Long?,
        accessedAt: Long?
    )

    @Query(
        """
        SELECT * FROM target_reposts
        WHERE cacheLocalPath IS NOT NULL AND cacheLocalPath != ''
        ORDER BY COALESCE(lastAccessedAt, cachedAt, firstSeenAt) ASC
        """
    )
    suspend fun getCachedRepostsOldestFirst(): List<RepostEntity>

    @Query("SELECT COALESCE(SUM(cacheSizeBytes), 0) FROM target_reposts WHERE cacheLocalPath IS NOT NULL AND cacheLocalPath != ''")
    suspend fun getTotalCachedBytes(): Long

    @Query("SELECT COUNT(*) FROM target_reposts WHERE cacheLocalPath IS NOT NULL AND cacheLocalPath != ''")
    suspend fun getTotalCachedCount(): Int

    @Query(
        """
        UPDATE target_reposts
        SET cacheLocalPath = NULL,
            cacheThumbPath = NULL,
            cacheSizeBytes = 0,
            cachedAt = NULL,
            lastAccessedAt = NULL
        WHERE id = :id
        """
    )
    suspend fun clearCacheFieldsForItem(id: String)

    @Query(
        """
        UPDATE target_reposts
        SET cacheLocalPath = NULL,
            cacheThumbPath = NULL,
            cacheSizeBytes = 0,
            cachedAt = NULL,
            lastAccessedAt = NULL
        """
    )
    suspend fun clearAllCacheFields()

    @Query("DELETE FROM target_reposts WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM target_reposts WHERE LOWER(targetUsername) = LOWER(:username)")
    suspend fun deleteForUser(username: String)

    @Query("DELETE FROM target_reposts")
    suspend fun clearAll()
}
