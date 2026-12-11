package com.instalogger.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.annotation.StringRes
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import java.io.File
import com.instalogger.app.data.local.AppDatabase
import com.instalogger.app.data.repository.NotificationRepository
import com.instalogger.app.engine.InstagramEngine
import com.instalogger.app.engine.ProfileInspector
import com.instalogger.app.engine.SessionManager
import com.instalogger.app.engine.gateway.RelayGatewayClient
import com.instalogger.app.engine.gateway.RelayGatewayManager
import com.instalogger.app.engine.media.DaemonBridgeProvider
import com.instalogger.app.engine.media.MediaDownloadOrchestrator
import com.instalogger.app.engine.media.NativeGraphProvider
import com.instalogger.app.engine.media.ProviderHealthTracker
import com.instalogger.app.engine.media.YtDlpEmbeddedProvider
import com.instalogger.app.engine.network.NetworkShieldManager
import com.instalogger.app.engine.network.NetworkTransportFactory
import com.instalogger.app.engine.network.TrafficCategory
import com.instalogger.app.settings.AppSettingsManager
import com.instalogger.app.settings.NotificationCategory
import com.instalogger.app.update.AppUpdateManager
import com.instalogger.app.engine.comments.CommentArchiveManager
import com.instalogger.app.util.AdaptiveNotificationSync
import com.instalogger.app.util.AppLockManager
import com.instalogger.app.util.AppLogger
import com.instalogger.app.util.ArchiveDirectoryManager
import com.instalogger.app.util.LanguageManager
import com.instalogger.app.util.RepostCacheManager
import com.instalogger.app.util.VaultMediaFetcher
import com.instalogger.app.util.VaultStorageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

data class StartupProgressState(
    val progress: Float = 0.08f,
    @StringRes val stageResId: Int = R.string.splash_stage_init,
    val isReady: Boolean = false
)

class InstaLoggerApp : Application(), ImageLoaderFactory {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val applicationScope: CoroutineScope get() = appScope

    private val _startupProgress = MutableStateFlow(StartupProgressState())
    val startupProgress: StateFlow<StartupProgressState> = _startupProgress.asStateFlow()

    lateinit var database: AppDatabase
        private set

    lateinit var sessionManager: SessionManager
        private set

    lateinit var relayGatewayManager: RelayGatewayManager
        private set

    lateinit var networkShieldManager: NetworkShieldManager
        private set

    lateinit var relayGatewayClient: RelayGatewayClient
        private set

    lateinit var instagramEngine: InstagramEngine
        private set

    lateinit var profileInspector: ProfileInspector
        private set

    lateinit var notificationRepository: NotificationRepository
        private set

    lateinit var settingsManager: AppSettingsManager
        private set

    lateinit var appLockManager: AppLockManager
        private set

    lateinit var vaultStorageManager: VaultStorageManager
        private set

    lateinit var ytDlpProvider: YtDlpEmbeddedProvider
        private set

    lateinit var providerHealthTracker: ProviderHealthTracker
        private set

    lateinit var mediaDownloadOrchestrator: MediaDownloadOrchestrator
        private set

    lateinit var updateManager: AppUpdateManager
        private set

    lateinit var repostCacheManager: RepostCacheManager
        private set

    lateinit var commentArchiveManager: CommentArchiveManager
        private set

    lateinit var adaptiveNotificationSync: AdaptiveNotificationSync
        private set

    lateinit var commentMediaCacheManager: com.instalogger.app.util.CommentMediaCacheManager
        private set

    override fun newImageLoader(): ImageLoader {
        val coilClient = NetworkTransportFactory.buildOrFallback(
            category = TrafficCategory.MEDIA_DOWNLOAD,
            connectTimeoutSeconds = 15,
            readTimeoutSeconds = 20,
            requestInterceptor = okhttp3.Interceptor { chain ->
                val req = chain.request()
                val host = req.url.host.lowercase()
                val builder = req.newBuilder()
                val isMetaHost = host.contains("instagram.com") ||
                    host.contains("cdninstagram.com") ||
                    host.contains("fbcdn.net") ||
                    host.contains("fbsbx.com")
                val isGifHost = host.contains("giphy.com") || host.contains("tenor.com")
                if (isMetaHost || isGifHost) {
                    if (req.header("User-Agent") == null) {
                        builder.header(
                            "User-Agent",
                            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                        )
                    }
                    if (req.header("Accept") == null) {
                        builder.header("Accept", "image/gif,image/webp,image/avif,image/apng,image/*,*/*;q=0.8")
                    }
                    if (isMetaHost && req.header("Referer") == null) {
                        builder.header("Referer", "https://www.instagram.com/")
                    }
                }
                chain.proceed(builder.build())
            }
        ).build()

        return ImageLoader.Builder(this)
            .okHttpClient(coilClient)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "coil_image_cache"))
                    .maxSizeBytes(128L * 1024L * 1024L)
                    .build()
            }
            .respectCacheHeaders(false)
            .allowHardware(true)
            .components {
                add(VaultMediaFetcher.Factory(this@InstaLoggerApp))
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    add(coil.decode.ImageDecoderDecoder.Factory())
                } else {
                    add(coil.decode.GifDecoder.Factory())
                }
            }
            .crossfade(120)
            .build()
    }

    override fun onCreate() {
        super.onCreate()

        LanguageManager.init(this)
        settingsManager = AppSettingsManager.getInstance(this)
        AppLogger.init(
            context = this,
            initialMaxEntries = settingsManager.logMaxEntries.value,
            initialMinLevel = settingsManager.logMinLevel.value,
            initialCaptureStackTraces = settingsManager.logCaptureStackTraces.value
        )
        appLockManager = AppLockManager.getInstance(this)
        vaultStorageManager = VaultStorageManager.getInstance(this)
        database = AppDatabase.getInstance(this)
        sessionManager = SessionManager(this)
        networkShieldManager = NetworkShieldManager(this)
        relayGatewayManager = RelayGatewayManager(this)
        relayGatewayClient = RelayGatewayClient(relayGatewayManager)
        instagramEngine = InstagramEngine(this, relayGatewayClient)
        notificationRepository = NotificationRepository(database.notificationDao())

        ytDlpProvider = YtDlpEmbeddedProvider(this)
        val nativeGraphProvider = NativeGraphProvider(instagramEngine)
        val daemonBridgeProvider = DaemonBridgeProvider(settingsManager)
        providerHealthTracker = ProviderHealthTracker(database.providerHealthDao())
        mediaDownloadOrchestrator = MediaDownloadOrchestrator(
            context = this,
            database = database,
            sessionManager = sessionManager,
            settingsManager = settingsManager,
            vaultStorageManager = vaultStorageManager,
            ytDlpProvider = ytDlpProvider,
            nativeGraphProvider = nativeGraphProvider,
            daemonBridgeProvider = daemonBridgeProvider,
            healthTracker = providerHealthTracker,
            instagramEngine = instagramEngine
        )
        ytDlpProvider.warmUpAsync()

        profileInspector = ProfileInspector(
            context = this,
            database = database,
            sessionManager = sessionManager,
            instagramEngine = instagramEngine,
            mediaDownloadOrchestrator = mediaDownloadOrchestrator
        )

        updateManager = AppUpdateManager(
            context = this,
            settingsManager = settingsManager
        )

        repostCacheManager = RepostCacheManager(
            context = this,
            database = database,
            vaultStorageManager = vaultStorageManager,
            settingsManager = settingsManager,
            sessionManager = sessionManager,
            instagramEngine = instagramEngine
        )

        commentArchiveManager = CommentArchiveManager(
            context = this,
            database = database,
            profileInspector = profileInspector,
            settingsManager = settingsManager
        )

        commentMediaCacheManager = com.instalogger.app.util.CommentMediaCacheManager(
            context = this,
            database = database
        )

        adaptiveNotificationSync = AdaptiveNotificationSync(
            context = this,
            database = database
        )
        mediaDownloadOrchestrator.onArchiveStageChanged = { refId, user, kind, stage, thumbPath, pct ->
            adaptiveNotificationSync.onMediaArchiveStageChanged(
                refId = refId,
                username = user,
                kind = kind,
                stage = stage,
                localThumbPath = thumbPath,
                progressPct = pct
            )
        }

        refreshNotificationChannels()

        runStartupPipeline()
    }

    private fun runStartupPipeline() {
        appScope.launch {
            val startedAt = SystemClock.elapsedRealtime()
            try {
                // Stage 1: Verify encrypted Vault, lock configuration & archive sandbox (.nomedia)
                _startupProgress.value = StartupProgressState(
                    progress = 0.24f,
                    stageResId = R.string.splash_stage_security,
                    isReady = false
                )
                runCatching {
                    appLockManager.isLockConfigured()
                    ArchiveDirectoryManager.init(this@InstaLoggerApp)
                    ArchiveDirectoryManager.getArchiveDirectory(this@InstaLoggerApp)
                    vaultStorageManager.vaultRoot.exists()
                }

                // Stage 2: Warm up Room SQLite WAL & preload active tracking targets
                _startupProgress.value = StartupProgressState(
                    progress = 0.54f,
                    stageResId = R.string.splash_stage_database,
                    isReady = false
                )
                runCatching {
                    // Self-heal any legacy seconds-epoch timestamps (1970-01-21) safely on startup
                    val wdb = database.openHelper.writableDatabase
                    wdb.execSQL("UPDATE highlight_media SET takenAt = takenAt * 1000 WHERE takenAt >= 946684800 AND takenAt < 100000000000")
                    wdb.execSQL("UPDATE highlight_media SET takenAt = archivedAt WHERE (takenAt <= 0 OR takenAt < 946684800000) AND archivedAt >= 946684800000")
                    wdb.execSQL("UPDATE posts SET postedAt = postedAt * 1000 WHERE postedAt >= 946684800 AND postedAt < 100000000000")
                    wdb.execSQL("UPDATE targets SET latestStoryAt = latestStoryAt * 1000 WHERE latestStoryAt >= 946684800 AND latestStoryAt < 100000000000")
                    // Backfill targets.latestStoryAt from any active (<24h) non-vanished stories already in highlight_media
                    val storyCutoffMs = System.currentTimeMillis() - (24L * 60L * 60L * 1000L)
                    wdb.execSQL(
                        """
                        UPDATE targets
                        SET latestStoryAt = COALESCE(
                            (SELECT MAX(hm.takenAt)
                             FROM highlight_media hm
                             WHERE LOWER(hm.highlightId) = 'active_story:' || LOWER(targets.username)
                               AND hm.isVanished = 0
                               AND hm.takenAt >= ?),
                            latestStoryAt
                        )
                        WHERE latestStoryAt < ?
                        """.trimIndent(),
                        arrayOf(storyCutoffMs, storyCutoffMs)
                    )
                    val allTargets = database.targetDao().getAllTargetsList()
                    val gw = relayGatewayManager.state.value
                    AppLogger.i(
                        "Startup",
                        "Engine ready: targets=${allTargets.size}, session=${sessionManager.hasSession()}, gwMode=${gw.mode.key}, gwUsed=${gw.todayUsed}d/${gw.monthlyUsed}/${gw.monthlyLimit}m"
                    )
                }

                // Stage 3: Verify Instagram session state & run one-pass encrypted Vault migration sweep
                _startupProgress.value = StartupProgressState(
                    progress = 0.80f,
                    stageResId = R.string.splash_stage_session,
                    isReady = false
                )
                runCatching {
                    sessionManager.hasSession()
                    ArchiveDirectoryManager.migrateAndPurgePlaintextMedia(this@InstaLoggerApp)
                    repostCacheManager.enforceLimits()
                    val purgedRepostComments = database.postCommentDao().deleteOrphanedRepostComments()
                    if (purgedRepostComments > 0) {
                        AppLogger.i("Startup", "Purged $purgedRepostComments cached repost comments from profile comment store")
                    }
                }

                // Stage 4: Finalize UI readiness cleanly without flicker
                _startupProgress.value = StartupProgressState(
                    progress = 0.94f,
                    stageResId = R.string.splash_stage_ready,
                    isReady = false
                )
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                val minCalmDisplayMs = 340L
                if (elapsed < minCalmDisplayMs) {
                    delay(minCalmDisplayMs - elapsed)
                }

                _startupProgress.value = StartupProgressState(
                    progress = 1.0f,
                    stageResId = R.string.splash_stage_ready,
                    isReady = false
                )
                delay(120L)
            } finally {
                _startupProgress.value = StartupProgressState(
                    progress = 1.0f,
                    stageResId = R.string.splash_stage_ready,
                    isReady = true
                )
            }
        }
    }

    fun refreshNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val resCtx = LanguageManager.getLocalizedAppContext(this)
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val stealthActive = settingsManager.stealthNotificationsEnabled.value

            val foregroundChannel = NotificationChannel(
                CHANNEL_FOREGROUND_ID,
                if (stealthActive) resCtx.getString(R.string.stealth_fg_title)
                else resCtx.getString(R.string.service_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = if (stealthActive) resCtx.getString(R.string.stealth_fg_desc)
                else resCtx.getString(R.string.service_notification_desc)
                setShowBadge(false)
            }

            val alertsChannel = NotificationChannel(
                CHANNEL_ALERTS_ID,
                if (stealthActive) resCtx.getString(R.string.stealth_notif_default_title)
                else resCtx.getString(R.string.alert_notification_channel),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = if (stealthActive) resCtx.getString(R.string.stealth_notif_default_body)
                else resCtx.getString(R.string.notifications_subtitle)
                enableVibration(true)
                setShowBadge(true)
            }

            notificationManager.createNotificationChannel(foregroundChannel)
            notificationManager.createNotificationChannel(alertsChannel)

            NotificationCategory.entries.forEach { cat ->
                val catChannel = NotificationChannel(
                    cat.channelId,
                    resCtx.getString(cat.titleRes),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = resCtx.getString(cat.descRes)
                    enableVibration(true)
                    setShowBadge(true)
                }
                notificationManager.createNotificationChannel(catChannel)
            }
        }
    }

    companion object {
        const val CHANNEL_FOREGROUND_ID = "instalogger_foreground_channel"
        const val CHANNEL_ALERTS_ID = "instalogger_alerts_channel"
    }
}
