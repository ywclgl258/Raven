use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use pbkdf2::pbkdf2_hmac;
use rand::rngs::OsRng;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha1::Sha1;
use sha2::Sha256;
use subtle::ConstantTimeEq;
use zeroize::Zeroizing;

use crate::error::CryptoError;
use crate::vault::{open_utf8, seal_utf8, OsVaultCipher};

pub const PIN_KDF_LEGACY_VERSION: u32 = 1;
pub const PIN_KDF_CURRENT_VERSION: u32 = 2;
pub const PIN_KDF_LEGACY_ITERATIONS: u32 = 100_000;
pub const PIN_KDF_CURRENT_ITERATIONS: u32 = 310_000;
pub const PIN_SALT_BYTES: usize = 16;
pub const PIN_HASH_BYTES: usize = 32;

pub const KEY_ATTEMPT_RECORD: &str = "privacy_attempts:v1";
pub const ATTEMPT_AAD: &str = "raven-privacy-lock-attempts:v1";

fn default_kdf_version() -> u32 {
    PIN_KDF_LEGACY_VERSION
}

fn default_iterations() -> u32 {
    PIN_KDF_LEGACY_ITERATIONS
}

/// Versioned salted PBKDF2 PIN record matching `PinKdf.kt` JSON layout.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PinRecord {
    pub salt_base64: String,
    pub hash_base64: String,
    pub updated_at: i64,
    #[serde(default = "default_kdf_version")]
    pub kdf_version: u32,
    #[serde(default = "default_iterations")]
    pub iterations: u32,
}

/// Persisted PIN failure/lockout state matching `PinAttemptTracker.kt` JSON layout.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AttemptRecord {
    pub failed_attempts: i32,
    #[serde(default)]
    pub lockout_until_epoch_ms: i64,
    #[serde(default)]
    pub lockout_until_elapsed_ms: i64,
    #[serde(default)]
    pub recorded_elapsed_ms: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PinAttemptState {
    pub failed_attempts: i32,
    pub lockout_until_epoch_ms: i64,
    pub remaining_lockout_ms: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PinVerifyOutcome {
    pub matched: bool,
    pub needs_upgrade: bool,
}

pub fn derive_pin_hash(
    pin: &str,
    salt: &[u8],
    version: u32,
    iterations: u32,
) -> Result<Zeroizing<[u8; PIN_HASH_BYTES]>, CryptoError> {
    if iterations == 0 {
        return Err(CryptoError::InvalidInput("PIN KDF iterations must be > 0".into()));
    }
    let mut out = Zeroizing::new([0u8; PIN_HASH_BYTES]);
    if version >= PIN_KDF_CURRENT_VERSION {
        pbkdf2_hmac::<Sha256>(pin.as_bytes(), salt, iterations, &mut *out);
    } else {
        pbkdf2_hmac::<Sha1>(pin.as_bytes(), salt, iterations, &mut *out);
    }
    Ok(out)
}

pub fn create_pin_record(pin: &str, now_epoch_ms: i64) -> Result<PinRecord, CryptoError> {
    let mut salt = [0u8; PIN_SALT_BYTES];
    OsRng.fill_bytes(&mut salt);
    let hash = derive_pin_hash(pin, &salt, PIN_KDF_CURRENT_VERSION, PIN_KDF_CURRENT_ITERATIONS)?;
    Ok(PinRecord {
        salt_base64: STANDARD.encode(salt),
        hash_base64: STANDARD.encode(*hash),
        updated_at: now_epoch_ms,
        kdf_version: PIN_KDF_CURRENT_VERSION,
        iterations: PIN_KDF_CURRENT_ITERATIONS,
    })
}

/// Constant-time PIN verification supporting seamless lazy upgrade from v1 (SHA-1 100k) to v2 (SHA-256 310k).
pub fn verify_pin_record(pin: &str, record: &PinRecord) -> Result<PinVerifyOutcome, CryptoError> {
    let salt = STANDARD
        .decode(record.salt_base64.trim())
        .map_err(|_| CryptoError::InvalidInput("Invalid PIN salt Base64".into()))?;
    let expected = STANDARD
        .decode(record.hash_base64.trim())
        .map_err(|_| CryptoError::InvalidInput("Invalid PIN hash Base64".into()))?;
    let derived = derive_pin_hash(pin, &salt, record.kdf_version, record.iterations)?;
    let matched = expected.len() == PIN_HASH_BYTES && bool::from(derived.ct_eq(&expected));
    let needs_upgrade = matched
        && (record.kdf_version < PIN_KDF_CURRENT_VERSION
            || record.iterations < PIN_KDF_CURRENT_ITERATIONS);
    Ok(PinVerifyOutcome {
        matched,
        needs_upgrade,
    })
}

/// Evaluates monotonic-clock lockout state, matching `PinAttemptTracker.attemptState` semantics.
/// Returns `(state, should_clear_record)`.
pub fn evaluate_attempt_state(
    record: &AttemptRecord,
    now_epoch_ms: i64,
    now_elapsed_ms: i64,
) -> (PinAttemptState, bool) {
    let elapsed = now_elapsed_ms.max(0);
    if record.lockout_until_elapsed_ms > 0 {
        // Reboot detected: monotonic clock restarted below recorded timestamp.
        if record.recorded_elapsed_ms > 0 && elapsed < record.recorded_elapsed_ms {
            return (
                PinAttemptState {
                    failed_attempts: 0,
                    lockout_until_epoch_ms: 0,
                    remaining_lockout_ms: 0,
                },
                true,
            );
        }
        let remaining = record.lockout_until_elapsed_ms - elapsed;
        if remaining <= 0 {
            return (
                PinAttemptState {
                    failed_attempts: 0,
                    lockout_until_epoch_ms: 0,
                    remaining_lockout_ms: 0,
                },
                true,
            );
        }
        return (
            PinAttemptState {
                failed_attempts: record.failed_attempts.max(0),
                lockout_until_epoch_ms: now_epoch_ms + remaining,
                remaining_lockout_ms: remaining,
            },
            false,
        );
    }

    if record.lockout_until_epoch_ms > 0 && record.lockout_until_epoch_ms <= now_epoch_ms {
        return (
            PinAttemptState {
                failed_attempts: 0,
                lockout_until_epoch_ms: 0,
                remaining_lockout_ms: 0,
            },
            true,
        );
    }
    let legacy_remaining = (record.lockout_until_epoch_ms - now_epoch_ms).max(0);
    (
        PinAttemptState {
            failed_attempts: record.failed_attempts.max(0),
            lockout_until_epoch_ms: record.lockout_until_epoch_ms.max(0),
            remaining_lockout_ms: legacy_remaining,
        },
        false,
    )
}

pub fn register_failed_attempt(
    current: Option<&AttemptRecord>,
    now_epoch_ms: i64,
    now_elapsed_ms: i64,
    max_attempts: i32,
    lockout_duration_ms: i64,
) -> (AttemptRecord, PinAttemptState) {
    let base_attempts = current
        .map(|r| evaluate_attempt_state(r, now_epoch_ms, now_elapsed_ms).0.failed_attempts)
        .unwrap_or(0);
    let elapsed = now_elapsed_ms.max(0);
    let next_attempts = base_attempts + 1;
    let duration = lockout_duration_ms.max(0);
    let locked = next_attempts >= max_attempts && duration > 0;
    let lockout_until_epoch_ms = if locked { now_epoch_ms + duration } else { 0 };
    let lockout_until_elapsed_ms = if locked { elapsed + duration } else { 0 };

    let record = AttemptRecord {
        failed_attempts: next_attempts,
        lockout_until_epoch_ms,
        lockout_until_elapsed_ms,
        recorded_elapsed_ms: elapsed,
    };
    let state = PinAttemptState {
        failed_attempts: next_attempts,
        lockout_until_epoch_ms,
        remaining_lockout_ms: if locked { duration } else { 0 },
    };
    (record, state)
}

pub fn seal_attempt_record(
    cipher: &dyn OsVaultCipher,
    record: &AttemptRecord,
) -> Result<String, CryptoError> {
    let json = serde_json::to_string(record).map_err(|e| CryptoError::Serialization(e.to_string()))?;
    seal_utf8(cipher, &json, ATTEMPT_AAD)
}

pub fn open_attempt_record(
    cipher: &dyn OsVaultCipher,
    sealed_b64: &str,
) -> Result<AttemptRecord, CryptoError> {
    let json = open_utf8(cipher, sealed_b64, ATTEMPT_AAD)?;
    serde_json::from_str(&json).map_err(|e| CryptoError::Serialization(e.to_string()))
}
