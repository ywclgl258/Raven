package com.raven.app

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.model.sourceId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.sites.video.JavGuruSitePlugin
import java.io.File
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.map

/** Parse two real player formats, then substitute local HLS only at the Media3 transport boundary. */
internal class JavGuruHlsFixture(folder: File, private val releaseLu: CompletableDeferred<Unit>) : HttpClientAdapter {
    companion object {
        const val PAGE = "https://jav.guru/42/sample/"
    }
    private val responses = mutableMapOf<String, SiteHttpResponse>()
    private val playlists = listOf("SB", "LU").associateWith { id ->
        listOf("m3u8", "m4s").forEach { suffix ->
            val name = "guru-$id.$suffix"
            InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input ->
                File(folder, name).outputStream().use { input.copyTo(it) }
            }
        }
        Uri.fromFile(File(folder, "guru-$id.m3u8")).toString()
    }

    init {
        val sb = mirror("SB", "x", "javclan.com", "premilkyway.com") { url -> """var links={"hls2":"$url"};""" }
        val lu = mirror("LU", "e", "streamhihi.com", "tnmr.org") { url ->
            """jwplayer("vplayer").setup({sources:[{file:"$url"}]});"""
        }
        respond(PAGE, "<h1>Test</h1>$sb$lu")
    }

    fun plugin(): SitePlugin {
        val real = JavGuruSitePlugin(this)
        val source = requireNotNull(real.videoSource)
        return object : SitePlugin by real {
            override val videoSource = object : VideoSource {
                override suspend fun loadVideoDetail(url: String) = playbackDetails(url).last()

                override fun playbackDetails(url: String) = source.playbackDetails(url).map { detail ->
                    detail.copy(streams = detail.streams.map { stream ->
                        check(stream.isHls)
                        stream.copy(url = playlists.getValue(requireNotNull(stream.sourceId)))
                    })
                }
            }
        }
    }

    override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
        if (request.url == "https://streamhihi.com/e/sample") releaseLu.await()
        return responses.getValue(request.url)
    }

    private fun respond(url: String, body: String) {
        responses[url] = SiteHttpResponse(200, url, body = body.encodeToByteArray())
    }

    private fun mirror(id: String, key: String, host: String, cdn: String, script: (String) -> String): String {
        val base = "https://jav.guru/searcho/"
        val loader = "$base?${key}d=test"
        val redirect = "$base?${key}r=321"
        val embed = "https://$host/e/sample"
        val master = "https://node.$cdn/hls2/test/master.m3u8?t=test"
        respond(loader, """
            <div id="box" data-a="1" data-b="2" data-c="3"></div>
            <script>window.cfg={cid:'box',base:'$base',rtype:'$key',keys:['data-a','data-b','data-c']}</script>
        """)
        responses[redirect] = SiteHttpResponse(302, redirect, mapOf("Location" to listOf(embed)))
        respond(embed, """<script>eval(function(p,a,c,k,e,d){return p}('0',36,1,'${script(master)}'.split('|'),0,{}))</script>""")
        respond(master, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=580000,RESOLUTION=640x360\n360.m3u8")
        return """
            <a id="wp-btn-iframe" data-localize="btn$id">STREAM $id</a>
            <script>var btn$id={"iframe_url":"${Base64.encode(loader.encodeToByteArray())}"};</script>
        """
    }
}
