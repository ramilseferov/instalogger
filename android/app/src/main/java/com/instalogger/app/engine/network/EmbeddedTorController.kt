package com.instalogger.app.engine.network

import android.content.Context
import com.instalogger.app.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

object TorControlParser {
    private val BOOTSTRAP_REGEX = Regex("""Bootstrapped\s+(\d{1,3})%\s*(?:\(([^)]*)\))?:?\s*(.*)""")
    private val CONTROL_PROGRESS_REGEX = Regex("""PROGRESS=(\d{1,3})""")
    private val CONTROL_SUMMARY_REGEX = Regex("""SUMMARY="([^"]*)"""")

    fun parseBootstrapLine(line: String): Pair<Int, String>? {
        val m = BOOTSTRAP_REGEX.find(line)
        if (m != null) {
            val pct = m.groupValues[1].toIntOrNull()?.coerceIn(0, 100) ?: return null
            val summary = m.groupValues[3].ifBlank { m.groupValues[2] }.trim()
            return pct to summary
        }
        val cp = CONTROL_PROGRESS_REGEX.find(line) ?: return null
        val pct = cp.groupValues[1].toIntOrNull()?.coerceIn(0, 100) ?: return null
        val summary = CONTROL_SUMMARY_REGEX.find(line)?.groupValues?.getOrNull(1).orEmpty()
        return pct to summary
    }

    fun isValidBridgeLine(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.contains("\n") || trimmed.contains("\r")) return false
        val stripped = trimmed.removePrefix("Bridge ").removePrefix("bridge ").trim()
        return stripped.startsWith("obfs4 ") ||
            stripped.startsWith("snowflake ") ||
            stripped.startsWith("webtunnel ") ||
            stripped.startsWith("meek_lite ")
    }

    fun normalizeBridgeLine(raw: String): String? {
        if (!isValidBridgeLine(raw)) return null
        return raw.trim().removePrefix("Bridge ").removePrefix("bridge ").trim()
    }
}

/**
 * Manages an isolated, app-scoped Tor daemon (`libtor.so` from `tor-android`) plus
 * optional Snowflake/obfs4 Pluggable Transports via `IPtProxy`, OR connects to a
 * user-selected external Orbot/Termux Tor SOCKS5 port.
 */
class EmbeddedTorController(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()

    private val _status = MutableStateFlow(TorRuntimeStatus())
    val status: StateFlow<TorRuntimeStatus> = _status.asStateFlow()

    @Volatile
    private var torProcess: Process? = null
    private var monitorJob: Job? = null
    private var ptHandle: Any? = null
    private var activeSocksPort: Int = 0
    private var activeControlPort: Int = 0
    private var activeCookieFile: File? = null
    private var activeBridgeSignature: String = ""
    private var lastNewnymAtMs: Long = 0L

    private val torDataDir: File
        get() = File(appContext.filesDir, "tor_state").apply { mkdirs() }

    private val ptStateDir: File
        get() = File(appContext.filesDir, "tor_pt_state").apply { mkdirs() }

    suspend fun start(
        source: TorEngineSource,
        externalHost: String,
        externalPort: Int,
        bridgeMode: TorBridgeMode,
        customBridgeLines: List<String>
    ) = lifecycleMutex.withLock {
        if (source == TorEngineSource.EXTERNAL) {
            stopInternal()
            val cleanHost = externalHost.trim().ifBlank { "127.0.0.1" }
            val cleanPort = externalPort.coerceIn(1, 65535)
            _status.value = TorRuntimeStatus(
                state = TorLifecycleState.STARTING,
                bootstrapPercent = 30,
                summary = "Checking external Tor ($cleanHost:$cleanPort)...",
                socksHost = cleanHost,
                socksPort = cleanPort,
                activeBridgeMode = TorBridgeMode.NONE
            )
            val reachable = probePort(cleanHost, cleanPort)
            if (reachable) {
                _status.value = TorRuntimeStatus(
                    state = TorLifecycleState.READY,
                    bootstrapPercent = 100,
                    summary = "External Tor connected",
                    socksHost = cleanHost,
                    socksPort = cleanPort,
                    activeBridgeMode = TorBridgeMode.NONE
                )
                AppLogger.i(TAG, "Connected to external Tor at $cleanHost:$cleanPort")
            } else {
                _status.value = TorRuntimeStatus(
                    state = TorLifecycleState.ERROR,
                    bootstrapPercent = 0,
                    summary = "External Tor unreachable at $cleanHost:$cleanPort",
                    socksHost = cleanHost,
                    socksPort = 0,
                    errorMessage = "External Tor (Orbot/Termux) is not listening on $cleanHost:$cleanPort"
                )
                AppLogger.w(TAG, "External Tor unreachable at $cleanHost:$cleanPort")
            }
            return@withLock
        }

        // Embedded Tor already running with identical bridge mode & custom bridge lines?
        val current = _status.value
        val desiredBridgeSig = "${bridgeMode.key}:${customBridgeLines.joinToString("|")}"
        if (torProcess?.isAlive == true &&
            (current.state == TorLifecycleState.READY || current.state == TorLifecycleState.BOOTSTRAPPING) &&
            current.activeBridgeMode == bridgeMode &&
            activeBridgeSignature == desiredBridgeSig
        ) {
            return@withLock
        }

        stopInternal()
        activeBridgeSignature = desiredBridgeSig

        val libTor = locateLibTorBinary()
        if (libTor == null) {
            _status.value = TorRuntimeStatus(
                state = TorLifecycleState.ERROR,
                bootstrapPercent = 0,
                summary = "Embedded Tor binary unavailable",
                errorMessage = "libtor.so not found in nativeLibraryDir"
            )
            AppLogger.e(TAG, "Embedded libtor.so binary was not found in ${appContext.applicationInfo.nativeLibraryDir}")
            return@withLock
        }

        val socksPort = allocateEphemeralPort(preferredStart = 19050)
        val controlPort = allocateEphemeralPort(preferredStart = socksPort + 1)
        val dataDir = torDataDir
        val cookieFile = File(dataDir, "control_auth_cookie")
        activeSocksPort = socksPort
        activeControlPort = controlPort
        activeCookieFile = cookieFile

        _status.value = TorRuntimeStatus(
            state = TorLifecycleState.STARTING,
            bootstrapPercent = 5,
            summary = "Starting embedded Tor...",
            socksHost = "127.0.0.1",
            socksPort = socksPort,
            controlPort = controlPort,
            activeBridgeMode = bridgeMode
        )

        val ptConfigLines = startPluggableTransportsIfNeeded(bridgeMode, customBridgeLines)
        val torrcFile = File(dataDir, "torrc")
        val torrcContent = buildTorrc(
            dataDir = dataDir,
            cookieFile = cookieFile,
            socksPort = socksPort,
            controlPort = controlPort,
            bridgeLines = ptConfigLines
        )
        torrcFile.writeText(torrcContent, Charsets.UTF_8)

        try {
            val pb = ProcessBuilder(libTor.absolutePath, "-f", torrcFile.absolutePath)
                .directory(dataDir)
                .redirectErrorStream(true)
            pb.environment()["HOME"] = dataDir.absolutePath
            val process = pb.start()
            torProcess = process

            AppLogger.i(TAG, "Embedded Tor launched (socks=127.0.0.1:$socksPort, control=$controlPort, bridges=${bridgeMode.key})")
            monitorJob = scope.launch {
                monitorTorProcess(process, socksPort, controlPort, bridgeMode)
            }
        } catch (e: Exception) {
            AppLogger.e(TAG, "Failed to start embedded Tor process", e)
            stopPluggableTransports()
            _status.value = TorRuntimeStatus(
                state = TorLifecycleState.ERROR,
                bootstrapPercent = 0,
                summary = "Failed to start embedded Tor",
                errorMessage = e.message ?: "Process launch failed"
            )
        }
    }

    suspend fun stop() = lifecycleMutex.withLock {
        stopInternal()
        _status.value = TorRuntimeStatus(state = TorLifecycleState.STOPPED)
    }

    suspend fun requestNewIdentity(): Boolean = withContext(Dispatchers.IO) {
        val current = _status.value
        if (!current.isReady) return@withContext false

        // Tor enforces a minimum 10s interval between NEWNYM signals
        val now = System.currentTimeMillis()
        val elapsed = now - lastNewnymAtMs
        if (elapsed in 0L until 1_200L) {
            delay(1_200L - elapsed)
        }
        lastNewnymAtMs = System.currentTimeMillis()

        if (activeControlPort <= 0) {
            // External Tor without ControlPort: succeed gracefully so caller evicts connection pool
            return@withContext true
        }
        val ok = sendControlCommand("SIGNAL NEWNYM")
        if (ok) {
            AppLogger.i(TAG, "Tor SIGNAL NEWNYM accepted — new exit circuit requested")
        } else {
            AppLogger.w(TAG, "Tor SIGNAL NEWNYM failed on control port $activeControlPort")
        }
        ok
    }

    private suspend fun monitorTorProcess(
        process: Process,
        socksPort: Int,
        controlPort: Int,
        bridgeMode: TorBridgeMode
    ) {
        try {
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String?
                while (scope.isActive) {
                    line = reader.readLine() ?: break
                    val parsed = TorControlParser.parseBootstrapLine(line)
                    if (parsed != null) {
                        val (pct, summary) = parsed
                        val ready = pct >= 100
                        _status.value = TorRuntimeStatus(
                            state = if (ready) TorLifecycleState.READY else TorLifecycleState.BOOTSTRAPPING,
                            bootstrapPercent = pct,
                            summary = summary.ifBlank { if (ready) "Connected" else "Bootstrapping ($pct%)" },
                            socksHost = "127.0.0.1",
                            socksPort = socksPort,
                            controlPort = controlPort,
                            activeBridgeMode = bridgeMode
                        )
                        if (ready) {
                            AppLogger.i(TAG, "Embedded Tor bootstrapped 100% (socks=127.0.0.1:$socksPort)")
                        }
                    } else if (line.contains("[err]", ignoreCase = true)) {
                        AppLogger.w(TAG, "Tor: ${line.take(180)}")
                    }
                }
            }
            val exitCode = runCatching { process.waitFor() }.getOrDefault(-1)
            if (torProcess === process) {
                torProcess = null
                if (_status.value.state != TorLifecycleState.STOPPED) {
                    _status.value = TorRuntimeStatus(
                        state = TorLifecycleState.ERROR,
                        bootstrapPercent = 0,
                        summary = "Tor exited ($exitCode)",
                        errorMessage = "Embedded Tor process terminated (exit $exitCode)"
                    )
                    AppLogger.w(TAG, "Embedded Tor terminated unexpectedly (exit=$exitCode)")
                }
            }
        } catch (e: Exception) {
            if (_status.value.state != TorLifecycleState.STOPPED) {
                AppLogger.w(TAG, "Tor monitor stopped: ${e.message}")
            }
        }
    }

    private fun stopInternal() {
        monitorJob?.cancel()
        monitorJob = null
        val proc = torProcess
        torProcess = null
        if (proc != null) {
            runCatching { sendControlCommand("SIGNAL SHUTDOWN") }
            runCatching { proc.destroy() }
            runCatching {
                if (proc.isAlive) proc.destroyForcibly()
            }
        }
        stopPluggableTransports()
        activeSocksPort = 0
        activeControlPort = 0
        activeBridgeSignature = ""
    }

    private fun locateLibTorBinary(): File? {
        val nativeDir = File(appContext.applicationInfo.nativeLibraryDir)
        val candidates = listOf(
            File(nativeDir, "libtor.so"),
            File(nativeDir, "libTor.so"),
            File(appContext.filesDir, "libtor.so")
        )
        return candidates.firstOrNull { it.exists() && it.canExecute() }
            ?: candidates.firstOrNull { it.exists() }?.apply { setExecutable(true, true) }
    }

    private fun startPluggableTransportsIfNeeded(
        bridgeMode: TorBridgeMode,
        customBridgeLines: List<String>
    ): List<String> {
        if (bridgeMode == TorBridgeMode.NONE) return emptyList()

        val lines = mutableListOf<String>()
        val validCustom = customBridgeLines.mapNotNull { TorControlParser.normalizeBridgeLine(it) }

        try {
            // Invoke IPtProxy via reflection so exact minor API changes never crash compilation or startup
            val ptDir = ptStateDir.absolutePath
            val ipClass = Class.forName("IPtProxy.IPtProxy")
            val newController = ipClass.methods.firstOrNull {
                it.name == "newController" && it.parameterTypes.size >= 4
            }
            if (newController != null) {
                val args = arrayOfNulls<Any>(newController.parameterTypes.size)
                args[0] = ptDir
                args[1] = true
                args[2] = false
                args[3] = "WARN"
                val controller = newController.invoke(null, *args)
                ptHandle = controller

                val startMethod = controller.javaClass.methods.firstOrNull {
                    it.name == "start" && it.parameterTypes.size == 2
                }
                val portMethod = controller.javaClass.methods.firstOrNull {
                    it.name == "port" && it.parameterTypes.size == 1
                }

                when (bridgeMode) {
                    TorBridgeMode.SNOWFLAKE -> {
                        startMethod?.invoke(controller, "snowflake", "")
                        val port = (portMethod?.invoke(controller, "snowflake") as? Number)?.toInt() ?: 0
                        if (port in 1..65535) {
                            lines.add("UseBridges 1")
                            lines.add("ClientTransportPlugin snowflake socks5 127.0.0.1:$port")
                            val bridges = validCustom.filter { it.startsWith("snowflake ") }
                                .ifEmpty { DEFAULT_SNOWFLAKE_BRIDGES }
                            bridges.forEach { lines.add("Bridge $it") }
                            AppLogger.i(TAG, "Snowflake pluggable transport started on 127.0.0.1:$port")
                        }
                    }
                    TorBridgeMode.CUSTOM_OBFS4 -> {
                        if (validCustom.isNotEmpty()) {
                            startMethod?.invoke(controller, "obfs4", "")
                            val port = (portMethod?.invoke(controller, "obfs4") as? Number)?.toInt() ?: 0
                            if (port in 1..65535) {
                                lines.add("UseBridges 1")
                                lines.add("ClientTransportPlugin obfs4 socks5 127.0.0.1:$port")
                                validCustom.forEach { lines.add("Bridge $it") }
                                AppLogger.i(TAG, "obfs4 pluggable transport started on 127.0.0.1:$port (${validCustom.size} bridges)")
                            }
                        }
                    }
                    TorBridgeMode.NONE -> Unit
                }
            }
        } catch (e: Throwable) {
            AppLogger.w(TAG, "Pluggable transport (${bridgeMode.key}) unavailable, continuing with standard Tor: ${e.message}")
        }
        return lines
    }

    private fun stopPluggableTransports() {
        val handle = ptHandle ?: return
        ptHandle = null
        runCatching {
            val stopAll = handle.javaClass.methods.firstOrNull { it.name == "stopAll" && it.parameterTypes.isEmpty() }
            if (stopAll != null) {
                stopAll.invoke(handle)
            } else {
                val stop = handle.javaClass.methods.firstOrNull { it.name == "stop" && it.parameterTypes.size == 1 }
                stop?.invoke(handle, "snowflake")
                stop?.invoke(handle, "obfs4")
            }
        }
    }

    private fun buildTorrc(
        dataDir: File,
        cookieFile: File,
        socksPort: Int,
        controlPort: Int,
        bridgeLines: List<String>
    ): String {
        val sb = StringBuilder()
        sb.appendLine("DataDirectory ${dataDir.absolutePath}")
        sb.appendLine("SocksPort 127.0.0.1:$socksPort IsolateDestAddr IsolateDestPort")
        sb.appendLine("ControlPort 127.0.0.1:$controlPort")
        sb.appendLine("CookieAuthentication 1")
        sb.appendLine("CookieAuthFile ${cookieFile.absolutePath}")
        sb.appendLine("AvoidDiskWrites 1")
        sb.appendLine("ClientOnly 1")
        sb.appendLine("NewCircuitPeriod 30")
        sb.appendLine("MaxCircuitDirtiness 600")
        sb.appendLine("Log notice stdout")
        bridgeLines.forEach { sb.appendLine(it) }
        return sb.toString()
    }

    private fun sendControlCommand(command: String): Boolean {
        val port = activeControlPort
        val cookieFile = activeCookieFile
        if (port !in 1..65535 || cookieFile == null || !cookieFile.exists()) return false
        return try {
            val cookieHex = cookieFile.readBytes().joinToString("") { "%02x".format(it) }
            Socket().use { sock ->
                sock.connect(InetSocketAddress("127.0.0.1", port), 3_000)
                sock.soTimeout = 3_000
                val writer = OutputStreamWriter(sock.getOutputStream(), Charsets.US_ASCII)
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.US_ASCII))
                writer.write("AUTHENTICATE $cookieHex\r\n")
                writer.flush()
                val authReply = reader.readLine().orEmpty()
                if (!authReply.startsWith("250")) return false
                writer.write("$command\r\n")
                writer.flush()
                val cmdReply = reader.readLine().orEmpty()
                cmdReply.startsWith("250")
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun allocateEphemeralPort(preferredStart: Int): Int {
        for (port in preferredStart..(preferredStart + 40)) {
            val available = try {
                ServerSocket().use { ss ->
                    ss.reuseAddress = true
                    ss.bind(InetSocketAddress("127.0.0.1", port))
                    true
                }
            } catch (_: Exception) {
                false
            }
            if (available) return port
        }
        return ServerSocket(0).use { it.localPort }
    }

    fun probePort(host: String, port: Int, timeoutMs: Int = 1800): Boolean {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val TAG = "EmbeddedTor"

        // Official Tor Project default Snowflake bridges (fronting + STUN pool)
        private val DEFAULT_SNOWFLAKE_BRIDGES = listOf(
            "snowflake 192.0.2.3:80 2B280B23E1107BB62ABFC40DDCC8824814F80A72 fingerprint=2B280B23E1107BB62ABFC40DDCC8824814F80A72 url=https://1098762253.rsc.cdn77.org/ fronts=www.cdn77.com,www.phpmyadmin.net ice=stun:stun.l.google.com:19302,stun:stun.antisip.com:3478,stun:stun.bluesip.net:3478,stun:stun.dus.net:3478 utls-imitate=hellorandomizedalpn",
            "snowflake 192.0.2.4:80 8838024498816A039FCBBAB14E6F40A0843051FA fingerprint=8838024498816A039FCBBAB14E6F40A0843051FA url=https://1098762253.rsc.cdn77.org/ fronts=www.cdn77.com,www.phpmyadmin.net ice=stun:stun.l.google.com:19302,stun:stun.antisip.com:3478,stun:stun.bluesip.net:3478,stun:stun.dus.net:3478 utls-imitate=hellorandomizedalpn"
        )
    }
}
