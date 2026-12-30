package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JavMenuSitePluginTest {
    @Test
    fun allRankPeriodsRetainTheirOwnPageAndCannotFallBackToGenericLists() = runTest {
        val http = FakeHttpClientAdapter()
        val site = JavMenuSitePlugin(http)
        val rankings = site.descriptor.sections.filter { it.groupTitle == "排行榜" }
        assertEquals(12, rankings.size)
        rankings.forEach { rank ->
            val path = "/" + rank.id.replace('_', '/')
            val url = "$ORIGIN$path?page=2"
            http.onGet(url, body = listing("/DEMO-123") + """
                <ul class="pagination"><a class="page-link" href="$path?page=3">3</a>
                <a class="page-link" href="/censored/filter?page=40">40</a></ul>""")
            val request = (site.resolve(url) as ResolvedLink.Feed).request
            assertEquals(rank.id, request.section)
            val page = site.loadFeed(request)
            assertEquals(3, page.totalPages)
            assertEquals(rank.title, page.title)
        }
        val url = "$ORIGIN/rank/censored/month"
        http.onGet(url, body = listing("/DEMO-123"), finalUrl = "$ORIGIN/censored/filter")
        val req = (site.resolve(url) as ResolvedLink.Feed).request
        assertTrue(suspendRunCatching { site.loadFeed(req) }.exceptionOrNull() is SiteException.ParseError)
        assertNull(site.resolve("$ORIGIN/rank/fc2/actress"))
        assertNull(site.resolve("$ORIGIN/rank/censored/year"))
    }

    @Test
    fun actorAndSeriesDirectoryEntriesKeepCaseAndResolveToDistinctWorkLists() = runTest {
        val http = FakeHttpClientAdapter()
        val site = JavMenuSitePlugin(http)
        assertEquals(6, site.directorySections().size)
        val fixtures = mapOf(
            "/rank/censored/actress" to "/actor/ABcD",
            "/series/western" to "/western/series/ABcD",
        )
        fixtures.forEach { (path, target) ->
            val url = "$ORIGIN$path?page=2"
            val link = site.resolve(url) as ResolvedLink.Directory
            assertEquals(url, site.canonicalize(url))
            val card = """<div class="card"><a href="$target"><img data-src="$COVER"></a>
                <h4 class="series-card-text">River</h4></div>"""
            val foreign = card.replace(target, "https://other.invalid$target")
            http.onGet(url, body = """<div class="page-content">$foreign$card$card</div>""")
            val entry = site.loadDirectory(link.section, page = 2).single()
            assertEquals("River", entry.title)
            assertEquals("ABcD", entry.id)
            assertEquals(COVER, entry.coverUrl)
            assertEquals("$ORIGIN$target", entry.url)
            http.onGet(entry.url, body = listing("/DEMO-123"))
            val request = (site.resolve(entry.url) as ResolvedLink.Feed).request
            assertEquals("DEMO-123", site.loadFeed(request).items.single().id)
        }
        listOf("/actor/..", "/actor/one/two", "/actor/a%2Fb", "/fc2/series/abc", "/actor/").forEach {
            assertNull(site.resolve(ORIGIN + it))
        }
    }

    @Test
    fun detailCodeLinksOpenOnlyMatchingCodeArchives() = runTest {
        val http = FakeHttpClientAdapter()
        val site = JavMenuSitePlugin(http)
        val url = "$ORIGIN/code/SAMPLE"
        http.onGet(DETAIL, body = detail(PLAYLIST) + """
            <div class="code"><a href="$url">SAMPLE</a>
            <a href="https://foreign.invalid/code/BAD">BAD</a></div>""")
        val tag = site.loadVideoDetail(DETAIL).tags.single()
        assertEquals(url, tag.url)
        http.onGet(url, body = listing("/SAMPLE-123"))
        val request = (site.resolve(tag.url) as ResolvedLink.Feed).request
        assertEquals("SAMPLE-123", site.loadFeed(request).items.single().id)
    }

    @Test
    fun verifiedWorkWithoutPlayerHasMetadataOnlyButRejectsForeignIdentity() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JavMenuSitePlugin(http)
        val html = """<link rel="canonical" href="$DETAIL"><meta property="og:url" content="$DETAIL">
            <meta property="og:description" content="Summary"><meta property="og:image" content="$COVER">
            <h1 class="display-5">Sample</h1>"""
        http.onGet(DETAIL, body = html)
        val detail = plugin.loadVideoDetail(DETAIL)
        assertEquals("Sample", detail.item.title)
        assertEquals(COVER, detail.item.coverUrl)
        assertTrue(detail.streams.isEmpty())
        val relatedCover = "https://fmtu.sl2025p.com/related.jpg"
        http.onGet(DETAIL, body = html + listing("/DEMO-999", lazyImage(relatedCover)))
        assertEquals(relatedCover, plugin.loadVideoDetail(DETAIL).related.single().coverUrl)
        assertFalse(plugin.descriptor.matchesRequestHost("fmtu.sl2025p.com"))
        val other = "$ORIGIN/DEMO-456"
        http.onGet(other, body = html)
        val invalid = suspendRunCatching { plugin.loadVideoDetail(other) }.exceptionOrNull()
        assertTrue(invalid is SiteException.ParseError)
    }

    @Test
    fun browsesVerifiedCategoriesAndUsesSameListingPagination() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet("$ORIGIN/censored/filter", body = listing("/DEMO-123") + """
            <ul class="pagination">
                <li class="page-item"><a class="page-link" href="/censored/filter?page=2">2</a></li>
                <li><a class="page-link" href="/fc2/filter?page=99">Different listing</a></li>
            </ul>
        """.trimIndent())
        http.onGet("$ORIGIN/censored/filter?page=2", body = listing("/DEMO-456"))
        val plugin = JavMenuSitePlugin(http)
        val first = plugin.feedSource.loadFeed(FeedRequest(plugin.id, section = "censored"))

        assertEquals("DEMO-123", first.items.single().id)
        assertEquals("$ORIGIN/cover.jpg", first.items.single().coverUrl)
        assertEquals(2, first.nextPage)
        val second = plugin.feedSource.loadFeed(FeedRequest(SiteId.JAVMENU, section = "censored", page = 2))
        assertEquals("DEMO-456", second.items.single().id)
        assertEquals("有码", second.items.single().extra["sectionTitle"])
        assertFalse(second.hasMore)
        assertTrue(http.requests.all { !it.allowCookies && it.sessionScope == RequestSessionScope.SITE })
    }

    @Test
    fun pageTwoDistinguishesAnUnavailableThumbnailFromASiteChallenge() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JavMenuSitePlugin(http)
        val url = "$ORIGIN/fc2/filter?page=2"
        val request = FeedRequest(plugin.id, section = "fc2", page = 2)
        http.onGet(url, body = listing("/DEMO-123", lazyImage("https://untrusted.test/cover.jpg")))
        val item = plugin.loadFeed(request).items.single()
        assertEquals("FC2", item.extra["sectionTitle"])
        assertEquals("Sample & Clip", item.title)
        assertEquals(DETAIL, item.url)
        http.onGet(url, body = "<title>Just a moment...</title>")
        val error = suspendRunCatching { plugin.loadFeed(request) }.exceptionOrNull()
        assertTrue(error is SiteException.Forbidden && error.isChallenge)
        assertEquals(listOf(url, url), http.requests.map { it.url })
    }

    @Test
    fun coverUsesTheLazyCardImageInsteadOfTheLogoAcrossAllSections() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JavMenuSitePlugin(http)
        val hosts = mapOf(
            "censored" to "c0.jdbstatic.com",
            "uncensored" to "pp2.xbp261111.top",
            "fc2" to "666.9989641.xyz",
            "western" to "pic.sex8sex844.com",
        )
        for ((section, host) in hosts) {
            val path = "//$host/images/cover.jpg?v=2&amp;w=480#ignored"
            http.onGet("$ORIGIN/$section/filter", body = listing("/DEMO-123", lazyImage(path)))
            val item = plugin.loadFeed(FeedRequest(plugin.id, section = section)).items.single()
            assertEquals("https://$host/images/cover.jpg?v=2&w=480", item.coverUrl)
            assertTrue(plugin.descriptor.matchesMediaHost(host))
            assertFalse(plugin.descriptor.matchesRequestHost(host))
        }
    }

    @Test
    fun ignoresPlaceholdersAndRejectsUntrustedCoversWithoutDroppingCards() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JavMenuSitePlugin(http)
        val images = listOf(
            lazyImage("https://c0.jdbstatic.com.example.test/bad.jpg"),
            lazyImage("http://c0.jdbstatic.com/bad.jpg"),
            lazyImage("https://user@c0.jdbstatic.com/bad.jpg"),
            lazyImage("", "/theme/javmenu/images/website_building.png?v=5"),
            """<img class="card-img-top" src="/theme/javmenu/images/no_preview.png">""",
            lazyImage("data:image/gif;base64,AA==", "/real.jpg"),
            """<img data-src="$COVER">""",
        )
        val body = images.mapIndexed { i, image -> listing("/DEMO-$i", image) }.joinToString("")
        http.onGet("$ORIGIN/search?wd=sample", body = body)
        val items = plugin.search(FeedRequest(plugin.id, query = "sample")).items
        assertEquals(listOf("", "", "", "", "", "$ORIGIN/real.jpg", COVER), items.map { it.coverUrl })
    }

    @Test
    fun posterFallsBackToPageMetadataAndRelatedCardsUseLazyImages() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JavMenuSitePlugin(http)
        val html = detail(PLAYLIST).replace("/cover.jpg", LOADING) +
            """<meta property="og:image" content="$COVER">""" + listing("/DEMO-456", lazyImage("/related.jpg"))
        http.onGet(DETAIL, body = html)
        val video = plugin.loadVideoDetail(DETAIL)
        assertEquals(COVER, video.item.coverUrl)
        assertEquals("$ORIGIN/related.jpg", video.related.single().coverUrl)
        http.onGet(DETAIL, body = detail("https://c0.jdbstatic.com/video.m3u8"))
        val rejected = suspendRunCatching { plugin.loadVideoDetail(DETAIL) }.exceptionOrNull()
        assertTrue(rejected is SiteException.ParseError)
    }

    @Test
    fun searchSupportsTheLocalizedRedirectAndCanonicalWorkIds() = runTest {
        val http = FakeHttpClientAdapter()
        val search = "$ORIGIN/search?wd=sample+%2B+%26+code"
        http.onGet(search, body = listing("/zh/DEMO-123"), finalUrl = "$ORIGIN/zh/search?wd=sample+%2B+%26+code")
        val plugin = JavMenuSitePlugin(http)
        val page = plugin.searchSource.search(FeedRequest(SiteId.JAVMENU, query = "sample + & code"))
        assertEquals(DETAIL, page.items.single().url)
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.JAVMENU, page = 2, query = "sample + & code")),
            plugin.linkResolver.resolve("$ORIGIN/zh/search?wd=sample+%2B+%26+code&page=2"),
        )
        assertNull(plugin.linkResolver.resolve("https://javmenu.com.example.test/DEMO-123"))
    }

    @Test
    fun searchDistinguishesAnExplicitEmptyResultFromChangedMarkup() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JavMenuSitePlugin(http)
        http.onGet("$ORIGIN/search?wd=missing", body = "<main class='page-content'><p>No results found.</p></main>")
        http.onGet("$ORIGIN/search?wd=changed", body = "<main class='page-content'><article>Changed card</article></main>")

        assertFalse(plugin.search(FeedRequest(SiteId.JAVMENU, query = "missing")).hasMore)
        val result = suspendRunCatching { plugin.search(FeedRequest(SiteId.JAVMENU, query = "changed")) }
        assertTrue(result.exceptionOrNull() is SiteException.ParseError)
    }

    @Test
    fun detailUsesThePublicMainPlayerHlsAndScopesVerificationToTheSite() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(DETAIL, finalUrl = "$ORIGIN/zh/DEMO-123", body = detail(PLAYLIST))
        val plugin = JavMenuSitePlugin(http)
        val result = plugin.videoSource.loadVideoDetail("$ORIGIN/zh/DEMO-123#player")
        val stream = result.streams.single()

        assertEquals("Sample Clip", result.item.title)
        assertEquals(DETAIL, result.item.url)
        assertEquals(67, result.item.durationSeconds)
        assertEquals(PLAYLIST, stream.url)
        assertTrue(stream.isHls)
        assertTrue(result.externalPlayers.isEmpty())
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION))
        assertTrue(plugin.descriptor.networkProfile.useBrowserChallengeHtml)
        assertTrue(plugin.descriptor.matchesMediaHost("javmenu.com"))
        assertTrue(plugin.descriptor.matchesMediaHost("t36.cdn2020.com"))
        assertFalse(plugin.descriptor.matchesRequestHost("t36.cdn2020.com"))
        assertEquals("$ORIGIN/", plugin.descriptor.networkProfile.mediaReferer)
    }

    @Test
    fun challengeIsReportedAndOffsitePlayersAreRejected() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JavMenuSitePlugin(http)
        http.onGet("$ORIGIN/censored/online", code = 403, body = "<title>Just a moment</title>",
            headers = mapOf("cf-mitigated" to listOf("challenge")))
        val challenge = suspendRunCatching { plugin.feedSource.loadHome() }.exceptionOrNull()
        assertTrue(challenge is SiteException.Forbidden && challenge.isChallenge)

        http.onGet(DETAIL, body = detail("https://cdn2020.com.example.test/demo.m3u8"))
        val badStream = suspendRunCatching { plugin.videoSource.loadVideoDetail(DETAIL) }.exceptionOrNull()
        assertTrue(badStream is SiteException.ParseError)
    }

    @Test
    fun mainPlayerAcceptsTypedHtmlSourceWithoutAPathExtension() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JavMenuSitePlugin(http)
        val stream = "https://t36.cdn2020.com/sample/stream?token=fixture"
        http.onGet(DETAIL, body = """
            <video><source src="$PLAYLIST"></video>
            <div id="primary-player"><video id="seo-main-video">
                <source src="https://cdn2020.com.example.test/stream" type="application/x-mpegurl">
                <source src="$stream" type="application/vnd.apple.mpegurl">
            </video></div>
        """)
        val selected = plugin.videoSource.loadVideoDetail(DETAIL).streams.single()
        assertEquals(stream, selected.url)
        assertTrue(selected.isHls)
        assertTrue(plugin.descriptor.matchesMediaHost("t36.cdn2020.com"))
        assertFalse(plugin.descriptor.matchesRequestHost("t36.cdn2020.com"))

        http.onGet(DETAIL, body = detail(stream))
        assertEquals(stream, plugin.videoSource.loadVideoDetail(DETAIL).streams.single().url)

        val rotated = "https://pic7.sex8sex866.com/20260603/sample/index.m3u8"
        assertTrue(plugin.descriptor.matchesMediaHost("pic7.sex8sex866.com"))
        http.onGet(DETAIL, body = detail(rotated))
        assertEquals(rotated, plugin.videoSource.loadVideoDetail(DETAIL).streams.single().url)
    }

    @Test
    fun homeUsesOnlineCatalogAndAdditionalSectionsResolveAsFeeds() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JavMenuSitePlugin(http)
        http.onGet("$ORIGIN/censored/online", body = listing("/DEMO-123"))
        assertEquals("DEMO-123", plugin.loadHome().heroItems.single().id)
        for ((section, host) in mapOf(
            "chinese" to "v.xbcdn12.com", "hanime" to "picc.sex8sex855.com", "ai-short-dramas" to "hsm3.hwzcfz.com",
        )) {
            val url = "$ORIGIN/$section?page=2"
            val request = (plugin.resolve(url) as ResolvedLink.Feed).request
            assertEquals(section, request.section)
            http.onGet(url, body = listing("/DEMO-123"))
            val item = plugin.loadFeed(request).items.single()
            val hls = "https://$host/main/master.m3u8"
            http.onGet(item.url, body = detail(hls))
            assertEquals(hls, plugin.loadVideoDetail(item.url).streams.single().url)
            assertFalse(plugin.descriptor.matchesRequestHost(host))
        }
    }

    @Test
    fun currentPrimaryCdnIsMediaOnlyAndNotAPreview() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JavMenuSitePlugin(http)
        val host = "2608.xbv2608.com"
        val hls = "https://$host/main/master.m3u8?fixture=1"
        http.onGet(DETAIL, body = """<div id="pills-preview"><video src="$PLAYLIST"></video></div>""" + detail(hls))
        assertEquals(hls, plugin.loadVideoDetail(DETAIL).streams.single().url)
        assertTrue(plugin.descriptor.matchesMediaHost(host))
        assertFalse(plugin.descriptor.matchesRequestHost(host))
        assertFalse(plugin.descriptor.matchesMediaHost("$host.untrusted.test"))
    }

    private companion object {
        const val ORIGIN = "https://javmenu.com"
        const val DETAIL = "$ORIGIN/DEMO-123"
        const val PLAYLIST = "https://t36.cdn2020.com/sample/master.m3u8"

        const val COVER = "https://c0.jdbstatic.com/images/cover.jpg"
        const val LOADING = "/theme/javmenu/images/loading_3_green_dot.gif"

        fun lazyImage(url: String, fallback: String = LOADING) = """
            <img class="w-100" src="$ORIGIN/theme/javmenu/images/button_logo.png">
            <img class="card-img-top embed-responsive-item lazyload" src="$fallback" data-src="$url">
        """.trimIndent()

        fun listing(path: String, image: String = """<img src="/cover.jpg">""") = """
            <div class="page-content">
              <div class="category-page video-list-item">
                <div class="card my-1">
                  <a href="$path">$image</a>
                  <div class="card-body"><h5 class="card-title">Sample &amp; Clip</h5></div>
                </div>
              </div>
            </div>
        """.trimIndent()

        fun detail(playlist: String) = """
            <video data-m3u8="https://example.test/advertisement.m3u8"></video>
            <script type="application/ld+json">
              {"@type":"VideoObject","name":"Sample Clip","duration":"PT1M7S"}
            </script>
            <div id="primary-player"><video id="seo-main-video" data-m3u8="$playlist" data-poster="/cover.jpg"></video></div>
        """.trimIndent()
    }
}
