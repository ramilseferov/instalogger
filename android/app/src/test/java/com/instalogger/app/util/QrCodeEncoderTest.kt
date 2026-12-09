package com.instalogger.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeEncoderTest {

    @Test
    fun encodeInstagramProfileUrl_producesValidFinderAndTimingPatterns() {
        val url = "https://www.instagram.com/instagram/"
        val qr = QrCodeEncoder.encode(url)

        // 36 bytes at ECC Level M fits Version 3 (29x29)
        assertEquals(3, qr.version)
        assertEquals(29, qr.size)

        // Verify all 3 7x7 finder corners (outer ring dark, inner 3x3 dark, ring-1 light)
        val finderOrigins = listOf(0 to 0, (qr.size - 7) to 0, 0 to (qr.size - 7))
        for ((ox, oy) in finderOrigins) {
            for (dy in 0..6) {
                for (dx in 0..6) {
                    val onOuter = dx == 0 || dx == 6 || dy == 0 || dy == 6
                    val inCenter = dx in 2..4 && dy in 2..4
                    val expectedDark = onOuter || inCenter
                    assertEquals(
                        "Finder mismatch at (${ox + dx}, ${oy + dy})",
                        expectedDark,
                        qr.get(ox + dx, oy + dy)
                    )
                }
            }
        }

        // Verify timing patterns between finders
        for (i in 8 until qr.size - 8) {
            assertEquals("Horizontal timing at $i", i % 2 == 0, qr.get(i, 6))
            assertEquals("Vertical timing at $i", i % 2 == 0, qr.get(6, i))
        }

        // Verify dark module at (8, size - 8)
        assertTrue(qr.get(8, qr.size - 8))

        // Verify separators around top-left finder are light
        for (i in 0..7) {
            assertFalse(qr.get(7, i))
            assertFalse(qr.get(i, 7))
        }
    }

    @Test
    fun encodeLongUsernameUrl_scalesToVersion4() {
        val url = "https://www.instagram.com/very_long_username_for_testing_30/"
        val qr = QrCodeEncoder.encode(url)
        assertEquals(4, qr.version)
        assertEquals(33, qr.size)
        assertTrue(qr.get(8, qr.size - 8))
    }

    @Test
    fun encodeIsDeterministic() {
        val a = QrCodeEncoder.encode("https://www.instagram.com/baku_official/")
        val b = QrCodeEncoder.encode("https://www.instagram.com/baku_official/")
        assertEquals(a, b)
    }

    @Test
    fun encodeFormatInformationCopiesMatch() {
        val qr = QrCodeEncoder.encode("https://www.instagram.com/instalogger/")
        val n = qr.size

        // Copy 1 (bits 0..14 around top-left) vs Copy 2 (top-right row 8 + bottom-left col 8)
        val copy1 = BooleanArray(15)
        for (i in 0..5) copy1[i] = qr.get(8, i)
        copy1[6] = qr.get(8, 7)
        copy1[7] = qr.get(8, 8)
        copy1[8] = qr.get(7, 8)
        for (i in 9 until 15) copy1[i] = qr.get(14 - i, 8)

        val copy2 = BooleanArray(15)
        for (i in 0 until 8) copy2[i] = qr.get(n - 1 - i, 8)
        for (i in 8 until 15) copy2[i] = qr.get(8, n - 15 + i)

        for (i in 0 until 15) {
            assertEquals("Format bit $i mismatch", copy1[i], copy2[i])
        }
    }
}
