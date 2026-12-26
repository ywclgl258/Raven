package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryContinuityTest {
    private val http = FakeHttpClientAdapter()

    @Test
    fun popularShelfHasItsOwnRequestAndNumberedSearchKeepsItsOwnPath() = runTest {
        val plugin = FourKhdSitePlugin(http)
        val base = plugin.descriptor.baseUrl
        fun card(slug: String) = """<li class="wp-block-post"><h2 class="wp-block-post-title">
            <a href="/content/04/$slug.html">$slug</a></h2><img src="https://pic.4khd.com/$slug.jpg"></li>"""
        http.stubHtml("$base/", card("latest"))
        http.stubHtml("$base/pages/popular", card("popular"))
        http.stubHtml("$base/pages/popular?query-3-page=2", card("next"))
        http.stubHtml("$base/search/rain/page/2", card("match"))
        val home = plugin.feedSource.loadHome()
        val shelf = home.sections.single { it.id == "popular" }
        assertEquals("popular", shelf.items.single().id)
        assertEquals("latest", home.primaryFeedPage?.items?.single()?.id)
        val next = plugin.feedSource.loadFeed(requireNotNull(shelf.seeAllRequest).copy(page = 2))
        assertEquals("next", next.items.single().id)
        val query = plugin.searchSource.search(FeedRequest(plugin.id, query = "rain", page = 2))
        assertEquals("match", query.items.single().id)
        http.stubHtml("$base/pages/popular", "", code = 404)
        assertEquals("latest", plugin.feedSource.loadHome().sections.single().id)
    }

    @Test
    fun regionalAlbumsKeepDistinctHostsAndTagsDeclareTheirGlobalScope() = runTest {
        val plugin = EveriaSitePlugin(http)
        val base = plugin.descriptor.baseUrl
        for (source in listOf("first", "second")) {
            val url = "$base/2026/11/05/$source/"
            fun page(n: Int) = """<title>$source</title><div class="entry-content"><figure>
                <img src="https://$source.example/albums/$n.webp"></figure></div>
                <div class="page-links"><a class="post-page-numbers" href="${url}2/">2</a></div>"""
            http.stubHtml(url, page(1))
            http.stubHtml("${url}2/", page(2))
            val gallery = plugin.gallerySource.loadGalleryDetail(url)
            assertEquals(listOf(1, 2).map { "https://$source.example/albums/$it.webp" }, gallery.pages.map { it.imageUrl })
            assertEquals("全站标签", gallery.item.extra["tagScope"])
        }
        assertTrue(http.recordedRequests.all { it.url.startsWith(base) && !it.allowCookies })
    }

    @Test
    fun lightboxSourceIsExplicitAndFallbackThumbnailStaysAPreview() = runTest {
        val plugin = FourKupSitePlugin(http)
        val url = "https://4kup.net/preview/"
        val cdn = "https://blogger.googleusercontent.com/img/a"
        http.stubHtml(url, """<title>Example</title><div id="gallery"><a class="thumb-photo" href="$cdn/full.webp">
            <img src="$cdn/thumbnail.webp"></a><img src="$cdn/preview.webp"></div>""")
        val detail = plugin.gallerySource.loadGalleryDetail(url)
        assertEquals(listOf("$cdn/full.webp", "$cdn/preview.webp"), detail.pages.map { it.imageUrl })
        assertEquals("$cdn/full.webp", detail.pages.first().originalImageUrl)
        assertEquals(null, detail.pages.last().originalImageUrl)
        assertTrue(detail.item.extra.getValue("galleryStatus").contains("1 张仅预览"))
        assertEquals(setOf("风格", "地区"), plugin.descriptor.sections.drop(1).filterNot { it.isDirectory }.map { it.groupTitle }.toSet())
    }

    @Test
    fun sameQueryDistinguishesDirectoryAndWorksAndSameNameCharactersKeepTheirIds() = runTest {
        val plugin = GalleryEpicSitePlugin(http)
        val base = plugin.descriptor.baseUrl
        http.stubHtml("$base/en/cosers/1?coserName=12", """<a href="/en/coser/12/1"><h3>12</h3></a>""")
        fun card(id: Int) = """<a href="/en/cosplay/$id"><img src="https://static.galleryepic.xyz/image/$id">
            <div><h3>12</h3><p>Series</p></div></a>"""
        http.stubHtml("$base/en/coser/12/1", card(31))
        http.stubHtml("$base/en/character/12", card(32))
        val ids = listOf(SearchScope.ALL, SearchScope.AUTHOR, SearchScope.CHARACTER).map {
            plugin.searchSource.search(FeedRequest(plugin.id, query = "12", scope = it)).items.single().id
        }
        assertEquals(listOf("12", "31", "32"), ids)
        http.stubHtml("$base/en/parody/512", """<a href="/en/character/12"><p>River</p></a>
            <a href="/en/character/13"><p>River</p></a><a href="/en/character/12/"><p>River</p></a>""")
        val entries = plugin.directorySource.loadDirectory("series:512")
        assertEquals(listOf("12", "13"), entries.map { it.id })
        listOf("parodies", "series:512", "parody:512").forEach { assertTrue(plugin.directorySource.loadedOnly(it)) }
        listOf("cosers", "characters", "characters:3").forEach { assertFalse(plugin.directorySource.loadedOnly(it)) }
        val requests = http.recordedRequests.size
        assertTrue(plugin.directorySource.loadDirectory("series:512", page = 2).isEmpty())
        assertEquals(requests, http.recordedRequests.size)
        assertEquals(4, http.recordedRequests.size)
    }

    @Test
    fun challengeAndMissingContentPageAreDistinctAndCanRetryTheSamePost() = runTest {
        val plugin = FoamGirlSitePlugin(http)
        val base = plugin.descriptor.baseUrl
        val url = "$base/123.html"
        fun page(n: Int) = """<h1>Photo</h1><div id="image_div">
            <a class="imageclick-imgbox" href="https://cdn.foamgirl.net/wp-content/uploads/$n.jpg"></a></div>"""
        val pager = """<div class="nav-links page_imges"><a class="page-numbers" href="/123_2.html">2</a></div>"""
        http.stubHtml(url, page(1))
        val source = plugin.gallerySource
        assertTrue(source.loadGalleryDetail(url).item.extra.getValue("galleryStatus").contains("仅预览"))
        http.stubHtml(url, page(1) + pager)
        val missing = suspendRunCatching { source.loadGalleryDetail(url) }.exceptionOrNull()
        assertTrue(missing?.message.orEmpty().contains("未加载完整"))
        http.stubHtml("$base/123_2.html", "", code = 403, headers = mapOf("cf-mitigated" to listOf("challenge")))
        val blocked = suspendRunCatching { source.loadGalleryDetail(url) }.exceptionOrNull()
        assertTrue(blocked is SiteException.Forbidden && blocked.isChallenge)
        http.stubHtml("$base/123_2.html", page(2))
        assertEquals(2, source.loadGalleryDetail(url).pages.size)
        assertFalse(http.recordedRequests.any { it.url.substringAfter(base).startsWith("/page/") })
    }
}
