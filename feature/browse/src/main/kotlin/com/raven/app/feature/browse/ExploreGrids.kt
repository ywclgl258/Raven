package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenGalleryCardSkeleton
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.component.RavenVideoCardSkeleton
import com.raven.app.core.designsystem.component.rememberRavenShimmerProgress
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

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
    var lastResetKey by remember { mutableStateOf(scrollResetKey) }
    LaunchedEffect(scrollResetKey) {
        if (lastResetKey != scrollResetKey) {
            lastResetKey = scrollResetKey
            gridState.scrollToItem(0)
        }
    }

    // Reports whether the grid is pinned to its absolute top so callers can gate the
    // auto-collapsing search header instead of reacting to raw gesture direction.
    if (onAtTopChange != null) {
        val currentCallback by rememberUpdatedState(onAtTopChange)
        LaunchedEffect(gridState) {
            snapshotFlow {
                SearchControlsVisibility.isAtAbsoluteTop(
                    firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                    firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
                )
            }
                .distinctUntilChanged()
                .collect { atTop -> currentCallback(atTop) }
        }
    }

    LaunchedEffect(gridState, hasMore, isLoadingMore, paginationError, items.size) {
        snapshotFlow {
            val total = gridState.layoutInfo.totalItemsCount
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 4
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                // Skip automatic retries while a pagination error is visible; the footer owns retry.
                if (hasMore && !isLoadingMore && paginationError == null) onLoadNextPage()
            }
    }

    if (onSaveBrowsePosition != null) {
        val currentItems by rememberUpdatedState(items)
        val currentPageNum by rememberUpdatedState(currentPage)
        LaunchedEffect(gridState) {
            // Resolve the anchor via the visible item key: the grid prepends a footer and the
            // saved index would otherwise drift whenever chrome rows appear.
            snapshotFlow {
                gridState.layoutInfo.visibleItemsInfo
                    .firstNotNullOfOrNull { info -> (info.key as? String)?.takeIf { it.isNotEmpty() } }
            }
                .distinctUntilChanged()
                .collect { itemKey ->
                    if (itemKey == null) return@collect
                    val anchor = currentItems.firstOrNull { it.compositeKey == itemKey } ?: return@collect
                    onSaveBrowsePosition(anchor.id, currentPageNum)
                }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val columns = computeVideoGridColumns(maxWidth.value.toInt())
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(columns),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = topContentPadding,
                bottom = 12.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .testTag("browse_video_grid"),
        ) {
            items(
                items = items,
                key = { it.compositeKey },
            ) { item ->
                RavenVideoCard(
                    item = item,
                    onClick = { onItemClick(item) },
                    onLongClick = { onItemLongClick(item) },
                    progressFraction = watchProgressMap[item.id],
                    badgeText = badgeProvider?.invoke(item) ?: item.extra["badge"],
                    modifier = Modifier.animateItem(),
                )
            }

            item(
                key = "video_grid_footer",
                span = { GridItemSpan(maxLineSpan) },
            ) {
                BrowsePaginationFooter(
                    isLoadingMore = isLoadingMore,
                    errorMessage = paginationError,
                    hasMore = hasMore,
                    onRetry = onLoadNextPage,
                )
            }
        }

        RavenScrollToTopButton(
            gridState = gridState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 22.dp),
        )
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
    var lastResetKey by remember { mutableStateOf(scrollResetKey) }
    LaunchedEffect(scrollResetKey) {
        if (lastResetKey != scrollResetKey) {
            lastResetKey = scrollResetKey
            gridState.scrollToItem(0)
        }
    }

    if (onAtTopChange != null) {
        val currentCallback by rememberUpdatedState(onAtTopChange)
        LaunchedEffect(gridState) {
            snapshotFlow {
                SearchControlsVisibility.isAtAbsoluteTop(
                    firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                    firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
                )
            }
                .distinctUntilChanged()
                .collect { atTop -> currentCallback(atTop) }
        }
    }

    LaunchedEffect(gridState, hasMore, isLoadingMore, paginationError, items.size) {
        snapshotFlow {
            val total = gridState.layoutInfo.totalItemsCount
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 4
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                if (hasMore && !isLoadingMore && paginationError == null) onLoadNextPage()
            }
    }

    if (onSaveBrowsePosition != null) {
        val currentItems by rememberUpdatedState(items)
        val currentPageNum by rememberUpdatedState(currentPage)
        LaunchedEffect(gridState) {
            snapshotFlow {
                gridState.layoutInfo.visibleItemsInfo
                    .firstNotNullOfOrNull { info -> (info.key as? String)?.takeIf { it.isNotEmpty() } }
            }
                .distinctUntilChanged()
                .collect { itemKey ->
                    if (itemKey == null) return@collect
                    val anchor = currentItems.firstOrNull { it.compositeKey == itemKey } ?: return@collect
                    onSaveBrowsePosition(anchor.id, currentPageNum)
                }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val columns = computeGalleryGridColumns(maxWidth.value.toInt())
        LazyVerticalStaggeredGrid(
            state = gridState,
            columns = StaggeredGridCells.Fixed(columns),
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = topContentPadding,
                bottom = 12.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalItemSpacing = 12.dp,
            modifier = Modifier
                .fillMaxSize()
                .testTag("browse_gallery_grid"),
        ) {
            items(
                items = items,
                key = { it.compositeKey },
            ) { item ->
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

            item(
                key = "gallery_grid_footer",
                span = StaggeredGridItemSpan.FullLine,
            ) {
                BrowsePaginationFooter(
                    isLoadingMore = isLoadingMore,
                    errorMessage = paginationError,
                    hasMore = hasMore,
                    onRetry = onLoadNextPage,
                )
            }
        }

        RavenScrollToTopButton(
            staggeredGridState = gridState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 22.dp),
        )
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
