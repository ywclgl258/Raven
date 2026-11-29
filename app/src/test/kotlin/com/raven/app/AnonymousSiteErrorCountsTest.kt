package com.raven.app

import com.raven.app.core.model.SiteId
import com.raven.app.core.network.SiteErrorType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnonymousSiteErrorCountsTest {
    @Test
    fun `counts failures by site type mirror and status`() {
        val counts = AnonymousSiteErrorCounts()
        counts.record(SiteId.EHENTAI, SiteErrorType.NETWORK, "Mirror.Example", 503)
        counts.record(SiteId.EHENTAI, SiteErrorType.NETWORK, "mirror.example", 503)
        counts.record(SiteId.EHENTAI, SiteErrorType.NETWORK, "mirror.example", 502)
        counts.record(SiteId.EHENTAI, SiteErrorType.TLS_ERROR, "mirror.example", null)
        counts.record(SiteId.EHENTAI, SiteErrorType.NETWORK, "other.example", 503)
        counts.record(SiteId.EXHENTAI, SiteErrorType.NETWORK, "mirror.example", 503)

        assertEquals(
            listOf(
                "ehentai · NETWORK · mirror.example · HTTP 503 · 2",
                "ehentai · NETWORK · mirror.example · HTTP 502 · 1",
                "ehentai · TLS_ERROR · mirror.example · — · 1",
                "ehentai · NETWORK · other.example · HTTP 503 · 1",
                "exhentai · NETWORK · mirror.example · HTTP 503 · 1",
            ),
            requireNotNull(counts.summary()).lines().drop(1),
        )
    }

    @Test
    fun `rejects unregistered site IDs and discards URL and account data`() {
        val counts = AnonymousSiteErrorCounts()
        counts.record(SiteId("private-user"), SiteErrorType.AUTH_REQUIRED, "mirror.example", 401)
        assertNull(counts.summary())
        counts.record(
            SiteId.IWARA,
            SiteErrorType.PARSE_ERROR,
            "https://private-user@mirror.example/private-title?q=private-search",
            700,
        )
        val summary = requireNotNull(counts.summary())
        assertEquals("iwara · PARSE_ERROR · — · — · 1", summary.lines().last())
        assertFalse(summary.contains("private-"))
        counts.clear()
        assertNull(counts.summary())
    }

    @Test
    fun `bounds key storage while keeping counts for existing groups`() {
        val counts = AnonymousSiteErrorCounts()
        for (index in 1..130) {
            counts.record(SiteId.IWARA, SiteErrorType.NETWORK, "mirror$index.example", 500)
        }
        counts.record(SiteId.IWARA, SiteErrorType.NETWORK, "mirror1.example", 500)

        val lines = requireNotNull(counts.summary()).lines()
        assertEquals(130, lines.size)
        assertTrue(lines[1].endsWith("mirror1.example · HTTP 500 · 2"))
        assertTrue(lines.last().endsWith("2 次"))
    }
}
