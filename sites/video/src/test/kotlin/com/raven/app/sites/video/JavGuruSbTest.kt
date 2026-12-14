package com.raven.app.sites.video

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.sourceId
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.IOException
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JavGuruSbTest {
    private val work = "https://jav.guru/42/sample/"
    private val loader = "https://jav.guru/searcho/?xd=sample&bg=https%3A%2F%2Fcdn.javguru.cc%2Fsample.jpg"
    private val redirect = "https://jav.guru/searcho/?xr=3c2b1a"
    private val embed = "https://javclan.com/e/abc123"
    private val cdn = "https://Node.premilkyway.com/hls2/media/"
    private val master = "${cdn}master.m3u8?t=first&s=1"
    private val http = FakeHttpClientAdapter()
    private val plugin = JavGuruSitePlugin(http)
    private val source = requireNotNull(plugin.videoSource)

    private fun page(target: String = loader) = """
        <h1>Sample</h1>
        <a id="wp-btn-iframe" data-localize="other">STREAM LU</a>
        <a class="wp-btn-iframe__shortcode" href="javascript:void(0)" data-localize="player">STREAM SB</a>
        <script>
            var other = {"iframe_url":"${Base64.encode("https://jav.guru/searcho/?xd=other".encodeToByteArray())}"};
            var player = {"iframe_url":"${Base64.encode(target.encodeToByteArray())}","container":"{}"};
        </script>
    """

    private val config = """
        <div id="random" data-a="c3" data-b="a1" data-c="b2"></div>
        <script>window.cfg = { cid: 'random', base: 'https://jav.guru/searcho/',
            rtype: 'x', cls: 'ignored', keys: ['data-b','data-c','data-a'] };</script>
    """
    private fun packed(url: String) = """
        <script>eval(function(p,a,c,k,e,d){return p}('0 1={"hls4":"/stream/ad/master.m3u8","hls3":"bad","2":"3"};',36,4,'var|links|hls2|$url'.split('|'),0,{}))</script>
    """
    private val playlist = """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=600000,RESOLUTION=852x480
        low.m3u8?t=low%2Bsig&s=1
        #EXT-X-STREAM-INF:BANDWIDTH=1300000,RESOLUTION=1280x720
        /hls2/media/mid.m3u8?t=mid
        #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1920x1080
        ${cdn}high.m3u8?t=high
        #EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=94294,RESOLUTION=1920x1080,URI="preview.m3u8"
    """.trimIndent()

    private fun arrange() {
        http.onGet(work, body = page())
        http.onGet(loader, body = config)
        http.onGet(redirect, code = 302, headers = mapOf("location" to listOf(embed)))
        http.onGet(embed, body = packed(master))
        http.onGet(master, body = playlist)
    }

    @Test
    fun followsOnlyTheSelectedButtonAndExposesSignedHlsQualities() = runTest {
        arrange()
        val detail = source.loadVideoDetail(work)
        assertEquals(listOf(work, loader, redirect, embed, master), http.requests.map { it.url })
        assertEquals("原站选源 · LU、SB", detail.externalPlayers.single().label)
        assertEquals(work, detail.externalPlayers.single().url)
        assertEquals(listOf("auto", "1080p", "720p", "480p"), detail.streams.map { it.quality })
        assertTrue(detail.streams.all { it.sourceId == "SB" && it.isHls && it.mimeTypeHint == HLS_VIDEO_MIME })
        assertEquals(master, detail.streams.first().url)
        assertEquals("${cdn}low.m3u8?t=low%2Bsig&s=1", detail.streams.last().url)
        assertEquals(2_500_000L, detail.streams[1].bandwidthBps)
        assertEquals(SiteRequestKind.MEDIA, http.requests.last().kind)
        assertTrue(http.requests.drop(1).all {
            it.siteId == plugin.id && !it.allowCache && !it.followRedirects && !it.allowRetry && it.timeoutMs != null
        })
        assertTrue(http.requests.takeLast(2).all {
            it.sessionScope == RequestSessionScope.ISOLATED && !it.allowCookies && it.headers.isEmpty()
        })
        assertFalse(plugin.descriptor.matchesRequestHost("node.premilkyway.com"))
        assertFalse(plugin.descriptor.matchesRequestHost("javclan.com"))
        assertFalse(plugin.descriptor.matchesMediaHost("premilkyway.com.evil.test"))
    }

    @Test
    fun refreshResolvesNewSignedUrlsAndDirectMediaShortCircuitsSb() = runTest {
        arrange()
        assertEquals(4, source.loadVideoDetail(work).streams.size)
        val updated = master.replace("first", "second")
        http.onGet(embed, body = packed(updated))
        http.onGet(updated, body = playlist.replace("t=mid", "t=fresh"))
        val refreshed = source.refreshStreams(work)
        assertEquals(updated, refreshed.first().url)
        assertEquals("${cdn}mid.m3u8?t=fresh", refreshed.single { it.quality == "720p" }.url)
        assertEquals(2, http.requests.count { it.url == embed })
        http.onGet(work, body = page() + """<video src="/direct.mp4"></video>""")
        assertEquals("https://jav.guru/direct.mp4", source.loadVideoDetail(work).streams.single().url)
        assertEquals(2, http.requests.count { it.url == loader })
    }

    private suspend fun assertFallback(lastRequest: String) {
        val detail = source.loadVideoDetail(work)
        assertEquals(lastRequest, http.requests.last().url)
        assertTrue(detail.streams.isEmpty())
        assertEquals(work, detail.externalPlayers.single().url)
    }

    @Test
    fun ignoresInvalidDuplicateDeclarationsWithoutLosingTheValidButton() = runTest {
        arrange()
        val broken = """var player = {"iframe_url":"!!"}; var player = {"iframe_url":};"""
        http.onGet(work, body = page().replace("var player =", "$broken var player ="))
        assertEquals(master, source.loadVideoDetail(work).streams.first().url)
        assertEquals(1, http.requests.count { it.url == loader })
    }

    @Test
    fun malformedOrUnrelatedDataCannotDriveRequests() = runTest {
        arrange()
        listOf(
            page("https://jav.guru.evil.test/searcho/?xd=abc"), page("https://jav.guru/searcho/?td=abc"),
            page("https://jav.guru/searcho/?xd=abc&xr=def"), page("https://jav.guru/other/?xd=abc"),
            page().replace("var player", "var player2"), page().replace("STREAM SB", "STREAM VO"),
            page().replace("var player =", "var player = {"), page().replace("iframe_url\":\"", "iframe_url\":\"!"),
        ).forEach { html ->
            http.onGet(work, body = html)
            assertFallback(work)
        }
        assertTrue(http.requests.all { it.url == work })
        http.onGet(work, body = page())
        listOf(
            config.replace("'x'", "'t'"), config.replace("jav.guru", "evil.test"),
            config.replace("data-c=", "data-x="), config.replace("c3", "c&3"),
            config.replace("'data-c'", "'data-b'"), "<h1>Just a moment...</h1>",
        ).forEach { body ->
            http.onGet(loader, body = body)
            assertFallback(loader)
        }
    }

    @Test
    fun rejectsUnexpectedRedirectsAndMediaOriginsBeforeContactingThem() = runTest {
        arrange()
        listOf("https://javclan.com.evil.test/e/abc", "https://x@javclan.com/e/abc", "http://javclan.com/e/abc",
            "https://javclan.com:444/e/abc", "https://javclan.com/ad").forEach { target ->
            http.onGet(redirect, code = 302, headers = mapOf("Location" to listOf(target)))
            assertFallback(redirect)
        }
        arrange()
        listOf(
            master.replace("com/", "com.evil.test/"), master.replace("https:", "http:"),
            master.replace("hls2", "hls3"), "https://jav.guru/other/master.m3u8?t=fake",
            master.substringBefore('?'), master.replace("master.m3u8", "image.jpg"),
        ).forEach { url ->
            http.onGet(embed, body = packed(url))
            assertFallback(embed)
        }
        http.onGet(embed, body = packed(master), finalUrl = "https://evil.test/")
        assertFallback(embed)
        assertTrue(http.requests.all { it.url in setOf(work, loader, redirect, embed) })
    }

    @Test
    fun unavailableMediaOrTimeoutKeepsThePickerAndCancellationEscapes() = runTest {
        arrange()
        http.onGet(master, code = 403)
        assertFallback(master)
        http.onGet(master, body = "<html>Access denied</html>")
        assertFallback(master)
        http.onGet(master, body = playlist.replace("low.m3u8", "https://evil.test/low.m3u8"))
        assertFallback(master)
        http.onGet(embed, body = "Video embed restricted for this domain")
        assertFallback(embed)
        http.onGetDynamic(loader) { throw IOException("offline") }
        assertFallback(loader)
        http.onGetDynamic(loader) { delay(60_000); error("no timeout") }
        assertFallback(loader)
        for (error in listOf(CancellationException(), SiteException.Cancelled())) {
            http.onGetDynamic(loader) { throw error }
            val failure = runCatching { source.loadVideoDetail(work) }.exceptionOrNull()
            assertTrue(failure === error || failure?.cause === error)
        }
    }
}
