package com.instalogger.app.service

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationCompat
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.MainActivity
import com.instalogger.app.R
import com.instalogger.app.util.VaultStorageManager
import com.instalogger.app.settings.NotificationCategory
import com.instalogger.app.util.AppLogger
import com.instalogger.app.util.LanguageManager
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class InstaLoggerForegroundService : Service() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)
    private var isRunning = false
    private var wakeLock: PowerManager.WakeLock? = null
    private val lastBackfillAttemptMs = ConcurrentHashMap<String, Long>()
    private val lastCommentTrackerCheckMs = ConcurrentHashMap<String, Long>()
    private val consecutiveFailures = ConcurrentHashMap<String, Int>()
    private val failureBackoffUntilMs = ConcurrentHashMap<String, Long>()
    private var lastNotificationStatusText: String? = null
    private var lastBackgroundUpdateCheckMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        instance = this
        startInForeground()
        startMonitoringLoop()
    }

    @SuppressLint("WakelockTimeout")
    private fun syncWakeLock(keepAwake: Boolean) {
        try {
            if (keepAwake) {
                if (wakeLock == null) {
                    val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                    wakeLock = pm?.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        "InstaLogger::BackgroundArchiverWakeLock"
                    )?.apply {
                        setReferenceCounted(false)
                    }
                }
                // Renew rolling 10-minute wake lock each cycle so CPU stays active without permanent leaks
                wakeLock?.acquire(WAKELOCK_RENEWAL_MS)
            } else {
                releaseWakeLock()
            }
        } catch (e: Exception) {
            AppLogger.w("ForegroundService", "WakeLock sync error: ${e.message}")
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
    }

    private var cachedAppLogoBitmap: Bitmap? = null

    private fun getAppLogoBitmap(): Bitmap? {
        cachedAppLogoBitmap?.let { return it }
        return runCatching {
            val drawable = ContextCompat.getDrawable(this, R.mipmap.ic_launcher) ?: return null
            val sizePx = (48 * resources.displayMetrics.density).toInt().coerceIn(96, 192)
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, sizePx, sizePx)
            drawable.draw(canvas)
            cachedAppLogoBitmap = bitmap
            bitmap
        }.getOrNull()
    }

    private fun buildForegroundNotification(customStatus: String? = null): Notification {
        val app = application as InstaLoggerApp
        val settings = app.settingsManager
        val resCtx = LanguageManager.getLocalizedAppContext(this)
        val stealthFg = settings.stealthNotificationsEnabled.value && settings.stealthForegroundNotif.value

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val resolvedTitle = if (stealthFg) {
            resCtx.getString(R.string.stealth_fg_title)
        } else {
            resCtx.getString(R.string.service_notification_title)
        }
        val resolvedText = if (stealthFg) {
            resCtx.getString(R.string.stealth_fg_desc)
        } else {
            customStatus ?: resCtx.getString(R.string.service_notification_desc)
        }
        val smallIconRes = if (stealthFg) {
            settings.stealthNotifIconStyle.value.iconRes
        } else {
            R.drawable.ic_notification
        }
        val tintColor = if (stealthFg) 0xFF64748B.toInt() else 0xFFD62976.toInt()

        return NotificationCompat.Builder(this, InstaLoggerApp.CHANNEL_FOREGROUND_ID)
            .setContentTitle(resolvedTitle)
            .setContentText(resolvedText)
            .setSmallIcon(smallIconRes)
            .setColor(tintColor)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun startInForeground() {
        val notification = buildForegroundNotification()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateForegroundNotification(customStatus: String? = null) {
        try {
            val statusKey = customStatus ?: "__default__"
            if (statusKey == lastNotificationStatusText) return
            lastNotificationStatusText = statusKey
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.notify(NOTIFICATION_ID, buildForegroundNotification(customStatus))
        } catch (_: Exception) {
        }
    }

    private fun updateForegroundNotificationLanguage() {
        lastNotificationStatusText = null
        updateForegroundNotification(null)
    }

    private fun startMonitoringLoop() {
        if (isRunning) return
        isRunning = true

        serviceScope.launch {
            val app = application as InstaLoggerApp
            val database = app.database
            val profileInspector = app.profileInspector
            val settings = app.settingsManager
            val orchestrator = app.mediaDownloadOrchestrator

            AppLogger.i("ForegroundService", "Parallel background monitoring engine started")

            while (isActive) {
                val speed = settings.archiverSpeedPreset.value
                val keepAwake = settings.keepAwakeEnabled.value
                val autoArchive = settings.autoArchivePendingEnabled.value

                syncWakeLock(keepAwake)

                try {
                    val activeTargets = database.targetDao().getActiveTargets()
                    val (deletedZombies, liveTargets) = activeTargets.partition { profileInspector.isTargetDeleted(it.username) }
                    for (zombie in deletedZombies) {
                        AppLogger.i("ForegroundService", "Purging zombie tombstoned target @${zombie.username} from Room DB")
                        database.targetDao().deleteTarget(zombie.username)
                        consecutiveFailures.remove(zombie.username)
                        failureBackoffUntilMs.remove(zombie.username)
                        lastBackfillAttemptMs.remove(zombie.username)
                    }
                    val now = System.currentTimeMillis()

                    val activeDl = orchestrator.activeDownloadCount.value
                    val queuedDl = orchestrator.queuedDownloadCount.value
                    val resCtx = LanguageManager.getLocalizedAppContext(this@InstaLoggerForegroundService)
                    val liveStatus = if (activeDl > 0 || queuedDl > 0) {
                        resCtx.getString(
                            R.string.service_notification_live_downloads,
                            speed.key,
                            speed.downloadWorkers,
                            activeDl,
                            queuedDl
                        )
                    } else {
                        resCtx.getString(
                            R.string.service_notification_live_idle,
                            liveTargets.size,
                            speed.key,
                            speed.downloadWorkers
                        )
                    }
                    updateForegroundNotification(liveStatus)

                    if (now - lastBackgroundUpdateCheckMs >= 12L * 60L * 60L * 1000L) {
                        lastBackgroundUpdateCheckMs = now
                        app.updateManager.checkForUpdatesAsync(
                            manual = false,
                            openSheetIfAvailable = false,
                            notifyIfAvailable = true
                        )
                    }

                    if (liveTargets.isNotEmpty()) {
                        val isPureAnonymous = !app.sessionManager.hasSession() &&
                            !app.relayGatewayManager.isOperational(com.instalogger.app.engine.gateway.GatewayFeature.PROFILES)
                        // In pure sessionless direct mode, serialize checks with natural spacing
                        // so 4+ targets never fire a synchronized burst that triggers Instagram is_from_rle.
                        val effectiveWorkers = if (isPureAnonymous) 1 else speed.targetWorkers.coerceIn(1, 6)
                        val targetSem = Semaphore(effectiveWorkers)
                        coroutineScope {
                            liveTargets.map { target ->
                                async {
                                    targetSem.withPermit {
                                        val checkNow = System.currentTimeMillis()
                                        val rleRemainingMs = if (isPureAnonymous) {
                                            com.instalogger.app.engine.InstagramEngine.getAnonymousRleRemainingMs(checkNow)
                                        } else 0L
                                        val baseIntervalMs = target.effectiveCheckIntervalSeconds() * 1000L
                                        // During IP-wide SSR RLE cooldown, private targets pause silently so the IP recovers,
                                        // while public targets continue updating gently via /<user>/embed/ (min 3m interval).
                                        val intervalMs = if (isPureAnonymous && rleRemainingMs > 0L && !target.isPrivate) {
                                            maxOf(baseIntervalMs, 180_000L)
                                        } else {
                                            baseIntervalMs
                                        }
                                        val lastCheck = target.lastCheckedAt ?: 0L
                                        val backoffUntil = failureBackoffUntilMs[target.username] ?: 0L
                                        val pausedForIpRle = isPureAnonymous && rleRemainingMs > 0L && target.isPrivate

                                        if (!pausedForIpRle && checkNow - lastCheck >= intervalMs && checkNow >= backoffUntil) {
                                            try {
                                                val res = profileInspector.inspectTarget(target.username)
                                                if (res.isSuccess) {
                                                    consecutiveFailures.remove(target.username)
                                                    failureBackoffUntilMs.remove(target.username)
                                                } else {
                                                    val failCount = (consecutiveFailures[target.username] ?: 0) + 1
                                                    consecutiveFailures[target.username] = failCount
                                                    val isNotFound = res.exceptionOrNull() is com.instalogger.app.engine.ProfileNotFoundException
                                                    val delayMs = computeBackoffDelayMs(
                                                        failCount = failCount,
                                                        isNotFound = isNotFound,
                                                        isPureAnonymous = isPureAnonymous
                                                    )
                                                    val sharedRleMs = if (isPureAnonymous) {
                                                        com.instalogger.app.engine.InstagramEngine.getAnonymousRleRemainingMs()
                                                    } else 0L
                                                    val effectiveDelayMs = maxOf(delayMs, sharedRleMs)
                                                    failureBackoffUntilMs[target.username] = System.currentTimeMillis() + effectiveDelayMs
                                                    AppLogger.w(
                                                        "ForegroundService",
                                                        "Backoff @${target.username} for ${effectiveDelayMs / 1000}s after failure #$failCount (${if (isNotFound) "NOT_FOUND" else res.exceptionOrNull()?.message?.take(80) ?: "unknown"})"
                                                    )
                                                }
                                            } catch (e: Exception) {
                                                val failCount = (consecutiveFailures[target.username] ?: 0) + 1
                                                consecutiveFailures[target.username] = failCount
                                                val delayMs = computeBackoffDelayMs(
                                                    failCount = failCount,
                                                    isNotFound = false,
                                                    isPureAnonymous = isPureAnonymous
                                                )
                                                failureBackoffUntilMs[target.username] = System.currentTimeMillis() + delayMs
                                                AppLogger.w("ForegroundService", "inspectTarget(@${target.username}) error (backoff ${delayMs / 1000}s): ${e.message}")
                                            }
                                            if (isPureAnonymous) {
                                                delay(1_800L + kotlin.random.Random.nextLong(1_200L))
                                            }
                                        } else if (autoArchive && !pausedForIpRle && rleRemainingMs == 0L && checkNow >= backoffUntil) {
                                            val lastBackfill = lastBackfillAttemptMs[target.username] ?: 0L
                                            if (checkNow - lastBackfill >= BACKFILL_COOLDOWN_MS) {
                                                lastBackfillAttemptMs[target.username] = checkNow
                                                try {
                                                    profileInspector.backfillUnarchivedContent(target)
                                                } catch (e: Exception) {
                                                    AppLogger.w("ForegroundService", "backfill(@${target.username}) error: ${e.message}")
                                                }
                                            }
                                        }

                                        // Background Comment Trackers evaluation (throttled every 5m, only if enabled rules exist)
                                        if (!pausedForIpRle && rleRemainingMs == 0L && checkNow >= backoffUntil) {
                                            val lastTrackerRun = lastCommentTrackerCheckMs[target.username] ?: 0L
                                            if (checkNow - lastTrackerRun >= COMMENT_TRACKER_COOLDOWN_MS) {
                                                lastCommentTrackerCheckMs[target.username] = checkNow
                                                try {
                                                    profileInspector.runScheduledCommentTrackers(target.username)
                                                } catch (e: Exception) {
                                                    AppLogger.w("ForegroundService", "commentTrackers(@${target.username}) error: ${e.message}")
                                                }
                                            }
                                        }
                                    }
                                }
                            }.awaitAll()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLogger.w("ForegroundService", "Monitoring sweep error: ${e.message}")
                }

                delay(speed.loopTickMs.coerceIn(1_500L, 15_000L))
            }
        }
    }

    private fun decodeLocalThumbnailBitmap(path: String?): Bitmap? {
        if (path.isNullOrBlank() || path.startsWith("http")) return null
        return runCatching {
            val file = File(path)
            if (!file.exists() || file.length() <= 0L) return null
            val bytes = if (path.endsWith(".enc", ignoreCase = true) || path.contains("/vault/", ignoreCase = true)) {
                VaultStorageManager.getInstance(this).readEncryptedFile(file) ?: file.readBytes()
            } else {
                file.readBytes()
            }
            if (bytes.isEmpty()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > 256 || bounds.outHeight / sample > 256) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }.getOrNull()
    }

    fun showAlertNotification(
        id: Long,
        title: String,
        message: String,
        eventType: String? = null,
        targetUsername: String? = null,
        mediaThumbnailPath: String? = null,
        refId: String? = null
    ) {
        val app = application as InstaLoggerApp
        val settings = app.settingsManager

        if (!settings.isNotificationAllowed(eventType, targetUsername)) return

        val cat = NotificationCategory.fromEventType(eventType)
        val channelId = cat.channelId

        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val cleanRef = refId?.trim()?.takeIf { it.isNotBlank() }
        val notifIntId = if (cleanRef != null) {
            (cleanRef.hashCode() and 0x7FFFFFFF).coerceAtLeast(100)
        } else {
            (id and 0x7FFFFFFFL).toInt()
        }

        val contentIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (!targetUsername.isNullOrBlank()) {
                putExtra(MainActivity.EXTRA_TARGET_USERNAME, targetUsername)
            }
            if (!eventType.isNullOrBlank()) {
                putExtra(MainActivity.EXTRA_EVENT_TYPE, eventType)
            }
        }
        val pendingContent = PendingIntent.getActivity(
            this,
            notifIntId,
            contentIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val resCtx = LanguageManager.getLocalizedAppContext(this)
        val stealthActive = settings.stealthNotificationsEnabled.value

        val resolvedTitle = if (stealthActive) {
            settings.stealthNotifTitle.value.trim().ifBlank {
                resCtx.getString(R.string.stealth_notif_default_title)
            }
        } else {
            title
        }
        val resolvedMessage = if (stealthActive) {
            settings.stealthNotifBody.value.trim().ifBlank {
                resCtx.getString(R.string.stealth_notif_default_body)
            }
        } else {
            message
        }
        val smallIconRes = if (stealthActive) {
            settings.stealthNotifIconStyle.value.iconRes
        } else {
            R.drawable.ic_notification
        }
        val accentColor = if (stealthActive) 0xFF64748B.toInt() else 0xFFD62976.toInt()

        val notifTag = when {
            cleanRef != null -> "adaptive_$cleanRef"
            stealthActive -> "stealth_alert_$id"
            else -> "${eventType ?: "alert"}_$title"
        }
        val markReadIntent = Intent(this, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_MARK_READ
            putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, id)
            putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_TAG, notifTag)
            putExtra(NotificationActionReceiver.EXTRA_SYSTEM_NOTIF_ID, notifIntId)
        }
        val pendingMarkRead = PendingIntent.getBroadcast(
            this,
            notifIntId,
            markReadIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val largeIcon = if (stealthActive && settings.stealthNotifHideMedia.value) {
            null
        } else {
            decodeLocalThumbnailBitmap(mediaThumbnailPath) ?: if (stealthActive) null else getAppLogoBitmap()
        }

        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(smallIconRes)
            .setColor(accentColor)
            .setContentTitle(resolvedTitle)
            .setContentText(resolvedMessage)
            .setStyle(NotificationCompat.BigTextStyle().bigText(resolvedMessage))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(pendingContent)

        if (largeIcon != null) {
            builder.setLargeIcon(largeIcon)
        }

        if (stealthActive) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        } else {
            builder.addAction(
                R.drawable.ic_notification,
                LanguageManager.getString(this, R.string.action_mark_read),
                pendingMarkRead
            )
        }

        if (!settings.soundEnabled.value) {
            builder.setSilent(true)
        }
        if (!settings.vibrationEnabled.value) {
            builder.setVibrate(longArrayOf(0L))
        }

        notificationManager.notify(notifTag, notifIntId, builder.build())
    }

    /**
     * Updates an existing adaptive notification in-place (same deterministic tag & ID derived from [refKey])
     * without re-ringing or spawning duplicate alerts.
     */
    fun showAdaptiveStatusNotification(
        refKey: String,
        title: String,
        message: String,
        eventType: String? = null,
        targetUsername: String? = null,
        mediaThumbnailPath: String? = null,
        ongoing: Boolean = false,
        progressCurrent: Int = 0,
        progressMax: Int = 0,
        onlyAlertOnce: Boolean = true
    ) {
        val cleanRef = refKey.trim()
        if (cleanRef.isBlank()) return

        val app = application as InstaLoggerApp
        val settings = app.settingsManager
        val isProgressEvent = eventType == "comment_archive_progress" || eventType == "comment_archive_done"
        if (!isProgressEvent && !settings.isNotificationAllowed(eventType, targetUsername)) return
        if (isProgressEvent && !settings.statusBarNotifications.value) return

        val cat = if (isProgressEvent) NotificationCategory.ACTIVITY_UPDATES else NotificationCategory.fromEventType(eventType)
        val channelId = if (ongoing && isProgressEvent) InstaLoggerApp.CHANNEL_FOREGROUND_ID else cat.channelId
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val notifTag = "adaptive_$cleanRef"
        val notifIntId = (cleanRef.hashCode() and 0x7FFFFFFF).coerceAtLeast(100)

        val contentIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (!targetUsername.isNullOrBlank()) {
                putExtra(MainActivity.EXTRA_TARGET_USERNAME, targetUsername)
            }
            if (!eventType.isNullOrBlank()) {
                putExtra(MainActivity.EXTRA_EVENT_TYPE, eventType)
            }
        }
        val pendingContent = PendingIntent.getActivity(
            this,
            notifIntId,
            contentIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val resCtx = LanguageManager.getLocalizedAppContext(this)
        val stealthActive = settings.stealthNotificationsEnabled.value

        val resolvedTitle = if (stealthActive) {
            settings.stealthNotifTitle.value.trim().ifBlank {
                resCtx.getString(R.string.stealth_notif_default_title)
            }
        } else title

        val resolvedMessage = if (stealthActive) {
            settings.stealthNotifBody.value.trim().ifBlank {
                resCtx.getString(R.string.stealth_notif_default_body)
            }
        } else message

        val smallIconRes = if (stealthActive) {
            settings.stealthNotifIconStyle.value.iconRes
        } else {
            R.drawable.ic_notification
        }
        val accentColor = if (stealthActive) 0xFF64748B.toInt() else 0xFFD62976.toInt()

        val largeIcon = if (stealthActive && settings.stealthNotifHideMedia.value) {
            null
        } else {
            decodeLocalThumbnailBitmap(mediaThumbnailPath) ?: if (stealthActive) null else getAppLogoBitmap()
        }

        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(smallIconRes)
            .setColor(accentColor)
            .setContentTitle(resolvedTitle)
            .setContentText(resolvedMessage)
            .setStyle(NotificationCompat.BigTextStyle().bigText(resolvedMessage))
            .setPriority(if (ongoing) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setContentIntent(pendingContent)

        if (onlyAlertOnce) {
            builder.setSilent(true)
        } else {
            if (!settings.soundEnabled.value) builder.setSilent(true)
            if (!settings.vibrationEnabled.value) builder.setVibrate(longArrayOf(0L))
        }

        if (progressMax > 0) {
            builder.setProgress(progressMax, progressCurrent.coerceIn(0, progressMax), false)
        } else {
            builder.setProgress(0, 0, false)
        }

        if (largeIcon != null) {
            builder.setLargeIcon(largeIcon)
        }
        if (stealthActive) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        }

        notificationManager.notify(notifTag, notifIntId, builder.build())
    }

    fun showUpdateNotification(
        versionCode: Int,
        title: String,
        message: String
    ) {
        val app = application as InstaLoggerApp
        val settings = app.settingsManager
        if (!settings.isNotificationCategoryAllowed(NotificationCategory.SYSTEM_ALERTS)) return

        val resCtx = LanguageManager.getLocalizedAppContext(this)
        val stealthActive = settings.stealthNotificationsEnabled.value

        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_UPDATE_SHEET, true)
        }
        val pending = PendingIntent.getActivity(
            this,
            9000 + (versionCode and 0x0FFF),
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val resolvedTitle = if (stealthActive) {
            settings.stealthNotifTitle.value.trim().ifBlank {
                resCtx.getString(R.string.stealth_notif_default_title)
            }
        } else title

        val resolvedMsg = if (stealthActive) {
            settings.stealthNotifBody.value.trim().ifBlank {
                resCtx.getString(R.string.stealth_notif_default_body)
            }
        } else message

        val smallIconRes = if (stealthActive) {
            settings.stealthNotifIconStyle.value.iconRes
        } else R.drawable.ic_notification

        val builder = NotificationCompat.Builder(this, NotificationCategory.SYSTEM_ALERTS.channelId)
            .setSmallIcon(smallIconRes)
            .setColor(if (stealthActive) 0xFF64748B.toInt() else 0xFF0A84FF.toInt())
            .setContentTitle(resolvedTitle)
            .setContentText(resolvedMsg)
            .setStyle(NotificationCompat.BigTextStyle().bigText(resolvedMsg))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pending)

        if (!stealthActive) {
            builder.setLargeIcon(getAppLogoBitmap())
        }

        notificationManager.notify("app_update_$versionCode", 9001, builder.build())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        releaseWakeLock()
        instance = null
        isRunning = false
        serviceJob.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val NOTIFICATION_ID = 1001
        private const val WAKELOCK_RENEWAL_MS = 10 * 60 * 1000L
        private const val BACKFILL_COOLDOWN_MS = 3 * 60 * 1000L
        private const val COMMENT_TRACKER_COOLDOWN_MS = 5 * 60 * 1000L

        @Volatile
        var instance: InstaLoggerForegroundService? = null
            private set

        fun start(context: Context) {
            val intent = Intent(context, InstaLoggerForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, InstaLoggerForegroundService::class.java)
            context.stopService(intent)
        }

        fun refreshLanguageNotification() {
            instance?.updateForegroundNotificationLanguage()
        }

        fun resetTargetBackoff(username: String, fullReset: Boolean = false) {
            if (fullReset) {
                com.instalogger.app.engine.InstagramEngine.clearAnonymousCooldowns()
            } else {
                com.instalogger.app.engine.InstagramEngine.allowSingleAnonymousProbe()
            }
            val svc = instance ?: return
            val clean = username.trim().trimStart('@')
            if (clean.isBlank()) return
            svc.consecutiveFailures.keys.filter { it.equals(clean, ignoreCase = true) }.forEach {
                svc.consecutiveFailures.remove(it)
            }
            svc.failureBackoffUntilMs.keys.filter { it.equals(clean, ignoreCase = true) }.forEach {
                svc.failureBackoffUntilMs.remove(it)
            }
            svc.lastBackfillAttemptMs.keys.filter { it.equals(clean, ignoreCase = true) }.forEach {
                svc.lastBackfillAttemptMs.remove(it)
            }
        }

        fun resetAllBackoffs(fullReset: Boolean = false) {
            if (fullReset) {
                com.instalogger.app.engine.InstagramEngine.clearAnonymousCooldowns()
            } else {
                com.instalogger.app.engine.InstagramEngine.allowSingleAnonymousProbe()
            }
            val svc = instance ?: return
            svc.consecutiveFailures.clear()
            svc.failureBackoffUntilMs.clear()
            svc.lastBackfillAttemptMs.clear()
        }

        internal fun computeBackoffDelayMs(
            failCount: Int,
            isNotFound: Boolean,
            isPureAnonymous: Boolean,
            jitterFraction: Double = kotlin.random.Random.nextDouble(-0.20, 0.20)
        ): Long {
            if (isNotFound) return 30L * 60L * 1000L
            val n = failCount.coerceAtLeast(1)
            val baseMs = if (isPureAnonymous) {
                // 60s -> 120s -> 240s -> 480s -> 900s (15m max) so IP RLE buckets actually expire
                (60_000L shl (n - 1).coerceAtMost(4)).coerceAtMost(900_000L)
            } else {
                (30_000L shl (n - 1).coerceAtMost(4)).coerceAtMost(300_000L)
            }
            val factor = (1.0 + jitterFraction.coerceIn(-0.25, 0.25))
            return kotlin.math.round(baseMs * factor).toLong().coerceAtLeast(15_000L)
        }

        fun cancelAlertNotification(
            context: Context,
            notificationId: Long,
            refId: String? = null,
            eventType: String? = null,
            title: String? = null
        ) {
            runCatching {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val idInt = (notificationId and 0x7FFFFFFFL).toInt()
                val cleanRef = refId?.trim()?.takeIf { it.isNotBlank() }
                if (cleanRef != null) {
                    val refIntId = (cleanRef.hashCode() and 0x7FFFFFFF).coerceAtLeast(100)
                    nm.cancel("adaptive_$cleanRef", refIntId)
                    nm.cancel("adaptive_$cleanRef", idInt)
                }
                nm.cancel("stealth_alert_$notificationId", idInt)
                if (!title.isNullOrBlank()) {
                    nm.cancel("${eventType ?: "alert"}_$title", idInt)
                }
                if (idInt != NOTIFICATION_ID) {
                    nm.cancel(idInt)
                }
            }
        }

        fun cancelAllAlertNotifications(context: Context) {
            runCatching {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.activeNotifications.forEach { sbn ->
                    val isFg = sbn.id == NOTIFICATION_ID && sbn.tag == null
                    val isOngoing = (sbn.notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
                    if (!isFg && !isOngoing) {
                        if (sbn.tag != null) {
                            nm.cancel(sbn.tag, sbn.id)
                        } else {
                            nm.cancel(sbn.id)
                        }
                    }
                }
            }
        }

        fun sendStealthTestNotification(context: Context) {
            val app = context.applicationContext as? InstaLoggerApp ?: return
            val settings = app.settingsManager
            val resCtx = LanguageManager.getLocalizedAppContext(context)
            val stealthActive = settings.stealthNotificationsEnabled.value
            val title = if (stealthActive) {
                settings.stealthNotifTitle.value.trim().ifBlank {
                    resCtx.getString(R.string.stealth_notif_default_title)
                }
            } else {
                resCtx.getString(R.string.stealth_notif_preview_real_title)
            }
            val body = if (stealthActive) {
                settings.stealthNotifBody.value.trim().ifBlank {
                    resCtx.getString(R.string.stealth_notif_default_body)
                }
            } else {
                resCtx.getString(R.string.stealth_notif_preview_real_body)
            }
            val smallIconRes = if (stealthActive) {
                settings.stealthNotifIconStyle.value.iconRes
            } else {
                R.drawable.ic_notification
            }

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context,
                9988,
                openIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val builder = NotificationCompat.Builder(context, NotificationCategory.ACTIVITY_UPDATES.channelId)
                .setSmallIcon(smallIconRes)
                .setColor(if (stealthActive) 0xFF64748B.toInt() else 0xFFD62976.toInt())
                .setContentTitle(title)
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pending)

            if (!settings.soundEnabled.value) {
                builder.setSilent(true)
            }
            if (!settings.vibrationEnabled.value) {
                builder.setVibrate(longArrayOf(0L))
            }

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify("stealth_test_preview", 9988, builder.build())
        }
    }
}
