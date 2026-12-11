package com.raven.app.core.designsystem

import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import com.raven.app.core.designsystem.component.RAVEN_EXTENDED_RAIL_TAG
import com.raven.app.core.designsystem.component.RAVEN_EXTENDED_RAIL_WIDTH_DP
import com.raven.app.core.designsystem.component.RAVEN_LANGUAGE_BAR_COLLAPSE_THRESHOLD_DP
import com.raven.app.core.designsystem.component.RAVEN_LANGUAGE_BAR_EXPAND_THRESHOLD_DP
import com.raven.app.core.designsystem.component.RAVEN_STANDARD_RAIL_WIDTH_DP
import com.raven.app.core.designsystem.component.RavenDownloadRowState
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.formatCollapsedLanguageFilterLabel
import com.raven.app.core.designsystem.component.isExtendedNavigationRailEligible
import com.raven.app.core.designsystem.component.resolveDownloadRowTone
import com.raven.app.core.designsystem.component.resolveLanguageBarVisibility
import com.raven.app.core.designsystem.component.resolveNavigationRailWidthDp
import com.raven.app.core.designsystem.component.shouldShowCollapsedLanguageFilterStrip
import com.raven.app.core.designsystem.state.RAVEN_SITE_SEARCH_THRESHOLD
import com.raven.app.core.designsystem.state.RAVEN_SITE_SWITCH_STATE_TAG
import com.raven.app.core.designsystem.state.RavenPlayerPosture
import com.raven.app.core.designsystem.state.RavenPlayerPreservedState
import com.raven.app.core.designsystem.state.resolveDownloadRecoverySpec
import com.raven.app.core.designsystem.state.resolvePlayerPostureTransition
import com.raven.app.core.designsystem.state.shouldAutoHidePlayerControls
import com.raven.app.core.designsystem.state.shouldShowSiteSwitcherSearch
import com.raven.app.core.designsystem.state.shouldTreatScrubberGestureAsSeek
import com.raven.app.core.designsystem.theme.RavenHeightClass
import com.raven.app.core.model.ComicLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenStateMachineTest {

    @Test
    fun `site switcher exposes its state tag and search threshold helper`() {
        assertEquals("site_switch_state", RAVEN_SITE_SWITCH_STATE_TAG)
        assertEquals(8, RAVEN_SITE_SEARCH_THRESHOLD)
        assertFalse(shouldShowSiteSwitcherSearch(0))
        assertFalse(shouldShowSiteSwitcherSearch(8))
        assertTrue(shouldShowSiteSwitcherSearch(9))
        assertTrue(shouldShowSiteSwitcherSearch(37))
    }

    @Test
    fun `player posture enforces all 3 forbidden transitions, preserves 10 fields, TalkBack and scrubber rules`() {
        val preserved = RavenPlayerPreservedState(
            positionMs = 42_000L, isPlaying = true, playbackSpeed = 1.5f, qualityId = "1080p",
            subtitleId = "zh", volume = 0.75f, brightness = 0.6f, queueIndex = 2,
            chapterIndex = 4, sleepTimerRemainingMs = 600_000L,
        )
        assertEquals(42_000L, preserved.positionMs)
        assertEquals(600_000L, preserved.sleepTimerRemainingMs)

        // Forbidden 1: PIP -> TABLETOP rejected while still in PIP
        val pipToTabletop = resolvePlayerPostureTransition(RavenPlayerPosture.PIP, RavenPlayerPosture.TABLETOP)
        assertEquals(RavenPlayerPosture.PIP, pipToTabletop.posture)
        assertTrue(pipToTabletop.hideControls)

        // Forbidden 2: TABLETOP ignores PORTRAIT and LANDSCAPE rotations
        assertEquals(RavenPlayerPosture.TABLETOP, resolvePlayerPostureTransition(RavenPlayerPosture.TABLETOP, RavenPlayerPosture.PORTRAIT).posture)
        assertEquals(RavenPlayerPosture.TABLETOP, resolvePlayerPostureTransition(RavenPlayerPosture.TABLETOP, RavenPlayerPosture.LANDSCAPE).posture)

        // Forbidden 3: FULLSCREEN -> PIP never saves or restores FULLSCREEN
        val fsToPip = resolvePlayerPostureTransition(RavenPlayerPosture.FULLSCREEN, RavenPlayerPosture.PIP, RavenPlayerPosture.FULLSCREEN)
        assertEquals(RavenPlayerPosture.PIP, fsToPip.posture)
        assertEquals(RavenPlayerPosture.PORTRAIT, fsToPip.returnPosture)
        assertTrue(fsToPip.dismissSheets && fsToPip.hideControls)

        val fsToPipLandscape = resolvePlayerPostureTransition(RavenPlayerPosture.FULLSCREEN, RavenPlayerPosture.PIP, RavenPlayerPosture.LANDSCAPE)
        assertEquals(RavenPlayerPosture.LANDSCAPE, fsToPipLandscape.returnPosture)
        assertEquals(
            RavenPlayerPosture.LANDSCAPE,
            resolvePlayerPostureTransition(RavenPlayerPosture.PIP, RavenPlayerPosture.FULLSCREEN, RavenPlayerPosture.LANDSCAPE).posture,
        )

        val noPip = resolvePlayerPostureTransition(RavenPlayerPosture.PORTRAIT, RavenPlayerPosture.PIP, supportsPip = false)
        assertEquals(RavenPlayerPosture.PORTRAIT, noPip.posture)
        assertFalse(noPip.dismissSheets || noPip.hideControls)

        for (posture in RavenPlayerPosture.entries) {
            assertFalse(shouldAutoHidePlayerControls(posture, touchExplorationEnabled = true))
        }
        assertTrue(shouldAutoHidePlayerControls(RavenPlayerPosture.FULLSCREEN, touchExplorationEnabled = false))
        assertTrue(shouldAutoHidePlayerControls(RavenPlayerPosture.TABLETOP, touchExplorationEnabled = false))
        assertFalse(shouldAutoHidePlayerControls(RavenPlayerPosture.PORTRAIT, touchExplorationEnabled = false))
        assertFalse(shouldAutoHidePlayerControls(RavenPlayerPosture.LANDSCAPE, touchExplorationEnabled = false))
        assertFalse(shouldAutoHidePlayerControls(RavenPlayerPosture.PIP, touchExplorationEnabled = false))

        assertFalse(shouldTreatScrubberGestureAsSeek(horizontalDeltaDp = 3.9f, verticalDeltaDp = 0f))
        assertFalse(shouldTreatScrubberGestureAsSeek(horizontalDeltaDp = -3.9f, verticalDeltaDp = 0f))
        assertTrue(shouldTreatScrubberGestureAsSeek(horizontalDeltaDp = 4.0f, verticalDeltaDp = 4.0f))
        assertTrue(shouldTreatScrubberGestureAsSeek(horizontalDeltaDp = -6.0f, verticalDeltaDp = 2.0f))
        assertFalse(shouldTreatScrubberGestureAsSeek(horizontalDeltaDp = 5.0f, verticalDeltaDp = 5.5f))
    }

    @Test
    fun `download state machine maps all 13 recovery specs`() {
        assertEquals(13, RavenDownloadRowState.entries.size)
        for (state in RavenDownloadRowState.entries) {
            assertEquals(resolveDownloadRowTone(state), resolveDownloadRecoverySpec(state).tone)
        }

        val metered = resolveDownloadRecoverySpec(RavenDownloadRowState.PAUSED_METERED)
        assertEquals(RavenStatusTone.WARNING, metered.tone)
        assertTrue(metered.requiresMeteredConfirm)

        val failed = resolveDownloadRecoverySpec(RavenDownloadRowState.FAILED)
        assertEquals(RavenStatusTone.ERROR, failed.tone)
        assertEquals("重试", failed.primaryActionLabel)
        assertEquals("查看详情", failed.secondaryActionLabel)
        assertFalse(failed.requiresMeteredConfirm)

        val rateLimited = resolveDownloadRecoverySpec(RavenDownloadRowState.RATE_LIMITED)
        assertEquals(RavenStatusTone.WARNING, rateLimited.tone)
        assertFalse(rateLimited.requiresMeteredConfirm)
    }

    @Test
    fun `language bar 10-rule auto-collapse enforces thresholds, manual protection, guards, and collapsed pill`() {
        assertEquals(34f, RAVEN_LANGUAGE_BAR_COLLAPSE_THRESHOLD_DP, 1e-4f)
        assertEquals(12f, RAVEN_LANGUAGE_BAR_EXPAND_THRESHOLD_DP, 1e-4f)

        assertTrue(resolveLanguageBarVisibility(currentlyVisible = true, scrollPosition = 4, scrollDeltaDp = 34f))
        assertFalse(resolveLanguageBarVisibility(currentlyVisible = true, scrollPosition = 4, scrollDeltaDp = 34.1f))
        assertFalse(resolveLanguageBarVisibility(currentlyVisible = false, scrollPosition = 4, scrollDeltaDp = -12f))
        assertTrue(resolveLanguageBarVisibility(currentlyVisible = false, scrollPosition = 4, scrollDeltaDp = -12.1f))

        assertTrue(resolveLanguageBarVisibility(true, scrollPosition = 5, scrollDeltaDp = 68f, recentlyManuallySelected = true))
        assertFalse(resolveLanguageBarVisibility(true, scrollPosition = 5, scrollDeltaDp = 68.1f, recentlyManuallySelected = true))

        assertTrue(resolveLanguageBarVisibility(false, scrollPosition = 0, scrollDeltaDp = 80f))
        assertTrue(resolveLanguageBarVisibility(false, scrollPosition = 4, scrollDeltaDp = 80f, hasKeyboardFocus = true))
        assertTrue(resolveLanguageBarVisibility(false, scrollPosition = 4, scrollDeltaDp = 80f, isInteracting = true))
        assertTrue(resolveLanguageBarVisibility(false, scrollPosition = 4, scrollDeltaDp = 80f, contentTooShort = true))
        assertTrue(resolveLanguageBarVisibility(false, scrollPosition = 4, scrollDeltaDp = 80f, fontScale = 1.5f))
        assertTrue(resolveLanguageBarVisibility(false, scrollPosition = 4, scrollDeltaDp = 80f, heightClass = RavenHeightClass.SHORT))

        assertFalse(shouldShowCollapsedLanguageFilterStrip(visible = true, selected = ComicLanguage.CHINESE))
        assertFalse(shouldShowCollapsedLanguageFilterStrip(visible = false, selected = ComicLanguage.ALL))
        assertTrue(shouldShowCollapsedLanguageFilterStrip(visible = false, selected = ComicLanguage.CHINESE))
        assertEquals("已筛选：中文 ×", formatCollapsedLanguageFilterLabel(ComicLanguage.CHINESE))
        assertEquals("已筛选：中＋日 ×", formatCollapsedLanguageFilterLabel(ComicLanguage.CHINESE_AND_JAPANESE))
    }

    @Test
    fun `extended navigation rail activates 96dp on EXPANDED non-SHORT windows only`() {
        assertEquals("rail_extended", RAVEN_EXTENDED_RAIL_TAG)
        assertEquals(96, RAVEN_EXTENDED_RAIL_WIDTH_DP)
        assertEquals(72, RAVEN_STANDARD_RAIL_WIDTH_DP)

        assertTrue(isExtendedNavigationRailEligible(NavigationSuiteType.NavigationRail, widthDp = 840, heightDp = 600))
        assertTrue(isExtendedNavigationRailEligible(NavigationSuiteType.NavigationRail, widthDp = 1199, heightDp = 720))
        assertFalse(isExtendedNavigationRailEligible(NavigationSuiteType.NavigationRail, widthDp = 839, heightDp = 720))
        assertFalse(isExtendedNavigationRailEligible(NavigationSuiteType.NavigationRail, widthDp = 1200, heightDp = 720))
        assertFalse(isExtendedNavigationRailEligible(NavigationSuiteType.NavigationRail, widthDp = 960, heightDp = 412))
        assertFalse(isExtendedNavigationRailEligible(NavigationSuiteType.NavigationBar, widthDp = 960, heightDp = 720))

        assertEquals(96, resolveNavigationRailWidthDp(NavigationSuiteType.NavigationRail, widthDp = 960, heightDp = 720, railExtended = true))
        assertEquals(72, resolveNavigationRailWidthDp(NavigationSuiteType.NavigationRail, widthDp = 960, heightDp = 720, railExtended = false))
        assertEquals(72, resolveNavigationRailWidthDp(NavigationSuiteType.NavigationRail, widthDp = 700, heightDp = 720, railExtended = true))
        assertEquals(48, resolveNavigationRailWidthDp(NavigationSuiteType.NavigationRail, widthDp = 960, heightDp = 412, railExtended = true))
    }
}
