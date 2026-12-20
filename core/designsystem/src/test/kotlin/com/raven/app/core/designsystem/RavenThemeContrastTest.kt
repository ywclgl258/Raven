package com.raven.app.core.designsystem

import androidx.compose.ui.graphics.Color
import com.raven.app.core.designsystem.component.checkboxSelectedGradientEnd
import com.raven.app.core.designsystem.theme.RavenDarkColorScheme
import com.raven.app.core.designsystem.theme.RavenLightColorScheme
import com.raven.app.core.designsystem.theme.RavenLightColors
import com.raven.app.core.designsystem.theme.computeWcagContrastRatio
import com.raven.app.core.designsystem.theme.toRavenColors
import com.raven.app.core.model.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenThemeContrastTest {
    @Test
    fun `branded foreground and background roles meet AA contrast`() {
        for ((darkTheme, scheme) in listOf(true to RavenDarkColorScheme, false to RavenLightColorScheme)) {
            val colors = scheme.toRavenColors(darkTheme)
            val pairs = mapOf(
                "primary" to (scheme.onPrimary to scheme.primary),
                "primary container" to (scheme.onPrimaryContainer to scheme.primaryContainer),
                "secondary" to (scheme.onSecondary to scheme.secondary),
                "secondary container" to (scheme.onSecondaryContainer to scheme.secondaryContainer),
                "tertiary" to (scheme.onTertiary to scheme.tertiary),
                "tertiary container" to (scheme.onTertiaryContainer to scheme.tertiaryContainer),
                "surface" to (scheme.onSurface to scheme.surface),
                "surface variant" to (scheme.onSurfaceVariant to scheme.surfaceVariant),
                "background" to (scheme.onBackground to scheme.background),
                "inverse surface" to (scheme.inverseOnSurface to scheme.inverseSurface),
                "inverse primary" to (scheme.inversePrimary to scheme.inverseSurface),
                "primary fixed" to (scheme.onPrimaryFixed to scheme.primaryFixed),
                "primary fixed dim" to (scheme.onPrimaryFixedVariant to scheme.primaryFixedDim),
                "secondary fixed" to (scheme.onSecondaryFixed to scheme.secondaryFixed),
                "secondary fixed dim" to (scheme.onSecondaryFixedVariant to scheme.secondaryFixedDim),
                "tertiary fixed" to (scheme.onTertiaryFixed to scheme.tertiaryFixed),
                "tertiary fixed dim" to (scheme.onTertiaryFixedVariant to scheme.tertiaryFixedDim),
                "error" to (scheme.onError to scheme.error),
                "error container" to (colors.onErrorContainer to colors.errorContainer),
                "success container" to (colors.onSuccessContainer to colors.successContainer),
                "warning container" to (colors.onWarningContainer to colors.warningContainer),
                "tertiary ink on canvas" to (colors.inkTertiary to colors.canvas),
                "tertiary ink on surface1" to (colors.inkTertiary to colors.surface1),
                "tertiary ink on surface2" to (colors.inkTertiary to colors.surface2),
                "crimson text on canvas" to (colors.crimsonText to colors.canvas),
                "crimson text on surface1" to (colors.crimsonText to colors.surface1),
                "crimson text on surface2" to (colors.crimsonText to colors.surface2),
                "crimson text on surface3" to (colors.crimsonText to colors.surface3),
                "filled accent" to (colors.onCrimsonFill to colors.crimsonFill),
                "filled error" to (colors.onErrorFill to colors.errorFill),
                "primary CTA" to (colors.primaryCtaInk to colors.primaryCtaContainer),
            )
            pairs.forEach { (role, pair) ->
                val ratio = computeWcagContrastRatio(pair.first, pair.second)
                assertTrue("$role, darkTheme=$darkTheme: $ratio", ratio >= 4.5f)
            }

            val outlineContrast = computeWcagContrastRatio(scheme.outline, scheme.surface)
            assertTrue("outline, darkTheme=$darkTheme: $outlineContrast", outlineContrast >= 3f)

            val errorFieldContrast = computeWcagContrastRatio(colors.error, colors.surface2)
            assertTrue("error border on surface2, darkTheme=$darkTheme: $errorFieldContrast", errorFieldContrast >= 3f)


            val controlSurfaces = mapOf(
                "canvas" to colors.canvas,
                "surface1" to colors.surface1,
                "surface2" to colors.surface2,
            )
            controlSurfaces.forEach { (surfaceName, bg) ->
                val strokeRatio = computeWcagContrastRatio(colors.controlStroke, bg)
                assertTrue("controlStroke on $surfaceName, darkTheme=$darkTheme: $strokeRatio", strokeRatio >= 3f)
            }

            val focusSurfaces = controlSurfaces + ("surface3" to colors.surface3)
            focusSurfaces.forEach { (surfaceName, bg) ->
                val blendedRing = compositeOver(colors.focusRing, bg)
                val ringRatio = computeWcagContrastRatio(blendedRing, bg)
                assertTrue("focusRing on $surfaceName, darkTheme=$darkTheme: $ringRatio", ringRatio >= 3f)
            }
        }
    }

    @Test
    fun `selection ink contrasts with an enabled track and both checkbox gradient stops`() {
        for ((darkTheme, scheme) in listOf(true to RavenDarkColorScheme, false to RavenLightColorScheme)) {
            val colors = scheme.toRavenColors(darkTheme)
            assertEquals(scheme.onPrimary, colors.onCrimson)
            for (fill in listOf(colors.crimson, colors.checkboxSelectedGradientEnd())) {
                val ratio = computeWcagContrastRatio(colors.onCrimson, fill)
                assertTrue("Selection glyph against $fill, darkTheme=$darkTheme: $ratio", ratio >= 3f)
            }
        }
    }

    @Test
    fun `light theme preserves original Raven palette tokens`() {
        val light = RavenLightColorScheme.toRavenColors(darkTheme = false)
        assertEquals(RavenLightColors.Canvas, light.canvas)
        assertEquals(RavenLightColors.Crimson, light.crimson)
        assertEquals(light.crimson, light.brand)
        assertEquals(RavenLightColorScheme.inverseSurface, light.primaryCtaContainer)
        assertEquals(RavenLightColorScheme.inverseOnSurface, light.primaryCtaInk)
    }

    @Test
    fun `only system mode follows system appearance`() {
        for (systemDark in listOf(false, true)) {
            assertEquals(systemDark, ThemeMode.SYSTEM.isDark(systemDark))
            assertEquals(false, ThemeMode.LIGHT.isDark(systemDark))
            assertEquals(true, ThemeMode.DARK.isDark(systemDark))
        }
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
