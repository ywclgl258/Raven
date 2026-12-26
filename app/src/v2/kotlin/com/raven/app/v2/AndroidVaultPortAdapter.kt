package com.raven.app.v2

import com.raven.app.core.security.VaultCipher
import com.raven.app.shared.bridge.port.AndroidKeyStoreOsVaultPort
import com.raven.app.shared.bridge.port.OsVaultPort

/**
 * Delegates v2 Rust `OsVaultPort` calls verbatim to v1's [VaultCipher]
 * (`AndroidKeyStoreVaultCipher`, alias `raven_session_vault_aes256_v1`, wire format
 * `iv[12] || aesGcmCiphertext || gcmTag[16]`) so upgrade installs decrypt existing
 * session cookies, WebDAV credentials, and vault records without re-encryption.
 */
class VaultCipherOsVaultPort(
    private val delegate: VaultCipher,
) : OsVaultPort {
    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray =
        delegate.encrypt(plaintext, associatedData)

    override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray =
        delegate.decrypt(ciphertext, associatedData)
}

/** Resolves the Android [OsVaultPort], preferring an existing v1 [VaultCipher] when supplied. */
fun resolveAndroidOsVaultPort(vaultCipher: VaultCipher? = null): OsVaultPort =
    vaultCipher?.let(::VaultCipherOsVaultPort) ?: AndroidKeyStoreOsVaultPort()
