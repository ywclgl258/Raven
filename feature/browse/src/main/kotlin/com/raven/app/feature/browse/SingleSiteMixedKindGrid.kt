package com.raven.app.feature.browse

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId

/**
 * 单站搜索的混合类型网格：PixiBB 等双媒体站的同一查询同时返回图集与视频，
 * 每张卡片按自身 [MediaItem.kind] 渲染，进度按卡片类型读取对应进度表。
 */
@Composable
internal fun SingleSiteMixedKindGrid(
    items: List<MediaItem>,
    siteId: SiteId,
    paging: BrowseGridPaging,
    onItemClick: (MediaItem) -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    onLoadNextPage: () -> Unit,
    onAtTopChange: ((Boolean) -> Unit)? = null,
) {
    val gridState = rememberLazyGridState()
    RavenReselectScrollEffect(gridState)
    BrowseGridEffects(
        gridState, scrollResetKey = null, items, paging, onLoadNextPage, onAtTopChange,
        onSaveBrowsePosition = null,
        scrollToTop = { gridState.scrollToItem(0) },
        isAtTop = { SearchControlsVisibility.isAtAbsoluteTop(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset) },
        nearEnd = { with(gridState.layoutInfo) { nearGridEnd(totalItemsCount, visibleItemsInfo.lastOrNull()?.index) } },
        firstVisibleKey = { gridState.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { mediaKey(it.key) } },
    )
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val columns = computeVideoGridColumns(maxWidth.value.toInt())
        LazyVerticalGrid(
            state = gridState,
            columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(columns),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            modifier = Modifier.fillMaxSize().testTag("browse_mixed_grid"),
        ) {
            items(items, key = { it.browseKey }) { item ->
                if (item.kind.isVideo) {
                    RavenVideoCard(
                        item = item,
                        onClick = { onItemClick(item) },
                        onLongClick = { onItemLongClick(item) },
                        progressFraction = null,
                        modifier = Modifier.padding(bottom = 16.dp),
                    )
                } else {
                    RavenGalleryCard(
                        item = item,
                        onClick = { onItemClick(item) },
                        onLongClick = { onItemLongClick(item) },
                        modifier = Modifier.padding(bottom = 16.dp),
                    )
                }
            }
            item(key = "mixed_grid_footer", span = { GridItemSpan(maxLineSpan) }) {
                BrowsePaginationFooter(
                    isLoadingMore = paging.isLoadingMore,
                    errorMessage = paging.paginationError,
                    hasMore = paging.hasMore,
                    onRetry = onLoadNextPage,
                )
            }
        }
        RavenScrollToTopButton(gridState = gridState, modifier = Modifier.padding(end = 18.dp, bottom = 22.dp))
    }
}
