package com.instalogger.app.engine.gateway

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetAddress
import java.net.URI
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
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

enum class TargetGatewayPolicy(val key: String) {
    GLOBAL("GLOBAL"),
    FALLBACK("FALLBACK"),
    PRIORITY("PRIORITY"),
    OFF("OFF");

    companion object {
        fun fromKey(raw: String?): TargetGatewayPolicy {
            val norm = raw?.trim()?.uppercase(Locale.ROOT) ?: return GLOBAL
            return entries.firstOrNull { it.key == norm } ?: GLOBAL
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
    MEGA("mega", "Mega (1M / mo)", "1M", 1_000_000, 60L, 20),
    CUSTOM("custom", "Custom", "Custom", 0, 450L, 3);

    companion object {
        fun fromKey(raw: String?): GatewayQuotaPlan {
            val norm = raw?.trim()?.lowercase(Locale.ROOT) ?: return FREE
            return entries.firstOrNull { it.key == norm } ?: FREE
        }
    }
}

enum class GatewayProviderId(
    val key: String,
    val displayName: String,
    val defaultBaseUrl: String,
    val creditsUnit: String,
    val defaultFreeLimit: Int,
    val supportsZeroCreditSync: Boolean,
    val capabilities: Set<String>,
    val signupUrl: String = "",
    val docsUrl: String = ""
) {
    APISH(
        key = "apish",
        displayName = "API.SH",
        defaultBaseUrl = "https://api.api.sh",
        creditsUnit = "credits",
        defaultFreeLimit = 1_000,
        supportsZeroCreditSync = true,
        capabilities = setOf("profiles", "posts", "reels", "highlights", "highlight_items", "comments", "post_details"),
        signupUrl = "https://app.api.sh/signup",
        docsUrl = "https://api.sh/docs"
    ),
    EXTRACTO(
        key = "extracto",
        displayName = "Extracto",
        defaultBaseUrl = "https://extracto.cloud/api/v1",
        creditsUnit = "credits",
        defaultFreeLimit = 2_500,
        supportsZeroCreditSync = true,
        capabilities = setOf("stories", "profiles", "posts", "comments"),
        signupUrl = "https://extracto.cloud/api",
        docsUrl = "https://extracto.cloud/docs"
    ),
    HASDATA(
        key = "hasdata",
        displayName = "HasData",
        defaultBaseUrl = "https://api.hasdata.com",
        creditsUnit = "credits",
        defaultFreeLimit = 1_000,
        supportsZeroCreditSync = false,
        capabilities = setOf("comments", "profiles", "posts", "reels"),
        signupUrl = "https://app.hasdata.com/sign-up",
        docsUrl = "https://docs.hasdata.com/apis/instagram/comments"
    ),
    APIFY(
        key = "apify",
        displayName = "Apify",
        defaultBaseUrl = "https://api.apify.com/v2",
        creditsUnit = "usd_cents",
        defaultFreeLimit = 500,
        supportsZeroCreditSync = true,
        capabilities = setOf("profiles", "posts", "reels", "tagged_posts", "comments"),
        signupUrl = "https://console.apify.com/sign-up",
        docsUrl = "https://docs.apify.com/api"
    ),
    SCRAPERAPI(
        key = "scraperapi",
        displayName = "ScraperAPI",
        defaultBaseUrl = "https://scraperapi.to/scrape/instagram-scraper",
        creditsUnit = "calls",
        defaultFreeLimit = 1_000,
        supportsZeroCreditSync = false,
        capabilities = setOf("profiles", "posts", "reels", "stories", "highlights", "highlight_items", "comments", "tagged_posts", "audience", "post_details"),
        signupUrl = "https://scraperapi.to",
        docsUrl = "https://scraperapi.to"
    ),
    CUSTOM(
        key = "custom",
        displayName = "Custom",
        defaultBaseUrl = "",
        creditsUnit = "calls",
        defaultFreeLimit = 1_000,
        supportsZeroCreditSync = false,
        capabilities = setOf("profiles", "posts", "reels", "stories", "highlights", "highlight_items", "comments", "tagged_posts", "audience", "post_details"),
        signupUrl = "",
        docsUrl = ""
    );

    companion object {
        val CAPABILITY_ROUTING_ORDER: Map<String, List<GatewayProviderId>> = mapOf(
            "profiles" to listOf(APISH, SCRAPERAPI, CUSTOM, HASDATA, EXTRACTO, APIFY),
            "posts" to listOf(APISH, SCRAPERAPI, CUSTOM, HASDATA, EXTRACTO, APIFY),
            "reels" to listOf(APISH, SCRAPERAPI, CUSTOM, HASDATA, APIFY),
            "highlights" to listOf(APISH, SCRAPERAPI, CUSTOM),
            "highlight_items" to listOf(APISH, SCRAPERAPI, CUSTOM),
            "stories" to listOf(EXTRACTO, SCRAPERAPI, CUSTOM),
            "comments" to listOf(APISH, EXTRACTO, HASDATA, SCRAPERAPI, CUSTOM, APIFY),
            "tagged_posts" to listOf(SCRAPERAPI, CUSTOM, APIFY),
            "audience" to listOf(SCRAPERAPI, CUSTOM),
            "post_details" to listOf(APISH, SCRAPERAPI, CUSTOM)
        )

        fun fromKey(raw: String?): GatewayProviderId {
            val norm = raw?.trim()?.lowercase(Locale.ROOT) ?: return SCRAPERAPI
            return when (norm) {
                "apish", "api.sh", "api_sh" -> APISH
                "extracto", "extracto.cloud" -> EXTRACTO
                "hasdata", "hasdata.com" -> HASDATA
                "apify", "apify.com" -> APIFY
                "custom" -> CUSTOM
                else -> SCRAPERAPI
            }
        }

        fun detectFromApiKey(rawKey: String?): GatewayProviderId? {
            val clean = rawKey?.trim().orEmpty()
            return when {
                clean.startsWith("ash_live_") || clean.startsWith("ash_") -> APISH
                clean.startsWith("ext_") -> EXTRACTO
                clean.startsWith("apify_api_") -> APIFY
                else -> null
            }
        }
    }
}

enum class GatewayKeyStatus(val key: String) {
    ACTIVE("active"),
    QUOTA_EXCEEDED("quota_exceeded"),
    INVALID_KEY("invalid_key"),
    PAUSED("paused");

    companion object {
        fun fromKey(raw: String?): GatewayKeyStatus {
            val norm = raw?.trim()?.lowercase(Locale.ROOT) ?: return ACTIVE
            return entries.firstOrNull { it.key == norm } ?: ACTIVE
        }
    }
}

data class GatewayKeySlot(
    val id: String,
    val label: String,
    val maskedKey: String,
    val provider: GatewayProviderId = GatewayProviderId.SCRAPERAPI,
    val baseUrl: String? = null,
    val plan: GatewayQuotaPlan = GatewayQuotaPlan.FREE,
    val creditsUnit: String = provider.creditsUnit,
    val monthlyLimitOverride: Int = 0,
    val monthlyUsed: Int = 0,
    val usageMonth: String = "",
    val dailyLimit: Int = 0, // 0 = unlimited per-key daily cap
    val todayUsed: Int = 0,
    val usageDate: String = "",
    val status: GatewayKeyStatus = GatewayKeyStatus.ACTIVE,
    val cooldownUntilMs: Long = 0L,
    val lastError: String? = null,
    val lastLatencyMs: Long = 0L,
    val lastUsedAtMs: Long = 0L,
    val remoteRemaining: Int? = null,
    val remoteSyncedAtMs: Long = 0L,
    val priority: Int = 0
) {
    val monthlyLimit: Int
        get() = when {
            monthlyLimitOverride > 0 -> monthlyLimitOverride
            plan == GatewayQuotaPlan.FREE || plan == GatewayQuotaPlan.CUSTOM -> provider.defaultFreeLimit
            else -> plan.monthlyLimit
        }
    val capabilities: Set<String> get() = provider.capabilities
    fun supports(capability: String): Boolean = provider.capabilities.contains(capability)

    val remainingCredits: Int
        get() = remoteRemaining?.coerceAtLeast(0) ?: (monthlyLimit - monthlyUsed).coerceAtLeast(0)

    val usageFraction: Float
        get() = if (monthlyLimit <= 0) 0f else (monthlyUsed.toFloat() / monthlyLimit.toFloat()).coerceIn(0f, 1f)
    val dailyUsageFraction: Float
        get() = if (dailyLimit <= 0) 0f else (todayUsed.toFloat() / dailyLimit.toFloat()).coerceIn(0f, 1f)
    val isDailyLimitReached: Boolean
        get() = dailyLimit > 0 && todayUsed >= dailyLimit
    val isQuotaReached: Boolean
        get() = status == GatewayKeyStatus.QUOTA_EXCEEDED ||
            (remoteRemaining != null && remoteRemaining <= 0) ||
            (monthlyLimit > 0 && monthlyUsed >= monthlyLimit)

    fun isInCooldown(nowMs: Long = System.currentTimeMillis()): Boolean = cooldownUntilMs > nowMs

    fun isUsable(nowMs: Long = System.currentTimeMillis()): Boolean =
        status == GatewayKeyStatus.ACTIVE && !isQuotaReached && !isDailyLimitReached && !isInCooldown(nowMs)
}

enum class GatewayFeature {
    PROFILES,
    POSTS,
    STORIES,
    HIGHLIGHTS,
    STORIES_AND_HIGHLIGHTS,
    COMMENTS,
    PROFILES_AND_MEDIA,
    AUDIENCE
}

data class GatewayFeatureFlags(
    val profiles: Boolean = true,
    val posts: Boolean = true,
    val stories: Boolean = true,
    val highlights: Boolean = true,
    val comments: Boolean = true,
    val audience: Boolean = false
) {
    val storiesAndHighlights: Boolean get() = stories || highlights
    val profilesAndMedia: Boolean get() = profiles || posts

    fun isEnabled(feature: GatewayFeature): Boolean = when (feature) {
        GatewayFeature.PROFILES -> profiles
        GatewayFeature.POSTS -> posts
        GatewayFeature.STORIES -> stories
        GatewayFeature.HIGHLIGHTS -> highlights
        GatewayFeature.STORIES_AND_HIGHLIGHTS -> stories || highlights
        GatewayFeature.COMMENTS -> comments
        GatewayFeature.PROFILES_AND_MEDIA -> profiles || posts
        GatewayFeature.AUDIENCE -> audience
    }
}

data class RelayGatewayState(
    val keys: List<GatewayKeySlot> = emptyList(),
    val hasKey: Boolean = false,
    val maskedKey: String = "",
    val mode: GatewayRoutingMode = GatewayRoutingMode.FALLBACK,
    val plan: GatewayQuotaPlan = GatewayQuotaPlan.FREE,
    val baseUrl: String = "",
    val monthlyUsed: Int = 0,
    val usageMonth: String = "",
    val todayUsed: Int = 0,
    val usageDate: String = "",
    val dailyLimit: Int = 0, // 0 = unlimited (monthly cap only)
    val endpointUsage: Map<String, Int> = emptyMap(),
    val features: GatewayFeatureFlags = GatewayFeatureFlags(),
    val lastStatus: String = "idle",
    val lastError: String? = null,
    val lastLatencyMs: Long = 0L,
    val lastCheckedAtMs: Long = 0L
) {
    val activeKeyCount: Int
        get() = keys.count { it.status == GatewayKeyStatus.ACTIVE && !it.isQuotaReached && !it.isDailyLimitReached }
    val exhaustedKeyCount: Int
        get() = keys.count { it.isQuotaReached }
    val dailyLimitedKeyCount: Int
        get() = keys.count { it.status == GatewayKeyStatus.ACTIVE && !it.isQuotaReached && it.isDailyLimitReached }
    val invalidKeyCount: Int
        get() = keys.count { it.status == GatewayKeyStatus.INVALID_KEY }
    val pausedKeyCount: Int
        get() = keys.count { it.status == GatewayKeyStatus.PAUSED }
    val hasActiveKey: Boolean
        get() = activeKeyCount > 0

    val monthlyLimit: Int
        get() = if (keys.isNotEmpty()) {
            keys.filter { it.status != GatewayKeyStatus.INVALID_KEY && it.status != GatewayKeyStatus.PAUSED }
                .sumOf { it.monthlyLimit }
                .takeIf { it > 0 } ?: keys.sumOf { it.monthlyLimit }
        } else {
            plan.monthlyLimit
        }

    val usageFraction: Float
        get() = if (monthlyLimit <= 0) 0f else (monthlyUsed.toFloat() / monthlyLimit.toFloat()).coerceIn(0f, 1f)
    val isDailyQuotaExceeded: Boolean
        get() = dailyLimit > 0 && todayUsed >= dailyLimit
    val isQuotaExceeded: Boolean
        get() = isDailyQuotaExceeded || (hasKey && activeKeyCount == 0 && (exhaustedKeyCount > 0 || dailyLimitedKeyCount > 0))
    val isOperational: Boolean
        get() = hasKey && activeKeyCount > 0 && mode != GatewayRoutingMode.OFF && !isDailyQuotaExceeded

    val supportsZeroCreditSyncCount: Int
        get() = keys.count { it.provider.supportsZeroCreditSync }

    fun capabilityCoverage(): Map<String, List<GatewayProviderId>> {
        val active = keys.filter { it.status == GatewayKeyStatus.ACTIVE && !it.isQuotaReached && !it.isDailyLimitReached }
        return GatewayProviderId.CAPABILITY_ROUTING_ORDER.mapValues { (cap, order) ->
            val matched = active.filter { it.supports(cap) }.map { it.provider }.toSet()
            order.filter { it in matched }
        }
    }

    fun hasActiveKeyFor(feature: GatewayFeature): Boolean {
        val required = RelayGatewayManager.capabilitiesForFeature(feature)
        return keys.any { slot ->
            slot.status == GatewayKeyStatus.ACTIVE &&
                !slot.isQuotaReached &&
                !slot.isDailyLimitReached &&
                required.any { cap -> slot.supports(cap) }
        }
    }
}

/**
 * Hardware-backed Android Keystore (AES-256-GCM) multi-key vault and configuration store
 * for the Cloud API Gateway. Supports 1..N API keys with automatic quota deactivation and
 * seamless rotation. Never persists or logs raw API keys in plaintext.
 */
class RelayGatewayManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val gson = Gson()
    private val stateLock = Any()

    @Volatile
    private var cachedSecretKey: SecretKey? = null

    @Volatile
    private var cachedKeySecrets: MutableMap<String, String>? = null

    private val _state = MutableStateFlow(loadStateLocked())
    val state: StateFlow<RelayGatewayState> = _state.asStateFlow()

    fun isExplicitlyDisabled(profilePolicy: String? = null): Boolean =
        isExplicitlyDisabledForState(ensureCurrentPeriod(_state.value), profilePolicy)

    fun resolveEffectiveMode(profilePolicy: String? = null): GatewayRoutingMode =
        resolveEffectiveModeForState(ensureCurrentPeriod(_state.value), profilePolicy)

    fun isOperational(feature: GatewayFeature? = null, profilePolicy: String? = null): Boolean {
        val current = ensureCurrentPeriod(_state.value)
        val effectiveMode = resolveEffectiveMode(profilePolicy)
        if (effectiveMode == GatewayRoutingMode.OFF) return false
        if (feature == null) return true
        return current.features.isEnabled(feature) && current.hasActiveKeyFor(feature)
    }

    /**
     * Determines whether Cloud API Gateway should run BEFORE direct/native tiers.
     * - PRIORITY mode: always true for enabled features with a capable active key.
     * - FALLBACK mode:
     *   - With a session: always tries direct authenticated tiers first.
     *   - Without a session: stories, highlights, and comments strictly require login on Instagram's
     *     native endpoints (where unauthenticated WebView/SSR fails or returns incomplete stubs),
     *     so gateway-first is used automatically when an active capable key exists. Profiles & posts
     *     still try fast zero-login SSR first and fall back to gateway on miss/block.
     */
    fun shouldTryFirst(
        feature: GatewayFeature,
        hasSession: Boolean,
        profilePolicy: String? = null
    ): Boolean {
        val current = ensureCurrentPeriod(_state.value)
        if (!current.hasActiveKey || current.isDailyQuotaExceeded || !current.features.isEnabled(feature)) {
            return false
        }
        if (!current.hasActiveKeyFor(feature)) {
            return false
        }
        val effectiveMode = resolveEffectiveMode(profilePolicy)
        if (effectiveMode == GatewayRoutingMode.PRIORITY) return true
        if (effectiveMode == GatewayRoutingMode.FALLBACK && !hasSession) {
            return feature == GatewayFeature.STORIES ||
                feature == GatewayFeature.HIGHLIGHTS ||
                feature == GatewayFeature.STORIES_AND_HIGHLIGHTS ||
                feature == GatewayFeature.COMMENTS
        }
        return false
    }

    fun shouldTryAsFallback(
        feature: GatewayFeature,
        profilePolicy: String? = null
    ): Boolean {
        val current = ensureCurrentPeriod(_state.value)
        if (!current.hasActiveKey || current.isDailyQuotaExceeded || !current.features.isEnabled(feature)) {
            return false
        }
        if (!current.hasActiveKeyFor(feature)) {
            return false
        }
        val effectiveMode = resolveEffectiveMode(profilePolicy)
        return effectiveMode == GatewayRoutingMode.FALLBACK
    }

    fun explainDecision(feature: GatewayFeature, profilePolicy: String? = null): String =
        explainDecisionForState(ensureCurrentPeriod(_state.value), feature, profilePolicy)

    /**
     * Backward-compatible accessor returning the first active key (or first key if none active).
     */
    fun getApiKey(): String {
        val candidates = selectCandidateKeys(includeInactiveFallback = true)
        return candidates.firstOrNull()?.second.orEmpty()
    }

    /**
     * Returns ordered candidate (slot, rawKey) pairs ready to execute a request right now.
     * Supports capability-aware routing with manual priority override and least-usage tie breaking.
     */
    fun selectCandidateKeys(
        preferredKeyId: String? = null,
        includeInactiveFallback: Boolean = false,
        capability: String? = null
    ): List<Pair<GatewayKeySlot, String>> {
        val current = ensureCurrentPeriod(_state.value)
        val nowMs = System.currentTimeMillis()
        synchronized(stateLock) {
            val secrets = loadSecretsLocked()
            val slots = current.keys
            if (preferredKeyId != null) {
                val match = slots.firstOrNull { it.id == preferredKeyId }
                val raw = match?.let { secrets[it.id] }.orEmpty()
                val capOk = capability == null || match?.supports(capability) == true
                return if (match != null && raw.isNotBlank() && capOk) listOf(match to raw) else emptyList()
            }
            val usable = slots.mapNotNull { slot ->
                val raw = secrets[slot.id]?.trim().orEmpty()
                val capOk = capability == null || slot.supports(capability)
                if (raw.isNotBlank() && slot.isUsable(nowMs) && capOk) slot to raw else null
            }
            val order = capability?.let { GatewayProviderId.CAPABILITY_ROUTING_ORDER[it] }.orEmpty()
            val sortedUsable = usable.sortedWith(
                compareBy<Pair<GatewayKeySlot, String>>(
                    { if (it.first.priority > 0) 0 else 1 },
                    { -it.first.priority },
                    {
                        val idx = order.indexOf(it.first.provider)
                        if (idx >= 0) idx else 99
                    },
                    { it.first.usageFraction },
                    { it.first.monthlyUsed }
                )
            )
            if (sortedUsable.isNotEmpty() || !includeInactiveFallback) return sortedUsable
            return slots.mapNotNull { slot ->
                val raw = secrets[slot.id]?.trim().orEmpty()
                val capOk = capability == null || slot.supports(capability)
                if (raw.isNotBlank() && capOk) slot to raw else null
            }
        }
    }

    fun addApiKey(
        rawKey: String,
        label: String = "",
        plan: GatewayQuotaPlan = _state.value.plan,
        provider: GatewayProviderId? = null,
        baseUrl: String? = null,
        priority: Int = 0,
        monthlyLimitOverride: Int = 0,
        dailyLimit: Int = 0
    ): Result<GatewayKeySlot> {
        val trimmed = rawKey.trim()
        if (trimmed.length < 8) {
            return Result.failure(IllegalArgumentException("API key is too short"))
        }
        val cleanBaseUrl = baseUrl?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
        if (cleanBaseUrl != null) {
            val err = validateBaseUrl(cleanBaseUrl)
            if (err != null) return Result.failure(IllegalArgumentException(err))
        }
        val resolvedProvider = provider ?: GatewayProviderId.detectFromApiKey(trimmed) ?: GatewayProviderId.SCRAPERAPI
        val cleanOverride = monthlyLimitOverride.coerceIn(0, 10_000_000)
        val cleanDailyLimit = dailyLimit.coerceIn(0, 1_000_000)
        val resolvedPlan = when {
            cleanOverride > 0 && plan == GatewayQuotaPlan.FREE && cleanOverride != resolvedProvider.defaultFreeLimit ->
                GatewayQuotaPlan.CUSTOM
            else -> plan
        }
        synchronized(stateLock) {
            val secrets = loadSecretsLocked()
            if (secrets.values.any { it == trimmed }) {
                return Result.failure(IllegalArgumentException("This API key is already in your pool"))
            }
            val currentSlots = loadSlotsMetaLocked(currentYearMonth(), currentYearMonthDay()).toMutableList()
            if (currentSlots.size >= MAX_KEYS) {
                return Result.failure(IllegalArgumentException("Maximum of $MAX_KEYS API keys supported"))
            }
            val slotId = "k_${UUID.randomUUID().toString().replace("-", "").take(10)}"
            val cleanLabel = label.trim().ifBlank { "${resolvedProvider.displayName} #${currentSlots.size + 1}" }.take(32)
            val slot = GatewayKeySlot(
                id = slotId,
                label = cleanLabel,
                maskedKey = maskApiKey(trimmed),
                provider = resolvedProvider,
                baseUrl = cleanBaseUrl,
                plan = resolvedPlan,
                creditsUnit = resolvedProvider.creditsUnit,
                monthlyLimitOverride = cleanOverride,
                monthlyUsed = 0,
                usageMonth = currentYearMonth(),
                dailyLimit = cleanDailyLimit,
                todayUsed = 0,
                usageDate = currentYearMonthDay(),
                status = GatewayKeyStatus.ACTIVE,
                priority = priority.coerceIn(0, 100)
            )
            secrets[slotId] = trimmed
            currentSlots.add(slot)
            if (!saveSecretsLocked(secrets)) {
                secrets.remove(slotId)
                return Result.failure(IllegalStateException("Hardware encryption failed while saving key"))
            }
            val currentMode = GatewayRoutingMode.fromKey(prefs.getString(KEY_MODE, null))
            val nextMode = if (currentMode == GatewayRoutingMode.OFF) GatewayRoutingMode.FALLBACK else currentMode
            prefs.edit()
                .putString(KEY_POOL_META_JSON, serializeSlots(currentSlots))
                .putString(KEY_MODE, nextMode.key)
                .remove(KEY_API_SECRET)
                .apply()
            _state.value = loadStateLocked()
            return Result.success(slot)
        }
    }

    fun removeApiKey(keyId: String) {
        synchronized(stateLock) {
            val secrets = loadSecretsLocked()
            secrets.remove(keyId)
            val updatedSlots = loadSlotsMetaLocked(currentYearMonth(), currentYearMonthDay())
                .filterNot { it.id == keyId }
            saveSecretsLocked(secrets)
            val editor = prefs.edit()
                .putString(KEY_POOL_META_JSON, serializeSlots(updatedSlots))
                .remove(KEY_API_SECRET)
            if (updatedSlots.isEmpty()) {
                editor.putString(KEY_LAST_STATUS, "idle")
                    .remove(KEY_LAST_ERROR)
                    .putLong(KEY_LAST_LATENCY, 0L)
            }
            editor.apply()
            _state.value = loadStateLocked()
        }
    }

    fun toggleKeyPaused(keyId: String, paused: Boolean) {
        synchronized(stateLock) {
            val slots = loadSlotsMetaLocked(currentYearMonth(), currentYearMonthDay()).map { slot ->
                if (slot.id != keyId) slot
                else {
                    val nextStatus = when {
                        paused -> GatewayKeyStatus.PAUSED
                        slot.monthlyLimit > 0 && slot.monthlyUsed >= slot.monthlyLimit -> GatewayKeyStatus.QUOTA_EXCEEDED
                        else -> GatewayKeyStatus.ACTIVE
                    }
                    slot.copy(
                        status = nextStatus,
                        cooldownUntilMs = if (!paused) 0L else slot.cooldownUntilMs
                    )
                }
            }
            prefs.edit().putString(KEY_POOL_META_JSON, serializeSlots(slots)).apply()
            _state.value = loadStateLocked()
        }
    }

    fun updateKeyMeta(
        keyId: String,
        label: String,
        plan: GatewayQuotaPlan,
        monthlyLimitOverride: Int? = null,
        priority: Int? = null,
        dailyLimit: Int? = null,
        provider: GatewayProviderId? = null,
        baseUrl: String? = null,
        clearBaseUrl: Boolean = false
    ): Result<Unit> {
        val cleanCustomUrl = if (clearBaseUrl) {
            null
        } else if (baseUrl != null) {
            val trimmed = baseUrl.trim().trimEnd('/')
            if (trimmed.isEmpty()) {
                null
            } else {
                val err = validateBaseUrl(trimmed)
                if (err != null) return Result.failure(IllegalArgumentException(err))
                trimmed
            }
        } else {
            null
        }
        synchronized(stateLock) {
            val slots = loadSlotsMetaLocked(currentYearMonth(), currentYearMonthDay()).map { slot ->
                if (slot.id != keyId) slot
                else {
                    val cleanLabel = label.trim().ifBlank { slot.label }.take(32)
                    val nextProvider = provider ?: slot.provider
                    val providerChanged = nextProvider != slot.provider
                    val nextBaseUrl = when {
                        clearBaseUrl -> null
                        baseUrl != null -> cleanCustomUrl
                        providerChanged && nextProvider != GatewayProviderId.CUSTOM && nextProvider != GatewayProviderId.SCRAPERAPI -> null
                        else -> slot.baseUrl
                    }
                    val nextOverride = monthlyLimitOverride?.coerceIn(0, 10_000_000) ?: slot.monthlyLimitOverride
                    val nextDailyLimit = dailyLimit?.coerceIn(0, 1_000_000) ?: slot.dailyLimit
                    val effectiveLimit = when {
                        nextOverride > 0 -> nextOverride
                        plan == GatewayQuotaPlan.FREE || plan == GatewayQuotaPlan.CUSTOM -> nextProvider.defaultFreeLimit
                        else -> plan.monthlyLimit
                    }
                    val nextStatus = when {
                        slot.status == GatewayKeyStatus.PAUSED -> GatewayKeyStatus.PAUSED
                        slot.status == GatewayKeyStatus.INVALID_KEY && !providerChanged -> GatewayKeyStatus.INVALID_KEY
                        effectiveLimit > 0 && slot.monthlyUsed >= effectiveLimit -> GatewayKeyStatus.QUOTA_EXCEEDED
                        else -> GatewayKeyStatus.ACTIVE
                    }
                    val limitIncreased = effectiveLimit > slot.monthlyLimit
                    slot.copy(
                        label = cleanLabel,
                        provider = nextProvider,
                        baseUrl = nextBaseUrl,
                        creditsUnit = if (providerChanged) nextProvider.creditsUnit else slot.creditsUnit,
                        plan = plan,
                        monthlyLimitOverride = nextOverride,
                        dailyLimit = nextDailyLimit,
                        priority = priority?.coerceIn(0, 100) ?: slot.priority,
                        status = nextStatus,
                        cooldownUntilMs = if (nextStatus == GatewayKeyStatus.ACTIVE && (limitIncreased || providerChanged)) 0L else slot.cooldownUntilMs,
                        lastError = if (nextStatus == GatewayKeyStatus.ACTIVE && (limitIncreased || providerChanged)) null else slot.lastError,
                        remoteRemaining = if (providerChanged || (monthlyLimitOverride != null && monthlyLimitOverride != slot.monthlyLimitOverride)) null else slot.remoteRemaining
                    )
                }
            }
            prefs.edit().putString(KEY_POOL_META_JSON, serializeSlots(slots)).apply()
            _state.value = loadStateLocked()
        }
        return Result.success(Unit)
    }

    fun resetKeyUsage(keyId: String) {
        synchronized(stateLock) {
            val month = currentYearMonth()
            val today = currentYearMonthDay()
            val slots = loadSlotsMetaLocked(month, today).map { slot ->
                if (slot.id != keyId) slot
                else slot.copy(
                    monthlyUsed = 0,
                    usageMonth = month,
                    todayUsed = 0,
                    usageDate = today,
                    status = if (slot.status == GatewayKeyStatus.PAUSED) GatewayKeyStatus.PAUSED else GatewayKeyStatus.ACTIVE,
                    cooldownUntilMs = 0L,
                    lastError = null
                )
            }
            prefs.edit()
                .putString(KEY_POOL_META_JSON, serializeSlots(slots))
                .apply()
            _state.value = loadStateLocked()
        }
    }

    /**
     * Backward-compatible single-key save: adds to pool if new, or replaces first slot if empty.
     */
    fun saveApiKey(rawKey: String): Boolean {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) {
            clearApiKey()
            return true
        }
        val res = addApiKey(trimmed)
        return res.isSuccess
    }

    fun clearApiKey() {
        synchronized(stateLock) {
            cachedKeySecrets = linkedMapOf()
            prefs.edit()
                .remove(KEY_API_SECRET)
                .remove(KEY_POOL_SECRETS_ENC)
                .remove(KEY_POOL_META_JSON)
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
        val candidate = rawUrl.trim().trimEnd('/')
        if (candidate.isEmpty()) {
            synchronized(stateLock) {
                prefs.edit().remove(KEY_BASE_URL).apply()
                _state.value = loadStateLocked()
            }
            return Result.success("")
        }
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

    fun setDailyLimit(limit: Int) {
        synchronized(stateLock) {
            prefs.edit().putInt(KEY_DAILY_LIMIT, limit.coerceIn(0, 100_000)).apply()
            _state.value = loadStateLocked()
        }
    }

    fun updateFeatures(transform: (GatewayFeatureFlags) -> GatewayFeatureFlags) {
        synchronized(stateLock) {
            val next = transform(_state.value.features)
            prefs.edit()
                .putBoolean(KEY_FEAT_PROFILES_ONLY, next.profiles)
                .putBoolean(KEY_FEAT_POSTS, next.posts)
                .putBoolean(KEY_FEAT_POSTS_V3, true)
                .putBoolean(KEY_FEAT_STORIES_ONLY, next.stories)
                .putBoolean(KEY_FEAT_HIGHLIGHTS, next.highlights)
                .putBoolean(KEY_FEAT_COMMENTS, next.comments)
                .putBoolean(KEY_FEAT_COMMENTS_V3, true)
                .putBoolean(KEY_FEAT_AUDIENCE, next.audience)
                .putBoolean(KEY_FEAT_STORIES, next.stories || next.highlights)
                .putBoolean(KEY_FEAT_PROFILES, next.profiles || next.posts)
                .apply()
            _state.value = loadStateLocked()
        }
    }

    fun recordKeyOutcome(
        keyId: String,
        status: String,
        latencyMs: Long = 0L,
        errorMessage: String? = null,
        endpoint: String? = null,
        countUsage: Boolean = true,
        markQuotaExceeded: Boolean = false,
        markInvalidKey: Boolean = false,
        cooldownMs: Long = 0L,
        creditsUsed: Int = 1,
        remoteRemaining: Int? = null,
        remoteLimit: Int? = null
    ) {
        synchronized(stateLock) {
            val month = currentYearMonth()
            val today = currentYearMonthDay()
            val nowMs = System.currentTimeMillis()
            val storedMonth = prefs.getString(KEY_USAGE_MONTH, "") ?: ""
            val epMap = if (storedMonth == month) {
                parseEndpointUsage(prefs.getString(KEY_ENDPOINT_USAGE, ""))
            } else {
                mutableMapOf()
            }
            val delta = if (countUsage) creditsUsed.coerceAtLeast(0) else 0
            if (countUsage && !endpoint.isNullOrBlank()) {
                epMap[endpoint] = (epMap[endpoint] ?: 0) + 1
            }

            val slots = loadSlotsMetaLocked(month, today).map { slot ->
                if (slot.id != keyId) slot
                else {
                    val effectiveLimitOverride = if (remoteLimit != null && remoteLimit > 0) remoteLimit else slot.monthlyLimitOverride
                    val resolvedLimit = if (effectiveLimitOverride > 0) effectiveLimitOverride else slot.monthlyLimit
                    val nextMonthly = when {
                        remoteRemaining != null && resolvedLimit > 0 && remoteRemaining <= resolvedLimit ->
                            (resolvedLimit - remoteRemaining).coerceAtLeast(0)
                        else -> slot.monthlyUsed + delta
                    }
                    val nextToday = slot.todayUsed + delta
                    val limitHit = markQuotaExceeded ||
                        (remoteRemaining != null && remoteRemaining <= 0) ||
                        (resolvedLimit > 0 && nextMonthly >= resolvedLimit)
                    val nextStatus = when {
                        markInvalidKey -> GatewayKeyStatus.INVALID_KEY
                        limitHit -> GatewayKeyStatus.QUOTA_EXCEEDED
                        slot.status == GatewayKeyStatus.PAUSED -> GatewayKeyStatus.PAUSED
                        else -> GatewayKeyStatus.ACTIVE
                    }
                    val nextCooldown = if (cooldownMs > 0L) nowMs + cooldownMs else 0L
                    slot.copy(
                        monthlyLimitOverride = effectiveLimitOverride,
                        monthlyUsed = if (markQuotaExceeded && resolvedLimit > 0) maxOf(nextMonthly, resolvedLimit) else nextMonthly,
                        usageMonth = month,
                        todayUsed = nextToday,
                        usageDate = today,
                        status = nextStatus,
                        cooldownUntilMs = nextCooldown,
                        lastError = errorMessage?.take(200),
                        lastLatencyMs = latencyMs.coerceAtLeast(0L),
                        lastUsedAtMs = nowMs,
                        remoteRemaining = remoteRemaining ?: slot.remoteRemaining,
                        remoteSyncedAtMs = if (remoteRemaining != null) nowMs else slot.remoteSyncedAtMs
                    )
                }
            }

            val aggMonthly = slots.sumOf { it.monthlyUsed }
            val aggToday = slots.sumOf { it.todayUsed }

            val editor = prefs.edit()
                .putString(KEY_POOL_META_JSON, serializeSlots(slots))
                .putString(KEY_USAGE_MONTH, month)
                .putInt(KEY_USAGE_COUNT, aggMonthly)
                .putString(KEY_USAGE_DATE, today)
                .putInt(KEY_USAGE_TODAY_COUNT, aggToday)
                .putString(KEY_ENDPOINT_USAGE, serializeEndpointUsage(epMap))
                .putString(KEY_LAST_STATUS, status)
                .putLong(KEY_LAST_LATENCY, latencyMs.coerceAtLeast(0L))
                .putLong(KEY_LAST_CHECKED_AT, nowMs)
            if (errorMessage.isNullOrBlank()) {
                editor.remove(KEY_LAST_ERROR)
            } else {
                editor.putString(KEY_LAST_ERROR, errorMessage.take(220))
            }
            editor.apply()
            _state.value = loadStateLocked()
        }
    }

    fun updateKeyQuotaSync(
        keyId: String,
        remoteRemaining: Int?,
        remoteUsed: Int?,
        remoteLimit: Int?,
        latencyMs: Long
    ) {
        synchronized(stateLock) {
            val month = currentYearMonth()
            val today = currentYearMonthDay()
            val nowMs = System.currentTimeMillis()
            val slots = loadSlotsMetaLocked(month, today).map { slot ->
                if (slot.id != keyId) slot
                else {
                    val limitOverride = if (remoteLimit != null && remoteLimit > 0) remoteLimit else slot.monthlyLimitOverride
                    val effectiveLimit = if (limitOverride > 0) limitOverride else slot.monthlyLimit
                    val syncedUsed = when {
                        remoteUsed != null -> remoteUsed.coerceAtLeast(0)
                        remoteRemaining != null && effectiveLimit > 0 && remoteRemaining <= effectiveLimit ->
                            (effectiveLimit - remoteRemaining).coerceAtLeast(0)
                        else -> slot.monthlyUsed
                    }
                    val exhausted = (remoteRemaining != null && remoteRemaining <= 0) ||
                        (effectiveLimit > 0 && syncedUsed >= effectiveLimit)
                    val nextStatus = when {
                        slot.status == GatewayKeyStatus.PAUSED -> GatewayKeyStatus.PAUSED
                        exhausted -> GatewayKeyStatus.QUOTA_EXCEEDED
                        else -> GatewayKeyStatus.ACTIVE
                    }
                    slot.copy(
                        monthlyLimitOverride = limitOverride,
                        monthlyUsed = syncedUsed,
                        status = nextStatus,
                        remoteRemaining = remoteRemaining ?: slot.remoteRemaining,
                        remoteSyncedAtMs = nowMs,
                        lastError = null,
                        lastLatencyMs = latencyMs.coerceAtLeast(0L)
                    )
                }
            }
            prefs.edit()
                .putString(KEY_POOL_META_JSON, serializeSlots(slots))
                .putInt(KEY_USAGE_COUNT, slots.sumOf { it.monthlyUsed })
                .apply()
            _state.value = loadStateLocked()
        }
    }

    fun recordRequestUsage(
        status: String,
        latencyMs: Long = 0L,
        errorMessage: String? = null,
        endpoint: String? = null
    ) {
        val firstId = _state.value.keys.firstOrNull { it.status == GatewayKeyStatus.ACTIVE }?.id
            ?: _state.value.keys.firstOrNull()?.id
        if (firstId != null) {
            recordKeyOutcome(firstId, status, latencyMs, errorMessage, endpoint, countUsage = true)
        } else {
            recordHealthOnly(status, latencyMs, errorMessage)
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
            val month = currentYearMonth()
            val today = currentYearMonthDay()
            val slots = loadSlotsMetaLocked(month, today).map { slot ->
                slot.copy(
                    monthlyUsed = 0,
                    usageMonth = month,
                    todayUsed = 0,
                    usageDate = today,
                    status = if (slot.status == GatewayKeyStatus.QUOTA_EXCEEDED) GatewayKeyStatus.ACTIVE else slot.status,
                    cooldownUntilMs = 0L,
                    lastError = if (slot.status == GatewayKeyStatus.QUOTA_EXCEEDED) null else slot.lastError
                )
            }
            prefs.edit()
                .putString(KEY_POOL_META_JSON, serializeSlots(slots))
                .putString(KEY_USAGE_MONTH, month)
                .putInt(KEY_USAGE_COUNT, 0)
                .putString(KEY_USAGE_DATE, today)
                .putInt(KEY_USAGE_TODAY_COUNT, 0)
                .remove(KEY_ENDPOINT_USAGE)
                .apply()
            _state.value = loadStateLocked()
        }
    }

    private fun ensureCurrentPeriod(current: RelayGatewayState): RelayGatewayState {
        val month = currentYearMonth()
        val today = currentYearMonthDay()
        if (current.usageMonth == month && current.usageDate == today) return current
        synchronized(stateLock) {
            val refreshedSlots = loadSlotsMetaLocked(month, today)
            val editor = prefs.edit()
                .putString(KEY_POOL_META_JSON, serializeSlots(refreshedSlots))
                .putString(KEY_USAGE_MONTH, month)
                .putInt(KEY_USAGE_COUNT, refreshedSlots.sumOf { it.monthlyUsed })
                .putString(KEY_USAGE_DATE, today)
                .putInt(KEY_USAGE_TODAY_COUNT, refreshedSlots.sumOf { it.todayUsed })
            if (current.usageMonth != month) {
                editor.remove(KEY_ENDPOINT_USAGE)
            }
            editor.apply()
            val refreshed = loadStateLocked()
            _state.value = refreshed
            return refreshed
        }
    }

    private fun loadSecretsLocked(): MutableMap<String, String> {
        cachedKeySecrets?.let { return it }
        val map = linkedMapOf<String, String>()
        val rawEnc = prefs.getString(KEY_POOL_SECRETS_ENC, "") ?: ""
        if (rawEnc.startsWith(ENCRYPTED_PREFIX)) {
            val jsonStr = decrypt(rawEnc)
            if (jsonStr.isNotBlank()) {
                runCatching {
                    val obj = JsonParser.parseString(jsonStr).asJsonObject
                    for ((k, v) in obj.entrySet()) {
                        if (v.isJsonPrimitive) {
                            val token = v.asString.trim()
                            if (token.isNotEmpty()) map[k] = token
                        }
                    }
                }
            }
        }
        // One-time migration from legacy single KEY_API_SECRET
        if (map.isEmpty()) {
            val legacy = prefs.getString(KEY_API_SECRET, "") ?: ""
            if (legacy.isNotBlank()) {
                val decrypted = if (legacy.startsWith(ENCRYPTED_PREFIX)) decrypt(legacy) else legacy.trim()
                if (decrypted.isNotBlank()) {
                    val slotId = "k_primary"
                    map[slotId] = decrypted
                    val nowMonth = currentYearMonth()
                    val nowDate = currentYearMonthDay()
                    val storedMonth = prefs.getString(KEY_USAGE_MONTH, "") ?: ""
                    val storedDate = prefs.getString(KEY_USAGE_DATE, "") ?: ""
                    val legacyMonthly = if (storedMonth == nowMonth) prefs.getInt(KEY_USAGE_COUNT, 0).coerceAtLeast(0) else 0
                    val legacyToday = if (storedDate == nowDate) prefs.getInt(KEY_USAGE_TODAY_COUNT, 0).coerceAtLeast(0) else 0
                    val legacyPlan = GatewayQuotaPlan.fromKey(prefs.getString(KEY_PLAN, GatewayQuotaPlan.FREE.key))
                    val migratedSlot = GatewayKeySlot(
                        id = slotId,
                        label = "Key #1",
                        maskedKey = maskApiKey(decrypted),
                        plan = legacyPlan,
                        monthlyUsed = legacyMonthly,
                        usageMonth = nowMonth,
                        todayUsed = legacyToday,
                        usageDate = nowDate,
                        status = if (legacyMonthly >= legacyPlan.monthlyLimit) GatewayKeyStatus.QUOTA_EXCEEDED else GatewayKeyStatus.ACTIVE,
                        lastError = prefs.getString(KEY_LAST_ERROR, null),
                        lastLatencyMs = prefs.getLong(KEY_LAST_LATENCY, 0L),
                        lastUsedAtMs = prefs.getLong(KEY_LAST_CHECKED_AT, 0L)
                    )
                    if (saveSecretsLocked(map)) {
                        prefs.edit()
                            .putString(KEY_POOL_META_JSON, serializeSlots(listOf(migratedSlot)))
                            .remove(KEY_API_SECRET)
                            .apply()
                    }
                }
            }
        }
        cachedKeySecrets = map
        return map
    }

    private fun saveSecretsLocked(secrets: Map<String, String>): Boolean {
        val obj = JsonObject()
        for ((k, v) in secrets) {
            if (v.isNotBlank()) obj.addProperty(k, v)
        }
        val enc = encrypt(gson.toJson(obj)) ?: return false
        cachedKeySecrets = LinkedHashMap(secrets)
        prefs.edit().putString(KEY_POOL_SECRETS_ENC, enc).apply()
        return true
    }

    private fun loadSlotsMetaLocked(nowMonth: String, nowDate: String): List<GatewayKeySlot> {
        val raw = prefs.getString(KEY_POOL_META_JSON, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        val parsed = mutableListOf<GatewayKeySlot>()
        runCatching {
            val arr = JsonParser.parseString(raw).asJsonArray
            for (el in arr) {
                if (!el.isJsonObject) continue
                val o = el.asJsonObject
                val id = o.get("id")?.asString?.takeIf { it.isNotBlank() } ?: continue
                val label = o.get("label")?.asString?.takeIf { it.isNotBlank() } ?: "Key"
                val masked = o.get("maskedKey")?.asString ?: "••••"
                val provider = GatewayProviderId.fromKey(o.get("provider")?.takeIf { !it.isJsonNull }?.asString)
                val customBase = o.get("baseUrl")?.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotBlank() }
                val plan = GatewayQuotaPlan.fromKey(o.get("plan")?.asString)
                val creditsUnit = o.get("creditsUnit")?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() } ?: provider.creditsUnit
                val limitOverride = (o.get("monthlyLimitOverride")?.takeIf { !it.isJsonNull }?.asInt ?: 0).coerceAtLeast(0)
                val effectiveLimit = when {
                    limitOverride > 0 -> limitOverride
                    plan == GatewayQuotaPlan.FREE || plan == GatewayQuotaPlan.CUSTOM -> provider.defaultFreeLimit
                    else -> plan.monthlyLimit
                }
                val slotMonth = o.get("usageMonth")?.asString ?: ""
                val slotDate = o.get("usageDate")?.asString ?: ""
                val rawMonthly = if (slotMonth == nowMonth) (o.get("monthlyUsed")?.asInt ?: 0).coerceAtLeast(0) else 0
                val dailyLimit = (o.get("dailyLimit")?.takeIf { !it.isJsonNull }?.asInt ?: 0).coerceIn(0, 1_000_000)
                val rawToday = if (slotDate == nowDate) (o.get("todayUsed")?.asInt ?: 0).coerceAtLeast(0) else 0
                var status = GatewayKeyStatus.fromKey(o.get("status")?.asString)
                // Auto-recover QUOTA_EXCEEDED keys when a brand new calendar month starts
                if (slotMonth.isNotBlank() && slotMonth != nowMonth && status == GatewayKeyStatus.QUOTA_EXCEEDED) {
                    status = GatewayKeyStatus.ACTIVE
                }
                if (status == GatewayKeyStatus.ACTIVE && effectiveLimit > 0 && rawMonthly >= effectiveLimit) {
                    status = GatewayKeyStatus.QUOTA_EXCEEDED
                }
                val cooldown = o.get("cooldownUntilMs")?.asLong ?: 0L
                val lastError = o.get("lastError")?.takeIf { !it.isJsonNull }?.asString
                val lastLatency = o.get("lastLatencyMs")?.asLong ?: 0L
                val lastUsed = o.get("lastUsedAtMs")?.asLong ?: 0L
                val remoteRemaining = o.get("remoteRemaining")?.takeIf { !it.isJsonNull }?.asInt
                val remoteSyncedAtMs = o.get("remoteSyncedAtMs")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
                val priority = (o.get("priority")?.takeIf { !it.isJsonNull }?.asInt ?: 0).coerceIn(0, 100)
                parsed.add(
                    GatewayKeySlot(
                        id = id,
                        label = label,
                        maskedKey = masked,
                        provider = provider,
                        baseUrl = customBase,
                        plan = plan,
                        creditsUnit = creditsUnit,
                        monthlyLimitOverride = limitOverride,
                        monthlyUsed = rawMonthly,
                        usageMonth = nowMonth,
                        dailyLimit = dailyLimit,
                        todayUsed = rawToday,
                        usageDate = nowDate,
                        status = status,
                        cooldownUntilMs = cooldown,
                        lastError = lastError,
                        lastLatencyMs = lastLatency,
                        lastUsedAtMs = lastUsed,
                        remoteRemaining = remoteRemaining,
                        remoteSyncedAtMs = remoteSyncedAtMs,
                        priority = priority
                    )
                )
            }
        }
        return parsed
    }

    private fun serializeSlots(slots: List<GatewayKeySlot>): String {
        val arr = JsonArray()
        for (slot in slots) {
            val o = JsonObject().apply {
                addProperty("id", slot.id)
                addProperty("label", slot.label)
                addProperty("maskedKey", slot.maskedKey)
                addProperty("provider", slot.provider.key)
                if (!slot.baseUrl.isNullOrBlank()) addProperty("baseUrl", slot.baseUrl)
                addProperty("plan", slot.plan.key)
                addProperty("creditsUnit", slot.creditsUnit)
                if (slot.monthlyLimitOverride > 0) addProperty("monthlyLimitOverride", slot.monthlyLimitOverride)
                addProperty("monthlyUsed", slot.monthlyUsed)
                addProperty("usageMonth", slot.usageMonth)
                if (slot.dailyLimit > 0) addProperty("dailyLimit", slot.dailyLimit)
                addProperty("todayUsed", slot.todayUsed)
                addProperty("usageDate", slot.usageDate)
                addProperty("status", slot.status.key)
                addProperty("cooldownUntilMs", slot.cooldownUntilMs)
                if (!slot.lastError.isNullOrBlank()) addProperty("lastError", slot.lastError)
                addProperty("lastLatencyMs", slot.lastLatencyMs)
                addProperty("lastUsedAtMs", slot.lastUsedAtMs)
                if (slot.remoteRemaining != null) addProperty("remoteRemaining", slot.remoteRemaining)
                if (slot.remoteSyncedAtMs > 0L) addProperty("remoteSyncedAtMs", slot.remoteSyncedAtMs)
                if (slot.priority > 0) addProperty("priority", slot.priority)
            }
            arr.add(o)
        }
        return gson.toJson(arr)
    }

    private fun loadStateLocked(): RelayGatewayState {
        // Ensure legacy single key is migrated first before reading slots
        val secrets = loadSecretsLocked()
        val nowMonth = currentYearMonth()
        val nowDate = currentYearMonthDay()
        val slots = loadSlotsMetaLocked(nowMonth, nowDate).filter { secrets.containsKey(it.id) }
        val hasKey = slots.isNotEmpty()
        val primaryMasked = slots.firstOrNull { it.status == GatewayKeyStatus.ACTIVE && !it.isQuotaReached && !it.isDailyLimitReached }?.maskedKey
            ?: slots.firstOrNull()?.maskedKey.orEmpty()

        val storedMonth = prefs.getString(KEY_USAGE_MONTH, "") ?: ""
        val aggMonthly = if (slots.isNotEmpty()) {
            slots.sumOf { it.monthlyUsed }
        } else if (storedMonth == nowMonth) {
            prefs.getInt(KEY_USAGE_COUNT, 0).coerceAtLeast(0)
        } else 0

        val storedDate = prefs.getString(KEY_USAGE_DATE, "") ?: ""
        val aggToday = if (slots.isNotEmpty()) {
            slots.sumOf { it.todayUsed }
        } else if (storedDate == nowDate) {
            prefs.getInt(KEY_USAGE_TODAY_COUNT, 0).coerceAtLeast(0)
        } else 0

        val epMap = if (storedMonth == nowMonth) parseEndpointUsage(prefs.getString(KEY_ENDPOINT_USAGE, "")) else emptyMap()
        val savedUrl = prefs.getString(KEY_BASE_URL, "")?.trim()?.trimEnd('/')
        val validUrl = if (
            !savedUrl.isNullOrBlank() &&
            !savedUrl.equals(DEFAULT_BASE_URL, ignoreCase = true) &&
            validateBaseUrl(savedUrl) == null
        ) {
            savedUrl
        } else {
            ""
        }

        val legacyStories = prefs.getBoolean(KEY_FEAT_STORIES, true)
        val legacyProfiles = prefs.getBoolean(KEY_FEAT_PROFILES, true)
        val profilesEnabled = if (prefs.contains(KEY_FEAT_PROFILES_ONLY)) {
            prefs.getBoolean(KEY_FEAT_PROFILES_ONLY, true)
        } else legacyProfiles

        // Upgrade default posts & comments to true once so public sessionless post archiving & comments work out of the box
        val postsEnabled = if (prefs.contains(KEY_FEAT_POSTS_V3)) {
            prefs.getBoolean(KEY_FEAT_POSTS, true)
        } else {
            prefs.edit().putBoolean(KEY_FEAT_POSTS_V3, true).putBoolean(KEY_FEAT_POSTS, true).apply()
            true
        }
        val storiesEnabled = if (prefs.contains(KEY_FEAT_STORIES_ONLY)) {
            prefs.getBoolean(KEY_FEAT_STORIES_ONLY, true)
        } else legacyStories
        val highlightsEnabled = if (prefs.contains(KEY_FEAT_HIGHLIGHTS)) {
            prefs.getBoolean(KEY_FEAT_HIGHLIGHTS, true)
        } else legacyStories
        val commentsEnabled = if (prefs.contains(KEY_FEAT_COMMENTS_V3)) {
            prefs.getBoolean(KEY_FEAT_COMMENTS, true)
        } else {
            prefs.edit().putBoolean(KEY_FEAT_COMMENTS_V3, true).putBoolean(KEY_FEAT_COMMENTS, true).apply()
            true
        }
        val audienceEnabled = if (prefs.contains(KEY_FEAT_AUDIENCE_V2)) {
            prefs.getBoolean(KEY_FEAT_AUDIENCE, false)
        } else {
            prefs.edit().putBoolean(KEY_FEAT_AUDIENCE_V2, true).putBoolean(KEY_FEAT_AUDIENCE, false).apply()
            false
        }

        return RelayGatewayState(
            keys = slots,
            hasKey = hasKey,
            maskedKey = primaryMasked,
            mode = GatewayRoutingMode.fromKey(prefs.getString(KEY_MODE, GatewayRoutingMode.FALLBACK.key)),
            plan = GatewayQuotaPlan.fromKey(prefs.getString(KEY_PLAN, GatewayQuotaPlan.FREE.key)),
            baseUrl = validUrl,
            monthlyUsed = aggMonthly,
            usageMonth = nowMonth,
            todayUsed = aggToday,
            usageDate = nowDate,
            dailyLimit = prefs.getInt(KEY_DAILY_LIMIT, 0).coerceAtLeast(0),
            endpointUsage = epMap,
            features = GatewayFeatureFlags(
                profiles = profilesEnabled,
                posts = postsEnabled,
                stories = storiesEnabled,
                highlights = highlightsEnabled,
                comments = commentsEnabled,
                audience = audienceEnabled
            ),
            lastStatus = prefs.getString(KEY_LAST_STATUS, "idle") ?: "idle",
            lastError = prefs.getString(KEY_LAST_ERROR, null),
            lastLatencyMs = prefs.getLong(KEY_LAST_LATENCY, 0L),
            lastCheckedAtMs = prefs.getLong(KEY_LAST_CHECKED_AT, 0L)
        )
    }

    private fun parseEndpointUsage(raw: String?): MutableMap<String, Int> {
        val out = linkedMapOf<String, Int>()
        if (raw.isNullOrBlank()) return out
        raw.split(',').forEach { part ->
            val idx = part.indexOf('=')
            if (idx > 0) {
                val k = part.substring(0, idx).trim()
                val v = part.substring(idx + 1).trim().toIntOrNull() ?: 0
                if (k.isNotBlank() && v > 0) out[k] = v
            }
        }
        return out
    }

    private fun serializeEndpointUsage(map: Map<String, Int>): String =
        map.entries.filter { it.value > 0 }.joinToString(",") { "${it.key}=${it.value}" }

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
        const val MAX_KEYS = 20

        fun isExplicitlyDisabledForState(
            state: RelayGatewayState,
            profilePolicy: String? = null
        ): Boolean {
            val policy = TargetGatewayPolicy.fromKey(profilePolicy)
            return policy == TargetGatewayPolicy.OFF ||
                (policy == TargetGatewayPolicy.GLOBAL && state.mode == GatewayRoutingMode.OFF)
        }

        fun resolveEffectiveModeForState(
            state: RelayGatewayState,
            profilePolicy: String? = null
        ): GatewayRoutingMode {
            if (isExplicitlyDisabledForState(state, profilePolicy)) {
                return GatewayRoutingMode.OFF
            }
            if (!state.hasKey || !state.hasActiveKey || state.isDailyQuotaExceeded) {
                return GatewayRoutingMode.OFF
            }
            return when (TargetGatewayPolicy.fromKey(profilePolicy)) {
                TargetGatewayPolicy.OFF -> GatewayRoutingMode.OFF
                TargetGatewayPolicy.FALLBACK -> GatewayRoutingMode.FALLBACK
                TargetGatewayPolicy.PRIORITY -> GatewayRoutingMode.PRIORITY
                TargetGatewayPolicy.GLOBAL -> state.mode
            }
        }

        fun capabilitiesForFeature(feature: GatewayFeature): Set<String> = when (feature) {
            GatewayFeature.PROFILES -> setOf("profiles")
            GatewayFeature.POSTS -> setOf("posts", "reels")
            GatewayFeature.STORIES -> setOf("stories")
            GatewayFeature.HIGHLIGHTS -> setOf("highlights", "highlight_items")
            GatewayFeature.STORIES_AND_HIGHLIGHTS -> setOf("stories", "highlights", "highlight_items")
            GatewayFeature.COMMENTS -> setOf("comments")
            GatewayFeature.PROFILES_AND_MEDIA -> setOf("profiles", "posts", "reels")
            GatewayFeature.AUDIENCE -> setOf("audience")
        }

        fun explainDecisionForState(
            state: RelayGatewayState,
            feature: GatewayFeature,
            profilePolicy: String? = null
        ): String {
            val policy = TargetGatewayPolicy.fromKey(profilePolicy)
            if (policy == TargetGatewayPolicy.OFF) {
                return "off(profile=OFF)"
            }
            if (policy == TargetGatewayPolicy.GLOBAL && state.mode == GatewayRoutingMode.OFF) {
                return "off"
            }
            if (!state.hasKey) return "no_api_key"
            if (state.isDailyQuotaExceeded) return "daily_cap(${state.todayUsed}/${state.dailyLimit})"
            if (!state.hasActiveKey) {
                return "no_active_keys(total=${state.keys.size},exhausted=${state.exhaustedKeyCount},invalid=${state.invalidKeyCount},paused=${state.pausedKeyCount})"
            }
            val effectiveMode = resolveEffectiveModeForState(state, profilePolicy)
            if (effectiveMode == GatewayRoutingMode.OFF) return "off"
            if (!state.features.isEnabled(feature)) return "feature_disabled(${feature.name})"
            if (!state.hasActiveKeyFor(feature)) {
                return "no_capable_key(${feature.name.lowercase(Locale.ROOT)})"
            }
            return "allowed(mode=${effectiveMode.key},profile=${policy.key},keys=${state.activeKeyCount}/${state.keys.size},used=${state.todayUsed}d/${state.monthlyUsed}m)"
        }

        private const val PREFS_NAME = "instalogger_relay_gateway"
        private const val KEY_API_SECRET = "relay_key_enc"
        private const val KEY_POOL_SECRETS_ENC = "relay_pool_secrets_enc_v2"
        private const val KEY_POOL_META_JSON = "relay_pool_meta_v2"
        private const val KEY_MODE = "relay_mode"
        private const val KEY_PLAN = "relay_plan"
        private const val KEY_BASE_URL = "relay_base_url"
        private const val KEY_USAGE_MONTH = "relay_usage_month"
        private const val KEY_USAGE_COUNT = "relay_usage_count"
        private const val KEY_USAGE_DATE = "relay_usage_date"
        private const val KEY_USAGE_TODAY_COUNT = "relay_usage_today_count"
        private const val KEY_DAILY_LIMIT = "relay_daily_limit"
        private const val KEY_ENDPOINT_USAGE = "relay_endpoint_usage"
        private const val KEY_FEAT_STORIES = "relay_feat_stories"
        private const val KEY_FEAT_STORIES_ONLY = "relay_feat_stories_v2"
        private const val KEY_FEAT_HIGHLIGHTS = "relay_feat_highlights_v2"
        private const val KEY_FEAT_COMMENTS = "relay_feat_comments"
        private const val KEY_FEAT_COMMENTS_V3 = "relay_feat_comments_v3_init"
        private const val KEY_FEAT_PROFILES = "relay_feat_profiles"
        private const val KEY_FEAT_PROFILES_ONLY = "relay_feat_profiles_v2"
        private const val KEY_FEAT_POSTS = "relay_feat_posts_v2"
        private const val KEY_FEAT_POSTS_V3 = "relay_feat_posts_v3_init"
        private const val KEY_FEAT_AUDIENCE = "relay_feat_audience"
        private const val KEY_FEAT_AUDIENCE_V2 = "relay_feat_audience_v2_init"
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

        fun currentYearMonthDay(nowMs: Long = System.currentTimeMillis()): String {
            return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
        }

        fun maskApiKey(rawKey: String?): String {
            val trimmed = rawKey?.trim().orEmpty()
            if (trimmed.isEmpty()) return ""
            if (trimmed.length <= 4) return "••••"
            return "••••" + trimmed.takeLast(4)
        }

        /**
         * Detects whether an HTTP response code + message indicates permanent monthly/credit quota
         * exhaustion (which should immediately auto-deactivate the key slot until reset/next month),
         * as opposed to a transient per-second/per-minute/concurrency rate-limit burst.
         */
        fun isQuotaExceededError(httpCode: Int, rawMessage: String?): Boolean {
            if (httpCode == 402) return true
            val low = rawMessage?.lowercase(Locale.ROOT).orEmpty()
            if (low.isBlank()) return false

            val hardCreditOrMonthlyHints = listOf(
                "monthly quota",
                "monthly limit",
                "quota exceeded",
                "quota exhausted",
                "out of credits",
                "no credits",
                "0 credits",
                "insufficient credits",
                "credit balance",
                "credits exhausted",
                "credits depleted",
                "payment required",
                "subscription expired",
                "billing limit",
                "billing cycle",
                "allowance exceeded",
                "allowance reached",
                "out of requests",
                "plan limit"
            )
            if (hardCreditOrMonthlyHints.any { low.contains(it) }) {
                return true
            }

            // Guard against transient burst / concurrency throttles — even if they include upsell wording
            // like "Too many requests — rate limit exceeded for this minute. Upgrade your plan..."
            val transientBurstHints = listOf(
                "rate limit",
                "rate_limit",
                "per second",
                "per 1 second",
                "per minute",
                "requests per",
                "req/s",
                "rpm",
                "too many requests",
                "slow down",
                "try again",
                "retry after",
                "retry-after",
                "burst",
                "concurrent",
                "concurrency",
                "throttl"
            )
            if (transientBurstHints.any { low.contains(it) }) {
                return false
            }

            val softQuotaHints = listOf(
                "monthly",
                "quota",
                "credit",
                "billing",
                "allowance",
                "insufficient"
            )
            return softQuotaHints.any { low.contains(it) } && (
                low.contains("exceed") ||
                    low.contains("exhaust") ||
                    low.contains("reach") ||
                    low.contains("limit") ||
                    low.contains("insufficient") ||
                    low.contains("out of") ||
                    low.contains("depleted") ||
                    low.contains("zero")
                )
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
