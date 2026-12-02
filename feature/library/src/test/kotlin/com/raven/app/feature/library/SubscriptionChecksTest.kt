package com.raven.app.feature.library

import com.raven.app.core.model.InboxSourceKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SubscriptionChecksTest {
    @Test
    fun `overlapping passes share a source and a global concurrency budget`() = runTest {
        val checks = SubscriptionChecks()
        val release = CompletableDeferred<Unit>()
        val executed = mutableListOf<String>()
        suspend fun check(id: String) = checks.run(InboxSourceKind.TAG_SUBSCRIPTION, id) {
            executed += id
            release.await()
            SourceCheckOutcome(sourceId = id, newlyDiscovered = 1)
        }

        val bulk = async { listOf("a", "b", "c").mapSubscriptionChecks { check(it) } }
        runCurrent()
        assertEquals(setOf("a", "b", "c"), executed.toSet())
        val sameSource = async { check("a") }
        val anotherSource = async { check("d") }
        runCurrent()
        assertEquals(3, executed.size)
        assertFalse(sameSource.isCompleted)
        assertFalse(anotherSource.isCompleted)

        release.complete(Unit)
        assertEquals(3, bulk.await().sumOf { it.newlyDiscovered })
        assertEquals(1, sameSource.await().newlyDiscovered)
        assertEquals("d", anotherSource.await().sourceId)
        assertEquals(1, executed.count { it == "a" })
    }

    @Test
    fun `joining check can finish when the original caller is cancelled`() = runTest {
        val checks = SubscriptionChecks()
        val kind = InboxSourceKind.SERIES_FOLLOW
        val original = async { checks.run(kind, "series") { awaitCancellation() } }
        runCurrent()
        val joined = async { checks.run(kind, "series") { SourceCheckOutcome("series", newlyDiscovered = 3) } }
        runCurrent()
        assertFalse(joined.isCompleted)

        original.cancelAndJoin()
        assertEquals(3, joined.await().newlyDiscovered)
    }
}
