package com.raven.app.feature.library

import com.raven.app.core.database.repository.recordSeriesChapterRead
import com.raven.app.core.database.repository.unfollowSeries
import com.raven.app.core.model.SiteException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * S1 follow checks must decide on the row they find inside the write transaction, never on the
 * snapshot captured before the network call, so a chapter read or a cancel/re-follow mid-flight
 * cannot be lost. Every case runs through the shared [SeriesFollowTestHarness].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesFollowSyncRaceTest {
    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newHarness(name: String) = SeriesFollowTestHarness(mainRule.dispatcher, tempFolder.newFolder(name))

    private fun SeriesFollowTestHarness.sourceKey() = seriesFollowSourceKey(site.value, seriesId)

    @Test
    fun `a chapter read while the request is in flight is never overwritten by the old response`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val harness = newHarness("race-inflight")
        // The site answers with the same two chapters the follow already knew.
        harness.chapters = listOf(harness.chapter(1), harness.chapter(2))
        harness.script = listOf({ gate.await(); harness.chapters })
        harness.follow(1, 2)
        val stale = harness.current()

        // Start the check, then read chapter 3 while the response is still in flight.
        val pending = async { harness.runner.syncFollow(stale, forceRefresh = true) }
        runCurrent()
        assertTrue(harness.repository.recordSeriesChapterRead(harness.site, harness.seriesId, "${harness.seriesId}:chapter-3"))
        harness.harness.nowMs += 60_000L
        gate.complete(Unit)
        val outcome = pending.await()

        val after = harness.current()
        // The stale A,B answer must not re-base the follow that now knows A,B,C.
        assertEquals(stale.lastCheckedAt, after.lastCheckedAt)
        assertEquals(listOf("${harness.seriesId}:chapter-1", "${harness.seriesId}:chapter-2", "${harness.seriesId}:chapter-3"), after.seenChapterIds)
        assertEquals(stale.nextCheckAfterMs, after.nextCheckAfterMs)
        assertTrue("a shrunk answer is an incomplete catalogue", outcome.incompleteCatalog)
        assertFalse(outcome.failed)
        assertTrue(harness.repository.observeUnreadInbox().first().isEmpty())
        assertTrue(harness.status.entries.value.containsKey(harness.sourceKey()))
    }

    @Test
    fun `an answer for a cancelled follow never re-bases the follow a user just re-added`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val harness = newHarness("race-refollow")
        harness.follow(1, 2)
        harness.script = listOf({ gate.await(); listOf(harness.chapter(1), harness.chapter(2), harness.chapter(3)) })
        val stale = harness.current()
        val pending = async { harness.runner.syncFollow(stale, forceRefresh = true) }
        runCurrent()

        // Unfollow and follow again while the old request is still running.
        harness.repository.unfollowSeries(harness.site, harness.seriesId)
        harness.harness.nowMs += 1_000L
        harness.follow(1, 2)
        val fresh = harness.current()
        gate.complete(Unit)
        pending.await()

        val after = harness.current()
        // The stale answer must not touch the new follow generation.
        assertEquals(fresh.createdAt, after.createdAt)
        assertEquals(fresh.lastCheckedAt, after.lastCheckedAt)
        assertEquals(fresh.seenChapterIds, after.seenChapterIds)
        assertEquals(fresh.nextCheckAfterMs, after.nextCheckAfterMs)
        assertTrue(harness.repository.observeUnreadInbox().first().isEmpty())
        assertFalse(harness.status.entries.value.containsKey(harness.sourceKey()))
    }

    @Test
    fun `a site that reports an incomplete catalogue is not counted as a plain failure`() = runTest {
        val harness = newHarness("typed-truncation")
        harness.script = listOf({ throw SiteException.TruncatedCatalog("章节目录未能完整加载", siteId = harness.site) })
        harness.follow(1, 2)
        val before = harness.current()

        val outcome = harness.sync()

        assertTrue("typed truncation must surface as an incomplete catalogue", outcome.incompleteCatalog)
        assertFalse(outcome.failed)
        assertEquals(before.lastCheckedAt, harness.current().lastCheckedAt)
        assertTrue(harness.status.entries.value.containsKey(harness.sourceKey()))
    }

    @Test
    fun `an ordinary network failure stays a failure and drops the stale incomplete hint`() = runTest {
        val harness = newHarness("network-failure")
        harness.script = listOf(
            { throw SiteException.TruncatedCatalog("章节目录未能完整加载", siteId = harness.site) },
            { throw SiteException.Network("timeout", siteId = harness.site) },
        )
        harness.follow(1, 2)
        assertTrue(harness.sync().incompleteCatalog)
        assertTrue(harness.status.entries.value.containsKey(harness.sourceKey()))

        val outcome = harness.sync()

        assertTrue(outcome.failed)
        assertFalse(outcome.incompleteCatalog)
        assertFalse("a network failure describes no catalogue state", harness.status.entries.value.containsKey(harness.sourceKey()))
    }

    @Test
    fun `an exception from the previous generation never touches the follow a user just re-added`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val harness = newHarness("race-old-generation-error")
        harness.follow(1, 2)
        // The old generation raises a typed truncation after the new generation already answered.
        harness.script = listOf(
            { gate.await(); throw SiteException.TruncatedCatalog("章节目录未能完整加载", siteId = harness.site) },
            { listOf(harness.chapter(1), harness.chapter(2), harness.chapter(3)) },
        )
        val stale = harness.current()
        val pending = async { harness.runner.syncFollow(stale, forceRefresh = true) }
        runCurrent()

        harness.repository.unfollowSeries(harness.site, harness.seriesId)
        harness.harness.nowMs += 1_000L
        harness.follow(1, 2)
        val newest = harness.sync()
        val afterNew = harness.current()
        assertEquals(1, newest.newlyDiscovered)
        assertEquals(1, harness.unread().size)
        assertFalse(harness.status.entries.value.containsKey(harness.sourceKey()))

        gate.complete(Unit)
        val staleOutcome = pending.await()

        // A late exception for a cancelled generation is neither a failure nor a catalogue hint.
        assertFalse("a stale generation must not be reported as a failure", staleOutcome.failed)
        assertFalse(staleOutcome.incompleteCatalog)
        assertFalse(harness.status.entries.value.containsKey(harness.sourceKey()))
        val afterOld = harness.current()
        assertEquals(afterNew.lastCheckedAt, afterOld.lastCheckedAt)
        assertEquals(afterNew.seenChapterIds, afterOld.seenChapterIds)
        assertEquals(1, harness.unread().size)
    }
}
