package com.raven.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.HostPacer
import com.raven.app.core.network.Ipv4FirstDns
import com.raven.app.core.network.MediaRedirectCache
import com.raven.app.core.network.NetworkMonitor
import com.raven.app.core.network.PeerTracker
import com.raven.app.core.network.RateLimitLog
import com.raven.app.core.network.RavenOkHttpPool
import com.raven.app.core.network.SiteCookieJar
import com.raven.app.core.network.SiteHttpClient
import com.raven.app.core.network.SystemProxySelector
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.feature.settings.SiteBaseCache
import dalvik.system.DexClassLoader
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.mockwebserver.Dispatcher as MockDispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class RustTransportAndroidTest {
    private val koin get() = GlobalContext.get()

    private suspend fun pinnedLoader(): DexClassLoader {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val cache = SiteBaseCache(
            koin.get<RavenOkHttpPool>().externalDownloadClient, koin.get(),
            context.noBackupFilesDir.resolve("site-base"), BuildConfig.SITE_BASE_SHA256,
        )
        if (InstrumentationRegistry.getArguments().getString("ravenRequirePin").toBoolean()) {
            check(cache.file.isFile) { "CI did not stage the pinned site DEX" }
        } else assumeTrue("Requires the verified pinned base in the debug cache", cache.file.isFile)
        val verified = cache.verifiedFile()
        // Instrumentation also packages current site fixtures. Keep the host ABI but make
        // the verified DEX the sole source of site classes, as in the installed application.
        val host = object : ClassLoader(context.classLoader) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> {
                if (name.startsWith("com.raven.app.sites.") || name.startsWith("org.jsoup.")) {
                    throw ClassNotFoundException(name)
                }
                return super.loadClass(name, resolve)
            }
        }
        return DexClassLoader(verified.path, context.codeCacheDir.path, null, host)
    }

    @Test
    fun pinnedAccountReadsUseHostSession() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val loader = pinnedLoader()
        val bridge = loader.loadClass("com.raven.app.tools.sitecanary.SiteBase")
        check(bridge.classLoader === loader)
        val store = InMemorySiteSessionStore()
        val id = SiteId.ASMR100
        val calls = mutableListOf<String>()
        val http = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                check(request.siteId == id && request.authEpoch == store.authEpoch(id))
                check(!request.allowCache && !request.followRedirects && !request.allowCookies)
                check(request.headers["Authorization"] == "Bearer fixture")
                calls.add(request.url)
                val data = if ("/get-playlists?" in request.url) {
                    """{"playlists":[{"id":8,"name":"Saved"}],"pagination":{"pageSize":12,"currentPage":1,"totalCount":1}}"""
                } else {
                    """{"works":[{"id":2,"title":"Review"}],"pagination":{"currentPage":1,"pageSize":12,"totalCount":13}}"""
                }
                return SiteHttpResponse(200, request.url, body = data.toByteArray())
            }
        }
        val base = verifiedBasePlugins(bridge, http, store).single { it.id == id }
        check(base.javaClass.classLoader === loader) { "Test plugin shadowed the pinned ASMR implementation" }
        val plugin = context.installAccountReads(listOf(base)).single()
        check(plugin.descriptor.sections.single { it.id == "favourites" }.requiresAuth)
        val feed = requireNotNull(plugin.feedSource)
        val request = FeedRequest(id, section = "favourites")
        assertTrue(runCatching { feed.loadFeed(request) }.exceptionOrNull() is SiteException.AuthRequired)
        assertTrue(calls.isEmpty())
        store.saveBearerToken(id, "fixture")
        val saved = feed.loadFeed(request)
        assertEquals("Review", saved.items.single().title)
        assertEquals(2, saved.nextPage)
        assertTrue(calls.last().endsWith("/api/review?order=updated_at&sort=desc&page=1"))
        feed.loadFeed(request.copy(section = "progress-listened"))
        assertTrue(calls.last().endsWith("page=1&filter=listened"))
        val folders = requireNotNull(plugin.accountFolders)
        val entry = folders.list(1).folders.single()
        assertTrue(calls.last().endsWith("page=1&pageSize=12&filterBy=all"))
        assertEquals("Saved", entry.title)
        folders.load(request.copy(section = folders.section.id, category = entry.id))
        assertTrue(calls.last().endsWith("get-playlist-works?id=8&page=1&pageSize=12"))
        store.clearSite(id)
        assertTrue(runCatching { folders.list(1) }.exceptionOrNull() is SiteException.AuthRequired)
        assertEquals(4, calls.size)
    }

    @Test
    fun pinnedBasePreservesFrozenVideoRecords() = runBlocking {
        val loader = pinnedLoader()
        val bridge = loader.loadClass("com.raven.app.tools.sitecanary.SiteBase")
        check(bridge.classLoader === loader)
        val plugins = verifiedBasePlugins(bridge, object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): Nothing = error("Metadata cannot fetch pages")
        }, InMemorySiteSessionStore())
        val registry = SiteRegistry(emptyList())
        registry.installBase(plugins)
        assertEquals(SiteId.ALL_LIVE, registry.allPlugins().map { it.id })
        assertNull(registry.get(SiteId.COSPIE))
        assertNull(registry.findForHost("cospie.xyz"))
        assertNotNull(registry.record(SiteId.COSPIE)?.videoSource)
    }

    @Test
    fun publicPageOpensANativeConnection() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ravenPublicTransport").toBoolean())
        check(withTimeout(60_000) { koin.get<SiteBootstrap>().awaitNavigation() } == SiteStartup.READY)
        val id = SiteId.EHENTAI
        check(koin.get<PrivateLibraryAccess>().current(includeUnlocked = false).allowsSite(id))
        val host = requireNotNull(koin.get<SiteRegistry>().get(id)).descriptor.defaultHost
        val before = checkNotNull(RustParsers.operationCounts())[811]?.first ?: 0
        val metrics = NativeDeviceMetrics()
        try {
            val result = koin.get<HttpClientAdapter>().execute(
                SiteHttpRequest(
                    url = "https://$host/", siteId = id, allowCookies = false, allowCache = false,
                    followRedirects = false, allowRetry = false,
                ),
            )
            assertTrue(result.code in 200..399)
            assertTrue(result.body.isNotEmpty())
            assertTrue((checkNotNull(RustParsers.operationCounts())[811]?.first ?: 0) > before)
        } finally {
            metrics.report()
        }
    }

    @Test
    fun controlledServerCapturesUnmigratedKindsAndErrors() = runBlocking(Dispatchers.IO) {
        check(RustParsers.load())
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val selector = SystemProxySelector { null }
        val store = InMemorySiteSessionStore()
        val registry = SiteRegistry(emptyList())
        val connectionPool = ConnectionPool()
        val monitor = NetworkMonitor(context, selector, connectionPool)
        val pool = RavenOkHttpPool(
            cacheDir = null,
            connectionPool = connectionPool,
            dispatcher = Dispatcher(),
            dns = Ipv4FirstDns(Dns { listOf(loopback) }),
            proxySelector = selector,
            cookieJar = SiteCookieJar(store, registry),
            mediaRedirectCache = MediaRedirectCache(eligible = { false }),
            peerTracker = PeerTracker(),
            siteRegistryProvider = { registry },
            sessionStoreProvider = { store },
            networkMonitor = monitor,
        )
        val client = SiteHttpClient(pool, HostPacer(), store, monitor, RateLimitLog(), registry)
        val nativeReads = { checkNotNull(RustParsers.operationCounts())[811]?.first ?: 0 }
        // Cleartext loopback never reaches the native read path: these kinds stay on the old client.
        suspend fun runCleartextLoopbackChecks() {
            MockWebServer().use { server ->
                server.dispatcher = object : MockDispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        return when (request.path?.substringBefore('?').orEmpty()) {
                            "/legacy" -> MockResponse().setResponseCode(200).setBody("legacy")
                            "/redirect" -> MockResponse().setResponseCode(302).setHeader("Location", "/redirected")
                            "/redirected" -> MockResponse().setResponseCode(200).setBody("redirected")
                            "/slow" -> MockResponse().setHeadersDelay(1_500L, TimeUnit.MILLISECONDS).setBody("late")
                            "/truncated" -> MockResponse()
                                .setBody(Buffer().write(ByteArray(2 * 1024)))
                                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                            "/bytes" -> when (request.getHeader("Range")) {
                                null -> MockResponse().setResponseCode(200).setBody("0123456789")
                                "bytes=0-3" -> MockResponse().setResponseCode(206)
                                    .setHeader("Content-Range", "bytes 0-3/10").setBody("0123")
                                "bytes=100-" -> MockResponse().setResponseCode(416)
                                    .setHeader("Content-Range", "bytes */10").setBody("")
                                else -> MockResponse().setResponseCode(400)
                            }
                            else -> MockResponse().setResponseCode(404)
                        }
                    }
                }
                server.start()
                val base = "http://127.0.0.1:" + server.port
                fun request(
                    path: String,
                    kind: SiteRequestKind = SiteRequestKind.PAGE,
                    range: String? = null,
                    timeoutMs: Long? = null,
                    followRedirects: Boolean = false,
                ): SiteHttpRequest = SiteHttpRequest(
                    url = base + path,
                    siteId = SiteId.IWARA,
                    kind = kind,
                    rangeHeader = range,
                    timeoutMs = timeoutMs,
                    followRedirects = followRedirects,
                    allowCookies = false,
                    allowCache = false,
                    allowRetry = false,
                )
                val page = client.execute(request("/legacy"))
                assertEquals(200, page.code)
                assertEquals("legacy", page.bodyText())
                val image = client.execute(request("/legacy", kind = SiteRequestKind.IMAGE))
                assertEquals(200, image.code)
                val media = client.execute(request("/legacy", kind = SiteRequestKind.MEDIA))
                assertEquals(200, media.code)
                val follow = client.execute(request("/redirect", followRedirects = true))
                assertEquals(200, follow.code)
                assertEquals("redirected", follow.bodyText())
                val partial = client.execute(request("/bytes", kind = SiteRequestKind.IMAGE, range = "bytes=0-3"))
                assertEquals(206, partial.code)
                assertEquals("0123", partial.bodyText())
                assertEquals("bytes 0-3/10", partial.header("Content-Range"))
                val full = client.execute(request("/bytes", kind = SiteRequestKind.IMAGE))
                assertEquals(200, full.code)
                assertEquals("0123456789", full.bodyText())
                val unsatisfied = client.execute(request("/bytes", kind = SiteRequestKind.IMAGE, range = "bytes=100-"))
                assertEquals(416, unsatisfied.code)
                assertEquals("bytes */10", unsatisfied.header("Content-Range"))
                val slow = runCatching { client.execute(request("/slow", timeoutMs = 400L)) }.exceptionOrNull()
                assertTrue("delayed first byte must fail as a network error: " + slow, slow is SiteException.Network)
                val truncated = runCatching { client.execute(request("/truncated")) }.exceptionOrNull()
                assertTrue("truncated body must fail as a network error: " + truncated, truncated is SiteException.Network)
                assertEquals(10, server.requestCount)
            }
            AbortiveServer().use { reset ->
                val request = SiteHttpRequest(
                    url = "http://127.0.0.1:" + reset.port + "/reset",
                    siteId = SiteId.IWARA,
                    followRedirects = false,
                    allowCookies = false,
                    allowCache = false,
                    allowRetry = false,
                )
                val failure = runCatching { client.execute(request) }.exceptionOrNull()
                assertTrue("connection reset must fail as a network error: " + failure, failure is SiteException.Network)
                assertEquals(1, reset.acceptedCount())
            }
        }
        val before = nativeReads()
        runCleartextLoopbackChecks()
        if (nativeReads() != before) {
            // RavenApplication.onCreate launches one background SiteConnectionWarmer HEAD preconnect
            // (op 811, 90s cooldown) that can complete during the first pass; a second pass after it
            // completes must still record zero native op 811 calls for all 11 cleartext loopback reads.
            val settledBefore = nativeReads()
            runCleartextLoopbackChecks()
            assertEquals("cleartext loopback reads must stay off the native read path", settledBefore, nativeReads())
        }
    }

}
