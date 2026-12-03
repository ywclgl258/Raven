package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.Shelf
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@OptIn(ExperimentalCoroutinesApi::class)
internal class SearchScreenStateFlow(
    route: RavenRoute.Search,
    scope: CoroutineScope,
    dispatchers: AppDispatchers,
    registry: SiteRegistry,
    preferences: PreferencesRepository,
    searchHistory: SearchHistoryRepository,
    subscriptions: SubscriptionRepository,
    history: HistoryRepository,
    shelves: ShelfRepository,
    tagDictionary: TagDictionary,
    cache: MediaTagCacheRepository?,
    dictionary: TagDictionaryRepository?,
    sites: SearchSites,
    session: SearchSession,
    hasPrivateLibrary: Boolean,
) {
    val discovery = SearchDiscoveryController(
        dispatchers, registry, sites.activeSiteId, sites.browse.visibility,
    )

    private val mergedHistory = searchHistory.observeAll(limit = SearchViewModel.MAX_HISTORY_CHIPS)
        .map { mergeSearchHistoryEntries(it, limit = SearchViewModel.MAX_HISTORY_CHIPS) }
    private val watchProgress = history.observeAllWatchProgress()
        .map { entries -> entries.associate { it.compositeKey to it.progressFraction } }
    private val readingProgress = history.observeAllReadingProgress()
        .map { entries -> entries.associate { it.compositeKey to it.progressFraction } }
    private val bottomDb = combine(
        watchProgress,
        readingProgress,
        shelves.observeShelfItemKeys(Shelf.WATCH_LATER_ID),
        cache?.observeAllTags() ?: flowOf(emptyMap()),
        dictionary?.observeRevision() ?: flowOf(0L),
        ::SearchBottomDbSlice,
    )
    private val db = combine(mergedHistory, subscriptions.observeSavedSearches(), bottomDb) { recent, saved, progress ->
        SearchDbContext(
            history = recent,
            savedSearches = saved,
            cachedTagsByKey = progress.cachedTagsByKey,
            watchProgressMap = progress.watchProgressMap,
            readingProgressMap = progress.readingProgressMap,
            watchLaterKeys = progress.watchLaterKeys,
            dictRevision = progress.dictRevision,
        )
    }

    private val settingsAndPolicy = combine(preferences.settings, sites.initialCrossSiteIds, sites.browse.visibility) { settings, routeSites, policy ->
        val effective = if (routeSites == null) settings else settings.copy(crossSearchSiteIds = routeSites)
        effective to policy
    }

    val state = combine(
        settingsAndPolicy,
        combine(session.input, discovery.flow, ::Pair),
        session.single.state,
        session.cross.state,
        db,
    ) { (settings, policy), (input, discoverySnapshot), single, cross, local ->
        val descriptors = sites.browse.visible(policy)
        if (sites.browse.all.isNotEmpty() && descriptors.isEmpty()) return@combine SearchUiState(mode = input.mode)
        val searchable = sites.visibleSearchable(policy)
        val activeSiteId = sites.resolve(settings, policy = policy)
        buildSearchUiState(
            settings = settings,
            input = input,
            discovery = discoverySnapshot,
            single = single,
            cross = cross,
            db = local,
            activeSiteId = activeSiteId,
            activePlugin = registry.get(activeSiteId),
            allDescriptors = descriptors,
            searchableDescriptors = searchable,
            searchableIdSet = searchable.mapTo(HashSet()) { it.id },
            tagDictionary = tagDictionary,
        )
    }.flowOn(dispatchers.default).stateIn(
        scope,
        SharingStarted.WhileSubscribed(5_000L, replayExpirationMillis = 0),
        initialValue = if (hasPrivateLibrary) {
            SearchUiState(mode = session.input.value.mode)
        } else {
            SearchUiState(
                mode = session.input.value.mode,
                activeSite = sites.browse.all.firstOrNull(),
                allSites = sites.browse.all,
                searchableSites = sites.searchable,
                query = route.initialQuery?.trim().orEmpty(),
                selectedCrossSiteIds = sites.initialCrossSiteIds.value ?: sites.searchable.map { it.id },
            )
        },
    )
}
