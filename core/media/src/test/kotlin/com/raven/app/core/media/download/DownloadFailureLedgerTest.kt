package com.raven.app.core.media.download

import com.raven.app.core.model.DownloadErrorCategory
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The ledger must stay category-only and leak no request data. */
class DownloadFailureLedgerTest {

    @Before
    fun setUp() = DownloadFailureLedger.clear()

    @After
    fun tearDown() = DownloadFailureLedger.clear()

    @Test
    fun summaryCountsCategoriesWithoutSensitiveData() {
        repeat(2) { DownloadFailureLedger.record(DownloadErrorCategory.NETWORK) }
        DownloadFailureLedger.record(DownloadErrorCategory.TLS)
        DownloadFailureLedger.record(DownloadErrorCategory.STORAGE)
        val summary = requireNotNull(DownloadFailureLedger.summary()) { "ledger dropped every failure" }
        assertTrue(summary.contains("NETWORK × 2"))
        assertTrue(summary.indexOf("NETWORK") < summary.indexOf("TLS"))
        assertFalse(summary.contains("://"))
        assertFalse(summary.contains("token", ignoreCase = true))
    }

    @Test
    fun clearRemovesEveryCategory() {
        DownloadFailureLedger.record(DownloadErrorCategory.NOT_FOUND)
        DownloadFailureLedger.clear()
        assertNull(DownloadFailureLedger.summary())
    }
}
