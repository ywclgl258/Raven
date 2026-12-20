package com.raven.app.feature.browse

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.TagSuggestion
import com.raven.app.core.common.parseSearchTagExclusions
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin

/**
 * 当前站点及其可见站点集合。
 *
 * 这些参数原本逐个平铺在 `buildSearchUiState` 的签名里，收敛成一个 `data class` 后
 * 构造器参数从 13 个降到 9 个（`data class` 的构造器被红线脚本显式豁免）。
 */
internal data class SearchSiteContext(
    val activeSiteId: SiteId,
    val activePlugin: SitePlugin?,
    val allDescriptors: List<SiteDescriptor>,
    val searchableDescriptors: List<SiteDescriptor>,
    val selectedCrossIds: List<SiteId>,
)

/**
 * Pure projection of the search inputs, discovery snapshot, per-mode runner results and DB slices
 * into [SearchUiState].
 *
 * Extracted from `SearchViewModel.kt` so the state derivation can be read and reasoned about on its
 * own; the ViewModel still owns the flows and the mutable inputs feeding this function.
 *
 * Each capability/sort/result slice is derived by its own small function below, so this body stays
 * a flat sequence of derivations plus one state construction.
 */
internal fun buildSearchUiState(
    settings: AppSettings,
    input: SearchInputState,
    discovery: SiteDiscoverySnapshot?,
    single: SingleSiteResultState,
    cross: CrossSiteResultState,
    db: SearchDbContext,
    siteContext: SearchSiteContext,
    tagDictionary: TagDictionary,
    credentialEpoch: (SiteId) -> Long,
): SearchUiState {
    val activeSiteId = siteContext.activeSiteId
    val activePlugin = siteContext.activePlugin
    val allDescriptors = siteContext.allDescriptors
    val searchableDescriptors = siteContext.searchableDescriptors
    val selectedCrossIds = siteContext.selectedCrossIds
    val activeDescriptor = activePlugin?.descriptor
    val searchSource = activePlugin?.searchSource
    val translateTags = settings.translateTags
    val singleMode = input.mode == SearchMode.SINGLE_SITE
    val mediaKinds = if (singleMode) activePlugin.searchMediaKinds() else emptyList()
    val mediaKind = input.requestMediaKind(activePlugin, mediaKinds)
    val resultKind = mediaKind ?: activeDescriptor?.primaryKind

    val scope = scopeSupport(input = input, searchSource = searchSource, activeDescriptor = activeDescriptor)
    val advancedFilters = input.advancedFilters.withExcludeTagSupport(scope.supportsExcludeTags)
    val effectiveLanguage = if (scope.supportsLanguage && activePlugin != null) {
        input.searchLanguage(activePlugin, settings.languageFor(activeSiteId))
    } else ComicLanguage.ALL
    val plan = sortPlan(
        input = input, activePlugin = activePlugin, resultKind = resultKind, effectiveScope = scope.effectiveScope,
    )
    val suggestions = tagSuggestions(
        input = input, supportsExcludeTags = scope.supportsExcludeTags, tagDictionary = tagDictionary,
    )
    val dateFiltered = dateFilter(advancedFilters.hasDateFilter, advancedFilters)
    val kindMatches = (single.mediaKind ?: activeDescriptor?.primaryKind) == resultKind
    val singleSlice = if (!singleMode || !kindMatches) SingleSiteSlice(emptyList(), 0, false) else singleSiteSlice(
        single = single,
        activeSiteId = activeSiteId,
        credentialEpoch = credentialEpoch,
        dateFiltered = dateFiltered,
        isLocalSortActive = plan.isLocalSortActive,
        effectiveSort = plan.effectiveSort,
        tagDictionary = tagDictionary,
        translateTags = translateTags,
    )

    val singleCrossSource = selectedCrossIds.singleOrNull()?.let { id -> searchableDescriptors.firstOrNull { it.id == id } }
    val orderedCrossBuckets = if (singleMode) emptyList() else resolveCrossBuckets(
        selectedCrossIds = selectedCrossIds,
        cross = cross,
        credentialEpoch = credentialEpoch,
        dateFiltered = dateFiltered,
        tagDictionary = tagDictionary,
        translateTags = translateTags,
    )

    val showDiscovery = singleMode && resultKind == activeDescriptor?.primaryKind && !(singleSlice.aligned && single.hasSearched)
    val hotWorks = discovery?.takeIf { showDiscovery }?.works.orEmpty()
        .distinctBy { it.browseKey }
        .take(SearchViewModel.MAX_HOT_WORKS_RANKING)
        .withLocalizedTags(tagDictionary, translateTags)

    val rankedTags = if (!showDiscovery) emptyList() else buildTrendingTags(
        siteId = activeSiteId,
        works = hotWorks,
        cachedTagsByKey = db.cachedTagsByKey,
        translateTags = translateTags,
        tagDictionary = tagDictionary,
        defaultLanguage = activeDescriptor?.defaultLanguage ?: ComicLanguage.ALL,
    )

    val activeFilterSite = input.crossSiteFilterSiteId?.takeIf { filterId ->
        orderedCrossBuckets.any { it.site.id == filterId }
    }
    val (directoryBuckets, mediaBuckets) = orderedCrossBuckets
        .filter { activeFilterSite == null || it.site.id == activeFilterSite }
        .partition { it.isDirectorySearch }
    val mixedMediaItems = mixedMediaItems(
        resultOrder = cross.resultOrder,
        buckets = mediaBuckets,
        effectiveSort = plan.effectiveSort,
    )

    return SearchUiState(
        mode = input.mode,
        activeSite = activeDescriptor,
        browseOnly = singleMode && activePlugin != null && searchSource == null,
        searchesPeople = singleMode && searchSource.hasPeopleDirectory(scope.supportedScopes),
        mediaKinds = mediaKinds,
        mediaKind = mediaKind,
        allSites = settings.sortSitesByUsage(allDescriptors) { it.id },
        searchableSites = settings.sortSitesByUsage(searchableDescriptors) { it.id },
        pinnedSiteIds = settings.pinnedSiteIds,
        dynamicSiteSorting = settings.dynamicSiteSorting,
        siteOpenCounts = settings.siteOpenCounts,
        startupDefaultSiteId = settings.startupDefaultSiteId,
        query = input.query,
        submittedQuery = input.submittedQuery,
        scope = scope.effectiveScope,
        supportedScopes = scope.supportedScopes,
        supportedFilters = if (mediaKind?.isGallery == true) {
            scope.supportedFilters - AdvancedFilterField.DURATION
        } else scope.supportedFilters,
        supportsExcludeTags = scope.supportsExcludeTags,
        supportsLanguageFilter = scope.supportsLanguage,
        sort = plan.effectiveSort,
        availableSorts = plan.availableSorts,
        nativeSorts = plan.nativeSorts,
        localSorts = plan.localSorts,
        isLocalSortActive = plan.isLocalSortActive,
        comicLanguage = effectiveLanguage,
        hasExplicitSearchLanguage = input.hasExplicitSearchLanguage(activePlugin, effectiveLanguage),
        advancedFilters = advancedFilters,
        tagSuggestions = suggestions,
        trendingTags = rankedTags.take(SearchViewModel.MAX_TRENDING_TAGS),
        hotTagRanking = rankedTags.take(SearchViewModel.MAX_HOT_TAG_RANKING),
        hotWorksRanking = hotWorks,
        isLoadingDiscovery = showDiscovery && discovery?.isLoading == true,
        searchHistory = db.history?.takeIf { it.siteId == input.mode.historySiteId(activeSiteId) }?.entries.orEmpty(),
        savedSearches = db.savedSearches.filter { it.matchesSource(input.mode, activeSiteId, singleCrossSource) },
        singleSiteItems = singleSlice.items,
        singleSiteIsDirectory = singleSlice.aligned && single.isDirectoryResults,
        singleSiteLoading = singleSlice.aligned && single.isLoading,
        singleSiteLoadingMore = singleSlice.aligned && single.isLoadingMore,
        singleSiteHasMore = singleSlice.aligned && single.hasMore,
        singleSiteAuthRequired = singleSlice.aligned && single.authRequired,
        singleSiteError = if (singleSlice.aligned) single.errorMessage else null,
        singleSiteConnectionIssue = singleSlice.aligned && single.connectionIssue,
        singleSitePaginationError = if (singleSlice.aligned) single.paginationErrorMessage else null,
        singleSiteFallbackHint = single.fallbackHint?.takeIf { singleSlice.aligned },
        hasSearchedSingleSite = singleSlice.aligned && single.hasSearched,
        singleSiteFilteredOutCount = singleSlice.filteredOutCount,
        selectedCrossSiteIds = selectedCrossIds,
        crossSiteBuckets = orderedCrossBuckets,
        crossSiteMediaItems = mixedMediaItems,
        crossSiteDirectoryBuckets = directoryBuckets,
        crossSiteFilterSiteId = activeFilterSite,
        hasSearchedCrossSite = !singleMode && cross.hasSearched,
        watchProgressMap = db.watchProgressMap,
        readingProgressMap = db.readingProgressMap,
        watchLaterKeys = db.watchLaterKeys,
        showSearchTutorial = !settings.hasSeenTutorial(com.raven.app.core.model.FeatureTutorialIds.SEARCH_DISCOVER),
        lastSavedSearchNotice = input.lastSavedNotice,
    )
}

private fun SavedSearch.matchesSource(mode: SearchMode, activeSiteId: SiteId, singleSource: SiteDescriptor?): Boolean {
    if (mode == SearchMode.SINGLE_SITE) return siteIds.isEmpty() || siteIds.singleOrNull() == activeSiteId
    val matchesSingleSource = singleSource != null && siteIds.singleOrNull() == singleSource.id &&
        (mediaKind == null || mediaKind == singleSource.primaryKind)
    return (siteIds.size > 1 || matchesSingleSource) && parseSearchTagExclusions(query).query.isNotEmpty()
}

private class SearchScopeSupport(
    val supportedScopes: List<SearchScope>,
    val effectiveScope: SearchScope,
    val supportsExcludeTags: Boolean,
    val supportedFilters: Set<AdvancedFilterField>,
    val supportsLanguage: Boolean,
)

private fun scopeSupport(
    input: SearchInputState,
    searchSource: SearchSource?,
    activeDescriptor: SiteDescriptor?,
): SearchScopeSupport {
    val declaredScopes = searchSource?.supportedScopes.orEmpty()
    val supportedScopes = SearchScope.entries.filter { it in declaredScopes }.ifEmpty { listOf(SearchScope.ALL) }
    val effectiveScope = input.scope.takeIf { it in supportedScopes } ?: supportedScopes.first()
    val supportsExcludeTags = input.mode == SearchMode.SINGLE_SITE &&
        searchSource?.supportsExcludeTags(effectiveScope) == true
    val declaredFilters = searchSource?.supportedFilters.orEmpty()
    val supportedFilters = if (supportsExcludeTags) {
        declaredFilters
    } else {
        declaredFilters - AdvancedFilterField.EXCLUDE_TAGS
    }
    val supportsLanguage = activeDescriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true ||
        AdvancedFilterField.LANGUAGE in supportedFilters
    return SearchScopeSupport(supportedScopes, effectiveScope, supportsExcludeTags, supportedFilters, supportsLanguage)
}

private class SearchSortPlan(
    val nativeSorts: List<FeedSort>,
    val localSorts: List<FeedSort>,
    val availableSorts: List<FeedSort>,
    val effectiveSort: FeedSort,
    val isLocalSortActive: Boolean,
)

private fun sortPlan(
    input: SearchInputState,
    activePlugin: SitePlugin?,
    resultKind: MediaKind?,
    effectiveScope: SearchScope,
): SearchSortPlan {
    val singleNativeSorts = SearchViewModel.resolveNativeSearchSorts(activePlugin, effectiveScope)
    val singleLocalSorts = SearchViewModel.buildLocalFallbackSorts(
        primaryKind = resultKind,
        nativeSorts = singleNativeSorts,
    )
    val nativeSorts = if (input.mode == SearchMode.SINGLE_SITE) singleNativeSorts else SearchViewModel.CROSS_SITE_SORTS
    val localSorts = if (input.mode == SearchMode.SINGLE_SITE) singleLocalSorts else emptyList()
    val availableSorts = nativeSorts + localSorts
    val effectiveSort = when {
        input.sort == FeedSort.DEFAULT -> nativeSorts.first()
        input.sort in availableSorts -> input.sort
        else -> nativeSorts.first()
    }
    val isLocalSortActive = input.mode == SearchMode.SINGLE_SITE && effectiveSort !in singleNativeSorts
    return SearchSortPlan(nativeSorts, localSorts, availableSorts, effectiveSort, isLocalSortActive)
}

/** TagDictionary live suggestions from the active trailing query token. */
private fun tagSuggestions(
    input: SearchInputState,
    supportsExcludeTags: Boolean,
    tagDictionary: TagDictionary,
): List<TagSuggestion> {
    val activeToken = extractLastQueryToken(input.query)
    val alreadySubmitted = input.submittedQuery.isNotBlank() && input.query.trim() == input.submittedQuery
    if (activeToken.isEmpty() || alreadySubmitted) return emptyList()
    if (!supportsExcludeTags && activeToken.startsWith('-')) return emptyList()
    return tagDictionary.suggest(activeToken, limit = 8)
}

private class SingleSiteSlice(val items: List<MediaItem>, val filteredOutCount: Int, val aligned: Boolean)

private fun singleSiteSlice(
    single: SingleSiteResultState,
    activeSiteId: SiteId,
    credentialEpoch: (SiteId) -> Long,
    dateFiltered: (List<MediaItem>) -> List<MediaItem>,
    isLocalSortActive: Boolean,
    effectiveSort: FeedSort,
    tagDictionary: TagDictionary,
    translateTags: Boolean,
): SingleSiteSlice {
    val aligned = single.siteId == activeSiteId && single.authEpoch == credentialEpoch(activeSiteId)
    if (!aligned) return SingleSiteSlice(emptyList(), 0, false)
    val base = dateFiltered(single.rawItems).withLocalizedTags(tagDictionary, translateTags)
    val filteredOut = (single.rawItems.size - base.size).coerceAtLeast(0)
    val items = if (isLocalSortActive && !single.isDirectoryResults) {
        sortMediaItemsClientSide(base, effectiveSort)
    } else {
        base
    }
    return SingleSiteSlice(items, filteredOut, true)
}

private fun dateFilter(hasDateFilter: Boolean, advancedFilters: AdvancedSearchFilters): (List<MediaItem>) -> List<MediaItem> =
    if (hasDateFilter) {
        { items -> items.filter { it.matchesSearchDate(advancedFilters) } }
    } else {
        { items -> items }
    }

private fun resolveCrossBuckets(
    selectedCrossIds: List<SiteId>,
    cross: CrossSiteResultState,
    credentialEpoch: (SiteId) -> Long,
    dateFiltered: (List<MediaItem>) -> List<MediaItem>,
    tagDictionary: TagDictionary,
    translateTags: Boolean,
): List<CrossSiteBucketState> = selectedCrossIds.mapNotNull { id ->
    val rawBucket = cross.bucketsBySite[id] ?: return@mapNotNull null
    if (rawBucket.authEpoch != credentialEpoch(id)) {
        return@mapNotNull CrossSiteBucketState(site = rawBucket.site, status = CrossSiteStatus.ERROR)
    }
    val items = dateFiltered(rawBucket.items)
    val isEmptyResult = rawBucket.status == CrossSiteStatus.SUCCESS && items.isEmpty() && !rawBucket.hasMore
    rawBucket.copy(
        status = if (isEmptyResult) CrossSiteStatus.EMPTY else rawBucket.status,
        items = items.withLocalizedTags(tagDictionary, translateTags),
    )
}

private fun mixedMediaItems(
    resultOrder: List<String>,
    buckets: List<CrossSiteBucketState>,
    effectiveSort: FeedSort,
): List<MediaItem> {
    if (effectiveSort != FeedSort.RELEVANCE && effectiveSort != FeedSort.DEFAULT) {
        return sortMediaItemsClientSide(interleaveCrossSiteBuckets(buckets), effectiveSort)
    }
    if (buckets.size <= 1) return buckets.firstOrNull()?.items.orEmpty()
    val visibleItems = buckets.flatMap { it.items }.associateBy { it.browseKey }
    return resultOrder.mapNotNull(visibleItems::get)
}

private fun SearchSource?.hasPeopleDirectory(scopes: Collection<SearchScope>): Boolean =
    this != null && isDirectorySearch(SearchScope.ALL) &&
        !isDirectorySearch(SearchScope.AUTHOR) && SearchScope.CHARACTER in scopes
