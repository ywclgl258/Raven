package com.raven.app.core.security

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteLoginResult
import kotlinx.coroutines.flow.StateFlow

/**
 * Credential half of [SessionVault]: cookies, Bearer tokens, usernames, secrets, snapshot writes,
 * logout/clear-all and the shared auth-epoch monitor. [SessionVault] delegates to this class so the
 * public vault surface and the storage internals stay independently readable.
 */
internal class SessionCredentialStore(
    storage: VaultStorage,
    seal: (plaintext: String, associatedData: String) -> String,
    open: (sealed: String, associatedData: String) -> String,
    private val lock: Any,
) {
    private val expiredEpochs = mutableMapOf<SiteId, Long>()
    private val epochs = SessionVaultEpochs(lock)
    private val records = SessionVaultRecords(storage, seal, open)

    fun epoch(siteId: SiteId): Long = epochs.epoch(siteId)

    fun epochFlow(siteId: SiteId): StateFlow<Long> = epochs.flow(siteId)

    fun addListener(listener: (SiteId) -> Unit) = epochs.addListener(listener)

    fun getCookies(siteId: SiteId): Map<String, String> = synchronized(lock) {
        records.read(siteId).cookies.toMap()
    }

    fun saveCookies(siteId: SiteId, cookies: Map<String, String>) {
        if (cookies.isEmpty()) return
        val key = siteId.accountId
        epochs.mutate {
            val current = records.read(key)
            val merged = LinkedHashMap(current.cookies)
            var changed = false
            for ((name, value) in cookies) {
                if (merged.put(name, value) != value) changed = true
            }
            // Renewal of an unchanged Set-Cookie is NOT an auth mutation: keeping the epoch stable
            // is what lets in-flight authenticated requests survive routine session refresh.
            if (!changed) return@mutate
            records.write(key, current.copy(cookies = merged))
            epochs.bumpLocked(key)
        }
    }

    fun removeCookies(siteId: SiteId, names: Set<String>) {
        if (names.isEmpty()) return
        val key = siteId.accountId
        epochs.mutate {
            val current = records.read(key)
            val remaining = LinkedHashMap(current.cookies)
            var removedAny = false
            for (name in names) {
                if (remaining.remove(name) != null) removedAny = true
            }
            if (removedAny) {
                records.write(key, current.copy(cookies = remaining))
                epochs.bumpLocked(key)
            }
        }
    }

    fun replaceCookies(siteId: SiteId, cookies: Map<String, String>) {
        val key = siteId.accountId
        epochs.mutate {
            val current = records.read(key)
            if (current.cookies == cookies) return@mutate
            records.write(key, current.copy(cookies = LinkedHashMap(cookies)))
            epochs.bumpLocked(key)
        }
    }

    /** A failed or stale worker must leave the previous encrypted account intact. */
    fun commitSiteLogin(siteId: SiteId, expected: Long, result: SiteLoginResult): Boolean {
        val owner = siteId.accountId
        require(result.cookies.isNotEmpty() || !result.bearerToken.isNullOrBlank())
        return epochs.mutate {
            if (epochs.epoch(owner) != expected) return@mutate false
            records.write(owner, SiteVaultRecord(
                username = result.username,
                bearerToken = result.bearerToken,
                cookies = result.cookies.toMap(),
                secrets = result.secrets.toMap(),
            ))
            epochs.bumpLocked(owner)
            true
        }
    }

    fun getBearerToken(siteId: SiteId): String? = synchronized(lock) {
        records.read(siteId).bearerToken
    }

    fun saveBearerToken(siteId: SiteId, token: String, username: String?) {
        val key = siteId.accountId
        epochs.mutate {
            val current = records.read(key)
            val updated = current.copy(
                bearerToken = token,
                username = username ?: current.username,
            )
            records.write(key, updated)
            epochs.bumpLocked(key)
        }
    }

    fun getUsername(siteId: SiteId): String? = synchronized(lock) {
        records.read(siteId).username
    }

    fun saveUsername(siteId: SiteId, username: String?) {
        val key = siteId.accountId
        synchronized(lock) {
            val current = records.read(key)
            val normalized = username?.takeIf { it.isNotEmpty() }
            if (current.username == normalized) return
            records.write(key, current.copy(username = normalized))
            // Username is descriptive only (never a credential), so it must not cancel in-flight requests.
        }
    }

    fun getSecret(siteId: SiteId, key: String): String? = synchronized(lock) {
        records.read(siteId).secrets[key]
    }

    fun saveSecret(siteId: SiteId, key: String, value: String?) {
        val accountKey = siteId.accountId
        epochs.mutate {
            val current = records.read(accountKey)
            val nextSecrets = LinkedHashMap(current.secrets)
            val changed = if (value == null) {
                nextSecrets.remove(key) != null
            } else {
                nextSecrets[key] = value
                true
            }
            if (changed) {
                records.write(accountKey, current.copy(secrets = nextSecrets))
                epochs.bumpLocked(accountKey)
            }
        }
    }

    /**
     * Compare-and-write under the SAME [lock] that guards [clearSite] / [saveBearerToken]:
     * the epoch check and the sealed write cannot be split by a concurrent logout.
     */
    fun storeSessionSnapshotIfEpoch(
        siteId: SiteId,
        expectedEpoch: Long,
        cookies: Map<String, String>,
        secrets: Map<String, String?>,
        bumpEpoch: Boolean,
    ): Boolean {
        val key = siteId.accountId
        return epochs.mutate {
            if (epochs.epoch(key) != expectedEpoch) return@mutate false
            writeSnapshotLocked(key, cookies, secrets, bumpEpoch)
            true
        }
    }

    fun storeSessionSnapshot(
        siteId: SiteId,
        cookies: Map<String, String>,
        secrets: Map<String, String?>,
        bumpEpoch: Boolean,
    ) {
        val key = siteId.accountId
        epochs.mutate { writeSnapshotLocked(key, cookies, secrets, bumpEpoch) }
    }

    /** Requires [lock] held by the caller. */
    private fun writeSnapshotLocked(
        key: SiteId,
        cookies: Map<String, String>,
        secrets: Map<String, String?>,
        bumpEpoch: Boolean,
    ) {
        val current = records.read(key)
        val nextCookies = LinkedHashMap(cookies)
        val nextSecrets = LinkedHashMap(current.secrets)
        for ((secretKey, value) in secrets) {
            if (value == null) nextSecrets.remove(secretKey) else nextSecrets[secretKey] = value
        }
        val updated = current.copy(cookies = nextCookies, secrets = nextSecrets)
        if (updated == current) return
        records.write(key, updated)
        if (bumpEpoch) epochs.bumpLocked(key)
    }

    /**
     * Logout / clear-site. Uses durable storage writes so a process kill immediately after logout
     * cannot leave resurrectable ciphertext behind (routine cookie refresh keeps using `apply()`).
     */
    fun clearSite(siteId: SiteId, expectedEpoch: Long? = null, expired: Boolean = false): Boolean = epochs.mutate {
        val key = siteId.accountId
        if (expectedEpoch != null && epochs.epoch(key) != expectedEpoch) return@mutate false
        records.removeAllDurably(key)
        if (expired) expiredEpochs[key] = epochs.epoch(key) + 1 else expiredEpochs.remove(key)
        epochs.bumpLocked(key)
        true
    }

    fun sessionExpired(siteId: SiteId): Boolean = synchronized(lock) {
        expiredEpochs[siteId.accountId] == epochs.epoch(siteId)
    }

    fun hasAnySession(siteId: SiteId): Boolean = synchronized(lock) { records.hasAny(siteId) }

    /** Logout-all. Wipes the backing store durably before notifying every account listener. */
    fun clearAll(storage: VaultStorage) {
        epochs.mutate {
            val sitesToBump = LinkedHashSet<SiteId>()
            sitesToBump.addAll(records.cachedAccountIds())
            sitesToBump.addAll(epochs.knownAccountIds())
            sitesToBump.addAll(records.storageAccountIds(SessionVault.KEY_PREFIX))
            records.evict()
            storage.clearDurably()
            for (siteId in sitesToBump) {
                epochs.bumpLocked(siteId)
            }
        }
    }

    fun evictRecords() = records.evict()
}
