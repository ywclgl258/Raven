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
}
