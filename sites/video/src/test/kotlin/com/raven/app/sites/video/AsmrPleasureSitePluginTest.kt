package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AsmrPleasureSitePluginTest {
    @Test
    fun apiPaginatesOnlyPublicVideosAndUsesSlugIdentity() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet("$API/videos?page=1&per_page=30&vip_filter=free", body = """
            {"videos":[
              {"slug":"sample%20clip","title":{"rendered":"Sample &amp; Clip"},"acf":{"is_vip":false,"featured_media_url":"https://api.asmrpleasure.com/cover.webp"}},
              {"slug":"members","title":{"rendered":"Members"},"acf":{"is_vip":true}}
            ],"pagination":{"currentPage":1,"totalPages":3}}
        """.trimIndent())
        val plugin = AsmrPleasureSitePlugin(http)
        val page = plugin.feedSource.loadFeed(FeedRequest(SiteId.ASMRPLEASURE))
        assertEquals(2, page.nextPage)
        assertEquals(3, page.totalPages)
        val sample = page.items.single()
        assertEquals("Sample & Clip", sample.title)
        assertEquals("sample clip", sample.id)
        assertEquals("sample clip", requireNotNull(plugin.linkResolver.resolve(sample.url) as? com.raven.app.core.sitespi.ResolvedLink.Video).id)
    }

    @Test
    fun nativePlaybackUsesThePublicPackedHlsSource() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(DETAIL_API, body = detailJson())
        http.onGet(EMBED, body = packedPlayer(STREAM))
        val plugin = AsmrPleasureSitePlugin(http)
        val detail = plugin.videoSource.loadVideoDetail(DETAIL)
        val stream = detail.streams.single()
        assertTrue(stream.isHls)
        assertEquals("application/vnd.apple.mpegurl", stream.mimeTypeHint)
        assertEquals(STREAM, stream.url)
        assertEquals("https://shounen.xyz/", stream.headers["Referer"])
        assertEquals(listOf(DETAIL_API, EMBED), http.requests.map { it.url })
        assertTrue(http.requests.all { it.sessionScope == RequestSessionScope.ISOLATED && !it.allowCookies })
        assertTrue(http.requests.all { it.siteId == plugin.id })
        assertTrue(plugin.descriptor.matchesMediaHost("shounen.xyz"))
        assertTrue(plugin.descriptor.matchesMediaHost("fashpi.asmr-eu.fyi"))
        assertTrue(plugin.descriptor.matchesMediaHost("escstnbkucbvc.asmr-eu.fyi"))
        assertFalse(plugin.descriptor.matchesMediaHost("asmr-eu.fyi.evil.test"))
        assertFalse(plugin.descriptor.matchesMediaHost("notshounen.xyz"))
        assertTrue(detail.externalPlayers.isEmpty())
    }

    @Test
    fun migratedPlayerDomainsAreAcceptedBySuffix() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(DETAIL_API, body = detailJson(embed = NEW_EMBED))
        http.onGet(NEW_EMBED, body = packedPlayer(NEW_STREAM))
        val detail = AsmrPleasureSitePlugin(http).videoSource.loadVideoDetail(DETAIL)
        val stream = detail.streams.single()
        assertEquals(NEW_STREAM, stream.url)
        assertEquals("https://fashpi.asmr-eu.fyi/", stream.headers["Referer"])
        assertEquals(listOf(DETAIL_API, NEW_EMBED), http.requests.map { it.url })
        assertTrue(AsmrPleasureParser.isPlayerHost("https://escstnbkucbvc.asmr-eu.fyi/hls/x"))
        assertFalse(AsmrPleasureParser.isPlayerHost("https://asmr-eu.fyi.example.test/hls/x"))
        assertFalse(AsmrPleasureParser.isPlayerHost("http://fashpi.asmr-eu.fyi/v/Demo"))
    }
    @Test
    fun followsAPlayerRedirectOnlyOnTheExpectedHost() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(DETAIL_API, body = detailJson())
        val redirected = "$EMBED/"
        http.onGet(EMBED, code = 302, headers = mapOf("Location" to listOf("/v/Demo/")))
        http.onGet(redirected, body = packedPlayer(STREAM))
        val plugin = AsmrPleasureSitePlugin(http)
        assertEquals(STREAM, plugin.videoSource.loadVideoDetail(DETAIL).streams.single().url)
        assertEquals(listOf(DETAIL_API, EMBED, redirected), http.requests.map { it.url })

        val foreign = "https://example.test/v/Demo/"
        http.onGet(EMBED, code = 302, headers = mapOf("Location" to listOf(foreign)))
        val failure = suspendRunCatching { plugin.videoSource.loadVideoDetail(DETAIL) }.exceptionOrNull()
        assertTrue(failure is SiteException.ParseError)
        assertFalse(http.requests.any { it.url == foreign })
    }

    @Test
    fun restrictedDetailsNeverRequestAnEmbed() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(DETAIL_API, body = detailJson(isVip = true, access = false))
        val failure = suspendRunCatching { AsmrPleasureSitePlugin(http).videoSource.loadVideoDetail(DETAIL) }.exceptionOrNull()
        assertTrue(failure is SiteException.Unsupported)
        assertEquals(listOf(DETAIL_API), http.requests.map { it.url })
    }

    @Test
    fun rejectsThirdPartyPlayerAndManifestHosts() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = AsmrPleasureSitePlugin(http)
        http.onGet(DETAIL_API, body = detailJson(embed = "https://shounen.xyz.example.test/v/Demo"))
        assertTrue(suspendRunCatching { plugin.videoSource.loadVideoDetail(DETAIL) }.exceptionOrNull() is SiteException.ParseError)
        assertFalse(http.requests.any { it.url == EMBED })
        http.onGet(DETAIL_API, body = detailJson())
        http.onGet(EMBED, body = packedPlayer("https://example.test/hls/example/manifest"))
        assertTrue(suspendRunCatching { plugin.videoSource.loadVideoDetail(DETAIL) }.exceptionOrNull() is SiteException.ParseError)
    }


    @Test
    fun searchUsesTheSiteKeywordFilterOnThePublicApi() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(SEARCH_API, body = """
            {"videos":[
              {"slug":"sample%20clip","title":{"rendered":"Sample &amp; Clip"},"acf":{"is_vip":false,"featured_media_url":"https://api.asmrpleasure.com/cover.webp"}},
              {"slug":"members","title":{"rendered":"Members"},"acf":{"is_vip":true}}
            ],"pagination":{"currentPage":1,"totalPages":2,"totalResults":31}}
        """.trimIndent())
        val page = AsmrPleasureSitePlugin(http).searchSource.search(FeedRequest(SiteId.ASMRPLEASURE, query = "sample clip"))
        assertEquals("Sample & Clip", page.items.single().title)
        assertEquals("搜索：sample clip", page.title)
        assertEquals(2, page.totalPages)
        assertEquals(2, page.nextPage)
        assertTrue(page.hasMore)
    }

    @Test
    fun searchRejectsScopesTheApiCannotFilter() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = AsmrPleasureSitePlugin(http)
        val failure = suspendRunCatching {
            plugin.searchSource.search(FeedRequest(SiteId.ASMRPLEASURE, query = "x", scope = SearchScope.TAG))
        }.exceptionOrNull()
        assertTrue(failure is SiteException.Unsupported)
        assertTrue(plugin.searchSource.supportedScopes == setOf(SearchScope.ALL))
        assertTrue(http.requests.isEmpty())
    }

    @Test
    fun blankSearchNeverCallsTheApi() = runTest {
        val http = FakeHttpClientAdapter()
        val page = AsmrPleasureSitePlugin(http).searchSource.search(FeedRequest(SiteId.ASMRPLEASURE, query = "  "))
        assertTrue(page.items.isEmpty())
        assertTrue(http.requests.isEmpty())
    }
    private companion object {
        const val API = "https://api.asmrpleasure.com/wp-json/asmr/v1"
        const val SEARCH_API = "$API/videos?page=1&per_page=30&vip_filter=free&search=sample+clip"
        const val DETAIL = "https://asmrpleasure.com/video/sample%20clip"
        const val DETAIL_API = "$API/video/sample%20clip?_auth=0"
        const val EMBED = "https://shounen.xyz/v/Demo"
        const val NEW_EMBED = "https://fashpi.asmr-eu.fyi/v/Demo"
        const val NEW_STREAM = "https://escstnbkucbvc.asmr-eu.fyi/hls/sample/manifest"
        const val STREAM = "https://fontgoogleapi.shounen.xyz/hls/sample/manifest"

        fun detailJson(isVip: Boolean = false, access: Boolean = true, embed: String = EMBED) = """
            {"slug":"sample%20clip","title":"Sample Clip","is_vip":$isVip,"user_has_access":$access,
             "video_embed_url":"<iframe src=\"$embed\"></iframe>"}
        """.trimIndent()

        fun packedPlayer(file: String) = """
            <script>eval(function(p,a,c,k,e,d){return p}('jwplayer("jw_player").setup({playlist:[{sources:[{"file":"$file"}]}]})',62,1,'unused'.split('|'),0,{}))</script>
        """.trimIndent()
    }
}
