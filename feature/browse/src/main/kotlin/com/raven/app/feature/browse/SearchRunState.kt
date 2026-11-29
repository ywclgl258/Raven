package com.raven.app.feature.browse

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchHistoryEntry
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

internal data class SearchInputState(
    val mode: SearchMode = SearchMode.SINGLE_SITE,
    val query: String = "",
    val submittedQuery: String = "",
    val scope: SearchScope = SearchScope.ALL,
    val sort: FeedSort = FeedSort.DEFAULT,
    val languageOverride: ComicLanguage? = null,
    val advancedFilters: AdvancedSearchFilters = AdvancedSearchFilters(),
    val crossSiteFilterSiteId: SiteId? = null,
    val lastSavedNotice: String? = null,
)

internal data class SingleSiteResultState(
    val siteId: SiteId? = null,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasSearched: Boolean = false,
    val authRequired: Boolean = false,
    val errorMessage: String? = null,
    val paginationErrorMessage: String? = null,
    val rawItems: List<MediaItem> = emptyList(),
    val fetchedSort: FeedSort? = null,
    val isDirectoryResults: Boolean = false,
    val currentPage: Int = 1,
    val nextPage: Int? = null,
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
)

internal data class CrossSiteResultState(
    val hasSearched: Boolean = false,
    val fetchedSort: FeedSort? = null,
    val bucketsBySite: Map<SiteId, CrossSiteBucketState> = emptyMap(),
)

/**
 * 合并全站最近搜索：同一关键词 + 范围只保留最新一条，按 searchedAt 倒序后截断。
 * GLOBAL 记录在同秒并列时优先，确保跨站搜索仍可一键恢复。
 */
internal fun mergeSearchHistoryEntries(
    entries: List<SearchHistoryEntry>,
    limit: Int = 30,
): List<SearchHistoryEntry> {
    val merged = LinkedHashMap<Pair<String, SearchScope>, SearchHistoryEntry>()
    entries
        .sortedWith(
            compareByDescending<SearchHistoryEntry> { it.searchedAt }
                .thenByDescending { it.siteId.isGlobal },
        )
        .forEach { entry ->
            merged.putIfAbsent(entry.query to entry.scope, entry)
        }
    return merged.values.take(limit)
}
