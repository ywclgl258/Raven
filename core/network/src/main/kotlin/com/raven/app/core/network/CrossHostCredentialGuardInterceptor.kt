package com.raven.app.core.network

import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/** Confines credentials and image referers to their allowed destinations on each network hop. */
internal class CrossHostCredentialGuardInterceptor(
    private val siteRegistryProvider: () -> SiteRegistry,
    private val sessionStoreProvider: () -> SiteSessionStore,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val original = chain.call().request()
        val tag = original.tag(SiteRequestTag::class.java)
        val siteId = tag?.siteId
        val siteRequest = tag?.siteRequest
        val onOriginalOrigin = sameOrigin(request.url, original.url)
        val hasCredentials = CREDENTIAL_HEADERS.any { request.header(it) != null }
        val referer = request.header("Referer")
        val safeReferer = if (referer != null && siteRequest?.kind == SiteRequestKind.IMAGE) {
            imageRefererForTarget(referer, request.url)
        } else referer

        val registry = siteId?.let { siteRegistryProvider() }
        val descriptor = siteId?.let { registry?.get(it)?.descriptor }
        val isolated = siteRequest?.sessionScope == RequestSessionScope.ISOLATED
        val hopHost = request.url.host
        val allowAccountHeaders = if (siteId == null) onOriginalOrigin else {
            hasCredentials && descriptor?.matchesRequestHost(original.url.host) == true &&
                (descriptor.matchesRequestHost(hopHost) || registry?.findForHost(hopHost)?.id?.accountId == siteId.accountId) &&
                (isolated || isCurrentEpoch(siteId.accountId, siteRequest?.authEpoch))
        }

        val managesChallenge = descriptor?.hasCapability(SiteCapability.CHALLENGE_VERIFICATION) == true
        val clearance = if (siteId != null && onOriginalOrigin && managesChallenge && !isolated &&
            siteRequest?.kind != SiteRequestKind.PROBE && descriptor.matchesMediaHost(hopHost)
        ) challengeFor(siteId, request.url) else null
        val currentCookie = request.header("Cookie").takeIf { allowAccountHeaders }
        val cookie = if (managesChallenge && !isolated) challengeCookieHeader(currentCookie, clearance?.clearanceCookie) else currentCookie
        val stripCredentials = hasCredentials && !allowAccountHeaders

        if (!stripCredentials && safeReferer == referer && cookie == currentCookie && clearance == null) {
            return chain.proceed(request)
        }
        return chain.proceed(
            request.newBuilder().apply {
                if (stripCredentials) CREDENTIAL_HEADERS.forEach(::removeHeader)
                if (cookie != currentCookie) replaceOrRemoveHeader("Cookie", cookie)
                if (safeReferer != referer) replaceOrRemoveHeader("Referer", safeReferer)
                if (clearance != null) applyChallengeHeaders(this, clearance)
            }.build(),
        )
    }
    private fun okhttp3.Request.Builder.replaceOrRemoveHeader(name: String, value: String?) =
        if (value == null) removeHeader(name) else header(name, value)

    private fun isCurrentEpoch(accountId: SiteId, requestEpoch: Long?): Boolean {
        val epoch = requestEpoch ?: SiteCookieEpochScope.epochFor(accountId) ?: return true
        return runCatching { sessionStoreProvider().authEpoch(accountId) }.getOrNull() == epoch
    }

    private fun challengeFor(siteId: SiteId, target: HttpUrl): ChallengeSession? {
        if (!target.isHttps) return null
        val session = sessionStoreProvider().getChallengeSession(siteId)?.takeIf { it.isValid() } ?: return null
        val issuer = session.issuingOrigin?.toHttpUrlOrNull() ?: return null
        return session.takeIf {
            sameOrigin(issuer, target) && issuer.encodedPath == "/" && issuer.encodedQuery == null &&
                issuer.fragment == null && issuer.username.isEmpty() && issuer.password.isEmpty()
        }
    }

    private fun challengeCookieHeader(existing: String?, clearance: String?): String? {
        if (existing == null && clearance == null) return null
        return buildString {
            existing?.splitToSequence(';')?.forEach { segment ->
                val pair = segment.trim()
                if (pair.isNotEmpty() && !pair.substringBefore('=').trim().equals(ChallengeSession.COOKIE_NAME, true)) {
                    if (isNotEmpty()) append("; ")
                    append(pair)
                }
            }
            if (clearance != null) {
                if (isNotEmpty()) append("; ")
                append(ChallengeSession.COOKIE_NAME).append('=').append(clearance)
            }
        }.ifEmpty { null }
    }

    companion object {
        fun isCredentialHeader(name: String): Boolean = CREDENTIAL_HEADERS.any { it.equals(name, ignoreCase = true) }

        private val CREDENTIAL_HEADERS = listOf(
            "Authorization",
            "Cookie",
            "Proxy-Authorization",
            "X-Auth-Token",
            "X-Api-Key",
            "X-Access-Token",
            "X-Csrf-Token",
        )
    }
}
