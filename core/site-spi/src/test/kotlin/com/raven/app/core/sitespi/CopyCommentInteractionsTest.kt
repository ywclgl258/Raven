package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyCommentInteractionsTest {
    private val sessions = InMemorySiteSessionStore()
    private val requests = mutableListOf<SiteHttpRequest>()
    private var result = """{"code":200}"""
    private val http = object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests += request
            return SiteHttpResponse(200, request.url, body = result.encodeToByteArray())
        }
    }
    private fun actions(site: SiteId = SiteId.MANGACOPY) = copyCommentInteractions(
        site, http, sessions, "https://www.mangacopy.com", hosts = { listOf("untrusted.example") + CopyAppProtocol.COPY_API_HOSTS },
        headers = { mapOf("Authorization" to "Token $it") },
        replies = { _, _, _ -> error("Unexpected read") },
    )
    private val post = CommentCommand(
        "https://www.mangacopy.com/comic/story", false, CommentAction.POST,
        text = "A+B & C", subjectId = "work-id",
    )

    @Test fun noLoginOrInvalidInputDoesNotTouchTheNetwork() = runTest {
        val actions = actions()
        assertTrue(runCatching { actions.submit(post) }.exceptionOrNull() is SiteException.AuthRequired)
        sessions.saveBearerToken(SiteId.MANGACOPY, "fixture", null)
        val reply = post.copy(action = CommentAction.REPLY, commentId = "22")
        listOf(
            post.copy(text = "  中文  "), post.copy(text = "🍊".repeat(201)),
            post.copy(subjectId = "id&other"), post.copy(subjectId = null),
            post.copy(chapter = true), reply.copy(chapter = true), reply.copy(commentId = "row:1"),
            reply.copy(action = CommentAction.LIKE, text = ""),
        ).forEach { assertTrue(runCatching { actions.submit(it) }.isFailure) }
        assertTrue(requests.isEmpty())
        actions.submit(post.copy(text = "🍊".repeat(200)))
        assertEquals(1, requests.size)
    }

    @Test fun postsRequireExplicitSuccessAndNeverRepeatOrTryOtherHosts() = runTest {
        sessions.saveBearerToken(SiteId.MANGACOPY, "fixture", null)
        val actions = actions(SiteId.COPYNOVEL)
        listOf(
            "not-json" to SiteException.ParseError::class.java,
            "{}" to SiteException.ParseError::class.java,
            """{"code":401}""" to SiteException.AuthRequired::class.java,
            """{"code":429}""" to SiteException.RateLimited::class.java,
            """{"code":210}""" to SiteException.Forbidden::class.java,
        ).forEachIndexed { index, (response, error) ->
            result = response
            assertTrue(error.isInstance(runCatching { actions.submit(post) }.exceptionOrNull()))
            assertEquals(index + 1, requests.size)
        }
        val request = requests.first()
        assertEquals("https://${CopyAppProtocol.COPY_API_HOSTS.first()}/api/v3/member/bookcomment?platform=3", request.url)
        assertEquals("https://www.mangacopy.com/", request.headers["Referer"])
        assertEquals("book_id=work-id&comment=A%2BB+%26+C&reply_id=", requireNotNull(request.body).decodeToString())
        assertEquals(SiteHttpMethod.POST, request.method)
        assertEquals(sessions.authEpoch(SiteId.COPYNOVEL), request.authEpoch)
        assertFalse(request.allowRetry || request.followRedirects || request.allowCookies || request.allowCache)
    }

    @Test fun readsKeepReplyCountsSeparateFromLikesAndExcludeMissingIds() = runTest {
        val page = CopyCommentFeed.BOOK.load(SiteId.COPYNOVEL, "book", 20, "42") { path, query ->
            assertEquals("bookcomments", path)
            assertEquals("42", query.toMap()["reply_id"])
            Json.parseToJsonElement(
                """{"list":[{"id":7,"comment":"hello","parent_user_name":"甲","count":2},{"comment":"read only"}]}""",
            ).jsonObject
        }
        assertEquals(CommentTargets("book", mapOf("7" to 2)), page.targets)
        assertEquals(null, page.comments.first().likes)
        assertTrue(page.comments.first().body.contains("甲"))
        assertEquals(2, page.comments.size)
        val options = actions().options
        assertTrue(options.localLikes && options.minLength == 3 && options.maxLength == 200)
        assertFalse(CommentAction.LIKE in actions().work)
    }
}
