package com.instalogger.app.util

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import java.util.TimeZone

/**
 * Normalizes Instagram and Cloud API Gateway timestamps (Unix seconds, milliseconds,
 * microseconds, numeric strings, and ISO-8601 strings) into canonical epoch milliseconds.
 *
 * Prevents 1970-01-21 dates caused by treating Unix seconds (~1.77e9) as milliseconds.
 */
object TimestampNormalizer {

    // 2000-01-01T00:00:00Z
    const val MIN_VALID_EPOCH_SEC = 946_684_800L
    const val MIN_VALID_EPOCH_MS = 946_684_800_000L

    // Threshold separating epoch seconds from epoch milliseconds (year ~5138 in sec / ~1973 in ms)
    const val SEC_TO_MS_THRESHOLD = 100_000_000_000L

    // Threshold above which a value is microseconds (year ~5138 in ms)
    const val MS_TO_US_THRESHOLD = 100_000_000_000_000L

    private val ISO_FALLBACK_PATTERNS = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd HH:mm:ss"
    )

    fun isValidEpochMillis(ms: Long): Boolean =
        ms in MIN_VALID_EPOCH_MS..MS_TO_US_THRESHOLD

    fun toEpochMillis(raw: Long, fallbackMs: Long = 0L): Long {
        if (raw <= 0L) return fallbackMs
        return when {
            raw > MS_TO_US_THRESHOLD -> {
                val ms = raw / 1000L
                if (ms >= MIN_VALID_EPOCH_MS) ms else fallbackMs
            }
            raw >= SEC_TO_MS_THRESHOLD -> {
                if (raw >= MIN_VALID_EPOCH_MS) raw else fallbackMs
            }
            raw >= MIN_VALID_EPOCH_SEC -> raw * 1000L
            else -> fallbackMs
        }
    }

    fun toEpochSeconds(raw: Long, fallbackSec: Long = 0L): Long {
        val ms = toEpochMillis(raw, fallbackMs = if (fallbackSec > 0L) fallbackSec * 1000L else 0L)
        return if (ms > 0L) ms / 1000L else fallbackSec
    }

    fun parseStringToMillis(raw: String?, fallbackMs: Long = 0L): Long {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return fallbackMs

        // Numeric string (integer or float/scientific notation)
        trimmed.toLongOrNull()?.let { return toEpochMillis(it, fallbackMs) }
        trimmed.toDoubleOrNull()?.let { d ->
            if (d.isFinite() && d > 0.0) {
                return toEpochMillis(d.toLong(), fallbackMs)
            }
        }

        // ISO-8601 via java.time (API 26+)
        runCatching { Instant.parse(trimmed).toEpochMilli() }.getOrNull()?.let { ms ->
            if (isValidEpochMillis(ms)) return ms
        }
        runCatching { OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }.getOrNull()?.let { ms ->
            if (isValidEpochMillis(ms)) return ms
        }

        for (pattern in ISO_FALLBACK_PATTERNS) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(trimmed)?.time
            }.getOrNull()
            if (parsed != null && isValidEpochMillis(parsed)) return parsed
        }
        return fallbackMs
    }

    fun parseElementToMillis(element: JsonElement?, fallbackMs: Long = 0L): Long {
        if (element == null || element.isJsonNull || !element.isJsonPrimitive) return fallbackMs
        val prim = element.asJsonPrimitive
        if (prim.isNumber) {
            val longVal = runCatching { prim.asLong }.getOrNull()
            if (longVal != null && longVal > 0L) {
                return toEpochMillis(longVal, fallbackMs)
            }
            val dblVal = runCatching { prim.asDouble }.getOrNull()
            if (dblVal != null && dblVal.isFinite() && dblVal > 0.0) {
                return toEpochMillis(dblVal.toLong(), fallbackMs)
            }
            return fallbackMs
        }
        if (prim.isString) {
            return parseStringToMillis(prim.asString, fallbackMs)
        }
        return fallbackMs
    }

    fun extractTimestampMillis(
        obj: JsonObject?,
        vararg keys: String,
        fallbackMs: Long = 0L
    ): Long {
        if (obj == null) return fallbackMs
        for (key in keys) {
            val ms = parseElementToMillis(obj.get(key), fallbackMs = 0L)
            if (ms > 0L) return ms
        }
        return fallbackMs
    }
}
