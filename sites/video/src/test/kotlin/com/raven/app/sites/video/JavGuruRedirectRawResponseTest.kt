package com.raven.app.sites.video

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class JavGuruRedirectRawResponseTest {
    private val search = "https://jav.guru/searcho/"
    private val page = """
        <div id="box" data-a="A1" data-b="B2" data-c="C3"></div>
        <script>window.cfg={cid:'box',base:'$search',rtype:'sb',keys:['data-a','data-b','data-c']}</script>
    """

    @Test
    fun nativeRedirectHandlesValidRejectedAndMissingConfigsWhenArmed() {
        assumeTrue(RustParsers.load())
        assertTrue("native contract must be available", RustContract.handshake())
        val playback = JavGuruPlayback(JavGuruSitePlugin(FakeHttpClientAdapter()).descriptor)
        RustContract.setLegacyForbidden(true)
        try {
            assertEquals("$search?sbr=3C2B1A", playback.redirectUrl(page, "sb"))
            assertNull(playback.redirectUrl(page, "e"))
            assertNull(playback.redirectUrl(page.replace("'data-b'", "'data-a'"), "sb"))
            assertNull(playback.redirectUrl(page.replace("B2", "B-2"), "sb"))
            assertNull(playback.redirectUrl("<script>window.cfg={cid:}</script>", "sb"))
            assertNull(playback.redirectUrl("<script>window.cfg={</script>", "sb"))
            assertNull(playback.redirectUrl("<div>missing config</div>", "sb"))
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }
}
