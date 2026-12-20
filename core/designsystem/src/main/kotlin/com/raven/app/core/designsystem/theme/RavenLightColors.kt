package com.raven.app.core.designsystem.theme

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Raven original light-theme color tokens under the HarmonyOS v5.0 token structure.
 * Canvas `#F8F7FA` · Surface `#FFFFFF` · Brand Crimson `#A31C30`.
 */
internal object RavenLightColors {
    val Canvas = Color(0xFFF8F7FA)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceRaised = Color(0xFFF0EFF3)
    val SurfaceHighest = Color(0xFFE6E4EB)
    val InkPrimary = Color(0xFF19191F)
    val InkSecondary = Color(0xFF484750)
    val InkTertiary = Color(0xFF5D5B65)
    val InkQuaternary = Color(0xFF8A8794)
    val Outline = Color(0xFF76737F)
    val ControlStroke = Outline
    val OutlineVariant = Color(0xFFC8C5D0)
    val Crimson = Color(0xFFA31C30)
    val CrimsonText = Crimson
    val CrimsonContainer = Color(0xFFFFD9DA)
    val CrimsonFixedDim = Color(0xFFFFB3B7)
    val OnCrimsonContainer = Color(0xFF560917)
    val Success = Color(0xFF176336)
    val Warning = Color(0xFF765100)
    val Error = Color(0xFF9E241D)
    val ErrorContainer = Color(0xFFFFDAD6)
    val OnErrorContainer = Color(0xFF410002)
    val SuccessContainer = Color(0xFFCFF5E0)
    val OnSuccessContainer = Color(0xFF06391E)
    val WarningContainer = Color(0xFFFFEFC2)
    val OnWarningContainer = Color(0xFF3D2A00)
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
