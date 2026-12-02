package com.raven.app.feature.browse

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.designsystem.component.computeScrollChromeFraction
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
internal fun ExploreDiscoveryFeed(
    filters: ExploreFilterActions,
    feed: ExploreFeedActions,
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    actionMessage: BrowseActionMessage?,
    onDismissActionMessage: (Long) -> Unit,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    dismissedLimitedNotice: Boolean,
    overlays: ExploreOverlays,
    activeSite: SiteDescriptor?,
    onDismissLimited: () -> Unit,
    filterLabels: ExploreFilterLabels,
) {
    val density = LocalDensity.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val exploreStage = uiState.feedStage()
    val scrollResetKey = activeSite?.id to uiState.filter
    val videoGridState = key(scrollResetKey) { rememberLazyGridState() }
    val galleryGridState = key(scrollResetKey) { rememberLazyStaggeredGridState() }
    val filterListState = rememberLazyListState()
    val summaryListState = rememberLazyListState()

    val topBarScrollFractionState = rememberExploreScrollFraction(exploreStage, videoGridState, galleryGridState)
    val topBarScrollFractionProvider: () -> Float = remember(topBarScrollFractionState) {
        { topBarScrollFractionState.value }
    }

    val filterBarVisible = rememberExploreFilterBarVisible(uiState, activeSite, exploreStage, videoGridState, galleryGridState)

    val showLimitedNotice = activeSite != null && uiState.showLimitedTagBlockNotice && !dismissedLimitedNotice
    val hasActiveSummary = uiState.activeFilterSummary.isNotEmpty()
    val measuredTopBarHeightPx = remember(density) { mutableIntStateOf(0) }
    val measuredFilterRowHeightPx = remember(activeSite != null, density) { mutableIntStateOf(0) }
    val measuredSummaryRowHeightPx = remember(density) { mutableIntStateOf(0) }
    fun measuredHeight(px: Int, fallback: Dp) = if (px > 0) with(density) { px.toDp() } else fallback
    val topBarHeightDp = measuredHeight(measuredTopBarHeightPx.intValue, 60.dp)
    val filterRowHeightDp = measuredHeight(measuredFilterRowHeightPx.intValue, 44.dp)
    val summaryRowHeightDp = measuredHeight(measuredSummaryRowHeightPx.intValue, 40.dp)
    val filterBarReservedHeightDp = if (activeSite == null) {
        0.dp
    } else {
        filterRowHeightDp + (if (hasActiveSummary) summaryRowHeightDp else 0.dp) + 1.dp
    }
    val topChromeReservedHeightDp = topBarHeightDp + filterBarReservedHeightDp

    val scroll = ExploreFeedScroll(
        scrollResetKey, videoGridState, galleryGridState, filterListState, summaryListState,
    )
    val chrome = ExploreFeedChromeState(
        topBarScrollFractionProvider, filterBarVisible, measuredTopBarHeightPx,
        measuredFilterRowHeightPx, measuredSummaryRowHeightPx, topChromeReservedHeightDp,
    )
    ExploreFeedLayout(
        filters, feed, uiState, navigator, actionMessage, onDismissActionMessage,
        safeCoverMode, onToggleSafeCoverMode, overlays, activeSite, exploreStage,
        motionReduced, reduceTransparency, showLimitedNotice, hasActiveSummary,
        onDismissLimited, scroll, chrome, filterLabels,
    )
}

@Composable
internal fun rememberExploreFilterBarVisible(
    uiState: ExploreUiState,
    activeSite: SiteDescriptor?,
    exploreStage: String,
    videoGridState: LazyGridState,
    galleryGridState: LazyStaggeredGridState,
): Boolean {
    var filterBarVisible by remember(activeSite?.id, uiState.filter) { mutableStateOf(true) }
    LaunchedEffect(exploreStage, videoGridState, galleryGridState, activeSite?.id, uiState.filter) {
        if (exploreStage != "video" && exploreStage != "gallery") {
            filterBarVisible = true
            return@LaunchedEffect
        }
        var previousIndex = 0
        var previousOffset = 0
        snapshotFlow {
            if (exploreStage == "video") {
                videoGridState.firstVisibleItemIndex to videoGridState.firstVisibleItemScrollOffset
            } else {
                galleryGridState.firstVisibleItemIndex to galleryGridState.firstVisibleItemScrollOffset
            }
        }
            .distinctUntilChanged()
            .collect { (index, offset) ->
                if (index == 0 && offset < 24) {
                    filterBarVisible = true
                } else {
                    val scrollingDown = index > previousIndex ||
                        (index == previousIndex && offset > previousOffset + 18)
                    val scrollingUp = index < previousIndex ||
                        (index == previousIndex && offset < previousOffset - 18)
                    if (scrollingDown) filterBarVisible = false
                    else if (scrollingUp) filterBarVisible = true
                }
                previousIndex = index
                previousOffset = offset
            }
    }
    return filterBarVisible
}

@Composable
internal fun rememberExploreScrollFraction(
    exploreStage: String,
    videoGridState: LazyGridState,
    galleryGridState: LazyStaggeredGridState,
): androidx.compose.runtime.State<Float> {
    val density = LocalDensity.current
    val scrollThresholdPx = with(density) { 56.dp.toPx() }
    return remember(
        videoGridState,
        galleryGridState,
        exploreStage,
        scrollThresholdPx,
    ) {
        derivedStateOf {
            when (exploreStage) {
                "video" -> computeScrollChromeFraction(
                    firstVisibleItemIndex = videoGridState.firstVisibleItemIndex,
                    firstVisibleItemScrollOffset = videoGridState.firstVisibleItemScrollOffset,
                    thresholdPx = scrollThresholdPx,
                )
                "gallery" -> computeScrollChromeFraction(
                    firstVisibleItemIndex = galleryGridState.firstVisibleItemIndex,
                    firstVisibleItemScrollOffset = galleryGridState.firstVisibleItemScrollOffset,
                    thresholdPx = scrollThresholdPx,
                )
                else -> 0f
            }
        }
    }
}

internal class ExploreFeedScroll(
    val scrollResetKey: Pair<SiteId?, ExploreFilterState>,
    val videoGridState: LazyGridState,
    val galleryGridState: LazyStaggeredGridState,
    val filterListState: LazyListState,
    val summaryListState: LazyListState,
)

internal class ExploreFeedChromeState(
    val topBarScrollFraction: () -> Float,
    val filterBarVisible: Boolean,
    val measuredTopBarHeightPx: MutableIntState,
    val measuredFilterRowHeightPx: MutableIntState,
    val measuredSummaryRowHeightPx: MutableIntState,
    val topChromeReservedHeightDp: Dp,
)

internal class ExploreFilterLabels(
    val advancedFilterCount: Int,
    val hasDateFilter: Boolean,
    val dateChipLabel: String,
)

internal fun ExploreUiState.exploreFilterLabels(): ExploreFilterLabels {
    val advanced = filter.advancedFilters
    return ExploreFilterLabels(
        advancedFilterCount = advanced.activeFilterCount(if (supportsLanguageFilter) ComicLanguage.ALL else filter.language),
        hasDateFilter = advanced.hasDateFilter,
        dateChipLabel = advanced.dateChipLabel,
    )
}
