package com.raven.app.core.security

import android.content.SharedPreferences
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies that security-boundary writes (logout / clear-all) commit while routine writes apply. */
class SessionVaultDurableWriteTest {

    @Test
    fun `routine shared-preferences writes use apply but durable removal and clear use commit`() {
        val prefs = RecordingSharedPreferences()
        val storage = SharedPreferencesVaultStorage(prefs)

        storage.putString("vault:v1:r34v", "ciphertext")
        assertEquals(1, prefs.applyCount)
        assertEquals(0, prefs.commitCount)

        storage.removeDurably("vault:v1:r34v")
        assertEquals(1, prefs.applyCount)
        assertEquals(1, prefs.commitCount)
        assertNull(prefs.getString("vault:v1:r34v", null))

        storage.clearDurably()
        assertEquals(1, prefs.applyCount)
        assertEquals(2, prefs.commitCount)
    }

    @Test
    fun `commitWrites forces commit for every write`() {
        val prefs = RecordingSharedPreferences()
        val storage = SharedPreferencesVaultStorage(prefs, commitWrites = true)

        storage.putString("k", "v")
        storage.remove("k")
        storage.clear()

        assertEquals(0, prefs.applyCount)
        assertEquals(3, prefs.commitCount)
    }

    @Test
    fun `clearSite performs a durable remove while cookie refresh stays best-effort`() {
        val backing = InMemoryVaultStorage()
        val storage = TrackingStorage(backing)
        val vault = SessionVault(SoftwareAesGcmVaultCipher(), storage)

        vault.saveCookies(SiteId.R34V, mapOf("PHPSESSID" to "secret"))
        assertEquals(0, storage.durableRemoves)
        assertTrue(backing.snapshotRawEntries().isNotEmpty())

        vault.clearSite(SiteId.R34V)
        assertTrue("logout must commit the delete", storage.durableRemoves >= 1)
        assertTrue(vault.getCookies(SiteId.R34V).isEmpty())
    }

    @Test
    fun `clearAll performs a durable clear`() {
        val backing = InMemoryVaultStorage()
        val storage = TrackingStorage(backing)
        val vault = SessionVault(SoftwareAesGcmVaultCipher(), storage)

        vault.saveCookies(SiteId.IWARA, mapOf("sid" to "secret"))
        vault.clearAll()

        assertEquals(1, storage.durableClears)
        assertTrue(backing.snapshotRawEntries().isEmpty())
        assertFalse(vault.hasAnySession(SiteId.IWARA))
    }

    private class TrackingStorage(private val delegate: VaultStorage) : VaultStorage by delegate {
        var durableRemoves = 0
        var durableClears = 0

        override fun removeDurably(key: String) {
            durableRemoves += 1
            delegate.removeDurably(key)
        }

        override fun clearDurably() {
            durableClears += 1
            delegate.clearDurably()
        }
    }

    private class RecordingSharedPreferences : SharedPreferences {
        private val values = LinkedHashMap<String, Any?>()
        var applyCount = 0
        var commitCount = 0

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)
        override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            values[key] as? MutableSet<String> ?: defValues

        override fun getInt(key: String, defValue: Int): Int = defValue
        override fun getLong(key: String, defValue: Long): Long = defValue
        override fun getFloat(key: String, defValue: Float): Float = defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = defValue
        override fun contains(key: String): Boolean = values.containsKey(key)
        override fun edit(): SharedPreferences.Editor = RecordingEditor()
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        private inner class RecordingEditor : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = LinkedHashSet<String>()
            private var clearRequested = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor =
                applyChange(key, value)

            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor =
                applyChange(key, values)

            override fun putInt(key: String, value: Int): SharedPreferences.Editor = applyChange(key, value)
            override fun putLong(key: String, value: Long): SharedPreferences.Editor = applyChange(key, value)
            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = applyChange(key, value)
            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = applyChange(key, value)

            override fun remove(key: String): SharedPreferences.Editor {
                removals.add(key)
                return this
            }

            override fun clear(): SharedPreferences.Editor {
                clearRequested = true
                return this
            }

            override fun commit(): Boolean {
                commitCount += 1
                applyInternal()
                return true
            }

            override fun apply() {
                applyCount += 1
                applyInternal()
            }

            private fun applyChange(key: String, value: Any?): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            private fun applyInternal() {
                if (clearRequested) values.clear()
                removals.forEach { values.remove(it) }
                pending.forEach { (key, value) -> values[key] = value }
            }
        }
    }
}
