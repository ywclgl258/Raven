package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HohojSitePluginTest {
    @Test
    fun lazyCoversUseOnlyApprovedImagesForFreshAndCachedCards() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = HohojSitePlugin(http)
        val cdn = "cdn-1.ggjav.com"
        val covers = listOf(
            """<img src="/icon.gif"><img data-src="//$cdn/first.webp" src="data:image/gif,x">""",
            """<img data-original="/second.webp">""",
            """<img data-src="https://other.invalid/x" src="//$cdn/third.jpg">""",
            """<img data-src="https://$cdn.evil.invalid/x" src="https://user@$cdn/y">""",
            """<img src="//$cdn/fifth.webp"><img data-src="https://other.invalid/icon.jpg">""",
            """<img data-src="" src="data:image/gif,x"><img src="/sixth.jpg">""",
            """<img data-original="https://other.invalid/icon.jpg"><img src="https://$cdn.evil.invalid/x">""",
        )
        val body = covers.mapIndexed { index, image ->
            """<div class="video-item"><a href="/video?id=${index + 1}">$image
                <span class="video-item-title">Clip $index</span></a></div>"""
        }.joinToString("")
        val expected = listOf(
            "https://$cdn/first.webp", "$SITE/second.webp", "https://$cdn/third.jpg", "",
            "https://$cdn/fifth.webp", "$SITE/sixth.jpg", "",
        )
        for (cached in listOf(false, true)) {
            http.onGetDynamic("$SITE/") {
                SiteHttpResponse(200, it.url, body = body.encodeToByteArray(), fromCache = cached)
            }
            val page = requireNotNull(plugin.feedSource.loadHome().primaryFeedPage)
            assertEquals(cached, page.fromCache)
            assertEquals(expected, page.items.map { it.coverUrl })
        }
        assertEquals(expected, HohojParser.parseCards(org.jsoup.Jsoup.parse(body)).map { it.coverUrl })
        assertTrue(plugin.descriptor.matchesMediaHost(cdn))
        assertFalse(plugin.descriptor.matchesMediaHost("$cdn.evil.invalid"))
        val request = SiteHttpRequest(url = expected.first(), siteId = plugin.id)
        assertTrue(plugin.authProvider.decorateRequestHeaders(request, cdn).keys.none {
            it.equals("Cookie", true) || it.equals("Authorization", true)
        })
    }

    @Test
    fun wrappedMainPlayerKeepsIdentityAndRejectsOtherFrames() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(DETAIL_URL, body = """
            <h1 class="hh-watch__title">Sample</h1>
            <div class="player-col">
                <div class="ad"><iframe class="player" src="/embed?id=202"></iframe></div>
                <div class="hh-player"><iframe class="player" src="/embed?id=101"></iframe></div>
            </div>
        """)
        http.onGet(EMBED_URL, body = """<video id="my-video" src="$STREAM_URL"></video>""")
        val detail = HohojSitePlugin(http).videoSource.loadVideoDetail(DETAIL_URL)
        assertEquals(STREAM_URL, detail.streams.single().url)
        assertEquals("Sample", detail.item.title)
    }

    @Test
    fun homeKeepsUniqueCanonicalCards() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(
            "$SITE/",
            body = """
                <div class="video-list">
                    $CARD
                    <div class="video-item"><a href="/video?id=101&amp;ref=home">
                        <div class="video-item-title">Duplicate</div>
                    </a></div>
                    <div class="video-item"><a href="https://example.test/video?id=303">
                        <div class="video-item-title">Off-site card</div>
                    </a></div>
                </div>
            """.trimIndent(),
        )
        val plugin = HohojSitePlugin(http)
        val home = plugin.feedSource.loadHome()
        val item = home.heroItems.single()

        assertEquals("Sample & Clip", item.title)
        assertEquals("101", item.id)
        assertEquals(DETAIL_URL, item.url)
        assertEquals("https://cdn-1.ggjav.com/samples/cover.jpg", item.coverUrl)
        assertEquals(listOf(item), home.sections.single().items)
        assertFalse(requireNotNull(home.primaryFeedPage).hasMore)
        assertEquals(listOf("$SITE/"), http.requests.map { it.url })
    }

    @Test
    fun typeAndOrderSurvivePaginationAndCanBeClearedIndependently() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = HohojSitePlugin(http)
        val combined = FeedRequest(plugin.id, section = "chinese", sort = FeedSort.NEWEST)
        val cases = listOf(
            combined.copy(page = 2) to "type=chinese&order=latest&p=2",
            combined.copy(sort = FeedSort.DEFAULT) to "type=chinese",
            combined.copy(section = "latest") to "order=latest",
        )
        assertEquals(listOf(FeedSort.DEFAULT, FeedSort.NEWEST), plugin.feedSource.supportedSorts(combined))
        for ((request, params) in cases) {
            val url = "$SITE/search?$params"
            http.onGet(url, body = CARD)
            assertEquals(request, (plugin.linkResolver.resolve(url) as ResolvedLink.Feed).request)
            assertEquals("101", plugin.feedSource.loadFeed(request).items.single().id)
        }
        assertEquals(cases.map { "$SITE/search?${it.second}" }, http.requests.map { it.url })
    }

    @Test
    fun typeListingPaginatesAndSearchEncodesLiteralSymbols() = runTest {
        val http = FakeHttpClientAdapter()
        val typeUrl = "$SITE/search?type=censored"
        http.onGet(
            typeUrl,
            body = """
                $CARD
                <ul class="pagination">
                    <li><a class="page-link" href="javascript:changePage(2)">2</a></li>
                    <li><a class="page-link" href="#" onclick="changePage(3);">3</a></li>
                </ul>
            """.trimIndent(),
        )
        http.onGet("$typeUrl&p=2", body = RELATED_CARD)
        http.onGet("$SITE/search?order=latest", body = CARD)
        http.onGet("$SITE/search?text=sample+%2B+%26+clip", body = "<div class='video-list'>找不到相關影片</div>")
        val plugin = HohojSitePlugin(http)
        val type = FeedRequest(SiteId.HOHOJ, section = "censored")
        val first = plugin.feedSource.loadFeed(type)
        assertEquals(2, first.nextPage)
        assertEquals(3, first.totalPages)
        assertEquals("日本有码", first.title)
        assertEquals("202", plugin.feedSource.loadFeed(type.copy(page = requireNotNull(first.nextPage))).items.single().id)
        assertEquals("101", plugin.feedSource.loadFeed(type.copy(section = "latest")).items.single().id)

        val search = plugin.searchSource.search(FeedRequest(SiteId.HOHOJ, query = "sample + & clip"))
        assertTrue(search.items.isEmpty())
        assertFalse(search.hasMore)
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.HOHOJ, query = "sample + & clip", page = 2)),
            plugin.linkResolver.resolve("$SITE/search?text=sample+%2B+%26+clip&p=2"),
        )
    }

    @Test
    fun newPagerAndModelIndexPreserveTheArchive() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = HohojSitePlugin(http)
        val pager = """
            <nav class="hh-pager">
                <a class="hh-pg hh-pg--next" href="javascript:changePage(2);">Next</a>
                <a class="hh-pg" href="javascript:changePage(42);">Last</a>
                <a class="hh-pg" href="javascript:changePage(77);other()">Skip</a>
            </nav>
        """
        http.onGet("$SITE/search?order=latest", body = CARD + pager)
        val page = plugin.feedSource.loadFeed(FeedRequest(plugin.id, section = "latest"))
        assertEquals(42, page.totalPages)
        assertEquals(2, page.nextPage)
        http.onGet("$SITE/all_models?p=2", body = """
            <a class="hh-person model" href="/model?id=42&amp;name=Sample+Actor">
                <img src="/pic.jpg"><div class="model-name">Sample Actor</div>
            </a>
            <a class="hh-person" href="https://other.invalid/model?id=7&amp;name=Skip"><div class="model-name">Skip</div></a>
        """)
        val entry = plugin.directorySource.loadDirectory("models", 2).single()
        assertEquals("$SITE/model?id=42&name=Sample+Actor", entry.url)
        val model = (plugin.linkResolver.resolve(entry.url) as ResolvedLink.Feed).request
        http.onGet("${entry.url}&p=2", body = RELATED_CARD)
        assertEquals("202", plugin.feedSource.loadFeed(model.copy(page = 2)).items.single().id)
    }

    @Test
    fun directoryPreservesBothCategoryParameters() = runTest {
        val http = FakeHttpClientAdapter()
        val categoryUrl = "$SITE/main_ctg?id=12&name=Samples+%2F+Extras"
        http.onGet(
            "$SITE/",
            body = """
                <a href="/main_ctg?id=12&amp;name=Samples+%2F+Extras">Samples / Extras</a>
                <a href="https://example.test/main_ctg?id=13&amp;name=Extras">Off-site category</a>
            """.trimIndent(),
        )
        http.onGet("$categoryUrl&p=2", body = CARD)
        val plugin = HohojSitePlugin(http)
        val section = plugin.directorySource.directorySections().single { it.id == "categories" }
        val entry = plugin.directorySource.loadDirectory(section.id, query = "extras").single()
        assertEquals("Samples / Extras", entry.title)
        assertEquals(categoryUrl, entry.url)

        val link = plugin.linkResolver.resolve("${entry.url}&p=2") as ResolvedLink.Feed
        assertEquals("12/Samples / Extras", link.request.category)
        assertEquals(2, link.request.page)
        assertEquals("101", plugin.feedSource.loadFeed(link.request).items.single().id)
    }

    @Test
    fun canonicalizesOnlyUnambiguousVideoLinks() {
        val resolver = HohojSitePlugin(FakeHttpClientAdapter()).linkResolver
        val shared = "http://www.hohoj.tv/video?ref=sample&id=101#player"
        assertEquals(ResolvedLink.Video(SiteId.HOHOJ, "101", DETAIL_URL), resolver.resolve(shared))
        assertEquals(DETAIL_URL, resolver.canonicalize(shared))
        val invalid = listOf(
            "https://hohoj.tv.example.test/video?id=101",
            "https://sample@hohoj.tv/video?id=101",
            "https://hohoj.tv:8443/video?id=101",
            "$SITE/video?id=101&id=202",
            "$SITE/video?id=ABC",
            EMBED_URL,
        )
        for (url in invalid) {
            assertNull(url, resolver.resolve(url))
            assertNull(url, resolver.canonicalize(url))
        }
    }

    @Test
    fun loadsMetadataAndHlsFromTheMatchingEmbed() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(
            DETAIL_URL,
            body = """
                <meta property="og:title" content="Sample &amp; Clip">
                <meta property="og:image" content="/samples/poster.jpg">
                <meta property="og:description" content="A sample clip">
                <meta property="video:tag" content="Sample">
                <script type="application/ld+json">
                    {"@type":"VideoObject","duration":"PT1M15S","interactionCount":42}
                </script>
                <iframe src="https://example.test/embed?id=101"></iframe>
                ${player("/embed?id=101")}
                $CARD
                $RELATED_CARD
            """.trimIndent(),
        )
        http.onGet(EMBED_URL, body = """<video id="my-video" src="$STREAM_URL?sample=1&amp;part=2"></video>""")
        val detail = HohojSitePlugin(http).videoSource.loadVideoDetail("$DETAIL_URL&ref=sample")
        val stream = detail.streams.single()

        assertEquals("Sample & Clip", detail.item.title)
        assertEquals("$SITE/samples/poster.jpg", detail.item.coverUrl)
        assertEquals("A sample clip", detail.description)
        assertEquals(75, detail.item.durationSeconds)
        assertEquals(42L, detail.item.views)
        assertEquals("Sample", detail.tags.single().label)
        assertEquals("202", detail.related.single().id)
        assertEquals("$STREAM_URL?sample=1&part=2", stream.url)
        assertEquals("application/vnd.apple.mpegurl", stream.mimeTypeHint)
        assertTrue(stream.isHls)
        assertEquals(listOf(DETAIL_URL, EMBED_URL), http.requests.map { it.url })
        assertTrue(http.requests.all { it.method == SiteHttpMethod.GET && !it.followRedirects && !it.allowCookies })
        assertFalse(http.requests.last().allowCache)
    }

    @Test
    fun rejectsForeignOrMismatchedIframesBeforeRequestingThem() = runTest {
        val invalid = listOf(
            "/embed?id=202",
            "/embed?id=101&amp;id=202",
            "https://example.test/embed?id=101",
            "http://hohoj.tv/embed?id=101",
            "https://www.hohoj.tv/embed?id=101",
        )
        for (src in invalid) {
            val http = FakeHttpClientAdapter()
            http.onGet(DETAIL_URL, body = player(src))
            val result = suspendRunCatching { HohojSitePlugin(http).videoSource.loadVideoDetail(DETAIL_URL) }
            assertTrue(src, result.exceptionOrNull() is SiteException.ParseError)
            assertEquals(listOf(DETAIL_URL), http.requests.map { it.url })
        }
    }

    @Test
    fun rejectsUnexpectedEmbedFinalUrlAndUnapprovedStreams() = runTest {
        val http = FakeHttpClientAdapter()
        val source = HohojSitePlugin(http).videoSource
        http.onGet(DETAIL_URL, body = player("/embed?id=101"))
        http.onGet(
            EMBED_URL,
            body = """<video id="my-video" src="$STREAM_URL"></video>""",
            finalUrl = "$SITE/embed?id=202",
        )
        assertTrue(suspendRunCatching { source.loadVideoDetail(DETAIL_URL) }.exceptionOrNull() is SiteException.ParseError)

        http.onGet(EMBED_URL, body = """<video id="my-video" src="https://example.test/sample.m3u8"></video>""")
        assertTrue(suspendRunCatching { source.loadVideoDetail(DETAIL_URL) }.exceptionOrNull() is SiteException.ParseError)

        http.onGet(EMBED_URL, code = 403)
        assertTrue(suspendRunCatching { source.loadVideoDetail(DETAIL_URL) }.exceptionOrNull() is SiteException.Forbidden)
    }

    @Test
    fun loadsHlsBoundToPrimaryVideoFromTheSecondApprovedCdn() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = HohojSitePlugin(http)
        val url = "https://video-8.ggjav.com/samples/master.m3u8?fixture=1"
        http.onGet(DETAIL_URL, body = player("/embed?id=101"))
        val embed = """
            <video id="my-video"></video>
            <script>
                var videoSrc = "https://video-7.ggjav.com/samples/unrelated.m3u8";
            </script>
            <script>
                var video = document.getElementById('my-video');
                var videoSrc = "$url";
                var hls = new Hls();
                hls.loadSource(videoSrc);
                hls.attachMedia(video);
            </script>
        """
        http.onGet(EMBED_URL, body = embed)
        val stream = plugin.videoSource.loadVideoDetail(DETAIL_URL).streams.single()
        assertEquals(url, stream.url)
        assertTrue(stream.isHls)
        assertTrue(plugin.descriptor.matchesMediaHost("video-8.ggjav.com"))
        assertFalse(plugin.descriptor.matchesMediaHost("video-9.ggjav.com"))

        val invalid = listOf(embed.replace("video-8.ggjav.com", "video-9.ggjav.com"), embed.replace("attachMedia(video)", "attachMedia(other)"))
        for (html in invalid) {
            http.onGet(EMBED_URL, body = html)
            assertTrue(suspendRunCatching { plugin.videoSource.loadVideoDetail(DETAIL_URL) }.exceptionOrNull() is SiteException.ParseError)
        }
    }

    @Test
    fun retriesOneInterruptedIdempotentPlaybackPageRequest() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(DETAIL_URL, body = player("/embed?id=101"))
        var attempts = 0
        http.onGetDynamic(EMBED_URL) {
            if (++attempts == 1) throw SiteException.Network(
                "interrupted response", SiteId.HOHOJ, java.io.EOFException(),
            )
            com.raven.app.core.sitespi.SiteHttpResponse(
                code = 200, finalUrl = EMBED_URL,
                body = """<video id="my-video" src="$STREAM_URL"></video>""".encodeToByteArray(),
            )
        }
        assertEquals(STREAM_URL, HohojSitePlugin(http).videoSource.loadVideoDetail(DETAIL_URL).streams.single().url)
        assertEquals(listOf(DETAIL_URL, EMBED_URL, EMBED_URL), http.requests.map { it.url })
        assertTrue(http.requests.drop(1).all { !it.allowCache && !it.allowCookies && !it.followRedirects })
    }

    @Test
    fun acceptsDeclaredHlsFromTheMatchedPlayerOnly() = runTest {
        val http = FakeHttpClientAdapter()
        val stream = "https://video-7.ggjav.com/samples/stream?token=fixture"
        http.onGet(DETAIL_URL, body = player("/embed?id=101"))
        http.onGet(EMBED_URL, body = """
            <video id="other"><source src="$STREAM_URL"></video>
            <video id="my-video">
                <source src="https://other.test/stream" type="application/x-mpegURL">
                <source src="$stream" type="application/x-mpegURL">
            </video>
        """)
        val selected = HohojSitePlugin(http).videoSource.loadVideoDetail(DETAIL_URL).streams.single()
        assertEquals(stream, selected.url)
        assertTrue(selected.isHls)
        assertEquals("application/vnd.apple.mpegurl", selected.mimeTypeHint)
    }

    companion object {
        private const val SITE = "https://hohoj.tv"
        private const val DETAIL_URL = "$SITE/video?id=101"
        private const val EMBED_URL = "$SITE/embed?id=101"
        private const val STREAM_URL = "https://video-7.ggjav.com/samples/master.m3u8"
        private val CARD = """
            <div class="video-item"><a href="/video?id=101">
                <img src="//cdn-1.ggjav.com/samples/cover.jpg">
                <div class="video-item-title">Sample &amp; Clip</div>
            </a></div>
        """.trimIndent()
        private val RELATED_CARD = """
            <div class="video-item"><a href="/video?id=202"><div class="video-item-title">Another sample</div></a></div>
        """.trimIndent()

        private fun player(src: String): String =
            """<div class="player-col"><iframe class="player" src="$src"></iframe></div>"""
    }
}
