package com.instalogger.app.engine.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityIntegrityTest {

    @Test
    fun logSanitizer_redactsBearerCookiesAndQuerySecrets() {
        val raw = "Authorization: Bearer secretToken12345; sessionid=999999999; https://cdn.instagram.com/v?token=abc123&api_key=xyz987"
        val redacted = LogSanitizer.redact(raw)
        assertFalse(redacted.contains("secretToken12345"))
        assertFalse(redacted.contains("999999999"))
        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("xyz987"))
        assertTrue(redacted.contains("[REDACTED]"))
    }

    @Test
    fun mediaUrlGuard_allowsInstagramCdnAndRejectsInsecureOrUntrustedHosts() {
        assertTrue(MediaUrlGuard.isAllowedMediaUrl("https://scontent.cdninstagram.com/v/t51.2885-15/img.jpg"))
        assertTrue(MediaUrlGuard.isAllowedMediaUrl("https://instagram.fgye1-1.fna.fbcdn.net/v/video.mp4"))
        assertTrue(MediaUrlGuard.isAllowedMediaUrl("https://custom.relay.example/media/1.jpg", extraAllowedHost = "relay.example"))

        assertFalse(MediaUrlGuard.isAllowedMediaUrl("http://scontent.cdninstagram.com/img.jpg"))
        assertFalse(MediaUrlGuard.isAllowedMediaUrl("https://127.0.0.1/secret"))
        assertFalse(MediaUrlGuard.isAllowedMediaUrl("https://169.254.169.254/latest/meta-data/"))
        assertFalse(MediaUrlGuard.isAllowedMediaUrl("https://evil.example.com/payload.mp4"))
        assertFalse(MediaUrlGuard.isAllowedMediaUrl(""))
        assertFalse(MediaUrlGuard.isAllowedMediaUrl(null))

        assertTrue(MediaUrlGuard.isAllowedMediaUrl("http://127.0.0.1:3000/archives/img.jpg", allowLocalHost = true))
    }
}
