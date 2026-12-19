package com.raven.app.core.designsystem.theme

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * HarmonyOS Design light-theme color tokens (官方浅色列，含 AA 校正).
 * Canvas = background_secondary 雪域灰 #F1F3F5; Surface = background_primary #FFFFFF.
 */
internal object RavenLightColors {
    val Canvas = Color(0xFFF1F3F5)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceRaised = Color(0xFFE5E5EA)
    val SurfaceHighest = Color(0xFFD1D1D6)
    val InkPrimary = Color(0xE5000000)
    val InkSecondary = Color(0x99000000)
    val InkTertiary = Color(0x91000000) // Official 40% black fails AA; raised to 57% for 4.5:1 on raised surfaces
    val InkQuaternary = Color(0x4D000000)
    val Outline = Color(0x66000000)
    val ControlStroke = Color(0x99000000) // composited >= 5.3:1 on white/raised surfaces (official 40% black fails 3:1)
    val OutlineVariant = Color(0x33000000)
    val Crimson = Color(0xFF0A59F7) // HarmonyOS light brand 宇宙蓝
    val CrimsonText = Color(0xFF0842C4) // AA text variant on raised surfaces
    val CrimsonContainer = Color(0xFFD6E2FF)
    val CrimsonFixedDim = Color(0xFFA8C4FF)
    val OnCrimsonContainer = Color(0xFF00306B)
    val Success = Color(0xFF2E7D32)
    val Warning = Color(0xFF9A4A00)
    val Error = Color(0xFFB3261E)
    val ErrorContainer = Color(0xFFFFDAD6)
    val OnErrorContainer = Color(0xFF410002)
    val SuccessContainer = Color(0xFFD7F2DC)
    val OnSuccessContainer = Color(0xFF0B3B16)
    val WarningContainer = Color(0xFFFFE3C7)
    val OnWarningContainer = Color(0xFF4A2500)
}

val RavenLightColorScheme = with(RavenLightColors) {
    lightColorScheme(
        primary = Crimson,
        onPrimary = Surface,
        primaryContainer = CrimsonContainer,
        onPrimaryContainer = OnCrimsonContainer,
        secondary = InkPrimary,
        onSecondary = Canvas,
        secondaryContainer = SurfaceRaised,
        onSecondaryContainer = InkPrimary,
        tertiary = InkSecondary,
        onTertiary = Surface,
        tertiaryContainer = SurfaceHighest,
        onTertiaryContainer = InkPrimary,
        background = Canvas,
        onBackground = InkPrimary,
        surface = Surface,
        onSurface = InkPrimary,
        surfaceVariant = SurfaceRaised,
        onSurfaceVariant = InkSecondary,
        surfaceTint = Color.Transparent,
        inverseSurface = RavenColors.Surface3,
        inverseOnSurface = RavenColors.InkPrimary,
        inversePrimary = RavenColors.CrimsonText,
        outline = Outline,
        outlineVariant = OutlineVariant,
        scrim = RavenColors.Canvas,
        error = Error,
        onError = Surface,
        errorContainer = ErrorContainer,
        onErrorContainer = OnErrorContainer,
        surfaceBright = Surface,
        surfaceDim = SurfaceHighest,
        surfaceContainerLowest = Surface,
        surfaceContainerLow = Canvas,
        surfaceContainer = Surface,
        surfaceContainerHigh = SurfaceRaised,
        surfaceContainerHighest = SurfaceHighest,
        primaryFixed = CrimsonContainer,
        primaryFixedDim = CrimsonFixedDim,
        onPrimaryFixed = OnCrimsonContainer,
        onPrimaryFixedVariant = OnCrimsonContainer,
        secondaryFixed = SurfaceRaised,
        secondaryFixedDim = SurfaceHighest,
        onSecondaryFixed = InkPrimary,
        onSecondaryFixedVariant = InkSecondary,
        tertiaryFixed = SurfaceRaised,
        tertiaryFixedDim = SurfaceHighest,
        onTertiaryFixed = InkPrimary,
        onTertiaryFixedVariant = InkSecondary,
    )
}
