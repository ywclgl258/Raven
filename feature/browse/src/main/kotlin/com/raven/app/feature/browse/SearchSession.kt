package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.parseSearchTagExclusions
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class SearchSession(
    route: RavenRoute.Search,
    private val scope: CoroutineScope,
    dispatchers: AppDispatchers,
    private val registry: SiteRegistry,
    private val preferences: PreferencesRepository,
    private val history: SearchHistoryRepository,
    private val privateLibrary: PrivateLibraryAccess?,
    private val sites: SearchSites,
    sessionStore: SiteSessionStore?,
    networkConnected: StateFlow<Boolean>?,
    private val homeSearch: HomeSearchContext? = null,
    private val tagDictionary: TagDictionary = TagDictionary.default,
    routeEpoch: StateFlow<Long>? = null,
) {
    val input = MutableStateFlow(
        SearchInputState(
            mode = if (route.crossSite) SearchMode.CROSS_SITE else SearchMode.SINGLE_SITE,
            query = route.initialQuery?.trim() ?: homeSearch?.query.orEmpty(),
            mediaKind = sites.initialSingleKind,
        ),
    )
    // Invalidates a submit that's still preparing settings or history when a newer intent arrives.
    private var generation = 0L
    private var submitJob: Job? = null
    val single = SingleSiteSearchRunner(
        scope, dispatchers, registry, currentGeneration = { generation }, sessionStore = sessionStore,
        networkConnected = networkConnected, routeEpoch = routeEpoch,
        onDiscoveryFallback = {
            // Exclude-only query on a site without exclude support returns to discovery: drop the
            // stale submitted query so the search field no longer claims a search ran.
            input.update { current ->
                val terms = parseSearchTagExclusions(current.submittedQuery.trim())
                if (terms.query.isBlank() && terms.excludeTags.isNotEmpty()) current.copy(submittedQuery = "") else current
            }
        },
        tagDictionary = tagDictionary,
    )
    val cross = CrossSiteSearchRunner(
        scope, dispatchers, registry, currentGeneration = { generation },
        sessionStore = sessionStore, networkConnected = networkConnected, routeEpoch = routeEpoch,
        onFallback = ::retryCrossSite, tagDictionary = tagDictionary,
    )

    fun rememberHomeQuery(overrideSingleSiteId: SiteId? = null) {
        val draft = homeSearch ?: return
        val snapshot = input.value
        if (snapshot.mode != SearchMode.SINGLE_SITE) return
        val selected = overrideSingleSiteId ?: sites.selectedSiteId(draft.key.siteId) ?: return
        val activeSiteId = sites.browse.resolve(selected)
        if (activeSiteId == draft.key.siteId && snapshot.requestMediaKind(registry.get(activeSiteId)) == draft.key.kind) {
            draft.query = snapshot.query
        }
    }

    fun cancelPending() {
        generation++
        submitJob?.cancel()
        single.cancel()
        cross.cancelAll()
    }

    fun resetResults(mode: SearchMode, siteId: SiteId?) {
        cancelPending()
        if (mode == SearchMode.CROSS_SITE) cross.reset() else single.reset(siteId)
    }

    fun submit(
        overrideMode: SearchMode? = null,
        overrideSingleSiteId: SiteId? = null,
        overrideCrossSiteIds: List<SiteId>? = null,
    ) {
        val snapshot = input.value
        val mode = overrideMode ?: snapshot.mode
        if (mode == SearchMode.SINGLE_SITE) rememberHomeQuery(overrideSingleSiteId)
        val query = snapshot.query.trim()
        val terms = parseSearchTagExclusions(query)
        val executionQuery = if (mode == SearchMode.CROSS_SITE) terms.query else query
        if (executionQuery.isEmpty() && snapshot.advancedFilters.isEmpty && !snapshot.hasLanguageFilter()) return

        input.update { it.copy(submittedQuery = query, crossSiteFilterSiteId = null) }
        val submittedGeneration = ++generation
        submitJob?.cancel()
        submitJob = scope.launch {
            val settings = preferences.currentSettings()
            if (submittedGeneration != generation) return@launch
            val policy = privateLibrary?.current()
            val activeSiteId = overrideSingleSiteId ?: sites.resolve(settings, policy = policy)
            val allowed = sites.visibleSearchIds(policy)
            if (mode == SearchMode.SINGLE_SITE && sites.browse.visible(policy).none { it.id == activeSiteId }) return@launch
            if (mode == SearchMode.CROSS_SITE && allowed.isEmpty()) return@launch
            val historySiteId = if (mode == SearchMode.CROSS_SITE) SiteId.GLOBAL else activeSiteId
            val incognito = if (mode == SearchMode.CROSS_SITE) settings.incognitoMode else settings.isIncognitoForSite(activeSiteId)
            val historyQuery = if (mode == SearchMode.CROSS_SITE) terms.query else query
            if (historyQuery.isNotEmpty() && !incognito) history.recordSearch(historySiteId, historyQuery, snapshot.scope)
            ensureActive()
            if (submittedGeneration != generation) return@launch

            when (mode) {
                SearchMode.SINGLE_SITE -> single.start(
                    targetSiteId = activeSiteId,
                    terms = terms,
                    inputSnapshot = snapshot.copy(mode = mode),
                    siteLanguage = settings.languageFor(activeSiteId),
                    generation = submittedGeneration,
                )
                SearchMode.CROSS_SITE -> cross.start(
                    selection = sites.selection(settings, allowed, overrideIds = overrideCrossSiteIds).first(),
                    input = snapshot.copy(
                        mode = mode, mediaKind = null, query = executionQuery,
                        sort = snapshot.sort.crossSiteCompatibleSort(),
                    ),
                    siteLanguages = settings.siteLanguages,
                    generation = submittedGeneration,
                )
            }
        }
    }

    fun loadNextSingleSitePage() {
        if (sites.browse.visible().any { it.id == single.current().siteId }) single.loadNextPage()
    }

    fun retryCrossSite(siteId: SiteId) {
        if (sites.visibleSearchable().any { it.id == siteId }) cross.retry(siteId)
    }

    fun loadMoreCrossSite(siteId: SiteId) {
        if (sites.visibleSearchable().any { it.id == siteId }) cross.loadMore(siteId)
    }
}
