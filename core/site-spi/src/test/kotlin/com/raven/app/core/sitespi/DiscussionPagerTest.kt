package com.raven.app.core.sitespi

import com.raven.app.core.model.CommentItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscussionPagerTest {
    private val row = CommentItem("row1", "User", "Body")

    @Test fun repeatedOrForeignPagesCannotMoveMarksToAnotherWork() = runTest {
        val first = WorkCommentPage(listOf(row), 1, targets = CommentTargets("work", mapOf(row.id to 0)))
        val responses = ArrayDeque(listOf(
            first,
            first.copy(targets = CommentTargets("other", emptyMap())),
            first.copy(nextOffset = 2),
        ))
        val pager = DiscussionPager(load = { responses.removeFirst() })
        pager.loadNext()
        pager.loadNext()
        val failed = pager.state.value
        assertEquals("work", failed.targets?.subjectId)
        assertTrue(failed.error != null)
        assertEquals(1, failed.nextOffset)
        pager.loadNext()
        assertNull(pager.state.value.error)
        assertEquals(listOf(row), pager.state.value.comments)
        assertNull(pager.state.value.nextOffset)
    }

    @Test fun cancellationAllowsRetryAtTheSameOffsetAndConcurrentRequestsAreCoalesced() = runTest {
        val entered = CompletableDeferred<Unit>()
        val ready = CompletableDeferred<Unit>()
        val calls = mutableListOf<Int>()
        val pager = DiscussionPager(load = { offset ->
            calls += offset
            entered.complete(Unit)
            ready.await()
            WorkCommentPage(listOf(row))
        })
        val request = async { pager.loadNext() }
        entered.await()
        pager.loadNext()
        assertEquals(listOf(0), calls)
        request.cancelAndJoin()
        assertFalse(pager.state.value.loading)
        assertEquals(0, pager.state.value.nextOffset)
        ready.complete(Unit)
        pager.loadNext()
        assertEquals(listOf(0, 0), calls)
        assertNull(pager.state.value.nextOffset)
    }

    @Test fun htmlPaginationDeduplicatesWithoutPersistingPositionalIds() {
        val rows = List(101) { index -> row.copy(id = index.toString()) } + row.copy(id = positionalCommentId(102))
        val first = (rows + rows).discussionPage("album", 0) { true }
        val last = rows.discussionPage("album", requireNotNull(first.nextOffset)) { true }
        assertEquals(100, first.comments.size)
        assertEquals(102, first.total)
        assertEquals(2, last.comments.size)
        assertEquals(setOf("100"), last.targets?.replyCounts?.keys)
        assertNull(last.nextOffset)
    }
}
