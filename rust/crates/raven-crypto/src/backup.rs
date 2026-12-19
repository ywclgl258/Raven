use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Nonce};
use argon2::{Algorithm, Argon2, Params, Version};
use pbkdf2::pbkdf2_hmac;
use rand::rngs::OsRng;
use rand::RngCore;
use sha1::Sha1;
use zeroize::Zeroizing;

use crate::error::CryptoError;

pub const MIN_PASSWORD_CHARS: usize = 12;
pub const MAX_PLAINTEXT_BYTES: usize = 16 * 1024 * 1024;
pub const MAGIC_BYTES: usize = 8;
pub const SALT_BYTES: usize = 16;
pub const IV_BYTES: usize = 12;
pub const HEADER_BYTES: usize = MAGIC_BYTES + SALT_BYTES + IV_BYTES; // 36
pub const GCM_TAG_BYTES: usize = 16;
pub const KEY_BYTES: usize = 32;

pub const ARGON2_MEMORY_KIB: u32 = 32 * 1024;
pub const ARGON2_ITERATIONS: u32 = 3;
pub const ARGON2_PARALLELISM: u32 = 1;
pub const PBKDF2_V1_ITERATIONS: u32 = 600_000;

pub const RAVEN_V2_MAGIC: [u8; MAGIC_BYTES] = *b"RVNBK02\0";
pub const RAVEN_V1_MAGIC: [u8; MAGIC_BYTES] = *b"RVNBK01\0";
pub const LEGACY_R34V_MAGIC: [u8; MAGIC_BYTES] = *b"R34VBK01";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BackupFormat {
    RavenV2,
    RavenV1,
    LegacyR34vV1,
}

impl BackupFormat {
    pub fn magic(self) -> [u8; MAGIC_BYTES] {
        match self {
            BackupFormat::RavenV2 => RAVEN_V2_MAGIC,
            BackupFormat::RavenV1 => RAVEN_V1_MAGIC,
            BackupFormat::LegacyR34vV1 => LEGACY_R34V_MAGIC,
        }
    }
}

pub fn detect_format(bytes: &[u8]) -> Option<BackupFormat> {
    if bytes.len() < MAGIC_BYTES {
        return None;
    }
    let prefix = &bytes[..MAGIC_BYTES];
    if prefix == RAVEN_V2_MAGIC {
        Some(BackupFormat::RavenV2)
    } else if prefix == RAVEN_V1_MAGIC {
        Some(BackupFormat::RavenV1)
    } else if prefix == LEGACY_R34V_MAGIC {
        Some(BackupFormat::LegacyR34vV1)
    } else {
        None
    }
}

fn derive_argon2_key(password: &str, salt: &[u8]) -> Result<Zeroizing<[u8; KEY_BYTES]>, CryptoError> {
    let params = Params::new(
        ARGON2_MEMORY_KIB,
        ARGON2_ITERATIONS,
        ARGON2_PARALLELISM,
        Some(KEY_BYTES),
    )
    .map_err(|e| CryptoError::InvalidInput(format!("Invalid Argon2id params: {e}")))?;
    let argon2 = Argon2::new(Algorithm::Argon2id, Version::V0x13, params);
    let mut key = Zeroizing::new([0u8; KEY_BYTES]);
    argon2
        .hash_password_into(password.as_bytes(), salt, &mut *key)
        .map_err(|e| CryptoError::InvalidInput(format!("Argon2id derivation failed: {e}")))?;
    Ok(key)
}

fn derive_pbkdf2_sha1_key(password: &str, salt: &[u8], iterations: u32) -> Zeroizing<[u8; KEY_BYTES]> {
    let mut key = Zeroizing::new([0u8; KEY_BYTES]);
    pbkdf2_hmac::<Sha1>(password.as_bytes(), salt, iterations, &mut *key);
    key
}

fn derive_key(
    format: BackupFormat,
    password: &str,
    salt: &[u8],
    pbkdf2_iterations: u32,
) -> Result<Zeroizing<[u8; KEY_BYTES]>, CryptoError> {
    match format {
        BackupFormat::RavenV2 => derive_argon2_key(password, salt),
        BackupFormat::RavenV1 | BackupFormat::LegacyR34vV1 => {
            Ok(derive_pbkdf2_sha1_key(password, salt, pbkdf2_iterations))
        }
    }
}

/// Encrypts UTF-8 JSON plaintext into the native `RVNBK02\0` wire format
/// (Argon2id v1.3 32 MiB/3 iter/1 lane + AES-256-GCM with full 36-byte header as AAD).
pub fn encrypt_backup_v2(plaintext: &[u8], password: &str) -> Result<Vec<u8>, CryptoError> {
    if password.chars().count() < MIN_PASSWORD_CHARS {
        return Err(CryptoError::WeakPassword(format!(
            "Backup password requires at least {MIN_PASSWORD_CHARS} characters"
        )));
    }
    if plaintext.len() > MAX_PLAINTEXT_BYTES {
        return Err(CryptoError::PayloadTooLarge(
            "Backup plaintext exceeds 16 MiB limit".into(),
        ));
    }
    let mut salt = [0u8; SALT_BYTES];
    let mut iv = [0u8; IV_BYTES];
    OsRng.fill_bytes(&mut salt);
    OsRng.fill_bytes(&mut iv);
    encrypt_wire_with_nonce(BackupFormat::RavenV2, plaintext, password, salt, iv, PBKDF2_V1_ITERATIONS)
}

/// Encrypts with explicit format/salt/iv (used for deterministic tests and legacy compatibility vectors).
pub fn encrypt_wire_with_nonce(
    format: BackupFormat,
    plaintext: &[u8],
    password: &str,
    salt: [u8; SALT_BYTES],
    iv: [u8; IV_BYTES],
    pbkdf2_iterations: u32,
) -> Result<Vec<u8>, CryptoError> {
    let mut header = [0u8; HEADER_BYTES];
    header[..MAGIC_BYTES].copy_from_slice(&format.magic());
    header[MAGIC_BYTES..MAGIC_BYTES + SALT_BYTES].copy_from_slice(&salt);
    header[MAGIC_BYTES + SALT_BYTES..HEADER_BYTES].copy_from_slice(&iv);

    let key = derive_key(format, password, &salt, pbkdf2_iterations)?;
    let cipher = Aes256Gcm::new_from_slice(&*key)
        .map_err(|_| CryptoError::InvalidInput("Invalid AES key length".into()))?;
    let ciphertext = cipher
        .encrypt(
            Nonce::from_slice(&iv),
            Payload {
                msg: plaintext,
                aad: &header,
            },
        )
        .map_err(|_| CryptoError::AuthFailed)?;

    let mut out = Vec::with_capacity(HEADER_BYTES + ciphertext.len());
    out.extend_from_slice(&header);
    out.extend_from_slice(&ciphertext);
    Ok(out)
}

/// Auto-detects `RVNBK02`, `RVNBK01`, or `R34VBK01`, authenticates the 36-byte header,
/// and decrypts the backup payload.
pub fn decrypt_backup(
    wire: &[u8],
    password: &str,
) -> Result<(BackupFormat, Zeroizing<Vec<u8>>), CryptoError> {
    decrypt_backup_with_pbkdf2_iters(wire, password, PBKDF2_V1_ITERATIONS)
}

pub fn decrypt_backup_with_pbkdf2_iters(
    wire: &[u8],
    password: &str,
    pbkdf2_iterations: u32,
) -> Result<(BackupFormat, Zeroizing<Vec<u8>>), CryptoError> {
    let min_size = HEADER_BYTES + GCM_TAG_BYTES;
    let max_size = MAX_PLAINTEXT_BYTES + HEADER_BYTES + GCM_TAG_BYTES;
    if wire.len() < min_size || wire.len() > max_size {
        return Err(CryptoError::UnsupportedFormat);
    }
    let format = detect_format(wire).ok_or(CryptoError::UnsupportedFormat)?;
    if password.is_empty() {
        return Err(CryptoError::WeakPassword("Backup password must not be empty".into()));
    }

    let header = &wire[..HEADER_BYTES];
    let salt = &wire[MAGIC_BYTES..MAGIC_BYTES + SALT_BYTES];
    let iv = &wire[MAGIC_BYTES + SALT_BYTES..HEADER_BYTES];
    let ciphertext = &wire[HEADER_BYTES..];

    let key = derive_key(format, password, salt, pbkdf2_iterations)?;
    let cipher = Aes256Gcm::new_from_slice(&*key)
        .map_err(|_| CryptoError::InvalidInput("Invalid AES key length".into()))?;
    let plain = Zeroizing::new(
        cipher
            .decrypt(
                Nonce::from_slice(iv),
                Payload {
                    msg: ciphertext,
                    aad: header,
                },
            )
            .map_err(|_| CryptoError::AuthFailed)?,
    );
    if plain.len() > MAX_PLAINTEXT_BYTES {
        return Err(CryptoError::PayloadTooLarge(
            "Decrypted backup exceeds 16 MiB limit".into(),
        ));
    }
    Ok((format, plain))
}
