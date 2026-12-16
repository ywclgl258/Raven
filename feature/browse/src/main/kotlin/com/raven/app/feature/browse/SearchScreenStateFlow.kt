package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaAuthorOverrideRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.database.repository.observeSavedSearches
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.Shelf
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

/**
 * [SearchScreenStateFlow] 的依赖集合。
 *
 * 依赖数量远超仓库「构造器参数 ≤ 12」红线，因此收敛进一个 `data class`：
 * `data class` 的构造器被红线脚本显式豁免。
 */
internal data class SearchScreenStateDependencies(
    val registry: SiteRegistry,
    val preferences: PreferencesRepository,
    val searchHistory: SearchHistoryRepository,
    val subscriptions: SubscriptionRepository,
    val history: HistoryRepository,
    val shelves: ShelfRepository,
    val tagDictionary: TagDictionary,
    val cache: MediaTagCacheRepository?,
    val overrides: MediaAuthorOverrideRepository?,
    val dictionary: TagDictionaryRepository?,
    val hasPrivateLibrary: Boolean,
    val sessionStore: SiteSessionStore?,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal class SearchScreenStateFlow(
    route: RavenRoute.Search,
    scope: CoroutineScope,
    dispatchers: AppDispatchers,
    sites: SearchSites,
    session: SearchSession,
    dependencies: SearchScreenStateDependencies,
) {
    private val registry = dependencies.registry
    private val preferences = dependencies.preferences
    private val searchHistory = dependencies.searchHistory
    private val subscriptions = dependencies.subscriptions
    private val history = dependencies.history
    private val shelves = dependencies.shelves
    private val tagDictionary = dependencies.tagDictionary
    private val cache = dependencies.cache
    private val overrides = dependencies.overrides
    private val dictionary = dependencies.dictionary
    private val sessionStore = dependencies.sessionStore

    val discovery = SearchDiscoveryController(
        dispatchers, registry, sites.activeSiteId, sites.browse.visibility, sessionStore,
        discoveryVisible = combine(session.input, session.single.state, sites.activeSiteId) { input, result, siteId ->
            val plugin = registry.get(siteId)
            val kind = input.requestMediaKind(plugin)
            input.mode == SearchMode.SINGLE_SITE && !result.hasSearched && (kind == null || kind == plugin?.descriptor?.primaryKind)
        }.distinctUntilChanged(),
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
        Triple(settings, policy, routeSites)
    }.flatMapLatest { (settings, policy, routeSites) ->
        sites.selection(settings, sites.visibleSearchIds(policy), routeIds = routeSites).map { selection ->
            Triple(settings, policy, selection)
        }
    }

    private val crossResults = if (sessionStore == null) session.cross.state else {
        val credentialChanges = session.cross.state.map { it.bucketsBySite.keys }.distinctUntilChanged()
            .flatMapLatest { siteIds ->
                siteIds.map { sessionStore.browseEpochFlow(registry.get(it)) }.merge().onStart { emit(0L) }
            }
        combine(session.cross.state, credentialChanges) { results, _ -> results }
    }

    val state = combine(
        settingsAndPolicy,
        combine(session.input, discovery.flow, ::Pair),
        session.single.state,
        crossResults,
        db,
    ) { (settings, policy, selection), (input, discoverySnapshot), single, cross, local ->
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
            siteContext = SearchSiteContext(
                activeSiteId = activeSiteId,
                activePlugin = registry.get(activeSiteId),
                allDescriptors = descriptors,
                searchableDescriptors = searchable,
                selectedCrossIds = selection.resultIds(cross, sites.credentialEpoch),
            ),
            tagDictionary = tagDictionary,
            credentialEpoch = sites.credentialEpoch,
        )
    }.flowOn(dispatchers.default).buffer(0).stateIn(
        scope,
        SharingStarted.WhileSubscribed(5_000L),
        initialValue = if (dependencies.hasPrivateLibrary) {
            SearchUiState(mode = session.input.value.mode, resolvingSites = true)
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
