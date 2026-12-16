package com.raven.app.core.designsystem

import androidx.compose.ui.geometry.Size
import com.raven.app.core.designsystem.component.computeCollapsedTopBarTitleAlpha
import com.raven.app.core.designsystem.component.computeExpandingSearchWidthPx
import com.raven.app.core.designsystem.component.computeLargeTitleCollapseFraction
import com.raven.app.core.designsystem.component.computeLargeTitleHeaderAlpha
import com.raven.app.core.designsystem.component.computeScrollChromeFraction
import com.raven.app.core.designsystem.component.resolveTopBarAmbientAlpha
import com.raven.app.core.designsystem.component.resolveTopBarFrostedFraction
import com.raven.app.core.designsystem.component.shouldCollapsedTopBarOwnTitleSemantics
import com.raven.app.core.designsystem.theme.RavenColors
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ambientHeroGlowBrush
import com.raven.app.core.designsystem.theme.resolveOpticalBackdropAlphas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenTopChromeMotionTest {

    @Test
    fun `cover glow is suppressed when transparency is reduced`() {
        val size = Size(320f, 56f)
        val tint = RavenColors.Crimson
        assertNotNull(ambientHeroGlowBrush(size, tint, 0.14f, reduceTransparency = false))
        assertNull(ambientHeroGlowBrush(size, tint, 0.14f, reduceTransparency = true))
        assertNull(ambientHeroGlowBrush(size, tint, 0.14f, reduceTransparency = false, motionReduced = true))
        assertNull(ambientHeroGlowBrush(size, null, 0.14f, reduceTransparency = false))
        assertNull(ambientHeroGlowBrush(size, tint, Float.NaN, reduceTransparency = false))

        val thin = RavenMotion.materialSpec(RavenMaterialTier.THIN)
        val (darkTop, darkBottom) = resolveOpticalBackdropAlphas(thin, darkTheme = true, noBlurLook = false)
        assertEquals(thin.topAlpha, darkTop, 0.0001f)
        assertEquals(thin.bottomAlpha, darkBottom, 0.0001f)
        val (lightTop, lightBottom) = resolveOpticalBackdropAlphas(thin, darkTheme = false, noBlurLook = false)
        assertTrue(lightTop >= 0.92f && lightBottom >= 0.92f)
    }

    @Test
    fun `resolveTopBarFrostedFraction preserves legacy boolean when frostedFraction is null`() {
        assertEquals(0f, resolveTopBarFrostedFraction(frosted = false, frostedFraction = null), 0.0001f)
        assertEquals(1f, resolveTopBarFrostedFraction(frosted = true, frostedFraction = null), 0.0001f)
    }

    @Test
    fun `resolveTopBarFrostedFraction clamps continuous values and guards non-finite inputs`() {
        assertEquals(0f, resolveTopBarFrostedFraction(frosted = true, frostedFraction = 0f), 0.0001f)
        assertEquals(0.35f, resolveTopBarFrostedFraction(frosted = false, frostedFraction = 0.35f), 0.0001f)
        assertEquals(1f, resolveTopBarFrostedFraction(frosted = false, frostedFraction = 1f), 0.0001f)
        assertEquals(0f, resolveTopBarFrostedFraction(frosted = true, frostedFraction = -0.4f), 0.0001f)
        assertEquals(1f, resolveTopBarFrostedFraction(frosted = false, frostedFraction = 2.5f), 0.0001f)
        assertEquals(0f, resolveTopBarFrostedFraction(frosted = true, frostedFraction = Float.NaN), 0.0001f)
        assertEquals(0f, resolveTopBarFrostedFraction(frosted = true, frostedFraction = Float.POSITIVE_INFINITY), 0.0001f)
        assertEquals(0f, resolveTopBarFrostedFraction(frosted = true, frostedFraction = Float.NEGATIVE_INFINITY), 0.0001f)
    }

    @Test
    fun `resolveTopBarAmbientAlpha enforces 0_18 cap and scales with continuous frostedFraction`() {
        assertEquals(
            0f,
            resolveTopBarAmbientAlpha(
                ambientTintPresent = false,
                ambientGlowAlpha = 0.15f,
                frostedFraction = null,
                frosted = true,
            ),
            0.0001f,
        )
        assertEquals(
            0.12f,
            resolveTopBarAmbientAlpha(
                ambientTintPresent = true,
                ambientGlowAlpha = 0.12f,
                frostedFraction = null,
                frosted = false,
            ),
            0.0001f,
        )
        assertEquals(
            RavenMotion.AMBIENT_GLOW_MAX_ALPHA,
            resolveTopBarAmbientAlpha(
                ambientTintPresent = true,
                ambientGlowAlpha = 0.8f,
                frostedFraction = null,
                frosted = true,
            ),
            0.0001f,
        )
        assertEquals(
            0f,
            resolveTopBarAmbientAlpha(
                ambientTintPresent = true,
                ambientGlowAlpha = 0.14f,
                frostedFraction = 0f,
                frosted = false,
            ),
            0.0001f,
        )
        assertEquals(
            0.06f,
            resolveTopBarAmbientAlpha(
                ambientTintPresent = true,
                ambientGlowAlpha = 0.12f,
                frostedFraction = 0.5f,
                frosted = false,
            ),
            0.0001f,
        )
        val cappedHalf = resolveTopBarAmbientAlpha(
            ambientTintPresent = true,
            ambientGlowAlpha = 0.9f,
            frostedFraction = 0.5f,
            frosted = false,
        )
        assertEquals(RavenMotion.AMBIENT_GLOW_MAX_ALPHA * 0.5f, cappedHalf, 0.0001f)
        assertTrue(cappedHalf <= RavenMotion.AMBIENT_GLOW_MAX_ALPHA)
    }

    @Test
    fun `computeScrollChromeFraction ramps linearly on item 0 and saturates past threshold or index 0`() {
        assertEquals(0f, computeScrollChromeFraction(0, 0, 120f), 0.0001f)
        assertEquals(0.25f, computeScrollChromeFraction(0, 30, 120f), 0.0001f)
        assertEquals(0.5f, computeScrollChromeFraction(0, 60, 120f), 0.0001f)
        assertEquals(1f, computeScrollChromeFraction(0, 120, 120f), 0.0001f)
        assertEquals(1f, computeScrollChromeFraction(0, 300, 120f), 0.0001f)
        assertEquals(1f, computeScrollChromeFraction(1, 0, 120f), 0.0001f)
        assertEquals(1f, computeScrollChromeFraction(4, 15, 120f), 0.0001f)
    }

    @Test
    fun `computeScrollChromeFraction guards negative indices offsets and degenerate thresholds`() {
        assertEquals(0f, computeScrollChromeFraction(-1, 50, 100f), 0.0001f)
        assertEquals(0f, computeScrollChromeFraction(0, -24, 100f), 0.0001f)
        assertEquals(0f, computeScrollChromeFraction(0, 0, 0f), 0.0001f)
        assertEquals(1f, computeScrollChromeFraction(0, 1, 0f), 0.0001f)
        assertEquals(1f, computeScrollChromeFraction(1, 0, -10f), 0.0001f)
        assertEquals(0f, computeScrollChromeFraction(0, 0, Float.NaN), 0.0001f)
        assertEquals(1f, computeScrollChromeFraction(0, 10, Float.NaN), 0.0001f)
        assertEquals(1f, computeScrollChromeFraction(0, 10, Float.POSITIVE_INFINITY), 0.0001f)
    }

    @Test
    fun `computeLargeTitleCollapseFraction ramps monotonically and handles boundary cases`() {
        assertEquals(0f, computeLargeTitleCollapseFraction(0, 0, 160f), 0.0001f)
        assertEquals(0.25f, computeLargeTitleCollapseFraction(0, 40, 160f), 0.0001f)
        assertEquals(0.75f, computeLargeTitleCollapseFraction(0, 120, 160f), 0.0001f)
        assertEquals(1f, computeLargeTitleCollapseFraction(0, 160, 160f), 0.0001f)
        assertEquals(1f, computeLargeTitleCollapseFraction(0, 260, 160f), 0.0001f)
        assertEquals(1f, computeLargeTitleCollapseFraction(1, 0, 160f), 0.0001f)
        assertEquals(0f, computeLargeTitleCollapseFraction(-1, 20, 160f), 0.0001f)
        assertEquals(0f, computeLargeTitleCollapseFraction(0, -10, 160f), 0.0001f)
        assertEquals(0f, computeLargeTitleCollapseFraction(0, 0, 0f), 0.0001f)
        assertEquals(1f, computeLargeTitleCollapseFraction(0, 5, 0f), 0.0001f)
        assertEquals(0f, computeLargeTitleCollapseFraction(0, 0, Float.NaN), 0.0001f)
        assertEquals(1f, computeLargeTitleCollapseFraction(1, 0, Float.NaN), 0.0001f)
    }

    @Test
    fun `large title header and collapsed top bar title cross-fade cleanly without full-opacity clash`() {
        assertEquals(1f, computeLargeTitleHeaderAlpha(0f), 0.0001f)
        assertEquals(0f, computeCollapsedTopBarTitleAlpha(0f), 0.0001f)

        assertEquals(0f, computeLargeTitleHeaderAlpha(1f), 0.0001f)
        assertEquals(1f, computeCollapsedTopBarTitleAlpha(1f), 0.0001f)

        // Non-finite inputs fall back safely to uncollapsed rest state.
        assertEquals(1f, computeLargeTitleHeaderAlpha(Float.NaN), 0.0001f)
        assertEquals(0f, computeCollapsedTopBarTitleAlpha(Float.NaN), 0.0001f)

        // Monotonic fade-out for large header and monotonic fade-in for top-bar title.
        var prevHeader = 1f
        var prevTopBar = 0f
        for (step in 1..20) {
            val f = step / 20f
            val h = computeLargeTitleHeaderAlpha(f)
            val t = computeCollapsedTopBarTitleAlpha(f)
            assertTrue("Header alpha should not increase at $f", h <= prevHeader + 0.0001f)
            assertTrue("Top bar title alpha should not decrease at $f", t >= prevTopBar - 0.0001f)
            assertTrue("Both titles must never be simultaneously near full opacity at $f", h + t < 1.2f)
            prevHeader = h
            prevTopBar = t
        }
    }

    @Test
    fun `computeExpandingSearchWidthPx interpolates smoothly and clamps degenerate inputs`() {
        assertEquals(96, computeExpandingSearchWidthPx(0f, collapsedWidthPx = 96, expandedWidthPx = 696))
        assertEquals(396, computeExpandingSearchWidthPx(0.5f, collapsedWidthPx = 96, expandedWidthPx = 696))
        assertEquals(696, computeExpandingSearchWidthPx(1f, collapsedWidthPx = 96, expandedWidthPx = 696))
        assertEquals(96, computeExpandingSearchWidthPx(-0.5f, collapsedWidthPx = 96, expandedWidthPx = 696))
        assertEquals(696, computeExpandingSearchWidthPx(1.5f, collapsedWidthPx = 96, expandedWidthPx = 696))
        assertEquals(96, computeExpandingSearchWidthPx(Float.NaN, collapsedWidthPx = 96, expandedWidthPx = 696))
        // Expanded width smaller than collapsed width clamps safely without inverting.
        assertEquals(96, computeExpandingSearchWidthPx(0.5f, collapsedWidthPx = 96, expandedWidthPx = 40))
        // Negative collapsed width clamps to 0.
        assertEquals(0, computeExpandingSearchWidthPx(0f, collapsedWidthPx = -12, expandedWidthPx = 200))
    }

    @Test
    fun `shouldCollapsedTopBarOwnTitleSemantics hands off cleanly at 0_5f with zero gap`() {
        assertFalse(shouldCollapsedTopBarOwnTitleSemantics(0f))
        assertFalse(shouldCollapsedTopBarOwnTitleSemantics(0.499f))
        assertTrue(shouldCollapsedTopBarOwnTitleSemantics(0.5f))
        assertTrue(shouldCollapsedTopBarOwnTitleSemantics(0.6f))
        assertTrue(shouldCollapsedTopBarOwnTitleSemantics(0.7f))
        assertTrue(shouldCollapsedTopBarOwnTitleSemantics(1f))
        assertTrue(shouldCollapsedTopBarOwnTitleSemantics(1.5f))

        // Negative & non-finite inputs fall back safely to large-header ownership.
        assertFalse(shouldCollapsedTopBarOwnTitleSemantics(-0.2f))
        assertFalse(shouldCollapsedTopBarOwnTitleSemantics(Float.NaN))
        assertFalse(shouldCollapsedTopBarOwnTitleSemantics(Float.POSITIVE_INFINITY))
        assertFalse(shouldCollapsedTopBarOwnTitleSemantics(Float.NEGATIVE_INFINITY))

        // Across 0..1, header (!topBarOwns) and collapsed top bar (topBarOwns) form an exact partition.
        for (step in 0..100) {
            val f = step / 100f
            val topBarOwns = shouldCollapsedTopBarOwnTitleSemantics(f)
            val headerOwns = !topBarOwns
            assertTrue("Expected single semantic owner at $f", topBarOwns xor headerOwns)
            assertEquals("Expected handoff at 0.5f for $f", f >= 0.5f, topBarOwns)
        }
    }
}
