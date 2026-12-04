package com.raven.app.core.designsystem

import com.raven.app.core.designsystem.component.checkboxSelectedGradientEnd
import com.raven.app.core.designsystem.theme.RavenDarkColorScheme
import com.raven.app.core.designsystem.theme.RavenLightColorScheme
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
                "error container" to (scheme.onErrorContainer to scheme.errorContainer),
                "tertiary ink" to (colors.inkTertiary to colors.surface3),
                "filled accent" to (colors.inkPrimary to colors.crimsonFill),
                "filled error" to (colors.inkPrimary to colors.errorFill),
            )
            pairs.forEach { (role, pair) ->
                val ratio = computeWcagContrastRatio(pair.first, pair.second)
                assertTrue("$role, darkTheme=$darkTheme: $ratio", ratio >= 4.5f)
            }
            val outlineContrast = computeWcagContrastRatio(scheme.outline, scheme.surface)
            assertTrue("outline, darkTheme=$darkTheme: $outlineContrast", outlineContrast >= 3f)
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
    fun `only system mode follows system appearance`() {
        for (systemDark in listOf(false, true)) {
            assertEquals(systemDark, ThemeMode.SYSTEM.isDark(systemDark))
            assertEquals(false, ThemeMode.LIGHT.isDark(systemDark))
            assertEquals(true, ThemeMode.DARK.isDark(systemDark))
        }
    }
}
