package com.raven.app.sites.comic

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * `raw_response_to_complete_result` for Hitomi under armed native mode.
 */
class HitomiRawResponseToCompleteResultTest {
    private val sampleHashA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789ab12f0"
    private val sampleHashB = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789ab0400"

    private fun armed(block: () -> Unit) {
        assumeTrue(RustParsers.load())
        assertTrue("native contract must be available", RustContract.handshake())
        RustContract.setLegacyForbidden(true)
        try {
            block()
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }

    @Test
    fun searchTermsAndPageRoutingRunThroughNativeParsers() {
        val routing = HitomiSitePlugin.RoutingConfig(
            prefix = "1740000000/",
            defaultServer = 0,
            overrides = mapOf(3858 to 1),
        )
        val files = listOf(
            HitomiFile(hash = sampleHashA, width = 1200, height = 1600),
            HitomiFile(hash = sampleHashB, width = 1000, height = 1400),
        )

        armed {
            val terms = HitomiSitePlugin.parseTerms("artist:alpha -tag:\"bad tag\" cat")
            assertEquals(3, terms.size)
            assertEquals("artist:alpha", terms[0].value)
            assertEquals(false, terms[0].excluded)
            assertEquals(true, terms[1].excluded)
            assertEquals("cat", terms[2].value)

            val pages = HitomiGalleryDetailParser(HitomiSitePlugin.DESCRIPTOR).nativePages("123456", files, routing)
            assertTrue("native page routing must succeed", pages != null)
            assertEquals(2, pages!!.size)
            assertTrue(pages[0].imageUrl.endsWith("/$sampleHashA.webp"))
            assertTrue(pages[1].imageUrl.endsWith("/$sampleHashB.webp"))
        }
    }
}
