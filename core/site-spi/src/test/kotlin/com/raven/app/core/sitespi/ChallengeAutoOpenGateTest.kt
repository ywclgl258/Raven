package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteId
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChallengeAutoOpenGateTest {

    private val site = SiteId.COSERSLOVE
    private val other = SiteId.JAVMENU

    @Test
    fun `opens once per site and suppresses repeats inside the cooldown`() {
        val gate = ChallengeAutoOpenGate(cooldownMs = 60_000L)

        assertTrue(gate.tryAcquire(site, nowMs = 1_000_000L))
        assertFalse(gate.tryAcquire(site, nowMs = 1_000_001L))
        assertFalse(gate.tryAcquire(site, nowMs = 1_059_999L))
    }

    @Test
    fun `reopens after the cooldown and tracks sites independently`() {
        val gate = ChallengeAutoOpenGate(cooldownMs = 60_000L)

        assertTrue(gate.tryAcquire(site, nowMs = 1_000_000L))
        assertTrue(gate.tryAcquire(other, nowMs = 1_000_000L))
        assertTrue(gate.tryAcquire(site, nowMs = 1_060_000L))
        assertFalse(gate.tryAcquire(other, nowMs = 1_030_000L))
    }

    @Test
    fun `clock rollback does not suppress a new attempt and clear releases the site`() {
        val gate = ChallengeAutoOpenGate(cooldownMs = 60_000L)

        assertTrue(gate.tryAcquire(site, nowMs = 1_000_000L))
        assertTrue(gate.tryAcquire(site, nowMs = 900_000L))

        gate.clear(site)
        assertTrue(gate.tryAcquire(site, nowMs = 1_000_002L))
    }
}
