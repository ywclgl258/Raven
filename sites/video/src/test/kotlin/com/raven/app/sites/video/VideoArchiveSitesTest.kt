package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoArchiveSitesTest {
    private val http = FakeHttpClientAdapter()
    private val guru = JavGuruSitePlugin(http)
    private val xasiat = XasiatSitePlugin(http)
    private val guruUrl = "https://jav.guru/42/sample/"
    private val xasiatUrl = "https://www.xasiat.com/videos/18/sample/"
    private val guruHtml = """
        <article><div class="grid1"><a href="/42/sample/"><img data-src="//img.jav.guru/a.jpg" src="/blank.jpg"></a>
        <h2><a href="/42/sample/">Rain &amp; Clouds</a></h2></div></article>
        <article><a href="https://other.test/42/spam/">Ignore</a></article>
        <a href="/page/3/">3</a>
    """
    private val xasiatHtml = """
        <div class="list-videos"><div class="item">
          <a href="/videos/18/sample/"><img data-original="//pic.xascdn.li/thumb.jpg" alt="Clip"><span class="duration">03:02</span></a>
        </div></div><a href="/latest-updates/2/">2</a><a href="/top-rated/5/">5</a>
    """

    @Test
    fun detailKeepsOnlyOtherWorksFromTheSameArchive() = runTest {
        val nextGuru = guruHtml.replace("/42/", "/43/")
        http.onGet(guruUrl, body = """
            <article><h1>Current</h1><a href="/66/extra/">Extra</a></article>
            $guruHtml$nextGuru$nextGuru
        """)
        val guruDetail = requireNotNull(guru.videoSource).loadVideoDetail(guruUrl)
        assertEquals("43", guruDetail.related.single().id)
        assertEquals(guruUrl, guruDetail.externalPlayers.single().url)

        val nextVideo = xasiatHtml.replace("/18/", "/19/")
        http.onGet(xasiatUrl, body = "<h1>Current</h1>$xasiatHtml$nextVideo$nextVideo")
        val xasiatDetail = requireNotNull(xasiat.videoSource).loadVideoDetail(xasiatUrl)
        assertEquals("19", xasiatDetail.related.single().id)
        assertEquals(182, xasiatDetail.related.single().durationSeconds)
    }

    @Test
    fun guruAvHomeDeduplicatesNestedCardsAndFollowsWordPressPagination() = runTest {
        assertTrue(guru.id in SiteId.AV_SITES)
        http.onGet("https://jav.guru/", body = guruHtml)
        val feed = requireNotNull(guru.feedSource).loadHome()
        val page = requireNotNull(feed.primaryFeedPage)
        val item = page.items.single()
        assertEquals("42", item.id)
        assertEquals("Rain & Clouds", item.title)
        assertEquals("https://img.jav.guru/a.jpg", item.coverUrl)
        assertEquals(guruUrl, item.url)
        assertEquals(2, page.nextPage)
        assertEquals(3, page.totalPages)
    }

    @Test
    fun guruUsesOfficialCardAndDetailImagesButKeepsTheCdnOutsideRequestHosts() = runTest {
        val cover = "https://cdn.javguru.cc/cover.jpg"
        http.onGet("https://jav.guru/", body = """
            <div class="inside-article"><div class="imgg"><a href="$guruUrl"><img src="$cover"></a></div>
            <div class="grid1"><h2><a href="$guruUrl">Sample</a></h2></div></div>
        """)
        http.onGet(guruUrl, body = """<h1>Sample</h1><div class="large-screenimg"><img src="$cover"></div>""")
        assertEquals(cover, requireNotNull(guru.feedSource).loadHome().heroItems.single().coverUrl)
        assertEquals(cover, requireNotNull(guru.videoSource).loadVideoDetail(guruUrl).item.coverUrl)
        assertFalse(guru.descriptor.matchesRequestHost("cdn.javguru.cc"))
        assertFalse(guru.descriptor.matchesMediaHost("cdn.javguru.cc.untrusted.test"))
    }

    @Test
    fun guruSearchUsesEncodedQueryAndKeepsSearchPagingSeparate() = runTest {
        val url = "https://jav.guru/page/2/?s=a+%26+b"
        val search = requireNotNull(guru.searchSource)
        http.onGet(url, body = guruHtml + """<a href="/page/4/?s=a+%26+b">4</a>""")
        val request = FeedRequest(guru.id, query = "a & b", page = 2)
        assertEquals(4, search.search(request).totalPages)
        assertEquals(url, guru.linkResolver?.canonicalize(url))
        assertTrue(search.search(request.copy(query = " ")).items.isEmpty())
        assertEquals(1, http.requests.size)
    }

    @Test
    fun guruUsesSitePlayerWhenThereIsNoDirectSource() = runTest {
        http.onGet(guruUrl, body = """
            <h1>Sample</h1><meta property="og:image" content="/cover.jpg">
            <iframe src="https://ads.test/frame"></iframe><video src="https://other.test/clip.mp4"></video>
        """)
        val detail = requireNotNull(guru.videoSource).loadVideoDetail("$guruUrl?tracking=1")
        assertEquals("https://jav.guru/cover.jpg", detail.item.coverUrl)
        assertTrue(detail.streams.isEmpty())
        assertEquals(guruUrl, detail.externalPlayers.single().url)
        assertFalse(http.requests.single().allowCache)
    }

    @Test
    fun guruKeepsRecognizedPlayerButtonsOnTheirVerifiedOriginalWorkPage() = runTest {
        val source = requireNotNull(guru.videoSource)
        http.onGet(guruUrl, body = """
            <h1>Sample</h1>
            <a class="wp-btn-iframe__shortcode" href="javascript:;" data-localize="fixture">STREAM SB</a>
            <a class="wp-btn-iframe__shortcode" href="javascript:;" data-localize="another">STREAM VO</a>
            <a href="https://download.example/file">Rapidgator</a>
            <iframe src="https://ads.example/frame"></iframe>
        """)
        val result = source.loadVideoDetail("$guruUrl?tracking=1")
        assertEquals(emptyList<String>(), result.streams.map { it.url })
        assertEquals("原站选源 · SB、VO", result.externalPlayers.single().label)
        assertEquals("JAV.GURU", result.externalPlayers.single().provider)
        assertEquals(guruUrl, result.externalPlayers.single().url)
        assertEquals(listOf(guruUrl), http.requests.map { it.url })

        http.onGet(guruUrl, body = """<h1>Sample</h1><a href="/ad">STREAM SB</a>""")
        val missing = source.loadVideoDetail(guruUrl)
        assertEquals("打开原网页", missing.externalPlayers.single().label)
        assertTrue(missing.streams.isEmpty())
    }

    @Test
    fun guruUsesOnlyAWorkBoundNativeVideoObjectAndNeverAnImageOrAdFrame() = runTest {
        val source = requireNotNull(guru.videoSource)
        val stream = "https://cdn.javguru.cc/public/sample.m3u8?token=fixture"
        fun page(work: String, content: String) = """
            <h1>Sample</h1><iframe width="300" height="250" src="https://ad.test/frame"></iframe>
            <script type="application/ld+json">
                {"@graph":[{"@type":"ImageObject","contentUrl":"https://jav.guru/poster.png"},
                    {"@type":"VideoObject","name":"Sample","url":"$work","contentUrl":"$content"}]}
            </script>
        """
        http.onGet(guruUrl, body = page(guruUrl, stream))
        assertEquals(stream, source.loadVideoDetail(guruUrl).streams.single().url)
        for ((work, content) in listOf(guruUrl to "https://jav.guru/poster.png", "https://jav.guru/43/other/" to stream)) {
            http.onGet(guruUrl, body = page(work, content))
            val detail = source.loadVideoDetail(guruUrl)
            assertTrue(detail.streams.isEmpty())
            assertEquals(guruUrl, detail.externalPlayers.single().url)
        }
    }

    @Test
    fun guruUsesTypedNativeVideoWithoutTrustingOtherOrigins() = runTest {
        val stream = "https://cdn.javguru.cc/public/stream?token=fixture"
        http.onGet(guruUrl, body = """
            <h1>Sample</h1><video>
                <source src="https://cdn.javguru.cc.untrusted.test/public/stream" type="video/mp4">
                <source src="/watch/unknown">
                <source src="$stream" type="video/mp4">
            </video>
        """)
        val detail = requireNotNull(guru.videoSource).loadVideoDetail(guruUrl)
        assertEquals(stream, detail.streams.single().url)
        assertEquals("video/mp4", detail.streams.single().mimeTypeHint)
        assertTrue(detail.externalPlayers.isEmpty())
    }

    @Test
    fun xasiatPreservesRankingNamesAndRejectsUnrecognizedSearchPages() = runTest {
        val feed = requireNotNull(xasiat.feedSource)
        for ((section, title) in mapOf("most-popular" to "热门", "top-rated" to "高分")) {
            http.onGet("https://www.xasiat.com/$section/", body = xasiatHtml)
            assertEquals(title, feed.loadFeed(FeedRequest(xasiat.id, section)).title)
        }
        val search = requireNotNull(xasiat.searchSource)
        val request = FeedRequest(xasiat.id, query = "cloud")
        val url = "https://www.xasiat.com/search/cloud/"
        http.onGet(url, body = "<div class='no-results'>No results found</div>")
        assertTrue(search.search(request).items.isEmpty())
        http.onGet(url, body = "<div>Unexpected markup</div>")
        assertTrue(runCatching { search.search(request) }.exceptionOrNull() is SiteException.ParseError)
        http.onGet(url, body = "<h1>Just a moment...</h1>")
        val error = runCatching { search.search(request) }.exceptionOrNull()
        assertTrue(error is SiteException.Forbidden && error.isChallenge)
    }

    @Test
    fun xasiatHomeAndRankingsDoNotSharePagination() = runTest {
        assertFalse(xasiat.id in SiteId.AV_SITES)
        val source = requireNotNull(xasiat.feedSource)
        http.onGet("https://www.xasiat.com/latest-updates/", body = xasiatHtml)
        http.onGet("https://www.xasiat.com/top-rated/2/", body = xasiatHtml)
        val page = requireNotNull(source.loadHome().primaryFeedPage)
        val item = page.items.single()
        assertEquals(MediaKind.VIDEO, item.kind)
        assertEquals("Clip", item.title)
        assertEquals("https://pic.xascdn.li/thumb.jpg", item.coverUrl)
        assertFalse(xasiat.descriptor.matchesRequestHost("pic.xascdn.li"))
        assertFalse(xasiat.descriptor.matchesMediaHost("sibling.xascdn.li"))
        assertEquals(182, item.durationSeconds)
        assertEquals(xasiatUrl, item.url)
        assertEquals(2, page.totalPages)
        assertEquals(5, source.loadFeed(FeedRequest(xasiat.id, "top-rated", page = 2)).totalPages)
    }

    @Test
    fun xasiatSearchAndRootResolveToSafeFeedUrls() = runTest {
        val resolver = requireNotNull(xasiat.linkResolver)
        val url = "https://www.xasiat.com/search/a%20b/3/"
        assertEquals("https://www.xasiat.com/latest-updates/", resolver.canonicalize("https://xasiat.com/"))
        assertEquals(url, resolver.canonicalize(url))
        val request = (resolver.resolve(url) as ResolvedLink.Feed).request
        assertEquals("a b", request.query)
        http.onGet(url, body = xasiatHtml)
        assertFalse(requireNotNull(xasiat.searchSource).search(request).hasMore)
        assertNull(resolver.resolve("https://xasiat.com/top-rated/2/nested"))
        assertNull(resolver.resolve("https://xasiat.com/videos/a/slug/"))
        assertNull(resolver.resolve("https://xasiat.com/videos/1/test/promo/"))
    }

    @Test
    fun directPlaybackKeepsSignedQueryAndRejectsUnrelatedScripts() = runTest {
        http.onGet(xasiatUrl, body = """
            <script type="application/ld+json">{"@type":"VideoObject","name":"Sample","duration":"PT3M"}</script>
            <video poster="/poster.jpg"><source src="/clip.mp4"><source src="/ad.html"></video>
            <script>var config = {video_url: "https:\/\/cdn.xasiat.com\/clip.m3u8?abc=2"};</script>
            <script>var variants = {video_alt_url: "https://www.xasiat.com/hd.mp4/?token=test", video_alt_url_text: "1080p"};</script>
            <script>var ad = {video_url:"https://unrelated.test/ad.mp4"};</script>
        """)
        val detail = requireNotNull(xasiat.videoSource).loadVideoDetail(xasiatUrl)
        assertEquals("Sample", detail.item.title)
        assertEquals(180, detail.item.durationSeconds)
        assertEquals("https://www.xasiat.com/poster.jpg", detail.item.coverUrl)
        assertEquals(3, detail.streams.size)
        assertEquals("https://www.xasiat.com/hd.mp4/?token=test", detail.streams.first().url)
        assertEquals("1080p", detail.streams.first().label)
        assertEquals("https://cdn.xasiat.com/clip.m3u8?abc=2", detail.streams.single { it.isHls }.url)
        assertTrue(detail.externalPlayers.isEmpty())
    }

    @Test
    fun foreignUrlsInvalidSectionsAndCrossWorkRedirectsCannotBecomeDetails() = runTest {
        val source = requireNotNull(guru.videoSource)
        val resolver = requireNotNull(guru.linkResolver)
        listOf(
            "http://jav.guru", "https://evil.test@jav.guru/42/", "https://jav.guru:444/42/",
            "https://jav.guru/../42/", "https://img.jav.guru/42/", "https://jav.guru/42/foo/bar/",
        ).forEach { assertFalse(it, resolver.canHandle(it)) }
        assertTrue(runCatching { source.loadVideoDetail(xasiatUrl) }.exceptionOrNull() is SiteException.Unsupported)
        val invalid = FeedRequest(guru.id, section = "unknown")
        assertTrue(runCatching { guru.feedSource?.loadFeed(invalid) }.exceptionOrNull() is SiteException.Unsupported)
        assertTrue(http.requests.isEmpty())
        http.onGet(guruUrl, body = "<h1>Different</h1>", finalUrl = "https://jav.guru/43/different/")
        assertTrue(runCatching { source.loadVideoDetail(guruUrl) }.exceptionOrNull() is SiteException.ParseError)
    }

    @Test
    fun challengeAndMissingContentRemainActionableErrors() = runTest {
        http.onGet("https://jav.guru/", code = 403, body = "Not available in your region.")
        val region = runCatching { guru.feedSource?.loadHome() }.exceptionOrNull()
        assertTrue(region is SiteException.RegionRestricted && !region.isChallenge)
        val source = requireNotNull(xasiat.videoSource)
        http.onGet(xasiatUrl, body = "<h1>Just a moment...</h1>")
        val blocked = runCatching { source.loadVideoDetail(xasiatUrl) }.exceptionOrNull() as SiteException.Forbidden
        assertTrue(blocked.isChallenge)
        http.onGet(xasiatUrl, body = "<html></html>")
        assertTrue(runCatching { source.loadVideoDetail(xasiatUrl) }.exceptionOrNull() is SiteException.ParseError)
    }
}
