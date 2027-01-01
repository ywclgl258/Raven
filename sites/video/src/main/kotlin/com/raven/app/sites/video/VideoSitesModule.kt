package com.raven.app.sites.video

import com.raven.app.core.sitespi.BackupMediaCdnPolicy
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import org.koin.core.module.Module
import org.koin.dsl.bind
import org.koin.dsl.module

/**
 * Koin module registering the video [SitePlugin] implementations via multi-binding.
 * Depends solely on injected `HttpClientAdapter` and `SiteSessionStore` from `:core:site-spi`.
 */
val videoSitesModule: Module = module {
    single { R34vSitePlugin(http = get(), sessionStore = get()) } bind SitePlugin::class
    single {
        val backupCdn = getOrNull<BackupMediaCdnPolicy>()
        HanimeSitePlugin(
            http = get(),
            sessionStore = get(),
            useBackupMediaCdn = { backupCdn?.isEnabled() == true },
        )
    } bind SitePlugin::class
    single { IwaraSitePlugin(http = get(), sessionStore = get()) } bind SitePlugin::class
    single { MissavSitePlugin(http = get()) } bind SitePlugin::class
    single { RouvideoSitePlugin(http = get()) } bind SitePlugin::class
    single { PornhubSitePlugin(http = get()) } bind SitePlugin::class
    single { HohojSitePlugin(get()) } bind SitePlugin::class
    single { LeakGallerySitePlugin(get()) } bind SitePlugin::class
    single { JavMenuSitePlugin(get()) } bind SitePlugin::class
    single { JavGuruSitePlugin(get()) } bind SitePlugin::class
    single { XasiatSitePlugin(get()) } bind SitePlugin::class
    single { HuaziSitePlugin(get()) } bind SitePlugin::class
    single { MxFunsSitePlugin(get()) } bind SitePlugin::class
}

fun frozenVideoSitePlugins(http: HttpClientAdapter, sessions: SiteSessionStore): List<SitePlugin> =
    listOf(CospieSitePlugin(http, sessions))
