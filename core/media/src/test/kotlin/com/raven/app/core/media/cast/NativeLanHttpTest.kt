package com.raven.app.core.media.cast

import com.raven.app.core.common.RustParsers
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeLanHttpTest {
    private val sent = ByteArrayOutputStream()

    @Test
    fun sourceLengthsAndFinalRangesHonorMediaBoundsAndPlaylistMime() {
        val before = RustParsers.operationCounts()
        assertEquals(LanCastLengths(90, 10), lanCastLengths(-1, 25, 80, 40, "bytes 80-89/90", "10"))
        assertEquals(LanCastLengths(-1, 25), lanCastLengths(-1, 25, 80, 40, "bytes 80-104/*", "25"))
        assertEquals(LanCastLengths(100, 20), lanCastLengths(100, 25, 80, 40, "bytes 80-89/90", "10"))
        assertEquals(LanCastLengths(25, 25), lanCastLengths(-1, 25, 0, -1, null, null))
        assertEquals(LanCastLengths(25, 0), lanCastLengths(-1, -1, 26, -1, null, "25"))
        assertEquals(LanCastRange.Unsatisfiable, lanCastSegment(4, 4, 2, null))
        assertEquals(LanCastRange.Full, lanCastSegment(0, 15, 4, "Application/X-MpegURL; charset=UTF-8"))
        assertEquals(LanCastRange.Full, lanCastSegment(Long.MAX_VALUE, -1, 1, "text/plain"))
        assertEquals(LanCastRange.Partial(3, 9), lanCastSegment(3, 10, 7, "video/mp4"))
        if (before != null) {
            val after = requireNotNull(RustParsers.operationCounts())
            assertEquals(5, after.getValue(709).first - (before[709]?.first ?: 0))
            assertEquals(4, after.getValue(710).first - (before[710]?.first ?: 0))
        }
    }

    @Test
    fun relayDoesNotConsumeTheByteAfterAPartialResponse() {
        val input = "ABCDEFGH".byteInputStream()
        val source = object : LanCastByteSource {
            override val availableLength = 8L
            override val totalLength = 8L
            override val contentType: String? = null
            override val resolvedUri: String? = null
            override fun read(buffer: ByteArray, offset: Int, length: Int) = input.read(buffer, offset, length)
            override fun close() = input.close()
        }
        assertEquals(5L, NativeLanHttp.relay(source, sent, ByteArray(3), 5L) {})
        assertEquals("ABCDE", sent.toString("UTF-8"))
        assertEquals(3, input.available())
        assertThrows(CancellationException::class.java) {
            NativeLanHttp.relay(source, sent, ByteArray(4), 8L) { throw CancellationException() }
        }
        assertEquals(3, input.available())
        assertEquals(3L, NativeLanHttp.relay(source, sent, ByteArray(3), Long.MAX_VALUE) {})
        assertEquals("ABCDEFGH", sent.toString("UTF-8"))
    }

    @Test
    fun rangeParsingMatchesTheFallbackForKnownAndUnknownLengths() {
        val ranges = listOf(
            "bytes=1-", "bytes=-20", "bytes=3-7", "BYTES= 0 - 7", "bytes=0-9223372036854775807",
            "bytes=1-0", "bytes=1-5,7-9", "bytes=-1", "bytes=99999999999999999999-", "foo",
        )
        for (total in listOf(-1L, 0L, 6L, Long.MAX_VALUE)) {
            ranges.forEach { header ->
                assertEquals(header, kotlinLanCastRange(header, total), parseLanCastRange(header, total))
            }
        }
    }

    private fun send(response: String, context: CoroutineContext = EmptyCoroutineContext) =
        NativeLanHttp.exchange(
            response.byteInputStream(), sent, "POST", "/action", "192.168.1.2",
            mapOf("SOAPACTION" to "\"Play\""), "播".toByteArray(), context,
        )

    @Test
    fun nativeWritesUtf8LengthOrLeavesStreamsUntouched() {
        val response = send("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n0\r\n\r\n")
        if (!RustParsers.available) {
            assertNull(response)
            assertEquals(0, sent.size())
            return
        }
        assertEquals("abc", requireNotNull(response).body.decodeToString())
        assertEquals(200, response.statusCode)
        assertTrue(sent.toString("UTF-8").endsWith("Content-Length: 3\r\n\r\n播"))
    }

    @Test
    fun nativeSocketRejectsNonLanTargetsAndChecksCancellationBeforeConnect() {
        if (!RustParsers.available) return
        val cancelled = Job().apply { cancel() }
        assertThrows(CancellationException::class.java) {
            NativeLanHttp.request("GET", "/desc.xml", "192.168.0.1:80", emptyMap(), null, cancelled)
        }
        listOf("127.0.0.1", "localhost", "169.254.1.1", "10.0.0.2:0").forEach { host ->
            assertThrows(IOException::class.java) {
                NativeLanHttp.request("GET", "/", host, emptyMap(), null, EmptyCoroutineContext)
            }
        }
    }

    @Test
    fun cancellationAndTransportExceptionsArePreservedWithoutReplay() {
        if (!RustParsers.available) return
        assertThrows(CancellationException::class.java) { send("", Job().apply { cancel() }) }
        assertEquals(0, sent.size())
        assertThrows(IOException::class.java) { send("HTTP/1.1 200 OK\r\nContent-Length: 4\r\n\r\nabc") }
        assertEquals(1, sent.toString("UTF-8").lines().count { it.startsWith("POST ") })
    }
}
