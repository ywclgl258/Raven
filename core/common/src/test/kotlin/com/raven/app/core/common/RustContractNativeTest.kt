package com.raven.app.core.common

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The V2 contract against the real native library. These checks only run where the library is
 * loaded, which is the native regression harness and the device build.
 */
class RustContractNativeTest {
    /** One name in the length-prefixed big-endian UTF-16 layout the natural order expects. */
    private fun naturalInput(): ByteArray {
        val input = ByteArrayOutputStream()
        for (text in listOf("a", "a")) {
            val chars = text.toCharArray()
            input.write((chars.size ushr 8) and 0xFF)
            input.write(chars.size and 0xFF)
            for (ch in chars) {
                input.write((ch.code ushr 8) and 0xFF)
                input.write(ch.code and 0xFF)
            }
        }
        return input.toByteArray()
    }

    @Test
    fun handshakeReportsTheContractVersion() {
        assumeTrue(RustParsers.load())
        assertEquals(RustParsers.CONTRACT_VERSION, RustContract.version())
        assertTrue(RustContract.handshake())
    }

    @Test
    fun nativeDispatchAnswersWithAResultBody() {
        assumeTrue(RustParsers.load())
        assertTrue(RustContract.moveToEpochs(11L, 11L))
        val request = RustContract.Request(
            requestId = 101L,
            operation = 5,
            sessionEpoch = 11L,
            routeEpoch = 11L,
            data = naturalInput(),
        )
        // legacyViolation() exposes the armed flag. The counters record actual executions.
        fun legacyCounts() = checkNotNull(RustParsers.legacyCountsSnapshot()?.let(RustContract::decodeLegacyCounts))

        RustContract.setLegacyForbidden(true)
        val response = try {
            assertTrue(RustContract.legacyViolation())
            val before = legacyCounts()
            val result = RustContract.dispatch(request)
            assertEquals(before, legacyCounts())
            result
        } finally {
            RustContract.setLegacyForbidden(false)
        }
        assertTrue(!RustContract.legacyViolation())
        val outcome = response.outcome
        assertTrue("expected a successful result but got $outcome", outcome is RustContract.Outcome.Ok)
        assertTrue((outcome as RustContract.Outcome.Ok).body.isNotEmpty())
        assertEquals(101L, response.requestId)
    }

    @Test
    fun aBrokenFrameIsReportedAsProtocolError() {
        fun result(version: Int = RustParsers.CONTRACT_VERSION, length: Int = 1) =
            ByteBuffer.allocate(21).putInt(version).putLong(101L).putInt(0).putInt(length).put(1).array()

        val valid = result()
        assertEquals(101L, RustParsers.decodeResult(valid)?.requestId)
        assertNull(RustParsers.decodeResult(result(version = RustParsers.CONTRACT_VERSION + 1)))
        assertNull(RustParsers.decodeResult(result(version = 0)))
        assertNull(RustParsers.decodeResult(valid.copyOf(19)))
        assertNull(RustParsers.decodeResult(valid.copyOf(20)))
        assertNull(RustParsers.decodeResult(result(length = -1)))
        assertNull(RustParsers.decodeResult(result(length = Int.MAX_VALUE)))
        assertNull(RustParsers.decodeResult(valid + byteArrayOf(42)))

        assumeTrue(RustParsers.load())
        val frame = checkNotNull(RustParsers.dispatchFrame(byteArrayOf(1, 2, 3)))
        assertEquals(10, RustParsers.decodeResult(frame)?.outcome)
    }

    @Test
    fun aRequestFromAnOlderGenerationIsCancelled() {
        assumeTrue(RustParsers.load())
        assertTrue(RustContract.moveToEpochs(21L, 21L))
        val request = RustContract.Request(
            requestId = 102L,
            operation = 5,
            sessionEpoch = 20L,
            routeEpoch = 21L,
            data = naturalInput(),
        )
        assertEquals(RustContract.Outcome.Cancelled, RustContract.dispatch(request).outcome)
    }

    @Test
    fun telemetryCountsTheDispatchedOperation() {
        assumeTrue(RustParsers.load())
        assertTrue(RustContract.moveToEpochs(41L, 41L))
        val before = RustContract.telemetry()?.operations?.get(5)?.delivered ?: 0L
        val request = RustContract.Request(
            requestId = 201L,
            operation = 5,
            sessionEpoch = 41L,
            routeEpoch = 41L,
            data = naturalInput(),
        )
        assertTrue(RustContract.dispatch(request).outcome is RustContract.Outcome.Ok)
        val after = RustContract.telemetry()
        assertTrue(after != null)
        val row = after!!.operations.getValue(5)
        assertTrue("delivered counter must grow", row.delivered > before)
        assertTrue("elapsed nanoseconds must be recorded", row.elapsedNanos > 0L)
    }

    @Test
    fun forbidLegacyModeFailsImmediatelyWhenKotlinTakesOver() {
        assumeTrue(RustParsers.load())
        RustContract.setLegacyForbidden(true)
        try {
            assertTrue(RustContract.legacyViolation())
            // An unknown operation makes the native core return nothing, so Kotlin would take
            // over. With the mode armed that must throw instead of silently running old code.
            var threw = false
            try {
                RustParsers.request(999_999, { int(1) }) { int() }
            } catch (error: IllegalStateException) {
                threw = true
            }
            assertTrue("legacy execution must fail while the mode is armed", threw)
            assertTrue((RustContract.legacyCounts()[999_999] ?: 0L) >= 1L)
        } finally {
            RustContract.setLegacyForbidden(false)
        }
        assertTrue(!RustContract.legacyViolation())
    }

    @Test
    fun anUnknownOperationIsReportedAsUnsupported() {
        assumeTrue(RustParsers.load())
        assertTrue(RustContract.moveToEpochs(31L, 31L))
        val request = RustContract.Request(
            requestId = 103L,
            operation = 999_999,
            sessionEpoch = 31L,
            routeEpoch = 31L,
        )
        assertEquals(RustContract.Outcome.Unsupported, RustContract.dispatch(request).outcome)
    }
}
