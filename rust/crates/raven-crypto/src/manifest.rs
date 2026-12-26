use ed25519_dalek::{Signature, VerifyingKey};

use crate::error::CryptoError;

pub const ED25519_PUBLIC_KEY_LEN: usize = 32;
pub const ED25519_SIGNATURE_LEN: usize = 64;

/// Strict Ed25519 signature verification for `wasm/v2/index.json` plugin manifests (WP-2.1).
pub fn verify_ed25519_signature(
    payload: &[u8],
    signature: &[u8],
    public_key: &[u8],
) -> Result<(), CryptoError> {
    let pk_bytes: [u8; ED25519_PUBLIC_KEY_LEN] = public_key
        .try_into()
        .map_err(|_| CryptoError::SignatureInvalid("Ed25519 public key must be 32 bytes".into()))?;
    let sig_bytes: [u8; ED25519_SIGNATURE_LEN] = signature
        .try_into()
        .map_err(|_| CryptoError::SignatureInvalid("Ed25519 signature must be 64 bytes".into()))?;
    let key = VerifyingKey::from_bytes(&pk_bytes)
        .map_err(|e| CryptoError::SignatureInvalid(format!("Invalid Ed25519 public key: {e}")))?;
    let sig = Signature::from_bytes(&sig_bytes);
    key.verify_strict(payload, &sig)
        .map_err(|_| CryptoError::SignatureInvalid("Ed25519 signature rejected".into()))
}
