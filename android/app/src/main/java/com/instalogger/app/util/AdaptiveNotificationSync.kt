package com.instalogger.app.util

import android.content.Context
import com.instalogger.app.R
import com.instalogger.app.data.local.AppDatabase
import com.instalogger.app.service.InstaLoggerForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Coordinates real-time in-place updates for both Android system notifications AND Room DB
 * (`notifications` + `change_logs`) as media items transition through:
 *   Detected/Queued -> Downloading -> Archived (Completed) / Failed.
 *
 * Ensures that even if the user re-opens InstaLogger hours later, every notification and activity
 * log card reflects the final archive result with the local Vault thumbnail.
 */
class AdaptiveNotificationSync(
    private val context: Context,
    private val database: AppDatabase
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        const val STAGE_MARKER = "||stage:"
        const val STAGE_QUEUED = "queued"
        const val STAGE_DOWNLOADING = "downloading"
        const val STAGE_ARCHIVED = "archived"
        const val STAGE_FAILED = "failed"

        fun stripStage(subtitleMeta: String?): String {
            val raw = subtitleMeta ?: return ""
            val idx = raw.indexOf(STAGE_MARKER)
            return if (idx >= 0) raw.substring(0, idx).trim() else raw.trim()
        }

        fun extractStage(subtitleMeta: String?): String? {
            val raw = subtitleMeta ?: return null
            val idx = raw.indexOf(STAGE_MARKER)
            if (idx < 0) return null
            return raw.substring(idx + STAGE_MARKER.length).trim().lowercase().takeIf { it.isNotBlank() }
        }

        fun withStage(baseMeta: String?, stage: String): String {
            val cleanBase = stripStage(baseMeta)
            return if (cleanBase.isNotBlank()) "$cleanBase$STAGE_MARKER$stage" else "$STAGE_MARKER$stage"
        }
    }

    fun onMediaArchiveStageChanged(
        refId: String,
        username: String,
        kind: String, // "story", "highlight", "post"
        stage: String, // STAGE_DOWNLOADING, STAGE_ARCHIVED, STAGE_FAILED
        localThumbPath: String? = null,
        progressPct: Int? = null
    ) {
        if (refId.isBlank()) return
        scope.launch {
            runCatching {
                val resCtx = LanguageManager.getLocalizedAppContext(context)
                val notifDao = database.notificationDao()
                val logDao = database.changeLogDao()

                val existingNotif = notifDao.findLatestByRefId(refId)
                val existingLog = logDao.findLatestByRefId(refId)
                if (existingNotif == null && existingLog == null) return@launch

                val baseMeta = stripStage(existingNotif?.subtitleMeta ?: existingLog?.subtitleMeta)
                val updatedMeta = withStage(baseMeta, stage)
                val effectiveThumb = localThumbPath?.takeIf { it.isNotBlank() }
                    ?: existingNotif?.mediaThumbnailPath
                    ?: existingLog?.mediaThumbnailPath

                val mType = (existingNotif?.mediaType ?: existingLog?.mediaType).orEmpty().lowercase()
                val typeLabel = when {
                    mType.contains("video") -> resCtx.getString(R.string.notif_media_type_video)
                    mType.contains("carousel") -> resCtx.getString(R.string.notif_media_type_carousel)
                    mType.contains("reel") -> resCtx.getString(R.string.notif_media_type_reel)
                    else -> resCtx.getString(R.string.notif_media_type_photo)
                }

                val updatedMessage = buildStageDescription(
                    resCtx = resCtx,
                    kind = kind,
                    stage = stage,
                    typeLabel = typeLabel,
                    baseMeta = baseMeta,
                    refId = refId,
                    progressPct = progressPct
                )

                // 1. Persist final/live state directly into Room DB (notifications + change_logs)
                if (existingNotif != null) {
                    notifDao.updateAdaptiveStatusByRefId(
                        refId = refId,
                        message = updatedMessage,
                        subtitleMeta = updatedMeta,
                        mediaThumbnailPath = effectiveThumb
                    )
                }
                if (existingLog != null) {
                    logDao.updateAdaptiveStatusByRefId(
                        refId = refId,
                        newValue = updatedMessage,
                        subtitleMeta = updatedMeta,
                        mediaThumbnailPath = effectiveThumb
                    )
                }

                // 2. Mutate active Android system notification in-place (only if not yet read)
                val svc = InstaLoggerForegroundService.instance
                if (svc != null && existingNotif != null && !existingNotif.isRead) {
                    val localizedTitle = existingNotif.title
                    val isDownloading = stage == STAGE_DOWNLOADING
                    svc.showAdaptiveStatusNotification(
                        refKey = refId,
                        title = localizedTitle,
                        message = updatedMessage,
                        eventType = existingNotif.eventType,
                        targetUsername = username.ifBlank { existingNotif.username },
                        mediaThumbnailPath = effectiveThumb,
                        ongoing = isDownloading,
                        progressCurrent = if (isDownloading && progressPct != null) progressPct.coerceIn(0, 100) else 0,
                        progressMax = if (isDownloading) 100 else 0,
                        onlyAlertOnce = true
                    )
                }
            }.onFailure { e ->
                AppLogger.w("AdaptiveNotifSync", "Failed updating adaptive notification for $refId: ${e.message}")
            }
        }
    }

    private fun buildStageDescription(
        resCtx: Context,
        kind: String,
        stage: String,
        typeLabel: String,
        baseMeta: String,
        refId: String,
        progressPct: Int?
    ): String {
        val label = when {
            baseMeta.isNotBlank() && !baseMeta.startsWith("/p/") -> baseMeta
            else -> refId
        }
        return when (stage) {
            STAGE_DOWNLOADING -> {
                if (progressPct != null && progressPct in 1..99) {
                    resCtx.getString(R.string.notif_archive_stage_downloading_pct, typeLabel, progressPct)
                } else {
                    resCtx.getString(R.string.notif_archive_stage_downloading, typeLabel, label)
                }
            }
            STAGE_ARCHIVED -> {
                when (kind) {
                    "story" -> resCtx.getString(R.string.notif_story_added_archived_desc, typeLabel, label)
                    "highlight" -> resCtx.getString(R.string.notif_highlight_added_archived_desc, label)
                    else -> resCtx.getString(R.string.notif_post_added_archived_desc, typeLabel, label)
                }
            }
            STAGE_FAILED -> {
                resCtx.getString(R.string.notif_archive_stage_failed, typeLabel, label)
            }
            else -> {
                resCtx.getString(R.string.notif_story_added_single_desc, typeLabel, label)
            }
        }
    }
}
