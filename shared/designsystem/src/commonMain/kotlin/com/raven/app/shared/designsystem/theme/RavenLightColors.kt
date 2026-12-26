package com.raven.app.shared.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * HarmonyOS v5.0 light-theme color tokens (官方浅色列，含 AA 校正).
 * Canvas = background_secondary 雪域灰 `#F1F3F5`; Surface = background_primary `#FFFFFF`.
 */
object RavenLightColors {
    val Canvas: Color = Color(0xFFF1F3F5)
    val Surface: Color = Color(0xFFFFFFFF)
    val SurfaceRaised: Color = Color(0xFFE5E5EA)
    val SurfaceHighest: Color = Color(0xFFD1D1D6)
    val InkPrimary: Color = Color(0xE5000000)
    val InkSecondary: Color = Color(0x99000000)
    val InkTertiary: Color = Color(0x91000000) // Raised from 40% to 57% black for >=4.5:1 on raised surfaces
    val InkQuaternary: Color = Color(0x4D000000)
    val Outline: Color = Color(0x66000000)
    val ControlStroke: Color = Color(0x99000000) // >= 5.3:1 composited on white/raised surfaces
    val OutlineVariant: Color = Color(0x33000000)
    val Brand: Color = Color(0xFF0A59F7) // HarmonyOS light brand 宇宙蓝
    val BrandText: Color = Color(0xFF0842C4) // AA text variant on raised surfaces
    val BrandContainer: Color = Color(0xFFD6E2FF)
    val BrandFixedDim: Color = Color(0xFFA8C4FF)
    val OnBrandContainer: Color = Color(0xFF00306B)
    val Success: Color = Color(0xFF2E7D32)
    val Warning: Color = Color(0xFF9A4A00)
    val Alert: Color = Color(0xFFED6F21)
    val Error: Color = Color(0xFFB3261E)
    val ErrorContainer: Color = Color(0xFFFFDAD6)
    val OnErrorContainer: Color = Color(0xFF410002)
    val SuccessContainer: Color = Color(0xFFD7F2DC)
    val OnSuccessContainer: Color = Color(0xFF0B3B16)
    val WarningContainer: Color = Color(0xFFFFE3C7)
    val OnWarningContainer: Color = Color(0xFF4A2500)
    val InteractivePressed: Color = Color(0x19000000)
    val InteractiveHover: Color = Color(0x0C000000)
    val InteractiveSelect: Color = Color(0x330A59F7)
}

val RavenLightExtendedColors: RavenExtendedColors = with(RavenLightColors) {
    RavenExtendedColors(
        canvas = Canvas,
        surface1 = Surface,
        surface2 = SurfaceRaised,
        surface3 = SurfaceHighest,
        hairline = OutlineVariant,
        rimHighlight = Color(0x29000000),
        outlineSubtle = OutlineVariant,
        controlStroke = ControlStroke,
        focusRing = Brand,
        inkPrimary = InkPrimary,
        inkSecondary = InkSecondary,
        inkTertiary = InkTertiary,
        inkQuaternary = InkQuaternary,
        brand = Brand,
        brandFill = Brand,
        brandText = BrandText,
        onBrand = Surface,
        onBrandFill = Surface,
        primaryCtaContainer = Brand,
        primaryCtaInk = Surface,
        secondaryCtaContainer = SurfaceRaised,
        secondaryCtaInk = InkPrimary,
        frostedSurfaceOverlay = Surface.copy(alpha = 0.96f),
        frostedFallbackScrim = Surface,
        scrimTop = Canvas.copy(alpha = 0f),
        scrimBottom = Canvas,
        badgeBackdrop = Surface,
        success = Success,
        warning = Warning,
        alert = Alert,
        error = Error,
        errorFill = Error,
        onErrorFill = Surface,
        errorContainer = ErrorContainer,
        onErrorContainer = OnErrorContainer,
        successContainer = SuccessContainer,
        onSuccessContainer = OnSuccessContainer,
        warningContainer = WarningContainer,
        onWarningContainer = OnWarningContainer,
        shimmerBase = SurfaceRaised,
        shimmerHighlight = SurfaceHighest,
        lightRimTop = Color(0x2E000000),
        lightRimBottom = Color(0x0A000000),
        interactiveGlow = Color(0x2E000000),
        accentGlow = Brand.copy(alpha = 0.22f),
        interactivePressed = InteractivePressed,
        interactiveHover = InteractiveHover,
        interactiveSelect = InteractiveSelect,
    )
}

val RavenLightColorScheme: ColorScheme = with(RavenLightColors) {
    lightColorScheme(
        primary = Brand,
        onPrimary = Surface,
        primaryContainer = BrandContainer,
        onPrimaryContainer = OnBrandContainer,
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
        inversePrimary = RavenColors.BrandText,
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
        primaryFixed = BrandContainer,
        primaryFixedDim = BrandFixedDim,
        onPrimaryFixed = OnBrandContainer,
        onPrimaryFixedVariant = OnBrandContainer,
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
