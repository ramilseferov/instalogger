package com.instalogger.app.engine.network

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import com.instalogger.app.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Central state & orchestration controller for InstaLogger's App-Scoped Network Shield.
 *
 * - Persists config + encrypted proxy credentials in EncryptedSharedPreferences (never in backups).
 * - Orchestrates Embedded Tor (`libtor.so` + Snowflake/obfs4), External Orbot/Termux Tor,
 *   Personal Proxy Pool (health checks, cooldowns, round-robin rotation), and Smart Shield.
 * - Keeps WebViewProxyBridge and OkHttp connection pools synchronized on every transition.
 */
class NetworkShieldManager(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gson = Gson()
    private val prefs: SharedPreferences = openEncryptedPrefs(appContext)

    val torController = EmbeddedTorController(appContext)
    val transportFactory = NetworkTransportFactory(this)

    private val proxyRoundRobin = AtomicInteger(0)
    private val lastAutoRotateAtMs = AtomicLong(0L)
    private val proxyMutationLock = Any()

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<ShieldRuntimeState> = _state.asStateFlow()

    init {
        NetworkTransportFactory.global = transportFactory
        scope.launch {
            torController.status.collect { torStatus ->
                var becameReady = false
                var modeSnapshot = NetworkShieldMode.DIRECT
                _state.update { cur ->
                    becameReady = torStatus.isReady && !cur.torStatus.isReady
                    modeSnapshot = cur.config.mode
                    recomputeDerivedState(cur.copy(torStatus = torStatus))
                }
                syncWebViewAndPools(evict = becameReady)
                if (becameReady &&
                    (modeSnapshot == NetworkShieldMode.TOR || modeSnapshot == NetworkShieldMode.SMART)
                ) {
                    launch { testCurrentRoute() }
                }
            }
        }
        // If user previously left Tor or Smart active, spin up Tor asynchronously on launch
        val initialMode = _state.value.config.mode
        if (initialMode == NetworkShieldMode.TOR ||
            (initialMode == NetworkShieldMode.SMART && _state.value.enabledProxyCount == 0)
        ) {
            scope.launch { ensureTorLifecycleForConfig(_state.value.config) }
        }
        syncWebViewAndPools(evict = false)
    }

    fun resolveEffectiveRoute(
        category: TrafficCategory,
        hasAuthenticatedSession: Boolean = false
    ): EffectiveRoute {
        val snap = _state.value
        val cfg = snap.config
        if (category == TrafficCategory.DIRECT_LOCAL) return EffectiveRoute.Direct
        if (cfg.mode == NetworkShieldMode.DIRECT) return EffectiveRoute.Direct
        if (!cfg.routingScope.appliesTo(category)) return EffectiveRoute.Direct

        // Sticky Session Protection: keep authenticated Instagram session requests off
        // frequently rotating Tor exit nodes to prevent account checkpoints unless user disables it.
        if (hasAuthenticatedSession && cfg.stickySessionProtection && category == TrafficCategory.INSTAGRAM_API) {
            val stickyProxy = selectStickyProxy(snap)
            if (stickyProxy != null) {
                return EffectiveRoute.Proxy(stickyProxy)
            }
            if (cfg.mode == NetworkShieldMode.TOR) {
                return EffectiveRoute.Direct
            }
        }

        return when (cfg.mode) {
            NetworkShieldMode.DIRECT -> EffectiveRoute.Direct
            NetworkShieldMode.TOR -> resolveTorRoute(snap)
            NetworkShieldMode.PROXY -> resolveProxyRoute(snap)
            NetworkShieldMode.SMART -> {
                val proxy = selectActiveProxy(snap)
                if (proxy != null) {
                    EffectiveRoute.Proxy(proxy)
                } else {
                    resolveTorRoute(snap)
                }
            }
        }
    }

    private fun resolveTorRoute(snap: ShieldRuntimeState): EffectiveRoute {
        val tor = snap.torStatus
        if (tor.isReady) {
            return EffectiveRoute.Tor(
                host = tor.socksHost,
                port = tor.socksPort,
                external = snap.config.torEngineSource == TorEngineSource.EXTERNAL
            )
        }
        return if (snap.config.killSwitchEnabled) {
            EffectiveRoute.Blocked(
                tor.errorMessage?.takeIf { it.isNotBlank() }
                    ?: "Kill-Switch active: Tor is bootstrapping (${tor.bootstrapPercent}%)"
            )
        } else {
            EffectiveRoute.Direct
        }
    }

    private fun resolveProxyRoute(snap: ShieldRuntimeState): EffectiveRoute {
        val proxy = selectActiveProxy(snap)
        if (proxy != null) return EffectiveRoute.Proxy(proxy)
        return if (snap.config.killSwitchEnabled) {
            EffectiveRoute.Blocked("Kill-Switch active: no healthy enabled proxy available")
        } else {
            EffectiveRoute.Direct
        }
    }

    private fun selectActiveProxy(snap: ShieldRuntimeState): ProxyNode? {
        val now = System.currentTimeMillis()
        val available = snap.proxies.filter { it.isAvailable(now) }
        if (available.isEmpty()) return null
        val pinned = snap.activeProxyId?.let { id -> available.firstOrNull { it.id == id } }
        if (pinned != null) return pinned
        val healthyFirst = available.filter { it.status == ProxyHealthStatus.HEALTHY }
        val pool = healthyFirst.ifEmpty { available }
        val idx = (proxyRoundRobin.get().coerceAtLeast(0)) % pool.size
        return pool[idx]
    }

    private fun selectStickyProxy(snap: ShieldRuntimeState): ProxyNode? {
        val now = System.currentTimeMillis()
        val enabled = snap.proxies.filter { it.enabled && !it.isInCooldown(now) && it.status != ProxyHealthStatus.OFFLINE }
        return enabled.firstOrNull { it.status == ProxyHealthStatus.HEALTHY } ?: enabled.firstOrNull()
    }

    fun setMode(mode: NetworkShieldMode) {
        updateConfig { it.copy(mode = mode) }
        AppLogger.i(TAG, "Network Shield mode changed to ${mode.key.uppercase()}")
        scope.launch {
            ensureTorLifecycleForConfig(_state.value.config)
            syncWebViewAndPools(evict = true)
            if (mode == NetworkShieldMode.DIRECT || mode == NetworkShieldMode.PROXY ||
                (mode == NetworkShieldMode.SMART && _state.value.enabledProxyCount > 0)
            ) {
                testCurrentRoute()
            }
        }
    }

    fun setKillSwitch(enabled: Boolean) {
        updateConfig { it.copy(killSwitchEnabled = enabled) }
        syncWebViewAndPools(evict = false)
        AppLogger.i(TAG, "Kill-Switch set to $enabled")
    }

    fun setAutoRotateOnRateLimit(enabled: Boolean) {
        updateConfig { it.copy(autoRotateOnRateLimit = enabled) }
    }

    fun setStickySessionProtection(enabled: Boolean) {
        updateConfig { it.copy(stickySessionProtection = enabled) }
        syncWebViewAndPools(evict = true)
    }

    fun setMaskExitIp(masked: Boolean) {
        updateConfig { it.copy(maskExitIp = masked) }
    }

    fun setRoutingScope(transform: (NetworkRoutingScope) -> NetworkRoutingScope) {
        updateConfig { it.copy(routingScope = transform(it.routingScope)) }
        syncWebViewAndPools(evict = true)
    }

    fun setTorEngineSource(source: TorEngineSource, externalHost: String? = null, externalPort: Int? = null) {
        updateConfig {
            it.copy(
                torEngineSource = source,
                externalTorHost = externalHost?.trim()?.ifBlank { it.externalTorHost } ?: it.externalTorHost,
                externalTorPort = externalPort?.coerceIn(1, 65535) ?: it.externalTorPort
            )
        }
        scope.launch {
            val cfg = _state.value.config
            if (cfg.mode == NetworkShieldMode.TOR || cfg.mode == NetworkShieldMode.SMART) {
                torController.stop()
                ensureTorLifecycleForConfig(cfg)
            }
        }
    }

    fun setTorBridges(bridgeMode: TorBridgeMode, customLines: List<String>? = null) {
        val cleanCustom = customLines
            ?.mapNotNull { TorControlParser.normalizeBridgeLine(it) }
            ?.distinct()
            ?: _state.value.config.customBridgeLines
        updateConfig {
            it.copy(
                torBridgeMode = bridgeMode,
                customBridgeLines = cleanCustom
            )
        }
        AppLogger.i(TAG, "Tor bridge mode updated: ${bridgeMode.key} (customLines=${cleanCustom.size})")
        scope.launch {
            val cfg = _state.value.config
            if (cfg.mode == NetworkShieldMode.TOR ||
                (cfg.mode == NetworkShieldMode.SMART && _state.value.enabledProxyCount == 0)
            ) {
                torController.stop()
                ensureTorLifecycleForConfig(cfg)
            }
        }
    }

    /**
     * Explicitly commits any pending bridge/external-Tor edits, persists full config + proxy pool
     * to encrypted storage, refreshes WebView/OkHttp pools, and ensures Tor lifecycle matches.
     */
    fun saveAndApplySettings(
        customBridgeLines: List<String>? = null,
        externalTorHost: String? = null,
        externalTorPort: Int? = null
    ) {
        val prevCfg = _state.value.config
        val normalizedBridges = customBridgeLines
            ?.mapNotNull { TorControlParser.normalizeBridgeLine(it) }
            ?.distinct()
        updateConfig { cfg ->
            cfg.copy(
                customBridgeLines = normalizedBridges ?: cfg.customBridgeLines,
                externalTorHost = externalTorHost?.trim()?.ifBlank { cfg.externalTorHost } ?: cfg.externalTorHost,
                externalTorPort = externalTorPort?.coerceIn(1, 65535) ?: cfg.externalTorPort
            )
        }
        val snap = _state.value
        persistConfig(snap.config)
        persistProxies(snap.proxies)
        persistActiveProxyId(snap.activeProxyId)
        syncWebViewAndPools(evict = true)

        val torParamsChanged = prevCfg.torEngineSource != snap.config.torEngineSource ||
            prevCfg.externalTorHost != snap.config.externalTorHost ||
            prevCfg.externalTorPort != snap.config.externalTorPort ||
            prevCfg.torBridgeMode != snap.config.torBridgeMode ||
            prevCfg.customBridgeLines != snap.config.customBridgeLines

        AppLogger.i(
            TAG,
            "Network Shield settings saved (mode=${snap.config.mode.key.uppercase()}, " +
                "proxies=${snap.proxies.size}, bridges=${snap.config.torBridgeMode.key}, " +
                "killSwitch=${snap.config.killSwitchEnabled})"
        )
        scope.launch {
            if (torParamsChanged) {
                torController.stop()
            }
            ensureTorLifecycleForConfig(snap.config)
        }
    }

    fun addProxiesFromInput(rawInput: String): Pair<Int, List<String>> {
        val (parsed, errors) = ProxyUriParser.parseBulk(rawInput)
        if (parsed.isEmpty()) return 0 to errors

        val dedupedNew: List<ProxyNode>
        synchronized(proxyMutationLock) {
            val existing = _state.value.proxies
            dedupedNew = parsed.filter { candidate ->
                existing.none {
                    it.host.equals(candidate.host, ignoreCase = true) &&
                        it.port == candidate.port &&
                        it.protocol == candidate.protocol
                }
            }
            if (dedupedNew.isEmpty()) return 0 to listOf("Proxy already exists in pool")

            val merged = existing + dedupedNew
            val nextActive = _state.value.activeProxyId ?: dedupedNew.first().id
            persistProxies(merged)
            persistActiveProxyId(nextActive)
            _state.update { cur ->
                recomputeDerivedState(cur.copy(proxies = merged, activeProxyId = nextActive))
            }
        }
        AppLogger.i(TAG, "Added ${dedupedNew.size} proxy node(s) to pool")

        scope.launch {
            dedupedNew.forEach { node -> testProxy(node.id) }
            syncWebViewAndPools(evict = true)
        }
        return dedupedNew.size to errors
    }

    fun toggleProxyEnabled(proxyId: String) {
        synchronized(proxyMutationLock) {
            val updatedList = _state.value.proxies.map { node ->
                if (node.id == proxyId) {
                    node.copy(
                        enabled = !node.enabled,
                        cooldownUntilMs = 0L,
                        consecutiveFailures = 0
                    )
                } else {
                    node
                }
            }
            persistProxies(updatedList)
            _state.update { cur -> recomputeDerivedState(cur.copy(proxies = updatedList)) }
        }
        syncWebViewAndPools(evict = true)
    }

    fun removeProxy(proxyId: String) {
        synchronized(proxyMutationLock) {
            val updatedList = _state.value.proxies.filterNot { it.id == proxyId }
            val nextActive = if (_state.value.activeProxyId == proxyId) {
                updatedList.firstOrNull { it.enabled }?.id
            } else {
                _state.value.activeProxyId
            }
            persistProxies(updatedList)
            persistActiveProxyId(nextActive)
            _state.update { cur ->
                recomputeDerivedState(cur.copy(proxies = updatedList, activeProxyId = nextActive))
            }
        }
        syncWebViewAndPools(evict = true)
    }

    fun selectProxy(proxyId: String) {
        synchronized(proxyMutationLock) {
            if (_state.value.proxies.none { it.id == proxyId }) return
            persistActiveProxyId(proxyId)
            _state.update { cur -> recomputeDerivedState(cur.copy(activeProxyId = proxyId)) }
        }
        syncWebViewAndPools(evict = true)
        scope.launch { testCurrentRoute() }
    }

    suspend fun rotateIp(): RouteTestResult = withContext(Dispatchers.IO) {
        _state.update { it.copy(isRotating = true, lastMessage = null) }
        try {
            val snap = _state.value
            val mode = snap.config.mode

            when (mode) {
                NetworkShieldMode.DIRECT -> {
                    val test = testCurrentRoute()
                    return@withContext test
                }
                NetworkShieldMode.TOR -> {
                    if (!snap.torStatus.isReady) {
                        ensureTorLifecycleForConfig(snap.config)
                    }
                    torController.requestNewIdentity()
                    transportFactory.evictAllConnections()
                }
                NetworkShieldMode.PROXY -> {
                    advanceToNextProxy()
                    transportFactory.evictAllConnections()
                    syncWebViewAndPools(evict = false)
                }
                NetworkShieldMode.SMART -> {
                    val rotatedProxy = advanceToNextProxy()
                    if (!rotatedProxy) {
                        if (!snap.torStatus.isReady) {
                            ensureTorLifecycleForConfig(snap.config)
                        }
                        torController.requestNewIdentity()
                    }
                    transportFactory.evictAllConnections()
                    syncWebViewAndPools(evict = false)
                }
            }

            val now = System.currentTimeMillis()
            _state.update { cur ->
                recomputeDerivedState(
                    cur.copy(
                        lastRotatedAtMs = now,
                        totalRotations = cur.totalRotations + 1
                    )
                )
            }
            val result = testCurrentRoute()
            AppLogger.i(TAG, "IP rotated -> ok=${result.ok}, ip=${result.exitIp ?: "?"}, cc=${result.exitCountry ?: "?"}, ms=${result.latencyMs}")
            result
        } finally {
            _state.update { it.copy(isRotating = false) }
        }
    }

    fun reportRateLimit(sourceTag: String) {
        val snap = _state.value
        if (!snap.config.autoRotateOnRateLimit) return
        if (snap.config.mode == NetworkShieldMode.DIRECT) return

        val now = System.currentTimeMillis()
        val prev = lastAutoRotateAtMs.get()
        if (now - prev < AUTO_ROTATE_MIN_INTERVAL_MS) return
        if (!lastAutoRotateAtMs.compareAndSet(prev, now)) return

        AppLogger.w(TAG, "Rate limit ($sourceTag) detected — triggering automatic Shield rotation")
        val currentProxyId = snap.activeProxyId
        if (currentProxyId != null &&
            (snap.config.mode == NetworkShieldMode.PROXY || snap.config.mode == NetworkShieldMode.SMART)
        ) {
            putProxyOnCooldown(currentProxyId, COOLDOWN_RATE_LIMIT_MS)
        }
        scope.launch {
            rotateIp()
        }
    }

    fun reportProxyTransportError(proxyId: String, reason: String) {
        val now = System.currentTimeMillis()
        synchronized(proxyMutationLock) {
            val updated = _state.value.proxies.map { node ->
                if (node.id != proxyId) node
                else {
                    val fails = node.consecutiveFailures + 1
                    val cooldownMs = if (fails >= 3) COOLDOWN_FAILURE_MS else 0L
                    val newStatus = when {
                        fails >= 3 -> ProxyHealthStatus.COOLDOWN
                        else -> ProxyHealthStatus.DEGRADED
                    }
                    node.copy(
                        consecutiveFailures = fails,
                        status = newStatus,
                        cooldownUntilMs = if (cooldownMs > 0L) now + cooldownMs else node.cooldownUntilMs
                    )
                }
            }
            persistProxies(updated)
            _state.update { cur -> recomputeDerivedState(cur.copy(proxies = updated)) }
        }
        AppLogger.rateLimitedWarn(
            throttleKey = "proxy_err_$proxyId",
            windowMs = 20_000L,
            tag = TAG,
            message = "Proxy transport issue ($proxyId): $reason"
        )
    }

    suspend fun testProxy(proxyId: String): RouteTestResult = withContext(Dispatchers.IO) {
        val node = _state.value.proxies.firstOrNull { it.id == proxyId }
            ?: return@withContext RouteTestResult(ok = false, errorMessage = "Proxy not found")

        val res = probeRoute(EffectiveRoute.Proxy(node))
        val now = System.currentTimeMillis()
        synchronized(proxyMutationLock) {
            val updated = _state.value.proxies.map { existing ->
                if (existing.id != proxyId) existing
                else if (res.ok) {
                    existing.copy(
                        status = ProxyHealthStatus.HEALTHY,
                        latencyMs = res.latencyMs,
                        exitIp = res.exitIp,
                        exitCountry = res.exitCountry,
                        consecutiveFailures = 0,
                        cooldownUntilMs = 0L,
                        lastTestedAtMs = now
                    )
                } else {
                    existing.copy(
                        status = ProxyHealthStatus.OFFLINE,
                        latencyMs = res.latencyMs,
                        consecutiveFailures = existing.consecutiveFailures + 1,
                        lastTestedAtMs = now
                    )
                }
            }
            persistProxies(updated)
            _state.update { cur -> recomputeDerivedState(cur.copy(proxies = updated)) }
        }
        res
    }

    suspend fun testAllProxies() = coroutineScope {
        _state.update { it.copy(isTesting = true) }
        try {
            val ids = _state.value.proxies.map { it.id }
            ids.map { id -> async(Dispatchers.IO) { testProxy(id) } }.awaitAll()
        } finally {
            _state.update { it.copy(isTesting = false) }
        }
    }

    suspend fun testCurrentRoute(): RouteTestResult = withContext(Dispatchers.IO) {
        _state.update { it.copy(isTesting = true) }
        try {
            val route = resolveEffectiveRoute(TrafficCategory.INSTAGRAM_API, hasAuthenticatedSession = false)
            val result = probeRoute(route)
            _state.update { cur ->
                recomputeDerivedState(
                    cur.copy(
                        exitIp = if (result.ok) result.exitIp else cur.exitIp,
                        exitCountry = if (result.ok) result.exitCountry else cur.exitCountry,
                        latencyMs = if (result.ok) result.latencyMs else 0L,
                        lastMessage = if (result.ok) null else result.errorMessage
                    )
                )
            }
            result
        } finally {
            _state.update { it.copy(isTesting = false) }
        }
    }

    private fun probeRoute(route: EffectiveRoute): RouteTestResult {
        if (route is EffectiveRoute.Blocked) {
            return RouteTestResult(
                ok = false,
                routeLabel = "Kill-Switch Blocked",
                errorMessage = route.reason
            )
        }

        val label = describeRoute(route)
        val client = transportFactory.clientForPinnedRoute(route, timeoutSeconds = 12L)
        val startedNs = System.nanoTime()

        for (endpoint in IP_CHECK_ENDPOINTS) {
            try {
                val req = Request.Builder()
                    .url(endpoint)
                    .header("User-Agent", "InstaLogger-NetworkShield/1.0")
                    .header("Accept", "application/json, text/plain")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string()?.trim().orEmpty()
                    if (body.isEmpty()) return@use
                    val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                    val (ip, cc) = parseIpProbeResponse(body)
                    if (!ip.isNullOrBlank()) {
                        return RouteTestResult(
                            ok = true,
                            exitIp = ip,
                            exitCountry = cc,
                            latencyMs = elapsedMs,
                            routeLabel = label
                        )
                    }
                }
            } catch (_: Exception) {
                // Try next probe endpoint
            }
        }

        val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
        return RouteTestResult(
            ok = false,
            latencyMs = elapsedMs,
            routeLabel = label,
            errorMessage = "Route test failed ($label)"
        )
    }

    private fun parseIpProbeResponse(body: String): Pair<String?, String?> {
        if (body.startsWith("{")) {
            return try {
                val obj = gson.fromJson(body, JsonObject::class.java)
                val ip = obj.get("ip")?.asString
                    ?: obj.get("IP")?.asString
                    ?: obj.get("query")?.asString
                val cc = obj.get("country")?.asString
                    ?: obj.get("country_code")?.asString
                    ?: obj.get("countryCode")?.asString
                ip?.trim() to cc?.trim()?.uppercase()?.take(4)
            } catch (_: Exception) {
                null to null
            }
        }
        // Cloudflare /cdn-cgi/trace key=value format
        if (body.contains("ip=")) {
            var ip: String? = null
            var cc: String? = null
            body.lineSequence().forEach { line ->
                if (line.startsWith("ip=")) ip = line.substringAfter("ip=").trim()
                if (line.startsWith("loc=")) cc = line.substringAfter("loc=").trim().uppercase()
            }
            return ip to cc
        }
        val firstLine = body.lineSequence().firstOrNull()?.trim()
        return firstLine?.takeIf { it.length in 7..45 } to null
    }

    private fun advanceToNextProxy(): Boolean {
        synchronized(proxyMutationLock) {
            val now = System.currentTimeMillis()
            val available = _state.value.proxies.filter { it.isAvailable(now) }
            if (available.isEmpty()) return false
            val currentId = _state.value.activeProxyId
            val nextNode = if (available.size == 1) {
                available.first()
            } else {
                val currentIdx = available.indexOfFirst { it.id == currentId }
                val nextIdx = if (currentIdx >= 0) (currentIdx + 1) % available.size else proxyRoundRobin.incrementAndGet() % available.size
                available[nextIdx]
            }
            proxyRoundRobin.incrementAndGet()
            persistActiveProxyId(nextNode.id)
            _state.update { cur -> recomputeDerivedState(cur.copy(activeProxyId = nextNode.id)) }
            return true
        }
    }

    private fun putProxyOnCooldown(proxyId: String, durationMs: Long) {
        val until = System.currentTimeMillis() + durationMs
        synchronized(proxyMutationLock) {
            val updated = _state.value.proxies.map { node ->
                if (node.id == proxyId) {
                    node.copy(status = ProxyHealthStatus.COOLDOWN, cooldownUntilMs = until)
                } else {
                    node
                }
            }
            persistProxies(updated)
            _state.update { cur -> recomputeDerivedState(cur.copy(proxies = updated)) }
        }
    }

    private suspend fun ensureTorLifecycleForConfig(cfg: NetworkShieldConfig) {
        val needsTor = cfg.mode == NetworkShieldMode.TOR ||
            (cfg.mode == NetworkShieldMode.SMART && _state.value.proxies.none { it.isAvailable() })
        if (needsTor) {
            torController.start(
                source = cfg.torEngineSource,
                externalHost = cfg.externalTorHost,
                externalPort = cfg.externalTorPort,
                bridgeMode = cfg.torBridgeMode,
                customBridgeLines = cfg.customBridgeLines
            )
        } else {
            torController.stop()
        }
    }

    private fun syncWebViewAndPools(evict: Boolean) {
        if (evict) {
            transportFactory.evictAllConnections()
        }
        val snap = _state.value
        val webViewRoute = resolveEffectiveRoute(TrafficCategory.WEBVIEW, hasAuthenticatedSession = false)
        WebViewProxyBridge.applyRoute(
            route = webViewRoute,
            scopeEnabled = snap.config.mode != NetworkShieldMode.DIRECT && snap.config.routingScope.webView
        )
    }

    private fun updateConfig(transform: (NetworkShieldConfig) -> NetworkShieldConfig) {
        var persistedCfg: NetworkShieldConfig? = null
        _state.update { cur ->
            val nextCfg = transform(cur.config)
            persistedCfg = nextCfg
            recomputeDerivedState(cur.copy(config = nextCfg))
        }
        persistedCfg?.let { persistConfig(it) }
    }

    private fun recomputeDerivedState(raw: ShieldRuntimeState): ShieldRuntimeState {
        val route = when (raw.config.mode) {
            NetworkShieldMode.DIRECT -> EffectiveRoute.Direct
            NetworkShieldMode.TOR -> resolveTorRoute(raw)
            NetworkShieldMode.PROXY -> resolveProxyRoute(raw)
            NetworkShieldMode.SMART -> {
                val p = selectActiveProxy(raw)
                if (p != null) EffectiveRoute.Proxy(p) else resolveTorRoute(raw)
            }
        }
        return raw.copy(
            activeRouteLabel = describeRoute(route),
            killSwitchBlocking = route is EffectiveRoute.Blocked
        )
    }

    private fun describeRoute(route: EffectiveRoute): String = when (route) {
        is EffectiveRoute.Direct -> "Direct"
        is EffectiveRoute.Tor -> if (route.external) "External Tor" else "Tor Shield"
        is EffectiveRoute.Proxy -> "Proxy (${route.node.displayTitle()})"
        is EffectiveRoute.Blocked -> "Kill-Switch Blocked"
    }

    private fun loadInitialState(): ShieldRuntimeState {
        val cfg = runCatching {
            val raw = prefs.getString(KEY_CONFIG_JSON, null)
            if (!raw.isNullOrBlank()) gson.fromJson(raw, NetworkShieldConfig::class.java) else null
        }.getOrNull() ?: NetworkShieldConfig()

        val proxies: List<ProxyNode> = runCatching {
            val raw = prefs.getString(KEY_PROXIES_JSON, null)
            if (!raw.isNullOrBlank()) {
                val type = object : TypeToken<List<ProxyNode>>() {}.type
                gson.fromJson<List<ProxyNode>>(raw, type).orEmpty()
            } else emptyList()
        }.getOrDefault(emptyList())

        val savedActiveId = runCatching { prefs.getString(KEY_ACTIVE_PROXY_ID, null) }.getOrNull()
        val resolvedActiveId = savedActiveId?.takeIf { id -> proxies.any { it.id == id && it.enabled } }
            ?: proxies.firstOrNull { it.enabled }?.id

        return recomputeDerivedState(
            ShieldRuntimeState(
                config = cfg,
                proxies = proxies,
                activeProxyId = resolvedActiveId
            )
        )
    }

    private fun persistConfig(cfg: NetworkShieldConfig) {
        runCatching {
            prefs.edit().putString(KEY_CONFIG_JSON, gson.toJson(cfg)).apply()
        }
    }

    private fun persistProxies(proxies: List<ProxyNode>) {
        runCatching {
            prefs.edit().putString(KEY_PROXIES_JSON, gson.toJson(proxies)).apply()
        }
    }

    private fun persistActiveProxyId(proxyId: String?) {
        runCatching {
            if (proxyId.isNullOrBlank()) {
                prefs.edit().remove(KEY_ACTIVE_PROXY_ID).apply()
            } else {
                prefs.edit().putString(KEY_ACTIVE_PROXY_ID, proxyId).apply()
            }
        }
    }

    private fun openEncryptedPrefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            AppLogger.w(TAG, "Falling back to private SharedPreferences for NetworkShield: ${e.message}")
            context.getSharedPreferences("${PREFS_NAME}_fallback", Context.MODE_PRIVATE)
        }
    }

    companion object {
        private const val TAG = "NetworkShield"
        private const val PREFS_NAME = "instalogger_network_shield_vault"
        private const val KEY_CONFIG_JSON = "shield_config_json"
        private const val KEY_PROXIES_JSON = "shield_proxies_json"
        private const val KEY_ACTIVE_PROXY_ID = "shield_active_proxy_id"
        private const val AUTO_ROTATE_MIN_INTERVAL_MS = 18_000L
        private const val COOLDOWN_RATE_LIMIT_MS = 3L * 60L * 1000L
        private const val COOLDOWN_FAILURE_MS = 2L * 60L * 1000L

        private val IP_CHECK_ENDPOINTS = listOf(
            "https://www.cloudflare.com/cdn-cgi/trace",
            "https://api.myip.com",
            "https://check.torproject.org/api/ip"
        )
    }
}
