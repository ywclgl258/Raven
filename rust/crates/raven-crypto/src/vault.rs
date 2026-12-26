use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Nonce};
use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use rand::rngs::OsRng;
use rand::RngCore;
use zeroize::Zeroizing;

use crate::error::CryptoError;

pub const VAULT_IV_LEN: usize = 12;
pub const VAULT_TAG_LEN: usize = 16;
pub const VAULT_MIN_CIPHERTEXT_LEN: usize = VAULT_IV_LEN + VAULT_TAG_LEN;
pub const VAULT_KEY_LEN: usize = 32;

pub const SESSION_VAULT_PREFS_NAME: &str = "raven_session_vault_v1";
pub const SESSION_KEY_PREFIX: &str = "vault:v1:";
pub const SESSION_AAD_PREFIX: &str = "raven-session-vault:v1:";
pub const CHALLENGE_KEY_PREFIX: &str = "challenge:v1:";
pub const CHALLENGE_AAD_PREFIX: &str = "raven-challenge-session:v1:";

/// Platform-backed AES-256-GCM vault cipher port.
/// Wire format matches v1 `VaultCipher`: `iv[12] || aesGcmCiphertext || gcmTag[16]`.
/// Never silently falls back to plaintext storage.
pub trait OsVaultCipher: Send + Sync {
    fn encrypt(&self, plaintext: &[u8], associated_data: &[u8]) -> Result<Vec<u8>, CryptoError>;
    fn decrypt(&self, ciphertext: &[u8], associated_data: &[u8]) -> Result<Vec<u8>, CryptoError>;
}

/// Pure-Rust AES-256-GCM cipher for tests and non-Keystore software vaults.
pub struct SoftwareAesGcmVaultCipher {
    key: Zeroizing<[u8; VAULT_KEY_LEN]>,
}

impl SoftwareAesGcmVaultCipher {
    pub fn new(key: [u8; VAULT_KEY_LEN]) -> Self {
        Self {
            key: Zeroizing::new(key),
        }
    }

    pub fn from_random() -> Self {
        let mut key = Zeroizing::new([0u8; VAULT_KEY_LEN]);
        OsRng.fill_bytes(&mut *key);
        Self { key }
    }
}

impl OsVaultCipher for SoftwareAesGcmVaultCipher {
    fn encrypt(&self, plaintext: &[u8], associated_data: &[u8]) -> Result<Vec<u8>, CryptoError> {
        let cipher = Aes256Gcm::new_from_slice(&*self.key)
            .map_err(|_| CryptoError::VaultFailed("Invalid AES-256 key length".into()))?;
        let mut iv = [0u8; VAULT_IV_LEN];
        OsRng.fill_bytes(&mut iv);
        let nonce = Nonce::from_slice(&iv);
        let sealed = cipher
            .encrypt(
                nonce,
                Payload {
                    msg: plaintext,
                    aad: associated_data,
                },
            )
            .map_err(|_| CryptoError::VaultFailed("AES-256-GCM encryption failed".into()))?;
        let mut out = Vec::with_capacity(VAULT_IV_LEN + sealed.len());
        out.extend_from_slice(&iv);
        out.extend_from_slice(&sealed);
        Ok(out)
    }

    fn decrypt(&self, ciphertext: &[u8], associated_data: &[u8]) -> Result<Vec<u8>, CryptoError> {
        if ciphertext.len() < VAULT_MIN_CIPHERTEXT_LEN {
            return Err(CryptoError::VaultFailed(
                "Vault ciphertext is truncated or malformed".into(),
            ));
        }
        let cipher = Aes256Gcm::new_from_slice(&*self.key)
            .map_err(|_| CryptoError::VaultFailed("Invalid AES-256 key length".into()))?;
        let (iv, body) = ciphertext.split_at(VAULT_IV_LEN);
        let nonce = Nonce::from_slice(iv);
        cipher
            .decrypt(
                nonce,
                Payload {
                    msg: body,
                    aad: associated_data,
                },
            )
            .map_err(|_| CryptoError::AuthFailed)
    }
}

pub fn session_storage_key(site_id: &str) -> String {
    format!("{SESSION_KEY_PREFIX}{site_id}")
}

pub fn session_aad(site_id: &str) -> String {
    format!("{SESSION_AAD_PREFIX}{site_id}")
}

pub fn challenge_storage_key(site_id: &str) -> String {
    format!("{CHALLENGE_KEY_PREFIX}{site_id}")
}

pub fn challenge_aad(site_id: &str) -> String {
    format!("{CHALLENGE_AAD_PREFIX}{site_id}")
}

/// Encrypts UTF-8 plaintext with AAD and returns Base64, matching `SessionVault.kt`.
pub fn seal_utf8(
    cipher: &dyn OsVaultCipher,
    plaintext: &str,
    associated_data: &str,
) -> Result<String, CryptoError> {
    let plain = Zeroizing::new(plaintext.as_bytes().to_vec());
    let sealed = cipher.encrypt(&plain, associated_data.as_bytes())?;
    Ok(STANDARD.encode(sealed))
}

/// Decodes Base64 and decrypts with AAD into a zeroizing UTF-8 string.
pub fn open_utf8(
    cipher: &dyn OsVaultCipher,
    sealed_b64: &str,
    associated_data: &str,
) -> Result<Zeroizing<String>, CryptoError> {
    let raw = STANDARD
        .decode(sealed_b64.trim())
        .map_err(|_| CryptoError::VaultFailed("Vault payload is not valid Base64".into()))?;
    let decrypted = Zeroizing::new(cipher.decrypt(&raw, associated_data.as_bytes())?);
    let text = String::from_utf8(decrypted.to_vec())
        .map_err(|_| CryptoError::VaultFailed("Decrypted vault payload is not UTF-8".into()))?;
    Ok(Zeroizing::new(text))
}
