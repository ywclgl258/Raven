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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.ExploreFilterState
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
    overlays: ExploreOverlays,
    activeSite: SiteDescriptor?,
    filterLabels: ExploreFilterLabels,
) = SiteFeedSessionScope(uiState.privateFeedEpoch) {
    val density = LocalDensity.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val exploreStage = uiState.feedStage()
    val scrollResetKey = activeSite?.id to uiState.filter
    val videoGridState = key(scrollResetKey) { rememberLazyGridState() }
    val galleryGridState = key(scrollResetKey) { rememberLazyStaggeredGridState() }
    val filterListState = key(activeSite?.id) { rememberLazyListState() }
    val summaryListState = key(activeSite?.id) { rememberLazyListState() }

    val filterBarVisible = rememberExploreFilterBarVisible(uiState, activeSite, exploreStage, videoGridState, galleryGridState)

    // The grid must restore with the same insets even when the collapsed filters are not measured.
    val measuredFilterRowHeightPx = rememberSaveable(density.density, density.fontScale) { mutableIntStateOf(0) }
    val measuredSummaryRowHeightPx = rememberSaveable(density.density, density.fontScale) { mutableIntStateOf(0) }
    fun measuredHeight(px: Int, fallback: Dp) = if (px > 0) with(density) { px.toDp() } else fallback
    val filterRowHeightDp = measuredHeight(measuredFilterRowHeightPx.intValue, 52.dp)
    val summaryRowHeightDp = measuredHeight(measuredSummaryRowHeightPx.intValue, 56.dp)
    val hasActiveSummary = uiState.activeFilterSummary.isNotEmpty()
    val filterBarReservedHeightDp = if (activeSite == null) {
        0.dp
    } else {
        filterRowHeightDp + (if (hasActiveSummary) summaryRowHeightDp else 0.dp) + 1.dp
    }

    val scroll = ExploreFeedScroll(
        scrollResetKey, videoGridState, galleryGridState, filterListState, summaryListState,
    )
    val chrome = ExploreFeedChromeState(
        filterBarVisible,
        measuredFilterRowHeightPx, measuredSummaryRowHeightPx, filterBarReservedHeightDp,
    )
    ExploreFeedLayout(
        filters, feed, uiState, navigator, actionMessage, onDismissActionMessage,
        overlays, activeSite, exploreStage,
        motionReduced, reduceTransparency, scroll, chrome, filterLabels,
    )
}

@Composable
internal fun rememberExploreFilterBarVisible(
    uiState: ExploreUiState,
    activeSite: SiteDescriptor?,
    exploreStage: ExploreStage,
    videoGridState: LazyGridState,
    galleryGridState: LazyStaggeredGridState,
): Boolean {
    var filterBarVisible by rememberSaveable(activeSite?.id, uiState.filter) { mutableStateOf(true) }
    LaunchedEffect(exploreStage, videoGridState, galleryGridState, activeSite?.id, uiState.filter) {
        if (exploreStage != ExploreStage.Video && exploreStage != ExploreStage.Gallery) {
            filterBarVisible = true
            return@LaunchedEffect
        }
        var previousIndex = 0
        var previousOffset = 0
        snapshotFlow {
            if (exploreStage == ExploreStage.Video) {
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

internal class ExploreFeedScroll(
    val scrollResetKey: Pair<SiteId?, ExploreFilterState>,
    val videoGridState: LazyGridState,
    val galleryGridState: LazyStaggeredGridState,
    val filterListState: LazyListState,
    val summaryListState: LazyListState,
)

internal class ExploreFeedChromeState(
    val filterBarVisible: Boolean,
    // The grid must restore with the same insets even when the collapsed filters are not measured.
    val measuredFilterRowHeightPx: MutableIntState,
    val measuredSummaryRowHeightPx: MutableIntState,
    val topChromeReservedHeightDp: Dp,
)

internal class ExploreFilterLabels(
    val advancedFilterCount: Int,
    val hasDateFilter: Boolean,
    val dateChipLabel: String,
) {
    val advancedChipLabel: String get() = if (advancedFilterCount > 0) "高级 · $advancedFilterCount" else "高级"
}

internal fun ExploreUiState.exploreFilterLabels(): ExploreFilterLabels {
    val advanced = filter.advancedFilters
    return ExploreFilterLabels(
        advancedFilterCount = advanced.activeFilterCount(if (supportsLanguageFilter) filter.language else ComicLanguage.ALL),
        hasDateFilter = advanced.hasDateFilter,
        dateChipLabel = advanced.dateChipLabel,
    )
}
