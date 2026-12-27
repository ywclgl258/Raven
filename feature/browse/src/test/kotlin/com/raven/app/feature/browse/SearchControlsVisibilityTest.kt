package com.raven.app.feature.browse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for [SearchControlsVisibility] — the rule set that replaced "show on any upward
 * gesture" with "visible only while the active list is at its absolute top".
 */
class SearchControlsVisibilityTest {

    @Test
    fun `absolute top requires first item and zero offset`() {
        assertTrue(SearchControlsVisibility.isAtAbsoluteTop(0, 0))
        assertFalse(SearchControlsVisibility.isAtAbsoluteTop(0, 1))
        assertFalse(SearchControlsVisibility.isAtAbsoluteTop(1, 0))
        assertFalse(SearchControlsVisibility.isAtAbsoluteTop(4, 120))
    }

    @Test
    fun `shouldShow returns true at top even without a forced reveal`() {
        assertTrue(SearchControlsVisibility.shouldShow(forcedVisible = false, atAbsoluteTop = true))
    }

    @Test
    fun `shouldShow returns false away from top unless forced`() {
        assertFalse(SearchControlsVisibility.shouldShow(forcedVisible = false, atAbsoluteTop = false))
        assertTrue(SearchControlsVisibility.shouldShow(forcedVisible = true, atAbsoluteTop = false))
    }

    @Test
    fun `upward scroll reveals controls once accumulated drag reaches threshold`() {
        assertFalse(SearchControlsVisibility.shouldRevealOnUpwardScroll(accumulatedUpwardPx = 12f, thresholdPx = 48f))
        assertTrue(SearchControlsVisibility.shouldRevealOnUpwardScroll(accumulatedUpwardPx = 48f, thresholdPx = 48f))
        assertTrue(SearchControlsVisibility.shouldRevealOnUpwardScroll(accumulatedUpwardPx = 96f, thresholdPx = 48f))
    }

    @Test
    fun `home position restore index accounts for inline guide card`() {
        val baseCinema = resolveCinemaRestoreTargetIndex(
            itemIndex = 4,
            columns = 2,
            hasTopBanner = true,
            showHomeInlineGuide = false,
            hasAccountShortcuts = true,
            hasFeaturedSections = true,
            sectionCount = 2,
        )
        val guidedCinema = resolveCinemaRestoreTargetIndex(
            itemIndex = 4,
            columns = 2,
            hasTopBanner = true,
            showHomeInlineGuide = true,
            hasAccountShortcuts = true,
            hasFeaturedSections = true,
            sectionCount = 2,
        )
        assertEquals(8, baseCinema)
        assertEquals(baseCinema + 1, guidedCinema)

        val baseGallery = resolveGalleryRestoreTargetIndex(
            itemIndex = 6,
            hasTopBanner = true,
            showHomeInlineGuide = false,
            hasAccountShortcuts = true,
            hasFeaturedSections = false,
            sectionCount = 1,
        )
        val guidedGallery = resolveGalleryRestoreTargetIndex(
            itemIndex = 6,
            hasTopBanner = true,
            showHomeInlineGuide = true,
            hasAccountShortcuts = true,
            hasFeaturedSections = false,
            sectionCount = 1,
        )
        assertEquals(9, baseGallery)
        assertEquals(baseGallery + 1, guidedGallery)
    }
}
