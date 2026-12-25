package com.raven.app.core.common

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.ProtocolException
import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class ResponseStreamsTest {
    @Test
    fun httpRequiresExactDecodedLengthButStreamingAndHintOnlyReadsStillAcceptUnknownSizes() {
        val data = ByteArray(32769) { it.toByte() }
        val length = data.size.toLong()
        val before = RustParsers.operationCounts()
        for (declared in listOf(0L, length - 1, length + 1)) {
            assertThrows(ProtocolException::class.java) {
                ResponseStreams.readHttpBody(data.inputStream(), declared, length + 1) {}
            }
        }
        if (before != null) {
            val after = checkNotNull(RustParsers.operationCounts())
            assertEquals(3, (after[810]?.second ?: 0) - (before[810]?.second ?: 0))
        }
        assertArrayEquals(data, ResponseStreams.readHttpBody(data.inputStream(), -1, length) {})
        assertArrayEquals(data, ResponseStreams.readHttpBody(data.inputStream(), length, length) {})
        assertArrayEquals(data, ResponseStreams.read(data.inputStream(), length - 1, length) {})
    }

    @Test
    fun responseErrorsKeepOriginalCauseAndCountEachInterruptedPhaseOnce() {
        val before = RustParsers.operationCounts()
        val cancelled = CancellationException()
        val io = IOException("interrupted transport")
        val broken = object : java.io.InputStream() {
            override fun read(): Int = throw io
        }
        assertSame(io, assertThrows(IOException::class.java) { ResponseStreams.read(broken, -1, 10) {} })
        assertSame(cancelled, assertThrows(CancellationException::class.java) {
            ResponseStreams.read(broken, -1, 10) { throw cancelled }
        })
        assertThrows(ResponseLimitExceeded::class.java) { ResponseStreams.read(broken, 11, 10) {} }
        assertThrows(ResponseLimitExceeded::class.java) {
            ResponseStreams.read(ByteArray(11).inputStream(), -1, 10) {}
        }
        if (before != null) {
            val after = requireNotNull(RustParsers.operationCounts())
            fun failures(id: Int) = after.getValue(id).second - (before[id]?.second ?: 0)
            assertEquals(4, failures(802))
            assertEquals(2, failures(807))
            assertEquals(1, failures(808))
            assertEquals(1, failures(809))
        }
    }

    @Test
    fun declaredAndUnknownLengthsPreserveEveryByteAcrossGrowthBoundaries() {
        for (size in listOf(0, 1, 2, 8191, 8192, 8193, 32769, 262145, 1048576)) {
            val data = ByteArray(size) { (it * 31 + 247).toByte() }
            for (hint in listOf(-1L, 0L, size.toLong(), size / 2L, size + 30L)) {
                assertArrayEquals(data, ResponseStreams.read(data.inputStream(), hint, size + 30L) {})
            }
            assertArrayEquals(data, ResponseStreams.read(data.inputStream(), -1, size.toLong()) {})
            if (size > 0) assertThrows(IOException::class.java) {
                ResponseStreams.read(data.inputStream(), -1, size - 1L) {}
            }
        }
    }

    @Test
    fun preservesCancellationAndDoesNotConsumeAnOversizeDeclaredBody() {
        val source = ByteArray(50000).inputStream()
        assertThrows(IOException::class.java) { ResponseStreams.read(source, 50000, 4096) {} }
        assertEquals(50000, source.available())
        val cancelled = CancellationException()
        var calls = 0
        val error = assertThrows(CancellationException::class.java) {
            ResponseStreams.read(source, -1, 50000) { if (++calls == 2) throw cancelled }
        }
        assertSame(cancelled, error)
        assertEquals(50000 - 8192, source.available())
    }

    @Test
    fun fileTransferPreservesBytesGuardProgressAndLimits() {
        val bytes = ByteArray(131073) { it.toByte() }
        val output = ByteArrayOutputStream()
        val events = mutableListOf<Long>()
        assertEquals(bytes.size.toLong(), ResponseStreams.transfer(bytes.inputStream(), output, bytes.size.toLong(), {}) {
            assertEquals(output.size().toLong(), it)
            events.add(it)
        })
        assertArrayEquals(bytes, output.toByteArray())
        assertEquals(listOf(65536L, 131072L, 131073L), events)
        assertEquals(bytes.size.toLong(), ResponseStreams.transfer(bytes.inputStream(), null, Long.MAX_VALUE, {}))
        output.reset()
        assertThrows(ResponseLimitExceeded::class.java) {
            ResponseStreams.transfer(bytes.inputStream(), output, 65536L, {})
        }
        assertEquals(65536, output.size())
        val error = assertThrows(IOException::class.java) {
            ResponseStreams.readBounded(bytes.inputStream(), 1, "size exceeded") {}
        }
        assertEquals("size exceeded", error.message)
    }

    @Test
    fun transferPreservesCancellationAndSinkFailureWithoutReplay() {
        val bytes = ByteArray(131073)
        val output = ByteArrayOutputStream()
        val cancel = CancellationException()
        var checks = 0
        assertSame(cancel, assertThrows(CancellationException::class.java) {
            ResponseStreams.transfer(bytes.inputStream(), output, Long.MAX_VALUE, { if (++checks == 2) throw cancel })
        })
        assertEquals(0, output.size())
        val source = bytes.inputStream()
        val error = IOException("write failed")
        val failed = object : OutputStream() {
            override fun write(value: Int): Unit = throw error
        }
        assertSame(error, assertThrows(IOException::class.java) {
            ResponseStreams.transfer(source, failed, Long.MAX_VALUE, {})
        })
        assertEquals(bytes.size - 65536, source.available())
        val callback = bytes.inputStream()
        assertSame(cancel, assertThrows(CancellationException::class.java) {
            ResponseStreams.transfer(callback, output, Long.MAX_VALUE, {}) { throw cancel }
        })
        assertEquals(bytes.size - 65536, callback.available())
        assertEquals(65536, output.size())
    }

    @Test
    fun kotlinBytesFallbackEnforcesLimitsGuardsAndInvalidReadCounts() {
        val payload = ByteArray(16_385) { (it % 127).toByte() }
        assertArrayEquals(payload, ResponseStreams.kotlinBytes(payload.inputStream(), payload.size.toLong(), 20_000L) {})
        assertArrayEquals(payload, ResponseStreams.kotlinBytes(payload.inputStream(), -1L, 20_000L) {})
        assertThrows(ResponseLimitExceeded::class.java) {
            ResponseStreams.kotlinBytes(payload.inputStream(), 100L, 50L) {}
        }
        assertThrows(ResponseLimitExceeded::class.java) {
            ResponseStreams.kotlinBytes(payload.inputStream(), -1L, 100L) {}
        }
        val cancelled = CancellationException()
        assertSame(cancelled, assertThrows(CancellationException::class.java) {
            ResponseStreams.kotlinBytes(payload.inputStream(), -1L, 20_000L) { throw cancelled }
        })
        val badStream = object : java.io.InputStream() {
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int = 0
        }
        assertThrows(IOException::class.java) {
            ResponseStreams.kotlinBytes(badStream, -1L, 100L) {}
        }
    }
}
