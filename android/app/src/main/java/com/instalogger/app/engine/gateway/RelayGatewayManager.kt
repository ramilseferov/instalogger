package com.instalogger.app.engine.gateway

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetAddress
import java.net.URI
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class GatewayRoutingMode(val key: String) {
    OFF("off"),
    FALLBACK("fallback"),
    PRIORITY("priority");

    companion object {
        fun fromKey(raw: String?): GatewayRoutingMode {
            val norm = raw?.trim()?.lowercase(Locale.ROOT) ?: return FALLBACK
            return entries.firstOrNull { it.key == norm } ?: FALLBACK
        }
    }
}

enum class GatewayQuotaPlan(
    val key: String,
    val label: String,
    val shortLabel: String,
    val monthlyLimit: Int,
    val minIntervalMs: Long,
    val maxRps: Int
) {
    FREE("free", "Free (1K / mo)", "1K", 1_000, 650L, 2),
    PRO("pro", "Pro (50K / mo)", "50K", 50_000, 250L, 5),
    ULTRA("ultra", "Ultra (250K / mo)", "250K", 250_000, 120L, 10),
    MEGA("mega", "Mega (1M / mo)", "1M", 1_000_000, 60L, 20);

    companion object {
        fun fromKey(raw: String?): GatewayQuotaPlan {
            val norm = raw?.trim()?.lowercase(Locale.ROOT) ?: return FREE
            return entries.firstOrNull { it.key == norm } ?: FREE
        }
    }
}

enum class GatewayFeature {
    STORIES_AND_HIGHLIGHTS,
    COMMENTS,
    PROFILES_AND_MEDIA,
    AUDIENCE
}

data class GatewayFeatureFlags(
    val storiesAndHighlights: Boolean = true,
    val comments: Boolean = true,
    val profilesAndMedia: Boolean = true,
    val audience: Boolean = true
) {
    fun isEnabled(feature: GatewayFeature): Boolean = when (feature) {
        GatewayFeature.STORIES_AND_HIGHLIGHTS -> storiesAndHighlights
        GatewayFeature.COMMENTS -> comments
        GatewayFeature.PROFILES_AND_MEDIA -> profilesAndMedia
        GatewayFeature.AUDIENCE -> audience
    }
}

data class RelayGatewayState(
    val hasKey: Boolean = false,
    val maskedKey: String = "",
    val mode: GatewayRoutingMode = GatewayRoutingMode.FALLBACK,
    val plan: GatewayQuotaPlan = GatewayQuotaPlan.FREE,
    val baseUrl: String = RelayGatewayManager.DEFAULT_BASE_URL,
    val monthlyUsed: Int = 0,
    val usageMonth: String = "",
    val features: GatewayFeatureFlags = GatewayFeatureFlags(),
    val lastStatus: String = "idle",
    val lastError: String? = null,
    val lastLatencyMs: Long = 0L,
    val lastCheckedAtMs: Long = 0L
) {
    val monthlyLimit: Int get() = plan.monthlyLimit
    val usageFraction: Float
        get() = if (monthlyLimit <= 0) 0f else (monthlyUsed.toFloat() / monthlyLimit.toFloat()).coerceIn(0f, 1f)
    val isQuotaExceeded: Boolean
        get() = monthlyLimit > 0 && monthlyUsed >= monthlyLimit
    val isOperational: Boolean
        get() = hasKey && mode != GatewayRoutingMode.OFF && !isQuotaExceeded
}

/**
 * Hardware-backed Android Keystore (AES-256-GCM) vault and configuration store
 * for the Cloud API Gateway. Never persists or logs raw API keys in plaintext.
 */
class RelayGatewayManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val stateLock = Any()

    @Volatile
    private var cachedSecretKey: SecretKey? = null

    @Volatile
    private var hasCachedKey: Boolean = false

    @Volatile
    private var cachedApiKey: String = ""

    private val _state = MutableStateFlow(loadStateLocked())
    val state: StateFlow<RelayGatewayState> = _state.asStateFlow()

    fun isOperational(feature: GatewayFeature? = null): Boolean {
        val current = ensureCurrentMonth(_state.value)
        if (!current.isOperational) return false
        return feature == null || current.features.isEnabled(feature)
    }

    fun shouldTryFirst(feature: GatewayFeature, hasSession: Boolean): Boolean {
        val current = ensureCurrentMonth(_state.value)
        if (!current.isOperational || !current.features.isEnabled(feature)) return false
        return when (current.mode) {
            GatewayRoutingMode.OFF -> false
            GatewayRoutingMode.PRIORITY -> true
            GatewayRoutingMode.FALLBACK -> !hasSession
        }
    }

    fun shouldTryAsFallback(feature: GatewayFeature): Boolean {
        val current = ensureCurrentMonth(_state.value)
        if (!current.isOperational || !current.features.isEnabled(feature)) return false
        return current.mode == GatewayRoutingMode.FALLBACK
    }

    fun getApiKey(): String {
        if (hasCachedKey) return cachedApiKey
        val stored = prefs.getString(KEY_API_SECRET, "") ?: ""
        if (stored.isBlank()) {
            cachedApiKey = ""
            hasCachedKey = true
            return ""
        }
        val decrypted = if (stored.startsWith(ENCRYPTED_PREFIX)) {
            decrypt(stored)
        } else {
            // Migrate any legacy value to encrypted form immediately
            val trimmed = stored.trim()
            if (trimmed.isNotEmpty()) {
                val enc = encrypt(trimmed)
                if (enc != null) {
                    prefs.edit().putString(KEY_API_SECRET, enc).apply()
                }
            }
            trimmed
        }
        cachedApiKey = decrypted
        hasCachedKey = true
        return decrypted
    }

    fun saveApiKey(rawKey: String): Boolean {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) {
            clearApiKey()
            return true
        }
        val encrypted = encrypt(trimmed) ?: return false
        synchronized(stateLock) {
            cachedApiKey = trimmed
            hasCachedKey = true
            val currentMode = GatewayRoutingMode.fromKey(prefs.getString(KEY_MODE, null))
            val nextMode = if (currentMode == GatewayRoutingMode.OFF) {
                GatewayRoutingMode.FALLBACK
            } else {
                currentMode
            }
            prefs.edit()
                .putString(KEY_API_SECRET, encrypted)
                .putString(KEY_MODE, nextMode.key)
                .apply()
            _state.value = loadStateLocked()
        }
        return true
    }

    fun clearApiKey() {
        synchronized(stateLock) {
            cachedApiKey = ""
            hasCachedKey = true
            prefs.edit()
                .remove(KEY_API_SECRET)
                .putString(KEY_LAST_STATUS, "idle")
                .remove(KEY_LAST_ERROR)
                .putLong(KEY_LAST_LATENCY, 0L)
                .apply()
            _state.value = loadStateLocked()
        }
    }

    fun setMode(mode: GatewayRoutingMode) {
        synchronized(stateLock) {
            prefs.edit().putString(KEY_MODE, mode.key).apply()
            _state.value = loadStateLocked()
        }
    }

    fun setPlan(plan: GatewayQuotaPlan) {
        synchronized(stateLock) {
            prefs.edit().putString(KEY_PLAN, plan.key).apply()
            _state.value = loadStateLocked()
        }
    }

    fun setBaseUrl(rawUrl: String): Result<String> {
        val candidate = rawUrl.trim().ifEmpty { DEFAULT_BASE_URL }.trimEnd('/')
        val validationError = validateBaseUrl(candidate)
        if (validationError != null) {
            return Result.failure(IllegalArgumentException(validationError))
        }
        synchronized(stateLock) {
            prefs.edit().putString(KEY_BASE_URL, candidate).apply()
            _state.value = loadStateLocked()
        }
        return Result.success(candidate)
    }

    fun updateFeatures(transform: (GatewayFeatureFlags) -> GatewayFeatureFlags) {
        synchronized(stateLock) {
            val next = transform(_state.value.features)
            prefs.edit()
                .putBoolean(KEY_FEAT_STORIES, next.storiesAndHighlights)
                .putBoolean(KEY_FEAT_COMMENTS, next.comments)
                .putBoolean(KEY_FEAT_PROFILES, next.profilesAndMedia)
                .putBoolean(KEY_FEAT_AUDIENCE, next.audience)
                .apply()
            _state.value = loadStateLocked()
        }
    }

    fun recordRequestUsage(status: String, latencyMs: Long = 0L, errorMessage: String? = null) {
        synchronized(stateLock) {
            val month = currentYearMonth()
            val storedMonth = prefs.getString(KEY_USAGE_MONTH, "") ?: ""
            val prevCount = if (storedMonth == month) prefs.getInt(KEY_USAGE_COUNT, 0) else 0
            val nextCount = prevCount + 1
            val editor = prefs.edit()
                .putString(KEY_USAGE_MONTH, month)
                .putInt(KEY_USAGE_COUNT, nextCount)
                .putString(KEY_LAST_STATUS, status)
                .putLong(KEY_LAST_LATENCY, latencyMs.coerceAtLeast(0L))
                .putLong(KEY_LAST_CHECKED_AT, System.currentTimeMillis())
            if (errorMessage.isNullOrBlank()) {
                editor.remove(KEY_LAST_ERROR)
            } else {
                editor.putString(KEY_LAST_ERROR, errorMessage.take(220))
            }
            editor.apply()
            _state.value = loadStateLocked()
        }
    }

    fun recordHealthOnly(status: String, latencyMs: Long = 0L, errorMessage: String? = null) {
        synchronized(stateLock) {
            val editor = prefs.edit()
                .putString(KEY_LAST_STATUS, status)
                .putLong(KEY_LAST_LATENCY, latencyMs.coerceAtLeast(0L))
                .putLong(KEY_LAST_CHECKED_AT, System.currentTimeMillis())
            if (errorMessage.isNullOrBlank()) {
                editor.remove(KEY_LAST_ERROR)
            } else {
                editor.putString(KEY_LAST_ERROR, errorMessage.take(220))
            }
            editor.apply()
            _state.value = loadStateLocked()
        }
    }

    fun resetMonthlyUsage() {
        synchronized(stateLock) {
            prefs.edit()
                .putString(KEY_USAGE_MONTH, currentYearMonth())
                .putInt(KEY_USAGE_COUNT, 0)
                .apply()
            _state.value = loadStateLocked()
        }
    }

    private fun ensureCurrentMonth(current: RelayGatewayState): RelayGatewayState {
        val month = currentYearMonth()
        if (current.usageMonth == month) return current
        synchronized(stateLock) {
            prefs.edit()
                .putString(KEY_USAGE_MONTH, month)
                .putInt(KEY_USAGE_COUNT, 0)
                .apply()
            val refreshed = loadStateLocked()
            _state.value = refreshed
            return refreshed
        }
    }

    private fun loadStateLocked(): RelayGatewayState {
        val rawKey = getApiKey()
        val hasKey = rawKey.isNotBlank()
        val storedMonth = prefs.getString(KEY_USAGE_MONTH, "") ?: ""
        val nowMonth = currentYearMonth()
        val used = if (storedMonth == nowMonth) prefs.getInt(KEY_USAGE_COUNT, 0).coerceAtLeast(0) else 0
        val savedUrl = prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL)?.trim()?.trimEnd('/')
        val validUrl = if (!savedUrl.isNullOrBlank() && validateBaseUrl(savedUrl) == null) {
            savedUrl
        } else {
            DEFAULT_BASE_URL
        }
        return RelayGatewayState(
            hasKey = hasKey,
            maskedKey = maskApiKey(rawKey),
            mode = GatewayRoutingMode.fromKey(prefs.getString(KEY_MODE, GatewayRoutingMode.FALLBACK.key)),
            plan = GatewayQuotaPlan.fromKey(prefs.getString(KEY_PLAN, GatewayQuotaPlan.FREE.key)),
            baseUrl = validUrl,
            monthlyUsed = used,
            usageMonth = nowMonth,
            features = GatewayFeatureFlags(
                storiesAndHighlights = prefs.getBoolean(KEY_FEAT_STORIES, true),
                comments = prefs.getBoolean(KEY_FEAT_COMMENTS, true),
                profilesAndMedia = prefs.getBoolean(KEY_FEAT_PROFILES, true),
                audience = prefs.getBoolean(KEY_FEAT_AUDIENCE, true)
            ),
            lastStatus = prefs.getString(KEY_LAST_STATUS, "idle") ?: "idle",
            lastError = prefs.getString(KEY_LAST_ERROR, null),
            lastLatencyMs = prefs.getLong(KEY_LAST_LATENCY, 0L),
            lastCheckedAtMs = prefs.getLong(KEY_LAST_CHECKED_AT, 0L)
        )
    }

    private fun getOrCreateKey(): SecretKey {
        cachedSecretKey?.let { return it }
        return synchronized(this) {
            cachedSecretKey?.let { return@synchronized it }
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (!keyStore.containsAlias(KEY_ALIAS)) {
                val keyGenerator = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES,
                    ANDROID_KEYSTORE
                )
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                keyGenerator.init(spec)
                keyGenerator.generateKey()
            }
            val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
            val resolved = entry?.secretKey ?: (keyStore.getKey(KEY_ALIAS, null) as SecretKey)
            cachedSecretKey = resolved
            resolved
        }
    }

    private fun encrypt(plaintext: String): String? {
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val cipherText = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val ivBase64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val ctBase64 = Base64.encodeToString(cipherText, Base64.NO_WRAP)
            "$ENCRYPTED_PREFIX$ivBase64:$ctBase64"
        } catch (_: Exception) {
            null
        }
    }

    private fun decrypt(encryptedWithPrefix: String): String {
        return try {
            val payload = encryptedWithPrefix.removePrefix(ENCRYPTED_PREFIX)
            val parts = payload.split(":", limit = 2)
            if (parts.size != 2) return ""
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val cipherText = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val spec = GCMParameterSpec(128, iv)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), spec)
            val plainBytes = cipher.doFinal(cipherText)
            String(plainBytes, Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://scraperapi.to/scrape/instagram-scraper"

        private const val PREFS_NAME = "instalogger_relay_gateway"
        private const val KEY_API_SECRET = "relay_key_enc"
        private const val KEY_MODE = "relay_mode"
        private const val KEY_PLAN = "relay_plan"
        private const val KEY_BASE_URL = "relay_base_url"
        private const val KEY_USAGE_MONTH = "relay_usage_month"
        private const val KEY_USAGE_COUNT = "relay_usage_count"
        private const val KEY_FEAT_STORIES = "relay_feat_stories"
        private const val KEY_FEAT_COMMENTS = "relay_feat_comments"
        private const val KEY_FEAT_PROFILES = "relay_feat_profiles"
        private const val KEY_FEAT_AUDIENCE = "relay_feat_audience"
        private const val KEY_LAST_STATUS = "relay_last_status"
        private const val KEY_LAST_ERROR = "relay_last_error"
        private const val KEY_LAST_LATENCY = "relay_last_latency"
        private const val KEY_LAST_CHECKED_AT = "relay_last_checked_at"

        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "instalogger_relay_gateway_aes"
        private const val ENCRYPTED_PREFIX = "enc:v1:"

        fun currentYearMonth(nowMs: Long = System.currentTimeMillis()): String {
            return SimpleDateFormat("yyyy-MM", Locale.US).format(Date(nowMs))
        }

        fun maskApiKey(rawKey: String?): String {
            val trimmed = rawKey?.trim().orEmpty()
            if (trimmed.isEmpty()) return ""
            if (trimmed.length <= 4) return "••••"
            return "••••" + trimmed.takeLast(4)
        }

        /**
         * Validates a Cloud API Gateway endpoint URL strictly against SSRF and plaintext transport.
         * Returns null when valid, or an error description when invalid.
         */
        fun validateBaseUrl(rawUrl: String?): String? {
            val trimmed = rawUrl?.trim().orEmpty()
            if (trimmed.isEmpty()) return "Endpoint URL cannot be empty"
            val uri = try {
                URI(trimmed)
            } catch (_: Exception) {
                return "Invalid endpoint URL format"
            }
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            if (scheme != "https") {
                return "Endpoint URL must use HTTPS"
            }
            if (!uri.userInfo.isNullOrBlank()) {
                return "Credentials in URL are not allowed"
            }
            val host = uri.host?.lowercase(Locale.ROOT)?.trim('[', ']') ?: return "Missing endpoint host"
            if (host.isEmpty() || !host.contains('.')) {
                return "Invalid public host"
            }
            if (isBlockedHost(host)) {
                return "Private or local network endpoints are not permitted"
            }
            return null
        }

        internal fun isBlockedHost(host: String): Boolean {
            val h = host.lowercase(Locale.ROOT).trim('[', ']')
            if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".internal")) {
                return true
            }
            if (h == "::1" || h == "0:0:0:0:0:0:0:1" || h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd")) {
                return true
            }
            // Numeric IPv4 checks
            val parts = h.split('.')
            if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
                val a = parts[0].toInt()
                val b = parts[1].toInt()
                if (a == 0 || a == 10 || a == 127) return true
                if (a == 169 && b == 254) return true
                if (a == 172 && b in 16..31) return true
                if (a == 192 && b == 168) return true
                if (a == 100 && b in 64..127) return true
                return false
            }
            // Also check numeric literal via InetAddress when possible without forcing DNS lookup on hostnames
            val isIpLiteral = h.contains(':') || h.all { it.isDigit() || it == '.' }
            if (isIpLiteral) {
                val addr = runCatching { InetAddress.getByName(h) }.getOrNull() ?: return true
                if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
                    addr.isSiteLocalAddress || addr.isMulticastAddress
                ) {
                    return true
                }
            }
            return false
        }
    }
}
