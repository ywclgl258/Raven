package com.raven.app.shared.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Single source of truth for the Raven v2 × HarmonyOS v5.0 color system (dark column).
 * Values mirror `DESIGN_GUIDE.md` §3 and `core:designsystem/.../RavenColors.kt`.
 * Legacy Obsidian (`#09090B`), Crimson (`#FF4D58`), and pink (`#FF8DB4`) are strictly forbidden.
 */
object RavenColors {
    // HarmonyOS dark background ladder: background_primary -> background_fourth
    val Canvas: Color = Color(0xFF000000)
    val Background: Color = Canvas
    val Surface1: Color = Color(0xFF191A1C)
    val Surface2: Color = Color(0xFF202224)
    val Surface3: Color = Color(0xFF2E3033)

    // Dividers, borders, and interactive focus ring
    val Hairline: Color = Color(0x33FFFFFF)
    val RimHighlight: Color = Color(0x33FFFFFF)
    val OutlineSubtle: Color = Color(0xFF2E3033)
    val ControlStroke: Color = Color(0x66FFFFFF) // >= 3:1 composited on Canvas/Surface1/Surface2
    val FocusRing: Color = Color(0xFF317AF7)

    // HarmonyOS font/icon ramp (tertiary raised from official 40% to 50% for AA 4.5:1 on Surface2)
    val InkPrimary: Color = Color(0xE5FFFFFF)
    val InkSecondary: Color = Color(0x99FFFFFF)
    val InkTertiary: Color = Color(0x80FFFFFF)
    val InkQuaternary: Color = Color(0x4DFFFFFF)

    // HarmonyOS brand 宇宙蓝
    val Brand: Color = Color(0xFF317AF7)
    val BrandFill: Color = Color(0xFF0A59F7)
    val BrandText: Color = Color(0xFF5EA1FF)

    // High-emphasis and secondary CTAs
    val PrimaryCtaContainer: Color = BrandFill
    val PrimaryCtaInk: Color = Color(0xFFFFFFFF)
    val SecondaryCtaContainer: Color = Surface2.copy(alpha = 0.78f)
    val SecondaryCtaInk: Color = InkPrimary

    // Frosted overlays & vignette scrims
    val FrostedSurfaceOverlay: Color = Surface2.copy(alpha = 0.78f)
    val FrostedFallbackScrim: Color = Surface2.copy(alpha = 0.92f)
    val ScrimTop: Color = Color(0x00000000)
    val ScrimBottom: Color = Color(0xFF000000)
    val BadgeBackdrop: Color = Color(0xCC000000)

    // Semantic status colors (dark column)
    val Success: Color = Color(0xFF5BA854)
    val Warning: Color = Color(0xFFD94838)
    val Alert: Color = Color(0xFFDB6B42)
    val Error: Color = Color(0xFFFF6B5E) // AA-tuned for text on Surface2
    val ErrorFill: Color = Color(0xFFC43B2E) // AA fill for white destructive-button ink
    val ErrorContainer: Color = Color(0xFF3A1E1C)
    val OnErrorContainer: Color = Color(0xFFFFDAD6)
    val SuccessContainer: Color = Color(0xFF12321F)
    val OnSuccessContainer: Color = Color(0xFFA6F0C1)
    val WarningContainer: Color = Color(0xFF3A2218)
    val OnWarningContainer: Color = Color(0xFFFFD8C7)

    // Shimmer loading stops
    val ShimmerBase: Color = Color(0xFF191A1C)
    val ShimmerHighlight: Color = Color(0xFF2E3033)

    // HarmonyOS Immersive Light (沉浸光感) optical tokens
    val LightRimTop: Color = Color(0x33FFFFFF)
    val LightRimBottom: Color = Color(0x14FFFFFF)
    val InteractiveGlow: Color = Color(0x33FFFFFF)
    val AccentGlow: Color = Color(0x38317AF7)

    // Interactive state overlays
    val InteractivePressed: Color = Color(0x19FFFFFF)
    val InteractiveHover: Color = Color(0x0CFFFFFF)
    val InteractiveSelect: Color = Color(0x33317AF7)

    /** Hard cap for optional Hero/Detail top ambient artwork glow. */
    const val AMBIENT_GLOW_MAX_ALPHA: Float = 0.18f
}

/** Extended semantic palette exposed via [LocalRavenColors]. */
@Immutable
data class RavenExtendedColors(
    val canvas: Color = RavenColors.Canvas,
    val surface1: Color = RavenColors.Surface1,
    val surface2: Color = RavenColors.Surface2,
    val surface3: Color = RavenColors.Surface3,
    val hairline: Color = RavenColors.Hairline,
    val rimHighlight: Color = RavenColors.RimHighlight,
    val outlineSubtle: Color = RavenColors.OutlineSubtle,
    val controlStroke: Color = RavenColors.ControlStroke,
    val focusRing: Color = RavenColors.FocusRing,
    val inkPrimary: Color = RavenColors.InkPrimary,
    val inkSecondary: Color = RavenColors.InkSecondary,
    val inkTertiary: Color = RavenColors.InkTertiary,
    val inkQuaternary: Color = RavenColors.InkQuaternary,
    val brand: Color = RavenColors.Brand,
    val brandFill: Color = RavenColors.BrandFill,
    val brandText: Color = RavenColors.BrandText,
    val onBrand: Color = RavenColors.Canvas,
    val onBrandFill: Color = RavenColors.PrimaryCtaInk,
    val primaryCtaContainer: Color = RavenColors.PrimaryCtaContainer,
    val primaryCtaInk: Color = RavenColors.PrimaryCtaInk,
    val secondaryCtaContainer: Color = RavenColors.SecondaryCtaContainer,
    val secondaryCtaInk: Color = RavenColors.SecondaryCtaInk,
    val frostedSurfaceOverlay: Color = RavenColors.FrostedSurfaceOverlay,
    val frostedFallbackScrim: Color = RavenColors.FrostedFallbackScrim,
    val scrimTop: Color = RavenColors.ScrimTop,
    val scrimBottom: Color = RavenColors.ScrimBottom,
    val badgeBackdrop: Color = RavenColors.BadgeBackdrop,
    val success: Color = RavenColors.Success,
    val warning: Color = RavenColors.Warning,
    val alert: Color = RavenColors.Alert,
    val error: Color = RavenColors.Error,
    val errorFill: Color = RavenColors.ErrorFill,
    val onErrorFill: Color = RavenColors.PrimaryCtaInk,
    val errorContainer: Color = RavenColors.ErrorContainer,
    val onErrorContainer: Color = RavenColors.OnErrorContainer,
    val successContainer: Color = RavenColors.SuccessContainer,
    val onSuccessContainer: Color = RavenColors.OnSuccessContainer,
    val warningContainer: Color = RavenColors.WarningContainer,
    val onWarningContainer: Color = RavenColors.OnWarningContainer,
    val shimmerBase: Color = RavenColors.ShimmerBase,
    val shimmerHighlight: Color = RavenColors.ShimmerHighlight,
    val lightRimTop: Color = RavenColors.LightRimTop,
    val lightRimBottom: Color = RavenColors.LightRimBottom,
    val interactiveGlow: Color = RavenColors.InteractiveGlow,
    val accentGlow: Color = RavenColors.AccentGlow,
    val interactivePressed: Color = RavenColors.InteractivePressed,
    val interactiveHover: Color = RavenColors.InteractiveHover,
    val interactiveSelect: Color = RavenColors.InteractiveSelect,
)

val LocalRavenColors = staticCompositionLocalOf { RavenExtendedColors() }

/** Material 3 dark [ColorScheme] with `surfaceTint = Color.Transparent`. */
val RavenDarkColorScheme: ColorScheme = darkColorScheme(
    primary = RavenColors.Brand,
    onPrimary = RavenColors.Canvas,
    primaryContainer = RavenColors.Surface3,
    onPrimaryContainer = RavenColors.InkPrimary,
    secondary = RavenColors.PrimaryCtaContainer,
    onSecondary = RavenColors.PrimaryCtaInk,
    secondaryContainer = RavenColors.Surface2,
    onSecondaryContainer = RavenColors.InkPrimary,
    tertiary = RavenColors.InkSecondary,
    onTertiary = RavenColors.Canvas,
    tertiaryContainer = RavenColors.Surface2,
    onTertiaryContainer = RavenColors.InkPrimary,
    background = RavenColors.Canvas,
    onBackground = RavenColors.InkPrimary,
    surface = RavenColors.Surface1,
    onSurface = RavenColors.InkPrimary,
    surfaceVariant = RavenColors.Surface2,
    onSurfaceVariant = RavenColors.InkSecondary,
    surfaceTint = Color.Transparent,
    inverseSurface = RavenColors.InkPrimary,
    inverseOnSurface = RavenColors.Canvas,
    inversePrimary = RavenLightColors.Brand,
    outline = RavenColors.InkTertiary,
    outlineVariant = RavenColors.Hairline,
    scrim = RavenColors.Canvas,
    error = RavenColors.Error,
    onError = RavenColors.Canvas,
    errorContainer = RavenColors.ErrorContainer,
    onErrorContainer = RavenColors.OnErrorContainer,
    surfaceBright = RavenColors.Surface3,
    surfaceDim = RavenColors.Canvas,
    surfaceContainerLowest = RavenColors.Canvas,
    surfaceContainerLow = RavenColors.Surface1,
    surfaceContainer = RavenColors.Surface1,
    surfaceContainerHigh = RavenColors.Surface2,
    surfaceContainerHighest = RavenColors.Surface3,
    primaryFixed = RavenLightColors.BrandContainer,
    primaryFixedDim = RavenLightColors.BrandFixedDim,
    onPrimaryFixed = RavenLightColors.OnBrandContainer,
    onPrimaryFixedVariant = RavenLightColors.OnBrandContainer,
    secondaryFixed = RavenLightColors.SurfaceRaised,
    secondaryFixedDim = RavenLightColors.SurfaceHighest,
    onSecondaryFixed = RavenLightColors.InkPrimary,
    onSecondaryFixedVariant = RavenLightColors.InkSecondary,
    tertiaryFixed = RavenLightColors.SurfaceRaised,
    tertiaryFixedDim = RavenLightColors.SurfaceHighest,
    onTertiaryFixed = RavenLightColors.InkPrimary,
    onTertiaryFixedVariant = RavenLightColors.InkSecondary,
)
