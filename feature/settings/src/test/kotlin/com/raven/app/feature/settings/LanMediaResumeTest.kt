package com.raven.app.feature.settings

import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.SiteId
import com.raven.app.feature.settings.lansync.LanMediaChannel
import com.raven.app.feature.settings.lansync.LanMediaHeader
import com.raven.app.feature.settings.lansync.LanMediaOffer
import com.raven.app.feature.settings.lansync.LanMediaStaging
import com.raven.app.feature.settings.lansync.LanSyncErrorCode
import com.raven.app.feature.settings.lansync.LanSyncException
import com.raven.app.feature.settings.lansync.MEDIA_CHUNK_BYTES
import com.raven.app.feature.settings.lansync.MEDIA_CHUNK_FRAME
import com.raven.app.feature.settings.lansync.RESUME
import com.raven.app.feature.settings.lansync.mediaOfferId
import com.raven.app.feature.settings.lansync.mediaSha256
import com.raven.app.feature.settings.lansync.receiveMediaPayload
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LanMediaResumeTest {
    @get:Rule val temporary = TemporaryFolder()
    private val key = ByteArray(32) { it.toByte() }
    private val offer = LanMediaOffer(
        mediaOfferId(DownloadKind.COMIC, SiteId.HITOMI, "book", ""),
        DownloadKind.COMIC, SiteId.HITOMI, "book", "book",
    )

    @Test fun dynamicPhotoOfferRequiresLocalKnowledgeOfTheSite() {
        val id = SiteId("newphoto")
        val photo = offer.copy(
            siteId = id, kind = DownloadKind.PHOTO, offerId = mediaOfferId(DownloadKind.PHOTO, id, "book", ""),
        )
        assertThrows(LanSyncException::class.java) { photo.validate() }
        photo.validate { it == id }
    }

    @Test fun stagingWithoutParentReturnsValidationErrorBeforeReadingOrWriting() = runBlocking {
        val header = LanMediaHeader(offer, 1L, "a".repeat(64))
        val out = ByteArrayOutputStream()
        try {
            receiveMediaPayload(channel(byteArrayOf(), out), header, File("no-parent.part"))
            fail("Expected staging validation to reject a parentless path")
        } catch (error: LanSyncException) {
            assertEquals(LanSyncErrorCode.VALIDATION_FAILED, error.errorCode)
            assertEquals(0, out.size())
        }
    }

    @Test fun reconnectUsesOnlyTheSamePeersVerifiedPrefix() = runBlocking {
        val dir = temporary.newFolder()
        val content = ByteArray(MEDIA_CHUNK_BYTES + 13) { it.toByte() }
        val source = temporary.newFile().also { it.writeBytes(content) }
        val header = LanMediaHeader(offer, source.length(), mediaSha256(source))
        val first = frames(0, content.copyOf(MEDIA_CHUNK_BYTES))
        assertEquals(0L, receive(dir, "peer A", header, first))
        assertEquals(0L, receive(dir, "peer B", header, byteArrayOf()))
        val offset = MEDIA_CHUNK_BYTES
        val tail = frames(offset, content.copyOfRange(offset, content.size))
        assertEquals(offset.toLong(), receive(dir, "peer A", header, tail, content))
        assertEquals(0L, receive(dir, "peer A", header, byteArrayOf()))
    }

    @Test fun changedHeaderAndExplicitCancelDiscardOldPrefix() = runBlocking {
        val dir = temporary.newFolder()
        val header = LanMediaHeader(offer, MEDIA_CHUNK_BYTES + 1L, "a".repeat(64))
        assertEquals(0L, receive(dir, "peer", header, frames(0, ByteArray(MEDIA_CHUNK_BYTES))))
        assertEquals(0L, receive(dir, "peer", header.copy(sha256 = "b".repeat(64)), byteArrayOf()))
        try {
            LanMediaStaging.receive(dir, "peer", offer) { throw kotlinx.coroutines.CancellationException() }
            fail("Cancellation must reach the caller")
        } catch (_: kotlinx.coroutines.CancellationException) {
            assertFalse(dir.listFiles().orEmpty().any())
        }
    }

    @Test fun wholePackageChecksumFailureDiscardsBothPartialFilesBeforeRetry() = runBlocking {
        val dir = temporary.newFolder()
        val bytes = byteArrayOf(1, 2, 3)
        val header = LanMediaHeader(offer, bytes.size.toLong(), "a".repeat(64))
        try {
            receive(dir, "peer", header, frames(0, bytes))
            fail("The received package must match its advertised SHA-256")
        } catch (error: LanSyncException) {
            assertEquals(LanSyncErrorCode.CHECKSUM_MISMATCH, error.errorCode)
        }
        assertFalse(dir.listFiles().orEmpty().any())
        assertEquals(0L, receive(dir, "peer", header, byteArrayOf()))
    }

    @Test fun expiredPrefixIsRemovedWhenAnotherPeerStarts() = runBlocking {
        val dir = temporary.newFolder()
        val header = LanMediaHeader(offer, MEDIA_CHUNK_BYTES + 1L, "a".repeat(64))
        assertEquals(0L, receive(dir, "old peer", header, frames(0, ByteArray(MEDIA_CHUNK_BYTES))))
        val oldFiles = dir.listFiles().orEmpty()
        assertEquals(2, oldFiles.size)
        oldFiles.forEach { check(it.setLastModified(1_000L)) }
        assertEquals(0L, receive(dir, "new peer", header, byteArrayOf()))
        assertFalse(oldFiles.any(File::exists))
    }

    private fun frames(offset: Int, chunk: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val channel = channel(byteArrayOf(), out)
        channel.send(RESUME, offset.toLong())
        out.reset()
        channel.write(MEDIA_CHUNK_FRAME, ByteBuffer.allocate(8 + chunk.size).putLong(offset.toLong()).put(chunk).array())
        return out.toByteArray()
    }

    private suspend fun receive(
        dir: File, peer: String, header: LanMediaHeader, frames: ByteArray, expected: ByteArray? = null,
    ): Long {
        val out = ByteArrayOutputStream()
        try {
            LanMediaStaging.receive(dir, peer, offer) { staging ->
                receiveMediaPayload(channel(frames, out), header, staging)
                assertArrayEquals(requireNotNull(expected), staging.readBytes())
            }
        } catch (error: EOFException) {
            if (expected != null) throw error
        }
        return channel(out.toByteArray(), ByteArrayOutputStream()).receive(RESUME)
    }

    private fun channel(incoming: ByteArray, out: ByteArrayOutputStream) =
        LanMediaChannel(ByteArrayInputStream(incoming), out, key, "client", "server")
}
