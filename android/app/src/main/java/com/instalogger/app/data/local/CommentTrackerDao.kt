package com.instalogger.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CommentTrackerDao {
    @Query("SELECT * FROM comment_trackers WHERE LOWER(targetUsername) = LOWER(:targetUsername) ORDER BY createdAt DESC")
    fun getTrackersForTargetFlow(targetUsername: String): Flow<List<CommentTrackerEntity>>

    @Query("SELECT * FROM comment_trackers WHERE LOWER(targetUsername) = LOWER(:targetUsername) AND isEnabled = 1 ORDER BY createdAt DESC")
    suspend fun getEnabledTrackersForTarget(targetUsername: String): List<CommentTrackerEntity>

    @Query("SELECT * FROM comment_trackers WHERE isEnabled = 1 ORDER BY createdAt DESC")
    suspend fun getAllEnabledTrackers(): List<CommentTrackerEntity>

    @Query("SELECT COUNT(*) FROM comment_trackers WHERE LOWER(targetUsername) = LOWER(:targetUsername) AND isEnabled = 1")
    fun getEnabledTrackerCountFlow(targetUsername: String): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTracker(tracker: CommentTrackerEntity): Long

    @Query("UPDATE comment_trackers SET isEnabled = :enabled WHERE id = :id")
    suspend fun setTrackerEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE comment_trackers SET notifyOnNew = :notifyOnNew, notifyOnDelete = :notifyOnDelete WHERE id = :id")
    suspend fun updateTrackerEvents(id: Long, notifyOnNew: Boolean, notifyOnDelete: Boolean)

    @Query("UPDATE comment_trackers SET triggerCount = triggerCount + :increment, lastTriggeredAt = :triggeredAt WHERE id = :id")
    suspend fun recordTrigger(id: Long, triggeredAt: Long, increment: Int = 1)

    @Query("DELETE FROM comment_trackers WHERE id = :id")
    suspend fun deleteTrackerById(id: Long)

    @Query("DELETE FROM comment_trackers WHERE LOWER(targetUsername) = LOWER(:targetUsername)")
    suspend fun deleteTrackersForTarget(targetUsername: String)
}
