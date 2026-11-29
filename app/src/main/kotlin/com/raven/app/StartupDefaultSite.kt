package com.raven.app

import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry

/**
 * Resolves the one-shot site override for a process cold start.
 * A missing preference means "remember last used"; unknown and already-active sites need no write.
 */
internal fun resolveStartupDefaultSite(
    settings: AppSettings,
    registeredSiteIds: Collection<SiteId>,
): SiteId? = settings.startupDefaultSiteId
    ?.takeIf { it != settings.activeSiteId && it in registeredSiteIds && it !in settings.hiddenSiteIds }

/** Called only by [RavenApplication.onCreate], never by navigation or preference collectors. */
internal suspend fun applyStartupDefaultSiteOnColdStart(
    preferencesRepository: PreferencesRepository,
    siteRegistry: SiteRegistry,
) {
    val settings = preferencesRepository.currentSettings()
    val allIds = siteRegistry.allPlugins().map { it.id }
    val visibleIds = allIds.filterNot { it in settings.hiddenSiteIds }.ifEmpty { allIds }
    val target = resolveStartupDefaultSite(
        settings = settings,
        registeredSiteIds = visibleIds,
    )
    if (target != null) {
        preferencesRepository.selectActiveSiteAndRecordOpen(target)
        return
    }
    if (settings.activeSiteId in visibleIds) {
        preferencesRepository.recordSiteOpen(settings.activeSiteId)
        return
    }
    val fallback = visibleIds.firstOrNull() ?: return
    preferencesRepository.selectActiveSiteAndRecordOpen(fallback)
}
