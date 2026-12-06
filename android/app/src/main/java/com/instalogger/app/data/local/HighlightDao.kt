package com.instalogger.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface HighlightDao {
    @Query("SELECT * FROM highlights WHERE LOWER(username) = LOWER(:username) ORDER BY isVanished ASC, archivedAt DESC")
    fun getHighlightsForUser(username: String): Flow<List<HighlightEntity>>

    @Query("SELECT * FROM highlights WHERE LOWER(username) = LOWER(:username) ORDER BY isVanished ASC, archivedAt DESC")
    suspend fun getHighlightsListForUser(username: String): List<HighlightEntity>

    @Query("SELECT * FROM highlight_media WHERE highlightId = :highlightId ORDER BY takenAt ASC")
    fun getMediaForHighlight(highlightId: String): Flow<List<HighlightMediaEntity>>

    @Query("SELECT * FROM highlight_media WHERE highlightId = :highlightId ORDER BY takenAt ASC")
    suspend fun getMediaListForHighlight(highlightId: String): List<HighlightMediaEntity>

    @Query("SELECT * FROM highlight_media WHERE LOWER(highlightId) = 'active_story:' || LOWER(:username) ORDER BY takenAt DESC")
    fun getArchivedStoriesForUser(username: String): Flow<List<HighlightMediaEntity>>

    @Query("SELECT * FROM highlight_media WHERE LOWER(highlightId) = 'active_story:' || LOWER(:username) ORDER BY takenAt DESC")
    suspend fun getArchivedStoriesListForUser(username: String): List<HighlightMediaEntity>

    @Query("SELECT * FROM highlight_media WHERE LOWER(username) = LOWER(:username) AND LOWER(highlightId) NOT LIKE 'active_story:%' ORDER BY takenAt DESC")
    fun getAllHighlightMediaForUser(username: String): Flow<List<HighlightMediaEntity>>

    @Query("SELECT * FROM highlight_media WHERE LOWER(username) = LOWER(:username) AND LOWER(highlightId) NOT LIKE 'active_story:%' ORDER BY takenAt DESC")
    suspend fun getAllHighlightMediaListForUser(username: String): List<HighlightMediaEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHighlights(highlights: List<HighlightEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHighlightMedia(media: List<HighlightMediaEntity>)

    @Query("SELECT * FROM highlights WHERE id = :id LIMIT 1")
    suspend fun getHighlightById(id: String): HighlightEntity?

    @Query("SELECT * FROM highlight_media WHERE id = :id LIMIT 1")
    suspend fun getMediaById(id: String): HighlightMediaEntity?

    @Query("SELECT * FROM highlight_media WHERE downloadStatus = 'paused'")
    suspend fun getPausedHighlightMedia(): List<HighlightMediaEntity>

    @Query("UPDATE highlight_media SET downloadStatus = :status WHERE id = :id AND downloadStatus != 'complete'")
    suspend fun updateDownloadStatusIfIncomplete(id: String, status: String)

    @Query("UPDATE highlight_media SET localPath = :localPath, fileSize = :fileSize, mediaType = :mediaType, downloadStatus = :downloadStatus WHERE id = :id")
    suspend fun updateMediaArchived(id: String, localPath: String, fileSize: Long, mediaType: String, downloadStatus: String)

    @Query("UPDATE highlights SET isVanished = 1, vanishedAt = :vanishedAt WHERE id = :id")
    suspend fun markHighlightVanished(id: String, vanishedAt: Long)

    @Query("UPDATE highlights SET isVanished = 0, vanishedAt = NULL WHERE id = :id")
    suspend fun markHighlightActive(id: String)

    @Query("UPDATE highlight_media SET isVanished = 1, vanishedAt = :vanishedAt WHERE id = :id")
    suspend fun markHighlightMediaVanished(id: String, vanishedAt: Long)

    @Query("UPDATE highlight_media SET isVanished = 0, vanishedAt = NULL WHERE id = :id")
    suspend fun markHighlightMediaActive(id: String)

    @Query("DELETE FROM highlights WHERE id = :id")
    suspend fun deleteHighlightById(id: String)

    @Query("DELETE FROM highlight_media WHERE highlightId = :highlightId")
    suspend fun deleteMediaForHighlight(highlightId: String)

    @Query("DELETE FROM highlight_media WHERE id = :id")
    suspend fun deleteHighlightMediaById(id: String)

    @Query("DELETE FROM highlight_media WHERE LOWER(highlightId) = 'active_story:' || LOWER(:username)")
    suspend fun deleteArchivedStoriesForUser(username: String)

    @Query("DELETE FROM highlights WHERE LOWER(username) = LOWER(:username)")
    suspend fun deleteHighlightsForUser(username: String)

    @Query("DELETE FROM highlight_media WHERE LOWER(username) = LOWER(:username)")
    suspend fun deleteMediaForUser(username: String)

    @Query("DELETE FROM highlights")
    suspend fun clearAll()

    @Query("DELETE FROM highlight_media")
    suspend fun clearAllMedia()
}
