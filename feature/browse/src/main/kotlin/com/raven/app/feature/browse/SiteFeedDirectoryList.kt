package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.model.MediaItem

@Composable
internal fun DirectoryResultsGrid(
    entries: List<MediaItem>,
    siteName: String,
    paging: BrowseGridPaging,
    tag: String,
    onOpen: (MediaItem) -> Unit,
    onLoadMore: () -> Unit,
    onAtTopChange: ((Boolean) -> Unit)? = null,
) {
    val state = rememberLazyGridState()
    RavenReselectScrollEffect(state)
    BrowseGridEffects(
        state, null, entries, paging, onLoadMore, onAtTopChange, null,
        scrollToTop = { state.scrollToItem(0) },
        isAtTop = { !state.canScrollBackward },
        nearEnd = { with(state.layoutInfo) { nearGridEnd(totalItemsCount, visibleItemsInfo.lastOrNull()?.index) } },
        firstVisibleKey = { null },
    )
    ExploreGridFrame(
        paging.isLoadingMore, paging.paginationError, paging.hasMore, onLoadMore,
        scrollToTop = { RavenScrollToTopButton(gridState = state, modifier = it) },
    ) { footer ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(304.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)),
            state = state,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 100.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize().testTag(tag),
        ) {
            items(entries, key = { it.browseKey }, contentType = { "directory" }) { item ->
                DirectoryJumpCard(item.title, siteName) { onOpen(item) }
            }
            item(key = "directory_footer", span = { GridItemSpan(maxLineSpan) }) { footer() }
        }
    }
}
