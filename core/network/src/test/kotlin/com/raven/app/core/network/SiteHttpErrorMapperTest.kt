package com.raven.app.core.network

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
