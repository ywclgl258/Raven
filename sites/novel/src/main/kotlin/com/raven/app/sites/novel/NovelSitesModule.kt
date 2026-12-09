package com.raven.app.sites.novel

import com.raven.app.core.sitespi.SitePlugin
import org.koin.core.module.Module
import org.koin.dsl.bind
import org.koin.dsl.module

val novelSitesModule: Module = module {
    single { LinovelibSitePlugin(get()) } bind SitePlugin::class
    single { CopynovelSitePlugin(get(), getOrNull()) } bind SitePlugin::class
    single { SfacgSitePlugin(get()) } bind SitePlugin::class
}
