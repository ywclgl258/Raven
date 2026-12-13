package com.raven.app

import android.os.Build
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.network.HostPacer
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.settings.SiteCatalogSyncer
import com.raven.app.feature.settings.SiteCodeBundle
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.koin.core.context.GlobalContext

class SiteIsolationTest {
    @Test fun allPackagesLoadAndPublicPageParsesOutsideHost() = runBlocking {
        val test = InstrumentationRegistry.getInstrumentation()
        val assets = test.context.assets
        assumeTrue(Build.VERSION.SDK_INT >= 29 && "draft.json" in assets.list("").orEmpty())
        fun bytes(path: String) = assets.open(path).use { it.readBytes() }
        val registry = SiteRegistry(GlobalContext.get().get<SiteRegistry>().builtIns)
        val sampleId = SiteId("samplefeed")
        val standalone = "samplefeed.dex" in assets.list("").orEmpty() &&
            bytes("draft.json").decodeToString().contains("\"samplefeed\"")
        assertEquals(null, registry.knownDescriptor(sampleId))
        val className = "com.raven.app.sites.portable.SampleSitePlugin"
        assertFalse(runCatching { test.targetContext.classLoader.loadClass(className) }.isSuccess)
        val sample = MediaItem(sampleId, "1", "https://sample.example/watch/1", MediaKind.VIDEO, "Example")
        val examplePage = Json.encodeToString(FeedPage(listOf(sample)))
        val exampleVideo = VideoDetail(sample, streams = listOf(VideoStream("HD", "HD", "https://sample.example/video")))
        val origin = registry.require(SiteId.COSBLAY).descriptor.baseUrl
        val video = "https://hohoj.tv/video?id=101"
        val stream = "https://video-7.ggjav.com/samples/master.m3u8"
        val chapter = "https://www.linovelib.com/novel/1/2.html"
        val samples = mapOf(
            "https://sample.example/feed?page=1" to examplePage,
            "https://sample.example/search?q=Example" to examplePage,
            sample.url to Json.encodeToString(exampleVideo),
            "$origin/" to """<div class="inside-article"><div class="post-image"><a href="$origin/12345.html">
                <img src="$origin/cover.jpg"></a></div><h2 class="entry-title"><a href="$origin/12345.html">Item</a></h2></div>""",
            video to """<meta property="og:title" content="Sample">
                <div class="player-col"><iframe class="player" src="/embed?id=101"></iframe></div>""",
            "https://hohoj.tv/embed?id=101" to """<video id="my-video" src="$stream"></video>""",
            chapter to """<h1>Title</h1><div id="TextContent"><p>第一段</p></div>""",
        )
        val transport = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                assertFalse(request.allowCookies)
                assertFalse(request.followRedirects)
                val html = samples.getValue(request.url)
                return SiteHttpResponse(200, request.url, body = html.encodeToByteArray())
            }
        }
        val runner = IsolatedSiteRunner(test.targetContext, transport)
        val file = File(test.targetContext.cacheDir, "${UUID.randomUUID()}.preferences_pb")
        val bundles = try {
            installAndRestore(registry, file, runner, ::bytes)
        } finally {
            file.delete()
        }
        val loaded = bundles.map { (id, bundle) ->
            val host = registry.require(id)
            val response = runner.call(host.descriptor, bundle, "inspect", "")
            assertEquals(id.value, host.descriptor, Json.decodeFromString<SiteDescriptor>(response))
            id
        }
        assertEquals(if (standalone) SiteId.ALL_LIVE + sampleId else SiteId.ALL_LIVE, loaded)
        if (standalone) {
            val added = registry.require(sampleId)
            assertEquals(added, registry.findForHost("sample.example"))
            val home = requireNotNull(added.feedSource).loadHome()
            assertEquals(sample, home.primaryFeedPage?.items?.single())
            val search = requireNotNull(added.searchSource).search(FeedRequest(sampleId, query = "Example"))
            assertEquals(sample, search.items.single())
            val source = requireNotNull(added.videoSource)
            assertEquals(exampleVideo, source.loadVideoDetail(sample.url))
            assertEquals(exampleVideo.streams, source.refreshStreams(sample.url))
        }
        // Invoke the worker directly so a fallback cannot hide a broken package or reach a real site.
        suspend fun parse(id: SiteId, operation: String, payload: String): String =
            runner.call(registry.require(id).descriptor, bundles.getValue(id), operation, payload)
        val feed = parse(SiteId.COSBLAY, "feed", Json.encodeToString(FeedRequest(SiteId.COSBLAY)))
        assertEquals("12345", Json.decodeFromString<FeedPage>(feed).items.single().id)
        val detail = parse(SiteId.HOHOJ, "video", video)
        assertEquals(stream, Json.decodeFromString<VideoDetail>(detail).streams.single().url)
        val novel = parse(SiteId.LINOVELIB, "chapter", chapter)
        assertEquals(NovelContentBlock.Paragraph("第一段"), Json.decodeFromString<NovelChapterContent>(novel).blocks.single())
    }

    private suspend fun installAndRestore(
        registry: SiteRegistry,
        file: File,
        runner: IsolatedSiteRunner,
        bytes: (String) -> ByteArray,
    ): Map<SiteId, SiteCodeBundle> {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val config = keys.generateKeyPair()
        val code = keys.generateKeyPair()
        val index = bytes("index.json")
        val digest = index.toByteString().sha256().hex()
        val manifest = Json.parseToJsonElement(index.decodeToString()).jsonObject
        val assets = manifest.getValue("entries").jsonArray.associate { item ->
            val row = item.jsonObject
            row.getValue("sha256").jsonPrimitive.content to row.getValue("id").jsonPrimitive.content
        } + (manifest.getValue("workerSha256").jsonPrimitive.content to "worker")
        val paths = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.pathSegments.last()
            paths.add(path)
            val data = when (path) {
                "index.json" -> index
                "$digest.sig" -> config.sign(index)
                "$digest.code.sig" -> code.sign(index)
                else -> bytes(assets.getValue(path.removeSuffix(".dex")) + ".dex")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(data.toResponseBody()).build()
        }.build()
        val loaded = linkedMapOf<SiteId, SiteCodeBundle>()
        repeat(2) { pass ->
            val job = SupervisorJob()
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
            val sync = SiteCatalogSyncer(
                client, HostPacer(delayFn = {}), store, if (pass == 0) SiteRegistry(registry.builtIns) else registry,
                { config.public.encoded },
                { _, _ -> error("Unexpected rule") }, codeKey = { code.public.encoded },
                loadCode = { plugin, bundle ->
                    if (pass == 1) loaded[plugin.id] = bundle
                    PublicSitePlugin(plugin, { false }) { operation, payload ->
                        runner.call(plugin.descriptor, bundle, operation, payload)
                    }
                },
                inspect = { descriptor, bundle ->
                    Json.decodeFromString<SiteDescriptor>(runner.call(descriptor, bundle, "inspect", ""))
                },
            )
            try {
                if (pass == 0) sync.refresh() else sync.restore()
                assertEquals(assets.size + 3, paths.size)
            } finally {
                job.cancelAndJoin()
            }
        }
        return loaded
    }

    private fun KeyPair.sign(body: ByteArray) = Signature.getInstance("SHA256withRSA").run {
        initSign(this@sign.private)
        update(body)
        sign()
    }
}
