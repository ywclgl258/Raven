package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.displayLabel
import com.raven.app.core.designsystem.component.ravenHorizontalEdgeFade
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteDescriptor

private fun LazyListScope.categoryAndSortChips(
    uiState: ExploreUiState,
    overlays: ExploreOverlays,
) {
    if (uiState.availableSections.isNotEmpty()) {
        item(key = "filter_category") {
            val sectionLabel = uiState.selectedSectionSpec?.channelLabel
                ?: uiState.requestedSectionSpec?.channelLabel
                ?: "分类"
            RavenFilterChip(
                label = sectionLabel,
                selected = uiState.selectedSectionSpec != null,
                leadingIcon = RavenIcons.Outlined.Category,
                onClick = { overlays.activeSheet = ExploreSheetKind.CATEGORY },
                modifier = Modifier.testTag("explore_category_chip"),
            )
        }
    }

    if (uiState.availableSorts.size > 1) {
        item(key = "filter_sort") {
            val sortSelected = uiState.filter.sort != FeedSort.DEFAULT
            val sortLabel = if (sortSelected) {
                uiState.filter.sort.displayLabel(uiState.effectiveMediaKind)
            } else {
                "排序"
            }
            RavenFilterChip(
                label = sortLabel,
                selected = sortSelected,
                leadingIcon = RavenIcons.AutoMirrored.Sort,
                onClick = { overlays.activeSheet = ExploreSheetKind.SORT },
                modifier = Modifier.testTag("explore_sort_chip"),
            )
        }
    }
}

private fun LazyListScope.advancedFilterChips(
    uiState: ExploreUiState,
    overlays: ExploreOverlays,
    filterLabels: ExploreFilterLabels,
) {
    if (!uiState.accountFiltersLocked && uiState.supportsAdvancedFilters) {
        item(key = "filter_advanced") {
            RavenFilterChip(
                label = filterLabels.advancedChipLabel,
                selected = filterLabels.advancedFilterCount > 0,
                leadingIcon = RavenIcons.Outlined.Tune,
                onClick = { overlays.activeSheet = ExploreSheetKind.ADVANCED },
                modifier = Modifier.testTag("explore_advanced_chip"),
            )
        }
    }

    if (!uiState.accountFiltersLocked) item(key = "filter_date") {
        RavenFilterChip(
            label = filterLabels.dateChipLabel,
            selected = filterLabels.hasDateFilter,
            leadingIcon = RavenIcons.Outlined.DateRange,
            onClick = { overlays.activeSheet = ExploreSheetKind.DATE },
            modifier = Modifier.testTag("explore_date_chip"),
        )
    }

    if (uiState.supportsLanguageFilter) {
        item(key = "filter_language") {
            val langSelected = uiState.filter.language != ComicLanguage.ALL
            RavenFilterChip(
                label = if (langSelected) uiState.filter.language.displayLabel() else "语言",
                selected = langSelected,
                leadingIcon = RavenIcons.Outlined.Translate,
                onClick = { overlays.activeSheet = ExploreSheetKind.LANGUAGE },
                modifier = Modifier.testTag("explore_language_chip"),
            )
        }
    }
}

private fun LazyListScope.directoryChip(
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    overlays: ExploreOverlays,
    activeSite: SiteDescriptor?,
) {
    if (activeSite == null) return
    if (uiState.directorySections.isNotEmpty()) {
        item(key = "filter_directory") {
            RavenFilterChip(
                label = "目录索引",
                selected = false,
                leadingIcon = RavenIcons.Outlined.FolderOpen,
                onClick = {
                    if (uiState.directorySections.size == 1) {
                        navigator.openSiteDirectory(
                            siteId = activeSite.id,
                            section = uiState.directorySections.first().id,
                        )
                    } else {
                        overlays.activeSheet = ExploreSheetKind.DIRECTORY
                    }
                },
                modifier = Modifier.testTag("explore_directory_chip"),
            )
        }
    }
}

@Composable
internal fun ExploreFilterChips(
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    overlays: ExploreOverlays,
    activeSite: SiteDescriptor?,
    scroll: ExploreFeedScroll,
    chrome: ExploreFeedChromeState,
    filterLabels: ExploreFilterLabels,
) {
    LazyRow(
        state = scroll.filterListState,
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { size ->
                if (size.height > 0) {
                    chrome.measuredFilterRowHeightPx.intValue = size.height
                }
            }
            .ravenHorizontalEdgeFade(listState = scroll.filterListState)
            .padding(vertical = 2.dp)
            .testTag("explore_filter_bar"),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        categoryAndSortChips(uiState, overlays)
        advancedFilterChips(uiState, overlays, filterLabels)
        directoryChip(uiState, navigator, overlays, activeSite)
        if (activeSite != null) item(key = "channels") {
            RavenFilterChip(label = "全部频道", selected = false, onClick = { navigator.openSiteFunctions(activeSite.id) })
        }
    }
}
