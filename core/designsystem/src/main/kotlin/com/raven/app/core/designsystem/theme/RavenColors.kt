package com.raven.app.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Single source of truth for the Raven color system (dark theme) under the HarmonyOS v5.0 token
 * structure, preserving Raven's original Dark Obsidian (`#09090B`) + Raven Crimson (`#FF4D58`)
 * palette. The light column lives in [RavenLightColors]. Feature modules must consume these
 * semantic tokens (or [LocalRavenColors] / `MaterialTheme.colorScheme`) rather than hardcoding raw
 * hex values.
 */
object RavenColors {
    // Dark Obsidian background ladder: background_primary -> background_fourth
    val Canvas: Color = Color(0xFF09090B)
    val Background: Color = Canvas
    val Surface1: Color = Color(0xFF16151A)
    val Surface2: Color = Color(0xFF23232B)
    val Surface3: Color = Color(0xFF33333E)

    // Hairline dividers, opaque fallback outline, and interactive control stroke
    val Hairline: Color = Color(0x14FFFFFF) // #FFFFFF @ 8%
    val RimHighlight: Color = Color(0x1FFFFFFF) // #FFFFFF @ 12%
    internal val OpticalRim: Color = Color.White
    val OutlineSubtle: Color = Color(0xFF2A2A33)
    val ControlStroke: Color = Color(0xFF72727E) // >= 3:1 control border on Canvas/Surface1/Surface2
    val FocusRing: Color = Color(0xD9FF4D58) // #FF4D58 @ 85%

    // Off-white ink ramp (reduces OLED halation compared to #FFFFFF)
    val InkPrimary: Color = Color(0xFFF5F5F7)
    val InkSecondary: Color = Color(0xFF9E9EA8)
    val InkTertiary: Color = Color(0xFF8C8C98) // WCAG AA on Canvas/Surface1/Surface2 (never on Surface3)
    val InkQuaternary: Color = Color(0xFF6E6E7A) // Placeholders, disabled controls, drag handles, chevrons

    // Raven Crimson — strictly reserved for active nav, progress bars, unread badges, and brand eye.
    // Brand* and Crimson* are kept as semantic aliases over the same palette.
    val Brand: Color = Color(0xFFFF4D58)
    val BrandFill: Color = Color(0xFFD02835) // Deeper AA filled-surface accent for InkPrimary (4.78:1)
    val BrandText: Color = Color(0xFFFF8A92) // Lighter AA accent for 12-16sp inline text & links
    val Crimson: Color = Brand
    val CrimsonFill: Color = BrandFill
    val CrimsonText: Color = BrandText

    // High-contrast cinema CTAs
    val PrimaryCtaContainer: Color = Color(0xFFF5F5F7)
    val PrimaryCtaInk: Color = Color(0xFF09090B)
    val SecondaryCtaContainer: Color = Surface2.copy(alpha = 0.78f)
    val SecondaryCtaInk: Color = InkPrimary

    // Frosted overlays & edge-to-edge vignette scrims
    val FrostedSurfaceOverlay: Color = Surface1.copy(alpha = 0.78f)
    val FrostedFallbackScrim: Color = Surface1.copy(alpha = 0.92f)
    val ScrimTop: Color = Color(0x0009090B)
    val ScrimBottom: Color = Color(0xFF09090B)
    val BadgeBackdrop: Color = Color(0xCC09090B) // #09090B @ 80%

    // Semantic status colors (CVD-separated dark palette)
    val Success: Color = Color(0xFF4AE89C)
    val Warning: Color = Color(0xFFE8B828)
    val Alert: Color = Warning
    val Error: Color = Color(0xFFFF6B4A)
    val ErrorFill: Color = Color(0xFFD2281C) // Deeper AA fill for InkPrimary destructive buttons (4.75:1)
    val ErrorContainer: Color = Color(0xFF3B1517)
    val OnErrorContainer: Color = Color(0xFFFFB4AB)
    val SuccessContainer: Color = Color(0xFF0F3D26)
    val OnSuccessContainer: Color = Color(0xFF9CF5C8)
    val WarningContainer: Color = Color(0xFF3D2E00)
    val OnWarningContainer: Color = Color(0xFFFFD98A)

    // Dark shimmer loading gradient stops (above Surface1 for clear skeleton contrast)
    val ShimmerBase: Color = Color(0xFF1A191F)
    val ShimmerHighlight: Color = Color(0xFF2A2933)

    // HarmonyOS Immersive Light (沉浸光感) optical tokens
    val LightRimTop: Color = Color(0x2EFFFFFF) // Top specular refraction edge (#FFFFFF @ 18%)
    val LightRimBottom: Color = Color(0x0AFFFFFF) // Soft bottom edge (#FFFFFF @ 4%)
    val InteractiveGlow: Color = Color(0x2EFFFFFF) // Pointer-origin radial press light (#FFFFFF @ 18%)
    val AccentGlow: Color = Color(0x38FF4D58) // Crimson focus / active halo (#FF4D58 @ 22%)

    /** Hard cap for optional Hero/Detail top ambient artwork glow. */
    const val AMBIENT_GLOW_MAX_ALPHA: Float = 0.18f
}

/**
 * Extended semantic palette provided via [LocalRavenColors] alongside Material 3's [ColorScheme].
 */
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
    val crimson: Color = RavenColors.Crimson,
    val crimsonText: Color = RavenColors.CrimsonText,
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
    val error: Color = RavenColors.Error,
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
    val crimsonFill: Color = RavenColors.CrimsonFill,
    val onCrimsonFill: Color = RavenColors.InkPrimary,
    val errorFill: Color = RavenColors.ErrorFill,
    val onErrorFill: Color = RavenColors.InkPrimary,
    /** Foreground for enabled selection marks and thumbs on [crimson]. */
    val onCrimson: Color = RavenColors.Canvas,
) {
    val brand: Color get() = crimson
    val brandFill: Color get() = crimsonFill
    val brandText: Color get() = crimsonText
    val onBrand: Color get() = onCrimson
    val onBrandFill: Color get() = onCrimsonFill
}

val LocalRavenColors = staticCompositionLocalOf { RavenExtendedColors() }

internal fun RavenExtendedColors.selectionFill(active: Boolean, enabled: Boolean, inactiveFill: Color): Color = when {
    enabled -> if (active) crimson else inactiveFill
    active -> crimsonFill.copy(alpha = 0.42f)
    else -> surface1
}

/** Resolves ink against the current control fill, including while it animates between states. */
internal fun RavenExtendedColors.selectionInkOn(fill: Color, enabled: Boolean): Color = when {
    !enabled -> inkTertiary
    computeWcagContrastRatio(onCrimson, fill) >= 3f -> onCrimson
    else -> inkPrimary
}

/**
 * Material 3 dark [ColorScheme] mapped strictly to Raven Dark tokens.
 * `surfaceTint = Color.Transparent` prevents tonal elevation overlays from muddying OLED surfaces.
 */
val RavenDarkColorScheme: ColorScheme = darkColorScheme(
    primary = RavenColors.Crimson,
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
    inversePrimary = RavenLightColors.Crimson,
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
    primaryFixed = RavenLightColors.CrimsonContainer,
    primaryFixedDim = RavenLightColors.CrimsonFixedDim,
    onPrimaryFixed = RavenLightColors.OnCrimsonContainer,
    onPrimaryFixedVariant = RavenLightColors.OnCrimsonContainer,
    secondaryFixed = RavenLightColors.SurfaceRaised,
    secondaryFixedDim = RavenLightColors.SurfaceHighest,
    onSecondaryFixed = RavenLightColors.InkPrimary,
    onSecondaryFixedVariant = RavenLightColors.InkSecondary,
    tertiaryFixed = RavenLightColors.SurfaceRaised,
    tertiaryFixedDim = RavenLightColors.SurfaceHighest,
    onTertiaryFixed = RavenLightColors.InkPrimary,
    onTertiaryFixedVariant = RavenLightColors.InkSecondary,
)
