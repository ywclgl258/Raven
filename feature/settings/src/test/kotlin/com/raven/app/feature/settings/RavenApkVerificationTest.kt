package com.raven.app.feature.settings

import java.util.Locale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenApkVerificationTest {
    private val installedCert = "ab".repeat(32)
    private val releaseCert = "cd".repeat(32)
    private val rotatedCert = "ef".repeat(32)

    @Test
    fun `release rejects absent and blank pins in both signing modes`() {
        for (exactMatchLegacy in listOf(false, true)) {
            for (pin in listOf(null, "", " \t\n")) {
                assertFalse(
                    "pin=$pin, exactMatchLegacy=$exactMatchLegacy",
                    accepts(pin, exactMatchLegacy = exactMatchLegacy),
                )
            }
        }
    }

    @Test
    fun `release rejects malformed pins even when the strings match`() {
        for (pin in listOf("a".repeat(63), "a".repeat(65), "g".repeat(64), "ａ".repeat(64))) {
            val certs = setOf(pin)
            assertFalse(pin, accepts(pin, candidateCerts = certs, installedCerts = certs))
        }
    }

    @Test
    fun `modern signing lineage must contain both installed and pinned certificates`() {
        val lineage = setOf(installedCert, releaseCert, rotatedCert)
        val uppercasePin = " ${releaseCert.uppercase(Locale.ROOT)} "
        assertTrue(accepts(uppercasePin, candidateCerts = lineage))
        assertFalse(accepts(releaseCert, candidateCerts = lineage - installedCert))
        assertFalse(accepts(releaseCert, candidateCerts = lineage - releaseCert))
        assertFalse(accepts(releaseCert, candidateCerts = lineage, exactMatchLegacy = true))
    }

    @Test
    fun `debug uses installed signing identity even without a release pin`() {
        assertTrue(accepts(pin = null, isDebug = true, exactMatchLegacy = true))
        assertFalse(accepts(pin = null, isDebug = true, candidateCerts = setOf(rotatedCert)))
    }

    private fun accepts(
        pin: String?,
        candidateCerts: Set<String> = setOf(installedCert),
        installedCerts: Set<String> = setOf(installedCert),
        exactMatchLegacy: Boolean = false,
        isDebug: Boolean = false,
    ): Boolean = AndroidApkSignatureVerifier.isCandidateSignatureAccepted(
        isDebug = isDebug,
        expectedReleaseCertSha256 = pin,
        candidateCerts = candidateCerts,
        installedCerts = installedCerts,
        exactMatchLegacy = exactMatchLegacy,
    )
}
