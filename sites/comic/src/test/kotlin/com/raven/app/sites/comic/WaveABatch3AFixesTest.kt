package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WaveABatch3AFixesTest {

    // -------------------------------------------------------------------------
    // Hitomi
    // -------------------------------------------------------------------------

    @Test
    fun `hitomi accepts indexes above 500k and sanitizes terms while preserving hyphens`() {
        val count = 500_001
        val bytes = ByteBuffer.allocate(count * 4).order(ByteOrder.BIG_ENDIAN).apply {
            for (id in 1..count) putInt(id)
        }.array()
        assertEquals(count, HitomiProtocol.decodeNozomiIds(bytes).size)

        assertEquals(
            listOf(
                HitomiSitePlugin.SearchTerm(false, "re"),
                HitomiSitePlugin.SearchTerm(false, "zero"),
            ),
            HitomiSitePlugin.parseTerms("Re:Zero"),
        )
        assertEquals(
            listOf(
                HitomiSitePlugin.SearchTerm(false, "fate"),
                HitomiSitePlugin.SearchTerm(false, "grand"),
                HitomiSitePlugin.SearchTerm(false, "order"),
            ),
            HitomiSitePlugin.parseTerms("Fate/Grand Order"),
        )
        assertTrue(HitomiSitePlugin.parseTerms("/#").isEmpty())
        assertEquals(
            listOf(
                HitomiSitePlugin.SearchTerm(false, "x-ray"),
                HitomiSitePlugin.SearchTerm(false, "full-color"),
                HitomiSitePlugin.SearchTerm(false, "non-h"),
            ),
            HitomiSitePlugin.parseTerms("x-ray full-color non-h"),
        )
        assertEquals(
            listOf(HitomiSitePlugin.SearchTerm(false, "female:big breasts")),
            HitomiSitePlugin.parseTerms("female:big_breasts"),
        )
    }

    @Test
    fun `hitomi scoped queries normalize spaces after colon and preserve tag hyphens`() {
        val plugin = HitomiSitePlugin(FakeHttpClientAdapter())
        assertEquals(
            "female:big_breasts",
            plugin.buildQuery(
                FeedRequest(SiteId.HITOMI, query = "female:big breasts", scope = SearchScope.TAG),
                emptyList(),
            ),
        )
        assertEquals(
            "tag:Re:Zero",
            plugin.buildQuery(
                FeedRequest(SiteId.HITOMI, query = "Re:Zero", scope = SearchScope.TAG),
                emptyList(),
            ),
        )
        assertEquals(
            "Re:Zero",
            plugin.buildQuery(
                FeedRequest(SiteId.HITOMI, query = "Re:Zero", scope = SearchScope.ALL),
                emptyList(),
            ),
        )
        assertEquals("x-ray", plugin.formatHitomiTerm("x-ray", exclude = false))
        assertEquals("full-color", plugin.formatHitomiTerm("full-color", exclude = false))
        assertEquals("-non-h", plugin.formatHitomiTerm("non-h", exclude = true))
        assertEquals(
            "${HitomiSitePlugin.CDN_BASE}/type/doujinshi-chinese.nozomi",
            HitomiProtocol.nozomiUrl("type:doujinshi", language = "chinese"),
        )
    }

    @Test
    fun `hitomi single facet with single language reads the language-specific nozomi`() = runTest {
        val http = FakeHttpClientAdapter()
        val cdn = HitomiSitePlugin.CDN_BASE
        http.onUrlText("$cdn/gg.js", sampleGgJs)
        http.onBinaryWithRange("$cdn/type/doujinshi-chinese.nozomi", packBigEndianInts(listOf(101)))
        http.onMatch({ req -> req.url.startsWith("$cdn/galleries/") && req.url.endsWith(".js") }) { req ->
            val id = req.url.substringAfterLast('/').removeSuffix(".js").toInt()
            FakeHttpClientAdapter.htmlResponse(req.url, galleryJs(id))
        }
        val page = HitomiSitePlugin(http).feedSource.loadFeed(
            FeedRequest(
                SiteId.HITOMI,
                category = "doujinshi",
                language = ComicLanguage.CHINESE,
                page = 1,
            ),
        )
        assertEquals(listOf("101"), page.items.map { it.id })
        assertTrue(http.recordedRequests.any { it.url.endsWith("/type/doujinshi-chinese.nozomi") })
        assertFalse(http.recordedRequests.any { it.url.endsWith("/type/doujinshi-all.nozomi") })
    }

    @Test
    fun `hitomi dual language oldest and japanese exclusion work with large language indexes`() = runTest {
        val http = FakeHttpClientAdapter()
        val cdn = HitomiSitePlugin.CDN_BASE
        val count = 500_001
        val japanese = ByteBuffer.allocate(count * 4).order(ByteOrder.BIG_ENDIAN).apply {
            for (id in 1..count) putInt(id)
        }.array()
        http.onUrlText("$cdn/gg.js", sampleGgJs)
        http.onBinaryWithRange("$cdn/index-chinese.nozomi", packBigEndianInts(listOf(2)))
        http.onBinaryWithRange("$cdn/index-japanese.nozomi", japanese)
        http.onBinaryWithRange("$cdn/tag/hidden-all.nozomi", packBigEndianInts(listOf(3)))
        http.onMatch({ req -> req.url.startsWith("$cdn/galleries/") && req.url.endsWith(".js") }) { req ->
            val id = req.url.substringAfterLast('/').removeSuffix(".js").toInt()
            FakeHttpClientAdapter.htmlResponse(req.url, galleryJs(id))
        }
        val plugin = HitomiSitePlugin(http)

        val dualOldest = plugin.searchSource.search(
            FeedRequest(
                SiteId.HITOMI,
                language = ComicLanguage.CHINESE_AND_JAPANESE,
                sort = FeedSort.OLDEST,
                page = 1,
            ),
        )
        assertEquals(listOf("1", "2", "3"), dualOldest.items.take(3).map { it.id })
        assertEquals(count, dualOldest.totalCount)

        val excludedJapanese = plugin.searchSource.search(
            FeedRequest(
                SiteId.HITOMI,
                query = "-tag:hidden",
                language = ComicLanguage.JAPANESE,
                sort = FeedSort.NEWEST,
                page = 1,
            ),
        )
        assertEquals(listOf("500001", "500000", "499999"), excludedJapanese.items.take(3).map { it.id })
        assertFalse(excludedJapanese.items.any { it.id == "3" })
    }

    // -------------------------------------------------------------------------
    // WNACG
    // -------------------------------------------------------------------------

    @Test
    fun `wnacg empty tag shell returns empty page and 404 falls back to search or empty`() = runTest {
        val http = FakeHttpClientAdapter()
        val shell = """<html><head><title>紳士漫畫</title><link href="/themes/weitu/style.css" /></head>
            <body><div id="bodywrap"><div class="paginator"></div></div></body></html>""".trimIndent()
        http.onUrlText("https://www.wnacg.com/albums-index-page-1-tag-%E5%85%A8%E5%BD%A9.html", shell)
        http.onUrlText("https://www.wnacg.com/albums-index-page-1-tag-a%2Fb.html", "", code = 404)
        http.onUrlText(
            "https://www.wnacg.com/search/index.php?s=create_time_DESC&q=a%2Fb&p=1",
            wnacgFeedHtml(listOf(77780 to "Fallback Search")),
        )
        http.onUrlText(
            "https://www.wnacg.com/search/index.php?s=create_time_DESC&q=missing&p=1",
            "",
            code = 404,
        )

        val plugin = WnacgSitePlugin(http)
        val emptyTag = plugin.searchSource.search(
            FeedRequest(SiteId.WNACG, query = "全彩", scope = SearchScope.TAG),
        )
        assertTrue(emptyTag.items.isEmpty())
        assertFalse(emptyTag.hasMore)

        val fallback = plugin.searchSource.search(
            FeedRequest(SiteId.WNACG, query = "a/b", scope = SearchScope.TAG),
        )
        assertEquals(listOf("77780"), fallback.items.map { it.id })

        val missing = plugin.searchSource.search(
            FeedRequest(SiteId.WNACG, query = "missing", scope = SearchScope.ALL),
        )
        assertTrue(missing.items.isEmpty())
        assertTrue(plugin.searchSource.supportedFilters.isEmpty())
    }

    @Test
    fun `wnacg pagination accepts search slash paths and plus versus percent encoded tag links`() = runTest {
        val http = FakeHttpClientAdapter()
        val searchHtml = wnacgFeedHtml(listOf(900 to "Search Result")).replace(
            "</body></html>",
            """<div class="paginator"><span class="thispage">1</span>
                <a href="/search/?s=create_time_DESC&amp;q=demo+author&amp;p=2">2</a></div></body></html>""",
        )
        http.onUrlText(
            "https://www.wnacg.com/search/index.php?s=create_time_DESC&q=demo+author&p=1",
            searchHtml,
        )
        val tagHtml = wnacgFeedHtml(listOf(901 to "Tag Result")).replace(
            "</body></html>",
            """<div class="paginator"><span class="thispage">1</span>
                <a href="/albums-index-page-2-tag-full+color.html">2</a></div></body></html>""",
        )
        http.onUrlText("https://www.wnacg.com/albums-index-page-1-tag-full%20color.html", tagHtml)

        val plugin = WnacgSitePlugin(http)
        val searchPage = plugin.searchSource.search(
            FeedRequest(SiteId.WNACG, query = "demo author", scope = SearchScope.ALL),
        )
        assertTrue(searchPage.hasMore)
        assertEquals(2, searchPage.nextPage)

        val tagPage = plugin.searchSource.search(
            FeedRequest(SiteId.WNACG, query = "full color", scope = SearchScope.TAG),
        )
        assertTrue(tagPage.hasMore)
        assertEquals(2, tagPage.nextPage)
    }

    // -------------------------------------------------------------------------
    // JMComic
    // -------------------------------------------------------------------------

    private fun jmSearchCardHtml(host: String): String = """
        <html><body>
          <div class="list-col">
            <div class="thumb-overlay-albums">
              <a href="/album/500001/sample"><img data-original="https://cdn-msp.18comic.ink/media/albums/500001.jpg" /></a>
            </div>
            <span class="video-title">Search Card</span>
          </div>
          <ul class="pagination"><li><a href="https://$host/search/photos?search_query=elf&amp;o=mr&amp;page=2">2</a></li></ul>
        </body></html>
    """.trimIndent()

    @Test
    fun `jmcomic follows numeric search redirect to album without penalizing mirrors`() = runTest {
        val http = FakeHttpClientAdapter()
        val host = "jmcomic-zzz.one"
        http.onMatch({ req -> req.url.endsWith("/albums?o=mr") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, jmCatalogueHtml(host))
        }
        http.onMatch({ req -> req.url.startsWith("https://$host/search/photos?search_query=500001") }) { req ->
            SiteHttpResponse(
                code = 302,
                finalUrl = req.url,
                headers = mapOf("Location" to listOf("/album/500001")),
            )
        }
        http.onMatch({ req -> req.url.startsWith("https://$host/album/500001") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, jmAlbumHtml())
        }

        val plugin = JmcomicSitePlugin(http)
        val page = plugin.feedSource.loadFeed(FeedRequest(SiteId.JMCOMIC, query = "500001"))
        assertEquals(listOf("500001"), page.items.map { it.id })
        assertFalse(page.hasMore)
        assertTrue(http.recordedRequests.all { it.url.startsWith("https://$host/") })
        assertEquals(host, plugin.hostRouter.activeHost(http.routeKey))
    }

    @Test
    fun `jmcomic treats empty 200 search pages as empty and detects body challenges`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ req -> req.url.contains("/search/photos") }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                "<html><body><div class=\"searchtext\">查无A漫</div></body></html>",
            )
        }
        val plugin = JmcomicSitePlugin(http)
        val empty = plugin.searchSource.search(FeedRequest(SiteId.JMCOMIC, query = "nothing"))
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)

        val challengeHttp = FakeHttpClientAdapter()
        challengeHttp.onMatch({ true }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                "<html><head><title>Just a moment...</title></head><body>Checking your browser</body></html>",
                code = 503,
            )
        }
        val error = runCatching {
            JmcomicSitePlugin(challengeHttp).feedSource.loadFeed(FeedRequest(SiteId.JMCOMIC, query = "elf"))
        }.exceptionOrNull()
        assertTrue(error is SiteException.Forbidden && error.isChallenge)
    }

    @Test
    fun `jmcomic exposes character scope and tolerates o mr pagination for relevance`() = runTest {
        val http = FakeHttpClientAdapter()
        val host = "jmcomic-zzz.one"
        http.onMatch({ req -> req.url.endsWith("/albums?o=mr") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, jmCatalogueHtml(host))
        }
        http.onMatch({ req -> req.url.contains("/search/photos") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, jmSearchCardHtml(host))
        }
        http.onMatch({ req -> req.url.contains("/album/555001") }) { req ->
            val html = jmAlbumHtml()
                .replace("500001", "555001")
                .replace("500010", "555010")
                .replace(
                    "</body>",
                    """<span data-type="actor"><a href="/search/photos?main_tag=0&search_query=HeroineX">HeroineX</a></span></body>""",
                )
            FakeHttpClientAdapter.htmlResponse(req.url, html)
        }
        http.onMatch({ req -> req.url.contains("/photo/555010") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, jmChapterHtml(chapterId = 555010L))
        }

        val plugin = JmcomicSitePlugin(http)
        assertTrue(SearchScope.CHARACTER in plugin.descriptor.searchScopes)
        assertTrue(SearchScope.CHARACTER in plugin.searchSource.supportedScopes)
        assertTrue(
            plugin.resolveFeedUrl(
                FeedRequest(SiteId.JMCOMIC, query = "Heroine", scope = SearchScope.CHARACTER),
            ).contains("main_tag=0"),
        )
        assertEquals(
            SearchScope.CHARACTER,
            plugin.parseFeedLink(
                ComicUrl.requireParse("https://$host/search/photos?search_query=Heroine&main_tag=0"),
            )?.scope,
        )

        val page = plugin.searchSource.search(
            FeedRequest(SiteId.JMCOMIC, query = "elf", sort = FeedSort.RELEVANCE),
        )
        assertEquals(1, page.items.size)
        assertTrue(page.hasMore)
        assertEquals(2, page.nextPage)

        val detail = plugin.gallerySource.loadGalleryDetail("https://$host/album/555001")
        assertTrue(detail.characters.single().url.orEmpty().contains("main_tag=0"))
    }

    // -------------------------------------------------------------------------
    // E-Hentai / ExHentai
    // -------------------------------------------------------------------------

    @Test
    fun `eh author character and hyphen tag formatting use artist and quoted values`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ true }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, sampleEhFeedHtml)
        }
        val eh = EhentaiSitePlugin(http, InMemorySiteSessionStore())
        val hyphens = FeedRequest(
            SiteId.EHENTAI,
            query = "elf",
            advancedFilters = AdvancedSearchFilters(
                excludeTags = listOf("x-ray", "full-color", "t-shirt"),
            ),
        )
        val cases = listOf(
            FeedRequest(SiteId.EHENTAI, query = "Alice", scope = SearchScope.AUTHOR) to "artist:\"Alice\"",
            FeedRequest(SiteId.EHENTAI, query = "group:demo circle", scope = SearchScope.AUTHOR) to "group:\"demo circle\"",
            FeedRequest(SiteId.EHENTAI, query = "Re:Zero", scope = SearchScope.CHARACTER) to "character:\"Re:Zero\"",
            FeedRequest(SiteId.EHENTAI, query = "artist:\"a \\\"b\\\"\"", scope = SearchScope.AUTHOR) to "artist:\"a \\\"b\\\"\"",
        )
        for ((request, expected) in cases) {
            eh.searchSource.search(request)
            val url = ComicUrl.requireParse(http.recordedRequests.last().url)
            assertEquals(expected, url.queryParameter("f_search"))
        }
        eh.searchSource.search(hyphens)
        val fSearch = ComicUrl.requireParse(http.recordedRequests.last().url).queryParameter("f_search").orEmpty()
        assertTrue(fSearch.contains("-x-ray$"))
        assertTrue(fSearch.contains("-full-color$"))
        assertTrue(fSearch.contains("-t-shirt$"))
    }

    private val sampleEhFeedHtml = """
        <html><body>
          <table class="itg gltc">
            <tr>
              <td class="gl1c glcat"><div class="cn">Doujinshi</div></td>
              <td class="gl2c"><div class="glthumb"><img data-src="https://ehgt.org/t/1.jpg" /></div></td>
              <td class="gl3c glname"><a href="https://e-hentai.org/g/777001/abcdef1234/"><div class="glink">EH Sample</div></a></td>
              <td class="gl4c"><div>12 pages</div></td>
            </tr>
          </table>
        </body></html>
    """.trimIndent()

    @Test
    fun `eh empty notices and over-long cursors degrade cleanly`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ req -> req.url.contains("f_search=empty") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, "<div class=\"searchtext\">You do not have any favorites</div>")
        }
        val eh = EhentaiSitePlugin(http, InMemorySiteSessionStore())
        assertTrue(eh.searchSource.search(FeedRequest(SiteId.EHENTAI, query = "empty")).items.isEmpty())

        val sessions = InMemorySiteSessionStore().apply {
            saveCookies(SiteId.EHENTAI, mapOf("ipb_member_id" to "42", "ipb_pass_hash" to "fixture_cookie_value"))
        }
        val exHttp = FakeHttpClientAdapter { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                "<html><body><div class=\"searchtext\">You do not have any favorites</div></body></html>",
            )
        }
        val ex = ExhentaiSitePlugin(exHttp, sessions)
        assertTrue(ex.feedSource.loadFeed(FeedRequest(SiteId.EXHENTAI, section = "favorites")).items.isEmpty())

        val longQuery = "山".repeat(450)
        val longHtml = """
            <html><body>
              <table class="itg"><tr><td class="glname">
                <a href="https://e-hentai.org/g/777001/abcdef1234/"><div class="glink">Long Search Result</div></a>
              </td></tr></table>
              <a id="unext" href="https://e-hentai.org/?next=2001000&amp;f_search=${"x".repeat(4500)}">Next</a>
            </body></html>
        """.trimIndent()
        val longHttp = FakeHttpClientAdapter { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, longHtml)
        }
        val longEh = EhentaiSitePlugin(longHttp, InMemorySiteSessionStore())
        val request = FeedRequest(
            SiteId.EHENTAI,
            query = longQuery,
            language = ComicLanguage.JAPANESE,
            advancedFilters = AdvancedSearchFilters(excludeTags = listOf("water", "cloud")),
        )
        val page1 = longEh.searchSource.search(request)
        assertNotNull(page1.nextCursor)
        assertTrue(page1.nextCursor!!.length <= 4096)
        assertTrue(page1.nextCursor!!.contains("next=2001000"))
        val page2 = longEh.searchSource.search(request.copy(page = 2, cursor = page1.nextCursor))
        assertEquals("777001", page2.items.single().id)
    }

    // -------------------------------------------------------------------------
    // Nhentai
    // -------------------------------------------------------------------------

    @Test
    fun `nhentai maps category aliases preserves hyphens and validates scoped namespaces`() {
        val plugin = NhentaiSitePlugin(FakeHttpClientAdapter())
        val artistCg = ComicUrl.requireParse(
            plugin.resolveApiUrl(FeedRequest(SiteId.NHENTAI, category = "artistcg")),
        )
        assertEquals("tag:artistcg", artistCg.queryParameter("query"))

        val gameCg = ComicUrl.requireParse(
            plugin.resolveApiUrl(FeedRequest(SiteId.NHENTAI, category = "game-cg")),
        )
        assertEquals("tag:gamecg", gameCg.queryParameter("query"))

        val imageSet = ComicUrl.requireParse(
            plugin.resolveApiUrl(FeedRequest(SiteId.NHENTAI, section = "imageset")),
        )
        assertEquals("tag:imageset", imageSet.queryParameter("query"))
        for (section in listOf("western", "cosplay", "doujinshi", "manga", "misc")) {
            val route = plugin.resolveApiUrl(FeedRequest(SiteId.NHENTAI, section = section, category = section))
            val namespace = if (section == "western" || section == "cosplay") "tag" else "category"
            assertEquals("$namespace:$section", ComicUrl.requireParse(route).queryParameter("query"))
        }

        assertEquals("tag:x-ray", plugin.formatNhentaiTag("x-ray", exclude = false))
        assertEquals("-tag:full-color", plugin.formatNhentaiTag("full-color", exclude = true))
        assertEquals("tag:\"Re:Zero\"", plugin.formatScopedQuery("tag", "Re:Zero"))
        assertEquals("character:\"Re:Zero\"", plugin.formatScopedQuery("character", "Re:Zero"))
        assertEquals("tag:\"big breasts\"", plugin.formatScopedQuery("tag", "female:big breasts"))
        assertEquals("tag:\"sole male\"", plugin.formatScopedQuery("tag", "male:sole male"))
        assertEquals("tag:\"dark skin\"", plugin.formatScopedQuery("tag", "tag:dark skin"))
    }

    @Test
    fun `nhentai maps 503 challenge to forbidden and 404 search to empty page`() = runTest {
        val challengeHttp = FakeHttpClientAdapter()
        challengeHttp.onMatch({ true }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                "<html><head><title>Just a moment...</title></head><body>Checking your browser</body></html>",
                code = 503,
            )
        }
        val challenge = runCatching {
            NhentaiSitePlugin(challengeHttp).feedSource.loadFeed(FeedRequest(SiteId.NHENTAI, page = 1))
        }.exceptionOrNull()
        assertTrue(challenge is SiteException.Forbidden && challenge.isChallenge)

        val http = FakeHttpClientAdapter()
        http.onMatch({ req -> req.url.contains("/api/v2/search") }) { req ->
            SiteHttpResponse(code = 404, finalUrl = req.url)
        }
        val missing = NhentaiSitePlugin(http).searchSource.search(
            FeedRequest(SiteId.NHENTAI, query = "missing"),
        )
        assertTrue(missing.items.isEmpty())
        assertFalse(missing.hasMore)
        assertNull(missing.nextCursor)
    }
}
