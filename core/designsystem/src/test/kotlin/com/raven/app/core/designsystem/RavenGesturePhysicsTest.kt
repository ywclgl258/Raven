package com.raven.app.core.designsystem

import com.raven.app.core.designsystem.motion.RavenGesturePhysics
import com.raven.app.core.designsystem.motion.RavenVelocityTracker
import com.raven.app.core.designsystem.motion.applyRavenRubberBand
import com.raven.app.core.designsystem.motion.applyRavenRubberBandRange
import com.raven.app.core.designsystem.motion.projectRavenReleaseValue
import com.raven.app.core.designsystem.motion.resolveRavenGrabOffsetPx
import com.raven.app.core.designsystem.theme.RAVEN_BRIGHT_BACKDROP_DIM_ALPHA
import com.raven.app.core.designsystem.theme.RAVEN_BRIGHT_FRAME_LUMINANCE_THRESHOLD
import com.raven.app.core.designsystem.theme.estimateFrameLuminance
import com.raven.app.core.designsystem.theme.isBrightFrameLuminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenGesturePhysicsTest {
    @Test
    fun `rubber band resists overshoot and stays asymptotic to the dimension`() {
        val resisted = applyRavenRubberBand(100f, 1_000f)
        assertTrue("overshoot must be compressed below the raw distance", resisted > 0f && resisted < 100f)
        assertEquals(-resisted, applyRavenRubberBand(-100f, 1_000f), 1e-3f)
        assertEquals(0f, applyRavenRubberBand(0f, 1_000f), 0f)
        assertEquals(0f, applyRavenRubberBand(100f, 0f), 0f)
        assertTrue("rubber band never exceeds the dimension", applyRavenRubberBand(1_000_000f, 1_000f) < 1_000f)
    }

    @Test
    fun `rubber band range keeps in-range values and compresses edge overshoot`() {
        assertEquals(0.42f, applyRavenRubberBandRange(0.42f, 0f, 1f, 1_000f), 1e-5f)
        val over = applyRavenRubberBandRange(1.5f, 0f, 1f, 1_000f)
        assertTrue("upper overshoot compresses toward 1", over > 1f && over < 1.5f)
        val under = applyRavenRubberBandRange(-0.5f, 0f, 1f, 1_000f)
        assertTrue("lower overshoot compresses toward 0", under < 0f && under > -0.5f)
    }

    @Test
    fun `grab offset anchors the thumb only when grabbed inside the radius`() {
        assertEquals(20f, resolveRavenGrabOffsetPx(pointerPx = 120f, thumbPx = 100f, grabRadiusPx = 24f), 1e-4f)
        assertEquals(-15f, resolveRavenGrabOffsetPx(85f, 100f, 24f), 1e-4f)
        assertEquals(0f, resolveRavenGrabOffsetPx(200f, 100f, 24f), 1e-4f)
        assertEquals(0f, resolveRavenGrabOffsetPx(120f, 100f, 0f), 1e-4f)
    }

    @Test
    fun `velocity tracker averages recent samples and drops stale ones`() {
        val tracker = RavenVelocityTracker(windowMs = 100L)
        tracker.addSample(0f, 0L)
        tracker.addSample(100f, 50L)
        tracker.addSample(200f, 100L)
        assertEquals(2_000f, tracker.velocityPxPerSecond(), 1e-3f)
        tracker.addSample(260f, 130L)
        assertEquals(2_000f, tracker.velocityPxPerSecond(), 1e-3f)
        tracker.reset()
        assertEquals(0f, tracker.velocityPxPerSecond(), 0f)
        tracker.addSample(50f, 10L)
        assertEquals(0f, tracker.velocityPxPerSecond(), 0f)
    }

    @Test
    fun `release projection carries a flick forward and ignores slow releases`() {
        val forward = projectRavenReleaseValue(
            currentValue = 0.5f,
            velocityPxPerSecond = 1_000f,
            dimensionPx = 1_000f,
            valueSpan = 1f,
            minValue = 0f,
            maxValue = 1f,
        )
        assertEquals(0.66f, forward, 1e-3f)
        val backward = projectRavenReleaseValue(0.5f, -1_000f, 1_000f, 1f, 0f, 1f)
        assertEquals(0.34f, backward, 1e-3f)
        val slow = projectRavenReleaseValue(0.5f, 50f, 1_000f, 1f, 0f, 1f)
        assertEquals(0.5f, slow, 1e-5f)
        val clamped = projectRavenReleaseValue(0.95f, 5_000f, 1_000f, 1f, 0f, 1f)
        assertEquals(1f, clamped, 1e-5f)
        assertEquals(1f, RavenGesturePhysics.RELEASE_PROJECTION_MS / 160f, 1e-5f)
    }

    @Test
    fun `frame luminance estimates rec709 average and reflects the bright threshold`() {
        assertEquals(1f, estimateFrameLuminance(IntArray(4) { 0xFFFFFFFF.toInt() }), 1e-4f)
        assertEquals(0f, estimateFrameLuminance(IntArray(4) { 0xFF000000.toInt() }), 1e-4f)
        assertEquals(0f, estimateFrameLuminance(IntArray(0)), 0f)
        val gray = estimateFrameLuminance(IntArray(2) { 0xFF808080.toInt() })
        assertTrue("mid gray stays near 0.5, got $gray", gray > 0.49f && gray < 0.51f)
        assertEquals(0.62f, RAVEN_BRIGHT_FRAME_LUMINANCE_THRESHOLD, 1e-6f)
        assertTrue(isBrightFrameLuminance(0.62f))
        assertFalse(isBrightFrameLuminance(0.61f))
        assertFalse(isBrightFrameLuminance(Float.NaN))
        assertEquals(0.35f, RAVEN_BRIGHT_BACKDROP_DIM_ALPHA, 1e-6f)
    }
}