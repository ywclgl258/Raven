package com.raven.app.core.network

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.common.NativeHttpBridge
import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.security.InMemoryVaultStorage
import com.raven.app.core.security.SessionVault
import com.raven.app.core.security.SoftwareAesGcmVaultCipher
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteAuthCancelledException
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import com.raven.app.core.sitespi.SiteCatalog
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException

class SiteHttpClientTest {
    @Test fun transportPlansPreserveEveryMethodAndCredentialScope() {
        val pool = buildTestStack().pool
        for (kind in SiteRequestKind.entries) for (method in SiteHttpMethod.entries) {
            for (mask in 0..127) {
                fun bit(n: Int) = mask and (1 shl n) != 0
                val request = SiteHttpRequest(
                    url = "https://example.test", kind = kind, method = method,
                    followRedirects = bit(0), allowCookies = bit(1), allowRetry = bit(2),
                    sessionScope = if (bit(3)) RequestSessionScope.ISOLATED else RequestSessionScope.SITE,
                    allowCache = bit(4), authEpoch = if (bit(5)) 7 else null,
                    timeoutMs = if (bit(6)) 900 else -1, maxResponseBytes = if (bit(6)) Long.MAX_VALUE else null,
                )
                val active = bit(1) && !bit(3) && bit(6)
                val challenge = !bit(3) && bit(2)
                val expected = request.kotlinPlan(active, challenge)
                if (RustParsers.available) assertEquals(expected, request.nativePlan(active, challenge))
                val client = pool.clientFor(request)
                assertEquals(request.followRedirects, client.followRedirects)
                val cookies = bit(1) && !bit(3) && kind != SiteRequestKind.IMAGE && kind != SiteRequestKind.PROBE
                assertEquals(cookies, client.cookieJar !== CookieJar.NO_COOKIES)
            }
        }
    }
    @Test fun signedOriginRejectsPrivateDnsAndUnlistedSubresourceBeforeConnection() {
        val identity = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                SiteId("signed-fixture"), "Fixture", primaryKind = MediaKind.VIDEO, defaultHost = "signed.example",
            )
        }
        val registry = SiteRegistry(emptyList())
        registry.install(SiteCatalog(listOf(identity), signedOrigins = setOf(identity.id)))
        var resolutions = 0
        val base = RavenHttpClient(dns = Dns {
            resolutions++
            listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        })
        val signed = signedOriginClient(base) { registry }
        val untagged = Request.Builder().url("https://signed.example/stream.m3u8").build()
        val (target1, req1) = routeSignedOriginRequest(base, signed, { registry }, untagged)
        assertThrows(java.net.UnknownHostException::class.java) { target1.open(req1).execute() }
        assertEquals(1, resolutions)
        val subresource = untagged.newBuilder().url("https://undeclared.example/segment.ts")
            .tag(SiteRequestTag::class.java, SiteRequestTag(siteId = identity.id)).build()
        val (target2, req2) = routeSignedOriginRequest(base, signed, { registry }, subresource)
        assertThrows(IOException::class.java) { target2.open(req2).execute() }
        assertEquals(1, resolutions)
    }


    private fun buildTestStack(
        serverHostAlias: String = "apiq.iwara.tv",
        cdnHostAlias: String = "filesq.iwara.tv",
        updateHostAlias: String = "api.github.com",
        pacerClockMs: () -> Long = System::currentTimeMillis,
        pacerDelayFn: suspend (Long) -> Unit = {},
        errorReporter: SiteErrorReporter? = null,
    ): TestNetworkStack {
        val vault = SessionVault(SoftwareAesGcmVaultCipher(), InMemoryVaultStorage())
        val iwaraPlugin = object : SitePlugin {
            override val descriptor: SiteDescriptor = SiteDescriptor(
                id = SiteId.IWARA,
                displayName = "Iwara",
                primaryKind = MediaKind.VIDEO,
                defaultHost = "www.iwara.tv",
                networkProfile = SiteNetworkProfile(
                    userAgent = "RavenTest/1.0",
                    referer = "https://www.iwara.tv/",
                    mediaReferer = "https://www.iwara.tv/",
                    apiBase = "https://apiq.iwara.tv",
                    apiHosts = setOf("apiq.iwara.tv", "api.iwara.tv"),
                    mediaDomains = setOf("iwara.tv"),
                    pageIntervalMs = 200L,
                    imageIntervalMs = 80L,
                ),
            )
            override val authProvider: AuthProvider = object : AuthProvider {
                override val mode: AuthMode = AuthMode.JwtBearer
                override fun decorateRequestHeaders(request: SiteHttpRequest, host: String): Map<String, String> {
                    val out = LinkedHashMap<String, String>()
                    out["Origin"] = "https://www.iwara.tv"
                    out["x-site"] = "www.iwara.tv"
                    // Deliberately return Authorization even on CDN to verify SiteRequestHeaderInterceptor's guard!
                    vault.getBearerToken(SiteId.IWARA)?.let { out["Authorization"] = "Bearer $it" }
                    return out
                }
            }
        }
        val registry = SiteRegistry(listOf(iwaraPlugin))

        val localDns = Ipv4FirstDns(
            delegate = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    if (hostname in setOf(serverHostAlias, cdnHostAlias, updateHostAlias, "www.iwara.tv", "iwara.tv")) {
                        listOf(InetAddress.getLoopbackAddress())
                    } else {
                        Dns.SYSTEM.lookup(hostname)
                    }
            },
        )
        val proxySelector = SystemProxySelector { null }
        val connectionPool = ConnectionPool(8, 5, TimeUnit.MINUTES)
        val dispatcher = Dispatcher()
        val rateLimitLog = RateLimitLog()
        val peerTracker = PeerTracker()
        val mediaRedirectCache = MediaRedirectCache(
            eligible = { url -> registry.isRegisteredSiteHost(url.host) },
            rateLimitLog = rateLimitLog,
        )
        val cookieJar = SiteCookieJar(vault, registry)
        val networkMonitor = NetworkMonitor(context = null, proxySelector = proxySelector, connectionPool = connectionPool)
        val pool = RavenOkHttpPool(
            cacheDir = null,
            connectionPool = connectionPool,
            dispatcher = dispatcher,
            dns = localDns,
            proxySelector = proxySelector,
            cookieJar = cookieJar,
            mediaRedirectCache = mediaRedirectCache,
            peerTracker = peerTracker,
            siteRegistryProvider = { registry },
            sessionStoreProvider = { vault },
        )
        val hostPacer = HostPacer(clockMs = pacerClockMs, delayFn = pacerDelayFn)
        val client = SiteHttpClient(
            okHttpPool = pool,
            hostPacer = hostPacer,
            sessionStore = vault,
            networkMonitor = networkMonitor,
            rateLimitLog = rateLimitLog,
            siteRegistry = registry,
            dispatchers = CustomAppDispatchers(Dispatchers.IO),
            errorReporter = errorReporter,
        )
        val diagnostics = NetworkDiagnostics(
            httpClient = client,
            networkMonitor = networkMonitor,
            proxySelector = proxySelector,
            peerTracker = peerTracker,
            hostPacer = hostPacer,
            mediaRedirectCache = mediaRedirectCache,
            siteRegistry = registry,
        )
        return TestNetworkStack(vault, registry, pool, client, hostPacer, networkMonitor, rateLimitLog, diagnostics)
    }

    private data class TestNetworkStack(
        val vault: SessionVault,
        val registry: SiteRegistry,
        val pool: RavenOkHttpPool,
        val client: SiteHttpClient,
        val hostPacer: HostPacer,
        val networkMonitor: NetworkMonitor,
        val rateLimitLog: RateLimitLog,
        val diagnostics: NetworkDiagnostics,
    )

    @Test
    fun `external clients follow redirects without reading or writing site credentials`() = runBlocking {
        val stack = buildTestStack()
        val cookies = mapOf("session" to "before")
        stack.vault.replaceCookies(SiteId.IWARA, cookies)
        stack.vault.saveBearerToken(SiteId.IWARA, "account-token")
        MockWebServer().use { server ->
            server.start()
            val initial = server.url("/latest").newBuilder().host("api.github.com").build()
            val redirected = initial.newBuilder().host("www.iwara.tv").build()
            for (client in listOf(stack.pool.externalApiClient, stack.pool.externalDownloadClient)) {
                server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", redirected.toString()))
                server.enqueue(MockResponse().setHeader("Set-Cookie", "session=changed; Path=/"))
                client.open(okhttp3.Request.Builder().url(initial).build()).execute().use { assertTrue(it.isSuccessful) }
                repeat(2) {
                    val sent = server.takeRequest()
                    assertNull(sent.getHeader("Cookie"))
                    assertNull(sent.getHeader("Authorization"))
                }
                assertEquals(cookies, stack.vault.getCookies(SiteId.IWARA))
            }
        }
        ControlledTls.server().use { server ->
            server.start()
            val probe = exchangeProbe(InMemorySiteSessionStore(), followRedirects = true)
            val request = Request.Builder().url(ControlledTls.url(server.port, "/latest")).build()
            val target = "https://${ControlledTls.NEXT_HOST}:${server.port}/package"
            repeat(2) {
                server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", target)
                    .setHeader("Set-Cookie", "session=changed; Domain=exchange.example; Path=/"))
            }
            server.enqueue(MockResponse().setBody("package"))
            executeExternalPublicGet(probe.ravenClient, request, followRedirects = false, timeoutMs = 5_000L) {
                assertEquals(302, it.code)
                assertEquals(target, it.header("Location"))
                assertFalse(requireNotNull(it.request.tag(NativeExternalRead::class.java)).followRedirects)
            }
            assertEquals(1, server.requestCount)
            executeExternalPublicGet(probe.ravenClient, request, followRedirects = true) {
                assertEquals(target, it.request.url.toString())
                assertEquals("package", it.body.string())
            }
            for (path in listOf("/latest", "/latest", "/package")) {
                val sent = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                assertEquals(path, sent.path)
                assertNull(sent.getHeader("Cookie"))
                assertNull(sent.getHeader("Authorization"))
            }
            assertTrue(probe.oldClientHops.isEmpty())
        }
    }

    @Test
    fun `shared clients keep unscoped calls and redirects out of the site cookie jar`() {
        val stack = buildTestStack()
        val jar = stack.pool.cookieJar
        jar.replaceSiteCookies(SiteId.IWARA, listOf(Cookie.Builder()
            .name("session").value("active").hostOnlyDomain("www.iwara.tv").build()))

        MockWebServer().use { server ->
            server.start()
            val site = server.url("/page").newBuilder().host("www.iwara.tv").build()
            val external = site.newBuilder().host("api.github.com").build()
            val isolated = SiteHttpRequest(site.toString(), siteId = SiteId.IWARA, sessionScope = RequestSessionScope.ISOLATED)
            val calls = listOf(
                okhttp3.Request.Builder().url(site).build() to false,
                okhttp3.Request.Builder().url(external).build() to true,
                okhttp3.Request.Builder().url(external).tag(SiteRequestTag::class.java, SiteRequestTag(SiteId.IWARA)).build() to true,
                okhttp3.Request.Builder().url(site).tag(SiteRequestTag::class.java, SiteRequestTag(SiteId.IWARA, isolated)).build() to false,
            )
            for ((request, redirect) in calls) {
                if (redirect) server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", site.toString()))
                server.enqueue(MockResponse().setHeader("Set-Cookie", "session=changed; Path=/"))
                stack.pool.pageClient.open(request).execute().close()
                repeat(if (redirect) 2 else 1) {
                    assertNull(requireNotNull(server.takeRequest(2, TimeUnit.SECONDS)).getHeader("Cookie"))
                }
                assertEquals(mapOf("session" to "active"), stack.vault.getCookies(SiteId.IWARA))
            }
        }
    }

    @Test
    fun `pre-built clients share one transport pool DNS and proxy selector while isolating image dispatcher`() {
        val stack = buildTestStack()
        val primaryDispatcherClients = listOf(
            stack.pool.pageClient,
            stack.pool.apiClient,
            stack.pool.mediaClient,
            stack.pool.probeClient,
            stack.pool.externalApiClient,
            stack.pool.externalDownloadClient,
        )
        for (c in primaryDispatcherClients) {
            assertSame(stack.pool.dns, c.dns)
            assertSame(stack.pool.proxySelector, c.proxySelector)
        }
        org.junit.Assert.assertNotSame(stack.pool.dispatcher, stack.pool.imageDispatcher)
        assertSame(stack.pool.dns, stack.pool.imageClient.dns)
        assertSame(stack.pool.proxySelector, stack.pool.imageClient.proxySelector)
    }

    @Test
    fun `attaches site headers and Bearer strictly on allowed API hosts and strips credentials on CDNs and update hosts`() = runTest {
        val apiServer = MockWebServer()
        val cdnServer = MockWebServer()
        val updateServer = MockWebServer()
        apiServer.start()
        cdnServer.start()
        updateServer.start()
        try {
            val pacedWaits = mutableListOf<Long>()
            val stack = buildTestStack(
                pacerClockMs = { 10_000L },
                pacerDelayFn = { ms -> pacedWaits.add(ms) },
            )
            stack.vault.saveBearerToken(SiteId.IWARA, "secret-jwt-123", "alice")

            apiServer.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
            apiServer.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":2}"""))
            cdnServer.enqueue(MockResponse().setResponseCode(200).setBody("binary-media"))
            updateServer.enqueue(MockResponse().setResponseCode(200).setBody("""{"tag":"v1.0"}"""))

            // 1. API host receives UA, Referer, Origin, x-site, AND Bearer token
            val apiUrl = "http://apiq.iwara.tv:${apiServer.port}/subscriptions/videos"
            val r1 = stack.client.execute(
                SiteHttpRequest(
                    url = apiUrl,
                    siteId = SiteId.IWARA,
                    kind = SiteRequestKind.API,
                    authEpoch = stack.vault.authEpoch(SiteId.IWARA),
                ),
            )
            assertEquals(200, r1.code)
            val rec1 = apiServer.takeRequest()
            assertEquals("RavenTest/1.0", rec1.getHeader("User-Agent"))
            assertEquals("https://www.iwara.tv/", rec1.getHeader("Referer"))
            assertEquals("https://www.iwara.tv", rec1.getHeader("Origin"))
            assertEquals("www.iwara.tv", rec1.getHeader("x-site"))
            assertEquals("Bearer secret-jwt-123", rec1.getHeader("Authorization"))

            // Second immediate anonymous read to the same API host starts inside the idle-host burst.
            stack.client.execute(SiteHttpRequest(url = apiUrl, siteId = SiteId.IWARA, kind = SiteRequestKind.API))
            assertEquals(emptyList<Long>(), pacedWaits)

            // 2. Media CDN host receives public UA/Referer/Origin, NEVER Authorization!
            val cdnUrl = "http://filesq.iwara.tv:${cdnServer.port}/file/abc.mp4"
            val rCdn = stack.client.execute(
                SiteHttpRequest(url = cdnUrl, siteId = SiteId.IWARA, kind = SiteRequestKind.MEDIA),
            )
            assertEquals(200, rCdn.code)
            val recCdn = cdnServer.takeRequest()
            assertEquals("RavenTest/1.0", recCdn.getHeader("User-Agent"))
            assertEquals("video", recCdn.getHeader("Sec-Fetch-Dest"))
            assertNull("Authorization MUST NEVER be sent to media CDN", recCdn.getHeader("Authorization"))
            assertNull("Cookie MUST NEVER be sent to media CDN", recCdn.getHeader("Cookie"))

            // 3. Unregistered update host receives default UA only, zero site Referer/Authorization/Cookies
            val updateUrl = "http://api.github.com:${updateServer.port}/releases/latest"
            stack.client.execute(SiteHttpRequest(url = updateUrl, kind = SiteRequestKind.API))
            val recUpdate = updateServer.takeRequest()
            assertNull(recUpdate.getHeader("Authorization"))
            assertNull(recUpdate.getHeader("Cookie"))
            assertNull(recUpdate.getHeader("Referer"))
            assertTrue(recUpdate.getHeader("User-Agent")!!.isNotBlank())
        } finally {
            apiServer.shutdown()
            cdnServer.shutdown()
            updateServer.shutdown()
        }
    }

    @Test
    fun `a non-replayable API GET only sends one request after Retry-After zero`() = runTest {
        val stack = buildTestStack()
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setBody("A replay would have consumed this response"))
            val result = runCatching {
                stack.client.execute(
                    SiteHttpRequest(
                        url = server.url("/original").newBuilder().host("www.iwara.tv").build().toString(),
                        siteId = SiteId.IWARA,
                        kind = SiteRequestKind.API,
                        followRedirects = false,
                        allowRetry = false,
                    ),
                )
            }

            assertTrue(result.getOrNull()?.code == 503 || result.exceptionOrNull() is SiteException.Network)
            assertEquals(1, server.requestCount)
            assertEquals("GET", requireNotNull(server.takeRequest(2, TimeUnit.SECONDS)).method)
        }
    }

    @Test
    fun `account-scoped API redirects hand off without credentials and the image client stops the next hop`() = runTest {
        val stack = buildTestStack()
        stack.pool.cookieJar.replaceSiteCookies(SiteId.IWARA, listOf(Cookie.Builder()
            .name("sid").value("origin-fixture").hostOnlyDomain("www.iwara.tv").build()))
        stack.vault.saveBearerToken(SiteId.IWARA, "origin-fixture")
        MockWebServer().use { server ->
            server.start()
            val site = server.url("/original").newBuilder().host("www.iwara.tv").build()
            val cdn = server.url("/original.png").newBuilder().host("filesq.iwara.tv").build()
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", cdn.toString()))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", site.toString()))
            server.enqueue(MockResponse().setBody("An image follow-up would have consumed this response"))

            val response = stack.client.execute(
                SiteHttpRequest(
                    url = site.toString(),
                    siteId = SiteId.IWARA,
                    kind = SiteRequestKind.API,
                    followRedirects = false,
                    allowRetry = false,
                    authEpoch = stack.vault.authEpoch(SiteId.IWARA),
                ),
            )
            assertEquals(302, response.code)
            assertEquals(cdn.toString(), response.header("Location"))
            assertEquals(1, server.requestCount)
            val sentToOrigin = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("sid=origin-fixture", sentToOrigin.getHeader("Cookie"))
            assertEquals("Bearer origin-fixture", sentToOrigin.getHeader("Authorization"))

            val imageRequest = okhttp3.Request.Builder().url(cdn)
                .tag(SiteRequestTag::class.java, SiteRequestTag(SiteId.IWARA))
                .tag(NoImageRedirects::class.java, NoImageRedirects)
                .build()
            assertThrows(IOException::class.java) {
                stack.pool.imageClient.open(imageRequest).execute().close()
            }
            assertEquals(2, server.requestCount)
            val sentToCdn = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertNull(sentToCdn.getHeader("Cookie"))
            assertNull(sentToCdn.getHeader("Authorization"))
        }
    }

    @Test
    fun `the API response body obeys a per-request byte budget`() = runTest {
        val stack = buildTestStack()
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("1234"))
            server.enqueue(MockResponse().setBody("1234"))
            val request = SiteHttpRequest(
                url = server.url("/original").newBuilder().host("www.iwara.tv").build().toString(),
                kind = SiteRequestKind.API,
                maxResponseBytes = 4,
            )

            assertEquals("1234", stack.client.execute(request).bodyText())
            val failure = runCatching { stack.client.execute(request.copy(maxResponseBytes = 3)) }.exceptionOrNull()
            assertTrue(failure is SiteException.Network)
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun `rejects stale authEpoch with SiteException Cancelled before hitting the network`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val stack = buildTestStack()
            stack.vault.saveBearerToken(SiteId.IWARA, "jwt-v1", "alice")
            val staleEpoch = stack.vault.authEpoch(SiteId.IWARA)

            // User logs out -> epoch increments
            stack.vault.clearSite(SiteId.IWARA)
            assertTrue(stack.vault.authEpoch(SiteId.IWARA) > staleEpoch)

            var caught: Throwable? = null
            try {
                stack.client.execute(
                    SiteHttpRequest(
                        url = "http://apiq.iwara.tv:${server.port}/subscriptions/videos",
                        siteId = SiteId.IWARA,
                        kind = SiteRequestKind.API,
                        authEpoch = staleEpoch,
                    ),
                )
            } catch (t: Throwable) {
                caught = t
            }
            assertTrue("Expected SiteException.Cancelled, got $caught", caught is SiteException.Cancelled)
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `maps HTTP status codes and TLS or transport failures to typed SiteException and logs 429`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val recorded = mutableListOf<String>()
            val stack = buildTestStack(errorReporter = { siteId, type, host, status ->
                recorded += "${siteId.value}|$type|$host|$status"
            })
            val base = "http://apiq.iwara.tv:${server.port}"

            // 429 with Retry-After -> RateLimited + logged in RateLimitLog
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "30"))
            var rateErr: Throwable? = null
            try {
                stack.client.executeChecked(SiteHttpRequest(url = "$base/v", siteId = SiteId.IWARA, kind = SiteRequestKind.API))
            } catch (t: Throwable) {
                rateErr = t
            }
            assertTrue(rateErr is SiteException.RateLimited)
            assertEquals(30L, (rateErr as SiteException.RateLimited).retryAfterSeconds)
            assertTrue(stack.rateLimitLog.report().contains("HTTP 429"))
            assertEquals(listOf("iwara|RATE_LIMITED|apiq.iwara.tv|429"), recorded)

            server.enqueue(MockResponse().setResponseCode(404).setBody("private-title"))
            val missing = stack.client.execute(
                SiteHttpRequest(url = "$base/private-title?q=private-query", siteId = SiteId.IWARA, kind = SiteRequestKind.API),
            )
            assertEquals(404, missing.code)
            assertEquals(
                listOf("iwara|RATE_LIMITED|apiq.iwara.tv|429", "iwara|NOT_FOUND|apiq.iwara.tv|404"),
                recorded,
            )

            val plugin = stack.registry.require(SiteId.IWARA)
            val reporter = SiteErrorReporter { siteId, type, host, status ->
                recorded += "${siteId.value}|$type|$host|$status"
            }
            reporter.recordSiteFailure(
                plugin,
                SiteException.ParseError("private-title + private-query"),
                requestHost = "private-cdn.example",
                responseHost = "private-edge.example",
            )
            assertEquals("iwara|PARSE_ERROR|null|null", recorded.last())

            // The next request to the same host must respect Retry-After instead of immediately retrying.
            var pacedNowMs = 10_000L
            val paced = buildTestStack(
                pacerClockMs = { pacedNowMs },
                pacerDelayFn = { ms -> pacedNowMs += ms },
            )
            val pacedBase = "http://apiq.iwara.tv:${server.port}"
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "3"))
            paced.client.execute(SiteHttpRequest(url = "$pacedBase/limited", siteId = SiteId.IWARA, kind = SiteRequestKind.API))
            assertEquals(10_000L, pacedNowMs)
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            paced.client.execute(SiteHttpRequest(url = "$pacedBase/after-limit", siteId = SiteId.IWARA, kind = SiteRequestKind.API))
            assertEquals(13_000L, pacedNowMs)

            // 401 -> AuthRequired
            assertTrue(SiteHttpErrorMapper.fromResponse(SiteHttpResponse(401, "$base/a"), SiteId.IWARA) is SiteException.AuthRequired)

            // 403 challenge vs plain
            val cf = SiteHttpErrorMapper.fromResponse(
                SiteHttpResponse(403, "$base/b", headers = mapOf("cf-mitigated" to listOf("challenge"))),
                SiteId.IWARA,
            )
            assertTrue(cf is SiteException.Forbidden && cf.isChallenge)
            val plain403 = SiteHttpErrorMapper.fromResponse(SiteHttpResponse(403, "$base/b"), SiteId.IWARA)
            assertTrue(plain403 is SiteException.Forbidden && !plain403.isChallenge)

            // 404 -> NotFound, 509 -> QuotaExceeded, 500 -> Network
            assertTrue(SiteHttpErrorMapper.fromResponse(SiteHttpResponse(404, "$base/c"), SiteId.IWARA) is SiteException.NotFound)
            assertTrue(SiteHttpErrorMapper.fromResponse(SiteHttpResponse(509, "$base/d"), SiteId.IWARA) is SiteException.QuotaExceeded)
            assertTrue(SiteHttpErrorMapper.fromResponse(SiteHttpResponse(500, "$base/e"), SiteId.IWARA) is SiteException.Network)

            // TLS exception -> SiteException.TlsError
            val tlsMapped = SiteHttpErrorMapper.fromThrowable(SSLHandshakeException("cert failed"), SiteId.IWARA)
            assertTrue(tlsMapped is SiteException.TlsError)

            // Closed port -> SiteException.Network
            val closedServer = MockWebServer()
            closedServer.start()
            val closedPort = closedServer.port
            closedServer.shutdown()
            var netErr: Throwable? = null
            try {
                stack.client.execute(SiteHttpRequest(url = "http://127.0.0.1:$closedPort/unreachable", kind = SiteRequestKind.PROBE))
            } catch (t: Throwable) {
                netErr = t
            }
            assertTrue("Expected SiteException.Network, got $netErr", netErr is SiteException.Network)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `integrates MediaRedirectCache on MEDIA requests through SiteHttpClient`() = runTest {
        val origin = MockWebServer()
        val cdn = MockWebServer()
        origin.start()
        cdn.start()
        try {
            val stack = buildTestStack()
            val cdnUrl = "http://filesq.iwara.tv:${cdn.port}/stream.mp4"
            origin.enqueue(MockResponse().setResponseCode(302).setHeader("Location", cdnUrl))
            cdn.enqueue(MockResponse().setResponseCode(200).setBody("chunk1"))
            cdn.enqueue(MockResponse().setResponseCode(200).setBody("chunk2"))

            val mediaUrl = "http://www.iwara.tv:${origin.port}/get-file/1"
            val r1 = stack.client.execute(SiteHttpRequest(url = mediaUrl, siteId = SiteId.IWARA, kind = SiteRequestKind.MEDIA))
            val r2 = stack.client.execute(SiteHttpRequest(url = mediaUrl, siteId = SiteId.IWARA, kind = SiteRequestKind.MEDIA))
            assertEquals("chunk1", r1.bodyText())
            assertEquals("chunk2", r2.bodyText())
            assertEquals(1, origin.requestCount)
            assertEquals(2, cdn.requestCount)
        } finally {
            origin.shutdown()
            cdn.shutdown()
        }
    }

    @Test
    fun `end-to-end late Set-Cookie after logout cannot restore the session through real OkHttp`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val stack = buildTestStack()
            stack.vault.saveCookies(SiteId.IWARA, mapOf("session" to "logged-in"))

            // The response is released only after logout has fully completed: the classic NET-09 race.
            val logoutDone = java.util.concurrent.CountDownLatch(1)
            val requestSent = java.util.concurrent.CountDownLatch(1)
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    requestSent.countDown()
                    logoutDone.await(10, TimeUnit.SECONDS)
                    return if (request.path == "/after-logout") {
                        MockResponse().setResponseCode(302).setHeader("Location", "/redirected")
                            .setHeader("Set-Cookie", "session=resurrected; Path=/")
                    } else {
                        MockResponse().setResponseCode(200).setBody("anonymous")
                    }
                }
            }
            val apiBase = "http://www.iwara.tv:${server.port}"

            var lateResponse: SiteHttpResponse? = null
            var lateError: Throwable? = null
            val worker = Thread {
                try {
                    lateResponse = runBlocking {
                        stack.client.execute(
                            SiteHttpRequest(url = "$apiBase/after-logout", siteId = SiteId.IWARA, kind = SiteRequestKind.PAGE),
                        )
                    }
                } catch (t: Throwable) {
                    lateError = t
                }
            }
            worker.start()

            // Wait until the request has left the device: its dispatch epoch is already captured.
            assertTrue("Request never reached the server", requestSent.await(10, TimeUnit.SECONDS))
            stack.vault.clearSite(SiteId.IWARA)
            val epochAfterLogout = stack.vault.authEpoch(SiteId.IWARA)
            logoutDone.countDown()
            worker.join(10_000)
            assertNull("In-flight request should still succeed: $lateError", lateError)
            assertNotNull(lateResponse)
            requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            val followUp = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("/redirected", followUp.path)
            assertNull(followUp.getHeader("Cookie"))

            // Logout stands: neither the plain summary nor the sealed jar regained the session.
            assertTrue("Late Set-Cookie restored the cleared session", stack.vault.getCookies(SiteId.IWARA).isEmpty())
            assertEquals(epochAfterLogout, stack.vault.authEpoch(SiteId.IWARA))

            // A following request goes out unauthenticated and the session stays logged out.
            val next = stack.client.execute(
                SiteHttpRequest(url = "$apiBase/next", siteId = SiteId.IWARA, kind = SiteRequestKind.PAGE),
            )
            assertEquals("anonymous", next.bodyText())
            assertTrue(stack.vault.getCookies(SiteId.IWARA).isEmpty())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `ISOLATED probe sends only candidate cookies and never persists response Set-Cookie`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val stack = buildTestStack()
            // Live session that must remain untouched by the candidate handshake.
            stack.vault.replaceCookies(SiteId.IWARA, mapOf("session" to "live-account"))
            val epochBefore = stack.vault.authEpoch(SiteId.IWARA)

            val base = "http://www.iwara.tv:${server.port}"
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Set-Cookie", "session=candidate-account; Path=/")
                    .setBody("verify"),
            )

            val response = stack.client.execute(
                SiteHttpRequest(
                    url = "$base/login-candidate",
                    siteId = SiteId.IWARA,
                    kind = SiteRequestKind.PAGE,
                    headers = mapOf("Cookie" to "session=candidate-account"),
                    allowCookies = false,
                    allowRetry = false,
                    sessionScope = RequestSessionScope.ISOLATED,
                ),
            )
            assertEquals("verify", response.bodyText())

            val request = server.takeRequest(5, TimeUnit.SECONDS)!!
            // Exactly the candidate cookie — no site jar decoration on top of it.
            assertEquals("session=candidate-account", request.getHeader("Cookie"))
            // The candidate response never reached the vault: live session and epoch intact.
            assertEquals("live-account", stack.vault.getCookies(SiteId.IWARA)["session"])
            assertEquals(epochBefore, stack.vault.authEpoch(SiteId.IWARA))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `Ipv4FirstDns orders IPv4 ahead of IPv6 stably`() {
        val v6a = InetAddress.getByName("2001:db8::1")
        val v4a = InetAddress.getByName("93.184.216.34")
        val v6b = InetAddress.getByName("2001:db8::2")
        val v4b = InetAddress.getByName("93.184.216.35")

        val ordered = Ipv4FirstDns.order(listOf(v6a, v4a, v6b, v4b))
        assertEquals(listOf(v4a, v4b, v6a, v6b), ordered)
        assertTrue(ordered[0] is Inet4Address)
        assertTrue(ordered[2] is Inet6Address)
    }

    @Test
    fun `SystemProxySelector never falls back to DIRECT and wraps errors as IOException`() {
        val uri = URI("https://rule34video.com/")
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 7897))
        val withFallback = object : ProxySelector() {
            override fun select(u: URI): List<Proxy> = listOf(proxy, Proxy.NO_PROXY)
            override fun connectFailed(u: URI, sa: SocketAddress, ioe: IOException) {}
        }
        val selector = SystemProxySelector { withFallback }
        assertEquals(listOf(proxy), selector.select(uri))
        assertTrue(selector.describe(uri).contains("127.0.0.1:7897"))

        // PAC exclusion (DIRECT first) stays DIRECT
        val pacDirect = object : ProxySelector() {
            override fun select(u: URI): List<Proxy> = listOf(Proxy.NO_PROXY, proxy)
            override fun connectFailed(u: URI, sa: SocketAddress, ioe: IOException) {}
        }
        assertEquals(listOf(Proxy.NO_PROXY), SystemProxySelector { pacDirect }.select(uri))

        // Failing OS selector throws IOException instead of silent DIRECT
        val broken = object : ProxySelector() {
            override fun select(u: URI): List<Proxy> = error("boom")
            override fun connectFailed(u: URI, sa: SocketAddress, ioe: IOException) {}
        }
        assertThrows(IOException::class.java) { SystemProxySelector { broken }.select(uri) }
    }

    @Test
    fun `NetworkMonitor increments routeEpoch updates isMetered and changes currentRouteKey`() {
        val stack = buildTestStack()
        val monitor = stack.networkMonitor
        assertEquals(0L, monitor.routeEpoch.value)
        val gen0 = NativeHttpBridge.currentGeneration()
        val key0 = monitor.currentRouteKey(listOf("https://www.iwara.tv"))

        monitor.onDefaultNetworkAvailable(networkHandle = 1001L, metered = true)
        assertEquals(1L, monitor.routeEpoch.value)
        assertTrue(NativeHttpBridge.currentGeneration() > gen0)
        assertTrue(monitor.isMetered.value)
        assertTrue(monitor.isConnected.value)
        val key1 = monitor.currentRouteKey(listOf("https://www.iwara.tv"))
        assertNotEquals(key0, key1)
        val gen1 = NativeHttpBridge.currentGeneration()

        monitor.onCapabilitiesChanged(networkHandle = 1001L, metered = false)
        assertFalse(monitor.isMetered.value)
        assertEquals(1L, monitor.routeEpoch.value)
        assertEquals(gen1, NativeHttpBridge.currentGeneration())

        monitor.onProxyChanged()
        assertEquals(2L, monitor.routeEpoch.value)
        assertTrue(NativeHttpBridge.currentGeneration() > gen1)
        val gen2 = NativeHttpBridge.currentGeneration()

        monitor.onDefaultNetworkLost(networkHandle = 1001L)
        assertEquals(3L, monitor.routeEpoch.value)
        assertTrue(NativeHttpBridge.currentGeneration() > gen2)
        assertFalse(monitor.isConnected.value)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `reconnecting to a metered default publishes both network flags together`() = runTest {
        val monitor = buildTestStack().networkMonitor
        monitor.onDefaultNetworkAvailable(networkHandle = 1001L, metered = false)
        monitor.onDefaultNetworkLost(networkHandle = 1001L)
        val snapshots = mutableListOf<NetworkConnectivity>()
        val meteredFlags = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            monitor.connectivity.collect { snapshots += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            monitor.isMetered.collect { meteredFlags += it }
        }

        monitor.onCapabilitiesChanged(networkHandle = 1001L, metered = false)
        monitor.onDefaultNetworkAvailable(networkHandle = 1002L, metered = true)
        monitor.onCapabilitiesChanged(networkHandle = 1001L, metered = false)

        assertEquals(
            listOf(NetworkConnectivity(isConnected = false, isMetered = false),
                NetworkConnectivity(isConnected = true, isMetered = true)),
            snapshots,
        )
        assertEquals(listOf(false, true), meteredFlags)
        assertTrue(monitor.isConnected.value)
    }

    @Test
    fun `RavenImageExtras partitions cache keys by SiteId and NetworkDiagnostics reports live probe`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val stack = buildTestStack()
            val url = "https://ehgt.org/t/01/cover.jpg"
            val keyEh = RavenImageExtras.partitionCacheKey(url, SiteId.EHENTAI, stack.registry)
            val keyEx = RavenImageExtras.partitionCacheKey(url, SiteId.EXHENTAI, stack.registry)
            assertEquals("ehentai|$url", keyEh)
            assertEquals("exhentai|$url", keyEx)
            assertNotEquals(keyEh, keyEx)

            // Auto-resolves via SiteRegistry mediaDomains when explicitSiteId is null
            val keyIwara = RavenImageExtras.partitionCacheKey("https://i.iwara.tv/image/1.jpg", null, stack.registry)
            assertEquals("iwara|https://i.iwara.tv/image/1.jpg", keyIwara)

            // Live NetworkDiagnostics probe
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            val report = stack.diagnostics.diagnose(
                siteId = SiteId.IWARA,
                probeUrl = "http://www.iwara.tv:${server.port}/private-title?search=private-query",
            )
            assertTrue(report.reachable)
            assertEquals(200, report.httpStatus)
            assertEquals("www.iwara.tv", report.targetHost)
            assertFalse(report.toDisplayText().contains("private-"))
            assertEquals(0L, report.pacingWaitCount)
            assertEquals(MediaRedirectCache.LookupStats(0, 0), report.mediaRedirectLookups)
            assertTrue(report.toDisplayText().contains("实时连接正常"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `RavenOkHttpPool clientFor honors all flag combinations accurately`() {
        val stack = buildTestStack()
        for (kind in SiteRequestKind.entries) for (cookies in listOf(true, false)) for (redirects in listOf(true, false)) {
            val request = SiteHttpRequest(
                url = "https://x.test/resource", kind = kind, allowCookies = cookies,
                followRedirects = redirects, allowRetry = false,
            )
            val client = stack.pool.clientFor(request)
            assertFalse(client.retryOnConnectionFailure)
            assertEquals(redirects, client.followRedirects)
            assertSame(stack.pool.dns, client.dns)
            if (!cookies) assertSame(CookieJar.NO_COOKIES, client.cookieJar)
        }
        val mediaNoCookieNoRedir = stack.pool.clientFor(
            SiteHttpRequest(url = "https://x.test/v.mp4", kind = SiteRequestKind.MEDIA, followRedirects = false, allowCookies = false),
        )
        assertFalse(mediaNoCookieNoRedir.followRedirects)
        assertSame(CookieJar.NO_COOKIES, mediaNoCookieNoRedir.cookieJar)

        val imageNoCookieNoRedir = stack.pool.clientFor(
            SiteHttpRequest(url = "https://x.test/1.jpg", kind = SiteRequestKind.IMAGE, followRedirects = false, allowCookies = false),
        )
        assertFalse(imageNoCookieNoRedir.followRedirects)
        assertSame(CookieJar.NO_COOKIES, imageNoCookieNoRedir.cookieJar)

        val apiNoCookieNoRetry = stack.pool.clientFor(
            SiteHttpRequest(url = "https://x.test/api", kind = SiteRequestKind.API, allowCookies = false, allowRetry = false),
        )
        assertSame(CookieJar.NO_COOKIES, apiNoCookieNoRetry.cookieJar)
        assertFalse(apiNoCookieNoRetry.retryOnConnectionFailure)

        val probeFollow = stack.pool.clientFor(
            SiteHttpRequest(url = "https://x.test/", kind = SiteRequestKind.PROBE, followRedirects = true),
        )
        assertTrue(probeFollow.followRedirects)
        assertTrue(stack.pool.lanClient.lanMode)
        assertFalse(stack.pool.lanClient.followRedirects)
        assertSame(CookieJar.NO_COOKIES, stack.pool.lanClient.cookieJar)
    }

    @Test
    fun `ISOLATED scope selects a no-cookie client so a candidate handshake never touches the jar`() {
        val stack = buildTestStack()
        for (kind in listOf(SiteRequestKind.PAGE, SiteRequestKind.API, SiteRequestKind.IMAGE, SiteRequestKind.MEDIA)) {
            val isolated = stack.pool.clientFor(
                SiteHttpRequest(
                    url = "https://www.iwara.tv/x",
                    siteId = SiteId.IWARA,
                    kind = kind,
                    allowCookies = true,
                    sessionScope = RequestSessionScope.ISOLATED,
                ),
            )
            assertSame("kind=$kind must bypass the site cookie jar", CookieJar.NO_COOKIES, isolated.cookieJar)
        }
        // SITE scope keeps the jar.
        val normal = stack.pool.clientFor(
            SiteHttpRequest(url = "https://www.iwara.tv/x", siteId = SiteId.IWARA, kind = SiteRequestKind.PAGE),
        )
        assertSame(stack.pool.cookieJar, normal.cookieJar)
    }

    @Test
    fun `interceptor-level Iwara epoch cancellation surfaces as SiteException Cancelled and a safe IOException`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val stack = buildTestStack()
            stack.vault.saveBearerToken(SiteId.IWARA, "jwt", "alice")
            val epochAtDispatch = stack.vault.authEpoch(SiteId.IWARA)

            // Session switches between dispatch and the header-decoration step.
            stack.vault.clearSite(SiteId.IWARA)

            val base = "http://apiq.iwara.tv:${server.port}"
            var caught: Throwable? = null
            try {
                stack.client.execute(
                    SiteHttpRequest(
                        url = "$base/subscriptions/videos",
                        siteId = SiteId.IWARA,
                        kind = SiteRequestKind.API,
                        authEpoch = epochAtDispatch,
                    ),
                )
            } catch (t: Throwable) {
                caught = t
            }
            assertTrue("Expected SiteException.Cancelled, got $caught", caught is SiteException.Cancelled)
            assertEquals(0, server.requestCount)

            // Keep the interceptor failure an IOException and map it back to typed cancellation.
            val raw: IOException = SiteAuthCancelledException("Iwara 会话已切换", siteId = SiteId.IWARA)
            val mapped = SiteHttpErrorMapper.fromThrowable(raw, SiteId.IWARA)
            assertTrue(mapped is SiteException.Cancelled)
            assertEquals("Iwara 会话已切换", mapped.message)
            assertEquals(SiteId.IWARA, (mapped as SiteException.Cancelled).siteId)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `account-scoped PAGE and API requests never replay the shared HTTP cache across account change`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            var cachedNowMs = 1_700_000_000_000L
            val cacheDir = java.nio.file.Files.createTempDirectory("raven-http-cache").toFile()
            try {
                val stack = buildTestStack()
                // A cache-bearing pool, mirroring production (32 MiB disk cache).
                val cachedPool = RavenOkHttpPool(
                    cacheDir = cacheDir,
                    connectionPool = stack.pool.connectionPool,
                    dispatcher = stack.pool.dispatcher,
                    dns = stack.pool.dns,
                    proxySelector = stack.pool.proxySelector,
                    cookieJar = stack.pool.cookieJar,
                    mediaRedirectCache = stack.pool.mediaRedirectCache,
                    peerTracker = PeerTracker(),
                    siteRegistryProvider = { stack.registry },
                    sessionStoreProvider = { stack.vault },
                )
                val cachedClient = SiteHttpClient(
                    okHttpPool = cachedPool,
                    hostPacer = HostPacer(clockMs = { cachedNowMs }),
                    sessionStore = stack.vault,
                    networkMonitor = stack.networkMonitor,
                    rateLimitLog = stack.rateLimitLog,
                    siteRegistry = stack.registry,
                    dispatchers = CustomAppDispatchers(Dispatchers.IO),
                )

                stack.vault.saveCookies(SiteId.IWARA, mapOf("session" to "account-A"))
                val base = "http://www.iwara.tv:${server.port}"
                server.enqueue(
                    MockResponse()
                        .setResponseCode(200)
                        .setHeader("Cache-Control", "max-age=600")
                        .setHeader("ETag", "\"a\"")
                        .setBody("body-for-account-A"),
                )
                val epochA = stack.vault.authEpoch(SiteId.IWARA)
                val ra = cachedClient.execute(
                    SiteHttpRequest(
                        url = "$base/subscriptions",
                        siteId = SiteId.IWARA,
                        kind = SiteRequestKind.PAGE,
                        authEpoch = epochA,
                    ),
                )
                assertEquals("body-for-account-A", ra.bodyText())

                // Account switch: logout then login as B.
                stack.vault.clearSite(SiteId.IWARA)
                stack.vault.saveCookies(SiteId.IWARA, mapOf("session" to "account-B"))
                val epochB = stack.vault.authEpoch(SiteId.IWARA)

                server.enqueue(
                    MockResponse()
                        .setResponseCode(200)
                        .setHeader("Cache-Control", "max-age=600")
                        .setBody("body-for-account-B"),
                )
                val rb = cachedClient.execute(
                    SiteHttpRequest(
                        url = "$base/subscriptions",
                        siteId = SiteId.IWARA,
                        kind = SiteRequestKind.PAGE,
                        authEpoch = epochB,
                    ),
                )
                assertEquals("body-for-account-B", rb.bodyText())
                assertEquals("Second account must hit the network, not the shared cache", 2, server.requestCount)
                cachedNowMs += 1_000L
            } finally {
                cacheDir.deleteRecursively()
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `evictHttpCache drops cached bodies so a later unauthenticated request refetches`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val cacheDir = java.nio.file.Files.createTempDirectory("raven-http-cache-evict").toFile()
            try {
                val stack = buildTestStack()
                val pool = RavenOkHttpPool(
                    cacheDir = cacheDir,
                    connectionPool = stack.pool.connectionPool,
                    dispatcher = stack.pool.dispatcher,
                    dns = stack.pool.dns,
                    proxySelector = stack.pool.proxySelector,
                    cookieJar = stack.pool.cookieJar,
                    mediaRedirectCache = stack.pool.mediaRedirectCache,
                    peerTracker = PeerTracker(),
                    siteRegistryProvider = { stack.registry },
                    sessionStoreProvider = { stack.vault },
                )
                val base = "http://www.iwara.tv:${server.port}"
                server.enqueue(
                    MockResponse().setResponseCode(200)
                        .setHeader("Cache-Control", "max-age=600")
                        .setBody("v1"),
                )
                // Anonymously cacheable request (no authEpoch) -> may be stored.
                pool.pageClient.open(okhttp3.Request.Builder().url("$base/page").build()).execute().use {
                    assertEquals("v1", it.body.string())
                }
                pool.evictHttpCache()
                server.enqueue(MockResponse().setResponseCode(200).setBody("v2"))
                pool.pageClient.open(okhttp3.Request.Builder().url("$base/page").build()).execute().use {
                    assertEquals("v2", it.body.string())
                }
                assertEquals(2, server.requestCount)
            } finally {
                cacheDir.deleteRecursively()
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `cross-host 302 redirect strips manually attached Cookie and Authorization while preserving unscoped WebDAV Basic auth`() = runTest {
        val originServer = MockWebServer()
        val foreignCdn = MockWebServer()
        val webdavServer = MockWebServer()
        originServer.start()
        foreignCdn.start()
        webdavServer.start()
        try {
            val stack = buildTestStack(
                serverHostAlias = "apiq.iwara.tv",
                cdnHostAlias = "foreign-cdn.example",
            )
            stack.vault.saveBearerToken(SiteId.IWARA, "iwara-secret-jwt", "alice")

            val cdnTarget = "http://foreign-cdn.example:${foreignCdn.port}/stream.mp4"
            originServer.enqueue(MockResponse().setResponseCode(302).setHeader("Location", cdnTarget))
            foreignCdn.enqueue(MockResponse().setResponseCode(200).setBody("stream-bytes"))

            val siteRes = stack.client.execute(
                SiteHttpRequest(
                    url = "http://apiq.iwara.tv:${originServer.port}/video/1",
                    siteId = SiteId.IWARA,
                    kind = SiteRequestKind.API,
                    headers = mapOf("Cookie" to "manual=secret"),
                ),
            )
            assertEquals(200, siteRes.code)
            val cdnReq = foreignCdn.takeRequest()
            assertNull("Manual Cookie must be stripped on cross-host redirect", cdnReq.getHeader("Cookie"))
            assertNull("Bearer Authorization must be stripped on cross-host redirect", cdnReq.getHeader("Authorization"))

            // Unscoped WebDAV Basic auth on apiClient must remain untouched
            webdavServer.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            val webdavReq = okhttp3.Request.Builder()
                .url(webdavServer.url("/vault/"))
                .header("Authorization", "Basic dXNlcjpwYXNz")
                .build()
            stack.pool.apiClient.open(webdavReq).execute().use { assertEquals(200, it.code) }
            assertEquals("Basic dXNlcjpwYXNz", webdavServer.takeRequest().getHeader("Authorization"))
        } finally {
            originServer.shutdown()
            foreignCdn.shutdown()
            webdavServer.shutdown()
        }
    }

    @Test
    fun `mediaClient attaches site headers before MediaRedirectCache rewrites to CDN and honors declarative pacingPolicy`() = runTest {
        val stack = buildTestStack()
        assertSame(stack.pool.mediaRedirectCache, stack.pool.mediaClient.mediaRedirectCache)
        assertTrue(stack.pool.mediaClient.credentialGuard)
        assertEquals(SiteRequestKind.MEDIA, stack.pool.mediaClient.defaultKind)

        // Declarative rateLimitCooldownMs comes from SitePacingPolicy, not hard-coded hostnames
        val customPolicy = com.raven.app.core.sitespi.SitePacingPolicy(
            paceMediaRequests = true,
            rateLimitCooldownMs = 45_000L,
        )
        assertEquals(45_000L, stack.client.rateLimitCooldownMs("any-host.example", null, customPolicy))
        assertEquals(5_000L, stack.client.rateLimitCooldownMs("rule34video.com", null, com.raven.app.core.sitespi.SitePacingPolicy.Default))
        assertEquals(12_000L, stack.client.rateLimitCooldownMs("any-host.example", 12L, customPolicy))
        assertEquals(900_000L, stack.client.rateLimitCooldownMs("any-host.example", Long.MAX_VALUE, customPolicy))

        // Coil 3 RustCoilNetworkClient converts internal X-Raven-Site-Id header into SiteRequestTag and strips it
        var capturedRequest: okhttp3.Request? = null
        val probeClient = object : RavenHttpClient() {
            override fun executeCall(call: RavenHttpCall): okhttp3.Response {
                capturedRequest = call.originalRequest
                return okhttp3.Response.Builder()
                    .request(call.originalRequest)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(ByteArray(0).toResponseBody())
                    .build()
            }
        }
        val coilClient = RustCoilNetworkClient { probeClient }
        val rawReq = coil3.network.NetworkRequest(
            url = "https://cdn.example.com/cover.jpg",
            headers = coil3.network.NetworkHeaders.Builder()
                .set(SiteImageHeadersInterceptor.INTERNAL_SITE_ID_HEADER, SiteId.IWARA.value)
                .build(),
        )
        coilClient.executeRequest(rawReq) { }
        val bridged = requireNotNull(capturedRequest)
        assertNull(
            "Internal site header must be stripped before leaving device",
            bridged.header(SiteImageHeadersInterceptor.INTERNAL_SITE_ID_HEADER),
        )
        assertEquals(SiteId.IWARA, bridged.tag(SiteRequestTag::class.java)?.siteId)
    }

    @Test
    fun `dispatchExecutor is bounded and enforces per-host concurrency cap`() {
        val executor = RavenHttpClient.dispatchExecutor
        assertEquals(8, executor.corePoolSize)
        assertEquals(64, executor.maximumPoolSize)
        assertTrue(executor.allowsCoreThreadTimeOut())

        val sameHostCount = 12
        val startedEight = java.util.concurrent.CountDownLatch(8)
        val otherHostStarted = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val allDone = java.util.concurrent.CountDownLatch(sameHostCount + 1)
        val activeSameHost = java.util.concurrent.atomic.AtomicInteger(0)
        val peakSameHost = java.util.concurrent.atomic.AtomicInteger(0)

        repeat(sameHostCount) {
            RavenHttpClient.submitDispatch("cap-test.example.com") {
                try {
                    val running = activeSameHost.incrementAndGet()
                    peakSameHost.accumulateAndGet(running, ::maxOf)
                    startedEight.countDown()
                    release.await(5, java.util.concurrent.TimeUnit.SECONDS)
                } finally {
                    activeSameHost.decrementAndGet()
                    allDone.countDown()
                }
            }
        }
        assertTrue(startedEight.await(5, java.util.concurrent.TimeUnit.SECONDS))
        RavenHttpClient.submitDispatch("other-host.example.com") {
            otherHostStarted.countDown()
            allDone.countDown()
        }
        assertTrue(
            "Requests to a different host must proceed while another host is capped at 8",
            otherHostStarted.await(5, java.util.concurrent.TimeUnit.SECONDS),
        )
        assertEquals(8, peakSameHost.get())
        release.countDown()
        assertTrue(allDone.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(8, peakSameHost.get())
    }

    @Test
    fun `RustCoilNetworkClient cancels underlying RavenHttpCall when coroutine is cancelled`() = runBlocking {
        val started = java.util.concurrent.CountDownLatch(1)
        val released = java.util.concurrent.CountDownLatch(1)
        val observedCall = java.util.concurrent.atomic.AtomicReference<RavenHttpCall>()
        val probeClient = object : RavenHttpClient() {
            override fun executeCall(call: RavenHttpCall): okhttp3.Response {
                observedCall.set(call)
                started.countDown()
                released.await(5, java.util.concurrent.TimeUnit.SECONDS)
                if (call.isCanceled()) throw java.io.InterruptedIOException("cancelled")
                return okhttp3.Response.Builder()
                    .request(call.originalRequest)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(ByteArray(0).toResponseBody())
                    .build()
            }
        }
        val coilClient = RustCoilNetworkClient { probeClient }
        val job = launch(Dispatchers.Default) {
            coilClient.executeRequest(coil3.network.NetworkRequest(url = "https://cdn.example.com/slow.jpg")) { }
        }
        assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS))
        job.cancel()
        val call = requireNotNull(observedCall.get())
        assertTrue("Cancelling coroutine must cancel underlying RavenHttpCall", call.isCanceled())
        released.countDown()
        job.join()
    }
}
