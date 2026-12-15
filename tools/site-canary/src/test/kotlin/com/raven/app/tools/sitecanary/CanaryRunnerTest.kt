package com.raven.app.tools.sitecanary

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import java.net.URI
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanaryRunnerTest {
    @Test
    fun `production modules register all live plugins and honor the anonymous auth gate`() = runTest {
        val registry = productionRegistry(FixtureHttp { error("A gated site requested a page") })
        assertEquals(SiteId.ALL_LIVE, registry.allPlugins().map { it.id })

        val site = CanaryRunner(listOf(registry.require(SiteId.EXHENTAI))).run().sites.single()
        assertEquals(listOf("home", "search", "detail"), site.probes.map { it.stage })
        assertTrue(site.probes.all { it.outcome == "skipped" && it.siteException == "AuthRequired" && it.http.isEmpty() })
    }

    @Test
    fun `real feed search and detail record statuses without logging URLs or content`() = runTest {
        val paths = mutableListOf<String>()
        val registry = productionRegistry(FixtureHttp { request ->
            val path = URI(request.url).path
            paths += path
            SiteHttpResponse(200, request.url, body = FEED_HTML.toByteArray())
        })
        val detailRegistry = productionRegistry(FixtureHttp { request ->
            val path = URI(request.url).path
            paths += path
            SiteHttpResponse(200, request.url, body = DETAIL_HTML.toByteArray())
        })
        val report = CanaryRunner(
            listOf(registry.require(SiteId.R34V)),
            detailPlugin = { detailRegistry.require(it.id) },
        ).run()
        val site = report.sites.single()
        assertEquals(listOf("passed", "passed", "passed"), site.probes.map { it.outcome })
        assertTrue(paths.any { it.startsWith("/latest-updates/") })
        assertTrue(paths.any { it.startsWith("/search/a/") })
        assertEquals(listOf("/video/1001/sample/"), paths.filter { it.startsWith("/video/") })
        assertTrue(site.probes.all { it.http.isNotEmpty() && it.http.all { hop -> hop.status == 200 } })
        val json = Json.encodeToString(report)
        assertFalse(json.contains("/video/"))
        assertFalse(json.contains("/search/"))
        assertFalse(json.contains("Fixture title"))
    }

    @Test
    fun singleLetterSearch404RetriesOnceWithAWordAndReportsTheFallback() = runTest {
        val paths = mutableListOf<String>()
        val plugin = productionRegistry(FixtureHttp { request ->
            val path = URI(request.url).path
            paths += path
            val status = if (path == "/search/a/") 404 else 200
            SiteHttpResponse(status, request.url, body = FEED_HTML.toByteArray())
        }).require(SiteId.R34V)
        val search = CanaryRunner(listOf(plugin)).run().sites.single().probes.single { it.stage == "search" }
        assertEquals(listOf("/search/a/", "/search/love/"), paths.filter { it.startsWith("/search/") })
        assertEquals("passed", search.outcome)
        assertEquals("alternate-query", search.reason)
        assertEquals(listOf(404, 200), search.http.map { it.status })
    }

    @Test
    fun `failed home and search preserve stage-specific status and skip unsampled detail`() = runTest {
        val registry = productionRegistry(FixtureHttp { request ->
            val code = if (URI(request.url).path.startsWith("/search/")) 403 else 503
            SiteHttpResponse(code, request.url)
        })

        val site = CanaryRunner(listOf(registry.require(SiteId.R34V))).run().sites.single()
        assertEquals(listOf("failed", "failed", "skipped"), site.probes.map { it.outcome })
        assertEquals(listOf(503), site.probes[0].http.map { it.status })
        assertEquals(listOf(403), site.probes[1].http.map { it.status })
        assertEquals(listOf("Network", "Forbidden", null), site.probes.map { it.siteException })
    }

    @Test
    fun `a detail that exhausts the fetch budget is skipped while a real search failure is reported`() = runTest {
        val post = "/2026/11/05/sample/"
        val site = productionRegistry(FixtureHttp { request ->
            val uri = URI(request.url)
            if (uri.query != null) {
                SiteHttpResponse(503, request.url)
            } else {
                val html = if (uri.path == "/") {
                    """<article class="post"><h2 class="entry-title"><a href="$post">Sample</a></h2></article>"""
                } else {
                    """<article><div class="entry-content"><figure><img src="https://cdn.example.net/p.webp"></figure></div></article>
                       <div class="page-links"><a class="post-page-numbers" href="${post}25/">25</a></div>"""
                }
                SiteHttpResponse(200, request.url, body = html.toByteArray())
            }
        }).require(SiteId.EVERIA)
        val probes = CanaryRunner(listOf(site)).run().sites.single().probes
        assertEquals(listOf("passed", "failed", "skipped"), probes.map { it.outcome })
        assertEquals("request-budget-exhausted", probes.last().reason)
        assertEquals(24, probes.last().http.size)
        assertEquals("Network", probes[1].siteException)
    }

    @Test
    fun `stage timeout still lets the site search and sample one detail`() = runTest {
        val registry = productionRegistry(FixtureHttp { request ->
            val path = URI(request.url).path
            if (path.startsWith("/latest-updates/")) delay(10_000L)
            val html = if (path.startsWith("/video/")) DETAIL_HTML else FEED_HTML
            SiteHttpResponse(200, request.url, body = html.toByteArray())
        })

        val site = CanaryRunner(listOf(registry.require(SiteId.R34V)), stageTimeoutMs = 500L).run().sites.single()
        assertEquals(listOf("failed", "passed", "passed"), site.probes.map { it.outcome })
        assertEquals("timeout", site.probes.first().reason)
    }

    @Test
    fun `challenge-capable sites skip challenge-protected search and detail while running public home`() = runTest {
        val registry = productionRegistry(FixtureHttp { request ->
            val path = URI(request.url).path
            if (path == "/censored/filter") {
                SiteHttpResponse(200, request.url, body = JAVMENU_HOME.toByteArray())
            } else {
                SiteHttpResponse(
                    code = 403,
                    finalUrl = request.url,
                    headers = mapOf("Cf-Mitigated" to listOf("challenge")),
                    body = "Checking your browser".toByteArray(),
                )
            }
        })

        val site = CanaryRunner(listOf(registry.require(SiteId.JAVMENU))).run().sites.single()
        assertEquals(SiteId.JAVMENU.value, site.siteId)
        assertEquals(listOf("passed", "skipped", "skipped"), site.probes.map { it.outcome })
        assertEquals("challenge-verification-required", site.probes[1].reason)
        assertEquals("challenge-verification-required", site.probes[2].reason)
    }

    private class FixtureHttp(
        private val exchange: suspend (SiteHttpRequest) -> SiteHttpResponse,
    ) : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            currentCoroutineContext()[ProbeTrace]?.reserveRequest()
            val response = exchange(request)
            currentCoroutineContext()[ProbeTrace]?.record(URI(request.url).host, response.code)
            return response
        }
    }

    @Test
    fun verifiedMetadataWithoutAPlayerDoesNotPassPlaybackProbe() = runTest {
        val registry = productionRegistry(FixtureHttp { request ->
            val body = if (request.url.endsWith("/DEMO-123")) {
                """<link rel="canonical" href="/DEMO-123"><meta property="og:url" content="/DEMO-123">
                <h1 class="display-5">Sample</h1>"""
            } else JAVMENU_HOME
            SiteHttpResponse(200, request.url, body = body.encodeToByteArray())
        })
        val probes = CanaryRunner(listOf(registry.require(SiteId.JAVMENU))).run().sites.single().probes
        assertEquals(listOf("passed", "passed", "skipped"), probes.map { it.outcome })
        assertEquals("detail-unavailable", probes.last().reason)
    }

    private companion object {
        val JAVMENU_HOME = """
            <div class="page-content">
              <div class="category-page video-list-item">
                <div class="card my-1">
                  <a href="/DEMO-123"><img src="/cover.jpg"></a>
                  <div class="card-body"><h5 class="card-title">Sample Clip</h5></div>
                </div>
              </div>
            </div>
        """.trimIndent()

        val FEED_HTML = """
            <div class="thumbs">
              <div data-video-card-id="1001" class="item thumb">
                <a class="th" href="/video/1001/sample/"><img class="thumb" src="/sample.jpg" /></a>
                <div class="thumb_title">Fixture title</div>
              </div>
            </div>
        """.trimIndent()
        val DETAIL_HTML = """
            <h1>Fixture title</h1>
            <script>
              var flashvars = {
                video_id: '1001', video_title: 'Fixture title',
                video_url: 'https://rule34video.com/get_file/1/1001.mp4', video_url_text: '720p'
              };
            </script>
        """.trimIndent()
    }
}
