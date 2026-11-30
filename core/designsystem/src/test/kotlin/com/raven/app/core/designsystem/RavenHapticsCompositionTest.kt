package com.raven.app.core.designsystem

import com.raven.app.core.designsystem.component.RavenBackSwipeEdge
import com.raven.app.core.designsystem.component.computePredictiveBackTransform
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenHapticComposer
import com.raven.app.core.designsystem.theme.RavenHapticPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenHapticsCompositionTest {

    @Test
    fun `primitive ids and minSdk levels match Android VibrationEffect Composition contract`() {
        assertEquals(1, RavenHapticPrimitive.CLICK.androidPrimitiveId)
        assertEquals(30, RavenHapticPrimitive.CLICK.minSdk)
        assertEquals(2, RavenHapticPrimitive.THUD.androidPrimitiveId)
        assertEquals(31, RavenHapticPrimitive.THUD.minSdk)
        assertEquals(3, RavenHapticPrimitive.SPIN.androidPrimitiveId)
        assertEquals(31, RavenHapticPrimitive.SPIN.minSdk)
        assertEquals(4, RavenHapticPrimitive.QUICK_RISE.androidPrimitiveId)
        assertEquals(30, RavenHapticPrimitive.QUICK_RISE.minSdk)
        assertEquals(5, RavenHapticPrimitive.SLOW_RISE.androidPrimitiveId)
        assertEquals(30, RavenHapticPrimitive.SLOW_RISE.minSdk)
        assertEquals(6, RavenHapticPrimitive.QUICK_FALL.androidPrimitiveId)
        assertEquals(30, RavenHapticPrimitive.QUICK_FALL.minSdk)
        assertEquals(7, RavenHapticPrimitive.TICK.androidPrimitiveId)
        assertEquals(30, RavenHapticPrimitive.TICK.minSdk)
        assertEquals(8, RavenHapticPrimitive.LOW_TICK.androidPrimitiveId)
        assertEquals(31, RavenHapticPrimitive.LOW_TICK.minSdk)
    }

    @Test
    fun `every feedback effect defines valid primary and api30 fallback recipes`() {
        for (effect in RavenFeedbackEffect.entries) {
            val spec = RavenHapticComposer.specFor(effect)
            assertTrue("Primary steps must not be empty for $effect", spec.primary.isNotEmpty())
            assertTrue("Fallback steps must not be empty for $effect", spec.api30Fallback.isNotEmpty())
            for (step in spec.primary + spec.api30Fallback) {
                assertTrue(
                    "Scale out of range for $effect: ${step.scale}",
                    step.scale in RavenHapticComposer.MIN_SCALE..RavenHapticComposer.MAX_SCALE,
                )
                assertTrue("Delay must be non-negative for $effect", step.delayMs >= 0)
            }
            for (fallbackStep in spec.api30Fallback) {
                assertTrue(
                    "API 30 fallback for $effect uses >30 primitive ${fallbackStep.primitive}",
                    fallbackStep.primitive.minSdk <= 30,
                )
            }
        }
    }

    @Test
    fun `below API 30 composition returns null without querying hardware primitives`() {
        var queried = false
        for (sdk in listOf(24, 26, 28, 29)) {
            assertFalse(RavenHapticComposer.isCompositionApiAvailable(sdk))
            for (effect in RavenFeedbackEffect.entries) {
                val steps = RavenHapticComposer.selectSupportedSteps(
                    effect = effect,
                    sdkInt = sdk,
                    areAllPrimitivesSupported = {
                        queried = true
                        true
                    },
                )
                assertNull("Expected null composition on API $sdk for $effect", steps)
            }
        }
        assertFalse("Hardware primitive probe should not run below API 30", queried)
    }

    @Test
    fun `API 30 uses api30Fallback when primary requires API 31 primitives`() {
        assertTrue(RavenHapticComposer.isCompositionApiAvailable(30))
        val effectsRequiringApi31Primary = listOf(
            RavenFeedbackEffect.TOGGLE_ON,
            RavenFeedbackEffect.TOGGLE_OFF,
            RavenFeedbackEffect.SHEET_OPEN,
            RavenFeedbackEffect.ERROR,
        )
        for (effect in effectsRequiringApi31Primary) {
            val resolved = RavenHapticComposer.selectSupportedSteps(
                effect = effect,
                sdkInt = 30,
                areAllPrimitivesSupported = { true },
            )
            assertNotNull("Expected API 30 fallback for $effect", resolved)
            assertEquals(RavenHapticComposer.specFor(effect).api30Fallback, resolved)
            assertTrue(resolved!!.all { it.primitive.minSdk <= 30 })
        }
    }

    @Test
    fun `API 31 plus selects full primary multi-segment curves when hardware supports all primitives`() {
        for (sdk in listOf(31, 33, 34, 36)) {
            for (effect in RavenFeedbackEffect.entries) {
                val resolved = RavenHapticComposer.selectSupportedSteps(
                    effect = effect,
                    sdkInt = sdk,
                    areAllPrimitivesSupported = { true },
                )
                assertEquals(RavenHapticComposer.specFor(effect).primary, resolved)
            }
        }

        val favoriteSteps = RavenHapticComposer.selectSupportedSteps(
            effect = RavenFeedbackEffect.FAVORITE,
            sdkInt = 35,
            areAllPrimitivesSupported = { true },
        )
        assertNotNull(favoriteSteps)
        assertEquals(3, favoriteSteps!!.size)
        assertTrue(favoriteSteps[0].scale < favoriteSteps[1].scale)
        assertTrue(favoriteSteps[1].scale < favoriteSteps[2].scale)
    }

    @Test
    fun `partial LRA hardware support degrades from primary to api30Fallback or null`() {
        val basicPrimitives = setOf(
            RavenHapticPrimitive.CLICK.androidPrimitiveId,
            RavenHapticPrimitive.TICK.androidPrimitiveId,
            RavenHapticPrimitive.QUICK_RISE.androidPrimitiveId,
            RavenHapticPrimitive.SLOW_RISE.androidPrimitiveId,
            RavenHapticPrimitive.QUICK_FALL.androidPrimitiveId,
        )
        val errorSteps = RavenHapticComposer.selectSupportedSteps(
            effect = RavenFeedbackEffect.ERROR,
            sdkInt = 34,
            areAllPrimitivesSupported = { ids -> ids.all { it in basicPrimitives } },
        )
        assertEquals(RavenHapticComposer.specFor(RavenFeedbackEffect.ERROR).api30Fallback, errorSteps)

        val unsupported = RavenHapticComposer.selectSupportedSteps(
            effect = RavenFeedbackEffect.TAP,
            sdkInt = 34,
            areAllPrimitivesSupported = { false },
        )
        assertNull("Devices supporting no primitives must fall back to HapticFeedback", unsupported)
    }

    @Test
    fun `requiredPrimitiveIds deduplicates repeated primitives`() {
        val errorPrimary = RavenHapticComposer.specFor(RavenFeedbackEffect.ERROR).primary
        assertEquals(2, errorPrimary.size)
        assertArrayEquals(
            intArrayOf(RavenHapticPrimitive.THUD.androidPrimitiveId),
            RavenHapticComposer.requiredPrimitiveIds(errorPrimary),
        )
    }

    @Test
    fun `predictive back transform scales dims and shifts away from swipe edge`() {
        val rest = computePredictiveBackTransform(0f, RavenBackSwipeEdge.LEFT, motionReduced = false)
        assertEquals(1f, rest.scale, 0.0001f)
        assertEquals(1f, rest.alpha, 0.0001f)
        assertEquals(0f, rest.translationXFraction, 0.0001f)

        val midLeft = computePredictiveBackTransform(0.5f, RavenBackSwipeEdge.LEFT, motionReduced = false)
        val fullLeft = computePredictiveBackTransform(1f, RavenBackSwipeEdge.LEFT, motionReduced = false)
        val fullRight = computePredictiveBackTransform(1f, RavenBackSwipeEdge.RIGHT, motionReduced = false)
        val fullCenter = computePredictiveBackTransform(1f, RavenBackSwipeEdge.NONE, motionReduced = false)

        assertTrue(midLeft.scale in fullLeft.scale..1f)
        assertTrue(midLeft.alpha in fullLeft.alpha..1f)
        assertEquals(0.90f, fullLeft.scale, 0.0001f)
        assertEquals(0.82f, fullLeft.alpha, 0.0001f)
        assertTrue(fullLeft.translationXFraction > 0f)
        assertEquals(-fullLeft.translationXFraction, fullRight.translationXFraction, 0.0001f)
        assertEquals(0f, fullCenter.translationXFraction, 0.0001f)

        val reduced = computePredictiveBackTransform(0.8f, RavenBackSwipeEdge.LEFT, motionReduced = true)
        assertEquals(1f, reduced.scale, 0.0001f)
        assertEquals(1f, reduced.alpha, 0.0001f)
        assertEquals(0f, reduced.translationXFraction, 0.0001f)

        val nanInput = computePredictiveBackTransform(Float.NaN, RavenBackSwipeEdge.RIGHT, motionReduced = false)
        assertEquals(1f, nanInput.scale, 0.0001f)
        assertEquals(1f, nanInput.alpha, 0.0001f)
        assertEquals(0f, nanInput.translationXFraction, 0.0001f)
    }
}
