package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The worker→host outcome frame must keep the meaning of a typed site error only where that meaning
 * exists: an admitted-incomplete catalogue is a series-check fact, never a general one.
 */
class SiteWireOutcomeTest {
    private val site = SiteId.MANGACOPY
    private val series = SiteWireOutcome.SERIES_OPERATION

    /** The exact frame [com.raven.app.tools.sitecanary.SiteWorker] writes for [error]. */
    private fun frameFor(error: SiteException, operation: String): String {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { it.writeUTF(SiteWireOutcome.kindOf(error, operation)) }
        return DataInputStream(ByteArrayInputStream(bytes.toByteArray())).readUTF()
    }

    @Test
    fun `a truncated catalogue keeps its type across a series frame`() {
        val truncated = SiteException.TruncatedCatalog("章节目录未能完整加载", siteId = site)
        assertEquals(SiteWireOutcome.TRUNCATED, frameFor(truncated, series))
        assertEquals(SiteException.TruncatedCatalog::class, SiteWireOutcome.errorFor(frameFor(truncated, series), site, series)?.let { it::class })
        assertFalse(SiteWireOutcome.isFailure(SiteWireOutcome.TRUNCATED, series))
    }

    @Test
    fun `the same error outside a series check stays a plain failure`() {
        val truncated = SiteException.TruncatedCatalog("图集页不完整", siteId = site)
        val frame = frameFor(truncated, "gallery")
        assertEquals(SiteWireOutcome.FAILED, frame)
        assertNull(SiteWireOutcome.errorFor(frame, site, "gallery"))
        assertTrue(SiteWireOutcome.isFailure(frame, "gallery"))
        // A stray truncated frame is defence-in-depth: the host still treats it as a failure.
        assertNull(SiteWireOutcome.errorFor(SiteWireOutcome.TRUNCATED, site, "gallery"))
        assertTrue(SiteWireOutcome.isFailure(SiteWireOutcome.TRUNCATED, "gallery"))
    }

    @Test
    fun `auth result and failure keep their original meanings`() {
        val auth = SiteException.AuthRequired("请检查登录信息", site)
        assertEquals(SiteWireOutcome.AUTH, frameFor(auth, series))
        assertEquals(SiteException.AuthRequired::class, SiteWireOutcome.errorFor(frameFor(auth, series), site, series)?.let { it::class })
        assertFalse(SiteWireOutcome.isFailure(SiteWireOutcome.AUTH, series))

        val failed = frameFor(SiteException.Network("timeout", siteId = site), series)
        assertEquals(SiteWireOutcome.FAILED, failed)
        assertNull(SiteWireOutcome.errorFor(failed, site, series))
        assertTrue(SiteWireOutcome.isFailure(failed, series))
        assertNull(SiteWireOutcome.errorFor(SiteWireOutcome.RESULT, site, series))
        assertFalse(SiteWireOutcome.isFailure(SiteWireOutcome.RESULT, series))
    }
}
