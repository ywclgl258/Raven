package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenMotion

// -----------------------------------------------------------------------------
// RavenPullToRefreshBox
// -----------------------------------------------------------------------------

private val PullOrbSize = 40.dp
private val PullIndicatorSpinnerSize = 20.dp
private val PullOrbTravelDistance = 64.dp

/**
 * Pure-Kotlin helper normalizing pull-to-refresh distance fraction into `0f..0.92f` for the
 * Raven obsidian pull orb arc before release.
 */
internal fun computePullRefreshArcFraction(distanceFraction: Float): Float {
    if (!distanceFraction.isFinite()) return 0f
    return (distanceFraction * 0.85f).coerceIn(0f, 0.92f)
}

/**
 * Pure-Kotlin rubber-band travel fraction for the Raven obsidian pull orb (`0f..1.25f`).
 */
internal fun computePullRefreshOrbTravel(distanceFraction: Float, isRefreshing: Boolean): Float {
    if (isRefreshing) return 1f
    if (!distanceFraction.isFinite() || distanceFraction <= 0f) return 0f
    return if (distanceFraction <= 1f) {
        distanceFraction
    } else {
        (1f + (distanceFraction - 1f) * 0.35f).coerceAtMost(1.25f)
    }
}

/**
 * Raven-styled pull-to-refresh container replacing raw Material 3 `PullToRefreshBox` +
 * `PullToRefreshDefaults.Indicator`.
 *
 * Uses a floating obsidian orb with vertical specular rim and [RavenCircularProgress]
 * (determinate pull arc transitioning smoothly into indeterminate Raven optical aperture).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RavenPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    state: PullToRefreshState = rememberPullToRefreshState(),
    contentAlignment: Alignment = Alignment.TopStart,
    applyStatusBarsPadding: Boolean = false,
    indicatorTopPadding: Dp = 0.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val orbBorderBrush = remember(colors.lightRimTop, colors.hairline) {
        Brush.verticalGradient(colors = listOf(colors.lightRimTop, colors.hairline))
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        state = state,
        contentAlignment = contentAlignment,
        indicator = {
            val isVisible = isRefreshing || state.distanceFraction > 0.01f
            if (isVisible) {
                RavenPullToRefreshIndicator(
                    isRefreshing = isRefreshing,
                    state = state,
                    motionReduced = motionReduced,
                    reduceTransparency = reduceTransparency,
                    orbBorderBrush = orbBorderBrush,
                    applyStatusBarsPadding = applyStatusBarsPadding,
                    indicatorTopPadding = indicatorTopPadding,
                )
            }
        },
        content = content,
    )
}

@Composable
private fun BoxScope.RavenPullToRefreshIndicator(
    isRefreshing: Boolean,
    state: PullToRefreshState,
    motionReduced: Boolean,
    reduceTransparency: Boolean,
    orbBorderBrush: Brush,
    applyStatusBarsPadding: Boolean,
    indicatorTopPadding: Dp,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .then(if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
            .padding(top = indicatorTopPadding)
            .graphicsLayer {
                val travel = computePullRefreshOrbTravel(state.distanceFraction, isRefreshing)
                val reveal = travel.coerceIn(0f, 1f)
                val orbSizePx = PullOrbSize.toPx()
                val maxTravelPx = PullOrbTravelDistance.toPx()
                translationY = -orbSizePx + (maxTravelPx * travel)
                alpha = reveal
                val s = 0.68f + 0.32f * reveal
                scaleX = s
                scaleY = s
                shadowElevation = 10.dp.toPx() * reveal
                shape = CircleShape
                clip = true
            }
            .size(PullOrbSize)
            .clip(CircleShape)
            .background(
                if (reduceTransparency) {
                    colors.frostedFallbackScrim
                } else {
                    colors.surface2.copy(alpha = 0.94f)
                },
            )
            .border(
                width = 0.75.dp,
                brush = orbBorderBrush,
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = isRefreshing,
            transitionSpec = {
                val dur = if (motionReduced) 0 else RavenMotion.CHIP_TRANSITION_DURATION_MS
                fadeIn(tween(dur)) togetherWith fadeOut(tween(dur))
            },
            label = "ravenPullToRefreshOrb",
        ) { refreshing ->
            if (refreshing) {
                RavenCircularProgress(
                    color = colors.crimson,
                    trackColor = colors.surface3,
                    strokeWidth = 2.2.dp,
                    modifier = Modifier.size(PullIndicatorSpinnerSize),
                )
            } else {
                RavenCircularProgress(
                    progress = { computePullRefreshArcFraction(state.distanceFraction) },
                    color = colors.crimson,
                    trackColor = colors.surface3,
                    strokeWidth = 2.2.dp,
                    modifier = Modifier.size(PullIndicatorSpinnerSize),
                )
            }
        }
    }
}
