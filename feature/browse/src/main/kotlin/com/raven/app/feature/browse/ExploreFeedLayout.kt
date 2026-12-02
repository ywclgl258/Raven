package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenPullToRefreshBox
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun ExploreFeedLayout(
    filters: ExploreFilterActions,
    feed: ExploreFeedActions,
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    actionMessage: BrowseActionMessage?,
    onDismissActionMessage: (Long) -> Unit,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    overlays: ExploreOverlays,
    activeSite: SiteDescriptor?,
    exploreStage: String,
    motionReduced: Boolean,
    reduceTransparency: Boolean,
    showLimitedNotice: Boolean,
    hasActiveSummary: Boolean,
    onDismissLimited: () -> Unit,
    scroll: ExploreFeedScroll,
    chrome: ExploreFeedChromeState,
    filterLabels: ExploreFilterLabels,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("browse_explore_screen"),
    ) {
        if (actionMessage != null) {
            BrowseActionMessageBanner(
                message = actionMessage,
                onDismiss = onDismissActionMessage,
            )
        }

        if (showLimitedNotice) {
            LimitedTagBlockNoticeBanner(
                onDismiss = onDismissLimited,
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            RavenPullToRefreshBox(
                isRefreshing = uiState.isRefreshing,
                onRefresh = feed.onRefresh,
                applyStatusBarsPadding = false,
                indicatorTopPadding = chrome.topChromeReservedHeightDp,
                modifier = Modifier.fillMaxSize(),
            ) {
                ExploreFeedStage(
                    filters, feed, uiState, navigator, overlays, activeSite, exploreStage, scroll, chrome,
                )
                BrowseRefreshFeedback(
                    errorMessage = uiState.errorMessage.takeUnless { uiState.items.isEmpty() || uiState.authGateRequired },
                    onRetry = feed.onRefresh,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }

            ExploreFeedChrome(
                filters, feed, uiState, navigator, safeCoverMode, onToggleSafeCoverMode, overlays,
                activeSite, motionReduced, reduceTransparency, hasActiveSummary, scroll, chrome,
                filterLabels,
            )
        }
    }
}
