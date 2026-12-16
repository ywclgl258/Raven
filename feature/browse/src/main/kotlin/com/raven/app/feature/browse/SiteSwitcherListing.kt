package com.raven.app.feature.browse

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

internal enum class SiteSwitcherCategory(
    @param:StringRes val title: Int,
    val icon: ImageVector?,
    private val kind: MediaKind? = null,
) {
    ALL(R.string.site_switcher_category_all, null),
    AV(R.string.site_switcher_category_av, RavenIcons.Outlined.Movie, MediaKind.VIDEO),
    VIDEO(R.string.site_switcher_category_video, RavenIcons.Outlined.Movie, MediaKind.VIDEO),
    ANIME(R.string.site_switcher_category_anime, RavenIcons.Outlined.Subscriptions, MediaKind.VIDEO),
    PHOTO(R.string.site_switcher_category_photo, RavenIcons.Outlined.PhotoLibrary, MediaKind.PHOTO),
    ASMR(R.string.site_switcher_category_asmr, RavenIcons.Outlined.Headphones, MediaKind.AUDIO),
    COMIC(R.string.site_switcher_category_comic, RavenIcons.AutoMirrored.MenuBook, MediaKind.COMIC),
    SERIAL_COMIC(R.string.site_switcher_category_serial_comic, RavenIcons.Outlined.AutoStories, MediaKind.SERIAL_COMIC),
    NOVEL(R.string.site_switcher_category_novel, RavenIcons.Outlined.AutoStories, MediaKind.NOVEL);

    fun includes(site: SiteDescriptor): Boolean {
        if (this == ALL) return true
        if (this == ASMR) return site.primaryKind.isAudio
        if (site.primaryKind != kind) return false
        if (kind != MediaKind.VIDEO) return true
        val category = when {
            site.id in SiteId.ANIME_SITES -> ANIME
            site.id in SiteId.AV_SITES -> AV
            else -> VIDEO
        }
        return this == category
    }
}

internal data class SiteSwitcherGroup(val category: SiteSwitcherCategory, val sites: List<SiteDescriptor>)

internal data class SiteSwitcherListing(
    val defaultName: String?,
    val pinned: List<SiteDescriptor>,
    val groups: List<SiteSwitcherGroup>,
)

@Composable
internal fun rememberSiteListing(
    sites: List<SiteDescriptor>,
    pinnedSiteIds: List<SiteId>,
    startupDefaultSiteId: SiteId?,
    siteOpenCounts: Map<SiteId, Int>,
    dynamicSiteSorting: Boolean,
    category: SiteSwitcherCategory,
    query: String,
    showPins: Boolean,
    dragOrder: List<SiteId>?,
): SiteSwitcherListing {
    val sitesById = remember(sites) { sites.associateBy { it.id } }
    val orderedPins = remember(pinnedSiteIds, sitesById, siteOpenCounts, dynamicSiteSorting) {
        rankSites(pinnedSiteIds.mapNotNull(sitesById::get), siteOpenCounts, dynamicSiteSorting)
    }
    val pinned = when {
        !showPins -> emptyList()
        dragOrder != null -> remember(dragOrder, sitesById) { dragOrder.mapNotNull(sitesById::get) }
        else -> orderedPins
    }
    val groups = remember(sites, siteOpenCounts, dynamicSiteSorting, category, query) {
        val matches = sites.filter { category.includes(it) && it.matchesSwitcherQuery(query) }
        val visibleGroups = SiteSwitcherCategory.entries.drop(1).mapNotNull { group ->
            val members = matches.filter(group::includes)
            if (members.isEmpty()) null else SiteSwitcherGroup(group, rankSites(members, siteOpenCounts, dynamicSiteSorting))
        }
        if (dynamicSiteSorting && siteOpenCounts.isNotEmpty()) {
            visibleGroups.sortedByDescending { group -> group.sites.sumOf { (siteOpenCounts[it.id] ?: 0).toLong() } }
        } else {
            visibleGroups
        }
    }
    val defaultName = startupDefaultSiteId?.let(sitesById::get)?.shortName
    return SiteSwitcherListing(defaultName, pinned, groups)
}

private fun SiteDescriptor.matchesSwitcherQuery(query: String): Boolean =
    shortName.contains(query, ignoreCase = true) ||
        displayName.contains(query, ignoreCase = true) ||
        id.value.contains(query, ignoreCase = true) ||
        allHosts.any { it.contains(query, ignoreCase = true) }

private fun rankSites(
    sites: List<SiteDescriptor>,
    siteOpenCounts: Map<SiteId, Int>,
    dynamicSiteSorting: Boolean,
): List<SiteDescriptor> = if (dynamicSiteSorting && siteOpenCounts.isNotEmpty()) {
    sites.sortedByDescending { siteOpenCounts[it.id] ?: 0 }
} else {
    sites
}
