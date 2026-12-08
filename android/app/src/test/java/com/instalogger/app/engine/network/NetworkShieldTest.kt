package com.instalogger.app.engine.network

import com.instalogger.app.engine.media.LogSanitizer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class NetworkShieldTest {

    @Test
    fun localNetworkBypass_identifiesLocalAndLanHosts() {
        assertTrue(LocalNetworkBypass.isLocalHost("127.0.0.1"))
        assertTrue(LocalNetworkBypass.isLocalHost("localhost"))
        assertTrue(LocalNetworkBypass.isLocalHost("::1"))
        assertTrue(LocalNetworkBypass.isLocalHost("10.0.2.2"))
        assertTrue(LocalNetworkBypass.isLocalHost("192.168.1.42"))
        assertTrue(LocalNetworkBypass.isLocalHost("172.16.0.5"))
        assertTrue(LocalNetworkBypass.isLocalHost("172.31.255.1"))
        assertTrue(LocalNetworkBypass.isLocalHost("termux.local"))

        assertFalse(LocalNetworkBypass.isLocalHost("www.instagram.com"))
        assertFalse(LocalNetworkBypass.isLocalHost("i.instagram.com"))
        assertFalse(LocalNetworkBypass.isLocalHost("172.32.0.1"))
        assertFalse(LocalNetworkBypass.isLocalHost("1.1.1.1"))
    }

    @Test
    fun proxyUriParser_parsesStandardAndShorthandFormats() {
        val socks = ProxyUriParser.parseSingle("socks5://alice:s3cr3t@10.20.30.40:1080")
        assertNotNull(socks)
        assertEquals(ProxyProtocol.SOCKS5, socks!!.protocol)
        assertEquals("10.20.30.40", socks.host)
        assertEquals(1080, socks.port)
        assertEquals("alice", socks.username)
        assertEquals("s3cr3t", socks.password)
        // Runtime URI always upgrades socks5 -> socks5h for remote DNS
        assertTrue(socks.toRuntimeUri().startsWith("socks5h://"))
        // Display URI never exposes credentials
        assertFalse(socks.toSafeDisplayUri().contains("s3cr3t"))
        assertFalse(socks.toSafeDisplayUri().contains("alice"))

        val shorthand = ProxyUriParser.parseSingle("203.0.113.5:8080:bob:hunter2")
        assertNotNull(shorthand)
        assertEquals(ProxyProtocol.HTTP, shorthand!!.protocol)
        assertEquals("203.0.113.5", shorthand.host)
        assertEquals(8080, shorthand.port)
        assertEquals("bob", shorthand.username)
        assertEquals("hunter2", shorthand.password)

        val invalid = ProxyUriParser.parseSingle("ftp://example.com:21")
        assertNull(invalid)
    }

    @Test
    fun proxyUriParser_bulkSkipsCommentsAndReportsErrors() {
        val raw = """
            # comment line
            socks5h://198.51.100.10:9050
            http://user:pass@198.51.100.11:3128
            not a valid proxy line
        """.trimIndent()

        val (nodes, errors) = ProxyUriParser.parseBulk(raw)
        assertEquals(2, nodes.size)
        assertEquals(1, errors.size)
        assertEquals(ProxyProtocol.SOCKS5H, nodes[0].protocol)
        assertEquals(ProxyProtocol.HTTP, nodes[1].protocol)
    }

    @Test
    fun shieldAwareDns_returnsSentinelForTorAndBlocksOnKillSwitch() {
        val torDns = ShieldAwareDns { EffectiveRoute.Tor("127.0.0.1", 9050, false) }
        val resolved = torDns.lookup("i.instagram.com")
        assertEquals(1, resolved.size)
        assertTrue(ShieldSentinelIp.isSentinel(resolved[0]))
        assertEquals("i.instagram.com", resolved[0].hostName)

        val blockedDns = ShieldAwareDns { EffectiveRoute.Blocked("Kill-Switch active") }
        var threw = false
        try {
            blockedDns.lookup("www.instagram.com")
        } catch (e: NetworkShieldBlockedException) {
            threw = true
        }
        assertTrue("Expected NetworkShieldBlockedException when Kill-Switch blocks route", threw)
    }

    @Test
    fun socks5hHandshake_sendsDomainAtypAndAuthWithoutLocalDns() {
        // Server responds: method=0x02 (user/pass), auth=0x00 (OK), connect reply=0x00 (OK, IPv4 0.0.0.0:0)
        val serverBytes = byteArrayOf(
            0x05, 0x02,
            0x01, 0x00,
            0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0
        )
        val input = ByteArrayInputStream(serverBytes)
        val output = ByteArrayOutputStream()

        Socks5hTunnelSocket.performSocks5Handshake(
            input = input,
            output = output,
            targetHost = "i.instagram.com",
            targetPort = 443,
            username = "usr",
            password = "pwd"
        )

        val sent = output.toByteArray()
        // Greeting: 0x05, 0x02, 0x00, 0x02
        assertArrayEquals(byteArrayOf(0x05, 0x02, 0x00, 0x02), sent.copyOfRange(0, 4))
        // Auth packet: 0x01, 3, "usr", 3, "pwd"
        assertEquals(0x01.toByte(), sent[4])
        assertEquals(3.toByte(), sent[5])
        // Connect request begins at offset 4 + (3 + 3 + 3) = 13: VER=0x05, CMD=0x01, RSV=0x00, ATYP=0x03 (DOMAINNAME)
        val connectOffset = 13
        assertEquals(0x05.toByte(), sent[connectOffset])
        assertEquals(0x01.toByte(), sent[connectOffset + 1])
        assertEquals(0x03.toByte(), sent[connectOffset + 3])
        assertEquals("i.instagram.com".length.toByte(), sent[connectOffset + 4])
    }

    @Test
    fun routingScope_defaultsMatchMediaDirectAndApiProxied() {
        val scope = NetworkRoutingScope()
        assertTrue(scope.appliesTo(TrafficCategory.INSTAGRAM_API))
        assertTrue(scope.appliesTo(TrafficCategory.WEBVIEW))
        assertFalse(scope.appliesTo(TrafficCategory.MEDIA_DOWNLOAD))
        assertFalse(scope.appliesTo(TrafficCategory.GATEWAY_AND_UPDATES))
        assertFalse(scope.appliesTo(TrafficCategory.DIRECT_LOCAL))
    }

    @Test
    fun logSanitizer_redactsProxyCredentials() {
        val raw = "Connecting via socks5h://secretUser:superSecret99@198.51.100.7:1080 failed"
        val clean = LogSanitizer.redact(raw)
        assertFalse(clean.contains("secretUser"))
        assertFalse(clean.contains("superSecret99"))
        assertTrue(clean.contains("socks5h://[REDACTED]@198.51.100.7:1080"))
    }

    @Test
    fun shieldRuntimeState_masksExitIpWhenEnabled() {
        val state = ShieldRuntimeState(
            config = NetworkShieldConfig(maskExitIp = true),
            exitIp = "185.220.101.42"
        )
        assertEquals("185.220.*.*", state.displayExitIp())
    }
}
