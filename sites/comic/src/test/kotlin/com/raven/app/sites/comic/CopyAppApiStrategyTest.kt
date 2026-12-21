package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CopyAppHostSelector
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.MirrorLeaseRouter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpResponse
import java.net.URI
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyAppApiStrategyTest {
    @Test
    fun `cooling hosts do not crowd out healthy alternatives and private requests stay pinned`() = runTest {
        val selector = CopyAppHostSelector(FakeHttpClientAdapter(), { 1_000L })
        val first = selector.attempts(emptyList(), true)
        first.hosts.forEach { selector.recordFailure(it, first.routeKey, null, SiteException.Network("upstream")) }
        assertEquals(CopyHotApiSupport.COPY_API_HOSTS.drop(4), selector.attempts(emptyList(), true).hosts)
        val discovered = "api.example.invalid"
        assertTrue(discovered in selector.attempts(listOf(discovered), true).hosts)
        assertTrue(discovered !in selector.attempts(listOf(discovered), false).hosts)
    }

    @Test
    fun `non object HTTP success uses the existing alternate feed without forwarding account credentials`() = runTest {
        val store = InMemorySiteSessionStore()
        store.saveBearerToken(SiteId.MANGACOPY, "fixture", null)
        val http = FakeHttpClientAdapter { req ->
            val hot = URI(req.url).host in CopyHotApiSupport.HOTMANGA_API_HOSTS
            val body = if (hot) """{"code":200,"results":{"list":[{"name":"One","path_word":"one"}]}}""" else "error"
            SiteHttpResponse(200, req.url, body = body.toByteArray())
        }
        val result = MangacopySitePlugin(http, store).feedSource.loadFeed(FeedRequest(SiteId.MANGACOPY))
        assertEquals("one", result.items.single().id)
        assertEquals(3, http.recordedRequests.size)
        assertTrue(http.recordedRequests.take(2).all { it.headers.containsKey("Authorization") })
        val fallback = http.recordedRequests.last()
        assertEquals(RequestSessionScope.ISOLATED, fallback.sessionScope)
        assertTrue(!fallback.allowCookies && !fallback.followRedirects && fallback.authEpoch == null)
        assertTrue(http.recordedRequests.last().headers.keys.none { it.equals("Authorization", true) || it.equals("Cookie", true) })
    }

    @Test
    fun `account switching after a failed exchange prevents replay on another host`() = runTest {
        val store = InMemorySiteSessionStore()
        store.saveBearerToken(SiteId.MANGACOPY, "first-fixture")
        val http = FakeHttpClientAdapter {
            store.saveBearerToken(SiteId.MANGACOPY, "second-fixture")
            throw SiteException.Network("read interrupted")
        }
        val failure = runCatching { MangacopySitePlugin(http, store).feedSource.loadHome() }.exceptionOrNull()
        assertTrue(failure is SiteException.Cancelled)
        assertEquals(1, http.recordedRequests.size)
    }

    @Test
    fun `home fallback bounds requests and subsequent calls start on fresh mirrors`() = runTest {
        val http = FakeHttpClientAdapter { req ->
            SiteHttpResponse(200, req.url, body = "error".toByteArray())
        }
        val plugin = MangacopySitePlugin(http)
        repeat(2) {
            val failure = runCatching { plugin.feedSource.loadHome() }.exceptionOrNull()
            assertTrue(failure is SiteException.Network)
        }
        assertEquals(8, http.recordedRequests.size)
        http.recordedRequests.chunked(4).forEach { round ->
            val urls = round.map { URI(it.url) }
            assertEquals(listOf("h5/homeIndex2", "h5/homeIndex2", "comics", "comics"),
                urls.map { it.path.removePrefix("/api/v3/") })
            assertTrue(urls.take(3).all { it.host in CopyHotApiSupport.COPY_API_HOSTS })
            assertTrue(urls.last().host in CopyHotApiSupport.HOTMANGA_API_HOSTS)
        }
        assertEquals(8, http.recordedRequests.map { URI(it.url).host }.distinct().size)
    }

    @Test
    fun `malformed JSON and invalid upstream responses remain distinct`() = runTest {
        for (body in listOf("error", "", "<html>", "{broken", """{"code":200}""")) {
            val http = FakeHttpClientAdapter { req -> SiteHttpResponse(200, req.url, body = body.toByteArray()) }
            val failure = runCatching {
                MangacopySitePlugin(http).feedSource.loadFeed(FeedRequest(SiteId.MANGACOPY))
            }.exceptionOrNull()
            if (body.startsWith("{")) {
                assertTrue(failure is SiteException.ParseError)
            } else {
                assertTrue(failure is SiteException.Network && failure.message.contains("JSON"))
                assertEquals(4, http.recordedRequests.size)
            }
        }
    }

    @Test
    fun `210 preserves the challenge error and cools down the preferred host`() = runTest {
        val hosts = CopyHotApiSupport.COPY_API_HOSTS
        val firstUrl = "https://${hosts.first()}/api/v3/comics"
        val http = FakeHttpClientAdapter().apply {
            onUrlText(firstUrl, """{"code":210,"message":"限制"}""")
        }
        var now = 0L
        val strategy = CopyAppApiStrategy(
            httpClient = http,
            sessionStore = null,
            json = Json,
            clockMs = { now },
            displayName = "拷贝漫画",
            transport = CopyApiTransport(http, null, Json, "拷贝漫画"),
        )

        val failure = runCatching { strategy.request("comics", emptyList(), allowDynamicRefresh = false) }
            .exceptionOrNull()
        assertTrue(failure is SiteException.Forbidden && failure.isChallenge)
        assertEquals(firstUrl, http.recordedRequests.first().url)
        assertEquals(
            MirrorLeaseRouter.DEFAULT_FAILURE_COOLDOWN_MS,
            strategy.hostRouter.diagnostics().coolingDownHosts[hosts.first()],
        )

        val nextHost = hosts[4]
        val nextUrl = "https://$nextHost/api/v3/comics"
        http.onUrlText(nextUrl, """{"code":200,"results":{}}""")
        http.recordedRequests.clear()
        strategy.request("comics", emptyList(), allowDynamicRefresh = false)
        assertEquals(listOf(nextUrl), http.recordedRequests.map { it.url })

        now = MirrorLeaseRouter.DEFAULT_FAILURE_COOLDOWN_MS
        assertTrue(hosts.first() !in strategy.hostRouter.diagnostics().coolingDownHosts)
    }
}
