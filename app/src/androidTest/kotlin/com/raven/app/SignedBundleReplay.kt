package com.raven.app

import android.app.Instrumentation
import android.os.Bundle
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.HostPacer
import com.raven.app.core.network.RavenHttpClient
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteEngines
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.feature.settings.SiteBaseCache
import com.raven.app.feature.settings.SiteCodeBundle
import java.net.Proxy
import java.util.concurrent.atomic.AtomicInteger
import okio.ByteString.Companion.toByteString

/** Always supply local bytes on a cache miss. No external site or update endpoint is contacted. */
internal suspend fun Instrumentation.verifiedOfflinePlugins(
    offline: HttpClientAdapter,
    sessions: SiteSessionStore,
): List<SitePlugin> {
    check(BuildConfig.DEBUG)
    val context = targetContext
    val digest = if (BuildConfig.RUST_PLUGINS) {
        context.assets.open("rust-sites/sha256.txt").bufferedReader().use { it.readText().trim() }
    } else BuildConfig.SITE_BASE_SHA256
    val cache = SiteBaseCache(
        RavenHttpClient(proxy = Proxy.NO_PROXY), HostPacer(delayFn = {}),
        context.noBackupFilesDir.resolve("site-base"), digest,
    )
    val verified = cache.verifiedFile {
        check(BuildConfig.RUST_PLUGINS) { "Pinned site base has not been staged locally" }
        context.assets.open("rust-sites/classes.dex").use { it.readBytes() }
    }
    val loader = context.verifiedSiteLoader(verified)
    val bridge = loader.loadClass("com.raven.app.tools.sitecanary.SiteBase")
    check(bridge.classLoader === loader)
    val plugins = verifiedBasePlugins(bridge, offline, sessions)
    check(plugins.all { it.javaClass.classLoader === loader })
    return plugins
}

/** Use APK-pinned implementations even on fallback. Neither path can access the network or a saved session. */
internal class SignedBundleReplay(private val test: Instrumentation) {
    @Volatile private var current: Probe? = null

    suspend fun offlineRegistry(): SiteRegistry {
        check(isolationSchema in setOf("2", "3"))
        val offline = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                val probe = checkNotNull(current) { "Unexpected request from a built-in adapter" }
                probe.hostRequests.incrementAndGet()
                return probe.response(request)
            }
        }
        val plugins = test.verifiedOfflinePlugins(offline, InMemorySiteSessionStore())
        return SiteRegistry(test.targetContext.installAccountReads(plugins))
    }

    fun observeHost(plugin: SitePlugin): SitePlugin {
        if (plugin.id !in SiteId.ALL_LIVE) return plugin
        val source = plugin.feedSource ?: return plugin
        return object : SitePlugin by plugin {
            override val feedSource = object : FeedSource by source {
                override suspend fun loadFeed(request: FeedRequest): FeedPage {
                    current?.let { probe ->
                        check(probe.id == request.siteId)
                        probe.adapterCalls.incrementAndGet()
                    }
                    return source.loadFeed(request)
                }
            }
        }
    }

    fun workerCalled(id: SiteId, operation: String) {
        current?.let { probe ->
            check(probe.id == id && operation == "feed")
            probe.workerCalls.incrementAndGet()
        }
    }

    fun workerResponse(request: SiteHttpRequest): SiteHttpResponse? = current?.let { probe ->
        probe.workerRequests.incrementAndGet()
        probe.response(request)
    }

    suspend fun verify(registry: SiteRegistry, bundles: Map<SiteId, SiteCodeBundle>) {
        check(linkPaths.keys == SiteId.ALL_LIVE.toSet())
        for (id in SiteId.ALL_LIVE) {
            val base = registry.builtIns.single { it.id == id }
            val updated = requireNotNull(registry.get(id))
            val source = registry.catalog.value.sources.getValue(id)
            val digest = bundles.getValue(id).site.toByteString().sha256().hex()
            check(source.origin == "update" && source.engine == SiteEngines.KOTLIN_DEX && source.digest == digest)
            check(source.version > 0 && registry.version(id) == source.version)
            val original = requireNotNull(base.linkResolver)
            val installed = requireNotNull(updated.linkResolver)
            check(original === installed) { "$id link resolver no longer delegates to the built-in adapter" }
            val path = linkPaths.getValue(id)
            val good = base.descriptor.baseUrl + path
            val bad = "https://unrelated-domain.invalid$path"
            check(original.canHandle(good) && installed.canHandle(good)) { "$id rejected a known link" }
            check(requireNotNull(original.canonicalize(good)) == installed.canonicalize(good))
            check(requireNotNull(original.resolve(good)) == installed.resolve(good))
            emit("ravenReplay", "$id|链接解析|正常|linkResolver|APK-host|0|$digest")
            for (resolver in listOf(original, installed)) {
                check(!resolver.canHandle(bad) && resolver.canonicalize(bad) == null && resolver.resolve(bad) == null) {
                    "$id accepted a foreign domain"
                }
            }
            emit("ravenReplay", "$id|链接解析|错误|linkResolver|APK-host|0|$digest")
            for (status in listOf(429, 503)) {
                val baseline = Probe(id, status)
                val probe = Probe(id, status)
                val reference = baseline.run(base)
                val result = probe.run(updated)
                val capability = if (status == 429) "限流" else "错误"
                val entry = "feed-$status"
                val key = "$id|$capability|错误|$entry"
                val expected = if (status == 429) SiteException.RateLimited::class.java else SiteException.Network::class.java
                val worker = probe.workerCalls.get()
                val host = probe.adapterCalls.get()
                val reached = baseline.hostRequests.get() > 0 && (worker == 0 || probe.workerRequests.get() > 0) &&
                    (host == 0 || probe.hostRequests.get() > 0)
                if (!reached || reference == null || result == null ||
                    reference.javaClass != expected || result.javaClass != expected ||
                    reference.siteId != result.siteId || result.siteId?.let { it != id } == true ||
                    (reference as? SiteException.RateLimited)?.retryAfterSeconds !=
                        (result as? SiteException.RateLimited)?.retryAfterSeconds
                ) {
                    emit("ravenReplayBlocked", "$key|${reference?.javaClass?.simpleName}|${result?.javaClass?.simpleName}" +
                        "|${baseline.hostRequests}|${probe.workerRequests}|${probe.hostRequests}")
                    continue
                }
                val engine = when {
                    worker == 1 && host == 1 -> "kotlin-dex+APK"
                    worker == 1 && host == 0 -> "kotlin-dex"
                    worker == 0 && host == 1 -> "APK-host"
                    else -> error("Unexpected dispatch counts for $id: $worker/$host")
                }
                val fallbacks = if (worker > 0) host else 0
                test.sendStatus(2, Bundle().apply {
                    putString("ravenReplay", "$key|$engine|$fallbacks|$digest")
                    putString("ravenRouteCounts", "${baseline.hostRequests}|${probe.workerRequests}|${probe.hostRequests}")
                })
            }
        }
    }

    private fun emit(key: String, line: String) {
        test.sendStatus(2, Bundle().apply { putString(key, line) })
    }

    private inner class Probe(val id: SiteId, private val status: Int) {
        val workerCalls = AtomicInteger()
        val workerRequests = AtomicInteger()
        val adapterCalls = AtomicInteger()
        val hostRequests = AtomicInteger()

        fun response(request: SiteHttpRequest): SiteHttpResponse {
            check(request.siteId == null || request.siteId == id)
            val headers = if (status == 429) mapOf("Retry-After" to listOf("0")) else emptyMap()
            return SiteHttpResponse(status, request.url, headers)
        }

        suspend fun run(plugin: SitePlugin): SiteException? {
            check(current == null)
            current = this
            return try {
                requireNotNull(plugin.feedSource).loadFeed(FeedRequest(id))
                null
            } catch (error: SiteException) {
                if (error is SiteException.Cancelled) throw error
                error
            } finally {
                current = null
            }
        }
    }
}

/** Known public routes from each module's link tests. No route is ever fetched. */
private val linkPaths = mapOf(
    SiteId.HANIME1 to "/watch?v=12345",
    SiteId.R34V to "/video/12345/demo/",
    SiteId.IWARA to "/video/abc123/test",
    SiteId.MISSAV to "/cn/dldss-584",
    SiteId.ROUVIDEO to "/v/abcdefghijklmnop1234",
    SiteId.PORNHUB to "/view_video.php?viewkey=ph1234567890",
    SiteId.HOHOJ to "/video?id=101",
    SiteId.LEAKGALLERY to "/creator/demo-101",
    SiteId.JAVMENU to "/actor/AbCd",
    SiteId.JAV_GURU to "/42/sample/",
    SiteId.XASIAT to "/videos/18/sample/",
    SiteId.HUAZIDM to "/catalog/20",
    SiteId.MXFUNS to "/search/sample----------3---.html",
    SiteId.EHENTAI to "/g/123456/abc0123456/",
    SiteId.EXHENTAI to "/g/123456/abc0123456/",
    SiteId.NHENTAI to "/g/456/",
    SiteId.HITOMI to "/galleries/12345.html",
    SiteId.WNACG to "/photos-index-aid-555.html",
    SiteId.JMCOMIC to "/album/12345",
    SiteId.MANGACOPY to "/comic/haizeiwang",
    SiteId.RELAMANHUA to "/comic/hot-work",
    SiteId.MANWA2 to "/comic/102",
    SiteId.BAOZIMH to "/comic/sample",
    SiteId.HIPMH to "/tag/romance",
    SiteId.GUAZIMANHUA to "/comic.php?id=901",
    SiteId.FOURKHD to "/content/04/sample-set-one.html",
    SiteId.EVERIA to "/2025/08/01/sample-set/",
    SiteId.FOURKUP to "/sample-set-one/",
    SiteId.GALLERYEPIC to "/en/cosplay/10824",
    SiteId.COSPLAYTELE to "/multi-video/",
    SiteId.FOAMGIRL to "/456789.html",
    SiteId.XXCOSPLAY to "/albums/sample/",
    SiteId.COSWIVES to "/post/sample-post",
    SiteId.COSBLAY to "/12345.html",
    SiteId.BUONDUA to "/tag/sample",
    SiteId.PIXIBB to "/albums/",
    SiteId.ASMR100 to "/work/RJ398605",
    SiteId.LINOVELIB to "/novel/1.html",
    SiteId.COPYNOVEL to "/book/overlord",
)
