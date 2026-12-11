package com.instalogger.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.data.local.*
import com.instalogger.app.engine.media.CarouselSlideHint
import com.instalogger.app.engine.media.MediaDownloadOrchestrator
import com.instalogger.app.engine.pool.*
import com.instalogger.app.service.InstaLoggerForegroundService
import com.instalogger.app.settings.AppSettingsManager
import com.instalogger.app.util.AppLogger
import com.instalogger.app.util.ArchiveDirectoryManager
import com.instalogger.app.util.LanguageManager
import com.instalogger.app.util.TimestampNormalizer
import com.instalogger.app.util.VaultStorageManager
import com.instalogger.app.util.cleanDisplayText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

enum class PostSyncStatus {
    IDLE, SYNCING, COMPLETED, REQUIRES_SESSION, RATE_LIMITED, FAILED
}

class ProfileInspector(
    private val context: Context,
    private val database: AppDatabase,
    private val sessionManager: SessionManager,
    private val instagramEngine: InstagramEngine = InstagramEngine(context),
    private val mediaDownloadOrchestrator: MediaDownloadOrchestrator? = null,
    private val onAlertNotification: (title: String, message: String) -> Unit = { _, _ -> }
) {

    private val _postSyncState = kotlinx.coroutines.flow.MutableStateFlow<Map<String, PostSyncStatus>>(emptyMap())
    val postSyncState: kotlinx.coroutines.flow.StateFlow<Map<String, PostSyncStatus>> = _postSyncState

    private val _postBackfillProgress = kotlinx.coroutines.flow.MutableStateFlow<Map<String, Pair<Int, Int>>>(emptyMap())
    val postBackfillProgress: kotlinx.coroutines.flow.StateFlow<Map<String, Pair<Int, Int>>> = _postBackfillProgress

    private val _commentSyncProgress = kotlinx.coroutines.flow.MutableStateFlow<Map<String, Int>>(emptyMap())
    val commentSyncProgress: kotlinx.coroutines.flow.StateFlow<Map<String, Int>> = _commentSyncProgress

    private val _repostSyncState = kotlinx.coroutines.flow.MutableStateFlow<Map<String, PostSyncStatus>>(emptyMap())
    val repostSyncState: kotlinx.coroutines.flow.StateFlow<Map<String, PostSyncStatus>> = _repostSyncState

    private val _repostIndexingProgress = kotlinx.coroutines.flow.MutableStateFlow<Map<String, Int>>(emptyMap())
    val repostIndexingProgress: kotlinx.coroutines.flow.StateFlow<Map<String, Int>> = _repostIndexingProgress

    private val commentSyncMutexMap = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val repostSyncMutexMap = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val lastRepostsCheckMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    // Global bounded concurrency for highlight/story CDN media caching (prevents OkHttp socket starvation/timeouts)
    private val mediaCacheSemaphore = Semaphore(3)

    // 2-consecutive-scan confirmation maps to prevent phantom Instagram pagination unfollow -> re-follow alerts
    private val pendingFollowerLossStrikes = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentHashMap<String, Int>>()
    private val pendingFollowingLossStrikes = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentHashMap<String, Int>>()

    private val httpClient = com.instalogger.app.engine.network.NetworkTransportFactory.buildOrFallback(
        category = com.instalogger.app.engine.network.TrafficCategory.DIRECT_LOCAL,
        connectTimeoutSeconds = 5,
        readTimeoutSeconds = 8
    ).build()

    private val gson = Gson()
    private val appBackgroundScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private val inFlightInspections = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<Result<TargetEntity>>>()
    private val inspectionLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val archiveMutexMap = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val lastHighlightTrayCheckMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastActiveStoriesCheckMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastPostsSyncCheckMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastFriendshipsCheckMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val unfollowedPrivateUntilMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val missingPostStreakMap = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val repostMissingStreakMap = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val pendingPostCountDropMap = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val pendingMetricConfirmMap = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Int>>()
    private val missingHighlightTrayStrikes = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val missingHighlightItemStrikes = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private enum class MetricKind(val label: String) {
        FOLLOWERS("followers"),
        FOLLOWING("following")
    }

    private fun stabilizeMetricCount(
        key: String,
        oldVal: Long,
        newVal: Long,
        kind: MetricKind,
        username: String
    ): Long {
        if (oldVal <= 0L || newVal == oldVal) {
            pendingMetricConfirmMap.remove(key)
            return newVal
        }
        val delta = kotlin.math.abs(newVal - oldVal)
        val requiredConfirms = when (kind) {
            MetricKind.FOLLOWERS -> when {
                newVal <= 0L || (oldVal >= 100L && newVal * 2L < oldVal) -> 3
                oldVal >= 100L && ((delta >= 25L && delta * 100L >= oldVal * 5L) || delta >= 150L) -> 2
                else -> 0
            }
            MetricKind.FOLLOWING -> when {
                (newVal <= 0L && oldVal >= 5L) || (oldVal >= 10L && newVal * 2L < oldVal) -> 3
                oldVal >= 20L && delta >= 20L -> 2
                else -> 0
            }
        }
        if (requiredConfirms <= 0) {
            pendingMetricConfirmMap.remove(key)
            return newVal
        }
        val prev = pendingMetricConfirmMap[key]
        val matchesPrev = prev != null && run {
            val prevCand = prev.first
            if (newVal == 0L && prevCand == 0L) true
            else {
                val sameDir = (prevCand - oldVal).compareTo(0L) == (newVal - oldVal).compareTo(0L)
                val tol = maxOf((kotlin.math.abs(prevCand) * 15L) / 100L, 20L)
                sameDir && kotlin.math.abs(newVal - prevCand) <= tol
            }
        }
        val hits = if (prev != null && matchesPrev) (prev.second + 1) else 1
        return if (hits >= requiredConfirms) {
            pendingMetricConfirmMap.remove(key)
            newVal
        } else {
            pendingMetricConfirmMap[key] = newVal to hits
            AppLogger.i(
                "ProfileInspector",
                "Metric guard(@$username) ${kind.label}: $oldVal -> $newVal held ($hits/$requiredConfirms)"
            )
            oldVal
        }
    }

    private fun normalizeMediaId(id: String): String = id.substringBefore("_").trim()

    private fun buildRepostSubtitleMeta(authorUsername: String, caption: String?): String? {
        val author = authorUsername.trim().takeIf { it.isNotBlank() }?.let { "@$it" }
        val snippet = caption?.replace("\n", " ")?.trim()?.take(70)?.takeIf { it.isNotBlank() }
        return listOfNotNull(author, snippet).joinToString(" · ").takeIf { it.isNotBlank() }
    }

    private fun getSettingsManager(): AppSettingsManager {
        return (context.applicationContext as? InstaLoggerApp)?.settingsManager
            ?: AppSettingsManager.getInstance(context)
    }

    private suspend fun dispatchAlert(
        targetUsername: String,
        eventType: String,
        title: String,
        message: String,
        timestamp: Long,
        mediaThumbnailPath: String? = null,
        mediaType: String? = null,
        refId: String? = null,
        subtitleMeta: String? = null
    ) {
        val app = context.applicationContext as? InstaLoggerApp
        val settings = app?.settingsManager

        // Deduplication guard (allows distinct items with different refId within the same scan)
        val latestNotif = database.notificationDao().getLatestNotificationForEvent(targetUsername, eventType)
        if (latestNotif != null &&
            latestNotif.message == message &&
            latestNotif.refId == refId &&
            (timestamp - latestNotif.timestamp) < 60_000L
        ) {
            return
        }

        var notifId = timestamp

        if (settings == null || settings.isInAppNotificationAllowed(eventType, targetUsername)) {
            notifId = database.notificationDao().insertNotification(
                NotificationEntity(
                    targetId = targetUsername,
                    username = targetUsername,
                    eventType = eventType,
                    title = title,
                    message = message,
                    timestamp = timestamp,
                    mediaThumbnailPath = mediaThumbnailPath,
                    mediaType = mediaType,
                    refId = refId,
                    subtitleMeta = subtitleMeta
                )
            )
        }

        InstaLoggerForegroundService.instance?.showAlertNotification(
            id = notifId,
            title = title,
            message = message,
            eventType = eventType,
            targetUsername = targetUsername,
            mediaThumbnailPath = mediaThumbnailPath,
            refId = refId
        )
        onAlertNotification(title, message)
    }

    suspend fun inspectTarget(username: String): Result<TargetEntity> {
        val cleanUser = username.trim().trimStart('@').lowercase()

        // Fast-path guard: Abort immediately if target has been deleted
        if (isTargetDeleted(cleanUser)) {
            return Result.failure(Exception("Target was deleted"))
        }

        val deferred = inFlightInspections.computeIfAbsent(cleanUser) {
            appBackgroundScope.async {
                try {
                    inspectTargetInternal(cleanUser)
                } finally {
                    inFlightInspections.remove(cleanUser)
                }
            }
        }
        return deferred.await()
    }

    private suspend fun inspectTargetInternal(cleanUser: String): Result<TargetEntity> = withContext(Dispatchers.IO) {
        val targetMutex = inspectionLocks.computeIfAbsent(cleanUser) { Mutex() }
        targetMutex.lock()

        try {
            val targetDao = database.targetDao()
            val changeLogDao = database.changeLogDao()
            val avatarHistoryDao = database.avatarHistoryDao()
            val notificationDao = database.notificationDao()
            val preExisting = targetDao.getTarget(cleanUser)
            val profileGatewayPolicy = preExisting?.apiGatewayPolicy

        // 1. Live Instagram inspection (respects per-account sessionPolicy: AUTO | USE_SESSION | NO_SESSION)
        val cookie = resolveEffectiveCookie(preExisting)
        var directSnapshot: InstagramProfileSnapshot? = null
        val engineResult = instagramEngine.fetchProfile(cleanUser, cookie, profileGatewayPolicy = profileGatewayPolicy)
        if (engineResult.isSuccess) {
            directSnapshot = engineResult.getOrNull()
        } else if (engineResult.exceptionOrNull() is ProfileNotFoundException) {
            val nf = engineResult.exceptionOrNull() as ProfileNotFoundException
            AppLogger.w("ProfileInspector", "inspectTarget(@$cleanUser) NOT_FOUND: ${nf.message}")
            return@withContext Result.failure(nf)
        }

        // 2. Local daemon snapshot at http://127.0.0.1:3000
        val daemonSnapshot = fetchFromLocalDaemon(cleanUser)

        val rawSnapshot = if (directSnapshot != null && (directSnapshot.followersCount > 0 || daemonSnapshot == null)) {
            if (daemonSnapshot != null) {
                directSnapshot.copy(
                    instagramId = directSnapshot.instagramId ?: daemonSnapshot.instagramId,
                    profilePicUrl = daemonSnapshot.profilePicUrl ?: directSnapshot.profilePicUrl
                )
            } else {
                directSnapshot
            }
        } else if (daemonSnapshot != null) {
            if (directSnapshot != null) {
                daemonSnapshot.copy(
                    followersCount = if (directSnapshot.followersCount > 0) directSnapshot.followersCount else daemonSnapshot.followersCount,
                    followingCount = if (directSnapshot.followingCount > 0) directSnapshot.followingCount else daemonSnapshot.followingCount,
                    mediaCount = if (directSnapshot.mediaCount > 0) directSnapshot.mediaCount else daemonSnapshot.mediaCount,
                    latestStoryAt = if (directSnapshot.latestStoryAt > 0L) directSnapshot.latestStoryAt else daemonSnapshot.latestStoryAt
                )
            } else {
                daemonSnapshot
            }
        } else {
            val reason = engineResult.exceptionOrNull()?.message
                ?: LanguageManager.getString(context, R.string.error_profile_fetch_failed)
            AppLogger.e("ProfileInspector", "inspectTarget(@$cleanUser) FAILED: $reason")
            return@withContext Result.failure(engineResult.exceptionOrNull() ?: Exception(reason))
        }

        if (!InstagramEngine.isPlausibleProfileSnapshot(rawSnapshot)) {
            val reason = LanguageManager.getString(context, R.string.error_profile_not_found, cleanUser)
            AppLogger.w("ProfileInspector", "inspectTarget(@$cleanUser) REJECTED implausible/empty profile snapshot")
            return@withContext Result.failure(ProfileNotFoundException(cleanUser, reason))
        }

        val existing = preExisting ?: targetDao.getTarget(cleanUser)
        val snapshot = if (existing != null) {
            val stabilizedFollowers = stabilizeMetricCount(
                key = "$cleanUser:followers",
                oldVal = existing.followersCount,
                newVal = rawSnapshot.followersCount,
                kind = MetricKind.FOLLOWERS,
                username = cleanUser
            )
            val stabilizedFollowing = stabilizeMetricCount(
                key = "$cleanUser:following",
                oldVal = existing.followingCount,
                newVal = rawSnapshot.followingCount,
                kind = MetricKind.FOLLOWING,
                username = cleanUser
            )
            rawSnapshot.copy(
                followersCount = stabilizedFollowers,
                followingCount = stabilizedFollowing
            )
        } else {
            rawSnapshot
        }
        val now = System.currentTimeMillis()
        val vaultManager = VaultStorageManager.getInstance(context)
        var localAvatarPath = existing?.localAvatarPath
        var currentAvatarHash = existing?.avatarHash

        // Verify both internal Vault avatar AND localAvatarPath actually exist & decrypt cleanly
        val existingInternalVault = ArchiveDirectoryManager.getInternalAvatar(context, cleanUser)
        val hasValidInternalAvatar = existingInternalVault != null && vaultManager.readEncryptedFile(existingInternalVault) != null
        if (!hasValidInternalAvatar) {
            localAvatarPath = null
            currentAvatarHash = null
        } else if (localAvatarPath != null) {
            val fileCheck = File(localAvatarPath)
            if (!fileCheck.exists() || fileCheck.length() == 0L) {
                localAvatarPath = existingInternalVault!!.absolutePath
            }
        }

        // If existing record has local file but no stored hash, compute it lazily
        if (currentAvatarHash == null && localAvatarPath != null) {
            currentAvatarHash = computeFileSha256(File(localAvatarPath))
        }

        // Check avatar change
        val avatarUrl = snapshot.profilePicUrl
        if (!avatarUrl.isNullOrBlank()) {
            if (avatarUrl.startsWith("/")) {
                val f = File(avatarUrl)
                if (f.exists() && f.length() > 0L) {
                    val internal = ArchiveDirectoryManager.copyToInternalAvatar(context, cleanUser, f)
                    localAvatarPath = internal?.absolutePath ?: f.absolutePath
                    currentAvatarHash = computeFileSha256(File(localAvatarPath))
                }
            } else if (!hasValidInternalAvatar ||
                localAvatarPath == null ||
                currentAvatarHash == null ||
                extractAvatarAssetKey(avatarUrl) != extractAvatarAssetKey(existing?.avatarUrl)
            ) {
                AppLogger.i("ProfileInspector", "Downloading avatar for @$cleanUser (hasValidVault=$hasValidInternalAvatar)")
                val tempFile = downloadAvatarToTemp(cleanUser, avatarUrl)
                if (tempFile != null) {
                    val validated = com.instalogger.app.engine.media.MediaFileValidator.validateAndHash(tempFile)
                    if (validated == null || validated.isVideo) {
                        AppLogger.w("ProfileInspector", "Avatar validation rejected for @$cleanUser (non-image or empty response)")
                        tempFile.delete()
                    } else {
                        val plainBytes = try { tempFile.readBytes() } catch (_: Exception) { null }
                        val newHash = validated.sha256
                        val newDHash = computePerceptualDHash(tempFile)
                        tempFile.delete()

                        if (plainBytes != null && plainBytes.isNotEmpty()) {
                            val existingAvatars = avatarHistoryDao.getAvatarsListForTarget(cleanUser)
                            val isExactDup = (currentAvatarHash != null && newHash == currentAvatarHash) ||
                                (newHash.isNotBlank() && existingAvatars.any { it.fileHash == newHash })
                            val isVisualDup = newDHash != null && (
                                (localAvatarPath != null && isVisuallyDuplicateAvatar(newDHash, File(localAvatarPath))) ||
                                    existingAvatars.any { isVisuallyDuplicateAvatar(newDHash, File(it.localPath)) }
                                )
                            val isDuplicateAvatar = hasValidInternalAvatar && (isExactDup || isVisualDup)

                            if (isDuplicateAvatar && localAvatarPath != null && File(localAvatarPath).exists()) {
                                AppLogger.d("ProfileInspector", "Avatar for @$cleanUser unchanged (hash/dHash match)")
                            } else {
                                // Genuinely NEW or healed avatar -> encrypt directly into internal hardware Vault FIRST
                                val dateFormat = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
                                val timestamp = dateFormat.format(Date(now))
                                val fileName = "avatar_${timestamp}.jpg"

                                val vaultCurrent = vaultManager.saveEncryptedFile(cleanUser, "profile", "avatar_current.jpg", plainBytes)
                                val vaultHistory = vaultManager.saveEncryptedFile(cleanUser, "profile", fileName, plainBytes)

                                val oldPath = localAvatarPath
                                localAvatarPath = vaultHistory.absolutePath
                                val oldHash = currentAvatarHash
                                currentAvatarHash = newHash

                                AppLogger.i("ProfileInspector", "Avatar saved to Vault for @$cleanUser (${plainBytes.size} B -> ${vaultCurrent.name})")

                                avatarHistoryDao.insertAvatar(
                                    AvatarHistoryEntity(
                                        username = cleanUser,
                                        localPath = vaultHistory.absolutePath,
                                        archivedAt = now,
                                        fileSize = plainBytes.size.toLong(),
                                        fileHash = newHash
                                    )
                                )

                                if (existing != null && oldPath != null && oldHash != null && newHash != oldHash) {
                                    val title = LanguageManager.getString(context, R.string.notif_avatar_changed_title, cleanUser)
                                    val desc = LanguageManager.getString(context, R.string.notif_avatar_changed_desc)
                                    changeLogDao.insertLog(
                                        ChangeLogEntity(
                                            targetUsername = cleanUser,
                                            eventType = "avatar_change",
                                            title = title,
                                            oldValue = oldHash,
                                            newValue = newHash,
                                            oldAvatarPath = oldPath,
                                            newAvatarPath = vaultHistory.absolutePath,
                                            timestamp = now,
                                            mediaThumbnailPath = vaultHistory.absolutePath,
                                            mediaType = "avatar",
                                            refId = newHash
                                        )
                                    )
                                    dispatchAlert(
                                        targetUsername = cleanUser,
                                        eventType = "avatar_change",
                                        title = title,
                                        message = desc,
                                        timestamp = now,
                                        mediaThumbnailPath = vaultHistory.absolutePath,
                                        mediaType = "avatar",
                                        refId = newHash
                                    )
                                }
                            }
                        }
                    }
                } else {
                    AppLogger.w("ProfileInspector", "Avatar temp download returned null for @$cleanUser")
                }
            }
        }

        // Also import existing archives if available on disk and deduplicate
        importLocalArchives(cleanUser, snapshot.instagramId)
        deduplicateAvatars(cleanUser)
        importLocalPostsAndHighlights(cleanUser, snapshot.instagramId)
        fetchMediaFromLocalDaemon(cleanUser, snapshot.instagramId)

        // 2. Check privacy change
        val wasPrivateToPublic = (existing != null && existing.isPrivate && !snapshot.isPrivate)
        if (existing != null && existing.isPrivate != snapshot.isPrivate) {
            val oldVal = if (existing.isPrivate) LanguageManager.getString(context, R.string.notif_privacy_private) else LanguageManager.getString(context, R.string.notif_privacy_public)
            val newVal = if (snapshot.isPrivate) LanguageManager.getString(context, R.string.notif_privacy_private) else LanguageManager.getString(context, R.string.notif_privacy_public)
            val latestLog = changeLogDao.getLatestLogForEvent(cleanUser, "privacy_change")
            if (latestLog?.newValue != newVal) {
                val title = LanguageManager.getString(context, R.string.notif_privacy_changed_title, cleanUser)
                val desc = LanguageManager.getString(context, R.string.notif_privacy_changed_desc, newVal)
                changeLogDao.insertLog(
                    ChangeLogEntity(
                        targetUsername = cleanUser,
                        eventType = "privacy_change",
                        title = title,
                        oldValue = oldVal,
                        newValue = newVal,
                        timestamp = now
                    )
                )
                dispatchAlert(
                    targetUsername = cleanUser,
                    eventType = "privacy_change",
                    title = title,
                    message = desc,
                    timestamp = now
                )
            }
        }

        // 3. Check post count change (only emit generic post_count_change when profile is strictly private & inaccessible;
        // for accessible profiles, persistAndEnqueuePostPage & markAndNotifyConfirmedDeletedPost emit rich post_added / post_vanished alerts with thumbnails & media type).
        val isInaccessiblePrivate = snapshot.isPrivate && (cookie.isNullOrBlank() || !snapshot.followedByViewer)
        val hasTrustworthyProfileMetrics = snapshot.mediaCount > 0L ||
            snapshot.followersCount > 0L ||
            snapshot.followingCount > 0L
        val postCountDropped = existing != null &&
            existing.mediaCount > 0L &&
            hasTrustworthyProfileMetrics &&
            snapshot.mediaCount < existing.mediaCount
        var keepPreviousMediaCountForFlicker = false

        if (existing != null && hasTrustworthyProfileMetrics && existing.mediaCount != snapshot.mediaCount) {
            if (snapshot.mediaCount > existing.mediaCount) {
                pendingPostCountDropMap.remove(cleanUser)
                if (isInaccessiblePrivate) {
                    val latestLog = changeLogDao.getLatestLogForEvent(cleanUser, "post_count_change")
                    if (latestLog?.newValue != snapshot.mediaCount.toString()) {
                        val diff = snapshot.mediaCount - existing.mediaCount
                        val sign = "+$diff"
                        val title = LanguageManager.getString(context, R.string.notif_posts_changed_title, cleanUser, sign)
                        val desc = LanguageManager.getString(context, R.string.notif_posts_changed_desc, existing.mediaCount.toString(), snapshot.mediaCount.toString(), sign)
                        changeLogDao.insertLog(
                            ChangeLogEntity(
                                targetUsername = cleanUser,
                                eventType = "post_count_change",
                                title = title,
                                oldValue = existing.mediaCount.toString(),
                                newValue = snapshot.mediaCount.toString(),
                                timestamp = now
                            )
                        )
                        dispatchAlert(
                            targetUsername = cleanUser,
                            eventType = "post_count_change",
                            title = title,
                            message = desc,
                            timestamp = now
                        )
                    }
                }
            } else if (postCountDropped) {
                val prevPendingDrop = pendingPostCountDropMap[cleanUser]
                if (prevPendingDrop != null && snapshot.mediaCount <= prevPendingDrop) {
                    pendingPostCountDropMap.remove(cleanUser)
                    if (isInaccessiblePrivate) {
                        val latestLog = changeLogDao.getLatestLogForEvent(cleanUser, "post_count_change")
                        if (latestLog?.newValue != snapshot.mediaCount.toString()) {
                            val diff = snapshot.mediaCount - existing.mediaCount
                            val sign = "$diff"
                            val title = LanguageManager.getString(context, R.string.notif_posts_changed_title, cleanUser, sign)
                            val desc = LanguageManager.getString(context, R.string.notif_posts_changed_desc, existing.mediaCount.toString(), snapshot.mediaCount.toString(), sign)
                            changeLogDao.insertLog(
                                ChangeLogEntity(
                                    targetUsername = cleanUser,
                                    eventType = "post_count_change",
                                    title = title,
                                    oldValue = existing.mediaCount.toString(),
                                    newValue = snapshot.mediaCount.toString(),
                                    timestamp = now
                                )
                            )
                            dispatchAlert(
                                targetUsername = cleanUser,
                                eventType = "post_count_change",
                                title = title,
                                message = desc,
                                timestamp = now
                            )
                        }
                    }
                } else {
                    pendingPostCountDropMap[cleanUser] = snapshot.mediaCount
                    keepPreviousMediaCountForFlicker = true
                    AppLogger.d(
                        "ProfileInspector",
                        "Post count drop flicker guard(@$cleanUser): ${existing.mediaCount} -> ${snapshot.mediaCount}; awaiting confirmation or direct post verification"
                    )
                }
            }
        } else if (existing != null && snapshot.mediaCount >= existing.mediaCount) {
            pendingPostCountDropMap.remove(cleanUser)
        }

        // 4. Check biography change (including bio cleared when profile metrics are trustworthy and source provides bio)
        val bioChanged = snapshot.biographyAvailable &&
            existing != null &&
            existing.biography != snapshot.biography &&
            (snapshot.biography.isNotBlank() || (existing.biography.isNotBlank() && hasTrustworthyProfileMetrics))
        if (bioChanged) {
            val latestLog = changeLogDao.getLatestLogForEvent(cleanUser, "bio_change")
            if (latestLog?.newValue != snapshot.biography) {
                val title = LanguageManager.getString(context, R.string.notif_bio_changed_title, cleanUser)
                val desc = if (snapshot.biography.isNotBlank()) {
                    snapshot.biography.take(120)
                } else {
                    "—"
                }
                changeLogDao.insertLog(
                    ChangeLogEntity(
                        targetUsername = cleanUser,
                        eventType = "bio_change",
                        title = title,
                        oldValue = existing.biography,
                        newValue = snapshot.biography,
                        timestamp = now
                    )
                )
                dispatchAlert(
                    targetUsername = cleanUser,
                    eventType = "bio_change",
                    title = title,
                    message = desc,
                    timestamp = now,
                    mediaThumbnailPath = localAvatarPath
                )
            }
        }

        // Check followers count change via FollowerPoolEngine
        val settingsManager = (context.applicationContext as? InstaLoggerApp)?.settingsManager
            ?: AppSettingsManager.getInstance(context)
        val followerPolicy = settingsManager.resolvePoolPolicy(existing, isFollowing = false)
        var nextFollowerPoolState = existing?.followerPoolState() ?: PoolMetricState(
            baseline = snapshot.followersCount,
            startedAt = now
        )
        var keepPreviousFollowerCountForFlicker = false

        if (existing != null && existing.followersCount > 0 && snapshot.followersCount > 0) {
            val shouldEvaluateFollowers = existing.followersCount != snapshot.followersCount ||
                (followerPolicy.mode != FollowerPoolMode.OFF && followerPolicy.digestWindowMinutes > 0 &&
                    nextFollowerPoolState.baseline > 0L && nextFollowerPoolState.baseline != snapshot.followersCount)
            if (shouldEvaluateFollowers) {
                val eval = FollowerPoolEngine.evaluateChange(
                    state = nextFollowerPoolState,
                    previousCount = existing.followersCount,
                    newCount = snapshot.followersCount,
                    policy = followerPolicy,
                    nowMs = now
                )
                nextFollowerPoolState = eval.updatedState
                if (eval.action == PoolAction.SUPPRESSED_FLICKER && followerPolicy.mode == FollowerPoolMode.OFF) {
                    keepPreviousFollowerCountForFlicker = true
                }

                when (eval.action) {
                    PoolAction.INSTANT_ALERT -> {
                        val latestLog = changeLogDao.getLatestLogForEvent(cleanUser, "followers_change")
                        if (latestLog?.newValue != snapshot.followersCount.toString()) {
                            val sign = if (eval.netDelta > 0) "+${eval.netDelta}" else "${eval.netDelta}"
                            val title = LanguageManager.getString(context, R.string.notif_followers_changed_title, cleanUser, sign)
                            val desc = LanguageManager.getString(context, R.string.notif_followers_changed_desc, eval.baselineCount, eval.newCount, sign)
                            changeLogDao.insertLog(
                                ChangeLogEntity(
                                    targetUsername = cleanUser,
                                    eventType = "followers_change",
                                    title = title,
                                    oldValue = eval.baselineCount.toString(),
                                    newValue = eval.newCount.toString(),
                                    timestamp = now
                                )
                            )
                            dispatchAlert(cleanUser, "followers_change", title, desc, now)
                        }
                    }
                    PoolAction.FLUSH_THRESHOLD -> {
                        val sign = if (eval.netDelta > 0) "+${eval.netDelta}" else "${eval.netDelta}"
                        val title = LanguageManager.getString(context, R.string.notif_pool_flush_title, cleanUser, sign)
                        val desc = LanguageManager.getString(
                            context,
                            R.string.notif_pool_flush_desc,
                            eval.baselineCount,
                            eval.newCount,
                            sign,
                            eval.grossGain,
                            eval.grossLoss
                        )
                        changeLogDao.insertLog(
                            ChangeLogEntity(
                                targetUsername = cleanUser,
                                eventType = "follower_pool_flush",
                                title = title,
                                oldValue = eval.baselineCount.toString(),
                                newValue = eval.newCount.toString(),
                                timestamp = now
                            )
                        )
                        dispatchAlert(cleanUser, "follower_pool_flush", title, desc, now)
                    }
                    PoolAction.FLUSH_DIGEST -> {
                        val sign = if (eval.netDelta > 0) "+${eval.netDelta}" else "${eval.netDelta}"
                        val title = LanguageManager.getString(context, R.string.notif_pool_digest_title, cleanUser, sign)
                        val desc = LanguageManager.getString(
                            context,
                            R.string.notif_pool_flush_desc,
                            eval.baselineCount,
                            eval.newCount,
                            sign,
                            eval.grossGain,
                            eval.grossLoss
                        )
                        changeLogDao.insertLog(
                            ChangeLogEntity(
                                targetUsername = cleanUser,
                                eventType = "follower_pool_flush",
                                title = title,
                                oldValue = eval.baselineCount.toString(),
                                newValue = eval.newCount.toString(),
                                timestamp = now
                            )
                        )
                        dispatchAlert(cleanUser, "follower_pool_flush", title, desc, now)
                    }
                    PoolAction.FLUSH_SPIKE -> {
                        val sign = if (eval.netDelta > 0) "+${eval.netDelta}" else "${eval.netDelta}"
                        val title = LanguageManager.getString(context, R.string.notif_pool_spike_title, cleanUser, sign)
                        val desc = LanguageManager.getString(
                            context,
                            R.string.notif_pool_flush_desc,
                            eval.baselineCount,
                            eval.newCount,
                            sign,
                            eval.grossGain,
                            eval.grossLoss
                        )
                        changeLogDao.insertLog(
                            ChangeLogEntity(
                                targetUsername = cleanUser,
                                eventType = "follower_spike",
                                title = title,
                                oldValue = eval.baselineCount.toString(),
                                newValue = eval.newCount.toString(),
                                timestamp = now
                            )
                        )
                        dispatchAlert(cleanUser, "follower_spike", title, desc, now)
                    }
                    PoolAction.ACCUMULATE, PoolAction.SUPPRESSED_COOLDOWN -> {
                        if (eval.shouldWriteAuditLog && eval.tickDelta != 0L) {
                            val sign = if (eval.tickDelta > 0) "+${eval.tickDelta}" else "${eval.tickDelta}"
                            val title = LanguageManager.getString(context, R.string.notif_followers_changed_title, cleanUser, sign)
                            changeLogDao.insertLog(
                                ChangeLogEntity(
                                    targetUsername = cleanUser,
                                    eventType = "followers_change",
                                    title = title,
                                    oldValue = existing.followersCount.toString(),
                                    newValue = snapshot.followersCount.toString(),
                                    timestamp = now
                                )
                            )
                        }
                    }
                    PoolAction.NONE, PoolAction.SUPPRESSED_FLICKER -> Unit
                }
            }
        } else if (nextFollowerPoolState.baseline <= 0L && snapshot.followersCount > 0L) {
            nextFollowerPoolState = nextFollowerPoolState.copy(baseline = snapshot.followersCount, startedAt = now)
        }

        // Check following count change
        val followingPolicy = settingsManager.resolvePoolPolicy(existing, isFollowing = true)
        var nextFollowingPoolState = existing?.followingPoolState() ?: PoolMetricState(
            baseline = snapshot.followingCount,
            startedAt = now
        )
        var keepPreviousFollowingCountForFlicker = false

        if (existing != null && existing.followingCount > 0 && snapshot.followingCount > 0) {
            val shouldEvaluateFollowing = existing.followingCount != snapshot.followingCount ||
                (followingPolicy.mode != FollowerPoolMode.OFF && followingPolicy.digestWindowMinutes > 0 &&
                    nextFollowingPoolState.baseline > 0L && nextFollowingPoolState.baseline != snapshot.followingCount)
            if (shouldEvaluateFollowing) {
                val eval = FollowerPoolEngine.evaluateChange(
                    state = nextFollowingPoolState,
                    previousCount = existing.followingCount,
                    newCount = snapshot.followingCount,
                    policy = followingPolicy,
                    nowMs = now
                )
                nextFollowingPoolState = eval.updatedState
                if (eval.action == PoolAction.SUPPRESSED_FLICKER && followingPolicy.mode == FollowerPoolMode.OFF) {
                    keepPreviousFollowingCountForFlicker = true
                }
                when (eval.action) {
                    PoolAction.INSTANT_ALERT -> {
                        val latestLog = changeLogDao.getLatestLogForEvent(cleanUser, "following_change")
                        if (latestLog?.newValue != snapshot.followingCount.toString()) {
                            val sign = if (eval.netDelta > 0) "+${eval.netDelta}" else "${eval.netDelta}"
                            val title = LanguageManager.getString(context, R.string.notif_following_changed_title, cleanUser, sign)
                            val desc = LanguageManager.getString(context, R.string.notif_following_changed_desc, eval.baselineCount, eval.newCount, sign)
                            changeLogDao.insertLog(
                                ChangeLogEntity(
                                    targetUsername = cleanUser,
                                    eventType = "following_change",
                                    title = title,
                                    oldValue = eval.baselineCount.toString(),
                                    newValue = eval.newCount.toString(),
                                    timestamp = now
                                )
                            )
                            dispatchAlert(cleanUser, "following_change", title, desc, now)
                        }
                    }
                    PoolAction.FLUSH_THRESHOLD, PoolAction.FLUSH_DIGEST, PoolAction.FLUSH_SPIKE -> {
                        val sign = if (eval.netDelta > 0) "+${eval.netDelta}" else "${eval.netDelta}"
                        val title = LanguageManager.getString(context, R.string.notif_following_changed_title, cleanUser, sign)
                        val desc = LanguageManager.getString(context, R.string.notif_following_changed_desc, eval.baselineCount, eval.newCount, sign)
                        changeLogDao.insertLog(
                            ChangeLogEntity(
                                targetUsername = cleanUser,
                                eventType = "following_pool_flush",
                                title = title,
                                oldValue = eval.baselineCount.toString(),
                                newValue = eval.newCount.toString(),
                                timestamp = now
                            )
                        )
                        dispatchAlert(cleanUser, "following_pool_flush", title, desc, now)
                    }
                    PoolAction.ACCUMULATE, PoolAction.SUPPRESSED_COOLDOWN -> {
                        if (eval.shouldWriteAuditLog && eval.tickDelta != 0L) {
                            val sign = if (eval.tickDelta > 0) "+${eval.tickDelta}" else "${eval.tickDelta}"
                            val title = LanguageManager.getString(context, R.string.notif_following_changed_title, cleanUser, sign)
                            changeLogDao.insertLog(
                                ChangeLogEntity(
                                    targetUsername = cleanUser,
                                    eventType = "following_change",
                                    title = title,
                                    oldValue = existing.followingCount.toString(),
                                    newValue = snapshot.followingCount.toString(),
                                    timestamp = now
                                )
                            )
                        }
                    }
                    PoolAction.NONE, PoolAction.SUPPRESSED_FLICKER -> Unit
                }
            }
        } else if (nextFollowingPoolState.baseline <= 0L && snapshot.followingCount > 0L) {
            nextFollowingPoolState = nextFollowingPoolState.copy(baseline = snapshot.followingCount, startedAt = now)
        }

        // 7. Check active 24-hour story update (only emit generic story_posted for inaccessible private accounts;
        // accessible profiles emit rich per-story story_added cards with thumbnails in syncAndArchiveActiveStoriesInternal).
        // Preserve active latestStoryAt when profile tier (e.g. Cloud API /userInfo) does not return latest_reel_media!
        val normalizedSnapStoryAt = TimestampNormalizer.toEpochMillis(snapshot.latestStoryAt, fallbackMs = 0L)
        val existingLatestStoryAt = TimestampNormalizer.toEpochMillis(existing?.latestStoryAt ?: 0L, fallbackMs = 0L)
        val storyWindowMs = 24L * 60L * 60L * 1000L
        val existingStillActive = existingLatestStoryAt > 0L && (now - existingLatestStoryAt) in (-5L * 60_000L) until storyWindowMs
        val resolvedLatestStoryAt = when {
            normalizedSnapStoryAt > 0L -> maxOf(normalizedSnapStoryAt, if (existingStillActive) existingLatestStoryAt else 0L)
            existingStillActive -> existingLatestStoryAt
            else -> {
                val latestArchived = database.highlightDao()
                    .getArchivedStoriesListForUser(cleanUser)
                    .asSequence()
                    .filter { !it.isVanished }
                    .map { TimestampNormalizer.toEpochMillis(it.takenAt, fallbackMs = 0L) }
                    .maxOrNull() ?: 0L
                if (latestArchived > 0L && (now - latestArchived) in (-5L * 60_000L) until storyWindowMs) latestArchived else 0L
            }
        }
        if (isInaccessiblePrivate && existing != null && resolvedLatestStoryAt > 0L && resolvedLatestStoryAt > existing.latestStoryAt) {
            val latestLog = changeLogDao.getLatestLogForEvent(cleanUser, "story_posted")
            if (latestLog?.newValue != resolvedLatestStoryAt.toString()) {
                val title = LanguageManager.getString(context, R.string.notif_story_posted_title, cleanUser)
                val desc = LanguageManager.getString(context, R.string.notif_story_posted_desc)
                changeLogDao.insertLog(
                    ChangeLogEntity(
                        targetUsername = cleanUser,
                        eventType = "story_posted",
                        title = title,
                        oldValue = if (existing.latestStoryAt > 0L) existing.latestStoryAt.toString() else null,
                        newValue = resolvedLatestStoryAt.toString(),
                        timestamp = now
                    )
                )
                dispatchAlert(
                    targetUsername = cleanUser,
                    eventType = "story_posted",
                    title = title,
                    message = desc,
                    timestamp = now,
                    mediaType = "story_image"
                )
            }
        }

        // Resolve local avatar path if still null
        if (localAvatarPath == null) {
            localAvatarPath = findExistingLocalAvatar(cleanUser, snapshot.instagramId)
        }

        val freshInDb = targetDao.getTarget(cleanUser) ?: existing
        val resolvedTurbo = freshInDb?.isTurbo ?: existing?.isTurbo ?: false
        val resolvedActive = freshInDb?.isActive ?: existing?.isActive ?: true
        val resolvedInterval = freshInDb?.checkIntervalSeconds ?: existing?.checkIntervalSeconds ?: 60

        val localPostsCount = database.postDao().getActivePostsCountForUser(cleanUser).toLong()
        val histFollowers = if (snapshot.followersCount > 0) snapshot.followersCount else (freshInDb?.followersCount ?: existing?.followersCount ?: 0L)
        val histFollowing = if (snapshot.followingCount > 0) snapshot.followingCount else (freshInDb?.followingCount ?: existing?.followingCount ?: 0L)
        val resolvedMediaCount = when {
            keepPreviousMediaCountForFlicker && existing != null -> existing.mediaCount
            snapshot.mediaCount > 0L -> snapshot.mediaCount
            hasTrustworthyProfileMetrics && snapshot.mediaCount == 0L -> 0L
            localPostsCount > 0L -> localPostsCount
            (freshInDb?.mediaCount ?: 0L) > 0L -> freshInDb!!.mediaCount
            (existing?.mediaCount ?: 0L) > 0L -> existing!!.mediaCount
            else -> 0L
        }

        if (histFollowers > 0 || histFollowing > 0) {
            database.followerHistoryDao().insertHistory(
                FollowerHistoryEntity(
                    targetUsername = cleanUser,
                    followersCount = histFollowers,
                    followingCount = histFollowing,
                    mediaCount = resolvedMediaCount,
                    timestamp = now
                )
            )
        }

        val newProfileHash = computeProfileStateHash(
            username = cleanUser,
            fullName = snapshot.fullName,
            biography = snapshot.biography,
            isPrivate = snapshot.isPrivate,
            followersCount = snapshot.followersCount,
            followingCount = snapshot.followingCount,
            mediaCount = resolvedMediaCount,
            avatarHash = currentAvatarHash
        )

        val storedFollowersCount = if (keepPreviousFollowerCountForFlicker && existing != null) {
            existing.followersCount
        } else if (snapshot.followersCount > 0) {
            snapshot.followersCount
        } else {
            freshInDb?.followersCount ?: existing?.followersCount ?: 0L
        }
        val storedFollowingCount = if (keepPreviousFollowingCountForFlicker && existing != null) {
            existing.followingCount
        } else if (snapshot.followingCount > 0) {
            snapshot.followingCount
        } else {
            freshInDb?.followingCount ?: existing?.followingCount ?: 0L
        }

        val updatedTarget = TargetEntity(
            username = cleanUser,
            instagramId = snapshot.instagramId ?: freshInDb?.instagramId ?: existing?.instagramId,
            fullName = if (snapshot.fullName.isNotBlank()) snapshot.fullName else (freshInDb?.fullName ?: existing?.fullName ?: ""),
            biography = if (snapshot.biographyAvailable && (snapshot.biography.isNotBlank() || hasTrustworthyProfileMetrics)) snapshot.biography else (freshInDb?.biography ?: existing?.biography ?: ""),
            isPrivate = snapshot.isPrivate,
            followersCount = storedFollowersCount,
            followingCount = storedFollowingCount,
            mediaCount = resolvedMediaCount,
            avatarUrl = snapshot.profilePicUrl ?: freshInDb?.avatarUrl ?: existing?.avatarUrl,
            localAvatarPath = localAvatarPath,
            avatarHash = currentAvatarHash ?: freshInDb?.avatarHash ?: existing?.avatarHash,
            profileHash = newProfileHash,
            isTurbo = resolvedTurbo,
            isActive = resolvedActive,
            checkIntervalSeconds = resolvedInterval,
            lastCheckedAt = now,
            lastStatusChangeAt = if (freshInDb != null && freshInDb.isPrivate != snapshot.isPrivate) now else (freshInDb?.lastStatusChangeAt ?: existing?.lastStatusChangeAt),
            createdAt = freshInDb?.createdAt ?: existing?.createdAt ?: now,
            latestStoryAt = resolvedLatestStoryAt,
            poolOverrideMode = freshInDb?.poolOverrideMode ?: existing?.poolOverrideMode ?: "GLOBAL",
            poolCustomThreshold = freshInDb?.poolCustomThreshold ?: existing?.poolCustomThreshold ?: 50L,
            poolCustomPercent = freshInDb?.poolCustomPercent ?: existing?.poolCustomPercent ?: 0.5,
            poolCustomDigestMinutes = freshInDb?.poolCustomDigestMinutes ?: existing?.poolCustomDigestMinutes ?: -1,
            poolCustomCooldownMinutes = freshInDb?.poolCustomCooldownMinutes ?: existing?.poolCustomCooldownMinutes ?: -1,
            poolApplyToFollowing = freshInDb?.poolApplyToFollowing ?: existing?.poolApplyToFollowing ?: -1,
            poolFollowerBaseline = if (nextFollowerPoolState.baseline > 0L) nextFollowerPoolState.baseline else storedFollowersCount,
            poolFollowerStartedAt = if (nextFollowerPoolState.startedAt > 0L) nextFollowerPoolState.startedAt else now,
            poolFollowerLastAlertAt = nextFollowerPoolState.lastAlertAt,
            poolFollowerGrossGain = nextFollowerPoolState.grossGain,
            poolFollowerGrossLoss = nextFollowerPoolState.grossLoss,
            poolFollowingBaseline = if (nextFollowingPoolState.baseline > 0L) nextFollowingPoolState.baseline else storedFollowingCount,
            poolFollowingStartedAt = if (nextFollowingPoolState.startedAt > 0L) nextFollowingPoolState.startedAt else now,
            poolFollowingLastAlertAt = nextFollowingPoolState.lastAlertAt,
            poolPendingFlickerCount = nextFollowerPoolState.pendingFlickerCount,
            sessionPolicy = freshInDb?.sessionPolicy ?: existing?.sessionPolicy ?: "AUTO",
            apiGatewayPolicy = freshInDb?.apiGatewayPolicy ?: existing?.apiGatewayPolicy ?: "GLOBAL",
            syncStories = freshInDb?.syncStories ?: existing?.syncStories ?: true,
            syncHighlights = freshInDb?.syncHighlights ?: existing?.syncHighlights ?: true,
            syncPosts = freshInDb?.syncPosts ?: existing?.syncPosts ?: true,
            syncReposts = freshInDb?.syncReposts ?: existing?.syncReposts ?: true,
            syncAudience = freshInDb?.syncAudience ?: existing?.syncAudience ?: true,
            storiesCheckIntervalMinutes = freshInDb?.storiesCheckIntervalMinutes ?: existing?.storiesCheckIntervalMinutes ?: 15,
            postsCheckIntervalMinutes = freshInDb?.postsCheckIntervalMinutes ?: existing?.postsCheckIntervalMinutes ?: 30,
            accountJoinedDate = freshInDb?.accountJoinedDate ?: existing?.accountJoinedDate,
            accountCountry = freshInDb?.accountCountry ?: existing?.accountCountry,
            isVerified = freshInDb?.isVerified ?: existing?.isVerified ?: false,
            accountAboutCheckedAt = freshInDb?.accountAboutCheckedAt ?: existing?.accountAboutCheckedAt ?: 0L
        )

        if (isTargetDeleted(cleanUser)) {
            return@withContext Result.failure(Exception("Target was deleted"))
        }

        // IMMEDIATE DATABASE COMMIT
        targetDao.insertTarget(updatedTarget)
        AppLogger.i(
            "ProfileInspector",
            "inspectTarget(@$cleanUser) OK: private=${updatedTarget.isPrivate} (wasP2P=$wasPrivateToPublic) followers=${updatedTarget.followersCount} following=${updatedTarget.followingCount} posts=${updatedTarget.mediaCount} interval=${updatedTarget.checkIntervalSeconds}s sess=${updatedTarget.sessionPolicy} api=${updatedTarget.apiGatewayPolicy}"
        )

        val isUnfollowedPrivate = snapshot.isPrivate && !snapshot.followedByViewer
        if (isUnfollowedPrivate) {
            unfollowedPrivateUntilMs[cleanUser] = now + UNFOLLOWED_PRIVATE_COOLDOWN_MS
        } else if (!snapshot.isPrivate || snapshot.followedByViewer || wasPrivateToPublic) {
            unfollowedPrivateUntilMs.remove(cleanUser)
        }

        if (wasPrivateToPublic) {
            AppLogger.i("ProfileInspector", "PRIVATE -> PUBLIC transition for @$cleanUser! Clearing cooldowns & caches to archive highlights, stories & posts immediately.")
            lastHighlightTrayCheckMs.remove(cleanUser)
            lastActiveStoriesCheckMs.remove(cleanUser)
            lastPostsSyncCheckMs.remove(cleanUser)
            lastRepostsCheckMs.remove(cleanUser)
            instagramEngine.clearProfileCaches(cleanUser)
        }

        // Check and archive followers & following lists in background (respects per-profile syncAudience & API policy)
        // Instagram strictly requires a linked session or Cloud API AUDIENCE to list followers/following.
        val targetId = snapshot.instagramId ?: existing?.instagramId
        val canFetchAudience = !cookie.isNullOrBlank() ||
            instagramEngine.isGatewayOperational(com.instalogger.app.engine.gateway.GatewayFeature.AUDIENCE, updatedTarget.apiGatewayPolicy)
        if (!targetId.isNullOrBlank() && !isUnfollowedPrivate && updatedTarget.syncAudience && canFetchAudience) {
            if (!cookie.isNullOrBlank() || wasPrivateToPublic || !snapshot.isPrivate) {
                val countsChanged = existing == null ||
                    storedFollowersCount != existing.followersCount ||
                    storedFollowingCount != existing.followingCount
                val lastFriendAt = lastFriendshipsCheckMs[cleanUser] ?: 0L
                val friendshipDue = wasPrivateToPublic || countsChanged || (now - lastFriendAt >= FRIENDSHIP_REFRESH_INTERVAL_MS)
                if (friendshipDue) {
                    lastFriendshipsCheckMs[cleanUser] = now
                    inspectFollowersList(cleanUser, targetId, cookie, now, storedFollowersCount, settingsManager.listCompletenessGuardEnabled.value, updatedTarget.apiGatewayPolicy)
                    inspectFollowingList(cleanUser, targetId, cookie, now, storedFollowingCount, settingsManager.listCompletenessGuardEnabled.value, updatedTarget.apiGatewayPolicy)
                }
            }
        }

        // 8. Auto archive highlights, active stories and posts (skip unfollowed private accounts)
        val storyGrew = existing != null && resolvedLatestStoryAt > 0L && resolvedLatestStoryAt > existing.latestStoryAt
        val postCountGrew = existing != null && resolvedMediaCount > existing.mediaCount
        if (!isUnfollowedPrivate && (!snapshot.isPrivate || !cookie.isNullOrBlank())) {
            archiveHighlightsAndPosts(
                username = cleanUser,
                targetId = targetId,
                cookie = cookie,
                wasPrivateToPublic = wasPrivateToPublic,
                isPrivate = snapshot.isPrivate,
                forceFullPagination = postCountDropped || postCountGrew || wasPrivateToPublic,
                postCountDropped = postCountDropped,
                storyGrew = storyGrew,
                followedByViewer = snapshot.followedByViewer
            )
            // 9. Privacy-aware background metadata-only Reposts auto-indexing (respects per-profile syncReposts)
            if (updatedTarget.syncReposts && settingsManager.repostsEnabled.value && settingsManager.repostsBackgroundIndexEnabled.value) {
                val lastRepostAt = lastRepostsCheckMs[cleanUser] ?: 0L
                val existingRepostsCount = database.repostDao().getTotalCountForUser(cleanUser)
                val intervalMs = settingsManager.repostsBackgroundIntervalMin.value.coerceIn(5, 180) * 60_000L
                val repostsDue = wasPrivateToPublic ||
                    existingRepostsCount == 0 ||
                    (now - lastRepostAt >= intervalMs)
                if (repostsDue) {
                    triggerBackgroundRepostSync(cleanUser, force = wasPrivateToPublic)
                }
            }
        } else {
            _postSyncState.value = _postSyncState.value + (cleanUser to PostSyncStatus.REQUIRES_SESSION)
            _repostSyncState.value = _repostSyncState.value + (cleanUser to PostSyncStatus.REQUIRES_SESSION)
        }

        Result.success(updatedTarget)
    } finally {
        targetMutex.unlock()
    }
}

    suspend fun updateDaemonTurbo(targetIdentifier: String, isTurbo: Boolean) = withContext(Dispatchers.IO) {
        val app = context.applicationContext as? InstaLoggerApp
        if (app?.settingsManager?.daemonSyncEnabled?.value != true) return@withContext
        val daemonUrl = app.settingsManager.daemonHostUrl.value.trim().trimEnd('/')
        try {
            val fastClient = httpClient.newBuilder()
                .connectTimeout(1, TimeUnit.SECONDS)
                .readTimeout(1, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder()
                .url("$daemonUrl/api/targets/$targetIdentifier/turbo")
                .post("{\"turbo\": $isTurbo}".toRequestBody("application/json".toMediaType()))
                .build()
            fastClient.newCall(request).execute().close()
        } catch (_: Exception) {
            // Daemon not reachable or endpoint failed
        }
    }

    private fun fetchFromLocalDaemon(username: String): InstagramProfileSnapshot? {
        val app = context.applicationContext as? InstaLoggerApp
        if (app?.settingsManager?.daemonSyncEnabled?.value != true) return null
        val daemonUrl = app.settingsManager.daemonHostUrl.value.trim().trimEnd('/')
        try {
            val fastClient = httpClient.newBuilder()
                .connectTimeout(1, TimeUnit.SECONDS)
                .readTimeout(1, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder()
                .url("$daemonUrl/api/targets")
                .get()
                .build()

            fastClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val json = gson.fromJson(body, JsonObject::class.java) ?: return null
                val targets = json.getAsJsonArray("targets") ?: return null

                for (item in targets) {
                    val obj = item.asJsonObject ?: continue
                    val u = obj.get("username")?.asString?.lowercase() ?: continue
                    if (u == username.lowercase()) {
                        val id = obj.get("id")?.asString
                        val fullName = obj.get("full_name")?.asString ?: ""
                        val bio = obj.get("biography")?.asString ?: ""
                        val isPrivate = obj.get("is_private")?.asBoolean ?: false
                        val mediaCount = obj.get("media_count")?.asLong ?: 0L
                        val picPath = obj.get("profile_pic_path")?.asString

                        // Trigger check on daemon in background
                        if (!id.isNullOrBlank()) {
                            try {
                                val checkReq = Request.Builder()
                                    .url("$daemonUrl/api/targets/$id/check")
                                    .post("{}".toRequestBody("application/json".toMediaType()))
                                    .build()
                                httpClient.newCall(checkReq).execute().close()
                            } catch (e: Exception) {
                            }
                        }

                        var localPic: String? = null
                        var avatarUrlString: String? = null
                        if (!picPath.isNullOrBlank()) {
                            avatarUrlString = "$daemonUrl/$picPath"
                            try {
                                val dlReq = Request.Builder().url(avatarUrlString).get().build()
                                httpClient.newCall(dlReq).execute().use { imgResp ->
                                    if (imgResp.isSuccessful) {
                                        val bytes = imgResp.body?.bytes()
                                        if (bytes != null && bytes.isNotEmpty()) {
                                            val internal = ArchiveDirectoryManager.saveInternalAvatarBytes(context, username, bytes)
                                            ArchiveDirectoryManager.saveInternalNamedAvatarBytes(context, username, File(picPath).name, bytes)
                                            localPic = internal?.absolutePath
                                        }
                                    }
                                }
                            } catch (e: Exception) {
                                val f1 = File("/storage/emulated/0/instalogger/$picPath")
                                val f2 = File(ArchiveDirectoryManager.getArchiveDirectory(context), picPath.removePrefix("archives/"))
                                val resolvedFile = if (f1.exists()) f1 else if (f2.exists()) f2 else null
                                if (resolvedFile != null) {
                                    val internal = ArchiveDirectoryManager.copyToInternalAvatar(context, username, resolvedFile)
                                    localPic = internal?.absolutePath ?: resolvedFile.absolutePath
                                }
                            }
                        }

                        val daemonFollowers = obj.get("followers_count")?.asLong ?: 0L
                        val daemonFollowing = obj.get("following_count")?.asLong ?: 0L
                        val daemonAvatarHash = obj.get("avatar_hash")?.asString
                        val daemonProfileHash = obj.get("profile_hash")?.asString

                        return InstagramProfileSnapshot(
                            username = username,
                            instagramId = id,
                            fullName = fullName,
                            biography = bio,
                            isPrivate = isPrivate,
                            followersCount = daemonFollowers,
                            followingCount = daemonFollowing,
                            mediaCount = mediaCount,
                            profilePicUrl = localPic ?: avatarUrlString,
                            avatarHash = daemonAvatarHash,
                            profileHash = daemonProfileHash
                        )
                    }
                }
            }
        } catch (e: Exception) {
            // Local daemon not reachable, fallback to direct engine
        }
        return null
    }

    suspend fun notifyDaemonAddTarget(username: String, turbo: Boolean): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext as? InstaLoggerApp
        if (app?.settingsManager?.daemonSyncEnabled?.value != true) return@withContext false
        val daemonUrl = app.settingsManager.daemonHostUrl.value.trim().trimEnd('/')
        val cleanUser = username.trim().trimStart('@').lowercase()
        try {
            val json = JsonObject().apply {
                addProperty("username", cleanUser)
                addProperty("turbo", turbo)
            }
            val body = json.toString().toRequestBody("application/json".toMediaType())
            val req = Request.Builder()
                .url("$daemonUrl/api/targets")
                .post(body)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                resp.isSuccessful
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun fetchMediaFromLocalDaemon(username: String, instagramId: String?) = withContext(Dispatchers.IO) {
        val app = context.applicationContext as? InstaLoggerApp
        if (app?.settingsManager?.daemonSyncEnabled?.value != true) return@withContext
        val daemonUrl = app.settingsManager.daemonHostUrl.value.trim().trimEnd('/')
        val cleanUser = username.trim().trimStart('@').lowercase()
        val keys = mutableListOf<String>()
        if (!instagramId.isNullOrBlank()) keys.add(instagramId)
        keys.add(cleanUser)

        for (k in keys.distinct()) {
            try {
                val req = Request.Builder()
                    .url("$daemonUrl/api/targets/$k/media")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string() ?: return@use
                    val json = gson.fromJson(body, JsonObject::class.java) ?: return@use
                    val items = json.getAsJsonArray("items") ?: return@use

                    val postEntities = mutableListOf<PostEntity>()
                    val highlightEntities = mutableListOf<HighlightEntity>()
                    val highlightMedia = mutableListOf<HighlightMediaEntity>()

                    val vaultManager = VaultStorageManager.getInstance(context)

                    for (item in items) {
                        val obj = item.asJsonObject ?: continue
                        val id = obj.get("id")?.asString ?: continue
                        val mediaType = obj.get("media_type")?.asString ?: "image"
                        val cdnUrl = obj.get("cdn_url")?.asString ?: ""
                        val relPath = obj.get("relative_file_path")?.asString
                        val caption = obj.get("caption")?.asString?.cleanDisplayText()
                        val hlTitle = obj.get("highlight_title")?.asString ?: "Highlight"

                        var localPath: String? = null
                        if (!relPath.isNullOrBlank()) {
                            val f1 = File("/storage/emulated/0/instalogger/$relPath")
                            val f2 = File(ArchiveDirectoryManager.getArchiveDirectory(context), relPath.removePrefix("archives/"))
                            val resolved = if (f1.exists() && f1.length() > 0) f1 else if (f2.exists() && f2.length() > 0) f2 else null
                            if (resolved != null) {
                                val category = if (mediaType == "highlight") "highlights" else "posts"
                                val encFile = try {
                                    vaultManager.getVaultMediaFile(cleanUser, category, resolved.name)
                                        ?: vaultManager.saveEncryptedFile(cleanUser, category, resolved.name, resolved)
                                } catch (_: Exception) {
                                    null
                                }
                                localPath = encFile?.absolutePath
                            }
                        }

                        if (mediaType == "highlight") {
                            val hlId = "hl_${cleanUser}_${hlTitle.hashCode()}"
                            highlightEntities.add(
                                HighlightEntity(
                                    id = hlId,
                                    username = cleanUser,
                                    title = hlTitle.cleanDisplayText(),
                                    coverUrl = cdnUrl,
                                    localCoverPath = localPath,
                                    mediaCount = 1,
                                    archivedAt = System.currentTimeMillis()
                                )
                            )
                            val daemonTakenAt = TimestampNormalizer.extractTimestampMillis(
                                obj,
                                "taken_at",
                                "takenAt",
                                "timestamp",
                                "created_at",
                                fallbackMs = System.currentTimeMillis()
                            )
                            highlightMedia.add(
                                HighlightMediaEntity(
                                    id = id,
                                    highlightId = hlId,
                                    username = cleanUser,
                                    mediaType = if (relPath?.endsWith(".mp4") == true) "video" else "image",
                                    mediaUrl = cdnUrl,
                                    localPath = localPath ?: cdnUrl,
                                    takenAt = daemonTakenAt
                                )
                            )
                        } else {
                            val shortcode = id.removePrefix("post_").removePrefix("reel_")
                            val existingPost = database.postDao().getPostById(shortcode)
                            if (existingPost == null) {
                                postEntities.add(
                                    PostEntity(
                                        id = shortcode,
                                        username = cleanUser,
                                        caption = caption,
                                        displayUrl = cdnUrl,
                                        localPath = localPath,
                                        isVideo = (mediaType == "reel" || relPath?.endsWith(".mp4") == true),
                                        likeCount = 0,
                                        commentCount = 0,
                                        postedAt = System.currentTimeMillis()
                                    )
                                )
                            } else if (existingPost.localPath.isNullOrBlank() && !localPath.isNullOrBlank()) {
                                // Preserve existing metadata & isVanished state when backfilling localPath
                                postEntities.add(existingPost.copy(localPath = localPath, downloadStatus = "complete"))
                            }
                        }
                    }

                    if (postEntities.isNotEmpty()) {
                        database.postDao().insertPosts(postEntities)
                    }
                    if (highlightEntities.isNotEmpty()) {
                        database.highlightDao().insertHighlights(highlightEntities)
                    }
                    if (highlightMedia.isNotEmpty()) {
                        database.highlightDao().insertHighlightMedia(highlightMedia)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    suspend fun importLocalPostsAndHighlights(username: String, instagramId: String?) = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val archiveRoot = ArchiveDirectoryManager.getArchiveDirectory(context)
        val candidateRoots = mutableListOf<File>()

        candidateRoots.add(File(archiveRoot, cleanUser))
        candidateRoots.add(File("/storage/emulated/0/instalogger/archives/$cleanUser"))
        if (!instagramId.isNullOrBlank()) {
            candidateRoots.add(File(archiveRoot, instagramId))
            candidateRoots.add(File("/storage/emulated/0/instalogger/archives/$instagramId"))
        }

        val vaultManager = VaultStorageManager.getInstance(context)
        val existingById = database.postDao().getPostsListForUser(cleanUser).associateBy { it.id }
        val postEntities = mutableListOf<PostEntity>()
        val seenCodes = hashSetOf<String>()

        for (root in candidateRoots.distinct()) {
            if (!root.exists() || !root.isDirectory) continue

            val postDirs = listOf(File(root, "posts"), File(root, "reels"))
            for (pd in postDirs) {
                if (!pd.exists() || !pd.isDirectory) continue
                val files = pd.listFiles { f -> f.isFile && (f.name.endsWith(".jpg", ignoreCase = true) || f.name.endsWith(".mp4", ignoreCase = true)) } ?: continue
                for (file in files) {
                    val sc = file.nameWithoutExtension
                    // Never import carousel slides, thumbnails, or invalid filenames as standalone posts
                    if (sc.contains("_slide_") || sc.endsWith("_thumb", ignoreCase = true)) continue
                    if (!sc.matches(Regex("^[A-Za-z0-9_-]{5,45}$"))) continue
                    if (!seenCodes.add(sc)) continue

                    val encryptedVaultFile = try {
                        vaultManager.getVaultMediaFile(cleanUser, "posts", file.name)
                            ?: vaultManager.saveEncryptedFile(cleanUser, "posts", file.name, file)
                    } catch (_: Exception) {
                        null
                    } ?: continue

                    val existingPost = existingById[sc]
                    if (existingPost != null) {
                        // Never reset isVanished=false or wipe engagement metadata for already-tracked posts
                        val existingFileOk = !existingPost.localPath.isNullOrBlank() &&
                            File(existingPost.localPath).exists() &&
                            File(existingPost.localPath).length() > 0L
                        if (!existingFileOk && encryptedVaultFile.exists() && encryptedVaultFile.length() > 0L) {
                            postEntities.add(
                                existingPost.copy(
                                    localPath = encryptedVaultFile.absolutePath,
                                    downloadStatus = "complete"
                                )
                            )
                        }
                        continue
                    }

                    val capFile = File(pd, "${sc}_caption.txt")
                    val caption = if (capFile.exists()) capFile.readText().cleanDisplayText() else null

                    postEntities.add(
                        PostEntity(
                            id = sc,
                            username = cleanUser,
                            caption = caption,
                            displayUrl = encryptedVaultFile.absolutePath,
                            localPath = encryptedVaultFile.absolutePath,
                            isVideo = file.name.endsWith(".mp4", ignoreCase = true),
                            likeCount = 0,
                            commentCount = 0,
                            postedAt = file.lastModified()
                        )
                    )
                }
            }
        }

        if (postEntities.isNotEmpty()) {
            database.postDao().insertPosts(postEntities)
        }
    }

    @Volatile
    private var cachedDeletedUsernames: Set<String>? = null

    private fun getDeletedUsernamesSnapshot(): Set<String> {
        cachedDeletedUsernames?.let { return it }
        val prefs = context.getSharedPreferences("instalogger_tombstones", Context.MODE_PRIVATE)
        val loaded = prefs.getStringSet("deleted_usernames", emptySet())?.toSet() ?: emptySet()
        cachedDeletedUsernames = loaded
        return loaded
    }

    fun unmarkDeleted(username: String) {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val prefs = context.getSharedPreferences("instalogger_tombstones", Context.MODE_PRIVATE)
        val current = getDeletedUsernamesSnapshot().toMutableSet()
        if (current.remove(cleanUser)) {
            cachedDeletedUsernames = current.toSet()
            prefs.edit().putStringSet("deleted_usernames", current).apply()
        }
    }

    fun isTargetDeleted(usernameOrId: String): Boolean {
        val clean = usernameOrId.trim().trimStart('@').lowercase()
        return clean in getDeletedUsernamesSnapshot()
    }

    suspend fun deleteTarget(username: String, instagramId: String? = null): Boolean = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val targetEntity = database.targetDao().getTarget(cleanUser)
        val idToDelete = instagramId ?: targetEntity?.instagramId

        // Record in persistent tombstones immediately to prevent resurrection under race conditions
        val prefs = context.getSharedPreferences("instalogger_tombstones", Context.MODE_PRIVATE)
        val current = getDeletedUsernamesSnapshot().toMutableSet()
        current.add(cleanUser)
        if (!idToDelete.isNullOrBlank()) current.add(idToDelete.lowercase())
        cachedDeletedUsernames = current.toSet()
        prefs.edit().putStringSet("deleted_usernames", current).apply()

        // Cancel active downloads & background comment archive jobs for this target immediately
        runCatching { mediaDownloadOrchestrator?.cancelDownloadsForUser(cleanUser) }
        runCatching { (context.applicationContext as? InstaLoggerApp)?.commentArchiveManager?.stopArchive(cleanUser) }

        // 2. Comprehensive Room database clean up FIRST for 0ms UI reactivity
        try {
            database.targetDao().deleteTarget(cleanUser)
            database.changeLogDao().deleteLogsForTarget(cleanUser)
            database.avatarHistoryDao().deleteAvatarsForTarget(cleanUser)
            database.highlightDao().deleteHighlightsForUser(cleanUser)
            database.highlightDao().deleteMediaForUser(cleanUser)
            database.postDao().deletePostsForUser(cleanUser)
            database.mediaAssetDao().deleteAssetsForUser(cleanUser)
            database.postCommentDao().deleteCommentsForUser(cleanUser)
            database.commentTrackerDao().deleteTrackersForTarget(cleanUser)
            database.repostDao().deleteForUser(cleanUser)
            database.followerAuditDao().deleteAuditsForTarget(cleanUser)
            database.followerHistoryDao().deleteHistoryForTarget(cleanUser)
            database.notificationDao().deleteNotificationsForTarget(cleanUser)
        } catch (e: Exception) {
            AppLogger.e("ProfileInspector", "Error deleting target @$cleanUser from Room: ${e.message}", e)
        }

        // 3. Clean up internal avatar and archive files
        try {
            ArchiveDirectoryManager.deleteInternalTargetFiles(context, cleanUser)
        } catch (_: Exception) {}

        // 4. Notify local Rust daemon (optional, if enabled)
        val app = context.applicationContext as? InstaLoggerApp
        if (app?.settingsManager?.daemonSyncEnabled?.value == true) {
            val daemonUrl = app.settingsManager.daemonHostUrl.value.trim().trimEnd('/')
            val candidates = mutableListOf<String>()
            if (!idToDelete.isNullOrBlank()) candidates.add(idToDelete)
            candidates.add(cleanUser)

            val fastClient = httpClient.newBuilder()
                .connectTimeout(1, TimeUnit.SECONDS)
                .readTimeout(1, TimeUnit.SECONDS)
                .build()

            for (targetKey in candidates.distinct()) {
                try {
                    val req = Request.Builder()
                        .url("$daemonUrl/api/targets/$targetKey")
                        .delete()
                        .build()
                    fastClient.newCall(req).execute().close()
                } catch (_: Exception) {
                }
            }
        }

        true
    }

    suspend fun syncAllFromDaemon(): List<String> = withContext(Dispatchers.IO) {
        val app = context.applicationContext as? InstaLoggerApp
        if (app?.settingsManager?.daemonSyncEnabled?.value != true) return@withContext emptyList()
        val daemonUrl = app.settingsManager.daemonHostUrl.value.trim().trimEnd('/')
        val synced = mutableListOf<String>()
        try {
            val fastClient = httpClient.newBuilder()
                .connectTimeout(1, TimeUnit.SECONDS)
                .readTimeout(2, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder()
                .url("$daemonUrl/api/targets")
                .get()
                .build()

            fastClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val body = response.body?.string() ?: return@withContext emptyList()
                val json = gson.fromJson(body, JsonObject::class.java) ?: return@withContext emptyList()
                val targets = json.getAsJsonArray("targets") ?: return@withContext emptyList()

                for (item in targets) {
                    val obj = item.asJsonObject ?: continue
                    val u = obj.get("username")?.asString ?: continue
                    val cleanUser = u.trim().trimStart('@').lowercase()
                    val targetId = obj.get("id")?.asString

                    // If previously marked as deleted, ensure daemon removes it and do NOT re-import
                    if (isTargetDeleted(cleanUser) || (!targetId.isNullOrBlank() && isTargetDeleted(targetId))) {
                        try {
                            val delReq = Request.Builder()
                                .url("$daemonUrl/api/targets/${targetId ?: cleanUser}")
                                .delete()
                                .build()
                            fastClient.newCall(delReq).execute().close()
                        } catch (_: Exception) {}
                        continue
                    }

                    inspectTarget(u)
                    synced.add(u)
                }
            }
        } catch (e: Exception) {
            // Local daemon not reachable
        }
        synced
    }

    private fun findExistingLocalAvatar(username: String, instagramId: String?): String? {
        val internal = ArchiveDirectoryManager.getInternalAvatar(context, username)
        if (internal != null) return internal.absolutePath

        val candidates = mutableListOf<File>()
        val archiveRoot = ArchiveDirectoryManager.getArchiveDirectory(context)

        if (!instagramId.isNullOrBlank()) {
            candidates.add(File("/storage/emulated/0/instalogger/archives/$instagramId/profile/avatar_current.jpg"))
            candidates.add(File(archiveRoot, "$instagramId/profile/avatar_current.jpg"))
        }
        candidates.add(File(archiveRoot, "$username/profile/avatar_current.jpg"))
        candidates.add(File("/storage/emulated/0/instalogger/archives/$username/profile/avatar_current.jpg"))

        for (f in candidates) {
            if (f.exists() && f.length() > 0) {
                val copied = ArchiveDirectoryManager.copyToInternalAvatar(context, username, f)
                return copied?.absolutePath ?: f.absolutePath
            }
        }
        return null
    }

    private suspend fun importLocalArchives(username: String, instagramId: String?) {
        try {
            database.avatarHistoryDao().cleanCurrentAvatarDuplicates()
        } catch (e: Exception) {
        }

        val dirs = mutableListOf<File>()
        val archiveRoot = ArchiveDirectoryManager.getArchiveDirectory(context)

        val internalDir = File(context.filesDir, "avatars/$username")
        if (internalDir.exists()) dirs.add(internalDir)

        if (!instagramId.isNullOrBlank()) {
            dirs.add(File("/storage/emulated/0/instalogger/archives/$instagramId/profile"))
            dirs.add(File(archiveRoot, "$instagramId/profile"))
        }
        dirs.add(File(archiveRoot, "$username/profile"))
        dirs.add(File("/storage/emulated/0/instalogger/archives/$username/profile"))

        val existingList = database.avatarHistoryDao().getAvatarsListForTarget(username)
        val existingNames = existingList.map { File(it.localPath).name }.toSet()
        val existingHashes = existingList.mapNotNull { it.fileHash }.toMutableSet()

        for (d in dirs) {
            if (d.exists() && d.isDirectory) {
                val files = d.listFiles { f -> f.isFile && f.name.endsWith(".jpg", ignoreCase = true) } ?: continue
                for (file in files) {
                    if (file.name == "avatar_current.jpg" || file.name.startsWith(".")) continue

                    val hash = computeFileSha256(file)
                    val dHash = computePerceptualDHash(file)
                    val isDupHash = hash != null && existingHashes.contains(hash)
                    val isDupVisual = dHash != null && existingList.any { isVisuallyDuplicateAvatar(dHash, File(it.localPath)) }
                    if (isDupHash || isDupVisual) {
                        // Redundant duplicate avatar file Delete duplicate from disk if not already registered
                        if (!existingNames.contains(file.name)) {
                            try { file.delete() } catch (_: Exception) {}
                        }
                        continue
                    }

                    if (existingNames.contains(file.name)) continue

                    val internal = ArchiveDirectoryManager.copyToInternalNamedAvatar(context, username, file)
                    val pathToStore = internal?.absolutePath ?: file.absolutePath

                    database.avatarHistoryDao().insertAvatar(
                        AvatarHistoryEntity(
                            username = username,
                            localPath = pathToStore,
                            archivedAt = file.lastModified(),
                            fileSize = file.length(),
                            fileHash = hash
                        )
                    )
                    if (hash != null) existingHashes.add(hash)
                }
            }
        }
    }

    private fun downloadAvatarToTemp(username: String, url: String): File? {
        val tempFile = File(context.cacheDir, "temp_avatar_${username}_${System.currentTimeMillis()}.jpg")
        return try {
            val size = instagramEngine.downloadImage(url, tempFile)
            if (size > 0 && tempFile.exists() && tempFile.length() > 0L) {
                tempFile
            } else {
                tempFile.delete()
                null
            }
        } catch (e: Exception) {
            AppLogger.e("ProfileInspector", "Failed to download avatar to temp: ${e.message}")
            try { tempFile.delete() } catch (_: Exception) {}
            null
        }
    }

    suspend fun deduplicateAvatars(username: String) {
        withContext(Dispatchers.IO) {
            try {
                val cleanUser = username.trim().trimStart('@').lowercase()
                val avatars = database.avatarHistoryDao().getAvatarsListForTarget(cleanUser)
                if (avatars.size <= 1) return@withContext

                // Sort by archivedAt ASCENDING so we keep the EARLIEST (original) archive
                val sorted = avatars.sortedBy { it.archivedAt }
                val seenHashes = mutableSetOf<String>()
                val seenDHashes = mutableListOf<Long>()
                val toDelete = mutableListOf<AvatarHistoryEntity>()

                for (item in sorted) {
                    val file = File(item.localPath)
                    val plainHash = computeFileSha256(file) ?: item.fileHash
                    val dHash = computePerceptualDHash(file)

                    val isExactDup = plainHash != null && seenHashes.contains(plainHash)
                    val isVisualDup = dHash != null && seenDHashes.any { hammingDistance(it, dHash) <= AVATAR_DHASH_THRESHOLD }

                    if (isExactDup || isVisualDup) {
                        toDelete.add(item)
                    } else {
                        if (plainHash != null) {
                            seenHashes.add(plainHash)
                            if (item.fileHash != plainHash) {
                                database.avatarHistoryDao().insertAvatar(item.copy(fileHash = plainHash))
                            }
                        }
                        if (dHash != null) {
                            seenDHashes.add(dHash)
                        }
                    }
                }

                for (dup in toDelete) {
                    database.avatarHistoryDao().deleteAvatarById(dup.id)
                    try {
                        val f = File(dup.localPath)
                        if (f.exists() && !f.name.startsWith("avatar_current")) {
                            f.delete()
                        }
                    } catch (_: Exception) {}
                }
            } catch (e: Exception) {
                AppLogger.e("ProfileInspector", "Failed to deduplicate avatars: ${e.message}")
            }
        }
    }

    private fun extractAvatarAssetKey(url: String?): String = AvatarHashUtils.extractAvatarAssetKey(url)

    private fun computeFileSha256(file: File): String? = AvatarHashUtils.computeFileSha256(context, file)

    private fun computePerceptualDHash(file: File): Long? = AvatarHashUtils.computePerceptualDHash(context, file)

    private fun hammingDistance(a: Long, b: Long): Int = AvatarHashUtils.hammingDistance(a, b)

    private fun isVisuallyDuplicateAvatar(candidateDHash: Long, existingFile: File): Boolean =
        AvatarHashUtils.isVisuallyDuplicateAvatar(context, candidateDHash, existingFile)

    private fun computeProfileStateHash(
        username: String,
        fullName: String,
        biography: String,
        isPrivate: Boolean,
        followersCount: Long,
        followingCount: Long,
        mediaCount: Long,
        avatarHash: String?
    ): String = AvatarHashUtils.computeProfileStateHash(
        username = username,
        fullName = fullName,
        biography = biography,
        isPrivate = isPrivate,
        followersCount = followersCount,
        followingCount = followingCount,
        mediaCount = mediaCount,
        avatarHash = avatarHash
    )

    suspend fun flushTargetPool(username: String, writeSummaryLog: Boolean = true): Long = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val target = database.targetDao().getTarget(cleanUser) ?: return@withContext 0L
        val now = System.currentTimeMillis()
        val (netDelta, resetState) = FollowerPoolEngine.manualFlush(
            state = target.followerPoolState(),
            currentCount = target.followersCount,
            nowMs = now
        )

        if (writeSummaryLog && netDelta != 0L) {
            val baseline = if (target.poolFollowerBaseline > 0L) target.poolFollowerBaseline else target.followersCount
            val sign = if (netDelta > 0L) "+$netDelta" else "$netDelta"
            val title = LanguageManager.getString(context, R.string.notif_pool_flush_title, cleanUser, sign)
            val desc = LanguageManager.getString(
                context,
                R.string.notif_pool_flush_desc,
                baseline,
                target.followersCount,
                sign,
                target.poolFollowerGrossGain,
                target.poolFollowerGrossLoss
            )
            database.changeLogDao().insertLog(
                ChangeLogEntity(
                    targetUsername = cleanUser,
                    eventType = "follower_pool_flush",
                    title = title,
                    oldValue = baseline.toString(),
                    newValue = target.followersCount.toString(),
                    timestamp = now
                )
            )
            dispatchAlert(cleanUser, "follower_pool_flush", title, desc, now)
        }

        database.targetDao().resetPoolAccumulators(
            username = cleanUser,
            followerBaseline = target.followersCount,
            followingBaseline = target.followingCount,
            lastAlertAt = resetState.lastAlertAt,
            nowMs = now
        )
        netDelta
    }

    private fun stableRelationshipKey(user: InstagramUserSummary): String {
        val cleanId = user.id.trim()
        return if (cleanId.isNotBlank() && cleanId.all(Char::isDigit)) {
            "id:$cleanId"
        } else {
            "u:${user.username.trim().lowercase()}"
        }
    }

    suspend fun refreshRelationshipsForTarget(username: String) = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val target = database.targetDao().getTarget(cleanUser)
        val cookie = resolveEffectiveCookie(target)
        var targetId = target?.instagramId?.takeIf { it.isNotBlank() && it.all(Char::isDigit) }
        var followersTotal = target?.followersCount ?: 0L
        var followingTotal = target?.followingCount ?: 0L
        if (targetId == null) {
            val snap = instagramEngine.fetchProfile(cleanUser, cookie, profileGatewayPolicy = target?.apiGatewayPolicy).getOrNull()
            targetId = snap?.instagramId?.takeIf { it.isNotBlank() && it.all(Char::isDigit) }
            if (snap != null) {
                followersTotal = snap.followersCount
                followingTotal = snap.followingCount
                if (target != null && targetId != null) {
                    database.targetDao().insertTarget(target.copy(instagramId = targetId))
                }
            }
        }
        if (targetId.isNullOrBlank()) return@withContext
        val now = System.currentTimeMillis()
        val guardEnabled = getSettingsManager().listCompletenessGuardEnabled.value
        val gwPolicy = target?.apiGatewayPolicy
        inspectFollowersList(cleanUser, targetId, cookie, now, followersTotal, guardEnabled, gwPolicy)
        inspectFollowingList(cleanUser, targetId, cookie, now, followingTotal, guardEnabled, gwPolicy)
    }

    private suspend fun inspectFollowersList(
        username: String,
        targetId: String,
        cookie: String?,
        now: Long,
        reportedTotalCount: Long = 0L,
        completenessGuardEnabled: Boolean = true,
        profileGatewayPolicy: String? = null
    ) {
        try {
            val fetchLimit = when {
                reportedTotalCount in 1..1500 -> (reportedTotalCount.toInt() + 50).coerceAtLeast(150)
                else -> 1200
            }
            val fetchResult = instagramEngine.fetchFollowersListDetailed(targetId, cookie, limit = fetchLimit, username = username, profileGatewayPolicy = profileGatewayPolicy)
            val freshUsers = fetchResult.users
            if (freshUsers.isEmpty() || fetchResult.rateLimited) return

            val decision = ListCompletenessGuard.evaluate(
                fetchedCount = freshUsers.size,
                reportedTotalCount = reportedTotalCount,
                guardEnabled = completenessGuardEnabled,
                reachedEnd = fetchResult.reachedEnd
            )

            // NEVER overwrite or diff against an incomplete/truncated follower slice!
            if (!decision.allowArchiveOverwrite) {
                AppLogger.d(
                    "ProfileInspector",
                    "Skipped followers diff/overwrite for @$username: status=${decision.status} fetched=${freshUsers.size}/$reportedTotalCount reachedEnd=${fetchResult.reachedEnd}"
                )
                return
            }

            val oldJson = ArchiveDirectoryManager.getUserArchiveJson(context, username, "followers.json")
            val oldUsers: List<InstagramUserSummary> = if (!oldJson.isNullOrBlank()) {
                try {
                    gson.fromJson(oldJson, Array<InstagramUserSummary>::class.java)
                        ?.filterNotNull()
                        ?.filter { !it.username.isNullOrBlank() }
                        ?: emptyList()
                } catch (_: Exception) {
                    emptyList()
                }
            } else emptyList()

            val strikeMap = pendingFollowerLossStrikes.computeIfAbsent(username) { java.util.concurrent.ConcurrentHashMap() }
            val mergedBaseline = LinkedHashMap<String, InstagramUserSummary>()
            for (u in freshUsers) {
                mergedBaseline[stableRelationshipKey(u)] = u
            }

            if (oldUsers.isNotEmpty() && (decision.allowGainAlerts || decision.allowLossAlerts)) {
                val oldByKey = oldUsers.associateBy { stableRelationshipKey(it) }
                val oldUsernames = oldUsers.map { it.username.lowercase() }.toSet()
                val newKeys = mergedBaseline.keys
                val newUsernames = freshUsers.map { it.username.lowercase() }.toSet()

                // Any user who is present now clears any previous 1-scan miss strike
                for (key in newKeys) {
                    strikeMap.remove(key)
                }

                // True gains: neither stable ID nor username existed in old baseline
                val gained = if (decision.allowGainAlerts) {
                    freshUsers.filter { u ->
                        val k = stableRelationshipKey(u)
                        k !in oldByKey && u.username.lowercase() !in oldUsernames
                    }
                } else emptyList()

                // Candidate losses: absent by both stable ID and username
                val missingNow = if (decision.allowLossAlerts) {
                    oldUsers.filter { u ->
                        val k = stableRelationshipKey(u)
                        k !in newKeys && u.username.lowercase() !in newUsernames
                    }
                } else emptyList()

                val confirmedLost = mutableListOf<InstagramUserSummary>()
                for (u in missingNow) {
                    val key = stableRelationshipKey(u)
                    val strikes = (strikeMap[key] ?: 0) + 1
                    if (strikes >= CONSECUTIVE_UNFOLLOW_CONFIRMS) {
                        strikeMap.remove(key)
                        confirmedLost.add(u)
                    } else {
                        // Hold in pending state AND keep in baseline snapshot so transient API omissions
                        // never emit phantom "unfollowed -> followed" oscillation!
                        strikeMap[key] = strikes
                        mergedBaseline.putIfAbsent(key, u)
                    }
                }

                // Clean up stale strikes for accounts no longer in oldUsers
                strikeMap.keys.retainAll(oldByKey.keys)

                for (u in gained) {
                    val title = LanguageManager.getString(context, R.string.notif_follower_gained_title, username, u.username)
                    val desc = LanguageManager.getString(context, R.string.notif_follower_gained_desc, u.fullName.ifBlank { "@" + u.username })
                    database.followerAuditDao().insertAudit(
                        FollowerAuditEntity(
                            targetUsername = username,
                            eventType = "follower_gained",
                            username = u.username,
                            fullName = u.fullName,
                            profilePicUrl = u.profilePicUrl,
                            timestamp = now
                        )
                    )
                    database.changeLogDao().insertLog(
                        ChangeLogEntity(
                            targetUsername = username,
                            eventType = "follower_gained",
                            title = title,
                            newValue = "@${u.username}",
                            timestamp = now,
                            mediaThumbnailPath = u.profilePicUrl?.takeIf { it.isNotBlank() },
                            mediaType = "actor",
                            refId = u.username,
                            subtitleMeta = u.fullName.takeIf { it.isNotBlank() }
                        )
                    )
                    dispatchAlert(
                        targetUsername = username,
                        eventType = "follower_gained",
                        title = title,
                        message = desc,
                        timestamp = now,
                        mediaThumbnailPath = u.profilePicUrl?.takeIf { it.isNotBlank() },
                        mediaType = "actor",
                        refId = u.username,
                        subtitleMeta = u.fullName.takeIf { it.isNotBlank() }
                    )
                }

                for (u in confirmedLost) {
                    val title = LanguageManager.getString(context, R.string.notif_follower_lost_title, username, u.username)
                    val desc = LanguageManager.getString(context, R.string.notif_follower_lost_desc, u.fullName.ifBlank { "@" + u.username })
                    database.followerAuditDao().insertAudit(
                        FollowerAuditEntity(
                            targetUsername = username,
                            eventType = "follower_lost",
                            username = u.username,
                            fullName = u.fullName,
                            profilePicUrl = u.profilePicUrl,
                            timestamp = now
                        )
                    )
                    database.changeLogDao().insertLog(
                        ChangeLogEntity(
                            targetUsername = username,
                            eventType = "follower_lost",
                            title = title,
                            oldValue = "@${u.username}",
                            timestamp = now,
                            mediaThumbnailPath = u.profilePicUrl?.takeIf { it.isNotBlank() },
                            mediaType = "actor",
                            refId = u.username,
                            subtitleMeta = u.fullName.takeIf { it.isNotBlank() }
                        )
                    )
                    dispatchAlert(
                        targetUsername = username,
                        eventType = "follower_lost",
                        title = title,
                        message = desc,
                        timestamp = now,
                        mediaThumbnailPath = u.profilePicUrl?.takeIf { it.isNotBlank() },
                        mediaType = "actor",
                        refId = u.username,
                        subtitleMeta = u.fullName.takeIf { it.isNotBlank() }
                    )
                }
            }

            val newJson = gson.toJson(mergedBaseline.values.toList())
            ArchiveDirectoryManager.saveUserArchiveJson(context, username, "followers.json", newJson)
        } catch (e: Exception) {
            AppLogger.w("ProfileInspector", "Failed to inspect followers list for @$username: ${e.message}")
        }
    }

    private suspend fun inspectFollowingList(
        username: String,
        targetId: String,
        cookie: String?,
        now: Long,
        reportedTotalCount: Long = 0L,
        completenessGuardEnabled: Boolean = true,
        profileGatewayPolicy: String? = null
    ) {
        try {
            val fetchLimit = when {
                reportedTotalCount in 1..1500 -> (reportedTotalCount.toInt() + 50).coerceAtLeast(150)
                else -> 1200
            }
            val fetchResult = instagramEngine.fetchFollowingListDetailed(targetId, cookie, limit = fetchLimit, username = username, profileGatewayPolicy = profileGatewayPolicy)
            val freshUsers = fetchResult.users
            if (freshUsers.isEmpty() || fetchResult.rateLimited) return

            val decision = ListCompletenessGuard.evaluate(
                fetchedCount = freshUsers.size,
                reportedTotalCount = reportedTotalCount,
                guardEnabled = completenessGuardEnabled,
                reachedEnd = fetchResult.reachedEnd
            )

            // NEVER overwrite or diff against an incomplete/truncated following slice!
            if (!decision.allowArchiveOverwrite) {
                AppLogger.d(
                    "ProfileInspector",
                    "Skipped following diff/overwrite for @$username: status=${decision.status} fetched=${freshUsers.size}/$reportedTotalCount reachedEnd=${fetchResult.reachedEnd}"
                )
                return
            }

            val oldJson = ArchiveDirectoryManager.getUserArchiveJson(context, username, "following.json")
            val oldUsers: List<InstagramUserSummary> = if (!oldJson.isNullOrBlank()) {
                try {
                    gson.fromJson(oldJson, Array<InstagramUserSummary>::class.java)
                        ?.filterNotNull()
                        ?.filter { !it.username.isNullOrBlank() }
                        ?: emptyList()
                } catch (_: Exception) {
                    emptyList()
                }
            } else emptyList()

            val strikeMap = pendingFollowingLossStrikes.computeIfAbsent(username) { java.util.concurrent.ConcurrentHashMap() }
            val mergedBaseline = LinkedHashMap<String, InstagramUserSummary>()
            for (u in freshUsers) {
                mergedBaseline[stableRelationshipKey(u)] = u
            }

            if (oldUsers.isNotEmpty() && (decision.allowGainAlerts || decision.allowLossAlerts)) {
                val oldByKey = oldUsers.associateBy { stableRelationshipKey(it) }
                val oldUsernames = oldUsers.map { it.username.lowercase() }.toSet()
                val newKeys = mergedBaseline.keys
                val newUsernames = freshUsers.map { it.username.lowercase() }.toSet()

                for (key in newKeys) {
                    strikeMap.remove(key)
                }

                val gained = if (decision.allowGainAlerts) {
                    freshUsers.filter { u ->
                        val k = stableRelationshipKey(u)
                        k !in oldByKey && u.username.lowercase() !in oldUsernames
                    }
                } else emptyList()

                val missingNow = if (decision.allowLossAlerts) {
                    oldUsers.filter { u ->
                        val k = stableRelationshipKey(u)
                        k !in newKeys && u.username.lowercase() !in newUsernames
                    }
                } else emptyList()

                val confirmedLost = mutableListOf<InstagramUserSummary>()
                for (u in missingNow) {
                    val key = stableRelationshipKey(u)
                    val strikes = (strikeMap[key] ?: 0) + 1
                    if (strikes >= CONSECUTIVE_UNFOLLOW_CONFIRMS) {
                        strikeMap.remove(key)
                        confirmedLost.add(u)
                    } else {
                        strikeMap[key] = strikes
                        mergedBaseline.putIfAbsent(key, u)
                    }
                }

                strikeMap.keys.retainAll(oldByKey.keys)

                for (u in gained) {
                    val title = LanguageManager.getString(context, R.string.notif_following_gained_title, username, u.username)
                    val desc = LanguageManager.getString(context, R.string.notif_following_gained_desc, u.fullName.ifBlank { "@" + u.username })
                    database.followerAuditDao().insertAudit(
                        FollowerAuditEntity(
                            targetUsername = username,
                            eventType = "following_gained",
                            username = u.username,
                            fullName = u.fullName,
                            profilePicUrl = u.profilePicUrl,
                            timestamp = now
                        )
                    )
                    database.changeLogDao().insertLog(
                        ChangeLogEntity(
                            targetUsername = username,
                            eventType = "following_gained",
                            title = title,
                            newValue = "@${u.username}",
                            timestamp = now,
                            mediaThumbnailPath = u.profilePicUrl?.takeIf { it.isNotBlank() },
                            mediaType = "actor",
                            refId = u.username,
                            subtitleMeta = u.fullName.takeIf { it.isNotBlank() }
                        )
                    )
                    dispatchAlert(
                        targetUsername = username,
                        eventType = "following_gained",
                        title = title,
                        message = desc,
                        timestamp = now,
                        mediaThumbnailPath = u.profilePicUrl?.takeIf { it.isNotBlank() },
                        mediaType = "actor",
                        refId = u.username,
                        subtitleMeta = u.fullName.takeIf { it.isNotBlank() }
                    )
                }

                for (u in confirmedLost) {
                    val title = LanguageManager.getString(context, R.string.notif_following_lost_title, username, u.username)
                    val desc = LanguageManager.getString(context, R.string.notif_following_lost_desc, u.fullName.ifBlank { "@" + u.username })
                    database.followerAuditDao().insertAudit(
                        FollowerAuditEntity(
                            targetUsername = username,
                            eventType = "following_lost",
                            username = u.username,
                            fullName = u.fullName,
                            profilePicUrl = u.profilePicUrl,
                            timestamp = now
                        )
                    )
                    database.changeLogDao().insertLog(
                        ChangeLogEntity(
                            targetUsername = username,
                            eventType = "following_lost",
                            title = title,
                            oldValue = "@${u.username}",
                            timestamp = now,
                            mediaThumbnailPath = u.profilePicUrl?.takeIf { it.isNotBlank() },
                            mediaType = "actor",
                            refId = u.username,
                            subtitleMeta = u.fullName.takeIf { it.isNotBlank() }
                        )
                    )
                    dispatchAlert(
                        targetUsername = username,
                        eventType = "following_lost",
                        title = title,
                        message = desc,
                        timestamp = now,
                        mediaThumbnailPath = u.profilePicUrl?.takeIf { it.isNotBlank() },
                        mediaType = "actor",
                        refId = u.username,
                        subtitleMeta = u.fullName.takeIf { it.isNotBlank() }
                    )
                }
            }

            val newJson = gson.toJson(mergedBaseline.values.toList())
            ArchiveDirectoryManager.saveUserArchiveJson(context, username, "following.json", newJson)
        } catch (e: Exception) {
            AppLogger.w("ProfileInspector", "Failed to inspect following list for @$username: ${e.message}")
        }
    }

    private suspend fun persistAndEnqueuePostPage(
        cleanUser: String,
        rawPosts: List<InstagramPostItem>
    ): Int {
        if (rawPosts.isEmpty()) return 0
        val postDao = database.postDao()
        val existingPostsMap = postDao.getPostsListForUser(cleanUser).associateBy { it.id }
        val postEntities = mutableListOf<PostEntity>()
        val orchestratorQueue = mutableListOf<Pair<PostEntity, List<CarouselSlideHint>>>()

        val hadExistingPosts = existingPostsMap.isNotEmpty()
        val maxExistingPostedAt = existingPostsMap.values.maxOfOrNull { it.postedAt } ?: 0L
        val newlyDiscoveredPosts = mutableListOf<PostEntity>()

        for (rawPost in rawPosts) {
            val existingPost = existingPostsMap[rawPost.shortcode]
            val existingLocalPath = existingPost?.localPath?.takeIf { File(it).exists() && File(it).length() > 0L }
            val existingThumbPath = existingPost?.localThumbPath?.takeIf { File(it).exists() && File(it).length() > 0L }

            val isCarousel = rawPost.mediaType == "carousel" || rawPost.slides.size > 1
            val isVideo = rawPost.mediaType == "video" ||
                rawPost.slides.any { it.mediaType == "video" } ||
                (existingPost?.isVideo == true)
            val resolvedMediaType = when {
                isCarousel -> "carousel"
                isVideo -> "video"
                else -> "image"
            }
            val resolvedSlideCount = maxOf(
                rawPost.slides.size,
                existingPost?.slideCount ?: 1,
                1
            )

            val resolvedCaption = rawPost.caption.cleanDisplayText().ifBlank { existingPost?.caption.orEmpty() }.ifBlank { null }
            val resolvedLikes = if (rawPost.likeCount > 0) rawPost.likeCount else (existingPost?.likeCount ?: 0)
            val resolvedComments = if (rawPost.commentCount > 0) rawPost.commentCount else (existingPost?.commentCount ?: 0)
            val normalizedRawTs = TimestampNormalizer.toEpochMillis(rawPost.timestamp, fallbackMs = 0L)
            val resolvedPostedAt = if (existingPost != null && rawPost.likeCount == 0 && existingPost.postedAt >= TimestampNormalizer.MIN_VALID_EPOCH_MS) {
                existingPost.postedAt
            } else if (normalizedRawTs > 0L) {
                normalizedRawTs
            } else {
                existingPost?.postedAt?.takeIf { it >= TimestampNormalizer.MIN_VALID_EPOCH_MS } ?: System.currentTimeMillis()
            }

            val entity = PostEntity(
                id = rawPost.shortcode,
                username = cleanUser,
                caption = resolvedCaption,
                displayUrl = rawPost.displayUrl.ifBlank { existingPost?.displayUrl.orEmpty() },
                localPath = existingLocalPath,
                isVideo = isVideo,
                likeCount = resolvedLikes,
                commentCount = resolvedComments,
                postedAt = resolvedPostedAt,
                mediaType = resolvedMediaType,
                slideCount = resolvedSlideCount,
                localThumbPath = existingThumbPath,
                durationSeconds = existingPost?.durationSeconds,
                downloadEngine = existingPost?.downloadEngine,
                downloadStatus = if (existingLocalPath != null) "complete" else (existingPost?.downloadStatus ?: "pending")
            )
            postEntities.add(entity)
            orchestratorQueue.add(entity to rawPost.slides)
            if (hadExistingPosts && existingPost == null) {
                val isRecentOrNew = entity.postedAt <= 0L ||
                    maxExistingPostedAt <= 0L ||
                    entity.postedAt >= (maxExistingPostedAt - 24L * 60L * 60L * 1000L)
                if (isRecentOrNew) {
                    newlyDiscoveredPosts.add(entity)
                }
            }
        }

        if (postEntities.isNotEmpty()) {
            for (entity in postEntities) {
                missingPostStreakMap.remove("$cleanUser:${entity.id}")
            }
            postDao.insertPosts(postEntities)
            val activeInDb = postDao.getActivePostsCountForUser(cleanUser).toLong()
            val cur = database.targetDao().getTarget(cleanUser)
            if (cur != null && cur.mediaCount == 0L && activeInDb > 0L) {
                database.targetDao().insertTarget(cur.copy(mediaCount = activeInDb))
            }
            mediaDownloadOrchestrator?.enqueueBatch(cleanUser, orchestratorQueue)

            // Emit rich specific post_added notifications (with media type, thumbnail, caption) — never bulk-spam historical backfills
            if (newlyDiscoveredPosts.isNotEmpty() && newlyDiscoveredPosts.size <= 5) {
                val nowMs = System.currentTimeMillis()
                for (newPost in newlyDiscoveredPosts) {
                    val prevAdded = database.changeLogDao().getLatestLogForEventAndOldValue(cleanUser, "post_added", newPost.id)
                    if (prevAdded != null && (nowMs - prevAdded.timestamp) < POST_VANISHED_DEDUP_WINDOW_MS) continue
                    val typeLabel = when (newPost.mediaType) {
                        "video" -> LanguageManager.getString(context, R.string.notif_media_type_video)
                        "carousel" -> LanguageManager.getString(context, R.string.notif_media_type_carousel)
                        else -> LanguageManager.getString(context, R.string.notif_media_type_photo)
                    }
                    val snippet = newPost.caption?.replace("\n", " ")?.trim()?.take(80).orEmpty()
                    val title = LanguageManager.getString(context, R.string.notif_post_added_title, cleanUser, typeLabel)
                    val desc = if (snippet.isNotBlank()) {
                        LanguageManager.getString(context, R.string.notif_post_added_desc_caption, typeLabel, snippet)
                    } else {
                        LanguageManager.getString(context, R.string.notif_post_added_desc_short, typeLabel, newPost.id)
                    }
                    val thumb = newPost.localThumbPath ?: newPost.localPath ?: newPost.displayUrl.takeIf { it.isNotBlank() }
                    database.changeLogDao().insertLog(
                        ChangeLogEntity(
                            targetUsername = cleanUser,
                            eventType = "post_added",
                            title = title,
                            oldValue = newPost.id,
                            newValue = desc,
                            timestamp = nowMs,
                            mediaThumbnailPath = thumb,
                            mediaType = newPost.mediaType,
                            refId = newPost.id,
                            subtitleMeta = snippet.takeIf { it.isNotBlank() } ?: "/p/${newPost.id}"
                        )
                    )
                    dispatchAlert(
                        targetUsername = cleanUser,
                        eventType = "post_added",
                        title = title,
                        message = desc,
                        timestamp = nowMs,
                        mediaThumbnailPath = thumb,
                        mediaType = newPost.mediaType,
                        refId = newPost.id,
                        subtitleMeta = snippet.takeIf { it.isNotBlank() } ?: "/p/${newPost.id}"
                    )
                }
            } else if (newlyDiscoveredPosts.size > 5) {
                val nowMs = System.currentTimeMillis()
                val firstPost = newlyDiscoveredPosts.first()
                val summaryRef = "post_batch_${cleanUser}_${firstPost.id}"
                val prevSummary = database.changeLogDao().getLatestLogForEventAndOldValue(cleanUser, "post_added", summaryRef)
                if (prevSummary == null || (nowMs - prevSummary.timestamp) >= POST_VANISHED_DEDUP_WINDOW_MS) {
                    val title = LanguageManager.getString(context, R.string.notif_post_added_title, cleanUser, "+${newlyDiscoveredPosts.size}")
                    val desc = "+${newlyDiscoveredPosts.size} (${firstPost.id})"
                    val thumb = firstPost.localThumbPath ?: firstPost.localPath ?: firstPost.displayUrl.takeIf { it.isNotBlank() }
                    database.changeLogDao().insertLog(
                        ChangeLogEntity(
                            targetUsername = cleanUser,
                            eventType = "post_added",
                            title = title,
                            oldValue = summaryRef,
                            newValue = desc,
                            timestamp = nowMs,
                            mediaThumbnailPath = thumb,
                            mediaType = firstPost.mediaType,
                            refId = firstPost.id
                        )
                    )
                    dispatchAlert(
                        targetUsername = cleanUser,
                        eventType = "post_added",
                        title = title,
                        message = desc,
                        timestamp = nowMs,
                        mediaThumbnailPath = thumb,
                        mediaType = firstPost.mediaType,
                        refId = firstPost.id
                    )
                }
            }
        }
        return postEntities.size
    }

    suspend fun archiveHighlightsAndPosts(
        username: String,
        targetId: String? = null,
        cookie: String? = null,
        wasPrivateToPublic: Boolean = false,
        isPrivate: Boolean = false,
        forceFullPagination: Boolean = false,
        postCountDropped: Boolean = false,
        storyGrew: Boolean = false,
        followedByViewer: Boolean = false
    ) {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val job = appBackgroundScope.async {
            archiveHighlightsAndPostsInternal(
                cleanUser = cleanUser,
                targetId = targetId,
                cookie = cookie,
                wasPrivateToPublic = wasPrivateToPublic,
                isPrivate = isPrivate,
                forceFullPagination = forceFullPagination,
                postCountDropped = postCountDropped,
                storyGrew = storyGrew,
                followedByViewer = followedByViewer
            )
        }
        try {
            job.await()
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Caller left composition; background archive continues uninterrupted
        }
    }

    private suspend fun archiveHighlightsAndPostsInternal(
        cleanUser: String,
        targetId: String? = null,
        cookie: String? = null,
        wasPrivateToPublic: Boolean = false,
        isPrivate: Boolean = false,
        forceFullPagination: Boolean = false,
        postCountDropped: Boolean = false,
        storyGrew: Boolean = false,
        followedByViewer: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val archiveMutex = archiveMutexMap.computeIfAbsent(cleanUser) { Mutex() }
        if (wasPrivateToPublic || forceFullPagination) {
            archiveMutex.lock()
        } else if (!archiveMutex.tryLock()) {
            AppLogger.d("ProfileInspector", "archiveHighlightsAndPosts(@$cleanUser) already running; skipping duplicate")
            return@withContext
        }

        try {
            val targetRecord = database.targetDao().getTarget(cleanUser)
            val resolvedPrivate = isPrivate || (targetRecord?.isPrivate == true && !wasPrivateToPublic)
            val effectiveTargetId = targetId ?: targetRecord?.instagramId
            val effectiveCookie = if (targetRecord != null) {
                resolveEffectiveCookie(targetRecord, explicitCookie = cookie)
            } else {
                cookie ?: sessionManager.getCookieString().takeIf { it.isNotBlank() }
            }
            val settings = getSettingsManager()
            val speedPreset = settings.archiverSpeedPreset.value
            val maxPostsLimit = settings.maxPostsSyncLimit.value
            val profileGwPolicy = targetRecord?.apiGatewayPolicy
            val allowStories = targetRecord?.syncStories ?: true
            val allowHighlights = targetRecord?.syncHighlights ?: true
            val allowPosts = targetRecord?.syncPosts ?: true
            val storyIntervalMs = (targetRecord?.storiesCheckIntervalMinutes ?: 15).coerceIn(3, 720) * 60_000L
            val postsIntervalMs = (targetRecord?.postsCheckIntervalMinutes ?: 30).coerceIn(5, 720) * 60_000L

            AppLogger.i(
                "ProfileInspector",
                "archiveHighlightsAndPosts(@$cleanUser) start: wasP2P=$wasPrivateToPublic force=$forceFullPagination private=$resolvedPrivate sess=${targetRecord?.sessionPolicy ?: "AUTO"}(hasCookie=${!effectiveCookie.isNullOrBlank()}) sync[S=$allowStories,H=$allowHighlights,P=$allowPosts] intervals[SH=${storyIntervalMs / 60000}m,P=${postsIntervalMs / 60000}m] api=$profileGwPolicy"
            )

            // 1. Immediately import any media already cached on disk or daemon
            importLocalPostsAndHighlights(cleanUser, effectiveTargetId)
            fetchMediaFromLocalDaemon(cleanUser, effectiveTargetId)

            // Private accounts without a session or not followed by viewer cannot be queried
            val unfollowedPrivateBlocked = resolvedPrivate && !followedByViewer &&
                (unfollowedPrivateUntilMs[cleanUser] ?: 0L) > System.currentTimeMillis()
            if ((resolvedPrivate && effectiveCookie.isNullOrBlank()) || (unfollowedPrivateBlocked && !forceFullPagination && !wasPrivateToPublic)) {
                AppLogger.d("ProfileInspector", "archiveHighlightsAndPosts(@$cleanUser) blocked: private & no session/not followed")
                _postSyncState.value = _postSyncState.value + (cleanUser to PostSyncStatus.REQUIRES_SESSION)
                return@withContext
            }

            // Run Highlights archiving AND Multi-Page Post pagination IN PARALLEL
            _postSyncState.value = _postSyncState.value + (cleanUser to PostSyncStatus.SYNCING)
            val expectedTotal = targetRecord?.mediaCount ?: 0L
            val existingPostsCount = database.postDao().getActivePostsCountForUser(cleanUser)
            val knownZeroPosts = targetRecord != null && targetRecord.lastCheckedAt != null && expectedTotal == 0L
            val nowStartMs = System.currentTimeMillis()
            val lastPostsAt = lastPostsSyncCheckMs[cleanUser] ?: 0L
            val postsIntervalDue = lastPostsAt == 0L || (nowStartMs - lastPostsAt >= postsIntervalMs)
            val needsFullPagination = forceFullPagination ||
                wasPrivateToPublic ||
                (!knownZeroPosts && existingPostsCount == 0 && postsIntervalDue) ||
                (expectedTotal > 0L && existingPostsCount.toLong() < expectedTotal && (maxPostsLimit == 0 || existingPostsCount < maxPostsLimit) && postsIntervalDue)

            val (hlCount, fetchedCount) = coroutineScope {
                val activeStoriesJob = async {
                    try {
                        if (allowStories && targetRecord != null && !unfollowedPrivateBlocked) {
                            val nowStoryMs = System.currentTimeMillis()
                            val canFetchActiveStories = !effectiveCookie.isNullOrBlank() ||
                                instagramEngine.isGatewayOperational(com.instalogger.app.engine.gateway.GatewayFeature.STORIES, profileGwPolicy)
                            if (!canFetchActiveStories) {
                                lastActiveStoriesCheckMs[cleanUser] = nowStoryMs
                                AppLogger.d("ProfileInspector", "Active stories sync skipped for @$cleanUser (sessionless & Cloud API stories off)")
                            } else {
                                val lastStoryAt = lastActiveStoriesCheckMs[cleanUser] ?: 0L
                                val shouldCheckStories = storyGrew ||
                                    forceFullPagination ||
                                    wasPrivateToPublic ||
                                    lastStoryAt == 0L ||
                                    (nowStoryMs - lastStoryAt >= storyIntervalMs)
                                if (shouldCheckStories) {
                                    val storiesResult = syncAndArchiveActiveStoriesInternal(
                                        target = targetRecord.copy(instagramId = effectiveTargetId ?: targetRecord.instagramId),
                                        cookie = effectiveCookie,
                                        notifyChanges = !wasPrivateToPublic,
                                        forceFresh = wasPrivateToPublic || forceFullPagination || storyGrew
                                    )
                                    // Advance full cooldown on authoritative/non-empty result; enforce 5m retry floor on transient failures so WebView never spins every 60s
                                    if (storiesResult.second || storiesResult.first.isNotEmpty()) {
                                        lastActiveStoriesCheckMs[cleanUser] = nowStoryMs
                                    } else {
                                        val retryFloorMs = 5L * 60_000L
                                        lastActiveStoriesCheckMs[cleanUser] = (nowStoryMs - storyIntervalMs + retryFloorMs).coerceAtMost(nowStoryMs)
                                    }
                                }
                            }
                        }
                    } catch (e: Exception) {
                        AppLogger.w("ProfileInspector", "Active stories parallel job failed for @$cleanUser: ${e.message}")
                    }
                }

                val highlightsJob = async {
                    var count = 0
                    if (!allowHighlights) {
                        AppLogger.d("ProfileInspector", "Highlights sync disabled for @$cleanUser; skipping")
                        return@async 0
                    }
                    try {
                        val highlightDao = database.highlightDao()
                        val existingHighlights = highlightDao.getHighlightsListForUser(cleanUser)
                        val existingById = existingHighlights.associateBy { it.id }
                        val hadHighlightBaseline = existingHighlights.isNotEmpty()
                        val nowMs = System.currentTimeMillis()
                        val lastTrayAt = lastHighlightTrayCheckMs[cleanUser] ?: 0L
                        val neverCheckedTray = lastTrayAt == 0L
                        val shouldQueryTray = wasPrivateToPublic ||
                            forceFullPagination ||
                            neverCheckedTray ||
                            (nowMs - lastTrayAt >= storyIntervalMs)

                        val highlightEntities = if (shouldQueryTray) {
                            val trayResult = instagramEngine.fetchUserHighlightsDetailed(
                                userId = effectiveTargetId,
                                cookieString = effectiveCookie,
                                username = cleanUser,
                                isPrivate = resolvedPrivate,
                                profileGatewayPolicy = profileGwPolicy,
                                forceFresh = wasPrivateToPublic || forceFullPagination
                            )
                            val highlights = trayResult.highlights
                            // Advance full cooldown on authoritative/non-empty result; enforce 5m retry floor on transient failures
                            if (trayResult.authoritative || highlights.isNotEmpty()) {
                                lastHighlightTrayCheckMs[cleanUser] = nowMs
                            } else {
                                val retryFloorMs = 5L * 60_000L
                                lastHighlightTrayCheckMs[cleanUser] = (nowMs - storyIntervalMs + retryFloorMs).coerceAtMost(nowMs)
                                AppLogger.w("ProfileInspector", "Highlights tray non-authoritative/empty for @$cleanUser (wasP2P=$wasPrivateToPublic); cooling down 5m before retry")
                            }
                            if (trayResult.authoritative && hadHighlightBaseline) {
                                val liveHlIds = highlights.map { it.id }.toHashSet()
                                for (liveId in liveHlIds) {
                                    missingHighlightTrayStrikes.remove("$cleanUser:$liveId")
                                }
                                for (oldHl in existingHighlights) {
                                    if (!oldHl.isVanished && oldHl.id !in liveHlIds) {
                                        val strikeKey = "$cleanUser:${oldHl.id}"
                                        val strikes = (missingHighlightTrayStrikes[strikeKey] ?: 0) + 1
                                        if (strikes < HIGHLIGHT_VANISH_CONFIRM_SCANS) {
                                            missingHighlightTrayStrikes[strikeKey] = strikes
                                            AppLogger.d(
                                                "ProfileInspector",
                                                "Highlight vanish confirmation $strikes/$HIGHLIGHT_VANISH_CONFIRM_SCANS for '${oldHl.title}' (@$cleanUser)"
                                            )
                                            continue
                                        }
                                        missingHighlightTrayStrikes.remove(strikeKey)
                                        highlightDao.markHighlightVanished(oldHl.id, nowMs)
                                        val title = LanguageManager.getString(
                                            context,
                                            R.string.notif_highlight_vanished_title,
                                            cleanUser
                                        )
                                        val desc = LanguageManager.getString(
                                            context,
                                            R.string.notif_highlight_vanished_desc,
                                            oldHl.title
                                        )
                                        val thumb = oldHl.localCoverPath ?: oldHl.coverUrl.takeIf { it.isNotBlank() }
                                        database.changeLogDao().insertLog(
                                            ChangeLogEntity(
                                                targetUsername = cleanUser,
                                                eventType = "highlight_vanished",
                                                title = title,
                                                oldValue = oldHl.title,
                                                newValue = desc,
                                                timestamp = nowMs,
                                                mediaThumbnailPath = thumb,
                                                mediaType = "highlight",
                                                refId = oldHl.id,
                                                subtitleMeta = oldHl.title
                                            )
                                        )
                                        dispatchAlert(
                                            targetUsername = cleanUser,
                                            eventType = "highlight_vanished",
                                            title = title,
                                            message = desc,
                                            timestamp = nowMs,
                                            mediaThumbnailPath = thumb,
                                            mediaType = "highlight",
                                            refId = oldHl.id,
                                            subtitleMeta = oldHl.title
                                        )
                                    }
                                }
                            }
                            if (highlights.isNotEmpty()) {
                                count = highlights.size
                                val vaultManager = VaultStorageManager.getInstance(context)

                                // Phase A: Archive covers in parallel into hardware Vault
                                val coverSem = Semaphore(speedPreset.downloadWorkers.coerceIn(2, 10))
                                val mapped = highlights.map { hl ->
                                    async {
                                        coverSem.withPermit {
                                            var localCover: String? = null
                                            val safeId = hl.id.replace(":", "_")
                                            val existingVaultCover = vaultManager.getVaultMediaFile(cleanUser, "highlights", "${safeId}_cover.jpg")
                                            if (existingVaultCover != null && vaultManager.readEncryptedFile(existingVaultCover) != null) {
                                                localCover = existingVaultCover.absolutePath
                                            } else if (!hl.coverUrl.isNullOrBlank()) {
                                                val tempCover = File(context.cacheDir, "hl_cover_${safeId}_${System.currentTimeMillis()}.jpg")
                                                try {
                                                    instagramEngine.downloadImage(hl.coverUrl, tempCover)
                                                    val valid = com.instalogger.app.engine.media.MediaFileValidator.validateAndHash(tempCover)
                                                    if (valid != null && !valid.isVideo) {
                                                        val encCover = vaultManager.saveEncryptedFile(cleanUser, "highlights", "${safeId}_cover.jpg", tempCover.readBytes())
                                                        localCover = encCover.absolutePath
                                                    }
                                                } catch (e: Exception) {
                                                    AppLogger.w("ProfileInspector", "Highlight cover download error ($safeId): ${e.message}")
                                                } finally {
                                                    try { tempCover.delete() } catch (_: Exception) {}
                                                }
                                            }

                                            HighlightEntity(
                                                id = hl.id,
                                                username = cleanUser,
                                                title = hl.title.cleanDisplayText(),
                                                coverUrl = hl.coverUrl ?: "",
                                                localCoverPath = localCover,
                                                mediaCount = hl.mediaCount,
                                                archivedAt = existingById[hl.id]?.archivedAt ?: nowMs,
                                                isVanished = false,
                                                vanishedAt = null
                                            )
                                        }
                                    }
                                }.awaitAll()

                                if (mapped.isNotEmpty()) {
                                    highlightDao.insertHighlights(mapped)
                                    // Notify for newly added highlights when baseline already existed
                                    if (hadHighlightBaseline && !wasPrivateToPublic) {
                                        for (hlEnt in mapped) {
                                            if (hlEnt.id !in existingById) {
                                                val title = LanguageManager.getString(
                                                    context,
                                                    R.string.notif_highlight_added_title,
                                                    cleanUser
                                                )
                                                val desc = LanguageManager.getString(
                                                    context,
                                                    R.string.notif_highlight_added_desc,
                                                    hlEnt.title,
                                                    hlEnt.mediaCount
                                                )
                                                val thumb = hlEnt.localCoverPath ?: hlEnt.coverUrl.takeIf { it.isNotBlank() }
                                                database.changeLogDao().insertLog(
                                                    ChangeLogEntity(
                                                        targetUsername = cleanUser,
                                                        eventType = "highlight_added",
                                                        title = title,
                                                        oldValue = null,
                                                        newValue = hlEnt.title,
                                                        timestamp = nowMs,
                                                        mediaThumbnailPath = thumb,
                                                        mediaType = "highlight",
                                                        refId = hlEnt.id,
                                                        subtitleMeta = hlEnt.title
                                                    )
                                                )
                                                dispatchAlert(
                                                    targetUsername = cleanUser,
                                                    eventType = "highlight_added",
                                                    title = title,
                                                    message = desc,
                                                    timestamp = nowMs,
                                                    mediaThumbnailPath = thumb,
                                                    mediaType = "highlight",
                                                    refId = hlEnt.id,
                                                    subtitleMeta = hlEnt.title
                                                )
                                            }
                                        }
                                    }
                                }
                                mapped
                            } else {
                                existingHighlights.filter { !it.isVanished }
                            }
                        } else {
                            count = existingHighlights.size
                            existingHighlights.filter { !it.isVanished }
                        }

                        val canFetchHighlightItems = !effectiveCookie.isNullOrBlank() ||
                            instagramEngine.isGatewayOperational(com.instalogger.app.engine.gateway.GatewayFeature.HIGHLIGHTS, profileGwPolicy)
                        if (highlightEntities.isNotEmpty() && (canFetchHighlightItems || forceFullPagination)) {
                            // Phase B: Diff & queue stories inside each highlight tray (respecting manual pause)
                            val highlightsNeedingArchive = highlightEntities.filter { hlEntity ->
                                val cachedMedia = highlightDao.getMediaListForHighlight(hlEntity.id)
                                if (wasPrivateToPublic || cachedMedia.isEmpty()) return@filter true
                                val countChanged = hlEntity.mediaCount > 0 && hlEntity.mediaCount != cachedMedia.count { !it.isVanished }
                                val anyMissingVault = cachedMedia.any { item ->
                                    !item.isVanished &&
                                        item.downloadStatus !in setOf("paused", "cancelled") && (
                                        item.localPath.startsWith("http") ||
                                            !File(item.localPath).exists() ||
                                            File(item.localPath).length() == 0L
                                        )
                                }
                                forceFullPagination || countChanged || anyMissingVault
                            }

                            if (highlightsNeedingArchive.isNotEmpty()) {
                                AppLogger.i(
                                    "ProfileInspector",
                                    "Highlights Phase B (@$cleanUser): fetching/archiving ${highlightsNeedingArchive.size}/${highlightEntities.size} trays (wasP2P=$wasPrivateToPublic)"
                                )
                                val storySem = Semaphore(2)
                                highlightsNeedingArchive.map { hlEntity ->
                                    async {
                                        storySem.withPermit {
                                            try {
                                                archiveHighlightStoriesForEntity(
                                                    highlight = hlEntity,
                                                    cookie = effectiveCookie,
                                                    notifyChanges = hadHighlightBaseline && !wasPrivateToPublic,
                                                    userInitiated = wasPrivateToPublic,
                                                    profileGatewayPolicy = profileGwPolicy,
                                                    forceFresh = wasPrivateToPublic || forceFullPagination
                                                )
                                            } catch (e: Exception) {
                                                if (e is kotlinx.coroutines.CancellationException) throw e
                                                AppLogger.w("ProfileInspector", "Highlight stories error (${hlEntity.id}): ${e.message}")
                                            }
                                        }
                                    }
                                }.awaitAll()
                            }
                            // Ensure any pending highlight media items already in DB are also queued into the download orchestrator
                            mediaDownloadOrchestrator?.enqueuePendingHighlightsForUser(cleanUser, userInitiated = wasPrivateToPublic)
                        }
                    } catch (e: Exception) {
                        AppLogger.w("ProfileInspector", "Highlights parallel job failed for @$cleanUser: ${e.message}")
                    }
                    count
                }

                val postsJob = async {
                    if (!allowPosts) {
                        AppLogger.d("ProfileInspector", "Posts sync disabled for @$cleanUser; skipping")
                        _postSyncState.value = _postSyncState.value + (cleanUser to PostSyncStatus.COMPLETED)
                        return@async 0
                    }
                    if (knownZeroPosts && !forceFullPagination && !wasPrivateToPublic && !postCountDropped) {
                        _postSyncState.value = _postSyncState.value + (cleanUser to PostSyncStatus.COMPLETED)
                        return@async 0
                    }
                    if (!postsIntervalDue && !forceFullPagination && !wasPrivateToPublic && !postCountDropped && existingPostsCount > 0) {
                        AppLogger.d("ProfileInspector", "Posts sync cooldown active for @$cleanUser (${(nowStartMs - lastPostsAt) / 60000}m/${postsIntervalMs / 60000}m); skipping")
                        _postSyncState.value = _postSyncState.value + (cleanUser to PostSyncStatus.COMPLETED)
                        return@async existingPostsCount
                    }
                    var count = 0
                    val postResult = if (needsFullPagination) {
                        val effectiveTargetTotal = if (maxPostsLimit > 0 && expectedTotal > 0L) {
                            minOf(expectedTotal.toInt(), maxPostsLimit)
                        } else if (expectedTotal > 0L) {
                            expectedTotal.toInt()
                        } else {
                            maxPostsLimit
                        }
                        _postBackfillProgress.value = _postBackfillProgress.value + (cleanUser to (existingPostsCount to effectiveTargetTotal))
                        instagramEngine.fetchAllPostsPaginated(
                            userId = effectiveTargetId,
                            username = cleanUser,
                            cookieString = effectiveCookie,
                            maxPosts = maxPostsLimit,
                            expectedTotal = expectedTotal,
                            isPrivate = resolvedPrivate,
                            pageDelayMs = speedPreset.pageDelayMs,
                            profileGatewayPolicy = profileGwPolicy
                        ) { pageItems, discoveredTotal ->
                            persistAndEnqueuePostPage(cleanUser, pageItems)
                            val liveInDb = database.postDao().getActivePostsCountForUser(cleanUser)
                            val displayTotal = maxOf(effectiveTargetTotal, liveInDb, discoveredTotal)
                            _postBackfillProgress.value = _postBackfillProgress.value + (cleanUser to (maxOf(liveInDb, discoveredTotal) to displayTotal))
                        }
                    } else {
                        instagramEngine.fetchRecentPostsDetailed(
                            userId = effectiveTargetId,
                            username = cleanUser,
                            cookieString = effectiveCookie,
                            limit = 24,
                            isPrivate = resolvedPrivate,
                            profileGatewayPolicy = profileGwPolicy,
                            forceFresh = forceFullPagination || wasPrivateToPublic
                        )
                    }

                    when (postResult) {
                        is PostFetchResult.RateLimited -> {
                            _postSyncState.value = _postSyncState.value + (cleanUser to PostSyncStatus.RATE_LIMITED)
                        }
                        is PostFetchResult.RequiresSession -> {
                            if (resolvedPrivate) {
                                unfollowedPrivateUntilMs[cleanUser] = System.currentTimeMillis() + UNFOLLOWED_PRIVATE_COOLDOWN_MS
                            }
                            val status = if (resolvedPrivate) PostSyncStatus.REQUIRES_SESSION else PostSyncStatus.FAILED
                            _postSyncState.value = _postSyncState.value + (cleanUser to status)
                        }
                        is PostFetchResult.Error -> {
                            // Do NOT stamp lastPostsSyncCheckMs on failure so the next poll retries promptly!
                            if (postCountDropped) {
                                verifyAndHandleMissingPosts(
                                    cleanUser = cleanUser,
                                    liveCodes = emptySet(),
                                    completeByApi = false,
                                    completeSmallProfile = false,
                                    postCountDropped = true,
                                    expectedTotal = expectedTotal,
                                    effectiveCookie = effectiveCookie,
                                    resolvedPrivate = resolvedPrivate
                                )
                            }
                            _postSyncState.value = _postSyncState.value + (cleanUser to PostSyncStatus.FAILED)
                        }
                        is PostFetchResult.Success -> {
                            lastPostsSyncCheckMs[cleanUser] = System.currentTimeMillis()
                            val rawPosts = postResult.posts
                            count = rawPosts.size
                            if (!needsFullPagination && rawPosts.isNotEmpty()) {
                                persistAndEnqueuePostPage(cleanUser, rawPosts)
                            }

                            val liveCodes = rawPosts.map { it.shortcode }.toHashSet()
                            for (code in liveCodes) {
                                missingPostStreakMap.remove("$cleanUser:$code")
                            }

                            // Strictly determine whether we should probe candidate missing posts.
                            // NEVER rely on `maxPostsLimit == 0` alone — partial recent fetches (e.g., 24 posts)
                            // or interrupted pagination MUST NOT mark older posts vanished.
                            val completeByApi = postResult.isCompleteFeed
                            val completeSmallProfile = rawPosts.isNotEmpty() &&
                                expectedTotal > 0L &&
                                rawPosts.size.toLong() >= expectedTotal &&
                                (maxPostsLimit == 0 || expectedTotal <= maxPostsLimit.toLong())
                            val shouldEvaluateCandidates = (rawPosts.isNotEmpty() && (
                                completeByApi ||
                                    completeSmallProfile ||
                                    (postCountDropped && needsFullPagination)
                                )) || (rawPosts.isEmpty() && postCountDropped)

                            if (shouldEvaluateCandidates) {
                                verifyAndHandleMissingPosts(
                                    cleanUser = cleanUser,
                                    liveCodes = liveCodes,
                                    completeByApi = completeByApi,
                                    completeSmallProfile = completeSmallProfile,
                                    postCountDropped = postCountDropped,
                                    expectedTotal = expectedTotal,
                                    effectiveCookie = effectiveCookie,
                                    resolvedPrivate = resolvedPrivate
                                )
                            }

                            // Reconcile stale Instagram mediaCount when full feed pagination finished authoritatively
                            if (completeByApi && rawPosts.isNotEmpty()) {
                                val currentTarget = database.targetDao().getTarget(cleanUser)
                                if (currentTarget != null && currentTarget.mediaCount != rawPosts.size.toLong()) {
                                    database.targetDao().updateTarget(
                                        currentTarget.copy(mediaCount = rawPosts.size.toLong())
                                    )
                                }
                            }

                            // Also resume any previously pending/failed posts in DB
                            mediaDownloadOrchestrator?.enqueuePendingForUser(cleanUser)

                            val status = if (rawPosts.isEmpty() && resolvedPrivate && effectiveCookie.isNullOrBlank()) {
                                PostSyncStatus.REQUIRES_SESSION
                            } else {
                                PostSyncStatus.COMPLETED
                            }
                            _postSyncState.value = _postSyncState.value + (cleanUser to status)
                        }
                    }
                    count
                }

                activeStoriesJob.await()
                highlightsJob.await() to postsJob.await()
            }

            // If account was private and became public, dispatch a special success alert
            if (wasPrivateToPublic) {
                val now = System.currentTimeMillis()
                val title = LanguageManager.getString(context, R.string.notif_public_archived_title, cleanUser)
                val message = LanguageManager.getString(context, R.string.notif_public_archived_desc, hlCount, fetchedCount)
                dispatchAlert(
                    targetUsername = cleanUser,
                    eventType = "privacy_change",
                    title = title,
                    message = message,
                    timestamp = now
                )
            }
        } catch (e: Exception) {
            _postSyncState.value = _postSyncState.value + (cleanUser to PostSyncStatus.FAILED)
            AppLogger.e("ProfileInspector", "archiveHighlightsAndPosts(@$cleanUser) failed: ${e.message}")
        } finally {
            _postBackfillProgress.value = _postBackfillProgress.value - cleanUser
            archiveMutex.unlock()
        }
    }

    suspend fun backfillUnarchivedContent(target: TargetEntity): Boolean = withContext(Dispatchers.IO) {
        val cleanUser = target.username.trim().trimStart('@').lowercase()
        if (isTargetDeleted(cleanUser)) return@withContext false
        val hasSession = !resolveEffectiveCookie(target).isNullOrBlank()
        if (target.isPrivate && !hasSession) return@withContext false
        if (target.isPrivate && (unfollowedPrivateUntilMs[cleanUser] ?: 0L) > System.currentTimeMillis()) {
            return@withContext false
        }

        val posts = database.postDao().getPostsListForUser(cleanUser)
        val activePosts = posts.filter { !it.isVanished }
        val pendingDownloads = posts.count { post ->
            val fileOk = !post.localPath.isNullOrBlank() &&
                File(post.localPath).exists() &&
                File(post.localPath).length() > 0L
            !fileOk || post.downloadStatus != "complete"
        }

        val maxLimit = getSettingsManager().maxPostsSyncLimit.value
        val effectiveExpected = when {
            target.mediaCount <= 0L -> 0L
            maxLimit > 0 -> minOf(target.mediaCount, maxLimit.toLong())
            else -> target.mediaCount
        }
        val nowMs = System.currentTimeMillis()
        val postsIntervalMs = target.postsCheckIntervalMinutes.coerceIn(5, 720) * 60_000L
        val lastPostsAt = lastPostsSyncCheckMs[cleanUser] ?: 0L
        val postsIntervalDue = lastPostsAt == 0L || (nowMs - lastPostsAt >= postsIntervalMs)
        val missingPosts = target.syncPosts && postsIntervalDue && (
            (effectiveExpected > 0L && activePosts.size.toLong() < effectiveExpected) ||
                (activePosts.isEmpty() && target.mediaCount > 0L)
            )

        val highlights = database.highlightDao().getHighlightsListForUser(cleanUser)
        val storyIntervalMs = target.storiesCheckIntervalMinutes.coerceIn(3, 720) * 60_000L
        val lastTrayCheckAt = lastHighlightTrayCheckMs[cleanUser] ?: 0L
        val trayCheckDue = target.syncHighlights && (lastTrayCheckAt == 0L || (nowMs - lastTrayCheckAt >= storyIntervalMs))
        val missingHighlights = trayCheckDue
        val hasEmptyHighlightStories = target.syncHighlights && highlights.any { hl ->
            !hl.isVanished && database.highlightDao().getMediaListForHighlight(hl.id).isEmpty()
        }
        val pendingHighlightDownloads = if (target.syncHighlights || target.syncStories) {
            (database.highlightDao().getAllHighlightMediaListForUser(cleanUser) +
                database.highlightDao().getArchivedStoriesListForUser(cleanUser)).count { item ->
                if (item.isVanished || item.downloadStatus in setOf("paused", "cancelled")) return@count false
                val fileOk = !item.localPath.startsWith("http") &&
                    File(item.localPath).exists() &&
                    File(item.localPath).length() > 0L
                !fileOk || item.downloadStatus != "complete"
            }
        } else 0

        if (pendingDownloads > 0 && mediaDownloadOrchestrator?.isAutoQueueSuppressed() != true) {
            mediaDownloadOrchestrator?.enqueuePendingForUser(cleanUser)
        }
        if (pendingHighlightDownloads > 0 && mediaDownloadOrchestrator?.isAutoQueueSuppressed() != true) {
            mediaDownloadOrchestrator?.enqueuePendingHighlightsForUser(cleanUser)
        }

        if (missingPosts || missingHighlights || hasEmptyHighlightStories) {
            AppLogger.i(
                "ProfileInspector",
                "Auto-backfill @$cleanUser: posts=${posts.size}/${target.mediaCount} pendingDl=$pendingDownloads pendingHlDl=$pendingHighlightDownloads highlights=${highlights.size} emptyHl=$hasEmptyHighlightStories"
            )
            archiveHighlightsAndPosts(
                username = cleanUser,
                targetId = target.instagramId,
                cookie = resolveEffectiveCookie(target),
                wasPrivateToPublic = false,
                isPrivate = target.isPrivate,
                forceFullPagination = missingPosts
            )
            return@withContext true
        }
        pendingDownloads > 0 || pendingHighlightDownloads > 0
    }

    suspend fun syncAllPostsNow(username: String): PostSyncStatus = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val target = database.targetDao().getTarget(cleanUser)
        val cookie = resolveEffectiveCookie(target)
        archiveHighlightsAndPosts(
            username = cleanUser,
            targetId = target?.instagramId,
            cookie = cookie,
            wasPrivateToPublic = false,
            isPrivate = target?.isPrivate ?: false,
            forceFullPagination = true
        )
        mediaDownloadOrchestrator?.enqueuePendingForUser(cleanUser, userInitiated = true)
        _postSyncState.value[cleanUser] ?: PostSyncStatus.FAILED
    }

    private suspend fun archiveHighlightStoriesForEntity(
        highlight: HighlightEntity,
        cookie: String?,
        notifyChanges: Boolean = false,
        userInitiated: Boolean = false,
        profileGatewayPolicy: String? = null,
        forceFresh: Boolean = false
    ): List<HighlightMediaEntity> = withContext(Dispatchers.IO) {
        val cleanUser = highlight.username.trim().trimStart('@').lowercase()
        val dao = database.highlightDao()
        val existingMedia = dao.getMediaListForHighlight(highlight.id)
        val existingById = existingMedia.associateBy { it.id }
        val existingByNormId = existingMedia.associateBy { normalizeMediaId(it.id) }
        val effectiveGwPolicy = profileGatewayPolicy ?: database.targetDao().getTarget(cleanUser)?.apiGatewayPolicy

        val stories = instagramEngine.fetchHighlightStories(
            highlightId = highlight.id,
            cookieString = cookie,
            username = cleanUser,
            profileGatewayPolicy = effectiveGwPolicy,
            forceFresh = forceFresh
        )
        if (stories.isEmpty()) {
            AppLogger.w("ProfileInspector", "archiveHighlightStories('${highlight.title}', @$cleanUser, id=${highlight.id}): 0 items returned (cached=${existingMedia.size})")
            return@withContext existingMedia
        }

        val nowMs = System.currentTimeMillis()
        val vaultManager = VaultStorageManager.getInstance(context)
        val safeHlId = highlight.id.replace(":", "_")
        val mediaEntities = mutableListOf<HighlightMediaEntity>()
        val unarchivedToQueue = mutableListOf<HighlightMediaEntity>()
        val newlyAddedItems = mutableListOf<HighlightMediaEntity>()

        for (story in stories) {
            val normId = normalizeMediaId(story.id)
            val prev = existingById[story.id] ?: existingByNormId[normId]
            val canonicalId = prev?.id ?: story.id
            val ext = if (story.mediaType == "video") "mp4" else "jpg"
            val fileName = "${safeHlId}_${canonicalId}.$ext"
            val existingVault = vaultManager.getVaultMediaFile(cleanUser, "highlights", fileName)
            val prevLocalFile = prev?.localPath?.takeIf { !it.startsWith("http") }?.let { File(it) }
                ?.takeIf { it.exists() && it.length() > 0L }

            val archivedFile = when {
                existingVault != null && existingVault.exists() && existingVault.length() > 0L -> existingVault
                prevLocalFile != null -> prevLocalFile
                else -> null
            }

            val localPath = archivedFile?.absolutePath ?: story.mediaUrl
            val fileSize = archivedFile?.length() ?: prev?.fileSize ?: 0L
            val downloadStatus = when {
                archivedFile != null -> "complete"
                prev?.downloadStatus in setOf("paused", "cancelled") -> prev!!.downloadStatus
                else -> "pending"
            }

            val normalizedTakenAt = TimestampNormalizer.toEpochMillis(
                story.takenAt,
                fallbackMs = prev?.takenAt?.let { TimestampNormalizer.toEpochMillis(it, 0L) }?.takeIf { it > 0L }
                    ?: prev?.archivedAt?.takeIf { it >= TimestampNormalizer.MIN_VALID_EPOCH_MS }
                    ?: nowMs
            )

            val ent = HighlightMediaEntity(
                id = canonicalId,
                highlightId = highlight.id,
                username = cleanUser,
                mediaType = story.mediaType,
                mediaUrl = story.mediaUrl,
                localPath = localPath,
                takenAt = normalizedTakenAt,
                fileSize = fileSize,
                isVanished = false,
                vanishedAt = null,
                archivedAt = prev?.archivedAt ?: nowMs,
                downloadStatus = downloadStatus
            )
            mediaEntities.add(ent)
            if (prev == null) {
                newlyAddedItems.add(ent)
            }
            if (archivedFile == null && downloadStatus !in setOf("paused", "cancelled")) {
                unarchivedToQueue.add(ent)
            }
        }

        if (mediaEntities.isNotEmpty()) {
            dao.insertHighlightMedia(mediaEntities)

            // Route all unarchived highlight items through the unified MediaDownloadOrchestrator
            if (unarchivedToQueue.isNotEmpty()) {
                mediaDownloadOrchestrator?.enqueueHighlightMediaBatch(
                    items = unarchivedToQueue,
                    highlightTitle = highlight.title,
                    userInitiated = userInitiated
                )
            }

            val liveNormIds = mediaEntities.map { normalizeMediaId(it.id) }.toHashSet()
            for (nid in liveNormIds) {
                missingHighlightItemStrikes.remove("${highlight.id}:$nid")
            }

            // Completeness guard: NEVER mark items vanished when Instagram returned a partial/truncated slice
            // (e.g. highlight.mediaCount is 9 but fetchHighlightStories returned fewer items).
            val isTruncatedResponse = highlight.mediaCount > 0 && stories.size < highlight.mediaCount
            val confirmedRemoved = mutableListOf<HighlightMediaEntity>()

            if (isTruncatedResponse) {
                AppLogger.d(
                    "ProfileInspector",
                    "Highlight '${highlight.title}' (@$cleanUser) partial response (${stories.size}/${highlight.mediaCount}); skipping vanish detection to prevent false positives"
                )
            } else {
                val missingNow = existingMedia.filter { !it.isVanished && normalizeMediaId(it.id) !in liveNormIds }
                for (rem in missingNow) {
                    val strikeKey = "${highlight.id}:${normalizeMediaId(rem.id)}"
                    val strikes = (missingHighlightItemStrikes[strikeKey] ?: 0) + 1
                    if (strikes >= HIGHLIGHT_VANISH_CONFIRM_SCANS) {
                        missingHighlightItemStrikes.remove(strikeKey)
                        confirmedRemoved.add(rem)
                    } else {
                        missingHighlightItemStrikes[strikeKey] = strikes
                        AppLogger.d(
                            "ProfileInspector",
                            "Highlight item vanish confirmation $strikes/$HIGHLIGHT_VANISH_CONFIRM_SCANS in '${highlight.title}' (${rem.id})"
                        )
                    }
                }
            }

            if (existingMedia.isNotEmpty() && notifyChanges) {
                if (newlyAddedItems.isNotEmpty()) {
                    val firstAdded = newlyAddedItems.first()
                    val thumb = firstAdded.localPath.takeIf { it.isNotBlank() }
                        ?: highlight.localCoverPath
                        ?: highlight.coverUrl.takeIf { it.isNotBlank() }
                    val mType = if (firstAdded.mediaType == "video") "highlight_video" else "highlight_image"
                    val title = LanguageManager.getString(context, R.string.notif_highlight_updated_title, cleanUser)
                    val desc = LanguageManager.getString(context, R.string.notif_highlight_updated_desc, highlight.title, newlyAddedItems.size)
                    database.changeLogDao().insertLog(
                        ChangeLogEntity(
                            targetUsername = cleanUser,
                            eventType = "highlight_updated",
                            title = title,
                            oldValue = existingMedia.size.toString(),
                            newValue = "${highlight.title} (+${newlyAddedItems.size})",
                            timestamp = nowMs,
                            mediaThumbnailPath = thumb,
                            mediaType = mType,
                            refId = highlight.id,
                            subtitleMeta = highlight.title
                        )
                    )
                    dispatchAlert(
                        targetUsername = cleanUser,
                        eventType = "highlight_updated",
                        title = title,
                        message = desc,
                        timestamp = nowMs,
                        mediaThumbnailPath = thumb,
                        mediaType = mType,
                        refId = highlight.id,
                        subtitleMeta = highlight.title
                    )
                }
                if (confirmedRemoved.isNotEmpty()) {
                    for (rem in confirmedRemoved) {
                        dao.markHighlightMediaVanished(rem.id, nowMs)
                    }
                    val firstRem = confirmedRemoved.first()
                    val thumb = firstRem.localPath.takeIf { it.isNotBlank() }
                        ?: highlight.localCoverPath
                        ?: highlight.coverUrl.takeIf { it.isNotBlank() }
                    val mType = if (firstRem.mediaType == "video") "highlight_video" else "highlight_image"
                    val title = LanguageManager.getString(context, R.string.notif_highlight_item_vanished_title, cleanUser)
                    val desc = LanguageManager.getString(context, R.string.notif_highlight_item_vanished_desc, highlight.title, confirmedRemoved.size)
                    database.changeLogDao().insertLog(
                        ChangeLogEntity(
                            targetUsername = cleanUser,
                            eventType = "highlight_item_vanished",
                            title = title,
                            oldValue = highlight.title,
                            newValue = desc,
                            timestamp = nowMs,
                            mediaThumbnailPath = thumb,
                            mediaType = mType,
                            refId = highlight.id,
                            subtitleMeta = highlight.title
                        )
                    )
                    dispatchAlert(
                        targetUsername = cleanUser,
                        eventType = "highlight_item_vanished",
                        title = title,
                        message = desc,
                        timestamp = nowMs,
                        mediaThumbnailPath = thumb,
                        mediaType = mType,
                        refId = highlight.id,
                        subtitleMeta = highlight.title
                    )
                }
            } else if (confirmedRemoved.isNotEmpty()) {
                for (rem in confirmedRemoved) {
                    dao.markHighlightMediaVanished(rem.id, nowMs)
                }
            }

            if (highlight.mediaCount < mediaEntities.size) {
                dao.insertHighlights(listOf(highlight.copy(mediaCount = mediaEntities.size)))
            }
        }
        dao.getMediaListForHighlight(highlight.id)
    }

    suspend fun fetchHighlightMediaOnDemand(highlight: HighlightEntity): List<HighlightMediaEntity> = withContext(Dispatchers.IO) {
        val cached = database.highlightDao().getMediaListForHighlight(highlight.id)
        val anyMissing = cached.any {
            !it.isVanished &&
                it.downloadStatus !in setOf("paused", "cancelled") &&
                (it.localPath.startsWith("http") || !File(it.localPath).exists() || File(it.localPath).length() == 0L)
        }
        if (!highlight.isVanished && cached.isNotEmpty() && !anyMissing) return@withContext cached
        val target = database.targetDao().getTarget(highlight.username.trim().trimStart('@').lowercase())
        val cookie = resolveEffectiveCookie(target)
        val fresh = archiveHighlightStoriesForEntity(
            highlight = highlight,
            cookie = cookie,
            notifyChanges = false,
            userInitiated = true
        )
        if (fresh.isNotEmpty()) {
            // Self-heal highlight if it was previously falsely marked vanished
            if (highlight.isVanished) {
                database.highlightDao().insertHighlights(
                    listOf(highlight.copy(isVanished = false, vanishedAt = null))
                )
            }
            fresh
        } else {
            // Still try downloading any pending cached items even if live refresh returned empty
            val pendingCached = cached.filter {
                !it.isVanished && (it.localPath.startsWith("http") || !File(it.localPath).exists())
            }
            if (pendingCached.isNotEmpty()) {
                mediaDownloadOrchestrator?.enqueueHighlightMediaBatch(
                    items = pendingCached,
                    highlightTitle = highlight.title,
                    userInitiated = true
                )
            }
            cached
        }
    }

    private suspend fun syncAndArchiveActiveStoriesInternal(
        target: TargetEntity,
        cookie: String?,
        notifyChanges: Boolean,
        userInitiated: Boolean = false,
        forceFresh: Boolean = false
    ): Pair<List<HighlightMediaEntity>, Boolean> = withContext(Dispatchers.IO) {
        val cleanUser = target.username.trim().trimStart('@').lowercase()
        val virtualId = "active_story:$cleanUser"
        val dao = database.highlightDao()
        val existingStories = dao.getArchivedStoriesListForUser(cleanUser)
        val existingById = existingStories.associateBy { it.id }
        val existingByNormId = existingStories.associateBy { normalizeMediaId(it.id) }
        val viewerDsUserId = instagramEngine.extractDsUserId(cookie)

        var resolvedTargetId = target.instagramId?.takeIf { it.isNotBlank() }
        if (resolvedTargetId == null || (viewerDsUserId != null && resolvedTargetId == viewerDsUserId)) {
            val fresh = instagramEngine.fetchProfile(cleanUser, cookieString = null, profileGatewayPolicy = target.apiGatewayPolicy).getOrNull()
            if (!fresh?.instagramId.isNullOrBlank()) {
                resolvedTargetId = fresh!!.instagramId
                database.targetDao().insertTarget(
                    target.copy(
                        instagramId = resolvedTargetId,
                        fullName = fresh.fullName.ifBlank { target.fullName },
                        avatarUrl = fresh.profilePicUrl ?: target.avatarUrl
                    )
                )
            }
        }

        val feedResult = instagramEngine.fetchActiveUserStoriesDetailed(
            userId = resolvedTargetId,
            username = cleanUser,
            cookieString = cookie,
            profileGatewayPolicy = target.apiGatewayPolicy,
            forceFresh = forceFresh
        )
        val freshStories = feedResult.stories
        val nowMs = System.currentTimeMillis()
        val newlyAdded = mutableListOf<HighlightMediaEntity>()
        val unarchivedToQueue = mutableListOf<HighlightMediaEntity>()

        if (freshStories.isNotEmpty()) {
            val vaultManager = VaultStorageManager.getInstance(context)
            val entities = mutableListOf<HighlightMediaEntity>()

            for (story in freshStories) {
                val normId = normalizeMediaId(story.id)
                val prev = existingById[story.id] ?: existingByNormId[normId]
                val canonicalId = prev?.id ?: story.id
                val ext = if (story.mediaType == "video") "mp4" else "jpg"
                val fileName = "story_${canonicalId}.$ext"
                val existingVault = vaultManager.getVaultMediaFile(cleanUser, "stories", fileName)
                val prevLocalFile = prev?.localPath?.takeIf { !it.startsWith("http") }?.let { File(it) }
                    ?.takeIf { it.exists() && it.length() > 0L }

                val archivedFile = when {
                    existingVault != null && existingVault.exists() && existingVault.length() > 0L -> existingVault
                    prevLocalFile != null -> prevLocalFile
                    else -> null
                }

                val localPath = archivedFile?.absolutePath ?: story.mediaUrl
                val fileSize = archivedFile?.length() ?: prev?.fileSize ?: 0L
                val downloadStatus = when {
                    archivedFile != null -> "complete"
                    prev?.downloadStatus in setOf("paused", "cancelled") -> prev!!.downloadStatus
                    else -> "pending"
                }

                val normalizedTakenAt = TimestampNormalizer.toEpochMillis(
                    story.takenAt,
                    fallbackMs = prev?.takenAt?.let { TimestampNormalizer.toEpochMillis(it, 0L) }?.takeIf { it > 0L }
                        ?: prev?.archivedAt?.takeIf { it >= TimestampNormalizer.MIN_VALID_EPOCH_MS }
                        ?: nowMs
                )

                val ent = HighlightMediaEntity(
                    id = canonicalId,
                    highlightId = virtualId,
                    username = cleanUser,
                    mediaType = story.mediaType,
                    mediaUrl = story.mediaUrl,
                    localPath = localPath,
                    takenAt = normalizedTakenAt,
                    fileSize = fileSize,
                    isVanished = false,
                    vanishedAt = null,
                    archivedAt = prev?.archivedAt ?: nowMs,
                    downloadStatus = downloadStatus
                )
                entities.add(ent)
                if (prev == null) {
                    newlyAdded.add(ent)
                }
                if (archivedFile == null && downloadStatus !in setOf("paused", "cancelled")) {
                    unarchivedToQueue.add(ent)
                }
            }

            if (entities.isNotEmpty()) {
                dao.insertHighlightMedia(entities)
                val storyWindowMs = 24L * 60L * 60L * 1000L
                val newestFetchedMs = entities.maxOf { it.takenAt }
                val activeStoryTs = if (newestFetchedMs > 0L && (nowMs - newestFetchedMs) in (-5L * 60_000L) until storyWindowMs) {
                    newestFetchedMs
                } else {
                    nowMs
                }
                database.targetDao().updateLatestStoryAt(cleanUser, activeStoryTs)
                AppLogger.i(
                    "ProfileInspector",
                    "Updated @$cleanUser latestStoryAt=$activeStoryTs (${entities.size} active stories)"
                )
            }
            if (unarchivedToQueue.isNotEmpty()) {
                mediaDownloadOrchestrator?.enqueueHighlightMediaBatch(
                    items = unarchivedToQueue,
                    highlightTitle = null,
                    userInitiated = userInitiated
                )
            }
        } else if (feedResult.authoritative) {
            val cutoff24h = nowMs - (24L * 60L * 60L * 1000L)
            val remainingActive = existingStories.any { !it.isVanished && TimestampNormalizer.toEpochMillis(it.takenAt, 0L) >= cutoff24h }
            val latestStoryMs = TimestampNormalizer.toEpochMillis(target.latestStoryAt, 0L)
            val stillIndicatedByProfile = latestStoryMs > 0L && (nowMs - latestStoryMs) in (-5L * 60_000L) until (24L * 60L * 60L * 1000L)
            if (!remainingActive && !stillIndicatedByProfile && target.latestStoryAt > 0L) {
                database.targetDao().updateLatestStoryAt(cleanUser, 0L)
            }
        }

        // Notify newly added stories with rich per-story visual cards (thumbnail, media type, timestamp)
        if (notifyChanges && newlyAdded.isNotEmpty()) {
            val timeFmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
            val individualItems = if (newlyAdded.size <= 5) newlyAdded else newlyAdded.take(4)
            for (ent in individualItems) {
                val timeLabel = timeFmt.format(Date(ent.takenAt.takeIf { it > 0L } ?: nowMs))
                val typeLabel = if (ent.mediaType == "video") {
                    LanguageManager.getString(context, R.string.notif_media_type_video)
                } else {
                    LanguageManager.getString(context, R.string.notif_media_type_photo)
                }
                val alreadyArchived = ent.downloadStatus == "complete"
                val title = LanguageManager.getString(context, R.string.notif_story_added_single_title, cleanUser, typeLabel)
                val desc = if (alreadyArchived) {
                    LanguageManager.getString(context, R.string.notif_story_added_archived_desc, typeLabel, timeLabel)
                } else {
                    LanguageManager.getString(context, R.string.notif_story_added_single_desc, typeLabel, timeLabel)
                }
                val stageMeta = com.instalogger.app.util.AdaptiveNotificationSync.withStage(
                    timeLabel,
                    if (alreadyArchived) com.instalogger.app.util.AdaptiveNotificationSync.STAGE_ARCHIVED
                    else com.instalogger.app.util.AdaptiveNotificationSync.STAGE_QUEUED
                )
                val thumb = ent.localPath.takeIf { it.isNotBlank() } ?: ent.mediaUrl.takeIf { it.isNotBlank() }
                val mType = if (ent.mediaType == "video") "story_video" else "story_image"
                database.changeLogDao().insertLog(
                    ChangeLogEntity(
                        targetUsername = cleanUser,
                        eventType = "story_added",
                        title = title,
                        oldValue = ent.id,
                        newValue = desc,
                        timestamp = nowMs,
                        mediaThumbnailPath = thumb,
                        mediaType = mType,
                        refId = ent.id,
                        subtitleMeta = stageMeta
                    )
                )
                dispatchAlert(
                    targetUsername = cleanUser,
                    eventType = "story_added",
                    title = title,
                    message = desc,
                    timestamp = nowMs,
                    mediaThumbnailPath = thumb,
                    mediaType = mType,
                    refId = ent.id,
                    subtitleMeta = stageMeta
                )
            }
            if (newlyAdded.size > 5) {
                val remaining = newlyAdded.size - 4
                val sample = newlyAdded[4]
                val title = LanguageManager.getString(context, R.string.notif_story_added_title, cleanUser)
                val desc = LanguageManager.getString(context, R.string.notif_story_added_desc, remaining)
                val thumb = sample.localPath.takeIf { it.isNotBlank() } ?: sample.mediaUrl.takeIf { it.isNotBlank() }
                val mType = if (sample.mediaType == "video") "story_video" else "story_image"
                database.changeLogDao().insertLog(
                    ChangeLogEntity(
                        targetUsername = cleanUser,
                        eventType = "story_added",
                        title = title,
                        oldValue = existingStories.size.toString(),
                        newValue = "+$remaining",
                        timestamp = nowMs,
                        mediaThumbnailPath = thumb,
                        mediaType = mType,
                        refId = sample.id
                    )
                )
                dispatchAlert(
                    targetUsername = cleanUser,
                    eventType = "story_added",
                    title = title,
                    message = desc,
                    timestamp = nowMs,
                    mediaThumbnailPath = thumb,
                    mediaType = mType,
                    refId = sample.id
                )
            }
        }

        // Self-heal falsely vanished active stories when target.latestStoryAt confirms stories are still active (<24h)
        val latestStoryMs = if (target.latestStoryAt > 10_000_000_000L) target.latestStoryAt else target.latestStoryAt * 1000L
        val profileIndicatesActiveStory = latestStoryMs > 0L && (nowMs - latestStoryMs) in 0L until (24L * 60L * 60L * 1000L)
        if (freshStories.isEmpty() && profileIndicatesActiveStory) {
            val cutoff24h = nowMs - (24L * 60L * 60L * 1000L)
            val falselyVanished = existingStories.filter { it.isVanished && it.takenAt >= cutoff24h }
            if (falselyVanished.isNotEmpty()) {
                dao.insertHighlightMedia(falselyVanished.map { it.copy(isVanished = false, vanishedAt = null) })
                AppLogger.i("ProfileInspector", "Self-healed ${falselyVanished.size} active story items for @$cleanUser (latestStoryAt active)")
            }
        }

        // Detect early-deleted active stories ONLY when authoritative (authenticated session or clean Cloud API Gateway),
        // NOT contradicted by latestStoryAt, and missing across 3 consecutive authoritative scans.
        val contradictedByProfile = freshStories.isEmpty() && profileIndicatesActiveStory
        if (feedResult.authoritative && !contradictedByProfile && existingStories.isNotEmpty()) {
            val liveNormIds = freshStories.map { normalizeMediaId(it.id) }.toHashSet()
            for (nid in liveNormIds) {
                missingHighlightItemStrikes.remove("active_story:$cleanUser:$nid")
            }
            val earlyExpiryWindowMs = (23L * 60L + 30L) * 60L * 1000L
            val timeFmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
            for (oldStory in existingStories) {
                val ageMs = nowMs - oldStory.takenAt
                val normId = normalizeMediaId(oldStory.id)
                if (!oldStory.isVanished && ageMs in 0L until earlyExpiryWindowMs && normId !in liveNormIds) {
                    val strikeKey = "active_story:$cleanUser:$normId"
                    val strikes = (missingHighlightItemStrikes[strikeKey] ?: 0) + 1
                    if (strikes < STORY_VANISH_CONFIRM_SCANS) {
                        missingHighlightItemStrikes[strikeKey] = strikes
                        AppLogger.d(
                            "ProfileInspector",
                            "Active story vanish confirmation $strikes/$STORY_VANISH_CONFIRM_SCANS for @$cleanUser (${oldStory.id})"
                        )
                        continue
                    }
                    missingHighlightItemStrikes.remove(strikeKey)
                    dao.markHighlightMediaVanished(oldStory.id, nowMs)
                    val timeLabel = timeFmt.format(Date(oldStory.takenAt))
                    val title = LanguageManager.getString(context, R.string.notif_story_vanished_title, cleanUser)
                    val desc = LanguageManager.getString(context, R.string.notif_story_vanished_desc, timeLabel)
                    val thumb = oldStory.localPath.takeIf { it.isNotBlank() } ?: oldStory.mediaUrl.takeIf { it.isNotBlank() }
                    val mType = if (oldStory.mediaType == "video") "story_video" else "story_image"
                    database.changeLogDao().insertLog(
                        ChangeLogEntity(
                            targetUsername = cleanUser,
                            eventType = "story_vanished",
                            title = title,
                            oldValue = oldStory.id,
                            newValue = desc,
                            timestamp = nowMs,
                            mediaThumbnailPath = thumb,
                            mediaType = mType,
                            refId = oldStory.id,
                            subtitleMeta = timeLabel
                        )
                    )
                    if (notifyChanges) {
                        dispatchAlert(
                            targetUsername = cleanUser,
                            eventType = "story_vanished",
                            title = title,
                            message = desc,
                            timestamp = nowMs,
                            mediaThumbnailPath = thumb,
                            mediaType = mType,
                            refId = oldStory.id,
                            subtitleMeta = timeLabel
                        )
                    }
                }
            }
        }

        val cutoff = nowMs - (24L * 60L * 60L * 1000L)
        val activeList = dao.getArchivedStoriesListForUser(cleanUser).filter { !it.isVanished && it.takenAt >= cutoff }
        activeList to (feedResult.authoritative || freshStories.isNotEmpty())
    }

    suspend fun fetchActiveStoriesOnDemand(target: TargetEntity): List<HighlightMediaEntity> = withContext(Dispatchers.IO) {
        val cookie = resolveEffectiveCookie(target)
        val active = syncAndArchiveActiveStoriesInternal(
            target = target,
            cookie = cookie,
            notifyChanges = false,
            userInitiated = true
        ).first
        if (active.isNotEmpty()) active
        else database.highlightDao().getArchivedStoriesListForUser(target.username.trim().trimStart('@').lowercase())
    }

    suspend fun syncStoriesAndHighlightsNow(username: String): Pair<Int, Int> {
        return appBackgroundScope.async {
            syncStoriesAndHighlightsNowInternal(username)
        }.await()
    }

    private suspend fun syncStoriesAndHighlightsNowInternal(username: String): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().trimStart('@').lowercase()
        lastHighlightTrayCheckMs.remove(cleanUser)
        lastActiveStoriesCheckMs.remove(cleanUser)
        val target = database.targetDao().getTarget(cleanUser) ?: return@withContext (0 to 0)
        val cookie = resolveEffectiveCookie(target)
        AppLogger.i("ProfileInspector", "syncStoriesAndHighlightsNow(@$cleanUser) start (sess=${target.sessionPolicy}, hasSession=${!cookie.isNullOrBlank()})")

        val stories = try {
            syncAndArchiveActiveStoriesInternal(
                target = target,
                cookie = cookie,
                notifyChanges = true,
                userInitiated = true,
                forceFresh = true
            ).first
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w("ProfileInspector", "syncStoriesAndHighlightsNow(@$cleanUser) stories error: ${e.message}")
            emptyList()
        }

        var highlightItemsCount = 0
        try {
            val highlightDao = database.highlightDao()
            val existingHighlights = highlightDao.getHighlightsListForUser(cleanUser)
            val existingById = existingHighlights.associateBy { it.id }
            val trayResult = instagramEngine.fetchUserHighlightsDetailed(
                userId = target.instagramId,
                cookieString = cookie,
                username = cleanUser,
                isPrivate = target.isPrivate,
                profileGatewayPolicy = target.apiGatewayPolicy,
                forceFresh = true
            )
            val nowMs = System.currentTimeMillis()
            val activeHighlights = if (trayResult.highlights.isNotEmpty()) {
                val vaultManager = VaultStorageManager.getInstance(context)
                val mapped = trayResult.highlights.map { hl ->
                    val safeId = hl.id.replace(":", "_")
                    var localCover = existingById[hl.id]?.localCoverPath
                    val existingVaultCover = vaultManager.getVaultMediaFile(cleanUser, "highlights", "${safeId}_cover.jpg")
                    if (existingVaultCover != null && vaultManager.readEncryptedFile(existingVaultCover) != null) {
                        localCover = existingVaultCover.absolutePath
                    } else if (!hl.coverUrl.isNullOrBlank()) {
                        val tempCover = File(context.cacheDir, "hl_cover_${safeId}_${System.currentTimeMillis()}.jpg")
                        try {
                            instagramEngine.downloadImage(hl.coverUrl, tempCover)
                            val valid = com.instalogger.app.engine.media.MediaFileValidator.validateAndHash(tempCover)
                            if (valid != null && !valid.isVideo) {
                                localCover = vaultManager.saveEncryptedFile(cleanUser, "highlights", "${safeId}_cover.jpg", tempCover.readBytes()).absolutePath
                            }
                        } catch (_: Exception) {
                        } finally {
                            try { tempCover.delete() } catch (_: Exception) {}
                        }
                    }
                    HighlightEntity(
                        id = hl.id,
                        username = cleanUser,
                        title = hl.title.cleanDisplayText(),
                        coverUrl = hl.coverUrl ?: "",
                        localCoverPath = localCover,
                        mediaCount = hl.mediaCount,
                        archivedAt = existingById[hl.id]?.archivedAt ?: nowMs,
                        isVanished = false,
                        vanishedAt = null
                    )
                }
                highlightDao.insertHighlights(mapped)
                mapped
            } else {
                existingHighlights.filter { !it.isVanished }
            }

            val sem = Semaphore(2)
            coroutineScope {
                activeHighlights.map { hlEntity ->
                    async {
                        sem.withPermit {
                            try {
                                archiveHighlightStoriesForEntity(
                                    highlight = hlEntity,
                                    cookie = cookie,
                                    notifyChanges = false,
                                    userInitiated = true,
                                    profileGatewayPolicy = target.apiGatewayPolicy,
                                    forceFresh = true
                                ).size
                            } catch (e: Exception) {
                                if (e is kotlinx.coroutines.CancellationException) throw e
                                AppLogger.w("ProfileInspector", "Manual highlight archive error (${hlEntity.id}): ${e.message}")
                                0
                            }
                        }
                    }
                }.awaitAll().sum().also { highlightItemsCount = it }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w("ProfileInspector", "syncStoriesAndHighlightsNow(@$cleanUser) highlights error: ${e.message}")
        }

        // Also enqueue any pending highlight/story media in DB for immediate archiving
        try {
            val allPending = (database.highlightDao().getArchivedStoriesListForUser(cleanUser) +
                database.highlightDao().getAllHighlightMediaListForUser(cleanUser))
                .filter { !it.isVanished && (it.localPath.startsWith("http") || !File(it.localPath).exists() || File(it.localPath).length() == 0L) }
            if (allPending.isNotEmpty()) {
                mediaDownloadOrchestrator?.enqueueHighlightMediaBatch(
                    items = allPending,
                    highlightTitle = null,
                    userInitiated = true
                )
            }
        } catch (_: Exception) {}

        AppLogger.i(
            "ProfileInspector",
            "syncStoriesAndHighlightsNow(@$cleanUser) done: stories=${stories.size}, highlightItems=$highlightItemsCount"
        )
        stories.size to highlightItemsCount
    }

    suspend fun deleteArchivedStoryOrHighlightItem(item: HighlightMediaEntity): Long = withContext(Dispatchers.IO) {
        var freed = 0L
        try {
            val f = File(item.localPath)
            if (!item.localPath.startsWith("http") && f.exists()) {
                freed += f.length()
                f.delete()
            }
        } catch (_: Exception) {}
        database.highlightDao().deleteHighlightMediaById(item.id)
        freed
    }

    suspend fun deleteArchivedHighlightTray(highlight: HighlightEntity): Long = withContext(Dispatchers.IO) {
        var freed = 0L
        val dao = database.highlightDao()
        val mediaItems = dao.getMediaListForHighlight(highlight.id)
        for (item in mediaItems) {
            try {
                val f = File(item.localPath)
                if (!item.localPath.startsWith("http") && f.exists()) {
                    freed += f.length()
                    f.delete()
                }
            } catch (_: Exception) {}
        }
        highlight.localCoverPath?.let { path ->
            try {
                val f = File(path)
                if (f.exists()) {
                    freed += f.length()
                    f.delete()
                }
            } catch (_: Exception) {}
        }
        dao.deleteMediaForHighlight(highlight.id)
        dao.deleteHighlightById(highlight.id)
        freed
    }

    suspend fun deleteAllArchivedStoriesForUser(username: String): Long = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val dao = database.highlightDao()
        val stories = dao.getArchivedStoriesListForUser(cleanUser)
        var freed = 0L
        for (item in stories) {
            try {
                val f = File(item.localPath)
                if (!item.localPath.startsWith("http") && f.exists()) {
                    freed += f.length()
                    f.delete()
                }
            } catch (_: Exception) {}
        }
        dao.deleteArchivedStoriesForUser(cleanUser)
        freed
    }

    suspend fun inspectHighlightsAndPosts(username: String): PostSyncStatus = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val target = database.targetDao().getTarget(cleanUser)
        val cookie = resolveEffectiveCookie(target)
        val targetId = target?.instagramId
        val isPrivate = target?.isPrivate ?: false
        archiveHighlightsAndPosts(cleanUser, targetId, cookie, wasPrivateToPublic = false, isPrivate = isPrivate)
        _postSyncState.value[cleanUser] ?: PostSyncStatus.FAILED
    }

    // Fetches and archives Post/Reel comments + threaded replies into Room DB, detects deleted/new comments,
    // evaluates Comment Trackers (USER / POST / KEYWORD), and persists lossless sidecar JSON.
    suspend fun syncPostComments(
        post: PostEntity,
        maxComments: Int = 0,
        isRepostContext: Boolean = false
    ): CommentFetchResult {
        val effectiveMaxComments = if (maxComments <= 0) 20_000 else maxComments.coerceIn(1, 50_000)
        val cleanCode = post.id.trim()
        val rawCleanUser = post.username.trim().trimStart('@').lowercase()
        val effectiveRepostContext = isRepostContext || rawCleanUser == "__repost_cache__"
        val cleanUser = if (effectiveRepostContext) "__repost_cache__" else rawCleanUser

        val mutex = commentSyncMutexMap.computeIfAbsent(cleanCode) { Mutex() }
        if (!mutex.tryLock()) {
            val existing = database.postCommentDao().getCommentsForPost(cleanCode)
            return CommentFetchResult(
                comments = existing.filter { !it.isDeleted }.map {
                    InstagramCommentItem(
                        id = it.id,
                        parentCommentId = it.parentCommentId,
                        authorUsername = it.authorUsername,
                        authorId = it.authorId,
                        authorFullName = it.authorFullName,
                        authorAvatarUrl = it.authorAvatarUrl,
                        isAuthorVerified = it.isAuthorVerified,
                        text = it.text,
                        likeCount = it.likeCount,
                        replyCount = it.replyCount,
                        createdAt = it.createdAt,
                        hasGifOrMedia = it.hasGifOrMedia,
                        isPinned = it.isPinned,
                        replyToUsername = it.replyToUsername,
                        rawMetadataJson = it.rawMetadataJson,
                        mediaAttachmentKey = it.mediaAttachmentKey,
                        mediaAttachmentType = it.mediaAttachmentType,
                        mediaAttachmentUrl = it.mediaAttachmentUrl,
                        mediaPreviewUrl = it.mediaPreviewUrl,
                        mediaWidth = it.mediaWidth,
                        mediaHeight = it.mediaHeight,
                        mediaTitle = it.mediaTitle
                    )
                },
                mediaId = existing.firstOrNull()?.mediaId,
                collectionStatus = if (existing.any { it.collectionStatus == "partial" }) "partial" else "complete",
                source = "cached_inflight"
            )
        }
        return try {
            withContext(Dispatchers.IO) {
                _commentSyncProgress.value = _commentSyncProgress.value + (cleanCode to 0)
                val previousStored = database.postCommentDao().getCommentsForPost(cleanCode)
                val previousById = previousStored.associateBy { it.id }
                val previousActiveById = previousStored.filter { !it.isDeleted }.associateBy { it.id }

                val targetEntity = if (!effectiveRepostContext) database.targetDao().getTarget(cleanUser) else null
                val cookie = if (targetEntity != null) {
                    resolveEffectiveCookie(targetEntity)
                } else {
                    sessionManager.getCookieString().takeIf { it.isNotBlank() }
                }
                val mediaId = com.instalogger.app.engine.comments.CommentTreeEngine.shortcodeToMediaId(cleanCode)
                val pageDelay = getSettingsManager().archiverSpeedPreset.value.pageDelayMs

                val targetGwPolicy = targetEntity?.apiGatewayPolicy
                val result = instagramEngine.fetchPostComments(
                    shortcode = cleanCode,
                    cookieString = cookie,
                    maxComments = effectiveMaxComments,
                    reportedTotalCount = post.commentCount,
                    pageDelayMs = pageDelay,
                    profileGatewayPolicy = targetGwPolicy
                ) { batch, discoveredTotal ->
                    val now = System.currentTimeMillis()
                    val entities = batch.map { item ->
                        val prev = previousById[item.id]
                        PostCommentEntity(
                            id = item.id,
                            postId = cleanCode,
                            mediaId = mediaId,
                            username = cleanUser,
                            parentCommentId = item.parentCommentId ?: prev?.parentCommentId,
                            authorUsername = item.authorUsername,
                            authorId = item.authorId ?: prev?.authorId,
                            authorFullName = item.authorFullName.ifBlank { prev?.authorFullName.orEmpty() },
                            authorAvatarUrl = item.authorAvatarUrl?.takeIf { it.isNotBlank() } ?: prev?.authorAvatarUrl,
                            isAuthorVerified = item.isAuthorVerified || (prev?.isAuthorVerified == true),
                            text = item.text,
                            likeCount = item.likeCount,
                            replyCount = maxOf(item.replyCount, prev?.replyCount ?: 0),
                            createdAt = item.createdAt,
                            archivedAt = now,
                            collectionStatus = "partial",
                            hasGifOrMedia = item.hasGifOrMedia || !item.mediaAttachmentUrl.isNullOrBlank() || !prev?.mediaAttachmentUrl.isNullOrBlank() || (prev?.hasGifOrMedia == true),
                            isDeleted = false,
                            deletedAt = null,
                            firstSeenAt = prev?.firstSeenAt?.takeIf { it > 0L } ?: now,
                            lastSeenAt = now,
                            isPinned = item.isPinned,
                            replyToUsername = item.replyToUsername ?: prev?.replyToUsername,
                            threadDepth = if (!item.parentCommentId.isNullOrBlank()) 1 else 0,
                            rawMetadataJson = item.rawMetadataJson ?: prev?.rawMetadataJson,
                            mediaAttachmentKey = item.mediaAttachmentKey?.takeIf { it.isNotBlank() } ?: prev?.mediaAttachmentKey,
                            mediaAttachmentType = item.mediaAttachmentType?.takeIf { it.isNotBlank() } ?: prev?.mediaAttachmentType,
                            mediaAttachmentUrl = item.mediaAttachmentUrl?.takeIf { it.isNotBlank() } ?: prev?.mediaAttachmentUrl,
                            mediaPreviewUrl = item.mediaPreviewUrl?.takeIf { it.isNotBlank() } ?: prev?.mediaPreviewUrl,
                            mediaWidth = if (item.mediaWidth > 0) item.mediaWidth else (prev?.mediaWidth ?: 0),
                            mediaHeight = if (item.mediaHeight > 0) item.mediaHeight else (prev?.mediaHeight ?: 0),
                            mediaTitle = item.mediaTitle?.takeIf { it.isNotBlank() } ?: prev?.mediaTitle
                        )
                    }
                    if (entities.isNotEmpty()) {
                        database.postCommentDao().insertComments(entities)
                    }
                    _commentSyncProgress.value = _commentSyncProgress.value + (cleanCode to discoveredTotal)
                }

                val now = System.currentTimeMillis()
                val liveIds = result.comments.map { it.id }.toSet()

                // 1. Upsert live comments with finalized threadDepth & preserved firstSeenAt
                if (result.comments.isNotEmpty()) {
                    val tempEntities = result.comments.map { item ->
                        val prev = previousById[item.id]
                        PostCommentEntity(
                            id = item.id,
                            postId = cleanCode,
                            mediaId = result.mediaId ?: mediaId ?: prev?.mediaId,
                            username = cleanUser,
                            parentCommentId = item.parentCommentId ?: prev?.parentCommentId,
                            authorUsername = item.authorUsername,
                            authorId = item.authorId ?: prev?.authorId,
                            authorFullName = item.authorFullName.ifBlank { prev?.authorFullName.orEmpty() },
                            authorAvatarUrl = item.authorAvatarUrl?.takeIf { it.isNotBlank() } ?: prev?.authorAvatarUrl,
                            isAuthorVerified = item.isAuthorVerified || (prev?.isAuthorVerified == true),
                            text = item.text,
                            likeCount = item.likeCount,
                            replyCount = item.replyCount,
                            createdAt = item.createdAt,
                            archivedAt = now,
                            collectionStatus = result.collectionStatus,
                            hasGifOrMedia = item.hasGifOrMedia || !item.mediaAttachmentUrl.isNullOrBlank() || !prev?.mediaAttachmentUrl.isNullOrBlank() || (prev?.hasGifOrMedia == true),
                            isDeleted = false,
                            deletedAt = null,
                            firstSeenAt = prev?.firstSeenAt?.takeIf { it > 0L } ?: now,
                            lastSeenAt = now,
                            isPinned = item.isPinned,
                            replyToUsername = item.replyToUsername ?: prev?.replyToUsername,
                            threadDepth = if (!item.parentCommentId.isNullOrBlank()) 1 else 0,
                            rawMetadataJson = item.rawMetadataJson ?: prev?.rawMetadataJson,
                            mediaAttachmentKey = item.mediaAttachmentKey?.takeIf { it.isNotBlank() } ?: prev?.mediaAttachmentKey,
                            mediaAttachmentType = item.mediaAttachmentType?.takeIf { it.isNotBlank() } ?: prev?.mediaAttachmentType,
                            mediaAttachmentUrl = item.mediaAttachmentUrl?.takeIf { it.isNotBlank() } ?: prev?.mediaAttachmentUrl,
                            mediaPreviewUrl = item.mediaPreviewUrl?.takeIf { it.isNotBlank() } ?: prev?.mediaPreviewUrl,
                            mediaWidth = if (item.mediaWidth > 0) item.mediaWidth else (prev?.mediaWidth ?: 0),
                            mediaHeight = if (item.mediaHeight > 0) item.mediaHeight else (prev?.mediaHeight ?: 0),
                            mediaTitle = item.mediaTitle?.takeIf { it.isNotBlank() } ?: prev?.mediaTitle
                        )
                    }
                    val chainMap = com.instalogger.app.engine.comments.CommentTreeEngine.resolveChainMeta(tempEntities)
                    val finalEntities = tempEntities.map { e ->
                        val meta = chainMap[e.id]
                        e.copy(
                            threadDepth = meta?.threadDepth ?: e.threadDepth,
                            replyToUsername = e.replyToUsername ?: meta?.replyToUsername
                        )
                    }
                    database.postCommentDao().insertComments(finalEntities)
                    (context.applicationContext as? InstaLoggerApp)
                        ?.commentMediaCacheManager
                        ?.hydrateMetadataSilently(finalEntities)
                }

                // 2. Deleted/Removed Comment Diff Detection (only when collection completed cleanly without rate-limit)
                val newlyDeleted = mutableListOf<PostCommentEntity>()
                val canDetectDeletions = !result.rateLimited &&
                    result.errorMessage.isNullOrBlank() &&
                    result.collectionStatus == "complete" &&
                    previousActiveById.isNotEmpty() &&
                    (result.comments.isNotEmpty() || post.commentCount == 0 || result.source == "rest_v1")

                if (canDetectDeletions) {
                    val vanished = previousActiveById.values.filter { it.id !in liveIds }
                    if (vanished.isNotEmpty()) {
                        database.postCommentDao().markCommentsDeleted(vanished.map { it.id }, now)
                        newlyDeleted.addAll(vanished.map { it.copy(isDeleted = true, deletedAt = now) })
                        AppLogger.i("ProfileInspector", "Detected ${vanished.size} deleted comments on @$cleanUser/$cleanCode")
                    }
                }

                // 3. Identify newly added comments (compared against prior snapshot)
                val allStored = database.postCommentDao().getCommentsForPost(cleanCode)
                val allStoredById = allStored.associateBy { it.id }
                val newlyAdded = if (previousById.isNotEmpty()) {
                    result.comments.mapNotNull { item ->
                        if (item.id !in previousById) allStoredById[item.id] else null
                    }
                } else {
                    emptyList()
                }

                // 4. Evaluate Comment Trackers & persist sidecar archive ONLY for real target posts (never repost caches)
                if (!effectiveRepostContext) {
                    if (newlyAdded.isNotEmpty() || newlyDeleted.isNotEmpty()) {
                        evaluateCommentTrackers(
                            cleanUser = cleanUser,
                            post = post,
                            newlyAdded = newlyAdded,
                            newlyDeleted = newlyDeleted,
                            timestamp = now
                        )
                    }

                    val existingRealPost = database.postDao().getPostById(cleanCode)
                    val activeCount = allStored.count { !it.isDeleted }
                    if (existingRealPost != null && activeCount > existingRealPost.commentCount) {
                        database.postDao().insertPosts(listOf(existingRealPost.copy(commentCount = activeCount)))
                    }
                    if (allStored.isNotEmpty() && existingRealPost != null) {
                        try {
                            val tree = com.instalogger.app.engine.comments.CommentTreeEngine.buildCommentTree(allStored)
                            val stats = com.instalogger.app.engine.comments.CommentTreeEngine.computeStats(allStored, existingRealPost.commentCount)
                            val json = com.instalogger.app.engine.comments.CommentExporter.renderJson(
                                shortcode = cleanCode,
                                mediaId = result.mediaId ?: mediaId,
                                targetUsername = cleanUser,
                                nodes = tree,
                                stats = stats,
                                post = existingRealPost
                            )
                            ArchiveDirectoryManager.saveUserArchiveJson(context, cleanUser, "comments/${cleanCode}_comments.json", json)
                        } catch (e: Exception) {
                            AppLogger.w("ProfileInspector", "Failed to save sidecar _comments.json for $cleanCode: ${e.message}")
                        }
                    }
                }
                result
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.e("ProfileInspector", "syncPostComments($cleanCode) failed: ${e.message}")
            CommentFetchResult(emptyList(), collectionStatus = "partial", errorMessage = e.message)
        } finally {
            _commentSyncProgress.value = _commentSyncProgress.value - cleanCode
            mutex.unlock()
        }
    }

    private suspend fun evaluateCommentTrackers(
        cleanUser: String,
        post: PostEntity,
        newlyAdded: List<PostCommentEntity>,
        newlyDeleted: List<PostCommentEntity>,
        timestamp: Long
    ) {
        val trackers = database.commentTrackerDao().getEnabledTrackersForTarget(cleanUser)
        if (trackers.isEmpty()) return

        val resCtx = LanguageManager.getLocalizedAppContext(context)
        val postThumb = post.localThumbPath?.takeIf { it.isNotBlank() }
            ?: post.localPath?.takeIf { it.isNotBlank() }
            ?: post.displayUrl

        fun matchesTracker(tracker: com.instalogger.app.data.local.CommentTrackerEntity, comment: PostCommentEntity): Boolean {
            return when (tracker.ruleType) {
                com.instalogger.app.data.local.CommentTrackerEntity.TYPE_USER -> {
                    val watched = tracker.watchedUsername?.trim()?.trimStart('@').orEmpty()
                    watched.isNotBlank() && comment.authorUsername.equals(watched, ignoreCase = true)
                }
                com.instalogger.app.data.local.CommentTrackerEntity.TYPE_POST -> {
                    val sc = tracker.postShortcode?.trim().orEmpty()
                    sc.isNotBlank() && comment.postId.equals(sc, ignoreCase = true)
                }
                com.instalogger.app.data.local.CommentTrackerEntity.TYPE_KEYWORD -> {
                    val kw = tracker.keyword?.trim().orEmpty()
                    kw.isNotBlank() && comment.text.contains(kw, ignoreCase = true)
                }
                else -> false
            }
        }

        for (tracker in trackers) {
            var hits = 0
            if (tracker.notifyOnNew && newlyAdded.isNotEmpty()) {
                val matched = newlyAdded.filter { matchesTracker(tracker, it) }
                if (matched.isNotEmpty()) {
                    hits += matched.size
                    val sample = matched.first()
                    val snippet = sample.text.replace("\n", " ").trim().take(100)
                    val title = when (tracker.ruleType) {
                        com.instalogger.app.data.local.CommentTrackerEntity.TYPE_USER ->
                            resCtx.getString(R.string.comment_tracker_alert_user_new_title, sample.authorUsername, cleanUser)
                        com.instalogger.app.data.local.CommentTrackerEntity.TYPE_POST ->
                            resCtx.getString(R.string.comment_tracker_alert_post_new_title, cleanUser, matched.size)
                        else ->
                            resCtx.getString(R.string.comment_tracker_alert_keyword_new_title, tracker.keyword.orEmpty(), cleanUser)
                    }
                    val message = if (matched.size == 1) {
                        "@${sample.authorUsername}: \"$snippet\""
                    } else {
                        resCtx.getString(R.string.comment_tracker_alert_multi_new_body, matched.size, sample.authorUsername, snippet)
                    }
                    dispatchAlert(
                        targetUsername = cleanUser,
                        eventType = "comment_tracker_new",
                        title = title,
                        message = message,
                        timestamp = timestamp,
                        mediaThumbnailPath = postThumb,
                        mediaType = post.mediaType,
                        refId = "comment:${post.id}:${sample.id}",
                        subtitleMeta = "@${sample.authorUsername} · ${post.id}"
                    )
                    database.changeLogDao().insertLog(
                        ChangeLogEntity(
                            targetUsername = cleanUser,
                            eventType = "comment_tracker_new",
                            title = title,
                            oldValue = post.id,
                            newValue = "@${sample.authorUsername}: $snippet",
                            timestamp = timestamp,
                            mediaThumbnailPath = postThumb,
                            mediaType = post.mediaType,
                            refId = post.id,
                            subtitleMeta = "@${sample.authorUsername} · ${post.id}"
                        )
                    )
                }
            }

            if (tracker.notifyOnDelete && newlyDeleted.isNotEmpty()) {
                val matchedDel = newlyDeleted.filter { matchesTracker(tracker, it) }
                if (matchedDel.isNotEmpty()) {
                    hits += matchedDel.size
                    val sample = matchedDel.first()
                    val snippet = sample.text.replace("\n", " ").trim().take(100)
                    val title = resCtx.getString(R.string.comment_tracker_alert_deleted_title, sample.authorUsername, cleanUser)
                    val message = if (matchedDel.size == 1) {
                        "\"$snippet\""
                    } else {
                        resCtx.getString(R.string.comment_tracker_alert_multi_deleted_body, matchedDel.size, sample.authorUsername, snippet)
                    }
                    dispatchAlert(
                        targetUsername = cleanUser,
                        eventType = "comment_tracker_deleted",
                        title = title,
                        message = message,
                        timestamp = timestamp,
                        mediaThumbnailPath = postThumb,
                        mediaType = post.mediaType,
                        refId = "comment_del:${post.id}:${sample.id}",
                        subtitleMeta = "@${sample.authorUsername} · ${post.id}"
                    )
                    database.changeLogDao().insertLog(
                        ChangeLogEntity(
                            targetUsername = cleanUser,
                            eventType = "comment_tracker_deleted",
                            title = title,
                            oldValue = "@${sample.authorUsername}: $snippet",
                            newValue = post.id,
                            timestamp = timestamp,
                            mediaThumbnailPath = postThumb,
                            mediaType = post.mediaType,
                            refId = post.id,
                            subtitleMeta = "@${sample.authorUsername} · ${post.id}"
                        )
                    )
                }
            }

            if (hits > 0) {
                database.commentTrackerDao().recordTrigger(tracker.id, timestamp, hits)
            }
        }
    }

    suspend fun syncCommentsForPostsBatch(
        posts: List<PostEntity>,
        maxPerPost: Int = 0,
        onProgress: (done: Int, total: Int, currentShortcode: String) -> Unit = { _, _, _ -> }
    ): Pair<Int, Int> {
        var scannedPosts = 0
        var totalCommentsFound = 0
        val total = posts.size
        for ((index, post) in posts.withIndex()) {
            onProgress(index, total, post.id)
            val res = syncPostComments(post, maxComments = maxPerPost)
            scannedPosts++
            totalCommentsFound += res.comments.size
            if (res.rateLimited) {
                AppLogger.w("ProfileInspector", "Batch comment sync paused early due to rate limit at $scannedPosts/$total")
                break
            }
            if (index < posts.lastIndex) {
                kotlinx.coroutines.delay(550L)
            }
        }
        onProgress(scannedPosts, total, "")
        return scannedPosts to totalCommentsFound
    }

    /**
     * Evaluates active Comment Trackers for [username] in background monitoring cycles.
     * Scans explicitly tracked posts plus up to 3 most recent active posts when USER/KEYWORD rules exist.
     */
    suspend fun runScheduledCommentTrackers(username: String) {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val trackers = database.commentTrackerDao().getEnabledTrackersForTarget(cleanUser)
        if (trackers.isEmpty()) return

        val activePosts = database.postDao().getActivePostsListForUser(cleanUser)
        if (activePosts.isEmpty()) return

        val postsToScan = LinkedHashMap<String, PostEntity>()
        val postById = activePosts.associateBy { it.id }

        trackers.filter { it.ruleType == com.instalogger.app.data.local.CommentTrackerEntity.TYPE_POST }
            .forEach { t ->
                t.postShortcode?.let { sc -> postById[sc]?.let { postsToScan[sc] = it } }
            }

        val hasGlobalRule = trackers.any {
            it.ruleType == com.instalogger.app.data.local.CommentTrackerEntity.TYPE_USER ||
                it.ruleType == com.instalogger.app.data.local.CommentTrackerEntity.TYPE_KEYWORD
        }
        if (hasGlobalRule) {
            activePosts.sortedByDescending { it.postedAt }.take(3).forEach { p ->
                postsToScan.putIfAbsent(p.id, p)
            }
        }

        val configuredMax = getSettingsManager().commentArchiveMaxPerPost.value
        for (post in postsToScan.values.take(6)) {
            val res = syncPostComments(post, maxComments = configuredMax)
            if (res.rateLimited) break
            kotlinx.coroutines.delay(650L)
        }
    }

    private suspend fun verifyAndHandleMissingPosts(
        cleanUser: String,
        liveCodes: Set<String>,
        completeByApi: Boolean,
        completeSmallProfile: Boolean,
        postCountDropped: Boolean,
        expectedTotal: Long,
        effectiveCookie: String?,
        resolvedPrivate: Boolean
    ) {
        val activeArchived = database.postDao().getActivePostsListForUser(cleanUser)
        val missingCandidates = activeArchived.filter { it.id !in liveCodes }
        if (missingCandidates.isEmpty()) return

        val candidatesToVerify = missingCandidates.take(MAX_VERIFY_CANDIDATES_PER_CYCLE)
        val nowMs = System.currentTimeMillis()
        var confirmedDeletedCount = 0

        AppLogger.i(
            "ProfileInspector",
            "Post verification(@$cleanUser): ${missingCandidates.size} missing candidate(s) " +
                "(completeApi=$completeByApi, completeSmall=$completeSmallProfile, " +
                "postCountDropped=$postCountDropped, live=${liveCodes.size}, expected=$expectedTotal). " +
                "Directly verifying ${candidatesToVerify.size} candidate(s)."
        )

        val isMassDisappearance = activeArchived.size >= 4 &&
            missingCandidates.size > maxOf(3, (activeArchived.size * 0.35).toInt())

        for (oldPost in candidatesToVerify) {
            if (isTargetDeleted(cleanUser)) return
            val streakKey = "$cleanUser:${oldPost.id}"
            val status = instagramEngine.verifyPostExistence(
                shortcode = oldPost.id,
                username = cleanUser,
                cookieString = effectiveCookie,
                isPrivate = resolvedPrivate
            )

            when (status) {
                PostExistenceStatus.EXISTS -> {
                    // Authoritatively confirmed STILL LIVE on Instagram — never mark vanished, never alert!
                    missingPostStreakMap.remove(streakKey)
                    AppLogger.d(
                        "ProfileInspector",
                        "Post verification(@$cleanUser): /p/${oldPost.id} EXISTS on Instagram — false deletion prevented"
                    )
                }
                PostExistenceStatus.CONFIRMED_DELETED -> {
                    missingPostStreakMap.remove(streakKey)
                    confirmedDeletedCount++
                    markAndNotifyConfirmedDeletedPost(cleanUser, oldPost, nowMs)
                }
                PostExistenceStatus.UNKNOWN -> {
                    // For private accounts only: if we received a truly complete authoritative v1 feed
                    // (more_available=false, 0 page errors) and it's not a mass wipe, require consecutive
                    // complete scans before declaring vanished. Public accounts NEVER mark deleted on UNKNOWN.
                    val canUsePrivateConsensus = resolvedPrivate &&
                        completeByApi &&
                        !isMassDisappearance &&
                        (postCountDropped || (expectedTotal > 0L && liveCodes.size.toLong() == expectedTotal))

                    if (canUsePrivateConsensus) {
                        val nextStreak = (missingPostStreakMap[streakKey] ?: 0) + 1
                        if (nextStreak >= PRIVATE_MISSING_CONFIRM_CHECKS) {
                            missingPostStreakMap.remove(streakKey)
                            confirmedDeletedCount++
                            markAndNotifyConfirmedDeletedPost(cleanUser, oldPost, nowMs)
                        } else {
                            missingPostStreakMap[streakKey] = nextStreak
                            AppLogger.d(
                                "ProfileInspector",
                                "Post verification(@$cleanUser): /p/${oldPost.id} UNKNOWN on private feed " +
                                    "(streak $nextStreak/$PRIVATE_MISSING_CONFIRM_CHECKS) — awaiting confirmation"
                            )
                        }
                    } else {
                        AppLogger.d(
                            "ProfileInspector",
                            "Post verification(@$cleanUser): /p/${oldPost.id} UNKNOWN — skipping deletion alert"
                        )
                    }
                }
            }

            if (candidatesToVerify.size > 1) {
                kotlinx.coroutines.delay(250L)
            }
        }

        // If at least 1 post was confirmed deleted and we had a pending mediaCount drop held for flicker,
        // commit the lowered mediaCount immediately so the target stays accurate.
        if (confirmedDeletedCount > 0) {
            val pendingDrop = pendingPostCountDropMap.remove(cleanUser)
            val curTarget = database.targetDao().getTarget(cleanUser)
            if (curTarget != null && pendingDrop != null && pendingDrop < curTarget.mediaCount) {
                database.targetDao().insertTarget(curTarget.copy(mediaCount = pendingDrop))
            }
        }
    }

    private suspend fun markAndNotifyConfirmedDeletedPost(
        cleanUser: String,
        oldPost: PostEntity,
        nowMs: Long
    ) {
        val freshPost = database.postDao().getPostById(oldPost.id)
        if (freshPost == null || freshPost.isVanished) return

        database.postDao().markPostVanished(oldPost.id, nowMs)

        // Prevent duplicate logs/notifications for the exact same shortcode within the dedup window
        val prevLog = database.changeLogDao().getLatestLogForEventAndOldValue(cleanUser, "post_vanished", oldPost.id)
        if (prevLog != null && (nowMs - prevLog.timestamp) < POST_VANISHED_DEDUP_WINDOW_MS) {
            AppLogger.d("ProfileInspector", "Skipping duplicate post_vanished alert for @$cleanUser /p/${oldPost.id}")
            return
        }

        val snippet = oldPost.caption?.replace("\n", " ")?.trim()?.take(80).orEmpty()
        val captionPart = if (snippet.isNotBlank()) "— $snippet" else ""
        val title = LanguageManager.getString(
            context,
            R.string.notif_post_vanished_title,
            cleanUser
        )
        val desc = LanguageManager.getString(
            context,
            R.string.notif_post_vanished_desc,
            oldPost.id,
            captionPart
        ).trim()

        val thumb = oldPost.localThumbPath
            ?: oldPost.localPath
            ?: oldPost.displayUrl.takeIf { it.isNotBlank() }

        database.changeLogDao().insertLog(
            ChangeLogEntity(
                targetUsername = cleanUser,
                eventType = "post_vanished",
                title = "$title (/p/${oldPost.id})",
                oldValue = oldPost.id,
                newValue = desc,
                timestamp = nowMs,
                mediaThumbnailPath = thumb,
                mediaType = oldPost.mediaType,
                refId = oldPost.id,
                subtitleMeta = snippet.takeIf { it.isNotBlank() } ?: "/p/${oldPost.id}"
            )
        )
        dispatchAlert(
            targetUsername = cleanUser,
            eventType = "post_vanished",
            title = title,
            message = desc,
            timestamp = nowMs,
            mediaThumbnailPath = thumb,
            mediaType = oldPost.mediaType,
            refId = oldPost.id,
            subtitleMeta = snippet.takeIf { it.isNotBlank() } ?: "/p/${oldPost.id}"
        )
    }

    /**
     * Fires metadata-only Reposts indexing inside appBackgroundScope so leaving the profile screen
     * or switching tabs NEVER cancels an active scan ("The coroutine scope left the composition").
     */
    fun triggerBackgroundRepostSync(username: String, force: Boolean = false) {
        val cleanUser = username.trim().trimStart('@').lowercase()
        if (cleanUser.isBlank() || isTargetDeleted(cleanUser)) return
        appBackgroundScope.launch {
            syncRepostsForTarget(cleanUser, force = force)
        }
    }

    /**
     * Incremental, background-safe, metadata-only Reposts tab indexer.
     * - Runs strictly in appBackgroundScope (immune to UI composition cancellation).
     * - Streams each discovered repost into Room DB ONE-BY-ONE immediately so the UI shows items live as they are indexed.
     * - Never downloads media payloads in background (zero bandwidth/storage waste).
     * - Skips cleanly when account is private & inaccessible; auto-indexes when public/accessible.
     * - On authoritative scans, marks removed reposts as `isVanished = true` and dispatches notifications.
     */
    suspend fun syncRepostsForTarget(
        username: String,
        force: Boolean = false
    ): PostSyncStatus = appBackgroundScope.async {
        val cleanUser = username.trim().trimStart('@').lowercase()
        if (cleanUser.isBlank() || isTargetDeleted(cleanUser)) return@async PostSyncStatus.IDLE

        val settings = getSettingsManager()
        if (!settings.repostsEnabled.value && !force) return@async PostSyncStatus.IDLE

        val mutex = repostSyncMutexMap.computeIfAbsent(cleanUser) { Mutex() }
        if (!mutex.tryLock()) return@async (_repostSyncState.value[cleanUser] ?: PostSyncStatus.SYNCING)

        try {
            val target = database.targetDao().getTarget(cleanUser)
            val cookie = resolveEffectiveCookie(target)
            if (target != null && target.isPrivate && cookie.isNullOrBlank()) {
                _repostSyncState.value = _repostSyncState.value + (cleanUser to PostSyncStatus.REQUIRES_SESSION)
                return@async PostSyncStatus.REQUIRES_SESSION
            }

            _repostSyncState.value = _repostSyncState.value + (cleanUser to PostSyncStatus.SYNCING)
            _repostIndexingProgress.value = _repostIndexingProgress.value + (cleanUser to 0)
            val now = System.currentTimeMillis()

            val repostDao = database.repostDao()
            val existingList = repostDao.getRepostsListForUser(cleanUser)
            val existingByCode = java.util.concurrent.ConcurrentHashMap<String, RepostEntity>().apply {
                existingList.forEach { put(it.originalShortcode, it) }
            }
            val wasInitialBaseline = existingList.isEmpty()
            val seenCodes = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
            val newlyDiscoveredCount = java.util.concurrent.atomic.AtomicInteger(0)
            val streamedCount = java.util.concurrent.atomic.AtomicInteger(0)
            val streamWriteMutex = Mutex()
            val streamJobs = java.util.Collections.synchronizedList(mutableListOf<kotlinx.coroutines.Job>())

            suspend fun persistSingleRepost(item: InstagramRepostItem) {
                val sc = item.shortcode.trim()
                if (sc.isBlank()) return
                streamWriteMutex.withLock {
                    val isFirstInThisScan = seenCodes.add(sc)
                    val rowId = "${cleanUser}_$sc"
                    val prev = existingByCode[sc]
                    val entity = if (prev == null) {
                        if (isFirstInThisScan) {
                            newlyDiscoveredCount.incrementAndGet()
                        }
                        RepostEntity(
                            id = rowId,
                            targetUsername = cleanUser,
                            originalShortcode = sc,
                            originalMediaId = item.mediaId,
                            originalAuthorUsername = item.originalAuthorUsername,
                            originalAuthorFullName = item.originalAuthorFullName,
                            originalAuthorAvatarUrl = item.originalAuthorAvatarUrl,
                            mediaType = item.mediaType,
                            caption = item.caption,
                            thumbnailUrl = item.thumbnailUrl,
                            videoUrl = item.videoUrl,
                            likeCount = item.likeCount,
                            commentCount = item.commentCount,
                            repostedAt = item.repostedAt,
                            firstSeenAt = now,
                            lastSeenAt = now,
                            isVanished = false,
                            vanishedAt = null
                        )
                    } else {
                        prev.copy(
                            originalMediaId = prev.originalMediaId ?: item.mediaId,
                            originalAuthorUsername = item.originalAuthorUsername.ifBlank { prev.originalAuthorUsername },
                            originalAuthorFullName = item.originalAuthorFullName.ifBlank { prev.originalAuthorFullName },
                            originalAuthorAvatarUrl = item.originalAuthorAvatarUrl ?: prev.originalAuthorAvatarUrl,
                            mediaType = if (prev.mediaType == "image" && item.mediaType != "image") item.mediaType else prev.mediaType,
                            caption = item.caption ?: prev.caption,
                            thumbnailUrl = item.thumbnailUrl.ifBlank { prev.thumbnailUrl },
                            videoUrl = item.videoUrl ?: prev.videoUrl,
                            likeCount = if (item.likeCount > 0) item.likeCount else prev.likeCount,
                            commentCount = if (item.commentCount > 0) item.commentCount else prev.commentCount,
                            lastSeenAt = now,
                            isVanished = false,
                            vanishedAt = null
                        )
                    }
                    repostMissingStreakMap.remove("$cleanUser:$sc")

                    // Write immediately one-by-one so Room Flow shows each item live as it is indexed!
                    repostDao.upsertReposts(listOf(entity))
                    existingByCode[sc] = entity
                    if (isFirstInThisScan) {
                        _repostIndexingProgress.value = _repostIndexingProgress.value + (cleanUser to streamedCount.incrementAndGet())
                    }

                    if (isFirstInThisScan && prev == null && !wasInitialBaseline) {
                        val authorLabel = item.originalAuthorUsername
                            .takeIf { it.isNotBlank() }
                            ?.let { "@$it" }
                            ?: "/p/$sc"
                        val title = LanguageManager.getString(context, R.string.notif_repost_added_title, cleanUser)
                        val desc = LanguageManager.getString(context, R.string.notif_repost_added_desc, authorLabel)
                        val thumb = entity.thumbnailUrl.takeIf { it.isNotBlank() } ?: entity.originalAuthorAvatarUrl
                        val repostMediaType = "repost_${entity.mediaType}"
                        val subMeta = buildRepostSubtitleMeta(entity.originalAuthorUsername, entity.caption)
                        database.changeLogDao().insertLog(
                            ChangeLogEntity(
                                targetUsername = cleanUser,
                                eventType = "repost_added",
                                title = title,
                                oldValue = sc,
                                newValue = desc,
                                timestamp = now,
                                mediaThumbnailPath = thumb,
                                mediaType = repostMediaType,
                                refId = sc,
                                subtitleMeta = subMeta
                            )
                        )
                        if (settings.repostsNotifyNew.value) {
                            dispatchAlert(
                                targetUsername = cleanUser,
                                eventType = "repost_added",
                                title = title,
                                message = desc,
                                timestamp = now,
                                mediaThumbnailPath = thumb,
                                mediaType = repostMediaType,
                                refId = sc,
                                subtitleMeta = subMeta
                            )
                        }
                    } else if (isFirstInThisScan && prev != null && prev.isVanished) {
                        val authorLabel = prev.originalAuthorUsername
                            .takeIf { it.isNotBlank() }
                            ?.let { "@$it" }
                            ?: "/p/$sc"
                        val title = LanguageManager.getString(context, R.string.notif_repost_added_title, cleanUser)
                        val desc = LanguageManager.getString(context, R.string.notif_repost_added_desc, authorLabel)
                        val thumb = entity.thumbnailUrl.takeIf { it.isNotBlank() } ?: entity.originalAuthorAvatarUrl
                        val repostMediaType = "repost_${entity.mediaType}"
                        val subMeta = buildRepostSubtitleMeta(entity.originalAuthorUsername, entity.caption)
                        database.changeLogDao().insertLog(
                            ChangeLogEntity(
                                targetUsername = cleanUser,
                                eventType = "repost_added",
                                title = title,
                                oldValue = sc,
                                newValue = desc,
                                timestamp = now,
                                mediaThumbnailPath = thumb,
                                mediaType = repostMediaType,
                                refId = sc,
                                subtitleMeta = subMeta
                            )
                        )
                    }
                }
            }

            val result = instagramEngine.fetchUserRepostsDetailed(
                userId = target?.instagramId,
                username = cleanUser,
                cookieString = cookie,
                limit = 40,
                onItemDiscovered = { discoveredItem ->
                    val job = appBackgroundScope.launch {
                        persistSingleRepost(discoveredItem)
                    }
                    streamJobs.add(job)
                }
            )

            // Wait for all live one-by-one Room writes to settle
            val pendingJobs = synchronized(streamJobs) { streamJobs.toList() }
            pendingJobs.forEach { it.join() }

            if (result.isPrivate || result.requiresSession) {
                val isPrivateAccount = target?.isPrivate == true
                if (isPrivateAccount) {
                    _repostSyncState.value = _repostSyncState.value + (cleanUser to PostSyncStatus.REQUIRES_SESSION)
                    return@async PostSyncStatus.REQUIRES_SESSION
                }
                // Public account hit Instagram's anonymous login-wall on /reposts/; keep monitoring healthy and retry later
                lastRepostsCheckMs[cleanUser] = now
                AppLogger.rateLimitedWarn(
                    throttleKey = "repost_login_wall_$cleanUser",
                    windowMs = 30L * 60_000L,
                    tag = "ProfileInspector",
                    message = "Reposts tab for public @$cleanUser requested login on anonymous probe (sessionPolicy=${target?.sessionPolicy ?: "AUTO"}) — will auto-retry on next cycle"
                )
                val status = if (existingList.isNotEmpty()) PostSyncStatus.COMPLETED else PostSyncStatus.REQUIRES_SESSION
                _repostSyncState.value = _repostSyncState.value + (cleanUser to status)
                return@async status
            }
            lastRepostsCheckMs[cleanUser] = now

            // Ensure any final enriched items not yet streamed are persisted
            for (item in result.items) {
                persistSingleRepost(item)
            }

            // Authoritative unrepost / vanished detection with multi-layer false-positive protection:
            // 1. Must be a complete, non-truncated authoritative scan (hasMorePages=false, size < limit).
            // 2. Reject mass-drop glitches (>50% missing at once when >=3 active, or empty when not confirmedEmpty).
            // 3. Require REPOST_VANISH_CONFIRM_SCANS consecutive authoritative misses per shortcode.
            // 4. Deduplicate vanished notifications per shortcode within 12 hours.
            val canEvaluateVanished = result.authoritative &&
                !result.hasMorePages &&
                result.items.size < 40 &&
                (seenCodes.isNotEmpty() || result.confirmedEmpty)

            if (canEvaluateVanished && !wasInitialBaseline) {
                val activeBefore = existingList.filter { !it.isVanished }
                val missingCandidates = activeBefore.filter { it.originalShortcode !in seenCodes }
                val isMassDropAnomaly = !result.confirmedEmpty &&
                    activeBefore.size >= 3 &&
                    missingCandidates.size > (activeBefore.size / 2)

                if (isMassDropAnomaly) {
                    AppLogger.w(
                        "ProfileInspector",
                        "Repost vanish guard: ignored mass-drop anomaly for @$cleanUser (${missingCandidates.size}/${activeBefore.size} missing in single scan)"
                    )
                } else {
                    for (prev in missingCandidates) {
                        val streakKey = "$cleanUser:${prev.originalShortcode}"
                        val nextStreak = (repostMissingStreakMap[streakKey] ?: 0) + 1
                        if (nextStreak < REPOST_VANISH_CONFIRM_SCANS) {
                            repostMissingStreakMap[streakKey] = nextStreak
                            AppLogger.d(
                                "ProfileInspector",
                                "Repost @$cleanUser/${prev.originalShortcode} missing scan $nextStreak/$REPOST_VANISH_CONFIRM_SCANS — waiting to confirm"
                            )
                            continue
                        }

                        repostMissingStreakMap.remove(streakKey)
                        repostDao.markVanished(prev.id, now)

                        val recentLog = database.changeLogDao().getLatestLogForEventAndOldValue(
                            cleanUser,
                            "repost_vanished",
                            prev.originalShortcode
                        )
                        if (recentLog != null && (now - recentLog.timestamp) < REPOST_VANISHED_DEDUP_WINDOW_MS) {
                            continue
                        }

                        val authorLabel = prev.originalAuthorUsername
                            .takeIf { it.isNotBlank() }
                            ?.let { "@$it" }
                            ?: "/p/${prev.originalShortcode}"
                        val title = LanguageManager.getString(context, R.string.notif_repost_vanished_title, cleanUser)
                        val desc = LanguageManager.getString(context, R.string.notif_repost_vanished_desc, authorLabel)
                        val thumb = prev.thumbnailUrl.takeIf { it.isNotBlank() } ?: prev.originalAuthorAvatarUrl
                        val repostMediaType = "repost_${prev.mediaType}"
                        val subMeta = buildRepostSubtitleMeta(prev.originalAuthorUsername, prev.caption)
                        database.changeLogDao().insertLog(
                            ChangeLogEntity(
                                targetUsername = cleanUser,
                                eventType = "repost_vanished",
                                title = title,
                                oldValue = prev.originalShortcode,
                                newValue = desc,
                                timestamp = now,
                                mediaThumbnailPath = thumb,
                                mediaType = repostMediaType,
                                refId = prev.originalShortcode,
                                subtitleMeta = subMeta
                            )
                        )
                        if (settings.repostsNotifyVanished.value) {
                            dispatchAlert(
                                targetUsername = cleanUser,
                                eventType = "repost_vanished",
                                title = title,
                                message = desc,
                                timestamp = now,
                                mediaThumbnailPath = thumb,
                                mediaType = repostMediaType,
                                refId = prev.originalShortcode,
                                subtitleMeta = subMeta
                            )
                        }
                    }
                }
            }

            AppLogger.i(
                "ProfileInspector",
                "Reposts indexed for @$cleanUser: found=${result.items.size}, new=${newlyDiscoveredCount.get()}, authoritative=${result.authoritative}"
            )
            _repostSyncState.value = _repostSyncState.value + (cleanUser to PostSyncStatus.COMPLETED)
            PostSyncStatus.COMPLETED
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            AppLogger.w("ProfileInspector", "syncRepostsForTarget(@$cleanUser) failed: ${e.message}")
            _repostSyncState.value = _repostSyncState.value + (cleanUser to PostSyncStatus.FAILED)
            PostSyncStatus.FAILED
        } finally {
            _repostIndexingProgress.value = _repostIndexingProgress.value - cleanUser
            mutex.unlock()
        }
    }.await()

    suspend fun fetchAndCacheAccountAbout(
        username: String,
        forceRefresh: Boolean = false
    ): InstagramAccountAbout = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().trimStart('@').lowercase()
        val targetDao = database.targetDao()
        val existing = targetDao.getTarget(cleanUser)
        val now = System.currentTimeMillis()
        val cacheTtlMs = 24L * 60L * 60L * 1000L

        if (!forceRefresh && existing != null &&
            existing.accountAboutCheckedAt > 0L &&
            (now - existing.accountAboutCheckedAt) < cacheTtlMs &&
            (!existing.accountJoinedDate.isNullOrBlank() || !existing.accountCountry.isNullOrBlank())
        ) {
            return@withContext InstagramAccountAbout(
                dateJoined = existing.accountJoinedDate,
                country = existing.accountCountry,
                isVerified = existing.isVerified,
                requiresSession = false,
                fetchedLive = false
            )
        }

        val cookie = resolveEffectiveCookie(existing)
        val about = instagramEngine.fetchAccountAboutInfo(
            username = cleanUser,
            userId = existing?.instagramId,
            cookieString = cookie
        )

        if (existing != null && (about.fetchedLive || about.dateJoined != null || about.country != null || about.isVerified != null)) {
            targetDao.updateAccountAboutInfo(
                username = cleanUser,
                accountJoinedDate = about.dateJoined,
                accountCountry = about.country,
                isVerified = about.isVerified ?: existing.isVerified,
                checkedAt = now
            )
        }

        InstagramAccountAbout(
            dateJoined = about.dateJoined ?: existing?.accountJoinedDate,
            country = about.country ?: existing?.accountCountry,
            isVerified = about.isVerified ?: existing?.isVerified,
            requiresSession = about.requiresSession && existing?.accountJoinedDate.isNullOrBlank() && existing?.accountCountry.isNullOrBlank(),
            fetchedLive = about.fetchedLive
        )
    }

    internal fun resolveEffectiveCookie(
        target: TargetEntity?,
        explicitCookie: String? = null
    ): String? {
        val candidate = explicitCookie?.takeIf { it.isNotBlank() }
            ?: sessionManager.getCookieString().takeIf { it.isNotBlank() }
        return resolveCookieForPolicy(candidate, target?.sessionPolicy)
    }

    companion object {
        fun resolveCookieForPolicy(rawCookie: String?, sessionPolicy: String?): String? {
            val cleanCookie = rawCookie?.trim()?.takeIf { it.isNotBlank() }
            return when (TargetSessionPolicy.fromKey(sessionPolicy)) {
                TargetSessionPolicy.NO_SESSION -> null
                TargetSessionPolicy.USE_SESSION -> cleanCookie
                TargetSessionPolicy.AUTO -> cleanCookie
            }
        }

        private const val AVATAR_DHASH_THRESHOLD = 6
        private const val HIGHLIGHT_TRAY_REFRESH_INTERVAL_MS = 3L * 60L * 1000L
        private const val ACTIVE_STORY_REFRESH_INTERVAL_MS = 3L * 60L * 1000L
        private const val FRIENDSHIP_REFRESH_INTERVAL_MS = 15L * 60L * 1000L
        private const val REPOSTS_REFRESH_INTERVAL_MS = 10L * 60L * 1000L
        private const val UNFOLLOWED_PRIVATE_COOLDOWN_MS = 30L * 60L * 1000L
        private const val MAX_VERIFY_CANDIDATES_PER_CYCLE = 20
        private const val PRIVATE_MISSING_CONFIRM_CHECKS = 2
        private const val HIGHLIGHT_VANISH_CONFIRM_SCANS = 3
        private const val STORY_VANISH_CONFIRM_SCANS = 3
        private const val CONSECUTIVE_UNFOLLOW_CONFIRMS = 2
        private const val POST_VANISHED_DEDUP_WINDOW_MS = 12L * 60L * 60L * 1000L
        private const val REPOST_VANISH_CONFIRM_SCANS = 3
        private const val REPOST_VANISHED_DEDUP_WINDOW_MS = 12L * 60L * 60L * 1000L
    }
}
