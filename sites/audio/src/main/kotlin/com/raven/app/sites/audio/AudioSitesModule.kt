package com.raven.app.sites.audio

import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import org.koin.core.module.Module
import org.koin.dsl.bind
import org.koin.dsl.module

/**
 * Koin module registering audio (音声/ASMR) [SitePlugin] implementations via multi-binding.
 * Depends solely on injected `HttpClientAdapter` and `SiteSessionStore` from `:core:site-spi`.
 */
val audioSitesModule: Module = module {
    single {
        Asmr100SitePlugin(
            http = get(),
            sessionStore = getOrNull<SiteSessionStore>() ?: InMemorySiteSessionStore(),
        )
    } bind SitePlugin::class
}
