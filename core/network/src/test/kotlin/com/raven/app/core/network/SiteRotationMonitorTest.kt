package com.raven.app.core.network

import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteRotationMonitorTest {

    @Test
    fun recordsKnownAndUnknownHttpsHostRotationsAndIgnoresSameOrWwwAliases() {
        var now = 1_000L
        val monitor = SiteRotationMonitor(clockMs = { now })

        assertNull(monitor.observe(SiteId.HANIME1, "hanime1.me", "https://hanime1.me/watch?v=1", listOf("hanime1.me")))
        assertNull(monitor.observe(SiteId.HANIME1, "hanime1.me", "https://www.hanime1.me/", listOf("hanime1.me")))
        assertNull(monitor.observe(SiteId.HANIME1, "hanime1.me", "http://hanimeone.me/", listOf("hanimeone.me")))

        val known = monitor.observe(
            SiteId.HANIME1,
            "hanime1.me",
            "https://hanimeone.me/search",
            listOf("hanime1.me", "hanimeone.me"),
        )
        assertNotNull(known)
        assertEquals("hanime1.me", known!!.fromHost)
        assertEquals("hanimeone.me", known.toHost)
        assertEquals(1_000L, known.observedAtMs)
        assertTrue(known.isKnownMirror)
        assertEquals(known, monitor.rotationFor(SiteId.HANIME1))

        now = 2_000L
        val unknown = monitor.observe(
            SiteId.MISSAV,
            "missav.ws",
            "https://missav-next.example/new",
            listOf("missav.ws", "missav.media"),
        )
        assertNotNull(unknown)
        assertFalse(unknown!!.isKnownMirror)
        assertEquals("missav-next.example", unknown.toHost)

        monitor.clear(SiteId.HANIME1)
        assertNull(monitor.rotationFor(SiteId.HANIME1))
        assertEquals(unknown, monitor.rotationFor(SiteId.MISSAV))

        monitor.clearAll()
        assertNull(monitor.rotationFor(SiteId.MISSAV))
    }
}
