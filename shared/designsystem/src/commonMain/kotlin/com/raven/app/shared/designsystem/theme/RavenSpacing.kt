package com.raven.app.shared.designsystem.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * HarmonyOS v5.0 spacing ladder on an 8vp grid (2vp/4vp for fine text and icon alignment).
 * Phone margins: 16vp left/right · 36vp top · 28vp bottom.
 * Card gap 12vp · control gap 8vp / 16vp · text gap 2vp / 8vp.
 */
object RavenSpacing {
    val TextTight: Dp = 2.dp
    val Tight: Dp = 4.dp
    val Inline: Dp = 8.dp
    val TextCompact: Dp = 8.dp
    val Item: Dp = 12.dp
    val GridRow: Dp = 16.dp
    val TextRelaxed: Dp = 16.dp
    val ScreenHorizontal: Dp = 16.dp
    val ScreenTop: Dp = 36.dp
    val Section: Dp = 28.dp
    val PageBottom: Dp = 28.dp
}

/** Window width breakpoint classes aligned to HarmonyOS & Raven adaptive navigation topology. */
enum class RavenWindowWidthClass {
    COMPACT,  // < 600dp (phone bottom bar)
    MEDIUM,   // 600..839dp (foldable / 72dp rail)
    EXPANDED, // 840..1199dp (tablet / 96dp extended rail)
    LARGE,    // >= 1200dp (desktop PC / permanent drawer)
}

/** Responsive grid specification derived from `DESIGN_GUIDE.md` §6 (including PC 40dp margin). */
data class RavenBreakpointSpec(
    val widthClass: RavenWindowWidthClass,
    val columns: Int,
    val marginDp: Dp,
    val gutterDp: Dp,
)

object RavenBreakpoints {
    val MAX_GRID_WIDTH_DP: Dp = 2220.dp

    fun classify(windowWidth: Dp): RavenWindowWidthClass = when {
        windowWidth < 600.dp -> RavenWindowWidthClass.COMPACT
        windowWidth < 840.dp -> RavenWindowWidthClass.MEDIUM
        windowWidth < 1200.dp -> RavenWindowWidthClass.EXPANDED
        else -> RavenWindowWidthClass.LARGE
    }

    fun specFor(widthClass: RavenWindowWidthClass): RavenBreakpointSpec = when (widthClass) {
        RavenWindowWidthClass.COMPACT -> RavenBreakpointSpec(widthClass, columns = 4, marginDp = 16.dp, gutterDp = 8.dp)
        RavenWindowWidthClass.MEDIUM -> RavenBreakpointSpec(widthClass, columns = 8, marginDp = 24.dp, gutterDp = 12.dp)
        RavenWindowWidthClass.EXPANDED -> RavenBreakpointSpec(widthClass, columns = 12, marginDp = 32.dp, gutterDp = 16.dp)
        RavenWindowWidthClass.LARGE -> RavenBreakpointSpec(widthClass, columns = 12, marginDp = 40.dp, gutterDp = 16.dp)
    }

    fun specFor(windowWidth: Dp): RavenBreakpointSpec = specFor(classify(windowWidth))
}
