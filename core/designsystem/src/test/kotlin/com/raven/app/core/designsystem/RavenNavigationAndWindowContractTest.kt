package com.raven.app.core.designsystem

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RAVEN_LIST_PANE_COMPACT_DP
import com.raven.app.core.designsystem.component.RavenSafeCoverBlurRadius
import com.raven.app.core.designsystem.component.resolveListDetailAvailableWidthDp
import com.raven.app.core.designsystem.component.resolveListDetailExpanded
import com.raven.app.core.designsystem.component.resolveListDetailPaneWidthDp
import com.raven.app.core.designsystem.component.resolveNavActiveIndicatorBorderColor
import com.raven.app.core.designsystem.component.resolveRestoredSecureWindowFlags
import com.raven.app.core.designsystem.component.resolveRetainedCoverTint
import com.raven.app.core.designsystem.motion.MorphIconEngine
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.RavenDarkColorScheme
import com.raven.app.core.designsystem.theme.RavenLightColorScheme
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.computeWcagContrastRatio
import com.raven.app.core.designsystem.theme.toRavenColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenNavigationAndWindowContractTest {
    @Test
    fun `search active glyph preserves 1 to 1 stroke topology with filled lens distinction`() {
        val outline = RavenMorphIcons.SearchOutline
        val active = RavenMorphIcons.SearchActive

        assertEquals(2, outline.strokes.size)
        assertEquals(2, active.strokes.size)
        assertFalse(outline.strokes[0].fill)
        assertTrue(active.strokes[0].fill)
        assertFalse(outline.strokes[1].fill)
        assertFalse(active.strokes[1].fill)

        val plan = MorphIconEngine.buildPlan(outline, active)
        assertEquals(2, plan.pairs.size)
        assertFalse(plan.pairs[0].fromFill)
        assertTrue(plan.pairs[0].toFill)
    }

    @Test
    fun `adaptive navigation applies crimson indicator border under reduced transparency`() {
        for ((darkTheme, scheme) in listOf(true to RavenDarkColorScheme, false to RavenLightColorScheme)) {
            val colors = scheme.toRavenColors(darkTheme)
            assertEquals(Color.Transparent, resolveNavActiveIndicatorBorderColor(colors, reduceTransparency = false))
            val border = resolveNavActiveIndicatorBorderColor(colors, reduceTransparency = true)
            assertEquals(colors.crimson.copy(alpha = 0.45f), border)
            assertTrue(computeWcagContrastRatio(colors.inkPrimary, colors.surface3) >= 7.0f)
        }
    }

    @Test
    fun `retained cover tint holds valid sample across URL changes and clears when inactive or blank`() {
        val sample = Color(0xFF4267B2)
        assertEquals(sample, resolveRetainedCoverTint(active = true, coverUrl = "https://img/2.jpg", cachedTint = sample))
        assertNull(resolveRetainedCoverTint(active = false, coverUrl = "https://img/2.jpg", cachedTint = sample))
        assertNull(resolveRetainedCoverTint(active = true, coverUrl = "   ", cachedTint = sample))
        assertNull(resolveRetainedCoverTint(active = true, coverUrl = "https://img/2.jpg", cachedTint = null))
        assertEquals(18.dp, RavenSafeCoverBlurRadius)
    }

    @Test
    fun `secure window flag restoration never strips pre-existing FLAG_SECURE`() {
        val flagSecure = 0x00002000
        val unrelated = 0x00000080
        val currentWithSecure = unrelated or flagSecure

        assertEquals(unrelated, resolveRestoredSecureWindowFlags(currentWithSecure, originallySecure = false, flagMask = flagSecure))
        assertEquals(currentWithSecure, resolveRestoredSecureWindowFlags(currentWithSecure, originallySecure = true, flagMask = flagSecure))
        assertEquals(currentWithSecure, resolveRestoredSecureWindowFlags(unrelated, originallySecure = true, flagMask = flagSecure))
    }

    @Test
    fun `list detail layout uses own bounded width instead of squeezing beside navigation chrome`() {
        // Window is 860dp (>= 840dp), but a NavigationRail leaves 780dp for content -> stays single-pane!
        val availableBesideRail = resolveListDetailAvailableWidthDp(
            hasBoundedWidth = true,
            maxWidthDp = 780f,
            fallbackWindowWidthDp = 860,
        )
        assertEquals(780, availableBesideRail)
        assertFalse(resolveListDetailExpanded(availableBesideRail))
        assertEquals(0, resolveListDetailPaneWidthDp(availableBesideRail))

        // Available content area reaches 860dp -> expands cleanly to compact two-pane layout.
        val availableExpanded = resolveListDetailAvailableWidthDp(
            hasBoundedWidth = true,
            maxWidthDp = 860f,
            fallbackWindowWidthDp = 1120,
        )
        assertEquals(860, availableExpanded)
        assertTrue(resolveListDetailExpanded(availableExpanded))
        assertEquals(RAVEN_LIST_PANE_COMPACT_DP, resolveListDetailPaneWidthDp(availableExpanded))

        // Unbounded constraints fall back to window width.
        assertEquals(900, resolveListDetailAvailableWidthDp(hasBoundedWidth = false, maxWidthDp = Float.POSITIVE_INFINITY, fallbackWindowWidthDp = 900))
    }

    @Test
    fun `unified motion presets honor reduced motion and HarmonyDecelerationEasing`() {
        assertEquals(180, RavenMotion.NAV_TRANSITION_DURATION_MS)
        assertEquals(EnterTransition.None, RavenMotion.overlayFadeEnter(motionReduced = true))
        assertEquals(ExitTransition.None, RavenMotion.overlayFadeExit(motionReduced = true))
        assertEquals(EnterTransition.None, RavenMotion.sectionExpandEnter(motionReduced = true))
        assertEquals(ExitTransition.None, RavenMotion.sectionExpandExit(motionReduced = true))
        assertEquals(EnterTransition.None, RavenMotion.routeFadeEnter(motionReduced = true))
        assertEquals(ExitTransition.None, RavenMotion.routeFadeExit(motionReduced = true))

        assertNotEquals(EnterTransition.None, RavenMotion.overlayFadeEnter())
        assertNotEquals(ExitTransition.None, RavenMotion.overlayFadeExit())
        assertNotEquals(EnterTransition.None, RavenMotion.sectionExpandEnter())
        assertNotEquals(ExitTransition.None, RavenMotion.sectionExpandExit())
        assertNotEquals(EnterTransition.None, RavenMotion.routeFadeEnter())
        assertNotEquals(ExitTransition.None, RavenMotion.routeFadeExit())

        assertTrue(RavenMotion.chipColorTween(motionReduced = true) is SnapSpec<Color>)
        val chipTween = RavenMotion.chipColorTween() as TweenSpec<Color>
        assertEquals(RavenMotion.CHIP_TRANSITION_DURATION_MS, chipTween.durationMillis)
        assertEquals(RavenMotion.HarmonyDecelerationEasing, chipTween.easing)

        val navTween = RavenMotion.navTransitionSpec()
        assertEquals(RavenMotion.NAV_TRANSITION_DURATION_MS, navTween.durationMillis)
        assertEquals(RavenMotion.HarmonyDecelerationEasing, navTween.easing)
    }
}
