package com.raven.app.core.network

import com.raven.app.core.common.ResponseLimitExceeded
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SiteAuthCancelledException
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class NativeSiteExchangeTest {
    private val sessions = InMemorySiteSessionStore()
    private val source = SiteHttpRequest(
        "https://example.test/page", SiteId.IWARA, kind = SiteRequestKind.API,
        headers = mapOf("X-Test" to "keep", "Range" to "bytes=1-", "Cache-Control" to "public"),
        rangeHeader = "bytes=10-", body = "sample".encodeToByteArray(), contentType = "text/plain",
        allowRetry = false, followRedirects = false, timeoutMs = 123, maxResponseBytes = 456,
    )

    @Test
    fun onlyAnonymousPublicReadsReceiveANativeTransportBudget() {
        val sample = SiteHttpRequest(source.url, SiteId.IWARA, allowCache = false, maxResponseBytes = 321)
        fun selected(request: SiteHttpRequest, signed: Boolean = false): Int? {
            var budget: Int? = null
            NativeSiteExchange(request, request.url, sessions, signed) { built, _, _, _ ->
                budget = built.tag(NativePublicRead::class.java)?.limit
            }.enqueue()
            return budget
        }
        assertEquals(if (RustParsers.available) 321 else null, selected(sample))
        assertEquals(null, selected(sample, signed = true))
        assertEquals(null, selected(sample.copy(authEpoch = 0)))
        assertEquals(null, selected(sample.copy(method = SiteHttpMethod.POST)))
        assertEquals(if (RustParsers.available) 321 else null, selected(sample.copy(kind = SiteRequestKind.MEDIA)))
        assertEquals(null, selected(sample.copy(rangeHeader = "bytes=0-1")))
        assertEquals(if (RustParsers.available) 321 else null, selected(sample.copy(kind = SiteRequestKind.MEDIA, rangeHeader = "bytes=0-1")))
        val isolated = sample.copy(sessionScope = RequestSessionScope.ISOLATED, allowCookies = false)
        val nativeBudget = if (RustParsers.available) 321 else null
        assertEquals(nativeBudget, selected(isolated))
        assertNull(selected(isolated.copy(allowCookies = true)))
        assertNull(selected(isolated.copy(headers = mapOf("Cookie" to "candidate=1"))))
        assertNull(selected(isolated.copy(rangeHeader = "bytes=0-1")))
        assertEquals(nativeBudget, selected(isolated.copy(kind = SiteRequestKind.IMAGE, rangeHeader = "bytes=0-1")))
        sessions.saveCookies(SiteId.IWARA, mapOf("s" to "fixture"))
        assertEquals(null, selected(sample))
        assertEquals(nativeBudget, selected(isolated.copy(method = SiteHttpMethod.HEAD)))
    }

    @Test
    fun decoratedHeadersAreCheckedBeforeCrossingTheTransportBoundary() {
        val request = Request.Builder().url(source.url).build()
        assertTrue(request.isPublicRead())
        for (name in listOf("Cookie", "Proxy-Authorization", "X-Api-Key", "AUTHORIZATION", "Range")) {
            assertTrue(!request.newBuilder().header(name, "example").build().isPublicRead())
        }
        assertTrue(!request.newBuilder().url("http://example.test").build().isPublicRead())
        assertTrue(!request.newBuilder().url("https://user@example.test").build().isPublicRead())
    }

    @Test
    fun sameManagedCallReceivesTheRoutedRequestAndItsBudgetOnce() {
        sessions.saveCookies(SiteId.IWARA, mapOf("s" to "fixture"))
        for (method in SiteHttpMethod.entries) for (scope in RequestSessionScope.entries) {
            for (signed in listOf(true, false)) {
                val request = source.copy(method = method, sessionScope = scope)
                val expected = request.kotlinPlan(scope == RequestSessionScope.SITE, false)
                var calls = 0
                NativeSiteExchange(request, request.url, sessions, signed) { built, route, timeout, max ->
                    calls++
                    assertEquals(if (signed) "signed" else expected.client, route)
                    assertEquals(123L, timeout)
                    assertEquals(456L, max)
                    assertSame(request, built.tag(SiteRequestTag::class.java)?.siteRequest)
                    assertEquals(method.name, built.method)
                    assertEquals("keep", built.header("X-Test"))
                    assertEquals("bytes=10-", built.header("Range"))
                    assertEquals(expected.noStore, built.cacheControl.noStore)
                    assertEquals(expected.singleExchange, built.tag(SiteExchangePermit::class.java) != null)
                    assertEquals(expected.hasBody, built.body != null)
                    built.body?.let { body ->
                        assertTrue(body.isOneShot())
                        assertEquals("sample", Buffer().also { body.writeTo(it) }.readUtf8())
                    }
                }.enqueue()
                assertEquals(1, calls)
            }
        }
    }

    @Test
    fun callbackExceptionsAreNotReplacedOrRetried() {
        val request = source.copy(method = SiteHttpMethod.POST)
        for (failure in listOf(IOException("enqueue failed"), CancellationException("cancelled"))) {
            var calls = 0
            val exchange = NativeSiteExchange(request, request.url, sessions, false) { _, _, _, _ ->
                calls++
                throw failure
            }
            assertSame(failure, assertThrows(failure.javaClass) { exchange.enqueue() })
            assertEquals(1, calls)
        }
        val malformed = request.copy(headers = mapOf("X-Bad" to "\n"))
        assertThrows(IllegalArgumentException::class.java) {
            NativeSiteExchange(malformed, malformed.url, sessions, false) { _, _, _, _ ->
                error("invalid header must stop before dispatch")
            }.enqueue()
        }
    }

    @Test
    fun typedAndTransportFailureChainsPreserveIdentityAndDiagnosticPriority() {
        val cancelled = SiteAuthCancelledException(siteId = SiteId.IWARA)
        val quota = SiteException.QuotaExceeded()
        for (chain in listOf(
            listOf(SSLException("tls"), quota),
            listOf(UnknownHostException(), CertificateException()),
            listOf(SocketTimeoutException(), cancelled),
            List(12) { IOException() },
        )) {
            val expected = kotlinFailure(chain)
            if (RustParsers.available) assertEquals(expected, nativeFailure(chain))
        }
        assertSame(quota, SiteHttpErrorMapper.fromThrowable(IOException(quota)))
        val mapped = SiteHttpErrorMapper.fromThrowable(IOException(cancelled))
        assertTrue(mapped is SiteException.Cancelled)
        assertEquals(SiteId.IWARA, mapped.siteId)
        val cancellation = CancellationException("cancelled")
        assertSame(cancellation, assertThrows(CancellationException::class.java) {
            SiteHttpErrorMapper.fromThrowable(cancellation)
        })
        val wrapper = IOException()
        val nested = CertificateException()
        wrapper.initCause(nested)
        nested.initCause(wrapper)
        assertTrue(SiteHttpErrorMapper.isTlsFailure(wrapper))
    }

    @Test
    fun rejectedMediaOnlyRefreshesForLiveRetriableRequests() {
        for (code in listOf(200, 302, 401, 403, 404, 410, 429, 500)) {
            for (mask in 0..7) {
                val reject = code in MediaRedirectCache.INVALIDATION_CODES
                assertEquals(
                    RedirectDecision(reject, reject && mask == 3),
                    redirectDecision(code, mask and 1 != 0, mask and 2 != 0, mask and 4 != 0),
                )
            }
        }
    }

    @Test
    fun rawReportedAndCheckedStatusesAgreeIncludingBrowserValidation() {
        val statuses = listOf(100, 199, 200, 204, 299, 300, 302, 399, 400, 401, 403, 404, 429, 500, 503, 509, 599)
        for (check in listOf(null, false, true)) for (reporter in listOf(false, true)) for (status in statuses) {
            val expected = kotlinResponsePlan(status, check, reporter)
            if (RustParsers.available) assertEquals(expected, nativeResponsePlan(status, check, reporter))
            assertEquals(expected, responsePlan(status, check, reporter))
        }
    }

    private fun publicRead(
        port: Int,
        path: String,
        followRedirects: Boolean = false,
        timeoutMs: Long? = null,
    ): SiteHttpRequest = SiteHttpRequest(
        url = ControlledTls.url(port, path),
        siteId = SiteId.IWARA,
        kind = SiteRequestKind.PAGE,
        followRedirects = followRedirects,
        allowCookies = false,
        allowCache = false,
        allowRetry = false,
        timeoutMs = timeoutMs,
        maxResponseBytes = 4096L,
    )

    private fun MockWebServer.recorded(): RecordedRequest =
        requireNotNull(takeRequest(2, TimeUnit.SECONDS))

    private fun assertOldClientHops(probe: ExchangeProbe, nativeHops: List<String>, fallbackHops: List<String>) {
        assertEquals(if (RustParsers.available) nativeHops else fallbackHops, probe.oldClientHops)
    }

    @Test
    fun nativePublicReadOwnsTheRedirectResponseWithoutFollowingIt() {
        ControlledTls.server().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/next"))
            val probe = exchangeProbe(sessions, followRedirects = false)
            val snapshot = runExchange(publicRead(server.port, "/start"), sessions, probe)
            assertEquals(302, snapshot.code)
            assertEquals("/next", snapshot.headers["Location"])
            assertEquals("", snapshot.body)
            assertEquals("/start", server.recorded().path)
            assertEquals(1, server.requestCount)
            if (RustParsers.available) assertTrue(snapshot.nativeTagged)
            assertOldClientHops(probe, nativeHops = emptyList(), fallbackHops = listOf("GET /start"))
        }
    }

    @Test
    fun followedRedirectKeepsEveryHopOnTheNativePath() {
        ControlledTls.server().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/next"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("next-page"))
            val probe = exchangeProbe(sessions, followRedirects = true, blockOldClient = false)
            val snapshot = runExchange(
                publicRead(server.port, "/start", followRedirects = true), sessions, probe,
            )
            assertEquals(200, snapshot.code)
            assertEquals("next-page", snapshot.body)
            assertTrue(snapshot.finalUrl.endsWith("/next"))
            assertEquals("/start", server.recorded().path)
            assertEquals("/next", server.recorded().path)
            assertEquals(2, server.requestCount)
            // Native mode keeps both hops on the native transport; the plain JVM fallback uses OkHttp.
            assertOldClientHops(
                probe,
                nativeHops = emptyList(),
                fallbackHops = listOf("GET /start", "GET /next"),
            )
            if (RustParsers.available) {
                sessions.saveCookies(SiteId.IWARA, mapOf("s" to "fixture"))
                val jar = object : CookieJar {
                    override fun loadForRequest(url: HttpUrl): List<Cookie> = error("isolated cookie lookup")
                    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>): Unit =
                        error("isolated cookie write")
                }
                val isolatedProbe = exchangeProbe(sessions, followRedirects = true, cookieJar = jar)
                server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/next")
                    .setHeader("Set-Cookie", "redirect=1; Path=/"))
                server.enqueue(MockResponse().setHeader("Set-Cookie", "final=1; Path=/").setBody("isolated"))
                val isolated = publicRead(server.port, "/start", followRedirects = true)
                    .copy(sessionScope = RequestSessionScope.ISOLATED)
                assertEquals("isolated", runExchange(isolated, sessions, isolatedProbe).body)
                for (path in listOf("/start", "/next")) {
                    val hop = server.recorded()
                    assertEquals(path, hop.path)
                    assertNull(hop.getHeader("Cookie"))
                }
                assertTrue(isolatedProbe.oldClientHops.isEmpty())
            }
        }
    }

    @Test
    fun redirectedHopReevaluatesTheRouteForTheNewHost() {
        ControlledTls.server().use { server ->
            server.start()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/start" -> MockResponse().setResponseCode(302)
                        .setHeader("Location", "https://" + ControlledTls.NEXT_HOST + ":" + server.port + "/next")
                    "/next" -> MockResponse().setResponseCode(200).setBody("next-host")
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val probe = exchangeProbe(sessions, followRedirects = true, blockOldClient = false)
            val snapshot = runExchange(
                publicRead(server.port, "/start", followRedirects = true), sessions, probe,
            )
            assertEquals(200, snapshot.code)
            assertEquals("next-host", snapshot.body)
            assertTrue(snapshot.finalUrl.startsWith("https://" + ControlledTls.NEXT_HOST + ":"))
            assertEquals("/start", server.recorded().path)
            assertEquals("/next", server.recorded().path)
            assertEquals(2, server.requestCount)
            assertOldClientHops(
                probe,
                nativeHops = emptyList(),
                fallbackHops = listOf("GET /start", "GET /next"),
            )
        }
    }

    @Test
    fun nativeReadsReuseOneConnectionUntilTheNetworkGenerationChanges() {
        CountingTlsServer().use { server ->
            val probe = exchangeProbe(sessions, followRedirects = false)
            val first = runExchange(publicRead(server.port, "/page"), sessions, probe)
            assertEquals("payload", first.body)
            val second = runExchange(publicRead(server.port, "/page"), sessions, probe)
            assertEquals("payload", second.body)
            assertEquals("two reads must share one connection", 1, server.acceptedCount())
            assertEquals(2, server.requestCount())

            // A network change drops the pooled client, so the next read opens a new connection.
            NativePublicHttp.evictIdle()
            val third = runExchange(publicRead(server.port, "/page"), sessions, probe)
            assertEquals("payload", third.body)
            assertEquals(
                "the evicted generation must not reuse the old connection",
                if (RustParsers.available) 2 else 1,
                server.acceptedCount(),
            )
            assertEquals(3, server.requestCount())
        }
    }

    @Test
    fun concurrentNativeReadsKeepTheirOwnResponses() {
        CountingTlsServer(mapOf("/alpha" to "first", "/beta" to "second")).use { server ->
            val probe = exchangeProbe(sessions, followRedirects = false)
            val results = runBlocking {
                listOf("/alpha", "/beta").map { path ->
                    async(Dispatchers.IO) { runExchange(publicRead(server.port, path), sessions, probe) }
                }.awaitAll()
            }
            assertEquals(listOf("first", "second"), results.map { it.body })
            assertEquals(2, server.requestCount())
        }
    }

    @Test
    fun aCrossHostHopCarriesNoCredentialHeaders() {
        ControlledTls.server().use { server ->
            server.start()
            val seen = CopyOnWriteArrayList<RecordedRequest>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    seen += request
                    return when (request.path) {
                        "/start" -> MockResponse().setResponseCode(302)
                            .setHeader("Location", "https://" + ControlledTls.NEXT_HOST + ":" + server.port + "/next")
                        "/next" -> MockResponse().setResponseCode(200).setBody("next-host")
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val probe = exchangeProbe(sessions, followRedirects = true, blockOldClient = false)
            val snapshot = runExchange(
                publicRead(server.port, "/start", followRedirects = true), sessions, probe,
            )
            assertEquals(200, snapshot.code)
            assertEquals("next-host", snapshot.body)
            assertEquals(2, seen.size)
            for (request in seen) {
                assertNull(request.getHeader("Cookie"))
                assertNull(request.getHeader("Authorization"))
                assertNull(request.getHeader("Proxy-Authorization"))
                assertNull(request.getHeader("X-Api-Key"))
            }
        }
    }

    @Test
    fun aRedirectToPlainHttpIsNotFollowed() {
        ControlledTls.server().use { server ->
            server.start()
            server.enqueue(
                MockResponse().setResponseCode(302)
                    .setHeader("Location", "http://" + ControlledTls.HOST + ":" + server.port + "/plain"),
            )
            // The client must not follow the downgrade itself either, so both engines return the 302.
            val probe = exchangeProbe(sessions, followRedirects = false, blockOldClient = false)
            val snapshot = runExchange(
                publicRead(server.port, "/start", followRedirects = true), sessions, probe,
            )
            assertEquals(302, snapshot.code)
            assertEquals(1, server.requestCount)
            assertOldClientHops(probe, nativeHops = emptyList(), fallbackHops = listOf("GET /start"))
        }
    }

    @Test
    fun aRedirectLoopStopsAtTheHopLimit() {
        ControlledTls.server().use { server ->
            server.start()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse().setResponseCode(302).setHeader("Location", "/loop")
            }
            val probe = exchangeProbe(sessions, followRedirects = true, blockOldClient = false)
            val error = assertThrows(ProtocolException::class.java) {
                runExchange(publicRead(server.port, "/loop", followRedirects = true), sessions, probe)
            }
            assertTrue(error.message.orEmpty().contains("Too many follow-up requests"))
            assertEquals(21, server.requestCount)
        }
    }

    @Test
    fun aSessionThatAppearsMidCallReturnsThatHopToTheGuardedClient() {
        ControlledTls.server().use { server ->
            server.start()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/start" -> {
                        sessions.saveCookies(SiteId.IWARA, mapOf("s" to "mid-call"))
                        MockResponse().setResponseCode(302).setHeader("Location", "/next")
                    }
                    "/next" -> MockResponse().setResponseCode(200).setBody("next-page")
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val probe = exchangeProbe(sessions, followRedirects = true, blockOldClient = false)
            val snapshot = runExchange(
                publicRead(server.port, "/start", followRedirects = true), sessions, probe,
            )
            assertEquals(200, snapshot.code)
            assertEquals("next-page", snapshot.body)
            assertEquals(2, server.requestCount)
            assertOldClientHops(probe, nativeHops = listOf("GET /next"), fallbackHops = listOf("GET /start", "GET /next"))
        }
    }

    @Test
    fun aConditionalReadIsAnsweredByTheNativeRead() {
        ControlledTls.server().use { server ->
            server.start()
            server.enqueue(
                MockResponse().setResponseCode(304)
                    .setHeader("ETag", "\"v1\"")
                    .setHeader("Cache-Control", "max-age=60"),
            )
            val probe = exchangeProbe(sessions, followRedirects = false)
            val request = SiteHttpRequest(
                url = ControlledTls.url(server.port, "/page"),
                siteId = SiteId.IWARA,
                kind = SiteRequestKind.PAGE,
                headers = mapOf("If-None-Match" to "\"v1\""),
                followRedirects = false,
                allowCookies = false,
                allowCache = false,
                allowRetry = false,
            )
            val snapshot = runExchange(request, sessions, probe)
            assertEquals(304, snapshot.code)
            assertEquals("\"v1\"", snapshot.headers["ETag"])
            assertEquals("max-age=60", snapshot.headers["Cache-Control"])
            assertEquals("", snapshot.body)
            assertOldClientHops(probe, nativeHops = emptyList(), fallbackHops = listOf("GET /page"))
        }
        assertExternalPublicGets()
        assertExternalHeadProbe()
    }

    private fun assertExternalHeadProbe() {
        ControlledTls.server().use { server ->
            // Exercise socket disconnects on HTTP/1.1 without multiplexed streams.
            server.protocolNegotiationEnabled = false
            server.start()
            val probe = exchangeProbe(sessions, followRedirects = false)
            val head = Request.Builder().url(ControlledTls.url(server.port, "/favicon.ico")).head().build()
            suspend fun preconnect(read: (Response) -> Unit) =
                executeExternalPublicGet(probe.client, head, limit = 0, followRedirects = false, read = read)

            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/next"))
            runBlocking {
                preconnect { response ->
                    assertEquals(302, response.code)
                    val tag = requireNotNull(response.request.tag(NativeExternalRead::class.java))
                    assertEquals(0, tag.limit)
                    assertFalse(tag.allowRange)
                    assertFalse(tag.followRedirects)
                    if (RustParsers.available) assertTrue(response.body is NativePublicBody)
                }
            }
            assertEquals(1, server.requestCount)
            val received = server.recorded()
            assertEquals("HEAD", received.method)
            assertEquals("/favicon.ico", received.path)
            assertNull(received.getHeader("Cookie"))

            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            assertThrows(IOException::class.java) {
                runBlocking { preconnect { error("Unexpected response after disconnect") } }
            }
            assertEquals("HEAD", server.recorded().method)

            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            runBlocking {
                val pending = launch(start = CoroutineStart.UNDISPATCHED) {
                    preconnect { error("Unexpected response before cancellation") }
                }
                assertEquals("HEAD", server.recorded().method)
                val call = probe.client.dispatcher.runningCalls().single()
                pending.cancelAndJoin()
                assertTrue(call.isCanceled())
            }
            assertEquals(3, server.requestCount)
        }
    }

    private fun assertExternalPublicGets() = runBlocking {
        ControlledTls.server().use { server ->
            server.start()
            val probe = exchangeProbe(sessions, followRedirects = true)
            val before = RustParsers.operationCounts()
            val conditional = Request.Builder()
                .url(ControlledTls.url(server.port, "/conditional"))
                .header("If-None-Match", "\"v1\"")
                .build()
            server.enqueue(MockResponse().setResponseCode(304).setHeader("ETag", "\"v1\""))
            executeExternalPublicGet(probe.client, conditional) { response ->
                assertEquals(304, response.code)
                assertEquals("\"v1\"", response.header("ETag"))
                assertEquals("", response.body.string())
            }
            assertEquals("\"v1\"", server.recorded().getHeader("If-None-Match"))

            val start = Request.Builder().url(ControlledTls.url(server.port, "/start")).build()
            val target = "https://${ControlledTls.NEXT_HOST}:${server.port}/next"
            repeat(2) {
                server.enqueue(
                    MockResponse().setResponseCode(302)
                        .setHeader("Location", target)
                        .setHeader("Set-Cookie", "session=private; Domain=exchange.example; Secure"),
                )
            }
            server.enqueue(MockResponse().setBody("next-host"))
            executeExternalPublicGet(probe.client, start, followRedirects = false) { response ->
                assertEquals(302, response.code)
                assertEquals(target, response.header("Location"))
            }
            assertEquals(2, server.requestCount)
            executeExternalPublicGet(probe.client, start, followRedirects = true) { response ->
                assertEquals(200, response.code)
                assertEquals(target, response.request.url.toString())
                if (RustParsers.available) assertTrue(response.body is NativePublicBody)
                assertEquals("next-host", response.body.string())
            }
            assertEquals(4, server.requestCount)
            for (path in listOf("/start", "/start", "/next")) {
                val hop = server.recorded()
                assertEquals(path, hop.path)
                assertNull(hop.getHeader("Cookie"))
                assertNull(hop.getHeader("Authorization"))
            }
            assertOldClientHops(
                probe, nativeHops = emptyList(),
                fallbackHops = listOf("GET /conditional", "GET /start", "GET /start", "GET /next"),
            )
            if (before != null) {
                val after = checkNotNull(RustParsers.operationCounts())
                assertTrue("Expected successful native HTTPS reads", after.getValue(811).first > (before[811]?.first ?: 0))
            }

            suspend fun verifyExchange(request: Request, code: Int): RecordedRequest {
                val counts = RustParsers.operationCounts()
                val reply = MockResponse().setResponseCode(code).setBody("reply")
                if (code != 200) reply.setHeader("Location", target)
                server.enqueue(reply)
                executeExternalExchange(probe.client, request, followRedirects = false) { response ->
                    assertEquals(code, response.code)
                    if (RustParsers.available) assertTrue(response.body is NativePublicBody)
                    assertEquals("reply", response.body.string())
                }
                val received = server.recorded()
                assertEquals(request.method, received.method)
                assertEquals(request.header("Authorization"), received.getHeader("Authorization"))
                assertNull(received.getHeader("Cookie"))
                if (counts != null) {
                    val after = checkNotNull(RustParsers.operationCounts())
                    assertTrue("Expected native " + request.method, after.getValue(811).first > (counts[811]?.first ?: 0))
                }
                return received
            }

            val json = """{"input":"hello"}"""
            val post = start.newBuilder()
                .header("Authorization", "Bearer example")
                .post(json.toByteArray().toRequestBody("application/json".toMediaType()))
                .build()
            val posted = verifyExchange(post, 200)
            assertEquals("application/json", posted.getHeader("Content-Type"))
            assertEquals(json, posted.body.readUtf8())

            val dav = start.newBuilder().header("Authorization", "Basic dGVzdDp0ZXN0").build()
            val propfind = dav.newBuilder()
                .header("Depth", "0")
                .method("PROPFIND", ByteArray(0).toRequestBody("application/xml".toMediaType()))
                .build()
            assertEquals("0", verifyExchange(propfind, 307).getHeader("Depth"))
            val binary = byteArrayOf(0, 1, -1, 127)
            val put = dav.newBuilder()
                .header("If-Match", "\"v1\"")
                .put(binary.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            val uploaded = verifyExchange(put, 302)
            assertEquals("\"v1\"", uploaded.getHeader("If-Match"))
            assertArrayEquals(binary, uploaded.body.readByteArray())
            assertEquals(7, server.requestCount)

            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", target))
            server.enqueue(MockResponse().setBody("redirected"))
            executeExternalExchange(probe.client, post, followRedirects = true) { response ->
                assertEquals("redirected", response.body.string())
            }
            assertEquals("POST", server.recorded().method)
            val redirected = server.recorded()
            assertEquals("GET", redirected.method)
            assertEquals("/next", redirected.path)
            assertEquals(0L, redirected.bodySize)
            assertNull(redirected.getHeader("Authorization"))
            assertNull(redirected.getHeader("Cookie"))
            assertNull(redirected.getHeader("Content-Type"))
        }
    }

    @Test
    fun aNativeReadStopsAtTheLimitInsteadOfDrainingTheBody() {
        StreamingTlsServer().use { server ->
            val probe = exchangeProbe(sessions, followRedirects = false)
            val request = SiteHttpRequest(
                url = ControlledTls.url(server.port, "/stream"),
                siteId = SiteId.IWARA,
                kind = SiteRequestKind.PAGE,
                followRedirects = false,
                allowCookies = false,
                allowCache = false,
                allowRetry = false,
                maxResponseBytes = 128L * 1024L,
            )
            assertThrows(ResponseLimitExceeded::class.java) { runExchange(request, sessions, probe) }
            server.awaitCompletion(2_000L)
            assertTrue(
                "the body must not be delivered: " + server.writtenBytes(),
                server.writtenBytes() < 32L * 1024L * 1024L,
            )
            assertOldClientHops(probe, nativeHops = emptyList(), fallbackHops = listOf("GET /stream"))
        }
    }

    @Test
    fun aCacheableReadStaysWithTheOkHttpCache() {
        ControlledTls.server().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(200).setBody("cached"))
            val probe = exchangeProbe(sessions, followRedirects = true, hasCache = true, blockOldClient = false)
            val request = SiteHttpRequest(
                url = ControlledTls.url(server.port, "/page"),
                siteId = SiteId.IWARA,
                kind = SiteRequestKind.PAGE,
                followRedirects = true,
                allowCookies = false,
                allowCache = true,
                allowRetry = true,
            )
            val snapshot = runExchange(request, sessions, probe)
            assertEquals(200, snapshot.code)
            assertEquals("cached", snapshot.body)
            // A cacheable read belongs to the OkHttp cache, so the native read must not take it.
            assertOldClientHops(probe, nativeHops = listOf("GET /page"), fallbackHops = listOf("GET /page"))
        }
    }


    @Test
    fun aDecompressedBodyStillStopsAtTheLimit() {
        val gzip = intArrayOf(0x1f, 0x8b, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x0a, 0xed, 0xc1, 0x01, 0x01, 0x00, 0x00, 0x00, 0x80, 0x90, 0xfe, 0xaf, 0xee, 0x08, 0x0a, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x6a, 0xeb, 0x8e, 0x97, 0xd7, 0x00, 0x00, 0x01, 0x00).map { it.toByte() }.toByteArray()
        ControlledTls.server().use { server ->
            server.start()
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Encoding", "gzip")
                    .setBody(Buffer().write(gzip)),
            )
            val probe = exchangeProbe(sessions, followRedirects = false)
            val request = SiteHttpRequest(
                url = ControlledTls.url(server.port, "/compressed"),
                siteId = SiteId.IWARA,
                kind = SiteRequestKind.PAGE,
                followRedirects = false,
                allowCookies = false,
                allowCache = false,
                allowRetry = false,
                maxResponseBytes = 1024L,
            )
            assertThrows(ResponseLimitExceeded::class.java) { runExchange(request, sessions, probe) }
            assertOldClientHops(
                probe,
                nativeHops = emptyList(),
                fallbackHops = listOf("GET /compressed"),
            )
        }
    }

    @Test
    fun anUntrustedCertificateIsRejectedAsATlsFailure() {
        ControlledTls.untrusted().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(200).setBody("never"))
            val probe = exchangeProbe(sessions, followRedirects = false)
            val error = assertThrows(SSLException::class.java) {
                runExchange(publicRead(server.port, "/page"), sessions, probe)
            }
            assertTrue("the host must see a TLS failure: " + error.message, SiteHttpErrorMapper.isTlsFailure(error))
            // The handshake fails before any network hop, on both engines.
            assertOldClientHops(probe, nativeHops = emptyList(), fallbackHops = emptyList())
        }
    }

    @Test
    fun aProxyRouteKeepsDestinationResolutionOnTheProxy() {
        ConnectProxy { "127.0.0.1" }.use { proxy ->
            ControlledTls.server().use { server ->
                server.start()
                server.enqueue(MockResponse().setResponseCode(200).setBody("through-proxy"))
                val lookups = CopyOnWriteArrayList<String>()
                val probe = exchangeProbe(
                    sessions,
                    followRedirects = false,
                    proxyProvider = { Proxy(Proxy.Type.HTTP, InetSocketAddress(InetAddress.getLoopbackAddress(), proxy.port)) },
                    dnsLookups = lookups,
                )
                val snapshot = runExchange(publicRead(server.port, "/page"), sessions, probe)
                assertEquals(200, snapshot.code)
                assertEquals("through-proxy", snapshot.body)
                assertEquals(
                    listOf(ControlledTls.HOST + ":" + server.port),
                    proxy.connects(),
                )
                assertEquals("the proxy owns the destination name", emptyList<String>(), lookups)
                assertOldClientHops(probe, nativeHops = emptyList(), fallbackHops = listOf("GET /page"))
            }
        }
    }

    @Test
    fun aProxyChangeOpensANewTunnelOnTheNativePath() {
        assumeTrue("The native transport owns this hop", RustParsers.available)
        ConnectProxy { "127.0.0.1" }.use { first ->
            ConnectProxy { "127.0.0.1" }.use { second ->
                ControlledTls.server().use { server ->
                    server.start()
                    server.enqueue(MockResponse().setResponseCode(200).setBody("first-proxy"))
                    server.enqueue(MockResponse().setResponseCode(200).setBody("second-proxy"))
                    var current = Proxy(
                        Proxy.Type.HTTP,
                        InetSocketAddress(InetAddress.getLoopbackAddress(), first.port),
                    )
                    val probe = exchangeProbe(sessions, followRedirects = false, proxyProvider = { current })
                    val one = runExchange(publicRead(server.port, "/one"), sessions, probe)
                    assertEquals("first-proxy", one.body)
                    assertEquals(listOf(ControlledTls.HOST + ":" + server.port), first.connects())
                    // A proxy change drops the pooled tunnel, so the next read opens a new one.
                    NativePublicHttp.evictIdle()
                    current = Proxy(
                        Proxy.Type.HTTP,
                        InetSocketAddress(InetAddress.getLoopbackAddress(), second.port),
                    )
                    val two = runExchange(publicRead(server.port, "/two"), sessions, probe)
                    assertEquals("second-proxy", two.body)
                    assertEquals(
                        "the old tunnel must not be reused",
                        listOf(ControlledTls.HOST + ":" + server.port),
                        first.connects(),
                    )
                    assertEquals(listOf(ControlledTls.HOST + ":" + server.port), second.connects())
                }
            }
        }
    }

    private fun openLive(request: SiteHttpRequest, probe: ExchangeProbe): Pair<Call, Response> {
        var call: Call? = null
        var response: Response? = null
        NativeSiteExchange(request, request.url, sessions, false) { built, _, timeoutMs, _ ->
            val created = probe.client.newCall(built)
            if (timeoutMs > 0L) created.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
            call = created
            response = created.execute()
        }.enqueue()
        return checkNotNull(call) to checkNotNull(response)
    }

    private fun InputStream.readExactly(count: Int): ByteArray {
        val bytes = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = read(bytes, offset, count - offset)
            if (read < 0) error("stream ended early at " + offset)
            offset += read
        }
        return bytes
    }

    @Test
    fun aStreamedBodyDeliversItsFirstChunkBeforeTheServerFinishes() {
        PacedTlsServer().use { server ->
            val probe = exchangeProbe(sessions, followRedirects = false, readTimeoutMs = 4_000L)
            val started = System.nanoTime()
            val (_, response) = openLive(publicRead(server.port, "/paced"), probe)
            response.use { res ->
                assertEquals(200, res.code)
                val input = res.body!!.byteStream()
                assertEquals("first-part", input.readExactly(10).decodeToString())
                assertFalse(
                    "the server already wrote the rest: the body was buffered as a whole",
                    server.secondWritten(),
                )
                server.release()
                assertEquals("second-part", input.readBytes().decodeToString())
            }
            assertTrue("the server timed out waiting for the consumer", server.releasedWhileWaiting())
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertTrue("the stream waited for the server deadline, took " + elapsedMs + "ms", elapsedMs < 1_500L)
            server.awaitFinished(2_000L)
            assertOldClientHops(probe, nativeHops = emptyList(), fallbackHops = listOf("GET /paced"))
        }
    }

    @Test
    fun aStalledStreamBodyStopsPromptlyWhenTheCallIsCancelled() {
        PacedTlsServer().use { server ->
            val probe = exchangeProbe(sessions, followRedirects = false)
            val (call, response) = openLive(publicRead(server.port, "/paced"), probe)
            response.use { res ->
                val input = res.body!!.byteStream()
                assertEquals("first-part", input.readExactly(10).decodeToString())
                var failure: Throwable? = null
                val reader = Thread(Runnable {
                    try {
                        input.readBytes()
                    } catch (error: Throwable) {
                        failure = error
                    }
                }, "paced-reader").apply {
                    isDaemon = true
                    start()
                }
                call.cancel()
                reader.join(2_000L)
                assertFalse("the stalled body read must stop after cancel", reader.isAlive)
                val error = failure
                assertTrue("expected a read failure after cancel, got " + error, error is IOException)
                if (RustParsers.available) {
                    assertTrue(
                        "native cancel must report an interrupted read, got " + error,
                        error is InterruptedIOException,
                    )
                }
            }
            server.release()
            server.awaitFinished(2_000L)
        }
    }

    @Test
    fun aCancelledCallIsNotDispatchedAfterTheNameResolutionFinishes() {
        ControlledTls.server().use { server ->
            server.start()
            val lookup = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            val probe = exchangeProbe(
                sessions,
                followRedirects = false,
                beforeLookup = {
                    lookup.countDown()
                    release.await(2_000L, TimeUnit.MILLISECONDS)
                },
            )
            var call: Call? = null
            var failure: Throwable? = null
            val worker = Thread(Runnable {
                try {
                    NativeSiteExchange(
                        publicRead(server.port, "/dns"),
                        ControlledTls.url(server.port, "/dns"),
                        sessions,
                        false,
                    ) { built, _, _, _ ->
                        val created = probe.client.newCall(built)
                        call = created
                        created.execute().close()
                    }.enqueue()
                } catch (error: Throwable) {
                    failure = error
                }
            }, "dns-cancel").apply {
                isDaemon = true
                start()
            }
            assertTrue("the name resolution must start", lookup.await(2_000L, TimeUnit.MILLISECONDS))
            call?.cancel()
            release.countDown()
            worker.join(3_000L)
            assertFalse("the cancelled request must stop", worker.isAlive)
            val error = failure
            assertTrue("expected a cancelled read, got " + error, error is IOException)
            assertTrue(
                "the failure must name the cancellation, got " + error,
                error?.message?.lowercase()?.contains("cancel") == true,
            )
            assertEquals("the cancelled call must not reach the server", 0, server.requestCount)
        }
    }

    @Test
    fun aFailingRedirectCookieLookupStopsTheRedirectChain() {
        ControlledTls.server().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/next"))
            val probe = exchangeProbe(
                sessions,
                followRedirects = true,
                cookieJar = ThrowingLookupCookieJar(),
            )
            val error = assertThrows(IOException::class.java) {
                runExchange(publicRead(server.port, "/start", followRedirects = true), sessions, probe)
            }
            assertTrue(
                "the lookup failure must reach the caller, got " + error,
                error.message?.contains("cookie lookup failed") == true,
            )
            assertEquals("the redirect must not be dispatched", 1, server.requestCount)
        }
    }

    @Test
    fun aFailingCookieStoreClosesTheNativeStream() {
        PeerCloseTlsServer().use { server ->
            // The read timeout must outlast the peer-close assertion, so only the explicit
            // cleanup can end the connection.
            val probe = exchangeProbe(
                sessions,
                followRedirects = false,
                readTimeoutMs = 8_000L,
                cookieJar = ThrowingCookieJar(),
            )
            val error = assertThrows(IOException::class.java) {
                runExchange(publicRead(server.port, "/cookie").copy(allowCookies = true), sessions, probe)
            }
            assertTrue(
                "the cookie failure must reach the caller, got " + error,
                error.message?.contains("cookie store failed") == true,
            )
            assertTrue(
                "the native stream must be closed after the cookie failure",
                server.awaitPeerClosed(3_000L),
            )
        }
    }

    @Test
    fun aCancelledContinuousStreamStopsPromptly() {
        StreamingTlsServer(chunk = ByteArray(64 * 1024), chunks = 64).use { server ->
            val probe = exchangeProbe(sessions, followRedirects = false, readTimeoutMs = 4_000L)
            val request = SiteHttpRequest(
                url = ControlledTls.url(server.port, "/stream"),
                siteId = SiteId.IWARA,
                kind = SiteRequestKind.PAGE,
                followRedirects = false,
                allowCookies = false,
                allowCache = false,
                allowRetry = false,
                maxResponseBytes = 4L * 1024L * 1024L,
            )
            val (call, response) = openLive(request, probe)
            response.use { res ->
                val input = res.body!!.byteStream()
                val buffer = ByteArray(4096)
                assertTrue("the first block must arrive", input.read(buffer) > 0)
                call.cancel()
                val started = System.nanoTime()
                var failure: Throwable? = null
                try {
                    while (input.read(buffer) >= 0) {
                        // The blocks keep arriving; the cancel must still stop the read.
                    }
                } catch (error: Throwable) {
                    failure = error
                }
                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
                assertTrue("the read must fail after cancel, got " + failure, failure is IOException)
                assertTrue("cancel must stop the read, took " + elapsedMs + "ms", elapsedMs < 2_000L)
                if (RustParsers.available) {
                    assertTrue(
                        "native cancel must report an interrupted read, got " + failure,
                        failure is InterruptedIOException,
                    )
                }
            }
        }
    }

    @Test
    fun aCallTimeoutCancelsAStalledStreamBody() {
        PacedTlsServer().use { server ->
            val probe = exchangeProbe(sessions, followRedirects = false, readTimeoutMs = 4_000L)
            val started = System.nanoTime()
            val (_, response) = openLive(publicRead(server.port, "/paced", timeoutMs = 800L), probe)
            response.use { res ->
                val input = res.body!!.byteStream()
                assertEquals("first-part", input.readExactly(10).decodeToString())
                assertThrows(IOException::class.java) { input.readBytes() }
            }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertTrue(
                "the stalled body must fail at the call timeout, took " + elapsedMs + "ms",
                elapsedMs < 1_800L,
            )
            server.release()
            server.awaitFinished(2_000L)
        }
    }

    @Test
    fun aTruncatedBodyKeepsTheCookieFromItsHeaders() {
        ControlledTls.server().use { server ->
            server.start()
            server.enqueue(
                MockResponse()
                    .setHeader("Set-Cookie", "s=1; Path=/")
                    .setBody(Buffer().write(ByteArray(2 * 1024)))
                    .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
            )
            val jar = RecordingCookieJar()
            val probe = exchangeProbe(sessions, followRedirects = false, cookieJar = jar)
            assertThrows(IOException::class.java) {
                runExchange(publicRead(server.port, "/truncated-cookie").copy(allowCookies = true), sessions, probe)
            }
            assertTrue(
                "a Set-Cookie header received with the response must be stored",
                jar.saved.any { it.name == "s" && it.value == "1" },
            )
            assertOldClientHops(
                probe,
                nativeHops = emptyList(),
                fallbackHops = listOf("GET /truncated-cookie"),
            )
        }
    }

    @Test
    fun delayedFirstByteTimesOutWithoutReplay() {
        ControlledTls.server().use { server ->
            server.start()
            server.enqueue(MockResponse().setHeadersDelay(800L, TimeUnit.MILLISECONDS).setBody("late"))
            val probe = exchangeProbe(sessions, followRedirects = false, readTimeoutMs = 200L, callTimeoutMs = 200L)
            val started = System.nanoTime()
            assertThrows(InterruptedIOException::class.java) {
                runExchange(publicRead(server.port, "/slow", timeoutMs = 200L), sessions, probe)
            }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertTrue("timeout must stay bounded, took " + elapsedMs + "ms", elapsedMs < 5_000L)
            assertEquals("/slow", server.recorded().path)
            assertEquals(1, server.requestCount)
            assertOldClientHops(probe, nativeHops = emptyList(), fallbackHops = listOf("GET /slow"))
        }
    }

    @Test
    fun truncatedBodyFailsWithoutReplay() {
        ControlledTls.server().use { server ->
            server.start()
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/octet-stream")
                    .setHeader("Content-Length", (2 * 1024).toString())
                    .setBody(Buffer().write(ByteArray(2 * 1024)))
                    .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
            )
            val probe = exchangeProbe(sessions, followRedirects = false)
            val error = assertThrows(IOException::class.java) {
                runExchange(publicRead(server.port, "/truncated"), sessions, probe)
            }
            assertFalse(
                "a mid-body reset must fail as a transport error, not a silent truncated response",
                error is InterruptedIOException,
            )
            assertEquals("/truncated", server.recorded().path)
            assertEquals(1, server.requestCount)
            assertOldClientHops(probe, nativeHops = emptyList(), fallbackHops = listOf("GET /truncated"))
        }
        // The same rule holds when the response advertises a body larger than what arrives and
        // the peer drops the connection (TCP reset) mid-body: the native transport must surface
        // an IOException and the call must never replay the request after its headers arrived.
        ControlledTls.server().use { server ->
            server.start()
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/octet-stream")
                    .setHeader("Content-Length", (8 * 1024).toString())
                    .setBody(Buffer().write(ByteArray(1024)))
                    .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
            )
            val probe = exchangeProbe(sessions, followRedirects = false)
            val error = assertThrows(IOException::class.java) {
                runExchange(publicRead(server.port, "/reset-mid-body"), sessions, probe)
            }
            assertFalse(
                "a reset after headers must not be reported as a timeout",
                error is InterruptedIOException,
            )
            assertEquals("/reset-mid-body", server.recorded().path)
            assertEquals("a reset after headers must not replay the request", 1, server.requestCount)
            assertOldClientHops(probe, nativeHops = emptyList(), fallbackHops = listOf("GET /reset-mid-body"))
        }
    }

    @Test
    fun resetConnectionFailsWithoutReplay() {
        AbortiveTlsServer().use { server ->
            val probe = exchangeProbe(sessions, followRedirects = false)
            assertThrows(IOException::class.java) {
                runExchange(publicRead(server.port, "/reset"), sessions, probe)
            }
            assertEquals(1, server.acceptedCount())
            assertOldClientHops(probe, nativeHops = emptyList(), fallbackHops = listOf("GET /reset"))
        }
    }

    @Test
    fun rangeResponsesStayWithTheOldClient() {
        ControlledTls.server().use { server ->
            server.start()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.getHeader("Range")) {
                    null -> MockResponse().setResponseCode(200).setBody("0123456789")
                    "bytes=0-3" -> MockResponse().setResponseCode(206)
                        .setHeader("Content-Range", "bytes 0-3/10").setBody("0123")
                    "bytes=100-" -> MockResponse().setResponseCode(416)
                        .setHeader("Content-Range", "bytes */10").setBody("")
                    else -> MockResponse().setResponseCode(400)
                }
            }
            val probe = exchangeProbe(sessions, followRedirects = false, blockOldClient = false)
            fun ranged(value: String?): ExchangeSnapshot = runExchange(
                SiteHttpRequest(
                    url = ControlledTls.url(server.port, "/bytes"),
                    siteId = SiteId.IWARA,
                    kind = SiteRequestKind.PAGE,
                    rangeHeader = value,
                    followRedirects = false,
                    allowCookies = false,
                    allowCache = false,
                    allowRetry = false,
                    maxResponseBytes = 4096L,
                ),
                sessions,
                probe,
            )
            val partial = ranged("bytes=0-3")
            assertEquals(206, partial.code)
            assertEquals("0123", partial.body)
            assertEquals("bytes 0-3/10", partial.headers["Content-Range"])
            assertFalse("a ranged read must stay on the old client", partial.nativeTagged)
            val full = ranged(null)
            assertEquals(200, full.code)
            assertEquals("0123456789", full.body)
            assertEquals(RustParsers.available, full.nativeTagged)
            val unsatisfied = ranged("bytes=100-")
            assertEquals(416, unsatisfied.code)
            assertFalse(unsatisfied.nativeTagged)
            assertEquals(3, server.requestCount)
            assertEquals(
                if (RustParsers.available) listOf("GET /bytes", "GET /bytes")
                else listOf("GET /bytes", "GET /bytes", "GET /bytes"),
                probe.oldClientHops,
            )
        }
    }

    @Test
    fun unmigratedKindsAreCaughtByTheOldClient() {
        if (RustParsers.available) assertNativeSiteExchanges()
        ControlledTls.server().use { server ->
            server.start()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse().setResponseCode(200).setBody("legacy")
            }
            val probe = exchangeProbe(sessions, followRedirects = true, hasCache = true, blockOldClient = false)
            val url = ControlledTls.url(server.port, "/legacy")
            fun base(kind: SiteRequestKind = SiteRequestKind.PAGE): SiteHttpRequest = SiteHttpRequest(
                url = url,
                siteId = SiteId.IWARA,
                kind = kind,
                followRedirects = false,
                allowCookies = false,
                allowCache = false,
                allowRetry = false,
            )
            fun caught(
                label: String,
                request: SiteHttpRequest,
                signed: Boolean = false,
                tagged: Boolean? = false,
                nativeWhenAvailable: Boolean = false,
            ) {
                val before = probe.oldClientHops.size
                val snapshot = runExchange(request, sessions, probe, signed = signed)
                assertEquals(label, 200, snapshot.code)
                assertEquals(label, "legacy", snapshot.body)
                val expectOkHttp = !nativeWhenAvailable || !RustParsers.available
                assertEquals(
                    label + if (expectOkHttp) " must reach OkHttp's network" else " must use native transport",
                    if (expectOkHttp) before + 1 else before,
                    probe.oldClientHops.size,
                )
                if (tagged != null && RustParsers.available) {
                    assertEquals(label + " must match native tag expectation", tagged, snapshot.nativeTagged)
                }
            }
            caught("image", base(SiteRequestKind.IMAGE), tagged = true, nativeWhenAvailable = true)
            caught("media", base(SiteRequestKind.MEDIA), tagged = true, nativeWhenAvailable = true)
            caught("range", base().copy(rangeHeader = "bytes=0-1"))
            caught(
                "post",
                base(SiteRequestKind.API).copy(
                    method = SiteHttpMethod.POST,
                    body = "sample".encodeToByteArray(),
                    contentType = "text/plain",
                ),
                tagged = true, nativeWhenAvailable = true,
            )
            caught("signed-origin", base(), signed = true)
            caught("account-epoch", base().copy(authEpoch = 0L))
            val isolated = base().copy(sessionScope = RequestSessionScope.ISOLATED)
            caught("isolated-scope", isolated, tagged = true, nativeWhenAvailable = true)
            caught("isolated-cookies", isolated.copy(allowCookies = true))
            caught("isolated-cookie-header", isolated.copy(headers = mapOf("Cookie" to "candidate=1")))
            caught(
                "isolated-authorization", isolated.copy(headers = mapOf("Authorization" to "Bearer fixture")),
                tagged = true, nativeWhenAvailable = true,
            )
            caught("isolated-epoch", isolated.copy(authEpoch = 0L))
            caught("isolated-post", isolated.copy(method = SiteHttpMethod.POST), tagged = true, nativeWhenAvailable = true)
            caught("isolated-signed", isolated, signed = true)
            caught(
                "isolated-cache",
                isolated.copy(followRedirects = true, allowCache = true, allowRetry = true),
                tagged = true,
            )
            val cacheOnly = isolated.copy(headers = mapOf("Cache-Control" to "only-if-cached"))
            val miss = runExchange(cacheOnly, sessions, probe)
            assertEquals(504, miss.code)
            assertFalse(miss.nativeTagged)
            // These stay tagged for planning but the host guard rejects them before the native packet.
            caught("credential-header", base().copy(headers = mapOf("Authorization" to "Bearer fixture")), tagged = null)
            caught(
                "follow-and-retry",
                base().copy(followRedirects = true, allowCache = true, allowRetry = true),
                tagged = null,
            )
            sessions.saveCookies(SiteId.IWARA, mapOf("s" to "fixture"))
            caught("stored-session", base(), tagged = null)
            caught("stored-session-post", base().copy(method = SiteHttpMethod.POST), tagged = null)
            assertEquals(18, server.requestCount)
        }
    }

    private fun assertNativeSiteExchanges() {
        ControlledTls.server().use { server ->
            server.start()
            val jar = RecordingCookieJar()
            val probe = exchangeProbe(sessions, followRedirects = true, cookieJar = jar)
            val bytes = byteArrayOf(0, -1, 42, 13, 10)
            val post = publicRead(server.port, "/submit", followRedirects = true).copy(
                method = SiteHttpMethod.POST, body = bytes, contentType = "application/octet-stream",
            )
            val before = RustParsers.operationCounts()
            server.enqueue(MockResponse().setHeader("Set-Cookie", "ignored=1; Path=/").setBody("accepted"))
            openLive(post, probe).second.use { response ->
                assertTrue(response.body is NativePublicBody)
                assertEquals("accepted", response.body.string())
            }
            val upload = server.recorded()
            assertEquals("POST", upload.method)
            assertArrayEquals(bytes, upload.body.readByteArray())
            assertEquals(post.contentType, upload.getHeader("Content-Type"))
            assertNull(upload.getHeader("Cookie"))
            assertTrue(jar.saved.isEmpty())
            if (before != null) {
                val after = checkNotNull(RustParsers.operationCounts())
                assertTrue(after.getValue(811).first > (before[811]?.first ?: 0))
            }

            for (code in listOf(301, 302, 303, 307, 308)) {
                server.enqueue(MockResponse().setResponseCode(code).setHeader("Location", "/result"))
                if (code < 307) server.enqueue(MockResponse().setBody("result"))
                val snapshot = runExchange(post.copy(allowRetry = true), sessions, probe)
                assertEquals("POST", server.recorded().method)
                if (code >= 307) {
                    assertEquals(code, snapshot.code)
                } else {
                    assertEquals("result", snapshot.body)
                    val next = server.recorded()
                    assertEquals("GET", next.method)
                    assertEquals(0L, next.bodySize)
                    assertNull(next.getHeader("Content-Type"))
                    assertNull(next.getHeader("Cookie"))
                }
            }
            val isolated = publicRead(server.port, "/auth", followRedirects = true).copy(
                sessionScope = RequestSessionScope.ISOLATED, headers = mapOf("Authorization" to "Bearer fixture"),
            )
            server.enqueue(MockResponse())
            assertEquals(200, runExchange(isolated.copy(method = SiteHttpMethod.HEAD), sessions, probe).code)
            val head = server.recorded()
            assertEquals("HEAD", head.method)
            assertEquals("Bearer fixture", head.getHeader("Authorization"))
            assertNull(head.getHeader("Cookie"))
            server.enqueue(MockResponse().setResponseCode(302)
                .setHeader("Location", "https://${ControlledTls.NEXT_HOST}:${server.port}/next"))
            server.enqueue(MockResponse().setBody("public"))
            assertEquals("public", runExchange(isolated, sessions, probe).body)
            assertEquals("Bearer fixture", server.recorded().getHeader("Authorization"))
            assertNull(server.recorded().getHeader("Authorization"))
            assertTrue(probe.oldClientHops.isEmpty())

            val fallback = exchangeProbe(sessions, followRedirects = false, blockOldClient = false)
            server.enqueue(MockResponse().setBody("fallback"))
            val unsupported = post.copy(headers = mapOf("X-Unsupported" to "fixture"))
            assertEquals("fallback", runExchange(unsupported, sessions, fallback).body)
            assertArrayEquals(bytes, server.recorded().body.readByteArray())
            assertEquals(listOf("POST /submit"), fallback.oldClientHops)
        }
    }

    @Test
    fun anonymousImageAndMediaRangeStreamThroughNativeTransport() {
        assumeTrue(RustParsers.available)
        PacedTlsServer().use { server ->
            val probe = exchangeProbe(sessions, followRedirects = false, blockOldClient = true)
            val mediaRequest = SiteHttpRequest(
                url = ControlledTls.url(server.port, "/paced"),
                siteId = SiteId.IWARA,
                kind = SiteRequestKind.MEDIA,
                rangeHeader = "bytes=0-15",
                followRedirects = false,
                allowCookies = false,
                allowCache = false,
                allowRetry = false,
                maxResponseBytes = 4096L,
            )
            val (call, response) = openLive(mediaRequest, probe)
            response.use { res ->
                assertEquals(200, res.code)
                val first = res.body.byteStream().readExactly(10).decodeToString()
                assertEquals("first-part", first)
                assertFalse("server must still be waiting before second part", server.secondWritten())
                server.release()
                val second = res.body.byteStream().readBytes().decodeToString()
                assertEquals("second-part", second)
            }
            assertTrue("server must have been released while waiting", server.releasedWhileWaiting())
            assertTrue("server must finish cleanly", server.awaitFinished(2_000L))
            assertFalse(call.isCanceled())
            assertTrue("old OkHttp client must not be used", probe.oldClientHops.isEmpty())
        }

        // Direct OkHttp path mirroring MediaTransportDataSourceFactory: limit=0 unbounded + 206 Range + contentLength().
        ControlledTls.server().use { server ->
            server.start()
            server.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Range", "bytes 0-11/24")
                    .setBody("partial-data"),
            )
            val probe = exchangeProbe(sessions, followRedirects = false, blockOldClient = true)
            val siteReq = SiteHttpRequest(
                url = ControlledTls.url(server.port, "/stream.mp4"),
                siteId = SiteId.IWARA,
                kind = SiteRequestKind.MEDIA,
                followRedirects = false,
                allowCookies = false,
                allowCache = false,
                allowRetry = false,
            )
            val request = Request.Builder()
                .url(siteReq.url)
                .header("Range", "bytes=0-11")
                .tag(SiteRequestTag::class.java, SiteRequestTag(SiteId.IWARA, siteReq))
                .tag(NativePublicRead::class.java, NativePublicRead(0))
                .build()
            probe.client.newCall(request).execute().use { res ->
                assertEquals(206, res.code)
                assertEquals("bytes 0-11/24", res.header("Content-Range"))
                assertEquals(12L, res.body.contentLength())
                assertEquals("partial-data", res.body.string())
            }
            assertTrue("unbounded media range must bypass OkHttp", probe.oldClientHops.isEmpty())
        }
    }
}
