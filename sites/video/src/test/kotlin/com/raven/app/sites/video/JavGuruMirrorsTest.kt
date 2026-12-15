package com.raven.app.sites.video

import com.raven.app.core.model.sourceId
import com.raven.app.core.sitespi.PlaybackSourceState
import com.raven.app.core.sitespi.playbackSources
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlin.io.encoding.Base64
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JavGuruMirrorsTest {
    private val http = FakeHttpClientAdapter()
    private val source = requireNotNull(JavGuruSitePlugin(http).videoSource)
    private val work = "https://jav.guru/42/sample/"
    private val search = "https://jav.guru/searcho/"
    private val viApi = "https://vidara.to/api/stream"
    private val video = "https://files.cloudatacdn.com/fixture/sample"
    private val lu = "https://streamhihi.com/e/sample"
    private val jk = "https://maxstream.org/embed-sample.html"
    private val vo = "https://allisonargueworker.com/e/sample"
    private val dd = "https://playmogo.com/e/sample"
    private val viMaster = "https://h.s1q2105.com/hls/id/master.m3u8?token=fixture"
    private val luMaster = "https://h.tnmr.org/hls2/media/master.m3u8?t=fixture"
    private val jkMaster = "https://s3.maxstream.org/hls2/media/master.m3u8?t=fixture"
    private val voMaster = "https://h.latencywriter-uplink.com/engine/media/master.m3u8?t=fixture"
    private val playlist = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=1280x720\nmid.m3u8?t=sample"

    private fun route(code: String, key: String, embed: String): String {
        val loader = "$search?${key}d=sample"
        http.onGet(loader, body = """
            <div id="box" data-a="A" data-b="B" data-c="C"></div>
            <script>window.cfg={cid:'box',base:'$search',rtype:'$key',keys:['data-a','data-b','data-c']}</script>
        """)
        http.onGet("$search?${key}r=CBA", code = 302, headers = mapOf("Location" to listOf(embed)))
        return """
            <a id="wp-btn-iframe" data-localize="button$code">STREAM $code</a>
            <script>var button$code={"iframe_url":"${Base64.encode(loader.encodeToByteArray())}"};</script>
        """
    }

    private fun pack(script: String) =
        """<script>eval(function(p,a,c,k,e,d){return p}('0',36,1,'$script'.split('|'),0,{}))</script>"""

    private fun voe(code: String): String {
        val config = """{"file_code":"$code","source":"$voMaster","direct_access_url":"https://ads.test/fake.mp4"}"""
        val inner = Base64.encode(config.encodeToByteArray()).reversed().map { (it.code + 3).toByte() }.toByteArray()
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
        val encoded = Base64.encode(inner).map { c ->
            val index = alphabet.indexOf(c)
            if (index < 0) c else alphabet[index / 26 * 26 + (index + 13) % 26]
        }.joinToString("").chunked(5).joinToString("^^")
        return """<script type="application/json">["$encoded"]</script>"""
    }

    private fun arrange() {
        val voHop = "https://javlesbians.com/e/sample"
        val ddHop = "https://vide0.net/e/sample"
        val page = route("LU", "e", lu) + route("JK", "o", jk) + route("VI", "c", "https://vidara.to/e/sample") +
            route("VO", "t", voHop) + route("DD", "h", ddHop) + route("LU", "e", lu)
        http.onGet(work, body = "<h1>Sample</h1>$page")
        http.onGet(lu, body = pack("""jwplayer("vplayer").setup({sources:[{file:"$luMaster"}]});"""))
        http.onGet(jk, body = pack("""var player=new Playerjs({id:"playerjs",file:"$jkMaster"});"""))
        http.onGet("https://vidara.to/e/sample", body = """<script>fetch("/api/stream"); player.streaming_url</script>""")
        http.onPost(viApi) { request ->
            assertEquals("""{"filecode":"sample","device":"android","codecs":[]}""", request.body?.decodeToString())
            SiteHttpResponse(200, viApi, body = """{"filecode":"sample","streaming_url":"$viMaster"}""".encodeToByteArray())
        }
        http.onGet(voHop, code = 302, headers = mapOf("Location" to listOf(vo)))
        http.onGet(vo, body = voe("sample"))
        http.onGet(ddHop, code = 301, headers = mapOf("Location" to listOf(dd)))
        http.onGet(dd, body = """<script>$.get('/pass_md5/sample/fixture', function(data) {});</script>""")
        http.onGet("https://playmogo.com/pass_md5/sample/fixture", body = video)
        http.onGetDynamic(video) { request ->
            assertEquals("bytes=0-31", request.rangeHeader)
            SiteHttpResponse(206, video, mapOf("content-range" to listOf("bytes 0-31/5000"),
                "content-type" to listOf("video/mp4")), ByteArray(32).also { "ftyp".encodeToByteArray().copyInto(it, 4) })
        }
        listOf(luMaster, jkMaster, viMaster).forEach { http.onGet(it, body = playlist) }
        http.onGet(voMaster, body = playlist.replace("BANDWIDTH", """AUDIO="audio",BANDWIDTH"""))
    }

    @Test
    fun separatesRegionalErrorsAndRetriesOnlyTheFailedMirror() = runTest {
        arrange()
        http.onGet(jk, code = 403, body = "not available in your region")
        http.onGet(lu, code = 503, body = "try later")
        val detail = source.loadVideoDetail(work)
        assertEquals(PlaybackSourceState.REGION_RESTRICTED, detail.playbackSources["JK"])
        assertEquals(PlaybackSourceState.FAILED, detail.playbackSources["LU"])
        assertEquals(PlaybackSourceState.READY, detail.playbackSources["VI"])
        http.onGet(lu, body = pack("""jwplayer("vplayer").setup({sources:[{file:"$luMaster"}]});"""))
        val before = http.requests.size
        val retry = requireNotNull(source.retryPlaybackSource(work, "LU"))
        assertEquals(setOf("LU"), retry.streams.map { it.sourceId }.toSet())
        assertTrue(retry.streams.any { it.quality == "720p" })
        assertEquals(PlaybackSourceState.READY, retry.playbackSources["LU"])
        assertEquals(listOf(work, "$search?ed=sample", "$search?er=CBA", lu, luMaster), http.requests.drop(before).map { it.url })
    }

    @Test
    fun exposesDistinctSourcesInButtonOrderAndKeepsSeparateAudioOnMaster() = runTest {
        arrange()
        val detail = source.loadVideoDetail(work)
        assertEquals("原站选源 · LU、JK、VI、VO、DD", detail.externalPlayers.single().label)
        val streams = detail.streams.groupBy { it.sourceId }
        assertEquals(listOf("LU", "JK", "VI", "VO", "DD"), streams.keys.toList())
        assertEquals(listOf("LU", "JK", "VI"), detail.streams.filter { it.quality == "720p" }.map { it.sourceId })
        assertEquals(voMaster, streams.getValue("VO").single().url)
        assertEquals("video/mp4", streams.getValue("DD").single().mimeTypeHint)
        assertEquals(1, http.requests.count { it.url == lu })
        assertTrue(http.requests.filterNot { it.url.startsWith("https://jav.guru/") }.all {
            it.sessionScope == RequestSessionScope.ISOLATED && !it.allowCookies && !it.followRedirects &&
                !it.allowCache && !it.allowRetry && it.headers.isEmpty()
        })
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun publishesPlayableMirrorsBeforeSlowOrTimedOutRequestsFinish() = runTest {
        arrange()
        http.onGetDynamic(luMaster) {
            delay(4_000)
            SiteHttpResponse(200, luMaster, body = playlist.encodeToByteArray())
        }
        http.onGetDynamic(video) {
            delay(30_000)
            error("mirror timeout not enforced")
        }
        val snapshots = source.playbackDetails(work).map { detail ->
            Triple(testScheduler.currentTime, detail.streams.map { it.sourceId }.distinct(), detail.playbackSources)
        }.toList()
        assertEquals(0L, snapshots.first().first)
        val playable = snapshots.distinctBy { it.second }
        assertEquals(listOf(1, 2, 3, 4), playable.map { it.second.size })
        assertEquals(4_000L, playable.last().first)
        assertEquals(PlaybackSourceState.CHECKING, snapshots.first().third["DD"])
        assertEquals(PlaybackSourceState.FAILED, snapshots.last().third["DD"])
        assertEquals(listOf("LU", "JK", "VI", "VO"), snapshots.last().second)
        assertEquals(15_000L, testScheduler.currentTime)
        assertEquals(1, http.requests.count { it.url == work })
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun leavingAfterFirstPlayableSourceCancelsPendingMirrors() = runTest {
        arrange()
        http.onGetDynamic(lu) {
            delay(5_000)
            error("pending request survived cancellation")
        }
        assertTrue(source.playbackDetails(work).first().streams.isNotEmpty())
        assertEquals(0L, testScheduler.currentTime)
        assertTrue(http.requests.none { it.url == luMaster })
    }

    @Test
    fun failuresAreIsolatedAndCannotCrossFilesOrHosts() = runTest {
        arrange()
        http.onGet(vo, body = voe("other"))
        http.onPost(viApi) { SiteHttpResponse(200, viApi, body = """{"filecode":"other","streaming_url":"$viMaster"}""".encodeToByteArray()) }
        http.onGetDynamic(lu) {
            delay(30_000)
            error("mirror timeout not enforced")
        }
        http.onGet(video, code = 302, headers = mapOf("Location" to listOf("https://other.test/file")))
        val result = source.loadVideoDetail(work)
        assertEquals(listOf("JK"), result.streams.map { it.sourceId }.distinct())
        assertTrue(http.requests.none { it.url in setOf(voMaster, viMaster, luMaster, "https://other.test/file") })
        assertEquals(work, result.externalPlayers.single().url)
    }

    @Test
    fun rejectsCrossProviderMastersSpoofedFilesAndChangedHopIds() = runTest {
        arrange()
        http.onGet("https://javlesbians.com/e/sample", code = 302, headers = mapOf("location" to listOf("$vo-other")))
        http.onGet(jk, body = pack("""new Playerjs({file:"$luMaster"})"""))
        http.onGet(lu, body = pack("""jwplayer("vplayer").setup({sources:[{file:"$jkMaster"}]});"""))
        http.onGet(video, code = 206, headers = mapOf("Content-Range" to listOf("bytes 0-31/5000"),
            "Content-Type" to listOf("video/mp4")), body = "x".repeat(32))
        val result = source.refreshStreams(work)
        assertEquals(listOf("VI"), result.map { it.sourceId }.distinct())
        assertTrue(http.requests.none { it.url in setOf(vo, "$vo-other", luMaster, jkMaster) })
    }
}
