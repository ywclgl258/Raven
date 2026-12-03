package com.raven.app.feature.browse

import com.raven.app.core.common.MediaDateParser
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SearchSource

/**
 * Pure search rules shared by [SearchViewModel] and its collaborators.
 *
 * Extracted so the merge/interleave/selection logic can be unit-tested without a ViewModel and
 * reused by the cross-site search pipeline.
 */

/** Round-robin the per-site result buckets, dropping duplicates by `compositeKey`. */
internal fun interleaveCrossSiteBuckets(buckets: List<CrossSiteBucketState>): List<MediaItem> {
    val lists = buckets.map { it.items }.filter { it.isNotEmpty() }
    if (lists.isEmpty()) return emptyList()
    if (lists.size == 1) return lists.first()
    val maxLen = lists.maxOf { it.size }
    val result = ArrayList<MediaItem>(lists.sumOf { it.size })
    val seen = HashSet<String>()
    for (i in 0 until maxLen) {
        for (list in lists) {
            val item = list.getOrNull(i) ?: continue
            if (seen.add(item.compositeKey)) {
                result.add(item)
            }
        }
    }
    return result
}

internal fun SearchSource?.resolveSearchScope(requested: SearchScope): SearchScope {
    val scopes = this?.supportedScopes.orEmpty()
    return if (requested in scopes) requested else scopes.minByOrNull { it.ordinal } ?: SearchScope.ALL
}

internal fun AdvancedSearchFilters.withExcludeTagSupport(supported: Boolean): AdvancedSearchFilters =
    if (supported || excludeTags.isEmpty()) this else copy(excludeTags = emptyList())

internal fun MediaItem.matchesSearchDate(filters: AdvancedSearchFilters): Boolean =
    MediaDateParser.matchesDateRange(dateLabel, filters.publishedFrom, filters.publishedTo)

/**
 * Determines whether a search result page represents directory jump entries rather than normal
 * media cards. Uses scope-aware [SearchSource.isDirectorySearch] and inspects actual items so
 * sites like GalleryEpic render directory cards for `ALL` searches and normal photo cards for
 * `AUTHOR` / `CHARACTER` searches.
 */
internal fun resolveDirectoryResults(
    searchSource: SearchSource,
    scope: SearchScope,
    items: List<MediaItem>,
): Boolean = if (items.isEmpty()) {
    searchSource.isDirectorySearch(scope)
} else {
    items.all { it.isDirectoryEntryItem() }
}

/** GLOBAL is the non-plugin scope used by observers when there is no visible browsing site. */
internal fun List<SiteDescriptor>.activeBrowseSite(preferred: SiteId): SiteId =
    firstOrNull { it.id == preferred }?.id ?: firstOrNull()?.id ?: SiteId.GLOBAL

/**
 * Empty selection means "all searchable sites", so a full explicit selection is collapsed to an
 * empty list and persists as the default instead of a redundant id snapshot.
 */
internal fun normalizeCrossSiteSelection(
    ids: List<SiteId>,
    searchableDescriptors: List<SiteDescriptor>,
    searchableIdSet: Set<SiteId>,
): List<SiteId> =
    if (ids.size == searchableDescriptors.size && ids.toSet() == searchableIdSet) {
        emptyList()
    } else {
        ids
    }
