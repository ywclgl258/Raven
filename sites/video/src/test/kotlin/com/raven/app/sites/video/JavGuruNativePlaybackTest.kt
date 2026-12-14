package com.raven.app.sites.video

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JavGuruNativePlaybackTest {
    private val work = "https://jav.guru/42/sample/"

    private fun page(code: String, extra: String = "") = """
        <h1>Sample</h1>
        <a class="wp-btn-iframe__shortcode" data-localize="fixture">STREAM $code</a>
        <iframe src="/frame/$code/"></iframe>
        <script type="application/ld+json">
            {"@type":"VideoObject","url":"$work","embedUrl":"/frame/$code/"}
        </script>
        $extra
    """

    @Test
    fun eachPickerWithOnlyAnEmbedLeavesNativeStreamsEmpty() = runTest {
        for (code in listOf("SB", "VO", "LU", "VI", "DD", "JK")) {
            val http = FakeHttpClientAdapter()
            http.onGet(work, body = page(code))
            val detail = requireNotNull(JavGuruSitePlugin(http).videoSource).loadVideoDetail(work)
            assertTrue(code, detail.streams.isEmpty())
            val external = detail.externalPlayers.single()
            assertEquals(code, "原站选源 · $code", external.label)
            assertEquals(code, "JAV.GURU", external.provider)
            assertEquals(code, work, external.url)
            assertEquals(code, listOf(work), http.requests.map { it.url })
        }
    }

    @Test
    fun combinesBothButtonFormatsInDocumentOrderWithoutAdsOrDownloads() = runTest {
        val http = FakeHttpClientAdapter()
        val source = requireNotNull(JavGuruSitePlugin(http).videoSource)
        http.onGet(work, body = """
            <h1>Sample</h1>
            <a id="wp-btn-iframe" data-localize="one">stream jk</a>
            <a class="wp-btn-iframe__shortcode" data-localize="two">STREAM <b>LU</b></a>
            <a id="wp-btn-iframe" data-localize="again">STREAM JK</a>
            <a id="wp-btn-iframe" data-localize=" ">STREAM VI</a>
            <a id="wp-btn-iframe" data-localize="ad" href="https://ads.example/">STREAM SB</a>
            <a id="wp-btn-iframe" data-localize="file" download>STREAM VO</a>
            <a id="wp-btn-iframe" data-localize="disabled" aria-disabled="true">STREAM DD</a>
            <a id="wp-btn-iframe" data-localize="other">Download SB</a>
            <a id="wp-btn-iframe" data-localize="unknown">STREAM AD</a>
        """)
        val detail = source.loadVideoDetail(work)
        assertTrue(detail.streams.isEmpty())
        assertEquals("原站选源 · JK、LU", detail.externalPlayers.single().label)
        assertEquals(work, detail.externalPlayers.single().url)
        assertEquals(listOf(work), http.requests.map { it.url })

        http.onGet(work, body = """<h1>Sample</h1><a id="wp-btn-iframe" data-localize="ad" href="/ad">STREAM JK</a>""")
        val fallback = source.loadVideoDetail(work).externalPlayers.single()
        assertEquals("打开原网页", fallback.label)
        assertTrue(fallback.provider.isBlank())
    }

    @Test
    fun listingMirrorsDoesNotGrantNetworkAccessOrFollowFrames() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JavGuruSitePlugin(http)
        val codes = listOf("SB", "VO", "LU", "VI", "DD", "JK")
        val buttons = codes.joinToString("") { """<a id="wp-btn-iframe" data-localize="$it">STREAM $it</a>""" }
        http.onGet(work, body = "<h1>Sample</h1>$buttons")
        val detail = requireNotNull(plugin.videoSource).loadVideoDetail(work)
        assertEquals("原站选源 · SB、VO、LU、VI、DD、JK", detail.externalPlayers.single().label)
        assertEquals(listOf(work), http.requests.map { it.url })
        assertTrue(detail.streams.isEmpty())
        assertEquals(
            setOf("jav.guru", "cdn.javguru.cc", "premilkyway.com", "latencywriter-uplink.com", "tnmr.org",
                "s1q2105.com", "97bf1.com", "cloudatacdn.com", "maxstream.org"),
            plugin.descriptor.networkProfile.mediaDomains,
        )
        assertTrue(plugin.descriptor.networkProfile.apiHosts.isEmpty())
    }

    @Test
    fun declaredMediaTakesPriorityEvenWhenThePickerIsPresent() = runTest {
        val http = FakeHttpClientAdapter()
        val source = requireNotNull(JavGuruSitePlugin(http).videoSource)
        for ((mime, hls) in listOf("application/vnd.apple.mpegurl" to true, "video/mp4" to false)) {
            val video = """<video><source src="/fixture/sample" type="$mime"></video>"""
            http.onGet(work, body = page("SB", video))
            val detail = source.loadVideoDetail(work)
            val stream = detail.streams.single()
            assertEquals(mime, stream.mimeTypeHint)
            assertEquals(hls, stream.isHls)
            assertEquals("原站选源 · SB", detail.externalPlayers.single().label)
        }
    }
}
