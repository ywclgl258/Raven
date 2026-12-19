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
import com.raven.app.core.designsystem.component.RavenTopBannerItem
import com.raven.app.core.designsystem.component.RavenTopBannerSlot
import com.raven.app.core.designsystem.theme.RavenSpacing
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
        key = { it.browseKey },
        contentType = { "gallery_card" },
    ) { item ->
        RavenGalleryCard(
            item = item,
            onClick = { navigator.openMedia(item) },
            onLongClick = { actions.onItemLongClick(item) },
            aspectRatioOverride = aspectRatioCache[item.browseKey],
            onAspectRatioResolved = { ratio ->
                recordBoundedAspectRatio(aspectRatioCache, item.browseKey, ratio)
            },
            progressFraction = uiState.galleryProgress(item),
            badgeText = item.galleryBadge,
        )
    }

    item(
        key = "gallery_pagination_footer",
        span = StaggeredGridItemSpan.FullLine,
        contentType = "footer",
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
                start = GalleryGridInset,
                end = GalleryGridInset,
                top = chrome.reservedHeight + 10.dp,
                bottom = RavenSpacing.PageBottom + 72.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
            verticalItemSpacing = RavenSpacing.GridRow,
            modifier = Modifier
                .fillMaxSize()
                .testTag("gallery_masonry_grid"),
        ) {
            galleryTopBanner(actions, uiState, showSiteSwitchCard, onRestore)
            if (uiState.featuredSections.isNotEmpty()) {
                galleryShelf(key = "home_site_channels", contentType = "site_channels") {
                    HomeChannelShortcuts(siteId, uiState, navigator)
                }
            }
            if (uiState.isAudioHome) {
                continueListeningShelf(actions, uiState, navigator)
            } else {
                resumeReadingCard(uiState, navigator)
                continueReadingShelf(actions, uiState, navigator)
            }

            gallerySectionShelves(sections, uiState, actions, navigator)

            galleryFeedCards(actions, uiState, navigator, aspectRatioCache)
        }

        RavenScrollToTopButton(
            staggeredGridState = gridState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 96.dp),
        )
    }
}

internal fun LazyStaggeredGridScope.galleryTopBanner(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    showSiteSwitchCard: Boolean,
    onRestore: (BrowsePosition, Int) -> Unit,
) {
    val candidates = buildList {
        uiState.restoredPosition?.let { restoredPos ->
            add(
                RavenTopBannerItem(key = "gallery_restored_anchor", priority = 0) {
                    RestoredAnchorBanner(
                        throughPage = restoredPos.throughPage,
                        onJump = { onRestore(restoredPos, 1) },
                        onDismiss = actions.onDismissRestoredPosition,
                    )
                },
            )
        }
        if (showSiteSwitchCard) {
            add(
                RavenTopBannerItem(key = "gallery_site_switch_tutorial", priority = 1) {
                    SiteSwitchTutorialCard(
                        siteCount = uiState.allSites.size,
                        onOpenSwitcher = actions.onOpenSiteSwitcher,
                        onDismiss = actions.onDismissTutorial,
                    )
                },
            )
        }
    }
    if (candidates.isNotEmpty()) {
        item(
            key = "gallery_top_banner",
            span = StaggeredGridItemSpan.FullLine,
            contentType = "banner",
        ) {
            RavenTopBannerSlot(items = candidates)
        }
    }
    if (uiState.showHomeInlineGuide) {
        item(
            key = "gallery_home_inline_tutorial",
            span = StaggeredGridItemSpan.FullLine,
            contentType = "tutorial",
        ) {
            HomeTutorial(uiState, actions)
        }
    }
}
