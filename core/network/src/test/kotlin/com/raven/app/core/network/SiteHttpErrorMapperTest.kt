package com.raven.app.core.network

import com.raven.app.core.sitespi.SiteHttpResponse
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteHttpErrorMapperTest {
    @Test
    fun cloudflareHardBlockPageStartsTheBrowserFallback() {
        assertTrue(SiteHttpErrorMapper.isChallengeHtml(BLOCK_PAGE))
        assertTrue(SiteHttpErrorMapper.isChallengeHtml(SOFT_CHALLENGE))
    }

    @Test
    fun http200JsonAndBinaryPayloadsAreNeverChallenges() {
        val json = SiteHttpResponse(
            code = 200,
            finalUrl = "https://site.test/api/list",
            headers = mapOf("Content-Type" to listOf("application/json")),
            body = """{"title":"Just a moment","marker":"cf-mitigated challenge-platform"}""".toByteArray(),
        )
        assertFalse(SiteHttpErrorMapper.isChallengeResponse(json))
        val untypedJson = SiteHttpResponse(
            code = 200,
            finalUrl = "https://site.test/api/list",
            body = """{"message":"Just a moment","html":"<html><title>Just a moment</title></html>"}""".toByteArray(),
        )
        assertFalse(SiteHttpErrorMapper.isChallengeResponse(untypedJson))
        val image = SiteHttpResponse(
            code = 200,
            finalUrl = "https://cdn.site.test/1.jpg",
            headers = mapOf("Content-Type" to listOf("image/jpeg")),
            body = "<html><title>Just a moment...</title></html>".toByteArray(),
        )
        assertFalse(SiteHttpErrorMapper.isChallengeResponse(image))
        val media = image.copy(
            finalUrl = "https://cdn.site.test/1.mp4",
            headers = mapOf("Content-Type" to listOf("video/mp4")),
        )
        assertFalse(SiteHttpErrorMapper.isChallengeResponse(media))
    }

    @Test
    fun http200HtmlWithRealContentIsNotAChallenge() {
        val body = """
            <!DOCTYPE html><html><head><title>Just a moment...</title></head>
            <body><main><article class="entry-title">Real page</article></main>
            <script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script></body></html>
        """.trimIndent()
        val response = SiteHttpResponse(
            code = 200,
            finalUrl = "https://site.test/album/a",
            headers = mapOf("Content-Type" to listOf("text/html; charset=utf-8")),
            body = body.toByteArray(),
        )
        assertFalse(SiteHttpErrorMapper.isChallengeResponse(response))
        assertFalse(SiteHttpErrorMapper.isChallengeHtml(body))
        val novel = """<html><body><div class="chapter-list"></div><script>challenge-platform</script></body></html>"""
        assertFalse(SiteHttpErrorMapper.isChallengeHtml(novel))
        val gallery = """<html><body><div class="gallery-item"></div><script>DDoS-Guard</script></body></html>"""
        assertFalse(SiteHttpErrorMapper.isChallengeHtml(gallery))
        val directory = """<html><body><div class="directory-list"></div><script>cf_chl_opt</script></body></html>"""
        assertFalse(SiteHttpErrorMapper.isChallengeHtml(directory))
        val emptySearch = """<html><body><div class="search-empty">No results found</div><script>turnstile</script></body></html>"""
        assertFalse(SiteHttpErrorMapper.isChallengeHtml(emptySearch))
    }

    @Test
    fun http200HtmlChallengesAreDetectedWithoutPageContent() {
        val titled = SiteHttpResponse(
            code = 200,
            finalUrl = "https://site.test/album/a",
            headers = mapOf("Content-Type" to listOf("text/html")),
            body = "<title>Just a moment...</title>".toByteArray(),
        )
        assertTrue(SiteHttpErrorMapper.isChallengeResponse(titled))
        assertTrue(SiteHttpErrorMapper.isChallengeHtml("<html><title>Checking your browser...</title></html>"))
        assertTrue(SiteHttpErrorMapper.isChallengeHtml("""<html><body><div id="cf-browser-verification"></div></body></html>"""))
        assertTrue(SiteHttpErrorMapper.isChallengeHtml("""<html><body><script>window.cf_chl_opt={}</script></body></html>"""))
        assertTrue(SiteHttpErrorMapper.isChallengeHtml("""<html><body><div class="turnstile-widget"></div></body></html>"""))
        assertTrue(SiteHttpErrorMapper.isChallengeHtml("""<html><body><script>DDoS-Guard</script></body></html>"""))
    }

    @Test
    fun cfMitigatedHeaderStillWinsOverJsonBody() {
        val response = SiteHttpResponse(
            code = 200,
            finalUrl = "https://site.test/api/list",
            headers = mapOf(
                "Content-Type" to listOf("application/json"),
                "cf-mitigated" to listOf("challenge"),
            ),
            body = """{"code":200}""".toByteArray(),
        )
        assertTrue(SiteHttpErrorMapper.isChallengeResponse(response))
    }

    @Test
    fun ordinaryPagesMentioningCloudflareAreNotChallenges() {
        val article = """<div class="article-fulltext"><img src="/1.jpg"></div>"""
        val passive = """<script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script>"""
        assertFalse(SiteHttpErrorMapper.isChallengeHtml(article + passive))
        assertTrue(SiteHttpErrorMapper.isChallengeHtml(SOFT_CHALLENGE + passive))
        assertFalse(
            SiteHttpErrorMapper.isChallengeHtml(
                """<html><body><main><article><h1>Behind Cloudflare</h1></article></main></body></html>""",
            ),
        )
        assertFalse(
            SiteHttpErrorMapper.isChallengeHtml(
                """<html><body><article class="entry-title">Attention Required guidance</article></body></html>""",
            ),
        )
    }

    private companion object {
        const val BLOCK_PAGE = """
            <!DOCTYPE html><html><head><title>Attention Required! | Cloudflare</title></head>
            <body><h1>Sorry, you have been blocked</h1><p>Cloudflare Ray ID</p></body></html>
        """
        const val SOFT_CHALLENGE = "<html><head><title>Just a moment...</title></head></html>"
    }
}
