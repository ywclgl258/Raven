package com.raven.app.core.designsystem

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RAVEN_DRAWER_BREAKPOINT_DP
import com.raven.app.core.designsystem.component.RAVEN_RAIL_BREAKPOINT_DP
import com.raven.app.core.designsystem.component.RavenSafeCoverVisualMode
import com.raven.app.core.designsystem.component.RavenTopDestination
import com.raven.app.core.designsystem.component.computeDragSelectRange
import com.raven.app.core.designsystem.component.displayLabel
import com.raven.app.core.designsystem.component.isRavenDrawerWidth
import com.raven.app.core.designsystem.component.isRavenRailWidth
import com.raven.app.core.designsystem.component.resolveRavenNavigationSuiteType
import com.raven.app.core.designsystem.component.resolveSafeCoverVisualMode
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.designsystem.theme.RAVEN_TABULAR_FONT_FEATURE
import com.raven.app.core.designsystem.theme.RavenBodyParagraphStyle
import com.raven.app.core.designsystem.theme.RavenColors
import com.raven.app.core.designsystem.theme.RavenDarkColorScheme
import com.raven.app.core.designsystem.theme.RavenDuration
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFontFamily
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.RavenTypography
import com.raven.app.core.designsystem.theme.extractAmbientCoverColor
import com.raven.app.core.designsystem.theme.extractAmbientCoverColorFromArgb
import com.raven.app.core.designsystem.theme.ravenPressScaleFor
import com.raven.app.core.designsystem.theme.resolveConcentricCornerRadius
import com.raven.app.core.designsystem.theme.resolveMicroCornerRadius
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.RavenRoute
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenDesignTokensTest {

    @Test
    fun `obsidian palette matches locked hex specification with zero legacy pink`() {
        // Raven original Dark Obsidian + Raven Crimson color tokens under HarmonyOS v5.0 token structure
        assertEquals(Color(0xFF09090B), RavenColors.Canvas)
        assertEquals(Color(0xFF16151A), RavenColors.Surface1)
        assertEquals(Color(0xFF23232B), RavenColors.Surface2)
        assertEquals(Color(0xFF33333E), RavenColors.Surface3)
        assertEquals(Color(0x14FFFFFF), RavenColors.Hairline)
        assertEquals(Color(0xFF2A2A33), RavenColors.OutlineSubtle)
        assertEquals(Color(0xFF72727E), RavenColors.ControlStroke)
        assertEquals(Color(0xD9FF4D58), RavenColors.FocusRing)
        assertEquals(Color(0xFFF5F5F7), RavenColors.InkPrimary)
        assertEquals(Color(0xFF9E9EA8), RavenColors.InkSecondary)
        assertEquals(Color(0xFF8C8C98), RavenColors.InkTertiary)
        assertEquals(Color(0xFF6E6E7A), RavenColors.InkQuaternary)
        assertEquals(Color(0xFFFF4D58), RavenColors.Crimson)
        assertEquals(Color(0xFFFF4D58), RavenColors.Brand)
        assertEquals(Color(0xFFD02835), RavenColors.CrimsonFill)
        assertEquals(Color(0xFFD02835), RavenColors.BrandFill)
        assertEquals(Color(0xFFFF8A92), RavenColors.CrimsonText)
        assertEquals(Color(0xFFFF8A92), RavenColors.BrandText)
        assertEquals(Color(0xFFF5F5F7), RavenColors.PrimaryCtaContainer)
        assertEquals(Color(0xFF09090B), RavenColors.PrimaryCtaInk)
        assertEquals(RavenColors.Surface2.copy(alpha = 0.78f), RavenColors.SecondaryCtaContainer)
        assertEquals(RavenColors.Surface1.copy(alpha = 0.78f), RavenColors.FrostedSurfaceOverlay)
        assertEquals(RavenColors.Surface1.copy(alpha = 0.92f), RavenColors.FrostedFallbackScrim)
        assertEquals(Color(0xFF1A191F), RavenColors.ShimmerBase)
        assertEquals(Color(0xFF2A2933), RavenColors.ShimmerHighlight)
        assertEquals(Color(0xFF4AE89C), RavenColors.Success)
        assertEquals(Color(0xFFE8B828), RavenColors.Warning)
        assertEquals(Color(0xFFFF6B4A), RavenColors.Error)
        assertEquals(Color(0xFFD2281C), RavenColors.ErrorFill)
        assertEquals(Color(0xFF0F3D26), RavenColors.SuccessContainer)
        assertEquals(Color(0xFF9CF5C8), RavenColors.OnSuccessContainer)
        assertEquals(Color(0xFF3D2E00), RavenColors.WarningContainer)
        assertEquals(Color(0xFFFFD98A), RavenColors.OnWarningContainer)

        // Regression guard against legacy R34V pink (#FF8DB4)
        val legacyPink = Color(0xFFFF8DB4)
        assertNotEquals(legacyPink, RavenColors.Crimson)
        assertNotEquals(legacyPink, RavenDarkColorScheme.primary)
        assertNotEquals(legacyPink, RavenDarkColorScheme.secondary)
    }

    @Test
    fun `material dark color scheme preserves OLED canvas and disables tonal surface tint`() {
        assertEquals(RavenColors.Canvas, RavenDarkColorScheme.background)
        assertEquals(RavenColors.Surface1, RavenDarkColorScheme.surface)
        assertEquals(RavenColors.Crimson, RavenDarkColorScheme.primary)
        assertEquals(RavenColors.PrimaryCtaContainer, RavenDarkColorScheme.secondary)
        assertEquals(RavenColors.PrimaryCtaInk, RavenDarkColorScheme.onSecondary)
        assertEquals(Color(0xFF3B1517), RavenDarkColorScheme.errorContainer)
        assertEquals(Color(0xFFFFB4AB), RavenDarkColorScheme.onErrorContainer)
        assertEquals(Color.Transparent, RavenDarkColorScheme.surfaceTint)
        assertEquals(RavenColors.Hairline, RavenDarkColorScheme.outlineVariant)
        assertEquals(RavenColors.InkTertiary, RavenDarkColorScheme.outline)

        val extended = RavenExtendedColors()
        assertEquals(RavenColors.Canvas, extended.canvas)
        assertEquals(RavenColors.ControlStroke, extended.controlStroke)
        assertEquals(RavenColors.FocusRing, extended.focusRing)
        assertEquals(RavenColors.InkQuaternary, extended.inkQuaternary)
        assertEquals(RavenColors.Crimson, extended.crimson)
        assertEquals(RavenColors.CrimsonFill, extended.crimsonFill)
        assertEquals(RavenColors.InkPrimary, extended.onCrimsonFill)
        assertEquals(RavenColors.CrimsonText, extended.crimsonText)
        assertEquals(RavenColors.Brand, extended.brand)
        assertEquals(RavenColors.BrandFill, extended.brandFill)
        assertEquals(RavenColors.BrandText, extended.brandText)
        assertEquals(extended.onCrimson, extended.onBrand)
        assertEquals(extended.onCrimsonFill, extended.onBrandFill)
        assertEquals(RavenColors.ErrorFill, extended.errorFill)
        assertEquals(RavenColors.InkPrimary, extended.onErrorFill)
        assertEquals(RavenColors.ErrorContainer, extended.errorContainer)
        assertEquals(RavenColors.OnErrorContainer, extended.onErrorContainer)
        assertEquals(RavenColors.SuccessContainer, extended.successContainer)
        assertEquals(RavenColors.OnSuccessContainer, extended.onSuccessContainer)
        assertEquals(RavenColors.WarningContainer, extended.warningContainer)
        assertEquals(RavenColors.OnWarningContainer, extended.onWarningContainer)
    }

    @Test
    fun `filled accent buttons and tertiary ink satisfy WCAG 2_1 AA contrast at or above 4_5`() {
        val crimsonFillContrast = wcagContrastRatio(RavenColors.InkPrimary, RavenColors.CrimsonFill)
        val errorFillContrast = wcagContrastRatio(RavenColors.InkPrimary, RavenColors.ErrorFill)
        val tertiaryOnCanvas = wcagContrastRatio(RavenColors.InkTertiary, RavenColors.Canvas)
        val tertiaryOnSurface1 = wcagContrastRatio(RavenColors.InkTertiary, RavenColors.Surface1)
        val tertiaryOnSurface2 = wcagContrastRatio(RavenColors.InkTertiary, RavenColors.Surface2)

        assertTrue("Expected InkPrimary on CrimsonFill >= 4.5:1, got $crimsonFillContrast", crimsonFillContrast >= 4.5)
        assertTrue("Expected InkPrimary on ErrorFill >= 4.5:1, got $errorFillContrast", errorFillContrast >= 4.5)
        assertTrue("Expected InkTertiary on Canvas >= 4.5:1, got $tertiaryOnCanvas", tertiaryOnCanvas >= 4.5)
        assertTrue("Expected InkTertiary on Surface1 >= 4.5:1, got $tertiaryOnSurface1", tertiaryOnSurface1 >= 4.5)
        assertTrue("Expected InkTertiary on Surface2 >= 4.5:1, got $tertiaryOnSurface2", tertiaryOnSurface2 >= 4.5)
    }

    @Test
    fun `typography enforces HarmonyOS readable tracking and tabular numerals`() {
        // HarmonyOS Design phone typography scale: Display 56/48/38 Light, Title 30/24/20 Bold,
        // Subtitle 18/16/14 Medium, Body 16 Medium / 14·12 Regular, Caption 12/10 Medium, 0sp tracking.
        assertEquals(56f, RavenTypography.displayLarge.fontSize.value, 0.001f)
        assertEquals(FontWeight.Light, RavenTypography.displayLarge.fontWeight)
        assertEquals(48f, RavenTypography.displayMedium.fontSize.value, 0.001f)
        assertEquals(38f, RavenTypography.displaySmall.fontSize.value, 0.001f)
        assertEquals(30f, RavenTypography.headlineLarge.fontSize.value, 0.001f)
        assertEquals(FontWeight.Bold, RavenTypography.headlineLarge.fontWeight)
        assertEquals(24f, RavenTypography.headlineMedium.fontSize.value, 0.001f)
        assertEquals(20f, RavenTypography.headlineSmall.fontSize.value, 0.001f)
        assertEquals(18f, RavenTypography.titleLarge.fontSize.value, 0.001f)
        assertEquals(FontWeight.Medium, RavenTypography.titleLarge.fontWeight)
        assertEquals(16f, RavenTypography.titleMedium.fontSize.value, 0.001f)
        assertEquals(22f, RavenTypography.titleMedium.lineHeight.value, 0.001f)
        assertEquals(14f, RavenTypography.titleSmall.fontSize.value, 0.001f)
        assertEquals(20f, RavenTypography.titleSmall.lineHeight.value, 0.001f)
        assertEquals(16f, RavenTypography.bodyLarge.fontSize.value, 0.001f)
        assertEquals(FontWeight.Medium, RavenTypography.bodyLarge.fontWeight)
        assertEquals(14f, RavenTypography.bodyMedium.fontSize.value, 0.001f)
        assertEquals(12f, RavenTypography.bodySmall.fontSize.value, 0.001f)
        assertEquals(12f, RavenTypography.labelLarge.fontSize.value, 0.001f)
        assertEquals(10f, RavenTypography.labelMedium.fontSize.value, 0.001f)
        assertEquals(10f, RavenTypography.labelSmall.fontSize.value, 0.001f)
        assertEquals(16f, RavenBodyParagraphStyle.fontSize.value, 0.001f)
        assertEquals(24f, RavenBodyParagraphStyle.lineHeight.value, 0.001f)
        val allStyles = listOf(
            RavenTypography.displayLarge,
            RavenTypography.displayMedium,
            RavenTypography.displaySmall,
            RavenTypography.headlineLarge,
            RavenTypography.headlineMedium,
            RavenTypography.headlineSmall,
            RavenTypography.titleLarge,
            RavenTypography.titleMedium,
            RavenTypography.titleSmall,
            RavenTypography.bodyLarge,
            RavenTypography.bodyMedium,
            RavenTypography.bodySmall,
            RavenTypography.labelLarge,
            RavenTypography.labelMedium,
            RavenTypography.labelSmall,
        )
        allStyles.forEach { style ->
            assertEquals("HarmonyOS Sans SC must back every style", RavenFontFamily, style.fontFamily)
            assertEquals("Expected 0sp neutral tracking for HarmonyOS readability, got ${style.letterSpacing}", 0f, style.letterSpacing.value, 0.001f)
        }

        assertEquals(RAVEN_TABULAR_FONT_FEATURE, RavenTabularTextStyle.fontFeatureSettings)
        assertEquals("tnum", RavenTypography.bodyMedium.tabular().fontFeatureSettings)
    }

    @Test
    fun `shapes match HarmonyOS Design Z-depth corner geometry`() {
        // HarmonyOS 圆角参数 4 / 8 / 16 / 20 / 32 vp
        assertEquals(4.dp, RavenShapes.MicroRadius)
        assertEquals(4.dp, RavenShapes.BadgeRadius)
        assertEquals(8.dp, RavenShapes.SmallRadius)
        assertEquals(20.dp, RavenShapes.ControlRadius)
        assertEquals(16.dp, RavenShapes.CardRadius)
        assertEquals(20.dp, RavenShapes.ButtonRadius)
        assertEquals(32.dp, RavenShapes.DialogRadius)
        assertEquals(32.dp, RavenShapes.SheetRadius)
        assertEquals(CircleShape, RavenShapes.PillShape)

        assertEquals(RavenShapes.MicroRadius, resolveMicroCornerRadius(12.dp))
        assertEquals(RavenShapes.BadgeRadius, resolveMicroCornerRadius(18.dp))
        assertEquals(RavenShapes.BadgeRadius, resolveMicroCornerRadius(20.dp))
        assertEquals(RavenShapes.SmallRadius, resolveMicroCornerRadius(24.dp))
        assertEquals(12.dp, resolveConcentricCornerRadius(outerRadius = 16.dp, padding = 4.dp))
        assertNull(resolveConcentricCornerRadius(outerRadius = 16.dp, padding = 16.dp))
        assertNull(resolveConcentricCornerRadius(outerRadius = 16.dp, padding = 20.dp))
    }

    @Test
    fun `harmony optical light and material tokens stay bounded and consistent`() {
        assertEquals(Color(0x2EFFFFFF), RavenColors.LightRimTop)
        assertEquals(Color(0x0AFFFFFF), RavenColors.LightRimBottom)
        assertEquals(Color(0x2EFFFFFF), RavenColors.InteractiveGlow)
        assertEquals(Color(0x38FF4D58), RavenColors.AccentGlow)

        val extended = RavenExtendedColors()
        assertEquals(RavenColors.LightRimTop, extended.lightRimTop)
        assertEquals(RavenColors.LightRimBottom, extended.lightRimBottom)
        assertEquals(RavenColors.InteractiveGlow, extended.interactiveGlow)
        assertEquals(RavenColors.AccentGlow, extended.accentGlow)
    }

    @Test
    fun `motion enforces spring press scale, ambient glow cap, and API 31 blur gating`() {
        assertEquals(0.960f, RavenMotion.SPRING_PRESSED_SCALE, 0.0001f)
        // HarmonyOS motion durations: 100 / 150 / 200 / 250 / 300 / 350 ms tiers
        assertEquals(300, RavenMotion.PUSH_TRANSITION_DURATION_MS)
        assertEquals(33, RavenMotion.STAGGER_STEP_MS)
        assertEquals(33.33f, RavenMotion.RAVEN_FRAME_ALIGNED_STEP_MS, 0.001f)
        assertEquals(100, RavenDuration.Micro)
        assertEquals(100, RavenDuration.MicroFast)
        assertEquals(200, RavenDuration.State)
        assertEquals(250, RavenDuration.StateLong)
        assertEquals(200, RavenDuration.Enter)
        assertEquals(33.33f, RavenDuration.EnterStaggerMs, 0.001f)
        assertEquals(300, RavenDuration.Transition)
        assertEquals(350, RavenDuration.Exit)

        assertNull(ravenPressScaleFor(16.dp))
        assertNull(ravenPressScaleFor(20.dp))
        assertEquals(0.9375f, ravenPressScaleFor(24.dp) ?: 0f, 0.0001f)
        assertEquals(0.960f, ravenPressScaleFor(47.dp) ?: 0f, 0.0001f)
        assertEquals(0.960f, ravenPressScaleFor(56.dp) ?: 0f, 0.0001f)

        assertEquals(0.18f, RavenMotion.AMBIENT_GLOW_MAX_ALPHA, 0.0001f)
        assertEquals(200, RavenMotion.IMAGE_CROSSFADE_MILLIS)
        assertEquals(250, RavenMotion.TAB_TRANSITION_DURATION_MS)
        assertEquals(0.985f, RavenMotion.TAB_ENTER_INITIAL_SCALE, 0.0001f)
        assertEquals(0.72f, RavenMotion.PUSH_EXIT_ALPHA, 0.0001f)

        assertEquals(0f, RavenMotion.clampAmbientGlowAlpha(-0.5f), 0.0001f)
        assertEquals(0f, RavenMotion.clampAmbientGlowAlpha(Float.NaN), 0.0001f)
        assertEquals(0f, RavenMotion.clampAmbientGlowAlpha(Float.POSITIVE_INFINITY), 0.0001f)
        assertEquals(0.12f, RavenMotion.clampAmbientGlowAlpha(0.12f), 0.0001f)
        assertEquals(0.18f, RavenMotion.clampAmbientGlowAlpha(0.18f), 0.0001f)
        assertEquals(0.18f, RavenMotion.clampAmbientGlowAlpha(0.65f), 0.0001f)

        // API 24-30 always degrades to clean scrim; API 31+ uses native blur unless reduceTransparency is true
        assertFalse(RavenMotion.supportsNativeBlur(sdkInt = 24, reduceTransparency = false))
        assertFalse(RavenMotion.supportsNativeBlur(sdkInt = 30, reduceTransparency = false))
        assertTrue(RavenMotion.supportsNativeBlur(sdkInt = 31, reduceTransparency = false))
        assertTrue(RavenMotion.supportsNativeBlur(sdkInt = 36, reduceTransparency = false))
        assertFalse(RavenMotion.supportsNativeBlur(sdkInt = 31, reduceTransparency = true))
        assertFalse(RavenMotion.supportsNativeBlur(sdkInt = 36, reduceTransparency = true))

        // Pure optical frost gradients work across API 24+ and are gated solely by reduceTransparency
        assertTrue(RavenMotion.supportsOpticalFrost(reduceTransparency = false))
        assertFalse(RavenMotion.supportsOpticalFrost(reduceTransparency = true))
    }

    @Test
    fun `hero parallax and navigation transition math stay bounded and gap-free`() {
        val rest = RavenMotion.computeHeroPageTransform(0f)
        assertEquals(0f, rest.parallaxFraction, 0.0001f)
        assertEquals(1f, rest.artworkScale, 0.0001f)
        assertEquals(1f, rest.contentAlpha, 0.0001f)

        // Non-finite inputs safely fall back to rest transform
        assertEquals(rest, RavenMotion.computeHeroPageTransform(Float.NaN))
        assertEquals(rest, RavenMotion.computeHeroPageTransform(Float.POSITIVE_INFINITY))
        assertEquals(rest, RavenMotion.computeHeroPageTransform(Float.NEGATIVE_INFINITY))

        // Swiping left (pageOffset = -0.5) lags artwork slightly right (+parallax) without exposing edges
        val leftHalf = RavenMotion.computeHeroPageTransform(-0.5f)
        assertEquals(0.11f, leftHalf.parallaxFraction, 0.0001f)
        assertTrue(kotlin.math.abs(leftHalf.parallaxFraction) < 0.5f)
        assertEquals(1.0225f, leftHalf.artworkScale, 0.0001f)
        assertEquals(0.675f, leftHalf.contentAlpha, 0.0001f)

        // Incoming right page (pageOffset = +1.0, or overscrolled +2.5 clamped to +1.0)
        val rightFull = RavenMotion.computeHeroPageTransform(2.5f)
        assertEquals(-RavenMotion.HERO_PARALLAX_FACTOR, rightFull.parallaxFraction, 0.0001f)
        assertEquals(1f + RavenMotion.HERO_MAX_EXTRA_SCALE, rightFull.artworkScale, 0.0001f)
        assertEquals(0.35f, rightFull.contentAlpha, 0.0001f)

        // iOS parallax navigation offsets (-18% push parent exit, -20% pop parent enter)
        assertEquals(-180, RavenMotion.computeNavPushParentExitOffset(1000))
        assertEquals(0, RavenMotion.computeNavPushParentExitOffset(0))
        assertEquals(0, RavenMotion.computeNavPushParentExitOffset(-400))

        assertEquals(-200, RavenMotion.computeNavPopParentEnterOffset(1000))
        assertEquals(0, RavenMotion.computeNavPopParentEnterOffset(0))
        assertEquals(0, RavenMotion.computeNavPopParentEnterOffset(-400))

        // HarmonyOS official Friction curve (0.2, 0.0, 0.1, 1.0) starts at 0, accelerates smoothly, and lands at 1
        assertEquals(0f, RavenMotion.HarmonyDecelerationEasing.transform(0f), 0.0001f)
        assertTrue(RavenMotion.HarmonyDecelerationEasing.transform(0.5f) in 0.60f..0.95f)
        assertEquals(1f, RavenMotion.HarmonyDecelerationEasing.transform(1f), 0.0001f)
    }

    @Test
    fun `top destinations, adaptive rail breakpoint, and language labels stay consistent`() {
        val destinations = RavenTopDestination.entries
        assertEquals(5, destinations.size)
        assertEquals(listOf("首页", "发现", "搜索", "鸦巢", "我的"), destinations.map { it.label })
        assertEquals(5, destinations.map { it.testTag }.toSet().size)
        assertTrue(destinations.all { it.testTag.isNotBlank() })

        assertTrue(RavenTopDestination.HOME.matchesRoute(RavenRoute.Home))
        assertTrue(RavenTopDestination.EXPLORE.matchesRoute(RavenRoute.Explore))
        assertTrue(RavenTopDestination.SEARCH.matchesRoute(RavenRoute.Search(initialQuery = "tag", crossSite = true)))
        assertTrue(RavenTopDestination.LIBRARY.matchesRoute(RavenRoute.Library))
        assertTrue(RavenTopDestination.PROFILE.matchesRoute(RavenRoute.Profile))
        assertFalse(RavenTopDestination.HOME.matchesRoute(RavenRoute.Settings()))

        assertEquals(600, RAVEN_RAIL_BREAKPOINT_DP)
        assertEquals(1200, RAVEN_DRAWER_BREAKPOINT_DP)
        assertFalse(isRavenRailWidth(360))
        assertFalse(isRavenRailWidth(599))
        assertTrue(isRavenRailWidth(600))
        assertTrue(isRavenRailWidth(840))
        assertTrue(isRavenRailWidth(1199))
        assertFalse(isRavenRailWidth(1200))
        assertFalse(isRavenDrawerWidth(1199))
        assertTrue(isRavenDrawerWidth(1200))

        assertEquals(NavigationSuiteType.None, resolveRavenNavigationSuiteType(showNavigation = false, widthDp = 1280))
        assertEquals(NavigationSuiteType.NavigationBar, resolveRavenNavigationSuiteType(showNavigation = true, widthDp = 390))
        assertEquals(NavigationSuiteType.NavigationBar, resolveRavenNavigationSuiteType(showNavigation = true, widthDp = 600))
        assertEquals(NavigationSuiteType.NavigationBar, resolveRavenNavigationSuiteType(showNavigation = true, widthDp = 840))
        assertEquals(NavigationSuiteType.NavigationBar, resolveRavenNavigationSuiteType(showNavigation = true, widthDp = 1199))
        assertEquals(NavigationSuiteType.NavigationBar, resolveRavenNavigationSuiteType(showNavigation = true, widthDp = 1200))
        assertEquals(NavigationSuiteType.NavigationBar, resolveRavenNavigationSuiteType(showNavigation = true, widthDp = 1440))

        assertEquals("全部", ComicLanguage.ALL.displayLabel())
        assertEquals("中文", ComicLanguage.CHINESE.displayLabel())
        assertEquals("日文", ComicLanguage.JAPANESE.displayLabel())
        assertEquals("中＋日", ComicLanguage.CHINESE_AND_JAPANESE.displayLabel())
    }

    @Test
    fun `safe cover mode, drag multi-select range, and ambient cover color sampling stay deterministic`() {
        assertNotNull(LocalSafeCoverMode)
        assertEquals(
            RavenSafeCoverVisualMode.NONE,
            resolveSafeCoverVisualMode(safeCoverMode = false, allowPrivacyBlur = true, sdkInt = 34),
        )
        assertEquals(
            RavenSafeCoverVisualMode.NONE,
            resolveSafeCoverVisualMode(safeCoverMode = true, allowPrivacyBlur = false, sdkInt = 34),
        )
        assertEquals(
            RavenSafeCoverVisualMode.NATIVE_BLUR,
            resolveSafeCoverVisualMode(safeCoverMode = true, allowPrivacyBlur = true, sdkInt = 31),
        )
        assertEquals(
            RavenSafeCoverVisualMode.OBSIDIAN_MASK,
            resolveSafeCoverVisualMode(safeCoverMode = true, allowPrivacyBlur = true, sdkInt = 30),
        )

        assertEquals(2..5, computeDragSelectRange(2, 5))
        assertEquals(2..5, computeDragSelectRange(5, 2))
        assertEquals(3..3, computeDragSelectRange(3, 3))

        // Ambient cover color sampling falls back on null/empty/grayscale and extracts desaturated hue on color inputs
        assertEquals(RavenColors.Crimson, extractAmbientCoverColor(null))
        assertEquals(RavenColors.Crimson, extractAmbientCoverColorFromArgb(intArrayOf()))
        assertEquals(
            RavenColors.Crimson,
            extractAmbientCoverColorFromArgb(IntArray(16) { 0xFF808080.toInt() }),
        )
        val blueSample = extractAmbientCoverColorFromArgb(IntArray(64) { 0xFF1E88E5.toInt() })
        assertTrue("Expected dominant blue channel > red channel, got $blueSample", blueSample.blue > blueSample.red)
        assertEquals(1f, blueSample.alpha, 0.001f)
    }

    private fun wcagContrastRatio(foreground: Color, background: Color): Double {
        val l1 = relativeLuminance(foreground)
        val l2 = relativeLuminance(background)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        fun linearize(channel: Float): Double {
            val c = channel.toDouble()
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linearize(color.red) +
            0.7152 * linearize(color.green) +
            0.0722 * linearize(color.blue)
    }
}
