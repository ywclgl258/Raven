package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSiteSwitcherPill
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun ExploreToolbar(
    filters: ExploreFilterActions,
    feed: ExploreFeedActions,
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    overlays: ExploreOverlays,
    activeSite: SiteDescriptor?,
    chrome: ExploreFeedChromeState,
) {
    val colors = LocalRavenColors.current
    val showBottomHairline by remember(activeSite, chrome.filterBarVisible, chrome.topBarScrollFraction) {
        derivedStateOf {
            (activeSite == null || !chrome.filterBarVisible) && chrome.topBarScrollFraction() > 0.08f
        }
    }
    RavenTopBar(
        frostedFractionProvider = chrome.topBarScrollFraction,
        showBottomHairline = showBottomHairline,
        applyStatusBarsPadding = false,
        titleContent = {
            if (activeSite != null) {
                Box(modifier = Modifier.testTag("site_switcher_pill")) {
                    RavenSiteSwitcherPill(
                        site = activeSite,
                        onClick = { overlays.showSiteSwitcher = true },
                    )
                }
            }
        },
        actions = {
            if (onToggleSafeCoverMode != null) {
                BossKeyTopBarButton(
                    safeCoverMode = safeCoverMode,
                    onToggle = onToggleSafeCoverMode,
                )
            }
            if (activeSite != null) AllSiteChannelsButton(activeSite.id, navigator)
            RavenIconButton(
                onClick = feed.onRefresh,
                modifier = Modifier.testTag("explore_refresh_button"),
                contentDescription = "刷新",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.Refresh,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
            RavenIconButton(
                onClick = filters.onClearFilters,
                enabled = uiState.hasActiveFilter,
                modifier = Modifier.testTag("explore_reset_filters_button"),
                contentDescription = "重置筛选",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.RestartAlt,
                    contentDescription = null,
                    tint = if (uiState.hasActiveFilter) colors.inkPrimary else colors.inkTertiary,
                    modifier = Modifier.size(22.dp),
                )
            }
        },
        modifier = Modifier.onSizeChanged { size ->
            if (size.height > 0) {
                chrome.measuredTopBarHeightPx.intValue = size.height
            }
        },
    )
}

@Composable
internal fun BoxScope.ExploreFeedChrome(
    filters: ExploreFilterActions,
    feed: ExploreFeedActions,
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    overlays: ExploreOverlays,
    activeSite: SiteDescriptor?,
    motionReduced: Boolean,
    reduceTransparency: Boolean,
    hasActiveSummary: Boolean,
    scroll: ExploreFeedScroll,
    chrome: ExploreFeedChromeState,
    filterLabels: ExploreFilterLabels,
) {
    // Floating frosted top bar + scroll-collapsible filter chrome
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .align(Alignment.TopCenter),
    ) {
        ExploreToolbar(
            filters, feed, uiState, navigator, safeCoverMode, onToggleSafeCoverMode, overlays, activeSite,
            chrome,
        )

        if (activeSite != null) {
            ExploreFilterBar(
                filters, uiState, navigator, overlays, activeSite, motionReduced, reduceTransparency,
                hasActiveSummary, scroll, chrome, filterLabels,
            )
        }
    }
}
