package com.raven.app.core.security

import android.content.SharedPreferences

/**
 * Raw ciphertext key-value persistence backing [SessionVault].
 * Implementations ONLY ever receive Base64-encoded AES-256-GCM ciphertext values.
 *
 * Routine writes ([putString], [remove], [clear]) are best-effort and may be asynchronous.
 * Security-boundary mutations (logout / clear-all) call the `*Durably` variants, which must
 * return only after the change is durably persisted — a crash right after logout must not
 * resurrect the cleared credentials. Implementations whose backing store is synchronous may
 * simply inherit the default delegation.
 */
interface VaultStorage {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
    fun keysWithPrefix(prefix: String): Set<String>
    fun clear()

    /** Durable remove: returns after the deletion is committed to disk. */
    fun removeDurably(key: String) = remove(key)

    /** Durable clear: returns after the wipe is committed to disk. */
    fun clearDurably() = clear()
}

/**
 * Android [SharedPreferences]-backed [VaultStorage].
 *
 * `commitWrites = true` makes every write durable (PIN lockout state must survive a force-stop).
 * Otherwise routine writes use `apply()` for throughput while [removeDurably] / [clearDurably]
 * still force `commit()` on the logout / clear-all path.
 */
class SharedPreferencesVaultStorage(
    private val prefs: SharedPreferences,
    private val commitWrites: Boolean = false,
) : VaultStorage {
    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        persist(prefs.edit().putString(key, value))
    }

    override fun remove(key: String) {
        persist(prefs.edit().remove(key))
    }

    override fun removeDurably(key: String) {
        persist(prefs.edit().remove(key), durable = true)
    }

    override fun keysWithPrefix(prefix: String): Set<String> =
        prefs.all.keys.filterTo(LinkedHashSet()) { it.startsWith(prefix) }

    override fun clear() {
        persist(prefs.edit().clear())
    }

    override fun clearDurably() {
        persist(prefs.edit().clear(), durable = true)
    }

    private fun persist(editor: SharedPreferences.Editor, durable: Boolean = false) {
        if (commitWrites || durable) {
            check(editor.commit()) { "Failed to persist encrypted preferences" }
        } else {
            editor.apply()
        }
    }
}

/**
 * Pure-JVM in-memory [VaultStorage] storing raw encrypted blobs for deterministic unit testing.
 */
class InMemoryVaultStorage : VaultStorage {
    private val lock = Any()
    private val entries = LinkedHashMap<String, String>()

    override fun getString(key: String): String? = synchronized(lock) { entries[key] }

    override fun putString(key: String, value: String) {
        synchronized(lock) { entries[key] = value }
    }

    override fun remove(key: String) {
        synchronized(lock) { entries.remove(key) }
    }

    override fun keysWithPrefix(prefix: String): Set<String> = synchronized(lock) {
        entries.keys.filterTo(LinkedHashSet()) { it.startsWith(prefix) }
    }

    override fun clear() {
        synchronized(lock) { entries.clear() }
    }

    fun snapshotRawEntries(): Map<String, String> = synchronized(lock) { entries.toMap() }
}
