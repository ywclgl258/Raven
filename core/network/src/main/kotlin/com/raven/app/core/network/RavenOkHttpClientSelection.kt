package com.raven.app.core.network

import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import okhttp3.OkHttpClient

/**
 * Selects the exact pre-built [OkHttpClient] matching [request] without allocating any client.
 *
 * [RequestSessionScope.ISOLATED] requests always take a `NO_COOKIES` variant: the cookie jar
 * must neither supply nor absorb credentials for a candidate login handshake.
 */
internal fun RavenOkHttpClientVariants.selectClient(request: SiteHttpRequest): OkHttpClient {
    val allowCookies = request.allowCookies && request.sessionScope == RequestSessionScope.SITE
    return when (request.kind) {
        SiteRequestKind.PROBE -> if (request.followRedirects) probeFollowRedirectsClient else probeClient
        SiteRequestKind.MEDIA -> when {
            !request.followRedirects && !allowCookies -> mediaNoCookieNoRedirectClient
            !request.followRedirects -> mediaNoRedirectClient
            !allowCookies -> mediaNoCookieClient
            else -> mediaClient
        }
        SiteRequestKind.IMAGE -> if (request.followRedirects) imageClient else imageNoRedirectClient
        SiteRequestKind.API -> when {
            !request.followRedirects && !allowCookies -> apiNoCookieNoRedirectClient
            !request.followRedirects -> apiNoRedirectClient
            !allowCookies && !request.allowRetry -> apiNoCookieNoRetryClient
            !allowCookies -> apiNoCookieClient
            !request.allowRetry -> apiNoRetryClient
            else -> apiClient
        }
        SiteRequestKind.PAGE -> when {
            !request.followRedirects && !allowCookies -> pageNoCookieNoRedirectClient
            !request.followRedirects -> pageNoRedirectClient
            !allowCookies && !request.allowRetry -> pageNoCookieNoRetryClient
            !allowCookies -> pageNoCookieClient
            !request.allowRetry -> pageNoRetryClient
            else -> pageClient
        }
    }
}
