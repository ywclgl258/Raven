package com.raven.app.core.network

import com.raven.app.core.common.NativeHttpBridge
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Verifies the production [RavenHttpClient.fetchAndParse] + [RustParsers.decodeFrame] op 635 path. */
class SiteHttpFetchAndParseTest {
    @Test
    fun onlyPublicPageAndApiGetsMayUseTheStreamParser() {
        val page = SiteHttpRequest("https://example.invalid/", siteId = SiteId.ASMR100)
        assertTrue(page.copy(headers = mapOf("Referer" to page.url), timeoutMs = 42L).isPublicParseCandidate())
        assertTrue(page.copy(kind = SiteRequestKind.API, allowCookies = false).isPublicParseCandidate())
        listOf(
            page.copy(url = "https://test@example.invalid/"),
            page.copy(url = "http://example.invalid/"),
            page.copy(authEpoch = 0),
            page.copy(method = com.raven.app.core.sitespi.SiteHttpMethod.POST),
            page.copy(sessionScope = com.raven.app.core.sitespi.RequestSessionScope.ISOLATED),
            page.copy(kind = SiteRequestKind.MEDIA),
            page.copy(body = byteArrayOf(1)),
            page.copy(rangeHeader = "bytes=0-"),
        ).forEach { assertTrue(!it.isPublicParseCandidate()) }
        listOf("Cookie", "authorization", "Range", "X-Api-Key", "X-Token").forEach { header ->
            assertTrue(!page.copy(headers = mapOf(header to "test")).isPublicParseCandidate())
        }
    }

    @Test
    fun ravenHttpClientFetchAndParseRunsOp30InOneNativeCall() {
        assumeTrue(RustParsers.available)
        val json = """[{"name":"sole_female","count":42,"i18n":{"zh-cn":"单女主"}}]""".toByteArray(Charsets.UTF_8)
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val executor = Executors.newSingleThreadExecutor()
        try {
            executor.submit {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
                    while (!reader.readLine().isNullOrEmpty()) {
                        // Drain request headers.
                    }
                    val header = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${json.size}\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().write(header.toByteArray(Charsets.UTF_8))
                    socket.getOutputStream().write(json)
                    socket.getOutputStream().flush()
                }
            }
            val client = RavenHttpClient(
                dns = { listOf(InetAddress.getByName("127.0.0.1")) },
                proxy = Proxy.NO_PROXY,
                lanMode = true,
                publicOnly = true,
            )
            val request = Request.Builder()
                .url("http://127.0.0.1:${server.localPort}/api/tags/")
                .get()
                .build()
            val result = client.fetchAndParse(
                request = request,
                parseOp = 30,
                bodyMode = NativeHttpBridge.PIPELINE_BODY_RAW,
            )
            assertEquals(200, result.statusCode)
            val frame = requireNotNull(result.parsedFrame) { "Expected parsed frame from op 635" }
            val parsed = RustParsers.decodeFrame(30, frame) {
                require(flag()) { "Expected present ASMR response" }
                buildList {
                    while (hasRemaining()) {
                        val count = int()
                        val slug = text()
                        val title = text()
                        val subtitle = text()
                        val kw = text()
                        add(listOf(count.toString(), slug, title, subtitle, kw))
                    }
                }
            }
            assertNotNull(parsed)
            assertEquals(1, parsed?.size)
            assertEquals("sole_female", parsed?.first()?.get(1))
            assertEquals("42", parsed?.first()?.get(0))
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun siteHttpRequestIneligibleForFetchAndParseReturnsNullSafely() = runBlocking {
        // Basic smoke ensuring default HttpClientAdapter.fetchAndParse returns null without breaking fakes.
        val fake = object : com.raven.app.core.sitespi.HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest) = error("unused")
        }
        val res = fake.fetchAndParse(
            SiteHttpRequest(url = "https://example.invalid", siteId = SiteId.ASMR100, kind = SiteRequestKind.API),
            parseOp = 30,
        )
        assertTrue(res == null)
    }
}
