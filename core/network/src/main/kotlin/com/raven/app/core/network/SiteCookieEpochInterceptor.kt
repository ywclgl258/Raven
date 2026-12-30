package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CancellationException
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

    fun capture(
        request: Request,
        registry: (() -> SiteRegistry)?,
        sessions: (() -> SiteSessionStore)?,
    ): Account? {
        val tag = request.tag(SiteRequestTag::class.java) ?: return null
        val site = tag.siteId ?: return null
        val policy = tag.siteRequest
        val capture = checkNotNull(RustParsers.request(657, {
            text("SCOPE")
            flag(policy?.sessionScope == RequestSessionScope.ISOLATED)
            flag(policy?.allowCookies != false)
            flag(policy?.kind == SiteRequestKind.PROBE)
            flag(registry?.invoke()?.get(site)?.descriptor?.matchesRequestHost(request.url.host) == true)
        }) { flag() }) { "Rust cookie scope unavailable" }
        if (!capture) return null
        val epoch = policy?.authEpoch ?: readEpoch(sessions, site.accountId) ?: return null
        return Account(site.accountId, epoch)
    }

    fun readEpoch(sessions: (() -> SiteSessionStore)?, account: SiteId): Long? = try {
        sessions?.invoke()?.authEpoch(account)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        RavenLog.w("SiteCookie", "Cannot read account epoch (${failure.javaClass.simpleName})")
        null
    }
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
        val scope = if (chain.cookieJar is SiteCookieJar) {
            SiteCookieEpochScope.capture(request, siteRegistryProvider, sessionStoreProvider)
        } else null
        val scopedChain = if (scope == null && chain.cookieJar is SiteCookieJar) {
            chain.withCookieJar(CookieJar.NO_COOKIES)
        } else {
            chain
        }
        return SiteCookieEpochScope.runScoped(scope) { scopedChain.proceed(request) }
    }
}
