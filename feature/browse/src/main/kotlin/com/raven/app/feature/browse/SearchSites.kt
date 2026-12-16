package com.raven.app.feature.browse

import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class SearchSites(
    route: RavenRoute.Search,
    val browse: BrowseSiteSelection,
    dependencies: SearchViewModelDependencies,
    private val scope: CoroutineScope,
) {
    private val registry = dependencies.siteRegistry
    private val preferences = dependencies.preferencesRepository
    private val sessions = dependencies.sessionStore
    private val io = dependencies.dispatchers.io
    val credentialEpoch: (SiteId) -> Long = { sessions.browseEpoch(registry.get(it)) }
    val searchable get() = registry.allPlugins().filter { it.searchSource != null }.map { it.descriptor }
    private val mutex = Mutex()
    private val routeKind = MediaKind.entries.firstOrNull { it.name == route.initialMediaKind }
    val initialSingleKind = routeKind.takeUnless { route.crossSite }
    val initialCrossSiteIds = MutableStateFlow(
        routeKind?.takeIf { route.crossSite }
            ?.let { kind ->
                searchable.filter { site ->
                    val declared = registry.get(site.id)?.searchSource?.supportedMediaKinds.orEmpty()
                    kind in site.supportedKinds && if (declared.isEmpty()) kind == site.primaryKind else kind in declared
                }.map { it.id }
            },
    )

    // A search launched from a work targets its source until the user explicitly picks a site.
    private val sourceSiteId = route.sourceSiteId?.trim()?.takeIf { it.isNotEmpty() }
        ?.let { runCatching { SiteId.of(it) }.getOrNull() }
    private val manualSiteOverride = MutableStateFlow<SiteId?>(null)
    val activeSiteId = combine(preferences.settings, manualSiteOverride, browse.visibility, ::resolve).distinctUntilChanged()

    fun selectedSiteId(fallback: SiteId?): SiteId? = manualSiteOverride.value ?: fallback

    fun overrideSite(siteId: SiteId) {
        manualSiteOverride.value = siteId
    }

    fun resolve(
        settings: AppSettings,
        selectedSiteId: SiteId? = manualSiteOverride.value,
        policy: PrivateLibraryVisibility? = browse.policy(),
    ): SiteId = browse.resolve(selectedSiteId ?: sourceSiteId ?: settings.activeSiteId, policy)

    fun visibleSearchable(policy: PrivateLibraryVisibility? = browse.policy()) = browse.visibleFrom(searchable, policy)

    fun visibleSearchIds(policy: PrivateLibraryVisibility? = browse.policy()) =
        visibleSearchable(policy).mapTo(linkedSetOf()) { it.id }

    fun toggleCrossSearchSites(results: CrossSiteResultState, matches: (SiteDescriptor) -> Boolean) {
        scope.launch {
            mutex.withLock {
                val allowed = visibleSearchable()
                val targets = allowed.filter(matches).mapTo(linkedSetOf()) { it.id }
                if (targets.isEmpty()) return@withLock
                val allowedIds = allowed.mapTo(linkedSetOf()) { it.id }
                val current = selectedIds(preferences.currentSettings(), results, allowedIds)
                val next = if (current.containsAll(targets)) {
                    (current - targets).ifEmpty { current }
                } else {
                    (current + targets).distinct()
                }
                persist(next, allowedIds)
            }
        }
    }

    fun selectAllCrossSearchSites() {
        scope.launch {
            mutex.withLock {
                val ids = visibleSearchIds()
                persist(ids.toList(), ids)
            }
        }
    }

    fun applyCrossSearchSites(siteIds: Collection<SiteId>) {
        scope.launch { restoreCrossSearchSites(siteIds) }
    }

    suspend fun restoreCrossSearchSites(siteIds: Collection<SiteId>) {
        mutex.withLock {
            val allowedIds = visibleSearchIds()
            val cleaned = siteIds.distinct().filter { it in allowedIds }
            if (cleaned.isNotEmpty()) persist(cleaned, allowedIds)
        }
    }

    suspend fun selectedIds(
        settings: AppSettings,
        results: CrossSiteResultState,
        allowedIds: Set<SiteId> = visibleSearchIds(),
    ) = selection(settings, allowedIds).first().resultIds(results, credentialEpoch)

    fun selection(
        settings: AppSettings,
        allowedIds: Set<SiteId>,
        overrideIds: List<SiteId>? = null,
        routeIds: List<SiteId>? = initialCrossSiteIds.value,
    ): Flow<CrossSearchSelection> {
        if (overrideIds != null) return flowOf(CrossSearchSelection(overrideIds.filter { it in allowedIds }))
        if (routeIds != null) return defaults(routeIds.filter { it in allowedIds })
        val explicit = settings.crossSearchSiteIds.filter { it in allowedIds }
        return if (explicit.isEmpty()) defaults(allowedIds.toList()) else flowOf(CrossSearchSelection(explicit))
    }

    private fun defaults(ids: List<SiteId>): Flow<CrossSearchSelection> {
        val candidates = SiteId.SEARCH_FALLBACKS.mapNotNull { (preferred, fallback) ->
            if (preferred !in ids || fallback !in ids) return@mapNotNull null
            val plugin = registry.get(preferred) ?: return@mapNotNull null
            sessions.browseEpochFlow(plugin).map {
                val signedIn = withContext(io) { plugin.authProvider.channelAuthState().isAuthenticated }
                if (signedIn) preferred to fallback else null
            }
        }
        if (candidates.isEmpty()) return flowOf(CrossSearchSelection(ids))
        return combine(candidates) { pairs ->
            val fallbacks = pairs.filterNotNull().toMap()
            CrossSearchSelection(ids - fallbacks.values.toSet(), fallbacks)
        }
    }

    private suspend fun persist(siteIds: List<SiteId>, allowedIds: Set<SiteId>) {
        // Empty means automatic. Preserve an explicit "all" when it adds a public gallery.
        val all = siteIds.toSet() == allowedIds && defaults(siteIds).first().fallbacks.isEmpty()
        preferences.sites.setCrossSearchSiteIds(if (all) emptyList() else siteIds)
        initialCrossSiteIds.value = null
    }
}
