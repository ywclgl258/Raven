package com.raven.app.feature.browse

import com.raven.app.core.database.datastore.DiscoveryScope
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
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
        val visible = sites.visible(policy).filter { registry.get(it.id)?.let { plugin ->
            plugin.feedSource != null || plugin.directorySource != null
        } == true }
        val choice = session?.takeIf { candidate ->
            settings.isDiscoveryPrivate(candidate.siteId) && visible.any { it.id == candidate.siteId }
        } ?: discovery.scope?.takeUnless { it.siteId in settings.hiddenSiteIds }
        val selected = visible.firstOrNull { it.id == choice?.siteId }
            ?: visible.firstOrNull { choice?.kind in it.supportedKinds }
            ?: visible.firstOrNull { it.id == AppSettings.DEFAULT_ACTIVE_SITE_ID }
            ?: visible.firstOrNull()
        selected?.let { site ->
            val kind = choice?.kind?.takeIf { it in site.supportedKinds } ?: site.primaryKind
            DiscoveryScope(site.id, kind)
        }
    }.distinctUntilChanged()

    init {
        scope.launch {
            preferences.settings.collect { settings ->
                sessionScope.update { choice -> choice?.takeIf { settings.isDiscoveryPrivate(it.siteId) } }
            }
        }
    }

    fun select(site: SiteDescriptor, kind: MediaKind) {
        val next = DiscoveryScope(site.id, kind)
        scope.launch {
            changes.withLock {
                if (sites.visible().none { it.id == site.id }) return@withLock
                val settings = preferences.currentSettings()
                if (settings.isDiscoveryPrivate(site.id)) {
                    sessionScope.value = next
                } else {
                    preferences.selectDiscoveryScope(next)
                    sessionScope.value = null
                }
            }
        }
    }
}

internal fun AppSettings.isDiscoveryPrivate(siteId: SiteId): Boolean =
    isIncognitoForSite(siteId) || siteId in hiddenSiteIds
