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
            associatedData = SessionVault.aadFor(sealedFor),
        )
        storage.putString(SessionVault.storageKey(owner), record)
    }

    @Test
    fun canonicalRecordWinsAndLogoutClearsBothKeysBeforeRelogin() {
        putRecord(alias, "older")
        putRecord(canonical, "current")
        vault.saveCookies(SiteId.IWARA, mapOf("sid" to "unrelated"))
        assertEquals("current", vault.getCookies(alias)["sid"])
        val oldEpoch = vault.authEpoch(alias)
        vault.clearSite(alias)
        assertNull(storage.getString(SessionVault.storageKey(canonical)))
        assertNull(storage.getString(SessionVault.storageKey(alias)))
        assertFalse(SessionVault(cipher, storage).hasAnySession(canonical))

        vault.saveCookies(canonical, mapOf("sid" to "fresh"))
        assertFalse(vault.storeSessionSnapshotIfEpoch(alias, oldEpoch, mapOf("sid" to "stale"), emptyMap()))
        val reopened = SessionVault(cipher, storage)
        assertEquals("fresh", reopened.getCookies(alias)["sid"])
        assertEquals("unrelated", reopened.getCookies(SiteId.IWARA)["sid"])
    }

    @Test
    fun recordSealedForDifferentOwnerIsRejectedEvenWhenAliasHoldsAValidRecord() {
        putRecord(alias, "old")
        putRecord(canonical, "wrong-owner", sealedFor = alias)
        assertThrows(SessionVaultException::class.java) { vault.getCookies(canonical) }
    }
}
