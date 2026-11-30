package com.raven.app.core.designsystem

import androidx.compose.ui.unit.IntSize
import com.raven.app.core.designsystem.component.CounterDirectionTracker
import com.raven.app.core.designsystem.component.HighlightDelta
import com.raven.app.core.designsystem.component.HighlightRect
import com.raven.app.core.designsystem.component.RavenHighlightState
import com.raven.app.core.designsystem.component.computeHighlightDelta
import com.raven.app.core.designsystem.component.resolveHighlightRect
import com.raven.app.core.designsystem.component.slidingCharProgress
import com.raven.app.core.designsystem.component.slidingTotalMillis
import com.raven.app.core.designsystem.component.splitCodePoints
import com.raven.app.core.designsystem.motion.STARDUST_MAX_STARS
import com.raven.app.core.designsystem.motion.breathingWave
import com.raven.app.core.designsystem.motion.generateStardust
import com.raven.app.core.designsystem.motion.starAlphaAt
import com.raven.app.core.designsystem.motion.starXAt
import com.raven.app.core.designsystem.motion.starYAt
import com.raven.app.core.designsystem.motion.stardustCount
import com.raven.app.core.designsystem.theme.computeSpringTiltAngles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenAnimateUiPrimitivesTest {

    @Test
    fun `stardust generation is deterministic, bounded, and drifts cleanly within viewport`() {
        assertEquals(0, stardustCount(0f, 500f))
        assertEquals(0, stardustCount(Float.NaN, 500f))
        assertTrue(stardustCount(400f, 800f, density = 1f) in 100..STARDUST_MAX_STARS)
        assertEquals(STARDUST_MAX_STARS, stardustCount(5_000f, 5_000f, density = 2f))

        val skyA = generateStardust(48, seed = 19L)
        val skyB = generateStardust(48, seed = 19L)
        val skyOther = generateStardust(48, seed = 31L)
        assertEquals(skyA, skyB)
        assertNotEquals(skyA, skyOther)
        assertTrue(generateStardust(0).isEmpty())

        for (star in skyA) {
            assertTrue(star.x in 0f..1f)
            assertTrue(star.y in 0f..1f)
            assertTrue(starAlphaAt(star, 0f) in 0f..star.baseAlpha)
            assertTrue(starAlphaAt(star, 12.5f) in 0f..star.baseAlpha)
            assertEquals(star.baseAlpha, starAlphaAt(star, Float.NaN), 1e-6f)
            val y = starYAt(star, 250f)
            assertTrue("wrapped y=$y must stay in [0, 1)", y >= 0f && y < 1f)
            assertTrue(starXAt(star, 17f).isFinite())
        }
        assertEquals(0f, breathingWave(0f), 1e-5f)
        assertEquals(0f, breathingWave(Float.NaN), 0f)
        assertEquals(0f, breathingWave(1f, periodSeconds = 0f), 0f)
    }

    @Test
    fun `sliding text stagger windows and code-point splitting keep surrogate pairs intact`() {
        assertEquals(listOf("已", "加", "入", "🎬"), splitCodePoints("已加入🎬"))
        assertEquals(180 + 24 * 3, slidingTotalMillis(charCount = 4, durationMillis = 180, staggerMillis = 24))
        assertEquals(180, slidingTotalMillis(charCount = 0, durationMillis = 180, staggerMillis = 24))

        assertEquals(0f, slidingCharProgress(elapsedMillis = 0f, index = 0, durationMillis = 100, staggerMillis = 20), 0f)
        assertEquals(0.5f, slidingCharProgress(elapsedMillis = 50f, index = 0, durationMillis = 100, staggerMillis = 20), 1e-5f)
        assertEquals(0f, slidingCharProgress(elapsedMillis = 20f, index = 1, durationMillis = 100, staggerMillis = 20), 0f)
        assertEquals(0.5f, slidingCharProgress(elapsedMillis = 70f, index = 1, durationMillis = 100, staggerMillis = 20), 1e-5f)
        assertEquals(1f, slidingCharProgress(elapsedMillis = 140f, index = 1, durationMillis = 100, staggerMillis = 20), 0f)
        assertEquals(1f, slidingCharProgress(elapsedMillis = Float.NaN, index = 0, durationMillis = 100, staggerMillis = 20), 0f)
    }

    @Test
    fun `counter direction tracker remembers upward and downward transitions`() {
        val tracker = CounterDirectionTracker(initial = 10)
        assertEquals(1, tracker.directionFor(10))
        assertEquals(1, tracker.directionFor(12))
        assertEquals(1, tracker.directionFor(12))
        assertEquals(-1, tracker.directionFor(9))
        assertEquals(-1, tracker.directionFor(9))
        assertEquals(1, tracker.directionFor(100))
    }

    @Test
    fun `shared highlight delta interpolates cleanly from departure to live target`() {
        val from = HighlightRect(left = 20f, top = 7f, width = 80f, height = 34f)
        val to = HighlightRect(left = 140f, top = 7f, width = 120f, height = 34f)
        val delta = computeHighlightDelta(from, to)
        assertEquals(HighlightDelta(dx = -120f, dy = 0f, dw = -40f, dh = 0f), delta)

        // factor = 1 lands on departure; factor = 0 lands on target; 0.5 lands midway.
        assertEquals(from, resolveHighlightRect(to, delta, factor = 1f))
        assertEquals(to, resolveHighlightRect(to, delta, factor = 0f))
        assertEquals(
            HighlightRect(left = 80f, top = 7f, width = 100f, height = 34f),
            resolveHighlightRect(to, delta, factor = 0.5f),
        )

        // When the target scrolls left by 50px mid-flight, the resolved rect tracks the scroll with zero lag.
        val scrolledTo = to.copy(left = to.left - 50f)
        assertEquals(
            HighlightRect(left = 30f, top = 7f, width = 100f, height = 34f),
            resolveHighlightRect(scrolledTo, delta, factor = 0.5f),
        )

        // Non-finite inputs safely fall back to zero delta / settled target.
        assertEquals(HighlightDelta.Zero, computeHighlightDelta(HighlightRect(Float.NaN, 0f, 10f, 10f), to))
        assertEquals(to, resolveHighlightRect(to, delta, factor = Float.NaN))
    }

    @Test
    fun `spring tilt angles sink the pressed edge and stay flat at center or invalid inputs`() {
        val flat = computeSpringTiltAngles(pointerX = 100f, pointerY = 50f, width = 200f, height = 100f, maxDegrees = 3f)
        assertEquals(0f, flat.rotationX, 1e-5f)
        assertEquals(0f, flat.rotationY, 1e-5f)

        // Right-top corner: +rotationY (right sinks) and +rotationX (top sinks).
        val topRight = computeSpringTiltAngles(pointerX = 200f, pointerY = 0f, width = 200f, height = 100f, maxDegrees = 3f)
        assertEquals(3f, topRight.rotationX, 1e-5f)
        assertEquals(3f, topRight.rotationY, 1e-5f)

        // Left-bottom corner: -rotationY and -rotationX.
        val bottomLeft = computeSpringTiltAngles(pointerX = 0f, pointerY = 100f, width = 200f, height = 100f, maxDegrees = 3f)
        assertEquals(-3f, bottomLeft.rotationX, 1e-5f)
        assertEquals(-3f, bottomLeft.rotationY, 1e-5f)

        // Out-of-bounds pointers clamp strictly to maxDegrees.
        val clamped = computeSpringTiltAngles(pointerX = 999f, pointerY = -500f, width = 200f, height = 100f, maxDegrees = 2.6f)
        assertEquals(2.6f, clamped.rotationX, 1e-5f)
        assertEquals(2.6f, clamped.rotationY, 1e-5f)

        // Invalid dimensions or NaN safely yield zero rotation.
        val invalid = computeSpringTiltAngles(pointerX = Float.NaN, pointerY = 10f, width = 0f, height = 100f, maxDegrees = 3f)
        assertEquals(0f, invalid.rotationX, 0f)
        assertEquals(0f, invalid.rotationY, 0f)
    }

    @Test
    fun `highlight state suppresses redundant draw invalidations on repeated placement`() {
        val state = RavenHighlightState()
        state.bindInitialKey("all")

        // Initial container placement before any item bounds exist does not schedule extra draw frames.
        state.recordContainerSize(IntSize(1080, 144))
        assertEquals(0, state.drawVersion)

        // Inactive item placement records bounds without invalidating the active pill.
        state.recordItemBounds("attention", HighlightRect(left = 140f, top = 7f, width = 120f, height = 34f))
        assertEquals(0, state.drawVersion)

        // Active item placement bumps drawVersion exactly once.
        val activeRect = HighlightRect(left = 20f, top = 7f, width = 80f, height = 34f)
        state.recordItemBounds("all", activeRect)
        assertEquals(1, state.drawVersion)

        // Repeated identical container placement or sub-pixel jitter must NOT bump drawVersion
        // (prevents infinite frame loops that starve Compose idle checks and LTPO idle down).
        repeat(5) {
            state.recordContainerSize(IntSize(1080, 144))
            state.recordItemBounds("all", activeRect.copy(left = activeRect.left + 0.1f))
        }
        assertEquals(1, state.drawVersion)

        // Real container resize or real active item movement invalidates once.
        state.recordContainerSize(IntSize(1200, 144))
        assertEquals(2, state.drawVersion)
        state.recordItemBounds("all", activeRect.copy(left = activeRect.left + 12f))
        assertEquals(3, state.drawVersion)
    }
}
