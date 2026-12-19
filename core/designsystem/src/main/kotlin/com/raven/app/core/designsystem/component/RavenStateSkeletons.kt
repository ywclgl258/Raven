package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.model.SiteId
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.motion.runAmbientFrameLoop
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenCardSurface

@Composable
fun rememberRavenShimmerProgress(): State<Float> {
    val motionReduced = LocalMotionReduced.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val progress = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(motionReduced, lifecycleOwner) {
        if (motionReduced) {
            progress.floatValue = 0f
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var elapsed = 0f
            // Linear 1.25s sweep, paced at ~60fps: a loading placeholder never needs 120Hz.
            runAmbientFrameLoop { dt ->
                elapsed = (elapsed + dt) % SHIMMER_PERIOD_SEC
                progress.floatValue = elapsed / SHIMMER_PERIOD_SEC
            }
        }
    }
    return progress
}

private const val SHIMMER_PERIOD_SEC: Float = 1.25f

/**
 * Single shimmer placeholder block with customizable [shape], powered by `drawWithCache` to avoid
 * per-frame gradient allocations and skipped recompositions.
 */
@Composable
fun RavenSkeletonBox(
    modifier: Modifier = Modifier,
    shape: Shape = RavenShapes.ControlShape,
    @Suppress("UNUSED_PARAMETER") brush: Brush? = null,
    progress: State<Float> = rememberRavenShimmerProgress(),
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    Box(
        modifier = modifier
            .clip(shape)
            // Each shimmer frame redraws only this layer instead of re-recording the parent row.
            .graphicsLayer()
            .drawWithCache {
                val bandWidth = 220.dp.toPx()
                val highlightBrush = Brush.linearGradient(
                    colors = listOf(
                        colors.shimmerBase,
                        colors.shimmerHighlight,
                        colors.shimmerBase,
                    ),
                    start = Offset.Zero,
                    end = Offset(bandWidth, size.height.coerceAtLeast(160f)),
                )
                onDrawBehind {
                    drawRect(color = colors.shimmerBase)
                    if (!motionReduced) {
                        val travel = size.width + bandWidth * 2f
                        val tx = progress.value * travel - bandWidth
                        translate(left = tx) {
                            drawRect(
                                brush = highlightBrush,
                                topLeft = Offset.Zero,
                                size = Size(bandWidth, size.height),
                            )
                        }
                    }
                }
            },
    )
}

/**
 * Shimmer placeholder matching [RavenVideoCard] geometry.
 */
@Composable
fun RavenVideoCardSkeleton(
    modifier: Modifier = Modifier,
    brush: Brush? = null,
    progress: State<Float> = rememberRavenShimmerProgress(),
    siteId: SiteId? = null,
) {
    val ratio = if (siteId?.usesPosterCover == true) RavenFormatters.POSTER_ASPECT_RATIO else RavenFormatters.VIDEO_ASPECT_RATIO
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RavenSkeletonBox(
            shape = RavenShapes.CardShape,
            brush = brush,
            progress = progress,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(ratio),
        )
        RavenSkeletonBox(
            brush = brush,
            progress = progress,
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .height(14.dp),
        )
        RavenSkeletonBox(
            brush = brush,
            progress = progress,
            modifier = Modifier
                .fillMaxWidth(0.52f)
                .height(11.dp),
        )
    }
}

/**
 * Shimmer placeholder matching [RavenGalleryCard] geometry.
 */
@Composable
fun RavenGalleryCardSkeleton(
    modifier: Modifier = Modifier,
    aspectRatio: Float = RavenFormatters.DEFAULT_GALLERY_ASPECT_RATIO,
    brush: Brush? = null,
    progress: State<Float> = rememberRavenShimmerProgress(),
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        RavenSkeletonBox(
            shape = RavenShapes.CardShape,
            brush = brush,
            progress = progress,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(RavenFormatters.clampAspectRatio(aspectRatio)),
        )
        RavenSkeletonBox(
            brush = brush,
            progress = progress,
            modifier = Modifier
                .fillMaxWidth(0.8f)
                .height(13.dp),
        )
    }
}

/**
 * Shimmer placeholder matching [RavenCompactMediaRow] geometry.
 */
@Composable
fun RavenCompactRowSkeleton(
    modifier: Modifier = Modifier,
    brush: Brush? = null,
    progress: State<Float> = rememberRavenShimmerProgress(),
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .ravenCardSurface()
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenSkeletonBox(
            shape = RavenShapes.ControlShape,
            brush = brush,
            progress = progress,
            modifier = Modifier
                .width(112.dp)
                .height(64.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RavenSkeletonBox(
                brush = brush,
                progress = progress,
                modifier = Modifier
                    .fillMaxWidth(0.9f)
                    .height(14.dp),
            )
            RavenSkeletonBox(
                brush = brush,
                progress = progress,
                modifier = Modifier
                    .fillMaxWidth(0.55f)
                    .height(11.dp),
            )
        }
    }
}

/**
 * Standard dark-shimmer loading skeleton stack for list/feed screens.
 */
@Composable
fun RavenLoadingSkeleton(
    modifier: Modifier = Modifier,
    rowCount: Int = 5,
    itemSpacing: Dp = 10.dp,
) {
    val progress = rememberRavenShimmerProgress()
    Column(
        modifier = modifier
            .ravenSkeletonGate()
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("raven_loading_skeleton"),
        verticalArrangement = Arrangement.spacedBy(itemSpacing),
    ) {
        repeat(rowCount.coerceAtLeast(1)) {
            RavenCompactRowSkeleton(progress = progress)
        }
    }
}
