package com.raven.app.core.designsystem

import com.raven.app.core.designsystem.component.computeCircularIndeterminateArc
import com.raven.app.core.designsystem.component.computeLinearIndeterminateSegment
import com.raven.app.core.designsystem.component.computePullRefreshArcFraction
import com.raven.app.core.designsystem.component.computePullRefreshOrbTravel
import com.raven.app.core.designsystem.component.computeRavenSwitchThumbBounds
import com.raven.app.core.designsystem.component.computeSliderKeyboardStepValue
import com.raven.app.core.designsystem.component.computeSliderTickFractions
import com.raven.app.core.designsystem.component.normalizeSliderValue
import com.raven.app.core.designsystem.component.sanitizeProgressFraction
import com.raven.app.core.designsystem.component.sliderStepIndex
import com.raven.app.core.designsystem.component.sliderValueFromFraction
import com.raven.app.core.designsystem.component.snapSliderFraction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenControlsTest {

    @Test
    fun `switch thumb bounds stay within track inset across travel and spring recoil`() {
        val uncheckedRest = computeRavenSwitchThumbBounds(
            trackWidthPx = 100f,
            trackHeightPx = 56f,
            insetPx = 6f,
            checkedProgress = 0f,
            stretchFraction = 0f,
        )
        assertEquals(6f, uncheckedRest.leftPx, 0.001f)
        assertEquals(44f, uncheckedRest.widthPx, 0.001f)
        assertEquals(44f, uncheckedRest.heightPx, 0.001f)
        assertEquals(22f, uncheckedRest.cornerRadiusPx, 0.001f)

        val checkedRest = computeRavenSwitchThumbBounds(
            trackWidthPx = 100f,
            trackHeightPx = 56f,
            insetPx = 6f,
            checkedProgress = 1f,
            stretchFraction = 0f,
        )
        assertEquals(50f, checkedRest.leftPx, 0.001f)
        assertEquals(94f, checkedRest.leftPx + checkedRest.widthPx, 0.001f)

        // At the start of travel, the thumb can expand without crossing the track inset.
        val uncheckedStretched = computeRavenSwitchThumbBounds(
            trackWidthPx = 100f,
            trackHeightPx = 56f,
            insetPx = 6f,
            checkedProgress = 0f,
            stretchFraction = 1f,
        )
        assertEquals(6f, uncheckedStretched.leftPx, 0.001f)
        assertEquals(1.35f, uncheckedStretched.widthPx / uncheckedRest.widthPx, 0.001f)
        assertTrue(uncheckedStretched.leftPx + uncheckedStretched.widthPx <= 94f)

        // At arrival, the outer edge stays anchored while the spring settles.
        val checkedStretched = computeRavenSwitchThumbBounds(
            trackWidthPx = 100f,
            trackHeightPx = 56f,
            insetPx = 6f,
            checkedProgress = 1f,
            stretchFraction = 1f,
        )
        assertEquals(1.35f, checkedStretched.widthPx / checkedRest.widthPx, 0.001f)
        assertEquals(94f, checkedStretched.leftPx + checkedStretched.widthPx, 0.001f)
        assertTrue(checkedStretched.leftPx >= 6f)

        val midTravel = computeRavenSwitchThumbBounds(100f, 56f, 6f, 0.5f, 1f)
        assertEquals(50f, midTravel.leftPx + midTravel.widthPx / 2f, 0.001f)
        assertEquals(44f, midTravel.heightPx, 0.001f)
        val recoil = computeRavenSwitchThumbBounds(100f, 56f, 6f, 1f, -0.2f)
        assertTrue(recoil.widthPx < checkedRest.widthPx)
        assertEquals(94f, recoil.leftPx + recoil.widthPx, 0.001f)

        // Degenerate / non-finite dimensions never produce NaN
        val degenerate = computeRavenSwitchThumbBounds(
            trackWidthPx = Float.NaN,
            trackHeightPx = -10f,
            insetPx = Float.POSITIVE_INFINITY,
            checkedProgress = Float.NaN,
            stretchFraction = Float.NaN,
        )
        assertEquals(0f, degenerate.widthPx, 0.001f)
    }

    @Test
    fun `slider normalization, snapping, tick fractions, and keyboard stepping remain exact`() {
        assertEquals(0f, normalizeSliderValue(0.5f, 0.5f..2.5f), 0.0001f)
        assertEquals(0.5f, normalizeSliderValue(1.5f, 0.5f..2.5f), 0.0001f)
        assertEquals(1f, normalizeSliderValue(9.0f, 0.5f..2.5f), 0.0001f)
        assertEquals(0f, normalizeSliderValue(Float.NaN, 0f..1f), 0.0001f)
        assertEquals(0f, normalizeSliderValue(0.5f, 1f..1f), 0.0001f)

        // 7 steps => 8 segments (0.5, 0.75, 1.0, ..., 2.5)
        assertEquals(0.25f, snapSliderFraction(0.23f, steps = 7), 0.0001f)
        assertEquals(1.0f, sliderValueFromFraction(0.24f, 0.5f..2.5f, steps = 7), 0.0001f)
        assertEquals(2, sliderStepIndex(0.25f, steps = 7))
        assertEquals(-1, sliderStepIndex(0.5f, steps = 0))

        val ticks = computeSliderTickFractions(steps = 3)
        assertEquals(listOf(0f, 0.25f, 0.5f, 0.75f, 1f), ticks)
        assertTrue(computeSliderTickFractions(steps = 0).isEmpty())

        // Keyboard stepping
        assertEquals(1.25f, computeSliderKeyboardStepValue(1.0f, 0.5f..2.5f, steps = 7, direction = 1), 0.0001f)
        assertEquals(0.75f, computeSliderKeyboardStepValue(1.0f, 0.5f..2.5f, steps = 7, direction = -1), 0.0001f)
        assertEquals(2.5f, computeSliderKeyboardStepValue(2.5f, 0.5f..2.5f, steps = 7, direction = 1), 0.0001f)
        assertEquals(0.55f, computeSliderKeyboardStepValue(0.5f, 0f..1f, steps = 0, direction = 1), 0.0001f)
    }

    @Test
    fun `circular and linear indeterminate progress kinematics stay bounded and finite`() {
        for (i in 0..120) {
            val seconds = i * 0.05f
            val arc = computeCircularIndeterminateArc(seconds)
            assertTrue("startAngle out of bounds: ${arc.startAngleDeg}", arc.startAngleDeg in 0f..360f)
            assertTrue("sweepAngle out of bounds: ${arc.sweepAngleDeg}", arc.sweepAngleDeg in 44f..252f)

            val seg = computeLinearIndeterminateSegment(seconds)
            assertTrue("linear start out of bounds: ${seg.startFraction}", seg.startFraction in 0f..1f)
            assertTrue("linear end out of bounds: ${seg.endFraction}", seg.endFraction in seg.startFraction..1f)
        }

        // Non-finite time inputs degrade to safe visible defaults
        val nanArc = computeCircularIndeterminateArc(Float.NaN)
        assertTrue(nanArc.sweepAngleDeg in 44f..252f)
        val nanSeg = computeLinearIndeterminateSegment(Float.POSITIVE_INFINITY)
        assertTrue(nanSeg.endFraction > nanSeg.startFraction)

        assertEquals(0f, sanitizeProgressFraction(Float.NaN), 0f)
        assertEquals(0f, sanitizeProgressFraction(-0.5f), 0f)
        assertEquals(0.42f, sanitizeProgressFraction(0.42f), 0.0001f)
        assertEquals(1f, sanitizeProgressFraction(1.8f), 0f)

        assertEquals(0f, computePullRefreshArcFraction(Float.NaN), 0f)
        assertEquals(0f, computePullRefreshArcFraction(-0.2f), 0f)
        assertEquals(0.425f, computePullRefreshArcFraction(0.5f), 0.0001f)
        assertEquals(0.92f, computePullRefreshArcFraction(2.0f), 0.0001f)

        assertEquals(0f, computePullRefreshOrbTravel(0f, isRefreshing = false), 0f)
        assertEquals(0.6f, computePullRefreshOrbTravel(0.6f, isRefreshing = false), 0.0001f)
        assertEquals(1.0f, computePullRefreshOrbTravel(0f, isRefreshing = true), 0f)
        assertEquals(1.25f, computePullRefreshOrbTravel(5f, isRefreshing = false), 0.0001f)
        assertEquals(0f, computePullRefreshOrbTravel(Float.NaN, isRefreshing = false), 0f)
    }
}
