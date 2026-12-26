package com.raven.app.shared.designsystem.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Whether frosted optical layers should degrade to high-contrast opaque fallback scrims. */
val LocalReduceTransparency = staticCompositionLocalOf { false }

/** Whether motion/shimmer/spring animations should snap for accessibility or reduced motion. */
val LocalMotionReduced = staticCompositionLocalOf { false }

/** HarmonyOS v5.0 Immersive Light five-tier optical material ladder. */
enum class RavenMaterialTier {
    ULTRA_THIN,
    THIN,
    REGULAR,
    THICK,
    ULTRA_THICK,
}

/** Official HarmonyOS v5.0 motion duration tiers (`100ms` -> `350ms`). */
object RavenDuration {
    const val Micro: Int = 100
    const val Chip: Int = 150
    const val State: Int = 200
    const val Route: Int = 250
    const val Push: Int = 300
    const val Exit: Int = 350
}

/** HarmonyOS v5.0 curves and interaction constants shared across Android and Windows. */
object RavenMotion {
    const val SPRING_PRESSED_SCALE: Float = 0.960f
    const val AMBIENT_GLOW_MAX_ALPHA: Float = RavenColors.AMBIENT_GLOW_MAX_ALPHA
    val DefaultFrostBlurRadius: Dp = 18.dp

    val HarmonyStandardEasing: CubicBezierEasing = CubicBezierEasing(0.40f, 0.00f, 0.20f, 1.00f)
    val HarmonyDecelerationEasing: CubicBezierEasing = CubicBezierEasing(0.20f, 0.00f, 0.10f, 1.00f)
    val HarmonyAccelerationEasing: CubicBezierEasing = CubicBezierEasing(0.30f, 0.00f, 0.80f, 0.15f)
    val FluidEaseOut: CubicBezierEasing = CubicBezierEasing(0.23f, 1.00f, 0.32f, 1.00f)
    val SheetFluidCurve: CubicBezierEasing = CubicBezierEasing(0.32f, 0.72f, 0.00f, 1.00f)
}
