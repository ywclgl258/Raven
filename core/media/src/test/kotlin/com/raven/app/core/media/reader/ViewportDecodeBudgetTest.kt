package com.raven.app.core.media.reader

import org.junit.Assert.assertEquals
import org.junit.Test

/** Guards the viewport-derived decode budget used by the reader. */
class ViewportDecodeBudgetTest {

    @Test
    fun viewportBudgetIsClampedToDeviceBudget() {
        assertEquals(2_000_000L, effectiveDecodePixelBudget(deviceBudget = 4_000_000L, viewportBudget = 2_000_000L))
        assertEquals(8_000_000L, effectiveDecodePixelBudget(deviceBudget = 8_000_000L, viewportBudget = 12_000_000L))
    }

    @Test
    fun missingOrZeroViewportKeepsDeviceBudget() {
        assertEquals(4_000_000L, effectiveDecodePixelBudget(4_000_000L, null))
        assertEquals(4_000_000L, effectiveDecodePixelBudget(4_000_000L, 0L))
    }

    @Test
    fun tinyViewportUsesFloorInsteadOfGoingBlurry() {
        assertEquals(MIN_VIEWPORT_DECODE_PIXELS, effectiveDecodePixelBudget(8_000_000L, 100_000L))
        assertEquals(1_000_000L, effectiveDecodePixelBudget(1_000_000L, 100_000L))
    }
}
