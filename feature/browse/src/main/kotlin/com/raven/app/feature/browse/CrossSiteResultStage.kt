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
) {
    val allCrossFailed = uiState.crossSiteBuckets.isNotEmpty() &&
        uiState.crossSiteBuckets.none { it.status == CrossSiteStatus.LOADING } &&
        uiState.crossSiteBuckets.all {
            it.status == CrossSiteStatus.ERROR || it.status == CrossSiteStatus.AUTH_REQUIRED
        }
    val hasAnyDirectoryJumps = uiState.crossSiteDirectoryBuckets.any {
        it.status == CrossSiteStatus.SUCCESS && it.items.isNotEmpty()
    }
    val hasAnyLoadableBuckets = uiState.crossSiteBuckets.any {
        (uiState.crossSiteFilterSiteId == null || it.site.id == uiState.crossSiteFilterSiteId) &&
            (it.hasMore || it.isLoadingMore)
    }

    when {
        uiState.isCrossSiteSearching && uiState.crossSiteMediaItems.isEmpty() && !hasAnyDirectoryJumps -> {
            SearchActiveLoadingState(
                subtitle = stringResource(R.string.browse_search_loading, uiState.crossSiteBuckets.size),
            ) {
                GalleryMasonrySkeleton()
            }
        }
        uiState.crossSiteMediaItems.isEmpty() && !hasAnyDirectoryJumps && allCrossFailed -> {
            CrossSiteFailure(uiState.crossSiteBuckets, navigator, onRetryAll)
        }
        uiState.crossSiteMediaItems.isEmpty() &&
            !hasAnyDirectoryJumps &&
            !uiState.isCrossSiteSearching &&
            !hasAnyLoadableBuckets -> {
            RavenEmptyState(
                title = stringResource(R.string.browse_search_no_matches),
                message = stringResource(
                    if (uiState.crossSiteErrorCount > 0) R.string.browse_search_cross_error_hint
                    else R.string.browse_search_cross_empty_hint,
                ),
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
private fun CrossSiteFailure(buckets: List<CrossSiteBucketState>, navigator: BrowseNavigator, onRetry: () -> Unit) {
    val connectionIssue = buckets.all { it.connectionIssue }
    val needsAgeConfirmation = buckets.any {
        it.status == CrossSiteStatus.AUTH_REQUIRED && it.site.hasCapability(SiteCapability.AGE_CONFIRMATION)
    }
    val sharedMessage = buckets.map { it.errorMessage }.distinct().singleOrNull()
    val message = when {
        needsAgeConfirmation -> stringResource(R.string.browse_cross_site_age_gate_message)
        sharedMessage != null -> sharedMessage
        connectionIssue -> stringResource(R.string.browse_cross_site_connection_failure)
        else -> stringResource(R.string.browse_search_cross_error_hint)
    }
    BrowseSiteErrorState(message, navigator, onRetry, connectionIssue = connectionIssue)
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
