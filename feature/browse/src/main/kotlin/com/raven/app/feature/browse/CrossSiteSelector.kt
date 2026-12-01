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
    onInsertExcludeSyntax: (() -> Unit)?,
) {
    item(key = "search_sort_chip") {
        RavenFilterChip(
            label = "排序：${sort.displayLabel()}",
            selected = isCustomSort,
            leadingIcon = RavenIcons.AutoMirrored.Sort,
            onClick = onOpenSortSheet,
            modifier = Modifier.testTag("search_sort_chip"),
        )
    }
    item(key = "search_date_chip") {
        RavenFilterChip(
            label = dateChipLabel,
            selected = hasDateFilter,
            leadingIcon = RavenIcons.Outlined.DateRange,
            onClick = onOpenDateRangeSheet,
            modifier = Modifier.testTag("search_date_chip"),
        )
    }
    if (onInsertExcludeSyntax != null) {
        item(key = "search_exclude_syntax_chip") {
            RavenFilterChip(
                label = "-排除",
                selected = false,
                leadingIcon = RavenIcons.Outlined.RemoveCircleOutline,
                onClick = onInsertExcludeSyntax,
                modifier = Modifier.testTag("search_exclude_syntax_chip"),
            )
        }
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
    onOpenSourceSheet: () -> Unit,
    onToggleKind: (MediaKind) -> Unit,
    onInsertExcludeSyntax: (() -> Unit)? = null,
) {
    val selectedSet = remember(selectedSiteIds) { selectedSiteIds.toSet() }
    val allSelected = selectedSet.size == searchableSites.size
    val kindGroups = remember(searchableSites) {
        MediaKind.entries.mapNotNull { kind ->
            val sites = searchableSites.filter { it.primaryKind == kind }
            if (sites.isEmpty()) null else kind to sites
        }
    }
    val sourceLabel = remember(selectedSet, kindGroups, allSelected) {
        when {
            allSelected -> "来源 · 全部"
            kindGroups.size == 1 -> "来源 · ${selectedSet.size} 站"
            else -> {
                val fullySelected = kindGroups.filter { (_, sites) -> sites.all { it.id in selectedSet } }
                if (fullySelected.size == 1 && selectedSet.size == fullySelected.first().second.size) {
                    "来源 · ${fullySelected.first().first.displayLabel()}"
                } else {
                    "来源 · ${selectedSet.size} 站"
                }
            }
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
            onOpenDateRangeSheet, onInsertExcludeSyntax,
        )
        item(key = "cross_select_all") {
            RavenFilterChip(
                label = "全部 (${searchableSites.size})",
                selected = allSelected,
                onClick = onSelectAll,
                modifier = Modifier.testTag("cross_site_select_all"),
            )
        }
        item(key = "cross_source_chip") {
            RavenFilterChip(
                label = sourceLabel,
                selected = !allSelected,
                leadingIcon = RavenIcons.Outlined.Tune,
                onClick = onOpenSourceSheet,
                modifier = Modifier.testTag("cross_site_source_chip"),
            )
        }
        sourceKindItems(onToggleKind, selectedSet, kindGroups)
    }
}
