package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CommentAction
import com.raven.app.core.sitespi.CommentCommand
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** S1: the mangacopy chapter catalogue is either a full list or an explicit truncation. */
class MangacopyChapterCatalogTest {

    private fun jsonResp(req: SiteHttpRequest, body: String): SiteHttpResponse =
        FakeHttpClientAdapter.htmlResponse(
            url = req.url,
            html = body,
            code = 200,
            headers = mapOf("Content-Type" to listOf("application/json")),
        )

    @Test
    fun chapterDiscussionUsesOnlyTheRequestedChapterAndKeepsServerOffsets() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ it.url.contains("/roasts?") }) {
            val payload = if (it.url.contains("offset=20")) {
                """{"list":[{"id":7,"user_name":"读者","comment":"本话讨论"},{"comment":""}],"total":23}"""
            } else """{"list":[],"total":0}"""
            jsonResp(it, """{"code":200,"results":$payload}""")
        }
        val source = requireNotNull(MangacopySitePlugin(http).workFeatures().chapterComments)
        val work = "https://www.mangacopy.com/comic/stable-work"
        val page = source.loadComments("$work/chapter/ch-8", 20)
        assertEquals("本话讨论", page.comments.single().body)
        assertEquals(22, page.nextOffset)
        assertEquals(23, page.total)
        assertTrue(source.loadComments("$work/chapter/ch-9", 0).comments.isEmpty())
        assertTrue(suspendRunCatching { source.loadComments(work, 0) }.exceptionOrNull() is SiteException.ParseError)
        val requests = http.recordedRequests.map { it.url }
        assertTrue(requests.none { "/comments?" in it || "/comic2/" in it })
        val discussions = requests.filter { "/roasts?" in it }
        assertEquals(2, discussions.size)
        assertTrue("chapter_id=ch-8" in discussions.first())
        assertTrue("chapter_id=ch-9" in discussions.last())
    }

    @Test
    fun workDiscussionReadsParentWorkAndRejectsMissingList() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ it.url.contains("/comic2/stable-work") }) {
            jsonResp(it, """{"code":200,"results":{"comic":{"uuid":"work-id"}}}""")
        }
        http.onMatch({ it.url.contains("/comments?") }) {
            val payload = if (it.url.contains("offset=20")) {
                """{"list":[{"id":1,"user_name":"读者","comment":"等更新"}],"total":21}"""
            } else "{}"
            jsonResp(it, """{"code":200,"results":$payload}""")
        }
        val source = MangacopySitePlugin(http).commentSource
        val chapter = "https://www.mangacopy.com/comic/stable-work/chapter/ch-8"
        val page = source.loadComments(chapter, 20)
        assertTrue(http.recordedRequests.any { it.url.contains("comic_id=work-id") && it.url.contains("offset=20") })
        assertEquals("等更新", page.comments.single().body)
        assertEquals(null, page.nextOffset)
        val failed = suspendRunCatching { source.loadComments(chapter, 0) }
        assertTrue(failed.exceptionOrNull() is SiteException.ParseError)
    }

    @Test
    fun searchSurfacesATypedErrorForAMalformedResponse() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ req -> req.url.contains("/api/v3/search/comic") }) { req ->
            SiteHttpResponse(code = 200, finalUrl = req.url, body = "not-json".toByteArray())
        }
        val plugin = MangacopySitePlugin(http)
        val error = suspendRunCatching {
            plugin.searchSource.search(FeedRequest(siteId = SiteId.MANGACOPY, query = "orbit"))
        }.exceptionOrNull()
        assertTrue("expected typed Network error, got $error", error is SiteException.Network)
        val searchRequests = http.recordedRequests.filter { it.url.contains("/api/v3/search/comic") }
        assertTrue("expected a search request, got ${http.recordedRequests.map { it.url }}", searchRequests.isNotEmpty())
        assertTrue(searchRequests.any { it.url.contains("q=orbit") })
    }

    @Test
    fun commentWritesWithoutLoginAreRejectedBeforeAnyRequest() = runTest {
        val http = FakeHttpClientAdapter()
        val interactions = requireNotNull(MangacopySitePlugin(http).workFeatures().interactions)
        val failure = suspendRunCatching {
            interactions.submit(
                CommentCommand(
                    url = "https://www.mangacopy.com/comic/stable-work",
                    chapter = false,
                    action = CommentAction.POST,
                    text = "未登录评论",
                ),
            )
        }.exceptionOrNull()
        assertTrue(failure is SiteException.AuthRequired)
        assertTrue(http.recordedRequests.isEmpty())
    }

    @Test
    fun `serial chapter ids stay site native across reordered and reversed catalogues`() = runTest {
        val http = FakeHttpClientAdapter()
        var reversed = false
        http.onMatch({ req -> req.url.contains("/api/v3/comic2/stable-work") }) { req ->
            jsonResp(
                req,
                """{"code":200,"results":{"comic":{"name":"Stable","path_word":"stable-work","cover":""},"groups":{"default":{"path_word":"default"}}}}""",
            )
        }
        http.onMatch({ req -> req.url.contains("/api/v3/comic/stable-work/group/default/chapters") }) { req ->
            val rows = (1..3).map { """{"uuid":"uuid-$it","name":"第 $it 话"}""" }
            val ordered = if (reversed) rows.reversed() else rows
            jsonResp(req, """{"code":200,"results":{"total":3,"offset":0,"list":[${ordered.joinToString(",")}]}}""")
        }
        val mangacopy = MangacopySitePlugin(http)

        val forward = mangacopy.seriesSource.loadChapters("stable-work")
        assertEquals(listOf("stable-work:uuid-1", "stable-work:uuid-2", "stable-work:uuid-3"), forward.map { it.id })

        reversed = true
        val backward = mangacopy.seriesSource.loadChapters("stable-work")
        assertEquals(forward.map { it.id }.toSet(), backward.map { it.id }.toSet())
        assertEquals("stable-work:uuid-1", backward.last().id)
        assertEquals("uuid-3", backward.first().extra["chapterUuid"])
    }

    @Test
    fun repeatedOrInvalidPageCannotFillTheDeclaredTotal() = runTest {
        val invalidPages = listOf(
            """{"list":[{"uuid":"D"}]}""",
            """{"list":[{"name":"missing uuid"}]}""",
            """{"total":5,"list":[{"name":"missing uuid"},{"uuid":"E"}]}""",
            """{"offset":4,"list":[{"uuid":"E"}]}""",
        )
        for (second in invalidPages) {
            val http = FakeHttpClientAdapter { req ->
                val results = when {
                    "/comic2/" in req.url -> """{"comic":{"name":"Work","path_word":"work"}}"""
                    "offset=0" in req.url -> """{"total":4,"list":[{"uuid":"A"},{"uuid":"B"},{"uuid":"D"}]}"""
                    else -> second
                }
                jsonResp(req, """{"code":200,"results":$results}""")
            }
            val error = suspendRunCatching { MangacopySitePlugin(http).seriesSource.loadChapters("work") }.exceptionOrNull()
            assertTrue("Expected incomplete Copy catalogue for $second, got $error", error is SiteException.TruncatedCatalog)
            assertEquals(SiteId.MANGACOPY, (error as SiteException).siteId)
        }
    }

    @Test
    fun aGroupWithoutAPathCannotSilentlyDisappearFromTheCatalogue() = runTest {
        val http = FakeHttpClientAdapter { req ->
            val results = if ("/comic2/" in req.url) {
                """{"groups":{"a":{"path_word":"a"},"b":{"name":"Missing group"}}}"""
            } else {
                """{"total":1,"list":[{"uuid":"A"}]}"""
            }
            jsonResp(req, """{"code":200,"results":$results}""")
        }
        val error = suspendRunCatching { MangacopySitePlugin(http).seriesSource.loadChapters("work") }.exceptionOrNull()
        assertTrue("Expected incomplete Copy catalogue, got $error", error is SiteException.TruncatedCatalog)
    }

    @Test
    fun duplicatedChaptersAcrossGroupsAndWithinOnePageAreAllowed() = runTest {
        val http = FakeHttpClientAdapter { req ->
            val results = when {
                "/comic2/" in req.url -> """{"groups":{"a":{"path_word":"a"},"b":{"path_word":"b"}}}"""
                "/group/a/" in req.url -> """{"total":2,"list":[{"uuid":"A"},{"uuid":"A"}]}"""
                else -> """{"total":1,"list":[{"uuid":"A"}]}"""
            }
            jsonResp(req, """{"code":200,"results":$results}""")
        }
        assertEquals(listOf("work:A"), MangacopySitePlugin(http).seriesSource.loadChapters("work").map { it.id })
    }

    @Test
    fun `a paged catalogue that stops early reports an explicit truncation`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ req -> req.url.contains("/api/v3/comic2/trunc-work") }) { req ->
            jsonResp(
                req,
                """{"code":200,"results":{"comic":{"name":"Trunc","path_word":"trunc-work","cover":""},"groups":{"default":{"path_word":"default"}}}}""",
            )
        }
        http.onMatch({ req -> req.url.contains("/api/v3/comic/trunc-work/group/default/chapters") }) { req ->
            val offset = Regex("""offset=(\d+)""").find(req.url)?.groupValues?.get(1)?.toInt() ?: 0
            if (offset == 0) {
                val rows = (0 until 50).map { """{"uuid":"c$it","name":"第 ${it + 1} 话"}""" }
                jsonResp(req, """{"code":200,"results":{"total":200,"offset":0,"list":[${rows.joinToString(",")}]}}""")
            } else {
                // The site says 200 chapters exist but the next page comes back empty.
                jsonResp(req, """{"code":200,"results":{"total":0,"offset":$offset,"list":[]}}""")
            }
        }
        val mangacopy = MangacopySitePlugin(http)

        val error = runCatching { mangacopy.seriesSource.loadChapters("trunc-work") }.exceptionOrNull()

        assertTrue(
            "a shortened chapter list must be an explicit truncation, got $error",
            error is SiteException.TruncatedCatalog,
        )
        assertEquals(com.raven.app.core.model.SiteId.MANGACOPY, (error as SiteException).siteId)
    }
}
