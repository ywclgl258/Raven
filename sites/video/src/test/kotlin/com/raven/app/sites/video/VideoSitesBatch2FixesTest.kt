package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpResponse
import java.net.URI
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSitesBatch2FixesTest {
    // ==================== SHARED HELPERS ====================

    @Test
    fun `ddos guard exemption follows page content and real cloudflare challenges still win`() {
        assertFalse(
            VideoSiteSupport.isChallengeHtml(
                """<html><body>DDoS-Guard<script src="/cdn-cgi/challenge-platform/x.js"></script><div class="grid">ok</div></body></html>""",
            ),
        )
        assertTrue(VideoSiteSupport.isChallengeHtml("<html><body>DDoS-Guard check</body></html>"))
        assertTrue(
            VideoSiteSupport.isChallengeHtml(
                """<html><head><title>Just a moment...</title></head><body><main>wait</main></body></html>""",
            ),
        )
        assertTrue(
            VideoSiteSupport.isChallengeHtml(
                """<html><head><title>Checking your browser</title></head><body><div class="grid"></div></body></html>""",
            ),
        )
    }

    @Test
    fun `path segments keep plus signs literal instead of decoding them as spaces`() {
        assertEquals(
            listOf("a+b", "c d"),
            VideoSiteSupport.pathSegments(URI("https://example.test/a+b/c%20d")),
        )
    }

    // ==================== ROUVIDEO ====================

    @Test
    fun `rouvideo treats nav-only v links with empty markers as empty and falls back from series tag 404`() = runTest {
        assertTrue(
            RouvideoSitePlugin.looksEmpty(
                Jsoup.parse("""<a href="/v/aaaaaaaaaaaaaaaa1111">nav</a><div>沒有找到相關影片</div>"""),
            ),
        )
        assertFalse(
            RouvideoSitePlugin.looksEmpty(
                Jsoup.parse("""<a href="/v/aaaaaaaaaaaaaaaa1111"><img src="/1.jpg"/><h3>Clip</h3></a>"""),
            ),
        )

        val tag = "abcdefghijklmnop1234"
        assertEquals(
            "https://rou.video/s/$tag",
            RouvideoSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.ROUVIDEO, query = tag, scope = SearchScope.TAG),
            ),
        )

        val http = FakeHttpClientAdapter()
        http.onGet("https://rou.video/s/$tag", code = 404, body = "Not found")
        http.onGet(
            "https://rou.video/v?tag=$tag",
            body = """<html><body><a href="/v/aaaaaaaaaaaaaaaa1111"><img src="/1.jpg"/><h3>Tag Clip</h3></a></body></html>""",
        )
        val plugin = RouvideoSitePlugin(http, rateLimitBackoffMs = 0L)
        val fallback = plugin.searchSource.search(
            FeedRequest(SiteId.ROUVIDEO, query = tag, scope = SearchScope.TAG),
        )
        assertEquals(listOf("aaaaaaaaaaaaaaaa1111"), fallback.items.map { it.id })

        http.onGet("https://rou.video/search?q=missing", code = 404, body = "Not found")
        val empty = plugin.searchSource.search(
            FeedRequest(SiteId.ROUVIDEO, query = "missing", scope = SearchScope.ALL),
        )
        assertTrue(empty.items.isEmpty())
    }

    @Test
    fun `rouvideo feed and directory recognize passive challenge platform pages`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(
            "https://rou.video/v?tag=%E5%9B%BD%E4%BA%A7",
            body = """
                <html><body>
                <script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script>
                <a href="/v/aaaaaaaaaaaaaaaa1111"><img src="/1.jpg"/><h3>Tag Clip</h3></a>
                </body></html>
            """.trimIndent(),
        )
        http.onGet(
            "https://rou.video/cat",
            body = """
                <html><body>
                <script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script>
                <a href="/v?tag=%E5%9B%BD%E4%BA%A7">国产</a>
                </body></html>
            """.trimIndent(),
        )
        val plugin = RouvideoSitePlugin(http, rateLimitBackoffMs = 0L)
        val feed = plugin.searchSource.search(
            FeedRequest(SiteId.ROUVIDEO, query = "国产", scope = SearchScope.TAG),
        )
        assertEquals(listOf("aaaaaaaaaaaaaaaa1111"), feed.items.map { it.id })
        assertEquals(listOf("国产"), plugin.directorySource.loadDirectory("category").map { it.id })
    }

    // ==================== HANIME1 ====================

    @Test
    fun `hanime1 empty search with passive challenge platform is not treated as forbidden`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(
            "https://hanime1.me/search?query=missing",
            body = """
                <html><body>
                <script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script>
                <form action="/search"><input name="query" /></form>
                <div>沒有找到相關影片</div>
                </body></html>
            """.trimIndent(),
        )
        val plugin = HanimeSitePlugin(http, InMemorySiteSessionStore(), rateLimitBackoffMs = 0L)
        val page = plugin.searchSource.search(FeedRequest(SiteId.HANIME1, query = "missing"))
        assertTrue(page.items.isEmpty())
    }

    @Test
    fun `hanime1 preserves original tag and brand slugs and keeps author brand filter intact`() {
        val detail = HanimeSitePlugin.parseDetail(
            Jsoup.parse(
                """
                <h3 id="shareBtn-title">Motion</h3>
                <video id="player"><source src="https://v.hanime1.me/1-720p.mp4" size="720" type="video/mp4" /></video>
                <div class="single-video-tag">
                    <a href="?tags[]=Motion+Anime">Motion Anime</a>
                    <a href="?tags[]=NTR">NTR</a>
                    <a href="?tags[]=3D">3D</a>
                </div>
                <a id="video-artist-name" href="/search?brands[]=Pink+Pineapple">Pink Pineapple</a>
                """.trimIndent(),
            ),
            "https://hanime1.me/watch?v=1",
        )
        assertEquals(listOf("Motion Anime", "NTR", "3D"), detail.tags.map { it.slug })
        assertEquals(listOf("Motion Anime", "NTR", "3D"), detail.tags.map { it.label })
        assertEquals("Pink Pineapple", detail.authors.single().id)
        assertEquals("Pink Pineapple", detail.authors.single().name)
        assertTrue(detail.authors.single().url.contains("brands%5B%5D=Pink+Pineapple"))
        assertEquals("https", java.net.URI.create(detail.authors.single().url).scheme)
        assertTrue(HanimeSitePlugin.DESCRIPTOR.matchesMediaHost("vdownload.hembed.com"))
        assertTrue(HanimeSitePlugin.DESCRIPTOR.matchesMediaHost("cdn.hanime1.me"))

        val cards = HanimeSitePlugin.parseCards(
            Jsoup.parse(
                """
                <div class="video-item-container">
                    <a class="video-link" href="/watch?v=777">Watch</a>
                    <img class="main-thumb" src="https://cdn.hanime1.me/777.jpg" />
                    <div class="title">Brand Clip</div>
                    <div class="card-mobile-user">Pink Pineapple</div>
                </div>
                """.trimIndent(),
            ),
        )
        assertEquals("Pink Pineapple", cards.single().author?.id)
        assertTrue(cards.single().author?.url.orEmpty().contains("brands%5B%5D=Pink+Pineapple"))
        assertEquals("https", java.net.URI.create(requireNotNull(cards.single().author).url).scheme)

        val brandUrl = HanimeSitePlugin.resolveFeedUrl(
            FeedRequest(
                SiteId.HANIME1,
                query = "Pink Pineapple",
                scope = SearchScope.AUTHOR,
                advancedFilters = AdvancedSearchFilters(brand = "Unrelated Studio"),
            ),
        )
        assertTrue(brandUrl.contains("brands%5B%5D=Pink+Pineapple"))
        assertFalse(brandUrl.contains("Unrelated"))
    }

    @Test
    fun `hanime1 applies explicit sort consistently and encodes both duration bounds`() {
        val explicitViews = HanimeSitePlugin.resolveFeedUrl(
            FeedRequest(SiteId.HANIME1, section = "week", sort = FeedSort.VIEWS),
        )
        assertTrue(explicitViews.contains("sort=%E8%A7%80%E7%9C%8B%E6%AC%A1%E6%95%B8"))

        val sectionDefault = HanimeSitePlugin.resolveFeedUrl(
            FeedRequest(SiteId.HANIME1, section = "week", sort = FeedSort.POPULAR),
        )
        assertTrue(sectionDefault.contains("sort=%E6%9C%AC%E9%80%B1%E6%8E%92%E8%A1%8C"))

        val ranged = HanimeSitePlugin.resolveFeedUrl(
            FeedRequest(
                SiteId.HANIME1,
                query = "elf",
                advancedFilters = AdvancedSearchFilters(minDurationMinutes = 15, maxDurationMinutes = 25),
            ),
        )
        assertTrue(ranged.contains("duration=15+-+25+%E5%88%86%E9%90%98"))
    }

    // ==================== JAVMENU ====================

    @Test
    fun `javmenu empty search page with passive challenge platform and relaxed markers stays empty`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(
            "https://javmenu.com/search?wd=missing",
            body = """
                <html><body><main class="page-content"><p>找不到影片</p>
                <script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script></main></body></html>
            """.trimIndent(),
        )
        val plugin = JavMenuSitePlugin(http)
        val page = plugin.search(FeedRequest(SiteId.JAVMENU, query = "missing"))
        assertTrue(page.items.isEmpty())
    }

    @Test
    fun `javmenu accepts normalized query redirects and video-code detail redirects`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(
            "https://javmenu.com/search?wd=Sample+Code",
            body = javMenuListing("/DEMO-123"),
            finalUrl = "https://javmenu.com/zh/search?wd=sample+code",
        )
        http.onGet(
            "https://javmenu.com/search?wd=DEMO-123",
            body = """<h1 class="display-5">Sample Clip</h1><meta property="og:image" content="https://c0.jdbstatic.com/cover.jpg">""",
            finalUrl = "https://javmenu.com/DEMO-123",
        )
        val plugin = JavMenuSitePlugin(http)
        val normalized = plugin.search(FeedRequest(SiteId.JAVMENU, query = "Sample Code"))
        assertEquals("DEMO-123", normalized.items.single().id)

        val redirected = plugin.search(FeedRequest(SiteId.JAVMENU, query = "DEMO-123"))
        val item = redirected.items.single()
        assertEquals("DEMO-123", item.id)
        assertEquals("Sample Clip", item.title)
        assertEquals("https://c0.jdbstatic.com/cover.jpg", item.coverUrl)
    }

    @Test
    fun `javmenu directory page two returns empty on page one redirect or empty shell`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(
            "https://javmenu.com/rank/censored/actress?page=2",
            body = """<div class="page-content"></div>""",
            finalUrl = "https://javmenu.com/rank/censored/actress",
        )
        http.onGet(
            "https://javmenu.com/rank/censored/actress?page=3",
            body = """<div class="page-content"></div>""",
        )
        val plugin = JavMenuSitePlugin(http)
        assertTrue(plugin.loadDirectory("actors_censored", page = 2).isEmpty())
        assertTrue(plugin.loadDirectory("actors_censored", page = 3).isEmpty())
    }

    // ==================== R34V ====================

    @Test
    fun `r34v slugifies tag and model paths and falls back from missing scoped searches`() = runTest {
        assertEquals(
            "https://rule34video.com/tags/genshin-impact/",
            R34vSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.R34V, query = "Genshin Impact", scope = SearchScope.TAG),
            ),
        )
        assertEquals(
            "https://rule34video.com/tags/blue-mage/",
            R34vSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.R34V, query = "Blue Mage", scope = SearchScope.CHARACTER),
            ),
        )
        assertEquals(
            "https://rule34video.com/models/pink-pineapple/",
            R34vSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.R34V, query = "Pink Pineapple", scope = SearchScope.AUTHOR),
            ),
        )

        val http = FakeHttpClientAdapter()
        http.onGet("https://rule34video.com/tags/genshin-impact/", code = 403, body = "Forbidden")
        http.onGet(
            "https://rule34video.com/search/Genshin%20Impact/",
            body = r34vFeedHtml("3001", "Genshin Clip"),
        )
        val plugin = R34vSitePlugin(http, InMemorySiteSessionStore(), rateLimitBackoffMs = 0L)
        val fallback = plugin.searchSource.search(
            FeedRequest(SiteId.R34V, query = "Genshin Impact", scope = SearchScope.TAG),
        )
        assertEquals(listOf("3001"), fallback.items.map { it.id })

        http.onGet("https://rule34video.com/tags/missing-tag/", code = 404, body = "Not found")
        http.onGet("https://rule34video.com/search/missing-tag/", code = 404, body = "Not found")
        val empty = plugin.searchSource.search(
            FeedRequest(SiteId.R34V, query = "missing-tag", scope = SearchScope.TAG),
        )
        assertTrue(empty.items.isEmpty())
    }

    @Test
    fun `r34v empty content pages and passive challenge directory pages parse cleanly`() = runTest {
        val emptyFeed = R34vSitePlugin.parseFeed(
            """<html><body><div class="empty-content">No videos found</div></body></html>""",
            FeedRequest(SiteId.R34V, query = "missing"),
        )
        assertTrue(emptyFeed.items.isEmpty())

        val http = FakeHttpClientAdapter()
        http.onGet(
            "https://rule34video.com/latest-updates/",
            body = r34vFeedHtml("3002", "Challenge Feed").replace(
                "</body>",
                """<script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script></body>""",
            ),
        )
        http.onGet(
            "https://rule34video.com/top-characters/",
            body = """
                <html><body><script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script>
                <a href="/top-characters/blue-mage/">Blue Mage</a></body></html>
            """.trimIndent(),
        )
        val plugin = R34vSitePlugin(http, InMemorySiteSessionStore(), rateLimitBackoffMs = 0L)
        assertEquals("3002", plugin.feedSource.loadFeed(FeedRequest(SiteId.R34V)).items.single().id)
        assertEquals(listOf("blue-mage"), plugin.directorySource.loadDirectory("works", 1).map { it.id })

        assertNull(R34vSitePlugin.directoryUrl("works", 2))
        assertNull(R34vSitePlugin.directoryUrl("work:blue-mage", 2))
        assertEquals(
            "https://rule34video.com/top-characters/blue%20mage/",
            R34vSitePlugin.directoryUrl("work:blue mage", 1),
        )
    }

    // ==================== MISSAV ====================

    @Test
    fun `missav recognizes passive challenge feeds and handles author and all search 404s`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(
            "https://missav.ws/new",
            body = """
                <html><body><script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script>
                <div class="thumbnail group">
                    <a href="/abp-123"><img data-src="https://cdn.mrstcdn.store/abp-123.jpg" alt="ABP-123 Clip" /></a>
                    <div class="truncate"><a href="/abp-123">ABP-123 Clip</a></div>
                </div></body></html>
            """.trimIndent(),
        )
        val plugin = MissavSitePlugin(http, rateLimitBackoffMs = 0L)
        assertEquals(
            "abp-123",
            plugin.feedSource.loadFeed(FeedRequest(SiteId.MISSAV, section = "new")).items.single().id,
        )

        http.onGet("https://missav.ws/actresses/custom", code = 404, body = "Not found")
        http.onGet(
            "https://missav.ws/search/custom",
            body = """
                <html><body><div class="thumbnail group">
                    <a href="/xyz-456"><img data-src="https://cdn.mrstcdn.store/xyz-456.jpg" alt="XYZ-456 Clip" /></a>
                    <div class="truncate"><a href="/xyz-456">XYZ-456 Clip</a></div>
                </div></body></html>
            """.trimIndent(),
        )
        val authorFallback = plugin.searchSource.search(
            FeedRequest(SiteId.MISSAV, query = "custom", scope = SearchScope.AUTHOR),
        )
        assertEquals(listOf("xyz-456"), authorFallback.items.map { it.id })

        http.onGet("https://missav.ws/search/missing", code = 404, body = "Not found")
        val empty = plugin.searchSource.search(
            FeedRequest(SiteId.MISSAV, query = "missing", scope = SearchScope.ALL),
        )
        assertTrue(empty.items.isEmpty())
    }

    @Test
    fun nativeSearchResponseMatchesKotlinBeforeAndAfterInvalidIdsAreRemoved() {
        val search = MissavRecombeeSearch(FakeHttpClientAdapter())
        val origin = "https://cdn.example.org"
        val rows = listOf(
            """{"id":" sample-12-chinese-subtitle ","values":{"title":"Original","title_zh":"本地化","duration":"7029",
                "has_chinese_subtitle":true,"is_uncensored_leak":true}}""",
            """{"id":"sample-13-uncensored-leak","values":{"title_zh":" ","title":"Original","duration":0,
                "is_uncensored_leak":"true"}}""",
            """{"id":"sample-14-english-subtitle","values":{"duration":"n/a"}}""",
            """{"id":"sample-14-english-subtitle"}""",
        ) + List(MissavRecombeeSearch.PAGE_SIZE - 4) { """{"id":"bad"}""" }
        val body = """{"recommId":"page-two","recomms":[${rows.joinToString(",")}]}"""
        val expected = search.kotlinResponse(body, origin, emptyList())
        assertEquals("page-two", expected.recommId)
        assertTrue(expected.page.hasMore)
        assertEquals(4, expected.page.items.size)
        assertEquals("SAMPLE-12 本地化", expected.page.items.first().title)
        assertEquals("中文字幕", expected.page.items.first().extra["badge"])
        assertEquals(0, expected.page.items[1].durationSeconds)
        assertNull(expected.page.items[2].durationSeconds)
        assertEquals(expected.page.items[2], expected.page.items[3])
        for (payload in listOf(body, """{"recomms":[]}""", """{"recommId":"empty"}""")) {
            val native = search.nativeResponse(payload, origin, emptyList())
            if (RustParsers.available) {
                assertEquals(search.kotlinResponse(payload, origin, emptyList()), checkNotNull(native))
            } else {
                assertNull(native)
            }
        }
    }

    @Test
    fun `missav recombee stops missing page two and keeps hasMore from raw count`() = runTest {
        val html = """
            <div x-data="{ cdnUrl(path) { return `https://cdn.mrstcdn.store${'$'}{path}` } }"></div>
            <script>window.recombeeClient=new L.ApiClient("missav-db","pub-token-fixture-value",{baseUri:"client-rapi-missav.missav.media"});</script>
        """.trimIndent()
        val cacheMissHttp = FakeHttpClientAdapter()
        val cacheMiss = MissavRecombeeSearch(cacheMissHttp).searchPage(
            query = "query",
            page = 2,
            html = html,
            assetOrigin = "https://missav.ws",
            mirrors = emptyList(),
        )
        assertTrue(cacheMiss.items.isEmpty())
        assertFalse(cacheMiss.hasMore)
        assertTrue(cacheMissHttp.requests.isEmpty())

        val http = FakeHttpClientAdapter()
        val valid = (1..23).joinToString(",") { """{"id":"vid-$it","values":{"title":"Clip $it","duration":60}}""" }
        http.onMatching(
            predicate = { req -> req.url.startsWith("https://client-rapi-missav.missav.media/missav-db/search/users/") },
            responder = { req ->
                SiteHttpResponse(
                    code = 200,
                    finalUrl = req.url,
                    body = """{"recommId":"rec-1","recomms":[$valid,{"id":"bad","values":{}}]}""".toByteArray(),
                )
            },
        )
        val result = MissavRecombeeSearch(http).searchPage(
            query = "query",
            page = 1,
            html = html,
            assetOrigin = "https://missav.ws",
            mirrors = emptyList(),
        )
        assertEquals(23, result.items.size)
        assertTrue(result.hasMore)
    }

    // ==================== PORNHUB ====================

    @Test
    fun `pornhub author search falls back to keyword search and never hits pornstars`() = runTest {
        assertEquals(
            "https://www.pornhub.com/video/search?search=%E4%B8%AD%E6%96%87%E5%90%8D",
            PornhubSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.PORNHUB, query = "中文名", scope = SearchScope.AUTHOR),
            ),
        )
        assertTrue(
            PornhubSitePlugin.resolveAuthorCandidateUrls(
                FeedRequest(SiteId.PORNHUB, query = "中文名", scope = SearchScope.AUTHOR),
            ).isEmpty(),
        )
        assertEquals(
            "https://www.pornhub.com/video/search?search=cosplay",
            PornhubSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.PORNHUB, query = "cosplay", scope = SearchScope.TAG),
            ),
        )

        val http = FakeHttpClientAdapter()
        http.onGet(
            "https://www.pornhub.com/video/search?search=%E4%B8%AD%E6%96%87%E5%90%8D",
            body = """
                <ul id="videoSearchResult">
                    <li class="pcVideoListItem" data-video-vkey="phcn00001">
                        <a href="/view_video.php?viewkey=phcn00001" title="CN Clip">
                            <img data-thumb_url="https://di.phncdn.com/cn.jpg" src="data:image/gif;base64,R0lGOD" />
                        </a>
                        <span class="title"><a href="/view_video.php?viewkey=phcn00001" title="CN Clip">CN Clip</a></span>
                    </li>
                </ul>
            """.trimIndent(),
        )
        val plugin = PornhubSitePlugin(http, rateLimitBackoffMs = 0L)
        val page = plugin.searchSource.search(
            FeedRequest(SiteId.PORNHUB, query = "中文名", scope = SearchScope.AUTHOR),
        )
        assertEquals("phcn00001", page.items.single().id)
        assertTrue(http.requests.none { it.url.contains("/pornstars") })

        val emptyHttp = FakeHttpClientAdapter()
        emptyHttp.onGet(
            "https://www.pornhub.com/video/search?search=ghost-user",
            body = """<div class="noVideos">No results found</div>""",
        )
        val empty = PornhubSitePlugin(emptyHttp, rateLimitBackoffMs = 0L).searchSource.search(
            FeedRequest(SiteId.PORNHUB, query = "ghost-user", scope = SearchScope.AUTHOR),
        )
        assertTrue(empty.items.isEmpty())
        assertTrue(emptyHttp.requests.none { it.url.contains("/pornstars") })
    }

    @Test
    fun `pornhub empty detection ignores recommendation shelves and recognizes passive challenge pages`() = runTest {
        val shelfDoc = Jsoup.parse(
            """
            <div id="videoSearchResult"></div>
            <div class="recommendations">
                <li class="pcVideoListItem" data-video-vkey="phrec00001">
                    <a href="/view_video.php?viewkey=phrec00001" title="Recommended"><img src="https://di.phncdn.com/r.jpg" /></a>
                </li>
            </div>
            <div class="noVideos">No results found</div>
            """.trimIndent(),
            "https://www.pornhub.com/video/search?search=missing",
        )
        assertTrue(PornhubSitePlugin.parseCards(shelfDoc).isEmpty())
        assertTrue(PornhubSitePlugin.looksEmpty(shelfDoc))

        val http = FakeHttpClientAdapter()
        http.onGet(
            "https://www.pornhub.com/video?o=cm",
            body = """
                <html><body><script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script>
                <ul><li class="pcVideoListItem" data-video-vkey="phnew00001">
                    <a href="/view_video.php?viewkey=phnew00001" title="New Clip"><img data-image="https://di.phncdn.com/n.jpg" /></a>
                    <span class="title"><a href="/view_video.php?viewkey=phnew00001" title="New Clip">New Clip</a></span>
                </li></ul></body></html>
            """.trimIndent(),
        )
        val plugin = PornhubSitePlugin(http, rateLimitBackoffMs = 0L)
        assertEquals(
            "phnew00001",
            plugin.feedSource.loadFeed(FeedRequest(SiteId.PORNHUB, section = "newest")).items.single().id,
        )
    }

    // ==================== LEAKGALLERY ====================

    @Test
    fun `leakgallery recognizes empty angular search and tag pages and falls back on tag 404`() = runTest {
        assertTrue(
            LeakGalleryParser.recognizesPage(
                """<app-search></app-search><script id="ng-state" type="application/json">{}</script>""",
            ),
        )
        val emptySearch = Jsoup.parse(
            """<app-search></app-search><script id="ng-state" type="application/json">{}</script>""",
            "https://leakgallery.com/search/missing",
        )
        assertTrue(LeakGalleryParser.feed(emptySearch).isEmpty())
        val emptyTag = Jsoup.parse(
            """<app-tag></app-tag><script id="ng-state" type="application/json">{}</script>""",
            "https://leakgallery.com/tag/missing",
        )
        assertTrue(LeakGalleryParser.feed(emptyTag).isEmpty())

        val http = FakeHttpClientAdapter()
        http.onGet("https://leakgallery.com/tag/genshin-impact", code = 404, body = "Not found")
        http.onGet("https://leakgallery.com/search/genshin%20impact", body = leakAlbum())
        val plugin = LeakGallerySitePlugin(http)
        val fallback = plugin.searchSource.search(
            FeedRequest(SiteId.LEAKGALLERY, query = "genshin impact", scope = SearchScope.TAG),
        )
        assertEquals(listOf("101"), fallback.items.map { it.id })
        assertEquals(
            listOf(
                "https://leakgallery.com/tag/genshin-impact",
                "https://leakgallery.com/search/genshin%20impact",
            ),
            http.requests.map { it.url },
        )

        http.onGet("https://leakgallery.com/search/missing", code = 404, body = "Not found")
        val empty = plugin.searchSource.search(
            FeedRequest(SiteId.LEAKGALLERY, query = "missing", scope = SearchScope.ALL),
        )
        assertTrue(empty.items.isEmpty())
    }

    // ==================== XASIAT & JAVGURU ====================

    @Test
    fun `xasiat accepts kvs empty text and normalized search redirects without scraping sidebars`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(
            "https://www.xasiat.com/search/cloud/",
            body = """
                <div class="list-videos"><div class="empty">There is no data in this list.</div></div>
                <aside><a href="/videos/99/side/"><img src="/s.jpg" /><h2>Sidebar</h2></a></aside>
            """.trimIndent(),
        )
        http.onGet(
            "https://www.xasiat.com/search/Cloud%20Computing/",
            body = xasiatHtml(),
            finalUrl = "https://www.xasiat.com/search/cloud-computing/",
        )
        http.onGet("https://www.xasiat.com/search/missing/", code = 404, body = "Not found")
        val plugin = XasiatSitePlugin(http)
        assertTrue(
            plugin.searchSource!!.search(FeedRequest(SiteId.XASIAT, query = "cloud")).items.isEmpty(),
        )
        val redirected = plugin.searchSource!!.search(
            FeedRequest(SiteId.XASIAT, query = "Cloud Computing"),
        )
        assertEquals(listOf("18"), redirected.items.map { it.id })
        assertTrue(
            plugin.searchSource!!.search(FeedRequest(SiteId.XASIAT, query = "missing")).items.isEmpty(),
        )
    }

    @Test
    fun `javguru accepts wordpress search redirects and skips sidebar cards on no results`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(
            "https://jav.guru/?s=sample+query",
            body = javGuruHtml(),
            finalUrl = "https://jav.guru/search/sample-query/",
        )
        http.onGet(
            "https://jav.guru/?s=missing",
            body = """
                <div class="inside-article"><p>Sorry, but nothing matched your search terms.</p></div>
                <aside><article><a href="/42/sidebar/"><img src="/s.jpg" /><h2>Sidebar</h2></a></article></aside>
            """.trimIndent(),
        )
        http.onGet("https://jav.guru/?s=gone", code = 404, body = "Not found")
        val plugin = JavGuruSitePlugin(http)
        val redirected = plugin.searchSource!!.search(FeedRequest(SiteId.JAV_GURU, query = "sample query"))
        assertEquals(listOf("42"), redirected.items.map { it.id })
        assertTrue(plugin.searchSource!!.search(FeedRequest(SiteId.JAV_GURU, query = "missing")).items.isEmpty())
        assertTrue(plugin.searchSource!!.search(FeedRequest(SiteId.JAV_GURU, query = "gone")).items.isEmpty())
    }

    // ==================== MXFUNS ====================

    @Test
    fun `mxfuns round trips dashed and slash search terms and accepts normalized redirects`() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = MxFunsSitePlugin(http)
        val resolver = requireNotNull(plugin.linkResolver)

        val dashes = "-------------"
        val dashed = resolver.resolve("https://www.mxfuns.com/search/Re%2DZero$dashes.html") as ResolvedLink.Feed
        assertEquals("Re-Zero", dashed.request.query)
        assertEquals(1, dashed.request.page)
        assertEquals(
            "https://www.mxfuns.com/search/Re%2DZero$dashes.html",
            resolver.canonicalize("https://www.mxfuns.com/search/Re-Zero$dashes.html"),
        )
        val trailing = resolver.resolve("https://www.mxfuns.com/search/Re%2D$dashes.html") as ResolvedLink.Feed
        assertEquals("Re-", trailing.request.query)
        val slash = resolver.resolve("https://www.mxfuns.com/search/a%2Fb----------3---.html") as ResolvedLink.Feed
        assertEquals("a/b", slash.request.query)
        assertEquals(3, slash.request.page)

        http.onGet(
            "https://www.mxfuns.com/search/Re%2DZero$dashes.html",
            body = """
                <ul class="stui-vodlist">
                    <a href="/anime/ab12.html" title="Re Zero" data-original="//as.cfhls.top/upload/1.jpg"></a>
                </ul>
            """.trimIndent(),
            finalUrl = "https://www.mxfuns.com/search/re-zero$dashes.html",
        )
        val search = plugin.searchSource!!.search(FeedRequest(SiteId.MXFUNS, query = "Re-Zero"))
        assertEquals(listOf("ab12"), search.items.map { it.id })

        http.onGet(
            "https://www.mxfuns.com/search/missing$dashes.html",
            body = """<html><body><script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script><div>暫無相關內容</div></body></html>""",
        )
        val empty = plugin.searchSource!!.search(FeedRequest(SiteId.MXFUNS, query = "missing"))
        assertTrue(empty.items.isEmpty())
    }

    // ==================== HOHOJ, COSPIE, HUAZI ====================

    @Test
    fun `hohoj exposes newest search sort and accepts empty pages without video list shell`() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = HohojSitePlugin(http)
        assertTrue(FeedSort.NEWEST in plugin.searchSource.supportedSearchSorts(SearchScope.ALL))
        assertTrue(
            FeedSort.NEWEST in plugin.feedSource.supportedSorts(FeedRequest(SiteId.HOHOJ, query = "x")),
        )

        http.onGet(
            "https://hohoj.tv/search?text=missing",
            body = """<html><body><script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script><div>找不到相關影片</div></body></html>""",
        )
        val page = plugin.searchSource.search(FeedRequest(SiteId.HOHOJ, query = "missing"))
        assertTrue(page.items.isEmpty())
    }

    @Test
    fun `cospie accepts empty search without grid and normalizes default sort in pagination`() = runTest {
        val page1 = Jsoup.parse(
            """<a href="/?page=2&amp;q=sample&amp;sort=new">Next</a>""",
            "https://cospie.xyz/?q=sample",
        )
        assertEquals(2, CospieParser.nextPage(page1))

        val page1Sorted = Jsoup.parse(
            """<a href="/?page=2&amp;q=sample">Next</a>""",
            "https://cospie.xyz/?q=sample&amp;sort=new",
        )
        assertEquals(2, CospieParser.nextPage(page1Sorted))

        val http = FakeHttpClientAdapter()
        http.onGet(
            "https://cospie.xyz/?q=missing",
            body = """<html><body><script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script><div>找不到相关内容</div></body></html>""",
        )
        val plugin = CospieSitePlugin(http, InMemorySiteSessionStore())
        val empty = plugin.searchSource.search(FeedRequest(SiteId.COSPIE, query = "missing"))
        assertTrue(empty.items.isEmpty())
    }

    @Test
    fun `huazi reports html challenge responses as forbidden and accepts empty null lists`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(
            "https://www.huazidm.com/api/catalog/items?typeId=20&page=1&pageSize=24",
            body = """<html><head><title>Just a moment...</title></head><body></body></html>""",
        )
        val plugin = HuaziSitePlugin(http)
        val challenge = runCatching {
            plugin.feedSource!!.loadFeed(FeedRequest(SiteId.HUAZIDM, "20"))
        }.exceptionOrNull()
        assertTrue(challenge is SiteException.Forbidden && challenge.isChallenge)

        val emptyHttp = FakeHttpClientAdapter()
        emptyHttp.onGet(
            "https://www.huazidm.com/api/catalog/items?typeId=20&page=1&pageSize=24",
            body = """{"page":1,"pageSize":24,"total":0,"list":null}""",
        )
        val empty = HuaziSitePlugin(emptyHttp).feedSource!!.loadFeed(FeedRequest(SiteId.HUAZIDM, "20"))
        assertTrue(empty.items.isEmpty())
        assertEquals(1, empty.totalPages)

        val omittedHttp = FakeHttpClientAdapter()
        omittedHttp.onGet(
            "https://www.huazidm.com/api/catalog/items?typeId=20&page=1&pageSize=24",
            body = """{"page":1,"pageSize":24,"total":0}""",
        )
        val omitted = HuaziSitePlugin(omittedHttp).feedSource!!.loadFeed(FeedRequest(SiteId.HUAZIDM, "20"))
        assertTrue(omitted.items.isEmpty())

        val brokenHttp = FakeHttpClientAdapter()
        brokenHttp.onGet(
            "https://www.huazidm.com/api/catalog/items?typeId=20&page=1&pageSize=24",
            body = """{"page":1,"pageSize":24,"total":5,"list":null}""",
        )
        val broken = runCatching {
            HuaziSitePlugin(brokenHttp).feedSource!!.loadFeed(FeedRequest(SiteId.HUAZIDM, "20"))
        }.exceptionOrNull()
        assertTrue(broken is SiteException.ParseError)
    }

    // ==================== FIXTURES ====================

    private fun javMenuListing(path: String) = """
        <div class="page-content">
          <div class="category-page video-list-item">
            <div class="card my-1">
              <a href="$path"><img src="/cover.jpg"></a>
              <div class="card-body"><h5 class="card-title">Sample &amp; Clip</h5></div>
            </div>
          </div>
        </div>
    """.trimIndent()

    private fun r34vFeedHtml(id: String, title: String) = """
        <html><body>
        <div class="thumbs">
            <div data-video-card-id="$id" class="item thumb">
                <a class="th" href="/video/$id/sample/"><img class="thumb" src="/thumbs/$id.jpg" alt="$title" /></a>
                <div class="thumb_title">$title</div>
            </div>
        </div>
        <nav class="fs-pager"><button class="page-of">Page 1 of 1</button></nav>
        </body></html>
    """.trimIndent()

    private fun xasiatHtml() = """
        <div class="list-videos"><div class="item">
          <a href="/videos/18/sample/"><img data-original="//pic.xascdn.li/thumb.jpg" alt="Clip"><span class="duration">03:02</span></a>
        </div></div><a href="/latest-updates/2/">2</a>
    """.trimIndent()

    private fun javGuruHtml() = """
        <article><div class="grid1"><a href="/42/sample/"><img data-src="//img.jav.guru/a.jpg" src="/blank.jpg"></a>
        <h2><a href="/42/sample/">Rain &amp; Clouds</a></h2></div></article>
        <a href="/page/3/">3</a>
    """.trimIndent()

    private fun leakAlbum(): String = """
        <app-medias-album><div id="scroller">
          <a class="media-content" href="/creator/demo-101">
            <div class="thumbnail-container"><img src="https://cdn.leakgallery.com/samples/cover.jpg"></div>
            <p class="media-title">Example &amp; Clip</p>
          </a>
        </div></app-medias-album>
        <script id="ng-state" type="application/json">{"search":[{"id":101,"is_video":true,"duration":67,"caption_title":"Example & Clip","thumbnail_path":"samples/cover.jpg"}]}</script>
    """.trimIndent()
}
