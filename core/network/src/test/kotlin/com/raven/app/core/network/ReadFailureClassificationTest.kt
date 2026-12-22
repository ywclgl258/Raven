package com.raven.app.core.network

import com.raven.app.core.common.ResponseLimitExceeded
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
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

    @Test
    fun theReportKeySeparatesCancellationFromTheOtherCategories() {
        val request = SiteHttpRequest(
            url = "https://example.test/page",
            siteId = SiteId.IWARA,
            kind = SiteRequestKind.PAGE,
        )
        assertEquals(
            "iwara|PAGE|GET|2|true|true|cancelled",
            readFailureKey(request, 200, cancelled = true, callCancelled = true, error = InterruptedIOException()),
        )
        assertEquals(
            "iwara|PAGE|GET|2|false|false|timeout",
            readFailureKey(request, 200, cancelled = false, callCancelled = false, error = SocketTimeoutException()),
        )
        assertEquals(
            "iwara|PAGE|GET|2|true|false|interrupted",
            readFailureKey(request, 200, cancelled = true, callCancelled = false, error = InterruptedIOException()),
        )
        assertEquals(
            "iwara|PAGE|GET|4|false|false|limit",
            readFailureKey(request, 416, cancelled = false, callCancelled = false, error = ResponseLimitExceeded("too long")),
        )
        assertEquals(
            "other|PAGE|GET|5|false|false|io",
            readFailureKey(
                request.copy(siteId = SiteId.of("unknown-site")),
                503,
                cancelled = false,
                callCancelled = false,
                error = IOException("other"),
            ),
        )
    }
}
