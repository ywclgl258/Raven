package com.raven.app.core.media.playback

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerStreamRecoveryTest {
    @Test
    fun rejectedRefreshMetadataKeepsTheCurrentStreamAndConsumesOnlyOneAttempt() = runTest {
        val harness = harness()
        val previous = harness.state.value
        assertFalse(harness.recovery.refresh { listOf(stream("broken").copy(label = "\uD800")) })
        assertEquals(previous.copy(hasRefreshedExpiredStream = true), harness.state.value)
        assertTrue(harness.switched.isEmpty())
        assertFalse(harness.recovery.refresh { error("Refresh quota already used") })
    }

    @Test
    fun `same video reload allows a new refresh before the old cancellation finishes`() = runTest {
        val harness = harness()
        val releaseOldFetch = CompletableDeferred<Unit>()
        val old = launch {
            harness.recovery.refresh {
                withContext(NonCancellable) { releaseOldFetch.await() }
                awaitCancellation()
            }
        }
        try {
            testScheduler.runCurrent()
            assertTrue(harness.state.value.hasRefreshedExpiredStream)
            old.cancel()
            harness.reload()
            assertFalse(old.isCompleted)
            assertFalse(harness.state.value.hasRefreshedExpiredStream)

            val newResponse = CompletableDeferred<List<VideoStream>>()
            val latest = async { harness.recovery.refresh { newResponse.await() } }
            testScheduler.runCurrent()
            assertTrue(harness.state.value.hasRefreshedExpiredStream)

            releaseOldFetch.complete(Unit)
            old.join()
            assertTrue(harness.state.value.hasRefreshedExpiredStream)
            val fresh = stream("fresh")
            newResponse.complete(listOf(fresh))
            assertTrue(latest.await())
            assertEquals(listOf(fresh), harness.switched)
        } finally {
            releaseOldFetch.complete(Unit)
        }
    }

    @Test
    fun `refresh queued from the previous video never fetches for the replacement`() = runTest {
        val playbackThread = StandardTestDispatcher(testScheduler)
        val harness = RecoveryHarness(playbackThread)
        val callerScope = this
        var fetches = 0
        val old = withContext(playbackThread) {
            val queued = callerScope.async(start = CoroutineStart.UNDISPATCHED) {
                harness.recovery.refresh {
                    fetches++
                    listOf(stream("stale"))
                }
            }
            harness.reload("replacement")
            queued
        }

        assertFalse(old.await())
        assertEquals(0, fetches)
        assertTrue(harness.switched.isEmpty())
        assertFalse(harness.state.value.hasRefreshedExpiredStream)
        assertTrue(harness.recovery.refresh { listOf(stream("replacement-fresh")) })
    }

    @Test
    fun `failed binding followed by cancellation leaves the next successful reload free to refresh`() = runTest {
        val harness = harness()
        val old = launch { harness.recovery.refresh { awaitCancellation() } }
        testScheduler.runCurrent()
        assertTrue(harness.state.value.hasRefreshedExpiredStream)

        harness.reload(bindSucceeds = false)
        old.cancelAndJoin()
        harness.reload()

        assertFalse(harness.state.value.hasRefreshedExpiredStream)
        val fresh = stream("fresh")
        assertTrue(harness.recovery.refresh { listOf(fresh) })
        assertEquals(listOf(fresh), harness.switched)
    }

    @Test
    fun `a late result cannot replace streams after leaving and returning to the same video`() = runTest {
        val harness = harness()
        val oldResponse = CompletableDeferred<List<VideoStream>>()
        val old = async { harness.recovery.refresh { oldResponse.await() } }
        testScheduler.runCurrent()
        harness.reload("replacement")
        assertFalse(harness.state.value.hasRefreshedExpiredStream)
        harness.reload()

        val newResponse = CompletableDeferred<List<VideoStream>>()
        val latest = async { harness.recovery.refresh { newResponse.await() } }
        testScheduler.runCurrent()
        oldResponse.complete(listOf(stream("stale")))
        assertFalse(old.await())
        assertTrue(harness.state.value.hasRefreshedExpiredStream)
        assertTrue(harness.switched.isEmpty())
        assertEquals(listOf(stream("original")), harness.state.value.availableStreams)

        val fresh = stream("fresh")
        newResponse.complete(listOf(fresh))
        assertTrue(latest.await())
        assertEquals(listOf(fresh), harness.switched)
        assertEquals(listOf(fresh), harness.state.value.availableStreams)

        harness.reload()
        assertTrue(harness.state.value.hasRefreshedExpiredStream)
        assertFalse(harness.recovery.refresh { throw AssertionError("Successful refresh already used the quota") })
        harness.reload("replacement")
        assertFalse(harness.state.value.hasRefreshedExpiredStream)
    }

    @Test
    fun `cancelling after fetching streams releases the current refresh before it is applied`() = runTest {
        val harness = harness()
        val cancelled = launch {
            harness.recovery.refresh {
                val response = listOf(stream("cancelled"))
                currentCoroutineContext().cancel()
                response
            }
        }
        cancelled.join()
        assertTrue(cancelled.isCancelled)
        assertFalse(harness.state.value.hasRefreshedExpiredStream)
        assertTrue(harness.switched.isEmpty())
        assertTrue(harness.recovery.refresh { listOf(stream("fresh")) })
    }

    @Test
    fun `refresh failure retains quota after reload and logs without the source error message`() = runTest {
        val harness = harness()
        val privateText = "account-fixture request-query-fixture header-fixture file-contents-fixture"
        assertFalse(harness.recovery.refresh { throw RefreshFixtureFailure(privateText) })
        assertTrue(harness.state.value.hasRefreshedExpiredStream)
        val log = RavenLog.snapshot().last { it.throwable?.contains("RefreshFixtureFailure") == true }
        assertTrue(log.message.contains("refresh expired video stream"))
        for (value in privateText.split(' ')) assertFalse(log.format().contains(value))

        harness.reload()
        assertTrue(harness.state.value.hasRefreshedExpiredStream)
        assertFalse(harness.recovery.refresh { throw AssertionError("Failed refresh already used the quota") })
    }

    @Test
    fun `selection during a pending refresh cannot be overwritten by the stale result`() = runTest {
        val harness = harness()
        val selected = stream("manual")
        val refreshed = harness.recovery.refresh {
            harness.state.value = harness.state.value.copy(currentStream = selected)
            listOf(stream("stale"))
        }
        assertFalse(refreshed)
        assertTrue(harness.switched.isEmpty())
        assertFalse(harness.state.value.hasRefreshedExpiredStream)
        assertTrue(harness.recovery.refresh { listOf(stream("new")) })
    }

    private fun TestScope.harness() = RecoveryHarness(StandardTestDispatcher(testScheduler))

    private class RecoveryHarness(private val main: CoroutineDispatcher) {
        val state = MutableStateFlow(video("original"))
        val switched = mutableListOf<VideoStream>()
        private var generation = 1L
        val recovery = PlayerStreamRecovery(
            state,
            CustomAppDispatchers(main),
            generation = { generation },
            switchStream = { stream, _, _ -> switched += stream },
        )

        suspend fun reload(mediaId: String = "original", bindSucceeds: Boolean = true) = withContext(main) {
            val sameMedia = state.value.mediaId == mediaId
            generation++
            if (!bindSucceeds) return@withContext
            val refreshWasUsed = recovery.invalidateRefresh()
            state.value = video(mediaId).copy(hasRefreshedExpiredStream = sameMedia && refreshWasUsed)
        }
    }

    private class RefreshFixtureFailure(message: String) : IOException(message)

    private companion object {
        fun video(mediaId: String): PlayerEngineState {
            val current = stream(mediaId)
            return PlayerEngineState(
                siteId = SiteId.HANIME1,
                mediaId = mediaId,
                currentStream = current,
                availableStreams = listOf(current),
            )
        }

        fun stream(version: String) = VideoStream("720p", "720p", "https://example.invalid/$version.mp4")
    }
}
