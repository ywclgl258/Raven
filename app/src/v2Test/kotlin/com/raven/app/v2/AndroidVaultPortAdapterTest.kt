package com.raven.app.v2

import com.raven.app.core.security.SessionVaultException
import com.raven.app.core.security.SoftwareAesGcmVaultCipher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidVaultPortAdapterTest {

    @Test
    fun roundTripsAes256GcmWithIvCiphertextTagWireFormatAndRejectsWrongAad() {
        val port = VaultCipherOsVaultPort(SoftwareAesGcmVaultCipher())
        val plaintext = "cookie=ipb_member_id=42".encodeToByteArray()
        val aad = "site:ehentai".encodeToByteArray()

        val sealed = port.encrypt(plaintext, aad)
        // iv[12] + plaintext + gcmTag[16]
        assertTrue(sealed.size == 12 + plaintext.size + 16)
        assertArrayEquals(plaintext, port.decrypt(sealed, aad))

        val rejected = runCatching {
            port.decrypt(sealed, "site:other".encodeToByteArray())
        }.exceptionOrNull()
        assertTrue(rejected is SessionVaultException)
    }
}
