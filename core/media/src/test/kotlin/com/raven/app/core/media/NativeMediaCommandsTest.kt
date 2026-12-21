@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media

import androidx.media3.exoplayer.offline.Download
import com.raven.app.core.media.MediaEffect.*
import com.raven.app.core.media.MediaEvent.*
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class NativeMediaCommandsTest {
    private fun trace(event: MediaEvent, state: Int = 0): List<MediaEffect> = buildList {
        driveMedia(event, state) { add(it) }
    }

    @Test
    fun failedListenerRegistrationUnwindsAndPreservesCancellation() {
        val steps = mutableListOf<MediaEffect>()
        val cancelled = CancellationException("cancelled")
        val cleanupFailure = IllegalStateException("checkpoint")
        val thrown = assertThrows(CancellationException::class.java) {
            driveMedia(VIDEO_ATTACH) {
                steps.add(it)
                if (it == ADD_LISTENER) throw cancelled
                if (it == CHECKPOINT && ADD_LISTENER in steps) throw cleanupFailure
            }
        }
        assertSame(cancelled, thrown)
        assertSame(cleanupFailure, thrown.suppressed.single())
        assertFalse(PUBLISH_REQUEST in steps)
        assertEquals(listOf(CLEAR_REQUEST, REMOVE_SESSION, LOST_PENDING, STOP_SERVICE), steps.takeLast(4))
    }

    @Test
    fun serviceStartFailureRestoresWakeAndVideoBeforeRethrow() {
        val steps = mutableListOf<MediaEffect>()
        assertThrows(SecurityException::class.java) {
            driveMedia(HANDOFF) {
                steps.add(it)
                if (it == START_SERVICE) throw SecurityException()
            }
        }
        assertFalse(PUBLISH_REQUEST in steps)
        assertEquals(trace(RESTORE), steps.dropWhile { it != START_SERVICE }.drop(1))
        assertEquals(CLEAR_WAKE, steps.last())
        assertEquals(listOf(STOP_HANDOFF, RELEASE_SESSION, CLEAR_PLAYER), trace(RELEASE))
    }

    @Test
    fun serviceDestructionAndDuplicateStartsFollowPlatformOrder() {
        assertEquals(listOf(CANCEL_OBSERVER, REMOVE_SESSION, CANCEL_SCOPE, CLEAR_LISTENER), trace(AUDIO_DESTROY))
        assertEquals(listOf(MARK_RUNNING, START_FOREGROUND), trace(GALLERY_START, 3))
        assertEquals(listOf(CLEAR_PUMP, START_PUMP), trace(GALLERY_DRAIN, 6))
        assertEquals(listOf(CLEAR_PUMP, MARK_STOPPING, CANCEL_PROGRESS, STOP_FOREGROUND, STOP_LATEST), trace(GALLERY_DRAIN, 7))
        assertEquals(listOf(PAUSE_TIMEOUT, STOP_SERVICE), trace(VIDEO_TIMEOUT))
    }

    @Test
    fun terminalDownloadsNotifyAndProjectOnce() {
        assertEquals(listOf(ACK_REQUEST, ACK_QUEUE, CLEAR_SNAPSHOT, CLEAR_RETRY, NOTIFY_COMPLETE, PROJECT, SIGNAL),
            trace(DOWNLOAD_CHANGED, Download.STATE_COMPLETED))
        assertEquals(listOf(ACK_REQUEST, ACK_QUEUE, CLEAR_SNAPSHOT, ON_FAILED, PROJECT, SIGNAL),
            trace(DOWNLOAD_CHANGED, Download.STATE_FAILED))
        assertEquals(listOf(ACK_REQUEST, ACK_QUEUE, POLL, PROJECT, SIGNAL), trace(DOWNLOAD_CHANGED, Download.STATE_QUEUED))
        assertEquals(listOf(ACK_REQUEST, CLEAR_SNAPSHOT, FORGET, ON_REMOVED, SIGNAL, SCHEDULE), trace(DOWNLOAD_REMOVED))
    }
}
