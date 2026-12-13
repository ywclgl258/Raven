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
    fun verifiedWorkWithoutPlayerHasMetadataOnlyButRejectsForeignIdentity() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JavMenuSitePlugin(http)
        val html = """<link rel="canonical" href="$DETAIL"><meta property="og:url" content="$DETAIL">
            <meta property="og:description" content="Summary"><h1 class="display-5">Sample</h1>"""
        http.onGet(DETAIL, body = html)
        val detail = plugin.loadVideoDetail(DETAIL)
        assertEquals("Sample", detail.item.title)
        assertTrue(detail.streams.isEmpty())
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
        val first = requireNotNull(plugin.feedSource.loadHome().primaryFeedPage)

        assertEquals("DEMO-123", first.items.single().id)
        assertEquals("$ORIGIN/cover.jpg", first.items.single().coverUrl)
        assertEquals(2, first.nextPage)
        val second = plugin.feedSource.loadFeed(FeedRequest(SiteId.JAVMENU, section = "censored", page = 2))
        assertEquals("DEMO-456", second.items.single().id)
        assertFalse(second.hasMore)
        assertTrue(http.requests.all { !it.allowCookies && it.sessionScope == RequestSessionScope.SITE })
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
        assertFalse(plugin.descriptor.matchesMediaHost("t36.cdn2020.com"))
        assertEquals("$ORIGIN/", plugin.descriptor.networkProfile.mediaReferer)
    }

    @Test
    fun challengeIsReportedAndOffsitePlayersAreRejected() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JavMenuSitePlugin(http)
        http.onGet("$ORIGIN/censored/filter", code = 403, body = "<title>Just a moment</title>",
            headers = mapOf("cf-mitigated" to listOf("challenge")))
        val challenge = suspendRunCatching { plugin.feedSource.loadHome() }.exceptionOrNull()
        assertTrue(challenge is SiteException.Forbidden && challenge.isChallenge)

        http.onGet(DETAIL, body = detail("https://cdn2020.com.example.test/demo.m3u8"))
        val badStream = suspendRunCatching { plugin.videoSource.loadVideoDetail(DETAIL) }.exceptionOrNull()
        assertTrue(badStream is SiteException.ParseError)
    }

    private companion object {
        const val ORIGIN = "https://javmenu.com"
        const val DETAIL = "$ORIGIN/DEMO-123"
        const val PLAYLIST = "https://t36.cdn2020.com/sample/master.m3u8"

        fun listing(path: String) = """
            <div class="page-content">
              <div class="category-page video-list-item">
                <div class="card my-1">
                  <a href="$path"><img src="/cover.jpg"></a>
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
