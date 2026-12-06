package com.instalogger.app.util

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class TimestampNormalizerTest {

    @Test
    fun toEpochMillis_convertsSecondsMillisAndMicroseconds() {
        // 2026-04-01 epoch seconds must NEVER remain ~1.77e9 ms (1970-01-21)
        val sec = 1_775_001_122L
        val ms = TimestampNormalizer.toEpochMillis(sec)
        assertEquals(1_775_001_122_000L, ms)
        assertEquals(2026, Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).year)

        // Already-milliseconds passes through unchanged
        assertEquals(1_775_001_122_000L, TimestampNormalizer.toEpochMillis(1_775_001_122_000L))

        // Microseconds (16 digits) divided down to milliseconds
        assertEquals(1_775_001_122_000L, TimestampNormalizer.toEpochMillis(1_775_001_122_000_000L))

        // Zero or negative uses fallback
        assertEquals(0L, TimestampNormalizer.toEpochMillis(0L, fallbackMs = 0L))
        assertEquals(1_775_000_000_000L, TimestampNormalizer.toEpochMillis(-5L, fallbackMs = 1_775_000_000_000L))
    }

    @Test
    fun parseStringToMillis_handlesNumericFloatAndIso8601() {
        assertEquals(1_775_001_122_000L, TimestampNormalizer.parseStringToMillis("1775001122"))
        assertEquals(1_775_001_122_000L, TimestampNormalizer.parseStringToMillis("1775001122.45"))
        assertEquals(1_775_001_122_000L, TimestampNormalizer.parseStringToMillis("1775001122000"))
        assertEquals(1_773_577_800_000L, TimestampNormalizer.parseStringToMillis("2026-03-15T12:30:00Z"))
        assertEquals(1_773_577_800_000L, TimestampNormalizer.parseStringToMillis("2026-03-15T14:30:00+02:00"))
        assertEquals(0L, TimestampNormalizer.parseStringToMillis("not_a_date", fallbackMs = 0L))
    }

    @Test
    fun extractTimestampMillis_readsFirstValidKeyAcrossFormats() {
        val obj = JsonParser.parseString(
            """{"taken_at": null, "createdAt": "2026-03-15T12:30:00Z", "timestamp": 1775001122}"""
        ).asJsonObject
        val extracted = TimestampNormalizer.extractTimestampMillis(obj, "taken_at", "createdAt", "timestamp")
        assertEquals(1_773_577_800_000L, extracted)
        assertTrue(extracted > 1_000_000_000_000L)
    }

    @Test
    fun toEpochSeconds_alwaysReturns10DigitSeconds() {
        assertEquals(1_775_001_122L, TimestampNormalizer.toEpochSeconds(1_775_001_122L))
        assertEquals(1_775_001_122L, TimestampNormalizer.toEpochSeconds(1_775_001_122_000L))
        assertEquals(1_775_001_122L, TimestampNormalizer.toEpochSeconds(1_775_001_122_000_000L))
    }
}
