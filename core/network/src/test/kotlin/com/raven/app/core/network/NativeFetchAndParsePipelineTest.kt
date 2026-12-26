package com.raven.app.core.network

import com.raven.app.core.common.NativeHttpBridge
import com.raven.app.core.common.ResponseLimitExceeded
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.MirrorLeaseRouter
import com.raven.app.core.sitespi.MirrorProbePlan
import com.raven.app.core.sitespi.MirrorProbeResponse
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteCatalog
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Fetch-and-parse pipeline (op 635) against a real loopback HTTP server in one JNI call. */
class NativeFetchAndParsePipelineTest {
    private val hosts = listOf("one.example", "two.example")
    private val requests = hosts.map { host ->
        SiteHttpRequest(
            "https://$host/albums?o=mr", SiteId.JMCOMIC, kind = SiteRequestKind.PROBE,
            headers = mapOf("Referer" to "https://$host/"), followRedirects = false,
            allowRetry = false, allowCache = false, allowCookies = false, maxResponseBytes = 4L shl 20,
        )
    }

    private suspend fun probe(
        plan: MirrorProbePlan, first: MockWebServer, second: MockWebServer,
    ): MirrorProbeResponse {
        val packets = listOf(first, second).map { server ->
            val url = "http://127.0.0.1:${server.port}/albums?o=mr"
            RavenHttpClient.PreparedNativePacket(loopbackPacket(url), byteArrayOf(), false)
        }
        return requireNotNull(fetchMirrorProbes(plan, requests, 372, int(0), byteArrayOf(), PeerTracker(), { true }) { packets })
    }

    @Test
    fun probePolicyRejectsCredentialCacheAndRouteChangesBeforeResolvingAnyOrigin() = runBlocking {
        assumeTrue(RustParsers.available)
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                SiteId.JMCOMIC, "Fixture", primaryKind = MediaKind.COMIC,
                defaultHost = hosts.first(), mirrorHosts = hosts.drop(1),
            )
            override val hostRouter = MirrorLeaseRouter(hosts)
        }
        val registry = SiteRegistry(listOf(plugin))
        val sessions = InMemorySiteSessionStore()
        val connections = ConnectionPool()
        val proxy = SystemProxySelector { null }
        var resolutions = 0
        val pool = RavenOkHttpPool(
            null, connections, Dispatcher(), Dns {
                resolutions++
                listOf(InetAddress.getLoopbackAddress())
            }, proxy, SiteCookieJar(sessions, registry), MediaRedirectCache(eligible = { false }),
            PeerTracker(), { registry }, { sessions },
        )
        val client = ChallengeFallbackHttpClient(
            SiteHttpClient(
                pool, HostPacer(), sessions, NetworkMonitor(null, proxy, connections), RateLimitLog(), registry,
            ),
            sessions, { registry }, { null },
        )
        val route = client.currentRouteKey(requests.map { it.url })
        plugin.hostRouter.activeHost(route) { plan ->
            assertTrue(plan.accepts(requests, plugin))
            val last = requests.last()
            suspend fun rejected(candidate: SiteHttpRequest = last) {
                val batch = listOf(requests.first(), candidate)
                assertNull(client.probePublicMirrors(plan, batch, 372, int(0), byteArrayOf()))
                assertEquals(0, resolutions)
            }
            rejected(last.copy(headers = last.headers + ("Cookie" to "ignored=value")))
            rejected(last.copy(headers = last.headers + ("Authorization" to "ignored")))
            rejected(last.copy(authEpoch = 1L))
            rejected(last.copy(sessionScope = RequestSessionScope.ISOLATED))
            rejected(last.copy(kind = SiteRequestKind.PAGE))
            rejected(last.copy(allowCache = true))
            rejected(last.copy(allowCookies = true))
            rejected(last.copy(allowRetry = true))
            rejected(last.copy(followRedirects = true))
            rejected(last.copy(url = "https://external.example/albums?o=mr"))
            rejected(last.copy(url = last.url + "&extra=1"))
            registry.install(SiteCatalog(listOf(plugin), signedOrigins = setOf(plugin.id)))
            rejected()
            registry.install(SiteCatalog(listOf(plugin)))
            sessions.saveChallengeSession(plugin.id, ChallengeSession("session", "fixture", issuingOrigin = "https://one.example"))
            requireNotNull(sessions.getChallengeSession(plugin.id))
            rejected()
            sessions.clearChallengeSession(plugin.id)
            sessions.saveCookies(plugin.id, mapOf("fixture" to "existing"))
            rejected()
            null
        }
        sessions.clearSite(plugin.id)
        plugin.hostRouter.activeHost("stale route") { plan ->
            assertNull(client.probePublicMirrors(plan, requests, 372, int(0), byteArrayOf()))
            assertEquals(0, resolutions)
            null
        }
        Unit
    }

    @Test
    fun queuedProbeProjectsCatalogueAndLeasesOnlyTheHealthyHost() = runBlocking {
        assumeTrue(RustParsers.available)
        val router = MirrorLeaseRouter(hosts)
        MockWebServer().use { first ->
            MockWebServer().use { second ->
                first.enqueue(MockResponse().setResponseCode(502).setBody("Bad Gateway"))
                second.enqueue(MockResponse().setBody("""
                    <div class="list-col"><div class="thumb-overlay"><a href="/album/123">link</a></div>
                    <div class="video-title">Title</div></div>
                """.trimIndent()))
                val selected = router.activeHost("route") { plan ->
                    val result = probe(plan, first, second)
                    assertEquals(listOf(0, 1), result.attempted)
                    assertEquals("https://two.example/albums?o=mr", result.page.response.finalUrl)
                    assertTrue(result.page.response.body.isEmpty())
                    val frame = ByteBuffer.wrap(requireNotNull(result.page.parsedFrame))
                    assertEquals(0, frame.int)
                    assertEquals("/album/123", readText(frame))
                    assertEquals("Title", readText(frame))
                    result.attempted
                }
                assertEquals(hosts.last(), selected)
                assertEquals(hosts.last(), router.activeHost("route") { error("live lease must not probe") })
                assertEquals(setOf(hosts.first()), router.diagnostics().coolingDownHosts.keys)
                assertEquals(1, first.requestCount)
                assertEquals(1, second.requestCount)
            }
        }
    }

    @Test
    fun queuedProbePreservesChallengeAndRateLimitWithoutTryingAnotherHost() = runBlocking {
        assumeTrue(RustParsers.available)
        MockWebServer().use { first ->
            MockWebServer().use { second ->
                second.enqueue(MockResponse().setBody("unexpected"))
                for ((status, body, header) in listOf(
                    Triple(502, "Just a moment", null),
                    Triple(504, "Too many requests", null),
                    Triple(502, "gateway", "Set-Cookie: session=ignored"),
                    Triple(504, "gateway", "Retry-After: 42"),
                    Triple(429, "later", "Retry-After: 42"),
                    Triple(403, "challenge", "cf-mitigated: challenge"),
                    Triple(200, "Checking your browser", null),
                    Triple(302, "", "Location: /albums?o=mr"),
                )) {
                    val reply = MockResponse().setResponseCode(status).setBody(body)
                    header?.let { reply.setHeader(it.substringBefore(':'), it.substringAfter(": ")) }
                    first.enqueue(reply)
                    val router = MirrorLeaseRouter(hosts)
                    router.activeHost("route") { plan ->
                        val result = probe(plan, first, second)
                        assertEquals(listOf(0), result.attempted)
                        assertEquals(status, result.page.code)
                        assertNull(result.page.parsedFrame)
                        assertEquals(body, result.page.response.bodyText())
                        if (status == 429) assertEquals(42L, result.page.retryAfterSeconds)
                        null
                    }
                }
                assertEquals(0, second.requestCount)
            }
        }
    }

    @Test
    fun interruptedBodyDoesNotReplayAnUnclassifiedPageOnAnotherMirror() = runBlocking {
        assumeTrue(RustParsers.available)
        MockWebServer().use { first ->
            MockWebServer().use { second ->
                first.enqueue(
                    MockResponse().setBody("x".repeat(65536))
                        .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
                )
                second.enqueue(MockResponse().setBody("unexpected"))
                val router = MirrorLeaseRouter(hosts)
                val failure = try {
                    router.activeHost("route") { probe(it, first, second).attempted }
                    null
                } catch (error: java.io.IOException) {
                    error
                }
                requireNotNull(failure)
                assertNull(router.diagnostics().activeHost)
                assertEquals(1, first.requestCount)
                assertEquals(0, second.requestCount)
            }
        }
    }

    @Test
    fun cancellationReleasesStalledProbeAndNeverPromotesAMirror() = runBlocking {
        assumeTrue(RustParsers.available)
        MockWebServer().use { first ->
            MockWebServer().use { second ->
                first.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
                second.enqueue(MockResponse().setBody("unexpected"))
                val router = MirrorLeaseRouter(hosts)
                val job = launch(start = CoroutineStart.UNDISPATCHED) {
                    router.activeHost("route") { probe(it, first, second).attempted }
                }
                requireNotNull(first.takeRequest(2, TimeUnit.SECONDS))
                job.cancelAndJoin()
                withTimeout(2_000) {
                    while (RavenHttpClient.activeProbes.isNotEmpty()) delay(10)
                }
                assertNull(router.diagnostics().activeHost)
                assertEquals(0, second.requestCount)
            }
        }
    }

    @Test
    fun oneCallUsesLiveLeaseThenFailsOverAndParsesWithoutReplayingCredentials() {
        assumeTrue(RustParsers.available)
        withServer(502, byteArrayOf()) { failing ->
            withServer(200, """[{"name":"test","count":42}]""".toByteArray()) { healthy ->
                val result = NativeHttpBridge.fetchPublicMirrors(
                    listOf(healthy, failing).map { NativeHttpBridge.Mirror(loopbackPacket(it)) },
                    now = 10, lease = 1, leaseUntil = 20, parseOp = 30,
                )
                assertEquals(listOf(1, 0), result.attempted)
                assertEquals(200, result.result.statusCode)
                assertTrue(requireNotNull(result.result.parsedFrame).isNotEmpty())
            }
        }
    }

    @Test
    fun mirrorBatchRejectsPrivateRequestsAndPreservesBackoff() {
        assumeTrue(RustParsers.available)
        val rejected = loopbackPacket("http://127.0.0.1:1025/feed")
        ByteBuffer.wrap(rejected).putInt(NativeHttpBridge.MODE_SITE_AUTH_HTTPS)
        assertThrows(java.io.IOException::class.java) {
            NativeHttpBridge.fetchPublicMirrors(listOf(NativeHttpBridge.Mirror(rejected)), 10, -1, 0, 30)
        }
        withServer(429, byteArrayOf(), "Retry-After: 60\r\n") { limited ->
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { idle ->
                val result = NativeHttpBridge.fetchPublicMirrors(
                    listOf(
                        NativeHttpBridge.Mirror(loopbackPacket("http://127.0.0.1:${idle.localPort}/feed"), 100),
                        NativeHttpBridge.Mirror(loopbackPacket(limited)),
                    ), now = 10, lease = 0, leaseUntil = 15, parseOp = 30,
                )
                assertEquals(listOf(1), result.attempted)
                assertEquals(429, result.result.statusCode)
                assertNull(result.result.parsedFrame)
            }
        }
    }

    @Test
    fun fetchesHtmlAndParsesRulesFeedInOneCall() {
        assumeTrue(RustParsers.available)
        val html = """
            <div class="changed"><h2><a href="../1.html">One &amp; <b>Two</b></a></h2>
            <img class="cover" data-src="covers/a.jpg" src="placeholder"></div>
            <a class="next" href="page/2"></a>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        withServer(status = 200, body = html, extraHeaders = "X-Pipeline: yes\r\n") { url ->
            val base = "https://photos.example/archive/"
            val prefix = bytes(
                int(0),
                text(base),
            )
            val suffix = bytes(
                text("div.changed"),
                text("h2 a"),
                text("img.cover"),
                text("a.next"),
            )
            val result = NativeHttpBridge.fetchAndParse(
                packet = loopbackPacket(url),
                parseOp = 264,
                bodyMode = NativeHttpBridge.PIPELINE_BODY_LENGTH_PREFIXED,
                parsePrefix = prefix,
                parseSuffix = suffix,
            )
            assertEquals(200, result.statusCode)
            assertFalse(result.h2)
            assertTrue("peer=${result.peer}", result.peer.startsWith("127.0.0.1:"))
            assertTrue(String(result.headersRaw, Charsets.UTF_8).contains("x-pipeline"))
            val parsed = requireNotNull(result.parsedFrame) { "Expected parsed frame" }
            val frame = ByteBuffer.wrap(parsed)
            assertEquals(1, frame.int)
            assertEquals("https://photos.example/1.html", readText(frame))
            assertEquals("One & Two", readText(frame))
            assertEquals("https://photos.example/archive/covers/a.jpg", readText(frame))
            assertEquals(1, frame.int)
            assertEquals("https://photos.example/archive/page/2", readText(frame))
            assertFalse(frame.hasRemaining())
        }
    }

    @Test
    fun openStreamKeepsOnlyTheFrameOnSuccessAndReturnsOriginalBodyOnRefusal() {
        assumeTrue(RustParsers.available)
        val valid = """[{"name":"test","count":42}]"""
        for ((operation, body) in listOf(
            30 to valid,
            30 to "Just a moment",
            30 to "invalid",
            176 to """{"code":4001,"message":"验证码"}""",
            352 to """{"code":500,"msg":"retry"}""",
        )) {
            withServer(200, body.toByteArray()) { url ->
                val handle = NativeHttpBridge.open(loopbackPacket(url))
                try {
                    val head = requireNotNull(NativeHttpBridge.next(handle, 5_000))
                    assertEquals(NativeHttpBridge.EVENT_HEAD_V2, head.first().toInt())
                    val parser = PublicStreamParser(operation, 0, byteArrayOf(), byteArrayOf(), 0L, 0, false)
                    val fallback = parser.consume(handle, 1024)
                    if (body == valid) {
                        assertTrue(fallback.isEmpty())
                        assertTrue(requireNotNull(parser.frame).isNotEmpty())
                    } else {
                        assertEquals(body, fallback.decodeToString())
                        assertNull(parser.frame)
                    }
                } finally {
                    NativeHttpBridge.close(handle)
                }
            }
        }
    }

    @Test
    fun non2xxPassesThroughStatusAndHeadersWithoutParsing() {
        assumeTrue(RustParsers.available)
        withServer(status = 404, body = "nope!".toByteArray(), extraHeaders = "X-Missing: yes\r\n") { url ->
            val result = NativeHttpBridge.fetchAndParse(
                packet = loopbackPacket(url),
                parseOp = 264,
            )
            assertEquals(404, result.statusCode)
            assertTrue(String(result.headersRaw, Charsets.UTF_8).contains("x-missing"))
            assertNull(result.parsedFrame)
        }
    }

    @Test
    fun maxBodyBytesThrowsLimit() {
        assumeTrue(RustParsers.available)
        withServer(status = 200, body = ByteArray(4096) { 7 }) { url ->
            val error = assertThrows(ResponseLimitExceeded::class.java) {
                NativeHttpBridge.fetchAndParse(
                    packet = loopbackPacket(url),
                    parseOp = 264,
                    maxBodyBytes = 1024,
                )
            }
            assertTrue("message=${error.message}", error.message?.contains("size limit") == true)
        }
    }

    private fun loopbackPacket(url: String): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { data ->
            data.writeInt(NativeHttpBridge.MODE_LAN_OR_LOOPBACK_HTTP)
            writeText(data, url)
            writeText(data, "GET")
            for (n in intArrayOf(1000, 5000, 0, 0, 0)) data.writeInt(n)
            data.writeLong(NativeHttpBridge.currentGeneration())
            data.writeLong(0L)
            data.writeInt(0)
            writeText(data, "")
            data.writeInt(1)
            writeText(data, "127.0.0.1")
            data.writeInt(0)
            data.writeInt(0)
        }
        return out.toByteArray()
    }

    private fun withServer(
        status: Int,
        body: ByteArray,
        extraHeaders: String = "",
        block: (String) -> Unit,
    ) {
        val executor = Executors.newSingleThreadExecutor()
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 5_000
            val future = executor.submit {
                server.accept().use { socket ->
                    socket.soTimeout = 5_000
                    readRequestHead(socket)
                    val reason = if (status == 200) "OK" else "Not Found"
                    val head = "HTTP/1.1 $status $reason\r\nContent-Type: text/html; charset=utf-8\r\n" +
                        "Content-Length: ${body.size}\r\n${extraHeaders}Connection: close\r\n\r\n"
                    val output = socket.getOutputStream()
                    output.write(head.toByteArray(Charsets.UTF_8))
                    output.write(body)
                    output.flush()
                }
            }
            try {
                block("http://127.0.0.1:${server.localPort}/feed")
            } finally {
                runCatching { future.get(5, TimeUnit.SECONDS) }
                executor.shutdownNow()
            }
        }
    }

    private fun readRequestHead(socket: Socket) {
        val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
        }
    }

    private fun int(value: Int): ByteArray = ByteBuffer.allocate(Int.SIZE_BYTES).putInt(value).array()

    private fun text(value: String): ByteArray {
        val data = value.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(Int.SIZE_BYTES + data.size).putInt(data.size).put(data).array()
    }

    private fun bytes(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach(out::write)
        return out.toByteArray()
    }

    private fun writeText(data: DataOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        data.writeInt(bytes.size)
        data.write(bytes)
    }

    private fun readText(frame: ByteBuffer): String {
        val size = frame.int
        require(size in 0..frame.remaining())
        val value = ByteArray(size)
        frame.get(value)
        return String(value, Charsets.UTF_8)
    }
}
