package com.raven.app.shared.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.shared.designsystem.theme.HARMONYOS_SANS_ATTRIBUTION
import com.raven.app.shared.designsystem.theme.RAVEN_TABULAR_FONT_FEATURE
import com.raven.app.shared.designsystem.theme.RavenBreakpoints
import com.raven.app.shared.designsystem.theme.RavenColors
import com.raven.app.shared.designsystem.theme.RavenDuration
import com.raven.app.shared.designsystem.theme.RavenLightColors
import com.raven.app.shared.designsystem.theme.RavenLightExtendedColors
import com.raven.app.shared.designsystem.theme.RavenMotion
import com.raven.app.shared.designsystem.theme.RavenShapes
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.RavenWindowWidthClass
import com.raven.app.shared.designsystem.theme.buildRavenTypography
import com.raven.app.shared.designsystem.theme.computeWcagContrastRatio
import com.raven.app.shared.designsystem.theme.resolveConcentricCornerRadius
import com.raven.app.shared.designsystem.theme.tabular
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RavenDesignSystemV5ContractTest {
    @Test
    fun dark_palette_meets_wcag_aa_and_ui_control_contrast() {
        val surfaces = listOf(RavenColors.Canvas, RavenColors.Surface1, RavenColors.Surface2)
        for (bg in surfaces) {
            assertTrue(computeWcagContrastRatio(RavenColors.InkPrimary, bg) >= 4.5f, "InkPrimary on $bg")
            assertTrue(computeWcagContrastRatio(RavenColors.InkSecondary, bg) >= 4.5f, "InkSecondary on $bg")
            assertTrue(computeWcagContrastRatio(RavenColors.InkTertiary, bg) >= 4.5f, "InkTertiary on $bg")
            assertTrue(computeWcagContrastRatio(RavenColors.BrandText, bg) >= 4.5f, "BrandText on $bg")
            assertTrue(computeWcagContrastRatio(RavenColors.Error, bg) >= 4.5f, "Error on $bg")
            assertTrue(computeWcagContrastRatio(RavenColors.ControlStroke, bg) >= 3.0f, "ControlStroke on $bg")
        }
        assertTrue(computeWcagContrastRatio(RavenColors.PrimaryCtaInk, RavenColors.BrandFill) >= 4.5f)
        assertTrue(computeWcagContrastRatio(RavenColors.PrimaryCtaInk, RavenColors.ErrorFill) >= 4.5f)
    }

    @Test
    fun light_palette_meets_wcag_aa_and_ui_control_contrast() {
        val surfaces = listOf(RavenLightColors.Surface, RavenLightColors.Canvas, RavenLightColors.SurfaceRaised)
        for (bg in surfaces) {
            assertTrue(computeWcagContrastRatio(RavenLightColors.InkPrimary, bg) >= 4.5f, "Light InkPrimary on $bg")
            assertTrue(computeWcagContrastRatio(RavenLightColors.InkSecondary, bg) >= 4.5f, "Light InkSecondary on $bg")
            assertTrue(computeWcagContrastRatio(RavenLightColors.InkTertiary, bg) >= 4.5f, "Light InkTertiary on $bg")
            assertTrue(computeWcagContrastRatio(RavenLightColors.BrandText, bg) >= 4.5f, "Light BrandText on $bg")
            assertTrue(computeWcagContrastRatio(RavenLightColors.Error, bg) >= 4.5f, "Light Error on $bg")
            assertTrue(computeWcagContrastRatio(RavenLightColors.ControlStroke, bg) >= 3.0f, "Light ControlStroke on $bg")
        }
        assertTrue(computeWcagContrastRatio(RavenLightExtendedColors.primaryCtaInk, RavenLightColors.Brand) >= 4.5f)
    }

    @Test
    fun forbids_legacy_obsidian_crimson_and_pink_hex_values() {
        val forbidden = setOf(Color(0xFFFF8DB4), Color(0xFF09090B), Color(0xFFFF4D58))
        val active = listOf(
            RavenColors.Canvas, RavenColors.Surface1, RavenColors.Surface2, RavenColors.Surface3,
            RavenColors.Brand, RavenColors.BrandFill, RavenColors.BrandText, RavenColors.Error,
            RavenLightColors.Canvas, RavenLightColors.Surface, RavenLightColors.Brand, RavenLightColors.Error,
        )
        active.forEach { color ->
            assertFalse(color in forbidden, "Forbidden legacy color detected: $color")
        }
    }

    @Test
    fun enforces_harmonyos_radius_spacing_breakpoints_and_motion() {
        assertEquals(4.dp, RavenShapes.MicroRadius)
        assertEquals(8.dp, RavenShapes.SmallRadius)
        assertEquals(16.dp, RavenShapes.CardRadius)
        assertEquals(20.dp, RavenShapes.ControlRadius)
        assertEquals(32.dp, RavenShapes.SheetRadius)
        assertEquals(8.dp, resolveConcentricCornerRadius(20.dp, 12.dp))
        assertEquals(4.dp, resolveConcentricCornerRadius(16.dp, 14.dp))

        assertTrue(RavenSpacing.Section >= RavenSpacing.Item * 2)
        assertTrue(RavenSpacing.GridRow > RavenSpacing.Item)
        assertEquals(16.dp, RavenBreakpoints.specFor(360.dp).marginDp)
        assertEquals(24.dp, RavenBreakpoints.specFor(700.dp).marginDp)
        assertEquals(32.dp, RavenBreakpoints.specFor(960.dp).marginDp)
        assertEquals(40.dp, RavenBreakpoints.specFor(1440.dp).marginDp)
        assertEquals(RavenWindowWidthClass.LARGE, RavenBreakpoints.classify(1200.dp))
        assertEquals(2220.dp, RavenBreakpoints.MAX_GRID_WIDTH_DP)

        assertEquals(100, RavenDuration.Micro)
        assertEquals(150, RavenDuration.Chip)
        assertEquals(200, RavenDuration.State)
        assertEquals(250, RavenDuration.Route)
        assertEquals(300, RavenDuration.Push)
        assertEquals(350, RavenDuration.Exit)
        assertTrue(RavenMotion.AMBIENT_GLOW_MAX_ALPHA <= 0.18f)
    }

    @Test
    fun enforces_harmonyos_typography_scale_and_tabular_feature() {
        val typo = buildRavenTypography(FontFamily.SansSerif)
        assertEquals(56.sp, typo.displayLarge.fontSize)
        assertEquals(30.sp, typo.headlineLarge.fontSize)
        assertEquals(16.sp, typo.bodyLarge.fontSize)
        assertEquals(10.sp, typo.labelSmall.fontSize)
        assertEquals(0.sp, typo.bodyMedium.letterSpacing)
        assertEquals(RAVEN_TABULAR_FONT_FEATURE, typo.labelMedium.tabular().fontFeatureSettings)
        assertTrue(HARMONYOS_SANS_ATTRIBUTION.contains("HarmonyOS Sans Fonts"))
    }

    @Test
    fun synced_harmonyos_font_and_license_are_unmodified() {
        val fontFile = File("build/generated/harmonyosResources/font/harmonyos_sans_sc.ttf")
        val licenseFile = File("build/generated/harmonyosResources/files/HarmonyOS-Sans-LICENSE.txt")
        assertTrue(fontFile.isFile, "Missing synced font: ${fontFile.absolutePath}")
        assertEquals(20_617_156L, fontFile.length(), "Font binary must remain unmodified")
        assertTrue(licenseFile.isFile, "Missing synced license: ${licenseFile.absolutePath}")
        assertEquals(32_766L, licenseFile.length(), "License file must remain unmodified")
    }
}
