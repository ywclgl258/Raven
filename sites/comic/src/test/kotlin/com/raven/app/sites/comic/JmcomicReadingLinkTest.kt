package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class JmcomicReadingLinkTest {
    private val plugin = JmcomicSitePlugin(FakeHttpClientAdapter())

    private fun album(href: String, aid: String = "123", other: String = "") = plugin.parseAlbum(
        Jsoup.parse(
            """
            <h1 id="book-name">Sample</h1>
            <div class="read-block"><div class="reading dropdown-toggle" data-aid="$aid"></div></div>
            <div class="timeline-ft"><a href="/photo/123"></a></div>
            <div class="thumb-overlay"><a href="$href"></a></div>
            $other
            """.trimIndent(),
            "https://jmcomic-zzz.one/album/123",
        ),
        "123",
    )

    @Test
    fun wholeAlbumPreservesCommentsChapterOrderAndRecommendations() = runTest {
        val http = FakeHttpClientAdapter()
        val site = JmcomicSitePlugin(http)
        val url = "${site.descriptor.baseUrl}/album/500001"
        val blocks = """
            <span data-type="tags"><a>#One</a><a>ONE</a></span>
            <span data-type="author"><a>Alice</a></span><span data-type="actor"><a>#B</a></span>
            <span itemprop="dateModified">2024-02-29</span><span id="albim_likes_500001">3.5K</span>
            <div id="comment-block"><div class="timeline-item"></div>
              <div class="timeline-item"><div class="timeline-content">One <b>two</b></div></div></div>
            <div id="related-block"><div class="list-col"><div class="thumb-overlay">
              <a href="/album/500099"><img data-original="https://cdn-msp.18comic.ink/media/albums/500099.jpg"></a>
            </div><span class="video-title">Related</span></div></div>
        """
        val body = jmAlbumHtml().replace("</body>", "$blocks</body>")
        val page = JmPublicPage(body, url)
        val expected = site.parseAlbum(page.document(), "500001")
        assertEquals("jm-c-2", expected.comments.single().id)
        assertEquals(listOf("500010", "500011"), expected.episodes.map { it.id })
        assertEquals("500099", expected.related.single().id)
        assertEquals("One", expected.tags.single().label)
        assertEquals(3500L, expected.item.likes)
        assertEquals(expected, site.parseAlbum(page, "500001"))
        if (RustParsers.available) assertEquals(expected, site.htmlParser.nativeAlbum(page, "500001"))
        http.onUrlText(url, body)
        assertEquals(site.buildChapterFeed(expected).items, site.seriesSource.loadChapters("500001"))
    }

    @Test
    fun nativeMenuRequiresMatchingAlbumAndRejectsForeignTargets() {
        val location = "${plugin.descriptor.baseUrl}/album/123"
        val body = """<h1 id="book-name">Title</h1>
            <div class="read-block"><div class="reading" data-aid="123"></div></div>
            <div class="thumb-overlay"><a href="/photo/123"></a></div>"""
        val valid = JmPublicPage(body, location)
        if (RustParsers.available) assertEquals("123", plugin.htmlParser.nativeAlbum(valid, "123")?.readingId)
        listOf(
            body.replace("/photo/123", "https://other.invalid/photo/123"),
            body.replace("data-aid=\"123\"", "data-aid=\"456\""),
        ).forEach {
            val page = JmPublicPage(it, location)
            assertNull(plugin.htmlParser.nativeAlbum(page, "123"))
            assertThrows(SiteException.ParseError::class.java) { plugin.parseAlbum(page, "123") }
        }
        val unknown = JmPublicPage("<h1>Verify</h1>", location)
        assertNull(plugin.htmlParser.nativeAlbum(unknown, "123"))
        assertThrows(SiteException.Network::class.java) { plugin.parseAlbum(unknown, "123") }
    }

    @Test
    fun readingMenuUsesMatchingCoverLinkOnlyWhenThereIsNoExplicitChapter() {
        assertEquals("123", album("/photo/123/").readingId)
        assertEquals("321", album("/photo/123/", other = """<a class="reading" href="/photo/321"></a>""").readingId)
    }

    @Test
    fun loginRedirectStopsBeforeFollowingTheLinkOrTryingOtherMirrors() = runTest {
        val photo = "https://jmcomic-zzz.one/photo/123"
        val http = FakeHttpClientAdapter().apply {
            onUrlText(photo, "", code = 301, headers = mapOf("Location" to listOf("/login")))
        }
        val source = JmcomicSitePlugin(http).gallerySource
        val failure = runCatching { source.loadGalleryDetail(photo) }.exceptionOrNull()
        assertEquals(SiteException.AuthRequired::class.java, failure?.javaClass)
        assertEquals(listOf(photo), http.recordedRequests.map { it.url }.dropWhile { it.endsWith("/albums?o=mr") })
    }

    @Test
    fun timelineForeignHostUnrelatedCoverAndWrongMenuDoNotEstablishAChapter() {
        listOf("/photo/888", "https://foreign.invalid/photo/123", "/album/123").forEach {
            assertThrows(SiteException.ParseError::class.java) { album(it) }
        }
        assertThrows(SiteException.ParseError::class.java) { album("/photo/123", aid = "888") }
    }
}
