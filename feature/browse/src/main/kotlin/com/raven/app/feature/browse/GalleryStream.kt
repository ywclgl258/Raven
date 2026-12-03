package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenPullToRefreshBox
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun GalleryStream(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    gridState: LazyStaggeredGridState,
    showSiteSwitchCard: Boolean,
    galleryStage: HomeStreamStage,
    aspectRatioCache: MutableMap<String, Float>,
    chrome: GalleryChromeState,
    onRestore: (BrowsePosition, Int) -> Unit,
    sections: List<FeedSection>,
) {
    RavenPullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        onRefresh = actions.onRefresh,
        applyStatusBarsPadding = false,
        indicatorTopPadding = chrome.reservedHeight,
        modifier = Modifier.fillMaxSize(),
    ) {
        RavenContentCrossfade(
            targetState = galleryStage,
            modifier = Modifier.fillMaxSize(),
            label = "galleryHomeStageCrossfade",
        ) { stage ->
            HomeChannelStage(stage, uiState, activeSite, navigator, actions.onRefresh, Modifier.padding(top = chrome.reservedHeight)) {
                GalleryFeedGrid(
                    actions, uiState, activeSite.id, navigator, gridState, showSiteSwitchCard,
                    aspectRatioCache, chrome, onRestore, sections,
                )
            }
        }
        BrowseRefreshFeedback(
            errorMessage = uiState.errorMessage.takeUnless { uiState.primaryItems.isEmpty() || uiState.authGateRequired },
            onRetry = actions.onRefresh,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
internal fun BrowseFeedStateFrame(top: Dp, content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().padding(top = top)) { content() }
}
