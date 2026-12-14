package com.raven.app.feature.browse

import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class SearchSites(
    route: RavenRoute.Search,
    private val registry: SiteRegistry,
    val browse: BrowseSiteSelection,
    private val preferences: PreferencesRepository,
    private val scope: CoroutineScope,
) {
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

    fun toggleCrossSearchSite(siteId: SiteId) {
        if (registry.get(siteId)?.searchSource == null) return
        scope.launch {
            mutex.withLock {
                val settings = preferences.currentSettings()
                val allowed = visibleSearchable()
                val allowedIds = allowed.mapTo(HashSet()) { it.id }
                if (siteId !in allowedIds) return@withLock
                val current = selection(settings, allowed, allowedIds)
                val next = if (siteId in current) {
                    if (current.size <= 1) current else current - siteId
                } else {
                    current + siteId
                }
                persist(if (next.size == allowed.size) emptyList() else next)
            }
        }
    }

    fun selectAllCrossSearchSites() {
        scope.launch { mutex.withLock { persist(emptyList()) } }
    }

    fun toggleCrossSearchSitesByKind(kind: MediaKind) {
        scope.launch {
            mutex.withLock {
                val allowed = visibleSearchable()
                val allowedIds = allowed.mapTo(HashSet()) { it.id }
                val kindIds = allowed.filter { it.primaryKind == kind }.map { it.id }
                if (kindIds.isEmpty()) return@withLock
                val current = selection(preferences.currentSettings(), allowed, allowedIds)
                val kindSet = kindIds.toSet()
                val next = if (current.toSet().containsAll(kindSet)) {
                    current.filterNot { it in kindSet }.ifEmpty { current }
                } else {
                    (current + kindIds).distinct()
                }
                persist(normalizeCrossSiteSelection(next, allowed, allowedIds))
            }
        }
    }

    fun applyCrossSearchSites(siteIds: Collection<SiteId>) {
        scope.launch {
            mutex.withLock {
                val allowed = visibleSearchable()
                val allowedIds = allowed.mapTo(HashSet()) { it.id }
                val cleaned = siteIds.distinct().filter { it in allowedIds }
                if (cleaned.isEmpty()) return@withLock
                persist(normalizeCrossSiteSelection(cleaned, allowed, allowedIds))
            }
        }
    }

    suspend fun restoreCrossSearchSites(siteIds: List<SiteId>) {
        mutex.withLock {
            val allowed = visibleSearchable()
            val allowedIds = allowed.mapTo(HashSet()) { it.id }
            preferences.sites.setCrossSearchSiteIds(normalizeCrossSiteSelection(siteIds.filter { it in allowedIds }, allowed, allowedIds))
        }
    }

    fun selection(
        settings: AppSettings,
        allowed: List<SiteDescriptor>,
        allowedIds: Set<SiteId> = allowed.mapTo(HashSet()) { it.id },
        overrideIds: List<SiteId>? = null,
        routeIds: List<SiteId>? = initialCrossSiteIds.value,
    ): List<SiteId> {
        // Only the persisted selection uses an empty list to mean all sites.
        if (overrideIds == null && routeIds != null) return routeIds.filter { it in allowedIds }
        return (overrideIds ?: settings.crossSearchSiteIds).filter { it in allowedIds }.ifEmpty { allowed.map { it.id } }
    }

    private suspend fun persist(siteIds: List<SiteId>) {
        preferences.sites.setCrossSearchSiteIds(siteIds)
        initialCrossSiteIds.value = null
    }
}
