package com.instalogger.app.util

import android.content.Context
import com.instalogger.app.data.local.AppDatabase
import com.instalogger.app.data.local.RepostEntity
import com.instalogger.app.data.local.TargetSessionPolicy
import com.instalogger.app.engine.InstagramEngine
import com.instalogger.app.engine.SessionManager
import com.instalogger.app.engine.media.MediaUrlGuard
import com.instalogger.app.settings.AppSettingsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

enum class RepostQuickSource {
    OWN_ARCHIVE,
    CROSS_ARCHIVE,
    REPOST_CACHE,
    ONLINE_ONLY
}

data class RepostQuickBadgeInfo(
    val source: RepostQuickSource,
    val archiveOwnerUsername: String? = null
)

data class RepostCacheStats(
    val usedBytes: Long = 0L,
    val cachedItemCount: Int = 0,
    val maxBytes: Long = 250L * 1024L * 1024L
) {
    val usageFraction: Float
        get() = if (maxBytes > 0L) (usedBytes.toFloat() / maxBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

sealed class RepostMediaResolution {
    data class FromOwnArchive(
        val localFile: File,
        val isVideo: Boolean,
        val thumbFile: File?
    ) : RepostMediaResolution()

    data class FromCrossAccountArchive(
        val ownerUsername: String,
        val localFile: File,
        val isVideo: Boolean,
        val thumbFile: File?
    ) : RepostMediaResolution()

    data class FromRepostCache(
        val localFile: File,
        val isVideo: Boolean,
        val thumbFile: File?
    ) : RepostMediaResolution()

    data class StreamedOnDemand(
        val localFile: File?,
        val remoteUrl: String,
        val isVideo: Boolean,
        val cachedNow: Boolean
    ) : RepostMediaResolution()

    data class UnavailableRemoved(
        val reason: String
    ) : RepostMediaResolution()

    data class Error(
        val message: String
    ) : RepostMediaResolution()
}

class RepostCacheManager(
    private val context: Context,
    private val database: AppDatabase,
    private val vaultStorageManager: VaultStorageManager,
    private val settingsManager: AppSettingsManager,
    private val sessionManager: SessionManager,
    private val instagramEngine: InstagramEngine
) {
    private val appContext = context.applicationContext

    private val downloadClient = com.instalogger.app.engine.network.NetworkTransportFactory.buildOrFallback(
        category = com.instalogger.app.engine.network.TrafficCategory.MEDIA_DOWNLOAD,
        connectTimeoutSeconds = 15,
        readTimeoutSeconds = 35,
        followRedirects = true
    ).build()

    private val backgroundCacheScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO
    )

    private val _cacheStats = MutableStateFlow(
        RepostCacheStats(maxBytes = settingsManager.repostsCacheMaxMb.value * 1024L * 1024L)
    )
    val cacheStats: StateFlow<RepostCacheStats> = _cacheStats.asStateFlow()

    val cacheRootDir: File
        get() = File(vaultStorageManager.vaultRoot, REPOST_CACHE_VAULT_DIR)

    /**
     * Fast, zero-network source classification for Repost grid cards.
     * Checks local Vault posts/media_assets (own & cross-account) and encrypted repost cache.
     */
    suspend fun resolveQuickBadge(repost: RepostEntity): RepostQuickBadgeInfo = withContext(Dispatchers.IO) {
        if (settingsManager.repostsReuseArchives.value) {
            val archivedMatch = findInExistingVaultArchives(repost)
            if (archivedMatch != null) {
                val (owner, _) = archivedMatch
                return@withContext if (owner.equals(repost.targetUsername, ignoreCase = true)) {
                    RepostQuickBadgeInfo(RepostQuickSource.OWN_ARCHIVE, owner)
                } else {
                    RepostQuickBadgeInfo(RepostQuickSource.CROSS_ARCHIVE, owner)
                }
            }
        }

        val cachedFile = resolveValidCacheFile(repost)
        if (cachedFile != null) {
            return@withContext RepostQuickBadgeInfo(RepostQuickSource.REPOST_CACHE)
        }

        // Also check if another target reposted the exact same shortcode and already cached it
        val siblingCached = database.repostDao().findCachedByShortcode(repost.originalShortcode)
        if (siblingCached != null && resolveValidCacheFile(siblingCached) != null) {
            return@withContext RepostQuickBadgeInfo(RepostQuickSource.REPOST_CACHE)
        }

        RepostQuickBadgeInfo(RepostQuickSource.ONLINE_ONLY)
    }

    /**
     * Smart 3-tier tap-to-open resolver:
     *   Tier 1 -> Own or Cross-Account already-archived Vault file (zero download, zero extra disk)
     *   Tier 2 -> Encrypted Repost LRU Cache (instant offline playback)
     *   Tier 3 -> On-demand fetch from Instagram + optional encrypted caching + automatic LRU limit enforcement
     */
    suspend fun openRepost(repost: RepostEntity): RepostMediaResolution = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val repostDao = database.repostDao()

        // TIER 1: Own or Cross-Account Vault Archive Match
        if (settingsManager.repostsReuseArchives.value) {
            val archiveMatch = findInExistingVaultArchives(repost)
            if (archiveMatch != null) {
                val (ownerUsername, pair) = archiveMatch
                val (localFile, isVideo, thumbFile) = pair
                repostDao.touchAccessed(repost.id, now)
                return@withContext if (ownerUsername.equals(repost.targetUsername, ignoreCase = true)) {
                    RepostMediaResolution.FromOwnArchive(localFile, isVideo, thumbFile)
                } else {
                    RepostMediaResolution.FromCrossAccountArchive(ownerUsername, localFile, isVideo, thumbFile)
                }
            }
        }

        // TIER 2: Dedicated Encrypted Repost LRU Cache Match
        val ownCache = resolveValidCacheFile(repost)
        if (ownCache != null) {
            repostDao.touchAccessed(repost.id, now)
            val thumb = repost.cacheThumbPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            return@withContext RepostMediaResolution.FromRepostCache(
                localFile = ownCache,
                isVideo = isVideoFile(ownCache, repost.isVideo),
                thumbFile = thumb
            )
        }

        // Reuse sibling cached repost if another tracked profile reposted the same shortcode
        val siblingCached = repostDao.findCachedByShortcode(repost.originalShortcode)
        val siblingFile = siblingCached?.let { resolveValidCacheFile(it) }
        if (siblingCached != null && siblingFile != null) {
            repostDao.touchAccessed(siblingCached.id, now)
            repostDao.touchAccessed(repost.id, now)
            val thumb = siblingCached.cacheThumbPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            return@withContext RepostMediaResolution.FromRepostCache(
                localFile = siblingFile,
                isVideo = isVideoFile(siblingFile, repost.isVideo),
                thumbFile = thumb
            )
        }

        // TIER 3: On-Demand Fetch (ONLY executed when user taps the repost)
        val cookie = resolveCookieForTarget(repost.targetUsername)
        val details = runCatching {
            instagramEngine.fetchPostMediaDetails(
                shortcode = repost.originalShortcode,
                cookieString = cookie,
                fallbackDisplayUrl = repost.thumbnailUrl,
                fallbackVideoUrl = repost.videoUrl,
                isVideoHint = repost.isVideo
            )
        }.getOrNull()

        val firstSlide = details?.slides?.firstOrNull()
        val resolvedVideoUrl = firstSlide?.videoUrl?.takeIf { it.isNotBlank() }
            ?: repost.videoUrl?.takeIf { it.isNotBlank() }
        val resolvedImageUrl = firstSlide?.displayUrl?.takeIf { it.isNotBlank() }
            ?: details?.metadata?.displayUrl?.takeIf { it.isNotBlank() }
            ?: repost.thumbnailUrl.takeIf { it.isNotBlank() }

        val isVideo = !resolvedVideoUrl.isNullOrBlank() ||
            firstSlide?.mediaType.equals("video", ignoreCase = true) ||
            repost.isVideo
        val mediaUrl = if (isVideo && !resolvedVideoUrl.isNullOrBlank()) resolvedVideoUrl else resolvedImageUrl

        if (mediaUrl.isNullOrBlank()) {
            return@withContext if (repost.isVanished) {
                RepostMediaResolution.UnavailableRemoved("Removed before opened")
            } else {
                RepostMediaResolution.Error("Media URL unavailable")
            }
        }

        // Update caption, likeCount, commentCount & author metadata if freshly hydrated
        val meta = details?.metadata
        if (meta != null) {
            repostDao.updateEngagementMetadata(
                id = repost.id,
                likeCount = maxOf(repost.likeCount, meta.likeCount ?: 0),
                commentCount = maxOf(repost.commentCount, meta.commentCount ?: 0),
                caption = meta.caption?.takeIf { it.isNotBlank() },
                authorUsername = repost.originalAuthorUsername,
                videoUrl = resolvedVideoUrl
            )
        } else if (!resolvedVideoUrl.isNullOrBlank() && repost.videoUrl.isNullOrBlank()) {
            repostDao.upsertRepost(repost.copy(videoUrl = resolvedVideoUrl))
        }

        // If caching on open is disabled, stream directly without writing to disk
        if (!settingsManager.repostsCacheOnOpen.value) {
            repostDao.touchAccessed(repost.id, now)
            return@withContext RepostMediaResolution.StreamedOnDemand(
                localFile = null,
                remoteUrl = mediaUrl,
                isVideo = isVideo,
                cachedNow = false
            )
        }

        // For videos, return stream URL immediately for progressive playback while caching concurrently in background
        if (isVideo) {
            repostDao.touchAccessed(repost.id, now)
            backgroundCacheScope.launch {
                runCatching {
                    val cachedEncrypted = downloadAndEncryptToRepostCache(
                        repost = repost,
                        mediaUrl = mediaUrl,
                        thumbUrl = resolvedImageUrl,
                        isVideo = true,
                        cookie = cookie
                    )
                    if (cachedEncrypted != null) {
                        val (encFile, encThumb) = cachedEncrypted
                        val totalSize = encFile.length() + (encThumb?.length() ?: 0L)
                        val cachedTime = System.currentTimeMillis()
                        repostDao.updateCacheInfo(
                            id = repost.id,
                            localPath = encFile.absolutePath,
                            thumbPath = encThumb?.absolutePath,
                            sizeBytes = totalSize,
                            cachedAt = cachedTime,
                            accessedAt = cachedTime
                        )
                        enforceLimits()
                    }
                }
            }
            return@withContext RepostMediaResolution.StreamedOnDemand(
                localFile = null,
                remoteUrl = mediaUrl,
                isVideo = true,
                cachedNow = false
            )
        }

        // Download to temp file, encrypt into vault/_repost_cache/, update DB, and enforce LRU limits
        val cachedEncrypted = downloadAndEncryptToRepostCache(
            repost = repost,
            mediaUrl = mediaUrl,
            thumbUrl = resolvedImageUrl,
            isVideo = false,
            cookie = cookie
        )

        if (cachedEncrypted != null) {
            val (encFile, encThumb) = cachedEncrypted
            val totalSize = encFile.length() + (encThumb?.length() ?: 0L)
            repostDao.updateCacheInfo(
                id = repost.id,
                localPath = encFile.absolutePath,
                thumbPath = encThumb?.absolutePath,
                sizeBytes = totalSize,
                cachedAt = now,
                accessedAt = now
            )
            enforceLimits()
            return@withContext RepostMediaResolution.StreamedOnDemand(
                localFile = encFile,
                remoteUrl = mediaUrl,
                isVideo = isVideoFile(encFile, isVideo),
                cachedNow = true
            )
        }

        // If download failed for a vanished repost, show graceful removed state
        if (repost.isVanished) {
            return@withContext RepostMediaResolution.UnavailableRemoved("Removed before opened")
        }

        // Fallback to direct streaming URL if encryption/cache write failed
        RepostMediaResolution.StreamedOnDemand(
            localFile = null,
            remoteUrl = mediaUrl,
            isVideo = isVideo,
            cachedNow = false
        )
    }

    /**
     * Populates likeCount, commentCount, and caption for a repost when missing (e.g. opened from
     * Tier 1/2 cache or notification shortcut). Checks local PostEntity first (zero network),
     * then falls back to lightweight Instagram metadata fetch.
     */
    suspend fun hydrateRepostEngagement(repost: RepostEntity) = withContext(Dispatchers.IO) {
        val repostDao = database.repostDao()
        val localPost = database.postDao().getPostById(repost.originalShortcode)
        if (localPost != null && (localPost.likeCount > 0 || localPost.commentCount > 0 || !localPost.caption.isNullOrBlank())) {
            repostDao.updateEngagementMetadata(
                id = repost.id,
                likeCount = maxOf(repost.likeCount, localPost.likeCount),
                commentCount = maxOf(repost.commentCount, localPost.commentCount),
                caption = localPost.caption?.takeIf { it.isNotBlank() } ?: repost.caption,
                authorUsername = repost.originalAuthorUsername.ifBlank { localPost.username },
                videoUrl = repost.videoUrl
            )
            if (localPost.likeCount > 0 || localPost.commentCount > 0) return@withContext
        }

        if (repost.likeCount > 0 && repost.commentCount > 0) return@withContext

        val cookie = resolveCookieForTarget(repost.targetUsername)
        val details = runCatching {
            instagramEngine.fetchPostMediaDetails(
                shortcode = repost.originalShortcode,
                cookieString = cookie,
                fallbackDisplayUrl = repost.thumbnailUrl,
                fallbackVideoUrl = repost.videoUrl,
                isVideoHint = repost.isVideo
            )
        }.getOrNull() ?: return@withContext

        val meta = details.metadata
        val resolvedVideo = details.slides.firstOrNull()?.videoUrl?.takeIf { it.isNotBlank() } ?: repost.videoUrl
        if (meta != null) {
            repostDao.updateEngagementMetadata(
                id = repost.id,
                likeCount = maxOf(repost.likeCount, meta.likeCount ?: 0),
                commentCount = maxOf(repost.commentCount, meta.commentCount ?: 0),
                caption = meta.caption?.takeIf { it.isNotBlank() } ?: repost.caption,
                authorUsername = repost.originalAuthorUsername,
                videoUrl = resolvedVideo
            )
        }
    }

    suspend fun refreshStats(): RepostCacheStats = withContext(Dispatchers.IO) {
        val maxBytes = settingsManager.repostsCacheMaxMb.value.coerceIn(50, 2048) * 1024L * 1024L
        val diskBytes = StorageCacheManager.calculateDirSize(cacheRootDir)
        val dbCount = runCatching { database.repostDao().getTotalCachedCount() }.getOrDefault(0)
        val stats = RepostCacheStats(
            usedBytes = diskBytes,
            cachedItemCount = dbCount,
            maxBytes = maxBytes
        )
        _cacheStats.value = stats
        stats
    }

    /**
     * Enforces both retention age (days) and maximum MB limit via LRU eviction.
     * ONLY touches files inside vault/_repost_cache/ — never touches permanent post archives.
     */
    suspend fun enforceLimits(): RepostCacheStats = withContext(Dispatchers.IO) {
        val maxBytes = settingsManager.repostsCacheMaxMb.value.coerceIn(50, 2048) * 1024L * 1024L
        val retentionDays = settingsManager.repostsCacheRetentionDays.value.coerceIn(1, 365)
        val cutoffMs = System.currentTimeMillis() - (retentionDays * 24L * 60L * 60L * 1000L)

        val repostDao = database.repostDao()
        val cachedItems = repostDao.getCachedRepostsOldestFirst()

        // 1. Prune entries whose files disappeared or exceeded retention age
        val remaining = mutableListOf<RepostEntity>()
        var runningTotal = 0L

        for (item in cachedItems) {
            val file = item.cacheLocalPath?.let { File(it) }
            val exists = file != null && file.exists() && file.length() > 0L
            val lastUsed = item.lastAccessedAt ?: item.cachedAt ?: item.firstSeenAt

            if (!exists || lastUsed < cutoffMs) {
                deleteCacheFilesForItem(item)
                repostDao.clearCacheFieldsForItem(item.id)
            } else {
                val realSize = file!!.length() +
                    (item.cacheThumbPath?.let { File(it) }?.takeIf { it.exists() }?.length() ?: 0L)
                remaining.add(item.copy(cacheSizeBytes = realSize))
                runningTotal += realSize
            }
        }

        // 2. LRU eviction if over MB budget (oldest accessed first)
        var idx = 0
        while (runningTotal > maxBytes && idx < remaining.size) {
            val victim = remaining[idx++]
            deleteCacheFilesForItem(victim)
            repostDao.clearCacheFieldsForItem(victim.id)
            runningTotal = (runningTotal - victim.cacheSizeBytes).coerceAtLeast(0L)
        }

        refreshStats()
    }

    /**
     * 1-tap clear: removes ONLY cached repost media files under vault/_repost_cache/.
     * Preserves all repost metadata rows and NEVER touches permanent post/story/avatar archives.
     */
    suspend fun clearAllRepostCache(): Pair<Long, RepostCacheStats> = withContext(Dispatchers.IO) {
        val beforeBytes = StorageCacheManager.calculateDirSize(cacheRootDir)
        StorageCacheManager.deleteDirectoryContents(cacheRootDir, preserveNoMedia = true)
        database.repostDao().clearAllCacheFields()
        val afterStats = refreshStats()
        val freed = (beforeBytes - afterStats.usedBytes).coerceAtLeast(0L)
        AppLogger.i("RepostCache", "Cleared repost cache (${StorageCacheManager.formatBytes(freed)} freed)")
        Pair(freed, afterStats)
    }

    private suspend fun findInExistingVaultArchives(
        repost: RepostEntity
    ): Pair<String, Triple<File, Boolean, File?>>? {
        val postDao = database.postDao()
        val mediaAssetDao = database.mediaAssetDao()

        val candidateIds = buildList {
            if (repost.originalShortcode.isNotBlank()) add(repost.originalShortcode)
            if (!repost.originalMediaId.isNullOrBlank() && repost.originalMediaId != repost.originalShortcode) {
                add(repost.originalMediaId)
            }
        }

        for (cid in candidateIds) {
            val post = postDao.getPostById(cid)
            if (post != null) {
                // Check post's direct localPath first
                val directFile = post.localPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                val thumbFile = post.localThumbPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                if (directFile != null) {
                    val isVid = isVideoFile(directFile, post.isVideo || repost.isVideo)
                    return post.username to Triple(directFile, isVid, thumbFile)
                }

                // Check multi-slide media_assets table for this post
                val assets = mediaAssetDao.getAssetsForPost(post.id)
                val firstAsset = assets.firstOrNull { !it.localVaultPath.isNullOrBlank() }
                val assetFile = firstAsset?.localVaultPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                if (firstAsset != null && assetFile != null) {
                    val assetThumb = firstAsset.thumbVaultPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                    val isVid = isVideoFile(assetFile, firstAsset.mediaType.equals("video", ignoreCase = true))
                    return firstAsset.username to Triple(assetFile, isVid, assetThumb ?: thumbFile)
                }
            } else {
                // Even if posts row isn't matched by ID, check media_assets directly
                val assets = mediaAssetDao.getAssetsForPost(cid)
                val firstAsset = assets.firstOrNull { !it.localVaultPath.isNullOrBlank() }
                val assetFile = firstAsset?.localVaultPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                if (firstAsset != null && assetFile != null) {
                    val assetThumb = firstAsset.thumbVaultPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                    val isVid = isVideoFile(assetFile, firstAsset.mediaType.equals("video", ignoreCase = true))
                    return firstAsset.username to Triple(assetFile, isVid, assetThumb)
                }
            }
        }

        return null
    }

    private fun resolveValidCacheFile(repost: RepostEntity): File? {
        val path = repost.cacheLocalPath?.takeIf { it.isNotBlank() } ?: return null
        val f = File(path)
        return if (f.exists() && f.length() > 0L) f else null
    }

    private fun deleteCacheFilesForItem(item: RepostEntity) {
        runCatching {
            item.cacheLocalPath?.takeIf { it.isNotBlank() }?.let { File(it).delete() }
            item.cacheThumbPath?.takeIf { it.isNotBlank() }?.let { File(it).delete() }
        }
    }

    private fun downloadAndEncryptToRepostCache(
        repost: RepostEntity,
        mediaUrl: String,
        thumbUrl: String?,
        isVideo: Boolean,
        cookie: String?
    ): Pair<File, File?>? {
        val tempDir = File(appContext.cacheDir, "repost_dl_tmp").apply { mkdirs() }
        val ext = if (isVideo) "mp4" else "jpg"
        val safeCode = repost.originalShortcode.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val tempMedia = File(tempDir, "rc_${safeCode}_${System.nanoTime()}.$ext")
        var tempThumb: File? = null

        return try {
            val ok = downloadUrlToFile(mediaUrl, tempMedia, cookie)
            if (!ok || !tempMedia.exists() || tempMedia.length() < 512L) {
                tempMedia.delete()
                return null
            }

            val encMedia = vaultStorageManager.saveEncryptedFile(
                targetUsername = REPOST_CACHE_VAULT_DIR,
                category = "media",
                filename = "${safeCode}.$ext",
                sourceFile = tempMedia
            )

            var encThumb: File? = null
            if (isVideo && !thumbUrl.isNullOrBlank() && thumbUrl != mediaUrl) {
                tempThumb = File(tempDir, "rc_${safeCode}_thumb_${System.nanoTime()}.jpg")
                if (downloadUrlToFile(thumbUrl, tempThumb, cookie) && tempThumb.length() > 256L) {
                    encThumb = vaultStorageManager.saveEncryptedFile(
                        targetUsername = REPOST_CACHE_VAULT_DIR,
                        category = "thumbs",
                        filename = "${safeCode}_thumb.jpg",
                        sourceFile = tempThumb
                    )
                }
            }

            Pair(encMedia, encThumb)
        } catch (e: Exception) {
            AppLogger.w("RepostCache", "Failed caching repost ${repost.originalShortcode}: ${e.message}")
            null
        } finally {
            runCatching { tempMedia.delete() }
            runCatching { tempThumb?.delete() }
        }
    }

    private suspend fun resolveCookieForTarget(targetUsername: String): String {
        val target = runCatching { database.targetDao().getTarget(targetUsername) }.getOrNull()
        val policy = TargetSessionPolicy.fromKey(target?.sessionPolicy)
        return if (policy == TargetSessionPolicy.NO_SESSION) "" else sessionManager.getCookieString()
    }

    private fun downloadUrlToFile(url: String, destFile: File, cookie: String?): Boolean {
        return try {
            val extraHost = instagramEngine.getExtraAllowedMediaHost()
            if (!MediaUrlGuard.isAllowedMediaUrl(url, extraAllowedHost = extraHost)) {
                return false
            }
            val parsedHost = runCatching { java.net.URI(url.trim()).host?.lowercase() }.getOrNull().orEmpty()
            val isInstagramHost = parsedHost == "instagram.com" || parsedHost.endsWith(".instagram.com")

            val reqBuilder = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                )
                .header("Referer", "https://www.instagram.com/")
            if (!cookie.isNullOrBlank() && isInstagramHost) {
                reqBuilder.header("Cookie", cookie)
            }

            downloadClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val ct = resp.header("Content-Type").orEmpty().lowercase()
                if (ct.contains("text/html") || ct.contains("application/json")) return false
                val body = resp.body ?: return false
                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                        }
                        output.flush()
                    }
                }
                destFile.exists() && destFile.length() > 0L
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun isVideoFile(file: File, fallbackHint: Boolean): Boolean {
        val lower = file.name.removeSuffix(".enc").lowercase()
        return when {
            lower.endsWith(".mp4") || lower.endsWith(".m4v") || lower.endsWith(".webm") || lower.endsWith(".mkv") -> true
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp") -> false
            else -> fallbackHint
        }
    }

    companion object {
        const val REPOST_CACHE_VAULT_DIR = "_repost_cache"
    }
}
