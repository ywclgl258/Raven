package com.raven.app.core.network

import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeBrowserRequest
import com.raven.app.core.sitespi.ChallengeHtmlFetch
import com.raven.app.core.sitespi.ChallengeHtmlTransport
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.MirrorProbePlan
import com.raven.app.core.sitespi.MirrorProbeResponse
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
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

    override suspend fun probePublicMirrors(
        plan: MirrorProbePlan,
        requests: List<SiteHttpRequest>,
        parseOp: Int,
        prefix: ByteArray,
        suffix: ByteArray,
    ): MirrorProbeResponse? {
        val site = requests.firstOrNull()?.siteId ?: return null
        if (sessionStore.getChallengeSession(site) != null) return null
        return delegate.probePublicMirrors(plan, requests, parseOp, prefix, suffix)
    }

    override suspend fun fetchAndParse(
        request: SiteHttpRequest,
        parseOp: Int,
        bodyMode: Int,
        parsePrefix: ByteArray,
        parseSuffix: ByteArray,
        parseArgument: Long,
        parseLimit: Int,
        parseAscending: Boolean,
    ): com.raven.app.core.sitespi.SiteParsedResponse? {
        if (request.sessionScope != RequestSessionScope.SITE || request.authEpoch != null) return null
        val siteId = request.siteId ?: return null
        if (sessionStore.getChallengeSession(siteId)?.isValid() == true) return null
        return delegate.fetchAndParse(
            request = request,
            parseOp = parseOp,
            bodyMode = bodyMode,
            parsePrefix = parsePrefix,
            parseSuffix = parseSuffix,
            parseArgument = parseArgument,
            parseLimit = parseLimit,
            parseAscending = parseAscending,
        )
    }

    override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
        // Neither a login candidate nor an account-bound request can validate shared browser clearance.
        if (request.sessionScope != RequestSessionScope.SITE || request.authEpoch != null) return delegate.execute(request)
        val siteId = request.siteId ?: return delegate.execute(request)
        val carried = sessionStore.getChallengeSession(siteId)?.takeIf { it.isValid() }
            ?: return delegate.execute(request)
        val url = request.url.toHttpUrlOrNull() ?: return delegate.execute(request)
        val descriptor = siteRegistryProvider().get(siteId)?.descriptor
        val profile = descriptor?.networkProfile
        val prefKey = siteId to originKey(url)
        val permitted = request.allowCookies && url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
            descriptor != null && descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION) &&
            descriptor.matchesRequestHost(url.host) &&
            request.headers.keys.none { CrossHostCredentialGuardInterceptor.isCredentialHeader(it) }
        val plan = request.browserPlan(
            permitted, profile?.useBrowserChallengeHtml == true, profile?.useBrowserChallengeApi == true,
            browserPreferredSession[prefKey] == carried.updatedAt,
        )

        fun sessionCurrent(): Boolean {
            val latest = sessionStore.getChallengeSession(siteId) ?: return false
            return latest.updatedAt == carried.updatedAt && latest.clearanceCookie == carried.clearanceCookie &&
                latest.isValid()
        }

        var source = if (plan.preferred) BrowserSource.PREFERRED else BrowserSource.NATIVE
        var primary: SiteHttpResponse? = null
        while (true) {
            val response = when (source) {
                BrowserSource.NATIVE -> delegate.execute(request).also { primary = it }
                BrowserSource.PREFERRED, BrowserSource.FALLBACK -> {
                    check(plan.eligible && permitted && request.allowRetry)
                    if (sessionCurrent()) {
                        transportProvider()?.fetch(toBrowserRequest(siteId, request, plan.expandDom))?.toSiteHttpResponse()
                    } else null
                }
            }
            val rejected = response != null && if (plan.inspectBody) {
                SiteHttpErrorMapper.isChallengeResponse(response)
            } else SiteHttpErrorMapper.isChallengeResponse(response, bodyText = "")
            if (response != null && !rejected && source != BrowserSource.FALLBACK) return response
            val action = recoverChallenge(
                source, response != null, rejected, plan.eligible && !plan.preferred, sessionCurrent(),
            )
            when (action) {
                RecoveryAction.NATIVE -> source = BrowserSource.NATIVE
                RecoveryAction.BROWSER -> source = BrowserSource.FALLBACK
                RecoveryAction.PIN -> {
                    browserPreferredSession[prefKey] = carried.updatedAt
                    return requireNotNull(response)
                }
                RecoveryAction.CLEAR -> {
                    clearStaleSession(siteId, prefKey, carried, url)
                    return primary ?: requireNotNull(response)
                }
                RecoveryAction.KEEP -> return primary ?: requireNotNull(response)
            }
        }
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

    private fun toBrowserRequest(
        siteId: SiteId,
        request: SiteHttpRequest,
        expandDom: Boolean,
    ): ChallengeBrowserRequest = ChallengeBrowserRequest(
        siteId = siteId,
        url = request.url,
        method = request.method,
        headers = request.headers,
        body = request.body?.toString(Charsets.UTF_8),
        contentType = request.contentType,
        expandDom = expandDom,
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
