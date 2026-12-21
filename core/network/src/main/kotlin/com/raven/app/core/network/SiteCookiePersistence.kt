package com.raven.app.core.network

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.security.SessionVaultException
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import java.util.Locale
import okhttp3.Cookie
import okhttp3.HttpUrl

/**
 * Protocol-facing persistence policy for [SiteCookieJar]: validates, scopes, and reconciles cookies
 * around the lock-guarded [SiteCookieStore].
 */
internal class SiteCookiePersistence(
    sessionStore: SiteSessionStore,
    siteRegistryProvider: () -> SiteRegistry,
    clockMs: () -> Long,
) {
    private val store = SiteCookieStore(sessionStore, siteRegistryProvider, clockMs)

    fun save(
        plugin: SitePlugin,
        cookies: List<Cookie>,
        dispatchEpoch: Long,
        now: Long,
    ) {
        val descriptor = plugin.descriptor
        val accountId = plugin.id.accountId
        store.withLock {
            try {
                if (store.authEpoch(accountId) != dispatchEpoch) return@withLock
                val permitted = cookies.filter {
                    descriptor.matchesHost(it.domain) && !SiteCookieCodec.isChallengeClearance(descriptor, it.name)
                }
                if (permitted.isEmpty()) return@withLock
                val stored = store.loadCookies(plugin, now)
                val bucket = reconcileCookies(stored, permitted, descriptor, now)
                if (bucket == stored) return@withLock

                // Compare-and-write under the store's lock: a logout/login that bumped the epoch
                // after this request left rejects the write atomically and keeps the session cleared.
                store.persist(accountId, bucket, expectedEpoch = dispatchEpoch)
            } catch (error: SessionVaultException) {
                val category = (error.cause ?: error).javaClass.simpleName
                RavenLog.w("SiteCookieJar", "Unable to persist session cookies ($category)")
            }
        }
    }

    fun load(plugin: SitePlugin, dispatchEpoch: Long, now: Long, url: HttpUrl): List<Cookie> {
        val accountId = plugin.id.accountId
        val descriptor = plugin.descriptor

        val snapshot = store.withLock {
            val cookies = runCatching { store.loadCookies(plugin, now) }.getOrDefault(emptyList())
            if (store.authEpoch(accountId) != dispatchEpoch) {
                null
            } else {
                cookies to store.accountDescriptors(plugin)
            }
        }
        if (snapshot == null) return emptyList()
        val (stored, accountDescriptors) = snapshot
        val directMatches = stored.filter { cookie ->
            cookie.expiresAt > now &&
                !SiteCookieCodec.isChallengeClearance(descriptor, cookie.name) &&
                descriptor.matchesHost(cookie.domain) &&
                cookie.matches(url)
        }
        val defaultBareHost = descriptor.defaultHost.trim().lowercase(Locale.ROOT).removePrefix("www.")
        val aliasedMatches = if (defaultBareHost.isEmpty()) {
            emptyList()
        } else {
            stored.mapNotNull { cookie ->
                if (SiteCookieCodec.isChallengeClearance(descriptor, cookie.name)) return@mapNotNull null
                if (cookie.expiresAt <= now) return@mapNotNull null
                // Same-descriptor cookies (e.g. apex host-only vs www subdomain) keep strict matching.
                if (descriptor.matchesHost(cookie.domain)) return@mapNotNull null
                // Only synthesize host-matched copies for alias descriptors of the same account.
                if (accountDescriptors.none { it.matchesHost(cookie.domain) }) return@mapNotNull null
                runCatching {
                    Cookie.Builder()
                        .name(cookie.name)
                        .value(cookie.value)
                        .domain(defaultBareHost)
                        .path(cookie.path)
                        .expiresAt(cookie.expiresAt)
                        .apply {
                            if (cookie.secure) secure()
                            if (cookie.httpOnly) httpOnly()
                        }
                        .build()
                }.getOrNull()?.takeIf { it.matches(url) }
            }
        }
        val defaults = if (url.isHttps) plugin.authProvider.defaultCookies(url.host) else emptyMap()
        val filtered = selectCookies(directMatches, aliasedMatches, defaults.keys)
        if (defaults.isEmpty()) return filtered
        val injected = defaults.mapNotNull { (name, value) ->
            if (SiteCookieCodec.isChallengeClearance(descriptor, name)) return@mapNotNull null
            runCatching {
                Cookie.Builder()
                    .name(name)
                    .value(value)
                    .hostOnlyDomain(url.host)
                    .path("/")
                    .secure()
                    .build()
            }.getOrNull()
        }
        return filtered + injected
    }

    fun replace(siteId: SiteId, cookies: List<Cookie>) {
        store.withLock {
            store.persist(siteId.accountId, cookies, bumpEpoch = true)
        }
    }

    fun clear(accountId: SiteId) {
        store.withLock {
            store.clear(accountId)
        }
    }
}

/** Equality tokens are scoped to one call and never contain a cookie name or value. */
private fun MutableMap<String, Int>.token(key: String): Int = getOrPut(key) { size }

internal fun reconcileCookies(
    stored: List<Cookie>, permitted: List<Cookie>, descriptor: SiteDescriptor, now: Long,
): List<Cookie> {
    val rows = stored + permitted
    return RustParsers.request(606, {
        val names = HashMap<String, Int>()
        val domains = HashMap<String, Int>()
        val paths = HashMap<String, Int>()
        int(stored.size)
        int(rows.size)
        rows.forEach { cookie ->
            int(names.token(cookie.name))
            int(domains.token(cookie.domain.lowercase(Locale.ROOT)))
            int(paths.token(cookie.path))
            flag(descriptor.matchesHost(cookie.domain))
            flag(cookie.expiresAt <= now)
        }
    }) {
        var previous = -1
        indices(rows.size).map { index ->
            require(index > previous)
            previous = index
            rows[index].also { require(index < stored.size || it.expiresAt > now) }
        }
    } ?: stored.toMutableList().apply {
        permitted.forEach { cookie ->
            val live = cookie.expiresAt > now
            removeAll { existing ->
                SiteCookieCodec.sameCookieIdentity(existing, cookie) ||
                    (live && !descriptor.matchesHost(existing.domain) && existing.name == cookie.name)
            }
            if (live) add(cookie)
        }
    }
}

internal fun selectCookies(direct: List<Cookie>, aliases: List<Cookie>, defaults: Set<String>): List<Cookie> {
    if (aliases.isEmpty() && (direct.isEmpty() || defaults.isEmpty())) return direct
    val rows = direct + aliases
    return RustParsers.request(607, {
        val names = HashMap<String, Int>()
        int(defaults.size)
        defaults.forEach { int(names.token(it)) }
        int(rows.size)
        rows.forEachIndexed { index, cookie ->
            int(names.token(cookie.name))
            flag(index >= direct.size)
        }
    }) {
        var previous = -1
        indices(rows.size).map { index ->
            require(index > previous)
            previous = index
            rows[index].also { require(it.name !in defaults) }
        }
    } ?: run {
        val taken = direct.mapTo(defaults.toMutableSet()) { it.name }
        direct.filterNot { it.name in defaults } + aliases.filter { taken.add(it.name) }
    }
}
