package com.raven.app.feature.reader

import com.raven.app.core.media.reader.PanOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderTransformGestureMathTest {
    @Test
    fun `edge turn direction follows drag and rtl orientation`() {
        assertEquals(1, resolveHorizontalEdgeTurnDirection(-100f, 72f, isRtl = false))
        assertEquals(-1, resolveHorizontalEdgeTurnDirection(100f, 72f, isRtl = false))
        assertEquals(-1, resolveHorizontalEdgeTurnDirection(-100f, 72f, isRtl = true))
        assertEquals(1, resolveHorizontalEdgeTurnDirection(100f, 72f, isRtl = true))
        assertEquals(0, resolveHorizontalEdgeTurnDirection(10f, 72f, isRtl = false))
    }

    @Test
    fun `vertical overflow reports raw minus clamped pan`() {
        assertEquals(30f, computeVerticalPanOverflow(130f, 100f), 0.001f)
        assertEquals(-8f, computeVerticalPanOverflow(-8f, 0f), 0.001f)
    }

    @Test
    fun `anchored pinch pan keeps zoom origin stable at identity`() {
        val pan = computeAnchoredPinchPan(
            currentPan = PanOffset.ZERO,
            currentZoom = 1f,
            nextZoom = 1f,
            centroid = androidx.compose.ui.geometry.Offset.Unspecified,
            panChange = androidx.compose.ui.geometry.Offset(5f, -3f),
            viewportSize = androidx.compose.ui.unit.IntSize(400, 800),
        )
        assertEquals(5f, pan.x, 0.001f)
        assertEquals(-3f, pan.y, 0.001f)
        assertTrue(pan.x.isFinite())
    }
}
