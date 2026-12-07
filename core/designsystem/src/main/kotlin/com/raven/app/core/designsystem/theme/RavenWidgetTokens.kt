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
}
