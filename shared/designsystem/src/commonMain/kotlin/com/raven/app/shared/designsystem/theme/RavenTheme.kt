package com.raven.app.shared.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

/** Theme polarity selector shared across Android and Windows. */
enum class RavenThemeMode {
    DARK,
    LIGHT,
    SYSTEM,
}

/** Resolved theme polarity for host window chrome and optical surfaces. */
val LocalRavenDarkTheme = staticCompositionLocalOf { true }

/** Required attribution string per HarmonyOS Sans Fonts License Agreement (`DESIGN_GUIDE.md` Redline #10). */
const val HARMONYOS_SANS_ATTRIBUTION: String =
    "HarmonyOS Sans Fonts (鸿蒙黑体) — HarmonyOS Sans Fonts License Agreement"

private val DarkExtendedColors = RavenExtendedColors()

@Composable
fun RavenTheme(
    themeMode: RavenThemeMode = RavenThemeMode.DARK,
    reduceMotion: Boolean = false,
    reduceTransparency: Boolean = false,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        RavenThemeMode.DARK -> true
        RavenThemeMode.LIGHT -> false
        RavenThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = if (isDark) RavenDarkColorScheme else RavenLightColorScheme
    val extendedColors = if (isDark) DarkExtendedColors else RavenLightExtendedColors
    val typography = rememberRavenTypography()

    CompositionLocalProvider(
        LocalRavenColors provides extendedColors,
        LocalRavenDarkTheme provides isDark,
        LocalMotionReduced provides reduceMotion,
        LocalReduceTransparency provides reduceTransparency,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = RavenShapes.MaterialShapes,
            typography = typography,
            content = content,
        )
    }
}
