package com.raven.app.feature.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.raven.app.core.media.reader.PanOffset
import com.raven.app.core.model.ReaderMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderPageJumpTest {

    private val contiguous = (1..10).toList()

    @Test
    fun `typed page number inside range resolves to that page`() {
        assertEquals(4, resolvePageJump("4", contiguous, pageCount = 10))
        assertEquals(10, resolvePageJump(" 10 ", contiguous, pageCount = 10))
        assertEquals(1, resolvePageJump("1", contiguous, pageCount = 10))
    }

    @Test
    fun `out of range or non-numeric input is rejected`() {
        assertNull(resolvePageJump("0", contiguous, pageCount = 10))
        assertNull(resolvePageJump("11", contiguous, pageCount = 10))
        assertNull(resolvePageJump("", contiguous, pageCount = 10))
        assertNull(resolvePageJump("abc", contiguous, pageCount = 10))
        assertNull(resolvePageJump("-3", contiguous, pageCount = 10))
    }

    @Test
    fun `sparse offline pages snap to the nearest available page like the slider`() {
        val sparse = listOf(2, 5, 9)
        assertEquals(5, resolvePageJump("4", sparse, pageCount = 9))
        assertEquals(5, resolvePageJump("3", sparse, pageCount = 9))
        assertEquals(9, resolvePageJump("8", sparse, pageCount = 9))
    }

    @Test
    fun `jump semantics match the slider commit for the same typed page`() {
        val pages = listOf(1, 3, 4, 8)
        for (typed in 1..8) {
            val sliderIdx = pages.indexOf(nearestPageIn(pages, typed)).coerceAtLeast(0)
            assertEquals(pages[sliderIdx], resolvePageJump(typed.toString(), pages, pageCount = 8))
        }
    }

    @Test
    fun `empty page list still accepts an in-range page`() {
        assertEquals(3, resolvePageJump("3", emptyList(), pageCount = 5))
    }

    @Test
    fun `validity check mirrors resolve`() {
        assertTrue(isPageJumpInputValid("5", contiguous, pageCount = 10))
        assertFalse(isPageJumpInputValid("99", contiguous, pageCount = 10))
    }

    @Test
    fun `slider rtl applies to both RTL mode and spread RTL`() {
        assertTrue(isReaderSliderRtl(ReaderMode.RTL, spreadRtl = false))
        assertTrue(isReaderSliderRtl(ReaderMode.SPREAD, spreadRtl = true))
        assertFalse(isReaderSliderRtl(ReaderMode.SPREAD, spreadRtl = false))
        assertFalse(isReaderSliderRtl(ReaderMode.LTR, spreadRtl = true))
    }

    @Test
    fun `anchored pinch pan preserves gesture centroid and horizontal edge turn respects RTL`() {
        val pan = computeAnchoredPinchPan(
            currentPan = PanOffset.ZERO,
            currentZoom = 1f,
            nextZoom = 2f,
            centroid = Offset(200f, 300f),
            panChange = Offset.Zero,
            viewportSize = IntSize(1000, 1000),
        )
        assertEquals(300f, pan.x, 0.01f)
        assertEquals(200f, pan.y, 0.01f)

        assertEquals(0, resolveHorizontalEdgeTurnDirection(-50f, thresholdPx = 100f, isRtl = false))
        assertEquals(1, resolveHorizontalEdgeTurnDirection(-120f, thresholdPx = 100f, isRtl = false))
        assertEquals(-1, resolveHorizontalEdgeTurnDirection(120f, thresholdPx = 100f, isRtl = false))
        assertEquals(-1, resolveHorizontalEdgeTurnDirection(-120f, thresholdPx = 100f, isRtl = true))
        assertEquals(1, resolveHorizontalEdgeTurnDirection(120f, thresholdPx = 100f, isRtl = true))
    }
}
