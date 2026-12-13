package com.raven.app.tools.sitecanary

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteLoginResult
import com.raven.app.core.sitespi.SiteWire
import com.raven.app.core.sitespi.WorkerSession
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class SiteBundleTest {
    private val offline = object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest) = error("Unexpected network")
    }
    private val registry = productionRegistry(offline)

    private fun parse(id: SiteId, op: String, payload: String, vararg pages: Pair<String, String>): String {
        val request = ByteArrayOutputStream()
        DataOutputStream(request).use { stream ->
            stream.writeUTF(registry.require(id).javaClass.name)
            stream.writeUTF(id.value)
            val wire = SiteWire(DataInputStream(byteArrayOf().inputStream()), stream)
            wire.start(op, payload, WorkerSession())
            pages.forEach { (url, body) ->
                wire.respond(SiteHttpResponse(200, url, body = body.encodeToByteArray()))
            }
        }
        val response = ByteArrayOutputStream()
        SiteWorker.run(DataInputStream(request.toByteArray().inputStream()), DataOutputStream(response))
        return DataInputStream(response.toByteArray().inputStream()).use { stream ->
            val wire = SiteWire(stream, DataOutputStream(ByteArrayOutputStream()))
            pages.forEach { (url, _) ->
                assertEquals("http", stream.readUTF())
                assertEquals(url, wire.request().url)
            }
            assertEquals("result", stream.readUTF())
            ByteArray(stream.readInt()).also(stream::readFully).decodeToString()
        }
    }

    @Test fun isolatedFeedUsesBrokerAndReturnsParsedData() {
        val id = SiteId.COSBLAY
        val url = registry.require(id).descriptor.baseUrl
        val body = """<div class="inside-article"><div class="post-image"><a href="$url/12345.html">
            <img src="$url/cover.jpg"></a></div><h2 class="entry-title"><a href="$url/12345.html">Item</a></h2></div>"""
        val raw = parse(id, "feed", Json.encodeToString(FeedRequest(id)), "$url/" to body)
        assertEquals("12345", Json.decodeFromString<FeedPage>(raw).items.single().id)
    }

    @Test fun newSitesRoundTripTypedFeedItemsThroughTheIsolatedWorker() {
        val pages = mapOf(
            SiteId.BUONDUA to ("https://buondua.com/hot" to """<h2><a href="/sample-10">Album</a></h2>"""),
            SiteId.JAV_GURU to ("https://jav.guru/" to """<article><h2><a href="/10/sample/">Clip</a></h2></article>"""),
            SiteId.XASIAT to ("https://www.xasiat.com/latest-updates/" to
                """<a href="/videos/10/sample/"><img alt="Clip" src="/cover.jpg"></a>"""),
            SiteId.PIXIBB to ("https://hub.pixibb.com/home/" to
                """<article><h2 class="post-title"><a href="https://sexy.pixibb.com/sample/videos/">Clip</a></h2></article>"""),
        )
        pages.forEach { (site, page) ->
            val raw = parse(site, "feed", Json.encodeToString(FeedRequest(site)), page)
            val item = Json.decodeFromString<FeedPage>(raw).items.single()
            assertEquals(site, item.siteId)
            assertEquals(if (site == SiteId.BUONDUA) MediaKind.PHOTO else MediaKind.VIDEO, item.kind)
        }
    }

    @Test fun isolatedNovelReturnsTypedParagraphs() {
        val url = "https://www.linovelib.com/novel/1/2.html"
        val body = """<h1>Title</h1><div id="TextContent"><p>第一段</p></div>"""
        val chapter = Json.decodeFromString<NovelChapterContent>(parse(SiteId.LINOVELIB, "chapter", url, url to body))
        assertEquals(NovelContentBlock.Paragraph("第一段"), chapter.blocks.single())
    }

    @Test fun isolatedVideoParsesTwoPublicPages() {
        val base = "https://hohoj.tv"
        val url = "$base/video?id=101"
        val stream = "https://video-7.ggjav.com/samples/master.m3u8"
        val raw = parse(SiteId.HOHOJ, "video", url,
            url to """<meta property="og:title" content="Sample">
                <div class="player-col"><iframe class="player" src="/embed?id=101"></iframe></div>""",
            "$base/embed?id=101" to """<video id="my-video" src="$stream"></video>""",
        )
        assertEquals(stream, Json.decodeFromString<VideoDetail>(raw).streams.single().url)
    }

    @Test fun credentialSiteAuthenticatesInTemporaryWorkerState() {
        val request = ByteArrayOutputStream()
        val id = SiteId.IWARA
        DataOutputStream(request).use { stream ->
            val wire = SiteWire(DataInputStream(byteArrayOf().inputStream()), stream)
            stream.writeUTF(registry.require(id).javaClass.name)
            stream.writeUTF(id.value)
            wire.start("login", Json.encodeToString(mapOf("username" to "demo", "password" to "marker")), WorkerSession())
            wire.respond(SiteHttpResponse(200, "https://apiq.iwara.tv/auth/login", body = """{"token":"fixture-token"}""".encodeToByteArray()))
        }
        val response = ByteArrayOutputStream()
        SiteWorker.run(DataInputStream(request.toByteArray().inputStream()), DataOutputStream(response))
        DataInputStream(response.toByteArray().inputStream()).use { stream ->
            val wire = SiteWire(stream, DataOutputStream(ByteArrayOutputStream()))
            assertEquals("http", stream.readUTF())
            val sent = wire.request()
            assertEquals("https://apiq.iwara.tv/auth/login", sent.url)
            assertEquals(id, sent.siteId)
            assertEquals("result", stream.readUTF())
            val login = Json.decodeFromString<SiteLoginResult>(wire.readBytes(SiteWire.MAX_RESULT).decodeToString())
            assertEquals("fixture-token", login.bearerToken)
            assertEquals("demo", login.username)
        }
    }

    @Test fun everyBuiltInOpensWithPublicTransportAndEphemeralSession() {
        val plugins = registry.allPlugins()
        assertEquals(SiteId.ALL_LIVE, plugins.map { it.id })
        plugins.forEach { host ->
            val isolated = openSite(host.javaClass.name, offline)
            assertEquals(host.descriptor, isolated.descriptor)
            assertEquals(host.feedSource != null, isolated.feedSource != null)
            assertEquals(host.searchSource != null, isolated.searchSource != null)
        }
    }
}
