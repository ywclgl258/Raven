package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun SingleSiteSearchFilters(
    queryActions: SearchQueryActions,
    uiState: SearchUiState,
    overlays: SearchOverlays,
    activeSite: SiteDescriptor?,
    isCustomSort: Boolean,
    hasDateFilter: Boolean,
    dateChipLabel: String,
    controlsVisible: MutableState<Boolean>,
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .testTag("search_single_controls_row"),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "search_sort_chip") {
            RavenFilterChip(
                label = "排序：${uiState.sort.displayLabel(activeSite?.primaryKind)}",
                selected = isCustomSort,
                leadingIcon = RavenIcons.AutoMirrored.Sort,
                onClick = { overlays.open(SearchOverlay.Sort) },
                modifier = Modifier.testTag("search_sort_chip"),
            )
        }
        item(key = "search_date_chip") {
            RavenFilterChip(
                label = dateChipLabel,
                selected = hasDateFilter,
                leadingIcon = RavenIcons.Outlined.DateRange,
                onClick = { overlays.open(SearchOverlay.DateRange) },
                modifier = Modifier.testTag("search_date_chip"),
            )
        }
        item(key = "search_exclude_syntax_chip") {
            RavenFilterChip(
                label = "-排除",
                selected = false,
                leadingIcon = RavenIcons.Outlined.RemoveCircleOutline,
                onClick = {
                    controlsVisible.value = true
                    queryActions.onQueryChange(appendExcludeTagToken(uiState.query))
                },
                modifier = Modifier.testTag("search_exclude_syntax_chip"),
            )
        }
        if (uiState.supportedScopes.size > 1) {
            items(uiState.supportedScopes, key = { "scope_${it.name}" }) { scope ->
                RavenFilterChip(
                    label = scope.displayLabel(),
                    selected = uiState.scope == scope,
                    onClick = { queryActions.onSelectScope(scope) },
                    modifier = Modifier.testTag("search_scope_${scope.name.lowercase()}"),
                )
            }
        }
    }
}

@Composable
internal fun SearchModeFilters(
    queryActions: SearchQueryActions,
    sites: SearchSiteActions,
    uiState: SearchUiState,
    overlays: SearchOverlays,
    activeSite: SiteDescriptor?,
    isCustomSort: Boolean,
    hasDateFilter: Boolean,
    dateChipLabel: String,
    controlsVisible: MutableState<Boolean>,
) {
    when (uiState.mode) {
        SearchMode.SINGLE_SITE -> {
            SingleSiteSearchFilters(
                queryActions, uiState, overlays, activeSite, isCustomSort, hasDateFilter,
                dateChipLabel, controlsVisible,
            )
        }
        SearchMode.CROSS_SITE -> {
            CrossSiteSourceSelectorBar(
                sort = uiState.sort,
                isCustomSort = isCustomSort,
                dateChipLabel = dateChipLabel,
                hasDateFilter = hasDateFilter,
                onOpenSortSheet = { overlays.open(SearchOverlay.Sort) },
                onOpenDateRangeSheet = { overlays.open(SearchOverlay.DateRange) },
                searchableSites = uiState.searchableSites,
                selectedSiteIds = uiState.selectedCrossSiteIds,
                onSelectAll = sites.onSelectAllCrossSites,
                onOpenSourceSheet = { overlays.open(SearchOverlay.Sources) },
                onToggleKind = sites.onToggleCrossSitesByKind,
                onInsertExcludeSyntax = {
                    controlsVisible.value = true
                    queryActions.onQueryChange(appendExcludeTagToken(uiState.query))
                },
            )
        }
    }
}
