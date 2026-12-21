package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class CatalogInteropTest {
    @Test
    fun discussionPreservesSourceIdsScopesAndSignedScores() {
        val doc = Jsoup.parse("""<div id="cdiv"><div class="c1"></div>
            <div class="c1"><div class="c3">Posted on 24 June by: User</div>
            <div class="c6">Line one\nLine two</div><div class="c5"><span>-9 points</span></div></div></div>""")
        val comment = parseEhGalleryComments(doc).single()
        assertEquals("c2", comment.id)
        assertEquals("Line one\nLine two", comment.body)
        assertEquals("User", comment.author)
        assertEquals("24 June", comment.timestampLabel)
        assertEquals(-9, comment.likes)

        val plugin = NhentaiSitePlugin(FakeHttpClientAdapter())
        val body = """{"num_pages":2,"total":7,"result":[{"gallery_id":8,"id":1,"body":"foreign"},
            {"gallery_id":7,"id":1,"body":"first"},{"gallery_id":7,"id":1,"body":"duplicate"}]}"""
        val result = plugin.decodeCommentPage(body, gallery = 7, page = 1)
        assertEquals("first", result.comments.single().body)
        assertEquals("匿名", result.comments.single().author)
        assertEquals(mapOf("1" to 0), result.targets?.replyCounts)
        assertEquals(1, result.nextOffset)
        assertEquals(7, result.total)
        assertThrows(SiteException.ParseError::class.java) {
            plugin.decodeCommentPage(body, gallery = 99, page = 1)
        }
    }

    @Test
    fun htmlFallbackCardsKeepExternalAndRelativeIds() {
        val plugin = Manwa2SitePlugin(FakeHttpClientAdapter())
        val host = plugin.descriptor.defaultHost
        val html = """<div><img data-original="/image"><a href="/comic/11"><h3>甲</h3></a></div>
            <a href="/comic/11" title="重复"></a><a href="https://other.test/comic/13">乙</a>
            <a href="?page=2">下一页</a>"""
        val cards = plugin.parser.parseCateHtmlCards(Jsoup.parse(html, "https://$host"), host)
        assertEquals(listOf("11", "13"), cards.map { it.id })
        assertEquals(cards to true, plugin.parser.parseCateHtml(html, host, 1))
    }

    @Test
    fun archiveResolvesOnlyTheRequestedKindAndIgnoresSidebar() {
        val parser = HipmhParser(HipmhSitePlugin.DESCRIPTOR, Json)
        val base = HipmhSitePlugin.DESCRIPTOR.baseUrl
        val html = """<div id="manga-list-container" data-genre-id="23" data-page-title="分類"></div>"""
        assertEquals(HipmhParser.Archive.Api(23, "分類"), parser.parseArchive(html, "$base/genre/a", "genre", 1))
        assertThrows(SiteException.ParseError::class.java) {
            parser.parseArchive(html, "$base/tag/a", "tag", 1)
        }
        val author = """<a href="/works/3">推荐</a><a href="/author/a?page=2">下一页</a>
            <a class="manga-card-link" href="/works/1" title="作品"><img src="/cover"></a>"""
        val page = parser.parseArchive(author, "$base/author/a", "author", 1) as HipmhParser.Archive.Author
        assertEquals(listOf("作品"), page.items.map { it.title })
        assertEquals(listOf("$base/author/a?page=2"), page.links)
    }

    @Test
    fun languageAndCategoryFilteringKeepTheStreamCacheKeyOrder() {
        val plugin = NhentaiSitePlugin(FakeHttpClientAdapter())
        val request = FeedRequest(
            SiteId.NHENTAI, section = "popular_week", category = "gamecg", page = 4, query = "blue_sky",
            language = ComicLanguage.JAPANESE, scope = SearchScope.TAG,
            advancedFilters = AdvancedSearchFilters(minPages = 10, includeTags = listOf("artist:a_b")),
        )
        val url = plugin.resolveApiUrl(request, excludeTags = listOf("sun"), excludeChinese = true)
        val route = ComicUrl.requireParse(url, SiteId.NHENTAI)
        assertEquals("/api/v2/search", route.encodedPath)
        assertEquals(listOf("sort", "page", "query"), route.queryParams.map { it.first })
        assertEquals("popular-week", route.queryParameter("sort"))
        assertEquals("""tag:"blue sky" category:"game cg" language:japanese artist:"a b" -tag:sun pages:>=10 -language:chinese""", route.queryParameter("query"))
    }

    @Test
    fun guaziWorkKeepsCatalogRestrictionsAndRejectsOffsiteLinks() {
        val descriptor = GuazimanhuaSitePlugin.DESCRIPTOR
        val parser = GuaziParser(descriptor)
        val url = "${descriptor.baseUrl}/comic.php?id=1"
        val html = """<meta property="og:image" content="//images.test/cover">
            <script type="application/ld+json">{"@graph":[{"@type":"Book",
                "description":"简介  文本","author":[{"name":"甲"},"乙"],"genre":"A、B",
                "datePublished":"2025","hasPart":[{"url":"chapter.php?id=10","name":"第十话"},
                {"url":"chapter.php?id=2","isAccessibleForFree":false}]}]}</script>
            <h1>标题</h1><div class="comic-info"><span>已完結</span></div>
            <a href="/category.php?cid=22">A</a><a href="https://offsite.test/category.php?tid=1">非法分类</a>
            <a href="https://offsite.test/author">丙</a><a href="/author?id=11">丁</a>
            <a class="locked" href="chapter.php?id=10">第十话</a>
            <a href="comic.php?id=18">其他作品</a>"""
        val doc = Jsoup.parse(html, url)
        val expected = GuaziParser.Detail(
            "标题", "//images.test/cover", parser.parseComicMetadata(doc), parser.parseChapterEntries(doc),
            parser.parseComicCards(doc),
        )
        assertEquals(listOf("A", "B"), expected.metadata.tags.map { it.label })
        assertEquals("cid_22", expected.metadata.tags.first().slug)
        assertEquals("", expected.metadata.authors.first { it.name == "丙" }.url)
        assertEquals(listOf("2", "10"), expected.chapters.filter { it.locked }.map { it.id })
        assertEquals(expected, parser.parseDetail(html, url))
        if (RustParsers.available) assertEquals(expected, parser.nativeDetail(html, url))
    }

    @Test
    fun manwaDetailPreservesUnicodeCountsAndRelatedOrder() {
        val parser = Manwa2Parser(Manwa2SitePlugin.DESCRIPTOR, { null }, { url, _ -> url })
        val body = """{
            "code":200,"data":{"title":"作品","author":"作者 A/ 作者 B","tags":"甲，甲 乙",
            "cover":"pic","status":2,"updatedAt":"2025","alias":"别名","intro":"简介  文本",
            "tHits":9000000000,"collection":123,"related":[{"id":11,"title":"自身"},
            {"id":12,"title":"关联","pic":"x","status":1},{"id":12,"title":"重复"}]}
        }"""
        val expected = parser.parseComicMeta(Json.parseToJsonElement(body).jsonObject.getValue("data").jsonObject, "11")
        assertEquals(listOf("关联"), expected.related.map { it.title })
        assertEquals(listOf("甲", "乙"), expected.tags.map { it.label })
        assertEquals(9_000_000_000L, expected.views)
        if (RustParsers.available) {
            assertEquals(expected, parser.rustComicMeta(body, "11"))
            assertNull(parser.rustComicMeta("""{"code":403,"data":{}}""", "11"))
        }
    }

    @Test
    fun publicFiltersPreserveTheCursorAndIsolatePersonalCollections() {
        for (site in listOf(SiteId.EHENTAI, SiteId.EXHENTAI)) {
            val descriptor = ehBuildDescriptor(site, "E", "site.test", null, site == SiteId.EXHENTAI)
            val query = EhFeedQuery(descriptor, site)
            val filters = AdvancedSearchFilters(
                minPages = 3, maxPages = 9, minRating = 4,
                includeTags = listOf("group:Title"), excludeTags = listOf("artist:old_name"),
            )
            val request = FeedRequest(
                site, section = "latest", category = "4", query = "Jane Doe", scope = SearchScope.AUTHOR,
                language = ComicLanguage.CHINESE, advancedFilters = filters,
            )
            val public = query.resolveFeedUrl(request, allowTagExclusions = true)
            val route = ComicUrl.requireParse(public, site)
            assertEquals("1019", route.queryParameter("f_cats"))
            assertEquals("artist:\"Jane Doe\" language:chinese$ group:Title -artist:\"old name$\"", route.queryParameter("f_search"))
            assertEquals("3", route.queryParameter("f_spf"))
            assertEquals("9", route.queryParameter("f_spt"))
            assertEquals("4", route.queryParameter("f_srdd"))
            if (RustParsers.available) {
                assertEquals(public, query.nativeFeedUrl(request, ComicUrl.requireParse(descriptor.baseUrl, site), false, true))
            }
            val personal = request.copy(
                section = "favorites", category = "favcat-2", cursor = "https://site.test/favorites.php?favcat=2&next=73",
            )
            val next = ComicUrl.requireParse(query.resolveFeedUrl(personal, true), site)
            assertEquals("2", next.queryParameter("favcat"))
            assertEquals("73", next.queryParameter("next"))
            assertEquals("artist:\"Jane Doe\" language:chinese$ group:Title", next.queryParameter("f_search"))
            assertThrows(SiteException.ParseError::class.java) {
                query.resolveFeedUrl(personal.copy(category = "favcat-4"))
            }
        }
    }

    @Test
    fun copyMetadataIncludesAllAuthorsAndOnlyTheFirstTagPerSlug() {
        val comic = Json.parseToJsonElement(
            """{
                "author":[{"name":"A"},{"name":"  "},{"name":"B","path_word":"b"}],
                "females":[{"name":"later","path_word":"same"}],
                "theme":[{"name":"first","path_word":"same"}],
                "males":[{"name":"next"}],
                "region":{"display":"地区"},"status":{"display":"完结"},"restrict":{"display":"限制"},
                "brief":"简介  文本","alias":"别称","uuid":"abc","last_chapter":{"name":"最终章"},
                "popular":7000000000,"datetime_updated":"2026"
            }""",
        ).jsonObject
        val result = CopyHotParsers.parseComicMetadata(comic)
        if (RustParsers.available) assertEquals(result, CopyHotParsers.nativeMetadata(comic))
        assertEquals(listOf("A", "b"), result.authors.map { it.id })
        assertEquals(listOf("first", "next"), result.tags.map { it.label })
        assertEquals(listOf("地区", "完结"), result.categories.map { it.label })
        assertEquals("地区 · 完结 · 限制\n别名：别称\n\n简介 文本", result.description)
        assertEquals("abc", result.comicUuid)
        assertEquals("2026", result.updatedAt)
        assertEquals("最终章", result.lastChapterName)
        assertEquals(7_000_000_000L, result.popular)
    }
}
