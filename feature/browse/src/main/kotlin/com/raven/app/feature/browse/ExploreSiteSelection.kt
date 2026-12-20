package com.raven.app.feature.browse

import com.raven.app.core.database.datastore.DiscoveryScope
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.directorySections
import com.raven.app.core.sitespi.feedSections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class ExploreSiteSelection(
    private val sites: BrowseSiteSelection,
    private val registry: SiteRegistry,
    private val preferences: PreferencesRepository,
    private val scope: CoroutineScope,
) {
    private val sessionScope = MutableStateFlow<DiscoveryScope?>(null)
    private val changes = Mutex()

    val selection = combine(preferences.settings, preferences.discovery.preferences, sites.visibility, sessionScope) {
            settings, discovery, policy, session ->
        val browsableKinds = registry.discoveryKindsBySite()
        val visible = sites.visible(policy).filter { it.id in browsableKinds }
        val choice = session?.takeIf { candidate ->
            settings.isDiscoveryPrivate(candidate.siteId) && visible.any { it.id == candidate.siteId }
        } ?: discovery.scope?.takeUnless { it.siteId in settings.hiddenSiteIds }
        val selected = visible.firstOrNull { it.id == choice?.siteId }
            ?: visible.firstOrNull { choice?.kind in browsableKinds[it.id].orEmpty() }
            ?: visible.firstOrNull { it.id == AppSettings.DEFAULT_ACTIVE_SITE_ID }
            ?: visible.firstOrNull()
        selected?.let { site -> kindFor(site, choice?.kind)?.let { DiscoveryScope(site.id, it) } }
    }.distinctUntilChanged()

    init {
        scope.launch {
            preferences.settings.collect { settings ->
                sessionScope.update { choice -> choice?.takeIf { settings.isDiscoveryPrivate(it.siteId) } }
            }
        }
    }

    fun scopeFor(state: ExploreUiState, siteId: SiteId? = state.activeSite?.id): DiscoveryScope? {
        val site = state.allSites.firstOrNull { it.id == siteId } ?: return null
        val preferred = state.effectiveMediaKind.takeIf { state.activeSite?.id == siteId }
        return kindFor(site, preferred)?.let { DiscoveryScope(site.id, it) }
    }

    fun kindFor(site: SiteDescriptor, preferred: MediaKind?): MediaKind? {
        val kinds = registry.get(site.id)?.discoveryKinds().orEmpty()
        return preferred?.takeIf { it in kinds } ?: site.primaryKind.takeIf { it in kinds } ?: kinds.firstOrNull()
    }

    fun select(site: SiteDescriptor, kind: MediaKind) {
        if (kind !in registry.get(site.id)?.discoveryKinds().orEmpty()) return
        val next = DiscoveryScope(site.id, kind)
        scope.launch {
            changes.withLock {
                if (sites.visible().none { it.id == site.id }) return@withLock
                val settings = preferences.currentSettings()
                if (settings.isDiscoveryPrivate(site.id)) {
                    sessionScope.value = next
                } else {
                    preferences.sites.selectDiscoveryScope(next)
                    sessionScope.value = null
                }
            }
        }
    }
}

internal fun SiteRegistry.discoveryKindsBySite() = allPlugins().associate { it.id to it.discoveryKinds() }
    .filterValues { it.isNotEmpty() }

internal fun SitePlugin.discoveryKinds(): Set<MediaKind> {
    val primary = descriptor.primaryKind
    val directories = directorySections()
    return descriptor.supportedKinds.filterTo(linkedSetOf()) { kind ->
        canBrowseDiscoveryFeed(kind) || directories.any { it.supportsDiscoveryKind(primary, kind) }
    }
}

internal fun SitePlugin.canBrowseDiscoveryFeed(kind: MediaKind?): Boolean {
    if (feedSource == null) return false
    val feeds = feedSections()
    val primary = descriptor.primaryKind
    return if (feeds.isEmpty()) kind == null || kind == primary else feeds.any { it.supportsDiscoveryKind(primary, kind) }
}

internal fun AppSettings.isDiscoveryPrivate(siteId: SiteId): Boolean =
    isIncognitoForSite(siteId) || siteId in hiddenSiteIds
