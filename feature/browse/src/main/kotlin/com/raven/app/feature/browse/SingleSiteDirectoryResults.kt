package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBloubPresence
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenShimmerText
import com.raven.app.core.designsystem.motion.BloubMood
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

@Composable
internal fun SingleSiteDirectoryResults(
    uiState: SearchUiState,
    siteDisplayName: String,
    activePlugin: SitePlugin?,
    navigator: BrowseNavigator,
    onLoadMore: () -> Unit,
    onAtTopChange: ((Boolean) -> Unit)?,
) {
    val dirListState = rememberLazyListState()
    RavenReselectScrollEffect(dirListState)
    ReportSearchListTop(dirListState, onAtTopChange)
    LaunchedEffect(
        dirListState,
        uiState.singleSiteHasMore,
        uiState.singleSiteLoadingMore,
        uiState.singleSitePaginationError,
        uiState.singleSiteItems.size,
    ) {
        snapshotFlow {
            val total = dirListState.layoutInfo.totalItemsCount
            val lastVisible = dirListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 3
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                if (uiState.singleSiteHasMore &&
                    !uiState.singleSiteLoadingMore &&
                    uiState.singleSitePaginationError == null
                ) {
                    onLoadMore()
                }
            }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = dirListState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxSize()
                .testTag("single_site_directory_results"),
        ) {
            items(uiState.singleSiteItems, key = { it.browseKey }) { item ->
                DirectoryJumpCard(
                    title = item.title,
                    subtitle = "$siteDisplayName · 目录入口",
                    onClick = { navigator.openSearchResultItem(activePlugin, item) },
                )
            }
            item(key = "single_dir_footer") {
                BrowsePaginationFooter(
                    isLoadingMore = uiState.singleSiteLoadingMore,
                    errorMessage = uiState.singleSitePaginationError,
                    hasMore = uiState.singleSiteHasMore,
                    onRetry = onLoadMore,
                )
            }
        }
        RavenScrollToTopButton(
            listState = dirListState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 96.dp),
        )
    }
}

@Composable
internal fun SearchActiveLoadingState(
    subtitle: String,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        ) {
            RavenBloubPresence(
                mood = BloubMood.SEARCHING,
                size = 64.dp,
            )
            RavenShimmerText(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
                highlightColor = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            content()
        }
    }
}
