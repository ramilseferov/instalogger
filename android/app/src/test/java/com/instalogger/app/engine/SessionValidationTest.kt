package com.instalogger.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionValidationTest {

    @Test
    fun extractSessionId_parsesStandardAndQuotedCookies() {
        assertEquals(
            "1234567890%3Aabcdef",
            SessionManager.extractSessionId("csrftoken=abc; sessionid=1234567890%3Aabcdef; ds_user_id=42")
        )
        assertEquals(
            "9876543210xyz",
            SessionManager.extractSessionId("SESSIONID=\"9876543210xyz\"; mid=abc")
        )
        assertNull(SessionManager.extractSessionId("csrftoken=abc; ds_user_id=42"))
        assertNull(SessionManager.extractSessionId(""))
        assertNull(SessionManager.extractSessionId(null))
    }

    @Test
    fun isValidCookieString_rejectsPlaceholdersAndShortSessionIds() {
        assertTrue(SessionManager.isValidCookieString("sessionid=12345678; csrftoken=xyz"))
        assertFalse(SessionManager.isValidCookieString("sessionid=deleted; csrftoken=xyz"))
        assertFalse(SessionManager.isValidCookieString("sessionid=DELETED"))
        assertFalse(SessionManager.isValidCookieString("sessionid=null"))
        assertFalse(SessionManager.isValidCookieString("sessionid=short"))
        assertFalse(SessionManager.isValidCookieString("csrftoken=onlytoken"))
        assertFalse(SessionManager.isValidCookieString(null))
    }
}
