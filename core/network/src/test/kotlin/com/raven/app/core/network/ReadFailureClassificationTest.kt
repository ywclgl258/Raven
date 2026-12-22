package com.raven.app.core.network

import com.raven.app.core.common.ResponseLimitExceeded
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The read report separates transport failures by category. A cancelled read needs evidence on
 * both layers; everything else stays a failure or an investigation item.
 */
class ReadFailureClassificationTest {
    @Test
    fun transportFailuresAreClassifiedIntoDistinctCategories() {
        assertEquals("limit", readFailureReason(ResponseLimitExceeded("too long")))
        assertEquals("timeout", readFailureReason(SocketTimeoutException()))
        assertEquals("interrupted", readFailureReason(InterruptedIOException()))
        assertEquals("protocol", readFailureReason(ProtocolException()))
        assertEquals("eof", readFailureReason(EOFException()))
        assertEquals("socket", readFailureReason(SocketException()))
        assertEquals("tls", readFailureReason(SSLException("handshake")))
        assertEquals("io", readFailureReason(IOException("other")))
    }

    @Test
    fun onlyTwoCancelledLayersCountAsACancelledRead() {
        assertTrue(isCancelledRead(cancelled = true, callCancelled = true))
        assertFalse(isCancelledRead(cancelled = true, callCancelled = false))
        assertFalse(isCancelledRead(cancelled = false, callCancelled = true))
        assertFalse(isCancelledRead(cancelled = false, callCancelled = false))
    }
}
