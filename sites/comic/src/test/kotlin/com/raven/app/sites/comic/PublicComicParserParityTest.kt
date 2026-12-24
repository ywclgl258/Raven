package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Call the native-only entry points so the JNI suite cannot silently exercise the fallback. */
class PublicComicParserParityTest {
    @Test
    fun hitomiPageBatchUsesTheSameShardAndOrderAsIndividualImages() {
        val routing = HitomiSitePlugin.RoutingConfig("123/", 0, mapOf(0xcab to 1))
        val files = listOf(HitomiFile("0".repeat(61) + "abc", 0, 400), HitomiFile("f".repeat(64), 300, 0))
        val descriptor = HitomiSitePlugin.DESCRIPTOR
        val pages = HitomiGalleryDetailParser(descriptor).nativePages("9", files, routing)
        if (RustParsers.available) {
            val batch = requireNotNull(pages)
            assertEquals(files.map { routing.imageUrl(it.hash) }, batch.map { it.imageUrl })
            assertEquals(files.map { routing.thumbUrl(it.hash) }, batch.map { it.thumbUrl })
            assertEquals(listOf(null, 300), batch.map { it.width })
            assertEquals(listOf(400, null), batch.map { it.height })
            assertEquals("${descriptor.baseUrl}/reader/9.html#2", batch.last().pageUrl)
        } else assertNull(pages)
    }

    @Test
    fun publicHomeShelvesMatchBothSiteContracts() {
        val body = """
            {"code":200,"results":{
                "banners":[{"comic":{"name":"Hero","path_word":"hero","is_lock":1}}],
                "recComics":{"list":[{"name":"Copy","path_word":"copy"}]},
                "recs":[{"name":"Hot","path_word":"hot"}],
                "rankDayComics":{"list":[{"comic":{"name":"Rank","path_word":"rank"},"sort":1,"sort_last":0}]},
                "newComics":[{"name":"Newest","path_word":"new"}]
            }}
        """.trimIndent()
        val results = (Json.parseToJsonElement(body) as JsonObject)["results"] as JsonObject
        for (descriptor in listOf(MangacopySitePlugin.DESCRIPTOR, RelamanhuaSitePlugin.DESCRIPTOR)) {
            val expected = results.homeRows(descriptor)
            val native = CopyHotParsers.nativeHome(body, descriptor)
            if (RustParsers.available) assertEquals(expected, native) else assertNull(native)
        }
    }

    @Test
    fun jmPublicCardAndPageLinksMatchTheDom() {
        val plugin = JmcomicSitePlugin(FakeHttpClientAdapter())
        val request = FeedRequest(SiteId.JMCOMIC, section = "latest")
        val page = JmPublicPage(
            """
                <div class="list-col">
                  <div class="thumb-overlay-albums">
                    <a href="/album/555001/"><img data-original="https://cdn-msp.18comic.ink/media/albums/555001.jpg"></a>
                  </div>
                  <div class="video-title">Book &amp; Co.</div>
                  <div class="author"><a>Artist</a></div>
                  <div class="tags"><a>#Tag</a><a>tag</a></div>
                  <span class="love-count">2.4K</span>
                </div>
                <div class="pagination"><a href="/albums?o=mr&amp;page=2">Next</a></div>
            """.trimIndent(),
            plugin.resolveFeedUrl(request),
        )
        val expected = plugin.parseFeed(page.document(), request, "Latest")
        assertEquals("555001", expected.items.single().id)
        assertEquals(2400L, expected.items.single().likes)
        val native = plugin.htmlParser.nativeFeed(page, request, "Latest")
        if (RustParsers.available) assertEquals(expected, native) else assertNull(native)
    }

    @Test
    fun jmAlbumPreservesFirstEpisodeAndTagCase() {
        val parser = JmcomicSitePlugin(FakeHttpClientAdapter()).htmlParser
        val rows = listOf(JmcomicSitePlugin.Episode("123", ""), JmcomicSitePlugin.Episode("123", "Duplicate"))
        val native = parser.nativeAlbumFields(rows, listOf("#Tag", "tag"), listOf("A", "a"), listOf("X", "#x"))
        if (RustParsers.available) {
            val fields = requireNotNull(native)
            assertEquals("章节 123", fields.episodes.single().title)
            assertEquals("Tag", fields.tags.single().label)
            assertEquals(listOf("A", "a"), fields.authors.map { it.name })
            assertEquals("X", fields.characters.single().label)
        } else {
            assertNull(native)
        }
    }

    @Test
    fun bothEhHostsFilterAfterDeduplicationAndPreserveDisplayTags() {
        for ((siteId, host) in listOf(SiteId.EHENTAI to "e-hentai.org", SiteId.EXHENTAI to "exhentai.org")) {
            val descriptor = EhSharedEngine.buildDescriptor(siteId, "Catalog", host)
            val parser = EhHtmlParser(descriptor, siteId, siteId == SiteId.EXHENTAI, EhLinkResolver(descriptor, siteId))
            val cell = """
                <tr><td><div class="cn">Manga</div>
                   <a href="/g/3001/abcdef1234/"><div class="glink">Demo ① 第１２卷 Ⅲ</div></a>
                   <img width="100" style="height: 200px">
                   <div class="gt" title="language:translated">translated</div>
                   <div class="gt" title="language:chinese">chinese</div>
                   <div class="gt" title="artist:Demo"></div>
                   <div class="gt" title="Artist:demo"></div>
                   <div>1,024 pages</div></td></tr>
            """.trimIndent()
            val doc = Jsoup.parse("""<table class="itg">$cell$cell</table>""", descriptor.baseUrl)
            val rows = parser.publicListings(doc.select("tr"))
            val languages = listOf("chinese")
            val expected = parser.kotlinListings(rows, languages, descriptor.baseUrl)
            assertEquals("Demo ① 第１２卷 Ⅲ", expected.single().title)
            assertEquals(1024, expected.single().pageCount)
            assertEquals("chinese", expected.single().language)
            val native = parser.nativeListings(doc.outerHtml(), languages, descriptor.baseUrl)
            if (RustParsers.available) assertEquals(expected, native) else assertNull(native)
        }
    }

    @Test
    fun copyAndHotRankingsKeepTheFirstAuthorAndLockLabels() {
        val input = Json.parseToJsonElement(
            """
            [{"sort":2,"sort_last":6,"is_lock":true,"comic":{"name":"Example","path_word":"word",
            "popular":7800000000,"author":[{},{"name":"A"}],
            "theme":[{"path_word":"tag","name":"One"}],"males":[{"path_word":"tag","name":"Other"}]}},
            {"name":"Not a book"},{"name":"Book","path_word":"second"}]
            """.trimIndent(),
        ).jsonArray
        for (siteId in listOf(SiteId.MANGACOPY, SiteId.RELAMANHUA)) {
            val base = "https://example.invalid"
            val expected = input.mapNotNull { CopyHotParsers.parseComicSummary(it as JsonObject, siteId, base) }
            assertEquals(2, expected.size)
            assertEquals("↑ 4 位", expected.first().extra["badge"])
            val native = CopyHotParsers.nativeSummaries(input, siteId, base)
            if (RustParsers.available) assertEquals(expected, native) else assertNull(native)
            val prefix = if (siteId == SiteId.MANGACOPY) "/comic" else RelamanhuaSitePlugin.WEB_COMIC_PREFIX
            val expectedFeed = input.mapNotNull { CopyHotParsers.parseComicSummary(it as JsonObject, siteId, base, prefix) }
            val feed = CopyHotParsers.nativeFeed("""{"code":200,"results":{"list":$input,"offset":30,"total":125}}""", base, siteId)
            if (RustParsers.available) assertEquals(CopyFeedRows(expectedFeed, input.size, 125, 30), feed)
            else assertNull(feed)
        }
    }

    @Test
    fun copyChapterOffsetCountsDuplicateRowsAndPreservesFirstLock() {
        val rows = Json.parseToJsonElement(
            """[{"uuid":"one","is_lock":true},{"uuid":"one","name":"later"},{"uuid":"two"}]""",
        ).jsonArray
        val native = nativeChapterPage(rows, "default", "Main", 7, 20, null)
        if (RustParsers.available) {
            val page = requireNotNull(native)
            assertEquals(10, page.nextOffset)
            assertEquals(20, page.total)
            assertEquals(false, page.complete)
            assertEquals(listOf("one", "two"), page.entries.map { it.name })
            assertTrue(page.entries.first().locked)
        } else {
            assertNull(native)
        }
    }
}
