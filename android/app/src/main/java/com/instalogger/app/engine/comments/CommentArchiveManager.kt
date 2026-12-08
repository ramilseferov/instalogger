package com.instalogger.app.engine.comments

import android.content.Context
import com.instalogger.app.R
import com.instalogger.app.data.local.AppDatabase
import com.instalogger.app.data.local.PostEntity
import com.instalogger.app.engine.ProfileInspector
import com.instalogger.app.service.InstaLoggerForegroundService
import com.instalogger.app.settings.AppSettingsManager
import com.instalogger.app.util.AppLogger
import com.instalogger.app.util.ArchiveDirectoryManager
import com.instalogger.app.util.LanguageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class CommentArchiveJobState(
    val username: String,
    val totalPosts: Int,
    val completedPosts: Int = 0,
    val failedPosts: Int = 0,
    val blockedPosts: Int = 0,
    val commentsFound: Int = 0,
    val activeShortcodes: List<String> = emptyList(),
    val concurrency: Int = 3,
    val maxPerPost: Int = 600,
    val isRunning: Boolean = false,
    val isCancelling: Boolean = false,
    val wasCancelled: Boolean = false,
    val rateLimited: Boolean = false,
    val lastErrorMessage: String? = null,
    val startedAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null
) {
    val progressFraction: Float
        get() = if (totalPosts <= 0) 0f else (completedPosts.toFloat() / totalPosts.toFloat()).coerceIn(0f, 1f)

    val allFailedOrBlocked: Boolean
        get() = !isRunning && commentsFound == 0 && (failedPosts > 0 || blockedPosts > 0)
}

/**
 * Application-scoped persistent background comment archiver.
 * Survives leaving ProfileDetailScreen or minimizing the app, runs configurable parallel workers,
 * supports unlimited post selection, instant cancellation, and live adaptive status notifications.
 */
class CommentArchiveManager(
    private val context: Context,
    private val database: AppDatabase,
    private val profileInspector: ProfileInspector,
    private val settingsManager: AppSettingsManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()

    private val _jobs = MutableStateFlow<Map<String, CommentArchiveJobState>>(emptyMap())
    val jobs: StateFlow<Map<String, CommentArchiveJobState>> = _jobs.asStateFlow()

    fun isRunningFor(username: String): Boolean {
        val key = normalizeUser(username)
        return _jobs.value[key]?.isRunning == true
    }

    fun startArchive(
        username: String,
        posts: List<PostEntity>,
        concurrency: Int = settingsManager.commentArchiveConcurrency.value,
        maxCommentsPerPost: Int = settingsManager.commentArchiveMaxPerPost.value
    ): Boolean {
        val key = normalizeUser(username)
        val distinctPosts = posts
            .filter { !it.isVanished }
            .distinctBy { it.id }
        if (distinctPosts.isEmpty()) return false

        // Stop any existing job for this target cleanly before launching a new one
        activeJobs.remove(key)?.cancel()
        cancelFlags.remove(key)?.set(true)

        val safeConcurrency = concurrency.coerceIn(1, 5)
        val effectiveMax = if (maxCommentsPerPost <= 0) 10_000 else maxCommentsPerPost.coerceIn(50, 20_000)
        val cancelFlag = AtomicBoolean(false)
        cancelFlags[key] = cancelFlag

        val now = System.currentTimeMillis()
        val initialState = CommentArchiveJobState(
            username = key,
            totalPosts = distinctPosts.size,
            completedPosts = 0,
            failedPosts = 0,
            commentsFound = 0,
            activeShortcodes = emptyList(),
            concurrency = safeConcurrency,
            maxPerPost = maxCommentsPerPost,
            isRunning = true,
            isCancelling = false,
            wasCancelled = false,
            rateLimited = false,
            startedAt = now,
            finishedAt = null
        )
        _jobs.update { it + (key to initialState) }
        postProgressNotification(initialState, isFirstAlert = true)

        AppLogger.i(
            "CommentArchiveManager",
            "Starting background comment archive for @$key: posts=${distinctPosts.size}, concurrency=$safeConcurrency, maxPerPost=$effectiveMax"
        )

        val job = scope.launch {
            val completedCounter = AtomicInteger(0)
            val failedCounter = AtomicInteger(0)
            val blockedCounter = AtomicInteger(0)
            val commentsCounter = AtomicInteger(0)
            val rateLimitedFlag = AtomicBoolean(false)
            val lastErrorRef = java.util.concurrent.atomic.AtomicReference<String?>(null)
            val inFlightShortcodes = ConcurrentHashMap.newKeySet<String>()
            val semaphore = Semaphore(safeConcurrency)

            try {
                coroutineScope {
                    distinctPosts.map { post ->
                        async {
                            if (cancelFlag.get() || rateLimitedFlag.get()) return@async
                            semaphore.withPermit {
                                currentCoroutineContext().ensureActive()
                                if (cancelFlag.get() || rateLimitedFlag.get()) return@withPermit

                                inFlightShortcodes.add(post.id)
                                updateJobState(key) { st ->
                                    st.copy(activeShortcodes = inFlightShortcodes.toList().sorted())
                                }

                                try {
                                    val res = profileInspector.syncPostComments(
                                        post = post,
                                        maxComments = effectiveMax,
                                        isRepostContext = false
                                    )
                                    val doneNow = completedCounter.incrementAndGet()
                                    val foundNow = commentsCounter.addAndGet(res.comments.size)
                                    if (!res.errorMessage.isNullOrBlank() && res.comments.isEmpty()) {
                                        failedCounter.incrementAndGet()
                                        lastErrorRef.set(res.errorMessage)
                                        val lowErr = res.errorMessage.lowercase(Locale.ROOT)
                                        if (lowErr.contains("anonymous") || lowErr.contains("guest") ||
                                            lowErr.contains("login") || lowErr.contains("blocked") ||
                                            lowErr.contains("signing in")
                                        ) {
                                            blockedCounter.incrementAndGet()
                                        }
                                        AppLogger.w(
                                            "CommentArchiveManager",
                                            "Post @$key/${post.id} failed/blocked: ${res.errorMessage}"
                                        )
                                    } else {
                                        AppLogger.d(
                                            "CommentArchiveManager",
                                            "Post @$key/${post.id} synced ${res.comments.size} comments (progress=$doneNow/${distinctPosts.size})"
                                        )
                                    }
                                    if (res.rateLimited) {
                                        rateLimitedFlag.set(true)
                                        AppLogger.w("CommentArchiveManager", "Rate limited during archive for @$key at $doneNow/${distinctPosts.size}")
                                    }

                                    updateJobState(key) { st ->
                                        st.copy(
                                            completedPosts = doneNow,
                                            failedPosts = failedCounter.get(),
                                            blockedPosts = blockedCounter.get(),
                                            commentsFound = foundNow,
                                            rateLimited = rateLimitedFlag.get(),
                                            lastErrorMessage = lastErrorRef.get(),
                                            activeShortcodes = inFlightShortcodes.filterNot { it == post.id }.sorted()
                                        )
                                    }
                                    _jobs.value[key]?.let { postProgressNotification(it, isFirstAlert = false) }

                                    // Small gentle pacing jitter between posts per worker
                                    if (!cancelFlag.get() && !rateLimitedFlag.get()) {
                                        delay(220L)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    AppLogger.e("CommentArchiveManager", "Failed comment archive on @$key/${post.id}", e)
                                    val doneNow = completedCounter.incrementAndGet()
                                    val failedNow = failedCounter.incrementAndGet()
                                    updateJobState(key) { st ->
                                        st.copy(
                                            completedPosts = doneNow,
                                            failedPosts = failedNow,
                                            activeShortcodes = inFlightShortcodes.filterNot { it == post.id }.sorted()
                                        )
                                    }
                                    _jobs.value[key]?.let { postProgressNotification(it, isFirstAlert = false) }
                                } finally {
                                    inFlightShortcodes.remove(post.id)
                                }
                            }
                        }
                    }.awaitAll()
                }
            } catch (_: CancellationException) {
                cancelFlag.set(true)
            } finally {
                val cancelled = cancelFlag.get()
                val doneFinal = completedCounter.get()
                val failedFinal = failedCounter.get()
                val blockedFinal = blockedCounter.get()
                val foundFinal = commentsCounter.get()
                val finishedAt = System.currentTimeMillis()

                val currentJob = coroutineContext[Job]
                val isStillOwner = if (currentJob != null) {
                    activeJobs.remove(key, currentJob)
                } else {
                    false
                }
                cancelFlags.remove(key, cancelFlag)

                if (isStillOwner || activeJobs[key] == null) {
                    val finalState = (_jobs.value[key] ?: initialState).copy(
                        completedPosts = doneFinal,
                        failedPosts = failedFinal,
                        blockedPosts = blockedFinal,
                        commentsFound = foundFinal,
                        activeShortcodes = emptyList(),
                        isRunning = false,
                        isCancelling = false,
                        wasCancelled = cancelled,
                        rateLimited = rateLimitedFlag.get(),
                        lastErrorMessage = lastErrorRef.get(),
                        finishedAt = finishedAt
                    )
                    _jobs.update { it + (key to finalState) }
                    AppLogger.i(
                        "CommentArchiveManager",
                        "Archive finished for @$key: completed=$doneFinal/${distinctPosts.size}, failed=$failedFinal, blocked=$blockedFinal, comments=$foundFinal, cancelled=$cancelled, rateLimited=${rateLimitedFlag.get()}"
                    )
                    postFinalNotification(finalState)
                }
            }
        }

        activeJobs[key] = job
        return true
    }

    fun stopArchive(username: String) {
        val key = normalizeUser(username)
        cancelFlags[key]?.set(true)
        updateJobState(key) { st ->
            if (st.isRunning) st.copy(isCancelling = true) else st
        }
        val activeJob = activeJobs.remove(key)
        activeJob?.cancel()

        // Ensure state cannot ever remain stuck even if job already exited or was missing
        if (activeJob == null) {
            updateJobState(key) { st ->
                st.copy(
                    isRunning = false,
                    isCancelling = false,
                    wasCancelled = true,
                    activeShortcodes = emptyList(),
                    finishedAt = System.currentTimeMillis()
                )
            }
        }
        AppLogger.i("CommentArchiveManager", "Stopped background comment archive for @$key")
    }

    fun dismissJob(username: String) {
        val key = normalizeUser(username)
        if (_jobs.value[key]?.isRunning == true) {
            stopArchive(key)
        }
        _jobs.update { it - key }
    }

    fun cancelAll() {
        val keys = activeJobs.keys.toList()
        keys.forEach { stopArchive(it) }
    }

    /**
     * Cleanly deletes archived comments for a specific user (and stops any active comment archive first).
     */
    suspend fun clearCommentsForUser(username: String): Int = withContext(Dispatchers.IO) {
        val key = normalizeUser(username)
        stopArchive(key)
        _jobs.update { it - key }

        val existingCount = database.postCommentDao().getCommentsForTarget(key).size
        database.postCommentDao().deleteCommentsForUser(key)

        // Delete sidecar comment JSONs cleanly
        runCatching {
            val internalCommentsDir = File(context.filesDir, "archives/$key/comments")
            if (internalCommentsDir.exists()) internalCommentsDir.deleteRecursively()
            val externalDir = ArchiveDirectoryManager.getArchiveDirectory(context)
            val extCommentsDir = File(externalDir, "$key/comments")
            if (extCommentsDir.exists()) extCommentsDir.deleteRecursively()
        }
        AppLogger.i("CommentArchiveManager", "Cleared $existingCount comments for @$key")
        existingCount
    }

    /**
     * Cleanly deletes archived comments for a single post.
     */
    suspend fun clearCommentsForPost(username: String, postId: String): Int = withContext(Dispatchers.IO) {
        val key = normalizeUser(username)
        val existingCount = database.postCommentDao().getCommentsCountForPost(postId)
        database.postCommentDao().deleteCommentsForPost(postId)
        runCatching {
            File(context.filesDir, "archives/$key/comments/${postId}_comments.json").delete()
            val externalDir = ArchiveDirectoryManager.getArchiveDirectory(context)
            File(externalDir, "$key/comments/${postId}_comments.json").delete()
        }
        existingCount
    }

    private fun updateJobState(key: String, transform: (CommentArchiveJobState) -> CommentArchiveJobState) {
        _jobs.update { map ->
            val current = map[key] ?: return@update map
            map + (key to transform(current))
        }
    }

    private fun postProgressNotification(state: CommentArchiveJobState, isFirstAlert: Boolean) {
        val svc = InstaLoggerForegroundService.instance ?: return
        val resCtx = LanguageManager.getLocalizedAppContext(context)
        val title = resCtx.getString(R.string.comment_archive_notif_running_title, state.username)
        val body = resCtx.getString(
            R.string.comment_archive_notif_running_desc,
            state.completedPosts,
            state.totalPosts,
            state.commentsFound,
            state.concurrency
        )
        svc.showAdaptiveStatusNotification(
            refKey = "comment_archive:${state.username}",
            title = title,
            message = body,
            eventType = "comment_archive_progress",
            targetUsername = state.username,
            mediaThumbnailPath = null,
            ongoing = true,
            progressCurrent = state.completedPosts,
            progressMax = state.totalPosts,
            onlyAlertOnce = !isFirstAlert
        )
    }

    private fun postFinalNotification(state: CommentArchiveJobState) {
        val svc = InstaLoggerForegroundService.instance ?: return
        val resCtx = LanguageManager.getLocalizedAppContext(context)
        val (title, body) = when {
            state.wasCancelled -> {
                resCtx.getString(R.string.comment_archive_notif_stopped_title, state.username) to
                    resCtx.getString(
                        R.string.comment_archive_notif_stopped_desc,
                        state.completedPosts,
                        state.totalPosts,
                        state.commentsFound
                    )
            }
            state.rateLimited -> {
                resCtx.getString(R.string.comment_archive_notif_ratelimit_title, state.username) to
                    resCtx.getString(
                        R.string.comment_archive_notif_done_desc,
                        state.completedPosts,
                        state.totalPosts,
                        state.commentsFound
                    )
            }
            state.allFailedOrBlocked -> {
                resCtx.getString(R.string.comment_archive_notif_blocked_title, state.username) to
                    resCtx.getString(
                        if (state.blockedPosts > 0) R.string.comment_archive_status_blocked else R.string.comment_archive_status_failed,
                        state.failedPosts.coerceAtLeast(1)
                    )
            }
            else -> {
                resCtx.getString(R.string.comment_archive_notif_done_title, state.username) to
                    resCtx.getString(
                        R.string.comment_archive_notif_done_desc,
                        state.completedPosts,
                        state.totalPosts,
                        state.commentsFound
                    )
            }
        }
        svc.showAdaptiveStatusNotification(
            refKey = "comment_archive:${state.username}",
            title = title,
            message = body,
            eventType = "comment_archive_done",
            targetUsername = state.username,
            mediaThumbnailPath = null,
            ongoing = false,
            progressCurrent = 0,
            progressMax = 0,
            onlyAlertOnce = true
        )
    }

    private fun normalizeUser(username: String): String =
        username.trim().trimStart('@').lowercase(Locale.ROOT)
}
