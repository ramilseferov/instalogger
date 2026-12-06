package com.instalogger.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface NotificationDao {
    @Query("SELECT * FROM notifications ORDER BY timestamp DESC")
    fun getAllNotifications(): Flow<List<NotificationEntity>>

    @Query("SELECT COUNT(*) FROM notifications WHERE isRead = 0")
    fun getUnreadCount(): Flow<Int>

    @Query("SELECT * FROM notifications WHERE (LOWER(username) = LOWER(:username) OR LOWER(targetId) = LOWER(:username)) AND eventType = :eventType ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLatestNotificationForEvent(username: String, eventType: String): NotificationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNotification(notification: NotificationEntity): Long

    @Query("UPDATE notifications SET isRead = 1 WHERE id = :id")
    suspend fun markAsRead(id: Long)

    @Query("UPDATE notifications SET isRead = 1")
    suspend fun markAllAsRead()

    @Query("DELETE FROM notifications WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM notifications WHERE LOWER(username) = LOWER(:username) OR LOWER(targetId) = LOWER(:username)")
    suspend fun deleteNotificationsForTarget(username: String)

    @Query("SELECT * FROM notifications WHERE refId = :refId ORDER BY timestamp DESC LIMIT 1")
    suspend fun findLatestByRefId(refId: String): NotificationEntity?

    @Query(
        """
        UPDATE notifications
        SET message = :message,
            subtitleMeta = COALESCE(:subtitleMeta, subtitleMeta),
            mediaThumbnailPath = COALESCE(:mediaThumbnailPath, mediaThumbnailPath)
        WHERE refId = :refId
        """
    )
    suspend fun updateAdaptiveStatusByRefId(
        refId: String,
        message: String,
        subtitleMeta: String?,
        mediaThumbnailPath: String?
    ): Int

    @Query("DELETE FROM notifications")
    suspend fun clearAll()
}
