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
}
