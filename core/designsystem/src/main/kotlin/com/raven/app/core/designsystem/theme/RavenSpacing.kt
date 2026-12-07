package com.raven.app.core.designsystem.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Raven v3.2 semantic spacing rhythm (`Section >= 2 * Item` and `GridRow > Item`).
 * Avoids a rigid full 4dp atomic grid while guaranteeing clear visual breathing room.
 */
object RavenSpacing {
    val Tight: Dp = 4.dp
    val Inline: Dp = 8.dp
    val Item: Dp = 12.dp
    val GridRow: Dp = 16.dp
    val ScreenHorizontal: Dp = 16.dp
    val Section: Dp = 28.dp
    val PageBottom: Dp = 36.dp
}
