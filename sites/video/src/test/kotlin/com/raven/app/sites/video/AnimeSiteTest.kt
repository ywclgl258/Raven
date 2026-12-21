package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.VideoEpisode
import com.raven.app.core.model.hasEpisodes
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimeSiteTest {
    private val http = FakeHttpClientAdapter()
    private val hz = HuaziSitePlugin(http)
    private val mx = MxFunsSitePlugin(http)
    private val huazi = hz.descriptor.baseUrl
    private val mxfuns = mx.descriptor.baseUrl
    private val item = """"vodId":21,"vodName":"示例","vodBgmId":98,"vodPic":"http://p.qpic.cn/poster.jpg""""
    private val source = """{"sourceCode":"hd","sourceName":"高清","episodes":[{"name":"序章"},{"name":"第1集"}]}"""
    private val show = """{"data":{$item,"playSources":[$source]}}"""
    private val anime = "$mxfuns/anime/ab12"
    private val listing = """
        <h1>示例</h1><a href="#playlist3">线路甲<span>2</span></a>
        <a href="/anime/ab12/play/3/1.html">立即播放</a>
        <a href="/anime/ab12/play/3/1.html">第1集</a><a href="/anime/ab12/play/3/2.html">SP</a>
        <a href="/anime/ab12/play/2/1.html">第01集</a>
        <a href="/anime/other/play/3/1.html">其他作品</a>
    """

    @Test
    fun huaziCatalogUsesUpstreamTotalAndHttpsCovers() = runTest {
        http.onGet("$huazi/api/catalog/items?typeId=20&page=2&pageSize=24",
            body = """{"page":2,"pageSize":24,"total":49,"list":[{$item},{$item},null]}""")
        val page = requireNotNull(hz.feedSource).loadFeed(FeedRequest(hz.id, "20", page = 2))
        assertEquals(3, page.nextPage)
        assertEquals("https://p.qpic.cn/poster.jpg", page.items.single().coverUrl)
        assertEquals("$huazi/anime/21", page.items.single().url)
    }

    @Test
    fun huaziResolvesOnlySelectedEpisodeAndKeepsBangumiId() = runTest {
        val page = """{"data":{$item,"vodContent":"<p>A&nbsp;&amp; B</p><p>C<br>D<script>omit</script></p>","playSources":[$source]}}"""
        http.onGet("$huazi/api/catalog/item/21", body = page)
        if (RustParsers.available) assertEquals("A & B C D", checkNotNull(Huazi(http).nativeSeries(page, "21")).description)
        http.onPost("$huazi/api/stream/open") {
            assertEquals("""{"vodId":21,"sourceCode":"hd","ep":2}""", it.body?.decodeToString())
            val body = """{"ok":true,"kind":"mp4","playUrl":"https://v16.akamaized.net/resource/"}"""
            SiteHttpResponse(200, it.url, body = body.toByteArray())
        }
        val url = "$huazi/anime/21?from=hd&ep=2"
        val detail = requireNotNull(hz.videoSource).loadVideoDetail(url)
        assertTrue(detail.hasEpisodes)
        assertEquals("A & B C D", detail.description)
        assertEquals("98", detail.item.extra[VideoEpisode.BANGUMI_SUBJECT])
        assertEquals("示例 · 第1集", detail.item.title)
        assertEquals("video/mp4", detail.streams.single().mimeTypeHint)
        assertEquals(url, detail.item.url)
        assertEquals(2, detail.related.distinctBy { it.id }.size)
        assertEquals(2, http.requests.size)
    }

    @Test
    fun longSeriesKeepsActiveLineAndEndOfEachCatalog() = runTest {
        val names = (1..600).joinToString { """{"name":"第${it}集"}""" }
        val sources = listOf("a", "b").joinToString { """{"sourceCode":"$it","episodes":[$names]}""" }
        val page = """{"data":{$item,"playSources":[$sources]}}"""
        http.onGet("$huazi/api/catalog/item/21", body = page)
        http.onPost("$huazi/api/stream/open") {
            SiteHttpResponse(200, it.url, body = """{"ok":false}""".toByteArray())
        }
        val detail = requireNotNull(hz.videoSource).loadVideoDetail("$huazi/anime/21?from=b&ep=600")
        assertEquals(998, detail.related.size)
        assertEquals("$huazi/anime/21?from=b&ep=102", detail.related.first().url)
        assertEquals("$huazi/anime/21?from=a&ep=600", detail.related.last().url)
        if (RustParsers.available) {
            val episodes = checkNotNull(Huazi(http).nativeSeries(page, "21")).episodes
            val expected = episodes.takeLast(499) + episodes.take(600).takeLast(499)
            assertEquals(expected, nativeEpisodeWindow(episodes, episodes.last()))
        }
    }

    @Test
    fun huaziPlaybackPreservesChallengeAndRejectsUnlistedMediaHosts() = runTest {
        val body = """{"ok":" 1 ","kind":"m3u8","playUrl":"https://other.invalid/stream.m3u8"}"""
        if (RustParsers.available) {
            val huaziParser = Huazi(http)
            assertEquals("""{"vodId":21,"sourceCode":"hd","ep":2}""", huaziParser.nativePlaybackRequest(AnimeLink("21", "hd", 2)))
            assertEquals("https://other.invalid/stream.m3u8" to HLS_VIDEO_MIME, huaziParser.nativePlayback(body))
            assertEquals("" to "", huaziParser.nativePlayback("""{"ok":false}"""))
            assertNull(huaziParser.nativePlayback("""{"code":4001}"""))
        }
        http.onGet("$huazi/api/catalog/item/21", body = show)
        val source = requireNotNull(hz.videoSource)
        http.onPost("$huazi/api/stream/open") {
            SiteHttpResponse(200, it.url, body = body.toByteArray())
        }
        assertTrue(source.loadVideoDetail("$huazi/anime/21").streams.isEmpty())
        http.onPost("$huazi/api/stream/open") {
            SiteHttpResponse(200, it.url, body = """{"code":4001}""".toByteArray())
        }
        val result = runCatching { source.loadVideoDetail("$huazi/anime/21") }
        assertTrue((result.exceptionOrNull() as? SiteException.Forbidden)?.isChallenge == true)
    }

    @Test
    fun unavailableEpisodeNeverOpensAnotherEpisode() = runTest {
        http.onGet("$huazi/api/catalog/item/21", body = show)
        val failure = runCatching { requireNotNull(hz.videoSource).loadVideoDetail("$huazi/anime/21?from=hd&ep=9") }
        assertTrue(failure.exceptionOrNull() is SiteException.NotFound)
        assertEquals(1, http.requests.size)
    }

    @Test
    fun bothSearchChallengesAreExplicit() = runTest {
        http.onGet("$huazi/api/catalog/query?q=demo&page=1&pageSize=24", body = """{"code":4001}""")
        http.onGet("$mxfuns/search/demo-------------.html", body = "<title>系统安全验证 - MX动漫</title>")
        listOf(hz, mx).forEach { site ->
            val error = runCatching { requireNotNull(site.searchSource).search(FeedRequest(site.id, query = "demo")) }
            assertTrue((error.exceptionOrNull() as? SiteException.Forbidden)?.isChallenge == true)
        }
    }

    @Test
    fun mxCategoryPlaceholderIsNotAnEmptySearchAndRecommendationsRemainHidden() = runTest {
        val html = """<p>暂无</p><a href="/anime/ab12.html" data-original="/poster.jpg" title="示例"></a>"""
        val category = "$mxfuns/type/1.html"
        val search = "$mxfuns/search/demo-------------.html"
        http.onGet(category, body = html)
        http.onGet(search, body = html)
        val item = requireNotNull(mx.feedSource).loadFeed(FeedRequest(mx.id)).items.single()
        assertEquals("示例", item.title)
        assertTrue(requireNotNull(mx.searchSource).search(FeedRequest(mx.id, query = "demo")).items.isEmpty())
        if (RustParsers.available) {
            val parsed = VideoBrowse.MxFuns.parse(html, category) { card ->
                assertEquals(item.title, card.title)
                assertEquals(item.url, card.links.single().href)
                item
            }
            assertEquals(listOf(item), checkNotNull(parsed).items)
            val empty = VideoBrowse.MxFunsSearch.parse(html, search) { error("Recommendation leaked into search") }
            assertTrue(checkNotNull(empty).items.isEmpty())
        }
    }

    @Test
    fun mxCatalogIgnoresDuplicateTitlesAndUntrustedHosts() = runTest {
        http.onGet("$mxfuns/type/1.html", body = """
            <a href="/anime/ab12.html" title="示例" data-original="//as.cfhls.top//upload/image.jpg"></a>
            <a href="/anime/ab12.html">示例</a><a href="/type/1-9.html">尾页</a>
            <a href="//other.test/anime/1.html" title="站外" data-original="/image.jpg"></a>
        """)
        val home = requireNotNull(mx.feedSource).loadFeed(FeedRequest(mx.id))
        assertEquals(9, home.totalPages)
        assertEquals("https://as.cfhls.top/upload/image.jpg", home.items.single().coverUrl)
        assertEquals("$anime.html", home.items.single().url)
    }

    @Test
    fun nativeMxPlayerMatchesEpisodeAndRejectsUnsupportedEncodings() {
        val link = AnimeLink("ab12", "3", 2)
        val html = """<script src="/ad">player_aaaa={}</script>
            <script>var player_aaaa={"id":"ab12","sid":3,"nid":"2","encrypt":1,
            "url":"https%3A%2F%2Fcdn.yzzy31-play.com%2Fa.m3u8%3Fx%3D1&y=2"}</script>"""
        val parsed = MxFunsSitePlugin.nativePlayerUrl(html, link)
        if (!RustParsers.available) {
            assertNull(parsed)
            return
        }
        assertEquals("https://cdn.yzzy31-play.com/a.m3u8?x=1&y=2", parsed)
        assertEquals("", MxFunsSitePlugin.nativePlayerUrl(html, link.copy(episode = 3)))
        assertEquals("", MxFunsSitePlugin.nativePlayerUrl(html.replace("encrypt\":1", "encrypt\":2"), link))
        assertNull(MxFunsSitePlugin.nativePlayerUrl("<title>系统安全验证</title>$html", link))
        assertNull(MxFunsSitePlugin.nativePlayerUrl("<script>player_aaaa={invalid}</script>", link))
    }

    @Test
    fun mxPreservesPlaylistOrderAndDecodesPublicHlsUrl() = runTest {
        http.onGet("$anime.html", body = listing)
        val path = "$anime/play/3/2.html"
        val player = """"id":"ab12","sid":3,"nid":2,"encrypt":1,"url":"https%3A%2F%2Fcdn.yzzy31-play.com%2Fa.m3u8""""
        http.onGet(path, body = "<script>var player_aaaa={$player};</script>")
        val detail = requireNotNull(mx.videoSource).loadVideoDetail(path)
        assertEquals(listOf("第1集", "SP", "第01集"), detail.related.map { it.extra[VideoEpisode.LABEL] })
        assertEquals("线路甲", detail.item.extra[VideoEpisode.LINE])
        assertTrue(detail.streams.single().isHls)
        assertEquals(path, detail.externalPlayers.single().url)
        assertEquals(detail.item.id, (requireNotNull(mx.linkResolver).resolve(path) as ResolvedLink.Video).id)
    }

    @Test
    fun unapprovedMediaRetainsEpisodeSelectorAndOriginalPage() = runTest {
        http.onGet("$anime.html", body = listing)
        val path = "$anime/play/3/1.html"
        http.onGet(path, body = """<script>var player_aaaa={"id":"ab12","sid":3,"nid":1,
            "encrypt":0,"url":"https://cdn.yzzy31-play.com.other.test/a.mp4"}</script>""")
        val detail = requireNotNull(mx.videoSource).loadVideoDetail("$anime.html")
        assertTrue(detail.streams.isEmpty())
        assertTrue(detail.hasEpisodes)
        assertEquals(path, detail.externalPlayers.single().url)
    }

    @Test
    fun mxPrefersQualityForSeriesButHonorsExplicitSource() = runTest {
        http.onGet("$anime.html", body = listing + """<a href="#playlist2">优质</a>""")
        val source = requireNotNull(mx.videoSource)
        val preferred = source.loadVideoDetail("$anime.html")
        assertEquals("$anime/play/2/1.html", preferred.item.url)
        val requested = source.loadVideoDetail("$anime/play/3/1.html")
        assertEquals("$anime/play/3/1.html", requested.item.url)
    }

    @Test
    fun invalidAndExternalLinksDoNotResolve() {
        val resolver = requireNotNull(hz.linkResolver)
        assertNull(resolver.resolve("$huazi/anime/21?ep=0"))
        assertNull(resolver.resolve("$huazi.other.test/anime/21"))
        assertNull(requireNotNull(mx.linkResolver).resolve("$anime/play/3/-1.html"))
    }
}
