package com.raven.app

import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.model.CommentAvatar
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.ReaderSideRow
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WorkSection
import com.raven.app.core.sitespi.CatalogSite
import com.raven.app.core.sitespi.CommentAction
import com.raven.app.core.sitespi.CommentCommand
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkDeclaration
import com.raven.app.feature.settings.SiteCodeBundle
import com.raven.app.sites.comic.EhentaiSitePlugin
import com.raven.app.sites.comic.JmcomicSitePlugin
import com.raven.app.sites.comic.MangacopySitePlugin
import com.raven.app.sites.gallery.FourKupSitePlugin
import com.raven.app.sites.novel.CopynovelSitePlugin
import com.raven.app.sites.video.IwaraSitePlugin
import java.net.URI
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkPluginIsolationTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val assets = test.context.assets
    private fun bytes(name: String) = assets.open(name).use { it.readBytes() }

    @Test fun independentWorkerDeclaresLayoutAndLoadsTwoPages() = runBlocking {
        requireIsolationAssets("draft.json", "worker.dex", "samplefeed.dex")
        val draft = Json.parseToJsonElement(bytes("draft.json").decodeToString()).jsonObject
        val row = draft.getValue("entries").jsonArray.map { it.jsonObject }
            .single { it.getValue("id").jsonPrimitive.content == "samplefeed" }
        val descriptor = Json.decodeFromJsonElement<SiteDescriptor>(row.getValue("descriptor"))
        val bundle = SiteCodeBundle(
            row.getValue("entry").jsonPrimitive.content, bytes("worker.dex"), bytes("samplefeed.dex"), ownsOrigins = true,
        )
        val url = "${descriptor.baseUrl}/watch/1"
        val fixture = object : HttpClientAdapter {
            val requests = mutableListOf<String>()

            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                assertFalse(request.allowCookies)
                assertFalse(request.followRedirects)
                val offset = requests.size
                assertEquals("$url/comments?offset=$offset", request.url)
                requests.add(request.url)
                val comment = CommentItem("c$offset", "Reader", "Comment $offset")
                val page = WorkCommentPage(listOf(comment), 1.takeIf { offset == 0 })
                return SiteHttpResponse(200, request.url, body = Json.encodeToString(page).encodeToByteArray())
            }
        }
        val runner = IsolatedSiteRunner(test.targetContext, fixture)
        val original = CatalogSite.withSignedOrigins(descriptor)
        val plugin = PublicSitePlugin(original, { false }) { operation, payload ->
            runner.call(descriptor, bundle, operation, payload)
        }
        val inspected = runner.call(descriptor, bundle, "inspect", "")
        assertEquals(descriptor, Json.decodeFromString<SiteDescriptor>(inspected))
        val features = plugin.workFeatures()
        assertEquals(WorkSection.TAGS, features.layout.detail?.first())
        assertEquals(ReaderSection.THEME, features.layout.reader?.first())
        assertEquals(0, fixture.requests.size)
        val comments = requireNotNull(features.comments)
        val first = comments.loadComments(url, 0)
        assertEquals("c0", first.comments.single().id)
        val second = comments.loadComments(url, requireNotNull(first.nextOffset))
        assertEquals("c1", second.comments.single().id)
        assertNull(second.nextOffset)
        assertEquals(2, fixture.requests.size)
    }

    @Test fun previousMangaDexUsesItsOriginalConstructor() = runBlocking {
        requireIsolationAssets("previous-mangacopy.dex", "worker.dex")
        val old = bytes("previous-mangacopy.dex")
        if (isolationSchema != null) {
            val stamp = Json.parseToJsonElement(bytes("previous.json").decodeToString()).jsonObject
            assertEquals(stamp.getValue("sha256").jsonPrimitive.content, old.toByteString().sha256().hex())
            assertFalse("Current site substituted for historical fixture", old.contentEquals(bytes("mangacopy.dex")))
        }
        val fixture = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse = error("Unexpected network")
        }
        val site = MangacopySitePlugin(fixture)
        val bundle = SiteCodeBundle(site.javaClass.name, bytes("worker.dex"), old)
        val runner = IsolatedSiteRunner(test.targetContext, fixture)
        val raw = runner.call(site.descriptor, bundle, "inspect", WorkDeclaration.INSPECT)
        val declaration = Json.decodeFromString<WorkDeclaration>(raw)
        assertTrue(declaration.chapterComments && declaration.pagedComments)
        assertNull(declaration.layout.menu.toolbar)
    }

    @Test fun discussionWorkersReadOnlyTheirOwnPageAndExposeLocalLikes() = runBlocking {
        requireIsolationAssets("worker.dex", "ehentai.dex", "jmcomic.dex", "iwara.dex", "4kup.dex")
        val sessions = InMemorySiteSessionStore()
        val iwara = """{"results":[{"id":"42","body":"Hello"}]}"""
        val bodies = mapOf(
            "/g/12345/abcdef1234/" to
                """<div id="cdiv"><div class="c1"><div class="c6" id="comment_42">Hello</div></div></div>""",
            "/album/420001" to """<h1 id="book-name">Title</h1><a class="reading" href="/photo/420001">Read</a>
                <div id="comment-block"><div class="timeline-item" data-cid="42">
                <div class="timeline-content">Hello</div></div></div>""",
            "/sample-4kup-set/" to """<ol class="comment-list"><li id="comment-42" class="comment">
                <article class="comment-body"><div class="comment-content"><p>Hello</p></div></article></li></ol>""",
            "/video/vid123/comments" to iwara,
            "/image/vid123/comments" to iwara,
        )
        val fixture = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                assertEquals(SiteHttpMethod.GET, request.method)
                val body = bodies.getValue(URI(request.url).path)
                return SiteHttpResponse(200, request.url, body = body.encodeToByteArray())
            }
        }
        val runner = IsolatedSiteRunner(test.targetContext, fixture, sessions)
        val works = listOf(
            EhentaiSitePlugin(fixture, sessions) to listOf("/g/12345/abcdef1234/"),
            JmcomicSitePlugin(fixture) to listOf("/photo/420002#album=420001"),
            FourKupSitePlugin(fixture) to listOf("/sample-4kup-set/"),
            IwaraSitePlugin(fixture, sessions) to listOf("/video/vid123", "/image/vid123"),
        )
        works.forEach { (site, paths) ->
            val host = object : SitePlugin { override val descriptor = site.descriptor }
            val bundle = SiteCodeBundle(site.javaClass.name, bytes("worker.dex"), bytes("${site.id.value}.dex"))
            val plugin = PublicSitePlugin(host, { false }) { operation, payload ->
                runner.call(host.descriptor, bundle, operation, payload)
            }
            val features = plugin.workFeatures()
            val actions = requireNotNull(features.interactions) { site.id.value }
            assertTrue(actions.options.localLikes && actions.work.isEmpty() && actions.chapter.isEmpty())
            val subjects = paths.map { path ->
                val page = requireNotNull(features.comments).loadComments(host.descriptor.baseUrl + path, 0)
                assertEquals("Hello", page.comments.single().body)
                assertEquals(setOf("42"), page.targets?.replyCounts?.keys)
                requireNotNull(page.targets).subjectId
            }
            assertEquals(paths.size, subjects.distinct().size)
        }
    }

    @Test fun copyCommentsResolveParentIdsThroughTheWorkerWithoutFallback() = runBlocking {
        requireIsolationAssets("worker.dex", "mangacopy.dex", "copynovel.dex")
        val posts = mutableListOf<String>()
        val sessions = InMemorySiteSessionStore()
        val fixture = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                val uri = URI(request.url)
                if (request.method == SiteHttpMethod.POST) {
                    assertEquals(RequestSessionScope.SITE, request.sessionScope)
                    assertFalse(request.allowCookies || request.allowRetry || request.followRedirects)
                    assertFalse(request.headers.keys.any { it.equals("Authorization", true) })
                    assertEquals(sessions.authEpoch(SiteId.MANGACOPY), request.authEpoch)
                    assertEquals(if (uri.path.endsWith("/roast")) null else "platform=3", uri.query)
                    assertEquals("https://www.mangacopy.com", request.headers["Origin"])
                    posts += uri.path.substringAfter("/member/") + " " + requireNotNull(request.body).decodeToString()
                    return SiteHttpResponse(200, request.url, body = """{"code":200}""".encodeToByteArray())
                }
                val data = when (uri.path.substringAfter("/api/v3/")) {
                    "comic2/story" -> """{"comic":{"uuid":"parent"}}"""
                    "book/story" -> """{"uuid":"parent"}"""
                    "roasts" -> {
                        assertTrue(uri.query.contains("chapter_id=8") && uri.query.contains("offset=0"))
                        """{"list":[{"id":"7","comment":"Chapter eight"}],"total":1}"""
                    }
                    "comments", "bookcomments" -> {
                        assertTrue(uri.query.contains("_id=parent"))
                        if (uri.query.contains("reply_id=21")) {
                            """{"list":[{"id":"45","comment":"Reply"}],"total":1}"""
                        } else {
                            assertTrue(uri.query.contains("offset=20"))
                            """{"list":[{"id":"21","comment":"Hello","count":1}],"total":21}"""
                        }
                    }
                    else -> """{"api":[]}"""
                }
                val body = """{"code":200,"results":$data}"""
                return SiteHttpResponse(200, request.url, body = body.encodeToByteArray())
            }
        }
        val runner = IsolatedSiteRunner(test.targetContext, fixture, sessions)
        val works = listOf(
            MangacopySitePlugin(fixture) to "/comic/story/chapter/8",
            CopynovelSitePlugin(fixture) to "/book/story/volume/7-e1",
        )
        works.forEach { (site, path) ->
            val host = object : SitePlugin { override val descriptor = site.descriptor }
            val bundle = SiteCodeBundle(site.javaClass.name, bytes("worker.dex"), bytes("${site.id.value}.dex"))
            val plugin = PublicSitePlugin(host, { false }) { operation, payload ->
                runner.call(host.descriptor, bundle, operation, payload)
            }
            val features = plugin.workFeatures()
            val legacy = runner.call(host.descriptor, bundle, "inspect", WorkDeclaration.LEGACY_INSPECT)
            assertFalse(legacy.contains("\"discussion\"") || legacy.contains("\"menu\""))
            assertEquals(CommentAvatar.SMALL, features.layout.discussion.avatar)
            assertFalse(features.layout.discussion.dividers)
            val actions = requireNotNull(features.interactions)
            assertTrue(actions.options.localLikes)
            assertEquals(setOf(CommentAction.POST, CommentAction.REPLY), actions.work)
            val older = runner.call(host.descriptor, bundle, "inspect", WorkDeclaration.INSPECT_V2)
            assertTrue(Json.decodeFromString<WorkDeclaration>(older).workActions.isEmpty())
            val source = requireNotNull(features.comments)
            val page = source.loadComments(host.descriptor.baseUrl + path, 20)
            assertEquals("Hello", page.comments.single().body)
            assertNull(page.nextOffset)
            val url = host.descriptor.baseUrl + path
            val targets = requireNotNull(page.targets)
            assertEquals(1, targets.replyCounts["21"])
            val replies = requireNotNull(actions.replies).loadReplies(url, "21", 0)
            assertEquals("Reply", replies.comments.single().body)
            val post = CommentCommand(url, false, CommentAction.POST, text = "abc", subjectId = targets.subjectId)
            if (site is MangacopySitePlugin) {
                assertTrue(runCatching { actions.submit(post) }.exceptionOrNull() is SiteException.AuthRequired)
                assertTrue(posts.isEmpty())
                sessions.saveBearerToken(SiteId.MANGACOPY, "fixture", null)
            }
            actions.submit(post)
            actions.submit(post.copy(action = CommentAction.REPLY, commentId = "45"))
            if (site is MangacopySitePlugin) {
                assertEquals(ReaderSection.CATALOG, features.layout.menu.toolbar?.first())
                val discussion = requireNotNull(features.chapterComments).loadComments(host.descriptor.baseUrl + path, 0)
                assertEquals("Chapter eight", discussion.comments.single().body)
                assertEquals(1, discussion.total)
                assertEquals(setOf(CommentAction.POST), actions.chapter)
                actions.submit(post.copy(chapter = true, subjectId = requireNotNull(discussion.targets).subjectId))
            } else {
                assertEquals(ReaderSideRow.PROGRESS, features.layout.menu.sideRow)
                assertNull(features.chapterComments)
            }
        }
        assertEquals(listOf(
            "comment comic_id=parent&comment=abc",
            "comment comic_id=parent&comment=abc&reply_id=45",
            "roast chapter_id=8&roast=abc&_update=true",
            "bookcomment book_id=parent&comment=abc&reply_id=",
            "bookcomment book_id=parent&comment=abc&reply_id=45",
        ), posts)
    }
}
