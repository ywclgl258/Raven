package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.ResolvedLink
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouvideoCatalogTest {
    private val base = RouvideoSitePlugin.BASE_URL
    private val id = "abcdefghij1234567890"
    private val video = """@R[3]={id:"$id",vid:null,name:"Trip ] } \"spring\"",tags:@R[4]=["a"],duration:81.39,viewCount:42,coverImageUrl:"/cover.jpg"}"""

    private fun page(data: String) = Jsoup.parse(
        """<script>@_TSR.router=(@R[0]={l:@R[1]={$data}})</script>""".replace('@', '$'), "$base/v",
    )

    @Test
    fun tagPathsRoundTripFromDirectoryToPagedFeed() {
        val parser = RouvideoDirectorySource(FakeHttpClientAdapter(), 0)
        val html = """
            <a href="/t/%E7%8C%AB%2Bdog?order=recent">Cat</a>
            <a href="/t/%E7%8C%AB+dog">Duplicate</a>
            <a href="/t/%2Fother">Not a tag</a>
        """.trimIndent()
        val expected = parser.parseCatalog(html)
        if (RustParsers.available) assertEquals(expected, checkNotNull(parser.nativeCatalog(html)))
        val tag = expected.first.single()
        assertEquals("猫+dog", tag.id)
        assertEquals("$base/t/%E7%8C%AB%2Bdog", tag.url)
        val link = RouvideoLinkResolver().resolve("${tag.url}?page=3") as ResolvedLink.Feed
        assertEquals("${tag.url}?page=3", RouvideoRoutes.resolveFeedUrl(link.request))
    }

    @Test
    fun nativeDirectoryPreservesTagPrecedenceCountsAndSeriesValidation() {
        val parser = RouvideoDirectorySource(FakeHttpClientAdapter(), 0)
        val html = """
            <a href="/v?tag=unrelated">Skip</a>
            <a href="/series?tag=cat+one&amp;order=recent">Cat <span>2.5K</span></a>
            <a href="/series?tag=cat%20one">Duplicate</a>
            <a href="/s/$id"><img src="data:image/png,abc" data-src="/p.jpg"><h3>Story</h3><span>8</span></a>
            <a href="$base/s/$id">Duplicate</a>
            <a href="https://otherrou.video/s/ABCDEFGHIJKLMNOP">Foreign</a>
        """.trimIndent()
        for (source in listOf(html, """<a href="/v?tag=%E7%8C%AB">Cat</a>""")) {
            val expected = parser.parseCatalog(source)
            val actual = parser.nativeCatalog(source)
            assertEquals(1, expected.first.size)
            if (RustParsers.available) assertEquals(expected, checkNotNull(actual)) else assertEquals(null, actual)
        }
    }

    @Test
    fun nativeFeedReadsLoaderDataWithoutDomCards() {
        val doc = page("latestVideos:@R[2]=[$video,$video],totalPage:123,ads:@R[5]=[$video]")
        val expected = RouvideoSitePlugin.parseCards(doc)
        val actual = RouvideoParser.browse(doc.html(), doc.location())
        if (RustParsers.available) {
            assertEquals(expected, checkNotNull(actual).items)
            assertEquals(123, actual.pages)
            assertTrue(checkNotNull(RouvideoParser.browse(page("videos:@R[2]=[]").html(), base)).items.isEmpty())
        } else {
            assertEquals(null, actual)
        }
        assertEquals(null, RouvideoParser.browse(page("videos:@R[2]=[broken").html(), base))
    }

    @Test
    fun readsLatestVideosWithoutAdsOrDuplicates() {
        val doc = page("latestVideos:@R[2]=[$video,$video],ads:@R[5]=[$video]")
        assertTrue(RouvideoRoutes.recognizesPage(doc.html()))
        val item = RouvideoSitePlugin.parseCards(doc).single()
        assertEquals("$base/v/$id", item.url)
        assertEquals("Trip ] } \"spring\"", item.title)
        assertEquals(81, item.durationSeconds)
        assertEquals(42L, item.views)
        assertEquals("$base/cover.jpg", item.coverUrl)
    }

    @Test
    fun separatesEmptyPagesFromMalformedDataAndReadsPagination() {
        val doc = page("videos:@R[2]=[$video],pageNum:2,totalPage:123")
        assertEquals(id, RouvideoSitePlugin.parseCards(doc).single().id)
        assertEquals(123, RouvideoRoutes.totalPages(doc, 2))
        assertTrue(RouvideoRoutes.looksEmpty(page("videos:@R[2]=[]")))
        assertFalse(RouvideoRoutes.looksEmpty(page("videos:@R[2]=[broken")))
        assertTrue(RouvideoSitePlugin.parseCards(page("videos:@R[2]=[" + video.replace(id, "../invalid") + "]")).isEmpty())
    }

    @Test
    fun matchesOnlyTheRequestedDetailAndReadsItsLocalizedTitle() {
        val doc = page("video:" + video.dropLast(1) + """,nameZh:"旅行笔记"}""")
        assertEquals("旅行笔记", RouvideoCatalog.detail(doc, base, id)?.title)
        assertEquals(null, RouvideoCatalog.detail(doc, base, "another"))
    }
}
