package com.raven.app.sites.audio

import com.raven.app.core.sitespi.SitePlugin
import org.koin.core.module.Module
import org.koin.dsl.bind
import org.koin.dsl.module

/**
 * Koin module registering audio (音声/ASMR) [SitePlugin] implementations via multi-binding.
 * Depends solely on injected `HttpClientAdapter` from `:core:site-spi`.
 */
val audioSitesModule: Module = module {
    single { Asmr100SitePlugin(http = get()) } bind SitePlugin::class
}
