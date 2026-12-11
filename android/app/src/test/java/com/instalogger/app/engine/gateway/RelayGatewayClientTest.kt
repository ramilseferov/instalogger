package com.instalogger.app.engine.gateway

import com.google.gson.JsonParser
import com.instalogger.app.data.local.TargetSessionPolicy
import com.instalogger.app.engine.ProfileInspector
import com.instalogger.app.engine.media.LogSanitizer
import com.instalogger.app.util.AppLogger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayGatewayClientTest {

    @Test
    fun parseStoriesEnvelope_handlesObservedSchemaAndAudioAndPagination() {
        val json = """
            {
              "result": {
                "items": [
                  {
                    "id": "3880123456789012345",
                    "type": "video",
                    "url": "https://cdn.example.net/story1.mp4",
                    "thumbnailUrl": "https://cdn.example.net/story1.jpg",
                    "takenAt": 1775001122,
                    "duration": 14.8,
                    "audio": { "url": "https://cdn.example.net/story1_audio.m4a" }
                  },
                  {
                    "id": "3880123456789012346",
                    "type": "image",
                    "url": "https://cdn.example.net/story2.jpg",
                    "takenAt": 1775001200
                  }
                ],
                "pageInfo": { "hasNextPage": false }
              }
            }
        """.trimIndent()

        val root = JsonParser.parseString(json).asJsonObject
        val result = RelayGatewayClient.parseStoriesEnvelope(root, latencyMs = 120L, httpCode = 200)

        assertEquals(GatewayCallStatus.SUCCESS, result.status)
        assertTrue(result.status.isAuthoritative)
        assertFalse(result.hasNextPage)
        assertEquals(2, result.data.size)

        val first = result.data[0]
        assertEquals("3880123456789012345", first.id)
        assertEquals("video", first.mediaType)
        assertEquals("https://cdn.example.net/story1.mp4", first.mediaUrl)
        assertEquals("https://cdn.example.net/story1.jpg", first.thumbnailUrl)
        assertEquals("https://cdn.example.net/story1_audio.m4a", first.audioUrl)
        assertEquals(1775001122L, first.takenAtSec)
        assertEquals(1775001122000L, first.takenAtMs)

        val second = result.data[1]
        assertEquals("image", second.mediaType)
        assertEquals("https://cdn.example.net/story2.jpg", second.mediaUrl)
    }

    @Test
    fun parseStoriesEnvelope_marksEmptyAndPartialCorrectly() {
        val emptyRoot = JsonParser.parseString("""{"result": {"items": []}}""").asJsonObject
        val emptyRes = RelayGatewayClient.parseStoriesEnvelope(emptyRoot)
        assertEquals(GatewayCallStatus.EMPTY, emptyRes.status)
        assertTrue(emptyRes.status.isAuthoritative)
        assertTrue(emptyRes.data.isEmpty())

        val partialRoot = JsonParser.parseString(
            """{"result": {"items": [{"id": "99", "type": "image", "url": "https://cdn.example.net/a.jpg"}], "pageInfo": {"hasNextPage": true}}}"""
        ).asJsonObject
        val partialRes = RelayGatewayClient.parseStoriesEnvelope(partialRoot)
        assertEquals(GatewayCallStatus.PARTIAL, partialRes.status)
        assertFalse(partialRes.status.isAuthoritative)
        assertTrue(partialRes.hasNextPage)
        assertEquals(1, partialRes.data.size)
    }

    @Test
    fun parseHighlightsEnvelope_preservesHighlightPrefix() {
        val json = """
            {
              "result": {
                "items": [
                  {
                    "id": "highlight:17898029584289730",
                    "title": "Travel",
                    "coverUrl": "https://cdn.example.net/hl1.jpg",
                    "mediaCount": 6
                  },
                  {
                    "highlightId": "17898029584289731",
                    "title": "Archive",
                    "coverUrl": "https://cdn.example.net/hl2.jpg",
                    "mediaCount": 3
                  }
                ]
              }
            }
        """.trimIndent()

        val root = JsonParser.parseString(json).asJsonObject
        val result = RelayGatewayClient.parseHighlightsEnvelope(root)

        assertEquals(GatewayCallStatus.SUCCESS, result.status)
        assertEquals(2, result.data.size)
        assertEquals("highlight:17898029584289730", result.data[0].id)
        assertEquals("highlight:17898029584289731", result.data[1].id)
        assertEquals("Travel", result.data[0].title)
        assertEquals(6, result.data[0].mediaCount)
    }

    @Test
    fun parseUserInfo_posts_comments_and_followers_parseCleanly() {
        val userRoot = JsonParser.parseString(
            """
            {
              "result": {
                "user": {
                  "userId": "25025320",
                  "username": "sample_account",
                  "fullName": "Sample Creator",
                  "biography": "Public bio",
                  "avatarUrl": "https://cdn.example.net/avatar.jpg",
                  "followersCount": 12345,
                  "followingsCount": 67,
                  "postsCount": 89,
                  "isPrivate": false
                }
              }
            }
            """.trimIndent()
        ).asJsonObject
        val profile = RelayGatewayClient.parseUserInfo(userRoot, "sample_account")
        assertNotNull(profile)
        assertEquals("25025320", profile!!.instagramId)
        assertEquals("sample_account", profile.username)
        assertEquals(12345L, profile.followersCount)
        assertEquals(67L, profile.followingCount)
        assertEquals(89L, profile.mediaCount)
        assertFalse(profile.isPrivate)

        // Mismatched username must be rejected to avoid attaching wrong account data
        assertNull(RelayGatewayClient.parseUserInfo(userRoot, "different_user"))
        // Completely empty user payload must be rejected
        val emptyUserRoot = JsonParser.parseString("""{"result": {"user": {"followersCount": 0}}}""").asJsonObject
        assertNull(RelayGatewayClient.parseUserInfo(emptyUserRoot, "ghost_user"))

        val postsRoot = JsonParser.parseString(
            """
            {
              "result": {
                "items": [
                  {
                    "id": "1001",
                    "shortcode": "CxYz123AbC",
                    "type": "carousel",
                    "caption": "Hello world",
                    "likesCount": 420,
                    "commentsCount": 12,
                    "takenAt": 1775000000,
                    "children": [
                      {"type": "image", "url": "https://cdn.example.net/s1.jpg", "width": 1080, "height": 1080},
                      {"type": "video", "videoUrl": "https://cdn.example.net/s2.mp4", "thumbnailUrl": "https://cdn.example.net/s2.jpg"}
                    ]
                  }
                ]
              }
            }
            """.trimIndent()
        ).asJsonObject
        val postsRes = RelayGatewayClient.parsePostsEnvelope(postsRoot)
        assertEquals(GatewayCallStatus.SUCCESS, postsRes.status)
        assertEquals(1, postsRes.data.size)
        assertEquals("carousel", postsRes.data[0].mediaType)
        assertEquals(1775000000000L, postsRes.data[0].timestamp)
        assertEquals(2, postsRes.data[0].slides.size)
        assertEquals("https://cdn.example.net/s2.mp4", postsRes.data[0].slides[1].videoUrl)

        val commentsRoot = JsonParser.parseString(
            """
            {
              "result": {
                "items": [
                  {
                    "id": "1800123456",
                    "text": "Great shot!",
                    "createdAt": 1775005555,
                    "likesCount": 4,
                    "user": {"username": "alice", "avatarUrl": "https://cdn.example.net/alice.jpg"}
                  }
                ]
              }
            }
            """.trimIndent()
        ).asJsonObject
        val commentsRes = RelayGatewayClient.parseCommentsEnvelope(commentsRoot)
        assertEquals(GatewayCallStatus.SUCCESS, commentsRes.status)
        assertEquals(1, commentsRes.data.size)
        assertEquals("alice", commentsRes.data[0].authorUsername)
        assertEquals("Great shot!", commentsRes.data[0].text)
        assertEquals(1775005555000L, commentsRes.data[0].createdAt)

        val followersRoot = JsonParser.parseString(
            """
            {
              "result": {
                "items": [
                  {"userId": "555", "username": "bob", "fullName": "Bob", "isVerified": true}
                ]
              }
            }
            """.trimIndent()
        ).asJsonObject
        val followersRes = RelayGatewayClient.parseUsersEnvelope(followersRoot)
        assertEquals(GatewayCallStatus.SUCCESS, followersRes.status)
        assertEquals(1, followersRes.data.size)
        assertEquals("bob", followersRes.data[0].username)
        assertTrue(followersRes.data[0].isVerified)
    }

    @Test
    fun validateBaseUrl_rejectsInsecureAndPrivateEndpoints() {
        assertNull(RelayGatewayManager.validateBaseUrl("https://api.example.com/v1/relay"))
        assertNotNull(RelayGatewayManager.validateBaseUrl("http://api.example.com/v1/relay"))
        assertNotNull(RelayGatewayManager.validateBaseUrl("https://localhost/api"))
        assertNotNull(RelayGatewayManager.validateBaseUrl("https://127.0.0.1/api"))
        assertNotNull(RelayGatewayManager.validateBaseUrl("https://10.0.0.1/api"))
        assertNotNull(RelayGatewayManager.validateBaseUrl("https://192.168.1.5/api"))
        assertNotNull(RelayGatewayManager.validateBaseUrl("https://169.254.169.254/latest/meta-data"))
        assertNotNull(RelayGatewayManager.validateBaseUrl("https://[::1]/api"))
        assertNotNull(RelayGatewayManager.validateBaseUrl("https://user:pass@api.example.com/v1"))
    }

    @Test
    fun maskApiKey_andLogSanitizer_protectSecrets() {
        assertEquals("", RelayGatewayManager.maskApiKey(""))
        assertEquals("••••", RelayGatewayManager.maskApiKey("abcd"))
        assertEquals("••••9z8y", RelayGatewayManager.maskApiKey("sk_live_secret_token_9z8y"))

        val rawLog = "Authorization: Bearer super_secret_token_12345 relay_api_key=abc999 api_key=xyz777"
        val redacted = LogSanitizer.redact(rawLog)
        assertFalse(redacted.contains("super_secret_token_12345"))
        assertFalse(redacted.contains("abc999"))
        assertFalse(redacted.contains("xyz777"))
    }

    @Test
    fun parseStoriesEnvelope_handlesIso8601AndMillisTimestampsWithout1970Bug() {
        val json = """
            {
              "result": {
                "items": [
                  {
                    "id": "s_iso",
                    "type": "image",
                    "url": "https://cdn.example.net/iso.jpg",
                    "takenAt": "2026-03-15T12:30:00Z"
                  },
                  {
                    "id": "s_ms",
                    "type": "image",
                    "url": "https://cdn.example.net/ms.jpg",
                    "taken_at": 1775001122000
                  }
                ]
              }
            }
        """.trimIndent()
        val root = JsonParser.parseString(json).asJsonObject
        val result = RelayGatewayClient.parseStoriesEnvelope(root)
        assertEquals(GatewayCallStatus.SUCCESS, result.status)
        assertEquals(2, result.data.size)
        assertEquals(1773577800000L, result.data[0].takenAtMs)
        assertEquals(1773577800L, result.data[0].takenAtSec)
        assertEquals(1775001122000L, result.data[1].takenAtMs)
        assertEquals(1775001122L, result.data[1].takenAtSec)
    }

    @Test
    fun notFoundDetection_identifiesMissingUsersCleanly() {
        assertTrue(RelayGatewayClient.isNotFoundErrorText("User not found"))
        assertTrue(RelayGatewayClient.isNotFoundErrorText("account_not_found"))
        assertFalse(RelayGatewayClient.isNotFoundErrorText("Rate limit exceeded"))

        val nfRoot = JsonParser.parseString("""{"error": "User does not exist"}""").asJsonObject
        assertTrue(RelayGatewayClient.looksLikeNotFoundPayload(nfRoot))

        val okRoot = JsonParser.parseString("""{"result": {"user": {"username": "valid"}}}""").asJsonObject
        assertFalse(RelayGatewayClient.looksLikeNotFoundPayload(okRoot))
    }

    @Test
    fun parseUserInfo_extractsLatestStoryTimestampAndHasStoriesFlag() {
        val withSec = JsonParser.parseString(
            """{"result": {"user": {"userId": "123", "username": "storyuser", "latestReelMedia": 1796520000}}}"""
        ).asJsonObject
        val snap1 = RelayGatewayClient.parseUserInfo(withSec, "storyuser")
        assertNotNull(snap1)
        assertEquals(1796520000000L, snap1!!.latestStoryAt)

        val withFlag = JsonParser.parseString(
            """{"result": {"user": {"userId": "123", "username": "storyuser", "hasStories": true}}}"""
        ).asJsonObject
        val snap2 = RelayGatewayClient.parseUserInfo(withFlag, "storyuser")
        assertNotNull(snap2)
        assertTrue(snap2!!.latestStoryAt > 1_000_000_000_000L)
    }

    @Test
    fun isQuotaExceededError_distinguishesMonthlyQuotaFromBurstRateLimit() {
        assertTrue(RelayGatewayManager.isQuotaExceededError(402, ""))
        assertTrue(RelayGatewayManager.isQuotaExceededError(429, "Monthly quota exceeded, upgrade your plan"))
        assertTrue(RelayGatewayManager.isQuotaExceededError(400, "Insufficient credits remaining"))
        assertTrue(RelayGatewayManager.isQuotaExceededError(200, "Plan limit reached for this month"))
        assertFalse(RelayGatewayManager.isQuotaExceededError(429, "Too many requests per second"))
        assertFalse(RelayGatewayManager.isQuotaExceededError(500, "Internal server error"))
    }

    @Test
    fun gatewayKeySlot_evaluatesUsabilityAndQuotaLifecycleCleanly() {
        val now = 1_775_000_000_000L
        val activeSlot = GatewayKeySlot(
            id = "k1",
            label = "Key #1",
            maskedKey = "••••1234",
            plan = GatewayQuotaPlan.FREE,
            monthlyUsed = 100,
            status = GatewayKeyStatus.ACTIVE,
            cooldownUntilMs = 0L
        )
        assertEquals(1_000, activeSlot.monthlyLimit)
        assertFalse(activeSlot.isQuotaReached)
        assertTrue(activeSlot.isUsable(now))

        val fullSlot = activeSlot.copy(monthlyUsed = 1_000)
        assertTrue(fullSlot.isQuotaReached)
        assertFalse(fullSlot.isUsable(now))

        val exhaustedSlot = activeSlot.copy(status = GatewayKeyStatus.QUOTA_EXCEEDED)
        assertFalse(exhaustedSlot.isUsable(now))

        val invalidSlot = activeSlot.copy(status = GatewayKeyStatus.INVALID_KEY)
        assertFalse(invalidSlot.isUsable(now))

        val pausedSlot = activeSlot.copy(status = GatewayKeyStatus.PAUSED)
        assertFalse(pausedSlot.isUsable(now))

        val coolingSlot = activeSlot.copy(cooldownUntilMs = now + 30_000L)
        assertFalse(coolingSlot.isUsable(now))
        assertTrue(coolingSlot.isUsable(now + 31_000L))
    }

    @Test
    fun resolveCookieForPolicy_enforcesStrictPerAccountSessionIsolation() {
        val validCookie = "sessionid=abc123; ds_user_id=987654; csrftoken=xyz"

        assertNull(ProfileInspector.resolveCookieForPolicy(validCookie, TargetSessionPolicy.NO_SESSION.key))
        assertEquals(validCookie, ProfileInspector.resolveCookieForPolicy(validCookie, TargetSessionPolicy.USE_SESSION.key))
        assertEquals(validCookie, ProfileInspector.resolveCookieForPolicy(validCookie, TargetSessionPolicy.AUTO.key))
        assertNull(ProfileInspector.resolveCookieForPolicy("   ", TargetSessionPolicy.AUTO.key))
        assertNull(ProfileInspector.resolveCookieForPolicy(null, TargetSessionPolicy.USE_SESSION.key))
    }

    @Test
    fun appLogger_collapsesNonConsecutiveInterleavedDuplicatesAndThrottlesWarnings() {
        AppLogger.clear()
        AppLogger.w("TestPool", "All API keys exhausted")
        AppLogger.i("TestPool", "Checking @other_target")
        AppLogger.w("TestPool", "All API keys exhausted")
        AppLogger.w("TestPool", "All API keys exhausted")

        val entries = AppLogger.getCurrentSnapshot()
        val exhaustedLogs = entries.filter { it.tag == "TestPool" && it.message == "All API keys exhausted" }
        assertEquals(1, exhaustedLogs.size)
        assertEquals(3, exhaustedLogs.first().repeatCount)

        AppLogger.clearThrottleKey("unit_test_warn")
        AppLogger.rateLimitedWarn("unit_test_warn", 60_000L, "TestThrottle", "Throttled warning")
        AppLogger.rateLimitedWarn("unit_test_warn", 60_000L, "TestThrottle", "Throttled warning")
        val throttledLogs = AppLogger.getCurrentSnapshot().filter { it.tag == "TestThrottle" }
        assertEquals(1, throttledLogs.size)
        assertEquals(1, throttledLogs.first().repeatCount)
    }

    @Test
    fun explainDecisionForState_reportsOffInsteadOfNoApiKeyWhenDisabled() {
        val offNoKeys = RelayGatewayState(
            keys = emptyList(),
            hasKey = false,
            mode = GatewayRoutingMode.OFF
        )
        assertTrue(RelayGatewayManager.isExplicitlyDisabledForState(offNoKeys, TargetGatewayPolicy.GLOBAL.key))
        assertEquals(GatewayRoutingMode.OFF, RelayGatewayManager.resolveEffectiveModeForState(offNoKeys, TargetGatewayPolicy.GLOBAL.key))
        assertEquals("off", RelayGatewayManager.explainDecisionForState(offNoKeys, GatewayFeature.PROFILES, TargetGatewayPolicy.GLOBAL.key))
        assertEquals("off(profile=OFF)", RelayGatewayManager.explainDecisionForState(offNoKeys, GatewayFeature.PROFILES, TargetGatewayPolicy.OFF.key))

        // Per-profile override OFF must report off even when global is FALLBACK and no keys exist
        val fallbackNoKeys = RelayGatewayState(
            keys = emptyList(),
            hasKey = false,
            mode = GatewayRoutingMode.FALLBACK
        )
        assertTrue(RelayGatewayManager.isExplicitlyDisabledForState(fallbackNoKeys, TargetGatewayPolicy.OFF.key))
        assertEquals("off(profile=OFF)", RelayGatewayManager.explainDecisionForState(fallbackNoKeys, GatewayFeature.STORIES, TargetGatewayPolicy.OFF.key))
        // When actually enabled (FALLBACK + GLOBAL) without keys, it legitimately reports no_api_key
        assertFalse(RelayGatewayManager.isExplicitlyDisabledForState(fallbackNoKeys, TargetGatewayPolicy.GLOBAL.key))
        assertEquals("no_api_key", RelayGatewayManager.explainDecisionForState(fallbackNoKeys, GatewayFeature.PROFILES, TargetGatewayPolicy.GLOBAL.key))

        // With an active key: global OFF still disables GLOBAL targets, while explicit PRIORITY override works
        val activeSlot = GatewayKeySlot(
            id = "k1",
            label = "Key #1",
            maskedKey = "••••1234",
            plan = GatewayQuotaPlan.FREE,
            monthlyUsed = 5,
            status = GatewayKeyStatus.ACTIVE
        )
        val offWithKey = RelayGatewayState(
            keys = listOf(activeSlot),
            hasKey = true,
            mode = GatewayRoutingMode.OFF
        )
        assertEquals("off", RelayGatewayManager.explainDecisionForState(offWithKey, GatewayFeature.PROFILES, TargetGatewayPolicy.GLOBAL.key))
        assertEquals(GatewayRoutingMode.OFF, RelayGatewayManager.resolveEffectiveModeForState(offWithKey, TargetGatewayPolicy.GLOBAL.key))
        assertEquals(GatewayRoutingMode.PRIORITY, RelayGatewayManager.resolveEffectiveModeForState(offWithKey, TargetGatewayPolicy.PRIORITY.key))
        assertTrue(
            RelayGatewayManager.explainDecisionForState(offWithKey, GatewayFeature.PROFILES, TargetGatewayPolicy.PRIORITY.key)
                .startsWith("allowed(mode=priority")
        )
    }

    @Test
    fun gatewayProviderId_autoDetectsPrefixesAndCapabilityCoverage() {
        assertEquals(GatewayProviderId.APISH, GatewayProviderId.detectFromApiKey("ash_live_abc123456789"))
        assertEquals(GatewayProviderId.APISH, GatewayProviderId.detectFromApiKey("ash_test_1234567890"))
        assertEquals(GatewayProviderId.EXTRACTO, GatewayProviderId.detectFromApiKey("ext_998877665544"))
        assertEquals(GatewayProviderId.APIFY, GatewayProviderId.detectFromApiKey("apify_api_secretToken99"))
        assertNull(GatewayProviderId.detectFromApiKey("sk_generic_key_123456"))

        val apishSlot = GatewayKeySlot(
            id = "k_apish",
            label = "API.SH",
            maskedKey = "••••1111",
            provider = GatewayProviderId.APISH,
            plan = GatewayQuotaPlan.FREE,
            monthlyUsed = 10,
            status = GatewayKeyStatus.ACTIVE
        )
        val extractoSlot = GatewayKeySlot(
            id = "k_ext",
            label = "Extracto",
            maskedKey = "••••2222",
            provider = GatewayProviderId.EXTRACTO,
            plan = GatewayQuotaPlan.FREE,
            monthlyUsed = 50,
            status = GatewayKeyStatus.ACTIVE
        )
        assertEquals(1_000, apishSlot.monthlyLimit)
        assertEquals(2_500, extractoSlot.monthlyLimit)
        assertTrue(apishSlot.supports("highlights"))
        assertFalse(apishSlot.supports("stories"))
        assertTrue(extractoSlot.supports("stories"))

        val state = RelayGatewayState(
            keys = listOf(apishSlot, extractoSlot),
            hasKey = true,
            mode = GatewayRoutingMode.FALLBACK
        )
        val cov = state.capabilityCoverage()
        assertEquals(listOf(GatewayProviderId.APISH, GatewayProviderId.EXTRACTO), cov["profiles"])
        assertEquals(listOf(GatewayProviderId.EXTRACTO), cov["stories"])
        assertEquals(listOf(GatewayProviderId.APISH), cov["highlights"])
        assertTrue(cov["audience"].orEmpty().isEmpty())
        assertEquals(2, state.supportsZeroCreditSyncCount)
    }

    @Test
    fun providerHttpHelper_enforcesMediaAndGifAllowlist() {
        assertTrue(
            com.instalogger.app.engine.gateway.providers.ProviderHttpHelper.isAllowedMediaUrl(
                "https://scontent-iad3-1.cdninstagram.com/v/t51.2885-15/sample.jpg"
            )
        )
        assertTrue(
            com.instalogger.app.engine.gateway.providers.ProviderHttpHelper.isAllowedMediaUrl(
                "https://media.giphy.com/media/abc123/giphy.gif"
            )
        )
        assertFalse(
            com.instalogger.app.engine.gateway.providers.ProviderHttpHelper.isAllowedMediaUrl(
                "http://scontent.cdninstagram.com/insecure.jpg"
            )
        )
        assertFalse(
            com.instalogger.app.engine.gateway.providers.ProviderHttpHelper.isAllowedMediaUrl(
                "https://evil.example.com/steal.jpg"
            )
        )
    }

    @Test
    fun burst429WithUpsellText_isNeverMarkedPermanentQuotaExhaustion() {
        assertFalse(RelayGatewayManager.isQuotaExceededError(429, "Rate limit exceeded. Upgrade your plan for higher RPM."))
        assertFalse(RelayGatewayManager.isQuotaExceededError(429, "Concurrency limit reached on your plan"))
        assertFalse(RelayGatewayManager.isQuotaExceededError(429, "Too many requests per minute, slow down"))
        assertFalse(RelayGatewayManager.isQuotaExceededError(429, "Burst limit exceeded"))
        assertTrue(RelayGatewayManager.isQuotaExceededError(429, "Monthly quota exceeded"))
        assertTrue(RelayGatewayManager.isQuotaExceededError(429, "You have 0 credits remaining"))
        assertTrue(RelayGatewayManager.isQuotaExceededError(402, "Payment required"))
    }

    @Test
    fun customMonthlyLimit_andCapabilityAwareDecision_workCorrectly() {
        val customExtracto = GatewayKeySlot(
            id = "k_custom",
            label = "Extracto Custom",
            maskedKey = "••••9999",
            provider = GatewayProviderId.EXTRACTO,
            plan = GatewayQuotaPlan.CUSTOM,
            monthlyLimitOverride = 15_000,
            monthlyUsed = 120,
            status = GatewayKeyStatus.ACTIVE
        )
        assertEquals(15_000, customExtracto.monthlyLimit)
        assertEquals(14_880, customExtracto.monthlyLimit - customExtracto.monthlyUsed)
        assertTrue(customExtracto.isUsable())

        val state = RelayGatewayState(
            keys = listOf(customExtracto),
            hasKey = true,
            mode = GatewayRoutingMode.FALLBACK
        )
        assertTrue(state.hasActiveKeyFor(GatewayFeature.STORIES))
        assertFalse(state.hasActiveKeyFor(GatewayFeature.HIGHLIGHTS))
        assertEquals(
            "no_capable_key(highlights)",
            RelayGatewayManager.explainDecisionForState(state, GatewayFeature.HIGHLIGHTS, TargetGatewayPolicy.GLOBAL.key)
        )
        assertTrue(
            RelayGatewayManager.explainDecisionForState(state, GatewayFeature.STORIES, TargetGatewayPolicy.GLOBAL.key)
                .startsWith("allowed(mode=fallback")
        )
    }

    @Test
    fun providerHttpHelper_extractError_surfacesLaravelValidationAndRawSnippet() {
        val laravelJson = JsonParser.parseString(
            """{"message":"The input field is required.","errors":{"input":["The input field is required."]}}"""
        )
        val extracted = com.instalogger.app.engine.gateway.providers.ProviderHttpHelper.extractError(
            laravelJson,
            "HTTP 422"
        )
        assertTrue(extracted.contains("The input field is required."))

        val fallbackSnippet = com.instalogger.app.engine.gateway.providers.ProviderHttpHelper.extractError(
            null,
            "HTTP 502",
            rawBody = "Bad Gateway upstream timeout api_key=secret123456"
        )
        assertTrue(fallbackSnippet.contains("Bad Gateway"))
        assertFalse(fallbackSnippet.contains("secret123456"))
    }

    @Test
    fun parseEnvelopes_andPolarisPageInfo_extractPaginationCursors() {
        val commentsRoot = JsonParser.parseString(
            """
            {
              "result": {
                "items": [{"id": "c1", "text": "hello", "user": {"username": "alice"}}],
                "pageInfo": {"hasNextPage": true, "endCursor": "cur_next_12"}
              }
            }
            """.trimIndent()
        ).asJsonObject
        val commentsRes = RelayGatewayClient.parseCommentsEnvelope(commentsRoot)
        assertEquals(GatewayCallStatus.PARTIAL, commentsRes.status)
        assertTrue(commentsRes.hasNextPage)
        assertEquals("cur_next_12", commentsRes.nextCursor)

        val postsRoot = JsonParser.parseString(
            """
            {
              "result": {
                "items": [{"id": "p1", "shortcode": "ABC123", "type": "image", "url": "https://cdn.example.net/1.jpg"}],
                "pageInfo": {"hasNextPage": true, "endCursor": "post_cur_2"}
              }
            }
            """.trimIndent()
        ).asJsonObject
        val postsRes = RelayGatewayClient.parsePostsEnvelope(postsRoot)
        assertEquals(GatewayCallStatus.PARTIAL, postsRes.status)
        assertTrue(postsRes.hasNextPage)
        assertEquals("post_cur_2", postsRes.nextCursor)

        val polarisBody = """
            {
              "data": {
                "xdt_api__v1__media__media_id__comments__connection": {
                  "edges": [],
                  "page_info": {"has_next_page": true, "end_cursor": "polaris_cur_2"}
                }
              }
            }
        """.trimIndent()
        val (hasNext, endCursor) = com.instalogger.app.engine.InstagramContentParsers.extractCommentsPageInfo(polarisBody)
        assertTrue(hasNext)
        assertEquals("polaris_cur_2", endCursor)
    }

    @Test
    fun commentMediaNormalization_avatarsAndNestedReplies_workCleanly() {
        val helper = com.instalogger.app.engine.gateway.providers.ProviderHttpHelper
        assertTrue(helper.isAllowedMediaUrl("https://lookaside.fbsbx.com/sticker/123.webp"))
        assertTrue(helper.isAllowedMediaUrl("https://media.tenor.com/abc123/tenor.gif"))
        assertEquals(
            "https://media.giphy.com/media/3o7abKhOpu0NwenH3O/giphy.gif",
            helper.normalizeCommentMediaUrl("https://giphy.com/gifs/happy-dance-3o7abKhOpu0NwenH3O")
        )

        val envelope = JsonParser.parseString(
            """
            {
              "result": {
                "items": [
                  {
                    "id": "cm_1",
                    "text": "awesome",
                    "ownerUsername": "alice",
                    "ownerProfilePicUrl": "https://scontent.cdninstagram.com/alice_hd.jpg",
                    "gifUrl": "https://giphy.com/gifs/yay-3o7abKhOpu0NwenH3O",
                    "replies": [
                      {
                        "id": "cm_1_r1",
                        "text": "",
                        "ownerUsername": "bob",
                        "ownerProfilePicUrl": "https://scontent.cdninstagram.com/bob_hd.jpg",
                        "stickerUrl": "https://lookaside.fbsbx.com/sticker/555.webp"
                      }
                    ]
                  }
                ]
              }
            }
            """.trimIndent()
        ).asJsonObject

        val parsed = RelayGatewayClient.parseCommentsEnvelope(envelope)
        assertEquals(GatewayCallStatus.SUCCESS, parsed.status)
        assertEquals(2, parsed.data.size)

        val root = parsed.data.first { it.id == "cm_1" }
        assertEquals("https://scontent.cdninstagram.com/alice_hd.jpg", root.authorAvatarUrl)
        assertEquals("https://media.giphy.com/media/3o7abKhOpu0NwenH3O/giphy.gif", root.mediaAttachmentUrl)
        assertEquals("gif", root.mediaAttachmentType)
        assertTrue(root.hasGifOrMedia)

        val reply = parsed.data.first { it.id == "cm_1_r1" }
        assertEquals("cm_1", reply.parentCommentId)
        assertEquals("https://scontent.cdninstagram.com/bob_hd.jpg", reply.authorAvatarUrl)
        assertEquals("https://lookaside.fbsbx.com/sticker/555.webp", reply.mediaAttachmentUrl)
        assertEquals("sticker", reply.mediaAttachmentType)
    }

    @Test
    fun perKeyEnabledCapabilities_restrictsRoutingAndMapsAliasesCleanly() {
        val restricted = GatewayKeySlot(
            id = "k_scoped",
            label = "Highlights Only",
            maskedKey = "••••4321",
            provider = GatewayProviderId.APISH,
            plan = GatewayQuotaPlan.FREE,
            status = GatewayKeyStatus.ACTIVE,
            enabledCapabilities = setOf("highlights", "posts")
        )
        assertTrue(restricted.supports("highlights"))
        assertTrue(restricted.supports("highlight_items"))
        assertTrue(restricted.supports("posts"))
        assertTrue(restricted.supports("post_details"))
        assertFalse(restricted.supports("profiles"))
        assertFalse(restricted.supports("comments"))
        assertFalse(restricted.supports("stories"))

        val state = RelayGatewayState(
            keys = listOf(restricted),
            hasKey = true,
            mode = GatewayRoutingMode.FALLBACK
        )
        assertTrue(state.hasActiveKeyFor(GatewayFeature.HIGHLIGHTS))
        assertTrue(state.hasActiveKeyFor(GatewayFeature.POSTS))
        assertFalse(state.hasActiveKeyFor(GatewayFeature.COMMENTS))
        assertFalse(state.hasActiveKeyFor(GatewayFeature.PROFILES))

        // Enabling all top-level provider capabilities normalizes back to null (unrestricted)
        val allApish = setOf("profiles", "posts", "reels", "highlights", "comments")
        assertNull(RelayGatewayManager.normalizeEnabledCapabilities(allApish, GatewayProviderId.APISH))
    }

    @Test
    fun renewalSchedule_andArchiveAutomation_lifecycleEvaluatesCorrectly() {
        val nowMs = 1_780_000_000_000L

        assertEquals(0L, RelayGatewayManager.computeNextResetAtMs(GatewayResetPeriod.MANUAL, fromMs = nowMs))
        val dailyNext = RelayGatewayManager.computeNextResetAtMs(GatewayResetPeriod.DAILY, fromMs = nowMs)
        assertTrue(dailyNext > nowMs && dailyNext <= nowMs + 86_400_000L)

        val every10Next = RelayGatewayManager.computeNextResetAtMs(
            GatewayResetPeriod.EVERY_N_DAYS,
            intervalDays = 10,
            fromMs = nowMs
        )
        assertEquals(nowMs + 10L * 86_400_000L, every10Next)

        val monthlyNext = RelayGatewayManager.computeNextResetAtMs(
            GatewayResetPeriod.MONTHLY,
            dayOfMonth = 15,
            fromMs = nowMs
        )
        assertTrue(monthlyNext > nowMs)

        // 1. Exhausted key due for renewal resets usage & auto-reactivates
        val exhaustedDue = GatewayKeySlot(
            id = "k_due",
            label = "Monthly Key",
            maskedKey = "••••1111",
            provider = GatewayProviderId.EXTRACTO,
            plan = GatewayQuotaPlan.FREE,
            monthlyUsed = 2_500,
            status = GatewayKeyStatus.QUOTA_EXCEEDED,
            resetPeriod = GatewayResetPeriod.EVERY_N_DAYS,
            resetIntervalDays = 30,
            nextResetAtMs = nowMs - 1_000L,
            autoReactivateOnReset = true
        )
        val renewed = RelayGatewayManager.evaluateSlotLifecycle(exhaustedDue, "2026-06", "2026-06-01", nowMs)
        assertEquals(0, renewed.monthlyUsed)
        assertEquals(GatewayKeyStatus.ACTIVE, renewed.status)
        assertEquals(nowMs + 30L * 86_400_000L, renewed.nextResetAtMs)

        // 2. Archived key due for renewal auto-unarchives when autoUnarchiveOnReset=true
        val archivedOnReset = exhaustedDue.copy(
            id = "k_arch_reset",
            status = GatewayKeyStatus.ARCHIVED,
            autoUnarchiveOnReset = true
        )
        val restoredByReset = RelayGatewayManager.evaluateSlotLifecycle(archivedOnReset, "2026-06", "2026-06-01", nowMs)
        assertEquals(GatewayKeyStatus.ACTIVE, restoredByReset.status)
        assertEquals(0, restoredByReset.monthlyUsed)

        // 3. Archived key with scheduled autoUnarchiveAtMs <= nowMs restores cleanly
        val archivedScheduled = GatewayKeySlot(
            id = "k_arch_timer",
            label = "Standby",
            maskedKey = "••••2222",
            provider = GatewayProviderId.APISH,
            plan = GatewayQuotaPlan.FREE,
            monthlyUsed = 10,
            status = GatewayKeyStatus.ARCHIVED,
            resetPeriod = GatewayResetPeriod.MANUAL,
            autoUnarchiveAtMs = nowMs - 500L
        )
        val restoredByTimer = RelayGatewayManager.evaluateSlotLifecycle(archivedScheduled, "2026-06", "2026-06-01", nowMs)
        assertEquals(GatewayKeyStatus.ACTIVE, restoredByTimer.status)
        assertEquals(0L, restoredByTimer.autoUnarchiveAtMs)

        // 4. Standby Hot-Swap promotability check
        val standbyHotSwap = GatewayKeySlot(
            id = "k_swap",
            label = "HotSwap",
            maskedKey = "••••3333",
            provider = GatewayProviderId.APISH,
            plan = GatewayQuotaPlan.FREE,
            monthlyUsed = 0,
            status = GatewayKeyStatus.ARCHIVED,
            autoUnarchiveWhenPoolExhausted = true
        )
        assertFalse(standbyHotSwap.isUsable(nowMs))
        assertTrue(standbyHotSwap.isStandbyPromotable(nowMs))

        // 5. Auto-archive when quota reaches limit
        val autoArchiveFull = GatewayKeySlot(
            id = "k_autoarch",
            label = "AutoArch",
            maskedKey = "••••4444",
            provider = GatewayProviderId.APISH,
            plan = GatewayQuotaPlan.FREE,
            monthlyUsed = 1_000,
            status = GatewayKeyStatus.ACTIVE,
            resetPeriod = GatewayResetPeriod.MANUAL,
            autoArchiveOnExhausted = true
        )
        val archivedAfterFull = RelayGatewayManager.evaluateSlotLifecycle(autoArchiveFull, "2026-06", "2026-06-01", nowMs)
        assertEquals(GatewayKeyStatus.ARCHIVED, archivedAfterFull.status)
    }
}




