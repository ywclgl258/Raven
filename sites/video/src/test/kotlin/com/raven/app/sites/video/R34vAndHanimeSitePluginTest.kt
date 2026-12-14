package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class R34vAndHanimeSitePluginTest {

    // ==================== R34V ====================

    @Test
    fun `r34v resolves feed, search, category, channel, and sort URLs`() {
        assertEquals(
            "https://rule34video.com/latest-updates/",
            R34vSitePlugin.resolveFeedUrl(FeedRequest(SiteId.R34V)),
        )
        assertEquals(
            "https://rule34video.com/most-popular/2/?sort_by=video_viewed",
            R34vSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.R34V, section = "popular", sort = FeedSort.VIEWS, page = 2),
            ),
        )
        assertEquals(
            "https://rule34video.com/for-you/",
            R34vSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.R34V, section = "foryou", page = 3),
            ),
        )
        assertEquals(
            "https://rule34video.com/search/cyber%20girl/2/?sort_by=post_date",
            R34vSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.R34V, query = "cyber girl", scope = SearchScope.ALL, sort = FeedSort.NEWEST, page = 2),
            ),
        )
        assertEquals(
            "https://rule34video.com/tags/3d_animation/",
            R34vSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.R34V, query = "3d_animation", scope = SearchScope.TAG),
            ),
        )
        assertEquals(
            "https://rule34video.com/models/studio-x/",
            R34vSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.R34V, query = "studio-x", scope = SearchScope.AUTHOR),
            ),
        )
        assertEquals(
            "https://rule34video.com/categories/blender/",
            R34vSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.R34V, category = "blender"),
            ),
        )
        assertEquals(
            "https://rule34video.com/channels/featured-chan/",
            R34vSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.R34V, section = "channel:featured-chan"),
            ),
        )
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `r34v home loads latest and popular sequentially and continues on listing routes`() = runTest {
        val latestUrl = "https://rule34video.com/latest-updates/"
        val popularUrl = "https://rule34video.com/most-popular/?sort_by=video_viewed_week"
        val latestNextUrl = "https://rule34video.com/latest-updates/2/"
        val popularNextUrl = "https://rule34video.com/most-popular/2/?sort_by=video_viewed_week"
        val popularStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseLatest = kotlinx.coroutines.CompletableDeferred<Unit>()
        val fakeHttp = FakeHttpClientAdapter()
        fakeHttp.onGetDynamic(latestUrl) { request ->
            releaseLatest.await()
            SiteHttpResponse(200, request.url, body = feedHtml("1001", "Latest", lastPage = 2).toByteArray())
        }
        fakeHttp.onGetDynamic(popularUrl) { request ->
            popularStarted.complete(Unit)
            SiteHttpResponse(200, request.url, body = feedHtml("1002", "Popular", lastPage = 2).toByteArray())
        }
        fakeHttp.onGet(latestNextUrl, body = feedHtml("1003", "More latest", page = 2))
        fakeHttp.onGet(popularNextUrl, body = feedHtml("1004", "More popular", page = 2))
        val plugin = R34vSitePlugin(fakeHttp, InMemorySiteSessionStore(), rateLimitBackoffMs = 0L)

        val homeDeferred = async { plugin.feedSource.loadHome() }
        runCurrent()
        assertEquals(listOf(latestUrl), fakeHttp.requests.map { it.url })
        assertFalse(popularStarted.isCompleted)

        releaseLatest.complete(Unit)
        val home = homeDeferred.await()
        assertEquals(listOf(latestUrl, popularUrl), fakeHttp.requests.map { it.url })
        assertTrue(popularStarted.isCompleted)

        val primary = requireNotNull(home.primaryFeedPage)
        val latestRequest = requireNotNull(home.sections.single { !it.isRanked }.seeAllRequest)
        val popularRequest = requireNotNull(home.sections.single { it.isRanked }.seeAllRequest)
        assertEquals("1001", primary.items.single().id)
        assertEquals("1002", home.sections.single { it.isRanked }.items.single().id)
        assertEquals(2, primary.nextPage)
        val moreLatest = plugin.feedSource.loadFeed(latestRequest.copy(page = requireNotNull(primary.nextPage)))
        val morePopular = plugin.feedSource.loadFeed(popularRequest.copy(page = 2))
        assertEquals("1003", moreLatest.items.single().id)
        assertEquals("1004", morePopular.items.single().id)
        assertEquals(listOf(latestUrl, popularUrl, latestNextUrl, popularNextUrl), fakeHttp.requests.map { it.url })
        assertTrue(plugin.pacingPolicy.paceMediaRequests)
        assertEquals(30_000L, plugin.pacingPolicy.rateLimitCooldownMs)
        assertEquals(1_200L, plugin.descriptor.networkProfile.pageIntervalMs)
        assertEquals(350L, plugin.descriptor.networkProfile.imageIntervalMs)
    }

    @Test
    fun `r34v parses feed cards, pagination, and applies local duration and rating filters`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        fakeHttp.onGet(
            "https://rule34video.com/latest-updates/",
            body = """
                <html><body>
                <h1>Latest Updates</h1>
                <div id="custom_list_videos_latest_videos_list_items" class="thumbs">
                    <div data-video-card-id="1001" class="item thumb">
                        <a class="th" href="/video/1001/alpha-clip/" data-preview="/previews/1001.mp4">
                            <img class="thumb" src="data:image/gif;base64,R0lGODlhAQABAAAAACw=" data-rd-src="/thumbs/1001.jpg" alt="Alpha Clip" />
                        </a>
                        <div class="thumb_title">Alpha Clip</div>
                        <span class="time">12:30</span>
                        <span class="video-views-count">15.2K</span>
                        <span class="video-card-meta__rating">92%</span>
                    </div>
                    <div data-video-card-id="1002" class="item thumb">
                        <a class="th" href="/video/1002/short-clip/">
                            <img class="thumb" src="/thumbs/1002.jpg" alt="Short Clip" />
                        </a>
                        <div class="thumb_title">Short Clip</div>
                        <span class="time">02:10</span>
                        <span class="video-views-count">800</span>
                        <span class="video-card-meta__rating">60%</span>
                    </div>
                </div>
                <nav class="fs-pager"><button class="page-of">Page 1 of 42</button></nav>
                </body></html>
            """.trimIndent(),
        )
        val plugin = R34vSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        val unfiltered = plugin.feedSource.loadFeed(FeedRequest(SiteId.R34V))
        assertEquals(2, unfiltered.items.size)
        assertEquals("1001", unfiltered.items[0].id)
        assertEquals("https://rule34video.com/thumbs/1001.jpg", unfiltered.items[0].coverUrl)
        assertEquals("https://rule34video.com/previews/1001.mp4", unfiltered.items[0].previewUrl)
        assertEquals(750, unfiltered.items[0].durationSeconds)
        assertEquals(15200L, unfiltered.items[0].views)
        assertEquals(4.6f, unfiltered.items[0].rating!!, 0.01f)
        assertEquals(42, unfiltered.totalPages)
        assertEquals(2, unfiltered.nextPage)
        assertTrue(unfiltered.hasMore)

        val filtered = plugin.searchSource.search(
            FeedRequest(
                siteId = SiteId.R34V,
                advancedFilters = AdvancedSearchFilters(minDurationMinutes = 5, minRating = 4),
            ),
        )
        assertEquals(listOf("1001"), filtered.items.map { it.id })
    }

    @Test
    fun `r34v parses detail flashvars streams, downloads, groups, comments, related, and directories`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        fakeHttp.onGet(
            "https://rule34video.com/video/778899/sample/",
            body = """
                <html>
                <head><link rel="canonical" href="https://rule34video.com/video/778899/sample/" /></head>
                <body>
                    <h1>Sample Scene</h1>
                    <span class="item_info">08:45</span>
                    <div class="vp-desc">Line one\nLine two</div>
                    <script>
                        var flashvars = {
                            video_id: '778899',
                            video_title: 'Sample Scene',
                            preview_url: '/contents/videos_screenshots/778899/preview.jpg',
                            video_url: 'https://rule34video.com/get_file/1/778899_720p.mp4',
                            video_url_text: '720p',
                            video_alt_url: 'https://rule34video.com/get_file/1/778899_1080p.mp4',
                            video_alt_url_text: '1080p',
                            video_alt_url2: 'https://rule34video.com/get_file/1/778899_480p.mp4',
                            video_alt_url2_text: '480p'
                        };
                    </script>
                    <a href="/get_file/1/778899_1080p.mp4?download=true">Download 1080p</a>
                    <a href="/get_file/1/778899_720p.mp4?notdownload=true">Other link</a>
                    <a href="/get_file/1/778899_480p.mp4?download=trueish">Other link</a>
                    <div class="vp-group__title">Characters</div>
                    <div class="vp-group__list"><a href="/characters/heroine-a/">Heroine A</a></div>
                    <div class="vp-group__title">Artists</div>
                    <div class="vp-group__list"><a href="/models/animator-z/">Animator Z</a></div>
                    <div class="vp-group__title">Categories</div>
                    <div class="vp-group__list"><a href="/categories/3d/">3D</a></div>
                    <div class="vp-group__title">Tags</div>
                    <div class="vp-group__list"><a href="/tags/high-fps/">High FPS</a></div>
                    <div id="tab_comments">
                        <div class="comment_item" data-comment-id="c9">
                            <a href="/members/42/">Viewer42</a>
                            <div class="comment_text">Great lighting!</div>
                            <span class="comment_date">2026-10-01</span>
                        </div>
                    </div>
                    <div id="custom_list_videos_related_videos_items">
                        <div data-video-card-id="778900" class="item thumb">
                            <a class="th" href="/video/778900/next/"><img src="/t/778900.jpg" alt="Next Video" /></a>
                            <div class="thumb_title">Next Video</div>
                        </div>
                    </div>
                </body></html>
            """.trimIndent(),
        )
        fakeHttp.onGet(
            "https://rule34video.com/channels/",
            body = """
                <html><body><div id="list_channels_channels_list_items">
                    <a href="/channels/studio-prime/"><img src="/c/prime.jpg" /><span class="thumb_title">Studio Prime</span></a>
                </div></body></html>
            """.trimIndent(),
        )

        val plugin = R34vSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        val detail = plugin.videoSource.loadVideoDetail("https://rule34video.com/video/778899/sample/")
        assertEquals("778899", detail.item.id)
        assertEquals(525, detail.item.durationSeconds)
        assertEquals(listOf("1080p", "720p", "480p"), detail.streams.map { it.label })
        assertEquals(listOf("1080p"), detail.downloadStreams.map { it.label })
        assertTrue(SiteCapability.NATIVE_VIDEO_DOWNLOADS in plugin.descriptor.capabilities)
        assertTrue(detail.downloadStreams.single().isSiteDownload)
        assertEquals("https://rule34video.com/get_file/1/778899_1080p.mp4?download=true", detail.downloadStreams.single().url)
        assertFalse(detail.streams.any { it.isSiteDownload })
        val refreshed = plugin.videoSource.refreshDownloadStreams(detail.item.url)
        assertEquals(setOf(false, true), refreshed.filter { it.quality == "1080p" }.map { it.isSiteDownload }.toSet())
        assertFalse(fakeHttp.requests.last().allowCache)
        assertEquals("https://rule34video.com/tags/heroine-a/", detail.characters.single().url)
        assertEquals("animator-z", detail.authors.single().id)
        assertEquals("3d", detail.categories.single().slug)
        assertEquals("high-fps", detail.tags.single().slug)
        assertEquals("Viewer42", detail.comments.single().author)
        assertEquals("778900", detail.related.single().id)

        val channels = plugin.directorySource.loadDirectory("channels")
        assertEquals(1, channels.size)
        assertEquals("studio-prime", channels[0].id)
        assertEquals("Studio Prime", channels[0].title)
    }

    @Test
    fun `r34v form auth persists PHPSESSID and logout isolates site`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        store.saveBearerToken(SiteId.IWARA, "iwara-jwt-keep")

        fakeHttp.onGet(
            "https://rule34video.com/login/",
            body = """<form><input name="remember_me_csrf_token" value="csrf_abc123" /></form>""",
            headers = mapOf("Set-Cookie" to listOf("kt_rt_popunder=1; Path=/")),
        )
        fakeHttp.onPost("https://rule34video.com/login/") { req ->
            val formBody = String(req.body ?: ByteArray(0), Charsets.UTF_8)
            assertTrue(formBody.contains("remember_me_csrf_token=csrf_abc123"))
            assertTrue(formBody.contains("username=alice"))
            assertTrue(formBody.contains("action=login"))
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://rule34video.com/",
                headers = mapOf("Set-Cookie" to listOf("PHPSESSID=sess_xyz; Path=/; HttpOnly")),
                body = """<html><body><a href="/logout/">Logout</a></body></html>""".toByteArray(),
            )
        }

        val plugin = R34vSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        assertEquals(AuthMode.FormCredentials, plugin.authProvider.mode)
        assertFalse(plugin.authProvider.currentAuthState().isAuthenticated)

        val state = plugin.authProvider.loginWithCredentials("alice", "secret99")
        assertTrue(state.isAuthenticated)
        assertEquals("alice", state.username)
        assertEquals("sess_xyz", store.getCookies(SiteId.R34V)["PHPSESSID"])

        plugin.authProvider.logout()
        assertFalse(plugin.authProvider.currentAuthState().isAuthenticated)
        assertEquals("iwara-jwt-keep", store.getBearerToken(SiteId.IWARA))
    }

    @Test
    fun `r34v link resolver handles video, search, tags, channels, and directories`() {
        val plugin = R34vSitePlugin(FakeHttpClientAdapter(), InMemorySiteSessionStore())
        val resolver = plugin.linkResolver
        assertTrue(resolver.canHandle("https://rule34video.com/video/12345/demo/"))
        val videoLink = resolver.resolve("https://www.rule34video.com/video/12345/demo/") as ResolvedLink.Video
        assertEquals(SiteId.R34V, videoLink.siteId)
        assertEquals("12345", videoLink.id)
        assertEquals("https://rule34video.com/video/12345/", videoLink.canonicalUrl)

        val tagLink = resolver.resolve("https://rule34video.com/tags/mecha/3/?sort_by=rating") as ResolvedLink.Feed
        assertEquals(SearchScope.TAG, tagLink.request.scope)
        assertEquals("mecha", tagLink.request.query)
        assertEquals(3, tagLink.request.page)
        assertEquals(FeedSort.RATING, tagLink.request.sort)

        val dirLink = resolver.resolve("https://rule34video.com/channels/") as ResolvedLink.Directory
        assertEquals("channels", dirLink.section)
    }

    // ==================== HANIME1 ====================

    @Test
    fun `hanime1 builds search URL with genre, brands, year, month, duration, and multi tags`() {
        val url = HanimeSitePlugin.resolveFeedUrl(
            FeedRequest(
                siteId = SiteId.HANIME1,
                query = "elf",
                scope = SearchScope.ALL,
                page = 2,
                advancedFilters = AdvancedSearchFilters(
                    includeTags = listOf("中文字幕", "無碼"),
                    category = "裏番",
                    brand = "Bunnywalker",
                    year = 2025,
                    month = 6,
                    minDurationMinutes = 15,
                ),
            ),
        )
        assertTrue(url.startsWith("https://hanime1.me/search?"))
        assertTrue(url.contains("query=elf"))
        assertTrue(url.contains("genre=%E8%A3%8F%E7%95%AA"))
        assertTrue(url.contains("brands%5B%5D=Bunnywalker"))
        assertTrue(url.contains("year=2025+%E5%B9%B4"))
        assertTrue(url.contains("month=6+%E6%9C%88"))
        assertTrue(url.contains("duration=15+%E5%88%86%E9%90%98+%2B"))
        assertTrue(url.contains("page=2"))
        assertTrue(url.contains("tags%5B%5D=%E4%B8%AD%E6%96%87%E5%AD%97%E5%B9%95"))
        assertTrue(url.contains("tags%5B%5D=%E7%84%A1%E7%A2%BC"))
    }

    @Test
    fun `hanime1 drops ad containers and retains site results while parsing MP4 and HLS detail`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        fakeHttp.onMatching({ it.url.startsWith("https://hanime1.me/search?") }) { req ->
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                body = """
                    <html><body>
                    <div class="video-item-container">
                        <a class="ad-banner" href="https://ads.example.com/click">Ad</a>
                        <div class="title">Fake Ad</div>
                    </div>
                    <div class="video-item-container">
                        <a class="video-link" href="/watch?v=9001">Watch</a>
                        <img class="main-thumb" src="https://cdn.hanime1.me/9001.jpg" />
                        <div class="title">Good Episode 1</div>
                        <div class="duration">18:20</div>
                        <div class="stats-container">
                            <span class="stat-item">95%</span>
                            <span class="stat-item">2.4萬</span>
                        </div>
                    </div>
                    <div class="video-item-container">
                        <a class="video-link" href="/watch?v=9002">Watch</a>
                        <img class="main-thumb" src="https://cdn.hanime1.me/9002.jpg" />
                        <div class="title">NTR Episode 2</div>
                        <div class="duration">10:00</div>
                        <div class="stats-container">
                            <span class="stat-item">88%</span>
                            <span class="stat-item">1.1萬</span>
                        </div>
                    </div>
                    <ul class="pagination"><a href="/search?page=5">5</a></ul>
                    </body></html>
                """.trimIndent().toByteArray(),
            )
        }
        fakeHttp.onGet(
            "https://hanime1.me/watch?v=9001",
            body = """
                <html>
                <head><meta property="og:video:duration" content="1100" /></head>
                <body>
                    <h3 id="shareBtn-title">Good Episode 1</h3>
                    <video id="player" poster="https://cdn.hanime1.me/poster9001.jpg">
                        <source src="https://v.hanime1.me/9001-720p.mp4" size="720" type="video/mp4" />
                        <source src="https://v.hanime1.me/9001-1080p.m3u8" size="1080" type="application/x-mpegURL" />
                    </video>
                    <div class="video-details-wrapper">觀看次數：24,500次 2026-03-15</div>
                    <a id="video-artist-name" href="/search?query=StudioA">StudioA</a>
                    <div class="single-video-tag"><a href="/search?tags[]=裏番">裏番</a></div>
                    <div class="video-caption-text">Episode synopsis here</div>
                    <div id="comment-tabcontent">
                        <div class="comment-item" data-comment-id="c1">
                            <span class="comment-author">HaniFan</span>
                            <p class="comment-body">Smooth animation</p>
                            <time>2026-03-16</time>
                        </div>
                    </div>
                    <div id="related-tabcontent">
                        <div class="video-item-container">
                            <a class="video-link" href="/watch?v=9009">Watch</a>
                            <img class="main-thumb" src="https://cdn.hanime1.me/9009.jpg" />
                            <div class="title">Related OVA</div>
                        </div>
                    </div>
                </body></html>
            """.trimIndent(),
        )

        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        assertFalse(plugin.searchSource.supportsExcludeTags(SearchScope.ALL))
        assertFalse(AdvancedFilterField.EXCLUDE_TAGS in plugin.descriptor.supportedFilters)
        assertFalse(plugin.descriptor.hasCapability(SiteCapability.SERVER_EXCLUDE_TAGS))
        val feed = plugin.searchSource.search(
            FeedRequest(
                siteId = SiteId.HANIME1,
                advancedFilters = AdvancedSearchFilters(excludeTags = listOf("ntr")),
            ),
        )
        assertEquals(listOf("9001", "9002"), feed.items.map { it.id })
        assertEquals(5, feed.totalPages)
        assertEquals(24_000L, feed.items[0].views)

        val detail = plugin.videoSource.loadVideoDetail("https://hanime1.me/watch?v=9001")
        assertEquals(listOf("1080p", "720p"), detail.streams.map { it.label })
        assertTrue(detail.streams[0].isHls)
        assertFalse(detail.streams[1].isHls)
        assertEquals("StudioA", detail.authors.single().name)
        assertEquals("HaniFan", detail.comments.single().author)
        assertEquals("9009", detail.related.single().id)
        assertEquals("2026-03-15", detail.item.dateLabel)
    }

    @Test
    fun `hanime1 2K and 4K source aliases keep distinct selectable tiers`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        fakeHttp.onGet(
            "https://hanime1.me/watch?v=9100",
            body = """
                <html><body>
                    <h3 id="shareBtn-title">Ultra Episode</h3>
                    <video id="player" poster="https://cdn.hanime1.me/p9100.jpg">
                        <source src="https://v.hanime1.me/9100-720p.mp4" size="720" type="video/mp4" />
                        <source src="https://v.hanime1.me/9100-1080p.mp4" size="1080" type="video/mp4" />
                        <source src="https://v.hanime1.me/9100-1080p.m3u8" type="application/x-mpegURL" />
                        <source src="https://v.hanime1.me/9100-2k.m3u8" size="2K" type="application/x-mpegURL" />
                        <source src="https://v.hanime1.me/9100-2160p.mp4" type="video/mp4" />
                    </video>
                </body></html>
            """.trimIndent(),
        )
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        val detail = plugin.videoSource.loadVideoDetail("https://hanime1.me/watch?v=9100")

        // 2K alias maps to 1440p, 4K/missing size falls back to the file name, and same-tier HLS+MP4
        // both stay selectable instead of one being dropped by a label-only de-duplication.
        assertEquals(listOf("2160p", "1440p", "1080p", "1080p · HLS", "720p"), detail.streams.map { it.label })
        assertTrue(detail.streams[1].isHls)
        assertFalse(detail.streams.first().isHls)
    }

    @Test
    fun `hanime1 rejects numeric video ids as resolution keeps query mime sniffing and parses direct video src`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        fakeHttp.onGet(
            "https://hanime1.me/watch?v=9001",
            body = """
                <html><body>
                    <h3 id="shareBtn-title">Numeric ID Filename</h3>
                    <video id="player" src="https://vdownload.hembed.com/9001?expires=1760"></video>
                </body></html>
            """.trimIndent(),
        )
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        val detail = plugin.videoSource.loadVideoDetail("https://hanime1.me/watch?v=9001")
        assertEquals(1, detail.streams.size)
        // Must NOT misread "9001" as resolution height and must NOT force video/mp4 when extensionless.
        assertEquals("原画", detail.streams[0].label)
        assertNull(detail.streams[0].mimeTypeHint)
    }

    @Test
    fun `hanime1 login verifies 404 on second login GET and persists session`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        var loggedIn = false

        fakeHttp.onGetDynamic("https://hanime1.me/login") {
            if (!loggedIn) {
                SiteHttpResponse(
                    code = 200,
                    finalUrl = "https://hanime1.me/login",
                    headers = mapOf("Set-Cookie" to listOf("XSRF-TOKEN=xsrf1; Path=/")),
                    body = """<form><input name="_token" value="laravel_tok" /></form>""".toByteArray(),
                )
            } else {
                SiteHttpResponse(code = 404, finalUrl = "https://hanime1.me/login")
            }
        }
        fakeHttp.onPost("https://hanime1.me/login") { req ->
            val body = String(req.body ?: ByteArray(0), Charsets.UTF_8)
            assertTrue(body.contains("_token=laravel_tok"))
            assertTrue(body.contains("email=user%40example.com"))
            loggedIn = true
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://hanime1.me/",
                headers = mapOf("Set-Cookie" to listOf("hanime1_session=h_sess_1; Path=/")),
                body = "<html>ok</html>".toByteArray(),
            )
        }

        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        val auth = plugin.authProvider.loginWithCredentials("user@example.com", "pw123")
        assertTrue(auth.isAuthenticated)
        assertEquals("user@example.com", auth.username)
        assertEquals("user@example.com", store.getUsername(SiteId.HANIME1))
        assertEquals("user@example.com", plugin.authProvider.currentAuthState().username)
        assertEquals("h_sess_1", store.getCookies(SiteId.HANIME1)["hanime1_session"])

        val resolved = plugin.linkResolver.resolve("https://hanime1.me/watch?v=4242") as ResolvedLink.Video
        assertEquals("4242", resolved.id)
        assertNull(plugin.linkResolver.resolve("https://other.example/watch?v=1"))

        // Bad password where second GET /login returns 200 must throw AuthRequired
        loggedIn = false
        fakeHttp.onPost("https://hanime1.me/login") {
            SiteHttpResponse(code = 200, finalUrl = "https://hanime1.me/login", body = "<html>bad</html>".toByteArray())
        }
        try {
            plugin.authProvider.loginWithCredentials("user@example.com", "wrong")
            fail("Expected SiteException.AuthRequired")
        } catch (_: SiteException.AuthRequired) {
            // expected
        }
    }

    @Test
    fun `r34v and hanime1 wire real server-side search sort params and supportedSearchSorts`() {
        val r34v = R34vSitePlugin(FakeHttpClientAdapter(), InMemorySiteSessionStore())
        assertEquals(
            listOf(
                FeedSort.RELEVANCE,
                FeedSort.NEWEST,
                FeedSort.VIEWS,
                FeedSort.VIEWS_TODAY,
                FeedSort.VIEWS_WEEK,
                FeedSort.VIEWS_MONTH,
                FeedSort.LIKES,
                FeedSort.RATING,
                FeedSort.DURATION,
                FeedSort.RANDOM,
            ),
            r34v.searchSource.supportedSearchSorts(SearchScope.ALL),
        )
        assertFalse(FeedSort.RELEVANCE in r34v.searchSource.supportedSearchSorts(SearchScope.TAG))
        assertEquals(
            "https://rule34video.com/search/elf/",
            R34vSitePlugin.resolveFeedUrl(FeedRequest(SiteId.R34V, query = "elf", sort = FeedSort.RELEVANCE)),
        )
        assertEquals(
            "https://rule34video.com/search/elf/?sort_by=most_favourited",
            R34vSitePlugin.resolveFeedUrl(FeedRequest(SiteId.R34V, query = "elf", sort = FeedSort.LIKES)),
        )
        assertEquals(
            "https://rule34video.com/search/elf/?sort_by=video_viewed",
            R34vSitePlugin.resolveFeedUrl(FeedRequest(SiteId.R34V, query = "elf", sort = FeedSort.VIEWS)),
        )
        assertEquals(
            "https://rule34video.com/search/elf/?sort_by=video_viewed_today",
            R34vSitePlugin.resolveFeedUrl(FeedRequest(SiteId.R34V, query = "elf", sort = FeedSort.VIEWS_TODAY)),
        )
        assertEquals(
            "https://rule34video.com/most-popular/?sort_by=video_viewed_month",
            R34vSitePlugin.resolveFeedUrl(FeedRequest(SiteId.R34V, section = "popular", sort = FeedSort.VIEWS_MONTH)),
        )
        assertEquals(
            "https://rule34video.com/search/elf/?sort_by=duration",
            R34vSitePlugin.resolveFeedUrl(FeedRequest(SiteId.R34V, query = "elf", sort = FeedSort.DURATION)),
        )
        val favLink = r34v.linkResolver.resolve("https://rule34video.com/search/elf/?sort_by=most_favourited") as ResolvedLink.Feed
        assertEquals(FeedSort.LIKES, favLink.request.sort)

        val hanime = HanimeSitePlugin(FakeHttpClientAdapter(), InMemorySiteSessionStore())
        assertEquals(
            listOf(
                FeedSort.RELEVANCE,
                FeedSort.NEWEST,
                FeedSort.VIEWS,
                FeedSort.VIEWS_TODAY,
                FeedSort.VIEWS_WEEK,
                FeedSort.VIEWS_MONTH,
                FeedSort.LIKES,
                FeedSort.POPULAR,
                FeedSort.DURATION,
            ),
            hanime.searchSource.supportedSearchSorts(SearchScope.ALL),
        )
        val hViews = HanimeSitePlugin.resolveFeedUrl(FeedRequest(SiteId.HANIME1, query = "elf", sort = FeedSort.VIEWS))
        assertTrue(hViews.contains("query=elf"))
        assertTrue(hViews.contains("sort=%E8%A7%80%E7%9C%8B%E6%AC%A1%E6%95%B8"))
        val hLikes = HanimeSitePlugin.resolveFeedUrl(FeedRequest(SiteId.HANIME1, query = "elf", sort = FeedSort.LIKES))
        assertTrue(hLikes.contains("sort=%E8%AE%9A%E5%A5%BD%E6%AF%94%E4%BE%8B"))
        val hNewest = HanimeSitePlugin.resolveFeedUrl(FeedRequest(SiteId.HANIME1, query = "elf", sort = FeedSort.NEWEST))
        assertTrue(hNewest.contains("sort=%E6%9C%80%E6%96%B0%E4%B8%8A%E5%82%B3"))
        val hPopular = HanimeSitePlugin.resolveFeedUrl(FeedRequest(SiteId.HANIME1, query = "elf", sort = FeedSort.POPULAR))
        assertTrue(hPopular.contains("sort=%E6%9C%AC%E6%97%A5%E6%8E%92%E8%A1%8C"))
        val hDuration = HanimeSitePlugin.resolveFeedUrl(FeedRequest(SiteId.HANIME1, query = "elf", sort = FeedSort.DURATION))
        assertTrue(hDuration.contains("sort=%E6%99%82%E9%95%B7%E6%9C%80%E9%95%B7"))
        val hRelevance = HanimeSitePlugin.resolveFeedUrl(FeedRequest(SiteId.HANIME1, query = "elf", sort = FeedSort.RELEVANCE))
        assertFalse(hRelevance.contains("sort="))

        val hLink = hanime.linkResolver.resolve(hViews) as ResolvedLink.Feed
        assertEquals(FeedSort.VIEWS, hLink.request.sort)
    }

    @Test
    fun `r34v keeps native search routes and results with unsupported exclusions`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val plugin = R34vSitePlugin(fakeHttp, InMemorySiteSessionStore(), rateLimitBackoffMs = 0L)
        assertFalse(plugin.descriptor.hasCapability(SiteCapability.SERVER_EXCLUDE_TAGS))
        assertFalse(AdvancedFilterField.EXCLUDE_TAGS in plugin.searchSource.supportedFilters)

        val filters = AdvancedSearchFilters(excludeTags = listOf("guro"))
        val baseRequest = FeedRequest(SiteId.R34V, advancedFilters = filters)
        val tagRequest = baseRequest.copy(query = "big-breasts", scope = SearchScope.TAG)
        val includeFilters = filters.copy(includeTags = listOf("high-fps"))
        val cases = listOf(
            baseRequest to "https://rule34video.com/latest-updates/",
            baseRequest.copy(query = "elf", sort = FeedSort.NEWEST, page = 2) to
                "https://rule34video.com/search/elf/2/?sort_by=post_date",
            tagRequest to "https://rule34video.com/tags/big-breasts/",
            baseRequest.copy(query = "blue-mage", scope = SearchScope.CHARACTER) to
                "https://rule34video.com/tags/blue-mage/",
            baseRequest.copy(query = "studio-x", scope = SearchScope.AUTHOR) to
                "https://rule34video.com/models/studio-x/",
            baseRequest.copy(advancedFilters = includeFilters) to
                "https://rule34video.com/search/%22high%20fps%22/?sort_by=post_date",
            tagRequest.copy(advancedFilters = includeFilters) to
                "https://rule34video.com/search/%22big%20breasts%22%20%22high%20fps%22/",
        )
        cases.forEach { (request, url) ->
            assertFalse(plugin.searchSource.supportsExcludeTags(request.scope))
            fakeHttp.onGet(url, body = feedHtml("2000", "Guro History", page = request.page))
            assertEquals("2000", plugin.searchSource.search(request).items.single().id)
        }
        assertEquals(cases.map { it.second }, fakeHttp.requests.map { it.url })
    }

    @Test
    fun `r34v latest feed ignores unsupported exclusions and parses listing badges`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val plugin = R34vSitePlugin(fakeHttp, InMemorySiteSessionStore(), rateLimitBackoffMs = 0L)
        val latestUrl = "https://rule34video.com/latest-updates/"
        fakeHttp.onGet(
            latestUrl,
            body = """
                <html><body>
                <div class="thumbs">
                    <div data-video-card-id="2001" class="item thumb">
                        <a class="th" href="/video/2001/tentacles-attack/"><img src="/t/1.jpg" alt="Tentacles Attack" /></a>
                        <div class="thumb_title">Tentacles Attack</div>
                    </div>
                    <div data-video-card-id="2002" class="item thumb">
                        <a class="th" href="/video/2002/elf-dance/"><img src="/t/2.jpg" alt="Elf Dance" /></a>
                        <span class="futa">Futa</span>
                        <div class="thumb_title">Elf Dance</div>
                    </div>
                </div>
                </body></html>
            """.trimIndent(),
        )
        val page = plugin.feedSource.loadFeed(
            FeedRequest(SiteId.R34V, advancedFilters = AdvancedSearchFilters(excludeTags = listOf("guro", "触手"))),
        )
        assertEquals(listOf(latestUrl), fakeHttp.requests.map { it.url })
        assertEquals(listOf("2001", "2002"), page.items.map { it.id })
        assertEquals(listOf("futa"), page.items.last().tags.map { it.slug })
    }

    @Test
    fun `hanime1 maps author scope to brands and preserves rate-limit or forbidden errors on verify`() = runTest {
        val brandSearch = HanimeSitePlugin.resolveFeedUrl(
            FeedRequest(SiteId.HANIME1, query = "Bunnywalker", scope = SearchScope.AUTHOR),
        )
        assertTrue(brandSearch.contains("brands%5B%5D=Bunnywalker"))
        assertFalse(brandSearch.contains("query="))

        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        var loginGetCalls = 0
        fakeHttp.onGetDynamic("https://hanime1.me/login") { req ->
            loginGetCalls += 1
            if (loginGetCalls == 1) {
                SiteHttpResponse(
                    code = 200,
                    finalUrl = req.url,
                    body = """<form><input name="_token" value="csrf_token_1" /></form>""".toByteArray(),
                )
            } else {
                SiteHttpResponse(
                    code = 429,
                    finalUrl = req.url,
                    headers = mapOf("Retry-After" to listOf("10")),
                    body = ByteArray(0),
                )
            }
        }
        fakeHttp.onPost("https://hanime1.me/login") { req ->
            SiteHttpResponse(code = 200, finalUrl = req.url, body = ByteArray(0))
        }
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        try {
            plugin.authProvider.loginWithCredentials("user@example.com", "pw")
            fail("Expected SiteException.RateLimited")
        } catch (_: SiteException.RateLimited) {
            assertEquals(2, loginGetCalls)
        }
    }

    @Test
    fun `r34v preserves cookie-jar 302 PHPSESSID and parses absolute top-characters works directory`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()

        fakeHttp.onGet(
            "https://rule34video.com/login/",
            body = """<form><input name="remember_me_csrf_token" value="csrf_302" /></form>""",
            headers = mapOf("Set-Cookie" to listOf("PHPSESSID=guest_before_login; Path=/")),
        )
        fakeHttp.onPost("https://rule34video.com/login/") {
            // Simulate SiteCookieJar storing the authenticated session cookie on intermediate 302 hop
            // before final 200 destination response arrives without Set-Cookie headers.
            store.saveCookies(SiteId.R34V, mapOf("PHPSESSID" to "authed_302_session"))
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://rule34video.com/",
                body = """<html><body><a href="/logout/">Logout</a></body></html>""".toByteArray(),
            )
        }
        fakeHttp.onGet(
            "https://rule34video.com/top-characters/",
            body = """
                <html><body>
                <a href="https://rule34video.com/top-characters/overwatch/">Overwatch</a>
                <a href="/top-characters/genshin-impact/">All 123</a>
                <a href="/top-characters/nier-automata/">NieR:Automata</a>
                </body></html>
            """.trimIndent(),
        )

        val plugin = R34vSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        val auth = plugin.authProvider.loginWithCredentials("alice", "pw")
        assertTrue(auth.isAuthenticated)
        assertEquals("authed_302_session", store.getCookies(SiteId.R34V)["PHPSESSID"])

        val works = plugin.directorySource.loadDirectory("works")
        assertEquals(listOf("overwatch", "nier-automata"), works.map { it.id })
    }

    @Test
    fun `hanime1 ignores anonymous cookies for auth state and parses js source stream fallback`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        store.saveCookies(SiteId.HANIME1, mapOf("hanime1_session" to "anonymous_visitor"))

        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        assertFalse(plugin.authProvider.currentAuthState().isAuthenticated)

        fakeHttp.onGet(
            "https://hanime1.me/watch?v=9090",
            body = """
                <html>
                <head><meta property="og:title" content="JS Source Demo" /></head>
                <body>
                <h1>JS Source Demo</h1>
                <script>const source = 'https://cdn.hanime.test/fallback/720.mp4';</script>
                </body></html>
            """.trimIndent(),
        )
        val detail = plugin.videoSource.loadVideoDetail("https://hanime1.me/watch?v=9090")
        assertEquals("https://cdn.hanime.test/fallback/720.mp4", detail.streams.single().url)
        assertFalse(detail.streams.single().isHls)
    }

    private fun feedHtml(id: String, title: String, page: Int = 1, lastPage: Int = page): String = """
        <html><body>
        <div class="thumbs">
            <div data-video-card-id="$id" class="item thumb">
                <a class="th" href="/video/$id/sample/">
                    <img class="thumb" src="/thumbs/$id.jpg" alt="$title" />
                </a>
                <div class="thumb_title">$title</div>
            </div>
        </div>
        <nav class="fs-pager"><button class="page-of">Page $page of $lastPage</button></nav>
        </body></html>
    """.trimIndent()

    @Test
    fun `hanime1 exposes webview login with a credential fallback and imports verified cookies`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()

        // A signed-in homepage: hanime1 renders the header's `/user/<uid>` link only for accounts.
        fakeHttp.onGetDynamic("https://hanime1.me/") { req ->
            assertEquals("PHPSESSID=php-sess-1; cf_clearance=cf-clear-1", req.headers["Cookie"])
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://hanime1.me/",
                body = """<html><a href="/user/4242">me</a></html>""".toByteArray(),
            )
        }
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)

        // Primary path is the site's own browser flow; credential POST stays available as fallback.
        val mode = plugin.authProvider.mode
        assertTrue(mode is AuthMode.WebViewCookie)
        mode as AuthMode.WebViewCookie
        assertEquals("https://hanime1.me/login", mode.loginUrl)
        assertTrue(mode.requiredCookies.isNotEmpty())
        assertTrue(plugin.authProvider.supportsCredentialFallback)

        // WebView import persists the verified session and reports signed in.
        val imported = plugin.authProvider.importCookies(
            mapOf("PHPSESSID" to "php-sess-1", "cf_clearance" to "cf-clear-1"),
        )
        assertTrue(imported.isAuthenticated)
        assertEquals("php-sess-1", store.getCookies(SiteId.HANIME1)["PHPSESSID"])
        assertTrue(plugin.authProvider.currentAuthState().isAuthenticated)
        // Verified identity is what makes the native account sections addressable.
        assertEquals("UID 4242", imported.username)
        assertEquals("UID 4242", store.getUsername(SiteId.HANIME1))
        assertEquals("UID 4242", plugin.authProvider.currentAuthState().username)
        assertEquals("4242", store.getSecret(SiteId.HANIME1, "hanime_user_id"))
        // Verification ran isolated: the site jar was never consulted for this probe.
        assertFalse(fakeHttp.requests.single().allowCookies)
        assertEquals(
            com.raven.app.core.sitespi.RequestSessionScope.ISOLATED,
            fakeHttp.requests.single().sessionScope,
        )

        // Cookies without a recognisable session are rejected before touching the store.
        store.clearSite(SiteId.HANIME1)
        var rejected: Throwable? = null
        try {
            plugin.authProvider.importCookies(mapOf("unrelated" to "value"))
        } catch (e: Throwable) {
            rejected = e
        }
        assertTrue(rejected is SiteException.AuthRequired)
        assertFalse(plugin.authProvider.currentAuthState().isAuthenticated)
        assertTrue(store.getCookies(SiteId.HANIME1).isEmpty())
    }

    @Test
    fun `hanime1 rejects an anonymous 200 on cookie import and never disturbs the live account`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        // A different live account already signed in; every candidate probe must leave it intact.
        store.saveCookies(SiteId.HANIME1, mapOf("PHPSESSID" to "live-sess", "cf_clearance" to "live-cf"))
        store.saveSecret(SiteId.HANIME1, "hanime_session_ok", "1")
        store.saveSecret(SiteId.HANIME1, "hanime_user_id", "1111")
        val liveEpoch = store.authEpoch(SiteId.HANIME1)
        val liveCookies = store.getCookies(SiteId.HANIME1)

        // Anonymous homepage: HTTP 200, no `/user/<uid>` link, and a tempting Set-Cookie.
        fakeHttp.onGetDynamic("https://hanime1.me/") {
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://hanime1.me/",
                headers = mapOf("Set-Cookie" to listOf("anon_session=leak; Path=/")),
                body = "<html><body>welcome, guest</body></html>".toByteArray(),
            )
        }
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)

        // 200 OK alone must NOT be accepted as signed in.
        var rejected: Throwable? = null
        try {
            plugin.authProvider.importCookies(mapOf("PHPSESSID" to "php-sess-2", "cf_clearance" to "cf-2"))
        } catch (e: Throwable) {
            rejected = e
        }
        assertTrue("anonymous 200 must be rejected, got $rejected", rejected is SiteException.AuthRequired)

        // Isolation guarantees: live cookies and epoch untouched, response cookie never persisted.
        assertEquals(liveCookies, store.getCookies(SiteId.HANIME1))
        assertEquals(liveEpoch, store.authEpoch(SiteId.HANIME1))
        assertTrue(store.getCookies(SiteId.HANIME1).none { it.key == "anon_session" })
        val probe = fakeHttp.requests.single()
        assertEquals(com.raven.app.core.sitespi.RequestSessionScope.ISOLATED, probe.sessionScope)
        assertFalse(probe.allowCookies)

        // A real account page is accepted and atomically replaces the candidate set.
        fakeHttp.onGetDynamic("https://hanime1.me/") {
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://hanime1.me/",
                body = """<html><a href="/user/2222">me</a></html>""".toByteArray(),
            )
        }
        val imported = plugin.authProvider.importCookies(mapOf("PHPSESSID" to "php-sess-2", "cf_clearance" to "cf-2"))
        assertTrue(imported.isAuthenticated)
        assertEquals("php-sess-2", store.getCookies(SiteId.HANIME1)["PHPSESSID"])
        assertEquals("2222", store.getSecret(SiteId.HANIME1, "hanime_user_id"))
        assertEquals("UID 2222", imported.username)
        assertEquals("UID 2222", store.getUsername(SiteId.HANIME1))
        assertEquals("UID 2222", plugin.authProvider.currentAuthState().username)
        assertTrue(store.authEpoch(SiteId.HANIME1) > liveEpoch)
    }

    @Test
    fun `hanime1 groups its private lists and only accepts verified empty saves`() = runTest {
        val profile = """<a id="user-modal-trigger" href="/user/4242">me</a>"""
        val client = FakeHttpClientAdapter { SiteHttpResponse(200, it.url, body = profile.toByteArray()) }
        val plugin = HanimeSitePlugin(client, InMemorySiteSessionStore())
        val privateLists = plugin.descriptor.sections.filter { it.requiresAuth }
        assertEquals(listOf("my_likes", "my_saves", "my_subscriptions"), privateLists.map { it.id })
        assertTrue(privateLists.all { it.groupTitle == "原站账号" })
        val saves = privateLists.single { it.accountList == SiteAccountList.WATCH_LATER }
        val request = FeedRequest(plugin.id, section = saves.id)
        plugin.authProvider.importCookiesFromVerifiedPage(mapOf("hanime1_session" to "fixture"), plugin.descriptor.baseUrl, profile)
        val empty = plugin.feedSource.loadFeed(request)
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
        assertTrue(client.requests.single().url.endsWith("/user/4242/saves"))
        plugin.authProvider.logout()
        assertFalse(plugin.authProvider.currentAuthState().sessionExpired)
    }

    @Test
    fun `hanime1 native account sections resolve to user paths and require a parsed account id`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)

        val ids = plugin.descriptor.sections.map { it.id }.toSet()
        assertTrue("my_likes" in ids)
        assertTrue("my_saves" in ids)
        assertTrue("my_subscriptions" in ids)

        // Anonymous access fails fast instead of requesting a malformed /user//path.
        var denied: Throwable? = null
        try {
            HanimeSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.HANIME1, section = "my_likes"),
                accountUserId = null,
            )
        } catch (e: Throwable) {
            denied = e
        }
        assertTrue(denied is SiteException.AuthRequired)

        // With a signed-in account id, each native surface maps to its own endpoint.
        assertEquals(
            "https://hanime1.me/user/4242/likes",
            HanimeSitePlugin.resolveFeedUrl(FeedRequest(SiteId.HANIME1, section = "my_likes"), accountUserId = "4242"),
        )
        assertEquals(
            "https://hanime1.me/user/4242/saves",
            HanimeSitePlugin.resolveFeedUrl(FeedRequest(SiteId.HANIME1, section = "my_saves"), accountUserId = "4242"),
        )
        assertEquals(
            "https://hanime1.me/user/4242/SL",
            HanimeSitePlugin.resolveFeedUrl(FeedRequest(SiteId.HANIME1, section = "my_subscriptions"), accountUserId = "4242"),
        )
        assertEquals(
            "https://hanime1.me/user/4242/likes?page=3",
            HanimeSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.HANIME1, section = "my_likes", page = 3),
                accountUserId = "4242",
            ),
        )

        // The header's /user/<uid> link is what makes those sections addressable.
        val headerHtml = """<a id="user-modal-trigger" href="/user/4242">me</a>"""
        assertEquals("4242", HanimeSitePlugin.extractUserId(headerHtml))
        assertNull(HanimeSitePlugin.extractUserId("<html><body>anonymous</body></html>"))
    }

    @Test
    fun `r34v account switch replaces old cookie bucket and failed login restores prior session`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        store.replaceCookies(
            SiteId.R34V,
            mapOf("PHPSESSID" to "sess_old_a", "legacy_pref" to "stale_a", "cf_clearance" to "cf_keep"),
        )
        store.saveUsername(SiteId.R34V, "alice")

        fakeHttp.onGetDynamic("https://rule34video.com/login/") { req ->
            val cookieHeader = req.headers["Cookie"].orEmpty()
            assertFalse("Old PHPSESSID must not be sent to CSRF GET", cookieHeader.contains("sess_old_a"))
            assertTrue(cookieHeader.contains("cf_clearance=cf_keep"))
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                headers = mapOf("Set-Cookie" to listOf("guest_tok=g1; Path=/")),
                body = """<form><input name="remember_me_csrf_token" value="csrf_sw" /></form>""".toByteArray(),
            )
        }
        fakeHttp.onPost("https://rule34video.com/login/") { req ->
            val cookieHeader = req.headers["Cookie"].orEmpty()
            assertFalse("Old PHPSESSID must not be sent to login POST", cookieHeader.contains("sess_old_a"))
            assertTrue(cookieHeader.contains("guest_tok=g1"))
            // Failed login without PHPSESSID must reject and restore old account bucket.
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://rule34video.com/",
                body = """<html><body>Welcome guest</body></html>""".toByteArray(),
            )
        }

        val plugin = R34vSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        try {
            plugin.authProvider.loginWithCredentials("bob", "wrong")
            fail("Expected SiteException.AuthRequired when PHPSESSID is absent")
        } catch (_: SiteException.AuthRequired) {
            // expected
        }
        assertEquals(
            mapOf("PHPSESSID" to "sess_old_a", "legacy_pref" to "stale_a", "cf_clearance" to "cf_keep"),
            store.getCookies(SiteId.R34V),
        )
        assertEquals("alice", store.getUsername(SiteId.R34V))

        // Returning the unchanged PHPSESSID without a logout marker proving login must also reject.
        fakeHttp.onPost("https://rule34video.com/login/") {
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://rule34video.com/",
                headers = mapOf("Set-Cookie" to listOf("PHPSESSID=sess_old_a; Path=/")),
                body = """<html><body>No logout proof</body></html>""".toByteArray(),
            )
        }
        try {
            plugin.authProvider.loginWithCredentials("bob", "wrong")
            fail("Expected SiteException.AuthRequired when PHPSESSID is unchanged without logout proof")
        } catch (_: SiteException.AuthRequired) {
            // expected
        }
        assertEquals("sess_old_a", store.getCookies(SiteId.R34V)["PHPSESSID"])
        assertEquals("alice", store.getUsername(SiteId.R34V))

        // Successful switch replaces the old bucket cleanly without retaining legacy_pref.
        fakeHttp.onPost("https://rule34video.com/login/") {
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://rule34video.com/",
                headers = mapOf("Set-Cookie" to listOf("PHPSESSID=sess_new_b; Path=/")),
                body = """<html><body><a href="/logout/">Logout</a></body></html>""".toByteArray(),
            )
        }
        val bobState = plugin.authProvider.loginWithCredentials("bob", "right")
        assertTrue(bobState.isAuthenticated)
        assertEquals("bob", bobState.username)
        assertEquals(mapOf("PHPSESSID" to "sess_new_b"), store.getCookies(SiteId.R34V))
        assertEquals("bob", store.getUsername(SiteId.R34V))
        assertEquals("bob", plugin.authProvider.currentAuthState().username)
    }

    @Test
    fun `hanime1 preserves email on same-uid import and clears stale email on uid switch`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        var loggedIn = false
        fakeHttp.onGetDynamic("https://hanime1.me/login") {
            if (!loggedIn) {
                SiteHttpResponse(
                    code = 200,
                    finalUrl = "https://hanime1.me/login",
                    body = """<form><input name="_token" value="tok1" /></form>""".toByteArray(),
                )
            } else {
                SiteHttpResponse(
                    code = 404,
                    finalUrl = "https://hanime1.me/login",
                    body = """<html><a href="/user/7001">me</a></html>""".toByteArray(),
                )
            }
        }
        fakeHttp.onPost("https://hanime1.me/login") { req ->
            loggedIn = true
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                headers = mapOf("Set-Cookie" to listOf("hanime1_session=s1; Path=/")),
                body = "<html>ok</html>".toByteArray(),
            )
        }
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        val loginAuth = plugin.authProvider.loginWithCredentials("alice@example.com", "pw")
        assertEquals("alice@example.com", loginAuth.username)
        assertEquals("alice@example.com", plugin.authProvider.currentAuthState().username)

        // Importing cookies for the same UID preserves alice's email as persisted username.
        fakeHttp.onGetDynamic("https://hanime1.me/") {
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://hanime1.me/",
                body = """<html><a href="/user/7001">me</a></html>""".toByteArray(),
            )
        }
        val sameUidImport = plugin.authProvider.importCookies(mapOf("PHPSESSID" to "s2"))
        assertEquals("alice@example.com", sameUidImport.username)
        assertEquals("alice@example.com", plugin.authProvider.currentAuthState().username)

        // Importing cookies for a different UID drops alice's email and persists the new UID label.
        fakeHttp.onGetDynamic("https://hanime1.me/") {
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://hanime1.me/",
                body = """<html><a href="/user/8002">me</a></html>""".toByteArray(),
            )
        }
        val otherUidImport = plugin.authProvider.importCookies(mapOf("PHPSESSID" to "s3"))
        assertEquals("UID 8002", otherUidImport.username)
        assertEquals("UID 8002", store.getUsername(SiteId.HANIME1))
        assertEquals("UID 8002", plugin.authProvider.currentAuthState().username)
    }

    @Test
    fun `r34v and hanime1 reject foreign detail hosts and anonymous r34v PHPSESSID`() = runTest {
        val r34Store = InMemorySiteSessionStore().apply {
            saveCookies(SiteId.R34V, mapOf("PHPSESSID" to "guest_cookie_only"))
        }
        val r34 = R34vSitePlugin(FakeHttpClientAdapter(), r34Store, rateLimitBackoffMs = 0L)
        assertFalse(r34.authProvider.currentAuthState().isAuthenticated)
        assertTrue(runCatching { r34.videoSource.loadVideoDetail("https://evil.example/video/1/") }.isFailure)

        val hanime = HanimeSitePlugin(FakeHttpClientAdapter(), InMemorySiteSessionStore(), rateLimitBackoffMs = 0L)
        assertTrue(runCatching { hanime.videoSource.loadVideoDetail("https://evil.example/watch?v=1") }.isFailure)
    }

    @Test
    fun `r34v distinguishes rate limits and 403 blocks from genuine login walls`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val plugin = R34vSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)

        // 1. HTTP 429 must throw RateLimited with route-switch guidance (never AuthRequired).
        fakeHttp.onGetDynamic("https://rule34video.com/latest-updates/") { req ->
            SiteHttpResponse(
                code = 429,
                finalUrl = req.url,
                headers = mapOf("Retry-After" to listOf("25")),
                body = "Too Many Requests".toByteArray(),
            )
        }
        val err429 = runCatching { plugin.feedSource.loadFeed(FeedRequest(SiteId.R34V)) }.exceptionOrNull()
        assertTrue("Expected RateLimited on 429, got $err429", err429 is SiteException.RateLimited)
        assertEquals(25L, (err429 as SiteException.RateLimited).retryAfterSeconds)
        assertTrue(err429.message.contains("限流"))
        assertTrue(err429.message.contains("路线") || err429.message.contains("节点"))

        // 2. HTTP 200 soft rate-limit page WITH global header login modal (`id="login_username"`)
        // must throw RateLimited rather than AuthRequired — both before and after login.
        val softRateLimitWithHeaderModal = """
            <html>
            <head><title>Error 1015 - You are being rate limited</title></head>
            <body>
                <header><div class="popup"><form><input id="login_username" name="username" /></form></div></header>
                <main><h1>You are being rate limited</h1><p>Too many requests from your IP.</p></main>
            </body>
            </html>
        """.trimIndent()
        fakeHttp.onGetDynamic("https://rule34video.com/latest-updates/") { req ->
            SiteHttpResponse(code = 200, finalUrl = req.url, body = softRateLimitWithHeaderModal.toByteArray())
        }
        val softGuestErr = runCatching { plugin.feedSource.loadFeed(FeedRequest(SiteId.R34V)) }.exceptionOrNull()
        assertTrue("Guest soft rate limit must be RateLimited, got $softGuestErr", softGuestErr is SiteException.RateLimited)
        val softGuestMsg = (softGuestErr as SiteException.RateLimited).message
        assertTrue(softGuestMsg.contains("限流"))
        assertTrue(softGuestMsg.contains("路线") || softGuestMsg.contains("节点"))

        // Signed-in session hitting the same rate-limit page still reports RateLimited cleanly.
        store.storeSessionSnapshot(
            siteId = SiteId.R34V,
            cookies = mapOf("PHPSESSID" to "authed_sess"),
            secrets = mapOf("r34v_logged_in" to "1"),
        )
        val softAuthedErr = runCatching { plugin.feedSource.loadFeed(FeedRequest(SiteId.R34V)) }.exceptionOrNull()
        assertTrue("Authed soft rate limit must be RateLimited, got $softAuthedErr", softAuthedErr is SiteException.RateLimited)

        // 3. HTTP 403 rate-limit page maps to RateLimited; plain 403 maps to Forbidden (not AuthRequired).
        fakeHttp.onGetDynamic("https://rule34video.com/video/4031/demo/") { req ->
            SiteHttpResponse(
                code = 403,
                finalUrl = req.url,
                body = "<html><body><h1>Error 1015</h1><p>You are being rate limited</p></body></html>".toByteArray(),
            )
        }
        val detail403Rate = runCatching { plugin.videoSource.loadVideoDetail("https://rule34video.com/video/4031/demo/") }.exceptionOrNull()
        assertTrue("403 rate-limit body must map to RateLimited, got $detail403Rate", detail403Rate is SiteException.RateLimited)

        fakeHttp.onGetDynamic("https://rule34video.com/video/4032/demo/") { req ->
            SiteHttpResponse(code = 403, finalUrl = req.url, body = "<html><body>Forbidden</body></html>".toByteArray())
        }
        val detail403Plain = runCatching { plugin.videoSource.loadVideoDetail("https://rule34video.com/video/4032/demo/") }.exceptionOrNull()
        assertTrue("Plain 403 must map to Forbidden, got $detail403Plain", detail403Plain is SiteException.Forbidden)
        assertFalse((detail403Plain as SiteException.Forbidden).isChallenge)

        // 4. Blank 200 response (dropped by rate limiter) must map to RateLimited, not AuthRequired.
        fakeHttp.onGetDynamic("https://rule34video.com/video/4033/demo/") { req ->
            SiteHttpResponse(code = 200, finalUrl = req.url, body = ByteArray(0))
        }
        val blankErr = runCatching { plugin.videoSource.loadVideoDetail("https://rule34video.com/video/4033/demo/") }.exceptionOrNull()
        assertTrue("Blank 200 must map to RateLimited, got $blankErr", blankErr is SiteException.RateLimited)

        // 5. Genuine login redirect or explicit members-only login wall still maps to AuthRequired.
        fakeHttp.onGetDynamic("https://rule34video.com/for-you/") {
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://rule34video.com/login/",
                body = """<html><head><title>Log in</title></head><body><form><input id="login_username" /></form></body></html>""".toByteArray(),
            )
        }
        val loginRedirectErr = runCatching {
            plugin.feedSource.loadFeed(FeedRequest(SiteId.R34V, section = "foryou"))
        }.exceptionOrNull()
        assertTrue("Login redirect must map to AuthRequired, got $loginRedirectErr", loginRedirectErr is SiteException.AuthRequired)

        fakeHttp.onGetDynamic("https://rule34video.com/video/4034/private/") { req ->
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                body = """
                    <html><body>
                    <header><div class="popup"><form><input id="login_username" /></form></div></header>
                    <main><p>This is a private video. Please log in to watch.</p></main>
                    </body></html>
                """.trimIndent().toByteArray(),
            )
        }
        val privateDetailErr = runCatching {
            plugin.videoSource.loadVideoDetail("https://rule34video.com/video/4034/private/")
        }.exceptionOrNull()
        assertTrue("Private video login prompt must map to AuthRequired, got $privateDetailErr", privateDetailErr is SiteException.AuthRequired)

        // 6. Rate-limit error returned during login POST maps to RateLimited rather than AuthRequired.
        fakeHttp.onGetDynamic("https://rule34video.com/login/") { req ->
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                body = """<form><input name="remember_me_csrf_token" value="tok_rl" /></form>""".toByteArray(),
            )
        }
        fakeHttp.onPost("https://rule34video.com/login/") { req ->
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                body = """<html><body><div class="generic-error">Too many requests, please slow down.</div></body></html>""".toByteArray(),
            )
        }
        val loginRateErr = runCatching { plugin.authProvider.loginWithCredentials("alice", "pw") }.exceptionOrNull()
        assertTrue("Login POST rate limit must map to RateLimited, got $loginRateErr", loginRateErr is SiteException.RateLimited)
    }

    @Test
    fun `hanime1 supports challenge verification, separates cf_clearance from account cookies, and verifies fallback page`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)

        assertTrue(plugin.descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION))
        assertTrue(plugin.descriptor.networkProfile.useBrowserChallengeHtml)
        val mode = plugin.authProvider.mode as AuthMode.WebViewCookie
        assertEquals(setOf("hanime1_session"), mode.requiredCookies)
        assertFalse("cf_clearance" in mode.requiredCookies)

        // Having only cf_clearance (without a real session cookie) must never count as authenticated.
        store.saveCookies(SiteId.HANIME1, mapOf("cf_clearance" to "cf-only"))
        store.saveSecret(SiteId.HANIME1, "hanime_session_ok", "1")
        store.saveSecret(SiteId.HANIME1, "hanime_user_id", "4242")
        assertFalse(plugin.authProvider.currentAuthState().isAuthenticated)
        assertTrue(
            runCatching { plugin.authProvider.importCookies(mapOf("cf_clearance" to "cf-only")) }
                .exceptionOrNull() is SiteException.AuthRequired,
        )

        // Verified-page fallback rejects challenge HTML, anonymous pages, and foreign hosts,
        // and accepts an authenticated official page while keeping cf_clearance out of account cookies.
        store.clearSite(SiteId.HANIME1)
        val candidate = mapOf("hanime1_session" to "sess-99", "cf_clearance" to "cf-99")
        val challengeErr = runCatching {
            plugin.authProvider.importCookiesFromVerifiedPage(
                candidate,
                "https://hanime1.me/",
                "<html><title>Just a moment...</title></html>",
            )
        }.exceptionOrNull()
        assertTrue(challengeErr is SiteException.Forbidden && challengeErr.isChallenge)

        val anonErr = runCatching {
            plugin.authProvider.importCookiesFromVerifiedPage(candidate, "https://hanime1.me/", "<html><body>guest</body></html>")
        }.exceptionOrNull()
        assertTrue(anonErr is SiteException.AuthRequired)

        val foreignErr = runCatching {
            plugin.authProvider.importCookiesFromVerifiedPage(candidate, "https://evil.example/", """<a href="/user/777">me</a>""")
        }.exceptionOrNull()
        assertTrue(foreignErr is SiteException.AuthRequired)

        val verified = plugin.authProvider.importCookiesFromVerifiedPage(
            candidate,
            "https://hanime1.me/",
            """<html><body><a href="/user/777">me</a></body></html>""",
        )
        assertTrue(verified.isAuthenticated)
        assertEquals("UID 777", verified.username)
        assertEquals("sess-99", store.getCookies(SiteId.HANIME1)["hanime1_session"])
        assertNull(store.getCookies(SiteId.HANIME1)["cf_clearance"])

        // Credential login reuses the stored ChallengeSession's cf_clearance and browser UA.
        store.saveChallengeSession(
            SiteId.HANIME1,
            com.raven.app.core.sitespi.ChallengeSession(
                clearanceCookie = "cf-from-challenge",
                userAgent = "CustomWebViewUA/1.0",
                issuingOrigin = "https://hanime1.me/",
                secChUa = "\"Chromium\";v=\"130\"",
            ),
        )
        var loggedIn = false
        fakeHttp.onGetDynamic("https://hanime1.me/login") { req ->
            assertTrue(req.headers["Cookie"].orEmpty().contains("cf_clearance=cf-from-challenge"))
            assertEquals("CustomWebViewUA/1.0", req.headers["User-Agent"])
            assertEquals("\"Chromium\";v=\"130\"", req.headers["Sec-CH-UA"])
            if (!loggedIn) {
                SiteHttpResponse(200, req.url, body = """<form><input name="_token" value="tok_cf" /></form>""".toByteArray())
            } else {
                SiteHttpResponse(404, req.url, body = """<a href="/user/888">me</a>""".toByteArray())
            }
        }
        fakeHttp.onPost("https://hanime1.me/login") { req ->
            loggedIn = true
            SiteHttpResponse(
                200,
                req.url,
                headers = mapOf("Set-Cookie" to listOf("hanime1_session=s_cf; Path=/")),
                body = "ok".toByteArray(),
            )
        }
        val authed = plugin.authProvider.loginWithCredentials("user@hanime.test", "pw")
        assertTrue(authed.isAuthenticated)
        assertEquals("s_cf", store.getCookies(SiteId.HANIME1)["hanime1_session"])
        assertNull(store.getCookies(SiteId.HANIME1)["cf_clearance"])
    }
}
