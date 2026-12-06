package com.instalogger.app.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface ChangeLogDao {
    @Query("SELECT * FROM change_logs ORDER BY timestamp DESC")
    fun getAllLogs(): Flow<List<ChangeLogEntity>>

    @Query("SELECT * FROM change_logs WHERE LOWER(targetUsername) = LOWER(:username) ORDER BY timestamp DESC")
    fun getLogsForTarget(username: String): Flow<List<ChangeLogEntity>>

    @Query("SELECT * FROM change_logs WHERE LOWER(targetUsername) = LOWER(:username) AND eventType = :eventType ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLatestLogForEvent(username: String, eventType: String): ChangeLogEntity?

    @Query("SELECT * FROM change_logs WHERE LOWER(targetUsername) = LOWER(:username) AND eventType = :eventType AND oldValue = :oldValue ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLatestLogForEventAndOldValue(username: String, eventType: String, oldValue: String): ChangeLogEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: ChangeLogEntity): Long

    @Query("DELETE FROM change_logs WHERE id = :id")
    suspend fun deleteLogById(id: Long)

    @Query("DELETE FROM change_logs WHERE LOWER(targetUsername) = LOWER(:username)")
    suspend fun deleteLogsForTarget(username: String)

    @Query("SELECT * FROM change_logs WHERE refId = :refId ORDER BY timestamp DESC LIMIT 1")
    suspend fun findLatestByRefId(refId: String): ChangeLogEntity?

    @Query(
        """
        UPDATE change_logs
        SET newValue = :newValue,
            subtitleMeta = COALESCE(:subtitleMeta, subtitleMeta),
            mediaThumbnailPath = COALESCE(:mediaThumbnailPath, mediaThumbnailPath)
        WHERE refId = :refId
        """
    )
    suspend fun updateAdaptiveStatusByRefId(
        refId: String,
        newValue: String,
        subtitleMeta: String?,
        mediaThumbnailPath: String?
    ): Int

    @Query("DELETE FROM change_logs")
    suspend fun clearAll()
}
