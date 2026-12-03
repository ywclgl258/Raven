package com.raven.app.core.network

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import okhttp3.CookieJar
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/** Pairs each synchronous OkHttp cookie callback with its call's account and dispatch epoch. */
internal object SiteCookieEpochScope {
    data class Account(val id: SiteId, val epoch: Long)

    private val current = ThreadLocal<Account>()

    fun <T> runScoped(account: Account?, block: () -> T): T {
        val previous = current.get()
        if (account == null) current.remove() else current.set(account)
        try {
            return block()
        } finally {
            if (previous == null) current.remove() else current.set(previous)
        }
    }

    fun epochFor(accountId: SiteId): Long? = current.get()?.takeIf { it.id == accountId }?.epoch
}

/**
 * Application interceptor that captures the account auth epoch **before** the request leaves and
 * exposes it to [SiteCookieJar] for the response-write compare-and-swap.
 *
 * Deliberately an application interceptor: it wraps the whole call including redirects and OkHttp's
 * `BridgeInterceptor` (which performs both cookie-jar callbacks), so one scope covers every hop and
 * is torn down in `finally` even when the call is cancelled or throws.
 */
internal class SiteCookieEpochInterceptor(
    private val sessionStoreProvider: () -> SiteSessionStore,
    private val siteRegistryProvider: () -> SiteRegistry,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val scope = if (chain.cookieJar is SiteCookieJar) accountFor(request) else null
        val scopedChain = if (scope == null && chain.cookieJar is SiteCookieJar) {
            chain.withCookieJar(CookieJar.NO_COOKIES)
        } else {
            chain
        }
        return SiteCookieEpochScope.runScoped(scope) { scopedChain.proceed(request) }
    }

    private fun accountFor(request: Request): SiteCookieEpochScope.Account? {
        val tag = request.tag(SiteRequestTag::class.java) ?: return null
        val siteRequest = tag.siteRequest
        if (siteRequest?.sessionScope == RequestSessionScope.ISOLATED ||
            siteRequest?.allowCookies == false || siteRequest?.kind == SiteRequestKind.PROBE
        ) return null

        val siteId = tag.siteId ?: return null
        val plugin = siteRegistryProvider().get(siteId) ?: return null
        if (!plugin.descriptor.matchesRequestHost(request.url.host)) return null
        val accountId = siteId.accountId
        val epoch = siteRequest?.authEpoch
            ?: runCatching { sessionStoreProvider().authEpoch(accountId) }.getOrNull()
            ?: return null
        return SiteCookieEpochScope.Account(accountId, epoch)
    }
}
