package com.raven.app

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.RavenOkHttpPool
import com.raven.app.core.network.NetworkMonitor
import com.raven.app.core.network.ravenSiteId
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.feature.settings.SiteBaseCache
import dalvik.system.DexClassLoader
import java.net.Proxy
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Compares the two anonymous plugins in one host, without installing the old catalog or using account data. */
@RunWith(AndroidJUnit4::class)
class CopyVersionComparisonAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val koin get() = GlobalContext.get()
    private val reference = ConcurrentHashMap<String, Map<String, String>>()

    /** Requires an enabled system HTTP proxy and the user's opt-in on this device. */
    @Test
    fun splitRoutingAndCovers() = runBlocking(Dispatchers.IO) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ravenVerifyCopyDirect").toBoolean())
        check(withTimeout(60_000) { koin.get<SiteBootstrap>().awaitNavigation() } == SiteStartup.READY)
        check(koin.get<NetworkMonitor>().copyDirectEnabled.value)
        val privacy = koin.get<PrivateLibraryAccess>().current(includeUnlocked = false)
        val registry = koin.get<SiteRegistry>()
        val pool = koin.get<RavenOkHttpPool>()
        val ordinary = registry.require(SiteId.EHENTAI).descriptor
        val standard = pool.clientFor(SiteHttpRequest(ordinary.baseUrl, ordinary.id))
        check(standard.connectionPool === pool.connectionPool && standard.proxy == null)
        check(standard.proxySelector.select(URI(ordinary.baseUrl)).single().type() == Proxy.Type.HTTP)
        emit("route|other|system-proxy")
        for (id in listOf(SiteId.MANGACOPY, SiteId.COPYNOVEL)) {
            check(privacy.allowsSite(id))
            val plugin = checkNotNull(registry.get(id))
            val api = "https://${CopyAppProtocol.COPY_API_HOSTS.first()}/"
            val request = SiteHttpRequest(api, id, kind = SiteRequestKind.API, followRedirects = false)
            val direct = pool.clientFor(request)
            check(direct.proxy == Proxy.NO_PROXY && direct.socketFactory !== standard.socketFactory)
            check(direct.dns !== pool.dns && direct.connectionPool !== standard.connectionPool)
            check(pool.clientFor(request.copy(siteId = ordinary.id)).connectionPool === pool.connectionPool)
            val feed = withTimeout(60_000) { checkNotNull(plugin.feedSource).loadHome() }
            val cover = feed.primaryFeedPage?.items.orEmpty().first {
                it.coverUrl.isNotBlank() && privacy.allowsMedia(id, it.id)
            }.coverUrl
            val image = pool.clientFor(SiteHttpRequest(cover, id, kind = SiteRequestKind.IMAGE))
            check(image.socketFactory === direct.socketFactory && image.dns === direct.dns)
            val load = ImageRequest.Builder(instrumentation.targetContext)
                .data(cover).ravenSiteId(id).size(160, 220)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()
            check(withTimeout(40_000) { koin.get<ImageLoader>().execute(load) } is SuccessResult)
            emit("route|${id.value}|direct|cover-ok")
        }
    }

    @Test
    fun comparePublicHome() = runBlocking(Dispatchers.IO) {
        val mode = InstrumentationRegistry.getArguments().getString("ravenCopyCompare")
        assumeTrue(mode == "live" || mode == "fixture")
        check(BuildConfig.DEBUG && BuildConfig.RUST_PLUGINS)
        check(withTimeout(60_000) { koin.get<SiteBootstrap>().awaitNavigation() } == SiteStartup.READY)
        val context = instrumentation.targetContext
        // From v1.1.15:app/site-base.sha256. Never accept a DEX or a pin from test arguments.
        val release = SiteBaseCache(
            koin.get<RavenOkHttpPool>().externalDownloadClient, koin.get(), context.cacheDir.resolve("copy-comparison"),
            "41101333c20a501ffd21f727cebfdbb626fbe87f0bf09c6039e9397cc0427f20",
        )
        val old = DexClassLoader(release.verifiedFile().path, context.codeCacheDir.path, null, context.classLoader)
        val registry = koin.get<SiteRegistry>()
        val privacy = koin.get<PrivateLibraryAccess>().current(includeUnlocked = false)
        val metrics = NativeDeviceMetrics()
        val outcomes = mutableMapOf<String, Boolean>()
        try {
            for (id in listOf(SiteId.MANGACOPY, SiteId.COPYNOVEL)) {
                check(privacy.allowsSite(id) && registry.get(id) != null)
                val type = registry.builtIns.single { it.id == id }.javaClass
                val current = type.classLoader as DexClassLoader
                if (mode == "fixture") {
                    val baseline = plugin(old, type.name, id, Fixture).feedSource
                    val latest = plugin(current, type.name, id, Fixture).feedSource
                    val before = checkNotNull(baseline).loadHome().primaryFeedPage?.items.orEmpty()
                    val after = checkNotNull(latest).loadHome().primaryFeedPage?.items.orEmpty()
                    assertEquals(listOf("first", "second"), before.map { it.id })
                    assertEquals(before, after)
                    emit("fixture|${id.value}|equal|${after.size}")
                } else {
                    outcomes["1.1.15|${id.value}"] = sample("1.1.15", id, old, type.name)
                    outcomes["current|${id.value}"] = sample("current", id, current, type.name)
                }
            }
            val missing = outcomes.filterValues { !it }.keys
            check(missing.isEmpty()) { "No usable live home for $missing" }
        } finally {
            metrics.report()
        }
    }

    private fun plugin(loader: ClassLoader, name: String, id: SiteId, http: HttpClientAdapter): SitePlugin {
        val type = loader.loadClass(name).asSubclass(SitePlugin::class.java)
        check(type.classLoader === loader)
        return type.getConstructor(HttpClientAdapter::class.java, SiteSessionStore::class.java)
            .newInstance(http, InMemorySiteSessionStore()).also { check(it.id == id) }
    }

    // Both versions see identical public rows even though the older comic homepage also fetches /comics.
    private object Fixture : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            val rows = """[{"name":"One","path_word":"first","popular":5},{"name":"Two","path_word":"second"}]"""
            val data = when (URI(request.url).path) {
                "/api/v3/h5/homeIndex2" -> """{"newComics":$rows}"""
                "/api/v3/comics", "/api/v3/books" -> """{"list":$rows,"total":2,"offset":0}"""
                "/api/v3/system/network2", "/api/v3/system/appVersion/last" -> "{}"
                else -> error("Unexpected homepage endpoint")
            }
            return SiteHttpResponse(200, request.url, body = """{"code":200,"results":$data}""".encodeToByteArray())
        }
    }

    private suspend fun sample(version: String, id: SiteId, loader: ClassLoader, name: String): Boolean {
        val tag = "$version|${id.value}"
        val source = checkNotNull(plugin(loader, name, id, Probe(tag, koin.get())).feedSource)
        return try {
            val feed = withTimeout(60_000) { source.loadHome() }
            val populated = feed.heroItems.isNotEmpty() || feed.sections.any { it.items.isNotEmpty() } ||
                !feed.primaryFeedPage?.items.isNullOrEmpty()
            emit("$tag|home|${if (populated) "populated" else "empty"}")
            populated
        } catch (e: CancellationException) {
            throw e
        } catch (e: SiteException) {
            emit("$tag|home|${e.javaClass.simpleName}")
            false
        }
    }

    private inner class Probe(val tag: String, val http: HttpClientAdapter) : HttpClientAdapter {
        override fun currentRouteKey(urls: List<String>) = http.currentRouteKey(urls)

        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            check(request.method == SiteHttpMethod.GET && request.authEpoch == null && request.body == null)
            check(request.headers.keys.none { it.equals("Cookie", true) || it.equals("Authorization", true) })
            val uri = URI(request.url)
            val node = CopyAppProtocol.COPY_API_HOSTS.indexOf(uri.host)
            val path = when (uri.path.substringAfter("/api/v3/")) {
                "h5/homeIndex2" -> "homeIndex2"
                "comics" -> "comics"
                "books" -> "books"
                "update/newest" -> "newest"
                else -> "other"
            }
            val stableHeaders = request.headers.filterKeys {
                it.lowercase() !in setOf("device", "pseudoid", "dt", "x-auth-signature", "x-auth-timestamp")
            }
            val ref = if (tag.startsWith("1.1.15|")) {
                reference[request.url] = stableHeaders
                "reference"
            } else {
                when (reference[request.url]) {
                    null -> "newUrl"
                    stableHeaders -> "matched"
                    else -> "headersDiffer"
                }
            }
            val label = "$tag|$path|$node|$ref"
            val response = try {
                http.execute(request.copy(
                    sessionScope = RequestSessionScope.ISOLATED, allowCookies = false, allowCache = false,
                    followRedirects = false, allowRetry = false,
                ))
            } catch (e: SiteException) {
                emit("$label|${e.javaClass.simpleName}")
                throw e
            }
            val body = response.body
            val kind = when {
                body.isEmpty() -> "empty"
                body.size < 16 && body.decodeToString().trim() == "error" -> "error"
                body.take(64).firstOrNull { it.toInt() > 32 }?.toInt() == '{'.code -> "object"
                else -> "other"
            }
            emit("$label|${response.code}|$kind|cached=${response.fromCache}")
            return response
        }
    }

    private fun emit(value: String) {
        instrumentation.sendStatus(2, Bundle().apply { putString("ravenCopy", value) })
    }
}
