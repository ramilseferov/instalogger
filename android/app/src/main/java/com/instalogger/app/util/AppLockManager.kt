package com.instalogger.app.util

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class AppLockManager private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences

    private val _isAppLocked = MutableStateFlow(false)
    val isAppLocked: StateFlow<Boolean> = _isAppLocked.asStateFlow()

    private val _isBiometricEnabled = MutableStateFlow(true)
    val isBiometricEnabled: StateFlow<Boolean> = _isBiometricEnabled.asStateFlow()

    private val _isSecureScreenEnabled = MutableStateFlow(true)
    val isSecureScreenEnabled: StateFlow<Boolean> = _isSecureScreenEnabled.asStateFlow()

    private val _autoLockTimeoutSeconds = MutableStateFlow(0)
    val autoLockTimeoutSeconds: StateFlow<Int> = _autoLockTimeoutSeconds.asStateFlow()

    private val _lockoutRemainingSeconds = MutableStateFlow(0)
    val lockoutRemainingSeconds: StateFlow<Int> = _lockoutRemainingSeconds.asStateFlow()

    private val _isCalculatorVaultEnabled = MutableStateFlow(false)
    val isCalculatorVaultEnabled: StateFlow<Boolean> = _isCalculatorVaultEnabled.asStateFlow()

    private val _isCalculatorVaultLocked = MutableStateFlow(false)
    val isCalculatorVaultLocked: StateFlow<Boolean> = _isCalculatorVaultLocked.asStateFlow()

    private val _isCalculatorAutoUnlock = MutableStateFlow(false)
    val isCalculatorAutoUnlock: StateFlow<Boolean> = _isCalculatorAutoUnlock.asStateFlow()

    private val _hasCalculatorPin = MutableStateFlow(false)
    val hasCalculatorPin: StateFlow<Boolean> = _hasCalculatorPin.asStateFlow()

    private var lastBackgroundTimestamp: Long = 0L
    private var lockoutJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    init {
        prefs = try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            EncryptedSharedPreferences.create(
                appContext,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            appContext.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
        }

        _isBiometricEnabled.value = prefs.getBoolean(KEY_BIOMETRIC_ENABLED, true)
        _isSecureScreenEnabled.value = prefs.getBoolean(KEY_SECURE_SCREEN, true)
        _autoLockTimeoutSeconds.value = prefs.getInt(KEY_AUTOLOCK_TIMEOUT, 0)
        _isCalculatorAutoUnlock.value = prefs.getBoolean(KEY_CALC_AUTO_UNLOCK, false)
        _hasCalculatorPin.value = !prefs.getString(KEY_CALC_PIN_HASH, null).isNullOrBlank()
        _isCalculatorVaultEnabled.value = prefs.getBoolean(KEY_CALC_VAULT_ENABLED, false) && _hasCalculatorPin.value

        if (_isCalculatorVaultEnabled.value) {
            _isCalculatorVaultLocked.value = true
        }
        if (isLockConfigured()) {
            _isAppLocked.value = true
        }

        checkActiveLockout()
    }

    fun isLockConfigured(): Boolean {
        val hash = prefs.getString(KEY_PIN_HASH, null)
        return !hash.isNullOrBlank()
    }

    fun setPin(pin: String) {
        val cleanPin = pin.trim()
        val combined = encodePinHash(cleanPin)

        prefs.edit()
            .putString(KEY_PIN_HASH, combined)
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL, 0L)
            .apply()

        _isAppLocked.value = false
        _lockoutRemainingSeconds.value = 0
    }

    fun disableLock() {
        prefs.edit()
            .remove(KEY_PIN_HASH)
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL, 0L)
            .apply()

        _isAppLocked.value = false
        _lockoutRemainingSeconds.value = 0
    }

    fun removeLock() = disableLock()

    fun verifyPin(pin: String): Boolean {
        val stored = prefs.getString(KEY_PIN_HASH, null) ?: return false
        return verifyStoredHash(pin.trim(), stored)
    }

    fun unlockWithPin(pin: String): Boolean {
        if (isLockedOut()) return false

        val stored = prefs.getString(KEY_PIN_HASH, null) ?: return true
        val trimmed = pin.trim()
        if (verifyStoredHash(trimmed, stored)) {
            if (!stored.startsWith(PBKDF2_PREFIX)) {
                prefs.edit().putString(KEY_PIN_HASH, encodePinHash(trimmed)).apply()
            }
            resetFailedAttempts()
            _isAppLocked.value = false
            return true
        } else {
            handleFailedAttempt()
            return false
        }
    }

    fun unlockBiometric() {
        if (!isLockedOut()) {
            resetFailedAttempts()
            _isAppLocked.value = false
        }
    }

    fun lockApp() {
        if (isLockConfigured()) {
            _isAppLocked.value = true
        }
    }

    fun isCalculatorPinConfigured(): Boolean {
        val hash = prefs.getString(KEY_CALC_PIN_HASH, null)
        return !hash.isNullOrBlank()
    }

    fun setCalculatorPin(pin: String) {
        val cleanPin = pin.filter { it.isDigit() }
        if (cleanPin.length < 4) return
        prefs.edit()
            .putString(KEY_CALC_PIN_HASH, encodePinHash(cleanPin))
            .putBoolean(KEY_CALC_VAULT_ENABLED, true)
            .apply()
        _hasCalculatorPin.value = true
        _isCalculatorVaultEnabled.value = true
        _isCalculatorVaultLocked.value = false
    }

    fun verifyCalculatorPin(input: String): Boolean {
        val stored = prefs.getString(KEY_CALC_PIN_HASH, null) ?: return false
        return verifyStoredHash(input.trim(), stored)
    }

    fun unlockCalculatorWithCode(input: String): Boolean {
        val trimmed = input.trim()
        val stored = prefs.getString(KEY_CALC_PIN_HASH, null) ?: return false
        if (!verifyStoredHash(trimmed, stored)) return false
        if (!stored.startsWith(PBKDF2_PREFIX)) {
            prefs.edit().putString(KEY_CALC_PIN_HASH, encodePinHash(trimmed)).apply()
        }
        _isCalculatorVaultLocked.value = false
        _isAppLocked.value = false
        return true
    }

    fun setCalculatorVaultEnabled(enabled: Boolean) {
        val effective = enabled && isCalculatorPinConfigured()
        _isCalculatorVaultEnabled.value = effective
        prefs.edit().putBoolean(KEY_CALC_VAULT_ENABLED, effective).apply()
        if (!effective) {
            _isCalculatorVaultLocked.value = false
        }
    }

    fun setCalculatorAutoUnlock(enabled: Boolean) {
        _isCalculatorAutoUnlock.value = enabled
        prefs.edit().putBoolean(KEY_CALC_AUTO_UNLOCK, enabled).apply()
    }

    fun lockCalculatorVaultNow() {
        if (_isCalculatorVaultEnabled.value && isCalculatorPinConfigured()) {
            _isCalculatorVaultLocked.value = true
        }
    }

    fun onAppBackgrounded() {
        lastBackgroundTimestamp = System.currentTimeMillis()
    }

    fun onAppForegrounded() {
        val timeout = _autoLockTimeoutSeconds.value
        val elapsedMillis = System.currentTimeMillis() - lastBackgroundTimestamp
        val shouldLockByTimeout = lastBackgroundTimestamp > 0L && (timeout == 0 || elapsedMillis >= (timeout * 1000L))

        if (_isCalculatorVaultEnabled.value && isCalculatorPinConfigured() && shouldLockByTimeout) {
            _isCalculatorVaultLocked.value = true
        }
        if (isLockConfigured() && shouldLockByTimeout) {
            _isAppLocked.value = true
        }
        checkActiveLockout()
    }

    fun setBiometricEnabled(enabled: Boolean) {
        _isBiometricEnabled.value = enabled
        prefs.edit().putBoolean(KEY_BIOMETRIC_ENABLED, enabled).apply()
    }

    fun setSecureScreenEnabled(enabled: Boolean) {
        _isSecureScreenEnabled.value = enabled
        prefs.edit().putBoolean(KEY_SECURE_SCREEN, enabled).apply()
    }

    fun setAutoLockTimeoutSeconds(seconds: Int) {
        _autoLockTimeoutSeconds.value = seconds
        prefs.edit().putInt(KEY_AUTOLOCK_TIMEOUT, seconds).apply()
    }

    fun setAutoLockTimeout(seconds: Int) {
        _autoLockTimeoutSeconds.value = seconds
        prefs.edit().putInt(KEY_AUTOLOCK_TIMEOUT, seconds).apply()
    }

    fun isLockedOut(): Boolean {
        val lockoutUntil = prefs.getLong(KEY_LOCKOUT_UNTIL, 0L)
        val now = System.currentTimeMillis()
        return lockoutUntil > now
    }

    private fun handleFailedAttempt() {
        val current = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
        val editor = prefs.edit().putInt(KEY_FAILED_ATTEMPTS, current)

        if (current >= MAX_FAILED_ATTEMPTS) {
            val lockoutUntil = System.currentTimeMillis() + (LOCKOUT_DURATION_SECONDS * 1000L)
            editor.putLong(KEY_LOCKOUT_UNTIL, lockoutUntil)
            startLockoutCountdown(LOCKOUT_DURATION_SECONDS)
        }
        editor.apply()
    }

    private fun resetFailedAttempts() {
        prefs.edit()
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL, 0L)
            .apply()
        _lockoutRemainingSeconds.value = 0
        lockoutJob?.cancel()
    }

    private fun checkActiveLockout() {
        val lockoutUntil = prefs.getLong(KEY_LOCKOUT_UNTIL, 0L)
        val now = System.currentTimeMillis()
        if (lockoutUntil > now) {
            val remainingSec = ((lockoutUntil - now) / 1000L).toInt().coerceAtLeast(1)
            startLockoutCountdown(remainingSec)
        } else {
            _lockoutRemainingSeconds.value = 0
        }
    }

    private fun startLockoutCountdown(seconds: Int) {
        lockoutJob?.cancel()
        lockoutJob = scope.launch {
            var rem = seconds
            while (rem > 0) {
                _lockoutRemainingSeconds.value = rem
                delay(1000L)
                rem--
            }
            _lockoutRemainingSeconds.value = 0
            prefs.edit().putInt(KEY_FAILED_ATTEMPTS, 0).apply()
        }
    }

    private fun generateSalt(): String {
        val random = SecureRandom()
        val salt = ByteArray(16)
        random.nextBytes(salt)
        return salt.joinToString("") { "%02x".format(it) }
    }

    private fun encodePinHash(pin: String): String {
        val salt = generateSalt()
        val derived = hashPinPbkdf2(pin, salt)
        return "$PBKDF2_PREFIX$salt:$derived"
    }

    private fun verifyStoredHash(pin: String, stored: String): Boolean {
        return try {
            if (stored.startsWith(PBKDF2_PREFIX)) {
                val rest = stored.removePrefix(PBKDF2_PREFIX)
                val parts = rest.split(":", limit = 2)
                if (parts.size != 2) return false
                val computed = hashPinPbkdf2(pin, parts[0])
                MessageDigest.isEqual(
                    computed.toByteArray(Charsets.UTF_8),
                    parts[1].toByteArray(Charsets.UTF_8)
                )
            } else {
                val parts = stored.split(":", limit = 2)
                if (parts.size != 2) return false
                val computed = hashPinLegacySha256(pin, parts[0])
                MessageDigest.isEqual(
                    computed.toByteArray(Charsets.UTF_8),
                    parts[1].toByteArray(Charsets.UTF_8)
                )
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun hashPinPbkdf2(pin: String, saltHex: String): String {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(
            pin.toCharArray(),
            saltHex.toByteArray(Charsets.UTF_8),
            PBKDF2_ITERATIONS,
            PBKDF2_KEY_BITS
        )
        val bytes = try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun hashPinLegacySha256(pin: String, salt: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val combined = "$salt:$pin"
        val bytes = md.digest(combined.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val PREFS_NAME = "instalogger_encrypted_security"
        private const val FALLBACK_PREFS_NAME = "instalogger_security_fallback"
        private const val PBKDF2_PREFIX = "pbkdf2:"
        private const val PBKDF2_ITERATIONS = 100_000
        private const val PBKDF2_KEY_BITS = 256

        private const val KEY_PIN_HASH = "sec_pin_hash"
        private const val KEY_BIOMETRIC_ENABLED = "sec_biometric_enabled"
        private const val KEY_SECURE_SCREEN = "sec_secure_screen"
        private const val KEY_AUTOLOCK_TIMEOUT = "sec_autolock_timeout"
        private const val KEY_FAILED_ATTEMPTS = "sec_failed_attempts"
        private const val KEY_LOCKOUT_UNTIL = "sec_lockout_until"
        private const val KEY_CALC_PIN_HASH = "sec_calc_pin_hash"
        private const val KEY_CALC_VAULT_ENABLED = "sec_calc_vault_enabled"
        private const val KEY_CALC_AUTO_UNLOCK = "sec_calc_auto_unlock"

        const val MAX_FAILED_ATTEMPTS = 5
        const val LOCKOUT_DURATION_SECONDS = 30

        @Volatile
        private var INSTANCE: AppLockManager? = null

        fun getInstance(context: Context): AppLockManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: AppLockManager(context).also { INSTANCE = it }
            }
        }
    }
}
