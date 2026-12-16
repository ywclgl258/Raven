package com.raven.app.core.media.reader

import com.raven.app.core.model.ImageUpscaleMode
import org.junit.Assert.assertEquals
import org.junit.Test

class ImageUpscalerTest {

    @Test
    fun `upscaleOutputPixelBudget respects low ram ceiling and mode factor`() {
        assertEquals(4_000_000L, upscaleOutputPixelBudget(4_000_000L, ImageUpscaleMode.OFF, false))
        assertEquals(16_000_000L, upscaleOutputPixelBudget(8_000_000L, ImageUpscaleMode.X2, false))
        assertEquals(6_000_000L, upscaleOutputPixelBudget(4_000_000L, ImageUpscaleMode.X2, true))
    }

    @Test
    fun `upscaleOutputPixelBudget never drops below the one megapixel floor`() {
        assertEquals(2_000_000L, upscaleOutputPixelBudget(1_000_000L, ImageUpscaleMode.X2, false))
        assertEquals(1_000_000L, upscaleOutputPixelBudget(1_000_000L, ImageUpscaleMode.OFF, false))
    }

    @Test
    fun fourTimesFitsTheOutputBudgetBeforeAllocating() {
        assertEquals(16_000_000L, upscaleOutputPixelBudget(4_000_000L, ImageUpscaleMode.X4, false))
        assertEquals(6_000_000L, upscaleOutputPixelBudget(4_000_000L, ImageUpscaleMode.X4, true))
        assertEquals(768 to 1024, quickSrInputSize(768, 1024, 4, 16_000_000L))
        assertEquals(384 to 512, quickSrInputSize(384, 512, 4, 6_000_000L))
        val (w, h) = checkNotNull(quickSrInputSize(900, 1200, 4, 6_000_000L))
        assertEquals(true, w * h * 16 <= 6_000_000)
        assertEquals(true, w * 4 > 900 && h * 4 > 1200)
        assertEquals(null, quickSrInputSize(0, 0, 2, 6_000_000L))
        assertEquals(null, quickSrInputSize(3000, 3000, 4, 6_000_000L))
    }
}
