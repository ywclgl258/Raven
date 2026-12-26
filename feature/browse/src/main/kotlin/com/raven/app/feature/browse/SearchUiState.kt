package com.raven.app.feature.browse

import com.raven.app.core.common.TagSuggestion
import com.raven.app.core.common.parseSearchTagExclusions
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef

/** 搜索 UI 状态契约：热词、跨站分桶与含派生属性的 `SearchUiState`。从 `SearchViewModel.kt` 拆出。 */

data class SearchTrendingTag(
    val slug: String,
    val localizedName: String,
    val count: Int,
    val rank: Int,
)

data class CrossSiteBucketState(
    val site: SiteDescriptor,
    val status: CrossSiteStatus = CrossSiteStatus.IDLE,
    val isDirectorySearch: Boolean = false,
    val items: List<MediaItem> = emptyList(),
    val currentPage: Int = 1,
    val nextPage: Int? = null,
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    internal val authEpoch: Long = 0L,
    internal val connectionIssue: Boolean = false,
    /** Rewritten query locked for paging once the layer-1 fallback matched; null keeps the submitted query. */
    internal val effectiveQuery: String? = null,
    /** Scope locked for paging when fallback switched a bucket to keyword search; null keeps the site-preferred scope. */
    internal val effectiveScope: SearchScope? = null,
    /** Label of the rewritten query that produced these items; null for the exact query. */
    val fallbackHint: String? = null,
)

data class SearchUiState(
    val mode: SearchMode = SearchMode.SINGLE_SITE,
    val activeSite: SiteDescriptor? = null,
    val mediaKinds: List<MediaKind> = emptyList(),
    val mediaKind: MediaKind? = null,
    val allSites: List<SiteDescriptor> = emptyList(),
    val searchableSites: List<SiteDescriptor> = emptyList(),
    val pinnedSiteIds: List<SiteId> = emptyList(),
    val dynamicSiteSorting: Boolean = true,
    val siteOpenCounts: Map<SiteId, Int> = emptyMap(),
    val startupDefaultSiteId: SiteId? = null,
    val query: String = "",
    val submittedQuery: String = "",
    val scope: SearchScope = SearchScope.ALL,
    val supportedScopes: List<SearchScope> = listOf(SearchScope.ALL),
    val supportedFilters: Set<AdvancedFilterField> = emptySet(),
    val supportsExcludeTags: Boolean = false,
    val supportsLanguageFilter: Boolean = false,
    val sort: FeedSort = FeedSort.RELEVANCE,
    val availableSorts: List<FeedSort> = listOf(FeedSort.RELEVANCE),
    val nativeSorts: List<FeedSort> = listOf(FeedSort.RELEVANCE),
    val localSorts: List<FeedSort> = emptyList(),
    val isLocalSortActive: Boolean = false,
    val comicLanguage: ComicLanguage = ComicLanguage.ALL,
    val advancedFilters: AdvancedSearchFilters = AdvancedSearchFilters(),
    val tagSuggestions: List<TagSuggestion> = emptyList(),
    val trendingTags: List<SearchTrendingTag> = emptyList(),
    val hotTagRanking: List<SearchTrendingTag> = emptyList(),
    val hotWorksRanking: List<MediaItem> = emptyList(),
    val isLoadingDiscovery: Boolean = false,
    val searchHistory: List<SearchHistoryEntry> = emptyList(),
    val savedSearches: List<SavedSearch> = emptyList(),
    // Single-site results
    val singleSiteItems: List<MediaItem> = emptyList(),
    val singleSiteIsDirectory: Boolean = false,
    val searchesPeople: Boolean = false,
    val singleSiteLoading: Boolean = false,
    val singleSiteLoadingMore: Boolean = false,
    val singleSiteHasMore: Boolean = false,
    val singleSiteAuthRequired: Boolean = false,
    val singleSiteError: String? = null,
    val singleSitePaginationError: String? = null,
    /** Layer-1 fallback label for the single-site results; null when the exact query matched. */
    val singleSiteFallbackHint: String? = null,
    val hasSearchedSingleSite: Boolean = false,
    val singleSiteFilteredOutCount: Int = 0,
    // Cross-site search state
    val selectedCrossSiteIds: List<SiteId> = emptyList(),
    val crossSiteBuckets: List<CrossSiteBucketState> = emptyList(),
    val crossSiteMediaItems: List<MediaItem> = emptyList(),
    val crossSiteDirectoryBuckets: List<CrossSiteBucketState> = emptyList(),
    val crossSiteFilterSiteId: SiteId? = null,
    val hasSearchedCrossSite: Boolean = false,
    // Auxiliary progress / shelf lookups
    val watchProgressMap: Map<String, Float> = emptyMap(),
    val readingProgressMap: Map<String, Float> = emptyMap(),
    val watchLaterKeys: Set<String> = emptySet(),
    val showSearchTutorial: Boolean = false,
    val lastSavedSearchNotice: String? = null,
    internal val singleSiteConnectionIssue: Boolean = false,
    internal val resolvingSites: Boolean = false,
    internal val browseOnly: Boolean = false,
    internal val hasExplicitSearchLanguage: Boolean = false,
) {
    val effectiveMediaKind: MediaKind? get() = mediaKind ?: activeSite?.primaryKind

    val activeAdvancedFilterCount: Int
        get() = advancedFilters.activeFilterCount(
            language = if (supportsLanguageFilter) comicLanguage else ComicLanguage.ALL,
        )

    val hasAdvancedFilterSupport: Boolean
        get() = supportedFilters.isNotEmpty() || supportsExcludeTags || supportsLanguageFilter

    val isCrossSiteSearching: Boolean
        get() = crossSiteBuckets.any { it.status == CrossSiteStatus.LOADING }

    val crossSiteCompletedCount: Int
        get() = crossSiteBuckets.count { it.status != CrossSiteStatus.LOADING && it.status != CrossSiteStatus.IDLE }

    val crossSiteErrorCount: Int
        get() = crossSiteBuckets.count { it.status == CrossSiteStatus.ERROR || it.status == CrossSiteStatus.AUTH_REQUIRED }

    val canSaveCurrentSearch: Boolean
        get() = parseSearchTagExclusions(query).canSaveSearch(advancedFilters, supportsExcludeTags, hasExplicitSearchLanguage)
}

/** Internal DB slices combined into `SearchUiState`. */
internal data class SearchBottomDbSlice(
    val watchProgressMap: Map<String, Float>,
    val readingProgressMap: Map<String, Float>,
    val watchLaterKeys: Set<String>,
    val cachedTagsByKey: Map<String, List<TagRef>>,
    val dictRevision: Long,
)

internal data class SearchRecentHistory(
    val siteId: SiteId,
    val entries: List<SearchHistoryEntry> = emptyList(),
)

internal data class SearchDbContext(
    val history: SearchRecentHistory? = null,
    val savedSearches: List<SavedSearch> = emptyList(),
    val cachedTagsByKey: Map<String, List<TagRef>> = emptyMap(),
    val watchProgressMap: Map<String, Float> = emptyMap(),
    val readingProgressMap: Map<String, Float> = emptyMap(),
    val watchLaterKeys: Set<String> = emptySet(),
    val dictRevision: Long = 0L,
)
