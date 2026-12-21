package com.raven.app.feature.browse

import com.raven.app.core.common.SearchQueryTerms
import com.raven.app.core.common.parseSearchTagExclusions
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin

/**
 * Search input/result state contracts shared by `SearchViewModel`, its single/cross-site runners
 * and the UI-state projection. Extracted from `SearchViewModel.kt` as data-only declarations.
 */

enum class SearchMode {
    SINGLE_SITE,
    CROSS_SITE,
}

internal fun SearchMode.historySiteId(activeSiteId: SiteId?): SiteId? = when (this) {
    SearchMode.SINGLE_SITE -> activeSiteId?.takeUnless { it.isGlobal }
    SearchMode.CROSS_SITE -> SiteId.GLOBAL
}

enum class CrossSiteStatus {
    IDLE,
    LOADING,
    SUCCESS,
    EMPTY,
    ERROR,
    AUTH_REQUIRED,
}


internal fun requestLanguage(plugin: SitePlugin, input: SearchInputState, siteLanguage: ComicLanguage): ComicLanguage {
    val supported = plugin.descriptor.hasCapability(SiteCapability.LANGUAGE_FILTER) ||
        AdvancedFilterField.LANGUAGE in plugin.searchSource?.supportedFilters.orEmpty()
    if (!supported) return ComicLanguage.ALL
    return input.advancedFilters.siteLanguages[plugin.id] ?: input.languageOverride ?: siteLanguage
}

internal fun SearchInputState.searchLanguage(plugin: SitePlugin?, siteLanguage: ComicLanguage): ComicLanguage =
    if (mode == SearchMode.SINGLE_SITE && plugin != null) requestLanguage(plugin, this, siteLanguage)
    else languageOverride ?: siteLanguage

internal fun SearchInputState.hasExplicitSearchLanguage(plugin: SitePlugin?, language: ComicLanguage): Boolean =
    mode == SearchMode.SINGLE_SITE && plugin?.searchSource != null && language != ComicLanguage.ALL && hasLanguageFilter(plugin.id)

internal fun SearchQueryTerms.canSaveSearch(
    filters: AdvancedSearchFilters,
    supportsExcludeTags: Boolean,
    hasExplicitLanguage: Boolean,
): Boolean = hasExplicitLanguage || !filters.isEmpty || query.isNotBlank() || (supportsExcludeTags && excludeTags.isNotEmpty())

internal data class SearchInputState(
    val mode: SearchMode = SearchMode.SINGLE_SITE,
    val query: String = "",
    val submittedQuery: String = "",
    val scope: SearchScope = SearchScope.ALL,
    val mediaKind: MediaKind? = null,
    val sort: FeedSort = FeedSort.DEFAULT,
    val languageOverride: ComicLanguage? = null,
    val advancedFilters: AdvancedSearchFilters = AdvancedSearchFilters(),
    val crossSiteFilterSiteId: SiteId? = null,
    val lastSavedNotice: String? = null,
) {
    val terms by lazy { parseSearchTagExclusions(query) }

    fun hasLanguageFilter(siteId: SiteId? = null): Boolean =
        (languageOverride != null && languageOverride != ComicLanguage.ALL) ||
            advancedFilters.siteLanguages.any { (id, language) ->
                (siteId == null || siteId == id) && language != ComicLanguage.ALL
            }
}

internal data class SingleSiteResultState(
    val siteId: SiteId? = null,
    val mediaKind: MediaKind? = null,
    val authEpoch: Long = 0L,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasSearched: Boolean = false,
    val authRequired: Boolean = false,
    val errorMessage: String? = null,
    val connectionIssue: Boolean = false,
    val paginationErrorMessage: String? = null,
    val rawItems: List<MediaItem> = emptyList(),
    val fetchedSort: FeedSort? = null,
    val isDirectoryResults: Boolean = false,
    val currentPage: Int = 1,
    val nextPage: Int? = null,
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
    /** Label of the rewritten query the layer-1 fallback settled on; null when the exact query matched. */
    val fallbackHint: String? = null,
)

internal data class CrossSiteResultState(
    val hasSearched: Boolean = false,
    val fetchedSort: FeedSort? = null,
    val bucketsBySite: Map<SiteId, CrossSiteBucketState> = emptyMap(),
    val resultOrder: List<String> = emptyList(),
)
