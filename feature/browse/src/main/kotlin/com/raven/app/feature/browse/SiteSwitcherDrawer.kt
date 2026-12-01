package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

/**
 * Reusable compact adaptive site switcher content grouped by `VIDEO / COMIC / SERIAL_COMIC / PHOTO`
 * with a collapsible **常用站点 (Pinned)** section.
 *
 * When [dynamicSiteSorting] is `true` both the pinned section and the category groups are ordered
 * descending by local visit frequency. When it is `false` the pinned section preserves the stored
 * [pinnedSiteIds] manual order, the groups preserve registry order, and pinned tiles become
 * long-press draggable.
 */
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
    var pinnedExpanded by rememberSaveable { mutableStateOf(true) }
    var siteFilterQuery by rememberSaveable { mutableStateOf("") }
    var dragOrder by remember(pinnedSiteIds) { mutableStateOf<List<SiteId>?>(null) }
    val filter = siteFilterQuery.trim()
    val listing = rememberSiteListing(sites, pinnedSiteIds, startupDefaultSiteId, siteOpenCounts, dynamicSiteSorting, filter, dragOrder)
    val tiles = SiteTileOptions(
        activeSiteId, startupDefaultSiteId, remember(pinnedSiteIds) { pinnedSiteIds.toSet() }, editPinsMode, startupSiteMode,
        authenticatedSiteIds, unhealthySiteIds, onSelectSite, onSelectStartupDefaultSite, onTogglePinSite,
    )
    BoxWithConstraints(modifier = modifier.testTag("site_switcher_content")) {
        val columns = computeSiteSwitcherColumns(maxWidth.value.toInt())
        Column(
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (sites.size > 12) SiteSwitcherFilter(siteFilterQuery) { siteFilterQuery = it }
            StartupDefaultSiteActionBar(
                startupDefaultSiteName = listing.defaultName, hasCustomStartupSite = startupDefaultSiteId != null,
                startupSiteMode = startupSiteMode, onToggleMode = onToggleStartupSiteMode,
                onResetDefault = { onSelectStartupDefaultSite(null) },
            )
            SiteOrderingModeRow(
                dynamicSiteSorting = dynamicSiteSorting, pinnedCount = pinnedSiteIds.size,
                onDynamicSiteSortingChange = onDynamicSiteSortingChange,
            )
            if (onToggleSafeCoverMode != null) SafeCoverModeSwitcherRow(safeCoverMode = safeCoverMode, onToggleSafeCoverMode = onToggleSafeCoverMode)
            if (listing.pinned.isNotEmpty() || (filter.isEmpty() && editPinsMode)) {
                PinnedSiteSection(
                    listing.pinned, columns, tiles, pinnedExpanded, { pinnedExpanded = !pinnedExpanded },
                    !dynamicSiteSorting && filter.isEmpty() && !startupSiteMode && listing.pinned.size > 1,
                    onReorder = { order ->
                        val ids = order.map { it.id }
                        val next = SiteOrdering.applyVisibleReorder(
                            storedIds = SiteOrdering.ensureAllPinned(pinnedSiteIds, ids),
                            visibleIds = listing.pinned.map { it.id },
                            reorderedVisibleIds = ids,
                        )
                        if (next != pinnedSiteIds) onReorderPinnedSites(next)
                    },
                    onDragOrderChanged = { dragOrder = it },
                )
            }
            if (listing.showEmpty) SiteSwitcherEmpty(filter)
            listing.groups.forEach { SiteSwitcherGroupSection(it, columns, tiles) }
        }
    }
}

@Composable
private fun SiteSwitcherFilter(query: String, onChange: (String) -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().testTag("site_switcher_filter")) {
        RavenSearchField(query = query, onQueryChange = onChange, placeholder = "搜索站点名称或域名", onClear = { onChange("") })
    }
}

@Composable
private fun SiteSwitcherEmpty(normalizedFilter: String) {
    val colors = LocalRavenColors.current
    Text(
        text = "没有匹配「$normalizedFilter」的站点",
        style = MaterialTheme.typography.bodySmall,
        color = colors.inkTertiary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 8.dp)
            .testTag("site_switcher_no_results"),
    )
}
