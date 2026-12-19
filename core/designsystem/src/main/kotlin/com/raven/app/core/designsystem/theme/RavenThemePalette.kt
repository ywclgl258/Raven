package com.raven.app.core.designsystem.theme

import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import com.raven.app.core.model.ThemeMode

/** Resolved theme appearance for consumers such as the host window. */
val LocalRavenDarkTheme = staticCompositionLocalOf { true }

@get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
val isRavenDynamicColorSupported: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@Composable
internal fun resolveRavenDarkTheme(themeMode: ThemeMode): Boolean = themeMode.isDark(isSystemInDarkTheme())

@Composable
internal fun ravenColorScheme(darkTheme: Boolean, dynamicColor: Boolean): ColorScheme {
    if (dynamicColor && !LocalInspectionMode.current && isRavenDynamicColorSupported) {
        val context = LocalContext.current
        val configuration = LocalConfiguration.current
        return remember(context, configuration, darkTheme) {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
    }
    return if (darkTheme) RavenDarkColorScheme else RavenLightColorScheme
}

@Suppress("DEPRECATION")
internal fun ColorScheme.toRavenColors(darkTheme: Boolean): RavenExtendedColors {
    if (this === RavenDarkColorScheme) return RavenExtendedColors()

    val ink = onSurface
    val accent = primary
    val isBrandedLight = this === RavenLightColorScheme
    return RavenExtendedColors(
        canvas = background,
        surface1 = surface,
        surface2 = surfaceContainerHigh,
        surface3 = surfaceContainerHighest,
        hairline = ink.copy(alpha = 0.12f),
        rimHighlight = ink.copy(alpha = 0.16f),
        outlineSubtle = outlineVariant,
        controlStroke = if (isBrandedLight) RavenLightColors.ControlStroke else outline,
        focusRing = accent.copy(alpha = 0.85f),
        inkPrimary = ink,
        inkSecondary = onSurfaceVariant,
        inkTertiary = if (isBrandedLight) RavenLightColors.InkTertiary else onSurfaceVariant,
        inkQuaternary = if (isBrandedLight) RavenLightColors.InkQuaternary else onSurfaceVariant.copy(alpha = 0.65f),
        crimson = accent,
        crimsonText = if (isBrandedLight) RavenLightColors.CrimsonText else accent,
        crimsonFill = if (isBrandedLight) primary else RavenColors.CrimsonFill,
        onCrimsonFill = if (isBrandedLight) onPrimary else Color.White,
        primaryCtaContainer = inverseSurface,
        primaryCtaInk = inverseOnSurface,
        secondaryCtaContainer = surfaceContainerHigh.copy(alpha = if (darkTheme) 0.78f else 1f),
        secondaryCtaInk = ink,
        frostedSurfaceOverlay = surface.copy(alpha = if (darkTheme) 0.78f else 0.96f),
        frostedFallbackScrim = if (darkTheme) surface.copy(alpha = 0.92f) else surface,
        scrimTop = background.copy(alpha = 0f),
        scrimBottom = background,
        badgeBackdrop = surface.copy(alpha = if (darkTheme) 0.92f else 1f),
        success = if (darkTheme) RavenColors.Success else RavenLightColors.Success,
        warning = if (darkTheme) RavenColors.Warning else RavenLightColors.Warning,
        error = error,
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer,
        successContainer = if (darkTheme) RavenColors.SuccessContainer else RavenLightColors.SuccessContainer,
        onSuccessContainer = if (darkTheme) RavenColors.OnSuccessContainer else RavenLightColors.OnSuccessContainer,
        warningContainer = if (darkTheme) RavenColors.WarningContainer else RavenLightColors.WarningContainer,
        onWarningContainer = if (darkTheme) RavenColors.OnWarningContainer else RavenLightColors.OnWarningContainer,
        shimmerBase = surfaceContainerHigh,
        shimmerHighlight = surfaceContainerHighest,
        lightRimTop = ink.copy(alpha = 0.18f),
        lightRimBottom = ink.copy(alpha = 0.04f),
        interactiveGlow = ink.copy(alpha = 0.18f),
        accentGlow = accent.copy(alpha = 0.22f),
        errorFill = if (darkTheme) errorContainer else error,
        onErrorFill = if (darkTheme) onErrorContainer else onError,
        onCrimson = onPrimary,
    )
}
