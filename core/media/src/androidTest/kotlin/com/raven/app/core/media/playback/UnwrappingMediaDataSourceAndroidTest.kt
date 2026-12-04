@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.UnwrappedMedia
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UnwrappingMediaDataSourceAndroidTest {
    private val marker = "wrap".encodeToByteArray()
    private val payload = "0123456789".encodeToByteArray()
    private val hook = object : MediaTransportHook {
        override fun requiresFullResponseUnwrap(url: String): Boolean = true
        override val responseProbeBytes = marker.size

        override fun shouldBufferResponse(prefix: ByteArray, contentLength: Long?): Boolean =
            prefix.contentEquals(marker)

        override fun unwrapMediaBytes(url: String, bytes: ByteArray): UnwrappedMedia =
            UnwrappedMedia(bytes.copyOfRange(marker.size, bytes.size), "video/test")
    }

    @Test
    fun appliesRangeToDecodedBytesAndRewritesResponseHeaders() {
        val upstream = ChunkedSource(marker + payload, lengthKnown = false)
        val source = UnwrappingMediaDataSource(upstream, hook)

        assertEquals(4L, source.open(spec(position = 3L, length = 4L)))
        assertEquals(0L, upstream.request.position)
        assertEquals(C.LENGTH_UNSET.toLong(), upstream.request.length)
        val headers = source.getResponseHeaders()
        assertEquals("video/test", headers.getValue("Content-Type").single())
        assertEquals(payload.size.toString(), headers.getValue("Content-Length").single())
        assertEquals(listOf("fixture"), headers["X-Trace"])
        assertArrayEquals(payload.copyOfRange(3, 7), source.readExactly(4))
        assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(1), 0, 1))
        source.close()
    }

    @Test
    fun rejectedPrefixStreamsKnownAndUnknownLengthResponsesIncrementally() {
        for (lengthKnown in listOf(true, false)) {
            val upstream = ChunkedSource(payload, lengthKnown)
            val source = UnwrappingMediaDataSource(upstream, hook)

            assertEquals(5L, source.open(spec(position = 2L, length = 5L)))
            assertEquals(marker.size, upstream.bytesRead)
            assertEquals(upstream.getResponseHeaders(), source.getResponseHeaders())
            assertArrayEquals(payload.copyOfRange(2, 7), source.readExactly(5))
            assertEquals(7, upstream.bytesRead)
            assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(1), 0, 1))
            source.close()
        }
    }

    @Test
    fun nonCandidateUsesTheOriginalUpstreamRange() {
        val upstream = ChunkedSource(payload, lengthKnown = true)
        val source = UnwrappingMediaDataSource(upstream, MediaTransportHook.None)
        val request = spec(position = 3L, length = 2L)

        assertEquals(2L, source.open(request))
        assertEquals(request, upstream.request)
        assertEquals(0, upstream.bytesRead)
        assertArrayEquals(payload.copyOfRange(3, 5), source.readExactly(2))
        source.close()
    }

    @Test
    fun rejectsWrappedResponseAboveTheBufferBudgetWithUnknownLength() {
        val upstream = ChunkedSource(marker + payload, lengthKnown = false)
        val source = UnwrappingMediaDataSource(upstream, hook, maxBufferedBytes = marker.size + 2)

        assertThrows(IOException::class.java) { source.open(spec()) }
        assertTrue(upstream.bytesRead < marker.size + payload.size)
        source.close()
    }

    @Test
    fun rejectsRangeStartingBeyondDecodedBody() {
        val upstream = ChunkedSource(marker + payload, lengthKnown = true)
        val source = UnwrappingMediaDataSource(upstream, hook)

        val failure = assertThrows(DataSourceException::class.java) {
            source.open(spec(position = payload.size.toLong() + 1))
        }
        assertEquals(true, DataSourceException.isCausedByPositionOutOfRange(failure))
        source.close()
    }

    private fun spec(position: Long = 0L, length: Long = C.LENGTH_UNSET.toLong()): DataSpec = DataSpec.Builder()
        .setUri("https://media.example.test/fixture")
        .setPosition(position)
        .setLength(length)
        .build()

    private fun DataSource.readExactly(size: Int): ByteArray {
        val bytes = ByteArray(size)
        var count = 0
        while (count < size) {
            val read = read(bytes, count, size - count)
            check(read > 0) { "Unexpected EOF after $count bytes" }
            count += read
        }
        return bytes
    }

    private class ChunkedSource(private val bytes: ByteArray, private val lengthKnown: Boolean) : DataSource {
        lateinit var request: DataSpec
            private set
        var bytesRead = 0
            private set
        private var position = 0
        private var end = 0

        override fun open(dataSpec: DataSpec): Long {
            request = dataSpec
            position = dataSpec.position.toInt()
            end = bytes.size
            if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                end = minOf(end, position + dataSpec.length.toInt())
            }
            return if (lengthKnown) (end - position).toLong() else C.LENGTH_UNSET.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (position == end) return C.RESULT_END_OF_INPUT
            val count = minOf(end - position, length, 2)
            bytes.copyInto(buffer, offset, position, position + count)
            position += count
            bytesRead += count
            return count
        }

        override fun getResponseHeaders(): Map<String, List<String>> = mapOf(
            "content-length" to listOf(bytes.size.toString()),
            "content-type" to listOf("application/octet-stream"),
            "X-Trace" to listOf("fixture"),
        )

        override fun getUri(): Uri = request.uri
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun close() = Unit
    }
}
