package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class R34vAndHanimeSitePluginTest {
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
}
