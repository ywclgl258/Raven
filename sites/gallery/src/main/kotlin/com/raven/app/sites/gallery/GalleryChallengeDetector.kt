package com.raven.app.sites.gallery

/**
 * Detects genuine Cloudflare / DDoS-Guard interstitial challenges while NOT false-positiving
 * on sites like 4KHD that include passive `/cdn-cgi/challenge-platform/scripts/jsd/main.js`
 * alongside real page content, or on valid empty search pages that carry the same passive script.
 *
 * A challenge requires a real signal: the `cf-mitigated: challenge` response header, or a body
 * without any page content that still renders challenge title/DOM markers.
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
        "</video>",
        // Valid empty search/listing pages must count as content, not as an interstitial.
        "wp-block-query-no-results",
        "no posts were found",
        "nothing found",
        "no results",
        "no item",
        "没有找到",
        "沒有找到",
        "找不到",
    )

    private val challengeMarkers = listOf(
        "just a moment",
        "checking your browser",
        "challenge-platform",
        "cf-mitigated",
        "cf-chl",
        "ddos-guard",
    )

    fun isChallengeHtml(body: String, cfMitigatedHeader: String? = null): Boolean {
        if (cfMitigatedHeader.equals("challenge", ignoreCase = true)) return true
        if (hasContentMarker(body)) return false
        // A DDoS-Guard-protected listing still renders its own thumbs grid: that is a real page.
        if (body.contains("DDoS-Guard", ignoreCase = true) && body.contains("class=\"thumbs", ignoreCase = true)) {
            return false
        }
        return challengeMarkers.any { body.contains(it, ignoreCase = true) }
    }

    private fun hasContentMarker(body: String): Boolean =
        contentMarkers.any { body.contains(it, ignoreCase = true) }
}