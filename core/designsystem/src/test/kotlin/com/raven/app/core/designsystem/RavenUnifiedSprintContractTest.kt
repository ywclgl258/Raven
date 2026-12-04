package com.raven.app.core.designsystem

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RAVEN_LIST_PANE_COMPACT_DP
import com.raven.app.core.designsystem.component.RavenCompactPillTone
import com.raven.app.core.designsystem.component.RavenSafeCoverBlurRadius
import com.raven.app.core.designsystem.component.resolveCompactPillColors
import com.raven.app.core.designsystem.component.resolveListDetailAvailableWidthDp
import com.raven.app.core.designsystem.component.resolveListDetailExpanded
import com.raven.app.core.designsystem.component.resolveListDetailPaneWidthDp
import com.raven.app.core.designsystem.component.resolveNavActiveIndicatorBorderColor
import com.raven.app.core.designsystem.component.resolveRavenSnackbarColors
import com.raven.app.core.designsystem.component.resolveRestoredSecureWindowFlags
import com.raven.app.core.designsystem.component.resolveRetainedCoverTint
import com.raven.app.core.designsystem.motion.MorphIconEngine
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.RAVEN_TABULAR_FONT_FEATURE
import com.raven.app.core.designsystem.theme.RavenDarkColorScheme
import com.raven.app.core.designsystem.theme.RavenLightColorScheme
import com.raven.app.core.designsystem.theme.RavenLineHeightStyle
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenTabularLargeTextStyle
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle
import com.raven.app.core.designsystem.theme.RavenTabularSmallStrongTextStyle
import com.raven.app.core.designsystem.theme.RavenTabularSmallTextStyle
import com.raven.app.core.designsystem.theme.RavenTypography
import com.raven.app.core.designsystem.theme.computeWcagContrastRatio
import com.raven.app.core.designsystem.theme.resolveOpticalBorderStops
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.designsystem.theme.toRavenColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenUnifiedSprintContractTest {

    @Test
    fun `snackbar colors maintain WCAG AA contrast and crisp borders across themes`() {
        for ((darkTheme, scheme) in listOf(true to RavenDarkColorScheme, false to RavenLightColorScheme)) {
            val colors = scheme.toRavenColors(darkTheme)
            val standard = resolveRavenSnackbarColors(colors, reduceTransparency = false)
            val reduced = resolveRavenSnackbarColors(colors, reduceTransparency = true)

            assertEquals(colors.surface2, standard.container)
            assertEquals(colors.hairline, standard.border)
            assertEquals(colors.outlineSubtle, reduced.border)
            assertTrue(computeWcagContrastRatio(standard.messageInk, standard.container) >= 4.5f)
            assertTrue(computeWcagContrastRatio(colors.crimson, standard.container) >= 4.5f)
        }
    }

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
    fun `compact action pill satisfies WCAG 2_1 AA contrast across every tone, state, and theme`() {
        for ((darkTheme, scheme) in listOf(true to RavenDarkColorScheme, false to RavenLightColorScheme)) {
            val colors = scheme.toRavenColors(darkTheme)
            for (tone in RavenCompactPillTone.entries) {
                for (selected in listOf(false, true)) {
                    for (emphasized in listOf(false, true)) {
                        for (enabled in listOf(false, true)) {
                            for (reduceTransparency in listOf(false, true)) {
                                val resolved = resolveCompactPillColors(
                                    colors = colors,
                                    tone = tone,
                                    selected = selected,
                                    emphasized = emphasized,
                                    enabled = enabled,
                                    reduceTransparency = reduceTransparency,
                                )
                                val effectiveBg = compositeOver(resolved.container, colors.canvas)
                                val ratio = computeWcagContrastRatio(resolved.content, effectiveBg)
                                assertTrue(
                                    "Contrast $ratio < 4.5 for dark=$darkTheme tone=$tone selected=$selected emphasized=$emphasized enabled=$enabled reduce=$reduceTransparency",
                                    ratio >= 4.5f,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `optical surface preserves explicit semantic border colors in frosted mode`() {
        val spec = RavenMotion.materialSpec(RavenMaterialTier.REGULAR)
        for ((darkTheme, scheme) in listOf(true to RavenDarkColorScheme, false to RavenLightColorScheme)) {
            val colors = scheme.toRavenColors(darkTheme)

            assertNull(resolveOpticalBorderStops(colors, spec, frosted = true, darkTheme = darkTheme, borderColor = Color.Transparent))

            val defaultStops = requireNotNull(
                resolveOpticalBorderStops(colors, spec, frosted = true, darkTheme = darkTheme, borderColor = colors.hairline),
            )
            assertTrue(defaultStops.top.alpha > defaultStops.bottom.alpha)

            val customColor = colors.crimson.copy(alpha = 0.60f)
            val customStops = requireNotNull(
                resolveOpticalBorderStops(colors, spec, frosted = true, darkTheme = darkTheme, borderColor = customColor),
            )
            assertEquals(customColor.red, customStops.bottom.red, 1e-4f)
            assertEquals(customColor.green, customStops.bottom.green, 1e-4f)
            assertEquals(customColor.blue, customStops.bottom.blue, 1e-4f)
            assertEquals(customColor, customStops.bottom)
            assertTrue(customStops.top.alpha >= customStops.bottom.alpha)

            val opaqueStops = requireNotNull(
                resolveOpticalBorderStops(colors, spec, frosted = false, darkTheme = darkTheme, borderColor = colors.crimson),
            )
            assertEquals(colors.crimson, opaqueStops.top)
            assertEquals(colors.crimson, opaqueStops.bottom)
        }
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
        assertEquals(EnterTransition.None, RavenMotion.overlayFadeEnter(motionReduced = true))
        assertEquals(ExitTransition.None, RavenMotion.overlayFadeExit(motionReduced = true))
        assertEquals(EnterTransition.None, RavenMotion.sectionExpandEnter(motionReduced = true))
        assertEquals(ExitTransition.None, RavenMotion.sectionExpandExit(motionReduced = true))
        assertEquals(EnterTransition.None, RavenMotion.routeFadeEnter(motionReduced = true))
        assertEquals(ExitTransition.None, RavenMotion.routeFadeExit(motionReduced = true))

        assertNotEquals(EnterTransition.None, RavenMotion.overlayFadeEnter(motionReduced = false))
        assertNotEquals(ExitTransition.None, RavenMotion.overlayFadeExit(motionReduced = false))
        assertNotEquals(EnterTransition.None, RavenMotion.sectionExpandEnter(motionReduced = false))
        assertNotEquals(ExitTransition.None, RavenMotion.sectionExpandExit(motionReduced = false))
        assertNotEquals(EnterTransition.None, RavenMotion.routeFadeEnter(motionReduced = false))
        assertNotEquals(ExitTransition.None, RavenMotion.routeFadeExit(motionReduced = false))

        assertTrue(RavenMotion.chipColorTween(motionReduced = true) is SnapSpec<Color>)
        val chipTween = RavenMotion.chipColorTween(motionReduced = false) as TweenSpec<Color>
        assertEquals(RavenMotion.CHIP_TRANSITION_DURATION_MS, chipTween.durationMillis)
        assertEquals(RavenMotion.HarmonyDecelerationEasing, chipTween.easing)

        val navTween = RavenMotion.navTransitionSpec()
        assertEquals(RavenMotion.CHIP_TRANSITION_DURATION_MS, navTween.durationMillis)
        assertEquals(RavenMotion.HarmonyDecelerationEasing, navTween.easing)
    }

    @Test
    fun `tabular typography presets preserve matched line-height rhythm`() {
        val presets = listOf(
            RavenTabularSmallTextStyle to (11f to 14f),
            RavenTabularSmallStrongTextStyle to (11f to 14f),
            RavenTabularMediumTextStyle to (12f to 16f),
            RavenTabularLargeTextStyle to (14f to 18f),
        )
        for ((style, expected) in presets) {
            assertEquals(RAVEN_TABULAR_FONT_FEATURE, style.fontFeatureSettings)
            assertEquals(RavenLineHeightStyle, style.lineHeightStyle)
            assertEquals(expected.first, style.fontSize.value, 0.001f)
            assertEquals(expected.second, style.lineHeight.value, 0.001f)
        }
        val boldBody = RavenTypography.bodyMedium.tabular(FontWeight.SemiBold)
        assertEquals(RAVEN_TABULAR_FONT_FEATURE, boldBody.fontFeatureSettings)
        assertEquals(FontWeight.SemiBold, boldBody.fontWeight)
        assertEquals(20f, boldBody.lineHeight.value, 0.001f)
    }

    private fun compositeOver(fg: Color, bg: Color): Color {
        val a = fg.alpha.coerceIn(0f, 1f)
        return Color(
            red = fg.red * a + bg.red * (1f - a),
            green = fg.green * a + bg.green * (1f - a),
            blue = fg.blue * a + bg.blue * (1f - a),
            alpha = 1f,
        )
    }
}
