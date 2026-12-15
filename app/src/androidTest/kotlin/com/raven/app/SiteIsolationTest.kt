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
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.network.HostPacer
import com.raven.app.core.security.InMemoryVaultStorage
import com.raven.app.core.security.SessionVault
import com.raven.app.core.security.VaultCipher
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.settings.SiteCatalogEndpoints
import com.raven.app.feature.settings.SiteCatalogSyncer
import com.raven.app.feature.settings.SiteCodeBundle
import com.raven.app.feature.settings.siteConfigPublicKey
import com.raven.app.sites.audio.Asmr100SitePlugin
import com.raven.app.sites.comic.MangacopySitePlugin
import com.raven.app.sites.comic.RelamanhuaSitePlugin
import com.raven.app.sites.novel.CopynovelSitePlugin
import com.raven.app.sites.video.HanimeSitePlugin
import com.raven.app.sites.video.IwaraSitePlugin
import com.raven.app.sites.video.R34vSitePlugin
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
        val bootstrap = GlobalContext.get().get<SiteBootstrap>()
        assertEquals(SiteStartup.READY, kotlinx.coroutines.withTimeout(60_000) { bootstrap.awaitNavigation() })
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
                <div class="player-col"><div class="hh-player"><iframe class="player" src="/embed?id=101"></iframe></div></div>""",
            "https://www.manwacs.cc/cate?page=1" to "<html></html>",
            "https://www.manwacs.cc/api/search?type=mh&page=1&pageSize=20&keyword=sample" to
                """{"code":200,"data":{"list":[{"id":102,"title":"Sample"}],"total":1}}""",
            "https://hohoj.tv/embed?id=101" to """<video id="my-video" src="$stream"></video>""",
            chapter to """<h1>Title</h1><div id="TextContent"><p>第一段</p></div>""",
        )
        val transport = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                assertFalse(request.allowCookies)
                assertFalse(request.followRedirects)
                if (request.url == "https://manwauu.cc/cate?page=1") {
                    return SiteHttpResponse(301, request.url, mapOf("Location" to listOf("https://www.manwacs.cc/cate?page=1")))
                }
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
            val inspected = Json.decodeFromString<SiteDescriptor>(response)
            val expected = if (id == SiteId.COSERSLOVE) {
                val videos = host.descriptor.sections.single { it.id == "videos" }
                assertEquals(MediaKind.PHOTO, videos.fallbackMediaKind)
                assertEquals(null, inspected.sections.single { it.id == "videos" }.fallbackMediaKind)
                host.descriptor.copy(sections = host.descriptor.sections.map {
                    if (it == videos) it.copy(fallbackMediaKind = null) else it
                })
            } else host.descriptor
            assertEquals(id.value, expected, inspected)
            id
        }
        assertEquals(if (standalone) SiteId.ALL_LIVE + sampleId else SiteId.ALL_LIVE, loaded)
        verifyLogin(bundles)
        if (standalone) {
            val v3 = Json.parseToJsonElement(bytes("index.json").decodeToString())
                .jsonObject.getValue("schemaVersion").jsonPrimitive.content == "3"
            assertEquals(v3, sampleId in registry.catalog.value.signedOrigins)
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
        val request = FeedRequest(SiteId.MANWA2, query = "sample")
        val search = parse(request.siteId, "search", Json.encodeToString(request))
        assertEquals("102", Json.decodeFromString<FeedPage>(search).items.single().id)
        val novel = parse(SiteId.LINOVELIB, "chapter", chapter)
        assertEquals(NovelContentBlock.Paragraph("第一段"), Json.decodeFromString<NovelChapterContent>(novel).blocks.single())
    }

    private suspend fun verifyLogin(bundles: Map<SiteId, SiteCodeBundle>) {
        val vault = SessionVault(GlobalContext.get().get<VaultCipher>(), InMemoryVaultStorage())
        val transport = LoginFixtures()
        val runner = IsolatedSiteRunner(InstrumentationRegistry.getInstrumentation().targetContext, transport, vault)
        val hosts = listOf(
            IwaraSitePlugin(transport, vault), Asmr100SitePlugin(transport, vault),
            R34vSitePlugin(transport, vault), HanimeSitePlugin(transport, vault),
            MangacopySitePlugin(transport, vault), RelamanhuaSitePlugin(transport, vault),
            CopynovelSitePlugin(transport, vault),
        )
        for (host in hosts) {
            val auth = SiteWorkerAuth(host, vault) { input ->
                assertFalse(input.payload.contains("fixture-password"))
                runner.call(host.descriptor, bundles.getValue(host.id), "login", input.payload, input)
            }
            val signedIn = auth.loginWithCredentials("demo", "fixture-password")
            assertEquals(host.id.value, "demo", signedIn.username)
            assertEquals(host.id.value, 1, transport.posts[host.id])
            if (host.id == SiteId.IWARA) {
                val failure = runCatching { auth.loginWithCredentials("other", "fixture-password") }.exceptionOrNull()
                assertEquals(SiteException.AuthRequired::class.java, failure?.javaClass)
                assertEquals(2, transport.posts[host.id])
                assertEquals(signedIn, auth.currentAuthState())
                assertEquals("fixture-session", vault.getBearerToken(host.id))
            }
        }
    }

    private class LoginFixtures : HttpClientAdapter {
        val posts = mutableMapOf<SiteId, Int>()

        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            assertFalse(request.allowCookies || request.followRedirects || request.allowRetry)
            val id = requireNotNull(request.siteId)
            if (request.method == SiteHttpMethod.GET) {
                if (id in posts) return SiteHttpResponse(404, request.url)
                val csrf = """<input name="_token" value="csrf"><input name="remember_me_csrf_token" value="csrf">"""
                return SiteHttpResponse(200, request.url, body = csrf.encodeToByteArray())
            }
            posts[id] = posts.getOrDefault(id, 0) + 1
            if (id == SiteId.IWARA) {
                assertEquals("https://apiq.iwara.tv/auth/login", request.url)
                val fields = Json.parseToJsonElement(requireNotNull(request.body).decodeToString()).jsonObject
                assertEquals("fixture-password", fields.getValue("password").jsonPrimitive.content)
                if (posts[id] != 1) return SiteHttpResponse(401, request.url, body = "{}".encodeToByteArray())
            }
            val cookies = mapOf("Set-Cookie" to listOf("PHPSESSID=demo; Path=/", "hanime1_session=demo; Path=/"))
            val body = """{"token":"fixture-session","code":200,"results":{"token":"fixture-session"}}"""
            val form = id == SiteId.HANIME1 || id == SiteId.R34V
            return SiteHttpResponse(200, request.url, if (form) cookies else emptyMap(), body.encodeToByteArray())
        }
    }

    private suspend fun installAndRestore(
        registry: SiteRegistry,
        file: File,
        runner: IsolatedSiteRunner,
        bytes: (String) -> ByteArray,
    ): Map<SiteId, SiteCodeBundle> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val pinned = "index.code.sig" in instrumentation.context.assets.list("").orEmpty()
        val publicKeys = instrumentation.targetContext.assets
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val config = keys.generateKeyPair()
        val code = keys.generateKeyPair()
        val index = bytes("index.json")
        val digest = index.toByteString().sha256().hex()
        val manifest = Json.parseToJsonElement(index.decodeToString()).jsonObject
        val v3 = manifest.getValue("schemaVersion").jsonPrimitive.content == "3"
        val legacy = "https://fixture-updates.example/sites/index.json"
        val signed = "https://fixture-updates.example/sites/v3/index.json"
        val assets = manifest.getValue("entries").jsonArray.associate { item ->
            val row = item.jsonObject
            row.getValue("sha256").jsonPrimitive.content to row.getValue("id").jsonPrimitive.content
        } + (manifest.getValue("workerSha256").jsonPrimitive.content to "worker")
        val paths = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            val path = url.pathSegments.last()
            val indexUrl = if (v3) signed else legacy
            assertEquals(indexUrl.substringBeforeLast('/'), url.toString().substringBeforeLast("/signatures/")
                .substringBeforeLast("/packages/").removeSuffix("/index.json"))
            paths.add(path)
            val data = when (path) {
                "index.json" -> index
                "$digest.sig" -> if (pinned) bytes("index.json.sig") else config.sign(index)
                "$digest.code.sig" -> if (pinned) bytes("index.code.sig") else code.sign(index)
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
                { if (pinned) publicKeys.siteConfigPublicKey() else config.public.encoded },
                { _, _ -> error("Unexpected rule") },
                endpoint = legacy,
                endpoints = SiteCatalogEndpoints(signed = signed.takeIf { v3 }),
                codeKey = { if (pinned) publicKeys.siteConfigPublicKey("site-code-signing-public.der") else code.public.encoded },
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
