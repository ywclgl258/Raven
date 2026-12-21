package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuazimanhuaChapterTest {
    @Test
    fun chapterUsesReaderImagesInDomOrderOutsideLegacyCdnPath() = runTest {
        val second = "https://img.guazicdn.com//dm5/chapter/2.webp"
        val oldOutsideReader = "https://img.guazicdn.com/th/comics/chapters/other/0.webp"
        val source = source(
            """
              <img src="$oldOutsideReader">
              <div class="comic-page-stream">
                <img class="reading-image is-active" data-src="$FIRST" src="/placeholder.gif">
                <img class="reading-image" src="//img.guazicdn.com//dm5/chapter/2.webp">
                <img class="reading-image" src="$FIRST">
                <img class="reading-image" src="https://example.invalid/page.webp">
                <img class="reading-image" src="https://user@img.guazicdn.com/page.webp">
                <img class="reading-image" src="https://img.guazicdn.com:8443/page.webp">
              </div>
            """.trimIndent(),
        )

        val detail = source.loadGalleryDetail(CHAPTER)

        assertEquals(2, detail.pageCount)
        assertEquals(listOf(FIRST, second), detail.pages.map { it.imageUrl })
        assertEquals(second, source.loadGalleryPage(detail, 2, forceReload = true).imageUrl)
        assertEquals(second, source.resolvePageImage("$CHAPTER#2", preferOriginal = false).imageUrl)
    }

    @Test
    fun emptyChapterSurfacesParseErrorInsteadOfOnePhantomPage() = runTest {
        val source = source("""
            <div class="comic-page-stream">
              <img class="reading-image" src="https://example.invalid/page.webp">
            </div>
        """.trimIndent())

        val error = runCatching { source.loadGalleryDetail(CHAPTER) }.exceptionOrNull()
        val imageError = runCatching { source.resolvePageImage("$CHAPTER#1", preferOriginal = false) }.exceptionOrNull()

        assertTrue(error is SiteException.ParseError)
        assertTrue(imageError is SiteException.ParseError)
    }

    private fun source(html: String) = GuazimanhuaSitePlugin(
        FakeHttpClientAdapter().apply { onUrlText(CHAPTER, html) },
    ).gallerySource

    private companion object {
        const val CHAPTER = "https://www.guazimanhua.com/chapter.php?id=321"
        const val FIRST = "https://img.guazicdn.com//dm5/chapter/1.webp"
    }

    @Test
    fun conflictingStructuredAndVisibleChapterIdsCannotOverwriteTheFollowBaseline() = runTest {
        val plugin = mixedCatalog("322")
        val failure = runCatching { plugin.seriesSource.loadChapters("88") }.exceptionOrNull()
        assertTrue(failure is SiteException.TruncatedCatalog)
    }

    @Test
    fun repeatedChapterIdsKeepTheStructuredTitleAndTheVisibleRestriction() = runTest {
        val item = mixedCatalog("321").seriesSource.loadChapters("88").single()
        assertEquals("88:321", item.id)
        assertEquals("第一话", item.title)
        assertEquals("本章受限", item.extra["accessLabel"])
        assertEquals("true", item.extra["chapterRestricted"])
    }

    private fun mixedCatalog(domId: String) = GuazimanhuaSitePlugin(
        FakeHttpClientAdapter().apply {
            onUrlText(
                "https://www.guazimanhua.com/comic.php?id=88",
                """
                    <script type="application/ld+json">{"url":"/chapter.php?id=321","name":"第一话"}</script>
                    <a href="/chapter.php?id=$domId" class="locked">已锁定</a>
                """.trimIndent(),
            )
        },
    )

    @Test
    fun fullListingUsesMatchingPaginationAndTrustedImagesOnly() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = GuazimanhuaSitePlugin(http)
        val url = "${plugin.descriptor.baseUrl}/category.php?sort=update&page=1"
        val html = """
            <a href="https://example.invalid/comic.php?id=432">Untrusted</a>
            <li><a href="comic.php?id=88"><img data-src="//example.invalid/rejected.jpg"
              data-original="//img.guazicdn.com/88.jpg"></a>
            <h4>Title &amp; subtitle</h4><p class="meta">Writer · A · B · A</p>
            <span class="score">9.5</span><span class="genre">完结</span></li>
            <a href="?page=2&amp;sort=update">Next</a>
        """.trimIndent()
        http.onUrlText(url, html)
        val page = plugin.feedSource.loadFeed(FeedRequest(plugin.id, section = "latest"))
        val expected = GuaziParser(plugin.descriptor).parseComicCards(org.jsoup.Jsoup.parse(html, url))
        assertEquals(expected, page.items)
        assertEquals("88", page.items.single().id)
        assertEquals("https://img.guazicdn.com/88.jpg", page.items.single().coverUrl)
        assertEquals(2, page.nextPage)
    }

    @Test
    fun explicitEmptySearchSuppressesSidebarRecommendations() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = GuazimanhuaSitePlugin(http)
        http.onUrlText(
            "${plugin.descriptor.baseUrl}/category.php?keyword=test&sort=hits&page=1",
            """<p>暂<span>无数据</span></p><aside><a href="/comic.php?id=4">Sidebar</a></aside>""",
        )
        val page = plugin.feedSource.loadFeed(FeedRequest(plugin.id, query = "test"))
        assertTrue(page.items.isEmpty())
        assertEquals(null, page.nextPage)
    }

    @Test
    fun singleDimensionCategoryLinksRoundTripWithoutCombiningFilters() {
        val plugin = GuazimanhuaSitePlugin(FakeHttpClientAdapter())
        val routing = GuaziRouting(plugin.descriptor)
        for (filter in listOf("cid_9", "city_42", "aud_2", "end_1")) {
            val request = FeedRequest(plugin.id, section = filter, category = filter, page = 3, sort = FeedSort.POPULAR)
            val url = routing.resolveFeedUrl(request, request.page, "")
            assertEquals(request, (plugin.linkResolver.resolve(url) as? ResolvedLink.Feed)?.request)
        }
        for (query in listOf("city=42&is_end=1", "city=42&city=43", "keyword=test&audience=1")) {
            assertEquals(null, plugin.linkResolver.resolve("${plugin.descriptor.baseUrl}/category.php?$query"))
        }
    }
}
