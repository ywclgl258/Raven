package com.raven.app.shared.bridge.port

/**
 * Platform-backed authenticated encryption port consumed by Rust `raven-crypto` (WP-1.1).
 * Android delegates to existing `AndroidKeyStoreVaultCipher` (`raven_session_vault_aes256_v1`)
 * so upgrade installs preserve all session cookies, WebDAV credentials, and PIN records.
 * Windows delegates to DPAPI-protected AES-256-GCM.
 */
interface OsVaultPort {
    fun encrypt(plaintext: ByteArray, associatedData: ByteArray = ByteArray(0)): ByteArray
    fun decrypt(ciphertext: ByteArray, associatedData: ByteArray = ByteArray(0)): ByteArray
}
