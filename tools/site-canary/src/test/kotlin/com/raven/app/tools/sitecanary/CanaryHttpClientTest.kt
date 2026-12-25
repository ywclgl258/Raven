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

    private val descriptor = SiteDescriptor(SiteId.R34V, "Fixture", primaryKind = MediaKind.VIDEO, defaultHost = "fixture.test")
}
