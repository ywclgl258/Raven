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
            updatedAt = 1_700_000_000L,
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
}
