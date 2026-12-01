package com.raven.app.feature.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.component.ravenHorizontalEdgeFade
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun ExploreFilterRows(
    filters: ExploreFilterActions,
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    overlays: ExploreOverlays,
    activeSite: SiteDescriptor?,
    motionReduced: Boolean,
    reduceTransparency: Boolean,
    hasActiveSummary: Boolean,
    scroll: ExploreFeedScroll,
    chrome: ExploreFeedChromeState,
    filterLabels: ExploreFilterLabels,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (reduceTransparency) {
                    colors.canvas
                } else {
                    colors.canvas.copy(alpha = 0.96f)
                },
            ),
    ) {
        // Single-row compact filter bar with dynamic horizontal edge fade
        ExploreFilterChips(
            uiState, navigator, overlays, activeSite, scroll, chrome, filterLabels,
        )

        ExploreAnimatedFilterSummary(filters, uiState, motionReduced, hasActiveSummary, scroll, chrome)

        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
    }
}

@Composable
internal fun ExploreFilterBar(
    filters: ExploreFilterActions,
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    overlays: ExploreOverlays,
    activeSite: SiteDescriptor?,
    motionReduced: Boolean,
    reduceTransparency: Boolean,
    hasActiveSummary: Boolean,
    scroll: ExploreFeedScroll,
    chrome: ExploreFeedChromeState,
    filterLabels: ExploreFilterLabels,
) {
    AnimatedVisibility(
        visible = chrome.filterBarVisible,
        enter = if (motionReduced) {
            EnterTransition.None
        } else {
            expandVertically(
                animationSpec = tween(
                    durationMillis = RavenMotion.TAB_TRANSITION_DURATION_MS,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            ) + fadeIn(
                animationSpec = tween(
                    durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            )
        },
        exit = if (motionReduced) {
            ExitTransition.None
        } else {
            shrinkVertically(
                animationSpec = tween(
                    durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            ) + fadeOut(
                animationSpec = tween(
                    durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS - 30,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            )
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        ExploreFilterRows(
            filters, uiState, navigator, overlays, activeSite, motionReduced, reduceTransparency,
            hasActiveSummary, scroll, chrome, filterLabels,
        )
    }
}

@Composable
internal fun ExploreFilterSummary(
    filters: ExploreFilterActions,
    uiState: ExploreUiState,
    hasActiveSummary: Boolean,
    scroll: ExploreFeedScroll,
    chrome: ExploreFeedChromeState,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { size ->
                if (hasActiveSummary && size.height > chrome.measuredSummaryRowHeightPx.intValue) {
                    chrome.measuredSummaryRowHeightPx.intValue = size.height
                }
            }
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag("explore_active_filter_summary"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LazyRow(
            state = scroll.summaryListState,
            modifier = Modifier
                .weight(1f)
                .ravenHorizontalEdgeFade(listState = scroll.summaryListState),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(
                count = uiState.activeFilterSummary.size,
                key = { index -> "filter_${index}_${uiState.activeFilterSummary[index]}" },
            ) { index ->
                RavenStatusPill(
                    text = uiState.activeFilterSummary[index],
                    tone = RavenStatusTone.ACCENT,
                )
            }
        }

        RavenTextButton(
            text = "重置",
            onClick = filters.onClearFilters,
            modifier = Modifier.testTag("explore_clear_filters_button"),
            size = RavenButtonSize.Small,
            tone = RavenTextButtonTone.Neutral,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            leadingIcon = RavenIcons.Outlined.Close,
        )
    }
}

@Composable
internal fun ExploreAnimatedFilterSummary(
    filters: ExploreFilterActions,
    uiState: ExploreUiState,
    motionReduced: Boolean,
    hasActiveSummary: Boolean,
    scroll: ExploreFeedScroll,
    chrome: ExploreFeedChromeState,
) {
    AnimatedVisibility(
        visible = uiState.activeFilterSummary.isNotEmpty(),
        enter = if (motionReduced) {
            EnterTransition.None
        } else {
            expandVertically(tween(180, easing = RavenMotion.HarmonyDecelerationEasing)) +
                fadeIn(tween(140, easing = RavenMotion.HarmonyDecelerationEasing))
        },
        exit = if (motionReduced) {
            ExitTransition.None
        } else {
            shrinkVertically(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)) +
                fadeOut(tween(110, easing = RavenMotion.HarmonyDecelerationEasing))
        },
    ) {
        ExploreFilterSummary(filters, uiState, hasActiveSummary, scroll, chrome)
    }
}
