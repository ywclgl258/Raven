package com.raven.app.sites.video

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
