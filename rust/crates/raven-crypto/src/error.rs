use raven_model::CoreError;
use thiserror::Error;

#[derive(Debug, Error)]
pub enum CryptoError {
    #[error("Invalid input: {0}")]
    InvalidInput(String),
    #[error("Password too weak: {0}")]
    WeakPassword(String),
    #[error("Unsupported backup format")]
    UnsupportedFormat,
    #[error("Payload exceeds limit: {0}")]
    PayloadTooLarge(String),
    #[error("Authentication or decryption failed")]
    AuthFailed,
    #[error("Vault operation failed: {0}")]
    VaultFailed(String),
    #[error("Invalid J-PAKE payload or proof: {0}")]
    PakeInvalid(String),
    #[error("Signature verification failed: {0}")]
    SignatureInvalid(String),
    #[error("Decompressed payload exceeds limit ({0} bytes)")]
    DecompressionLimitExceeded(usize),
    #[error("Serialization error: {0}")]
    Serialization(String),
}

impl From<CryptoError> for CoreError {
    fn from(err: CryptoError) -> Self {
        CoreError::Internal(err.to_string())
    }
}
