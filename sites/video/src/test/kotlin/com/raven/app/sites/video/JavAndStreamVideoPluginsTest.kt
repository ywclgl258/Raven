package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.MirrorLeaseRouter
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.io.encoding.Base64

class JavAndStreamVideoPluginsTest {

    // ==================== MISSAV ====================

    @Test
    fun `missav fails over from ws to media mirror via MirrorLeaseRouter and unpacks Base62Packer HLS`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val sampleFeedHtml = """
            <html><body>
            <div class="thumbnail group">
                <a href="/cn/dldss-584?ref=home">
                    <img src="data:image/png;base64,iVBOR" data-src="https://cdn.mrstcdn.store/dldss-584.jpg" alt="DLDSS-584 Title" />
                    <video data-src="https://cdn.mrstcdn.store/dldss-584-prev.mp4"></video>
                </a>
                <span class="absolute">01:58:10</span>
                <div class="truncate"><a href="/cn/dldss-584">DLDSS-584 Full Title</a></div>
            </div>
            <a href="/new?page=12">12</a>
            </body></html>
        """.trimIndent()

        // Primary missav.ws returns Cloudflare challenge -> must switch to missav.media
        fakeHttp.onGet(
            "https://missav.ws/new",
            code = 403,
            headers = mapOf("cf-mitigated" to listOf("challenge")),
            body = "<html><title>Just a moment...</title></html>",
        )
        fakeHttp.onGet("https://missav.media/new", body = sampleFeedHtml)

        // Base62 packed HLS playlist script
        val packedScript = """
            eval(function(p,a,c,k,e,d){return p}('0 1="2://3.4/5-6-7-8-9/a.b";',12,12,'var|source|https|surrit|com|12345678|1234|1234|1234|1234567890ab|playlist|m3u8'.split('|'),0,{}))
        """.trimIndent()
        val detailHtml = """
            <html>
            <head>
                <meta property="og:image" content="https://cdn.mrstcdn.store/dldss-584.jpg" />
                <meta property="og:video:duration" content="7090" />
            </head>
            <body>
                <h1>DLDSS-584 Full Title</h1>
                <a href="/actresses/alice-star">Alice Star</a>
                <a href="/genres/hd">HD</a>
                <script>$packedScript</script>
            </body></html>
        """.trimIndent()
        fakeHttp.onGet("https://missav.media/dldss-584", body = detailHtml)

        val plugin = MissavSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)
        assertTrue(plugin.hostRouter is MirrorLeaseRouter)

        val feed = plugin.feedSource.loadFeed(FeedRequest(SiteId.MISSAV, section = "new"))
        assertEquals(1, feed.items.size)
        assertEquals("dldss-584", feed.items[0].id)
        assertEquals("https://missav.ws/dldss-584", feed.items[0].url)
        assertEquals(7090, feed.items[0].durationSeconds)
        assertEquals(12, feed.totalPages)

        // Subsequent detail request should reuse leased missav.media directly without hitting missav.ws!
        val beforeCount = fakeHttp.requests.size
        val detail = plugin.videoSource.loadVideoDetail("https://missav.media/cn/dldss-584")
        assertEquals(beforeCount + 1, fakeHttp.requests.size)
        assertEquals("https://missav.media/dldss-584", fakeHttp.requests.last().url)
        assertEquals(
            "https://surrit.com/12345678-1234-1234-1234-1234567890ab/playlist.m3u8",
            detail.streams.single().url,
        )
        assertTrue(detail.streams.single().isHls)
        assertEquals("alice-star", detail.authors.single().id)
        assertEquals("hd", detail.tags.single().slug)

        val link = plugin.linkResolver.resolve("https://missav.media/ja/abp-123?foo=bar") as ResolvedLink.Video
        assertEquals("abp-123", link.id)
        assertEquals("https://missav.ws/abp-123", link.canonicalUrl)
    }

    @Test
    fun `missav fails over to missav live and canonicalizes live and 123 mirror urls`() = runTest {
        assertEquals(
            listOf("missav.ws", "missav.media", "missav.live", "missav123.com"),
            MissavSitePlugin.DESCRIPTOR.allHosts,
        )
        val fakeHttp = FakeHttpClientAdapter()
        fakeHttp.onGet("https://missav.ws/new", code = 403, body = "Sorry, you have been blocked")
        fakeHttp.onGet("https://missav.media/new", code = 503, body = "Service Unavailable")
        fakeHttp.onGet(
            "https://missav.live/new",
            body = """
                <html><body>
                <div class="thumbnail group">
                    <a href="/dm540/lulu-466">
                        <img src="data:image/png;base64,iVBOR" data-src="https://fourhoi.com/lulu-466/cover-t.jpg" alt="LULU-466" />
                    </a>
                    <div class="truncate"><a href="/dm540/lulu-466">LULU-466 Sample</a></div>
                </div>
                </body></html>
            """.trimIndent(),
        )

        val plugin = MissavSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)
        val feed = plugin.feedSource.loadFeed(FeedRequest(siteId = SiteId.MISSAV, section = "new"))
        assertEquals(listOf("lulu-466"), feed.items.map { it.id })
        assertEquals("https://missav.ws/lulu-466", feed.items.single().url)
        assertEquals("missav.live", plugin.hostRouter.diagnostics().activeHost)

        assertEquals(
            "https://missav.ws/lulu-466",
            MissavSitePlugin.canonicalVideoUrl("https://missav.live/dm540/lulu-466"),
        )
        assertEquals(
            "https://missav.ws/lulu-466",
            MissavSitePlugin.canonicalVideoUrl("https://missav123.com/dm540/cn/lulu-466"),
        )
        assertEquals(
            ResolvedLink.Video(SiteId.MISSAV, "lulu-466", "https://missav.ws/lulu-466"),
            plugin.linkResolver.resolve("https://missav123.com/dm540/cn/lulu-466"),
        )
    }

    // ==================== ROUVIDEO ====================

    @Test
    fun `rouvideo decodes TanStack ev payload and exposes RouPngProtocol transportHook`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val videoId = "abcdefghijklmnop1234"
        val jsonPayload = """{"videoUrl":"/api/hls/$videoId","thumbVTTUrl":"/api/vtt/$videoId.vtt"}"""
        val keyOffset = 7
        val shiftedBytes = ByteArray(jsonPayload.length) { i ->
            ((jsonPayload[i].code + keyOffset) and 0xFF).toByte()
        }
        val encodedBase64 = Base64.encode(shiftedBytes)

        fakeHttp.onGet(
            "https://rou.video/home",
            body = """
                <html><body>
                <a href="/v/$videoId">
                    <img src="https://img.rou.video/1.jpg" alt="Hero Dup" />
                    <h3>Short Drama Ep 1</h3>
                    <span>1小時02分05秒</span>
                    <span>3.2萬 次觀看</span>
                </a>
                <a href="/v/$videoId"><h3>Hero Dup</h3></a>
                <a href="/home?page=4">4</a>
                </body></html>
            """.trimIndent(),
        )
        fakeHttp.onGet(
            "https://rou.video/v/$videoId",
            body = """
                <html>
                <head>
                    <meta property="og:image" content="https://img.rou.video/1.jpg" />
                    <meta property="og:description" content="Short drama synopsis" />
                </head>
                <body>
                    <h1>Short Drama Ep 1</h1>
                    <a href="/v?tag=%E5%8E%9F%E5%88%9B">原创</a>
                    <a href="/s/series1234567890abcd">Drama Series</a>
                    <script>window.__TS__={ev:${'$'}R[12]={d:"$encodedBase64",k:$keyOffset}};</script>
                </body></html>
            """.trimIndent(),
        )

        val plugin = RouvideoSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)
        assertTrue(plugin.mediaTransportHook === RouPngProtocol.transportHook)
        assertTrue(plugin.mediaTransportHook.isHlsUrl("https://rou.video/api/hls/$videoId"))
        assertTrue(plugin.mediaTransportHook.requiresFullResponseUnwrap("https://rou.video/api/hls/$videoId"))

        // Round-trip verify PNG roUd unwrapping via exposed mediaTransportHook
        val playlistBytes = "#EXTM3U\n#EXT-X-VERSION:3\nseg0.ts\n".toByteArray()
        val wrappedPng = RouPngProtocol.wrap(playlistBytes, deflate = true)
        val unwrapped = plugin.mediaTransportHook.unwrapMediaBytes("https://rou.video/api/hls/$videoId", wrappedPng)
        assertNotNull(unwrapped)
        assertEquals("application/vnd.apple.mpegurl", unwrapped!!.contentType)
        assertEquals(String(playlistBytes), String(unwrapped.bytes))

        val feed = plugin.feedSource.loadFeed(FeedRequest(SiteId.ROUVIDEO, section = "home"))
        assertEquals(1, feed.items.size)
        assertEquals(3725, feed.items[0].durationSeconds)
        assertEquals(32_000L, feed.items[0].views)
        assertEquals(4, feed.totalPages)

        val detail = plugin.videoSource.loadVideoDetail("https://rou.video/v/$videoId")
        assertEquals("https://rou.video/api/hls/$videoId", detail.streams.single().url)
        assertTrue(detail.streams.single().isHls)
        assertEquals("https://rou.video/api/vtt/$videoId.vtt", detail.seekPreviewVttUrl)
        val plainMetadata = """{"videoUrl":"/api/hls/$videoId","thumbVTTUrl":"/api/vtt/$videoId.vtt"}"""
        val (_, plainVttUrl) = RouvideoSitePlugin.extractStreamsAndVtt(plainMetadata)
        assertEquals(detail.seekPreviewVttUrl, plainVttUrl)
        assertEquals("series1234567890abcd", detail.tags.single().slug)
        assertEquals("原创", detail.categories.single().slug)

        val link = plugin.linkResolver.resolve("https://rou.video/v/$videoId") as ResolvedLink.Video
        assertEquals(videoId, link.id)
    }

    // ==================== PORNHUB ====================

    @Test
    fun `pornhub parses both desktop and mobile DOMs and extracts mediaDefinitions HLS and MP4`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val desktopHtml = """
            <html><body>
            <ul>
                <li class="pcVideoListItem" data-video-vkey="ph654321abcd">
                    <a href="/view_video.php?viewkey=ph654321abcd" title="Desktop Clip">
                        <img data-image="https://ci.phncdn.com/desktop.jpg" data-mediabook="https://ew.phncdn.com/prev.webm" src="data:image/gif;base64,R0l" />
                    </a>
                    <var class="duration">14:22</var>
                    <span class="views"><var>1.5M</var></span>
                </li>
            </ul>
            <a href="/video?o=cm&page=9">9</a>
            </body></html>
        """.trimIndent()

        val mobileHtml = """
            <html><body>
            <ul>
                <li data-video-vkey="ph987654wxyz">
                    <div class="title"><a href="/view_video.php?viewkey=ph987654wxyz">Mobile Clip</a></div>
                    <img data-poster="https://ci.phncdn.com/mobile.jpg" src="data:image/gif;base64,R0l" />
                    <div class="duration"><span class="time">07:05</span></div>
                    <div class="views">42K views</div>
                    <span data-webm="https://ew.phncdn.com/mprev.webm"></span>
                </li>
            </ul>
            </body></html>
        """.trimIndent()

        val detailHtml = """
            <html>
            <head>
                <meta property="og:image" content="https://ci.phncdn.com/desktop.jpg" />
                <meta property="og:description" content="Sample description" />
            </head>
            <body>
                <h1 class="title"><span>Desktop Clip</span></h1>
                <a href="/pornstar/jane-doe">Jane Doe</a>
                <a href="/categories/animation">Animation</a>
                <a href="/tags/hd-video">HD Video</a>
                <script>
                    var flashvars_123 = {
                        "mediaDefinitions": [
                            {"defaultQuality": false, "format": "hls", "height": 480, "videoUrl": "https:\/\/ev-h.phncdn.com\/480p.m3u8"},
                            {"defaultQuality": true, "height": 1080, "format": "hls", "videoUrl": "https:\/\/ev-h.phncdn.com\/1080p.m3u8"},
                            {"defaultQuality": false, "height": 720, "format": "mp4", "videoUrl": "https:\/\/ev.phncdn.com\/720p.mp4"},
                            {"defaultQuality": false, "height": 360, "format": "mp4", "videoUrl": "https:\/\/www.pornhub.com\/video\/get_media?s=mp4"}
                        ]
                    };
                </script>
            </body></html>
        """.trimIndent()

        fakeHttp.onGet("https://www.pornhub.com/video?o=cm", body = desktopHtml)
        fakeHttp.onGet("https://www.pornhub.com/video?o=mv", body = mobileHtml)
        fakeHttp.onGet("https://www.pornhub.com/view_video.php?viewkey=ph654321abcd", body = detailHtml)

        val plugin = PornhubSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)

        val desktopFeed = plugin.feedSource.loadFeed(FeedRequest(SiteId.PORNHUB, section = "newest"))
        assertEquals("ph654321abcd", desktopFeed.items.single().id)
        assertEquals(862, desktopFeed.items.single().durationSeconds)
        assertEquals(1_500_000L, desktopFeed.items.single().views)
        assertEquals(9, desktopFeed.totalPages)

        val mobileFeed = plugin.feedSource.loadFeed(FeedRequest(SiteId.PORNHUB, section = "mostviewed"))
        assertEquals("ph987654wxyz", mobileFeed.items.single().id)
        assertEquals("Mobile Clip", mobileFeed.items.single().title)
        assertEquals(425, mobileFeed.items.single().durationSeconds)
        assertEquals(42_000L, mobileFeed.items.single().views)
        assertEquals("https://ew.phncdn.com/mprev.webm", mobileFeed.items.single().previewUrl)

        val detail = plugin.videoSource.loadVideoDetail("https://pornhub.com/view_video.php?viewkey=ph654321abcd")
        assertEquals(listOf("1080p", "480p", "720p MP4"), detail.streams.map { it.label })
        assertTrue(detail.streams[0].isHls)
        assertTrue(detail.streams[1].isHls)
        assertFalse(detail.streams[2].isHls)
        assertEquals("jane-doe", detail.authors.single().id)
        assertEquals("animation", detail.categories.single().slug)
        assertEquals("hd-video", detail.tags.single().slug)

        val link = plugin.linkResolver.resolve("https://pornhub.com/video/search?search=cosplay&t=tag") as ResolvedLink.Feed
        assertEquals(SearchScope.TAG, link.request.scope)
        assertEquals("cosplay", link.request.query)
    }

    @Test
    fun `missav, pornhub, kbjfree, and rouvideo wire search sort params and supportedSearchSorts`() {
        val http = FakeHttpClientAdapter()

        // MissAV
        val missav = MissavSitePlugin(http, rateLimitBackoffMs = 0L)
        assertEquals(
            listOf(
                FeedSort.RELEVANCE, FeedSort.NEWEST, FeedSort.VIEWS,
                FeedSort.VIEWS_TODAY, FeedSort.VIEWS_WEEK, FeedSort.VIEWS_MONTH,
                FeedSort.LIKES, FeedSort.POPULAR,
            ),
            missav.searchSource.supportedSearchSorts(SearchScope.ALL),
        )
        assertEquals(
            "https://missav.ws/search/midv",
            MissavSitePlugin.resolveFeedUrl(FeedRequest(SiteId.MISSAV, query = "midv", sort = FeedSort.RELEVANCE)),
        )
        assertEquals(
            "https://missav.ws/search/midv?sort=released_at&page=2",
            MissavSitePlugin.resolveFeedUrl(FeedRequest(SiteId.MISSAV, query = "midv", sort = FeedSort.NEWEST, page = 2)),
        )
        assertEquals(
            "https://missav.ws/search/midv?sort=views",
            MissavSitePlugin.resolveFeedUrl(FeedRequest(SiteId.MISSAV, query = "midv", sort = FeedSort.VIEWS)),
        )
        assertEquals(
            "https://missav.ws/search/midv?sort=saved",
            MissavSitePlugin.resolveFeedUrl(FeedRequest(SiteId.MISSAV, query = "midv", sort = FeedSort.LIKES)),
        )
        assertEquals(
            "https://missav.ws/search/midv?sort=today_views",
            MissavSitePlugin.resolveFeedUrl(FeedRequest(SiteId.MISSAV, query = "midv", sort = FeedSort.POPULAR)),
        )
        assertEquals(
            "https://missav.ws/search/midv?sort=weekly_views",
            MissavSitePlugin.resolveFeedUrl(FeedRequest(SiteId.MISSAV, query = "midv", sort = FeedSort.VIEWS_WEEK)),
        )
        assertEquals(
            "https://missav.ws/search/midv?sort=monthly_views",
            MissavSitePlugin.resolveFeedUrl(FeedRequest(SiteId.MISSAV, query = "midv", sort = FeedSort.VIEWS_MONTH)),
        )
        val savedLink = missav.linkResolver.resolve("https://missav.ws/search/midv?sort=saved") as ResolvedLink.Feed
        assertEquals(FeedSort.LIKES, savedLink.request.sort)

        // Pornhub
        val pornhub = PornhubSitePlugin(http, rateLimitBackoffMs = 0L)
        assertEquals(
            listOf(FeedSort.RELEVANCE, FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.RATING, FeedSort.DURATION),
            pornhub.searchSource.supportedSearchSorts(SearchScope.ALL),
        )
        assertEquals(listOf(FeedSort.NEWEST), pornhub.searchSource.supportedSearchSorts(SearchScope.AUTHOR))
        assertEquals(
            "https://www.pornhub.com/video/search?search=anime",
            PornhubSitePlugin.resolveFeedUrl(FeedRequest(SiteId.PORNHUB, query = "anime", sort = FeedSort.RELEVANCE)),
        )
        assertEquals(
            "https://www.pornhub.com/video/search?search=anime&o=mr&page=2",
            PornhubSitePlugin.resolveFeedUrl(FeedRequest(SiteId.PORNHUB, query = "anime", sort = FeedSort.NEWEST, page = 2)),
        )
        assertEquals(
            "https://www.pornhub.com/video/search?search=anime&o=mv",
            PornhubSitePlugin.resolveFeedUrl(FeedRequest(SiteId.PORNHUB, query = "anime", sort = FeedSort.VIEWS)),
        )
        assertEquals(
            "https://www.pornhub.com/video/search?search=anime&o=tr",
            PornhubSitePlugin.resolveFeedUrl(FeedRequest(SiteId.PORNHUB, query = "anime", sort = FeedSort.RATING)),
        )
        assertEquals(
            "https://www.pornhub.com/video/search?search=anime&o=tr",
            PornhubSitePlugin.resolveFeedUrl(FeedRequest(SiteId.PORNHUB, query = "anime", sort = FeedSort.LIKES)),
        )
        assertEquals(
            "https://www.pornhub.com/video/search?search=anime&o=lg",
            PornhubSitePlugin.resolveFeedUrl(FeedRequest(SiteId.PORNHUB, query = "anime", sort = FeedSort.DURATION)),
        )
        val phSortedLink = pornhub.linkResolver.resolve("https://www.pornhub.com/video/search?search=anime&o=lg") as ResolvedLink.Feed
        assertEquals(FeedSort.DURATION, phSortedLink.request.sort)
        // TAG reuses the keyword URL: live Pornhub rejects `&t=tag` with HTTP 404.
        val phTagUrl = PornhubSitePlugin.resolveFeedUrl(
            FeedRequest(
                SiteId.PORNHUB,
                query = "cosplay",
                scope = SearchScope.TAG,
                sort = FeedSort.RATING,
                page = 2,
            ),
        )
        assertEquals("https://www.pornhub.com/video/search?search=cosplay&o=tr&page=2", phTagUrl)

        // rou.video
        val rou = RouvideoSitePlugin(http, rateLimitBackoffMs = 0L)
        assertEquals(listOf(FeedSort.NEWEST), rou.searchSource.supportedSearchSorts(SearchScope.ALL))
    }

    @Test
    fun `pornhub and missav enforce strict viewkey paths and mp4 quality labels`() = runTest {
        assertNull(PornhubSitePlugin.extractViewKey("https://www.pornhub.com/categories/japanese-censored"))
        assertNull(PornhubSitePlugin.extractViewKey("https://www.pornhub.com/pornstar/superlongname"))
        assertEquals("ph1234567890", PornhubSitePlugin.extractViewKey("https://www.pornhub.com/embed/ph1234567890"))
        assertEquals("ph1234567890", PornhubSitePlugin.extractViewKey("https://www.pornhub.com/view_video.php?viewkey=ph1234567890"))

        assertNull(MissavSitePlugin.canonicalVideoUrl("https://missav.ws/genres/abc-123"))
        assertNull(MissavSitePlugin.canonicalVideoUrl("https://missav.ws/search/midv-100"))
        assertEquals("https://missav.ws/midv-100", MissavSitePlugin.canonicalVideoUrl("https://missav.media/cn/midv-100?ref=1"))
        assertEquals("https://missav.ws/midv-100", MissavSitePlugin.canonicalVideoUrl("https://missav.ws/dm2/midv-100"))

        val fakeHttp = FakeHttpClientAdapter()
        fakeHttp.onGet(
            "https://www.pornhub.com/view_video.php?viewkey=phmp4multi11",
            body = """
                <html><body>
                <h1 class="title"><span>Multi MP4</span></h1>
                <script>
                    var flashvars_99 = {
                        "mediaDefinitions": [
                            {"format": "mp4", "height": 1080, "videoUrl": "https:\/\/ev.phncdn.com\/1080.mp4"},
                            {"format": "mp4", "height": 720, "videoUrl": "https:\/\/ev.phncdn.com\/720.mp4"}
                        ]
                    };
                </script>
                </body></html>
            """.trimIndent(),
        )
        val ph = PornhubSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)
        val phDetail = ph.videoSource.loadVideoDetail("https://www.pornhub.com/view_video.php?viewkey=phmp4multi11")
        assertEquals(listOf("1080p MP4", "720p MP4"), phDetail.streams.map { it.label })
    }

    @Test
    fun `pornhub resolves model, channels, and users author feeds with 404 fallback and resilient card parsing`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val detailDoc = org.jsoup.Jsoup.parse(
            """
            <html><body>
            <h1 class="title"><span>Alice Showcase</span></h1>
            <a href="/model/aliceholic13/videos">AliceHolic13</a>
            <a href="https://www.pornhub.com/channels/studio_channel">Studio Channel</a>
            </body></html>
            """.trimIndent(),
            "https://www.pornhub.com/view_video.php?viewkey=ph99887766",
        )
        val detail = PornhubSitePlugin.parseDetail(
            doc = detailDoc,
            canonicalUrl = "https://www.pornhub.com/view_video.php?viewkey=ph99887766",
            baseUrl = PornhubSitePlugin.BASE_URL,
            streams = emptyList(),
        )
        assertEquals(listOf("aliceholic13", "studio_channel"), detail.authors.map { it.id })
        assertEquals("https://www.pornhub.com/model/aliceholic13", detail.authors[0].url)
        assertEquals("https://www.pornhub.com/channels/studio_channel", detail.authors[1].url)

        val plugin = PornhubSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)
        val resolvedModel = plugin.linkResolver.resolve(detail.authors[0].url) as ResolvedLink.Feed
        assertEquals(SearchScope.AUTHOR, resolvedModel.request.scope)
        assertEquals("model", resolvedModel.request.section)
        assertEquals("aliceholic13", resolvedModel.request.query)

        val modelVideosHtml = """
            <html><body><ul>
            <li class="pcVideoListItem videoblock" data-video-vkey="phmodelvid01">
                <a href="/view_video.php?viewkey=phmodelvid01">
                    <img data-thumb_url="https://di.phncdn.com/m1.jpg" src="data:image/gif;base64,R0lGOD" />
                </a>
                <var class="duration">08:20</var>
                <span class="title"><a href="/view_video.php?viewkey=phmodelvid01" title="Alice Clip One">Alice Clip One</a></span>
            </li>
            </ul></body></html>
        """.trimIndent()
        val pornstarFallbackHtml = """
            <html><body>
            <div class="videoblock" data-video-vkey="phstarvid02">
                <div class="title"><a href="/view_video.php?viewkey=phstarvid02">Star Clip Two</a></div>
                <img data-src="https://di.phncdn.com/s2.jpg" />
            </div>
            </body></html>
        """.trimIndent()

        fakeHttp.onGet("https://www.pornhub.com/model/aliceholic13/videos", body = modelVideosHtml)
        fakeHttp.onGet("https://www.pornhub.com/model/star-only/videos", code = 404, body = "Not found")
        fakeHttp.onGet("https://www.pornhub.com/pornstar/star-only/videos", body = pornstarFallbackHtml)

        val modelPage = plugin.feedSource.loadFeed(resolvedModel.request)
        assertEquals(listOf("phmodelvid01"), modelPage.items.map { it.id })
        assertEquals("Alice Clip One", modelPage.items.single().title)
        assertEquals("https://di.phncdn.com/m1.jpg", modelPage.items.single().coverUrl)

        val fallbackPage = plugin.feedSource.loadFeed(
            FeedRequest(SiteId.PORNHUB, query = "star-only", scope = SearchScope.AUTHOR),
        )
        assertEquals(listOf("phstarvid02"), fallbackPage.items.map { it.id })
        assertEquals("Star Clip Two", fallbackPage.items.single().title)
        assertEquals("https://di.phncdn.com/s2.jpg", fallbackPage.items.single().coverUrl)
    }

    @Test
    fun `video plugin regex literals escape braces and brackets for Android ART ICU`() {
        val targetClasses = listOf(
            R34vSitePlugin::class.java,
            Class.forName("com.raven.app.sites.video.R34vParser"),
            Class.forName("com.raven.app.sites.video.R34vDirectoryParser"),
            HanimeSitePlugin::class.java,
            Class.forName("com.raven.app.sites.video.HanimeParser"),
            IwaraSitePlugin::class.java,
            Class.forName("com.raven.app.sites.video.IwaraPayloadParser"),
            MissavSitePlugin::class.java,
            Class.forName("com.raven.app.sites.video.MissavRecombeeSearch"),
            RouvideoSitePlugin::class.java,
            PornhubSitePlugin::class.java,
            Class.forName("com.raven.app.sites.video.PornhubParser"),
            Class.forName("com.raven.app.sites.video.VideoSiteSupport"),
            Class.forName("com.raven.app.sites.video.VideoSiteResponse"),
            Class.forName("com.raven.app.sites.video.R34vRoutes"),
            Class.forName("com.raven.app.sites.video.MissavParser"),
            Class.forName("com.raven.app.sites.video.JavMenuParser"),
            JavMenuSitePlugin::class.java,
            Class.forName("com.raven.app.sites.video.LeakGalleryParser"),
            LeakGallerySitePlugin::class.java,
            MxFunsSitePlugin::class.java,
            Class.forName("com.raven.app.sites.video.HohojParser"),
            Class.forName("com.raven.app.sites.video.CospieParser"),
        )
        val violations = mutableListOf<String>()
        var checkedCount = 0
        targetClasses.forEach { targetClass ->
            val holders = listOf(targetClass) + targetClass.declaredClasses.toList()
            holders.forEach { holder ->
                holder.declaredFields
                    .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && Regex::class.java.isAssignableFrom(it.type) }
                    .forEach { field ->
                        field.isAccessible = true
                        val pattern = (field.get(null) as? Regex)?.pattern ?: return@forEach
                        checkedCount++
                        val err = findIcuRegexViolation(pattern)
                        if (err != null) {
                            violations += "${targetClass.simpleName}.${field.name} [$err]: $pattern"
                        }
                    }
            }
        }
        assertTrue("Expected >0 static Regex fields scanned across video plugins, got $checkedCount", checkedCount > 0)
        assertTrue("Unescaped {/}/] will crash Android ART ICU: $violations", violations.isEmpty())
    }

    @Test
    fun `missav handles leak, subtitle, underscore, and mirror-lang slugs and parses directory with query params`() = runTest {
        assertEquals(
            "https://missav.ws/ssis-123-uncensored-leak",
            MissavSitePlugin.canonicalVideoUrl("https://missav.ws/cn/ssis-123-uncensored-leak"),
        )
        assertEquals(
            "https://missav.ws/abp-123-chinese-subtitle",
            MissavSitePlugin.canonicalVideoUrl("https://missav.ws/abp-123-chinese-subtitle"),
        )
        assertEquals(
            "https://missav.ws/1pondo-010123_001",
            MissavSitePlugin.canonicalVideoUrl("https://missav.ws/1pondo-010123_001"),
        )
        assertEquals(
            "https://missav.ws/dldss-584",
            MissavSitePlugin.canonicalVideoUrl("https://missav.ws/dm18/cn/dldss-584"),
        )

        val fakeHttp = FakeHttpClientAdapter()
        fakeHttp.onGet(
            "https://missav.ws/genres",
            body = """
                <html><body>
                <a href="/genres/cosplay/?page=1">Cosplay</a>
                <a href="/genres/hd#top">HD</a>
                </body></html>
            """.trimIndent(),
        )
        val missav = MissavSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)
        assertTrue(missav.descriptor.matchesMediaHost("edge.surrit.com"))
        val dir = missav.directorySource.loadDirectory("genres")
        assertEquals(listOf("cosplay", "hd"), dir.map { it.id })
        assertNotNull(missav.linkResolver.resolve("https://missav.ws/dm18/new?page=2"))
    }

    @Test
    fun `missav directory ignores passive challenge-platform when links exist while failing over real challenges`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        fakeHttp.onGet(
            "https://missav.ws/genres",
            code = 403,
            headers = mapOf("cf-mitigated" to listOf("challenge")),
            body = "<html><title>Just a moment...</title><script src=\"/cdn-cgi/challenge-platform/scripts/jsd/main.js\"></script></html>",
        )
        fakeHttp.onGet(
            "https://missav.media/genres",
            body = """
                <html><head><title>MissAV</title></head><body>
                <a href="https://missav.media/genres/%E9%AB%98%E6%B8%85">高清</a>
                <a href="https://missav.media/genres/%E4%B8%AD%E5%87%BA">中出</a>
                <script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script>
                </body></html>
            """.trimIndent(),
        )
        val missav = MissavSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)
        val genres = missav.directorySource.loadDirectory("genres")
        assertEquals(listOf("高清", "中出"), genres.map { it.id })
    }

    @Test
    fun `missav long search uses Recombee fallback when server returns placeholder card`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val searchUrl = "https://missav.ws/search/%E5%85%AC%E4%BA%A4%E8%BD%A6%20%E7%97%B4%E6%B1%89%20%E4%B8%AD%E6%96%87%E5%AD%97%E5%B9%95"
        val searchHtml = """
            <html>
            <head>
                <title>搜尋結果 - MissAV</title>
                <script type="module" src="https://missav.ws/build/assets/app.test123.js"></script>
            </head>
            <body>
            <div x-data="{ cdnUrl(path) { return `https://cdn.mrstcdn.store${'$'}{path}` } }">
                <div x-show="! recommendItems.length" class="thumbnail group">
                    <a href="#">&nbsp;</a>
                </div>
                <template x-for="item in recommendItems">
                    <div class="thumbnail group"><a :href="item.dvd_id"></a></div>
                </template>
            </div>
            <script>
                window.searchQuery = '公交车 痴汉 中文字幕';
                window.recombeeClient.send(new recombee.SearchItems(window.user_uuid, window.searchQuery, 24, {}));
            </script>
            </body></html>
        """.trimIndent()
        fakeHttp.onGet(searchUrl, body = searchHtml)
        fakeHttp.onGet(
            "https://missav.ws/build/assets/app.test123.js",
            body = """window.recombeeClient=new L.ApiClient("missav-db","pub-token-fixture-value",{baseUri:"client-rapi-missav.missav.media"});""",
        )
        fakeHttp.onMatching(
            predicate = { req -> req.url.startsWith("https://client-rapi-missav.missav.media/missav-db/search/users/") },
            responder = { req ->
                val bodyText = req.body?.toString(Charsets.UTF_8).orEmpty()
                assertTrue(bodyText.contains("公交车 痴汉 中文字幕"))
                assertTrue(req.url.contains("frontend_sign="))
                SiteHttpResponse(
                    code = 200,
                    finalUrl = req.url,
                    body = """
                        {
                          "recommId": "rec-1",
                          "recomms": [
                            {
                              "id": "bf-395-chinese-subtitle",
                              "values": {
                                "title": "Original Title",
                                "title_zh": "公车痴汉测试标题",
                                "duration": 7029,
                                "has_chinese_subtitle": true,
                                "is_uncensored_leak": false
                              }
                            }
                          ]
                        }
                    """.trimIndent().toByteArray(Charsets.UTF_8),
                )
            },
        )
        val missav = MissavSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)
        val page = missav.searchSource.search(
            FeedRequest(SiteId.MISSAV, query = "公交车 痴汉 中文字幕", scope = SearchScope.ALL),
        )
        assertEquals(1, page.items.size)
        assertEquals("bf-395-chinese-subtitle", page.items[0].id)
        assertEquals("https://missav.ws/bf-395-chinese-subtitle", page.items[0].url)
        assertEquals(7029, page.items[0].durationSeconds)
        assertEquals("中文字幕", page.items[0].extra["badge"])
        assertEquals("https://cdn.mrstcdn.store/bf-395-chinese-subtitle/cover-t.jpg", page.items[0].coverUrl)

        val emptyHttp = FakeHttpClientAdapter()
        emptyHttp.onGet(searchUrl, body = searchHtml)
        emptyHttp.onGet(
            "https://missav.ws/build/assets/app.test123.js",
            body = """window.recombeeClient=new L.ApiClient("missav-db","pub-token-fixture-value",{baseUri:"client-rapi-missav.missav.media"});""",
        )
        emptyHttp.onMatching(
            predicate = { req -> req.url.startsWith("https://client-rapi-missav.missav.media/") },
            responder = { req ->
                SiteHttpResponse(200, req.url, body = """{"recommId":"rec-empty","recomms":[]}""".toByteArray())
            },
        )
        val emptyPage = MissavSitePlugin(emptyHttp, rateLimitBackoffMs = 0L).searchSource.search(
            FeedRequest(SiteId.MISSAV, query = "公交车 痴汉 中文字幕", scope = SearchScope.ALL),
        )
        assertTrue(emptyPage.items.isEmpty())
    }

    @Test
    fun `missav tag search 404 falls back to full-text search`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        fakeHttp.onGet("https://missav.ws/genres/%E8%87%AA%E5%AE%9A%E4%B9%89%E6%A0%87%E7%AD%BE", code = 404, body = "Not Found")
        fakeHttp.onGet(
            "https://missav.ws/search/%E8%87%AA%E5%AE%9A%E4%B9%89%E6%A0%87%E7%AD%BE",
            body = """
                <html><body>
                <div class="thumbnail group">
                    <a href="/abp-123"><img data-src="https://cdn.mrstcdn.store/abp-123.jpg" alt="ABP-123 Custom Tag Match" /></a>
                    <span class="absolute">01:00:00</span>
                    <div class="truncate"><a href="/abp-123">ABP-123 Custom Tag Match</a></div>
                </div>
                </body></html>
            """.trimIndent(),
        )
        val missav = MissavSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)
        val feed = missav.searchSource.search(FeedRequest(SiteId.MISSAV, query = "自定义标签", scope = SearchScope.TAG))
        assertEquals(listOf("abp-123"), feed.items.map { it.id })
    }

    @Test
    fun `pornhub separates mp4 quality, and rouvideo loads directory`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        fakeHttp.onGet(
            "https://www.pornhub.com/view_video.php?viewkey=PHmixed1234",
            body = """
                <html><body>
                <h1 class="title"><span>Mixed Streams</span></h1>
                <script>
                    var flashvars_88 = {
                        "mediaDefinitions": [
                            {"format": "hls", "height": 720, "videoUrl": "https:\/\/ev.phncdn.com\/720.m3u8"},
                            {"format": "mp4", "height": 720, "videoUrl": "https:\/\/ev.phncdn.com\/720.mp4"}
                        ]
                    };
                </script>
                </body></html>
            """.trimIndent(),
        )
        fakeHttp.onGet(
            "https://www.pornhub.com/categories",
            body = """<a href="/categories/animation?page=1">Animation</a>""",
        )
        val ph = PornhubSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)
        val phDetail = ph.videoSource.loadVideoDetail("https://www.pornhub.com/view_video.php?viewkey=PHmixed1234")
        assertEquals(setOf("720p", "720p-mp4"), phDetail.streams.map { it.quality }.toSet())
        assertEquals(listOf("animation"), ph.directorySource.loadDirectory("categories").map { it.id })

        fakeHttp.onGet(
            "https://rou.video/cat",
            body = """<a href="/v?tag=%E5%9B%BD%E4%BA%A7">国产</a>""",
        )
        val rou = RouvideoSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)
        assertEquals(listOf("国产"), rou.directorySource.loadDirectory("category").map { it.id })
    }

    private fun findIcuRegexViolation(pattern: String): String? {
        var i = 0
        val n = pattern.length
        var inCharClass = false
        var ccStart = -1
        while (i < n) {
            val ch = pattern[i]
            if (ch == '\\') {
                if (i + 1 < n && (pattern[i + 1] == 'p' || pattern[i + 1] == 'P') && i + 2 < n && pattern[i + 2] == '{') {
                    val closeProp = pattern.indexOf('}', i + 3)
                    if (closeProp != -1) {
                        i = closeProp + 1
                        continue
                    }
                }
                i += 2
                continue
            }
            if (inCharClass) {
                if (ch == '{' || ch == '}') return "unescaped '$ch' inside character class"
                if (ch == ']' && i > ccStart + 1) inCharClass = false
                i++
                continue
            }
            when (ch) {
                '[' -> {
                    inCharClass = true
                    ccStart = if (i + 1 < n && pattern[i + 1] == '^') i + 1 else i
                }
                ']' -> return "unescaped ']'"
                '{' -> {
                    val qMatch = Regex("^\\{\\d+(?:,\\d*)?\\}").find(pattern.substring(i))
                    if (qMatch != null) {
                        i += qMatch.value.length
                        continue
                    }
                    return "unescaped '{'"
                }
                '}' -> return "unescaped '}'"
            }
            i++
        }
        return null
    }
}
