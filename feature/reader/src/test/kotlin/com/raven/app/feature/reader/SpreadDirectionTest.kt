package com.raven.app.feature.reader

import com.raven.app.core.media.reader.SpreadNavigator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpreadDirectionTest {

    // ---- RTL resolution ----

    @Test
    fun `japanese originals default to right-to-left facing pages`() {
        assertTrue(resolveSpreadRtl(explicitRtl = null, language = "japanese"))
        assertTrue(resolveSpreadRtl(explicitRtl = null, language = "日本語"))
        assertTrue(resolveSpreadRtl(explicitRtl = null, language = "Japanese / 日本語"))
        assertTrue(resolveSpreadRtl(explicitRtl = null, language = "JP"))
    }

    @Test
    fun `chinese, english and blank languages stay left-to-right`() {
        assertFalse(resolveSpreadRtl(explicitRtl = null, language = "chinese"))
        assertFalse(resolveSpreadRtl(explicitRtl = null, language = "english"))
        assertFalse(resolveSpreadRtl(explicitRtl = null, language = ""))
        assertFalse(resolveSpreadRtl(explicitRtl = null, language = null))
    }

    @Test
    fun `explicit session override always wins over the language default`() {
        assertTrue(resolveSpreadRtl(explicitRtl = true, language = "chinese"))
        assertFalse(resolveSpreadRtl(explicitRtl = false, language = "japanese"))
    }

    // ---- Render order ----

    @Test
    fun `rtl mirrors a facing pair so the low page sits on the right`() {
        assertEquals(listOf(3, 2), spreadRenderPages(listOf(2, 3), rtl = true))
        assertEquals(listOf(2, 3), spreadRenderPages(listOf(2, 3), rtl = false))
    }

    @Test
    fun `solo covers and pages keep their single column in both directions`() {
        assertEquals(listOf(1), spreadRenderPages(listOf(1), rtl = true))
        assertEquals(listOf(1), spreadRenderPages(listOf(1), rtl = false))
    }

    @Test
    fun `rtl render order mirrors the navigator pairs without disturbing page pairing`() {
        val nav = SpreadNavigator(pages = (1..6).toList(), spread = 2, combineCover = false)
        // Cover stays solo, the remaining facing pages pair 2-3, 4-5, then 6.
        assertEquals(listOf(listOf(1), listOf(2, 3), listOf(4, 5), listOf(6)), nav.sheets)
        assertEquals(listOf(3, 2), spreadRenderPages(nav.sheets[1], rtl = true))
        assertEquals(listOf(5, 4), spreadRenderPages(nav.sheets[2], rtl = true))
        // Navigation is still page-based: forward from the low page of the pair.
        assertEquals(4, nav.adjacentPage(currentPage = 2, forward = true))
    }

    @Test
    fun `shift by one keeps the cover solo before mirroring`() {
        val nav = SpreadNavigator(pages = (1..6).toList(), spread = 2, combineCover = false, shiftByOne = true)
        assertEquals(listOf(listOf(1, 2), listOf(3, 4), listOf(5, 6)), nav.sheets)
        assertEquals(listOf(4, 3), spreadRenderPages(nav.sheets[1], rtl = true))
    }

    // ---- Tap-zone mirroring ----

    @Test
    fun `rtl spread taps mirror the classic left and right zones`() {
        val classic = TapZoneConfig(TapZonePreset.CLASSIC)
        assertEquals(TapZoneAction.PREVIOUS, resolveTapZoneAction(0.1f, 0.5f, classic, isRtl = false))
        assertEquals(TapZoneAction.NEXT, resolveTapZoneAction(0.9f, 0.5f, classic, isRtl = false))
        assertEquals(TapZoneAction.NEXT, resolveTapZoneAction(0.1f, 0.5f, classic, isRtl = true))
        assertEquals(TapZoneAction.PREVIOUS, resolveTapZoneAction(0.9f, 0.5f, classic, isRtl = true))
    }
}
