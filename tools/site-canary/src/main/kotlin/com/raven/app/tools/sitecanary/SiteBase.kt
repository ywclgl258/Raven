package com.raven.app.tools.sitecanary

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.sites.audio.audioSitesModule
import com.raven.app.sites.comic.comicSitesModule
import com.raven.app.sites.gallery.frozenGallerySitePlugins
import com.raven.app.sites.gallery.gallerySitesModule
import com.raven.app.sites.gallery.photoRulePlugin
import com.raven.app.sites.gallery.rustPhotoRulePlugin
import com.raven.app.sites.novel.novelSitesModule
import com.raven.app.sites.video.frozenVideoSitePlugins
import com.raven.app.sites.video.videoSitesModule
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/**
 * Entry points in the APK-pinned baseline for built-ins and signed declarative rules.
 *
 * [create] returns every plugin shipped in the base package, including the frozen implementations
 * of retired sites; the host keeps those out of the active site list.
 */
object SiteBase {
    @JvmStatic
    fun create(http: HttpClientAdapter, sessions: SiteSessionStore): List<SitePlugin> =
        productionRegistry(http, sessions).builtIns

    @JvmStatic
    fun rule(id: String, bytes: ByteArray, http: HttpClientAdapter): SitePlugin =
        photoRulePlugin(SiteId(id), bytes, http)

    @JvmStatic
    fun rustRule(id: String, bytes: ByteArray, http: HttpClientAdapter): SitePlugin =
        rustPhotoRulePlugin(SiteId(id), bytes, http)
}

internal fun productionRegistry(
    http: HttpClientAdapter,
    sessions: SiteSessionStore = InMemorySiteSessionStore(),
): SiteRegistry {
    val frozen = frozenGallerySitePlugins(http) + frozenVideoSitePlugins(http, sessions)
    check(frozen.map { it.id } == SiteId.FROZEN)
    return SiteRegistry(productionPlugins(http, sessions) + frozen)
}

// Packaging and isolated worker checks must not construct the host-only native lookup tables.
internal fun productionPlugins(
    http: HttpClientAdapter,
    sessions: SiteSessionStore = InMemorySiteSessionStore(),
): List<SitePlugin> {
    val app = koinApplication {
        modules(
            module {
                single<HttpClientAdapter> { http }
                single<SiteSessionStore> { sessions }
            },
            videoSitesModule,
            comicSitesModule,
            gallerySitesModule,
            audioSitesModule,
            novelSitesModule,
        )
    }
    try {
        val plugins = app.koin.getAll<SitePlugin>()
        val byId = plugins.associateBy { it.id }
        check(plugins.size == byId.size && byId.keys == SiteId.ALL_LIVE.toSet()) {
            "Production plugin registrations must match SiteId.ALL_LIVE"
        }
        return SiteId.ALL_LIVE.map(byId::getValue)
    } finally {
        app.close()
    }
}
