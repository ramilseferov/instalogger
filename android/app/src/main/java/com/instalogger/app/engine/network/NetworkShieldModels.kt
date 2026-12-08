package com.instalogger.app.engine.network

import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.UUID

enum class NetworkShieldMode(val key: String) {
    DIRECT("direct"),
    TOR("tor"),
    PROXY("proxy"),
    SMART("smart");

    companion object {
        fun fromKey(key: String?): NetworkShieldMode {
            val norm = key?.trim()?.lowercase(Locale.ROOT) ?: return DIRECT
            return entries.firstOrNull { it.key == norm } ?: DIRECT
        }
    }
}

enum class TorEngineSource(val key: String) {
    EMBEDDED("embedded"),
    EXTERNAL("external");

    companion object {
        fun fromKey(key: String?): TorEngineSource {
            return entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: EMBEDDED
        }
    }
}

enum class TorBridgeMode(val key: String) {
    NONE("none"),
    SNOWFLAKE("snowflake"),
    CUSTOM_OBFS4("obfs4");

    companion object {
        fun fromKey(key: String?): TorBridgeMode {
            return entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: NONE
        }
    }
}

enum class TrafficCategory(val key: String) {
    INSTAGRAM_API("instagram_api"),
    WEBVIEW("webview"),
    MEDIA_DOWNLOAD("media_download"),
    GATEWAY_AND_UPDATES("gateway_and_updates"),
    DIRECT_LOCAL("direct_local")
}

enum class ProxyProtocol(val scheme: String) {
    HTTP("http"),
    HTTPS("https"),
    SOCKS5("socks5"),
    SOCKS5H("socks5h");

    val isSocks: Boolean
        get() = this == SOCKS5 || this == SOCKS5H

    companion object {
        fun fromScheme(raw: String?): ProxyProtocol? {
            return when (raw?.trim()?.lowercase(Locale.ROOT)) {
                "http" -> HTTP
                "https" -> HTTPS
                "socks5", "socks" -> SOCKS5
                "socks5h" -> SOCKS5H
                else -> null
            }
        }
    }
}

enum class ProxyHealthStatus(val key: String) {
    UNTESTED("untested"),
    HEALTHY("healthy"),
    DEGRADED("degraded"),
    OFFLINE("offline"),
    COOLDOWN("cooldown")
}

data class ProxyNode(
    val id: String = UUID.randomUUID().toString(),
    val label: String = "",
    val protocol: ProxyProtocol = ProxyProtocol.SOCKS5H,
    val host: String,
    val port: Int,
    val username: String? = null,
    val password: String? = null,
    val enabled: Boolean = true,
    val status: ProxyHealthStatus = ProxyHealthStatus.UNTESTED,
    val latencyMs: Long = 0L,
    val exitIp: String? = null,
    val exitCountry: String? = null,
    val consecutiveFailures: Int = 0,
    val cooldownUntilMs: Long = 0L,
    val lastTestedAtMs: Long = 0L
) {
    fun isInCooldown(nowMs: Long = System.currentTimeMillis()): Boolean {
        return cooldownUntilMs > nowMs
    }

    fun isAvailable(nowMs: Long = System.currentTimeMillis()): Boolean {
        return enabled && !isInCooldown(nowMs) && status != ProxyHealthStatus.OFFLINE
    }

    fun displayTitle(): String {
        if (label.isNotBlank()) return label
        return "$host:$port"
    }

    fun toSafeDisplayUri(): String {
        val authMarker = if (!username.isNullOrBlank()) "***@" else ""
        return "${protocol.scheme}://$authMarker$host:$port"
    }

    fun toRuntimeUri(): String {
        val scheme = if (protocol == ProxyProtocol.SOCKS5) "socks5h" else protocol.scheme
        val user = username?.takeIf { it.isNotBlank() }
        val pass = password.orEmpty()
        val auth = if (user != null) "$user:$pass@" else ""
        return "$scheme://$auth$host:$port"
    }
}

data class NetworkRoutingScope(
    val instagramApi: Boolean = true,
    val webView: Boolean = true,
    val mediaDownloads: Boolean = false,
    val gatewayAndUpdates: Boolean = false
) {
    fun appliesTo(category: TrafficCategory): Boolean = when (category) {
        TrafficCategory.DIRECT_LOCAL -> false
        TrafficCategory.INSTAGRAM_API -> instagramApi
        TrafficCategory.WEBVIEW -> webView
        TrafficCategory.MEDIA_DOWNLOAD -> mediaDownloads
        TrafficCategory.GATEWAY_AND_UPDATES -> gatewayAndUpdates
    }
}

data class NetworkShieldConfig(
    val mode: NetworkShieldMode = NetworkShieldMode.DIRECT,
    val killSwitchEnabled: Boolean = true,
    val autoRotateOnRateLimit: Boolean = true,
    val stickySessionProtection: Boolean = true,
    val torEngineSource: TorEngineSource = TorEngineSource.EMBEDDED,
    val externalTorHost: String = "127.0.0.1",
    val externalTorPort: Int = 9050,
    val torBridgeMode: TorBridgeMode = TorBridgeMode.NONE,
    val customBridgeLines: List<String> = emptyList(),
    val routingScope: NetworkRoutingScope = NetworkRoutingScope(),
    val maskExitIp: Boolean = false
)

enum class TorLifecycleState(val key: String) {
    STOPPED("stopped"),
    STARTING("starting"),
    BOOTSTRAPPING("bootstrapping"),
    READY("ready"),
    ERROR("error")
}

data class TorRuntimeStatus(
    val state: TorLifecycleState = TorLifecycleState.STOPPED,
    val bootstrapPercent: Int = 0,
    val summary: String = "",
    val socksHost: String = "127.0.0.1",
    val socksPort: Int = 0,
    val controlPort: Int = 0,
    val activeBridgeMode: TorBridgeMode = TorBridgeMode.NONE,
    val errorMessage: String? = null
) {
    val isReady: Boolean
        get() = state == TorLifecycleState.READY && socksPort in 1..65535
}

sealed class EffectiveRoute {
    data object Direct : EffectiveRoute()
    data class Tor(val host: String, val port: Int, val external: Boolean) : EffectiveRoute()
    data class Proxy(val node: ProxyNode) : EffectiveRoute()
    data class Blocked(val reason: String) : EffectiveRoute()
}

data class RouteTestResult(
    val ok: Boolean,
    val exitIp: String? = null,
    val exitCountry: String? = null,
    val latencyMs: Long = 0L,
    val routeLabel: String = "",
    val errorMessage: String? = null
)

data class ShieldRuntimeState(
    val config: NetworkShieldConfig = NetworkShieldConfig(),
    val proxies: List<ProxyNode> = emptyList(),
    val torStatus: TorRuntimeStatus = TorRuntimeStatus(),
    val activeProxyId: String? = null,
    val activeRouteLabel: String = "Direct",
    val exitIp: String? = null,
    val exitCountry: String? = null,
    val latencyMs: Long = 0L,
    val killSwitchBlocking: Boolean = false,
    val isTesting: Boolean = false,
    val isRotating: Boolean = false,
    val lastMessage: String? = null,
    val lastRotatedAtMs: Long = 0L,
    val totalRotations: Int = 0
) {
    val healthyProxyCount: Int
        get() = proxies.count { it.enabled && it.status == ProxyHealthStatus.HEALTHY && !it.isInCooldown() }

    val enabledProxyCount: Int
        get() = proxies.count { it.enabled }

    fun displayExitIp(): String {
        val ip = exitIp?.takeIf { it.isNotBlank() } ?: return "—"
        if (!config.maskExitIp) return ip
        val parts = ip.split(".")
        return if (parts.size == 4) "${parts[0]}.${parts[1]}.*.*" else ip.take(6) + "••••"
    }
}

class NetworkShieldBlockedException(message: String) : IOException(message)

object LocalNetworkBypass {
    fun isLocalHost(rawHost: String?): Boolean {
        val host = rawHost?.trim()?.lowercase(Locale.ROOT)?.removePrefix("[")?.removeSuffix("]")
            ?: return false
        if (host.isEmpty()) return false
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "0.0.0.0" || host == "10.0.2.2") {
            return true
        }
        if (host.endsWith(".local") || host.endsWith(".localhost")) return true
        if (host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.")) return true
        if (host.startsWith("172.")) {
            val second = host.split(".").getOrNull(1)?.toIntOrNull()
            if (second != null && second in 16..31) return true
        }
        if (host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")) return true
        return false
    }
}

object ProxyUriParser {
    private val VALID_HOST_REGEX = Regex("^[a-zA-Z0-9._\\-:\\[\\]]+$")

    fun parseBulk(rawText: String): Pair<List<ProxyNode>, List<String>> {
        val parsed = mutableListOf<ProxyNode>()
        val errors = mutableListOf<String>()
        rawText.lineSequence().forEachIndexed { idx, rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")) return@forEachIndexed
            val node = parseSingle(trimmed)
            if (node != null) {
                parsed.add(node)
            } else {
                errors.add("Line ${idx + 1}: invalid proxy entry")
            }
        }
        return parsed to errors
    }

    fun parseSingle(rawInput: String, defaultProtocol: ProxyProtocol = ProxyProtocol.SOCKS5H): ProxyNode? {
        val line = rawInput.trim()
        if (line.isEmpty() || line.contains("\n") || line.contains("\r") || line.contains(" ")) {
            return null
        }

        // Support host:port:user:pass shorthand commonly sold by proxy providers
        if (!line.contains("://") && !line.contains("@")) {
            val parts = line.split(":")
            if (parts.size == 4) {
                val host = parts[0].trim()
                val port = parts[1].trim().toIntOrNull() ?: return null
                val user = parts[2].trim()
                val pass = parts[3].trim()
                return buildValidatedNode(
                    protocol = guessProtocolForPort(port, defaultProtocol),
                    host = host,
                    port = port,
                    username = user.ifEmpty { null },
                    password = pass.ifEmpty { null }
                )
            }
        }

        val hasScheme = line.contains("://")
        val normalized = if (hasScheme) line else "${defaultProtocol.scheme}://$line"
        return try {
            val uri = URI(normalized)
            val protocol = if (hasScheme) {
                ProxyProtocol.fromScheme(uri.scheme) ?: return null
            } else {
                guessProtocolForPort(uri.port, defaultProtocol)
            }
            val host = uri.host?.trim().orEmpty()
            val port = uri.port
            var user: String? = null
            var pass: String? = null
            val rawUserInfo = uri.rawUserInfo
            if (!rawUserInfo.isNullOrBlank()) {
                val sep = rawUserInfo.indexOf(':')
                if (sep >= 0) {
                    user = java.net.URLDecoder.decode(rawUserInfo.substring(0, sep), "UTF-8")
                    pass = java.net.URLDecoder.decode(rawUserInfo.substring(sep + 1), "UTF-8")
                } else {
                    user = java.net.URLDecoder.decode(rawUserInfo, "UTF-8")
                }
            }
            buildValidatedNode(protocol, host, port, user, pass)
        } catch (_: Exception) {
            null
        }
    }

    private fun guessProtocolForPort(port: Int, fallback: ProxyProtocol): ProxyProtocol {
        return when (port) {
            80, 8080, 8888, 3128, 8000 -> ProxyProtocol.HTTP
            443, 8443 -> ProxyProtocol.HTTPS
            1080, 1081, 9050, 9150 -> ProxyProtocol.SOCKS5H
            else -> fallback
        }
    }

    private fun buildValidatedNode(
        protocol: ProxyProtocol,
        host: String,
        port: Int,
        username: String?,
        password: String?
    ): ProxyNode? {
        if (host.isBlank() || host.length > 253 || !VALID_HOST_REGEX.matches(host)) return null
        if (port !in 1..65535) return null
        return ProxyNode(
            protocol = protocol,
            host = host,
            port = port,
            username = username?.takeIf { it.isNotBlank() },
            password = password?.takeIf { it.isNotBlank() }
        )
    }
}
