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
        val cosers = SiteId("coserslove")
        val session = ChallengeSession(
            clearanceCookie = "cf-token-xyz",
            userAgent = "Mozilla/5.0 RavenWebView",
            issuingOrigin = "https://gallery.example/",
        )

        vault.saveChallengeSession(cosers, session)

        // Never touches account credential bucket or exposes plaintext in storage
        assertFalse(vault.hasSession(cosers))
        assertTrue(vault.getCookies(cosers).isEmpty())
        assertEquals(0L, vault.authEpoch(cosers))
        assertEquals(setOf(cosers), vault.listChallengeSiteIds())

        val storedCiphertext = storage.getString(SessionVault.challengeStorageKey(cosers))
        assertTrue(!storedCiphertext.isNullOrBlank())
        assertFalse(storedCiphertext!!.contains("cf-token-xyz"))

        // Reload after evicting memory cache
        vault.evictMemoryCache()
        assertEquals(session, vault.getChallengeSession(cosers))

        // Account clearSite does not touch isolated challenge session
        vault.clearSite(cosers)
        assertEquals(session, vault.getChallengeSession(cosers))

        // Clearing challenge session wipes only the challenge bucket
        vault.clearChallengeSession(cosers)
        assertNull(vault.getChallengeSession(cosers))
        assertTrue(vault.listChallengeSiteIds().isEmpty())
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
