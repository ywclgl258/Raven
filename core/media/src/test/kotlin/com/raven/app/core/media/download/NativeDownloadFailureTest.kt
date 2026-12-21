package com.raven.app.core.media.download

import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.reader.GalleryStorageException
import com.raven.app.core.media.reader.OriginalImageDownloadFailure
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.SiteException
import java.io.IOException
import java.net.SocketTimeoutException
import java.security.cert.CertPathValidatorException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class NativeDownloadFailureTest {
    @Test
    fun failureClassMessagesDeadlineAndRetryabilityMatchAtEveryStage() {
        val failures = listOf(
            SiteException.RateLimited(Long.MAX_VALUE), SiteException.RateLimited(-3), SiteException.RateLimited(),
            SiteException.AuthRequired(""), SiteException.Network(""), SiteException.QuotaExceeded(""),
            SiteException.NotFound(""), SiteException.Forbidden(true, ""), SiteException.Forbidden(false, ""),
            SiteException.Unsupported(""), SiteException.Cancelled(""), SiteException.ParseError(" changed "),
            SiteException.TlsError(""), SiteException.TlsError("", cause = SSLHandshakeException("Socket closed")),
            OriginalImageDownloadFailure(SiteException.RateLimited(100)),
            OriginalImageDownloadFailure(SiteException.Network(" interrupted ")),
            SSLHandshakeException("reset").apply { initCause(SocketTimeoutException()) },
            SSLHandshakeException("connection reset").apply { initCause(CertPathValidatorException()) },
            SSLPeerUnverifiedException("peer"), IOException(), GalleryStorageException(""), IllegalStateException(),
        )
        for (failure in failures) for (stage in DownloadStage.entries) {
            val facts = DownloadErrorClassifier.facts(failure, stage)
            val expected = facts.local(1_000L)
            assertEquals(if (RustParsers.available) expected else null, facts.native(1_000L))
            assertEquals(expected, DownloadErrorClassifier.classify(failure, stage, 1_000L))
        }
        val original = DownloadErrorClassifier.classify(OriginalImageDownloadFailure(SiteException.RateLimited(100)))
        assertFalse(original.retryable)
        assertNull(original.retryAtEpochMs)
        assertEquals(DownloadErrorCategory.RATE_LIMITED, original.category)
        assertEquals(Long.MAX_VALUE, DownloadErrorClassifier.classify(SiteException.RateLimited(5), nowMs = Long.MAX_VALUE).retryAtEpochMs)
    }
}
