package com.raven.app.feature.browse

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

internal class BrowseSiteSelection(
    private val registry: SiteRegistry,
    private val privateLibrary: PrivateLibraryAccess?,
    private val preferences: PreferencesRepository,
    private val scope: CoroutineScope,
) {
    val all get() = registry.allDescriptors()
    private val policyFlow = privateLibrary?.observe() ?: flowOf<PrivateLibraryVisibility?>(null)
    val visibility = combine(policyFlow, registry.catalog) { policy, _ -> policy }
    fun policy() = privateLibrary?.snapshot(includeUnlocked = true)

    fun visible(policy: PrivateLibraryVisibility? = policy()): List<SiteDescriptor> =
        visibleFrom(all, policy)

    fun visibleFrom(descriptors: List<SiteDescriptor>, policy: PrivateLibraryVisibility?): List<SiteDescriptor> =
        if (policy == null && privateLibrary != null) emptyList()
        else descriptors.filter { policy?.allowsSite(it.id) != false }

    fun resolve(preferred: SiteId, policy: PrivateLibraryVisibility? = policy()): SiteId =
        visible(policy).activeBrowseSite(preferred)

    fun togglePinnedSite(siteId: SiteId) {
        scope.launch { preferences.sites.togglePinnedSite(siteId) }
    }

    fun reorderPinnedSites(siteIds: List<SiteId>) {
        val known = all.mapTo(HashSet()) { it.id }
        val sanitized = siteIds.filter { it in known }.distinct()
        if (sanitized.isEmpty()) return
        scope.launch { preferences.sites.setPinnedSiteIds(sanitized) }
    }

    fun setDynamicSiteSorting(enabled: Boolean) {
        scope.launch { preferences.sites.setDynamicSiteSorting(enabled) }
    }

    fun setStartupDefaultSiteId(siteId: SiteId?) {
        if (siteId != null && registry.get(siteId) == null) return
        scope.launch { preferences.sites.setStartupDefaultSiteId(siteId) }
    }
}
