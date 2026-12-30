package com.raven.app

import android.os.Build
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.network.HostPacer
import com.raven.app.core.network.RavenHttpClient
import com.raven.app.core.security.InMemoryVaultStorage
import com.raven.app.core.security.SessionVault
import com.raven.app.core.security.VaultCipher
import com.raven.app.core.sitespi.AccountReadPlugin
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentRequest
import com.raven.app.core.sitespi.WorkDeclaration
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
import java.util.Collections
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
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.koin.core.context.GlobalContext

internal val isolationSchema: String?
    get() = InstrumentationRegistry.getArguments().getString("ravenIsolationSchema")

/** Ordinary runtime tests have only the four update fixtures. A dedicated suite must never skip. */
internal fun requireIsolationAssets(vararg names: String) {
    val available = InstrumentationRegistry.getInstrumentation().context.assets.list("").orEmpty().toSet()
    val missing = names.toSet() - available
    val supported = Build.VERSION.SDK_INT >= 29 && missing.isEmpty()
    if (isolationSchema == null) assumeTrue(supported)
    else check(supported) { "Site isolation requires API 29+ and all fixtures. Missing: $missing" }
}

class SiteIsolationTest {
    @Test fun portableParserAndChannelIndexRunInTheIsolatedProcess() = runBlocking {
        val test = InstrumentationRegistry.getInstrumentation()
        val assets = test.context.assets
        requireIsolationAssets("draft.json", "worker.dex", "missav.dex")
        fun bytes(path: String) = assets.open(path).use { it.readBytes() }
        val rows = Json.parseToJsonElement(bytes("draft.json").decodeToString()).jsonObject.getValue("entries").jsonArray
        val row = rows.map { it.jsonObject }.firstOrNull { it.getValue("id").jsonPrimitive.content == SiteId.MISSAV.value }
        assertEquals("61", requireNotNull(row).getValue("minHostVersion").jsonPrimitive.content)
        val bundle = SiteCodeBundle(row.getValue("entry").jsonPrimitive.content,
            bytes("worker.dex"), bytes("missav.dex"))
        val transport = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                assertEquals("https://missav.ws/new", request.url)
                val body = """<div class="missav_media-thumbnail missav_media-group">
                    <a href="/ab-112"><img alt="Demo" src="/cover.jpg"></a>
                    <span class="missav_media-absolute">01:02:03</span>
                    <div class="missav_media-truncate"><a href="/ab-112">Title</a></div></div>"""
                return SiteHttpResponse(200, request.url, body = body.encodeToByteArray())
            }
        }
        val runner = IsolatedSiteRunner(test.targetContext, transport)
        val descriptor = com.raven.app.sites.video.MissavSitePlugin(transport).descriptor
        val reply = runner.call(descriptor, bundle, "inspect", "channels-v1")
        val channels = Json.decodeFromString<Map<String, List<SiteSectionSpec>>>(reply.removePrefix("channels-v1\n"))
        assertTrue(channels.getValue(descriptor.id.value).any { it.id == "new" })
        assertFalse(channels.values.flatten().any { it.requiresAuth || it.accountList != null })
        val request = FeedRequest(descriptor.id, section = "new")
        val feed = runner.call(descriptor, bundle, "feed", Json.encodeToString(request))
        val item = Json.decodeFromString<FeedPage>(feed).items.single()
        assertEquals("Title", item.title)
        assertEquals(3723, item.durationSeconds)
    }

    @Test fun allPackagesLoadAndPublicPageParsesOutsideHost() = runBlocking {
        val test = InstrumentationRegistry.getInstrumentation()
        val assets = test.context.assets
        requireIsolationAssets("draft.json", "index.json", "worker.dex")
        fun bytes(path: String) = assets.open(path).use { it.readBytes() }
        val bootstrap = GlobalContext.get().get<SiteBootstrap>()
        assertEquals(SiteStartup.READY, kotlinx.coroutines.withTimeout(60_000) { bootstrap.awaitNavigation() })
        val replay = if (InstrumentationRegistry.getArguments().getString("ravenReplay").toBoolean()) {
            SignedBundleReplay(test)
        } else null
        val installed = GlobalContext.get().get<SiteRegistry>().builtIns
        val registry = replay?.offlineRegistry() ?: SiteRegistry(installed)
        assertEquals(installed.map { it.descriptor }, registry.builtIns.map { it.descriptor })
        val sampleId = SiteId("samplefeed")
        val standalone = "samplefeed.dex" in assets.list("").orEmpty() &&
            bytes("draft.json").decodeToString().contains("\"samplefeed\"")
        if (isolationSchema != null) assertTrue("Standalone samplefeed missing", standalone)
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
            "$origin/page/2/?s=blue%20sky" to """<div class="inside-article">
                <div class="post-image"><a href="$origin/33333.html"><img src="$origin/sky.jpg"></a></div>
                <h2 class="entry-title"><a href="$origin/33333.html">Blue sky</a></h2></div>""",
            "https://buondua.com/tag/sky?start=20" to
                """<div class="items-row"><h2><a href="/river-123">River</a></h2></div>""",
            "https://hub.pixibb.com/model/sky/" to """<div class="featured__post-single">
                <h2 class="post-title"><a href="https://cosplay.pixibb.com/sky/">Sky</a></h2></div>""",
            "https://coswives.com/character/sky?page=2" to
                """<article class="post-card"><a class="card-title" href="/post/sky">Sky</a></article>""",
            "https://foamgirl.net/?post_type=post&s=sky" to """<ul id="index_ajax_list"><li class="i_list">
                <a class="thumb-srcbox" href="/456789.html">
                    <figure><img data-original="https://cdn.foamgirl.net/wp-content/uploads/sky.jpg"></figure>
                </a>
                <div class="case_info"><a class="meta-title" href="/456789.html">Sky</a></div></li></ul>""",
            "https://nhentai.net/api/v2/galleries/456/comments?page=1" to """
                {"num_pages":1,"total":1,"result":[{"gallery_id":456,"id":123,"poster":{"username":"River"},"body":"Sample"}]}""",
            "https://javmenu.com/rank/censored/actress" to """<div class="page-content">
                <div class="card"><a href="/actor/AbCd"><img data-src="https://c0.jdbstatic.com/sample.jpg"></a>
                <h4 class="series-card-text">River</h4></div></div>""",
            "https://javmenu.com/actor/AbCd" to """<div class="video-list-item">
                <div class="card"><a href="/DEMO-123"><img src="/cover.jpg"></a>
                <h5 class="card-title">Sample</h5></div></div>""",
            "https://www.guazimanhua.com/top.php?period=week" to """<article class="mobile-rank-card">
                <a class="mobile-rank-cover" href="/comic.php?id=901"></a><h2>Forest</h2></article>""",
            "https://m.hipmh.com/tag/sky" to """<div id="manga-list-container" data-tag-id="108"></div>""",
            "https://hipapi1.s3file.top/v1/mangas?tag=108&page=1&per_page=18" to
                """{"data":{"page":1,"total_pages":1,"items":[{"mid":"m-109","title":"Sky"}]}}""",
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
                replay?.workerResponse(request)?.let { return it }
                if (request.url == "https://www.manwacx.cc/cate?page=1") {
                    return SiteHttpResponse(503, request.url)
                }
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
            installAndRestore(registry, file, runner, replay, ::bytes)
        } finally {
            file.delete()
        }
        // AccountReadPlugin appends the APK-managed menu after public directories.
        // Check the wire descriptor before that transformation and the exact installed order after it.
        val rawAccounts = listOf(Asmr100SitePlugin(transport))
        val managed = registry.builtIns.filterIsInstance<AccountReadPlugin>().associateBy { it.id }
        assertEquals(managed.keys, rawAccounts.map { it.id }.toSet())
        test.targetContext.installAccountReads(rawAccounts).forEach { installed ->
            assertEquals(installed.id.value, managed.getValue(installed.id).descriptor, installed.descriptor)
        }
        val rawPlugins = (registry.builtIns + rawAccounts).associateBy { it.id }
        val loaded = bundles.map { (id, bundle) ->
            val host = registry.require(id)
            val response = runner.call(host.descriptor, bundle, "inspect", "")
            val inspected = Json.decodeFromString<SiteDescriptor>(response)
            val expected = rawPlugins[id]?.descriptor ?: host.descriptor
            assertEquals(id.value, expected, inspected)
            registry.builtIns.firstOrNull { it.id == id }?.let { original ->
                val actual = runner.call(host.descriptor, bundle, "inspect", WorkDeclaration.INSPECT)
                val expectedWork = original.workFeatures().declaration(id, legacy = false)
                assertEquals(id.value, expectedWork, Json.decodeFromString<WorkDeclaration>(actual))
            }
            id
        }
        assertEquals(SiteId.ALL_LIVE, loaded.filterNot { it == sampleId })
        assertEquals(if (standalone) 1 else 0, loaded.count { it == sampleId })
        SiteId.FROZEN.forEach { id ->
            assertEquals(null, registry.get(id))
            assertEquals("base", registry.catalog.value.sources[id]?.origin)
            val record = registry.builtIns.single { it.id == id }
            assertTrue(registry.record(id) === record)
            assertFalse(registry.allDescriptors().any { it.id == id })
            assertFalse(registry.withCapability(SiteCapability.SEARCH).any { it.id == id })
            record.descriptor.allHosts.forEach { hostname ->
                assertEquals(null, registry.findForHost(hostname))
                assertEquals(null, registry.findForRequestHost(hostname))
                assertEquals(null, registry.findForMediaHost(hostname))
                assertEquals(null, registry.resolveLink("https://$hostname/"))
            }
        }
        replay?.verify(registry, bundles)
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
        val archives = mapOf(
            FeedRequest(SiteId.COSBLAY, query = "blue sky", page = 2) to "33333",
            FeedRequest(SiteId.BUONDUA, query = "sky", scope = SearchScope.TAG, page = 2) to "123",
            FeedRequest(SiteId.PIXIBB, query = "sky", scope = SearchScope.AUTHOR) to "cosplay.pixibb.com:sky",
            FeedRequest(SiteId.COSWIVES, query = "sky", scope = SearchScope.CHARACTER, page = 2) to "sky",
            FeedRequest(SiteId.FOAMGIRL, query = "sky") to "456789",
            FeedRequest(SiteId.HIPMH, section = "tag", query = "sky") to "m-109",
        )
        archives.forEach { (request, id) ->
            val result = parse(request.siteId, "search", Json.encodeToString(request))
            assertEquals(request.siteId.value, id, Json.decodeFromString<FeedPage>(result).items.single().id)
        }
        val rank = FeedRequest(SiteId.GUAZIMANHUA, section = "rank_week")
        val ranked = parse(rank.siteId, "feed", Json.encodeToString(rank))
        assertEquals("901", Json.decodeFromString<FeedPage>(ranked).items.single().id)
        val discussion = WorkCommentRequest("https://nhentai.net/g/456/", 0, includeTargets = true)
        val reply = parse(SiteId.NHENTAI, WorkDeclaration.COMMENTS, Json.encodeToString(discussion))
        val page = Json.decodeFromString<WorkCommentPage>(reply)
        assertEquals("River", page.comments.single().author)
        assertEquals("456", page.targets?.subjectId)
        assertEquals(setOf("123"), page.targets?.replyCounts?.keys)
        val actors = FeedRequest(SiteId.JAVMENU, section = "actors_censored")
        val directory = parse(actors.siteId, "directory", Json.encodeToString(actors))
        val entry = Json.decodeFromString<List<DirectoryEntry>>(directory).single()
        assertEquals("AbCd", entry.id)
        assertEquals("https://javmenu.com/actor/AbCd", entry.url)
        val host = registry.require(actors.siteId)
        assertTrue(requireNotNull(host.directorySource).filterLoadedPages("actors_censored"))
        val actor = requireNotNull(host.linkResolver).resolve(entry.url) as ResolvedLink.Feed
        assertEquals(actor.request, entry.feedRequest)
        val works = parse(actors.siteId, "feed", Json.encodeToString(actor.request))
        assertEquals("DEMO-123", Json.decodeFromString<FeedPage>(works).items.single().id)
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
                assertEquals("access-fixture", vault.getBearerToken(host.id))
            }
        }
    }

    private class LoginFixtures : HttpClientAdapter {
        val posts = mutableMapOf<SiteId, Int>()

        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            assertFalse(request.allowCookies || request.followRedirects || request.allowRetry)
            val id = requireNotNull(request.siteId)
            if (request.method == SiteHttpMethod.GET) {
                if (id in posts) {
                    val profile = """<a id="user-modal-trigger" href="/user/42">Account</a>"""
                    return SiteHttpResponse(404, request.url, body = profile.encodeToByteArray())
                }
                val csrf = """<input name="_token" value="csrf"><input name="remember_me_csrf_token" value="csrf">"""
                return SiteHttpResponse(200, request.url, body = csrf.encodeToByteArray())
            }
            if (request.url == "https://apiq.iwara.tv/user/token") {
                assertEquals(SiteId.IWARA, id)
                assertTrue(request.headers.containsKey("Authorization"))
                return SiteHttpResponse(200, request.url, body = """{"accessToken":"access-fixture"}""".encodeToByteArray())
            }
            posts[id] = posts.getOrDefault(id, 0) + 1
            if (id == SiteId.IWARA) {
                assertEquals("https://apiq.iwara.tv/user/login", request.url)
                val fields = Json.parseToJsonElement(requireNotNull(request.body).decodeToString()).jsonObject
                assertEquals("fixture-password", fields.getValue("password").jsonPrimitive.content)
                if (posts[id] != 1) return SiteHttpResponse(401, request.url, body = "{}".encodeToByteArray())
            }
            val cookies = mapOf("Set-Cookie" to listOf("PHPSESSID=demo; Path=/", "hanime1_session=demo; Path=/"))
            val body = """{"token":"fixture-session","code":200,"results":{"token":"fixture-session"}}"""
            val form = id == SiteId.HANIME1 || id == SiteId.R34V
            return SiteHttpResponse(
                200, request.url, if (form) cookies else emptyMap(),
                (if (id == SiteId.R34V) """<a href="/logout/">Logout</a>""" else body).encodeToByteArray(),
            )
        }
    }

    @Test
    @SdkSuppress(maxSdkVersion = 28)
    fun legacyHostReadsStatusWithoutDownloadingCode() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bootstrap = GlobalContext.get().get<SiteBootstrap>()
        assertEquals(SiteStartup.READY, kotlinx.coroutines.withTimeout(60_000) { bootstrap.awaitNavigation() })
        val registry = SiteRegistry(GlobalContext.get().get<SiteRegistry>().builtIns)
        val file = File(context.cacheDir, "${UUID.randomUUID()}.preferences_pb")
        try {
            val loaded = installAndRestore(registry, file, null) { path ->
                check(path == "index.json") { "A legacy host requested code: $path" }
                context.assets.open("site-base-index.json").use { it.readBytes() }
            }
            assertTrue(loaded.isEmpty())
            assertEquals(SiteId.ALL_LIVE.toSet(), registry.catalog.value.statuses.keys)
            assertTrue(registry.catalog.value.sources.values.all { it.origin == "base" })
        } finally {
            file.delete()
        }
    }

    private suspend fun installAndRestore(
        registry: SiteRegistry,
        file: File,
        runner: IsolatedSiteRunner?,
        replay: SignedBundleReplay? = null,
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
        val schema = manifest.getValue("schemaVersion").jsonPrimitive.content
        val v3 = schema == "3"
        isolationSchema?.let { assertEquals("Wrong fixture channel", it, schema) }
        val server = ControlledLoopback.socket(backlog = 8)
        val baseOrigin = "http://127.0.0.1:${server.localPort}"
        val legacy = "$baseOrigin/sites/index.json"
        val signed = "$baseOrigin/sites/v3/index.json"
        val rows = manifest.getValue("entries").jsonArray.map { it.jsonObject }
        val frozen = rows.filter { SiteId(it.getValue("id").jsonPrimitive.content).isFrozen }
        if (isolationSchema != null) {
            assertEquals(SiteId.FROZEN.toSet(), frozen.map { SiteId(it.getValue("id").jsonPrimitive.content) }.toSet())
            assertTrue(frozen.all { it.getValue("status").jsonPrimitive.content == "retired" })
        }
        val active = rows.filter { it !in frozen && it.getValue("status").jsonPrimitive.content == "active" }
        val assets = active.associate { row ->
            row.getValue("sha256").jsonPrimitive.content to row.getValue("id").jsonPrimitive.content
        } + (manifest.getValue("workerSha256").jsonPrimitive.content to "worker")
        val expectedPaths = listOf("index.json", "$digest.sig") +
            if (runner == null) emptyList() else listOf("$digest.code.sig") + assets.keys.map { "$it.dex" }
        val paths = Collections.synchronizedList(mutableListOf<String>())
        val serverThread = Thread {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    socket.use { s ->
                        val reader = s.getInputStream().bufferedReader()
                        val reqLine = reader.readLine() ?: return@use
                        val rawPath = reqLine.split(' ').getOrNull(1).orEmpty()
                        reader.lineSequence().firstOrNull(String::isEmpty)
                        val path = rawPath.substringAfterLast('/')
                        paths.add(path)
                        val data = when (path) {
                            "index.json" -> index
                            "$digest.sig" -> if (pinned) bytes("index.json.sig") else config.sign(index)
                            "$digest.code.sig" -> if (pinned) bytes("index.code.sig") else code.sign(index)
                            else -> bytes(assets.getValue(path.removeSuffix(".dex")) + ".dex")
                        }
                        val out = s.getOutputStream()
                        out.write("HTTP/1.1 200 OK\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        out.write(data)
                        out.flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val client = RavenHttpClient(proxy = java.net.Proxy.NO_PROXY)
        val loaded = linkedMapOf<SiteId, SiteCodeBundle>()
        try {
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
                    loadCode = if (runner == null) null else { plugin, bundle ->
                        if (pass == 1) loaded[plugin.id] = bundle
                        val host = replay?.observeHost(plugin) ?: plugin
                        PublicSitePlugin(host, { false }, signedOrigins = bundle.ownsOrigins) { operation, payload ->
                            replay?.workerCalled(plugin.id, operation)
                            runner.call(plugin.descriptor, bundle, operation, payload)
                        }
                    },
                    inspectChannels = if (runner == null) null else { descriptor, bundle ->
                        val reply = runner.call(descriptor, bundle, "inspect", "channels-v1")
                        if (reply.startsWith("channels-v1\n")) {
                            Json.decodeFromString<Map<String, List<SiteSectionSpec>>>(reply.substringAfter('\n'))
                        } else emptyMap()
                    },
                    inspect = if (runner == null) null else { descriptor, bundle ->
                        Json.decodeFromString<SiteDescriptor>(runner.call(descriptor, bundle, "inspect", ""))
                    },
                )
                try {
                    if (pass == 0) sync.refresh() else sync.restore()
                    assertEquals("Unexpected package request during pass $pass", expectedPaths.sorted(), paths.sorted())
                } finally {
                    job.cancelAndJoin()
                }
            }
        } finally {
            runCatching { server.close() }
            serverThread.join(1_000)
        }
        return loaded
    }

    private fun KeyPair.sign(body: ByteArray) = Signature.getInstance("SHA256withRSA").run {
        initSign(this@sign.private)
        update(body)
        sign()
    }
}
