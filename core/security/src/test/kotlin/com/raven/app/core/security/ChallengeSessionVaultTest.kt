package com.raven.app.core.security

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChallengeSessionVaultTest {
    @Test
    fun challengeSessionIsEncryptedAndIsolatedFromAccountCredentials() {
        val storage = InMemoryVaultStorage()
        val vault = SessionVault(cipher = SoftwareAesGcmVaultCipher(), storage = storage)
        val site = SiteId("challenge-gallery")
        val session = ChallengeSession(
            clearanceCookie = "cf-token-xyz",
            userAgent = "Mozilla/5.0 RavenWebView",
            issuingOrigin = "https://gallery.example/",
        )

        vault.saveChallengeSession(site, session)

        // Never touches account credential bucket or exposes plaintext in storage
        assertFalse(vault.hasSession(site))
        assertTrue(vault.getCookies(site).isEmpty())
        assertEquals(0L, vault.authEpoch(site))
        assertEquals(setOf(site), vault.listChallengeSiteIds())

        val storedCiphertext = storage.getString(SessionVault.challengeStorageKey(site))
        assertTrue(!storedCiphertext.isNullOrBlank())
        assertFalse(storedCiphertext!!.contains("cf-token-xyz"))

        // Reload after evicting memory cache
        vault.evictMemoryCache()
        assertEquals(session, vault.getChallengeSession(site))

        // Account clearSite does not touch isolated challenge session
        vault.clearSite(site)
        assertEquals(session, vault.getChallengeSession(site))

        // Clearing challenge session wipes only the challenge bucket
        vault.clearChallengeSession(site)
        assertNull(vault.getChallengeSession(site))
        assertTrue(vault.listChallengeSiteIds().isEmpty())
    }

    @Test
    fun challengeEpochMovesOnSaveAndCasClearButNotAuthEpoch() {
        val vault = SessionVault(cipher = SoftwareAesGcmVaultCipher(), storage = InMemoryVaultStorage())
        val site = SiteId("challenge-epoch")
        val updatedAt = System.currentTimeMillis()
        val session = ChallengeSession(
            clearanceCookie = "cf-token",
            userAgent = "Mozilla/5.0",
            updatedAt = updatedAt,
            issuingOrigin = "https://gallery.example/",
        )

        vault.saveChallengeSession(site, session)
        assertEquals(1L, vault.challengeEpoch(site))
        assertEquals(0L, vault.authEpoch(site))

        assertFalse(vault.clearChallengeSessionIfUnchanged(site, updatedAt, "other-cookie"))
        assertEquals(session, vault.getChallengeSession(site))

        assertTrue(vault.clearChallengeSessionIfUnchanged(site, updatedAt, "cf-token"))
        assertNull(vault.getChallengeSession(site))
        assertEquals(2L, vault.challengeEpoch(site))
        assertEquals(0L, vault.authEpoch(site))
    }

    @Test
    fun `legacy encrypted challenge record needs verification again`() {
        val storage = InMemoryVaultStorage()
        val vault = SessionVault(cipher = SoftwareAesGcmVaultCipher(), storage = storage)
        val site = SiteId("legacy-cf")
        val legacyRecord = """{"clearanceCookie":"legacy-token","userAgent":"LegacyUA/1.0","updatedAt":42}"""
        storage.putString(
            SessionVault.challengeStorageKey(site),
            vault.seal(legacyRecord, associatedData = SessionVault.challengeAadFor(site)),
        )

        assertNull(vault.getChallengeSession(site))
        assertTrue(vault.listChallengeSiteIds().isEmpty())

        // Fresh verification overwrites the legacy record.
        vault.saveChallengeSession(
            site,
            ChallengeSession(
                clearanceCookie = "legacy-token",
                userAgent = "LegacyUA/1.0",
                issuingOrigin = "https://challenge.example/",
            ),
        )
        vault.evictMemoryCache()
        assertEquals("https://challenge.example/", vault.getChallengeSession(site)?.issuingOrigin)
    }
}
