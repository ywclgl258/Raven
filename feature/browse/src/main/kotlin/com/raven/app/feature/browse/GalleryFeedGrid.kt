package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.SiteId

internal fun LazyStaggeredGridScope.galleryFeedCards(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    navigator: BrowseNavigator,
    aspectRatioCache: MutableMap<String, Float>,
) {
    items(
        items = uiState.primaryItems,
        key = { it.compositeKey },
    ) { item ->
        RavenGalleryCard(
            item = item,
            onClick = { navigator.openMedia(item) },
            onLongClick = { actions.onItemLongClick(item) },
            aspectRatioOverride = aspectRatioCache[item.compositeKey],
            onAspectRatioResolved = { ratio ->
                recordBoundedAspectRatio(aspectRatioCache, item.compositeKey, ratio)
            },
            progressFraction = uiState.galleryProgress(item),
            badgeText = item.language?.takeIf { it.isNotBlank() }
                ?: item.extra["badge"]?.takeIf { it.isNotBlank() },
        )
    }

    item(
        key = "gallery_pagination_footer",
        span = StaggeredGridItemSpan.FullLine,
    ) {
        BrowsePaginationFooter(
            isLoadingMore = uiState.isLoadingMore,
            errorMessage = uiState.paginationErrorMessage,
            hasMore = uiState.hasMore,
            onRetry = actions.onLoadNextPage,
        )
    }
}

@Composable
internal fun GalleryFeedGrid(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    siteId: SiteId,
    navigator: BrowseNavigator,
    gridState: LazyStaggeredGridState,
    showSiteSwitchCard: Boolean,
    aspectRatioCache: MutableMap<String, Float>,
    chrome: GalleryChromeState,
    onRestore: (BrowsePosition, Int) -> Unit,
    sections: List<FeedSection>,
) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val columns = computeGalleryGridColumns(maxWidth.value.toInt())

            LazyVerticalStaggeredGrid(
                state = gridState,
                columns = StaggeredGridCells.Fixed(columns),
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = chrome.reservedHeight + 10.dp,
                    bottom = 28.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalItemSpacing = 12.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("gallery_masonry_grid"),
            ) {
                galleryNotices(actions, uiState, showSiteSwitchCard)
                if (uiState.featuredSections.isNotEmpty()) {
                    item(key = "home_site_channels", contentType = "site_channels", span = StaggeredGridItemSpan.FullLine) {
                        HomeChannelShortcuts(siteId, uiState.featuredSections, navigator)
                    }
                }
                resumeReadingCard(uiState, navigator)

                continueReadingShelf(actions, uiState, navigator)

                galleryRestoreBanner(actions, uiState, onRestore)

                gallerySectionShelves(sections, uiState, actions, navigator)

                galleryFeedCards(actions, uiState, navigator, aspectRatioCache)
            }

            RavenScrollToTopButton(
                staggeredGridState = gridState,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 18.dp, bottom = 22.dp),
            )
    }
}

internal fun LazyStaggeredGridScope.galleryNotices(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    showSiteSwitchCard: Boolean,
) {
    if (showSiteSwitchCard) {
        item(
            key = "gallery_site_switch_tutorial",
            span = StaggeredGridItemSpan.FullLine,
        ) {
            SiteSwitchTutorialCard(
                siteCount = uiState.allSites.size,
                onOpenSwitcher = actions.onOpenSiteSwitcher,
                onDismiss = actions.onDismissTutorial,
            )
        }
    }
}

internal fun LazyStaggeredGridScope.galleryRestoreBanner(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    onRestore: (BrowsePosition, Int) -> Unit,
) {
    val restoredPos = uiState.restoredPosition
    if (restoredPos != null) {
        item(
            key = "gallery_restored_anchor",
            span = StaggeredGridItemSpan.FullLine,
        ) {
            RestoredAnchorBanner(
                throughPage = restoredPos.throughPage,
                onJump = { onRestore(restoredPos, 1) },
                onDismiss = actions.onDismissRestoredPosition,
            )
        }
    }
}
