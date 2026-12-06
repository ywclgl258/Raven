package com.raven.app.core.designsystem

import com.raven.app.core.designsystem.theme.RavenMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Checks the relative duration of status and content transitions and the bounds of stagger delays.
 */
class RavenMotionRhythmTest {

    @Test
    fun `label exits are shorter than label and content entrances`() {
        assertTrue(RavenMotion.LABEL_EXIT_MS < RavenMotion.LABEL_SWAP_MS)
        assertTrue(RavenMotion.LABEL_SWAP_MS <= RavenMotion.CONTENT_REVEAL_MS)
        assertTrue(RavenMotion.CONTENT_REVEAL_MS < RavenMotion.PUSH_TRANSITION_DURATION_MS)
        assertTrue(RavenMotion.LABEL_EXIT_MS <= 140)
        assertEquals(70, RavenMotion.LABEL_SWAP_START_MS)
        assertEquals(110, RavenMotion.CONTENT_REVEAL_START_MS)
        assertEquals(370, RavenMotion.VERTICAL_RHYTHM_TOTAL_MS)
    }

    @Test
    fun `stagger only delays the first screenful`() {
        assertEquals(0, RavenMotion.listStaggerDelayMs(0))
        assertEquals(RavenMotion.STAGGER_STEP_MS, RavenMotion.listStaggerDelayMs(1))
        assertEquals(
            RavenMotion.STAGGER_STEP_MS * (RavenMotion.STAGGER_MAX_ITEMS - 1),
            RavenMotion.listStaggerDelayMs(RavenMotion.STAGGER_MAX_ITEMS - 1),
        )
        assertEquals(0, RavenMotion.listStaggerDelayMs(RavenMotion.STAGGER_MAX_ITEMS))
        assertEquals(0, RavenMotion.listStaggerDelayMs(120))
    }

    @Test
    fun `item-count stagger uses per-item steps up to 16 and batches beyond 16`() {
        assertEquals(0, RavenMotion.listStaggerDelayMs(index = 0, itemCount = 8))
        assertEquals(0, RavenMotion.listStaggerDelayMs(index = 2, itemCount = 1))
        assertEquals(33, RavenMotion.listStaggerDelayMs(index = 1, itemCount = 8))
        assertEquals(17, RavenMotion.listStaggerDelayMs(index = 1, itemCount = 16))
        assertEquals(34, RavenMotion.listStaggerDelayMs(index = 2, itemCount = 16))

        // itemCount = 32 -> batchSize = 2, frame-aligned 33.33ms per batch
        assertEquals(0, RavenMotion.listStaggerDelayMs(index = 1, itemCount = 32))
        assertEquals(33, RavenMotion.listStaggerDelayMs(index = 2, itemCount = 32))
        assertEquals(33, RavenMotion.listStaggerDelayMs(index = 3, itemCount = 32))
        assertEquals(67, RavenMotion.listStaggerDelayMs(index = 4, itemCount = 32))
    }

    @Test
    fun `degenerate stagger inputs never delay rendering`() {
        assertEquals(0, RavenMotion.listStaggerDelayMs(-3))
        assertEquals(0, RavenMotion.listStaggerDelayMs(3, stepMs = 0))
        assertEquals(0, RavenMotion.listStaggerDelayMs(3, maxItems = 0))
        assertEquals(0, RavenMotion.listStaggerDelayMs(index = -1, itemCount = 10))
        assertEquals(0, RavenMotion.listStaggerDelayMs(index = 3, itemCount = 0))
    }
}
