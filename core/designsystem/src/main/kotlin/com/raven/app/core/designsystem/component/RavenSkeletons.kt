package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import kotlin.math.roundToInt

private val HeroDefaultHeight = 430.dp
private val ShelfCardWidth = 204.dp
private val SettingsRowHeight = 56.dp

/** Hero banner shimmer placeholder matching [RavenHeroBanner] height (`430dp`, clamped on `SHORT`). */
@Composable
fun RavenHeroSkeleton(
    modifier: Modifier = Modifier,
    bannerHeight: Dp = HeroDefaultHeight,
    progress: State<Float> = rememberRavenShimmerProgress(),
) {
    val colors = LocalRavenColors.current
    val height = heroBannerHeight(bannerHeight, rememberRavenWindowSize().heightDp)
    Box(modifier = modifier.fillMaxWidth().height(height).background(colors.canvas)) {
        RavenSkeletonBox(shape = RavenShapes.MicroShape, progress = progress, modifier = Modifier.fillMaxSize())
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height * 0.72f)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        0.0f to colors.scrimTop,
                        0.45f to colors.canvas.copy(alpha = 0.52f),
                        1.0f to colors.scrimBottom,
                    ),
                ),
        )
        Column(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RavenSkeletonBox(shape = RavenShapes.PillShape, progress = progress, modifier = Modifier.width(58.dp).height(20.dp))
                RavenSkeletonBox(shape = RavenShapes.PillShape, progress = progress, modifier = Modifier.width(74.dp).height(20.dp))
            }
            RavenSkeletonBox(progress = progress, modifier = Modifier.fillMaxWidth(0.76f).height(26.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RavenSkeletonBox(shape = RavenShapes.ButtonShape, progress = progress, modifier = Modifier.width(120.dp).height(48.dp))
                RavenSkeletonBox(shape = RavenShapes.ButtonShape, progress = progress, modifier = Modifier.width(108.dp).height(48.dp))
            }
        }
    }
}

/** Adaptive 1- or 2-pane detail skeleton aligned with [RavenListDetailLayout] geometry. */
@Composable
fun RavenDetailSkeleton(
    modifier: Modifier = Modifier,
    progress: State<Float> = rememberRavenShimmerProgress(),
) {
    val colors = LocalRavenColors.current
    val windowSize = rememberRavenWindowSize()
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val widthDp = resolveListDetailAvailableWidthDp(constraints.hasBoundedWidth, maxWidth.value, windowSize.widthDp)
        val expanded = resolveListDetailExpanded(widthDp, windowSize.heightDp)
        val paneWidthDp = resolveListDetailPaneWidthDp(widthDp, windowSize.heightDp)
        Row(modifier = Modifier.fillMaxSize()) {
            if (expanded) {
                Column(
                    modifier = Modifier.width(paneWidthDp.coerceAtLeast(RAVEN_LIST_PANE_COMPACT_DP).dp)
                        .fillMaxHeight().background(colors.surface1).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    repeat(5) { RavenCompactRowSkeleton(progress = progress) }
                }
                VerticalDivider(thickness = 0.5.dp, color = colors.hairline)
            }
            Column(modifier = Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                RavenSkeletonBox(
                    shape = RavenShapes.CardShape,
                    progress = progress,
                    modifier = Modifier.fillMaxWidth().aspectRatio(RavenFormatters.VIDEO_ASPECT_RATIO),
                )
                RavenSkeletonBox(progress = progress, modifier = Modifier.fillMaxWidth(0.78f).height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(3) {
                        RavenSkeletonBox(shape = RavenShapes.PillShape, progress = progress, modifier = Modifier.width(68.dp).height(34.dp))
                    }
                }
                RavenSkeletonBox(progress = progress, modifier = Modifier.fillMaxWidth().height(14.dp))
                RavenSkeletonBox(progress = progress, modifier = Modifier.fillMaxWidth(0.65f).height(14.dp))
            }
        }
    }
}

/** Settings grouped-section shimmer placeholder (`RavenGroupedSection` + `56dp` rows). */
@Composable
fun RavenSettingsSkeleton(
    modifier: Modifier = Modifier,
    rowCount: Int = 4,
    progress: State<Float> = rememberRavenShimmerProgress(),
) {
    RavenGroupedSection(modifier = modifier) {
        val count = rowCount.coerceAtLeast(1)
        repeat(count) { index ->
            Row(
                modifier = Modifier.fillMaxWidth().height(SettingsRowHeight).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenSkeletonBox(shape = CircleShape, progress = progress, modifier = Modifier.size(32.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    RavenSkeletonBox(progress = progress, modifier = Modifier.fillMaxWidth(0.55f).height(14.dp))
                    RavenSkeletonBox(progress = progress, modifier = Modifier.fillMaxWidth(0.32f).height(10.dp))
                }
                RavenSkeletonBox(shape = RavenShapes.PillShape, progress = progress, modifier = Modifier.width(44.dp).height(22.dp))
            }
            if (index < count - 1) RavenGroupedDivider(insetWithIcon = true)
        }
    }
}

/** Horizontal ranked shelf shimmer placeholder using `204dp` card slots. */
@Composable
fun RavenShelfSkeleton(
    modifier: Modifier = Modifier,
    slotCount: Int = 4,
    progress: State<Float> = rememberRavenShimmerProgress(),
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = GRID_PAGE_MARGIN_DP.dp),
        horizontalArrangement = Arrangement.spacedBy(GRID_ITEM_SPACING_DP.dp),
    ) {
        repeat(slotCount.coerceAtLeast(1)) {
            RavenVideoCardSkeleton(progress = progress, modifier = Modifier.width(ShelfCardWidth))
        }
    }
}

/** Responsive search-result grid skeleton computing columns via [resolveGridColumns]. */
@Composable
fun RavenSearchResultSkeleton(
    modifier: Modifier = Modifier,
    minCardWidthDp: Int = VIDEO_MIN_CARD_WIDTH_DP,
    rowCount: Int = 2,
    progress: State<Float> = rememberRavenShimmerProgress(),
) {
    val fallbackWidth = rememberRavenWindowSize().widthDp
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val widthDp = if (constraints.hasBoundedWidth) maxWidth.value.roundToInt() else fallbackWidth
        val columns = resolveGridColumns(widthDp, minCardWidthDp, resolveMaxGridColumns(widthDp))
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = GRID_PAGE_MARGIN_DP.dp),
            verticalArrangement = Arrangement.spacedBy(GRID_ITEM_SPACING_DP.dp),
        ) {
            repeat(rowCount.coerceAtLeast(1)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GRID_ITEM_SPACING_DP.dp)) {
                    repeat(columns) {
                        if (minCardWidthDp == MANGA_MIN_CARD_WIDTH_DP) {
                            RavenGalleryCardSkeleton(progress = progress, modifier = Modifier.weight(1f))
                        } else {
                            RavenVideoCardSkeleton(progress = progress, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/** Download queue skeleton matching [RavenDownloadRow] layout and `4dp` progress bar slot. */
@Composable
fun RavenDownloadListSkeleton(
    modifier: Modifier = Modifier,
    rowCount: Int = 4,
    progress: State<Float> = rememberRavenShimmerProgress(),
) {
    val colors = LocalRavenColors.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(rowCount.coerceAtLeast(1)) {
            Column(
                modifier = Modifier.fillMaxWidth().clip(RavenShapes.CardShape).background(colors.surface1)
                    .border(0.5.dp, colors.hairline, RavenShapes.CardShape).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    RavenSkeletonBox(shape = RavenShapes.SmallShape, progress = progress, modifier = Modifier.width(72.dp).height(48.dp))
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        RavenSkeletonBox(progress = progress, modifier = Modifier.fillMaxWidth(0.75f).height(14.dp))
                        RavenSkeletonBox(shape = RavenShapes.PillShape, progress = progress, modifier = Modifier.width(86.dp).height(20.dp))
                    }
                }
                RavenSkeletonBox(shape = RavenShapes.PillShape, progress = progress, modifier = Modifier.fillMaxWidth().height(4.dp))
            }
        }
    }
}
