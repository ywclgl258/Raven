package com.raven.app.feature.settings

import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.SiteId
import com.raven.app.feature.settings.lansync.LanMediaChannel
import com.raven.app.feature.settings.lansync.LanMediaHeader
import com.raven.app.feature.settings.lansync.LanMediaOffer
import com.raven.app.feature.settings.lansync.LanMediaStaging
import com.raven.app.feature.settings.lansync.LanPeer
import com.raven.app.feature.settings.lansync.LanSyncErrorCode
import com.raven.app.feature.settings.lansync.LanSyncException
import com.raven.app.feature.settings.lansync.mediaOfferId
import com.raven.app.feature.settings.lansync.receiveMediaPayload
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val MEDIA_CHUNK_BYTES = 1024 * 1024
private const val RESUME: Byte = 11
private const val MEDIA_CHUNK_FRAME: Byte = 12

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
        withLanTestPeers { client, server ->
            try {
                receiveMediaPayload(channel(client), header, File("no-parent.part"))
                fail("Expected staging validation to reject a parentless path")
            } catch (error: LanSyncException) {
                assertEquals(LanSyncErrorCode.VALIDATION_FAILED, error.errorCode)
                client.send(1, byteArrayOf())
                assertEquals(1, server.receive(0).type.toInt())
            }
        }
    }

    @Test fun reconnectUsesOnlyTheSamePeersVerifiedPrefix() = runBlocking {
        val dir = temporary.newFolder()
        val content = ByteArray(MEDIA_CHUNK_BYTES + 13) { it.toByte() }
        val header = LanMediaHeader(offer, content.size.toLong(), sha256(content))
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

    @Test fun nativeSendAndReceivePreserveControlFrameSequence() = runBlocking {
        val content = ByteArray(MEDIA_CHUNK_BYTES * 2 + 17) { (it * 31).toByte() }
        val source = temporary.newFile().also { it.writeBytes(content) }
        val target = temporary.newFile()
        withLanTestPeers { client, server ->
            val sender = channel(server)
            val receiver = channel(client)
            val header = sender.describe(offer, source)
            assertEquals(sha256(content), header.sha256)
            val task = async(Dispatchers.IO) {
                sender.send(10, header)
                sender.sendFile(source, header.bytes)
                sender.receive<String>(13)
            }
            assertEquals(header, receiver.receive<LanMediaHeader>(10))
            receiveMediaPayload(receiver, header, target)
            assertArrayEquals(content, target.readBytes())
            receiver.send(13, offer.offerId)
            assertEquals(offer.offerId, task.await())
        }
    }

    private fun sha256(content: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }

    private fun frames(offset: Int, chunk: ByteArray): ByteArray =
        ByteBuffer.allocate(8 + chunk.size).putLong(offset.toLong()).put(chunk).array()

    private suspend fun receive(
        dir: File, peer: String, header: LanMediaHeader, frames: ByteArray, expected: ByteArray? = null,
    ): Long = coroutineScope {
        withLanTestPeers { client, server ->
            val remote = async(Dispatchers.IO) {
                server.use {
                    val legacy = channel(server)
                    val offset = legacy.receive<Long>(RESUME)
                    if (frames.isNotEmpty()) legacy.write(MEDIA_CHUNK_FRAME, frames)
                    offset
                }
            }
            try {
                LanMediaStaging.receive(dir, peer, offer) { staging ->
                    receiveMediaPayload(channel(client), header, staging)
                    assertArrayEquals(requireNotNull(expected), staging.readBytes())
                }
            } catch (error: IOException) {
                if (expected != null || error is LanSyncException) throw error
            }
            remote.await()
        }
    }

    private fun channel(peer: LanPeer) = LanMediaChannel(peer, key, "client", "server")
}
