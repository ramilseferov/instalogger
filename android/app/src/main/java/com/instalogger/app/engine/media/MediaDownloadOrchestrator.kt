package com.instalogger.app.engine.media

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.instalogger.app.data.local.AppDatabase
import com.instalogger.app.data.local.HighlightMediaEntity
import com.instalogger.app.data.local.MediaAssetEntity
import com.instalogger.app.data.local.PostEntity
import com.instalogger.app.engine.InstagramEngine
import com.instalogger.app.engine.SessionManager
import com.instalogger.app.settings.AppSettingsManager
import com.instalogger.app.util.AppLogger
import com.instalogger.app.util.VaultStorageManager
import com.instalogger.app.util.cleanDisplayText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class MediaDownloadOrchestrator(
    context: Context,
    private val database: AppDatabase,
    private val sessionManager: SessionManager,
    private val settingsManager: AppSettingsManager,
    private val vaultStorageManager: VaultStorageManager,
    val ytDlpProvider: YtDlpEmbeddedProvider,
    val nativeGraphProvider: NativeGraphProvider,
    val daemonBridgeProvider: DaemonBridgeProvider,
    val healthTracker: ProviderHealthTracker,
    private val instagramEngine: InstagramEngine? = null
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeSlotLock = Any()
    private val activeSlotCount = AtomicInteger(0)

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeProcessIds = ConcurrentHashMap<String, String>()
    private val activeProviderMap = ConcurrentHashMap<String, InstagramMediaProvider>()
    private val pausedPostIds = ConcurrentHashMap.newKeySet<String>()
    private val userCancelledPostIds = ConcurrentHashMap.newKeySet<String>()
    private val generationCounter = AtomicLong(0L)
    private val jobGenerations = ConcurrentHashMap<String, Long>()
    private val itemSpecs = ConcurrentHashMap<String, Pair<PostEntity, List<CarouselSlideHint>>>()
    private val highlightSpecs = ConcurrentHashMap<String, Pair<HighlightMediaEntity, String?>>()
    private val queueMap = ConcurrentHashMap<String, DownloadQueueItem>()

    private val _downloadStates = MutableStateFlow<Map<String, PostDownloadState>>(emptyMap())
    val downloadStates: StateFlow<Map<String, PostDownloadState>> = _downloadStates.asStateFlow()

    private val _queueItems = MutableStateFlow<List<DownloadQueueItem>>(emptyList())
    val queueItems: StateFlow<List<DownloadQueueItem>> = _queueItems.asStateFlow()

    private val _isQueuePaused = MutableStateFlow(false)
    val isQueuePaused: StateFlow<Boolean> = _isQueuePaused.asStateFlow()

    private val _isAutoEnqueueSuppressed = MutableStateFlow(false)
    val isAutoEnqueueSuppressed: StateFlow<Boolean> = _isAutoEnqueueSuppressed.asStateFlow()

    private val _totalSpeedBytesPerSec = MutableStateFlow(0L)
    val totalSpeedBytesPerSec: StateFlow<Long> = _totalSpeedBytesPerSec.asStateFlow()

    private val _activeDownloadCount = MutableStateFlow(0)
    val activeDownloadCount: StateFlow<Int> = _activeDownloadCount.asStateFlow()

    private val _queuedDownloadCount = MutableStateFlow(0)
    val queuedDownloadCount: StateFlow<Int> = _queuedDownloadCount.asStateFlow()

    /**
     * Real-time callback fired when an archived item transitions stage (downloading, archived, failed)
     * so adaptive notifications and Room DB rows update immediately in-place.
     */
    var onArchiveStageChanged: ((
        refId: String,
        username: String,
        kind: String,
        stage: String,
        localThumbPath: String?,
        progressPct: Int?
    ) -> Unit)? = null

    init {
        scope.launch {
            restorePersistedPausedPosts()
        }
    }

    private suspend fun restorePersistedPausedPosts() {
        try {
            val pausedPosts = database.postDao().getPausedPosts()
            val pausedMedia = database.highlightDao().getPausedHighlightMedia()
            if (pausedPosts.isEmpty() && pausedMedia.isEmpty()) return
            val now = System.currentTimeMillis()
            for (post in pausedPosts) {
                val fileOk = !post.localPath.isNullOrBlank() &&
                    File(post.localPath).exists() &&
                    File(post.localPath).length() > 0L
                if (fileOk) continue
                pausedPostIds.add(post.id)
                itemSpecs[post.id] = post to emptyList()
                queueMap[post.id] = DownloadQueueItem(
                    postId = post.id,
                    username = post.username,
                    mediaType = post.mediaType.ifBlank { if (post.isVideo) "video" else "image" },
                    thumbnailUrl = post.localThumbPath?.takeIf { File(it).exists() } ?: post.displayUrl,
                    slideCount = post.slideCount.coerceAtLeast(1),
                    state = PostDownloadState.Paused,
                    enqueuedAt = now,
                    updatedAt = now,
                    contentCategory = "post"
                )
                _downloadStates.value = _downloadStates.value + (post.id to PostDownloadState.Paused)
            }
            for (hlItem in pausedMedia) {
                val fileOk = !hlItem.localPath.startsWith("http") &&
                    File(hlItem.localPath).exists() &&
                    File(hlItem.localPath).length() > 0L
                if (fileOk) continue
                val category = if (hlItem.highlightId.startsWith("active_story:")) "story" else "highlight"
                val hlTitle = if (category == "highlight") {
                    database.highlightDao().getHighlightById(hlItem.highlightId)?.title
                } else null
                pausedPostIds.add(hlItem.id)
                highlightSpecs[hlItem.id] = hlItem to hlTitle
                queueMap[hlItem.id] = DownloadQueueItem(
                    postId = hlItem.id,
                    username = hlItem.username,
                    mediaType = hlItem.mediaType.ifBlank { "image" },
                    thumbnailUrl = hlItem.mediaUrl,
                    slideCount = 1,
                    state = PostDownloadState.Paused,
                    enqueuedAt = now,
                    updatedAt = now,
                    contentCategory = category,
                    displayTitle = hlTitle
                )
                _downloadStates.value = _downloadStates.value + (hlItem.id to PostDownloadState.Paused)
            }
            publishQueueSnapshot()
            AppLogger.i(TAG, "Restored ${pausedPostIds.size} manually paused downloads from DB")
        } catch (e: Exception) {
            AppLogger.w(TAG, "Failed to restore paused downloads: ${e.message}")
        }
    }

    fun isAutoQueueSuppressed(): Boolean = _isAutoEnqueueSuppressed.value || _isQueuePaused.value

    private fun isCurrentGeneration(postId: String, expectedGen: Long): Boolean {
        return jobGenerations[postId] == expectedGen
    }

    private fun bumpGeneration(postId: String): Long {
        val next = generationCounter.incrementAndGet()
        jobGenerations[postId] = next
        return next
    }

    private suspend fun <T> withDynamicSlot(
        postId: String,
        expectedGen: Long,
        userInitiated: Boolean,
        block: suspend () -> T
    ): T {
        while (true) {
            if (!isCurrentGeneration(postId, expectedGen) || userCancelledPostIds.contains(postId)) {
                throw CancellationException("Download superseded or cancelled")
            }
            if (pausedPostIds.contains(postId) || (!userInitiated && _isQueuePaused.value)) {
                throw PausedSignalException()
            }
            val maxWorkers = settingsManager.archiverSpeedPreset.value.downloadWorkers.coerceIn(1, 12)
            var acquired = false
            synchronized(activeSlotLock) {
                if (activeSlotCount.get() < maxWorkers) {
                    activeSlotCount.incrementAndGet()
                    acquired = true
                }
            }
            if (acquired) {
                _activeDownloadCount.value = activeSlotCount.get()
                try {
                    return block()
                } finally {
                    val left = activeSlotCount.decrementAndGet().coerceAtLeast(0)
                    _activeDownloadCount.value = left
                }
            }
            delay(120L)
        }
    }

    private class PausedSignalException : CancellationException("Download paused by user")

    // Resumes any unarchived/pending/failed active posts in Room DB for a given user.
    // When userInitiated = true, overrides auto-queue suppression, wifi/video skips, and paused/cancelled states
    // so every remaining unarchived post immediately enters the visible Downloads queue.
    suspend fun enqueuePendingForUser(username: String, userInitiated: Boolean = false): Int {
        if (!userInitiated && isAutoQueueSuppressed()) return 0
        val cleanUser = username.trim().trimStart('@').lowercase()
        val posts = database.postDao().getPostsListForUser(cleanUser)
        val missing = posts.filter { post ->
            if (post.isVanished) return@filter false
            if (!userInitiated) {
                if (userCancelledPostIds.contains(post.id) || pausedPostIds.contains(post.id)) return@filter false
                if (post.downloadStatus == "cancelled" || post.downloadStatus == "paused") return@filter false
            }
            val fileOk = !post.localPath.isNullOrBlank() &&
                File(post.localPath).exists() &&
                File(post.localPath).length() > 0L
            !fileOk || post.downloadStatus != "complete"
        }
        if (missing.isEmpty()) return 0
        if (userInitiated) {
            for (post in missing) {
                enqueuePost(
                    post = post,
                    slideHints = emptyList(),
                    userInitiated = true,
                    forceRedownload = false
                )
            }
        } else {
            enqueueBatch(cleanUser, missing.map { it to emptyList() })
        }
        return missing.size
    }

    /**
     * Resumes any unarchived/pending/failed active story or highlight media rows in Room DB
     * for [username] whose encrypted Vault file is missing or incomplete.
     */
    suspend fun enqueuePendingHighlightsForUser(username: String, userInitiated: Boolean = false): Int {
        if (!userInitiated && isAutoQueueSuppressed()) {
            AppLogger.d(TAG, "enqueuePendingHighlightsForUser(@$username) skipped: auto-queue suppressed (paused=${_isQueuePaused.value})")
            return 0
        }
        val cleanUser = username.trim().trimStart('@').lowercase()
        val highlights = database.highlightDao().getHighlightsListForUser(cleanUser)
        val titleById = highlights.associate { it.id to it.title }
        val allMedia = database.highlightDao().getAllHighlightMediaListForUser(cleanUser) +
            database.highlightDao().getArchivedStoriesListForUser(cleanUser)
        val missing = allMedia.filter { item ->
            if (item.isVanished) return@filter false
            if (!userInitiated) {
                if (userCancelledPostIds.contains(item.id) || pausedPostIds.contains(item.id)) return@filter false
                if (item.downloadStatus == "paused" || item.downloadStatus == "cancelled") return@filter false
            }
            val fileOk = !item.localPath.startsWith("http") &&
                File(item.localPath).exists() &&
                File(item.localPath).length() > 0L
            !fileOk || item.downloadStatus != "complete"
        }
        if (missing.isEmpty()) return 0
        var totalQueued = 0
        missing.groupBy { it.highlightId }.forEach { (hlId, items) ->
            val title = if (hlId.startsWith("active_story:")) null else titleById[hlId]
            totalQueued += enqueueHighlightMediaBatch(
                items = items,
                highlightTitle = title,
                userInitiated = userInitiated
            )
        }
        AppLogger.i(TAG, "enqueuePendingHighlightsForUser(@$cleanUser): missing=${missing.size}, queued=$totalQueued (userInitiated=$userInitiated)")
        return totalQueued
    }

    private fun resolveExtraGatewayHost(): String? {
        return runCatching {
            val baseUrl = (appContext as? com.instalogger.app.InstaLoggerApp)
                ?.relayGatewayManager?.state?.value?.baseUrl ?: return@runCatching null
            java.net.URI(baseUrl).host
        }.getOrNull()
    }

    fun getPostState(postId: String): PostDownloadState {
        return _downloadStates.value[postId] ?: PostDownloadState.Idle
    }

    fun enqueueBatch(
        username: String,
        items: List<Pair<PostEntity, List<CarouselSlideHint>>>
    ) {
        if (isAutoQueueSuppressed()) return
        val autoDownloadVideos = settingsManager.ytDlpAutoDownloadVideos.value
        val wifiOnly = settingsManager.ytDlpWifiOnly.value
        val onWifi = isOnUnmeteredWifi()

        for ((post, slideHints) in items) {
            if (isAutoQueueSuppressed()) break
            if (post.isVanished) continue
            if (userCancelledPostIds.contains(post.id) || pausedPostIds.contains(post.id)) continue
            if (post.downloadStatus == "cancelled" || post.downloadStatus == "paused") continue

            val alreadyComplete = post.downloadStatus == "complete" &&
                !post.localPath.isNullOrBlank() &&
                File(post.localPath).exists() &&
                File(post.localPath).length() > 0L

            if (alreadyComplete) continue

            if (post.isVideo) {
                if (!autoDownloadVideos) continue
                if (wifiOnly && !onWifi) continue
            }

            enqueuePost(
                post = post,
                slideHints = slideHints,
                userInitiated = false,
                forceRedownload = false
            )
        }
    }

    // Enqueues a single post for download/redownload with generation-guarded state transitions.
    fun enqueuePost(
        post: PostEntity,
        slideHints: List<CarouselSlideHint> = emptyList(),
        userInitiated: Boolean = true,
        forceRedownload: Boolean = false
    ) {
        val postId = post.id

        if (!userInitiated) {
            if (_isAutoEnqueueSuppressed.value || userCancelledPostIds.contains(postId)) {
                return
            }
            if (_isQueuePaused.value || pausedPostIds.contains(postId)) {
                return
            }
            if (post.downloadStatus == "paused" || post.downloadStatus == "cancelled") {
                return
            }
            if (activeJobs[postId]?.isActive == true && !forceRedownload) {
                return
            }
        } else {
            // Explicit user action clears pause/cancel ONLY for this specific post
            // (never silently resumes other manually paused posts!).
            userCancelledPostIds.remove(postId)
            pausedPostIds.remove(postId)
            scope.launch {
                try {
                    database.postDao().updateDownloadStatusIfIncomplete(postId, "pending")
                } catch (_: Exception) {}
            }
        }

        if (activeJobs[postId]?.isActive == true) {
            if (!forceRedownload) return
            cancelActiveProcessOnly(postId)
        }

        itemSpecs[postId] = post to slideHints
        val existingItem = queueMap[postId]
        val now = System.currentTimeMillis()
        val myGen = bumpGeneration(postId)

        queueMap[postId] = DownloadQueueItem(
            postId = postId,
            username = post.username,
            mediaType = post.mediaType.ifBlank { if (post.isVideo) "video" else "image" },
            thumbnailUrl = post.localThumbPath?.takeIf { File(it).exists() } ?: post.displayUrl,
            slideCount = post.slideCount.coerceAtLeast(1),
            state = PostDownloadState.Queued,
            providerName = existingItem?.providerName,
            enqueuedAt = existingItem?.enqueuedAt ?: now,
            updatedAt = now
        )

        updateState(postId, PostDownloadState.Queued, expectedGen = myGen)
        _queuedDownloadCount.value = activeJobs.size + 1

        val job = scope.launch {
            val processId = "dl_${postId}_${UUID.randomUUID().toString().take(8)}"
            activeProcessIds[postId] = processId
            val stagingDir = File(appContext.cacheDir, "ytdlp_staging/$processId")

            try {
                withDynamicSlot(postId, myGen, userInitiated) {
                    executeJob(
                        post = post,
                        slideHints = slideHints,
                        processId = processId,
                        stagingDir = stagingDir,
                        userInitiated = userInitiated,
                        expectedGen = myGen
                    )
                }
            } catch (_: PausedSignalException) {
                updateState(postId, PostDownloadState.Paused, expectedGen = myGen)
            } catch (_: CancellationException) {
                if (pausedPostIds.contains(postId) || (!userInitiated && _isQueuePaused.value)) {
                    updateState(postId, PostDownloadState.Paused, expectedGen = myGen)
                } else {
                    updateState(postId, PostDownloadState.Cancelled, expectedGen = myGen)
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                if (!isCurrentGeneration(postId, myGen)) {
                    // Superseded by pause/cancel/retry — ignore stale error
                } else if (pausedPostIds.contains(postId) || _isQueuePaused.value) {
                    updateState(postId, PostDownloadState.Paused, expectedGen = myGen)
                } else {
                    val safeMsg = LogSanitizer.redact(e.message ?: e::class.java.simpleName)
                    AppLogger.e(TAG, "Orchestrator error for $postId: $safeMsg")
                    updateState(postId, PostDownloadState.Failed(safeMsg), expectedGen = myGen)
                }
            } finally {
                if (activeProcessIds[postId] == processId) {
                    activeProviderMap.remove(postId)
                    activeProcessIds.remove(postId)
                }
                activeJobs.remove(postId, coroutineContext[Job])
                _queuedDownloadCount.value = activeJobs.size
                try {
                    stagingDir.deleteRecursively()
                } catch (_: Exception) {
                }
            }
        }

        activeJobs[postId] = job
        _queuedDownloadCount.value = activeJobs.size
    }

    /**
     * Enqueues a Story or Highlight media item into the unified Download Queue with live byte
     * progress, Vault encryption, and strict manual pause persistence.
     */
    fun enqueueHighlightMedia(
        item: HighlightMediaEntity,
        highlightTitle: String? = null,
        userInitiated: Boolean = true,
        forceRedownload: Boolean = false
    ) {
        val itemId = item.id
        val isStory = item.highlightId.startsWith("active_story:")
        val category = if (isStory) "story" else "highlight"

        if (!userInitiated) {
            if (_isAutoEnqueueSuppressed.value || userCancelledPostIds.contains(itemId)) return
            if (_isQueuePaused.value || pausedPostIds.contains(itemId)) return
            if (item.downloadStatus == "paused" || item.downloadStatus == "cancelled") return
            if (activeJobs[itemId]?.isActive == true && !forceRedownload) return
        } else {
            userCancelledPostIds.remove(itemId)
            pausedPostIds.remove(itemId)
            scope.launch {
                try {
                    database.highlightDao().updateDownloadStatusIfIncomplete(itemId, "pending")
                } catch (_: Exception) {}
            }
        }

        val alreadyArchived = !forceRedownload &&
            !item.localPath.startsWith("http") &&
            File(item.localPath).exists() &&
            File(item.localPath).length() > 0L
        if (alreadyArchived) return

        val extraHost = resolveExtraGatewayHost()
        if (!MediaUrlGuard.isAllowedMediaUrl(item.mediaUrl, extraAllowedHost = extraHost)) {
            val host = runCatching { java.net.URI(item.mediaUrl).host }.getOrNull() ?: "invalid"
            AppLogger.w(TAG, "Highlight/Story media REJECTED by MediaUrlGuard ($category, @${item.username}, id=$itemId, host=$host)")
            return
        }

        if (activeJobs[itemId]?.isActive == true) {
            if (!forceRedownload) return
            cancelActiveProcessOnly(itemId)
        }

        highlightSpecs[itemId] = item to highlightTitle
        val existingQueueItem = queueMap[itemId]
        val now = System.currentTimeMillis()
        val myGen = bumpGeneration(itemId)

        queueMap[itemId] = DownloadQueueItem(
            postId = itemId,
            username = item.username,
            mediaType = item.mediaType.ifBlank { "image" },
            thumbnailUrl = item.localPath.takeIf { !it.startsWith("http") && File(it).exists() } ?: item.mediaUrl,
            slideCount = 1,
            state = PostDownloadState.Queued,
            providerName = if (isStory) "StoryVault" else "HighlightVault",
            enqueuedAt = existingQueueItem?.enqueuedAt ?: now,
            updatedAt = now,
            contentCategory = category,
            displayTitle = highlightTitle
        )
        updateState(itemId, PostDownloadState.Queued, expectedGen = myGen)
        _queuedDownloadCount.value = activeJobs.size + 1

        val job = scope.launch {
            val cleanUser = item.username.trim().trimStart('@').lowercase()
            val ext = if (item.mediaType == "video") "mp4" else "jpg"
            val tempMedia = File(appContext.cacheDir, "hlq_${itemId}_${System.currentTimeMillis()}.$ext")
            try {
                withDynamicSlot(itemId, myGen, userInitiated) {
                    if (!isCurrentGeneration(itemId, myGen) || userCancelledPostIds.contains(itemId)) return@withDynamicSlot
                    if (pausedPostIds.contains(itemId) || (!userInitiated && _isQueuePaused.value)) {
                        updateState(itemId, PostDownloadState.Paused, expectedGen = myGen)
                        return@withDynamicSlot
                    }
                    val engine = instagramEngine ?: throw IllegalStateException("Media engine unavailable")
                    updateState(itemId, PostDownloadState.Extracting, expectedGen = myGen)

                    var downloadedBytes = 0L
                    for (attempt in 1..2) {
                        try {
                            downloadedBytes = engine.downloadMedia(
                                url = item.mediaUrl,
                                destFile = tempMedia,
                                isCancelled = {
                                    !isCurrentGeneration(itemId, myGen) ||
                                        pausedPostIds.contains(itemId) ||
                                        userCancelledPostIds.contains(itemId) ||
                                        (!userInitiated && _isQueuePaused.value)
                                },
                                onByteProgress = { dlBytes, totalBytes, speed, eta ->
                                    if (isCurrentGeneration(itemId, myGen) &&
                                        !pausedPostIds.contains(itemId) &&
                                        !userCancelledPostIds.contains(itemId)
                                    ) {
                                        val pct = if (totalBytes > 0L) {
                                            ((dlBytes.toDouble() / totalBytes.toDouble()) * 100.0).toFloat().coerceIn(0f, 99f)
                                        } else 50f
                                        updateState(
                                            itemId,
                                            PostDownloadState.Downloading(
                                                progress = pct,
                                                etaSeconds = eta,
                                                detail = DownloadTelemetryFormatter.formatSpeed(speed),
                                                downloadedBytes = dlBytes,
                                                totalBytes = totalBytes,
                                                speedBytesPerSec = speed
                                            ),
                                            expectedGen = myGen
                                        )
                                    }
                                }
                            )
                            if (downloadedBytes > 0L || downloadedBytes == -1L) break
                        } catch (e: java.io.InterruptedIOException) {
                            if (attempt == 1) delay(450L) else throw e
                        }
                    }

                    if (!isCurrentGeneration(itemId, myGen) || userCancelledPostIds.contains(itemId)) return@withDynamicSlot
                    if (pausedPostIds.contains(itemId) || (!userInitiated && _isQueuePaused.value)) {
                        updateState(itemId, PostDownloadState.Paused, expectedGen = myGen)
                        return@withDynamicSlot
                    }
                    if (downloadedBytes <= 0L) {
                        AppLogger.w(TAG, "Highlight/Story download FAILED ($category, @$cleanUser, id=$itemId): empty response (0 bytes)")
                        database.highlightDao().updateDownloadStatusIfIncomplete(itemId, "failed")
                        updateState(itemId, PostDownloadState.Failed("Media download returned empty response"), expectedGen = myGen)
                        onArchiveStageChanged?.invoke(
                            itemId,
                            cleanUser,
                            if (isStory) "story" else "highlight",
                            com.instalogger.app.util.AdaptiveNotificationSync.STAGE_FAILED,
                            null,
                            null
                        )
                        return@withDynamicSlot
                    }

                    updateState(itemId, PostDownloadState.Encrypting, expectedGen = myGen)
                    val valid = MediaFileValidator.validateAndHash(tempMedia)
                    if (valid == null) {
                        AppLogger.w(TAG, "Highlight/Story validation FAILED ($category, @$cleanUser, id=$itemId, bytes=$downloadedBytes): invalid media signature")
                        database.highlightDao().updateDownloadStatusIfIncomplete(itemId, "failed")
                        updateState(itemId, PostDownloadState.Failed("Media integrity validation failed"), expectedGen = myGen)
                        onArchiveStageChanged?.invoke(
                            itemId,
                            cleanUser,
                            if (isStory) "story" else "highlight",
                            com.instalogger.app.util.AdaptiveNotificationSync.STAGE_FAILED,
                            null,
                            null
                        )
                        return@withDynamicSlot
                    }

                    val vaultFolder = if (isStory) "stories" else "highlights"
                    val safeHlId = item.highlightId.replace(":", "_")
                    val finalExt = if (valid.isVideo) "mp4" else valid.extension
                    val fileName = if (isStory) "story_${itemId}.$finalExt" else "${safeHlId}_${itemId}.$finalExt"
                    val encFile = vaultStorageManager.saveEncryptedFile(cleanUser, vaultFolder, fileName, tempMedia)
                    val resolvedType = if (valid.isVideo) "video" else "image"

                    database.highlightDao().updateMediaArchived(
                        id = itemId,
                        localPath = encFile.absolutePath,
                        fileSize = encFile.length(),
                        mediaType = resolvedType,
                        downloadStatus = "complete"
                    )
                    AppLogger.i(TAG, "Highlight/Story archived ($category, @$cleanUser, id=$itemId, type=$resolvedType, size=${encFile.length()}B)")
                    highlightSpecs[itemId] = item.copy(
                        localPath = encFile.absolutePath,
                        fileSize = encFile.length(),
                        mediaType = resolvedType,
                        downloadStatus = "complete"
                    ) to highlightTitle
                    updateState(
                        itemId,
                        PostDownloadState.Completed(if (isStory) "StoryVault" else "HighlightVault"),
                        expectedGen = myGen
                    )
                    onArchiveStageChanged?.invoke(
                        itemId,
                        cleanUser,
                        if (isStory) "story" else "highlight",
                        com.instalogger.app.util.AdaptiveNotificationSync.STAGE_ARCHIVED,
                        encFile.absolutePath,
                        100
                    )
                    if (!isStory) {
                        onArchiveStageChanged?.invoke(
                            item.highlightId,
                            cleanUser,
                            "highlight",
                            com.instalogger.app.util.AdaptiveNotificationSync.STAGE_ARCHIVED,
                            encFile.absolutePath,
                            100
                        )
                    }
                }
            } catch (_: PausedSignalException) {
                updateState(itemId, PostDownloadState.Paused, expectedGen = myGen)
            } catch (_: CancellationException) {
                if (pausedPostIds.contains(itemId) || (!userInitiated && _isQueuePaused.value)) {
                    updateState(itemId, PostDownloadState.Paused, expectedGen = myGen)
                } else {
                    updateState(itemId, PostDownloadState.Cancelled, expectedGen = myGen)
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                if (!isCurrentGeneration(itemId, myGen)) {
                    // Superseded
                } else if (pausedPostIds.contains(itemId) || (!userInitiated && _isQueuePaused.value)) {
                    updateState(itemId, PostDownloadState.Paused, expectedGen = myGen)
                } else {
                    val safeMsg = LogSanitizer.redact(e.message ?: e::class.java.simpleName)
                    database.highlightDao().updateDownloadStatusIfIncomplete(itemId, "failed")
                    updateState(itemId, PostDownloadState.Failed(safeMsg), expectedGen = myGen)
                    onArchiveStageChanged?.invoke(
                        itemId,
                        cleanUser,
                        if (isStory) "story" else "highlight",
                        com.instalogger.app.util.AdaptiveNotificationSync.STAGE_FAILED,
                        null,
                        null
                    )
                }
            } finally {
                activeJobs.remove(itemId, coroutineContext[Job])
                _queuedDownloadCount.value = activeJobs.size
                try { tempMedia.delete() } catch (_: Exception) {}
            }
        }

        activeJobs[itemId] = job
        _queuedDownloadCount.value = activeJobs.size
    }

    fun enqueueHighlightMediaBatch(
        items: List<HighlightMediaEntity>,
        highlightTitle: String? = null,
        userInitiated: Boolean = false
    ): Int {
        if (!userInitiated && isAutoQueueSuppressed()) {
            AppLogger.w(TAG, "enqueueHighlightMediaBatch skipped (${items.size} items, title=${highlightTitle ?: "stories"}): auto-queue suppressed (paused=${_isQueuePaused.value})")
            return 0
        }
        val extraHost = resolveExtraGatewayHost()
        var queued = 0
        var skippedArchived = 0
        var skippedUrl = 0
        var skippedPaused = 0
        for (item in items) {
            if (!userInitiated && isAutoQueueSuppressed()) break
            if (!userInitiated) {
                if (userCancelledPostIds.contains(item.id) || pausedPostIds.contains(item.id) ||
                    item.downloadStatus == "paused" || item.downloadStatus == "cancelled"
                ) {
                    skippedPaused++
                    continue
                }
            }
            val alreadyArchived = !item.localPath.startsWith("http") &&
                File(item.localPath).exists() &&
                File(item.localPath).length() > 0L
            if (alreadyArchived) {
                skippedArchived++
                continue
            }
            if (!MediaUrlGuard.isAllowedMediaUrl(item.mediaUrl, extraAllowedHost = extraHost)) {
                skippedUrl++
                val host = runCatching { java.net.URI(item.mediaUrl).host }.getOrNull() ?: "invalid"
                AppLogger.w(TAG, "Highlight/Story batch URL rejected (id=${item.id}, host=$host)")
                continue
            }
            enqueueHighlightMedia(
                item = item,
                highlightTitle = highlightTitle,
                userInitiated = userInitiated,
                forceRedownload = false
            )
            queued++
        }
        if (items.isNotEmpty()) {
            AppLogger.i(TAG, "enqueueHighlightMediaBatch(title=${highlightTitle ?: "stories"}): total=${items.size}, queued=$queued, alreadyArchived=$skippedArchived, skippedPaused=$skippedPaused, rejectedUrl=$skippedUrl")
        }
        return queued
    }

    private fun cancelActiveProcessOnly(postId: String) {
        val processId = activeProcessIds.remove(postId)
        val provider = activeProviderMap.remove(postId)
        if (processId != null) {
            provider?.cancel(processId)
            ytDlpProvider.cancel(processId)
            nativeGraphProvider.cancel(processId)
            daemonBridgeProvider.cancel(processId)
        }
        activeJobs.remove(postId)?.cancel()
    }

    fun pauseDownload(postId: String) {
        pausedPostIds.add(postId)
        val gen = bumpGeneration(postId)
        cancelActiveProcessOnly(postId)
        updateState(postId, PostDownloadState.Paused, expectedGen = gen)
        _queuedDownloadCount.value = activeJobs.size
        scope.launch {
            try {
                if (highlightSpecs.containsKey(postId) || queueMap[postId]?.contentCategory in setOf("story", "highlight")) {
                    database.highlightDao().updateDownloadStatusIfIncomplete(postId, "paused")
                } else {
                    database.postDao().updateDownloadStatusIfIncomplete(postId, "paused")
                }
            } catch (_: Exception) {}
        }
        AppLogger.i(TAG, "Paused download (persisted): $postId")
    }

    fun resumeDownload(postId: String) {
        pausedPostIds.remove(postId)
        userCancelledPostIds.remove(postId)
        val hlSpec = highlightSpecs[postId]
        if (hlSpec != null) {
            enqueueHighlightMedia(
                item = hlSpec.first.copy(downloadStatus = "pending"),
                highlightTitle = hlSpec.second,
                userInitiated = true,
                forceRedownload = true
            )
            return
        }
        val spec = itemSpecs[postId]
        if (spec != null) {
            enqueuePost(
                post = spec.first.copy(downloadStatus = "pending"),
                slideHints = spec.second,
                userInitiated = true,
                forceRedownload = true
            )
        } else {
            scope.launch {
                val post = database.postDao().getPostById(postId)
                if (post != null) {
                    enqueuePost(
                        post = post.copy(downloadStatus = "pending"),
                        userInitiated = true,
                        forceRedownload = true
                    )
                } else {
                    val hlItem = database.highlightDao().getMediaById(postId) ?: return@launch
                    val title = if (!hlItem.highlightId.startsWith("active_story:")) {
                        database.highlightDao().getHighlightById(hlItem.highlightId)?.title
                    } else null
                    enqueueHighlightMedia(
                        item = hlItem.copy(downloadStatus = "pending"),
                        highlightTitle = title,
                        userInitiated = true,
                        forceRedownload = true
                    )
                }
            }
        }
    }

    fun pauseAll() {
        _isQueuePaused.value = true
        val idsToPause = (activeJobs.keys + queueMap.values.filter { it.state.isActive }.map { it.postId }).distinct()
        idsToPause.forEach { postId ->
            pausedPostIds.add(postId)
            val gen = bumpGeneration(postId)
            cancelActiveProcessOnly(postId)
            updateState(postId, PostDownloadState.Paused, expectedGen = gen)
        }
        _queuedDownloadCount.value = activeJobs.size
        publishQueueSnapshot()
        scope.launch {
            idsToPause.forEach { postId ->
                try {
                    if (highlightSpecs.containsKey(postId) || queueMap[postId]?.contentCategory in setOf("story", "highlight")) {
                        database.highlightDao().updateDownloadStatusIfIncomplete(postId, "paused")
                    } else {
                        database.postDao().updateDownloadStatusIfIncomplete(postId, "paused")
                    }
                } catch (_: Exception) {}
            }
        }
        AppLogger.i(TAG, "Paused all downloads (${idsToPause.size} items, persisted)")
    }

    fun resumeAll() {
        _isQueuePaused.value = false
        _isAutoEnqueueSuppressed.value = false
        val idsToResume = (pausedPostIds.toList() + queueMap.values.filter { it.state is PostDownloadState.Paused }.map { it.postId }).distinct()
        pausedPostIds.clear()
        idsToResume.forEach { postId ->
            userCancelledPostIds.remove(postId)
            resumeDownload(postId)
        }
        publishQueueSnapshot()
        AppLogger.i(TAG, "Resumed all downloads (${idsToResume.size} items)")
    }

    fun resumeAutoDownloads() {
        _isAutoEnqueueSuppressed.value = false
        _isQueuePaused.value = false
        userCancelledPostIds.clear()
        pausedPostIds.clear()
        publishQueueSnapshot()
        AppLogger.i(TAG, "Auto-downloads re-enabled by user")
    }

    fun cancelDownload(postId: String) {
        pausedPostIds.remove(postId)
        userCancelledPostIds.add(postId)
        val gen = bumpGeneration(postId)
        cancelActiveProcessOnly(postId)
        updateState(postId, PostDownloadState.Cancelled, expectedGen = gen)
        _queuedDownloadCount.value = activeJobs.size
        scope.launch {
            try {
                if (highlightSpecs.containsKey(postId) || queueMap[postId]?.contentCategory in setOf("story", "highlight")) {
                    database.highlightDao().updateDownloadStatusIfIncomplete(postId, "cancelled")
                } else {
                    database.postDao().updateDownloadStatusIfIncomplete(postId, "cancelled")
                }
            } catch (_: Exception) {}
        }
        AppLogger.i(TAG, "Cancelled download: $postId")
    }

    fun cancelAll() {
        _isAutoEnqueueSuppressed.value = true
        _isQueuePaused.value = false
        val ids = (activeJobs.keys + pausedPostIds + queueMap.values.filter { it.state.isActive || it.state.isPaused }.map { it.postId }).distinct()
        pausedPostIds.clear()
        ids.forEach { postId ->
            userCancelledPostIds.add(postId)
            val gen = bumpGeneration(postId)
            cancelActiveProcessOnly(postId)
            updateState(postId, PostDownloadState.Cancelled, expectedGen = gen)
        }
        _queuedDownloadCount.value = activeJobs.size
        publishQueueSnapshot()
        scope.launch {
            ids.forEach { postId ->
                try {
                    if (highlightSpecs.containsKey(postId) || queueMap[postId]?.contentCategory in setOf("story", "highlight")) {
                        database.highlightDao().updateDownloadStatusIfIncomplete(postId, "cancelled")
                    } else {
                        database.postDao().updateDownloadStatusIfIncomplete(postId, "cancelled")
                    }
                } catch (_: Exception) {}
            }
        }
        AppLogger.i(TAG, "Cancelled all downloads (${ids.size} items); auto-enqueue paused until user resumes")
    }

    fun retryDownload(postId: String) {
        userCancelledPostIds.remove(postId)
        pausedPostIds.remove(postId)
        resumeDownload(postId)
    }

    fun dismissItem(postId: String) {
        val wasPaused = pausedPostIds.contains(postId) || queueMap[postId]?.state is PostDownloadState.Paused
        if (activeJobs[postId]?.isActive == true) {
            cancelDownload(postId)
        } else {
            bumpGeneration(postId)
        }
        // If item was manually paused, keep it in pausedPostIds + DB so background sync never restarts it!
        if (!wasPaused) {
            pausedPostIds.remove(postId)
        }
        queueMap.remove(postId)
        itemSpecs.remove(postId)
        highlightSpecs.remove(postId)
        _downloadStates.value = _downloadStates.value - postId
        publishQueueSnapshot()
    }

    fun deleteDownloadedMedia(postId: String, deleteVaultFiles: Boolean) {
        val isHlItem = highlightSpecs.containsKey(postId) || queueMap[postId]?.contentCategory in setOf("story", "highlight")
        userCancelledPostIds.add(postId)
        pausedPostIds.remove(postId)
        bumpGeneration(postId)
        cancelActiveProcessOnly(postId)
        queueMap.remove(postId)
        itemSpecs.remove(postId)
        highlightSpecs.remove(postId)
        _downloadStates.value = _downloadStates.value - postId
        publishQueueSnapshot()

        if (deleteVaultFiles) {
            scope.launch {
                try {
                    if (isHlItem) {
                        database.highlightDao().getMediaById(postId)?.let { item ->
                            if (!item.localPath.startsWith("http")) {
                                runCatching { File(item.localPath).delete() }
                            }
                            database.highlightDao().updateMediaArchived(
                                id = item.id,
                                localPath = item.mediaUrl,
                                fileSize = 0L,
                                mediaType = item.mediaType,
                                downloadStatus = "cancelled"
                            )
                        }
                        AppLogger.i(TAG, "Deleted archived Vault file for story/highlight item $postId")
                    } else {
                        val assets = database.mediaAssetDao().getAssetsForPost(postId)
                        for (asset in assets) {
                            asset.localVaultPath?.let { path -> runCatching { File(path).delete() } }
                            asset.thumbVaultPath?.let { path -> runCatching { File(path).delete() } }
                        }
                        database.mediaAssetDao().deleteAssetsForPost(postId)
                        database.postDao().getPostById(postId)?.let { post ->
                            post.localPath?.let { path -> runCatching { File(path).delete() } }
                            post.localThumbPath?.let { path -> runCatching { File(path).delete() } }
                            database.postDao().insertPost(
                                post.copy(
                                    localPath = null,
                                    localThumbPath = null,
                                    downloadStatus = "cancelled"
                                )
                            )
                        }
                        AppLogger.i(TAG, "Deleted archived Vault files for post $postId")
                    }
                } catch (e: Exception) {
                    AppLogger.w(TAG, "Failed to delete Vault files for $postId: ${e.message}")
                }
            }
        }
    }

    fun clearFinished() {
        val terminalIds = queueMap.values.filter { it.state.isTerminal }.map { it.postId }
        terminalIds.forEach { id ->
            queueMap.remove(id)
            itemSpecs.remove(id)
            highlightSpecs.remove(id)
            _downloadStates.value = _downloadStates.value - id
        }
        publishQueueSnapshot()
    }

    fun cancelDownloadsForUser(username: String) {
        val cleanUser = username.trim().trimStart('@').lowercase()
        if (cleanUser.isBlank()) return
        val matchingIds = queueMap.values
            .filter { it.username.equals(cleanUser, ignoreCase = true) }
            .map { it.postId }
        matchingIds.forEach { id ->
            userCancelledPostIds.add(id)
            pausedPostIds.remove(id)
            bumpGeneration(id)
            activeProviderMap.remove(id)?.cancel(id)
            activeJobs.remove(id)?.cancel()
            queueMap.remove(id)
            itemSpecs.remove(id)
            highlightSpecs.remove(id)
            _downloadStates.value = _downloadStates.value - id
        }
        publishQueueSnapshot()
    }

    private suspend fun executeJob(
        post: PostEntity,
        slideHints: List<CarouselSlideHint>,
        processId: String,
        stagingDir: File,
        userInitiated: Boolean,
        expectedGen: Long
    ) {
        fun isEffectivelyPaused(): Boolean =
            pausedPostIds.contains(post.id) || (_isQueuePaused.value && !userInitiated)

        if (!isCurrentGeneration(post.id, expectedGen) || userCancelledPostIds.contains(post.id)) return
        if (isEffectivelyPaused()) {
            updateState(post.id, PostDownloadState.Paused, expectedGen = expectedGen)
            return
        }

        val target = runCatching { database.targetDao().getTarget(post.username) }.getOrNull()
        val sessionPolicy = com.instalogger.app.data.local.TargetSessionPolicy.fromKey(target?.sessionPolicy)
        val cookie = if (sessionPolicy == com.instalogger.app.data.local.TargetSessionPolicy.NO_SESSION) {
            null
        } else {
            sessionManager.getCookieString().takeIf { it.isNotBlank() }
        }
        val request = MediaDownloadRequest(
            processId = processId,
            username = post.username,
            shortcode = post.id,
            mediaTypeHint = post.mediaType.ifBlank { if (post.isVideo) "video" else "image" },
            displayUrl = post.displayUrl,
            cookieString = cookie,
            qualityPreset = settingsManager.ytDlpQualityPreset.value,
            slideHints = slideHints,
            userInitiated = userInitiated
        )

        val providerChain = buildProviderChain(request, userInitiated)
        var finalSuccess: ProviderOutcome.Success? = null
        var lastError = "No available media provider succeeded"

        for (provider in providerChain) {
            if (!isCurrentGeneration(post.id, expectedGen) || userCancelledPostIds.contains(post.id)) return
            if (isEffectivelyPaused()) {
                updateState(post.id, PostDownloadState.Paused, expectedGen = expectedGen)
                return
            }
            if (!provider.isAvailable()) continue
            if (!userInitiated && !healthTracker.canUseProvider(provider.id)) continue

            activeProviderMap[post.id] = provider
            stagingDir.deleteRecursively()
            stagingDir.mkdirs()

            when (val outcome = provider.downloadPost(request, stagingDir) { state ->
                if (isCurrentGeneration(post.id, expectedGen) &&
                    !isEffectivelyPaused() &&
                    !userCancelledPostIds.contains(post.id)
                ) {
                    updateState(post.id, state, expectedGen = expectedGen)
                }
            }) {
                is ProviderOutcome.Success -> {
                    if (!isCurrentGeneration(post.id, expectedGen) || isEffectivelyPaused() || userCancelledPostIds.contains(post.id)) {
                        return
                    }
                    healthTracker.recordSuccess(provider.id)
                    finalSuccess = outcome
                    break
                }
                is ProviderOutcome.UnsupportedMedia -> {
                    // Expected for yt-dlp on photo-only posts -> silently advance to NativeGraphProvider
                    Log.d(TAG, "${provider.id} skipped ${post.id}: ${outcome.reason}")
                }
                is ProviderOutcome.RateLimited -> {
                    healthTracker.recordRateLimit(provider.id, outcome.retryAfterMs, outcome.detail)
                    lastError = outcome.detail
                }
                is ProviderOutcome.LoginRequired -> {
                    healthTracker.recordLoginRequired(provider.id, outcome.detail)
                    lastError = outcome.detail
                }
                is ProviderOutcome.Cancelled -> {
                    if (!isCurrentGeneration(post.id, expectedGen)) return
                    if (isEffectivelyPaused()) {
                        updateState(post.id, PostDownloadState.Paused, expectedGen = expectedGen)
                    } else {
                        updateState(post.id, PostDownloadState.Cancelled, expectedGen = expectedGen)
                    }
                    return
                }
                is ProviderOutcome.Failure -> {
                    healthTracker.recordFailure(provider.id, outcome.message)
                    lastError = outcome.message
                }
            }
        }

        if (!isCurrentGeneration(post.id, expectedGen) || userCancelledPostIds.contains(post.id)) return
        if (isEffectivelyPaused()) {
            updateState(post.id, PostDownloadState.Paused, expectedGen = expectedGen)
            return
        }

        if (finalSuccess == null) {
            database.postDao().getPostById(post.id)?.let { current ->
                database.postDao().insertPost(current.copy(downloadStatus = "failed"))
            }
            updateState(post.id, PostDownloadState.Failed(lastError), expectedGen = expectedGen)
            onArchiveStageChanged?.invoke(
                post.id,
                post.username,
                "post",
                com.instalogger.app.util.AdaptiveNotificationSync.STAGE_FAILED,
                null,
                null
            )
            return
        }

        // Atomic validation, SHA-256 deduplication, and AES-256-GCM Vault ingestion
        updateState(post.id, PostDownloadState.Encrypting, expectedGen = expectedGen)
        val ingested = ingestIntoVault(post, finalSuccess)
        if (!isCurrentGeneration(post.id, expectedGen)) return
        if (ingested) {
            updateState(post.id, PostDownloadState.Completed(finalSuccess.providerId), expectedGen = expectedGen)
            val savedPost = database.postDao().getPostById(post.id)
            val thumbPath = savedPost?.localThumbPath?.takeIf { it.isNotBlank() }
                ?: savedPost?.localPath?.takeIf { it.isNotBlank() }
            onArchiveStageChanged?.invoke(
                post.id,
                post.username,
                "post",
                com.instalogger.app.util.AdaptiveNotificationSync.STAGE_ARCHIVED,
                thumbPath,
                100
            )
        } else {
            database.postDao().getPostById(post.id)?.let { current ->
                database.postDao().insertPost(current.copy(downloadStatus = "failed"))
            }
            updateState(post.id, PostDownloadState.Failed("Downloaded media failed integrity validation"), expectedGen = expectedGen)
            onArchiveStageChanged?.invoke(
                post.id,
                post.username,
                "post",
                com.instalogger.app.util.AdaptiveNotificationSync.STAGE_FAILED,
                null,
                null
            )
        }
    }

    internal fun buildProviderChain(
        request: MediaDownloadRequest,
        userInitiated: Boolean
    ): List<InstagramMediaProvider> {
        val chain = mutableListOf<InstagramMediaProvider>()
        val preferYtDlp = request.mediaTypeHint.equals("video", ignoreCase = true) ||
            request.mediaTypeHint.equals("reel", ignoreCase = true) ||
            (userInitiated && request.mediaTypeHint.equals("carousel", ignoreCase = true))

        if (preferYtDlp) {
            chain.add(ytDlpProvider)
            chain.add(nativeGraphProvider)
        } else {
            chain.add(nativeGraphProvider)
            if (userInitiated) {
                chain.add(ytDlpProvider)
            }
        }

        if (settingsManager.daemonSyncEnabled.value) {
            chain.add(daemonBridgeProvider)
        }
        return chain
    }

    private suspend fun ingestIntoVault(
        post: PostEntity,
        success: ProviderOutcome.Success
    ): Boolean {
        val assetDao = database.mediaAssetDao()
        val postDao = database.postDao()
        val persistedAssets = mutableListOf<MediaAssetEntity>()
        val now = System.currentTimeMillis()

        for ((idx, staged) in success.assets.withIndex()) {
            val validated = MediaFileValidator.validateAndHash(staged.mediaFile) ?: continue

            // SHA-256 deduplication
            val existingDup = assetDao.findByHash(post.username, validated.sha256)
            val existingFile = existingDup?.localVaultPath?.let { File(it) }
            val vaultPath = if (existingFile != null && existingFile.exists() && existingFile.length() > 0L) {
                existingFile.absolutePath
            } else {
                val encFile = vaultStorageManager.saveEncryptedFile(
                    targetUsername = post.username,
                    category = "posts",
                    filename = "${post.id}_${staged.position}.${validated.extension}",
                    sourceFile = staged.mediaFile
                )
                encFile.absolutePath
            }

            // Encrypt thumbnail if present and valid
            var thumbVaultPath: String? = null
            val thumbCandidate = staged.thumbFile
            if (thumbCandidate != null && thumbCandidate.exists() && thumbCandidate.length() > 0L) {
                val validThumb = MediaFileValidator.validateAndHash(thumbCandidate)
                if (validThumb != null && !validThumb.isVideo) {
                    val thumbEnc = vaultStorageManager.saveEncryptedFile(
                        targetUsername = post.username,
                        category = "posts",
                        filename = "${post.id}_${staged.position}_thumb.${validThumb.extension}",
                        sourceFile = thumbCandidate
                    )
                    thumbVaultPath = thumbEnc.absolutePath
                }
            }

            persistedAssets.add(
                MediaAssetEntity(
                    id = "${post.id}_${staged.position}",
                    postId = post.id,
                    username = post.username,
                    position = if (staged.position >= 0) staged.position else idx,
                    mediaType = if (validated.isVideo) "video" else "image",
                    remoteUrl = staged.remoteUrl.ifBlank { post.displayUrl },
                    localVaultPath = vaultPath,
                    thumbVaultPath = thumbVaultPath,
                    mimeType = validated.mimeType,
                    fileSize = validated.fileSize,
                    sha256Hash = validated.sha256,
                    width = staged.width,
                    height = staged.height,
                    durationSeconds = staged.durationSeconds,
                    providerName = success.providerId,
                    archivedAt = now
                )
            )
        }

        if (persistedAssets.isEmpty()) return false

        assetDao.upsertAssets(persistedAssets)

        val primary = persistedAssets.first()
        val anyVideo = persistedAssets.any { it.mediaType == "video" }
        val resolvedMediaType = when {
            persistedAssets.size > 1 -> "carousel"
            anyVideo -> "video"
            else -> "image"
        }
        val firstThumb = persistedAssets.firstOrNull { !it.thumbVaultPath.isNullOrBlank() }?.thumbVaultPath
            ?: persistedAssets.firstOrNull { it.mediaType == "image" }?.localVaultPath

        val currentPost = postDao.getPostById(post.id) ?: post
        val meta = success.metadata
        val updatedPost = currentPost.copy(
            caption = meta?.caption?.cleanDisplayText()?.ifBlank { null } ?: currentPost.caption,
            displayUrl = meta?.displayUrl?.ifBlank { null } ?: currentPost.displayUrl,
            localPath = primary.localVaultPath ?: currentPost.localPath,
            localThumbPath = firstThumb ?: currentPost.localThumbPath,
            isVideo = anyVideo,
            mediaType = resolvedMediaType,
            slideCount = persistedAssets.size,
            durationSeconds = primary.durationSeconds ?: meta?.durationSeconds ?: currentPost.durationSeconds,
            likeCount = meta?.likeCount?.takeIf { it > 0 } ?: currentPost.likeCount,
            commentCount = meta?.commentCount?.takeIf { it > 0 } ?: currentPost.commentCount,
            postedAt = meta?.postedAtMillis?.takeIf { it > 0L } ?: currentPost.postedAt,
            downloadEngine = success.providerId,
            downloadStatus = "complete"
        )
        postDao.insertPost(updatedPost)
        return true
    }

    private fun isOnUnmeteredWifi(): Boolean {
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } catch (_: Exception) {
            true
        }
    }

    private fun updateState(postId: String, state: PostDownloadState, expectedGen: Long? = null) {
        if (expectedGen != null && jobGenerations[postId] != expectedGen) {
            return
        }
        _downloadStates.value = _downloadStates.value + (postId to state)
        val now = System.currentTimeMillis()
        val prev = queueMap[postId]
        val spec = itemSpecs[postId]?.first
        val providerId = activeProviderMap[postId]?.id
            ?: (state as? PostDownloadState.Completed)?.providerId
            ?: prev?.providerName

        val dlState = state as? PostDownloadState.Downloading
        val updatedItem = (prev ?: DownloadQueueItem(
            postId = postId,
            username = spec?.username ?: "",
            mediaType = spec?.mediaType ?: "image",
            thumbnailUrl = spec?.displayUrl ?: "",
            slideCount = spec?.slideCount ?: 1,
            enqueuedAt = now
        )).copy(
            state = state,
            providerName = providerId,
            updatedAt = now,
            downloadedBytes = when {
                dlState != null && dlState.downloadedBytes > 0L -> dlState.downloadedBytes
                state is PostDownloadState.Completed && prev != null && prev.totalBytes > 0L -> prev.totalBytes
                else -> prev?.downloadedBytes ?: 0L
            },
            totalBytes = when {
                dlState != null && dlState.totalBytes > 0L -> dlState.totalBytes
                else -> prev?.totalBytes ?: -1L
            },
            speedBytesPerSec = dlState?.speedBytesPerSec ?: 0L,
            etaSeconds = dlState?.etaSeconds ?: -1L,
            progress = when (state) {
                is PostDownloadState.Downloading -> state.progress.coerceIn(0f, 100f)
                is PostDownloadState.Merging -> 96f
                is PostDownloadState.Encrypting -> 98f
                is PostDownloadState.Completed -> 100f
                is PostDownloadState.Queued -> 0f
                else -> prev?.progress ?: 0f
            },
            detail = when (state) {
                is PostDownloadState.Downloading -> state.detail
                is PostDownloadState.Failed -> state.message
                is PostDownloadState.Completed -> state.providerId
                else -> prev?.detail
            }
        )
        queueMap[postId] = updatedItem
        publishQueueSnapshot()
    }

    private fun publishQueueSnapshot() {
        // Prune oldest terminal items beyond 40 so queue stays lean
        val terminal = queueMap.values.filter { it.state.isTerminal }.sortedByDescending { it.updatedAt }
        if (terminal.size > 40) {
            terminal.drop(40).forEach { old ->
                queueMap.remove(old.postId)
                itemSpecs.remove(old.postId)
                highlightSpecs.remove(old.postId)
            }
        }

        val sorted = queueMap.values.sortedWith(
            compareBy<DownloadQueueItem> { item ->
                when (item.state) {
                    is PostDownloadState.Downloading,
                    is PostDownloadState.Merging,
                    is PostDownloadState.Encrypting,
                    is PostDownloadState.Extracting -> 0
                    is PostDownloadState.Queued -> 1
                    is PostDownloadState.Paused -> 2
                    is PostDownloadState.Failed -> 3
                    is PostDownloadState.Cancelled -> 4
                    is PostDownloadState.Completed -> 5
                    is PostDownloadState.Idle -> 6
                }
            }.thenByDescending { it.updatedAt }
        )
        _queueItems.value = sorted
        _totalSpeedBytesPerSec.value = sorted
            .filter { it.state is PostDownloadState.Downloading }
            .sumOf { it.speedBytesPerSec }
    }

    companion object {
        private const val TAG = "MediaOrchestrator"
        private const val MAX_CONCURRENT_DOWNLOADS = 2
    }
}
