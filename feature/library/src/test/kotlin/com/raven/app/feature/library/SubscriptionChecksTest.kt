package com.raven.app.feature.library

import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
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
    fun accountChangeDoesNotJoinThePreviousAccountsInFlightCheck() = runTest {
        val sessions = InMemorySiteSessionStore()
        val checks = SubscriptionChecks(sessions)
        val site = SiteId.R34V
        val release = CompletableDeferred<Unit>()
        val old = async {
            checks.run(InboxSourceKind.TAG_SUBSCRIPTION, "tag", listOf(site)) { current ->
                release.await()
                SourceCheckOutcome("tag", skipped = !current(site))
            }
        }
        runCurrent()
        sessions.saveCookies(site, mapOf("session" to "changed"))
        val fresh = async {
            checks.run(InboxSourceKind.TAG_SUBSCRIPTION, "tag", listOf(site)) { current ->
                SourceCheckOutcome("tag", newlyDiscovered = if (current(site)) 1 else 0)
            }
        }
        runCurrent()
        release.complete(Unit)
        assertEquals(1, fresh.await().newlyDiscovered)
        assertEquals(true, old.await().skipped)
    }

    @Test
    fun cancelledWaitingSourceDoesNotBlockTheNextOne() = runTest {
        val checks = SubscriptionChecks()
        val kind = InboxSourceKind.TAG_SUBSCRIPTION
        val owners = List(3) { id -> async { checks.run(kind, "busy-$id") { awaitCancellation() } } }
        val cancelled = async { checks.run(kind, "cancelled") { error("Cancelled check ran") } }
        val next = async { checks.run(kind, "next") { SourceCheckOutcome("next") } }
        runCurrent()
        assertFalse(next.isCompleted)
        cancelled.cancelAndJoin()
        owners.first().cancelAndJoin()
        assertEquals("next", next.await().sourceId)
        owners.drop(1).forEach { it.cancelAndJoin() }
        assertEquals("again", checks.run(kind, "next") { SourceCheckOutcome("again") }.sourceId)
    }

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
