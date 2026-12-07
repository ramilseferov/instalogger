package com.instalogger.app.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileValidationTest {

    @Test
    fun isValidInstagramUsername_validatesFormatStrict() {
        assertTrue(InstagramEngine.isValidInstagramUsername("instagram"))
        assertTrue(InstagramEngine.isValidInstagramUsername("sample.user"))
        assertTrue(InstagramEngine.isValidInstagramUsername("demo_account_"))
        assertTrue(InstagramEngine.isValidInstagramUsername("user_123.test"))

        assertFalse(InstagramEngine.isValidInstagramUsername(""))
        assertFalse(InstagramEngine.isValidInstagramUsername("   "))
        assertFalse(InstagramEngine.isValidInstagramUsername(".leadingdot"))
        assertFalse(InstagramEngine.isValidInstagramUsername("trailingdot."))
        assertFalse(InstagramEngine.isValidInstagramUsername("double..dot"))
        assertFalse(InstagramEngine.isValidInstagramUsername("has space"))
        assertFalse(InstagramEngine.isValidInstagramUsername("bad@char"))
        assertFalse(InstagramEngine.isValidInstagramUsername("a".repeat(31)))
    }

    @Test
    fun isPlausibleProfileSnapshot_rejectsEmptyFake00ShellAndAcceptsRealProfiles() {
        val fakeEmptyShell = InstagramProfileSnapshot(
            username = "definitely_nonexistent_xyz",
            instagramId = null,
            fullName = "",
            biography = "",
            isPrivate = false,
            followedByViewer = false,
            followersCount = 0L,
            followingCount = 0L,
            mediaCount = 0L,
            profilePicUrl = null
        )
        assertFalse(InstagramEngine.isPlausibleProfileSnapshot(fakeEmptyShell))

        val genericTitleShell = fakeEmptyShell.copy(fullName = "Instagram")
        assertFalse(InstagramEngine.isPlausibleProfileSnapshot(genericTitleShell))

        // Real brand-new 0/0 account HAS a numeric instagramId or avatar
        val realBrandNewAccount = fakeEmptyShell.copy(instagramId = "68123456789")
        assertTrue(InstagramEngine.isPlausibleProfileSnapshot(realBrandNewAccount))

        val realAvatarOnly = fakeEmptyShell.copy(profilePicUrl = "https://scontent.cdninstagram.com/v/avatar.jpg")
        assertTrue(InstagramEngine.isPlausibleProfileSnapshot(realAvatarOnly))

        val realCountersAccount = fakeEmptyShell.copy(followersCount = 42L, followingCount = 10L)
        assertTrue(InstagramEngine.isPlausibleProfileSnapshot(realCountersAccount))
    }

    @Test
    fun isHtmlNotFoundPage_detectsInstagram404Pages() {
        assertTrue(
            InstagramEngine.isHtmlNotFoundPage(
                "<html><title>Page not found • Instagram</title><body>Sorry, this page isn't available.</body></html>"
            )
        )
        assertTrue(
            InstagramEngine.isHtmlNotFoundPage(
                """{"httpError":true,"status":"fail","message":"The link you followed may be broken"}"""
            )
        )
        assertFalse(
            InstagramEngine.isHtmlNotFoundPage(
                """<html><title>Sample Creator (@sample) • Instagram photos and videos</title></html>"""
            )
        )
    }

    @Test
    fun ssrProfileOrder_prioritizesLastWorkingProfileWithoutDuplicates() {
        org.junit.Assert.assertEquals(listOf(0, 1, 2), InstagramEngine.ssrProfileOrder(0, 3))
        org.junit.Assert.assertEquals(listOf(1, 0, 2), InstagramEngine.ssrProfileOrder(1, 3))
        org.junit.Assert.assertEquals(listOf(2, 0, 1), InstagramEngine.ssrProfileOrder(2, 3))
        org.junit.Assert.assertEquals(listOf(0, 1, 2), InstagramEngine.ssrProfileOrder(-5, 3))
        org.junit.Assert.assertEquals(listOf(2, 0, 1), InstagramEngine.ssrProfileOrder(99, 3))
    }

    @Test
    fun decodeHtmlEntities_decodesNumericHexAndNamedEntitiesCleanly() {
        org.junit.Assert.assertEquals(
            "Azər Test (@sample.user) • Instagram",
            InstagramEngine.decodeHtmlEntities("Az&#x259;r Test (&#064;sample.user) &#x2022; Instagram")
        )
        org.junit.Assert.assertEquals(
            "A & B \"quoted\"",
            InstagramEngine.decodeHtmlEntities("A &amp; B &quot;quoted&quot;")
        )
    }

    @Test
    fun computeBackoffDelayMs_scalesAnonymousBackoffWithJitterAndCapsAt15Minutes() {
        val nf = com.instalogger.app.service.InstaLoggerForegroundService.computeBackoffDelayMs(
            failCount = 1,
            isNotFound = true,
            isPureAnonymous = true,
            jitterFraction = 0.0
        )
        org.junit.Assert.assertEquals(1_800_000L, nf)

        val anon1 = com.instalogger.app.service.InstaLoggerForegroundService.computeBackoffDelayMs(
            failCount = 1,
            isNotFound = false,
            isPureAnonymous = true,
            jitterFraction = 0.0
        )
        val anon5 = com.instalogger.app.service.InstaLoggerForegroundService.computeBackoffDelayMs(
            failCount = 5,
            isNotFound = false,
            isPureAnonymous = true,
            jitterFraction = 0.0
        )
        val anonJittered = com.instalogger.app.service.InstaLoggerForegroundService.computeBackoffDelayMs(
            failCount = 5,
            isNotFound = false,
            isPureAnonymous = true,
            jitterFraction = 0.15
        )
        org.junit.Assert.assertEquals(60_000L, anon1)
        org.junit.Assert.assertEquals(900_000L, anon5)
        org.junit.Assert.assertEquals(1_035_000L, anonJittered)

        val auth5 = com.instalogger.app.service.InstaLoggerForegroundService.computeBackoffDelayMs(
            failCount = 5,
            isNotFound = false,
            isPureAnonymous = false,
            jitterFraction = 0.0
        )
        org.junit.Assert.assertEquals(300_000L, auth5)
    }

    @Test
    fun parseProfileAndPostsFromEmbedHtml_extractsPublicProfileAndMediaWithBioUnavailable() {
        val engine = InstagramEngine(context = null, relayGatewayClient = null)
        val innerJson = """{"context":{"username":"sample_creator","full_name":"Sample Creator","owner_id":"1000000101","profile_pic_url":"https://scontent.cdninstagram.com/v/avatar_demo.jpg","followers_count":5160597,"posts_count":22,"has_public_story":true,"graphql_media":[{"shortcode_media":{"id":"9001","shortcode":"AbCdEf123","is_video":false,"display_url":"https://scontent.cdninstagram.com/v/post1.jpg","taken_at_timestamp":1765000000,"edge_liked_by":{"count":4200},"edge_media_to_comment":{"count":88},"edge_media_to_caption":{"edges":[{"node":{"text":"Hello from embed"}}]},"owner":{"id":"1000000101","username":"sample_creator","is_private":false},"edge_sidecar_to_children":{"edges":[{"node":{"is_video":false,"display_url":"https://scontent.cdninstagram.com/v/s1.jpg","dimensions":{"width":1080,"height":1080}}},{"node":{"is_video":true,"display_url":"https://scontent.cdninstagram.com/v/s2.jpg","video_url":"https://scontent.cdninstagram.com/v/s2.mp4","dimensions":{"width":1080,"height":1920}}}]}}}]}}"""
        val escapedInner = com.google.gson.Gson().toJson(innerJson)
        val html = """<html><body><script>window.__data={"contextJSON":$escapedInner};</script></body></html>"""

        val (snap, posts) = engine.parseProfileAndPostsFromEmbedHtml(html, "sample_creator")
        org.junit.Assert.assertNotNull(snap)
        org.junit.Assert.assertEquals("sample_creator", snap!!.username)
        org.junit.Assert.assertEquals("1000000101", snap.instagramId)
        org.junit.Assert.assertEquals("Sample Creator", snap.fullName)
        org.junit.Assert.assertEquals(5160597L, snap.followersCount)
        org.junit.Assert.assertEquals(22L, snap.mediaCount)
        assertFalse(snap.isPrivate)
        assertFalse(snap.biographyAvailable)

        org.junit.Assert.assertEquals(1, posts.size)
        org.junit.Assert.assertEquals("AbCdEf123", posts[0].shortcode)
        org.junit.Assert.assertEquals("carousel", posts[0].mediaType)
        org.junit.Assert.assertEquals("Hello from embed", posts[0].caption)
        org.junit.Assert.assertEquals(4200, posts[0].likeCount)
        org.junit.Assert.assertEquals(88, posts[0].commentCount)
        org.junit.Assert.assertEquals(2, posts[0].slides.size)
    }

    @Test
    fun parseProfileAndPostsFromEmbedHtml_rejectsMismatchAndHandlesBrokenEmbedWithoutThrowing() {
        val engine = InstagramEngine(context = null, relayGatewayClient = null)
        val innerJson = """{"context":{"username":"other_account","owner_id":"1000000202","followers_count":100}}"""
        val escapedInner = com.google.gson.Gson().toJson(innerJson)
        val mismatchHtml = """<html><body><script>{"contextJSON":$escapedInner}</script></body></html>"""

        val (mismatchSnap, mismatchPosts) = engine.parseProfileAndPostsFromEmbedHtml(mismatchHtml, "sample_creator")
        org.junit.Assert.assertNull(mismatchSnap)
        assertTrue(mismatchPosts.isEmpty())

        val brokenHtml = """<html><body><div class="EmbedBrokenMedia">The link to this profile may be broken.</div></body></html>"""
        val (brokenSnap, brokenPosts) = engine.parseProfileAndPostsFromEmbedHtml(brokenHtml, "private_account_demo")
        org.junit.Assert.assertNull(brokenSnap)
        assertTrue(brokenPosts.isEmpty())
    }

    @Test
    fun anonymousRleCircuitBreaker_scalesProgressivelyAndSupportsSingleCanaryProbe() {
        InstagramEngine.clearAnonymousCooldowns()
        org.junit.Assert.assertEquals(300_000L, InstagramEngine.computeAnonymousRleCooldownMs(1))
        org.junit.Assert.assertEquals(600_000L, InstagramEngine.computeAnonymousRleCooldownMs(2))
        org.junit.Assert.assertEquals(1_200_000L, InstagramEngine.computeAnonymousRleCooldownMs(3))
        org.junit.Assert.assertEquals(1_800_000L, InstagramEngine.computeAnonymousRleCooldownMs(4))
        org.junit.Assert.assertEquals(1_800_000L, InstagramEngine.computeAnonymousRleCooldownMs(9))

        val t0 = System.currentTimeMillis()
        val cool1 = InstagramEngine.recordAnonymousRleHit(t0)
        org.junit.Assert.assertEquals(300_000L, cool1)
        org.junit.Assert.assertEquals(1, InstagramEngine.getAnonymousRleStrikes())
        assertTrue(InstagramEngine.getAnonymousRleRemainingMs(t0) >= 299_000L)

        // Manual refresh allows 1 canary probe while preserving strike count
        InstagramEngine.allowSingleAnonymousProbe()
        org.junit.Assert.assertEquals(0L, InstagramEngine.getAnonymousRleRemainingMs(t0))
        org.junit.Assert.assertEquals(1, InstagramEngine.getAnonymousRleStrikes())

        // If canary still hits login_wall, cooldown escalates to 10m
        val cool2 = InstagramEngine.recordAnonymousRleHit(t0)
        org.junit.Assert.assertEquals(600_000L, cool2)
        org.junit.Assert.assertEquals(2, InstagramEngine.getAnonymousRleStrikes())

        // Success resets circuit breaker completely
        InstagramEngine.clearAnonymousRleSuccess()
        org.junit.Assert.assertEquals(0L, InstagramEngine.getAnonymousRleRemainingMs(t0))
        org.junit.Assert.assertEquals(0, InstagramEngine.getAnonymousRleStrikes())
    }
}
