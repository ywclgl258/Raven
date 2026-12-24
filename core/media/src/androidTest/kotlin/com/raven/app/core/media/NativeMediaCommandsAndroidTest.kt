@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media

import android.os.Looper
import android.graphics.Bitmap
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.offline.Download
import androidx.media3.session.MediaSession
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.MediaEffect.*
import com.raven.app.core.media.MediaEvent.*
import com.raven.app.core.media.download.DownloadNotice
import com.raven.app.core.media.download.GalleryOperation
import com.raven.app.core.media.download.GalleryOutcome
import com.raven.app.core.media.reader.ImageStructureValidator
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeMediaCommandsAndroidTest {
    @Before
    fun ensureRustLoaded() {
        RustParsers.loadOrThrow()
    }
    @Test
    fun imageAuditRejectsTruncationEvenWhenTheAndroidDecoderFindsBounds() {
        val strict = InstrumentationRegistry.getArguments().getString("ravenStrictNative").toBoolean()
        val before = if (strict) {
            check(RustParsers.load())
            checkNotNull(RustParsers.operationCounts())
        } else null
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val page = File.createTempFile("图页-", ".png", context.cacheDir)
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            val out = ByteArrayOutputStream()
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            val bytes = out.toByteArray()
            page.writeBytes(bytes)
            assertTrue(ImageStructureValidator.isValidImageFile(page))
            assertTrue(ImageStructureValidator.isValidImageBytes(bytes))
            val truncated = bytes.copyOf(bytes.size - 1)
            page.writeBytes(truncated)
            assertFalse(ImageStructureValidator.isValidImageFile(page))
            assertFalse(ImageStructureValidator.isValidImageBytes(truncated))
        } finally {
            bitmap.recycle()
            check(page.delete())
        }
        if (before != null) {
            val after = checkNotNull(RustParsers.operationCounts())
            for (operation in 726..727) {
                assertTrue(after.getValue(operation).first >= (before[operation]?.first ?: 0) + 2)
                assertEquals(before[operation]?.second ?: 0, after.getValue(operation).second)
            }
        }
    }

    @Test
    fun cancelledGalleryFlushesBeforeRequeueAndDisguisedProgressIsHidden() {
        val strict = InstrumentationRegistry.getArguments().getString("ravenStrictNative").toBoolean()
        val before = if (strict) {
            check(RustParsers.load())
            checkNotNull(RustParsers.operationCounts())
        } else null
        val flush = GalleryOperation.TRANSFER.next(GalleryOutcome.CANCELLED)
        assertEquals(GalleryOperation.FLUSH, flush)
        assertEquals(GalleryOperation.REQUEUE, flush.next(GalleryOutcome.CANCELLED))
        val notice = DownloadNotice.resolve(false, true, activeCount = 6, progress = 8, max = 10)
        assertTrue(notice.redacted && notice.indeterminate && notice.allowPause)
        assertEquals(0, notice.visibleCount)
        assertEquals(0, notice.progress)
        if (before != null) {
            val after = checkNotNull(RustParsers.operationCounts())
            for (operation in 724..725) {
                assertTrue(after.getValue(operation).first > (before[operation]?.first ?: 0))
                assertEquals(before[operation]?.second ?: 0, after.getValue(operation).second)
                assertEquals(0, RustParsers.rejectedFrames()[operation] ?: 0)
            }
        }
    }

    private fun onApplicationLooper(action: () -> Unit) {
        val strict = InstrumentationRegistry.getArguments().getString("ravenStrictNative").toBoolean()
        val before = if (strict) {
            check(RustParsers.load()) { "Expected the ARM64 media test library" }
            checkNotNull(RustParsers.operationCounts())[723] ?: (0 to 0)
        } else null
        runBlocking { withContext(Dispatchers.Main.immediate) { action() } }
        if (before != null) {
            val after = checkNotNull(RustParsers.operationCounts()).getValue(723)
            assertTrue(after.first > before.first)
            assertEquals(before.second, after.second)
        }
    }

    @Test
    fun interruptedHandoffReleasesRealMediaSessionAndPlayerListener() = onApplicationLooper {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val player = ExoPlayer.Builder(context).build()
        val listener = object : Player.Listener {}
        val interrupted = CancellationException("revoked")
        val id = "raven-device-handoff"
        var session: MediaSession? = null
        var attached = false
        val steps = mutableListOf<MediaEffect>()
        try {
            val thrown = assertThrows(CancellationException::class.java) {
                driveMedia(VIDEO_ATTACH) { effect ->
                    assertSame(Looper.getMainLooper(), Looper.myLooper())
                    steps.add(effect)
                    when (effect) {
                        ADD_SESSION -> session = MediaSession.Builder(context, player).setId(id).build()
                        ADD_LISTENER -> {
                            player.addListener(listener)
                            attached = true
                            throw interrupted
                        }
                        REMOVE_LISTENER -> {
                            player.removeListener(listener)
                            attached = false
                        }
                        REMOVE_SESSION -> {
                            session?.release()
                            session = null
                        }
                        else -> Unit
                    }
                }
            }
            assertSame(interrupted, thrown)
            assertFalse(attached)
            assertFalse(PUBLISH_REQUEST in steps)
            assertNull(session)
            assertEquals(listOf(LOST_PENDING, STOP_SERVICE), steps.takeLast(2))
            // Media3 rejects a second session with the same id until the first is released.
            MediaSession.Builder(context, player).setId(id).build().release()
        } finally {
            session?.release()
            player.release()
        }
    }

    @Test
    fun pauseAndCompletionCallbacksRemainOrderedUnderReentry() = onApplicationLooper {
        val progress = Job()
        val pump = Job()
        val effects = mutableListOf<MediaEffect>()
        driveMedia(GALLERY_PAUSE) { effect ->
            effects.add(effect)
            when (effect) {
                CANCEL_PROGRESS -> progress.cancel()
                CANCEL_PUMP -> pump.cancel()
                PAUSE_ALL -> {
                    assertTrue(progress.isCancelled && pump.isCancelled)
                    driveMedia(DOWNLOAD_CHANGED, Download.STATE_COMPLETED) { effects.add(it) }
                }
                else -> Unit
            }
        }
        assertEquals(
            listOf(MARK_STOPPING, CANCEL_PROGRESS, CANCEL_PUMP, PAUSE_ALL, ACK_REQUEST, ACK_QUEUE,
                CLEAR_SNAPSHOT, CLEAR_RETRY, NOTIFY_COMPLETE, PROJECT, SIGNAL, STOP_FOREGROUND, STOP_LATEST),
            effects,
        )
    }
}
