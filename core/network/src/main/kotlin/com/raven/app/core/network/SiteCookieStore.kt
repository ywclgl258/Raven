package com.raven.app.core.network

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import java.util.Locale
import okhttp3.Cookie

/**
 * Lock-guarded encrypted cookie bucket for [SiteCookieJar].
 *
 * Owns the reconciliation cache and the rich-jar <-> plain-summary merge so writes never bump the
 * session epoch for a byte-identical snapshot and expired entries stay tombstoned.
 */
internal class SiteCookieStore(
    private val sessionStore: SiteSessionStore,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val clockMs: () -> Long,
) {
    private val lock = Any()

    /** accountId -> epoch for which the rich jar blob and plain summary were last reconciled. */
    private val lastSyncedEpoch = HashMap<SiteId, Long>()

    fun <T> withLock(block: () -> T): T = synchronized(lock, block)

    fun authEpoch(accountId: SiteId): Long = sessionStore.authEpoch(accountId)

    fun clear(accountId: SiteId) {
        lastSyncedEpoch.remove(accountId)
        sessionStore.clearSite(accountId)
    }

    /**
     * Descriptors whose cookies may legitimately live in [plugin]'s account bucket. For aliased
     * accounts (E-Hentai / ExHentai) this includes every registered host of that account, so a
     * cookie set on one hostname stays usable on the other; unrelated sites are never included.
     */
    fun accountDescriptors(plugin: SitePlugin): List<SiteDescriptor> {
        val accountId = plugin.id.accountId
        val registry = runCatching { siteRegistryProvider() }.getOrNull() ?: return listOf(plugin.descriptor)
        val aliases = registry.allPlugins()
            .filter { it.id.accountId == accountId }
            .map { it.descriptor }
        return aliases.ifEmpty { listOf(plugin.descriptor) }
    }

    fun loadCookies(plugin: SitePlugin, now: Long): List<Cookie> {
        // Session state is stored per account identity, so E-Hentai/ExHentai share one bucket.
        val accountId = plugin.id.accountId
        val descriptor = plugin.descriptor
        val accountDescriptors = accountDescriptors(plugin)
        val acceptsHost: (String) -> Boolean = { host ->
            accountDescriptors.any { it.matchesHost(host) }
        }
        val encodedBlob = sessionStore.getSecret(accountId, SiteCookieCodec.JAR_SECRET_KEY)
        val plainMap = sessionStore.getCookies(accountId)

        val jarCookies = encodedBlob
            ?.lineSequence()
            ?.filter { it.isNotBlank() }
            ?.mapNotNull { SiteCookieCodec.decodeCookie(descriptor, it, acceptsHost) }
            ?.toList()
            .orEmpty()

        // Expired jar entries whose summary still carries the exact same stale value are tombstones:
        // the summary has no expiry, so rebuilding from it would resurrect a dead session cookie.
        val resurrectedNames = jarCookies
            .filter { it.expiresAt <= now }
            .mapNotNull { cookie -> cookie.name.takeIf { plainMap[cookie.name] == cookie.value } }
            .toHashSet()

        val syncedEpoch = lastSyncedEpoch[accountId]
        val currentEpoch = sessionStore.authEpoch(accountId)
        val activeJarCookies = jarCookies.filter { it.expiresAt > now }
        if (syncedEpoch != null && syncedEpoch == currentEpoch && activeJarCookies.isNotEmpty()) {
            return activeJarCookies
        }

        // Reconcile rich jar entries with any direct plain cookie mutations (e.g. WebView/manual import)
        val result = mutableListOf<Cookie>()
        val matchedPlainNames = HashSet<String>()
        for (jarCookie in activeJarCookies) {
            val plainValue = plainMap[jarCookie.name]
            if (plainValue == null) {
                // Cookie was removed externally via removeCookies / replaceCookies / clearSite
                continue
            }
            if (plainValue == jarCookie.value) {
                result.add(jarCookie)
                matchedPlainNames.add(jarCookie.name)
            }
        }

        val defaultBareHost = descriptor.defaultHost.trim().lowercase(Locale.ROOT).removePrefix("www.")
        for ((name, rawVal) in plainMap) {
            if (name in matchedPlainNames) continue
            if (name in resurrectedNames) continue
            if (SiteCookieCodec.looksEncoded(rawVal)) {
                SiteCookieCodec.decodeCookie(descriptor, rawVal, acceptsHost)?.takeIf { it.expiresAt > now }?.let(result::add)
            } else if (name.isNotBlank() && defaultBareHost.isNotEmpty()) {
                runCatching {
                    Cookie.Builder()
                        .name(name)
                        .value(rawVal)
                        .domain(defaultBareHost)
                        .path("/")
                        .secure()
                        .build()
                }.getOrNull()?.let(result::add)
            }
        }
        return result
    }

    fun persist(
        accountId: SiteId,
        cookies: List<Cookie>,
        bumpEpoch: Boolean = false,
        expectedEpoch: Long? = null,
    ) {
        val active = cookies.filter { it.expiresAt > clockMs() }
        val encodedLines = active.joinToString("\n") { SiteCookieCodec.encodeCookie(it) }
        val plainSummary = LinkedHashMap<String, String>(active.size)
        for (cookie in active) {
            plainSummary[cookie.name] = cookie.value
        }

        // Identical renewal (same names/values, refreshed expiry only) is a no-op snapshot:
        // skip the write entirely so nothing observes a session change it did not cause.
        val previousBlob = sessionStore.getSecret(accountId, SiteCookieCodec.JAR_SECRET_KEY)
        val previousSummary = sessionStore.getCookies(accountId)
        if (previousBlob == encodedLines && previousSummary == plainSummary) {
            lastSyncedEpoch[accountId] = expectedEpoch ?: sessionStore.authEpoch(accountId)
            return
        }

        val secrets = if (active.isEmpty()) {
            mapOf(SiteCookieCodec.JAR_SECRET_KEY to null)
        } else {
            mapOf(SiteCookieCodec.JAR_SECRET_KEY to encodedLines)
        }
        val written = if (expectedEpoch == null) {
            sessionStore.storeSessionSnapshot(
                siteId = accountId,
                cookies = if (active.isEmpty()) emptyMap() else plainSummary,
                secrets = secrets,
                bumpEpoch = bumpEpoch,
            )
            true
        } else {
            // Response-write path: compare against the epoch captured at dispatch, atomically with
            // the write, so a logout that already happened can never be undone by a late Set-Cookie.
            sessionStore.storeSessionSnapshotIfEpoch(
                siteId = accountId,
                expectedEpoch = expectedEpoch,
                cookies = if (active.isEmpty()) emptyMap() else plainSummary,
                secrets = secrets,
                bumpEpoch = bumpEpoch,
            )
        }
        if (!written) {
            // Session moved on while this response was in flight: keep the reconciliation cache
            // stale so the next read re-derives from the (cleared) store instead of this attempt.
            lastSyncedEpoch.remove(accountId)
            return
        }
        lastSyncedEpoch[accountId] = expectedEpoch ?: sessionStore.authEpoch(accountId)
    }
}
