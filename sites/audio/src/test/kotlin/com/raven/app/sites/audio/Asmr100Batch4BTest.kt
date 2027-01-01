package com.raven.app.sites.audio

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Asmr100Batch4BTest {

    @Test
    fun directoryKeepsStableTiesAndEncodedAuthorTokens() {
        val rows = Json.parseToJsonElement(
            """[null, {}, {"name":" "}, {"name":"Z","count":-1}, {"name":"b","count":2},
                {"name":" a  A ","count":"2"}, {"name":"A a","count":2}, {"name":"C"}]""",
        ).jsonArray
        val actors = Asmr100Parsers.parseVasDirectory(rows)
        assertEquals(listOf("a A", "A a", "b", "C", "Z"), actors.map { it.title })
        assertEquals(listOf(2, 2, 2, null, null), actors.map { it.itemCount })
        assertTrue(actors.first().url.endsWith("keyword=%24va%3Aa+A%24"))
        val circles = Asmr100Parsers.parseCirclesDirectory(rows)
        assertEquals(actors.map { it.title }, circles.map { it.title })
        assertTrue(circles.first().url.endsWith("keyword=%24circle%3Aa+A%24"))
    }

    private fun workNode(id: Int, sourceId: String = "RJ$id", title: String = "作品$id"): JsonObject = buildJsonObject {
        put("id", id)
        put("source_id", sourceId)
        put("title", title)
        put("name", "社团")
        put("release", "2026-05-01")
        put("dl_count", 10L)
    }

    private fun worksPayload(vararg nodes: JsonObject, totalCount: Int = nodes.size): String = buildJsonObject {
        put("works", JsonArray(nodes.toList()))
        putJsonObject("pagination") {
            put("currentPage", 1)
            put("pageSize", Asmr100SitePlugin.PAGE_SIZE)
            put("totalCount", totalCount)
        }
    }.toString()

    private fun emptyPayload(): String = worksPayload(totalCount = 0)

    private fun plugin(http: FakeHttpClientAdapter, backoffMs: Long = 0L): Asmr100SitePlugin =
        Asmr100SitePlugin(http = http, rateLimitBackoffMs = backoffMs, randomSeedProvider = { 42 })

    private fun bodyOf(request: com.raven.app.core.sitespi.SiteHttpRequest): JsonObject =
        Json.parseToJsonElement(request.body!!.toString(Charsets.UTF_8)).jsonObject

    @Test
    fun `multi dsl share link preserves all tokens as ALL scope`() {
        val plugin = plugin(FakeHttpClientAdapter())
        val multi = plugin.linkResolver.resolve(
            "https://www.asmr-100.com/works?keyword=%24tag%3Aa%24+%24va%3Ab%24",
        ) as ResolvedLink.Feed
        assertEquals("\$tag:a\$ \$va:b\$", multi.request.query)
        assertEquals(SearchScope.ALL, multi.request.scope)

        val singleTag = plugin.linkResolver.resolve(
            "https://www.asmr-100.com/works?keyword=%24TAG%3A%E8%80%B3%E3%81%8B%E3%81%8D%24",
        ) as ResolvedLink.Feed
        assertEquals("耳かき", singleTag.request.query)
        assertEquals(SearchScope.TAG, singleTag.request.scope)
    }

    @Test
    fun `author circle fallback probes page one on page two cache miss`() = runTest {
        val http = FakeHttpClientAdapter()
        val api = Asmr100SitePlugin.API_BASE
        http.onMatching({ it.url == "$api/api/search/" }) { request ->
            val body = bodyOf(request)
            val keyword = body["keyword"]!!.jsonPrimitive.content
            val page = body["page"]!!.jsonPrimitive.content
            val payload = when {
                keyword.contains("\$va:") -> emptyPayload()
                keyword.contains("\$circle:") && page == "2" -> worksPayload(workNode(90001), totalCount = 30)
                else -> emptyPayload()
            }
            SiteHttpResponse(200, request.url, body = payload.toByteArray())
        }
        val plugin = plugin(http)
        val page = plugin.searchSource.search(
            FeedRequest(
                siteId = SiteId.ASMR100,
                query = "社团名",
                scope = SearchScope.AUTHOR,
                page = 2,
                sort = FeedSort.NEWEST,
            ),
        )
        assertEquals(listOf("RJ90001"), page.items.map { it.id })
        val keywords = http.requests.map { bodyOf(it)["keyword"]!!.jsonPrimitive.content }
        assertEquals(listOf("\$va:社团名\$", "\$va:社团名\$", "\$circle:社团名\$"), keywords)
        val pages = http.requests.map { bodyOf(it)["page"]!!.jsonPrimitive.content }
        assertEquals(listOf("2", "1", "2"), pages)
    }

    @Test
    fun `pure dollar and empty tag queries return empty page without network`() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = plugin(http)
        val all = plugin.searchSource.search(FeedRequest(SiteId.ASMR100, query = "\$\$\$", scope = SearchScope.ALL))
        val tag = plugin.searchSource.search(FeedRequest(SiteId.ASMR100, query = "\$tag:\$", scope = SearchScope.TAG))
        val author = plugin.searchSource.search(FeedRequest(SiteId.ASMR100, query = "\$\$\$", scope = SearchScope.AUTHOR))
        assertTrue(all.items.isEmpty() && !all.hasMore)
        assertTrue(tag.items.isEmpty() && !tag.hasMore)
        assertTrue(author.items.isEmpty() && !author.hasMore)
        assertTrue(http.requests.isEmpty())
    }

    @Test
    fun `tag prefix is case insensitive and normalized`() = runTest {
        assertEquals(
            "\$tag:耳かき\$" to null,
            Asmr100FilterTokens.buildScopeTokens("\$TAG:耳かき\$", SearchScope.TAG),
        )
        assertEquals(null to null, Asmr100FilterTokens.buildScopeTokens("\$tag:\$", SearchScope.TAG))

        val http = FakeHttpClientAdapter()
        val api = Asmr100SitePlugin.API_BASE
        http.onMatching({ it.url == "$api/api/search/" }) { request ->
            SiteHttpResponse(200, request.url, body = worksPayload(workNode(1)).toByteArray())
        }
        plugin(http).searchSource.search(
            FeedRequest(SiteId.ASMR100, query = "\$TAG:耳かき\$", scope = SearchScope.TAG),
        )
        assertEquals("\$tag:耳かき\$", bodyOf(http.requests.single())["keyword"]!!.jsonPrimitive.content)
    }

    @Test
    fun `explicit language override replaces section implied language`() {
        val chineseSection = FeedRequest(
            siteId = SiteId.ASMR100,
            section = Asmr100Constants.SECTION_CHINESE,
        )
        assertTrue("\$lang:CHI\$" in Asmr100FilterTokens.buildFilterTokens(chineseSection, allowTagExclusions = true))

        val override = chineseSection.copy(
            advancedFilters = AdvancedSearchFilters(),
            language = ComicLanguage.JAPANESE,
        )
        val tokens = Asmr100FilterTokens.buildFilterTokens(override, allowTagExclusions = true)
        assertEquals(listOf("\$lang:JPN\$"), tokens)
    }

    @Test
    fun `search 404 fails over to next mirror and terminal 404 returns empty page`() = runTest {
        val hosts = Asmr100SitePlugin.API_BASE_CANDIDATES
        val failoverHttp = FakeHttpClientAdapter()
        failoverHttp.onMatching({ it.url.endsWith("/api/search/") }) { request ->
            if (request.url.startsWith(hosts[0])) {
                SiteHttpResponse(404, request.url, body = "not found".toByteArray())
            } else {
                SiteHttpResponse(200, request.url, body = worksPayload(workNode(2)).toByteArray())
            }
        }
        val failover = plugin(failoverHttp).searchSource.search(
            FeedRequest(SiteId.ASMR100, query = "x", sort = FeedSort.NEWEST),
        )
        assertEquals(listOf("RJ2"), failover.items.map { it.id })
        assertEquals(2, failoverHttp.requests.size)

        val terminalHttp = FakeHttpClientAdapter()
        terminalHttp.onMatching({ it.url.endsWith("/api/search/") }) { request ->
            SiteHttpResponse(404, request.url, body = "not found".toByteArray())
        }
        val terminal = plugin(terminalHttp).searchSource.search(
            FeedRequest(SiteId.ASMR100, query = "x", sort = FeedSort.NEWEST),
        )
        assertTrue(terminal.items.isEmpty())
        assertFalse(terminal.hasMore)
        assertEquals(hosts.size, terminalHttp.requests.size)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `rate limit on all mirrors does not delay after final failure`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatching({ it.url.contains("/api/works") }) { request ->
            SiteHttpResponse(
                code = 429,
                finalUrl = request.url,
                headers = mapOf("Retry-After" to listOf("10")),
                body = "limited".toByteArray(),
            )
        }
        val plugin = plugin(http, backoffMs = 10_000L)
        val error = runCatching {
            plugin.feedSource.loadFeed(FeedRequest(SiteId.ASMR100, sort = FeedSort.NEWEST))
        }.exceptionOrNull()
        assertTrue(error is SiteException.RateLimited)
        assertEquals(0L, testScheduler.currentTime)
        assertEquals(Asmr100SitePlugin.API_BASE_CANDIDATES.size, http.requests.size)
    }

    @Test
    fun `works request fails over to api asmr-100 mirror and updates preferredApiBase`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatching({ it.url.startsWith("https://api.asmr-200.com/") }) { request ->
            SiteHttpResponse(503, request.url, body = "unavailable".toByteArray())
        }
        http.onMatching({ it.url.startsWith("https://api.asmr-300.com/") }) { request ->
            SiteHttpResponse(503, request.url, body = "unavailable".toByteArray())
        }
        http.onMatching({ it.url.startsWith("https://api.asmr-100.com/") }) { request ->
            SiteHttpResponse(200, request.url, body = worksPayload(workNode(100)).toByteArray())
        }
        val asmr = plugin(http)
        val feed = asmr.feedSource.loadFeed(FeedRequest(SiteId.ASMR100, sort = FeedSort.NEWEST))
        assertEquals(listOf("RJ100"), feed.items.map { it.id })
        assertEquals("https://api.asmr-100.com", asmr.preferredApiBase)
        assertEquals(3, http.requests.size)
    }

    @Test
    fun `directory pagination guards integer overflow`() = runTest {
        val http = FakeHttpClientAdapter()
        val api = Asmr100SitePlugin.API_BASE
        http.onGet("$api/api/tags/", body = """[{"name":"耳かき","count":3}]""")
        val entries = plugin(http).directorySource.loadDirectory("tags", Int.MAX_VALUE)
        assertTrue(entries.isEmpty())
    }
}
