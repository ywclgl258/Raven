package com.raven.app

import com.raven.app.core.model.RavenRoute
import com.raven.app.core.security.SoftwareAesGcmVaultCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PendingHostStateTest {
    @Test
    fun acceptedRouteShareConfirmationAndAudioRequestSurviveRecreation() {
        val cipher = SoftwareAesGcmVaultCipher()
        val text = "https://example.org/private-work"
        val pending = PendingHostState(RavenRoute.Downloads(), text, openActiveAudio = true)
        val sealed = requireNotNull(pending.seal(cipher))
        assertFalse(sealed.decodeToString().contains(text))
        assertEquals(pending, PendingHostState.restore(cipher, sealed))
        sealed[sealed.lastIndex] = (sealed.last().toInt() xor 1).toByte()
        assertNull(PendingHostState.restore(cipher, sealed))
        assertNull(PendingHostState().seal(cipher))
    }
}
