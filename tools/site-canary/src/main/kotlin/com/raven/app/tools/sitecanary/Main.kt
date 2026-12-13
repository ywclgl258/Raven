package com.raven.app.tools.sitecanary

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.sites.audio.audioSitesModule
import com.raven.app.sites.comic.comicSitesModule
import com.raven.app.sites.gallery.gallerySitesModule
import com.raven.app.sites.novel.novelSitesModule
import com.raven.app.sites.video.videoSitesModule
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.dsl.koinApplication
import org.koin.dsl.module

fun main(args: Array<String>) {
    require(args.size in 1..2) { "Usage: site-canary <report.json> [local-http-proxy-port]" }
    val output = Path.of(args.first()).toAbsolutePath()
    val report = CanaryHttpClient(canaryClient(args.getOrNull(1)?.toInt())).use { transport ->
        val registry = productionRegistry(transport)
        // Some feeds populate the plugin's detail cache. A fresh registry exercises detail over HTTP.
        val detailRegistry by lazy { productionRegistry(transport) }
        runBlocking {
            CanaryRunner(registry.allPlugins(), detailPlugin = { detailRegistry.require(it.id) }).run()
        }
    }
    Files.createDirectories(output.parent)
    val json = Json { prettyPrint = true }
    Files.writeString(output, json.encodeToString(report) + "\n")
    for (site in report.sites) {
        val stages = site.probes.joinToString(" ") { probe ->
            val codes = probe.http.joinToString(",") { "${it.host}=${it.status}" }.ifEmpty { "-" }
            "${probe.stage}=${probe.outcome}/${probe.durationMs}ms/$codes" +
                (probe.siteException?.let { "/$it" } ?: "") + (probe.reason?.let { "/$it" } ?: "")
        }
        println("${site.siteId} ${site.durationMs}ms $stages")
    }
}

internal fun productionRegistry(http: HttpClientAdapter): SiteRegistry {
    val app = koinApplication {
        modules(
            module {
                single<HttpClientAdapter> { http }
                single<SiteSessionStore> { InMemorySiteSessionStore() }
            },
            videoSitesModule,
            comicSitesModule,
            gallerySitesModule,
            audioSitesModule,
            novelSitesModule,
        )
    }
    try {
        val registry = SiteRegistry(app.koin.getAll<SitePlugin>())
        check(registry.allPlugins().map { it.id }.toSet() == SiteId.ALL_LIVE.toSet()) {
            "Production plugin registrations must match SiteId.ALL_LIVE"
        }
        return SiteRegistry(SiteId.ALL_LIVE.map(registry::require))
    } finally {
        app.close()
    }
}
