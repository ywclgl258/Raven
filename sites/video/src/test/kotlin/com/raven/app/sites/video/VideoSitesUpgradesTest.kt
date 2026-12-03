package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSitesUpgradesTest {

    // ==================== VideoSiteSupport ====================

    @Test
    fun `VideoSiteSupport parses JSON-LD VideoObject graph and filters by published date range`() {
        val doc = Jsoup.parse(
            """
            <html><head>
            <script type="application/ld+json">
            {
              "@context": "https://schema.org",
              "@graph": [
                {"@type": "WebSite", "name": "Demo"},
                {
                  "@type": "VideoObject",
                  "name": "JSON-LD Video",
                  "description": "Structured synopsis",
                  "thumbnailUrl": ["https://cdn.example/thumb.jpg"],
                  "duration": "PT1H02M05S",
                  "uploadDate": "2026-04-12T10:30:00Z",
                  "interactionStatistic": [
                    {"@type": "InteractionCounter", "interactionType": "https://schema.org/WatchAction", "userInteractionCount": 98765}
                  ]
                }
              ]
            }
            </script>
            </head><body></body></html>
            """.trimIndent(),
        )
        val meta = VideoJsonLdSupport.extractJsonLdVideoMetadata(doc)
        assertNotNull(meta)
        assertEquals("JSON-LD Video", meta!!.title)
        assertEquals("Structured synopsis", meta.description)
        assertEquals("https://cdn.example/thumb.jpg", meta.thumbnailUrl)
        assertEquals(3725, meta.durationSeconds)
        assertEquals("2026-04-12", meta.uploadDate)
        assertEquals(98_765L, meta.views)

        val items = listOf(
            com.raven.app.core.model.MediaItem(SiteId.IWARA, "1", "https://www.iwara.tv/video/1", MediaKind.VIDEO, "Old", dateLabel = "2025-12-01"),
            com.raven.app.core.model.MediaItem(SiteId.IWARA, "2", "https://www.iwara.tv/video/2", MediaKind.VIDEO, "InRange", dateLabel = "2026-04-12"),
            com.raven.app.core.model.MediaItem(SiteId.IWARA, "3", "https://www.iwara.tv/video/3", MediaKind.VIDEO, "Undated", dateLabel = null),
        )
        val filtered = VideoSiteSupport.applyLocalFilters(
            items = items,
            filters = AdvancedSearchFilters(publishedFrom = "2026-01-01", publishedTo = "2026-05-01"),
        )
        assertEquals(listOf("2"), filtered.map { it.id })
    }

    // ==================== IWARA ====================

    @Test
    fun `iwara supports year-month date param, avatar and createdAt, gallery related+comments, and fast refreshStreams`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        assertTrue(IwaraSitePlugin.DESCRIPTOR.hasCapability(SiteCapability.LISTING_TAGS))
        val store = InMemorySiteSessionStore()
        val plugin = IwaraSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)

        // Server-side date filter URL + LinkResolver round-trip
        assertTrue(AdvancedFilterField.YEAR in plugin.searchSource.supportedFilters)
        assertTrue(AdvancedFilterField.MONTH in plugin.searchSource.supportedFilters)
        val yearMonthUrl = IwaraSitePlugin.resolveFeedUrl(
            FeedRequest(
                siteId = SiteId.IWARA,
                section = "latest",
                advancedFilters = AdvancedSearchFilters(year = 2026, month = 4),
            ),
        )
        assertTrue(yearMonthUrl.contains("date=2026-04"))
        val resolvedDate = plugin.linkResolver.resolve("https://apiq.iwara.tv/videos?page=0&date=2026-04") as ResolvedLink.Feed
        assertEquals(2026, resolvedDate.request.advancedFilters.year)
        assertEquals(4, resolvedDate.request.advancedFilters.month)

        // Dual-media subscriptions-images section
        assertEquals(
            "https://apiq.iwara.tv/subscriptions/images?page=1&limit=20",
            IwaraSitePlugin.resolveFeedUrl(FeedRequest(SiteId.IWARA, section = "subscriptions-images", page = 2)),
        )
        assertEquals(listOf(FeedSort.TRENDING), plugin.feedSource.supportedSorts(FeedRequest(SiteId.IWARA, section = "trending")))
        assertEquals(listOf(FeedSort.VIEWS), plugin.feedSource.supportedSorts(FeedRequest(SiteId.IWARA, section = "views")))

        // Gallery detail loads related + comments + avatar + dateLabel
        fakeHttp.onGet(
            "https://apiq.iwara.tv/image/img888",
            body = """
                {
                  "id": "img888", "title": "Gallery Rich", "createdAt": "2026-04-20T08:00:00Z",
                  "numImages": 1, "numViews": 99, "numLikes": 12,
                  "user": {"id": "u1", "username": "artist1", "name": "Artist One", "avatar": {"id": "av1", "name": "face.png"}},
                  "files": [{"id": "p1", "name": "01.jpg", "type": "image", "mime": "image/jpeg", "width": 1000, "height": 1500}]
                }
            """.trimIndent(),
        )
        fakeHttp.onGet(
            "https://apiq.iwara.tv/image/img888/related",
            body = """{"results":[{"id":"img889","title":"Related Art","createdAt":"2026-04-19T00:00:00Z"}]}""",
        )
        fakeHttp.onGet(
            "https://apiq.iwara.tv/image/img888/comments?limit=12&page=0",
            body = """{"results":[{"id":"gc1","body":"Awesome set!","createdAt":"2026-04-21T01:00:00Z","user":{"name":"Reader","avatar":{"id":"av2","name":"r.jpg"}}}]}""",
        )
        val gDetail = plugin.gallerySource.loadGalleryDetail("https://www.iwara.tv/image/img888")
        assertEquals("2026-04-20", gDetail.item.dateLabel)
        assertEquals("https://i.iwara.tv/image/avatar/av1/face.png", gDetail.authors.single().avatarUrl)
        assertEquals(listOf("img889"), gDetail.related.map { it.id })
        assertEquals("Awesome set!", gDetail.comments.single().body)
        assertEquals("https://i.iwara.tv/image/avatar/av2/r.jpg", gDetail.comments.single().avatarUrl)

        // refreshStreams skips /related and /comments
        val beforeRefreshCount = fakeHttp.requests.size
        val fileUrl = "https://filesq.iwara.tv/file/f-fast?expires=1890000000"
        fakeHttp.onGet(
            "https://apiq.iwara.tv/video/vidfast",
            body = """{"id":"vidfast","title":"Fast","fileUrl":"$fileUrl","file":{"id":"f-fast","height":1080}}""",
        )
        fakeHttp.onGet(
            fileUrl,
            body = """[{"name":"Source","src":{"view":"//cdn.iwara.tv/s.mp4","download":"//cdn.iwara.tv/s_dl.mp4"}}]""",
        )
        val refreshed = plugin.videoSource.refreshStreams("https://www.iwara.tv/video/vidfast")
        assertEquals(listOf("https://cdn.iwara.tv/s.mp4"), refreshed.map { it.url })
        val refreshRequests = fakeHttp.requests.drop(beforeRefreshCount)
        assertTrue(refreshRequests.none { it.url.endsWith("/related") || it.url.contains("/comments") })
    }

    // ==================== HANIME1 ====================

    @Test
    fun `hanime1 loads home cards, watching section, detail categories, likes, and direct MP4 downloads`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        fakeHttp.onMatching({ it.url.startsWith("https://hanime1.me/search?") }) { req ->
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                body = """
                    <html><body>
                    <div class="video-item-container">
                        <a class="video-link" href="/watch?v=101">Watch</a>
                        <img class="main-thumb" src="https://cdn.hanime1.me/101.jpg" />
                        <div class="title">Pure Love Ep 1</div>
                        <div class="card-mobile-user">StudioGood</div>
                        <div class="card-mobile-duration">15:00</div>
                        <time>2026-04-01</time>
                    </div>
                    <div class="video-item-container">
                        <a class="video-link" href="/watch?v=102">Watch</a>
                        <img class="main-thumb" src="https://cdn.hanime1.me/102.jpg" />
                        <div class="title">NTR Clip</div>
                        <div class="duration">12:00</div>
                    </div>
                    </body></html>
                """.trimIndent().toByteArray(),
            )
        }
        fakeHttp.onGet(
            "https://hanime1.me/watch?v=101",
            body = """
                <html><body>
                    <h3 id="shareBtn-title">Pure Love Ep 1</h3>
                    <video id="player" poster="https://cdn.hanime1.me/p101.jpg">
                        <source src="https://v.hanime1.me/101-1080p.m3u8" size="1080" type="application/x-mpegURL" />
                        <source src="https://v.hanime1.me/101-720p.mp4" size="720" type="video/mp4" />
                    </video>
                    <div class="video-details-wrapper">觀看次數：1.8萬次 2026-04-01</div>
                    <button id="video-like-btn">94%</button>
                    <a href="/search?genre=%E8%A3%8F%E7%95%AA">裏番</a>
                    <div id="comment-tabcontent">
                        <div class="comment-item" data-comment-id="c77">
                            <img class="avatar" src="/img/u77.jpg" />
                            <span class="comment-author">Reviewer</span>
                            <p class="comment-body">Clean art</p>
                            <span class="comment-likes">15</span>
                            <time>2026-04-02</time>
                        </div>
                    </div>
                </body></html>
            """.trimIndent(),
        )

        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        assertTrue(plugin.descriptor.sections.any { it.id == "watching" })
        assertTrue(plugin.descriptor.sections.any { it.id == "新番預告" })
        assertEquals(listOf(FeedSort.NEWEST), plugin.feedSource.supportedSorts(FeedRequest(SiteId.HANIME1, section = "my_likes")))

        val home = plugin.feedSource.loadHome(ComicLanguage.ALL)
        val items = requireNotNull(home.primaryFeedPage).items
        assertEquals(listOf("101", "102"), items.map { it.id })
        assertEquals("StudioGood", items.first().author?.name)
        assertEquals("2026-04-01", items.first().dateLabel)

        val detail = plugin.videoSource.loadVideoDetail("https://hanime1.me/watch?v=101")
        assertEquals(listOf("720p"), detail.downloadStreams.map { it.label })
        assertFalse(detail.downloadStreams.single().isSiteDownload)
        assertFalse(SiteCapability.NATIVE_VIDEO_DOWNLOADS in plugin.descriptor.capabilities)
        assertEquals(listOf("裏番"), detail.categories.map { it.slug })
        assertEquals(4.7f, detail.item.rating!!, 0.01f)
        assertEquals("https://hanime1.me/img/u77.jpg", detail.comments.single().avatarUrl)
        assertEquals(15, detail.comments.single().likes)
    }

    // ==================== R34V ====================

    @Test
    fun `r34v supports includeTags search, full detail metadata, channel bucket, and VTT seek preview`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val plugin = R34vSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)

        assertTrue(AdvancedFilterField.INCLUDE_TAGS in plugin.searchSource.supportedFilters)
        val combinedUrl = R34vSitePlugin.resolveFeedUrl(
            FeedRequest(
                siteId = SiteId.R34V,
                query = "elf",
                scope = SearchScope.ALL,
                advancedFilters = AdvancedSearchFilters(includeTags = listOf("high-fps", "3d")),
            ),
        )
        assertEquals(
            "https://rule34video.com/search/elf%20%22high%20fps%22%203d/",
            combinedUrl,
        )

        fakeHttp.onGet(
            "https://rule34video.com/video/551122/rich/",
            body = """
                <html><body>
                    <h1>Rich KVS Scene</h1>
                    <span class="item_info">05:30</span>
                    <span class="item_info">42.5K views</span>
                    <span class="item_info">2026-03-28</span>
                    <span class="voters">90%</span>
                    <span class="likes-count">1.2K</span>
                    <script>
                        var flashvars = {
                            video_id: '551122',
                            video_url: 'https://rule34video.com/get_file/1/551122_1080p.mp4',
                            video_url_text: '1080p',
                            thumbnails_vtt: '/contents/vtt/551122.vtt'
                        };
                    </script>
                    <div class="vp-group__title">Channels</div>
                    <div class="vp-group__list"><a href="/channels/prime-studio/">Prime Studio</a></div>
                </body></html>
            """.trimIndent(),
        )
        val detail = plugin.videoSource.loadVideoDetail("https://rule34video.com/video/551122/rich/")
        assertEquals(330, detail.item.durationSeconds)
        assertEquals(42_500L, detail.item.views)
        assertEquals(1_200L, detail.item.likes)
        assertEquals(4.5f, detail.item.rating!!, 0.01f)
        assertEquals("2026-03-28", detail.item.dateLabel)
        assertEquals("https://rule34video.com/contents/vtt/551122.vtt", detail.seekPreviewVttUrl)
        assertEquals("channel", detail.categories.single().namespace)
        assertEquals("prime-studio", detail.categories.single().slug)
    }

    // ==================== MISSAV ====================

    @Test
    fun `missav supports hot sections, makers directory, duration filter, multi-quality HLS, and rich detail`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val plugin = MissavSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)

        assertEquals("https://missav.ws/today-hot", MissavSitePlugin.resolveFeedUrl(FeedRequest(SiteId.MISSAV, section = "today-hot")))
        assertEquals("https://missav.ws/weekly-hot?page=2", MissavSitePlugin.resolveFeedUrl(FeedRequest(SiteId.MISSAV, section = "weekly-hot", page = 2)))
        val makerLink = plugin.linkResolver.resolve("https://missav.ws/makers/moodyz?page=2") as ResolvedLink.Feed
        assertEquals("makers/moodyz", makerLink.request.category)
        assertEquals(2, makerLink.request.page)
        val makerDir = plugin.linkResolver.resolve("https://missav.ws/makers") as ResolvedLink.Directory
        assertEquals("makers", makerDir.section)

        fakeHttp.onGet(
            "https://missav.ws/makers",
            body = """
                <html><body>
                <div class="space-y-2">
                    <a href="/makers/s1">
                        <img data-src="https://cdn.mrstcdn.store/s1.jpg" />
                        <h4>S1 NO.1 STYLE</h4>
                    </a>
                    <p>4,500 部影片</p>
                </div>
                </body></html>
            """.trimIndent(),
        )
        val makers = plugin.directorySource.loadDirectory("makers")
        assertEquals("s1", makers.single().id)
        assertEquals("S1 NO.1 STYLE", makers.single().title)
        assertEquals("https://cdn.mrstcdn.store/s1.jpg", makers.single().coverUrl)
        assertEquals(4500, makers.single().itemCount)

        fakeHttp.onGet(
            "https://missav.ws/new",
            body = """
                <html><body>
                <div class="thumbnail group">
                    <a href="/abp-101"><img src="https://cdn.mrstcdn.store/101.jpg" alt="Long Film" /></a>
                    <span class="absolute">01:30:00</span>
                    <span class="bg-blue-800">中文字幕</span>
                    <div class="truncate"><a href="/abp-101">Long Film</a></div>
                </div>
                <div class="thumbnail group">
                    <a href="/abp-102"><img src="https://cdn.mrstcdn.store/102.jpg" alt="Short Preview" /></a>
                    <span class="absolute">05:00</span>
                    <div class="truncate"><a href="/abp-102">Short Preview</a></div>
                </div>
                </body></html>
            """.trimIndent(),
        )
        val durationFiltered = plugin.feedSource.loadFeed(
            FeedRequest(SiteId.MISSAV, section = "new", advancedFilters = AdvancedSearchFilters(minDurationMinutes = 30)),
        )
        assertEquals(listOf("abp-101"), durationFiltered.items.map { it.id })
        assertEquals("中文字幕", durationFiltered.items.single().extra["badge"])

        fakeHttp.onGet(
            "https://missav.ws/abp-101",
            body = """
                <html><body>
                    <h1>ABP-101 Full</h1>
                    <time datetime="2026-04-10">2026-04-10</time>
                    <a href="/makers/prestige">Prestige</a>
                    <a href="/series/best-series">Best Series</a>
                    <a href="/tags/4k-uhd">4K UHD</a>
                    <script>
                        var source='https://surrit.com/12345678-1234-1234-1234-1234567890ab/playlist.m3u8';
                        var source1280='https://surrit.com/12345678-1234-1234-1234-1234567890ab/720p/video.m3u8';
                        var source842='https://surrit.com/12345678-1234-1234-1234-1234567890ab/480p/video.m3u8';
                        var vtt='https://cdn.mrstcdn.store/abp-101/seek.vtt';
                    </script>
                </body></html>
            """.trimIndent(),
        )
        val detail = plugin.videoSource.loadVideoDetail("https://missav.ws/abp-101")
        assertEquals("2026-04-10", detail.item.dateLabel)
        assertEquals(listOf("自动", "720p", "480p"), detail.streams.map { it.label })
        assertEquals("https://cdn.mrstcdn.store/abp-101/seek.vtt", detail.seekPreviewVttUrl)
        assertEquals(setOf("maker", "series"), detail.categories.map { it.namespace }.toSet())
        assertEquals(listOf("4k-uhd"), detail.tags.map { it.slug })
    }

    // ==================== JABLE ====================

    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun `jable decodes MacCMS encrypt 1 and 2 streams and parses card duration and detail metadata`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val plugin = JableSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)

        assertTrue(SearchScope.TAG in plugin.searchSource.supportedScopes)
        assertTrue(AdvancedFilterField.DURATION in plugin.searchSource.supportedFilters)

        val rawM3u8 = "https://cdn.senlin2026.com/hls/777/index.m3u8"
        val urlEncoded = "https%3A%2F%2Fcdn.senlin2026.com%2Fhls%2F777%2Findex.m3u8"
        val base64Encoded = Base64.encode(urlEncoded.toByteArray(Charsets.UTF_8))

        val enc1 = JableSitePlugin.extractStreams("""<script>var player_aaaa={"encrypt":1,"url":"$urlEncoded"}</script>""")
        assertEquals(rawM3u8, enc1.single().url)
        val enc2 = JableSitePlugin.extractStreams("""<script>var player_aaaa={"encrypt":2,"url":"$base64Encoded"}</script>""")
        assertEquals(rawM3u8, enc2.single().url)

        fakeHttp.onGet(
            "https://jable.vip/label/new/",
            body = """
                <html><body>
                <div class="video-img-box">
                    <img class="lazyload" data-src="https://img.senlin2026.com/777.jpg" data-preview="https://img.senlin2026.com/777.mp4" />
                    <span class="label">01:10:00</span>
                    <h6 class="title"><a href="/vodplay/777-1-1/">SSIS-777</a></h6>
                    <p class="sub-title"><span>10K</span><span>200</span><span>2026-04-05</span></p>
                </div>
                </body></html>
            """.trimIndent(),
        )
        fakeHttp.onGet(
            "https://jable.vip/vodplay/777-1-1/",
            body = """
                <html>
                <head>
                    <title>《SSIS-777 完整版》在线播放 | Jable</title>
                    <meta property="og:video:duration" content="4200" />
                    <meta property="video:release_date" content="2026-04-05" />
                </head>
                <body>
                    <div class="header-left"><span class="views">15.4K</span></div>
                    <span id="likes">320</span>
                    <div class="models"><a href="/models/yua-mikami/" title="Yua Mikami">Yua Mikami</a></div>
                    <script>var player_aaaa={"encrypt":2,"url":"$base64Encoded"};</script>
                </body></html>
            """.trimIndent(),
        )
        val feed = plugin.feedSource.loadFeed(FeedRequest(SiteId.JABLE, section = "new"))
        assertEquals(4200, feed.items.single().durationSeconds)
        assertEquals("https://img.senlin2026.com/777.mp4", feed.items.single().previewUrl)
        assertEquals("2026-04-05", feed.items.single().dateLabel)

        val detail = plugin.videoSource.loadVideoDetail("https://jable.vip/vodplay/777-1-1/")
        assertEquals(4200, detail.item.durationSeconds)
        assertEquals("2026-04-05", detail.item.dateLabel)
        assertEquals(15_400L, detail.item.views)
        assertEquals(320L, detail.item.likes)
        assertEquals("yua-mikami", detail.authors.single().id)
    }

    // ==================== ROUVIDEO ====================

    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun `rouvideo distinguishes tag vs series routing, loads multi-section home, and parses ev metadata`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val plugin = RouvideoSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)

        // TAG scope distinguishes 16-40 char series ID vs regular Chinese tag!
        assertEquals(
            "https://rou.video/s/series1234567890abcd",
            RouvideoSitePlugin.resolveFeedUrl(FeedRequest(SiteId.ROUVIDEO, query = "series1234567890abcd", scope = SearchScope.TAG)),
        )
        assertEquals(
            "https://rou.video/v?tag=%E5%8E%9F%E5%88%9B",
            RouvideoSitePlugin.resolveFeedUrl(FeedRequest(SiteId.ROUVIDEO, query = "原创", scope = SearchScope.TAG)),
        )

        val vid1 = "aaaaaaaaaaaaaaaa1111"
        val vid2 = "bbbbbbbbbbbbbbbb2222"
        fakeHttp.onGet(
            "https://rou.video/home",
            body = """<html><body><a href="/v/$vid1"><img src="/1.jpg" /><h3>Home Ep</h3><span>12:00</span><span>2026-04-08</span></a></body></html>""",
        )
        fakeHttp.onGet(
            "https://rou.video/v",
            body = """<html><body><a href="/v/$vid2"><img src="/2.jpg" /><h3>All Ep</h3><span>20:00</span></a></body></html>""",
        )
        val home = plugin.feedSource.loadHome(ComicLanguage.ALL)
        assertEquals(2, home.sections.size)
        assertEquals(listOf("home", "all-videos"), home.sections.map { it.id })
        assertEquals("2026-04-08", home.primaryFeedPage!!.items.single().dateLabel)

        val evJson = """{"videoUrl":"/api/hls/$vid1","thumbVTTUrl":"/api/vtt/$vid1.vtt","duration":720,"views":5400,"createdAt":"2026-04-08T10:00:00Z"}"""
        val shifted = ByteArray(evJson.length) { i -> ((evJson[i].code + 5) and 0xFF).toByte() }
        val encodedEv = Base64.encode(shifted)
        fakeHttp.onGet(
            "https://rou.video/v/$vid1",
            body = """
                <html><body>
                    <h1>Home Ep</h1>
                    <a href="/s/series1111111111aaaa">Series A</a>
                    <a href="/s/series2222222222bbbb">Series B</a>
                    <script>window.__TS__={ev:${'$'}R[1]={d:"$encodedEv",k:5}};</script>
                </body></html>
            """.trimIndent(),
        )
        val detail = plugin.videoSource.loadVideoDetail("https://rou.video/v/$vid1")
        assertEquals(720, detail.item.durationSeconds)
        assertEquals(5400L, detail.item.views)
        assertEquals("2026-04-08", detail.item.dateLabel)
        assertEquals(listOf("series1111111111aaaa", "series2222222222bbbb"), detail.tags.map { it.slug })
    }

    // ==================== PORNHUB ====================

    @Test
    fun `pornhub supports featured+longest+category sort, channels dir, card rating+author+date, comments, and get_media resolution`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val plugin = PornhubSitePlugin(fakeHttp, rateLimitBackoffMs = 0L)

        assertTrue(SiteCapability.COMMENTS in plugin.descriptor.capabilities)
        assertTrue(AdvancedFilterField.DURATION in plugin.searchSource.supportedFilters)
        assertTrue(AdvancedFilterField.RATING in plugin.searchSource.supportedFilters)

        assertEquals(
            "https://www.pornhub.com/video?o=ht",
            PornhubSitePlugin.resolveFeedUrl(FeedRequest(SiteId.PORNHUB, section = "featured")),
        )
        assertEquals(
            "https://www.pornhub.com/categories/animation?o=mv&page=2",
            PornhubSitePlugin.resolveFeedUrl(FeedRequest(SiteId.PORNHUB, category = "animation", sort = FeedSort.VIEWS, page = 2)),
        )
        assertEquals(
            "https://www.pornhub.com/video/search?search=cosplay&o=tr&min_duration=20&max_duration=30",
            PornhubSitePlugin.resolveFeedUrl(
                FeedRequest(
                    SiteId.PORNHUB,
                    query = "cosplay",
                    sort = FeedSort.RATING,
                    advancedFilters = AdvancedSearchFilters(minDurationMinutes = 22, maxDurationMinutes = 28),
                ),
            ),
        )
        val chDir = plugin.linkResolver.resolve("https://www.pornhub.com/channels") as ResolvedLink.Directory
        assertEquals("channels", chDir.section)

        fakeHttp.onGet(
            "https://www.pornhub.com/channels",
            body = """
                <html><body>
                <div class="channelCard">
                    <a href="/channels/studio-hd" title="Studio HD">
                        <img data-thumb_url="https://di.phncdn.com/ch1.jpg" />
                    </a>
                    <span class="videosNumber">1.2K</span>
                </div>
                </body></html>
            """.trimIndent(),
        )
        val channels = plugin.directorySource.loadDirectory("channels")
        assertEquals("studio-hd", channels.single().id)
        assertEquals("https://di.phncdn.com/ch1.jpg", channels.single().coverUrl)
        assertEquals(1200, channels.single().itemCount)

        fakeHttp.onGet(
            "https://www.pornhub.com/video?o=cm",
            body = """
                <html><body><ul>
                <li class="pcVideoListItem" data-video-vkey="phrich00001">
                    <a href="/view_video.php?viewkey=phrich00001" title="Rich Desktop Clip">
                        <img data-image="https://ci.phncdn.com/r1.jpg" />
                    </a>
                    <var class="duration">18:00</var>
                    <span class="views"><var>500K</var></span>
                    <div class="rating-container"><div class="value">94%</div></div>
                    <var class="added">2026-04-15</var>
                    <div class="usernameWrap"><a href="/model/creator-a">Creator A</a></div>
                </li>
                </ul></body></html>
            """.trimIndent(),
        )
        val feed = plugin.feedSource.loadFeed(FeedRequest(SiteId.PORNHUB, section = "newest"))
        assertEquals(4.7f, feed.items.single().rating!!, 0.01f)
        assertEquals("2026-04-15", feed.items.single().dateLabel)
        assertEquals("creator-a", feed.items.single().author?.id)

        // Detail with ONLY get_media endpoint -> resolves JSON array into real MP4 streams + comments + metadata
        fakeHttp.onGet(
            "https://www.pornhub.com/view_video.php?viewkey=phgetmedia1",
            body = """
                <html><body>
                    <nav><a href="/pornstar/nav-noise">Nav Noise</a></nav>
                    <h1 class="title"><span>Get Media Clip</span></h1>
                    <div class="views"><span class="count">250K</span></div>
                    <span class="percent">92%</span>
                    <span class="votesUp">4.5K</span>
                    <div class="videoInfo">2026-04-14</div>
                    <div class="video-detailed-info">
                        <a href="/model/real-star">Real Star</a>
                        <a href="/categories/hd-porn">HD</a>
                        <a href="/tags/solo">Solo</a>
                    </div>
                    <div id="cmtContent">
                        <div class="commentBlock" data-comment-id="cm99">
                            <a class="usernameLink">Commenter</a>
                            <div class="commentMessage"><span>Great quality!</span></div>
                            <span class="date">2 days ago</span>
                            <span class="voteTotal">33</span>
                        </div>
                    </div>
                    <script>
                        var flashvars_55 = {
                            "video_duration": "640",
                            "thumbsVtt": "https:\/\/ev.phncdn.com\/sprites\/55.vtt",
                            "mediaDefinitions": [
                                {"format": "mp4", "height": 1080, "videoUrl": "https:\/\/www.pornhub.com\/video\/get_media?s=tok1"}
                            ]
                        };
                    </script>
                </body></html>
            """.trimIndent(),
        )
        fakeHttp.onGet(
            "https://www.pornhub.com/video/get_media?s=tok1",
            body = """
                [
                  {"format": "mp4", "quality": "720", "videoUrl": "https://ev.phncdn.com/resolved_720.mp4"},
                  {"format": "mp4", "quality": "1080", "videoUrl": "https://ev.phncdn.com/resolved_1080.mp4"}
                ]
            """.trimIndent(),
        )
        val detail = plugin.videoSource.loadVideoDetail("https://www.pornhub.com/view_video.php?viewkey=phgetmedia1")
        assertEquals(listOf("1080p MP4", "720p MP4"), detail.streams.map { it.label })
        assertEquals(listOf("1080p MP4", "720p MP4"), detail.downloadStreams.map { it.label })
        assertFalse(detail.downloadStreams.any { it.isSiteDownload })
        assertFalse(SiteCapability.NATIVE_VIDEO_DOWNLOADS in plugin.descriptor.capabilities)
        assertEquals(listOf("real-star"), detail.authors.map { it.id })
        assertEquals(640, detail.item.durationSeconds)
        assertEquals(250_000L, detail.item.views)
        assertEquals(4_500L, detail.item.likes)
        assertEquals(4.6f, detail.item.rating!!, 0.01f)
        assertEquals("2026-04-14", detail.item.dateLabel)
        assertEquals("https://ev.phncdn.com/sprites/55.vtt", detail.seekPreviewVttUrl)
        assertEquals("Commenter", detail.comments.single().author)
        assertEquals(33, detail.comments.single().likes)
    }
}
