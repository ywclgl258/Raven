package com.raven.app.core.media.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class GalleryDecodeBudgetTest {
    @Test
    fun `low RAM takes priority over tablet size`() {
        assertEquals(3_000_000L, galleryDecodePixelBudget(true, 319, 600))
        assertEquals(4_000_000L, galleryDecodePixelBudget(true, 320, 840))
    }

    @Test
    fun `tablet density selects between six and eight megapixels`() {
        assertEquals(6_000_000L, galleryDecodePixelBudget(false, 319, 600))
        assertEquals(8_000_000L, galleryDecodePixelBudget(false, 320, 600))
    }

    @Test
    fun `phones and unknown configurations use the standard budget`() {
        assertEquals(4_000_000L, galleryDecodePixelBudget(false, 480, 599))
        assertEquals(4_000_000L, galleryDecodePixelBudget(false, 0, 0))
    }

    @Test
    fun `decoder sampling accounts for rounding on odd edges`() {
        val budget = galleryDecodePixelBudget(true, 320, 600)
        assertEquals(2, ImageStructureValidator.computeInSampleSize(5_000, 3_200, budget))
        assertEquals(4, ImageStructureValidator.computeInSampleSize(5_001, 3_200, budget))
    }
}
