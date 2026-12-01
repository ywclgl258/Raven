package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

private fun SiteDescriptor.matchesSwitcherFilter(normalizedQuery: String): Boolean =
    shortName.contains(normalizedQuery, ignoreCase = true) ||
        displayName.contains(normalizedQuery, ignoreCase = true) ||
        defaultHost.contains(normalizedQuery, ignoreCase = true)

internal data class SiteSwitcherGroupSpec(
    val kind: MediaKind,
    val title: String,
    val icon: ImageVector,
    val sites: List<SiteDescriptor> = emptyList(),
)

internal data class SiteSwitcherListing(
    val defaultName: String?,
    val pinned: List<SiteDescriptor>,
    val groups: List<SiteSwitcherGroupSpec>,
    val showEmpty: Boolean,
)

@Composable
internal fun rememberSiteListing(
    sites: List<SiteDescriptor>, pinnedSiteIds: List<SiteId>, startupDefaultSiteId: SiteId?,
    siteOpenCounts: Map<SiteId, Int>, dynamicSiteSorting: Boolean, normalizedFilter: String, dragOrder: List<SiteId>?,
): SiteSwitcherListing {
    val sitesById = remember(sites) { sites.associateBy { it.id } }
    val startupDefaultSiteName = remember(startupDefaultSiteId, sitesById) {
        startupDefaultSiteId?.let { id -> sitesById[id]?.shortName ?: id.value }
    }
    val visibleSites = remember(sites, normalizedFilter) {
        if (normalizedFilter.isEmpty()) {
            sites
        } else {
            sites.filter { it.matchesSwitcherFilter(normalizedFilter) }
        }
    }
    // Usage-sorted projection of the pinned ids (stable base order when usage ranking is disabled).
    val pinnedSites = remember(pinnedSiteIds, sitesById, siteOpenCounts, normalizedFilter, dynamicSiteSorting) {
        val resolved = pinnedSiteIds.mapNotNull { sitesById[it] }
            .filter { normalizedFilter.isEmpty() || it.matchesSwitcherFilter(normalizedFilter) }
        if (!dynamicSiteSorting || siteOpenCounts.isEmpty()) {
            resolved
        } else {
            resolved.sortedByDescending { siteOpenCounts[it.id] ?: 0 }
        }
    }
    val displayedPinnedSites = remember(pinnedSites, dragOrder, sitesById, normalizedFilter) {
        val order = dragOrder
        if (order == null) pinnedSites
        else order.mapNotNull { sitesById[it] }
            .filter { normalizedFilter.isEmpty() || it.matchesSwitcherFilter(normalizedFilter) }
    }
    val groups = remember(visibleSites, siteOpenCounts, dynamicSiteSorting) {
        orderedGroups(visibleSites, siteOpenCounts, dynamicSiteSorting)
    }
    return SiteSwitcherListing(startupDefaultSiteName, displayedPinnedSites, groups, normalizedFilter.isNotEmpty() && visibleSites.isEmpty())
}

private val switcherGroups = listOf(
    SiteSwitcherGroupSpec(MediaKind.VIDEO, "视频", RavenIcons.Outlined.Movie),
    SiteSwitcherGroupSpec(MediaKind.COMIC, "漫画", RavenIcons.AutoMirrored.MenuBook),
    SiteSwitcherGroupSpec(MediaKind.SERIAL_COMIC, "连载漫画", RavenIcons.Outlined.AutoStories),
    SiteSwitcherGroupSpec(MediaKind.PHOTO, "写真", RavenIcons.Outlined.PhotoLibrary),
    SiteSwitcherGroupSpec(MediaKind.AUDIO, "音声", RavenIcons.Outlined.Headphones),
)

private fun orderedGroups(
    visibleSites: List<SiteDescriptor>,
    siteOpenCounts: Map<SiteId, Int>,
    dynamicSiteSorting: Boolean,
): List<SiteSwitcherGroupSpec> {
    val byKind = visibleSites.groupBy { it.primaryKind }
    val baseGroups = switcherGroups.mapNotNull { group ->
        val members = byKind[group.kind] ?: return@mapNotNull null
        group.copy(sites = if (dynamicSiteSorting && siteOpenCounts.isNotEmpty()) {
            members.sortedByDescending { siteOpenCounts[it.id] ?: 0 }
        } else members)
    }
    return if (!dynamicSiteSorting || siteOpenCounts.isEmpty()) {
        baseGroups
    } else {
        baseGroups.sortedByDescending { spec ->
            spec.sites.sumOf { (siteOpenCounts[it.id] ?: 0).toLong() }
        }
    }
}
