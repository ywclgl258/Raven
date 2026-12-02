package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class SearchSession(
    route: RavenRoute.Search,
    private val scope: CoroutineScope,
    dispatchers: AppDispatchers,
    registry: SiteRegistry,
    private val preferences: PreferencesRepository,
    private val history: SearchHistoryRepository,
    blockedTerms: BlockedTermsRepository,
    dictionary: TagDictionary,
    mediaTagCache: MediaTagCacheRepository?,
    private val privateLibrary: PrivateLibraryAccess?,
    private val sites: SearchSites,
) {
    val input = MutableStateFlow(
        SearchInputState(
            mode = if (route.crossSite) SearchMode.CROSS_SITE else SearchMode.SINGLE_SITE,
            query = route.initialQuery?.trim().orEmpty(),
        ),
    )
    // Invalidates a submit that's still preparing settings or history when a newer intent arrives.
    private var generation = 0L
    private var submitJob: Job? = null
    val single = SingleSiteSearchRunner(
        scope, dispatchers, registry, preferences, blockedTerms, dictionary,
        inputState = { input.value }, currentGeneration = { generation }, mediaTagCache = mediaTagCache,
    )
    val cross = CrossSiteSearchRunner(
        scope, dispatchers, registry, preferences, blockedTerms, dictionary,
        inputState = { input.value }, currentGeneration = { generation },
    )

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
        val query = snapshot.query.trim()
        if (mode == SearchMode.CROSS_SITE && query.isEmpty()) return
        if (mode == SearchMode.SINGLE_SITE && query.isEmpty() && snapshot.advancedFilters.isEmpty) return

        input.update { it.copy(submittedQuery = query, crossSiteFilterSiteId = null) }
        val submittedGeneration = ++generation
        submitJob?.cancel()
        submitJob = scope.launch {
            val settings = preferences.currentSettings()
            if (submittedGeneration != generation) return@launch
            val policy = privateLibrary?.current()
            val activeSiteId = overrideSingleSiteId ?: sites.resolve(settings, policy = policy)
            val allowed = sites.visibleSearchable(policy)
            if (mode == SearchMode.SINGLE_SITE && sites.browse.visible(policy).none { it.id == activeSiteId }) return@launch
            if (mode == SearchMode.CROSS_SITE && allowed.isEmpty()) return@launch
            val selectedCross = sites.selection(settings, allowed, overrideIds = overrideCrossSiteIds)
            val historySiteId = if (mode == SearchMode.CROSS_SITE) SiteId.GLOBAL else activeSiteId
            val incognito = if (mode == SearchMode.CROSS_SITE) settings.incognitoMode else settings.isIncognitoForSite(activeSiteId)
            if (query.isNotEmpty() && !incognito) history.recordSearch(historySiteId, query, snapshot.scope)
            ensureActive()
            if (submittedGeneration != generation) return@launch

            when (mode) {
                SearchMode.SINGLE_SITE -> single.start(
                    targetSiteId = activeSiteId,
                    query = query,
                    inputSnapshot = snapshot,
                    siteLanguage = settings.languageFor(activeSiteId),
                    generation = submittedGeneration,
                )
                SearchMode.CROSS_SITE -> cross.start(
                    targetSiteIds = selectedCross,
                    query = query,
                    requestedSort = snapshot.sort.takeUnless { it == FeedSort.DEFAULT } ?: FeedSort.RELEVANCE,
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
