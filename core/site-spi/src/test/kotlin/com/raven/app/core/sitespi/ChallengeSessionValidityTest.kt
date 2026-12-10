package com.raven.app.core.sitespi

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChallengeSessionValidityTest {

    private fun session(updatedAt: Long) = ChallengeSession(
        clearanceCookie = "clearance-value",
        userAgent = "RavenTest/1.0",
        updatedAt = updatedAt,
        issuingOrigin = "https://example.test",
    )

    @Test
    fun `stays valid inside the cloudflare passage window and expires at the cap`() {
        val now = 1_700_000_000_000L

        assertTrue(session(now - 29 * 60_000L).isValid(now))
        assertFalse(session(now - 30 * 60_000L).isValid(now))
        assertFalse(session(now - 31 * 60_000L).isValid(now))
    }

    @Test
    fun `requires clearance user agent and issuing origin`() {
        val now = 1_700_000_000_000L

        assertFalse(session(now).copy(clearanceCookie = " ").isValid(now))
        assertFalse(session(now).copy(userAgent = "").isValid(now))
        assertFalse(session(now).copy(issuingOrigin = null).isValid(now))
    }
}
