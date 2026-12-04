package com.raven.app.core.designsystem

import com.raven.app.core.designsystem.component.HorizontalEdgeFadeFractions
import com.raven.app.core.designsystem.component.computeEdgeFadeFraction
import com.raven.app.core.designsystem.component.resolveLazyListEdgeFadeFractions
import com.raven.app.core.designsystem.component.resolveScrollStateEdgeFadeFractions
import org.junit.Assert.assertEquals
import org.junit.Test

class RavenNavigationMotionTest {

    @Test
    fun `edge fade fraction attenuates linearly and clamps non-finite or out-of-range inputs`() {
        assertEquals(0f, computeEdgeFadeFraction(remainingPx = 0f, maxFadePx = 28f), 0f)
        assertEquals(0f, computeEdgeFadeFraction(remainingPx = -12f, maxFadePx = 28f), 0f)
        assertEquals(0.25f, computeEdgeFadeFraction(remainingPx = 7f, maxFadePx = 28f), 1e-5f)
        assertEquals(0.5f, computeEdgeFadeFraction(remainingPx = 14f, maxFadePx = 28f), 1e-5f)
        assertEquals(1f, computeEdgeFadeFraction(remainingPx = 28f, maxFadePx = 28f), 1e-5f)
        assertEquals(1f, computeEdgeFadeFraction(remainingPx = 120f, maxFadePx = 28f), 1e-5f)

        // Invalid denominator or non-finite inputs safely produce 0f.
        assertEquals(0f, computeEdgeFadeFraction(remainingPx = 14f, maxFadePx = 0f), 0f)
        assertEquals(0f, computeEdgeFadeFraction(remainingPx = 14f, maxFadePx = -10f), 0f)
        assertEquals(0f, computeEdgeFadeFraction(remainingPx = Float.NaN, maxFadePx = 28f), 0f)
        assertEquals(0f, computeEdgeFadeFraction(remainingPx = 14f, maxFadePx = Float.NaN), 0f)
        assertEquals(0f, computeEdgeFadeFraction(remainingPx = Float.POSITIVE_INFINITY, maxFadePx = 28f), 0f)
        assertEquals(0f, computeEdgeFadeFraction(remainingPx = Float.NEGATIVE_INFINITY, maxFadePx = 28f), 0f)
        assertEquals(0f, computeEdgeFadeFraction(remainingPx = 14f, maxFadePx = Float.POSITIVE_INFINITY), 0f)
    }

    @Test
    fun `scroll state edge fade fractions handle unmeasured tracks, partial distance, and RTL mirroring`() {
        // Unmeasured (Int.MAX_VALUE) or non-scrollable (max == 0) never show phantom fades.
        assertEquals(
            HorizontalEdgeFadeFractions.Zero,
            resolveScrollStateEdgeFadeFractions(scrollValue = 0, maxScrollValue = Int.MAX_VALUE, maxFadePx = 24f, isRtl = false),
        )
        assertEquals(
            HorizontalEdgeFadeFractions.Zero,
            resolveScrollStateEdgeFadeFractions(scrollValue = 0, maxScrollValue = 0, maxFadePx = 24f, isRtl = false),
        )

        // Resting at start in LTR: only right edge fades.
        val ltrStart = resolveScrollStateEdgeFadeFractions(scrollValue = 0, maxScrollValue = 120, maxFadePx = 24f, isRtl = false)
        assertEquals(0f, ltrStart.left, 1e-5f)
        assertEquals(1f, ltrStart.right, 1e-5f)

        // Partially scrolled (12px from start, 108px from end): left fades at 50%, right at 100%.
        val ltrPartial = resolveScrollStateEdgeFadeFractions(scrollValue = 12, maxScrollValue = 120, maxFadePx = 24f, isRtl = false)
        assertEquals(0.5f, ltrPartial.left, 1e-5f)
        assertEquals(1f, ltrPartial.right, 1e-5f)

        // Near end (6px remaining): left full, right 25%.
        val ltrNearEnd = resolveScrollStateEdgeFadeFractions(scrollValue = 114, maxScrollValue = 120, maxFadePx = 24f, isRtl = false)
        assertEquals(1f, ltrNearEnd.left, 1e-5f)
        assertEquals(0.25f, ltrNearEnd.right, 1e-5f)

        // RTL mirrors physical left/right.
        val rtlPartial = resolveScrollStateEdgeFadeFractions(scrollValue = 12, maxScrollValue = 120, maxFadePx = 24f, isRtl = true)
        assertEquals(ltrPartial.right, rtlPartial.left, 1e-5f)
        assertEquals(ltrPartial.left, rtlPartial.right, 1e-5f)
    }

    @Test
    fun `lazy list edge fade fractions attenuate on first and last items and saturate mid-list`() {
        // Empty list produces zero fades.
        assertEquals(
            HorizontalEdgeFadeFractions.Zero,
            resolveLazyListEdgeFadeFractions(
                firstVisibleIndex = 0,
                firstVisibleOffset = 0,
                lastVisibleIndex = 0,
                lastVisibleEndOffset = 0,
                totalItemsCount = 0,
                contentViewportEndOffset = 400,
                maxFadePx = 28f,
                isRtl = false,
            ),
        )

        // First item scrolled out by 14px, last item not yet visible -> left 0.5, right 1.0.
        val startPartial = resolveLazyListEdgeFadeFractions(
            firstVisibleIndex = 0,
            firstVisibleOffset = -14,
            lastVisibleIndex = 3,
            lastVisibleEndOffset = 420,
            totalItemsCount = 8,
            contentViewportEndOffset = 400,
            maxFadePx = 28f,
            isRtl = false,
        )
        assertEquals(0.5f, startPartial.left, 1e-5f)
        assertEquals(1f, startPartial.right, 1e-5f)

        // Mid-list (neither first nor last item visible) -> full fade on both edges.
        val midList = resolveLazyListEdgeFadeFractions(
            firstVisibleIndex = 2,
            firstVisibleOffset = -4,
            lastVisibleIndex = 5,
            lastVisibleEndOffset = 380,
            totalItemsCount = 8,
            contentViewportEndOffset = 400,
            maxFadePx = 28f,
            isRtl = false,
        )
        assertEquals(1f, midList.left, 1e-5f)
        assertEquals(1f, midList.right, 1e-5f)

        // Last item overflows content viewport end by 7px -> right fades at 0.25.
        val endPartial = resolveLazyListEdgeFadeFractions(
            firstVisibleIndex = 4,
            firstVisibleOffset = -10,
            lastVisibleIndex = 7,
            lastVisibleEndOffset = 407,
            totalItemsCount = 8,
            contentViewportEndOffset = 400,
            maxFadePx = 28f,
            isRtl = false,
        )
        assertEquals(1f, endPartial.left, 1e-5f)
        assertEquals(0.25f, endPartial.right, 1e-5f)

        // Short list that fits completely inside viewport -> no fade on either side.
        val fitsAll = resolveLazyListEdgeFadeFractions(
            firstVisibleIndex = 0,
            firstVisibleOffset = 0,
            lastVisibleIndex = 2,
            lastVisibleEndOffset = 280,
            totalItemsCount = 3,
            contentViewportEndOffset = 400,
            maxFadePx = 28f,
            isRtl = false,
        )
        assertEquals(HorizontalEdgeFadeFractions.Zero, fitsAll)

        // RTL mirrors physical sides; RTL + reverseLayout cancels out back to LTR physical mapping.
        val rtlEndPartial = resolveLazyListEdgeFadeFractions(
            firstVisibleIndex = 4,
            firstVisibleOffset = -10,
            lastVisibleIndex = 7,
            lastVisibleEndOffset = 407,
            totalItemsCount = 8,
            contentViewportEndOffset = 400,
            maxFadePx = 28f,
            isRtl = true,
            reverseLayout = false,
        )
        assertEquals(0.25f, rtlEndPartial.left, 1e-5f)
        assertEquals(1f, rtlEndPartial.right, 1e-5f)

        val rtlReversed = resolveLazyListEdgeFadeFractions(
            firstVisibleIndex = 4,
            firstVisibleOffset = -10,
            lastVisibleIndex = 7,
            lastVisibleEndOffset = 407,
            totalItemsCount = 8,
            contentViewportEndOffset = 400,
            maxFadePx = 28f,
            isRtl = true,
            reverseLayout = true,
        )
        assertEquals(endPartial, rtlReversed)
    }
}
