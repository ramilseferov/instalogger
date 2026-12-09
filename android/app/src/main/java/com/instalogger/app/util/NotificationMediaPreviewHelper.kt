package com.instalogger.app.util

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.LruCache
import com.instalogger.app.InstaLoggerApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale

data class ResolvedNotificationPreview(
    val model: Any?,
    val hasLocalFile: Boolean,
    val isVideoSource: Boolean
)

/**
 * Resolves and caches lightweight visual preview thumbnails for notification cards,
 * including real video frame extraction for local and encrypted (.mp4.enc) videos
 * as well as Room database fallbacks when a notification lacks a direct image path.
 */
object NotificationMediaPreviewHelper {
    private const val THUMB_CACHE_DIR = "notif_video_thumbs"
    private const val MAX_FRAME_DIM_PX = 360
    private val videoExtensions = setOf("mp4", "m4v", "mov", "webm", "mkv")
    private val decodeSemaphore = Semaphore(2)
    private val memoryCache = LruCache<String, ResolvedNotificationPreview>(180)
    private val shortcodeRegex = Regex("""/(?:p|reel|tv)/([A-Za-z0-9_-]{5,32})""")

    suspend fun resolvePreview(
        context: Context,
        eventType: String,
        username: String,
        mediaThumbnailPath: String?,
        mediaType: String?,
        refId: String?,
        subtitleMeta: String? = null
    ): ResolvedNotificationPreview = withContext(Dispatchers.IO) {
        val cacheKey = buildString {
            append(eventType.lowercase(Locale.ROOT)).append('|')
            append(username.lowercase(Locale.ROOT)).append('|')
            append(mediaThumbnailPath.orEmpty()).append('|')
            append(refId.orEmpty())
        }
        memoryCache.get(cacheKey)?.let { cached ->
            val model = cached.model
            if (model !is File || (model.exists() && model.length() > 0L)) {
                return@withContext cached
            }
        }

        val direct = resolveCandidate(context, mediaThumbnailPath)
        if (direct != null) {
            memoryCache.put(cacheKey, direct)
            return@withContext direct
        }

        val fallback = resolveFromDatabase(
            context = context,
            eventType = eventType,
            username = username,
            mediaType = mediaType,
            refId = refId,
            subtitleMeta = subtitleMeta
        )
        if (fallback != null) {
            memoryCache.put(cacheKey, fallback)
            return@withContext fallback
        }

        val empty = ResolvedNotificationPreview(
            model = null,
            hasLocalFile = false,
            isVideoSource = mediaType.orEmpty().lowercase(Locale.ROOT).let {
                it.contains("video") || it.contains("reel")
            }
        )
        empty
    }

    private suspend fun resolveCandidate(context: Context, rawPath: String?): ResolvedNotificationPreview? {
        val path = rawPath?.trim().orEmpty()
        if (path.isBlank()) return null

        if (path.startsWith("http://", ignoreCase = true) || path.startsWith("https://", ignoreCase = true)) {
            if (isVideoUrl(path)) return null
            return ResolvedNotificationPreview(model = path, hasLocalFile = false, isVideoSource = false)
        }

        val file = File(path)
        if (!file.exists() || file.length() <= 0L) return null

        if (isVideoFile(file)) {
            val frame = extractOrGetCachedVideoFrame(context, file)
            if (frame != null) {
                return ResolvedNotificationPreview(model = frame, hasLocalFile = true, isVideoSource = true)
            }
            return null
        }

        return ResolvedNotificationPreview(model = file, hasLocalFile = true, isVideoSource = false)
    }

    private suspend fun resolveFromDatabase(
        context: Context,
        eventType: String,
        username: String,
        mediaType: String?,
        refId: String?,
        subtitleMeta: String?
    ): ResolvedNotificationPreview? {
        val app = context.applicationContext as? InstaLoggerApp ?: return null
        val db = app.database
        val type = eventType.lowercase(Locale.ROOT)
        val cleanUser = username.trim().removePrefix("@").lowercase(Locale.ROOT)
        val rawRef = refId?.trim().orEmpty()
        val shortcode = when {
            rawRef.contains(":") -> rawRef.substringAfter(":").trim()
            rawRef.isNotBlank() && !rawRef.contains(" ") -> rawRef
            else -> shortcodeRegex.find(subtitleMeta.orEmpty())?.groupValues?.getOrNull(1).orEmpty()
        }

        return try {
            when {
                type.startsWith("post_") -> {
                    val post = shortcode.takeIf { it.isNotBlank() }?.let { db.postDao().getPostById(it) }
                        ?: if (cleanUser.isNotBlank()) db.postDao().getPostsListForUser(cleanUser).firstOrNull() else null
                    if (post != null) {
                        resolveCandidate(context, post.localThumbPath)
                            ?: resolveCandidate(context, post.localPath)
                            ?: resolveCandidate(context, post.displayUrl)
                    } else null
                }
                type.startsWith("repost_") -> {
                    val dao = db.repostDao()
                    val repost = (if (shortcode.isNotBlank() && cleanUser.isNotBlank()) {
                        dao.getById("${cleanUser}_$shortcode") ?: dao.getById("$cleanUser:$shortcode")
                    } else null) ?: shortcode.takeIf { it.isNotBlank() }?.let { dao.findByShortcode(it) }
                    if (repost != null) {
                        resolveCandidate(context, repost.cacheThumbPath)
                            ?: resolveCandidate(context, repost.cacheLocalPath)
                            ?: resolveCandidate(context, repost.thumbnailUrl)
                    } else null
                }
                type.startsWith("story_") -> {
                    val hDao = db.highlightDao()
                    val media = rawRef.takeIf { it.isNotBlank() }?.let { hDao.getMediaById(it) }
                        ?: if (cleanUser.isNotBlank()) hDao.getArchivedStoriesListForUser(cleanUser).firstOrNull() else null
                    if (media != null) {
                        resolveCandidate(context, media.localPath)
                            ?: resolveCandidate(context, media.mediaUrl)
                    } else null
                }
                type.startsWith("highlight_") -> {
                    val hDao = db.highlightDao()
                    val media = rawRef.takeIf { it.isNotBlank() }?.let { hDao.getMediaById(it) }
                    if (media != null) {
                        resolveCandidate(context, media.localPath)
                            ?: resolveCandidate(context, media.mediaUrl)
                    } else {
                        val hl = rawRef.takeIf { it.isNotBlank() }?.let { hDao.getHighlightById(it) }
                            ?: if (cleanUser.isNotBlank()) hDao.getHighlightsListForUser(cleanUser).firstOrNull() else null
                        if (hl != null) {
                            resolveCandidate(context, hl.localCoverPath)
                                ?: resolveCandidate(context, hl.coverUrl)
                        } else null
                    }
                }
                type == "avatar_change" || mediaType.equals("avatar", ignoreCase = true) -> {
                    if (cleanUser.isNotBlank()) {
                        val avatars = db.avatarHistoryDao().getAvatarsListForTarget(cleanUser)
                        val exact = rawRef.takeIf { it.isNotBlank() }?.let { hash ->
                            avatars.firstOrNull { it.fileHash.equals(hash, ignoreCase = true) }
                        }
                        val chosen = exact ?: avatars.firstOrNull()
                        if (chosen != null) {
                            resolveCandidate(context, chosen.localPath)
                        } else {
                            val target = db.targetDao().getTarget(cleanUser)
                            resolveCandidate(context, target?.localAvatarPath)
                                ?: resolveCandidate(context, target?.avatarUrl)
                        }
                    } else null
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun extractOrGetCachedVideoFrame(context: Context, sourceFile: File): File? {
        val cacheDir = File(context.cacheDir, THUMB_CACHE_DIR).apply { mkdirs() }
        val key = sha256("${sourceFile.absolutePath}:${sourceFile.length()}:${sourceFile.lastModified()}")
        val outThumb = File(cacheDir, "$key.jpg")
        if (outThumb.exists() && outThumb.length() > 100L) {
            return outThumb
        }

        return decodeSemaphore.withPermit {
            if (outThumb.exists() && outThumb.length() > 100L) {
                return@withPermit outThumb
            }
            var tempDecrypted: File? = null
            val retriever = MediaMetadataRetriever()
            try {
                val vault = VaultStorageManager.getInstance(context)
                val readableFile = if (vault.isVaultFile(sourceFile)) {
                    val tmp = File(cacheDir, "tmp_$key.mp4")
                    tempDecrypted = tmp
                    if (!vault.decryptFileToFile(sourceFile, tmp) || !tmp.exists() || tmp.length() == 0L) {
                        return@withPermit null
                    }
                    tmp
                } else {
                    sourceFile
                }

                retriever.setDataSource(readableFile.absolutePath)
                val rawFrame = retriever.getFrameAtTime(200_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.frameAtTime
                    ?: return@withPermit null

                val scaled = scaleBitmapDown(rawFrame, MAX_FRAME_DIM_PX)
                FileOutputStream(outThumb).use { fos ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 82, fos)
                }
                if (scaled !== rawFrame) {
                    scaled.recycle()
                }
                rawFrame.recycle()
                outThumb.takeIf { it.exists() && it.length() > 100L }
            } catch (_: Exception) {
                outThumb.delete()
                null
            } finally {
                try {
                    retriever.release()
                } catch (_: Exception) {
                }
                tempDecrypted?.delete()
            }
        }
    }

    private fun scaleBitmapDown(bitmap: Bitmap, maxDim: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= maxDim && h <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        val targetW = (w * ratio).toInt().coerceAtLeast(1)
        val targetH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    private fun isVideoFile(file: File): Boolean {
        val lower = file.name.lowercase(Locale.ROOT).removeSuffix(".enc")
        val ext = lower.substringAfterLast('.', "")
        return ext in videoExtensions
    }

    private fun isVideoUrl(url: String): Boolean {
        val path = url.substringBefore('?').lowercase(Locale.ROOT)
        val ext = path.substringAfterLast('.', "")
        return ext in videoExtensions
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(String.format(Locale.US, "%02x", b))
        }
        return sb.toString()
    }
}
