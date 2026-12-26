package com.raven.app.core.security

import com.raven.app.core.model.SiteId
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Encrypted, per-account credential record (cookies, Bearer token, username, secrets). */
@Serializable
internal data class SiteVaultRecord(
    val cookies: Map<String, String> = emptyMap(),
    val bearerToken: String? = null,
    val username: String? = null,
    val secrets: Map<String, String> = emptyMap(),
) {
    val isEmpty: Boolean
        get() = cookies.isEmpty() && bearerToken == null && username == null && secrets.isEmpty()
}

/**
 * Sealed-record cache and codec for [SessionVault]. Callers MUST hold the vault's shared monitor;
 * [SessionVault] and [ChallengeSessionStore] intentionally share one reentrant lock.
 */
internal class SessionVaultRecords(
    private val storage: VaultStorage,
    private val seal: (plaintext: String, associatedData: String) -> String,
    private val open: (sealed: String, associatedData: String) -> String,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }
    private val cache = HashMap<SiteId, SiteVaultRecord>()
    private val emptyAccounts = HashSet<SiteId>()

    fun read(siteId: SiteId): SiteVaultRecord {
        val accountId = siteId.accountId
        cache[accountId]?.let { return it }
        if (accountId in emptyAccounts) return SiteVaultRecord()
        // Legacy migration: older builds keyed ExHentai under its own id (and sealed it with that
        // id's AAD) while EH/EX share one login. Probe every hostname id of the account, decrypting
        // with the AAD each record was written under.
        for (keyOwner in accountId.accountStorageOwners()) {
            val encoded = storage.getString(VaultKeys.storageKey(keyOwner)) ?: continue
            val plaintext = open(encoded, VaultKeys.aadFor(keyOwner))
            val decoded = try {
                json.decodeFromString<SiteVaultRecord>(plaintext)
            } catch (e: Exception) {
                throw SessionVaultException("Corrupted vault record for site '${accountId.value}'", e)
            }
            emptyAccounts.remove(accountId)
            cache[accountId] = decoded
            return decoded
        }
        emptyAccounts.add(accountId)
        return SiteVaultRecord()
    }

    fun write(siteId: SiteId, record: SiteVaultRecord) {
        val accountId = siteId.accountId
        if (record.isEmpty) {
            cache.remove(accountId)
            removeAll(accountId)
            emptyAccounts.add(accountId)
            return
        }
        val payload = json.encodeToString(record)
        val sealed = seal(payload, VaultKeys.aadFor(accountId))
        storage.putString(VaultKeys.storageKey(accountId), sealed)
        emptyAccounts.remove(accountId)
        cache[accountId] = record
        // Drop legacy per-host duplicates (sealed under their own AAD) so a later clearance cannot
        // leave a stale record behind that a future read would resurrect.
        for (owner in accountId.accountStorageOwners()) {
            if (owner != accountId) storage.remove(VaultKeys.storageKey(owner))
        }
    }

    /** Durable removal used by logout/clear-site: the wipe must survive an immediate process kill. */
    fun removeAllDurably(siteId: SiteId) {
        val accountId = siteId.accountId
        cache.remove(accountId)
        for (owner in accountId.accountStorageOwners()) {
            storage.removeDurably(VaultKeys.storageKey(owner))
        }
        emptyAccounts.add(accountId)
    }

    private fun removeAll(accountId: SiteId) {
        for (owner in accountId.accountStorageOwners()) {
            storage.remove(VaultKeys.storageKey(owner))
        }
    }

    fun evict() {
        cache.clear()
        emptyAccounts.clear()
    }

    fun hasAny(siteId: SiteId): Boolean = !read(siteId).isEmpty

    fun cachedAccountIds(): Set<SiteId> = cache.keys.toSet()

    fun storageAccountIds(prefix: String): Set<SiteId> = buildSet {
        for (key in storage.keysWithPrefix(prefix)) {
            val rawId = key.removePrefix(prefix)
            if (rawId.isNotBlank()) add(SiteId.of(rawId).accountId)
        }
    }
}
