package com.raven.app.core.network

import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeBrowserRequest
import com.raven.app.core.sitespi.ChallengeHtmlFetch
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
import java.util.concurrent.ConcurrentHashMap
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Wraps the native [SiteHttpClient] with two challenge-specific behaviours that must not be
 * hard-coded in `:core:network`'s transport:
 *
 * 1. **Lazy invalidation** — when a request that carried a stored [ChallengeSession] still receives
 *    a Cloudflare challenge from that session's issuing origin, the stale session is compare-and-
 *    cleared so the UI stops advertising a session the server already rejected.
 * 2. **Browser fallback** — for sites that opt in via `useBrowserChallengeHtml` /
 *    `useBrowserChallengeApi`, a rejected PAGE/API request is retried through
 *    [ChallengeHtmlTransport] (a WebView sharing the user-verified profile). Once the browser
 *    channel succeeds for a `(siteId, origin)` under the current session, subsequent eligible
 *    requests skip the failing native probe until the session changes or expires.
 */
class ChallengeFallbackHttpClient(
    private val delegate: HttpClientAdapter,
    private val sessionStore: SiteSessionStore,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val transportProvider: () -> ChallengeHtmlTransport?,
) : HttpClientAdapter {

    private val browserPreferredSession = ConcurrentHashMap<Pair<SiteId, String>, Long>()

    override fun currentRouteKey(urls: List<String>): String = delegate.currentRouteKey(urls)

    override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
        // Neither a login candidate nor an account-bound request can validate shared browser clearance.
        if (request.sessionScope != RequestSessionScope.SITE || request.authEpoch != null) return delegate.execute(request)
        val siteId = request.siteId
        val carried = siteId?.let { sessionStore.getChallengeSession(it) }?.takeIf { it.isValid() }
        val url = request.url.toHttpUrlOrNull()
        val descriptor = siteId?.let { siteRegistryProvider().get(it)?.descriptor }

        if (siteId != null && url != null && carried != null && descriptor != null &&
            eligible(request, url, descriptor)
        ) {
            val prefKey = siteId to originKey(url)
            val browserRequest = toBrowserRequest(siteId, request, descriptor)
            if (browserPreferredSession[prefKey] == carried.updatedAt) {
                val fetched = transportProvider()?.fetch(browserRequest)
                if (fetched != null) {
                    val fallback = fetched.toSiteHttpResponse()
                    if (!isChallengeResponse(request, fallback)) return fallback
                    clearStaleSession(siteId, prefKey, carried, url)
                    return fallback
                }
            }

            val response = delegate.execute(request)
            if (!isChallengeResponse(request, response)) return response

            val fetched = transportProvider()?.fetch(browserRequest)
            if (fetched != null) {
                val fallback = fetched.toSiteHttpResponse()
                if (!isChallengeResponse(request, fallback)) {
                    browserPreferredSession[prefKey] = carried.updatedAt
                    return fallback
                }
            }
            clearStaleSession(siteId, prefKey, carried, url)
            return response
        }

        val response = delegate.execute(request)
        if (!isChallengeResponse(request, response)) return response
        if (siteId != null && carried != null && url != null && matchesIssuingOrigin(carried, url)) {
            sessionStore.clearChallengeSessionIfUnchanged(siteId, carried.updatedAt, carried.clearanceCookie)
        }
        return response
    }

    private fun clearStaleSession(
        siteId: SiteId,
        prefKey: Pair<SiteId, String>,
        carried: ChallengeSession,
        url: HttpUrl,
    ) {
        browserPreferredSession.remove(prefKey, carried.updatedAt)
        if (matchesIssuingOrigin(carried, url)) {
            sessionStore.clearChallengeSessionIfUnchanged(siteId, carried.updatedAt, carried.clearanceCookie)
        }
    }

    private fun isChallengeResponse(request: SiteHttpRequest, response: SiteHttpResponse): Boolean =
        if (request.kind == SiteRequestKind.PAGE || request.kind == SiteRequestKind.API) {
            SiteHttpErrorMapper.isChallengeResponse(response)
        } else {
            SiteHttpErrorMapper.isChallengeResponse(response, bodyText = "")
        }

    private fun eligible(request: SiteHttpRequest, url: HttpUrl, descriptor: SiteDescriptor): Boolean {
        if (!descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION)) return false
        if (!descriptor.matchesRequestHost(url.host)) return false
        return when (request.kind) {
            SiteRequestKind.PAGE ->
                request.method == SiteHttpMethod.GET && descriptor.networkProfile.useBrowserChallengeHtml
            SiteRequestKind.API ->
                (request.method == SiteHttpMethod.GET || request.method == SiteHttpMethod.POST) &&
                    descriptor.networkProfile.useBrowserChallengeApi
            else -> false
        }
    }

    private fun toBrowserRequest(
        siteId: SiteId,
        request: SiteHttpRequest,
        descriptor: SiteDescriptor,
    ): ChallengeBrowserRequest = ChallengeBrowserRequest(
        siteId = siteId,
        url = request.url,
        method = request.method,
        headers = request.headers,
        body = request.body?.toString(Charsets.UTF_8),
        contentType = request.contentType,
        expandDom = !descriptor.networkProfile.useBrowserChallengeApi && request.kind == SiteRequestKind.PAGE,
    )

    private fun originKey(url: HttpUrl): String = "${url.scheme}://${url.host}:${url.port}"

    private fun ChallengeHtmlFetch.toSiteHttpResponse(): SiteHttpResponse = SiteHttpResponse(
        code = code,
        finalUrl = finalUrl,
        headers = headers,
        body = html.toByteArray(Charsets.UTF_8),
    )

    private fun matchesIssuingOrigin(session: ChallengeSession, target: HttpUrl): Boolean {
        if (!target.isHttps) return false
        val issuer = session.issuingOrigin?.toHttpUrlOrNull() ?: return false
        return issuer.isHttps && issuer.host == target.host && issuer.port == target.port &&
            issuer.encodedPath == "/" && issuer.encodedQuery == null && issuer.fragment == null &&
            issuer.username.isEmpty() && issuer.password.isEmpty()
    }
}
