package com.raven.app.tools.sitecanary

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanaryHttpClientTest {
    @Test
    fun `transport forwards public headers but strips session headers`() = runBlocking {
        val wire = CanaryTransport { request ->
            assertEquals("fixture", request.headers["X-Version"])
            assertEquals("3", request.headers["platform"])
            assertEquals("fixture-signature", request.headers["X-Auth-Signature"])
            assertEquals("bytes=0-3", request.headers["Range"])
            assertNull(request.headers["authorization"])
            assertNull(request.headers["COOKIE"])
            assertNull(request.headers["X-Api-Key"])
            CanaryWireResponse(
                code = 206,
                headers = mapOf("Set-Cookie" to listOf("session=fixture")),
                body = "data".encodeToByteArray(),
            )
        }
        CanaryHttpClient(wire).use { transport ->
            val trace = ProbeTrace(descriptor)
            val result = withContext(trace) {
                transport.execute(
                    SiteHttpRequest(
                        url = "https://fixture.test/api",
                        kind = SiteRequestKind.API,
                        headers = mapOf(
                            "X-Version" to "fixture",
                            "platform" to "3",
                            "X-Auth-Signature" to "fixture-signature",
                            "authorization" to "Bearer fixture",
                            "COOKIE" to "session=fixture",
                            "X-Api-Key" to "fixture",
                        ),
                        rangeHeader = "bytes=0-3",
                    ),
                )
            }
            assertEquals("data", result.bodyText())
            assertNull(result.header("Set-Cookie"))
            assertEquals(listOf(HttpObservation("fixture.test", 206)), trace.snapshot())
        }
    }

    @Test
    fun `redirects outside the plugin hosts record the first status and stop`() = runBlocking {
        val wire = CanaryTransport { request ->
            assertEquals("fixture.test", request.url.host)
            CanaryWireResponse(
                code = 302,
                headers = mapOf("Location" to listOf("https://unregistered.test/follow-up")),
                body = ByteArray(0),
            )
        }
        CanaryHttpClient(wire).use { transport ->
            val trace = ProbeTrace(descriptor)
            val failure = withContext(trace) {
                runCatching { transport.execute(SiteHttpRequest("https://fixture.test/start")) }.exceptionOrNull()
            }
            assertTrue(failure is SiteException.Forbidden)
            assertEquals(listOf(HttpObservation("fixture.test", 302)), trace.snapshot())
        }
    }

    @Test
    fun `media requests do not reach the underlying client`() = runBlocking {
        var called = false
        val wire = CanaryTransport {
            called = true
            throw IllegalStateException("Unexpected network request")
        }
        CanaryHttpClient(wire).use { transport ->
            val trace = ProbeTrace(descriptor)
            val failure = withContext(trace) {
                runCatching {
                    transport.execute(SiteHttpRequest("https://fixture.test/asset.mp4", kind = SiteRequestKind.MEDIA))
                }.exceptionOrNull()
            }
            assertTrue(failure is SiteException.Unsupported)
            assertFalse(called)
            assertTrue(trace.snapshot().isEmpty())
        }
    }

    @Test
    fun `rejects invalid urls, non-https schemes, custom ports, and credentials`() = runBlocking {
        val wire = CanaryTransport { throw AssertionError("Should not invoke transport") }
        CanaryHttpClient(wire).use { transport ->
            val trace = ProbeTrace(descriptor)
            val bad = listOf(
                "not-a-url" to SiteException.ParseError::class.java,
                "http://fixture.test/page" to SiteException.Forbidden::class.java,
                "https://fixture.test:8443/page" to SiteException.Forbidden::class.java,
                "https://user:pass@fixture.test/page" to SiteException.Forbidden::class.java,
                "https://other.test/page" to SiteException.Forbidden::class.java,
            )
            for ((url, expected) in bad) {
                val failure = withContext(trace) {
                    runCatching { transport.execute(SiteHttpRequest(url)) }.exceptionOrNull()
                }
                assertTrue("Expected $expected for $url, got $failure", expected.isInstance(failure))
            }
        }
    }

    @Test
    fun `follows same-host redirects, converts 302 post to get, and enforces redirect limit`() = runBlocking {
        var calls = 0
        val methods = mutableListOf<com.raven.app.core.sitespi.SiteHttpMethod>()
        val wire = CanaryTransport { request ->
            calls++
            methods += request.method
            when (calls) {
                1 -> CanaryWireResponse(302, mapOf("Location" to listOf("/step2")), ByteArray(0))
                2 -> CanaryWireResponse(200, emptyMap(), "ok".encodeToByteArray())
                else -> CanaryWireResponse(301, mapOf("Location" to listOf("/loop-$calls")), ByteArray(0))
            }
        }
        CanaryHttpClient(wire).use { transport ->
            val trace = ProbeTrace(descriptor)
            val resp = withContext(trace) {
                transport.execute(
                    SiteHttpRequest(
                        url = "https://fixture.test/start",
                        method = com.raven.app.core.sitespi.SiteHttpMethod.POST,
                        body = "x=1".encodeToByteArray(),
                        contentType = "application/x-www-form-urlencoded",
                    ),
                )
            }
            assertEquals("ok", resp.bodyText())
            assertEquals(
                listOf(
                    com.raven.app.core.sitespi.SiteHttpMethod.POST,
                    com.raven.app.core.sitespi.SiteHttpMethod.GET,
                ),
                methods,
            )
            val loopError = withContext(trace) {
                runCatching { transport.execute(SiteHttpRequest("https://fixture.test/loop")) }.exceptionOrNull()
            }
            assertTrue(loopError is SiteException.Network)
        }
    }

    @Test
    fun `maps tls and io errors and validates proxy port bounds`() = runBlocking {
        val tlsWire = CanaryTransport { throw javax.net.ssl.SSLException("bad cert") }
        CanaryHttpClient(tlsWire).use { transport ->
            val failure = withContext(ProbeTrace(descriptor)) {
                runCatching { transport.execute(SiteHttpRequest("https://fixture.test/")) }.exceptionOrNull()
            }
            assertTrue(failure is SiteException.TlsError)
        }
        val ioWire = CanaryTransport { throw java.io.IOException("boom") }
        CanaryHttpClient(ioWire).use { transport ->
            val failure = withContext(ProbeTrace(descriptor)) {
                runCatching { transport.execute(SiteHttpRequest("https://fixture.test/")) }.exceptionOrNull()
            }
            assertTrue(failure is SiteException.Network)
        }
        val invalidPort = runCatching { canaryClient(localProxyPort = 70_000) }.exceptionOrNull()
        assertTrue(invalidPort is IllegalArgumentException)
    }

    @Test
    fun `decodes response head frames, maps native failures, and filters private addresses`() {
        val out = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(out).use { data ->
            data.writeByte(com.raven.app.core.common.NativeHttpBridge.EVENT_HEAD_V2)
            data.writeInt(200)
            data.writeByte(1)
            val peer = "1.2.3.4".toByteArray()
            data.writeInt(peer.size)
            data.write(peer)
            val key = "Content-Type".toByteArray()
            val value = "text/html".toByteArray()
            data.writeInt(key.size)
            data.write(key)
            data.writeInt(value.size)
            data.write(value)
        }
        val (code, headers) = decodeHeadV2(out.toByteArray())
        assertEquals(200, code)
        assertEquals(listOf("text/html"), headers["Content-Type"])
        assertTrue(runCatching { decodeHeadV2(byteArrayOf(5, 0)) }.exceptionOrNull() is java.io.IOException)

        assertTrue(mapNativeFailure(com.raven.app.core.common.NativeHttpBridge.FAILURE_TIMEOUT) is java.net.SocketTimeoutException)
        assertTrue(mapNativeFailure(com.raven.app.core.common.NativeHttpBridge.FAILURE_CANCELLED) is java.io.InterruptedIOException)
        assertEquals("Response exceeds the canary byte limit", mapNativeFailure(com.raven.app.core.common.NativeHttpBridge.FAILURE_LIMIT).message)
        assertTrue(mapNativeFailure(com.raven.app.core.common.NativeHttpBridge.FAILURE_TLS) is javax.net.ssl.SSLException)
        assertEquals("HTTPS transport failed", mapNativeFailure(com.raven.app.core.common.NativeHttpBridge.FAILURE_SETUP).message)

        assertFalse(isPublicAddress(java.net.InetAddress.getByName("127.0.0.1")))
        assertFalse(isPublicAddress(java.net.InetAddress.getByName("10.0.0.1")))
        assertFalse(isPublicAddress(java.net.InetAddress.getByName("100.64.0.1")))
        assertTrue(isPublicAddress(java.net.InetAddress.getByName("1.1.1.1")))
        assertTrue(isPublicAddress(java.net.InetAddress.getByName("2606:4700:4700::1111")))
    }

    private val descriptor = SiteDescriptor(SiteId.R34V, "Fixture", primaryKind = MediaKind.VIDEO, defaultHost = "fixture.test")
}
