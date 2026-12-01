package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency

@Composable
internal fun BoxScope.RavenAdaptiveEdgeChrome(layoutType: NavigationSuiteType) {
    val colors = LocalRavenColors.current
    val showFeather = shouldRenderEdgeToEdgeFeather(reduceTransparency = LocalReduceTransparency.current)
    val isBottomBar = layoutType == NavigationSuiteType.NavigationBar
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val hairline = remember(isBottomBar, colors.hairline, colors.lightRimTop) {
        val stops = listOf(colors.hairline, colors.lightRimTop, colors.hairline)
        if (isBottomBar) Brush.horizontalGradient(stops) else Brush.verticalGradient(stops)
    }
    val edge = if (isBottomBar) {
        Modifier.align(Alignment.BottomCenter).fillMaxWidth()
    } else {
        Modifier.align(Alignment.CenterStart).fillMaxHeight()
    }
    if (showFeather) {
        val feather = remember(isBottomBar, isRtl, colors.canvas) {
            if (isBottomBar) {
                Brush.verticalGradient(listOf(Color.Transparent, colors.canvas.copy(alpha = 0.52f)))
            } else {
                val stops = listOf(colors.canvas.copy(alpha = 0.36f), Color.Transparent)
                Brush.horizontalGradient(if (isRtl) stops.reversed() else stops)
            }
        }
        val featherSize = if (isBottomBar) Modifier.height(RAVEN_EDGE_FEATHER_HEIGHT_DP.dp) else Modifier.width(10.dp)
        Box(edge.then(featherSize).background(feather))
    }
    val hairlineSize = if (isBottomBar) Modifier.height(0.5.dp) else Modifier.width(0.5.dp)
    Box(edge.then(hairlineSize).background(hairline))
}
