package com.raven.app.core.security

import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SessionVaultMigrationTest {
    private val storage = InMemoryVaultStorage()
    private val cipher = SoftwareAesGcmVaultCipher()
    private val vault = SessionVault(cipher, storage)
    private val canonical = SiteId.EHENTAI
    private val alias = SiteId.EXHENTAI

    private fun putRecord(owner: SiteId, value: String, sealedFor: SiteId = owner) {
        val record = vault.seal(
            """{"cookies":{"sid":"$value"}}""",
            associatedData = VaultKeys.aadFor(sealedFor),
        )
        storage.putString(VaultKeys.storageKey(owner), record)
    }

    @Test
    fun canonicalRecordWinsAndLogoutClearsBothKeysBeforeRelogin() {
        putRecord(alias, "older")
        putRecord(canonical, "current")
        vault.saveCookies(SiteId.IWARA, mapOf("sid" to "unrelated"))
        assertEquals("current", vault.getCookies(alias)["sid"])
        val oldEpoch = vault.authEpoch(alias)
        vault.clearSite(alias)
        assertFalse(vault.hasSession(canonical))
        assertNull(storage.getString(VaultKeys.storageKey(canonical)))
        assertNull(storage.getString(VaultKeys.storageKey(alias)))
        vault.clearSite(canonical)
        assertNull(storage.getString(VaultKeys.storageKey(canonical)))
        assertNull(storage.getString(VaultKeys.storageKey(alias)))
        assertFalse(SessionVault(cipher, storage).hasSession(canonical))

        vault.saveCookies(canonical, mapOf("sid" to "fresh"))
        val freshEpoch = vault.authEpoch(canonical)
        val freshRecord = storage.getString(VaultKeys.storageKey(canonical))
        assertFalse(vault.storeSessionSnapshotIfEpoch(alias, oldEpoch, mapOf("sid" to "stale"), mapOf("token" to "old")))
        assertEquals(freshEpoch, vault.authEpoch(alias))
        assertEquals(freshRecord, storage.getString(VaultKeys.storageKey(canonical)))
        assertNull(vault.getSecret(canonical, "token"))
        val reopened = SessionVault(cipher, storage)
        assertEquals("fresh", reopened.getCookies(alias)["sid"])
        assertEquals("unrelated", reopened.getCookies(SiteId.IWARA)["sid"])
    }

    @Test
    fun recordSealedForDifferentOwnerIsRejectedEvenWhenAliasHoldsAValidRecord() {
        putRecord(alias, "old")
        putRecord(SiteId.IWARA, "independent")
        val siblingKey = VaultKeys.storageKey(SiteId.IWARA)
        val sibling = storage.getString(siblingKey)
        putRecord(canonical, "wrong-owner", sealedFor = alias)
        assertThrows(SessionVaultException::class.java) { vault.getCookies(canonical) }

        val key = VaultKeys.storageKey(canonical)
        val aad = VaultKeys.aadFor(canonical)
        val json = """{"cookies":{"sid":"current"}}"""
        val incompleteJson = vault.seal(json.dropLast(1), aad)
        val truncatedCiphertext = vault.seal(json, aad).dropLast(4)
        for (broken in listOf(incompleteJson, truncatedCiphertext)) {
            storage.putString(key, broken)
            val reopened = SessionVault(cipher, storage)
            assertThrows(SessionVaultException::class.java) { reopened.getCookies(canonical) }
            assertThrows(SessionVaultException::class.java) { reopened.getCookies(alias) }
            assertEquals(broken, storage.getString(key))
            assertEquals(sibling, storage.getString(siblingKey))
            assertEquals("independent", reopened.getCookies(SiteId.IWARA)["sid"])
        }
    }
}
