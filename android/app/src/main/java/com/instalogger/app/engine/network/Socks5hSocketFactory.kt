package com.instalogger.app.engine.network

import okhttp3.Dns
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

/**
 * Zero-Leak SOCKS5h (Remote DNS) Socket & DNS implementation for OkHttp on Android.
 *
 * Standard Java Proxy(Proxy.Type.SOCKS) resolves hostnames through Android's local DNS
 * before connecting to Tor/SOCKS5, leaking every visited domain to the ISP/Wi-Fi router.
 *
 * This pair:
 * 1) [ShieldAwareDns] returns a synthetic unresolved-sentinel [InetAddress] carrying the
 *    original hostname whenever a SOCKS5/Tor route is active, so Android's DNS resolver is
 *    never invoked.
 * 2) [ShieldSocketFactory] intercepts socket.connect(), connects directly to the SOCKS5/Tor
 *    endpoint, and executes RFC 1928 ATYP=0x03 (domain name) + optional RFC 1929 auth
 *    directly inside the tunnel.
 */
object ShieldSentinelIp {
    // 198.18.0.1 is RFC 2544 benchmark-only, never routed publicly, and safely carries the
    // real hostname via InetAddress.getByAddress(hostname, SENTINEL_BYTES).
    private val SENTINEL_BYTES = byteArrayOf(198.toByte(), 18, 0, 1)

    fun createForHost(hostname: String): InetAddress {
        return InetAddress.getByAddress(hostname, SENTINEL_BYTES)
    }

    fun isSentinel(address: InetAddress?): Boolean {
        if (address == null) return false
        val bytes = address.address ?: return false
        return bytes.size == 4 &&
            bytes[0] == SENTINEL_BYTES[0] &&
            bytes[1] == SENTINEL_BYTES[1] &&
            bytes[2] == SENTINEL_BYTES[2] &&
            bytes[3] == SENTINEL_BYTES[3]
    }
}

class ShieldAwareDns(
    private val routeResolver: () -> EffectiveRoute
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        if (LocalNetworkBypass.isLocalHost(hostname)) {
            return Dns.SYSTEM.lookup(hostname)
        }
        return when (val route = routeResolver()) {
            is EffectiveRoute.Direct -> Dns.SYSTEM.lookup(hostname)
            is EffectiveRoute.Blocked -> throw NetworkShieldBlockedException(route.reason)
            is EffectiveRoute.Tor -> listOf(ShieldSentinelIp.createForHost(hostname))
            is EffectiveRoute.Proxy -> {
                if (route.node.protocol.isSocks) {
                    listOf(ShieldSentinelIp.createForHost(hostname))
                } else if (hostname.equals(route.node.host, ignoreCase = true)) {
                    // OkHttp resolves the HTTP proxy server's own address to open the CONNECT tunnel
                    Dns.SYSTEM.lookup(hostname)
                } else {
                    // Target hostnames stay unresolved locally; HTTP proxy resolves them remotely
                    listOf(ShieldSentinelIp.createForHost(hostname))
                }
            }
        }
    }
}

class ShieldSocketFactory(
    private val routeResolver: () -> EffectiveRoute
) : SocketFactory() {

    override fun createSocket(): Socket {
        return Socks5hTunnelSocket(routeResolver)
    }

    override fun createSocket(host: String, port: Int): Socket {
        return createSocket().apply {
            connect(InetSocketAddress.createUnresolved(host, port))
        }
    }

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket {
        return createSocket().apply {
            bind(InetSocketAddress(localHost, localPort))
            connect(InetSocketAddress.createUnresolved(host, port))
        }
    }

    override fun createSocket(host: InetAddress, port: Int): Socket {
        return createSocket().apply {
            connect(InetSocketAddress(host, port))
        }
    }

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket {
        return createSocket().apply {
            bind(InetSocketAddress(localAddress, localPort))
            connect(InetSocketAddress(address, port))
        }
    }
}

internal class Socks5hTunnelSocket(
    private val routeResolver: () -> EffectiveRoute
) : Socket() {

    override fun connect(endpoint: SocketAddress) {
        connect(endpoint, 15_000)
    }

    override fun connect(endpoint: SocketAddress, timeout: Int) {
        val inetEndpoint = endpoint as? InetSocketAddress
            ?: throw IOException("Unsupported socket endpoint: $endpoint")

        val targetHost = inetEndpoint.hostString?.trim().orEmpty()
        val targetPort = inetEndpoint.port

        if (LocalNetworkBypass.isLocalHost(targetHost)) {
            super.connect(inetEndpoint, timeout)
            return
        }

        when (val route = routeResolver()) {
            is EffectiveRoute.Direct -> {
                if (ShieldSentinelIp.isSentinel(inetEndpoint.address)) {
                    super.connect(InetSocketAddress(targetHost, targetPort), timeout)
                } else {
                    super.connect(inetEndpoint, timeout)
                }
            }
            is EffectiveRoute.Blocked -> {
                throw NetworkShieldBlockedException(route.reason)
            }
            is EffectiveRoute.Tor -> {
                connectViaSocks5h(
                    proxyHost = route.host,
                    proxyPort = route.port,
                    username = null,
                    password = null,
                    targetHost = targetHost,
                    targetPort = targetPort,
                    timeoutMs = timeout
                )
            }
            is EffectiveRoute.Proxy -> {
                if (route.node.protocol.isSocks) {
                    connectViaSocks5h(
                        proxyHost = route.node.host,
                        proxyPort = route.node.port,
                        username = route.node.username,
                        password = route.node.password,
                        targetHost = targetHost,
                        targetPort = targetPort,
                        timeoutMs = timeout
                    )
                } else {
                    // For HTTP/HTTPS proxies OkHttp's ProxySelector connects directly to the proxy host:port
                    if (ShieldSentinelIp.isSentinel(inetEndpoint.address)) {
                        super.connect(InetSocketAddress(targetHost, targetPort), timeout)
                    } else {
                        super.connect(inetEndpoint, timeout)
                    }
                }
            }
        }
    }

    private fun connectViaSocks5h(
        proxyHost: String,
        proxyPort: Int,
        username: String?,
        password: String?,
        targetHost: String,
        targetPort: Int,
        timeoutMs: Int
    ) {
        val effectiveTimeout = if (timeoutMs > 0) timeoutMs else 15_000
        super.connect(InetSocketAddress(proxyHost, proxyPort), effectiveTimeout)
        val previousSoTimeout = runCatching { soTimeout }.getOrDefault(0)
        soTimeout = effectiveTimeout
        try {
            val out = getOutputStream()
            val input = getInputStream()
            performSocks5Handshake(
                input = input,
                output = out,
                targetHost = targetHost,
                targetPort = targetPort,
                username = username,
                password = password
            )
        } catch (e: IOException) {
            runCatching { close() }
            throw e
        } finally {
            runCatching { soTimeout = previousSoTimeout }
        }
    }

    companion object {
        internal fun performSocks5Handshake(
            input: InputStream,
            output: OutputStream,
            targetHost: String,
            targetPort: Int,
            username: String?,
            password: String?
        ) {
            val hostBytes = targetHost.toByteArray(Charsets.UTF_8)
            if (hostBytes.isEmpty() || hostBytes.size > 255) {
                throw IOException("Invalid SOCKS5 target hostname length: ${hostBytes.size}")
            }
            val hasAuth = !username.isNullOrEmpty()

            // 1. Greeting: VER=0x05, NMETHODS, METHODS
            if (hasAuth) {
                output.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
            } else {
                output.write(byteArrayOf(0x05, 0x01, 0x00))
            }
            output.flush()

            val methodResp = readExact(input, 2)
            if (methodResp[0].toInt() != 0x05) {
                throw IOException("SOCKS5 invalid version in greeting: ${methodResp[0]}")
            }
            when (methodResp[1].toInt() and 0xFF) {
                0x00 -> Unit // No authentication required
                0x02 -> {
                    val user = username?.takeIf { it.isNotEmpty() }
                        ?: throw IOException("SOCKS5 proxy requires authentication")
                    val userBytes = user.toByteArray(Charsets.UTF_8)
                    val passBytes = password.orEmpty().toByteArray(Charsets.UTF_8)
                    if (userBytes.size > 255 || passBytes.size > 255) {
                        throw IOException("SOCKS5 credentials exceed 255-byte protocol limit")
                    }
                    val authPacket = ByteArray(3 + userBytes.size + passBytes.size)
                    authPacket[0] = 0x01 // Subnegotiation version
                    authPacket[1] = userBytes.size.toByte()
                    System.arraycopy(userBytes, 0, authPacket, 2, userBytes.size)
                    authPacket[2 + userBytes.size] = passBytes.size.toByte()
                    System.arraycopy(passBytes, 0, authPacket, 3 + userBytes.size, passBytes.size)
                    output.write(authPacket)
                    output.flush()

                    val authResp = readExact(input, 2)
                    if (authResp[1].toInt() != 0x00) {
                        throw IOException("SOCKS5 authentication rejected by proxy")
                    }
                }
                0xFF -> throw IOException("SOCKS5 proxy rejected all authentication methods")
                else -> throw IOException("SOCKS5 unsupported auth method: ${methodResp[1].toInt() and 0xFF}")
            }

            // 2. CONNECT Request using ATYP=0x03 (DOMAINNAME — guarantees remote DNS resolution)
            val req = ByteArray(7 + hostBytes.size)
            req[0] = 0x05 // VER
            req[1] = 0x01 // CMD = CONNECT
            req[2] = 0x00 // RSV
            req[3] = 0x03 // ATYP = DOMAINNAME
            req[4] = hostBytes.size.toByte()
            System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
            req[5 + hostBytes.size] = ((targetPort ushr 8) and 0xFF).toByte()
            req[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
            output.write(req)
            output.flush()

            // 3. CONNECT Reply
            val head = readExact(input, 4)
            if (head[0].toInt() != 0x05) {
                throw IOException("SOCKS5 invalid reply version: ${head[0]}")
            }
            val rep = head[1].toInt() and 0xFF
            if (rep != 0x00) {
                throw IOException("SOCKS5 connect failed (${describeReplyCode(rep)})")
            }
            when (head[3].toInt() and 0xFF) {
                0x01 -> readExact(input, 4 + 2) // IPv4 + port
                0x04 -> readExact(input, 16 + 2) // IPv6 + port
                0x03 -> {
                    val len = readExact(input, 1)[0].toInt() and 0xFF
                    readExact(input, len + 2)
                }
                else -> throw IOException("SOCKS5 unknown BND.ATYP: ${head[3].toInt() and 0xFF}")
            }
        }

        private fun readExact(input: InputStream, count: Int): ByteArray {
            val buf = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val read = input.read(buf, offset, count - offset)
                if (read < 0) throw EOFException("Unexpected EOF during SOCKS5 handshake")
                offset += read
            }
            return buf
        }

        private fun describeReplyCode(code: Int): String = when (code) {
            0x01 -> "general SOCKS server failure"
            0x02 -> "connection not allowed by ruleset"
            0x03 -> "network unreachable"
            0x04 -> "host unreachable"
            0x05 -> "connection refused"
            0x06 -> "TTL expired"
            0x07 -> "command not supported"
            0x08 -> "address type not supported"
            else -> "code 0x${code.toString(16)}"
        }
    }
}
