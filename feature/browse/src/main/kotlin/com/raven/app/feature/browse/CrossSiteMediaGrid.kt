package com.raven.app.feature.browse

import androidx.compose.foundation.layout.ColumnScope
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.flow.filter

internal fun LazyStaggeredGridScope.crossSiteMediaCards(
    uiState: SearchUiState,
    navigator: BrowseNavigator,
    onItemLongClick: (MediaItem) -> Unit,
    aspectRatioCache: MutableMap<String, Float>,
    siteShortNames: Map<SiteId, String>,
) {
    mixedKindCards(
        items = uiState.crossSiteMediaItems,
        keyPrefix = "cross_",
        onItemClick = { navigator.openMedia(it) },
        onItemLongClick = onItemLongClick,
        videoProgress = { uiState.watchProgressMap[it.compositeKey] },
        galleryProgress = { uiState.readingProgressMap[it.compositeKey] },
        badgeText = { siteShortNames[it.siteId] ?: it.siteId.value },
        aspectRatioCache = aspectRatioCache,
    )
}

@Composable
internal fun ColumnScope.CrossSiteMediaGrid(
    uiState: SearchUiState,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
    onLoadMoreSite: (SiteId) -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    gridState: LazyStaggeredGridState,
    aspectRatioCache: MutableMap<String, Float>,
    siteShortNames: Map<SiteId, String>,
) {
    BoxWithConstraints(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
    ) {
        val columns = computeGalleryGridColumns(maxWidth.value.toInt())
        RavenReselectScrollEffect(gridState)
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
            modifier = Modifier
                .fillMaxSize()
                .testTag("cross_site_results_grid"),
        ) {
            crossSiteMediaCards(
                uiState, navigator, onItemLongClick, aspectRatioCache, siteShortNames,
            )

            directoryResultItems(uiState, pluginResolver, navigator)

            val footerBuckets = uiState.crossSiteBuckets.filter {
                (uiState.crossSiteFilterSiteId == null || it.site.id == uiState.crossSiteFilterSiteId) &&
                    (it.hasMore || it.isLoadingMore)
            }
            if (footerBuckets.isNotEmpty()) {
                item(
                    key = "cross_pagination_footer",
                    span = StaggeredGridItemSpan.FullLine,
                    contentType = "footer",
                ) {
                    CrossSitePaginationFooter(
                        buckets = footerBuckets,
                        onLoadMoreSite = onLoadMoreSite,
                    )
                }
            }
        }
        RavenScrollToTopButton(
            staggeredGridState = gridState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 96.dp),
        )
    }
}
