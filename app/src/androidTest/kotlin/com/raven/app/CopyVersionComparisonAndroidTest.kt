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
import com.raven.app.core.network.SiteHttpErrorMapper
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
import java.io.IOException
import java.net.Proxy
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.Dispatcher as MockDispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Compares the two anonymous plugins in one host, without installing the old catalog or using account data. */
@RunWith(AndroidJUnit4::class)
class CopyVersionComparisonAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val koin get() = GlobalContext.get()
    private val reference = ConcurrentHashMap<String, Map<String, String>>()
    @Volatile private var diagDir: java.io.File? = null
    private val logFailures = CopyOnWriteArrayList<String>()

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

    /** Both plugin versions see the same controlled responses: redirect, delay, cut body, reset and Range. */
    @Test
    fun controlledServerMatchesBothVersions() = runBlocking(Dispatchers.IO) {
        val mode = InstrumentationRegistry.getArguments().getString("ravenCopyCompare")
        assumeTrue(mode == "controlled")
        check(BuildConfig.DEBUG && BuildConfig.RUST_PLUGINS)
        check(withTimeout(60_000) { koin.get<SiteBootstrap>().awaitNavigation() } == SiteStartup.READY)
        val context = instrumentation.targetContext
        val release = SiteBaseCache(
            koin.get<RavenOkHttpPool>().externalDownloadClient, koin.get(), context.cacheDir.resolve("copy-comparison"),
            "41101333c20a501ffd21f727cebfdbb626fbe87f0bf09c6039e9397cc0427f20",
        )
        val old = DexClassLoader(release.verifiedFile().path, context.codeCacheDir.path, null, context.classLoader)
        val registry = koin.get<SiteRegistry>()
        val privacy = koin.get<PrivateLibraryAccess>().current(includeUnlocked = false)
        val metrics = NativeDeviceMetrics()
        diagDir = context.filesDir
        val server = MockWebServer()
        val scenario = AtomicReference("baseline")
        val followed = AtomicInteger()
        val redirectFaults = AtomicInteger(0)
        val redirectHits = AtomicInteger(0)
        val watchdogHits = AtomicInteger(0)
        val requests = CopyOnWriteArrayList<String>()
        val stalling = StallingServer()
        val resetting = AbortiveServer()
        val truncating = TruncatedServer()
        val direct = OkHttpClient.Builder()
            .connectTimeout(2L, TimeUnit.SECONDS)
            .readTimeout(2L, TimeUnit.SECONDS)
            .callTimeout(0L, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        val strict = direct.newBuilder().followRedirects(false).followSslRedirects(false).build()
        try {
            server.dispatcher = object : MockDispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val raw = request.path.orEmpty()
                    val path = raw.substringBefore('?')
                    val followHome = raw.contains("followed=1")
                    if (followHome) followed.incrementAndGet()
                    requests += request.method + " " + path
                    val redirect = scenario.get() == "redirect" && !followHome && redirectFaults.getAndDecrement() > 0
                    return controlledResponse(scenario.get(), request, raw, path, followHome, redirect, redirectHits)
                }
            }
            server.start()
            val adapter = LoopbackAdapter(server.url("/").port, direct, strict)
            adapter.onStuck = { watchdogHits.incrementAndGet() }
            // One direct request per fault still surfaces a typed network failure.
            adapter.timeoutMs = 300L
            adapter.armFault(stalling.port, firstOnly = false)
            log("probe|slow|start")
            val slowProbe = runCatching { adapter.execute(probe("/bytes", null)) }.exceptionOrNull()
            log("probe|slow|done=" + slowProbe?.javaClass?.simpleName)
            assertTrue("slow probe must be a network error: " + slowProbe, slowProbe is SiteException.Network)
            adapter.timeoutMs = 1_000L
            scenario.set("truncated")
            adapter.armFault(truncating.port, firstOnly = false)
            log("probe|truncated|start")
            val truncatedProbe = runCatching { adapter.execute(probe("/bytes", null)) }.exceptionOrNull()
            log("probe|truncated|done=" + truncatedProbe?.javaClass?.simpleName)
            assertTrue("truncated probe must be a network error: " + truncatedProbe, truncatedProbe is SiteException.Network)
            adapter.timeoutMs = 5_000L
            adapter.armFault(resetting.port, firstOnly = false)
            log("probe|reset|start")
            val resetProbe = runCatching { adapter.execute(probe("/bytes", null)) }.exceptionOrNull()
            log("probe|reset|done=" + resetProbe?.javaClass?.simpleName)
            assertTrue("reset probe must be a network error: " + resetProbe, resetProbe is SiteException.Network)
            adapter.armFault(null, firstOnly = false)
            scenario.set("range")
            val partial = adapter.execute(probe("/bytes", "bytes=0-3"))
            assertEquals(206, partial.code)
            assertEquals("0123", partial.bodyText())
            assertEquals("bytes 0-3/10", partial.header("Content-Range"))
            val full = adapter.execute(probe("/bytes", null))
            assertEquals(200, full.code)
            assertEquals("0123456789", full.bodyText())
            val unsatisfied = adapter.execute(probe("/bytes", "bytes=100-"))
            assertEquals(416, unsatisfied.code)
            assertEquals("bytes */10", unsatisfied.header("Content-Range"))
            log("controlled|range|206,200,416")
            for (id in listOf(SiteId.MANGACOPY, SiteId.COPYNOVEL)) {
                check(privacy.allowsSite(id) && registry.get(id) != null)
                val type = registry.builtIns.single { it.id == id }.javaClass
                val current = type.classLoader as DexClassLoader

                scenario.set("baseline")
                adapter.timeoutMs = 5_000L
                val baseOld = home(old, type.name, id, adapter)
                val baseNew = home(current, type.name, id, adapter)
                assertEquals("baseline " + id.value, "ok:first,second", baseOld)
                assertEquals("baseline " + id.value, "ok:first,second", baseNew)
                log("controlled|" + id.value + "|baseline|ok")

                scenario.set("redirect")
                followed.set(0)
                redirectHits.set(0)
                redirectFaults.set(1)
                requests.clear()
                val redirectOld = home(old, type.name, id, adapter)
                val oldFollowed = followed.getAndSet(0)
                val oldHops = requests.size
                redirectFaults.set(1)
                val redirectNew = home(current, type.name, id, adapter)
                val newFollowed = followed.getAndSet(0)
                val newHops = requests.size - oldHops
                log(
                    "controlled|" + id.value + "|redirect|old=" + redirectOld + "|new=" + redirectNew +
                        "|follow=" + oldFollowed + "/" + newFollowed + "|hops=" + oldHops + "/" + newHops,
                )
                assertEquals("redirect " + id.value, redirectOld, redirectNew)
                assertEquals("redirect " + id.value, "ok:first,second", redirectNew)
                assertEquals("one redirect per version must be served", 2, redirectHits.get())
                assertEquals("redirect target must not be followed by the current build", 0, newFollowed)
                assertTrue("redirect must be exercised", requests.isNotEmpty())

                scenario.set("slow")
                adapter.timeoutMs = 300L
                val stallsBefore = stalling.acceptedCount()
                adapter.armFault(stalling.port, firstOnly = true)
                val slowOld = home(old, type.name, id, adapter)
                val oldStalls = stalling.acceptedCount() - stallsBefore
                val stallsMid = stalling.acceptedCount()
                adapter.armFault(stalling.port, firstOnly = true)
                val slowNew = home(current, type.name, id, adapter)
                val newStalls = stalling.acceptedCount() - stallsMid
                adapter.armFault(null, firstOnly = false)
                assertEquals("slow " + id.value, slowOld, slowNew)
                assertEquals("slow " + id.value, "ok:first,second", slowNew)
                assertTrue("the old version must hit the delay: " + oldStalls, oldStalls > 0)
                assertTrue("the current version must hit the delay: " + newStalls, newStalls > 0)
                log(
                    "controlled|" + id.value + "|slow|recovered|stalls=" + oldStalls + "/" + newStalls,
                )

                scenario.set("truncated")
                adapter.timeoutMs = 5_000L
                val truncsBefore = truncating.acceptedCount()
                adapter.armFault(truncating.port, firstOnly = true)
                val truncatedOld = home(old, type.name, id, adapter)
                val oldTruncs = truncating.acceptedCount() - truncsBefore
                val truncsMid = truncating.acceptedCount()
                adapter.armFault(truncating.port, firstOnly = true)
                val truncatedNew = home(current, type.name, id, adapter)
                val newTruncs = truncating.acceptedCount() - truncsMid
                adapter.armFault(null, firstOnly = false)
                assertEquals("truncated " + id.value, truncatedOld, truncatedNew)
                assertEquals("truncated " + id.value, "ok:first,second", truncatedNew)
                assertTrue("the old version must hit the cut body: " + oldTruncs, oldTruncs > 0)
                assertTrue("the current version must hit the cut body: " + newTruncs, newTruncs > 0)
                log(
                    "controlled|" + id.value + "|truncated|recovered|faults=" + oldTruncs + "/" + newTruncs,
                )

                scenario.set("baseline")
                adapter.timeoutMs = 5_000L
                val resetsBefore = resetting.acceptedCount()
                adapter.armFault(resetting.port, firstOnly = true)
                val resetOld = home(old, type.name, id, adapter)
                val oldResets = resetting.acceptedCount() - resetsBefore
                val resetsMid = resetting.acceptedCount()
                adapter.armFault(resetting.port, firstOnly = true)
                val resetNew = home(current, type.name, id, adapter)
                val newResets = resetting.acceptedCount() - resetsMid
                adapter.armFault(null, firstOnly = false)
                assertEquals("reset " + id.value, resetOld, resetNew)
                assertEquals("reset " + id.value, "ok:first,second", resetNew)
                assertTrue("the old version must hit the reset: " + oldResets, oldResets > 0)
                assertTrue("the current version must hit the reset: " + newResets, newResets > 0)
                log(
                    "controlled|" + id.value + "|reset|recovered|connections=" + oldResets + "/" + newResets,
                )
            }
            assertEquals("no request may rely on the watchdog", 0, watchdogHits.get())
        } finally {
            stalling.close()
            resetting.close()
            truncating.close()
            // Idle keep-alive sockets keep the server tasks alive, so drop them first.
            direct.connectionPool.evictAll()
            strict.connectionPool.evictAll()
            server.shutdown()
            metrics.report()
        }
    }

    private fun probe(path: String, range: String?): SiteHttpRequest = SiteHttpRequest(
        url = "https://" + CopyAppProtocol.COPY_API_HOSTS.first() + path,
        siteId = SiteId.MANGACOPY,
        kind = SiteRequestKind.API,
        rangeHeader = range,
        followRedirects = false,
        allowCookies = false,
        allowCache = false,
        allowRetry = false,
    )

    private suspend fun home(loader: ClassLoader, name: String, id: SiteId, http: HttpClientAdapter): String {
        val source = checkNotNull(plugin(loader, name, id, http).feedSource)
        return try {
            val feed = withTimeout(20_000) { source.loadHome() }
            val items = feed.primaryFeedPage?.items.orEmpty().map { it.id }
            if (items.isEmpty()) "empty" else "ok:" + items.joinToString(",")
        } catch (e: CancellationException) {
            throw e
        } catch (e: SiteException) {
            "fail:" + e.javaClass.simpleName
        }
    }

    private fun controlledResponse(
        scenario: String,
        request: RecordedRequest,
        raw: String,
        path: String,
        followHome: Boolean,
        redirect: Boolean,
        redirectHits: AtomicInteger,
    ): MockResponse {
        val rows = "[{\"name\":\"One\",\"path_word\":\"first\",\"popular\":5},{\"name\":\"Two\",\"path_word\":\"second\",\"popular\":5}]"
        val system = "{\"code\":200,\"results\":{}}"
        if (redirect) {
            redirectHits.incrementAndGet()
            val separator = if (raw.contains('?')) "&" else "?"
            return MockResponse().setResponseCode(302).setHeader("Location", raw + separator + "followed=1")
        }
        if (scenario == "range") {
            return when (request.getHeader("Range")) {
                null -> MockResponse().setResponseCode(200).setBody("0123456789")
                "bytes=0-3" -> MockResponse().setResponseCode(206)
                    .setHeader("Content-Range", "bytes 0-3/10").setBody("0123")
                "bytes=100-" -> MockResponse().setResponseCode(416)
                    .setHeader("Content-Range", "bytes */10").setBody("")
                else -> MockResponse().setResponseCode(400)
            }
        }
        return when (path) {
            "/api/v3/h5/homeIndex2" -> MockResponse().setResponseCode(200)
                .setBody("{\"code\":200,\"results\":{\"newComics\":" + rows + "}}")
            "/api/v3/comics", "/api/v3/books" -> MockResponse().setResponseCode(200)
                .setBody("{\"code\":200,\"results\":{\"list\":" + rows + ",\"total\":2,\"offset\":0}}")
            "/api/v3/system/network2", "/api/v3/system/appVersion/last" ->
                MockResponse().setResponseCode(200).setBody(system)
            else -> MockResponse().setResponseCode(404)
        }
    }

    private class LoopbackAdapter(
        private val port: Int,
        private val followBase: OkHttpClient,
        private val strictBase: OkHttpClient,
    ) : HttpClientAdapter {
        @Volatile private var followClient: OkHttpClient = followBase
        @Volatile private var strictClient: OkHttpClient = strictBase
        @Volatile private var faultPort: Int? = null
        @Volatile private var faultFirstOnly: Boolean = false
        private val faultPending = AtomicBoolean(false)

        fun armFault(port: Int?, firstOnly: Boolean) {
            faultPort = port
            faultFirstOnly = firstOnly
            faultPending.set(port != null)
        }

        @Volatile var onStuck: (String) -> Unit = {}

        var timeoutMs: Long = 5_000L
            set(value) {
                field = value
                followClient = followBase.newBuilder()
                    .readTimeout(value, TimeUnit.MILLISECONDS)
                    .callTimeout(value, TimeUnit.MILLISECONDS)
                    .build()
                strictClient = strictBase.newBuilder()
                    .readTimeout(value, TimeUnit.MILLISECONDS)
                    .callTimeout(value, TimeUnit.MILLISECONDS)
                    .build()
            }

        init {
            timeoutMs = 5_000L
        }

        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            val armed = faultPort
            val targetPort = if (armed != null && (!faultFirstOnly || faultPending.compareAndSet(true, false))) {
                armed
            } else {
                port
            }
            val target = request.url.toHttpUrl().newBuilder()
                .scheme("http")
                .host("127.0.0.1")
                .port(targetPort)
                .build()
            val builder = Request.Builder().url(target)
            request.headers.forEach { (name, value) -> builder.header(name, value) }
            request.rangeHeader?.let { builder.header("Range", it) }
            if (request.method != SiteHttpMethod.GET) {
                builder.method(
                    request.method.name,
                    (request.body ?: ByteArray(0)).toRequestBody(request.contentType?.toMediaTypeOrNull()),
                )
            }
            val call = (if (request.followRedirects) followClient else strictClient).newCall(builder.build())
            val effective = minOf(request.timeoutMs ?: timeoutMs, timeoutMs)
            call.timeout().timeout(effective, TimeUnit.MILLISECONDS)
            val watchdog = java.util.Timer(true)
            watchdog.schedule(object : java.util.TimerTask() {
                override fun run() {
                    call.cancel()
                    onStuck(request.url)
                }
            }, effective + 500L)
            return try {
                call.execute().use { response ->
                    val bytes = response.body.bytes()
                    val headers = LinkedHashMap<String, MutableList<String>>()
                    val raw = response.headers
                    for (index in 0 until raw.size) {
                        headers.getOrPut(raw.name(index)) { mutableListOf() }.add(raw.value(index))
                    }
                    SiteHttpResponse(
                        code = response.code,
                        finalUrl = request.url,
                        headers = headers,
                        body = bytes,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw SiteHttpErrorMapper.fromThrowable(e, request.siteId)
            } finally {
                watchdog.cancel()
            }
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

    /** Device-side log line: the instrumentation status channel is not reliable under load. */
    private fun log(value: String) {
        val dir = diagDir ?: return
        try {
            java.io.File(dir, "controlled.log").appendText(value + "\n")
        } catch (error: java.io.IOException) {
            logFailures += error.javaClass.simpleName
        }
    }
}
