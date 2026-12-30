package com.raven.app.core.network

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * Strictly site-partitioned [CookieJar] backed by encrypted [SiteSessionStore] (`SessionVault`).
 *
 * Security & protocol invariants:
 * 1. Cookies are partitioned strictly by [SiteDescriptor.matchesHost] **and** by
 *    [SiteId.accountId] (E-Hentai / ExHentai are one login, so they share exactly one bucket).
 *    Media CDNs (`mediaDomains`), API-only hosts (`apiHosts`), and update servers NEVER receive
 *    or store cookies.
 * 2. Host-only cookies are encoded explicitly as `h\u0001<host>\u0001<raw>` and domain cookies as
 *    `d\u0001<raw>` so host-only scoping never expands to subdomains across restarts.
 * 3. Always merges [com.raven.app.core.sitespi.AuthProvider.defaultCookies] (e.g., `nw=1` for
 *    E-Hentai / ExHentai) on matching registered site hosts.
 * 4. Only [SiteCookieEpochInterceptor]-scoped calls may read or write a matching account.
 *    [SiteSessionStore.storeSessionSnapshotIfEpoch] compares the dispatch epoch atomically with
 *    each write. Each redirect hop uses the same captured account and epoch.
 * 5. Cookie-jar writes never bump the epoch for a byte-identical snapshot. Renewal of an identical
 *    `Set-Cookie` (same name/value, new expiry) is detected and skipped entirely, so a routine
 *    session refresh never cancels authenticated requests that are already in flight.
 * 6. Cookies whose expiry has passed are tombstoned: they are never resurrected from the plain
 *    name/value summary, which carries no expiry information.
 *
 * The encrypted bucket read/write logic lives in [SiteCookiePersistence]; encoding in [SiteCookieCodec].
 */
class SiteCookieJar(
    sessionStore: SiteSessionStore,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : CookieJar {

    constructor(
        sessionStore: SiteSessionStore,
        siteRegistry: SiteRegistry,
        clockMs: () -> Long = System::currentTimeMillis,
    ) : this(
        sessionStore = sessionStore,
        siteRegistryProvider = { siteRegistry },
        clockMs = clockMs,
    )

    private val persistence = SiteCookiePersistence(sessionStore, siteRegistryProvider, clockMs)

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val plugin = resolveRegisteredSite(url.host) ?: return
        val dispatchEpoch = SiteCookieEpochScope.epochFor(plugin.id.accountId) ?: return
        persistence.save(plugin, cookies, dispatchEpoch, clockMs())
    }

    /** The native page transport supplies the same dispatch epoch as an OkHttp call. */
    fun loadForAccount(siteId: SiteId, url: HttpUrl, epoch: Long): List<Cookie> {
        val plugin = resolveRegisteredSite(url.host) ?: return emptyList()
        if (plugin.id != siteId || !url.isHttps || url.port != 443) return emptyList()
        return SiteCookieEpochScope.runScoped(SiteCookieEpochScope.Account(siteId.accountId, epoch)) {
            loadForRequest(url)
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val plugin = resolveRegisteredSite(url.host) ?: return emptyList()
        val dispatchEpoch = SiteCookieEpochScope.epochFor(plugin.id.accountId) ?: return emptyList()
        return persistence.load(plugin, dispatchEpoch, clockMs(), url)
    }

    /**
     * Atomically replaces all stored cookies for [siteId], rejecting any cookie outside the site's hosts.
     */
    fun replaceSiteCookies(siteId: SiteId, cookies: List<Cookie>) {
        val plugin = siteRegistryProvider().get(siteId)
            ?: throw IllegalArgumentException("Unknown siteId: ${siteId.value}")
        val descriptor = plugin.descriptor
        require(cookies.all { descriptor.matchesHost(it.domain) }) {
            "All cookies for ${siteId.value} must match registered site hosts"
        }
        persistence.replace(siteId, cookies)
    }

    /** Clears ONLY [siteId]'s credential bucket (EH/EX share one account bucket; others unaffected). */
    fun clearSite(siteId: SiteId) {
        // ExHentai shares E-Hentai's account bucket, so clearing either clears the shared session.
        val accountId = siteId.accountId
        persistence.clear(accountId)
        notifyAccountChanged(accountId)
    }

    /**
     * Called after a plugin-driven login/import/logout replaced [siteId]'s credentials outside this
     * jar, so account-derived caches (media URLs, HTTP response cache) can be dropped. Safe to call
     * with either EH or EX id.
     */
    fun notifyAccountChanged(siteId: SiteId) {
        onAccountChanged?.invoke(siteId.accountId)
    }

    /**
     * Invoked after a site's account bucket is cleared or replaced, so owners of account-derived
     * caches (e.g. [MediaRedirectCache]) can drop them. Never invoked while holding the bucket lock.
     */
    var onAccountChanged: ((SiteId) -> Unit)? = null

    private fun resolveRegisteredSite(host: String): SitePlugin? = siteRegistryProvider().findForHost(host)

    companion object {
        internal val JAR_SECRET_KEY: String = SiteCookieCodec.JAR_SECRET_KEY

        fun encodeCookie(cookie: Cookie): String = SiteCookieCodec.encodeCookie(cookie)

        fun decodeCookie(
            descriptor: SiteDescriptor,
            raw: String,
            acceptsHost: (String) -> Boolean = descriptor::matchesHost,
        ): Cookie? = SiteCookieCodec.decodeCookie(descriptor, raw, acceptsHost)
    }
}
