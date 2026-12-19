package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId

/**
 * 单站搜索的混合类型网格：PixiBB 等双媒体站的同一查询同时返回图集与视频，
 * 每张卡片按自身 [MediaItem.kind] 渲染；视频卡取观看进度，图集卡取阅读进度、
 * 真实类型角标与比例缓存（与跨站结果共用 [mixedKindCards] 分流）。
 */
@Composable
internal fun SingleSiteMixedKindGrid(
    items: List<MediaItem>,
    siteId: SiteId,
    watchProgress: Map<String, Float>,
    readingProgress: Map<String, Float>,
    paging: BrowseGridPaging,
    onItemClick: (MediaItem) -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    onLoadNextPage: () -> Unit,
    onAtTopChange: ((Boolean) -> Unit)? = null,
) {
    val gridState = rememberLazyStaggeredGridState()
    val aspectRatioCache = remember(siteId) { mutableStateMapOf<String, Float>() }
    RavenReselectScrollEffect(gridState)
    BrowseGridEffects(
        gridState, scrollResetKey = null, items, paging, onLoadNextPage, onAtTopChange,
        onSaveBrowsePosition = null,
        scrollToTop = { gridState.scrollToItem(0) },
        isAtTop = {
            SearchControlsVisibility.isAtAbsoluteTop(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset)
        },
        nearEnd = { with(gridState.layoutInfo) { nearGridEnd(totalItemsCount, visibleItemsInfo.lastOrNull()?.index) } },
        firstVisibleKey = { gridState.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { mediaKey(it.key) } },
    )
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val columns = computeGalleryGridColumns(maxWidth.value.toInt())
        LazyVerticalStaggeredGrid(
            state = gridState,
            columns = StaggeredGridCells.Fixed(columns),
            contentPadding = PaddingValues(
                start = RavenSpacing.ScreenHorizontal,
                end = RavenSpacing.ScreenHorizontal,
                top = RavenSpacing.Item,
                bottom = RavenSpacing.PageBottom + 72.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
            verticalItemSpacing = RavenSpacing.GridRow,
            modifier = Modifier.fillMaxSize().testTag("browse_mixed_grid"),
        ) {
            mixedKindCards(
                items = items,
                keyPrefix = "mixed_",
                onItemClick = onItemClick,
                onItemLongClick = onItemLongClick,
                videoProgress = { watchProgress[it.id] },
                galleryProgress = { readingProgress[it.id] },
                badgeText = { it.mixedKindBadge() },
                aspectRatioCache = aspectRatioCache,
            )
            item(key = "mixed_grid_footer", span = StaggeredGridItemSpan.FullLine, contentType = "footer") {
                BrowsePaginationFooter(
                    isLoadingMore = paging.isLoadingMore,
                    errorMessage = paging.paginationError,
                    hasMore = paging.hasMore,
                    onRetry = onLoadNextPage,
                )
            }
        }
        RavenScrollToTopButton(
            staggeredGridState = gridState,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 96.dp),
        )
    }
}
