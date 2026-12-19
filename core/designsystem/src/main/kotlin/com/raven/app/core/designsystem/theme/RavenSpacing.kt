package com.raven.app.core.designsystem.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * HarmonyOS 间隔参数 on an 8vp grid (4vp for fine icon alignment).
 * Screen edge 20vp · control gap 12vp · text gap 16vp/6vp/2vp · section padding 36–40vp.
 * Keeps the semantic contract `Section >= 2 * Item` and `GridRow > Item`.
 */
object RavenSpacing {
    val Tight: Dp = 4.dp
    val Inline: Dp = 8.dp
    val Item: Dp = 12.dp
    val GridRow: Dp = 16.dp
    val ScreenHorizontal: Dp = 20.dp
    val Section: Dp = 36.dp
    val PageBottom: Dp = 40.dp

    /** HarmonyOS text spacing tiers (文本间距 2 / 6 / 16 vp). */
    val TextTight: Dp = 2.dp
    val TextCompact: Dp = 6.dp
    val TextRelaxed: Dp = 16.dp
}
