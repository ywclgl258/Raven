package com.raven.app

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.security.SessionVault
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** Separate adapters let the test distinguish a successful worker result from an APK retry. */
internal class SignedUpdateReplay {
    private suspend fun sites(http: HttpClientAdapter, sessions: SessionVault) =
        InstrumentationRegistry.getInstrumentation().verifiedOfflinePlugins(http, sessions)
            .filter { it.id in listOf(SiteId.MANGACOPY, SiteId.COPYNOVEL, SiteId.ASMR100, SiteId.HANIME1) }
            .associateBy { it.id }.also { check(it.size == 4) }

    private val control = ReplayPages()
    private val host = ReplayPages()
    val worker = ReplayPages()
    suspend fun originals(sessions: SessionVault) = sites(host, sessions)
    val calls = mutableListOf<String>()

    suspend fun verify(registry: SiteRegistry, sessions: SessionVault) {
        val expected = sites(control, sessions)
        suspend fun <T> compare(
            id: SiteId,
            capability: String,
            operation: String,
            scenario: String = "正常",
            action: suspend (SitePlugin) -> T,
        ) {
            control.resetCounts()
            val reference = action(expected.getValue(id))
            calls.clear()
            host.resetCounts()
            worker.resetCounts()
            val result = action(registry.require(id))
            assertEquals("${id.value} $operation $scenario", reference, result)
            val delegated = calls.isEmpty()
            if (delegated) {
                assertTrue("host must have handled $operation", host.requests.get() > 0)
            } else {
                assertTrue("actual worker calls: $calls", calls.all { it == operation })
                assertEquals("worker dispatches for $id $operation", if (operation == "feed") 2 else 1, calls.size)
                assertTrue("no worker request for $operation", worker.requests.get() > 0)
            }
            val fallback = !delegated && host.requests.get() > 0
            if (scenario == "正常") check(!fallback) { "Unexpected host retry for ${id.value} $operation" }
            if (host.requests.get() > 0) {
                assertEquals("host requests for $id $operation", control.requests.get(), host.requests.get())
            }
            val engine = when {
                delegated -> "APK-host"
                fallback -> "kotlin-dex+APK"
                else -> "kotlin-dex"
            }
            val source = registry.catalog.value.sources.getValue(id)
            val fields = listOf(id.value, capability, scenario, operation, engine, if (fallback) 1 else 0, source.digest)
            InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                putString("ravenReplay", fields.joinToString("|"))
                putString("ravenRouteCounts", "${control.requests.get()}|${worker.requests.get()}|${host.requests.get()}")
                putString("ravenDiscoveryCounts", listOf(control, worker, host).joinToString("|") { it.discoveryCounts() })
            })
        }

        compare(SiteId.MANGACOPY, "首页与频道", "feed") { site ->
            val feed = requireNotNull(site.feedSource)
            val request = FeedRequest(site.id, section = "latest")
            val first = feed.loadFeed(request)
            val second = feed.loadFeed(request.copy(page = 2, cursor = first.nextCursor))
            assertEquals(listOf("update/newest:1", "update/newest:2"), listOf(first.nextCursor, second.nextCursor))
            first to second
        }
        for (id in expected.keys) {
            compare(id, "搜索", "search") { site ->
                requireNotNull(site.searchSource).search(FeedRequest(id, query = "Sky")).also {
                    assertEquals(id.value, "Sky", it.items.single().title)
                }
            }
        }
        // The wire protocol includes the navigation destination resolved lazily by the APK.
        suspend fun directory(site: SitePlugin, section: String, page: Int, query: String? = null) =
            requireNotNull(site.directorySource).loadDirectory(section, page, query).map { entry ->
                if (site !== expected.getValue(site.id)) return@map entry
                val resolver = site.linkResolver
                val target = if (resolver?.canHandle(entry.url) == true) resolver.resolve(entry.url) as? ResolvedLink.Feed else null
                entry.copy(feedRequest = target?.request?.takeIf { it.siteId == site.id })
            }
        compare(SiteId.MANGACOPY, "目录", "directory") { site ->
            directory(site, "topics", 2, "new").also {
                assertEquals("New works", it.single().title)
            }
        }
        compare(SiteId.ASMR100, "目录", "directory") { site ->
            directory(site, "tags", 1).also { assertTrue(it.isNotEmpty()) }
        }
        compare(SiteId.MANGACOPY, "图集与看图", "gallery") { site ->
            requireNotNull(site.gallerySource).loadGalleryDetail("https://www.mangacopy.com/comic/sky/chapter/ch-1")
                .also {
                    assertEquals("sky:ch-1", it.item.id)
                    assertEquals("https://s3.mangafunb.fun/p.jpg", it.pages.single().imageUrl)
                }
        }
        compare(SiteId.COPYNOVEL, "小说正文与章节", "novel") { site ->
            requireNotNull(site.novelSource).loadNovelDetail("https://www.mangacopy.com/book/sky").also {
                assertEquals("sky", it.item.id)
                assertTrue(it.volumes.single().lazyChapters)
            }
        }
        compare(SiteId.HANIME1, "视频详情与播放", "video") { site ->
            requireNotNull(site.videoSource).loadVideoDetail("https://hanime1.me/watch?v=9001").also {
                assertEquals("https://v.hanime1.me/9001.mp4", it.streams.single().url)
            }
        }
        // The chapter and the book detail share one ledger key. Check the decoder separately
        // so that a successful metadata read cannot stand in for verified chapter content.
        listOf(control, host, worker).forEach { it.resetCounts() }
        calls.clear()
        verifyHostChapters(expected.getValue(SiteId.COPYNOVEL), registry.require(SiteId.COPYNOVEL))

        listOf(control, host, worker).forEach { it.failureCode = 503 }
        for (id in expected.keys) {
            compare(id, "搜索", "search", "错误") { site ->
                try {
                    requireNotNull(site.searchSource).search(FeedRequest(id, query = "Unavailable"))
                    error("HTTP 503 treated as success for ${id.value}")
                } catch (error: SiteException) {
                    if (error is SiteException.Cancelled) throw error
                    error.javaClass.name
                }
            }
        }
    }

    private suspend fun verifyHostChapters(base: SitePlugin, updated: SitePlugin) {
        assertTrue(updated is PublicSitePlugin)
        val url = "https://www.mangacopy.com/book/sky/volume/"
        val reference = requireNotNull(base.novelSource)
        val source = requireNotNull(updated.novelSource)
        val first = reference.loadChapterContent(url + "7-e0")
        assertEquals(listOf(NovelContentBlock.Paragraph("第一段"), NovelContentBlock.Paragraph("第二段")), first.blocks)
        assertEquals(first, source.loadChapterContent(url + "7-e0"))
        assertEquals(1, control.textRequests.get())
        assertEquals(1, host.textRequests.get())

        val requests = host.requests.get()
        assertEquals(first, source.loadChapterContent(url + "7-e0"))
        assertEquals("warm volume and text", requests, host.requests.get())
        for (reader in listOf(reference, source)) {
            try {
                reader.loadChapterContent(url + "8-e0")
                error("Locked volume returned chapter content")
            } catch (expected: SiteException.AuthRequired) {
                assertEquals(SiteId.COPYNOVEL, expected.siteId)
            }
        }
        assertEquals(1, control.textRequests.get())
        assertEquals(1, host.textRequests.get())
        assertTrue("chapter dispatched to worker", calls.isEmpty())
        assertEquals(0, worker.requests.get())
    }

    class ReplayPages : HttpClientAdapter {
        val requests = AtomicInteger()
        val textRequests = AtomicInteger()
        private val networkProbes = AtomicInteger()
        private val versionProbes = AtomicInteger()
        @Volatile var failureCode: Int? = null

        fun resetCounts() {
            requests.set(0)
            textRequests.set(0)
            networkProbes.set(0)
            versionProbes.set(0)
        }

        fun discoveryCounts(): String = "${networkProbes.get()}|${versionProbes.get()}"

        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests.incrementAndGet()
            val uri = URI(request.url)
            val path = uri.path
            val probe = when (path) {
                "/api/v3/system/network2" -> networkProbes
                "/api/v3/system/appVersion/last" -> versionProbes
                else -> null
            }
            val chapterText = uri.host == "cdn.example.invalid" && path == "/sky.txt"
            if (probe != null || chapterText) {
                assertEquals(RequestSessionScope.ISOLATED, request.sessionScope)
                assertTrue(!request.allowCookies && !request.followRedirects)
                assertTrue(request.headers.keys.none { it.equals("Authorization", true) || it.equals("Cookie", true) })
                (probe ?: textRequests).incrementAndGet()
            }
            failureCode?.let { return SiteHttpResponse(it, request.url) }
            val row = """{"name":"Sky","path_word":"sky","uuid":"sky","cover":"https://s3.mangafunb.fun/sky.jpg"}"""
            fun response(data: String) = """{"code":200,"results":$data}"""
            val body = when {
                uri.host == "hanime1.me" && path == "/watch" -> """
                    <h3 id="shareBtn-title">Sky</h3><video id="player" poster="https://cdn.hanime1.me/sky.jpg">
                    <source src="https://v.hanime1.me/9001.mp4" size="720" type="video/mp4"></video>"""
                uri.host == "hanime1.me" -> """
                    <div class="video-item-container"><a class="video-link" href="/watch?v=9001">Watch</a>
                    <img class="main-thumb" src="https://cdn.hanime1.me/sky.jpg"><div class="title">Sky</div></div>"""
                path == "/api/tags/" -> """[{"id":12,"name":"Sky","count":3}]"""
                path.startsWith("/api/search") -> """{"works":[{"id":12345,"title":"Sky"}],
                    "pagination":{"totalCount":1,"pageSize":24,"currentPage":1}}"""
                path == "/topic" -> """<div class="specialContent comic"><div class="specialContentImage">
                    <a href="/topic/new-works"><img data-src="https://s3.mangafunb.fun/sky.jpg"></a>
                    <span class="specialContentImageSpan">New works</span></div></div>"""
                probe != null -> response("""{"api":[],"version":"3.1.1"}""")
                chapterText -> "卷首\r\n第一段\r\n第二段\r\n下一章"
                path == "/api/v3/book/sky" -> response("""{"book":$row}""")
                path == "/api/v3/book/sky/volumes" -> response("""{"list":[{"id":"7","name":"Sky","contents":[]}]}""")
                path == "/api/v3/book/sky/volume/7" || path == "/api/v3/book/sky/volume/8" -> {
                    val volume = path.substringAfterLast('/')
                    response("""{"is_lock":${volume == "8"},"is_login":false,"is_vip":${volume == "8"},"book":$row,
                        "volume":{"id":"$volume","name":"Sky","txt_addr":"https://cdn.example.invalid/sky.txt",
                        "txt_encoding":"UTF-8","contents":[{"name":"序章","content_type":1,"start_lines":1,"end_lines":3}]}}""")
                }
                path == "/api/v3/comic2/sky" -> response("""{"comic":$row,"groups":{"default":{"path_word":"default"}}}""")
                path == "/api/v3/comic/sky/group/default/chapters" ->
                    response("""{"list":[{"uuid":"ch-1","name":"Sky","seq":1}],"total":1,"offset":0}""")
                path == "/api/v3/comic/sky/chapter2/ch-1" -> response("""{"comic":$row,
                    "chapter":{"uuid":"ch-1","name":"Sky","words":[0],"contents":[{"url":"https://s3.mangafunb.fun/p.jpg"}]}}""")
                path == "/api/v3/update/newest" || path.startsWith("/api/v3/search/") -> {
                    val offset = uri.query.orEmpty().split("&").firstOrNull { it.startsWith("offset=") }
                        ?.substringAfter("=")?.toInt() ?: 0
                    response("""{"list":[$row],"total":50,"offset":$offset}""")
                }
                else -> throw AssertionError("Unexpected fixture route $path")
            }
            return SiteHttpResponse(200, request.url, body = body.encodeToByteArray())
        }
    }
}
