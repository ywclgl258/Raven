package com.raven.app

import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.model.WorkSection
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentRequest
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.WorkDeclaration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicWorkFeaturesTest {
    private val site = SiteDescriptor(SiteId("books"), "Books", primaryKind = MediaKind.NOVEL, defaultHost = "books.example")
    private val url = "${site.baseUrl}/novel/22"
    private val layout = WorkLayout(
        detail = listOf(WorkSection.TAGS, WorkSection.COMMENTS),
        reader = listOf(ReaderSection.THEME, ReaderSection.COMMENTS),
    )
    private val declaration = Json.encodeToString(WorkDeclaration(site.id, layout, true))
    private val comment = CommentItem("1", "Alice", "Hello")
    private fun host(source: WorkCommentSource? = null) = object : SitePlugin {
        override val descriptor = site
        override val commentSource = source
    }

    @Test fun concurrentReadersShareOneInspectionAndUseTheDeclaredOffset() = runTest {
        val calls = mutableListOf<String>()
        val plugin = PublicSitePlugin(host(), { false }) { op, payload ->
            calls.add(op)
            yield()
            if (op == "inspect") {
                assertEquals(WorkDeclaration.INSPECT, payload)
                declaration
            } else {
                assertEquals(WorkCommentRequest(url, 20), Json.decodeFromString<WorkCommentRequest>(payload))
                Json.encodeToString(WorkCommentPage(listOf(comment), 40))
            }
        }
        val results = List(3) { async { plugin.workFeatures() } }.awaitAll()
        assertEquals(listOf("inspect"), calls)
        assertSame(results.first(), results.last())
        assertEquals(layout, results.first().layout)
        assertNull(results.first().chapterComments)
        val source = requireNotNull(results.first().comments)
        assertEquals(40, source.loadComments(url, 20).nextOffset)
        assertEquals(listOf("inspect", WorkDeclaration.COMMENTS), calls)
    }

    @Test fun chapterRequestsNeverFallBackToTheParentDiscussion() = runTest {
        val plugin = PublicSitePlugin(host(WorkCommentSource { _, _ -> error("Unexpected work request") }), { false }) { op, payload ->
            if (op == "inspect") Json.encodeToString(WorkDeclaration(site.id, layout, true, chapterComments = true))
            else {
                assertEquals(WorkDeclaration.COMMENTS, op)
                val request = Json.decodeFromString<WorkCommentRequest>(payload)
                assertTrue(request.chapter)
                if (request.offset > 0) error("Chapter unavailable")
                Json.encodeToString(WorkCommentPage(listOf(comment), 1, 2))
            }
        }
        val source = requireNotNull(plugin.workFeatures().chapterComments)
        assertEquals(2, source.loadComments(url, 0).total)
        assertTrue(runCatching { source.loadComments(url, 1) }.exceptionOrNull() is SiteException.ParseError)
    }

    @Test fun legacyDescriptorKeepsTheInstalledSourceWithoutProbingComments() = runTest {
        val source = WorkCommentSource { _, _ -> WorkCommentPage(listOf(comment)) }
        val plugin = PublicSitePlugin(host(source), { false }) { op, _ ->
            assertEquals("inspect", op)
            Json.encodeToString(site)
        }
        assertSame(source, plugin.workFeatures().comments)
        assertEquals(WorkLayout.Default, plugin.workFeatures().layout)
    }

    @Test fun rejectWrongSiteAndRetryTransientInspectionFailures() = runTest {
        val replies = ArrayDeque(listOf(
            Json.encodeToString(WorkDeclaration(SiteId("other"), layout, true)),
            """{"siteId":"books","layout":{"reader":["NOT_A_MENU"]},"pagedComments":true}""",
            declaration,
        ))
        val plugin = PublicSitePlugin(host(), { false }) { _, _ -> replies.removeFirst() }
        repeat(2) { assertNull(plugin.workFeatures().comments) }
        assertEquals(layout, plugin.workFeatures().layout)
    }

    @Test fun invalidOffsetsAndForeignUrlsNeverReachTheWorkerOrFallback() = runTest {
        val plugin = PublicSitePlugin(host(), { false }) { op, _ ->
            assertEquals("inspect", op)
            declaration
        }
        val source = requireNotNull(plugin.workFeatures().comments)
        assertTrue(runCatching { source.loadComments(url, -1) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { source.loadComments("https://other.example", 0) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun invalidWorkerPagesFailWithoutAnInstalledImplementation() = runTest {
        val replies = ArrayDeque(listOf(
            WorkCommentPage(listOf(comment), 20),
            WorkCommentPage(listOf(comment.copy(avatarUrl = "https://other.example/a.jpg"))),
            WorkCommentPage(List(101) { comment }),
        ))
        val plugin = PublicSitePlugin(host(), { false }) { op, _ ->
            if (op == "inspect") declaration else Json.encodeToString(replies.removeFirst())
        }
        val source = requireNotNull(plugin.workFeatures().comments)
        repeat(3) {
            assertTrue(runCatching { source.loadComments(url, 20) }.exceptionOrNull() is SiteException.ParseError)
        }
    }

    @Test fun anActiveChallengeStaysLocalAndCancellationDoesNotRetry() = runTest {
        var challenge = true
        var fallbacks = 0
        val base = host(WorkCommentSource { _, _ -> fallbacks++; WorkCommentPage(emptyList()) })
        val plugin = PublicSitePlugin(base, { challenge }) { op, _ ->
            if (op == "inspect") declaration else throw CancellationException()
        }
        val source = requireNotNull(plugin.workFeatures().comments)
        assertTrue(source.loadComments(url, 0).comments.isEmpty())
        challenge = false
        assertTrue(runCatching { source.loadComments(url, 0) }.exceptionOrNull() is CancellationException)
        assertEquals(1, fallbacks)
    }
}
