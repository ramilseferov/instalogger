package com.instalogger.app.util

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.instalogger.app.engine.media.LogSanitizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class LogLevel(val code: String, val priority: Int) {
    DEBUG("D", 1),
    INFO("I", 2),
    WARN("W", 3),
    ERROR("E", 4);

    companion object {
        fun fromCode(code: String?): LogLevel {
            val norm = code?.trim()?.uppercase(Locale.US) ?: return INFO
            return when (norm) {
                "D", "DEBUG" -> DEBUG
                "I", "INFO" -> INFO
                "W", "WARN", "WARNING" -> WARN
                "E", "ERROR" -> ERROR
                else -> entries.firstOrNull { it.code.equals(norm, ignoreCase = true) } ?: INFO
            }
        }
    }
}

data class DevLogEntry(
    val id: Long,
    val timestampMs: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val stackTrace: String? = null,
    val threadName: String = "",
    val targetUsername: String? = null,
    val repeatCount: Int = 1
) {
    fun formatTerminalLine(): String {
        val sdf = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        val ts = sdf.format(Date(timestampMs))
        val repeatSuffix = if (repeatCount > 1) " [x$repeatCount]" else ""
        val threadPart = if (threadName.isNotBlank()) "[$threadName]" else ""
        return if (stackTrace.isNullOrBlank()) {
            "$ts [${level.code}][$tag]$threadPart $message$repeatSuffix"
        } else {
            "$ts [${level.code}][$tag]$threadPart $message$repeatSuffix\n$stackTrace"
        }
    }
}

data class LogBufferConfig(
    val maxEntries: Int = AppLogger.DEFAULT_MAX_ENTRIES, // 0 = Unlimited (capped at HARD_MEMORY_CEILING)
    val minLevel: LogLevel = LogLevel.DEBUG,
    val captureStackTraces: Boolean = true
)

// Encrypted, redacted, configurable live-streaming developer console logger.
object AppLogger {
    const val DEFAULT_MAX_ENTRIES = 5000
    const val MIN_CONFIGURABLE_ENTRIES = 100
    const val HARD_MEMORY_CEILING = 100_000
    val LIMIT_PRESETS = listOf(1500, 5000, 10_000, 25_000, 50_000, 0)

    private const val LOG_CATEGORY = "_system"
    private const val LOG_CHUNK_PREFIX = "dev_logs_chunk_"
    private const val LEGACY_LOG_FILENAME = "dev_logs.jsonl"
    private const val CHUNK_SIZE = 5000
    private const val MAX_CHUNKS_ON_DISK = 10
    private const val PERSIST_DEBOUNCE_MS = 1500L
    private const val UI_EMIT_COALESCE_MS = 120L
    private const val DEDUP_WINDOW_MS = 90_000L
    private const val DEDUP_LOOKBACK_ENTRIES = 24
    private val TARGET_MENTION_REGEX = Regex("@([a-zA-Z0-9._]{1,30})")
    private val rateLimitLastEmitMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val rateLimitSuppressedCounts = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()

    private val gson = Gson()
    private val idCounter = AtomicLong(1L)
    private val lock = Any()
    private val ringBuffer = ArrayDeque<DevLogEntry>(DEFAULT_MAX_ENTRIES)
    private val persistScheduled = AtomicBoolean(false)
    private val emitScheduled = AtomicBoolean(false)
    private val crashHandlerInstalled = AtomicBoolean(false)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val configuredMaxEntries = AtomicInteger(DEFAULT_MAX_ENTRIES)
    @Volatile
    private var configuredMinLevel: LogLevel = LogLevel.DEBUG
    @Volatile
    private var captureStackTraces: Boolean = true

    @Volatile
    private var appContext: Context? = null

    private val _logs = MutableStateFlow<List<DevLogEntry>>(emptyList())
    val logs: StateFlow<List<DevLogEntry>> = _logs.asStateFlow()

    private val _config = MutableStateFlow(LogBufferConfig())
    val config: StateFlow<LogBufferConfig> = _config.asStateFlow()

    private fun effectiveCap(rawMax: Int = configuredMaxEntries.get()): Int {
        return if (rawMax <= 0) HARD_MEMORY_CEILING else rawMax.coerceIn(MIN_CONFIGURABLE_ENTRIES, HARD_MEMORY_CEILING)
    }

    fun init(
        context: Context,
        initialMaxEntries: Int = DEFAULT_MAX_ENTRIES,
        initialMinLevel: LogLevel = LogLevel.DEBUG,
        initialCaptureStackTraces: Boolean = true
    ) {
        configure(initialMaxEntries, initialMinLevel, initialCaptureStackTraces, emitNotice = false)
        if (appContext != null) return
        appContext = context.applicationContext
        installUncaughtExceptionHandler()
        ioScope.launch {
            loadEncryptedLogsFromDisk()
            val limLabel = if (configuredMaxEntries.get() <= 0) "Unlimited" else configuredMaxEntries.get().toString()
            i("AppLogger", "Encrypted developer console initialized (limit=$limLabel, minLevel=${configuredMinLevel.name}, stackTraces=$captureStackTraces)")
        }
    }

    fun configure(
        maxEntries: Int = configuredMaxEntries.get(),
        minLevel: LogLevel = configuredMinLevel,
        captureStacks: Boolean = captureStackTraces,
        emitNotice: Boolean = true
    ) {
        val normalizedMax = if (maxEntries <= 0) 0 else maxEntries.coerceIn(MIN_CONFIGURABLE_ENTRIES, HARD_MEMORY_CEILING)
        configuredMaxEntries.set(normalizedMax)
        configuredMinLevel = minLevel
        captureStackTraces = captureStacks
        _config.value = LogBufferConfig(
            maxEntries = normalizedMax,
            minLevel = minLevel,
            captureStackTraces = captureStacks
        )

        val cap = effectiveCap(normalizedMax)
        val trimmed: List<DevLogEntry>? = synchronized(lock) {
            if (ringBuffer.size > cap) {
                while (ringBuffer.size > cap) {
                    ringBuffer.removeFirst()
                }
                ringBuffer.toList()
            } else {
                null
            }
        }
        if (trimmed != null) {
            _logs.value = trimmed
            scheduleEncryptedPersist()
        }
        if (emitNotice && appContext != null) {
            val limStr = if (normalizedMax <= 0) "Unlimited" else normalizedMax.toString()
            i("AppLogger", "Log settings updated: limit=$limStr, minLevel=${minLevel.name}, stackTraces=$captureStacks")
        }
    }

    fun installUncaughtExceptionHandler() {
        if (!crashHandlerInstalled.compareAndSet(false, true)) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                e("CrashHandler", "FATAL uncaught exception on thread '${thread.name}'", throwable)
                persistEncryptedLogsToDisk()
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun d(tag: String, message: String) = log(LogLevel.DEBUG, tag, message)
    fun i(tag: String, message: String) = log(LogLevel.INFO, tag, message)
    fun w(tag: String, message: String, throwable: Throwable? = null) {
        val stack = if (throwable != null && captureStackTraces) formatStackTrace(throwable) else null
        val full = if (throwable != null) {
            "$message | ${throwable.javaClass.simpleName}: ${throwable.message}"
        } else {
            message
        }
        log(LogLevel.WARN, tag, full, stack)
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        val stack = if (throwable != null && captureStackTraces) formatStackTrace(throwable) else null
        val full = if (throwable != null) {
            "$message | ${throwable.javaClass.simpleName}: ${throwable.message}"
        } else {
            message
        }
        log(LogLevel.ERROR, tag, full, stack)
    }

    /**
     * Emits a WARN log at most once per [windowMs] for a given [throttleKey].
     * Prevents background poll loops (e.g. all API keys exhausted) from flooding logs.
     */
    fun rateLimitedWarn(throttleKey: String, windowMs: Long, tag: String, message: String) {
        val nowMs = System.currentTimeMillis()
        val prev = rateLimitLastEmitMs[throttleKey]
        if (prev != null && (nowMs - prev) in 0L until windowMs) {
            rateLimitSuppressedCounts
                .computeIfAbsent(throttleKey) { AtomicInteger(0) }
                .incrementAndGet()
            return
        }
        val suppressed = rateLimitSuppressedCounts.remove(throttleKey)?.get() ?: 0
        rateLimitLastEmitMs[throttleKey] = nowMs
        val suffix = if (suppressed > 0) " (+$suppressed suppressed earlier)" else ""
        w(tag, "$message$suffix")
    }

    fun clearThrottleKey(throttleKey: String) {
        rateLimitLastEmitMs.remove(throttleKey)
        rateLimitSuppressedCounts.remove(throttleKey)
    }

    private fun formatStackTrace(throwable: Throwable): String {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val lines = sw.toString().lines().take(24)
        return LogSanitizer.redact(lines.joinToString("\n"))
    }

    fun log(level: LogLevel, tag: String, rawMessage: String, stackTrace: String? = null) {
        if (level.priority < configuredMinLevel.priority) return

        val sanitized = LogSanitizer.redact(rawMessage).replace("\r", " ").trim()
        val sanitizedStack = stackTrace?.let { LogSanitizer.redact(it).trim() }?.takeIf { it.isNotEmpty() }
        val nowMs = System.currentTimeMillis()
        val threadShort = Thread.currentThread().name.take(24)
        val extractedTarget = TARGET_MENTION_REGEX.find(sanitized)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT)
        val cleanTag = tag.take(32)

        // Mirror to standard Android Logcat safely (works in JVM unit tests too)
        try {
            val logcatMsg = if (sanitizedStack != null) "$sanitized\n$sanitizedStack" else sanitized
            when (level) {
                LogLevel.DEBUG -> Log.d(cleanTag, logcatMsg)
                LogLevel.INFO -> Log.i(cleanTag, logcatMsg)
                LogLevel.WARN -> Log.w(cleanTag, logcatMsg)
                LogLevel.ERROR -> Log.e(cleanTag, logcatMsg)
            }
        } catch (_: Throwable) {
            // Unit test environment without Android Log stub
        }

        val cap = effectiveCap()
        synchronized(lock) {
            // Sliding-window deduplication across the last DEDUP_LOOKBACK_ENTRIES entries
            // so interleaved logs from parallel targets don't bypass dedup and flood the console.
            val startIdx = (ringBuffer.size - DEDUP_LOOKBACK_ENTRIES).coerceAtLeast(0)
            var matchedIdx = -1
            for (idx in ringBuffer.size - 1 downTo startIdx) {
                val candidate = ringBuffer[idx]
                if ((nowMs - candidate.timestampMs) !in 0L..DEDUP_WINDOW_MS) continue
                if (candidate.level == level &&
                    candidate.tag == cleanTag &&
                    candidate.message == sanitized &&
                    candidate.stackTrace == sanitizedStack
                ) {
                    matchedIdx = idx
                    break
                }
            }

            if (matchedIdx >= 0) {
                val existing = ringBuffer[matchedIdx]
                ringBuffer[matchedIdx] = existing.copy(
                    timestampMs = nowMs,
                    repeatCount = existing.repeatCount + 1
                )
            } else {
                while (ringBuffer.size >= cap) {
                    ringBuffer.removeFirst()
                }
                ringBuffer.addLast(
                    DevLogEntry(
                        id = idCounter.getAndIncrement(),
                        timestampMs = nowMs,
                        level = level,
                        tag = cleanTag,
                        message = sanitized,
                        stackTrace = sanitizedStack,
                        threadName = threadShort,
                        targetUsername = extractedTarget,
                        repeatCount = 1
                    )
                )
            }
        }
        scheduleUiEmit()
        scheduleEncryptedPersist()
    }

    fun buildDiagnosticHeader(context: Context? = appContext): String {
        val sb = StringBuilder(512)
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        sb.append("=== InstaLogger Diagnostic Report (").append(sdf.format(Date())).append(") ===\n")
        val app = context?.applicationContext as? com.instalogger.app.InstaLoggerApp
        if (app != null) {
            val pkgInfo = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
            val verName = pkgInfo?.versionName ?: "?"
            val verCode = if (android.os.Build.VERSION.SDK_INT >= 28) pkgInfo?.longVersionCode ?: 0L else 0L
            val gw = app.relayGatewayManager.state.value
            val hasSession = app.sessionManager.hasSession()
            val speed = app.settingsManager.archiverSpeedPreset.value
            val dlActive = app.mediaDownloadOrchestrator.activeDownloadCount.value
            val dlQueued = app.mediaDownloadOrchestrator.queuedDownloadCount.value
            val dlPaused = app.mediaDownloadOrchestrator.isQueuePaused.value
            sb.append("App: v").append(verName).append(" (build ").append(verCode).append(") | Android API ")
                .append(android.os.Build.VERSION.SDK_INT).append(" (").append(android.os.Build.MODEL).append(")\n")
            sb.append("Session: ").append(if (hasSession) "CONNECTED" else "NONE (sessionless)")
                .append(" | SpeedPreset: ").append(speed.key)
                .append(" | Downloads: active=").append(dlActive).append(", queued=").append(dlQueued)
                .append(", paused=").append(dlPaused).append("\n")
            val shield = app.networkShieldManager.state.value
            sb.append("NetworkShield: mode=").append(shield.config.mode.key)
                .append(", route=").append(shield.activeRouteLabel)
                .append(", killSwitch=").append(shield.config.killSwitchEnabled)
                .append(", tor=").append(shield.torStatus.state.key).append("(").append(shield.torStatus.bootstrapPercent).append("%)")
                .append(", proxies=").append(shield.healthyProxyCount).append("/").append(shield.proxies.size)
                .append(", bridge=").append(shield.config.torBridgeMode.key).append("\n")
            sb.append("CloudGateway: keys=").append(gw.activeKeyCount).append("/").append(gw.keys.size)
                .append(" (exhausted=").append(gw.exhaustedKeyCount)
                .append(", invalid=").append(gw.invalidKeyCount)
                .append(", paused=").append(gw.pausedKeyCount).append(")")
                .append(", mode=").append(gw.mode.key)
                .append(", today=").append(gw.todayUsed).append(if (gw.dailyLimit > 0) "/${gw.dailyLimit}" else "")
                .append(", month=").append(gw.monthlyUsed).append("/").append(gw.monthlyLimit)
                .append(", last=").append(gw.lastStatus).append(" (").append(gw.lastLatencyMs).append("ms)\n")
            if (gw.keys.isNotEmpty()) {
                val nowMs = System.currentTimeMillis()
                sb.append("GatewayKeys: ")
                    .append(
                        gw.keys.mapIndexed { idx, slot ->
                            val rem = slot.remoteRemaining ?: (slot.monthlyLimit - slot.monthlyUsed).coerceAtLeast(0)
                            val cool = if (slot.isInCooldown(nowMs)) ",cool=${((slot.cooldownUntilMs - nowMs) / 1000L).coerceAtLeast(1L)}s" else ""
                            val err = slot.lastError?.takeIf { it.isNotBlank() }?.let {
                                ",err='${com.instalogger.app.engine.media.LogSanitizer.redact(it).take(60)}'"
                            }.orEmpty()
                            "[${idx + 1}] ${slot.provider.key}:'${slot.label}'(${slot.status.key},used=${slot.monthlyUsed}/${slot.monthlyLimit},rem=$rem,prio=${slot.priority}$cool$err)"
                        }.joinToString("; ")
                    )
                    .append("\n")
                val cov = gw.capabilityCoverage().entries
                    .filter { it.value.isNotEmpty() }
                    .joinToString(", ") { "${it.key}=[${it.value.joinToString("+") { p -> p.key }}]" }
                sb.append("GatewayCoverage: ").append(cov.ifEmpty { "none" }).append("\n")
            }
            sb.append("GatewayFeatures: profiles=").append(gw.features.profiles)
                .append(", stories=").append(gw.features.stories)
                .append(", highlights=").append(gw.features.highlights)
                .append(", posts=").append(gw.features.posts)
                .append(", comments=").append(gw.features.comments)
                .append(", audience=").append(gw.features.audience).append("\n")
            if (gw.endpointUsage.isNotEmpty()) {
                sb.append("GatewayEndpoints: ")
                    .append(gw.endpointUsage.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key}=${it.value}" })
                    .append("\n")
            }
            val targets = runCatching {
                kotlinx.coroutines.runBlocking(Dispatchers.IO) { app.database.targetDao().getAllTargetsList() }
            }.getOrDefault(emptyList())
            sb.append("TrackedTargets (").append(targets.size).append("): ")
                .append(
                    targets.joinToString("; ") { t ->
                        val effInt = t.effectiveCheckIntervalSeconds()
                        "@${t.username}[active=${t.isActive},priv=${t.isPrivate},int=${effInt}s${if (t.isTurbo) "(T)" else ""},sess=${t.sessionPolicy},api=${t.apiGatewayPolicy},S=${t.syncStories}/H=${t.syncHighlights}/P=${t.syncPosts}/R=${t.syncReposts}]"
                    }
                )
                .append("\n")
        }
        sb.append("==========================================================\n")
        return sb.toString()
    }

    private fun scheduleUiEmit() {
        if (!emitScheduled.compareAndSet(false, true)) return
        ioScope.launch {
            delay(UI_EMIT_COALESCE_MS)
            emitScheduled.set(false)
            val snapshot = synchronized(lock) { ringBuffer.toList() }
            _logs.value = snapshot
        }
    }

    fun getCurrentSnapshot(): List<DevLogEntry> = synchronized(lock) { ringBuffer.toList() }

    fun clear() {
        synchronized(lock) {
            ringBuffer.clear()
        }
        _logs.value = emptyList()
        val ctx = appContext ?: return
        ioScope.launch {
            try {
                val vault = VaultStorageManager.getInstance(ctx)
                vault.getVaultMediaFile(LOG_CATEGORY, "logs", LEGACY_LOG_FILENAME)?.delete()
                for (i in 0 until MAX_CHUNKS_ON_DISK) {
                    vault.getVaultMediaFile(LOG_CATEGORY, "logs", "${LOG_CHUNK_PREFIX}$i.jsonl")?.delete()
                }
            } catch (_: Exception) {
            }
        }
    }

    fun formatDump(
        entries: List<DevLogEntry> = getCurrentSnapshot(),
        includeDiagnosticHeader: Boolean = true
    ): String {
        if (entries.isEmpty()) return ""
        val sb = StringBuilder(entries.size * 128 + 512)
        if (includeDiagnosticHeader && appContext != null) {
            sb.append(buildDiagnosticHeader(appContext))
        }
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        for (e in entries) {
            sb.append(sdf.format(Date(e.timestampMs)))
                .append(" [").append(e.level.code).append("]")
                .append("[").append(e.tag).append("]")
            if (e.threadName.isNotBlank()) {
                sb.append("[").append(e.threadName).append("]")
            }
            sb.append(' ').append(e.message)
            if (e.repeatCount > 1) {
                sb.append(" [x").append(e.repeatCount).append(']')
            }
            sb.append('\n')
            if (!e.stackTrace.isNullOrBlank()) {
                sb.append(e.stackTrace).append('\n')
            }
        }
        return sb.toString()
    }

    fun formatJsonlDump(entries: List<DevLogEntry> = getCurrentSnapshot()): String {
        if (entries.isEmpty()) return ""
        val sb = StringBuilder(entries.size * 140)
        for (e in entries) {
            val obj = JsonObject().apply {
                addProperty("id", e.id)
                addProperty("t", e.timestampMs)
                addProperty("l", e.level.code)
                addProperty("g", e.tag)
                addProperty("m", e.message)
                if (!e.stackTrace.isNullOrBlank()) {
                    addProperty("s", e.stackTrace)
                }
            }
            sb.append(gson.toJson(obj)).append('\n')
        }
        return sb.toString()
    }

    fun exportLogsToShareUri(
        context: Context,
        entries: List<DevLogEntry>,
        asJsonl: Boolean = false
    ): Uri? {
        return try {
            val exportDir = File(context.cacheDir, "log_exports").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val ext = if (asJsonl) "jsonl" else "txt"
            val file = File(exportDir, "instalogger_logs_$stamp.$ext")
            val content = if (asJsonl) formatJsonlDump(entries) else formatDump(entries)
            file.writeText(content, Charsets.UTF_8)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } catch (ex: Exception) {
            e("AppLogger", "Failed to export log file", ex)
            null
        }
    }

    private fun scheduleEncryptedPersist() {
        if (appContext == null) return
        if (!persistScheduled.compareAndSet(false, true)) return
        ioScope.launch {
            delay(PERSIST_DEBOUNCE_MS)
            persistScheduled.set(false)
            persistEncryptedLogsToDisk()
        }
    }

    private fun persistEncryptedLogsToDisk() {
        val ctx = appContext ?: return
        val snapshot = synchronized(lock) { ringBuffer.toList() }
        try {
            val vault = VaultStorageManager.getInstance(ctx)
            val maxDiskEntries = CHUNK_SIZE * MAX_CHUNKS_ON_DISK
            val toPersist = if (snapshot.size > maxDiskEntries) snapshot.takeLast(maxDiskEntries) else snapshot
            val chunks = toPersist.chunked(CHUNK_SIZE)
            chunks.forEachIndexed { idx, chunk ->
                val sb = StringBuilder(chunk.size * 120)
                for (e in chunk) {
                    val obj = JsonObject().apply {
                        addProperty("t", e.timestampMs)
                        addProperty("l", e.level.code)
                        addProperty("g", e.tag)
                        addProperty("m", e.message)
                        if (e.threadName.isNotBlank()) addProperty("th", e.threadName)
                        if (!e.targetUsername.isNullOrBlank()) addProperty("u", e.targetUsername)
                        if (e.repeatCount > 1) addProperty("r", e.repeatCount)
                        if (!e.stackTrace.isNullOrBlank()) {
                            addProperty("s", e.stackTrace)
                        }
                    }
                    sb.append(gson.toJson(obj)).append('\n')
                }
                vault.saveEncryptedFile(
                    targetUsername = LOG_CATEGORY,
                    category = "logs",
                    filename = "${LOG_CHUNK_PREFIX}$idx.jsonl",
                    plaintextBytes = sb.toString().toByteArray(Charsets.UTF_8)
                )
            }
            for (idx in chunks.size until MAX_CHUNKS_ON_DISK) {
                vault.getVaultMediaFile(LOG_CATEGORY, "logs", "${LOG_CHUNK_PREFIX}$idx.jsonl")?.delete()
            }
            // Remove legacy single-file archive once chunked persistence succeeds
            vault.getVaultMediaFile(LOG_CATEGORY, "logs", LEGACY_LOG_FILENAME)?.delete()
        } catch (_: Exception) {
            // Avoid recursive logging on disk failure
        }
    }

    private fun loadEncryptedLogsFromDisk() {
        val ctx = appContext ?: return
        try {
            val vault = VaultStorageManager.getInstance(ctx)
            val restored = mutableListOf<DevLogEntry>()

            fun parseEncryptedChunk(file: File?) {
                if (file == null || !file.exists()) return
                val plainBytes = vault.readEncryptedFile(file) ?: return
                val lines = String(plainBytes, Charsets.UTF_8).lineSequence()
                for (line in lines) {
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("{")) continue
                    try {
                        val obj = gson.fromJson(trimmed, JsonObject::class.java) ?: continue
                        val ts = obj.get("t")?.asLong ?: continue
                        val lvl = LogLevel.fromCode(obj.get("l")?.asString)
                        val tag = obj.get("g")?.asString ?: "App"
                        val msg = obj.get("m")?.asString ?: ""
                        val stack = obj.get("s")?.asString?.takeIf { it.isNotBlank() }
                        val th = obj.get("th")?.asString.orEmpty()
                        val usr = obj.get("u")?.asString?.takeIf { it.isNotBlank() }
                            ?: TARGET_MENTION_REGEX.find(msg)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT)
                        val rep = obj.get("r")?.asInt?.coerceAtLeast(1) ?: 1
                        restored.add(
                            DevLogEntry(
                                id = idCounter.getAndIncrement(),
                                timestampMs = ts,
                                level = lvl,
                                tag = tag,
                                message = msg,
                                stackTrace = stack,
                                threadName = th,
                                targetUsername = usr,
                                repeatCount = rep
                            )
                        )
                    } catch (_: Exception) {
                    }
                }
            }

            // Read legacy file first if present, then chunked files in order
            parseEncryptedChunk(vault.getVaultMediaFile(LOG_CATEGORY, "logs", LEGACY_LOG_FILENAME))
            for (idx in 0 until MAX_CHUNKS_ON_DISK) {
                parseEncryptedChunk(vault.getVaultMediaFile(LOG_CATEGORY, "logs", "${LOG_CHUNK_PREFIX}$idx.jsonl"))
            }

            if (restored.isNotEmpty()) {
                val cap = effectiveCap()
                val merged: List<DevLogEntry>
                synchronized(lock) {
                    val existingNow = ringBuffer.toList()
                    ringBuffer.clear()
                    val combined = (restored + existingNow).takeLast(cap)
                    ringBuffer.addAll(combined)
                    merged = ringBuffer.toList()
                }
                _logs.value = merged
            }
        } catch (_: Exception) {
        }
    }
}
