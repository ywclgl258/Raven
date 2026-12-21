package com.raven.app.core.common

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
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
        val response = RustContract.dispatch(request)
        val outcome = response.outcome
        assertTrue("expected a successful result but got $outcome", outcome is RustContract.Outcome.Ok)
        assertTrue((outcome as RustContract.Outcome.Ok).body.isNotEmpty())
        assertEquals(101L, response.requestId)
    }

    @Test
    fun aBrokenFrameIsReportedAsProtocolError() {
        assumeTrue(RustParsers.load())
        val frame = RustParsers.dispatchFrame(byteArrayOf(1, 2, 3))
        assertTrue("a broken frame must still answer with a frame", frame != null)
        val decoded = RustParsers.decodeResult(frame!!)
        assertTrue(decoded != null)
        assertEquals(10, decoded!!.outcome)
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
