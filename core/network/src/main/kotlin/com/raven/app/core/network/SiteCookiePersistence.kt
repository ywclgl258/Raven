package com.raven.app.core.network

import com.raven.app.core.common.log.RavenLog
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
                val bucket = store.loadCookies(plugin, now).toMutableList()
                var mutated = false
                for (cookie in cookies) {
                    if (!descriptor.matchesHost(cookie.domain) || SiteCookieCodec.isChallengeClearance(descriptor, cookie.name)) continue
                    if (cookie.expiresAt <= now) {
                        // Explicit deletion still has to be applied to the persisted bucket.
                        if (bucket.removeAll { existing -> SiteCookieCodec.sameCookieIdentity(existing, cookie) }) mutated = true
                        continue
                    }
                    bucket.removeAll { existing ->
                        SiteCookieCodec.sameCookieIdentity(existing, cookie) ||
                            (!descriptor.matchesHost(existing.domain) && existing.name == cookie.name)
                    }
                    bucket.add(cookie)
                    mutated = true
                }
                if (!mutated) return@withLock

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
        val directNames = directMatches.mapTo(HashSet()) { it.name }
        val defaultBareHost = descriptor.defaultHost.trim().lowercase(Locale.ROOT).removePrefix("www.")
        val aliasedMatches = if (defaultBareHost.isEmpty()) {
            emptyList()
        } else {
            val seenAliasNames = HashSet<String>()
            stored.mapNotNull { cookie ->
                if (SiteCookieCodec.isChallengeClearance(descriptor, cookie.name)) return@mapNotNull null
                if (cookie.expiresAt <= now) return@mapNotNull null
                if (cookie.name in directNames || cookie.name in seenAliasNames) return@mapNotNull null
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
                }.getOrNull()?.takeIf { it.matches(url) }?.also { seenAliasNames.add(cookie.name) }
            }
        }
        val effectiveStored = directMatches + aliasedMatches

        if (!url.isHttps) return effectiveStored
        val defaults = plugin.authProvider.defaultCookies(url.host)
        if (defaults.isEmpty()) {
            return effectiveStored
        }
        val filtered = effectiveStored.filterNot { it.name in defaults.keys }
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
