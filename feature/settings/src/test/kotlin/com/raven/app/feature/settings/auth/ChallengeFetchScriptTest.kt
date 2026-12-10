package com.raven.app.feature.settings.auth

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeBrowserRequest
import com.raven.app.core.sitespi.SiteHttpMethod
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChallengeFetchScriptTest {

    private val site = SiteId("t")

    @Test
    fun `origin omits default port only`() {
        assertEquals("https://a.test", originOf("https://a.test/x".toHttpUrl()))
        assertEquals("https://a.test:8443", originOf("https://a.test:8443/x".toHttpUrl()))
    }

    @Test
    fun `challenge markers are detected case insensitively`() {
        assertTrue(looksLikeChallengeHtml("<title>Just A Moment...</title>"))
        assertFalse(looksLikeChallengeHtml("<html>album</html>"))
    }

    @Test
    fun `post script embeds escaped body headers and content type`() {
        val script = buildSameOriginFetchScript(
            "tok",
            ChallengeBrowserRequest(
                siteId = site,
                url = "https://a.test/api",
                method = SiteHttpMethod.POST,
                headers = mapOf("Accept" to "application/json"),
                body = "{\"q\":\"a\\\"b\"}",
                contentType = "application/json",
            ),
        )

        assertTrue(script.contains("\"POST\""))
        assertTrue(script.contains("\"Content-Type\":\"application/json\""))
        assertTrue(script.contains("\"Accept\":\"application/json\""))
        assertTrue(script.contains("\"{\\\"q\\\":\\\"a\\\\\\\"b\\\"}\""))
        assertTrue(script.contains("credentials: \"include\""))
    }

    @Test
    fun `get script never sends a body`() {
        val script = buildSameOriginFetchScript(
            "tok",
            ChallengeBrowserRequest(site, "https://a.test/p", body = "ignored", expandDom = false),
        )

        assertTrue(script.contains("const __body = null;"))
    }

    @Test
    fun `bridge payload maps status headers and body`() {
        val fetch = parseFetchBridgePayload(
            """{"code":403,"finalUrl":"https://a.test/p","cfMitigated":"challenge","contentType":"text/html","body":"<b>x</b>"}""",
            "https://fallback.test/",
        )

        assertNotNull(fetch)
        assertEquals(403, fetch?.code)
        assertEquals("<b>x</b>", fetch?.html)
        assertEquals(listOf("challenge"), fetch?.headers?.get("cf-mitigated"))
        assertEquals(listOf("text/html"), fetch?.headers?.get("content-type"))
    }

    @Test
    fun `bridge error or malformed payload yields null`() {
        assertNull(parseFetchBridgePayload("""{"error":"TypeError"}""", "u"))
        assertNull(parseFetchBridgePayload("not json", "u"))
    }
}
