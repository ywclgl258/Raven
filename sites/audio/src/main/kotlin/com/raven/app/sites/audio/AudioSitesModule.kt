package com.raven.app.sites.audio

import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import org.koin.core.module.Module
import org.koin.core.scope.Scope
import org.koin.dsl.bind
import org.koin.dsl.module

/**
 * Koin module registering audio (音声/ASMR) [SitePlugin] implementations via multi-binding.
 * Depends solely on injected `HttpClientAdapter` and `SiteSessionStore` from `:core:site-spi`.
 */
val audioSitesModule: Module = module {
    single { Asmr100SitePlugin(http = get(), sessionStore = sessionStoreOrInMemory()) } bind SitePlugin::class
}

/** Uses the host-provided [SiteSessionStore] when bound, otherwise an in-memory fallback. */
private fun Scope.sessionStoreOrInMemory(): SiteSessionStore =
    getOrNull<SiteSessionStore>() ?: InMemorySiteSessionStore()
