package com.raven.app.core.designsystem.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * HarmonyOS 间隔参数（泛手机列）on an 8vp grid (2vp/4vp for fine text and icon alignment).
 * Phone margins: 16vp left/right · 36vp top · 28vp bottom.
 * Card gap 12vp · control gap 8vp (plain) / 16vp (distinct boundary) · text gap 2vp / 8vp.
 * Keeps the semantic contract `Section >= 2 * Item` and `GridRow > Item`.
 */
object RavenSpacing {
    val Tight: Dp = 4.dp
    val Inline: Dp = 8.dp
    val Item: Dp = 12.dp
    val GridRow: Dp = 16.dp
    val ScreenHorizontal: Dp = 16.dp
    val ScreenTop: Dp = 36.dp
    val Section: Dp = 28.dp
    val PageBottom: Dp = 28.dp

    /** HarmonyOS text spacing tiers (主次文本 上下 2vp / 左右 8vp). */
    val TextTight: Dp = 2.dp
    val TextCompact: Dp = 8.dp
    val TextRelaxed: Dp = 16.dp
}
