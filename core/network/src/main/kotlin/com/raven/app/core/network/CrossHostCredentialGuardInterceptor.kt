package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/** Confines credentials and image referers to their allowed destinations on each network hop. */
internal class CrossHostCredentialGuardInterceptor(
    private val siteRegistryProvider: () -> SiteRegistry,
    private val sessionStoreProvider: () -> SiteSessionStore,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response =
        chain.proceed(chain.request().withHopCredentials(chain.call().request(), siteRegistryProvider, sessionStoreProvider))

    companion object {
        fun isCredentialHeader(name: String): Boolean = CREDENTIAL_HEADERS.any { it.equals(name, ignoreCase = true) }

        fun stripCredentials(builder: Request.Builder) {
            CREDENTIAL_HEADERS.forEach(builder::removeHeader)
        }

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

private data class HopCredentials(val allow: Boolean, val cleanClearance: Boolean, val lookupClearance: Boolean)

/** OkHttp has already loaded its jar when the network interceptor runs. The native path loads it here. */
internal fun Request.withHopCredentials(
    original: Request,
    registryProvider: (() -> SiteRegistry)?,
    sessions: (() -> SiteSessionStore)?,
    jar: CookieJar = CookieJar.NO_COOKIES,
): Request {
    val tag = original.tag(SiteRequestTag::class.java)
    val siteId = tag?.siteId
    val policy = tag?.siteRequest
    val registry = siteId?.let { registryProvider?.invoke() }
    val descriptor = siteId?.let { registry?.get(it)?.descriptor }
    val destination = descriptor?.matchesRequestHost(url.host) == true
    val isolated = policy?.sessionScope == RequestSessionScope.ISOLATED
    val expected = if (siteId != null && !isolated) {
        policy?.authEpoch ?: SiteCookieEpochScope.epochFor(siteId.accountId)
    } else null
    val plan = checkNotNull(RustParsers.request(657, {
        text("HOP")
        flag(siteId != null)
        flag(sameOrigin(url, original.url))
        flag(descriptor?.matchesRequestHost(original.url.host) == true)
        flag(destination)
        flag(!destination && siteId != null && registry?.findForHost(url.host)?.id?.accountId == siteId.accountId)
        flag(isolated)
        flag(expected == null || SiteCookieEpochScope.readEpoch(sessions, requireNotNull(siteId).accountId) == expected)
        flag(descriptor?.hasCapability(SiteCapability.CHALLENGE_VERIFICATION) == true)
        flag(policy?.kind == SiteRequestKind.PROBE)
        flag(descriptor?.matchesMediaHost(url.host) == true)
        flag(url.isHttps)
    }) { HopCredentials(flag(), flag(), flag()) }) { "Rust credential policy unavailable" }

    val builder = newBuilder()
    if (!plan.allow) CrossHostCredentialGuardInterceptor.stripCredentials(builder)
    if (policy?.kind == SiteRequestKind.IMAGE) {
        header("Referer")?.let { builder.replaceOrRemoveHeader("Referer", imageRefererForTarget(it, url)) }
    }
    val clearance = if (plan.lookupClearance) {
        sessions?.invoke()?.challengeFor(requireNotNull(siteId), url)
    } else null
    if (clearance != null) applyChallengeHeaders(builder, clearance)
    val explicit = if (plan.allow) headers("Cookie") else emptyList()
    val stored = if (plan.allow && explicit.isEmpty() && jar !== CookieJar.NO_COOKIES) {
        jar.loadForRequest(url).takeIf { it.isNotEmpty() }?.joinToString("; ") { "${it.name}=${it.value}" }
    } else null
    if (plan.cleanClearance) {
        val current = explicit.takeIf { it.isNotEmpty() }?.joinToString("; ") ?: stored
        builder.replaceOrRemoveHeader("Cookie", challengeCookieHeader(current, clearance?.clearanceCookie))
    } else if (stored != null) {
        builder.header("Cookie", stored)
    }
    return builder.build()
}

private fun Request.Builder.replaceOrRemoveHeader(name: String, value: String?) =
    if (value == null) removeHeader(name) else header(name, value)

private fun SiteSessionStore.challengeFor(siteId: SiteId, target: HttpUrl): ChallengeSession? {
    val session = getChallengeSession(siteId)?.takeIf { it.isValid() } ?: return null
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
