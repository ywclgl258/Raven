package com.raven.app.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageUpscaleModelsTest {

    @Test
    fun `fromFactor maps supported factors to their modes`() {
        assertEquals(ImageUpscaleMode.OFF, ImageUpscaleMode.fromFactor(1))
        assertEquals(ImageUpscaleMode.X2, ImageUpscaleMode.fromFactor(2))
    }

    @Test
    fun `fromFactor degrades retired four and eight x factors to off instead of crashing`() {
        assertEquals(ImageUpscaleMode.OFF, ImageUpscaleMode.fromFactor(4))
        assertEquals(ImageUpscaleMode.OFF, ImageUpscaleMode.fromFactor(8))
    }

    @Test
    fun `fromFactor degrades unknown factors to off`() {
        assertEquals(ImageUpscaleMode.OFF, ImageUpscaleMode.fromFactor(0))
        assertEquals(ImageUpscaleMode.OFF, ImageUpscaleMode.fromFactor(-1))
        assertEquals(ImageUpscaleMode.OFF, ImageUpscaleMode.fromFactor(99))
    }
}
