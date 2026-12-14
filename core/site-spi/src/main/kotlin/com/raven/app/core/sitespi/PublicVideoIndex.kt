package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteId

/** A base-owned snapshot, never a worker-selected URL, size, credential scope or timeout. */
class PublicVideoIndex(site: SiteId, url: String, val snapshot: suspend () -> SiteHttpResponse) {
    val request = SiteHttpRequest(
        url, siteId = site, kind = SiteRequestKind.PAGE, followRedirects = false,
        allowCookies = false, allowCache = false, allowRetry = false,
        sessionScope = RequestSessionScope.ISOLATED, timeoutMs = 40_000L, maxResponseBytes = MAX_BYTES.toLong(),
    )

    companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
    }
}
