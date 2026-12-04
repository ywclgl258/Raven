package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenGalleryCardSkeleton
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.component.RavenVideoCardSkeleton
import com.raven.app.core.designsystem.component.rememberRavenShimmerProgress
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId

@Composable
internal fun ExploreVideoGrid(
    items: List<MediaItem>,
    watchProgressMap: Map<String, Float>,
    isLoadingMore: Boolean,
    paginationError: String?,
    hasMore: Boolean,
    currentPage: Int,
    onItemClick: (MediaItem) -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    onLoadNextPage: () -> Unit,
    onSaveBrowsePosition: ((workId: String, throughPage: Int) -> Unit)? = null,
    badgeProvider: ((MediaItem) -> String?)? = null,
    scrollResetKey: Any? = null,
    onAtTopChange: ((Boolean) -> Unit)? = null,
    gridState: LazyGridState = rememberLazyGridState(),
    topContentPadding: Dp = 12.dp,
) {
    RavenReselectScrollEffect(gridState)
    BrowseGridEffects(
        gridState, scrollResetKey, items, currentPage, hasMore, isLoadingMore, paginationError,
        onLoadNextPage, onAtTopChange, onSaveBrowsePosition,
        scrollToTop = { gridState.scrollToItem(0) },
        isAtTop = { SearchControlsVisibility.isAtAbsoluteTop(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset) },
        nearEnd = { with(gridState.layoutInfo) { nearGridEnd(totalItemsCount, visibleItemsInfo.lastOrNull()?.index) } },
        firstVisibleKey = { gridState.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { mediaKey(it.key) } },
    )
    ExploreGridFrame(
        isLoadingMore, paginationError, hasMore, onLoadNextPage,
        scrollToTop = { RavenScrollToTopButton(gridState = gridState, modifier = it) },
    ) { footer ->
        val columns = computeVideoGridColumns(maxWidth.value.toInt())
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(columns),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = topContentPadding,
                bottom = 12.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .testTag("browse_video_grid"),
        ) {
            items(items, key = { it.compositeKey }) { item ->
                RavenVideoCard(
                    item = item,
                    onClick = { onItemClick(item) },
                    onLongClick = { onItemLongClick(item) },
                    progressFraction = watchProgressMap[item.id],
                    badgeText = badgeProvider?.invoke(item) ?: item.extra["badge"],
                    modifier = if (LocalMotionReduced.current) Modifier else Modifier.animateItem(fadeInSpec = null),
                )
            }

            item(key = "video_grid_footer", span = { GridItemSpan(maxLineSpan) }, content = { footer() })
        }
    }
}

@Composable
internal fun ExploreGalleryGrid(
    siteId: SiteId,
    items: List<MediaItem>,
    readingProgressMap: Map<String, Float>,
    isLoadingMore: Boolean,
    paginationError: String?,
    hasMore: Boolean,
    currentPage: Int,
    onItemClick: (MediaItem) -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    onLoadNextPage: () -> Unit,
    onSaveBrowsePosition: ((workId: String, throughPage: Int) -> Unit)? = null,
    badgeProvider: ((MediaItem) -> String?)? = null,
    scrollResetKey: Any? = null,
    onAtTopChange: ((Boolean) -> Unit)? = null,
    gridState: LazyStaggeredGridState = rememberLazyStaggeredGridState(),
    topContentPadding: Dp = 12.dp,
) {
    val aspectRatioCache = remember(siteId) { mutableStateMapOf<String, Float>() }
    RavenReselectScrollEffect(gridState)
    BrowseGridEffects(
        gridState, scrollResetKey, items, currentPage, hasMore, isLoadingMore, paginationError,
        onLoadNextPage, onAtTopChange, onSaveBrowsePosition,
        scrollToTop = { gridState.scrollToItem(0) },
        isAtTop = { SearchControlsVisibility.isAtAbsoluteTop(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset) },
        nearEnd = { with(gridState.layoutInfo) { nearGridEnd(totalItemsCount, visibleItemsInfo.lastOrNull()?.index) } },
        firstVisibleKey = { gridState.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { mediaKey(it.key) } },
    )
    ExploreGridFrame(
        isLoadingMore, paginationError, hasMore, onLoadNextPage,
        scrollToTop = { RavenScrollToTopButton(staggeredGridState = gridState, modifier = it) },
    ) { footer ->
        val columns = computeGalleryGridColumns(maxWidth.value.toInt())
        LazyVerticalStaggeredGrid(
            state = gridState,
            columns = StaggeredGridCells.Fixed(columns),
            contentPadding = PaddingValues(
                start = 12.dp, end = 12.dp,
                top = topContentPadding,
                bottom = 12.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalItemSpacing = 12.dp,
            modifier = Modifier
                .fillMaxSize()
                .testTag("browse_gallery_grid"),
        ) {
            items(items, key = { it.compositeKey }) { item ->
                RavenGalleryCard(
                    item = item,
                    onClick = { onItemClick(item) },
                    onLongClick = { onItemLongClick(item) },
                    aspectRatioOverride = aspectRatioCache[item.compositeKey],
                    onAspectRatioResolved = { ratio ->
                        recordBoundedAspectRatio(aspectRatioCache, item.compositeKey, ratio)
                    },
                    progressFraction = readingProgressMap[item.id],
                    badgeText = badgeProvider?.invoke(item) ?: item.language?.takeIf { it.isNotBlank() },
                )
            }

            item(key = "gallery_grid_footer", span = StaggeredGridItemSpan.FullLine, content = { footer() })
        }
    }
}

@Composable
private fun ExploreGridFrame(
    isLoadingMore: Boolean,
    paginationError: String?,
    hasMore: Boolean,
    onLoadNextPage: () -> Unit,
    scrollToTop: @Composable (Modifier) -> Unit,
    grid: @Composable BoxWithConstraintsScope.(@Composable () -> Unit) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        grid {
            BrowsePaginationFooter(
                isLoadingMore = isLoadingMore,
                errorMessage = paginationError,
                hasMore = hasMore,
                onRetry = onLoadNextPage,
            )
        }
        scrollToTop(Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 22.dp))
    }
}

@Composable
internal fun ExploreLoadingGrid(isVideo: Boolean) {
    val shimmerProgress = rememberRavenShimmerProgress()
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        val columns = if (isVideo) {
            computeVideoGridColumns(maxWidth.value.toInt())
        } else {
            computeGalleryGridColumns(maxWidth.value.toInt())
        }
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(3) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    repeat(columns) {
                        if (isVideo) {
                            RavenVideoCardSkeleton(progress = shimmerProgress, modifier = Modifier.weight(1f))
                        } else {
                            RavenGalleryCardSkeleton(progress = shimmerProgress, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
