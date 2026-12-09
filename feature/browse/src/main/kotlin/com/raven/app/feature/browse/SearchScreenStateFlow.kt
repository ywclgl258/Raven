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
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import com.raven.app.core.database.repository.observeSavedSearches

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
    overrides: com.raven.app.core.database.repository.MediaAuthorOverrideRepository?,
    dictionary: TagDictionaryRepository?,
    sites: SearchSites,
    session: SearchSession,
    hasPrivateLibrary: Boolean,
    sessionStore: SiteSessionStore?,
) {
    val discovery = SearchDiscoveryController(
        dispatchers, registry, sites.activeSiteId, sites.browse.visibility, sessionStore,
    )

    private val recentHistory = combine(
        session.input.map { it.mode }.distinctUntilChanged(),
        sites.activeSiteId,
        SearchMode::historySiteId,
    ).distinctUntilChanged().flatMapLatest { siteId ->
        if (siteId == null) return@flatMapLatest flowOf(null)
        searchHistory.observeBySite(siteId, limit = SearchViewModel.MAX_HISTORY_CHIPS)
            .map { SearchRecentHistory(siteId, it) }
            .onStart { emit(SearchRecentHistory(siteId)) }
    }.buffer(0)
    private val watchProgress = history.observeAllWatchProgress()
        .map { entries -> entries.associate { it.compositeKey to it.progressFraction } }
    private val readingProgress = history.observeAllReadingProgress()
        .map { entries -> entries.associate { it.compositeKey to it.progressFraction } }
    private val tagCacheFlow = combine(
        cache?.observeAllTags() ?: flowOf(emptyMap()),
        overrides?.observeAll() ?: flowOf(emptyMap()),
    ) { cached, override ->
        // Author override supersedes the site-provided author tag for local matching/ranking.
        if (override.isEmpty()) cached
        else cached.toMutableMap().apply {
            override.forEach { (key, authors) ->
                put(key, com.raven.app.core.common.EffectiveWorkTags.searchableTags(get(key).orEmpty(), authors))
            }
        }
    }
    private val bottomDb = combine(
        watchProgress,
        readingProgress,
        shelves.observeShelfItemKeys(Shelf.WATCH_LATER_ID),
        tagCacheFlow,
        dictionary?.observeRevision() ?: flowOf(0L),
        ::SearchBottomDbSlice,
    )
    private val db = combine(recentHistory, subscriptions.observeSavedSearches(), bottomDb) { recent, saved, progress ->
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

    private val crossResults = if (sessionStore == null) session.cross.state else {
        val credentialChanges = session.cross.state.map { it.bucketsBySite.keys }.distinctUntilChanged()
            .flatMapLatest { siteIds ->
                siteIds.map { sessionStore.browseEpochFlow(registry.get(it)) }.merge().onStart { emit(0L) }
            }
        combine(session.cross.state, credentialChanges) { results, _ -> results }
    }
    private val credentialEpoch: (SiteId) -> Long = { sessionStore.browseEpoch(registry.get(it)) }

    val state = combine(
        settingsAndPolicy,
        combine(session.input, discovery.flow, ::Pair),
        session.single.state,
        crossResults,
        db,
    ) { (settings, policy), (input, discoverySnapshot), single, cross, local ->
        val descriptors = sites.browse.visible(policy)
        if (sites.browse.all.isNotEmpty() && descriptors.isEmpty()) return@combine SearchUiState(mode = input.mode)
        val searchable = sites.visibleSearchable(policy)
        val activeSiteId = sites.resolve(settings, policy = policy)
        buildSearchUiState(
            settings = settings,
            input = input,
            discovery = discovery.snapshotFor(activeSiteId, discoverySnapshot),
            single = single,
            cross = cross,
            db = local,
            activeSiteId = activeSiteId,
            activePlugin = registry.get(activeSiteId),
            allDescriptors = descriptors,
            searchableDescriptors = searchable,
            searchableIdSet = searchable.mapTo(HashSet()) { it.id },
            tagDictionary = tagDictionary,
            credentialEpoch = credentialEpoch,
        )
    }.flowOn(dispatchers.default).buffer(0).stateIn(
        scope,
        SharingStarted.WhileSubscribed(5_000L),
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
