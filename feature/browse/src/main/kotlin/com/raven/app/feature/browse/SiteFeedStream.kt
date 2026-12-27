package com.raven.app.feature.browse

import androidx.compose.foundation.layout.ColumnScope

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenPullToRefreshBox
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.sitespi.SitePlugin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ColumnScope.SiteFeedStream(
    uiState: SiteFeedUiState,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    onRefresh: () -> Unit,
    onLoadNextPage: () -> Unit,
    onSaveBrowsePosition: (workId: String, throughPage: Int) -> Unit,
    actionTargetItem: MutableState<MediaItem?>,
) {
    val site = uiState.site
    if (site != null && uiState.folderSelectionExpired) {
        RavenEmptyState(
            title = stringResource(R.string.browse_folder_selection_expired),
            message = stringResource(R.string.browse_folder_selection_expired_note),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            actionLabel = stringResource(R.string.browse_folder_reselect),
            onActionClick = { navigator.openSiteAccountFolders(site.id) },
        )
        return
    }
    RavenPullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
    ) {
        val isDirectoryFeed = uiState.items.isNotEmpty() && uiState.items.all { it.isDirectoryEntryItem() }
        val feedStage = when {
            site == null -> SiteFeedStage.NoSite
            uiState.authGateRequired -> SiteFeedStage.Auth
            uiState.isLoading && uiState.items.isEmpty() -> SiteFeedStage.Loading
            uiState.errorMessage != null && uiState.items.isEmpty() -> SiteFeedStage.Error
            uiState.items.isEmpty() -> SiteFeedStage.Empty
            isDirectoryFeed -> SiteFeedStage.Directory
            uiState.items.first().kind == MediaKind.VIDEO -> SiteFeedStage.Video
            else -> SiteFeedStage.Gallery
        }
        RavenContentCrossfade(targetState = feedStage) { stage ->
            when (stage) {
                SiteFeedStage.NoSite -> {
                    RavenEmptyState(
                        title = "站点不可用",
                        message = "未找到对应站点插件。",
                    )
                }
                SiteFeedStage.Auth -> {
                    SiteFeedAuth(uiState, navigator, onRefresh, site)
                }
                SiteFeedStage.Loading -> {
                    ExploreLoadingGrid(isVideo = uiState.effectiveMediaKind == MediaKind.VIDEO, siteId = site?.id)
                }
                SiteFeedStage.Error -> {
                    SiteFeedError(uiState, navigator, onRefresh, site)
                }
                SiteFeedStage.Empty -> {
                    SiteFeedEmpty(onRefresh, uiState.watchLaterFeed?.isEmpty == true)
                }
                SiteFeedStage.Directory -> {
                    val activeSite = site ?: return@RavenContentCrossfade
                    DirectoryResultsGrid(
                        uiState.items, activeSite.displayName, uiState.gridPaging, tag = "site_feed_directory_list",
                        onOpen = { navigator.openSearchResultItem(plugin, it) },
                        onLoadMore = onLoadNextPage,
                    )
                }
                SiteFeedStage.Video -> {
                    SiteFeedVideoGrid(
                        uiState, plugin, navigator, onLoadNextPage, onSaveBrowsePosition, actionTargetItem,
                    )
                }
                SiteFeedStage.Gallery -> {
                    SiteFeedGalleryGrid(
                        uiState, plugin, navigator, onLoadNextPage, onSaveBrowsePosition, site,
                        actionTargetItem,
                    )
                }
            }
        }
        BrowseRefreshFeedback(
            errorMessage = uiState.errorMessage.takeUnless { uiState.items.isEmpty() || uiState.authGateRequired },
            onRetry = onRefresh,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}
