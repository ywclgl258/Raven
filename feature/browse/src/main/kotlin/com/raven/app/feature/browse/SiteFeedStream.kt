package com.raven.app.feature.browse

import androidx.compose.foundation.layout.ColumnScope

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    RavenPullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
    ) {
        val site = uiState.site
        val isDirectoryFeed = uiState.items.isNotEmpty() && uiState.items.all { it.isDirectoryEntryItem() }
        val feedStage = when {
            site == null -> "no_site"
            uiState.authGateRequired -> "auth"
            uiState.isLoading && uiState.items.isEmpty() -> "loading"
            uiState.errorMessage != null && uiState.items.isEmpty() -> "error"
            uiState.items.isEmpty() -> "empty"
            isDirectoryFeed -> "directory"
            uiState.effectiveMediaKind == MediaKind.VIDEO -> "video"
            else -> "gallery"
        }
        RavenContentCrossfade(targetState = feedStage) { stage ->
            when (stage) {
                "no_site" -> {
                    RavenEmptyState(
                        title = "站点不可用",
                        message = "未找到对应站点插件。",
                    )
                }
                "auth" -> {
                    SiteFeedAuth(uiState, navigator, onRefresh, site)
                }
                "loading" -> {
                    ExploreLoadingGrid(isVideo = uiState.effectiveMediaKind == MediaKind.VIDEO)
                }
                "error" -> {
                    SiteFeedError(uiState, navigator, onRefresh, site)
                }
                "empty" -> {
                    SiteFeedEmpty(uiState, navigator, onRefresh, onLoadNextPage, site)
                }
                "directory" -> {
                    val activeSite = site ?: return@RavenContentCrossfade
                    SiteFeedDirectoryList(uiState, plugin, navigator, onLoadNextPage, activeSite)
                }
                "video" -> {
                    SiteFeedVideoGrid(
                        uiState, plugin, navigator, onLoadNextPage, onSaveBrowsePosition, actionTargetItem,
                    )
                }
                else -> {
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
