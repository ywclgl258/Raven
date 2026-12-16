package com.raven.app.feature.browse

import com.raven.app.core.common.MediaDateParser
import com.raven.app.core.common.SearchQueryTerms
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore

/**
 * Pure search rules shared by [SearchViewModel] and its collaborators.
 *
 * Extracted so the merge/interleave/selection logic can be unit-tested without a ViewModel and
 * reused by the cross-site search pipeline.
 */

/** Round-robin the per-site result buckets, dropping duplicate cards by `browseKey`. */
internal fun interleaveCrossSiteBuckets(buckets: List<CrossSiteBucketState>): List<MediaItem> {
    val lists = buckets.map { it.items }.filter { it.isNotEmpty() }
    if (lists.isEmpty()) return emptyList()
    val maxLen = lists.maxOf { it.size }
    val result = ArrayList<MediaItem>(lists.sumOf { it.size })
    val seen = HashSet<String>()
    for (i in 0 until maxLen) {
        for (list in lists) {
            val item = list.getOrNull(i) ?: continue
            if (seen.add(item.browseKey)) {
                result.add(item)
            }
        }
    }
    return result
}

/** Only explicit, independently searchable kinds can become single-site choices. */
internal fun SitePlugin?.searchMediaKinds(): List<MediaKind> =
    this?.selectableKinds(searchSource?.supportedMediaKinds.orEmpty()).orEmpty()

internal fun SitePlugin.selectableKinds(declared: Set<MediaKind>): List<MediaKind> {
    if (declared.size < 2) return emptyList()
    return MediaKind.entries.filter { it in declared && it in descriptor.supportedKinds }
        .takeIf { it.size > 1 }.orEmpty()
}

internal fun SearchInputState.requestMediaKind(plugin: SitePlugin?, kinds: List<MediaKind> = plugin.searchMediaKinds()): MediaKind? {
    if (mode != SearchMode.SINGLE_SITE || plugin == null) return null
    val primary = plugin.descriptor.primaryKind
    // Older single-kind recipes can explicitly carry their site's native kind.
    if (kinds.isEmpty()) return mediaKind?.takeIf { it == primary }
    return mediaKind?.takeIf { it in kinds } ?: primary.takeIf { it in kinds } ?: kinds.first()
}

internal fun SearchInputState.withSearchKind(kind: MediaKind?): SearchInputState {
    if (kind?.isGallery != true) return copy(mediaKind = kind)
    return copy(
        mediaKind = kind,
        sort = if (sort == FeedSort.DURATION) FeedSort.DEFAULT else sort,
        advancedFilters = advancedFilters.copy(minDurationMinutes = null, maxDurationMinutes = null),
    )
}

internal fun SearchSource?.resolveSearchScope(requested: SearchScope): SearchScope {
    val scopes = this?.supportedScopes.orEmpty()
    return if (requested in scopes) requested else scopes.minByOrNull { it.ordinal } ?: SearchScope.ALL
}

internal fun AdvancedSearchFilters.withExcludeTagSupport(supported: Boolean): AdvancedSearchFilters =
    if (supported || excludeTags.isEmpty()) this else copy(excludeTags = emptyList())

internal fun FeedRequest.hasSearchCriteria(input: SearchInputState): Boolean =
    query != null || !advancedFilters.isEmpty ||
        (language != ComicLanguage.ALL && input.hasLanguageFilter(siteId))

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

internal data class CrossSearchSelection(
    val ids: List<SiteId>,
    val fallbacks: Map<SiteId, SiteId> = emptyMap(),
) {
    fun resultIds(results: CrossSiteResultState, epoch: (SiteId) -> Long): List<SiteId> {
        if (fallbacks.isEmpty()) return ids
        val buckets = results.bucketsBySite
        return ids + fallbacks.mapNotNull { (preferred, fallback) ->
            val primary = buckets[preferred] ?: return@mapNotNull null
            fallback.takeIf { it in buckets && primary.failed && primary.authEpoch == epoch(preferred) }
        }
    }
}

internal val CrossSiteBucketState.failed: Boolean
    get() = status == CrossSiteStatus.AUTH_REQUIRED || status == CrossSiteStatus.ERROR

internal suspend fun SiteSessionStore?.searchAtEpoch(
    plugin: SitePlugin,
    epoch: Long,
    source: SearchSource,
    request: FeedRequest,
): FeedPage? {
    if (browseEpoch(plugin) != epoch) return null
    return source.search(request).takeIf { browseEpoch(plugin) == epoch }
}

internal fun buildSearchRequest(
    plugin: SitePlugin,
    searchSource: SearchSource,
    terms: SearchQueryTerms,
    inputSnapshot: SearchInputState,
    siteLanguage: ComicLanguage,
): FeedRequest {
    val effectiveScope = searchSource.resolveSearchScope(inputSnapshot.scope)
    val effectiveLanguage = requestLanguage(plugin, inputSnapshot, siteLanguage)
    val nativeSorts = SearchViewModel.resolveNativeSearchSorts(plugin, effectiveScope)
    val requestedSort = if (inputSnapshot.sort == FeedSort.DEFAULT) nativeSorts.first() else inputSnapshot.sort
    val effectiveSort = SearchViewModel.resolveCompatibleServerSort(nativeSorts, requestedSort)
    val supportsExcludeTags = searchSource.supportsExcludeTags(effectiveScope)
    val filters = inputSnapshot.advancedFilters.withExcludeTagSupport(supportsExcludeTags)
    val effectiveFilters = if (supportsExcludeTags && terms.excludeTags.isNotEmpty()) {
        filters.copy(excludeTags = (filters.excludeTags + terms.excludeTags).distinct())
    } else {
        filters
    }
    return FeedRequest(
        siteId = plugin.id,
        category = effectiveFilters.category?.takeIf { it.isNotBlank() },
        sort = effectiveSort,
        language = effectiveLanguage,
        query = terms.query.ifBlank { null },
        scope = effectiveScope,
        mediaKind = inputSnapshot.requestMediaKind(plugin),
        advancedFilters = effectiveFilters,
    )
}
