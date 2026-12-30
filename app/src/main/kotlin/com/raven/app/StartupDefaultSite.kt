package com.raven.app

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry

internal data class StartupSitePlan(
    val selected: SiteId?,
    val changeActive: Boolean,
    val preconnect: SiteId?,
)

internal fun startupSitePlan(
    settings: AppSettings,
    registeredSiteIds: Collection<SiteId>,
): StartupSitePlan = checkNotNull(RustParsers.request(876, {
    text(settings.startupDefaultSiteId?.value.orEmpty())
    text(settings.activeSiteId.value)
    flag(settings.incognitoMode)
    strings(registeredSiteIds.map(SiteId::value))
    strings(settings.hiddenSiteIds.map(SiteId::value))
    strings(settings.incognitoSiteIds)
}) {
    StartupSitePlan(
        selected = text().takeIf(String::isNotEmpty)?.let(::SiteId),
        changeActive = flag(),
        preconnect = text().takeIf(String::isNotEmpty)?.let(::SiteId),
    )
}) { "Rust startup site decision unavailable" }

/** Called only by [RavenApplication.onCreate], never by navigation or preference collectors. */
internal suspend fun applyStartupDefaultSiteOnColdStart(
    preferencesRepository: PreferencesRepository,
    siteRegistry: SiteRegistry,
) {
    val plan = startupSitePlan(
        settings = preferencesRepository.currentSettings(),
        registeredSiteIds = siteRegistry.allPlugins().map { it.id },
    )
    val target = plan.selected ?: return
    if (plan.changeActive) {
        preferencesRepository.sites.selectActiveSiteAndRecordOpen(target)
    } else {
        preferencesRepository.sites.recordSiteOpen(target)
    }
}
