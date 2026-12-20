package com.raven.app.feature.browse

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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
import com.raven.app.core.designsystem.theme.RavenEasedGradient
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
    val backdropBrush = if (reduceTransparency) {
        SolidColor(colors.canvas)
    } else {
        RavenEasedGradient.vertical(
            listOf(
                colors.canvas.copy(alpha = 0.68f),
                colors.canvas.copy(alpha = 0.44f),
                colors.canvas.copy(alpha = 0.16f),
                Color.Transparent,
            ),
        )
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(backdropBrush),
    ) {
        // Single-row compact filter bar with dynamic horizontal edge fade
        ExploreFilterChips(
            uiState, navigator, overlays, activeSite, scroll, chrome, filterLabels,
        )

        ExploreAnimatedFilterSummary(filters, uiState, motionReduced, hasActiveSummary, scroll, chrome)

        if (reduceTransparency) {
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        }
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
    val (enter, exit) = browseSectionTransitions(motionReduced)
    AnimatedVisibility(
        visible = chrome.filterBarVisible,
        enter = enter,
        exit = exit,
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
                if (hasActiveSummary && size.height > 0) {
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
    val (enter, exit) = browseSectionTransitions(motionReduced)
    AnimatedVisibility(
        visible = uiState.activeFilterSummary.isNotEmpty(),
        enter = enter,
        exit = exit,
    ) {
        ExploreFilterSummary(filters, uiState, hasActiveSummary, scroll, chrome)
    }
}
