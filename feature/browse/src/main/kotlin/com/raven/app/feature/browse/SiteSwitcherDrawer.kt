package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.state.shouldShowSiteSwitcherSearch
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

@Composable
fun SiteSwitcherDrawerContent(
    sites: List<SiteDescriptor>,
    activeSiteId: SiteId,
    pinnedSiteIds: List<SiteId>,
    onSelectSite: (SiteId) -> Unit,
    onTogglePinSite: (SiteId) -> Unit,
    modifier: Modifier = Modifier,
    editPinsMode: Boolean = false,
    siteOpenCounts: Map<SiteId, Int> = emptyMap(),
    startupDefaultSiteId: SiteId? = null,
    startupSiteMode: Boolean = false,
    dynamicSiteSorting: Boolean = true,
    onDynamicSiteSortingChange: (Boolean) -> Unit = {},
    onReorderPinnedSites: (List<SiteId>) -> Unit = {},
    onToggleStartupSiteMode: () -> Unit = {},
    onSelectStartupDefaultSite: (SiteId?) -> Unit = {},
    authenticatedSiteIds: Set<SiteId> = emptySet(),
    unhealthySiteIds: Set<SiteId> = emptySet(),
    safeCoverMode: Boolean = false,
    onToggleSafeCoverMode: (() -> Unit)? = null,
) {
    var selectedCategory by rememberSaveable { mutableStateOf(SiteSwitcherCategory.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    val categories = remember(sites) {
        SiteSwitcherCategory.entries.filter { category -> sites.any(category::includes) }
    }
    val category = selectedCategory.takeIf { categories.size > 2 && it in categories } ?: SiteSwitcherCategory.ALL
    val tiles = SiteTileOptions(
        activeSiteId, startupDefaultSiteId, remember(pinnedSiteIds) { pinnedSiteIds.toSet() }, editPinsMode, startupSiteMode,
        authenticatedSiteIds, unhealthySiteIds, onSelectSite, onSelectStartupDefaultSite, onTogglePinSite,
    )
    val showSearch = shouldShowSiteSwitcherSearch(sites.size)
    val effectiveQuery = if (showSearch) query.trim() else ""
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SiteSwitcherFilters(showSearch, query, { query = it }, categories, category, { selectedCategory = it })
        SiteSwitcherResults(
            sites, pinnedSiteIds, siteOpenCounts, dynamicSiteSorting, category, effectiveQuery, tiles,
            onReorderPinnedSites, Modifier.weight(1f),
            management = { defaultName ->
                SiteSwitcherManagement(
                    defaultName, startupSiteMode, dynamicSiteSorting, pinnedSiteIds.size, safeCoverMode,
                    onToggleStartupSiteMode, { onSelectStartupDefaultSite(null) },
                    onDynamicSiteSortingChange, onToggleSafeCoverMode,
                )
            },
        )
    }
}

@Composable
private fun SiteSwitcherFilters(
    showSearch: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    categories: List<SiteSwitcherCategory>,
    category: SiteSwitcherCategory,
    onCategoryChange: (SiteSwitcherCategory) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    if (showSearch) {
        Box(modifier = Modifier.fillMaxWidth().testTag("site_switcher_filter")) {
            RavenSearchField(
                query = query,
                onQueryChange = onQueryChange,
                placeholder = stringResource(R.string.site_switcher_search_hint),
                onClear = { onQueryChange("") },
                onSearch = { keyboard?.hide() },
            )
        }
    }
    if (categories.size > 2) {
        val labels = categories.associateWith { stringResource(it.title) }
        RavenFilterChipRow(
            items = categories,
            selectedItem = category,
            labelProvider = { labels.getValue(it) },
            onItemSelected = onCategoryChange,
            keyProvider = { it.name },
            contentPadding = PaddingValues(horizontal = 2.dp),
            modifier = Modifier.testTag("site_switcher_categories"),
        )
    }
}

@Composable
private fun SiteSwitcherResults(
    sites: List<SiteDescriptor>,
    pinnedSiteIds: List<SiteId>,
    siteOpenCounts: Map<SiteId, Int>,
    dynamicSiteSorting: Boolean,
    category: SiteSwitcherCategory,
    query: String,
    tiles: SiteTileOptions,
    onReorderPinnedSites: (List<SiteId>) -> Unit,
    modifier: Modifier,
    management: @Composable (String?) -> Unit,
) {
    var pinnedExpanded by rememberSaveable { mutableStateOf(true) }
    var dragOrder by remember(pinnedSiteIds) { mutableStateOf<List<SiteId>?>(null) }
    val showPins = category == SiteSwitcherCategory.ALL && query.isEmpty() && !tiles.startupSiteMode
    val listing = rememberSiteListing(
        sites, pinnedSiteIds, tiles.startupDefaultSiteId, siteOpenCounts, dynamicSiteSorting, category, query, showPins, dragOrder,
    )
    val listState = rememberLazyListState()
    LaunchedEffect(category, query, tiles.editPinsMode, tiles.startupSiteMode) { listState.scrollToItem(0) }
    BoxWithConstraints(modifier = modifier.fillMaxWidth().testTag("site_switcher_content")) {
        val columns = computeSiteSwitcherColumns(maxWidth.value.toInt())
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (tiles.editPinsMode || tiles.startupSiteMode) {
                item(key = "management", contentType = "management") { management(listing.defaultName) }
            }
            if (showPins && (listing.pinned.isNotEmpty() || tiles.editPinsMode)) {
                item(key = "pinned", contentType = "pinned") {
                    PinnedSiteSection(
                        listing.pinned, columns, tiles, pinnedExpanded, { pinnedExpanded = !pinnedExpanded },
                        reorderEnabled = !dynamicSiteSorting && listing.pinned.size > 1,
                        onReorder = { order ->
                            val ids = order.map { it.id }
                            val updated = SiteOrdering.applyVisibleReorder(
                                storedIds = SiteOrdering.ensureAllPinned(pinnedSiteIds, ids),
                                visibleIds = listing.pinned.map { it.id },
                                reorderedVisibleIds = ids,
                            )
                            if (updated != pinnedSiteIds) onReorderPinnedSites(updated)
                        },
                        onDragOrderChanged = { dragOrder = it },
                    )
                }
            }
            items(listing.groups, key = { it.category.name }, contentType = { "group" }) { group ->
                SiteSwitcherGroupSection(group, columns, tiles, showHeading = category == SiteSwitcherCategory.ALL)
            }
            if (listing.groups.isEmpty()) {
                item(key = "empty", contentType = "empty") { SiteSwitcherEmpty(query) }
            }
        }
    }
}

@Composable
private fun SiteSwitcherEmpty(query: String) {
    val message = if (query.isEmpty()) stringResource(R.string.site_switcher_no_sites)
    else stringResource(R.string.site_switcher_no_matches, query)
    Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = LocalRavenColors.current.inkTertiary,
        modifier = Modifier.fillMaxWidth().testTag("site_switcher_no_results"),
    )
}
