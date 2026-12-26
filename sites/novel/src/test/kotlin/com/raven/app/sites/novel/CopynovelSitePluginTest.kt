package com.raven.app.sites.novel

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CommentAction
import com.raven.app.core.sitespi.CommentCommand
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import java.net.URI
import java.nio.charset.Charset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CopynovelSitePluginTest {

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

    private fun bookJson(pathWord: String = "overlord", name: String = "不死者之王"): String =
        """{"path_word":"$pathWord","uuid":"uuid-$pathWord","name":"$name","cover":"https://hi77-overseas.mangafunb.fun/cover.jpg.328x422.jpg","brief":"简介内容","popular":9500,"datetime_updated":"2026-11-01","status":{"value":0,"display":"连载中"},"region":{"value":0,"display":"日本"},"author":[{"name":"丸山くがね","path_word":"maruyama"}],"theme":[{"name":"奇幻","path_word":"qihuan"}]}"""

    private fun volumeJson(
        id: String = "7",
        name: String = "第七卷 冒险者",
        prev: String? = "6",
        next: String? = "8",
        txtAddr: String = "https://cdn.example.invalid/vol7.txt",
        txtEncoding: String = "UTF-8",
        contentsJson: String = """[{"name":"第七卷 冒险者 序章","content_type":1,"start_lines":1,"end_lines":4},{"name":"卷首彩插","content_type":2,"content":"https://cdn.example.invalid/p1.jpg"},{"name":"插图二","content_type":2,"content":"https://cdn.example.invalid/p2.jpg"},{"name":"第一章","content_type":1,"start_lines":4,"end_lines":6}]""",
    ): String {
        val prevPart = prev?.let { "\"$it\"" } ?: "null"
        val nextPart = next?.let { "\"$it\"" } ?: "null"
        return """{"id":"$id","name":"$name","prev":$prevPart,"next":$nextPart,"txt_addr":"$txtAddr","txt_encoding":"$txtEncoding","contents":$contentsJson}"""
    }

    @Test
    fun commentsUseWorkUuidAndCountFilteredRecordsForPaging() = runTest {
        val http = RecordingHttp { req ->
            when (URI(req.url).rawPath) {
                "/api/v3/book/overlord" -> jsonResp(req.url, bookJson())
                "/api/v3/book/overlord/volumes" -> jsonResp(req.url, """{"list":[]}""")
                "/api/v3/bookcomments" -> jsonResp(
                    req.url,
                    """{"total":3,"list":[{"id":"7","content":"好看","user":{"nickname":"阿青"}},{"comment":" "}]}""",
                )
                else -> jsonResp(req.url, """{"api":[]}""")
            }
        }
        val plugin = CopynovelSitePlugin(http)
        val url = "https://www.mangacopy.com/book/overlord"
        plugin.novelSource.loadNovelDetail(url)
        assertFalse(http.requests.any { it.url.contains("bookcomments") })
        val page = plugin.commentSource.loadComments("$url/volume/7-e1", 0)
        assertEquals(2, page.nextOffset)
        assertEquals("阿青", page.comments.single().author)
        assertEquals("好看", page.comments.single().body)
        assertNull(plugin.commentSource.loadComments(url, 2).nextOffset)
        val calls = http.requests.filter { it.url.contains("/bookcomments?") }
        assertEquals(2, calls.size)
        assertTrue(calls.last().url.contains("book_id=uuid-overlord"))
        assertTrue(calls.last().url.contains("offset=2"))
        assertEquals(1, http.requests.count { URI(it.url).path == "/api/v3/book/overlord" })
    }

    @Test
    fun `loads home feed search and theme directory using Copy app headers`() = runTest {
        val http = RecordingHttp { req ->
            val path = URI(req.url).rawPath
            when (path) {
                "/api/v3/books" -> jsonResp(req.url, """{"list":[${bookJson()}],"total":20,"limit":18,"offset":0}""")
                "/api/v3/search/books" -> jsonResp(req.url, """{"list":[${bookJson("rezero","Re:Zero")}],"total":1,"limit":18,"offset":0}""")
                "/api/v3/theme/book/count" -> jsonResp(req.url, """{"list":[{"name":"奇幻","path_word":"qihuan","count":42}],"total":1,"limit":500,"offset":0}""")
                else -> jsonResp(req.url, """{"api":[],"version":"3.1.1"}""")
            }
        }
        val plugin = CopynovelSitePlugin(http, InMemorySiteSessionStore()) { 1_700_000_000_000L }

        val home = plugin.feedSource.loadHome(ComicLanguage.ALL)
        assertEquals(SiteId.COPYNOVEL, home.siteId)
        assertEquals(1, home.heroItems.size)
        assertEquals("https://hi77-overseas.mangafunb.fun/cover.jpg", home.heroItems.first().coverUrl)
        assertEquals(2, home.sections.size)

        val apiReq = http.requests.first { URI(it.url).rawPath == "/api/v3/books" }
        assertEquals("COPY/3.1.1", apiReq.headers["User-Agent"])
        assertEquals("copyApp", apiReq.headers["source"])
        assertTrue(apiReq.headers.containsKey("X-Auth-Signature"))

        val searchAll = plugin.searchSource.search(FeedRequest(SiteId.COPYNOVEL, query = "Re", scope = SearchScope.ALL))
        assertEquals("rezero", searchAll.items.single().id)
        val searchReq = http.requests.last { URI(it.url).rawPath == "/api/v3/search/books" }
        assertTrue(searchReq.url.contains("q_type="))

        plugin.searchSource.search(FeedRequest(SiteId.COPYNOVEL, query = "maruyama", scope = SearchScope.AUTHOR))
        val authorReq = http.requests.last { URI(it.url).rawPath == "/api/v3/books" }
        assertTrue(authorReq.url.contains("author=maruyama"))

        val themes = plugin.directorySource.loadDirectory("themes", page = 1)
        assertEquals(1, themes.size)
        assertEquals("qihuan", themes.single().id)
        assertEquals(42, themes.single().itemCount)
    }

    @Test
    fun `invalid cached reply is fetched once without cache and accepts a UTF8 BOM`() = runTest {
        val http = RecordingHttp { req ->
            when {
                URI(req.url).path != "/api/v3/books" -> jsonResp(req.url, """{"api":[]}""")
                req.allowCache -> SiteHttpResponse(200, req.url, body = "error".toByteArray(), fromCache = true)
                else -> {
                    val response = jsonResp(req.url, """{"list":[${bookJson()}]}""")
                    response.copy(body = "\uFEFF \n".toByteArray() + response.body)
                }
            }
        }
        val result = CopynovelSitePlugin(http).feedSource.loadFeed(FeedRequest(SiteId.COPYNOVEL))
        assertEquals("overlord", result.items.single().id)
        val requests = http.requests.filter { URI(it.url).path == "/api/v3/books" }
        assertEquals(listOf(true, false), requests.map { it.allowCache })
        assertEquals(1, requests.distinctBy { it.url }.size)
    }

    @Test
    fun `http 429 maps to RateLimited with Retry-After`() = runTest {
        val http = RecordingHttp { req ->
            SiteHttpResponse(
                code = 429,
                finalUrl = req.url,
                headers = mapOf("Retry-After" to listOf("7")),
                body = ByteArray(0),
            )
        }
        val error = runCatching {
            CopynovelSitePlugin(http).feedSource.loadFeed(FeedRequest(siteId = SiteId.COPYNOVEL))
        }.exceptionOrNull()
        assertTrue(
            "expected RateLimited(7), got $error",
            error is SiteException.RateLimited && error.retryAfterSeconds == 7L,
        )
    }

    @Test
    fun `comment writes without a session token fail as unauthorized before any request`() = runTest {
        val http = RecordingHttp { req -> error("no request expected: ${req.url}") }
        val interactions = requireNotNull(CopynovelSitePlugin(http).workFeatures().interactions)
        val error = runCatching {
            interactions.submit(
                CommentCommand(
                    url = "https://www.mangacopy.com/comic/overlord",
                    chapter = false,
                    action = CommentAction.POST,
                    text = "未登录评论",
                ),
            )
        }.exceptionOrNull()
        assertTrue("expected AuthRequired, got $error", error is SiteException.AuthRequired)
        assertTrue(http.requests.isEmpty())
    }

    @Test
    fun `tiny upstream error retries a distinct host and optional shelf errors preserve the primary feed`() = runTest {
        val hosts = mutableListOf<String>()
        val http = RecordingHttp { req ->
            val uri = URI(req.url)
            if (uri.path != "/api/v3/books") return@RecordingHttp jsonResp(req.url, """{"api":[]}""")
            hosts += uri.host
            if (hosts.size == 2) jsonResp(req.url, """{"list":[${bookJson()}]}""")
            else SiteHttpResponse(200, req.url, body = "error".toByteArray())
        }
        val home = CopynovelSitePlugin(http).feedSource.loadHome()
        assertEquals("overlord", home.primaryFeedPage?.items?.single()?.id)
        assertEquals(listOf("latest"), home.sections.map { it.id })
        assertEquals(4, hosts.size)
        assertTrue(hosts[0] != hosts[1])
    }

    @Test
    fun `two consecutive upstream errors stop retries even after a higher ranked parse error`() = runTest {
        var reads = 0
        val http = RecordingHttp { req ->
            reads++
            if (reads == 1) throw SiteException.ParseError("malformed envelope", siteId = SiteId.COPYNOVEL)
            SiteHttpResponse(200, req.url, body = "error".encodeToByteArray())
        }
        val failure = runCatching { CopynovelSitePlugin(http).feedSource.loadHome() }.exceptionOrNull()
        assertTrue(failure is SiteException.ParseError)
        assertEquals(3, reads)
    }

    @Test
    fun `non object responses bypass the catalog decoder but do not return an empty page`() = runTest {
        val http = RecordingHttp { req -> SiteHttpResponse(200, req.url, body = "invalid".toByteArray()) }
        val failure = runCatching {
            CopynovelSitePlugin(http).feedSource.loadHome()
        }.exceptionOrNull()
        assertTrue(failure is SiteException.Network && failure.message.contains("JSON") && !failure.message.contains("invalid"))
        assertEquals(2, http.requests.size)
        assertTrue(http.requests.none { it.url.contains("-popular") })
    }

    @Test
    fun `malformed catalogs cannot masquerade as empty pages`() = runTest {
        for (results in listOf("{}", """{"list":[{"unknown":1}]}""")) {
            val http = RecordingHttp { req -> jsonResp(req.url, results) }
            val plugin = CopynovelSitePlugin(http, InMemorySiteSessionStore()) { 1_700_000_000_000L }
            val failure = runCatching { plugin.feedSource.loadFeed(FeedRequest(SiteId.COPYNOVEL)) }.exceptionOrNull()
            assertTrue(failure is SiteException.ParseError)
        }
    }

    @Test
    fun `author retries use typed and then plain queries without changing the page`() = runTest {
        val http = RecordingHttp { req ->
            when (URI(req.url).rawPath) {
                "/api/v3/books", "/api/v3/search/books" -> jsonResp(req.url, """{"list":[],"total":0,"offset":18}""")
                else -> jsonResp(req.url, """{"api":[],"version":"3.1.1"}""")
            }
        }
        val plugin = CopynovelSitePlugin(http, InMemorySiteSessionStore()) { 1_700_000_000_000L }
        val request = FeedRequest(SiteId.COPYNOVEL, query = "writer", scope = SearchScope.AUTHOR, page = 2)
        assertTrue(plugin.searchSource.search(request).items.isEmpty())
        val urls = http.requests.map { URI(it.url) }.filter { it.rawPath.endsWith("/books") }
        assertEquals(listOf("/api/v3/books", "/api/v3/search/books", "/api/v3/search/books"), urls.map { it.rawPath })
        assertTrue(urls.all { it.query.contains("offset=18") })
        assertTrue(urls[0].query.contains("author=writer"))
        assertTrue(urls[1].query.contains("q_type=author"))
        assertTrue(urls[2].query.split('&').contains("q_type="))
        if (RustParsers.available) {
            val author = requireNotNull(nativeCatalogPlan(18L, "-popular", null, "writer", SearchScope.AUTHOR, null))
            assertEquals(listOf("books", "search/books", "search/books"), author.map { it.path })
            val tag = requireNotNull(nativeCatalogPlan(18L, "-datetime_updated", "filter", "label", SearchScope.TAG, "mapped"))
            assertEquals(listOf("mapped", "filter"), tag.map { it.params.toMap()["theme"] })
        }
    }

    @Test
    fun `lazy volume catalog avoids eager volume calls and groups consecutive illustrations`() = runTest {
        val http = RecordingHttp { req ->
            val path = URI(req.url).rawPath
            when (path) {
                "/api/v3/book/overlord" -> jsonResp(req.url, """{"book":${bookJson()}}""")
                "/api/v3/book/overlord/volumes" -> jsonResp(req.url, """{"list":[{"id":"7","name":"第七卷 冒险者","contents":[]}]}""")
                "/api/v3/book/overlord/volume/7" -> jsonResp(req.url, """{"is_lock":false,"is_login":true,"is_vip":false,"book":${bookJson()},"volume":${volumeJson()}}""")
                else -> jsonResp(req.url, "{}")
            }
        }
        val plugin = CopynovelSitePlugin(http, InMemorySiteSessionStore()) { 1_700_000_000_000L }

        val detail = plugin.novelSource.loadNovelDetail("https://www.mangacopy.com/book/overlord")
        assertEquals(1, detail.volumes.size)
        assertTrue(detail.volumes.single().lazyChapters)
        assertTrue(detail.volumes.single().chapters.isEmpty())
        assertTrue(http.requests.none { URI(it.url).rawPath.contains("/volume/") })

        val chapters = plugin.novelSource.loadVolumeChapters(detail.volumes.single().detailUrl)
        // 4 raw entries -> 序章, 插图 (2P), 第一章
        assertEquals(3, chapters.size)
        assertEquals("序章", chapters[0].title)
        assertEquals("7-e0", chapters[0].id)
        assertEquals("插图 (2P)", chapters[1].title)
        assertEquals("7-e1", chapters[1].id)
        assertEquals("第一章", chapters[2].title)
        assertEquals("7-e3", chapters[2].id)
        // Zero CDN TXT fetch when listing chapters
        assertTrue(http.requests.none { it.url.contains("cdn.example.invalid") })

        // Reading illustration entry must not download TXT
        val illContent = plugin.novelSource.loadChapterContent(chapters[1].url)
        assertEquals(2, illContent.blocks.size)
        assertTrue(illContent.blocks.all { it is NovelContentBlock.Image })
        assertTrue(http.requests.none { it.url.contains("cdn.example.invalid") })
    }

    @Test
    fun `decodes utf8 gbk gb18030 strictly, caches volume txt, and isolates CDN requests`() = runTest {
        val rawUtf8 = "\uFEFF忽略首行\r\n  &#16034;&#x3e62; &#x20000; &#0; \r\n\r\n第二段&#xZZ;\r\n末章首行\r\n末章次行"
        val http = RecordingHttp { req ->
            val uri = URI(req.url)
            when {
                uri.host == "cdn.example.invalid" -> SiteHttpResponse(
                    code = 200,
                    finalUrl = req.url,
                    body = rawUtf8.toByteArray(Charsets.UTF_8),
                    headers = mapOf("Content-Type" to listOf("text/plain; charset=gbk")),
                )
                uri.rawPath == "/api/v3/book/overlord/volume/7" ->
                    jsonResp(req.url, """{"is_lock":false,"is_login":false,"is_vip":false,"book":${bookJson()},"volume":${volumeJson()}}""")
                else -> jsonResp(req.url, "{}")
            }
        }
        val store = InMemorySiteSessionStore().apply { saveBearerToken(SiteId.MANGACOPY, "SECRET_TOKEN", "user") }
        val plugin = CopynovelSitePlugin(http, store) { 1_700_000_000_000L }

        val ch0 = plugin.novelSource.loadChapterContent("https://www.mangacopy.com/book/overlord/volume/7-e0")
        assertEquals(
            listOf(
                NovelContentBlock.Paragraph("  㺢㹢 \uD840\uDC00 &#0; "),
                NovelContentBlock.Paragraph("第二段&#xZZ;"),
            ),
            ch0.blocks,
        )
        assertEquals("https://www.mangacopy.com/book/overlord/volume/6-last", ch0.prevChapterUrl)
        assertEquals("https://www.mangacopy.com/book/overlord/volume/7-e1", ch0.nextChapterUrl)

        // Second text chapter reuses cached volume TXT
        val ch3 = plugin.novelSource.loadChapterContent("https://www.mangacopy.com/book/overlord/volume/7-e3")
        assertEquals(listOf(NovelContentBlock.Paragraph("末章首行"), NovelContentBlock.Paragraph("末章次行")), ch3.blocks)
        assertEquals("https://www.mangacopy.com/book/overlord/volume/8", ch3.nextChapterUrl)

        val cdnRequests = http.requests.filter { it.url.contains("cdn.example.invalid") }
        assertEquals(1, cdnRequests.size)
        val cdnReq = cdnRequests.single()
        assertFalse(cdnReq.followRedirects)
        assertFalse(cdnReq.allowCookies)
        assertEquals(RequestSessionScope.ISOLATED, cdnReq.sessionScope)
        assertFalse(cdnReq.headers.keys.any { it.equals("Authorization", true) || it.equals("Cookie", true) })

        // Verify GBK & GB18030 strict decoding
        val gbkDecoded = CopynovelTextDecoder.decode("中文\r\n".toByteArray(Charset.forName("GBK")), "GBK")
        assertEquals("中文\r\n", gbkDecoded)
        val gb18030Decoded = CopynovelTextDecoder.decode(byteArrayOf(0x90.toByte(), 0x30, 0x81.toByte(), 0x30), "GB18030")
        assertEquals(String(Character.toChars(0x10000)), gb18030Decoded)
    }

    @Test
    fun `locked volume fails before CDN request and shares session with mangacopy`() = runTest {
        var loggedIn = false
        val http = RecordingHttp { req ->
            val path = URI(req.url).rawPath
            when (path) {
                "/api/v3/book/overlord/volume/7" ->
                    jsonResp(req.url, """{"is_lock":true,"is_login":$loggedIn,"is_vip":true,"book":${bookJson()},"volume":${volumeJson()}}""")
                "/api/v3/login" -> jsonResp(req.url, """{"token":"NEW_COPY_TOKEN","nickname":"Tester"}""")
                else -> jsonResp(req.url, "{}")
            }
        }
        val store = InMemorySiteSessionStore()
        val plugin = CopynovelSitePlugin(http, store) { 1_700_000_000_000L }

        val authError = runCatching {
            plugin.novelSource.loadChapterContent("https://www.mangacopy.com/book/overlord/volume/7-e0")
        }.exceptionOrNull()
        assertTrue(authError is SiteException.AuthRequired)
        assertTrue(authError?.message.orEmpty().contains("需验证"))
        assertTrue(http.requests.none { it.url.contains("cdn.example.invalid") })

        val state = plugin.authProvider.loginWithCredentials("tester", "pwd")
        assertTrue(state.isAuthenticated)
        assertEquals("NEW_COPY_TOKEN", store.getBearerToken(SiteId.MANGACOPY))
        assertTrue(plugin.authProvider.currentAuthState().isAuthenticated)
        loggedIn = true
        val locked = runCatching {
            plugin.novelSource.loadVolumeChapters("https://www.mangacopy.com/book/overlord/volume/7")
        }.exceptionOrNull()
        assertTrue(locked is SiteException.Forbidden)
        assertTrue(locked?.message.orEmpty().contains("仍不可访问"))
        assertTrue(http.requests.none { it.url.contains("cdn.example.invalid") })
    }

    @Test
    fun `linkResolver handles book URLs and rejects comic or foreign URLs`() {
        val plugin = CopynovelSitePlugin(RecordingHttp { jsonResp(it.url, "{}") })
        val resolver = plugin.linkResolver

        val bookResolved = resolver.resolve("https://copymanga.com/book/overlord")
        assertEquals(ResolvedLink.Novel(SiteId.COPYNOVEL, "overlord", "https://www.mangacopy.com/book/overlord"), bookResolved)

        val chapterResolved = resolver.resolve("https://www.copy4000.com/book/overlord/volume/7-e0")
        assertEquals(
            ResolvedLink.Novel(
                SiteId.COPYNOVEL, "overlord", "https://www.mangacopy.com/book/overlord",
                "7-e0", "https://www.mangacopy.com/book/overlord/volume/7-e0",
            ),
            chapterResolved,
        )

        val themeResolved = resolver.resolve("https://www.mangacopy.com/books?theme=qihuan")
        assertTrue(themeResolved is ResolvedLink.Feed)
        assertEquals("theme_qihuan", (themeResolved as ResolvedLink.Feed).request.section)

        assertNull(resolver.resolve("https://www.mangacopy.com/comic/overlord"))
        assertFalse(resolver.canHandle("https://unrelated.example.com/book/overlord"))
    }

    @Test
    fun `rejects out-of-range line indices, CDN redirects or userInfo URLs, and 210 challenges`() = runTest {
        val badRangeHttp = RecordingHttp { req ->
            val uri = URI(req.url)
            when {
                uri.host == "cdn.example.invalid" -> SiteHttpResponse(code = 200, finalUrl = req.url, body = "only-one-line".toByteArray())
                uri.rawPath == "/api/v3/book/overlord/volume/7" -> jsonResp(
                    req.url,
                    """{"is_lock":false,"is_login":true,"is_vip":false,"book":${bookJson()},"volume":${volumeJson(contentsJson = """[{"name":"第一章","content_type":1,"start_lines":0,"end_lines":99}]""")}}""",
                )
                else -> jsonResp(req.url, "{}")
            }
        }
        val badRangePlugin = CopynovelSitePlugin(badRangeHttp) { 1_700_000_000_000L }
        val rangeErr = runCatching {
            badRangePlugin.novelSource.loadChapterContent("https://www.mangacopy.com/book/overlord/volume/7-e0")
        }.exceptionOrNull()
        assertTrue(rangeErr is SiteException.ParseError)

        val redirectHttp = RecordingHttp { req ->
            val uri = URI(req.url)
            when {
                uri.host == "cdn.example.invalid" -> SiteHttpResponse(code = 302, finalUrl = req.url, body = ByteArray(0))
                uri.rawPath == "/api/v3/book/overlord/volume/7" ->
                    jsonResp(req.url, """{"is_lock":false,"is_login":true,"is_vip":false,"book":${bookJson()},"volume":${volumeJson()}}""")
                uri.rawPath == "/api/v3/book/overlord/volume/8" ->
                    jsonResp(req.url, """{"is_lock":false,"is_login":true,"is_vip":false,"book":${bookJson()},"volume":${volumeJson(id = "8", txtAddr = "https://user:pass@cdn.example.invalid/vol8.txt")}}""")
                else -> jsonResp(req.url, "{}")
            }
        }
        val redirectPlugin = CopynovelSitePlugin(redirectHttp) { 1_700_000_000_000L }
        val redirErr = runCatching {
            redirectPlugin.novelSource.loadChapterContent("https://www.mangacopy.com/book/overlord/volume/7-e0")
        }.exceptionOrNull()
        assertTrue(redirErr is SiteException.Network)

        val userInfoErr = runCatching {
            redirectPlugin.novelSource.loadChapterContent("https://www.mangacopy.com/book/overlord/volume/8-e0")
        }.exceptionOrNull()
        assertTrue(userInfoErr is SiteException.ParseError)
        assertTrue(redirectHttp.requests.none { it.url.contains("user:pass") })

        val blockedHttp = RecordingHttp { req -> jsonResp(req.url, "null", code = 210, httpCode = 200) }
        val blockedPlugin = CopynovelSitePlugin(blockedHttp) { 1_700_000_000_000L }
        val err210 = runCatching { blockedPlugin.feedSource.loadHome(ComicLanguage.ALL) }.exceptionOrNull()
        assertTrue(err210 is SiteException.Forbidden && err210.isChallenge)
        assertEquals(1, blockedHttp.requests.size)
    }

    @Test
    fun directorySurfacesATypedErrorWhenTheThemeResponseIsMalformed() = runTest {
        val http = RecordingHttp { request ->
            check(request.url.contains("theme/book/count")) { "unexpected request: ${request.url}" }
            SiteHttpResponse(code = 200, finalUrl = request.url, body = "not-json".toByteArray())
        }
        val plugin = CopynovelSitePlugin(http)
        val error = runCatching {
            plugin.directorySource.loadDirectory("themes", page = 1)
        }.exceptionOrNull()
        assertTrue("expected typed Network error, got $error", error is SiteException.Network)
        assertTrue(http.requests.any { it.url.contains("theme/book/count") })
    }

    @Test
    fun themeDirectoryKeepsUnknownCountsAndContinuesPastEmptyCategories() = runTest {
        val http = RecordingHttp { req ->
            when {
                URI(req.url).path != "/api/v3/theme/book/count" -> jsonResp(req.url, """{"api":[]}""")
                req.url.contains("offset=0") -> jsonResp(
                    req.url,
                    """{"list":[{"name":"生活","path_word":"shenghuo","count":0}],"total":3,"offset":0}""",
                )
                else -> {
                    check(req.url.contains("offset=1"))
                    jsonResp(
                        req.url,
                        """{"list":[{"name":"青春","path_word":"qingchun","count":3},{"name":"魔法","path_word":"mofa"}],"total":3,"offset":1}""",
                    )
                }
            }
        }
        val plugin = CopynovelSitePlugin(http)
        val entries = plugin.directorySource.loadDirectory("themes", page = 1)
        assertEquals(listOf("qingchun", "mofa"), entries.map { it.id })
        assertEquals(listOf(3, null), entries.map { it.itemCount })
    }

    @Test
    fun `theme directory is cached within the ttl and refetched after expiry`() = runTest {
        var now = 1_000L
        val http = RecordingHttp { req ->
            when (URI(req.url).path) {
                "/api/v3/theme/book/count" -> jsonResp(
                    req.url,
                    """{"list":[{"name":"奇幻","path_word":"qihuan","count":42}],"total":1,"limit":500,"offset":0}""",
                )
                else -> jsonResp(req.url, """{"api":[],"version":"3.1.1"}""")
            }
        }
        val plugin = CopynovelSitePlugin(http, clockMs = { now })
        fun themeRequests() = http.requests.count { URI(it.url).path == "/api/v3/theme/book/count" }

        val first = plugin.directorySource.loadDirectory("themes", page = 1)
        assertEquals("qihuan", first.single().id)
        assertEquals(1, themeRequests())

        // Inside the TTL the cached theme list is served without another theme request.
        val cached = plugin.directorySource.loadDirectory("themes", page = 1)
        assertEquals("qihuan", cached.single().id)
        assertEquals(1, themeRequests())

        // After the 30-minute TTL the cache entry expires and the theme list is refetched.
        now += 30 * 60 * 1_000L + 1
        plugin.directorySource.loadDirectory("themes", page = 1)
        assertEquals(2, themeRequests())
    }

    @Test
    fun `search bypasses a cached error reply and refetches the same URL`() = runTest {
        val http = RecordingHttp { req ->
            when (URI(req.url).path) {
                "/api/v3/search/books" -> if (req.allowCache) {
                    SiteHttpResponse(200, req.url, body = "error".toByteArray(), fromCache = true)
                } else {
                    jsonResp(req.url, """{"list":[${bookJson("rezero", "Re:Zero")}],"total":1,"limit":18,"offset":0}""")
                }
                else -> jsonResp(req.url, """{"api":[],"version":"3.1.1"}""")
            }
        }
        val plugin = CopynovelSitePlugin(http)
        val result = plugin.searchSource.search(FeedRequest(SiteId.COPYNOVEL, query = "Re", scope = SearchScope.ALL))
        assertEquals("rezero", result.items.single().id)
        val requests = http.requests.filter { URI(it.url).path == "/api/v3/search/books" }
        assertEquals(listOf(true, false), requests.map { it.allowCache })
        assertEquals(1, requests.distinctBy { it.url }.size)
    }
}
