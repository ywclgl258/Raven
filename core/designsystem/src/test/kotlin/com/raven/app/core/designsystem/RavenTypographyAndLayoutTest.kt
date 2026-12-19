package com.raven.app.core.designsystem

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.raven.app.core.designsystem.component.RAVEN_EDGE_FEATHER_HEIGHT_DP
import com.raven.app.core.designsystem.component.RAVEN_LIST_PANE_COMPACT_DP
import com.raven.app.core.designsystem.component.RAVEN_LIST_PANE_EXTRA_LARGE_DP
import com.raven.app.core.designsystem.component.RAVEN_LIST_PANE_WIDE_DP
import com.raven.app.core.designsystem.component.ravenAdaptiveBoundsTransform
import com.raven.app.core.designsystem.component.resolveListDetailAvailableWidthDp
import com.raven.app.core.designsystem.component.resolveListDetailExpanded
import com.raven.app.core.designsystem.component.resolveListDetailPaneWidthDp
import com.raven.app.core.designsystem.component.segmentIndicatorTranslation
import com.raven.app.core.designsystem.component.shouldRenderEdgeToEdgeFeather
import com.raven.app.core.designsystem.theme.RAVEN_AMBIENT_MAX_TONE
import com.raven.app.core.designsystem.theme.RAVEN_AMBIENT_MIN_CONTRAST_ON_CANVAS
import com.raven.app.core.designsystem.theme.RAVEN_AMBIENT_MIN_TONE
import com.raven.app.core.designsystem.theme.RAVEN_VAR_SLANT_MIN
import com.raven.app.core.designsystem.theme.RAVEN_VAR_WEIGHT_MAX
import com.raven.app.core.designsystem.theme.RAVEN_VAR_WEIGHT_MIN
import com.raven.app.core.designsystem.theme.RAVEN_VAR_WIDTH_DEFAULT
import com.raven.app.core.designsystem.theme.RAVEN_VAR_WIDTH_MAX
import com.raven.app.core.designsystem.theme.RAVEN_VAR_WIDTH_MIN
import com.raven.app.core.designsystem.theme.RavenColors
import com.raven.app.core.designsystem.theme.RavenLineHeightStyle
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenTypography
import com.raven.app.core.designsystem.theme.RavenVariableFontSpec
import com.raven.app.core.designsystem.theme.buildRavenFontVariationSettings
import com.raven.app.core.designsystem.theme.clampVariableFontSpec
import com.raven.app.core.designsystem.theme.computePerceptualTone
import com.raven.app.core.designsystem.theme.computeWcagContrastRatio
import com.raven.app.core.designsystem.theme.ensureMinimumContrastOnObsidian
import com.raven.app.core.designsystem.theme.extractAmbientCoverColorFromArgb
import com.raven.app.core.designsystem.theme.harmonizeAmbientTintForObsidian
import com.raven.app.core.designsystem.theme.interpolateRavenTextStyle
import com.raven.app.core.designsystem.theme.lerpVariableFontSpec
import com.raven.app.core.designsystem.theme.quantizeVariableFontWeight
import com.raven.app.core.designsystem.theme.quantizeVariableFontWidth
import com.raven.app.core.designsystem.theme.resolveRavenVariableFontFamily
import com.raven.app.core.designsystem.theme.supportsVariableFontAxes
import com.raven.app.core.designsystem.theme.toPerceptualHctApprox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenTypographyAndLayoutTest {

    @Test
    fun `typography hierarchy preserves optical line-height rhythm and vertical centering`() {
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
            assertEquals(RavenLineHeightStyle, style.lineHeightStyle)
            assertTrue(style.fontSize.isSp)
            assertTrue(style.lineHeight.isSp)
            val ratio = style.lineHeight.value / style.fontSize.value
            assertTrue("Expected comfortable line-height ratio in 1.12..1.50, got $ratio", ratio in 1.12f..1.50f)
        }
    }

    @Test
    fun `variable font spec clamping, quantization, interpolation, and API gating stay safe`() {
        assertFalse(supportsVariableFontAxes(sdkInt = 24))
        assertFalse(supportsVariableFontAxes(sdkInt = 25))
        assertTrue(supportsVariableFontAxes(sdkInt = 26))
        assertTrue(supportsVariableFontAxes(sdkInt = 35))

        val sanitized = clampVariableFontSpec(
            RavenVariableFontSpec(
                weight = 1500,
                width = Float.NaN,
                opticalSizeSp = -12f,
                slant = -99f,
            ),
        )
        assertEquals(RAVEN_VAR_WEIGHT_MAX, sanitized.weight)
        assertEquals(RAVEN_VAR_WIDTH_DEFAULT, sanitized.width, 0.001f)
        assertNull(sanitized.opticalSizeSp)
        assertEquals(RAVEN_VAR_SLANT_MIN, sanitized.slant, 0.001f)

        val lowClamped = clampVariableFontSpec(
            RavenVariableFontSpec(weight = 10, width = 30f, opticalSizeSp = 2f, slant = 15f),
        )
        assertEquals(RAVEN_VAR_WEIGHT_MIN, lowClamped.weight)
        assertEquals(RAVEN_VAR_WIDTH_MIN, lowClamped.width, 0.001f)
        assertEquals(8f, lowClamped.opticalSizeSp ?: 0f, 0.001f)
        assertEquals(0f, lowClamped.slant, 0.001f)

        assertEquals(500, quantizeVariableFontWeight(510))
        assertEquals(525, quantizeVariableFontWeight(513))
        assertEquals(600, quantizeVariableFontWeight(595))
        assertEquals(102f, quantizeVariableFontWidth(101.6f), 0.001f)
        assertEquals(RAVEN_VAR_WIDTH_DEFAULT, quantizeVariableFontWidth(Float.POSITIVE_INFINITY), 0.001f)
        assertEquals(RAVEN_VAR_WIDTH_MAX, quantizeVariableFontWidth(200f), 0.001f)

        val start = RavenVariableFontSpec(weight = 400, width = 100f, opticalSizeSp = 14f, slant = 0f)
        val end = RavenVariableFontSpec(weight = 700, width = 108f, opticalSizeSp = 22f, slant = -6f)
        val mid = lerpVariableFontSpec(start, end, 0.5f)
        assertEquals(550, mid.weight)
        assertEquals(104f, mid.width, 0.001f)
        assertEquals(18f, mid.opticalSizeSp ?: 0f, 0.001f)
        assertEquals(-3f, mid.slant, 0.001f)
        assertEquals(start, lerpVariableFontSpec(start, end, Float.NaN))
        assertEquals(end, lerpVariableFontSpec(start, end, 2.5f))

        val settings = buildRavenFontVariationSettings(mid)
        val axisNames = settings.settings.map { it.axisName }.toSet()
        assertEquals(setOf("wght", "wdth", "opsz", "slnt"), axisNames)

        // API < 26 or blank family degrades cleanly to FontFamily.SansSerif
        assertSame(FontFamily.SansSerif, resolveRavenVariableFontFamily(mid, sdkInt = 24))
        assertSame(FontFamily.SansSerif, resolveRavenVariableFontFamily(mid, sdkInt = 25))
        assertSame(FontFamily.SansSerif, resolveRavenVariableFontFamily(mid, sdkInt = 35, deviceFamilyName = " "))
        assertNotEquals(FontFamily.SansSerif, resolveRavenVariableFontFamily(mid, sdkInt = 26))

        // Style morph interpolates size/weight on all APIs and binds variable font only on API 26+
        val morphedLegacy = interpolateRavenTextStyle(
            start = RavenTypography.titleLarge,
            end = RavenTypography.titleMedium.copy(fontWeight = FontWeight.Bold),
            fraction = 0.5f,
            sdkInt = 24,
        )
        assertEquals(17.0f, morphedLegacy.fontSize.value, 0.01f)
        assertEquals(600, morphedLegacy.fontWeight?.weight)
        assertSame(FontFamily.SansSerif, morphedLegacy.fontFamily)

        val morphedModern = interpolateRavenTextStyle(
            start = RavenTypography.titleLarge,
            end = RavenTypography.titleMedium.copy(fontWeight = FontWeight.Bold),
            fraction = 0.5f,
            sdkInt = 35,
        )
        assertEquals(17.0f, morphedModern.fontSize.value, 0.01f)
        assertEquals(600, morphedModern.fontWeight?.weight)
        assertNotEquals(FontFamily.SansSerif, morphedModern.fontFamily)
    }

    @Test
    fun `HCT perceptual ambient color harmonizes all hues cleanly for HarmonyOS Dark`() {
        assertEquals(0f, computePerceptualTone(Color.Black), 0.1f)
        assertEquals(100f, computePerceptualTone(Color.White), 0.1f)
        assertTrue(computePerceptualTone(RavenColors.Canvas) < 5f)
        assertTrue(computePerceptualTone(RavenColors.InkPrimary) > 95f)

        // Extreme hues across the color wheel (glaring yellow, deep indigo, cyan, crimson, emerald, violet)
        val extremeCovers = mapOf(
            "yellow" to 0xFFFFFF00.toInt(),
            "indigo" to 0xFF1A237E.toInt(),
            "cyan" to 0xFF00FFFF.toInt(),
            "emerald" to 0xFF00E676.toInt(),
            "crimson" to 0xFFD50000.toInt(),
            "violet" to 0xFF6200EA.toInt(),
        )
        for ((name, argb) in extremeCovers) {
            val tint = extractAmbientCoverColorFromArgb(IntArray(64) { argb })
            val tone = computePerceptualTone(tint)
            val contrastOnCanvas = computeWcagContrastRatio(tint, RavenColors.Canvas)
            assertTrue(
                "Expected $name ambient tint tone in $RAVEN_AMBIENT_MIN_TONE..$RAVEN_AMBIENT_MAX_TONE, got $tone",
                tone in (RAVEN_AMBIENT_MIN_TONE - 0.6f)..(RAVEN_AMBIENT_MAX_TONE + 0.6f),
            )
            assertTrue(
                "Expected $name ambient contrast on Canvas >= $RAVEN_AMBIENT_MIN_CONTRAST_ON_CANVAS, got $contrastOnCanvas",
                contrastOnCanvas >= RAVEN_AMBIENT_MIN_CONTRAST_ON_CANVAS,
            )

            // Blending the harmonized tint at max ambient alpha (0.18f) must keep foreground ink WCAG AA safe
            val blendedBackdrop = compositeOver(tint, alpha = RavenMotion.AMBIENT_GLOW_MAX_ALPHA, bg = RavenColors.Canvas)
            assertTrue(
                "Expected InkPrimary contrast >= 10:1 over $name ambient glow",
                computeWcagContrastRatio(RavenColors.InkPrimary, blendedBackdrop) >= 10f,
            )
            assertTrue(
                "Expected InkSecondary contrast >= 4.5:1 over $name ambient glow",
                computeWcagContrastRatio(RavenColors.InkSecondary, blendedBackdrop) >= 4.5f,
            )
        }

        // Glaring yellow is tamed (not blown out) while retaining warm hue dominance
        val yellowTint = extractAmbientCoverColorFromArgb(IntArray(64) { 0xFFFFFF00.toInt() })
        assertTrue(yellowTint.red > yellowTint.blue && yellowTint.green > yellowTint.blue)

        // Near-white / near-black covers cleanly fall back to RavenColors.Crimson
        assertEquals(RavenColors.Crimson, extractAmbientCoverColorFromArgb(IntArray(32) { 0xFFFAFAFA.toInt() }))
        assertEquals(RavenColors.Crimson, extractAmbientCoverColorFromArgb(IntArray(32) { 0xFF050507.toInt() }))

        // HCT approx descriptor stays bounded
        val hct = toPerceptualHctApprox(harmonizeAmbientTintForObsidian(RavenColors.Crimson))
        assertTrue(hct.hueDegrees in 0f..360f)
        assertTrue(hct.chroma in 0f..100f)
        assertTrue(hct.tone in (RAVEN_AMBIENT_MIN_TONE - 0.6f)..(RAVEN_AMBIENT_MAX_TONE + 0.6f))
    }

    @Test
    fun `ensureMinimumContrastOnObsidian lifts low-contrast colors while preserving compliant ones`() {
        // Already high-contrast color stays untouched
        assertEquals(RavenColors.InkPrimary, ensureMinimumContrastOnObsidian(RavenColors.InkPrimary))

        // Very dark blue foreground is lifted along the same blue hue until contrast >= 4.5:1
        val darkBlue = Color(red = 0.08f, green = 0.12f, blue = 0.34f, alpha = 0.9f)
        val lifted = ensureMinimumContrastOnObsidian(darkBlue, RavenColors.Canvas, minContrastRatio = 4.5f)
        assertTrue(computeWcagContrastRatio(lifted, RavenColors.Canvas) >= 4.45f)
        assertTrue("Expected hue preserved (blue > red), got $lifted", lifted.blue > lifted.red)
        assertEquals(darkBlue.alpha, lifted.alpha, 0.001f)
    }

    @Test
    fun `chrome above list-detail resolves from measured width, not the raw window width`() {
        // 864dp tablet with a NavigationRail leaves 768dp for the detail area: the master pane stays
        // closed even though the raw window width alone already crosses the 840dp split threshold.
        assertTrue(resolveListDetailExpanded(864))
        val available = resolveListDetailAvailableWidthDp(
            hasBoundedWidth = true,
            maxWidthDp = 768f,
            fallbackWindowWidthDp = 864,
        )
        assertEquals(768, available)
        assertFalse(resolveListDetailExpanded(available))
        // Unbounded measurement (e.g. inside a horizontal scroll) falls back to the window width.
        assertEquals(864, resolveListDetailAvailableWidthDp(false, Float.POSITIVE_INFINITY, 864))
    }

    @Test
    fun `adaptive list-detail breakpoints, Lookahead bounds transform, edge feathers, and tab math stay consistent`() {
        assertFalse(resolveListDetailExpanded(839))
        assertTrue(resolveListDetailExpanded(840))
        assertEquals(0, resolveListDetailPaneWidthDp(600))
        assertEquals(0, resolveListDetailPaneWidthDp(839))
        assertEquals(RAVEN_LIST_PANE_COMPACT_DP, resolveListDetailPaneWidthDp(840))
        assertEquals(RAVEN_LIST_PANE_COMPACT_DP, resolveListDetailPaneWidthDp(1199))
        assertEquals(RAVEN_LIST_PANE_WIDE_DP, resolveListDetailPaneWidthDp(1200))
        assertEquals(RAVEN_LIST_PANE_WIDE_DP, resolveListDetailPaneWidthDp(1599))
        assertEquals(RAVEN_LIST_PANE_EXTRA_LARGE_DP, resolveListDetailPaneWidthDp(1600))

        val initial = Rect(0f, 0f, 400f, 800f)
        val target = Rect(304f, 0f, 1000f, 800f)
        val reducedSpec = ravenAdaptiveBoundsTransform(motionReduced = true).createAnimationSpec(initial, target)
        assertTrue("Expected SnapSpec when motionReduced=true", reducedSpec is SnapSpec)

        val springSpec = ravenAdaptiveBoundsTransform(motionReduced = false).createAnimationSpec(initial, target)
        assertTrue("Expected SpringSpec when motionReduced=false", springSpec is SpringSpec)
        val typedSpring = springSpec as SpringSpec<Rect>
        assertEquals(0.88f, typedSpring.dampingRatio, 0.001f)
        assertEquals(280f, typedSpring.stiffness, 0.001f)

        // Edge-to-Edge soft feathers strictly respect LocalReduceTransparency
        assertEquals(14, RAVEN_EDGE_FEATHER_HEIGHT_DP)
        assertTrue(shouldRenderEdgeToEdgeFeather(reduceTransparency = false, enabled = true))
        assertFalse(shouldRenderEdgeToEdgeFeather(reduceTransparency = true, enabled = true))
        assertFalse(shouldRenderEdgeToEdgeFeather(reduceTransparency = false, enabled = false))

        // Segmented tab indicator math
        assertEquals(0f, segmentIndicatorTranslation(0f, 3, 120f), 0.001f)
        assertEquals(180f, segmentIndicatorTranslation(1.5f, 3, 120f), 0.001f)
        assertEquals(240f, segmentIndicatorTranslation(5f, 3, 120f), 0.001f)
        assertEquals(0f, segmentIndicatorTranslation(Float.NaN, 3, 120f), 0.001f)
        assertEquals(0f, segmentIndicatorTranslation(1f, 0, 120f), 0.001f)
    }

    private fun compositeOver(fg: Color, alpha: Float, bg: Color): Color = Color(
        red = fg.red * alpha + bg.red * (1f - alpha),
        green = fg.green * alpha + bg.green * (1f - alpha),
        blue = fg.blue * alpha + bg.blue * (1f - alpha),
        alpha = 1f,
    )
}
