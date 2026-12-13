package com.raven.app.sites.gallery

/**
 * Detects genuine Cloudflare / DDoS-Guard interstitial challenges while NOT false-positiving
 * on sites like 4KHD that include passive `/cdn-cgi/challenge-platform/scripts/jsd/main.js`
 * alongside real page content.
 */
internal object GalleryChallengeDetector {
    private val contentMarkers = listOf(
        "article-fulltext",
        "items-row",
        "entry-title",
        "entry-content",
        "generate-columns",
        "post-thumbnail",
        "wp-content",
        "wp-block-post",
        "rt-holder",
        "post-item",
        "gallery-1",
        "__next_f",
        "<main",
        "<article",
        "id=\"content",
        "class=\"content",
        "</video",
    )

    fun isChallengeHtml(body: String, cfMitigatedHeader: String? = null): Boolean {
        if (cfMitigatedHeader.equals("challenge", ignoreCase = true)) return true
        val hasContent = hasContentMarker(body)
        if (!hasContent && body.contains("Checking your browser", ignoreCase = true)) return true
        if (!hasContent && body.contains("Just a moment", ignoreCase = true)) return true
        if (body.contains("cf-mitigated", ignoreCase = true)) return true
        if (body.contains("DDoS-Guard", ignoreCase = true) && !body.contains("class=\"thumbs")) return true
        if (body.contains("challenge-platform", ignoreCase = true) && !hasContent) return true
        return false
    }

    private fun hasContentMarker(body: String): Boolean =
        contentMarkers.any { body.contains(it, ignoreCase = true) }
}
