package com.raven.app.core.media.reader

import com.raven.app.core.model.ImageUpscaleMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageUpscalerTest {

    @Test
    fun `computeUpscaleTargetSize scales cleanly within edge and pixel caps`() {
        assertEquals(1600 to 1200, computeUpscaleTargetSize(800, 600, 2, 16_000_000L))
        assertEquals(3200 to 2400, computeUpscaleTargetSize(800, 600, 4, 16_000_000L))

        val (w8, h8) = computeUpscaleTargetSize(800, 600, 8, 16_000_000L, maxEdgePx = 4096)
        assertTrue(w8 <= 4096 && h8 <= 4096)
        assertTrue(w8.toLong() * h8.toLong() <= 16_000_000L)
        assertTrue(w8 > 800 && h8 > 600)
    }

    @Test
    fun `computeUpscaleTargetSize never shrinks source bitmap`() {
        val (w, h) = computeUpscaleTargetSize(5000, 3000, 2, 16_000_000L, maxEdgePx = 4096)
        assertEquals(5000 to 3000, w to h)
    }

    @Test
    fun `computeUpscaleTargetSize preserves aspect and edge cap for tall webtoon strips`() {
        val (w, h) = computeUpscaleTargetSize(600, 4500, 2, 16_000_000L)
        assertTrue(w > 600 && h > 4500)
        assertTrue(h <= DEFAULT_UPSCALE_MAX_EDGE_PX)
        assertEquals(600.0 / 4500.0, w.toDouble() / h, 0.005)
    }

    @Test
    fun `computeUpscaleTargetSize rejects a target that would squash one axis`() {
        val (w, h) = computeUpscaleTargetSize(100, 100_000, 2, 16_000_000L, maxEdgePx = 8192)
        assertEquals(100 to 100_000, w to h)
    }

    @Test
    fun `upscaleOutputPixelBudget respects low ram ceiling and mode factor`() {
        assertEquals(4_000_000L, upscaleOutputPixelBudget(4_000_000L, ImageUpscaleMode.OFF, false))
        assertEquals(16_000_000L, upscaleOutputPixelBudget(8_000_000L, ImageUpscaleMode.X4, false))
        assertEquals(6_000_000L, upscaleOutputPixelBudget(4_000_000L, ImageUpscaleMode.X8, true))
    }
}
