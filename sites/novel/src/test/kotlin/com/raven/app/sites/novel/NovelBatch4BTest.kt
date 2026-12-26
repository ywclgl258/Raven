package com.raven.app.sites.novel

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import java.net.URI
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelBatch4BTest {

    private class RecordingHttp(
        private val handler: (SiteHttpRequest) -> SiteHttpResponse,
    ) : HttpClientAdapter {
        val requests = mutableListOf<SiteHttpRequest>()

        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests += request
            return handler(request)
        }
    }

    private fun jsonResp(url: String, resultsJson: String, code: Int = 200, httpCode: Int = 200): SiteHttpResponse =
        SiteHttpResponse(
            code = httpCode,
            finalUrl = url,
            body = """{"code":$code,"message":"ok","results":$resultsJson}""".toByteArray(),
        )

    private fun bookJson(pathWord: String, name: String, theme: String = "qihuan"): String =
        """{"path_word":"$pathWord","uuid":"uuid-$pathWord","name":"$name","theme":[{"name":"$theme","path_word":"$theme"}]}"""

    private fun booksList(vararg books: String, total: Int = books.size): String =
        """{"list":[${books.joinToString(",")}],"total":$total,"limit":18,"offset":0}"""

    private fun queryOf(request: SiteHttpRequest): Map<String, String> =
        HtmlUrlCleaner.parseQueryPairs(URI(request.url).rawQuery).toMap()

    @Test
    fun `empty query search and feed allow category and route to books theme`() = runTest {
        val http = RecordingHttp { req ->
            val path = URI(req.url).rawPath
            when (path) {
                "/api/v3/books" -> jsonResp(req.url, booksList(bookJson("a", "A"), total = 1))
                else -> jsonResp(req.url, "{}")
            }
        }
        val plugin = CopynovelSitePlugin(http, clockMs = { 1_700_000_000_000L })

        val search = plugin.searchSource.search(
            FeedRequest(SiteId.COPYNOVEL, query = " ", category = "奇幻"),
        )
        assertEquals(listOf("a"), search.items.map { it.id })
        val searchReq = http.requests.last { URI(it.url).rawPath == "/api/v3/books" }
        assertEquals("qihuan", queryOf(searchReq)["theme"])

        val feed = plugin.feedSource.loadFeed(
            FeedRequest(
                SiteId.COPYNOVEL,
                advancedFilters = AdvancedSearchFilters(category = "qihuan"),
            ),
        )
        assertEquals(listOf("a"), feed.items.map { it.id })
        val feedReq = http.requests.last { URI(it.url).rawPath == "/api/v3/books" }
        assertEquals("qihuan", queryOf(feedReq)["theme"])
    }

    @Test
    fun `query with category passes theme and filters locally`() = runTest {
        val http = RecordingHttp { req ->
            when (URI(req.url).rawPath) {
                "/api/v3/search/books" -> jsonResp(
                    req.url,
                    booksList(bookJson("a", "A", "qihuan"), bookJson("b", "B", "xiaoyuan"), total = 2),
                )
                else -> jsonResp(req.url, "{}")
            }
        }
        val plugin = CopynovelSitePlugin(http, clockMs = { 1_700_000_000_000L })
        val page = plugin.searchSource.search(
            FeedRequest(SiteId.COPYNOVEL, query = "Re", category = "qihuan"),
        )
        assertEquals(listOf("a"), page.items.map { it.id })
        val req = http.requests.single { URI(it.url).rawPath == "/api/v3/search/books" }
        assertEquals("qihuan", queryOf(req)["theme"])
    }

    @Test
    fun `author search falls back to search books when author lookup is empty`() = runTest {
        val http = RecordingHttp { req ->
            val path = URI(req.url).rawPath
            val query = queryOf(req)
            when {
                path == "/api/v3/books" && query["author"] != null -> jsonResp(req.url, booksList(total = 0))
                path == "/api/v3/search/books" && query["q_type"] == "author" ->
                    jsonResp(req.url, booksList(bookJson("author-hit", "作者作品"), total = 1))
                else -> jsonResp(req.url, "{}")
            }
        }
        val plugin = CopynovelSitePlugin(http, clockMs = { 1_700_000_000_000L })
        val page = plugin.searchSource.search(
            FeedRequest(SiteId.COPYNOVEL, query = "丸山", scope = SearchScope.AUTHOR),
        )
        assertEquals(listOf("author-hit"), page.items.map { it.id })
        val paths = http.requests.map { URI(it.url).rawPath }.filterNot { it.contains("/system/") }
        assertEquals(listOf("/api/v3/books", "/api/v3/search/books"), paths)
        assertEquals("author", queryOf(http.requests.last { URI(it.url).rawPath == "/api/v3/search/books" })["q_type"])
    }

    @Test
    fun `tag search resolves dynamic chinese themes and ascii misses fall back to search`() = runTest {
        val http = RecordingHttp { req ->
            val path = URI(req.url).rawPath
            val query = queryOf(req)
            when {
                path == "/api/v3/theme/book/count" ->
                    jsonResp(req.url, """{"list":[{"name":"恋爱","path_word":"lianai","count":5}],"total":1,"offset":0}""")
                path == "/api/v3/books" && query["theme"] == "lianai" ->
                    jsonResp(req.url, booksList(bookJson("love", "恋爱作品", "lianai"), total = 1))
                path == "/api/v3/books" && query["theme"] == "nosuch" -> jsonResp(req.url, booksList(total = 0))
                path == "/api/v3/search/books" ->
                    jsonResp(req.url, booksList(bookJson("fallback", "回退作品"), total = 1))
                else -> jsonResp(req.url, "{}")
            }
        }
        val plugin = CopynovelSitePlugin(http, clockMs = { 1_700_000_000_000L })

        assertTrue(plugin.directorySource.loadedOnly("themes"))
        assertFalse(plugin.directorySource.loadedOnly("other"))
        val themes = plugin.directorySource.loadDirectory("themes", page = 1)
        assertEquals("恋爱", themes.single().title)

        val chinese = plugin.searchSource.search(
            FeedRequest(SiteId.COPYNOVEL, query = "恋爱", scope = SearchScope.TAG),
        )
        assertEquals(listOf("love"), chinese.items.map { it.id })
        assertTrue(http.requests.any { URI(it.url).rawPath == "/api/v3/books" && queryOf(it)["theme"] == "lianai" })

        val asciiMiss = plugin.searchSource.search(
            FeedRequest(SiteId.COPYNOVEL, query = "nosuch", scope = SearchScope.TAG),
        )
        assertEquals(listOf("fallback"), asciiMiss.items.map { it.id })
        val lastPath = URI(http.requests.last().url).rawPath
        assertEquals("/api/v3/search/books", lastPath)
    }

    @Test
    fun `terminal api errors map cleanly and do not fan out across mirrors`() = runTest {
        suspend fun runWith(response: SiteHttpResponse): Pair<Throwable?, Int> {
            val http = RecordingHttp { response.copy(finalUrl = it.url) }
            val plugin = CopynovelSitePlugin(http, clockMs = { 1_700_000_000_000L })
            val error = runCatching {
                plugin.feedSource.loadFeed(FeedRequest(SiteId.COPYNOVEL, section = "latest"))
            }.exceptionOrNull()
            return error to http.requests.size
        }

        val forbidden = runWith(jsonResp("https://api.copy202601.com/api/v3/books", "{}", code = 403, httpCode = 403))
        assertTrue(forbidden.first is SiteException.Forbidden)
        assertFalse((forbidden.first as SiteException.Forbidden).isChallenge)
        assertEquals(1, forbidden.second)

        val notFound = runWith(SiteHttpResponse(404, "", body = "missing".toByteArray()))
        assertTrue(notFound.first is SiteException.NotFound)
        assertEquals(1, notFound.second)

        val auth = runWith(jsonResp("", "{}", code = 401, httpCode = 401))
        assertTrue(auth.first is SiteException.AuthRequired)
        assertEquals(1, auth.second)

        val challenge = runWith(jsonResp("", "null", code = 210, httpCode = 200))
        assertTrue(challenge.first is SiteException.Forbidden && (challenge.first as SiteException.Forbidden).isChallenge)
        assertEquals(1, challenge.second)
    }

    @Test
    fun `canonicalize aligns books theme and author links with resolve`() {
        val plugin = CopynovelSitePlugin(RecordingHttp { jsonResp(it.url, "{}") })
        val resolver = plugin.linkResolver
        val author = "丸山 くがね"
        assertEquals(
            "${CopynovelDescriptor.BASE_URL}/books?theme=qihuan",
            resolver.canonicalize("https://www.mangacopy.com/books?theme=qihuan"),
        )
        assertEquals(
            "${CopynovelDescriptor.BASE_URL}/books?author=${HtmlUrlCleaner.encodeQueryParam(author)}",
            resolver.canonicalize("https://www.mangacopy.com/books?author=${HtmlUrlCleaner.encodeQueryParam(author)}"),
        )
        assertTrue(resolver.resolve("https://www.mangacopy.com/books?theme=qihuan") is ResolvedLink.Feed)
        assertTrue(resolver.resolve("https://www.mangacopy.com/books?author=maruyama") is ResolvedLink.Feed)
        assertNull(resolver.canonicalize("https://www.mangacopy.com/books?foo=bar"))
    }

    // ---- Linovelib ----

    private class MutableHttp : HttpClientAdapter {
        var response: SiteHttpResponse = SiteHttpResponse(200, "", body = ByteArray(0))
        val requests = mutableListOf<SiteHttpRequest>()

        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests += request
            return response.copy(finalUrl = request.url)
        }
    }

    private fun linovelibCard(id: Int): String =
        """<div class="rank_d_list"><div class="rank_d_b_name"><a href="/novel/$id.html">书 $id</a></div></div>"""

    @Test
    fun `linovelib maps http and challenge failures to typed exceptions`() = runTest {
        val http = MutableHttp()
        val plugin = LinovelibSitePlugin(http)
        val request = FeedRequest(SiteId.LINOVELIB, section = "lastupdate", sort = FeedSort.NEWEST)

        for (html in listOf(
            "<script src='/cdn-cgi/challenge-platform/scripts/jsd/main.js'></script>",
            "<title>Just a moment...</title>" + linovelibCard(1),
            "<div class='cf-challenge'></div>" + linovelibCard(1),
            "<div class='chapter-list'>challenge-platform</div>",
        )) {
            http.response = SiteHttpResponse(200, "", body = html.toByteArray())
            val failure = runCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull()
            assertTrue(failure is SiteException.Forbidden && failure.isChallenge)
        }

        http.response = SiteHttpResponse(403, "", body = "<html>Just a moment...</html>".toByteArray())
        var error = runCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull()
        assertTrue(error is SiteException.Forbidden && error.isChallenge)

        http.response = SiteHttpResponse(404, "", body = "missing".toByteArray())
        error = runCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull()
        assertTrue(error is SiteException.NotFound)

        http.response = SiteHttpResponse(429, "", headers = mapOf("Retry-After" to listOf("7")), body = ByteArray(0))
        error = runCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull()
        assertTrue(error is SiteException.RateLimited && error.retryAfterSeconds == 7L)

        http.response = SiteHttpResponse(503, "", body = ByteArray(0))
        error = runCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull()
        assertTrue(error is SiteException.Network)

        http.response = SiteHttpResponse(200, "", body = "<html>Checking your browser...</html>".toByteArray())
        error = runCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull()
        assertTrue(error is SiteException.Forbidden && error.isChallenge)

        http.response = SiteHttpResponse(
            200,
            "",
            headers = mapOf("cf-mitigated" to listOf("challenge")),
            body = linovelibCard(1).toByteArray(),
        )
        error = runCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull()
        assertTrue(error is SiteException.Forbidden && error.isChallenge)
    }

    @Test
    fun `linovelib keeps full section on newest sort and distinguishes postdate and lastupdate`() = runTest {
        val http = MutableHttp()
        val plugin = LinovelibSitePlugin(http)
        val base = LinovelibDescriptor.BASE_URL
        val requested = mutableListOf<String>()
        http.response = SiteHttpResponse(200, "", body = ByteArray(0))
        val adapter = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                requested += request.url
                return SiteHttpResponse(200, request.url, body = linovelibCard(1).toByteArray())
            }
        }
        val routed = LinovelibSitePlugin(adapter)
        val full = routed.feedSource.loadFeed(FeedRequest(SiteId.LINOVELIB, section = "full", sort = FeedSort.NEWEST))
        assertEquals("完结精选", full.title)
        assertEquals("$base/topfull/allvisit/1.html", requested.last())

        val postdate = routed.feedSource.loadFeed(FeedRequest(SiteId.LINOVELIB, section = "postdate", sort = FeedSort.NEWEST))
        assertEquals("最新入库", postdate.title)
        assertEquals("$base/top/postdate/1.html", requested.last())

        val lastupdate = routed.feedSource.loadFeed(FeedRequest(SiteId.LINOVELIB, section = "lastupdate", sort = FeedSort.NEWEST))
        assertEquals("最近更新", lastupdate.title)
        assertEquals("$base/top/lastupdate/1.html", requested.last())
    }

    @Test
    fun `linovelib hasMore uses html pagination links before item count fallback`() = runTest {
        val base = LinovelibDescriptor.BASE_URL
        suspend fun load(html: String): com.raven.app.core.model.FeedPage {
            val http = RecordingHttp { req -> SiteHttpResponse(200, req.url, body = html.toByteArray()) }
            return LinovelibSitePlugin(http).feedSource.loadFeed(
                FeedRequest(SiteId.LINOVELIB, section = "lastupdate", sort = FeedSort.NEWEST, page = 1),
            )
        }
        val nextLink = load(
            linovelibCard(1) + """<div class="pages"><a href="$base/top/lastupdate/2.html">下一页</a></div>""",
        )
        assertTrue(nextLink.hasMore)
        assertEquals(2, nextLink.nextPage)

        val lastPage = load(
            (1..20).joinToString("") { linovelibCard(it) } +
                """<div class="pages"><a href="/top/lastupdate/1.html">1</a></div>""",
        )
        assertFalse(lastPage.hasMore)
        assertNull(lastPage.nextPage)

        val fallbackCount = load((1..20).joinToString("") { linovelibCard(it) })
        assertTrue(fallbackCount.hasMore)
        val pager = """<div class="rank_d_pagesize pagebar pages"></div>"""
        assertEquals(2, load((1..30).joinToString("") { linovelibCard(it) } + pager).nextPage)
        assertNull(load(linovelibCard(1) + pager).nextPage)
    }

    @Test
    fun `linovelib scheme handling matches between canHandle and canonicalize`() {
        val plugin = LinovelibSitePlugin(MutableHttp())
        val resolver = plugin.linkResolver
        assertTrue(resolver.canHandle("http://www.linovelib.com/novel/1.html"))
        assertTrue(resolver.canHandle("https://www.linovelib.com/novel/1.html"))
        assertFalse(resolver.canHandle("ftp://www.linovelib.com/novel/1.html"))
        assertEquals(
            "${LinovelibDescriptor.BASE_URL}/novel/1.html",
            resolver.canonicalize("http://www.linovelib.com/novel/1.html"),
        )
        assertNull(resolver.canonicalize("ftp://www.linovelib.com/novel/1.html"))
    }

    @Test
    fun `linovelib parser encodes author profile url path segment`() {
        val html = """
            <div class="rank_d_list">
              <div class="rank_d_b_name"><a href="/novel/1.html">书</a></div>
              <div class="rank_d_b_cate"><a>A B</a></div>
            </div>
        """.trimIndent()
        val item = LinovelibParsers.parseTopList(html).single()
        assertEquals("${LinovelibDescriptor.BASE_URL}/authorarticle/A%20B.html", item.author?.url)

        val detail = LinovelibParsers.parseNovelDetail(
            "1",
            """<html><head><meta property="og:novel:author" content="A B"/></head><body></body></html>""",
            "",
        )
        assertEquals("${LinovelibDescriptor.BASE_URL}/authorarticle/A%20B.html", detail.authors.single().url)
    }
}
