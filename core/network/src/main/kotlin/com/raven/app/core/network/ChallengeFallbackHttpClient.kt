package com.raven.app.core.network

import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeHtmlTransport
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Wraps the native [SiteHttpClient] with two challenge-specific behaviours that must not be
 * hard-coded in `:core:network`'s transport:
 *
 * 1. **Lazy invalidation** — when a request that carried a stored [ChallengeSession] still receives
 *    a Cloudflare challenge from that session's issuing origin, the stale session is compare-and-
 *    cleared so the UI stops advertising a session the server already rejected.
 * 2. **Browser fallback** — for sites that opt in via `useBrowserChallengeHtml`, a rejected PAGE
 *    GET is retried through [ChallengeHtmlTransport] (a WebView sharing the user-verified profile).
 *    The fallback only runs while a valid, user-obtained challenge session exists and never solves
 *    or refreshes a challenge itself.
 */
class ChallengeFallbackHttpClient(
    private val delegate: HttpClientAdapter,
    private val sessionStore: SiteSessionStore,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val transportProvider: () -> ChallengeHtmlTransport?,
) : HttpClientAdapter {

    override fun currentRouteKey(urls: List<String>): String = delegate.currentRouteKey(urls)

    override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
        val siteId = request.siteId
        val carried = siteId?.let { sessionStore.getChallengeSession(it) }?.takeIf { it.isValid() }
        val response = delegate.execute(request)
        if (!SiteHttpErrorMapper.isChallengeResponse(response)) return response

        val url = request.url.toHttpUrlOrNull()
        if (eligible(request, siteId, url)) {
            val targetSite = siteId ?: return response
            val transport = transportProvider()
            val fetched = transport?.fetchPage(targetSite, request.url)
            if (fetched != null) {
                val fallback = SiteHttpResponse(
                    code = fetched.code,
                    finalUrl = fetched.finalUrl,
                    headers = fetched.headers,
                    body = fetched.html.toByteArray(Charsets.UTF_8),
                )
                if (!SiteHttpErrorMapper.isChallengeResponse(fallback)) return fallback
            }
        }
        // The fallback could not help: drop a stale session so the UI stops advertising it.
        if (siteId != null && carried != null && url != null && matchesIssuingOrigin(carried, url)) {
            sessionStore.clearChallengeSessionIfUnchanged(siteId, carried.updatedAt, carried.clearanceCookie)
        }
        return response
    }

    private fun eligible(request: SiteHttpRequest, siteId: SiteId?, url: HttpUrl?): Boolean {
        if (siteId == null || url == null) return false
        if (request.method != SiteHttpMethod.GET || request.kind != SiteRequestKind.PAGE) return false
        if (request.sessionScope != RequestSessionScope.SITE) return false
        val descriptor = siteRegistryProvider().get(siteId)?.descriptor ?: return false
        if (!descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION)) return false
        if (!descriptor.networkProfile.useBrowserChallengeHtml) return false
        if (!descriptor.matchesRequestHost(url.host)) return false
        return sessionStore.getChallengeSession(siteId)?.isValid() == true
    }

    private fun matchesIssuingOrigin(session: ChallengeSession, target: HttpUrl): Boolean {
        if (!target.isHttps) return false
        val issuer = session.issuingOrigin?.toHttpUrlOrNull() ?: return false
        return issuer.isHttps && issuer.host == target.host && issuer.port == target.port &&
            issuer.encodedPath == "/" && issuer.encodedQuery == null && issuer.fragment == null &&
            issuer.username.isEmpty() && issuer.password.isEmpty()
    }
}
