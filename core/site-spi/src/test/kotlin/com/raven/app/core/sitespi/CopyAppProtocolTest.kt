package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyAppProtocolTest {
    private val site = SiteId.MANGACOPY
    private val protocol = CopyAppProtocol

    @Test
    fun dateAndAnonymousHeadersUseTheSameUtcEightBoundary() {
        assertEquals("1970.01.01", protocol.utc8Date(57_599_999L))
        val store = InMemorySiteSessionStore()
        val identity = protocol.stableDeviceIdentity(store, site)
        assertEquals(identity, protocol.stableDeviceIdentity(store, site))
        assertEquals(16, identity.first.length)
        assertEquals(16, identity.second.length)
        val headers = protocol.buildCopyAppHeaders(
            device = identity.first, pseudoId = identity.second, epochMillis = 57_600_000L,
        )
        assertEquals("1970.01.02", headers["dt"])
        assertEquals("57600", headers["X-Auth-Timestamp"])
        assertEquals(identity.first, headers["device"])
        assertEquals(identity.second, headers["pseudoid"])
        assertFalse("Authorization" in headers)
    }

    @Test
    fun discoveryDoesNotGrantAccountAccess() {
        val pinned = listOf("api.example.test")
        assertTrue(protocol.isPinnedApiHost(" API.Example.Test ", pinned))
        assertFalse(protocol.isPinnedApiHost("images.api.example.test", pinned))
        assertTrue(protocol.isValidDiscoveredHost("images.example.test"))
        assertFalse(protocol.isValidDiscoveredHost(""))
        assertFalse(protocol.isValidDiscoveredHost("127.0.0.1"))
        assertFalse(protocol.isValidDiscoveredHost("example.test/path"))
        val store = InMemorySiteSessionStore()
        assertTrue(protocol.accountHeaders(store, site, null, false, "changed").isEmpty())
        assertTrue(protocol.accountHeaders(store, site, null, true, "changed").isEmpty())
    }

    @Test
    fun errorsDistinguishExpiredSessionAndBlockedRequests() {
        assertNull(protocol.parseApiErrorOrNull(200, "", site))
        assertTrue(protocol.parseApiErrorOrNull(401, "", site) is SiteException.AuthRequired)
        assertTrue(protocol.parseApiErrorOrNull(403, "", site) is SiteException.Forbidden)
        assertTrue(protocol.parseApiErrorOrNull(404, "", site) is SiteException.NotFound)
        assertTrue(protocol.parseApiErrorOrNull(429, "", site) is SiteException.RateLimited)
        assertTrue(protocol.parseApiErrorOrNull(210, "", site) is SiteException.Forbidden)
        assertTrue(protocol.parseApiErrorOrNull(500, "bad response", site) is SiteException.Network)
        assertTrue(protocol.parseApiErrorOrNull(503, "", site) is SiteException.Network)
        assertTrue(protocol.parseApiErrorOrNull(418, "", site) is SiteException.ParseError)
    }

    @Test
    fun code210NeverLeaksRawJsonBodyInUserMessage() {
        val body = """{"code":210,"message":"secret-body-marker"}"""
        val error = protocol.parseApiErrorOrNull(210, body, site)
        assertTrue(error is SiteException.Forbidden)
        assertTrue((error as SiteException.Forbidden).isChallenge)
        assertFalse(error.message.contains("secret-body-marker"))
        assertFalse(error.message.contains("{\"code\""))
    }

    @Test
    fun responseStatusOverridesJsonCode200AndMapsHttpErrors() {
        val ok = SiteHttpResponse(200, "https://api.example.test/list", body = """{"code":200}""".toByteArray())
        assertNull(protocol.parseApiErrorOrNull(ok, 200, "", site))
        val notFound = SiteHttpResponse(404, "https://api.example.test/list", body = """{"code":200}""".toByteArray())
        assertTrue(protocol.parseApiErrorOrNull(notFound, 200, "", site) is SiteException.NotFound)
        val limited = SiteHttpResponse(429, "https://api.example.test/list", body = """{"code":200}""".toByteArray())
        assertTrue(protocol.parseApiErrorOrNull(limited, 200, "", site) is SiteException.RateLimited)
        val serverError = SiteHttpResponse(500, "https://api.example.test/list", body = """{"code":200}""".toByteArray())
        assertTrue(protocol.parseApiErrorOrNull(serverError, 200, "", site) is SiteException.Network)
        val challenge = SiteHttpResponse(200, "https://api.example.test/list", body = """{"code":210}""".toByteArray())
        assertTrue(protocol.parseApiErrorOrNull(challenge, 210, "", site) is SiteException.Forbidden)
    }

    @Test
    fun assertPinnedCredentialHostRejectsCredentialsOnUnpinnedHosts() {
        val pinned = listOf("api.pinned.test")
        protocol.assertPinnedCredentialHost("API.PINNED.TEST", mapOf("Authorization" to "Token abc"), pinned)
        protocol.assertPinnedCredentialHost("api.pinned.test", mapOf("Cookie" to "sid=1"), pinned)
        protocol.assertPinnedCredentialHost("mirror.dynamic.test", mapOf("Accept" to "application/json"), pinned)

        val authErr = runCatching {
            protocol.assertPinnedCredentialHost("mirror.dynamic.test", mapOf("authorization" to "Token secret"), pinned)
        }.exceptionOrNull()
        assertTrue("Expected IllegalArgumentException for Authorization on non-pinned host, got $authErr", authErr is IllegalArgumentException)

        val cookieErr = runCatching {
            protocol.assertPinnedCredentialHost("mirror.dynamic.test", mapOf("COOKIE" to "sid=secret"), pinned)
        }.exceptionOrNull()
        assertTrue("Expected IllegalArgumentException for Cookie on non-pinned host, got $cookieErr", cookieErr is IllegalArgumentException)
    }

    @Test
    fun postAcrossHostsEnforcesPinningAndFailsOverOnRetryableErrors() = runTest {
        val pinned = listOf("api1.pinned.test", "api2.pinned.test")
        val seen = mutableListOf<String>()
        val http = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                seen += request.url
                if (request.url.contains("api1.pinned.test")) {
                    throw SiteException.Network("boom", site)
                }
                return SiteHttpResponse(200, request.url, body = """{"code":200}""".toByteArray())
            }
        }
        val response = protocol.postAcrossHosts(
            httpClient = http,
            hosts = pinned,
            path = "/api/v3/login",
            fields = mapOf("username" to "u"),
            siteId = site,
            displayName = "拷贝",
            headers = mapOf("Accept" to "application/json"),
            pinnedHosts = pinned,
        )
        assertEquals(200, response.code)
        assertEquals(
            listOf("https://api1.pinned.test/api/v3/login", "https://api2.pinned.test/api/v3/login"),
            seen,
        )

        val unpinnedErr = runCatching {
            protocol.postAcrossHosts(
                httpClient = http,
                hosts = listOf("evil.dynamic.test"),
                path = "/api/v3/login",
                fields = mapOf("username" to "u"),
                siteId = site,
                displayName = "拷贝",
                headers = emptyMap(),
                pinnedHosts = pinned,
            )
        }.exceptionOrNull()
        assertTrue(unpinnedErr is IllegalArgumentException)
    }

    @Test
    fun requestAcrossHostsStopsOnTerminalErrorAndRethrowsCancellation() = runTest {
        val dummyHttp = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse =
                error("not used")
        }
        val selector = CopyAppHostSelector(dummyHttp, clockMs = { 0L })
        val visited = mutableListOf<String>()
        val terminal = runCatching {
            protocol.requestAcrossHosts(
                selector = selector,
                routeKey = "r",
                hosts = listOf("a.test", "b.test"),
                siteId = site,
                unavailableMessage = "none",
                isTerminalError = { it is SiteException.AuthRequired },
            ) { host ->
                visited += host
                throw SiteException.AuthRequired("expired", site)
            }
        }.exceptionOrNull()
        assertTrue(terminal is SiteException.AuthRequired)
        assertEquals(listOf("a.test"), visited)

        val cancellation = CancellationException("cancel")
        val cancelled = runCatching {
            protocol.requestAcrossHosts(
                selector = selector,
                routeKey = "r",
                hosts = listOf("a.test", "b.test"),
                siteId = site,
                unavailableMessage = "none",
            ) { throw cancellation }
        }.exceptionOrNull()
        assertSame(cancellation, cancelled)
    }
}
