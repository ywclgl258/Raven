package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

internal fun LazyListScope.searchFilterItems(
    sort: FeedSort,
    isCustomSort: Boolean,
    dateChipLabel: String,
    hasDateFilter: Boolean,
    onOpenSortSheet: () -> Unit,
    onOpenDateRangeSheet: () -> Unit,
    mediaKind: MediaKind? = null,
) {
    item(key = "search_sort_chip", contentType = "search_filter") {
        RavenFilterChip(
            label = "排序：${sort.displayLabel(mediaKind)}",
            selected = isCustomSort,
            leadingIcon = RavenIcons.AutoMirrored.Sort,
            onClick = onOpenSortSheet,
            modifier = Modifier.testTag("search_sort_chip"),
        )
    }
    item(key = "search_date_chip", contentType = "search_filter") {
        RavenFilterChip(
            label = dateChipLabel,
            selected = hasDateFilter,
            leadingIcon = RavenIcons.Outlined.DateRange,
            onClick = onOpenDateRangeSheet,
            modifier = Modifier.testTag("search_date_chip"),
        )
    }
}

internal fun LazyListScope.sourceKindItems(
    onToggleKind: (MediaKind) -> Unit,
    selectedSet: Set<SiteId>,
    kindGroups: List<Pair<MediaKind, List<SiteDescriptor>>>,
) {
    items(kindGroups, key = { "cross_kind_${it.first.name}" }) { (kind, sites) ->
        val kindIds = remember(sites) { sites.map { it.id }.toSet() }
        val selectedCount = kindIds.count { it in selectedSet }
        RavenFilterChip(
            label = if (selectedCount == kindIds.size) {
                "${kind.displayLabel()} ${kindIds.size}"
            } else {
                "${kind.displayLabel()} $selectedCount/${kindIds.size}"
            },
            selected = selectedCount == kindIds.size,
            onClick = { onToggleKind(kind) },
            modifier = Modifier.testTag("cross_kind_chip_${kind.name.lowercase()}"),
        )
    }
}

@Composable
internal fun CrossSiteSourcesButton(selected: Int, available: Int, onClick: () -> Unit) {
    val selection = stringResource(R.string.browse_search_sources_selected, selected, available)
    RavenFilterChip(
        label = stringResource(R.string.browse_search_sources_count, selected),
        selected = selected != available,
        onClick = onClick,
        modifier = Modifier.testTag("cross_site_source_chip").semantics { stateDescription = selection },
    )
}

@Composable
internal fun CrossSiteSourceSelectorBar(
    sort: FeedSort,
    isCustomSort: Boolean,
    dateChipLabel: String,
    hasDateFilter: Boolean,
    onOpenSortSheet: () -> Unit,
    onOpenDateRangeSheet: () -> Unit,
    searchableSites: List<SiteDescriptor>,
    selectedSiteIds: List<SiteId>,
    onSelectAll: () -> Unit,
    onToggleKind: (MediaKind) -> Unit,
) {
    val selectedSet = remember(selectedSiteIds) { selectedSiteIds.toSet() }
    val allSelected = selectedSet.size == searchableSites.size
    val kindGroups = remember(searchableSites) {
        MediaKind.entries.mapNotNull { kind ->
            val sites = searchableSites.filter { it.primaryKind == kind }
            if (sites.isEmpty()) null else kind to sites
        }
    }
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .testTag("cross_site_source_selector"),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        searchFilterItems(
            sort, isCustomSort, dateChipLabel, hasDateFilter, onOpenSortSheet,
            onOpenDateRangeSheet,
        )
        item(key = "cross_select_all") {
            RavenFilterChip(
                label = "全部 (${searchableSites.size})",
                selected = allSelected,
                onClick = onSelectAll,
                modifier = Modifier.testTag("cross_site_select_all"),
            )
        }
        sourceKindItems(onToggleKind, selectedSet, kindGroups)
    }
}

@Composable
internal fun CrossSiteQuickKindRow(
    searchableSites: List<SiteDescriptor>,
    selectedSiteIds: List<SiteId>,
    onSelectAll: () -> Unit,
    onToggleKind: (MediaKind) -> Unit,
) {
    val selectedSet = remember(selectedSiteIds) { selectedSiteIds.toSet() }
    val allSelected = selectedSet.size == searchableSites.size
    val kindGroups = remember(searchableSites) {
        MediaKind.entries.mapNotNull { kind ->
            searchableSites.filter { it.primaryKind == kind }.takeIf { it.isNotEmpty() }?.let { kind to it }
        }
    }
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .testTag("cross_site_quick_kind_bar"),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "cross_quick_select_all") {
            RavenFilterChip(
                label = "全部 (${searchableSites.size})",
                selected = allSelected,
                onClick = onSelectAll,
                modifier = Modifier.testTag("cross_site_select_all"),
            )
        }
        sourceKindItems(onToggleKind, selectedSet, kindGroups)
    }
}
