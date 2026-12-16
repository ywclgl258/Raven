package com.raven.app.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonEmphasis
import com.raven.app.core.designsystem.component.RavenButtonTone
import com.raven.app.core.designsystem.component.RavenContainerSurface
import com.raven.app.core.designsystem.component.applySelectedToggleStyling
import com.raven.app.core.designsystem.component.computeTouchTargetExpansionPx
import com.raven.app.core.designsystem.component.resolveMediumNeutralContainer
import com.raven.app.core.designsystem.component.resolveRavenButtonPalette
import com.raven.app.core.designsystem.icon.RavenIconStrokeTier
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.icon.resolveCaliberBViewportStrokeWidth
import com.raven.app.core.designsystem.icon.resolveIconStrokeTier
import com.raven.app.core.designsystem.icon.withOpticalStroke
import com.raven.app.core.designsystem.theme.RavenDarkColorScheme
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenInkLevel
import com.raven.app.core.designsystem.theme.RavenLightColorScheme
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.computeWcagContrastRatio
import com.raven.app.core.designsystem.theme.resolveOpticalBorderStops
import com.raven.app.core.designsystem.theme.toRavenColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenDesignSystemV31Batch3ATest {

    @Test
    fun `five-tier frosted material specs match v3_1 table and noBlurLook offsets`() {
        data class Expected(
            val tier: RavenMaterialTier,
            val blurDp: Float,
            val saturation: Float,
            val tintAlpha: Float,
            val rimTop: Float,
            val rimBottom: Float,
            val minText: RavenInkLevel,
        )

        val table = listOf(
            Expected(RavenMaterialTier.ULTRA_THIN, 10f, 1.20f, 0.34f, 0.14f, 0.03f, RavenInkLevel.Primary),
            Expected(RavenMaterialTier.THIN, 16f, 1.40f, 0.48f, 0.16f, 0.03f, RavenInkLevel.Primary),
            Expected(RavenMaterialTier.REGULAR, 22f, 1.60f, 0.60f, 0.18f, 0.04f, RavenInkLevel.Secondary),
            Expected(RavenMaterialTier.THICK, 30f, 1.80f, 0.72f, 0.18f, 0.04f, RavenInkLevel.Tertiary),
            Expected(RavenMaterialTier.ULTRA_THICK, 40f, 2.00f, 0.82f, 0.20f, 0.05f, RavenInkLevel.Tertiary),
        )

        val colors = RavenExtendedColors()
        for (row in table) {
            val spec = RavenMotion.materialSpec(row.tier)
            assertEquals("${row.tier} blurRadius", row.blurDp, spec.blurRadius.value, 0.001f)
            assertEquals("${row.tier} saturation", row.saturation, spec.saturation, 0.001f)
            assertEquals("${row.tier} tintAlpha", row.tintAlpha, spec.tintAlpha, 0.001f)
            assertEquals("${row.tier} topAlpha", row.tintAlpha, spec.topAlpha, 0.001f)
            assertEquals("${row.tier} noBlurTintAlpha", row.tintAlpha + 0.06f, spec.noBlurTintAlpha, 0.001f)
            assertEquals("${row.tier} bottomAlpha", row.tintAlpha + 0.06f, spec.bottomAlpha, 0.001f)
            assertEquals("${row.tier} rimTopAlpha", row.rimTop, spec.rimTopAlpha, 0.001f)
            assertEquals("${row.tier} rimBottomAlpha", row.rimBottom, spec.rimBottomAlpha, 0.001f)
            assertEquals("${row.tier} noBlurRimTopAlpha", row.rimTop + 0.02f, spec.noBlurRimTopAlpha, 0.001f)
            assertEquals("${row.tier} minTextLevel", row.minText, spec.minTextLevel)

            val normalRim = requireNotNull(
                resolveOpticalBorderStops(colors, spec, frosted = true, darkTheme = true, borderColor = colors.hairline),
            )
            val noBlurRim = requireNotNull(
                resolveOpticalBorderStops(
                    colors,
                    spec,
                    frosted = true,
                    darkTheme = true,
                    borderColor = colors.hairline,
                    noBlurLook = true,
                ),
            )
            assertEquals(spec.rimTopAlpha, normalRim.top.alpha, 0.005f)
            assertEquals(spec.noBlurRimTopAlpha, noBlurRim.top.alpha, 0.005f)
        }
    }

    @Test
    fun `resolveMediumNeutralContainer derives surface fill and controlStroke across all host surfaces`() {
        for ((darkTheme, scheme) in listOf(true to RavenDarkColorScheme, false to RavenLightColorScheme)) {
            val colors = scheme.toRavenColors(darkTheme)

            val onCanvas = resolveMediumNeutralContainer(RavenContainerSurface.Canvas, colors)
            assertEquals(colors.surface2, onCanvas.containerColor)
            assertEquals(colors.controlStroke, onCanvas.borderColor)

            val onSurface1 = resolveMediumNeutralContainer(RavenContainerSurface.Surface1, colors)
            assertEquals(colors.surface2, onSurface1.containerColor)
            assertEquals(colors.controlStroke, onSurface1.borderColor)

            val onSurface2 = resolveMediumNeutralContainer(RavenContainerSurface.Surface2, colors)
            assertEquals(colors.surface1, onSurface2.containerColor)
            assertEquals(colors.controlStroke, onSurface2.borderColor)

            val onSurface3 = resolveMediumNeutralContainer(RavenContainerSurface.Surface3, colors)
            assertEquals(colors.surface2, onSurface3.containerColor)
            assertEquals(colors.controlStroke, onSurface3.borderColor)
        }
    }

    @Test
    fun `resolveRavenButtonPalette covers all emphasis x tone combinations and safe fallbacks`() {
        val colors = RavenExtendedColors()

        val highBrand = resolveRavenButtonPalette(RavenButtonEmphasis.High, RavenButtonTone.Brand, colors = colors)
        assertEquals(colors.crimsonFill, highBrand.containerColor)
        assertEquals(colors.onCrimsonFill, highBrand.contentColor)
        assertNull(highBrand.borderColor)

        val highInverse = resolveRavenButtonPalette(RavenButtonEmphasis.High, RavenButtonTone.Inverse, colors = colors)
        assertEquals(colors.primaryCtaContainer, highInverse.containerColor)
        assertEquals(colors.primaryCtaInk, highInverse.contentColor)

        val highDanger = resolveRavenButtonPalette(RavenButtonEmphasis.High, RavenButtonTone.Danger, colors = colors)
        assertEquals(colors.errorFill, highDanger.containerColor)
        assertEquals(colors.onErrorFill, highDanger.contentColor)

        val mediumBrand = resolveRavenButtonPalette(RavenButtonEmphasis.Medium, RavenButtonTone.Brand, colors = colors)
        assertEquals(colors.crimsonText, mediumBrand.contentColor)
        assertTrue(mediumBrand.borderColor != null)

        val mediumNeutral = resolveRavenButtonPalette(
            RavenButtonEmphasis.Medium,
            RavenButtonTone.Neutral,
            containerSurface = RavenContainerSurface.Surface2,
            colors = colors,
        )
        assertEquals(colors.surface1, mediumNeutral.containerColor)
        assertEquals(colors.inkPrimary, mediumNeutral.contentColor)
        assertEquals(colors.controlStroke, mediumNeutral.borderColor)

        val mediumDanger = resolveRavenButtonPalette(RavenButtonEmphasis.Medium, RavenButtonTone.Danger, colors = colors)
        assertEquals(colors.surface2, mediumDanger.containerColor)
        assertEquals(colors.error, mediumDanger.contentColor)

        val lowBrand = resolveRavenButtonPalette(RavenButtonEmphasis.Low, RavenButtonTone.Brand, colors = colors)
        assertEquals(Color.Transparent, lowBrand.containerColor)
        assertEquals(colors.crimsonText, lowBrand.contentColor)

        val lowNeutral = resolveRavenButtonPalette(RavenButtonEmphasis.Low, RavenButtonTone.Neutral, colors = colors)
        assertEquals(Color.Transparent, lowNeutral.containerColor)
        assertEquals(colors.inkSecondary, lowNeutral.contentColor)

        val lowDanger = resolveRavenButtonPalette(RavenButtonEmphasis.Low, RavenButtonTone.Danger, colors = colors)
        assertEquals(Color.Transparent, lowDanger.containerColor)
        assertEquals(colors.error, lowDanger.contentColor)

        // Undefined slots safely fall back to nearest valid palette.
        assertEquals(
            resolveRavenButtonPalette(RavenButtonEmphasis.Medium, RavenButtonTone.Neutral, colors = colors),
            resolveRavenButtonPalette(RavenButtonEmphasis.High, RavenButtonTone.Neutral, colors = colors),
        )
        assertEquals(
            resolveRavenButtonPalette(RavenButtonEmphasis.Medium, RavenButtonTone.Neutral, colors = colors),
            resolveRavenButtonPalette(RavenButtonEmphasis.Medium, RavenButtonTone.Inverse, colors = colors),
        )
        assertEquals(lowNeutral, resolveRavenButtonPalette(RavenButtonEmphasis.Low, RavenButtonTone.Inverse, colors = colors))

        // Selected toggle lifts medium neutral border to crimson.
        val toggled = applySelectedToggleStyling(mediumNeutral, RavenButtonEmphasis.Medium, selected = true, colors = colors)
        assertEquals(colors.crimson, toggled.borderColor)
        assertEquals(colors.surface3, toggled.containerColor)

        // AA contrast check on all valid combinations across both dark and light themes.
        for ((darkTheme, scheme) in listOf(true to RavenDarkColorScheme, false to RavenLightColorScheme)) {
            val themeColors = scheme.toRavenColors(darkTheme)
            for (emphasis in RavenButtonEmphasis.entries) {
                for (tone in RavenButtonTone.entries) {
                    val p = resolveRavenButtonPalette(emphasis, tone, RavenContainerSurface.Canvas, themeColors)
                    val bg = compositeOver(p.containerColor, themeColors.canvas)
                    val ratio = computeWcagContrastRatio(p.contentColor, bg)
                    assertTrue("Expected AA >= 4.5 for dark=$darkTheme $emphasis+$tone, got $ratio", ratio >= 4.5f)
                }
            }
        }
    }

    @Test
    fun `caliber B viewport stroke widths and multi-tier cache isolation remain exact`() {
        val expected = listOf(
            24.dp to (RavenIconStrokeTier.BOLD to 2.0f),
            20.dp to (RavenIconStrokeTier.NORMAL to 2.1f),
            18.dp to (RavenIconStrokeTier.NORMAL to 2.333f),
            16.dp to (RavenIconStrokeTier.NORMAL to 2.625f),
            14.dp to (RavenIconStrokeTier.FINE to 2.571f),
            12.dp to (RavenIconStrokeTier.FINE to 3.0f),
        )
        for ((size, pair) in expected) {
            assertEquals(pair.first, resolveIconStrokeTier(size))
            assertEquals(pair.second, resolveCaliberBViewportStrokeWidth(size), 0.001f)
        }

        val base = RavenIcons.Outlined.FilterList
        val v24 = base.withOpticalStroke(24.dp)
        val v16 = base.withOpticalStroke(16.dp)
        val v12 = base.withOpticalStroke(12.dp)

        assertNotEquals(v24, v16)
        assertNotEquals(v16, v12)
        assertSame(v24, base.withOpticalStroke(24.dp))
        assertSame(v16, base.withOpticalStroke(16.dp))
        assertSame(v12, base.withOpticalStroke(12.dp))

        assertEquals(2.0f, firstStrokeWidth(v24.root), 0.001f)
        assertEquals(2.625f, firstStrokeWidth(v16.root), 0.001f)
        assertEquals(3.0f, firstStrokeWidth(v12.root), 0.001f)
    }

    @Test
    fun `touch target expansion computes layout-neutral axis padding cleanly`() {
        assertEquals(10 to 10, computeTouchTargetExpansionPx(28, 28, 48, expandHorizontally = true, expandVertically = true))
        assertEquals(0 to 8, computeTouchTargetExpansionPx(64, 32, 48, expandHorizontally = false, expandVertically = true))
        assertEquals(0 to 0, computeTouchTargetExpansionPx(52, 48, 48, expandHorizontally = true, expandVertically = true))
    }

    private fun firstStrokeWidth(group: VectorGroup): Float {
        for (i in 0 until group.size) {
            when (val node = group[i]) {
                is VectorPath -> if (node.stroke != null) return node.strokeLineWidth
                is VectorGroup -> {
                    val nested = firstStrokeWidth(node)
                    if (nested > 0f) return nested
                }
            }
        }
        return 0f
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
