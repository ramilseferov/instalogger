package com.instalogger.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CommentMediaAssetDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<CommentMediaAssetEntity>)

    @Query("SELECT * FROM comment_media_assets WHERE dedupKey = :dedupKey LIMIT 1")
    suspend fun getByKey(dedupKey: String): CommentMediaAssetEntity?

    @Query("SELECT * FROM comment_media_assets WHERE dedupKey IN (:keys)")
    suspend fun getByKeys(keys: List<String>): List<CommentMediaAssetEntity>

    @Query("SELECT * FROM comment_media_assets WHERE dedupKey = :dedupKey LIMIT 1")
    fun observeByKey(dedupKey: String): Flow<CommentMediaAssetEntity?>

    @Query("UPDATE comment_media_assets SET localSavedPath = :path, lastSeenAt = :timestamp WHERE dedupKey = :dedupKey")
    suspend fun markLocalSavedPath(dedupKey: String, path: String, timestamp: Long = System.currentTimeMillis())

    @Query("SELECT COUNT(*) FROM comment_media_assets")
    suspend fun countAll(): Int
}
