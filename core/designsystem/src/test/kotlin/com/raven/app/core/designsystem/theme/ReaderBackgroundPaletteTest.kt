package com.raven.app.core.designsystem.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderBackgroundPaletteTest {

    @Test
    fun `ids round trip and unknown ids fall back to obsidian`() {
        ReaderBackgroundPalette.entries.forEach { palette ->
            assertEquals(palette, ReaderBackgroundPalette.fromId(palette.id.lowercase()))
        }
        assertEquals(ReaderBackgroundPalette.OBSIDIAN, ReaderBackgroundPalette.fromId(null))
        assertEquals(ReaderBackgroundPalette.OBSIDIAN, ReaderBackgroundPalette.fromId("nope"))
    }

    @Test
    fun `obsidian follows the live theme while fixed palettes keep their canvas`() {
        val fallback = RavenExtendedColors(canvas = androidx.compose.ui.graphics.Color(0xFF123456))
        assertEquals(fallback.canvas, ReaderBackgroundPalette.OBSIDIAN.resolvePalette(fallback).canvas)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFF2E7D0), ReaderBackgroundPalette.SEPIA.resolvePalette(fallback).canvas)
    }

    @Test
    fun `only dark canvases support smart edge`() {
        val fallback = RavenExtendedColors()
        assertTrue(ReaderBackgroundPalette.OBSIDIAN.resolvePalette(fallback).supportsSmartEdge)
        assertTrue(ReaderBackgroundPalette.DARK_GRAY.resolvePalette(fallback).supportsSmartEdge)
        assertFalse(ReaderBackgroundPalette.PAPER.resolvePalette(fallback).supportsSmartEdge)
        assertFalse(ReaderBackgroundPalette.WHITE.resolvePalette(fallback).supportsSmartEdge)
    }
}
