package com.raven.app.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.raven.app.core.designsystem.component.RavenCompactPillTone
import com.raven.app.core.designsystem.component.resolveCompactPillColors
import com.raven.app.core.designsystem.component.resolveRavenSnackbarColors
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
            assertTrue(computeWcagContrastRatio(colors.crimsonText, standard.container) >= 4.5f)
        }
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
    fun `tabular typography presets preserve matched line-height rhythm`() {
        val presets = listOf(
            RavenTabularSmallTextStyle to (10f to 14f),
            RavenTabularSmallStrongTextStyle to (10f to 14f),
            RavenTabularMediumTextStyle to (10f to 14f),
            RavenTabularLargeTextStyle to (12f to 16f),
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
