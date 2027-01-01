package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HanimeSitePluginTest {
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
    fun `hanime1 fails over to hanimeone mirror on 403 while keeping canonical primary urls`() = runTest {
        assertEquals(listOf("hanime1.me", "hanimeone.me"), HanimeSitePlugin.DESCRIPTOR.allHosts)
        assertTrue(SiteCapability.MIRRORS in HanimeSitePlugin.DESCRIPTOR.capabilities)
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        var nowMs = 1_000L
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L, clockMs = { nowMs })

        fakeHttp.onMatching({ it.url.startsWith("https://hanime1.me/search?") }) { req ->
            SiteHttpResponse(code = 403, finalUrl = req.url, body = "Sorry, you have been blocked".toByteArray())
        }
        fakeHttp.onMatching({ it.url.startsWith("https://hanimeone.me/search?") }) { req ->
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                body = """
                    <html><body>
                    <div class="video-item-container">
                        <a class="video-link" href="/watch?v=9001">Watch</a>
                        <img class="main-thumb" src="https://vdownload.hembed.com/9001.jpg" />
                        <div class="title">Mirror Episode 1</div>
                        <div class="duration">12:00</div>
                    </div>
                    </body></html>
                """.trimIndent().toByteArray(),
            )
        }
        fakeHttp.onGet("https://hanime1.me/watch?v=9001", code = 403, body = "Sorry, you have been blocked")
        fakeHttp.onGet(
            "https://hanimeone.me/watch?v=9001",
            body = """
                <html><body>
                    <h3 id="shareBtn-title">Mirror Episode 1</h3>
                    <video id="player" poster="https://vdownload.hembed.com/p9001.jpg">
                        <source src="https://vdownload.hembed.com/9001-720p.mp4" size="720" type="video/mp4" />
                    </video>
                </body></html>
            """.trimIndent(),
        )

        val feed = plugin.feedSource.loadFeed(FeedRequest(siteId = SiteId.HANIME1, section = "recent"))
        assertEquals(listOf("9001"), feed.items.map { it.id })
        assertEquals("https://hanime1.me/watch?v=9001", feed.items.single().url)
        assertEquals("hanimeone.me", plugin.hostRouter.diagnostics().activeHost)

        val detail = plugin.videoSource.loadVideoDetail("https://hanimeone.me/watch?v=9001")
        assertEquals("9001", detail.item.id)
        assertEquals("https://hanime1.me/watch?v=9001", detail.item.url)
        assertEquals(listOf("720p"), detail.streams.map { it.label })

        val resolved = plugin.linkResolver.resolve("https://hanimeone.me/watch?v=9001")
        assertEquals(
            ResolvedLink.Video(SiteId.HANIME1, "9001", "https://hanime1.me/watch?v=9001"),
            resolved,
        )
    }

    @Test
    fun `hanime1 rewrites primary media cdn urls only when backup cdn toggle is enabled`() = runTest {
        assertEquals(
            "https://vdownload.hembed.com/9001-720p.mp4",
            rewriteHanimeBackupMediaUrl("https://vdownload.hembed.com/9001-720p.mp4", enabled = false),
        )
        assertEquals(
            "https://1497203185.rsc.cdn77.org/9001-720p.mp4",
            rewriteHanimeBackupMediaUrl("https://vdownload.hembed.com/9001-720p.mp4", enabled = true),
        )
        assertEquals(
            "https://other.cdn.example/9001.jpg",
            rewriteHanimeBackupMediaUrl("https://other.cdn.example/9001.jpg", enabled = true),
        )
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        var backupEnabled = true
        fakeHttp.onGet(
            "https://hanime1.me/watch?v=9001",
            body = """
                <html><body>
                    <h3 id="shareBtn-title">CDN Swap</h3>
                    <video id="player" poster="https://vdownload.hembed.com/p9001.jpg">
                        <source src="https://vdownload.hembed.com/9001-720p.mp4" size="720" type="video/mp4" />
                    </video>
                </body></html>
            """.trimIndent(),
        )
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L, useBackupMediaCdn = { backupEnabled })
        val detail = plugin.videoSource.loadVideoDetail("https://hanime1.me/watch?v=9001")
        assertEquals("https://1497203185.rsc.cdn77.org/p9001.jpg", detail.item.coverUrl)
        assertEquals("https://1497203185.rsc.cdn77.org/9001-720p.mp4", detail.streams.single().url)
        backupEnabled = false
        val normal = plugin.videoSource.loadVideoDetail("https://hanime1.me/watch?v=9001")
        assertEquals("https://vdownload.hembed.com/p9001.jpg", normal.item.coverUrl)
        assertEquals("https://vdownload.hembed.com/9001-720p.mp4", normal.streams.single().url)
    }
}
