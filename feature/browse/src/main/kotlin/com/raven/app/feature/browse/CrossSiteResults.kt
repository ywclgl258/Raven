package com.raven.app.feature.browse

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin

@Composable
internal fun CrossSiteResultsBody(
    uiState: SearchUiState,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
    statusBarVisible: Boolean = true,
    statusBarEnter: EnterTransition = EnterTransition.None,
    statusBarExit: ExitTransition = ExitTransition.None,
    onToggleFilterSite: (SiteId) -> Unit,
    onRetrySite: (SiteId) -> Unit,
    onLoadMoreSite: (SiteId) -> Unit,
    onRetryAll: () -> Unit = {},
    onItemLongClick: (MediaItem) -> Unit,
    onAtTopChange: ((Boolean) -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val gridState = key(uiState.submittedQuery, uiState.crossSiteFilterSiteId?.value) {
        rememberLazyStaggeredGridState()
    }
    val aspectRatioCache = remember { mutableStateMapOf<String, Float>() }
    val showEmptyBuckets = rememberSaveable(uiState.submittedQuery) { mutableStateOf(false) }
    var crossTagNoticeDismissed by rememberSaveable(uiState.submittedQuery) { mutableStateOf(false) }
    CrossSiteGridScroll(onAtTopChange, gridState)
    val siteShortNames = remember(uiState.allSites) {
        uiState.allSites.associate { it.id to it.shortName }
    }
    val (emptyBuckets, primaryBuckets) = remember(uiState.crossSiteBuckets) {
        uiState.crossSiteBuckets.partition { it.status == CrossSiteStatus.EMPTY }
    }
    val totalBuckets = uiState.crossSiteBuckets.size
    val completedBuckets = uiState.crossSiteCompletedCount.coerceIn(0, totalBuckets)

    Column(modifier = Modifier.fillMaxSize()) {
        if (uiState.isCrossSiteSearching && totalBuckets > 0) {
            RavenLinearProgress(
                progress = { (completedBuckets.toFloat() / totalBuckets.toFloat()).coerceIn(0.08f, 1f) },
                color = colors.crimson,
                trackColor = colors.surface2,
                height = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cross_site_progress_bar"),
            )
        }
        // Per-site live status / retry / load-more pills (collapses with search header on scroll down)
        CrossSiteStatusBar(
            uiState, navigator, statusBarVisible, statusBarEnter, statusBarExit,
            onToggleFilterSite, onRetrySite, onLoadMoreSite, emptyBuckets, primaryBuckets,
            completedBuckets, totalBuckets, showEmptyBuckets,
        )
        if (uiState.showLimitedTagBlockNotice && !crossTagNoticeDismissed) {
            LimitedTagBlockNoticeBanner(
                onDismiss = { crossTagNoticeDismissed = true },
            )
        }

        CrossSiteResultStage(
            uiState, pluginResolver, navigator, onLoadMoreSite, onRetryAll, onItemLongClick,
            gridState, aspectRatioCache, siteShortNames, completedBuckets, totalBuckets,
        )
    }
}
