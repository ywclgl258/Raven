package com.raven.app.feature.browse

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.parseSearchTagExclusions
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin

/**
 * Pure projection of the search inputs, discovery snapshot, per-mode runner results and DB slices
 * into [SearchUiState].
 *
 * Extracted from `SearchViewModel.kt` so the state derivation can be read and reasoned about on its
 * own; the ViewModel still owns the flows and the mutable inputs feeding this function.
 */
internal fun buildSearchUiState(
    settings: AppSettings,
    input: SearchInputState,
    discovery: SiteDiscoverySnapshot?,
    single: SingleSiteResultState,
    cross: CrossSiteResultState,
    db: SearchDbContext,
    activeSiteId: SiteId,
    activePlugin: SitePlugin?,
    allDescriptors: List<SiteDescriptor>,
    searchableDescriptors: List<SiteDescriptor>,
    searchableIdSet: Set<SiteId>,
    tagDictionary: TagDictionary,
    credentialEpoch: (SiteId) -> Long,
): SearchUiState {
    val activeDescriptor = activePlugin?.descriptor
    val searchSource = activePlugin?.searchSource
    val translateTags = settings.translateTags

    val declaredScopes = searchSource?.supportedScopes.orEmpty()
    val supportedScopes = SearchScope.entries.filter { it in declaredScopes }.ifEmpty { listOf(SearchScope.ALL) }
    val effectiveScope = input.scope.takeIf { it in supportedScopes } ?: supportedScopes.first()

    val supportsExcludeTags = input.mode == SearchMode.SINGLE_SITE &&
        searchSource?.supportsExcludeTags(effectiveScope) == true
    val declaredFilters = searchSource?.supportedFilters.orEmpty()
    val supportedFilters = if (!supportsExcludeTags && AdvancedFilterField.EXCLUDE_TAGS in declaredFilters) {
        declaredFilters - AdvancedFilterField.EXCLUDE_TAGS
    } else {
        declaredFilters
    }
    val advancedFilters = input.advancedFilters.withExcludeTagSupport(supportsExcludeTags)
    val supportsLang = activeDescriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true ||
        AdvancedFilterField.LANGUAGE in supportedFilters
    val effectiveLanguage = if (supportsLang) {
        input.languageOverride ?: settings.languageFor(activeSiteId)
    } else {
        ComicLanguage.ALL
    }

    val singleNativeSorts = SearchViewModel.resolveNativeSearchSorts(activePlugin, effectiveScope)
    val singleLocalSorts = SearchViewModel.buildLocalFallbackSorts(
        primaryKind = activeDescriptor?.primaryKind,
        nativeSorts = singleNativeSorts,
    )
    val nativeSorts = when (input.mode) {
        SearchMode.SINGLE_SITE -> singleNativeSorts
        SearchMode.CROSS_SITE -> SearchViewModel.CROSS_SITE_SORTS
    }
    val localSorts = when (input.mode) {
        SearchMode.SINGLE_SITE -> singleLocalSorts
        SearchMode.CROSS_SITE -> emptyList()
    }
    val availableSorts = nativeSorts + localSorts
    val effectiveSort = when {
        input.sort == FeedSort.DEFAULT -> nativeSorts.first()
        input.sort in availableSorts -> input.sort
        else -> nativeSorts.first()
    }
    val isLocalSortActive = input.mode == SearchMode.SINGLE_SITE && effectiveSort !in singleNativeSorts

    // TagDictionary live suggestions from active trailing query token (hidden once query matches submitted)
    val activeToken = extractLastQueryToken(input.query)
    val queryAlreadySubmitted = input.submittedQuery.isNotBlank() &&
        input.query.trim() == input.submittedQuery
    val suggestions = if (activeToken.isNotEmpty() && !queryAlreadySubmitted &&
        (supportsExcludeTags || !activeToken.startsWith('-'))
    ) {
        tagDictionary.suggest(activeToken, limit = 8)
    } else {
        emptyList()
    }

    val cachedTags = db.cachedTagsByKey
    val hasDateFilter = advancedFilters.hasDateFilter

    val singleAligned = single.siteId == activeSiteId && single.authEpoch == credentialEpoch(activeSiteId)
    val baseSingleItems = if (singleAligned) {
        val items = if (hasDateFilter) {
            single.rawItems.filter { it.matchesSearchDate(advancedFilters) }
        } else {
            single.rawItems
        }
        items.withLocalizedTags(tagDictionary, translateTags)
    } else {
        emptyList()
    }
    val singleFilteredOutCount = if (singleAligned) {
        (single.rawItems.size - baseSingleItems.size).coerceAtLeast(0)
    } else {
        0
    }
    val filteredSingleItems = if (isLocalSortActive && !single.isDirectoryResults) {
        sortMediaItemsClientSide(baseSingleItems, effectiveSort)
    } else {
        baseSingleItems
    }

    // Selected cross-site sources: empty persisted list means ALL searchable sites
    val selectedCrossIds = settings.crossSearchSiteIds
        .filter { it in searchableIdSet }
        .ifEmpty { searchableDescriptors.map { it.id } }
    val singleCrossSource = selectedCrossIds.singleOrNull()

    val orderedCrossBuckets = selectedCrossIds.mapNotNull { id ->
        val rawBucket = cross.bucketsBySite[id] ?: return@mapNotNull null
        if (rawBucket.authEpoch != credentialEpoch(id)) {
            return@mapNotNull CrossSiteBucketState(site = rawBucket.site, status = CrossSiteStatus.ERROR)
        }
        val items = if (hasDateFilter) {
            rawBucket.items.filter { it.matchesSearchDate(advancedFilters) }
        } else {
            rawBucket.items
        }
        val effectiveStatus = if (rawBucket.status == CrossSiteStatus.SUCCESS && items.isEmpty() && !rawBucket.hasMore) {
            CrossSiteStatus.EMPTY
        } else {
            rawBucket.status
        }
        rawBucket.copy(
            status = effectiveStatus,
            items = items.withLocalizedTags(tagDictionary, translateTags),
        )
    }

    val hotWorks = discovery?.works.orEmpty()
        .distinctBy { it.compositeKey }
        .take(SearchViewModel.MAX_HOT_WORKS_RANKING)
        .withLocalizedTags(tagDictionary, translateTags)

    val rankedTags = buildTrendingTags(
        siteId = activeSiteId,
        works = hotWorks,
        cachedTagsByKey = cachedTags,
        translateTags = translateTags,
        tagDictionary = tagDictionary,
    )

    val directoryBuckets = orderedCrossBuckets.filter { it.isDirectorySearch }
    val mediaBuckets = orderedCrossBuckets.filterNot { it.isDirectorySearch }
    val activeFilterSite = input.crossSiteFilterSiteId?.takeIf { filterId ->
        mediaBuckets.any { it.site.id == filterId }
    }
    val visibleMediaBuckets = if (activeFilterSite != null) {
        mediaBuckets.filter { it.site.id == activeFilterSite }
    } else {
        mediaBuckets
    }
    val interleavedMediaItems = interleaveCrossSiteBuckets(visibleMediaBuckets)
    val mixedMediaItems = if (
        input.mode == SearchMode.CROSS_SITE &&
        effectiveSort != FeedSort.RELEVANCE &&
        effectiveSort != FeedSort.DEFAULT
    ) {
        sortMediaItemsClientSide(interleavedMediaItems, effectiveSort)
    } else {
        interleavedMediaItems
    }

    return SearchUiState(
        mode = input.mode,
        activeSite = activeDescriptor,
        allSites = settings.sortSitesByUsage(allDescriptors) { it.id },
        searchableSites = settings.sortSitesByUsage(searchableDescriptors) { it.id },
        pinnedSiteIds = settings.pinnedSiteIds,
        dynamicSiteSorting = settings.dynamicSiteSorting,
        siteOpenCounts = settings.siteOpenCounts,
        startupDefaultSiteId = settings.startupDefaultSiteId,
        query = input.query,
        submittedQuery = input.submittedQuery,
        scope = effectiveScope,
        supportedScopes = supportedScopes,
        supportedFilters = supportedFilters,
        supportsExcludeTags = supportsExcludeTags,
        supportsLanguageFilter = supportsLang,
        sort = effectiveSort,
        availableSorts = availableSorts,
        nativeSorts = nativeSorts,
        localSorts = localSorts,
        isLocalSortActive = isLocalSortActive,
        comicLanguage = effectiveLanguage,
        advancedFilters = advancedFilters,
        tagSuggestions = suggestions,
        trendingTags = rankedTags.take(SearchViewModel.MAX_TRENDING_TAGS),
        hotTagRanking = rankedTags.take(SearchViewModel.MAX_HOT_TAG_RANKING),
        hotWorksRanking = hotWorks,
        isLoadingDiscovery = discovery?.isLoading == true,
        searchHistory = db.history?.takeIf { it.siteId == input.mode.historySiteId(activeSiteId) }?.entries.orEmpty(),
        savedSearches = when (input.mode) {
            SearchMode.SINGLE_SITE -> db.savedSearches.filter { recipe ->
                recipe.siteIds.isEmpty() || recipe.siteIds.singleOrNull() == activeSiteId
            }
            SearchMode.CROSS_SITE -> db.savedSearches.filter { recipe ->
                (recipe.siteIds.size > 1 || (singleCrossSource != null && recipe.siteIds.singleOrNull() == singleCrossSource)) &&
                    parseSearchTagExclusions(recipe.query).query.isNotEmpty()
            }
        },
        singleSiteItems = filteredSingleItems,
        singleSiteIsDirectory = singleAligned && single.isDirectoryResults,
        singleSiteLoading = singleAligned && single.isLoading,
        singleSiteLoadingMore = singleAligned && single.isLoadingMore,
        singleSiteHasMore = singleAligned && single.hasMore,
        singleSiteAuthRequired = singleAligned && single.authRequired,
        singleSiteError = if (singleAligned) single.errorMessage else null,
        singleSiteConnectionIssue = singleAligned && single.connectionIssue,
        singleSitePaginationError = if (singleAligned) single.paginationErrorMessage else null,
        hasSearchedSingleSite = singleAligned && single.hasSearched,
        singleSiteFilteredOutCount = singleFilteredOutCount,
        selectedCrossSiteIds = selectedCrossIds,
        crossSiteBuckets = orderedCrossBuckets,
        crossSiteMediaItems = mixedMediaItems,
        crossSiteDirectoryBuckets = directoryBuckets,
        crossSiteFilterSiteId = activeFilterSite,
        hasSearchedCrossSite = cross.hasSearched,
        watchProgressMap = db.watchProgressMap,
        readingProgressMap = db.readingProgressMap,
        watchLaterKeys = db.watchLaterKeys,
        showSearchTutorial = !settings.hasSeenTutorial(com.raven.app.core.model.FeatureTutorialIds.SEARCH_DISCOVER),
        lastSavedSearchNotice = input.lastSavedNotice,
    )
}
