package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The worker→host outcome frame must keep the meaning of a typed site error: a site that admits its
 * catalogue is incomplete has to survive the process boundary instead of degrading into a failure.
 */
class SiteWireOutcomeTest {
    private val site = SiteId.MANGACOPY

    /** The exact frame [com.raven.app.tools.sitecanary.SiteWorker] writes for [error]. */
    private fun frameFor(error: SiteException): String {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { it.writeUTF(SiteWireOutcome.kindOf(error)) }
        return DataInputStream(ByteArrayInputStream(bytes.toByteArray())).readUTF()
    }

    @Test
    fun `typed catalogue errors keep their type across the worker frame`() {
        val truncated = SiteException.TruncatedCatalog("章节目录未能完整加载", siteId = site)
        val auth = SiteException.AuthRequired("请检查登录信息", site)
        assertEquals(SiteWireOutcome.TRUNCATED, frameFor(truncated))
        assertEquals(SiteWireOutcome.AUTH, frameFor(auth))
        assertEquals(SiteException.TruncatedCatalog::class, SiteWireOutcome.exceptionFor(frameFor(truncated), site)?.let { it::class })
        assertEquals(SiteException.AuthRequired::class, SiteWireOutcome.exceptionFor(frameFor(auth), site)?.let { it::class })
    }

    @Test
    fun `a plain failure and a result stay untyped so the host keeps its own fallback`() {
        val failed = frameFor(SiteException.Network("timeout", siteId = site))
        assertEquals(SiteWireOutcome.FAILED, failed)
        assertNull(SiteWireOutcome.exceptionFor(failed, site))
        assertNull(SiteWireOutcome.exceptionFor(SiteWireOutcome.RESULT, site))
        assertNull(SiteWireOutcome.exceptionFor("http", site))
    }
}
