package com.raven.app.sites.novel

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.CopyAppConfiguration
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the lazy dynamic host/version refresh. A fake [HttpClientAdapter] replaces the network
 * and a mutable clock replaces wall time, so the test is deterministic and offline.
 */
class CopynovelDynamicConfigTest {

    private class RecordingHttp(
        private val handler: (SiteHttpRequest) -> SiteHttpResponse,
    ) : HttpClientAdapter {
        val requests = mutableListOf<SiteHttpRequest>()

        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests += request
            return handler(request)
        }
    }

    private fun response(
        request: SiteHttpRequest,
        body: String,
        code: Int = 200,
    ) = SiteHttpResponse(code = code, finalUrl = request.url, body = body.toByteArray())

    private fun networkBody(vararg hosts: String): String {
        val groups = hosts.joinToString(",") { "\"$it\"" }
        return """{"code":200,"results":{"api":[[$groups]]}}"""
    }

    private fun versionBody(json: String) = """{"code":200,"results":$json}"""

    private fun config(
        http: HttpClientAdapter,
        clock: () -> Long,
    ) = CopyAppConfiguration(SiteId.COPYNOVEL, http, Json { ignoreUnknownKeys = true; isLenient = true }, clock)

    @Test
    fun `refresh discovers valid hosts lowercases them and prefers android app version`() = runTest {
        var now = 1_000_000L
        val http = RecordingHttp { req ->
            when {
                req.url.contains("/system/network2") -> response(
                    req,
                    networkBody("API.NEW1.COM", "bad host", "10.0.0.1", "nodot", "api.new2.com", "api.new1.com"),
                )
                req.url.contains("/system/appVersion/last") -> response(
                    req,
                    versionBody("""{"android":{"version":"3.2.0"},"version":"9.9.9"}"""),
                )
                else -> error("Unexpected request ${req.url}")
            }
        }
        val cfg = config(http) { now }

        cfg.maybeRefresh("api.copy202601.com", mapOf("source" to "copyApp"), authEpoch = null)

        assertEquals(listOf("api.new1.com", "api.new2.com"), cfg.dynamicHosts)
        assertEquals("3.2.0", cfg.appVersion)
        assertEquals(2, http.requests.size)
        http.requests.forEach { req ->
            assertEquals(SiteId.COPYNOVEL, req.siteId)
            assertEquals(SiteRequestKind.API, req.kind)
            assertTrue(req.url.startsWith("https://api.copy202601.com/api/v3/system/"))
            assertTrue(req.url.endsWith("?platform=3"))
            assertEquals("copyApp", req.headers["source"])
            assertTrue(req.allowCache)
            assertEquals(4_000L, req.timeoutMs)
        }
    }

    @Test
    fun `cooldown suppresses duplicate refreshes for ten minutes and resumes afterwards`() = runTest {
        var now = 1_000_000L
        val http = RecordingHttp { req ->
            if (req.url.contains("/system/network2")) {
                response(req, networkBody("api.refresh.com"))
            } else {
                response(req, versionBody("""{"version":"3.3.0"}"""))
            }
        }
        val cfg = config(http) { now }

        cfg.maybeRefresh("api.copy202601.com", emptyMap(), authEpoch = null)
        assertEquals(2, http.requests.size)

        now += 10 * 60 * 1_000L - 1
        cfg.maybeRefresh("api.copy202601.com", emptyMap(), authEpoch = null)
        assertEquals("within cooldown no request is issued", 2, http.requests.size)

        now += 1
        cfg.maybeRefresh("api.copy202601.com", emptyMap(), authEpoch = null)
        assertEquals("exactly at the cooldown boundary a refresh is allowed", 4, http.requests.size)
        assertEquals("3.3.0", cfg.appVersion)
    }

    @Test
    fun `failed or non-200 responses leave the last good host and version untouched`() = runTest {
        var now = 1_000_000L
        var failureMode = "http"
        val http = RecordingHttp { req ->
            if (req.url.contains("/system/network2")) {
                if (failureMode == "http") response(req, networkBody("api.should-not-apply.com"), code = 500)
                else response(req, """{"code":400,"message":"bad"}""")
            } else {
                if (failureMode == "http") response(req, versionBody("""{"version":"0.0.1"}"""), code = 503)
                else response(req, """{"code":401,"results":{"version":"0.0.2"}}""")
            }
        }
        val cfg = config(http) { now }

        cfg.maybeRefresh("api.copy202601.com", emptyMap(), authEpoch = null)
        assertTrue(cfg.dynamicHosts.isEmpty())
        assertEquals(CopyAppProtocol.DEFAULT_COPY_APP_VERSION, cfg.appVersion)

        failureMode = "code"
        now += 10 * 60 * 1_000L
        cfg.maybeRefresh("api.copy202601.com", emptyMap(), authEpoch = null)
        assertTrue(cfg.dynamicHosts.isEmpty())
        assertEquals(CopyAppProtocol.DEFAULT_COPY_APP_VERSION, cfg.appVersion)
    }

    @Test
    fun `malformed json never crashes the refresh path`() = runTest {
        var now = 1_000_000L
        var requests = 0
        val http = RecordingHttp { req ->
            requests++
            response(req, "{not-json")
        }
        val cfg = config(http) { now }

        cfg.maybeRefresh("api.copy202601.com", emptyMap(), authEpoch = null)

        assertEquals(2, requests)
        assertTrue(cfg.dynamicHosts.isEmpty())
        assertEquals(CopyAppProtocol.DEFAULT_COPY_APP_VERSION, cfg.appVersion)
    }

    @Test
    fun `authenticated refresh disables cache and records no host trending changes`() = runTest {
        var now = 1_000_000L
        val http = RecordingHttp { req ->
            if (req.url.contains("/system/network2")) {
                response(req, networkBody("api.auth.com"))
            } else {
                response(req, versionBody("""{"version":"3.4.0"}"""))
            }
        }
        val cfg = config(http) { now }

        val headers = mapOf("authorization" to "fixture", "COOKIE" to "fixture")
        cfg.maybeRefresh("untrusted.example", headers, authEpoch = 42L)
        assertTrue(http.requests.isEmpty())
        cfg.maybeRefresh("api.copy202601.com", headers, authEpoch = 42L)

        assertEquals(2, http.requests.size)
        assertTrue(http.requests.all { it.headers.isEmpty() && !it.allowCookies && !it.followRedirects })
        assertTrue(http.requests.all { it.sessionScope == RequestSessionScope.ISOLATED })
        assertFalse(http.requests.any { it.allowCache })
        assertTrue(http.requests.all { it.authEpoch == 42L })
        assertEquals("3.4.0", cfg.appVersion)
    }
}
