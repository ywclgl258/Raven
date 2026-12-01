package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedDirectoryList(
    uiState: SiteFeedUiState,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    onLoadNextPage: () -> Unit,
    activeSite: SiteDescriptor,
) {
    val dirListState = rememberLazyListState()
    LaunchedEffect(
        dirListState,
        uiState.hasMore,
        uiState.isLoadingMore,
        uiState.paginationErrorMessage,
        uiState.items.size,
    ) {
        snapshotFlow {
            val total = dirListState.layoutInfo.totalItemsCount
            val lastVisible = dirListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 3
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                if (uiState.hasMore && !uiState.isLoadingMore && uiState.paginationErrorMessage == null) {
                    onLoadNextPage()
                }
            }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = dirListState,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxSize()
                .testTag("site_feed_directory_list"),
        ) {
            items(uiState.items, key = { it.compositeKey }) { item ->
                DirectoryJumpCard(
                    title = item.title,
                    subtitle = "${activeSite.displayName} · 目录入口",
                    onClick = { navigator.openSearchResultItem(plugin, item) },
                )
            }
            item(key = "site_feed_dir_footer") {
                BrowsePaginationFooter(
                    isLoadingMore = uiState.isLoadingMore,
                    errorMessage = uiState.paginationErrorMessage,
                    hasMore = uiState.hasMore,
                    onRetry = onLoadNextPage,
                )
            }
        }
        RavenScrollToTopButton(
            listState = dirListState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 22.dp),
        )
    }
}
