use raven_crypto::{CryptoError, OsVaultCipher};

use crate::error::CoreFfiError;

/// Platform-backed authenticated AES-256-GCM cipher callback implemented by Kotlin.
///
/// Android delegates to `AndroidKeyStoreVaultCipher` (`raven_session_vault_aes256_v1`).
/// Windows delegates to DPAPI-protected AES-256-GCM (`WindowsDpapiVaultPort`).
#[uniffi::export(callback_interface)]
pub trait FfiOsVaultPort: Send + Sync {
    fn encrypt(
        &self,
        plaintext: Vec<u8>,
        associated_data: Vec<u8>,
    ) -> Result<Vec<u8>, CoreFfiError>;

    fn decrypt(
        &self,
        ciphertext: Vec<u8>,
        associated_data: Vec<u8>,
    ) -> Result<Vec<u8>, CoreFfiError>;
}

/// Adapts a Kotlin-owned [`FfiOsVaultPort`] into Rust's [`OsVaultCipher`] trait.
/// Zero plaintext fallback: any callback failure surfaces strictly as `CryptoError::VaultFailed`.
pub struct FfiVaultCipherAdapter {
    inner: Box<dyn FfiOsVaultPort>,
}

impl FfiVaultCipherAdapter {
    pub fn new(inner: Box<dyn FfiOsVaultPort>) -> Self {
        Self { inner }
    }
}

impl OsVaultCipher for FfiVaultCipherAdapter {
    fn encrypt(&self, plaintext: &[u8], associated_data: &[u8]) -> Result<Vec<u8>, CryptoError> {
        self.inner
            .encrypt(plaintext.to_vec(), associated_data.to_vec())
            .map_err(|err| CryptoError::VaultFailed(err.to_string()))
    }

    fn decrypt(&self, ciphertext: &[u8], associated_data: &[u8]) -> Result<Vec<u8>, CryptoError> {
        self.inner
            .decrypt(ciphertext.to_vec(), associated_data.to_vec())
            .map_err(|err| CryptoError::VaultFailed(err.to_string()))
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiDbInvalidationEvent {
    /// An empty list means the dispatcher missed commits. Refresh all observed state.
    pub tables: Vec<String>,
    pub timestamp_ms: i64,
}

#[uniffi::export(callback_interface)]
pub trait FfiDbInvalidationListener: Send + Sync {
    fn on_invalidated(&self, event: FfiDbInvalidationEvent);
}
