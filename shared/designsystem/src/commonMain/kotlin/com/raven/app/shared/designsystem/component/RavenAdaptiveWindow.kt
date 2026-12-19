package com.raven.app.shared.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenBreakpointSpec
import com.raven.app.shared.designsystem.theme.RavenBreakpoints
import com.raven.app.shared.designsystem.theme.RavenWindowWidthClass

/** Active HarmonyOS v5.0 responsive grid specification for the enclosing window. */
val LocalRavenBreakpointSpec = staticCompositionLocalOf {
    RavenBreakpoints.specFor(RavenWindowWidthClass.COMPACT)
}

/**
 * Base responsive window container enforcing `DESIGN_GUIDE.md` §6 breakpoints:
 * `16/24/32/40dp` horizontal margins across phone/foldable/tablet/Windows PC and
 * `2220dp` max grid width, centered over the theme `canvas` background.
 */
@Composable
fun RavenResponsiveContainer(
    modifier: Modifier = Modifier,
    applyHorizontalMargin: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
        contentAlignment = Alignment.TopCenter,
    ) {
        val spec: RavenBreakpointSpec = RavenBreakpoints.specFor(maxWidth)
        val horizontalPadding = if (applyHorizontalMargin) spec.marginDp else 0.dp
        CompositionLocalProvider(LocalRavenBreakpointSpec provides spec) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = RavenBreakpoints.MAX_GRID_WIDTH_DP)
                    .padding(horizontal = horizontalPadding),
                content = content,
            )
        }
    }
}
