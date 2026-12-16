package com.raven.app.core.designsystem.theme

import androidx.compose.ui.graphics.toArgb

/**
 * ARGB tokens for surfaces that cannot consume [LocalRavenColors] (Glance widgets, RemoteViews).
 * Keeps widget colors tied to the single design-system source of truth.
 */
object RavenWidgetTokens {
    val CanvasArgb: Int get() = RavenColors.Canvas.toArgb()
    val InkPrimaryArgb: Int get() = RavenColors.InkPrimary.toArgb()
    val CrimsonArgb: Int get() = RavenColors.Crimson.toArgb()

    val CanvasDayArgb: Int get() = RavenLightColors.Canvas.toArgb()
    val CanvasNightArgb: Int get() = RavenColors.Canvas.toArgb()
    val Surface1DayArgb: Int get() = RavenLightColors.SurfaceRaised.toArgb()
    val Surface1NightArgb: Int get() = RavenColors.Surface1.toArgb()
    val InkPrimaryDayArgb: Int get() = RavenLightColors.InkPrimary.toArgb()
    val InkPrimaryNightArgb: Int get() = RavenColors.InkPrimary.toArgb()
    val CrimsonTextDayArgb: Int get() = RavenLightColors.CrimsonText.toArgb()
    val CrimsonTextNightArgb: Int get() = RavenColors.CrimsonText.toArgb()
}
