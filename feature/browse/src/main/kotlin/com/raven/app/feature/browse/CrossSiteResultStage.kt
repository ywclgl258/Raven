package com.raven.app.feature.browse

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.component.RavenLoadingSkeleton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
internal fun ColumnScope.CrossSiteResultStage(
    uiState: SearchUiState,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
    onLoadMoreSite: (SiteId) -> Unit,
    onRetryAll: () -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    gridState: LazyStaggeredGridState,
    aspectRatioCache: MutableMap<String, Float>,
    siteShortNames: Map<SiteId, String>,
    completedBuckets: Int,
    totalBuckets: Int,
) {
    val allCrossFailed = uiState.crossSiteBuckets.isNotEmpty() &&
        uiState.crossSiteBuckets.none { it.status == CrossSiteStatus.LOADING } &&
        uiState.crossSiteBuckets.all {
            it.status == CrossSiteStatus.ERROR || it.status == CrossSiteStatus.AUTH_REQUIRED
        }
    val hasAnyDirectoryJumps = uiState.crossSiteDirectoryBuckets.any {
        it.status == CrossSiteStatus.SUCCESS && it.items.isNotEmpty()
    }
    val hasAnyLoadableBuckets = uiState.crossSiteBuckets.any { it.hasMore || it.isLoadingMore }

    when {
        uiState.isCrossSiteSearching && uiState.crossSiteMediaItems.isEmpty() && !hasAnyDirectoryJumps -> {
            SearchActiveLoadingState(
                subtitle = "正在跨站并发搜索（$completedBuckets/$totalBuckets）…",
            ) {
                RavenLoadingSkeleton(rowCount = 5)
            }
        }
        uiState.crossSiteMediaItems.isEmpty() && !hasAnyDirectoryJumps && allCrossFailed -> {
            val needsAgeConfirmation = uiState.crossSiteBuckets.any {
                it.status == CrossSiteStatus.AUTH_REQUIRED && it.site.hasCapability(SiteCapability.AGE_CONFIRMATION)
            }
            RavenErrorState(
                message = if (needsAgeConfirmation) {
                    stringResource(R.string.browse_cross_site_age_gate_message)
                } else {
                    "所选站点请求失败或需要登录，请点击上方站点胶囊单独重试或登录后再搜"
                },
                onRetry = onRetryAll,
            )
        }
        uiState.crossSiteMediaItems.isEmpty() &&
            !hasAnyDirectoryJumps &&
            !uiState.isCrossSiteSearching &&
            !hasAnyLoadableBuckets -> {
            RavenEmptyState(
                title = "跨站搜索暂无结果",
                message = "上方可点击失败站点胶囊单独重试，或切换更多来源站点。",
                icon = RavenIcons.Outlined.Search,
            )
        }
        else -> {
            CrossSiteMediaGrid(
                uiState, pluginResolver, navigator, onLoadMoreSite, onItemLongClick, gridState,
                aspectRatioCache, siteShortNames,
            )
        }
    }
}

@Composable
internal fun CrossSiteGridScroll(
    onAtTopChange: ((Boolean) -> Unit)?,
    gridState: LazyStaggeredGridState,
) {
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
}
