package com.raven.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The V2 contract frames must stay byte-compatible with the native core. These checks run on
 * the JVM without the native library, so they only cover the host side of the contract.
 */
class RustContractTest {
    @Test
    fun requestFrameMatchesTheNativeLayout() {
        val request = RustContract.Request(
            requestId = 42L,
            operation = 5,
            sessionEpoch = 3L,
            routeEpoch = 7L,
            argument = 11L,
            limit = 4,
            ascending = true,
            data = byteArrayOf(1, 2, 3),
        )
        val frame = RustContract.encode(request)
        // 帧头 36 字节 + 载荷 23 字节（argument 8、limit 4、flags 4、keyLen 4、data 3）。
        assertEquals(4 + 8 + 4 + 8 + 8 + 4 + 8 + 4 + 4 + 4 + 3, frame.size)

        var offset = 0
        fun int(): Int {
            var value = 0
            for (index in 0 until 4) value = (value shl 8) or (frame[offset + index].toInt() and 0xFF)
            offset += 4
            return value
        }

        fun long(): Long {
            var value = 0L
            for (index in 0 until 8) value = (value shl 8) or (frame[offset + index].toLong() and 0xFF)
            offset += 8
            return value
        }

        assertEquals(RustParsers.CONTRACT_VERSION, int())
        assertEquals(42L, long())
        assertEquals(5, int())
        assertEquals(3L, long())
        assertEquals(7L, long())
        assertEquals(8 + 4 + 4 + 4 + 3, int())
        assertEquals(11L, long())
        assertEquals(4, int())
        assertEquals(1, int())
        assertEquals(0, int())
        assertEquals(3, frame.size - offset)
    }

    @Test
    fun telemetryFrameIsDecodedWithoutPayload() {
        val frame = java.nio.ByteBuffer.allocate(4 + 8 + 8 + 4 + (4 + 9 * 8))
        frame.putInt(RustParsers.CONTRACT_VERSION)
        frame.putLong(7L)
        frame.putLong(900L)
        frame.putInt(1)
        frame.putInt(5)
        frame.putLong(3L) // dispatched
        frame.putLong(2L) // delivered
        frame.putLong(0L) // cancelled
        frame.putLong(0L) // stale
        frame.putLong(1L) // writeApplied
        frame.putLong(0L) // writeRefused
        frame.putLong(0L) // unsupported
        frame.putLong(0L) // protocolError
        frame.putLong(900L) // elapsedNanos

        val telemetry = RustContract.decodeTelemetry(frame.array())
        assertTrue(telemetry != null)
        assertEquals(7L, telemetry!!.dispatched)
        assertEquals(900L, telemetry.elapsedNanos)
        val row = telemetry.operations.getValue(5)
        assertEquals(3L, row.dispatched)
        assertEquals(2L, row.delivered)
        assertEquals(1L, row.writeApplied)
        assertEquals(900L, row.elapsedNanos)
        // A truncated frame must be rejected, never silently zeroed.
        assertEquals(null, RustContract.decodeTelemetry(frame.array().copyOf(frame.array().size - 1)))
    }

    @Test
    fun legacyCountFrameIsDecoded() {
        val frame = java.nio.ByteBuffer.allocate(4 + 4 + 12)
        frame.putInt(RustParsers.CONTRACT_VERSION)
        frame.putInt(1)
        frame.putInt(12)
        frame.putLong(4L)
        assertEquals(mapOf(12 to 4L), RustContract.decodeLegacyCounts(frame.array()))
    }

    @Test
    fun invalidRequestIsRejectedBeforeItReachesTheNativeCore() {
        // A zero request id or a non-positive operation is a protocol error. The host reports
        // it instead of sending a frame the native core would reject.
        val zeroId = RustContract.Request(requestId = 0L, operation = 1, sessionEpoch = 1, routeEpoch = 1)
        assertEquals(RustContract.Outcome.ProtocolError, RustContract.dispatch(zeroId).outcome)

        val zeroOperation = RustContract.Request(requestId = 1L, operation = 0, sessionEpoch = 1, routeEpoch = 1)
        assertEquals(RustContract.Outcome.ProtocolError, RustContract.dispatch(zeroOperation).outcome)
    }
}
