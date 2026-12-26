use std::io::Read;

use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Nonce};
use flate2::read::GzDecoder;
use flate2::write::GzEncoder;
use flate2::Compression;
use hmac::{Hmac, Mac};
use p256::ecdh::EphemeralSecret;
use p256::pkcs8::{DecodePublicKey, EncodePublicKey};
use p256::PublicKey;
use rand::rngs::OsRng;
use rand::{Rng, RngCore};
use sha2::{Digest, Sha256};
use subtle::ConstantTimeEq;
use zeroize::{Zeroize, ZeroizeOnDrop, Zeroizing};

use crate::error::CryptoError;

pub const KEY_BYTES: usize = 32;
pub const IV_BYTES: usize = 12;
pub const NONCE_BYTES: usize = 16;
pub const GCM_TAG_BYTES: usize = 16;
pub const PIN_LENGTH: usize = 6;
pub const MAX_EC_PUBLIC_KEY_BYTES: usize = 256;

const HKDF_DOMAIN: &str = "raven-lan-sync/v2";
const HKDF_BLOCK: [u8; 1] = [1u8];

type HmacSha256 = Hmac<Sha256>;

/// Ephemeral keys and confirmation tags for one LAN sync v2 session. Automatically wiped on drop.
#[derive(Debug, Clone, Zeroize, ZeroizeOnDrop)]
pub struct LanSyncSessionKeys {
    pub session_key: [u8; KEY_BYTES],
    pub client_auth_tag: [u8; KEY_BYTES],
    pub server_auth_tag: [u8; KEY_BYTES],
    pub trusted_shared_secret: Option<[u8; KEY_BYTES]>,
}

/// Ephemeral P-256 ECDH key pair exporting X.509 SPKI DER public key bytes (matches Java `X509EncodedKeySpec`).
pub struct EphemeralEcKeyPair {
    secret: EphemeralSecret,
    public_spki_der: Vec<u8>,
}

impl EphemeralEcKeyPair {
    pub fn generate() -> Result<Self, CryptoError> {
        let secret = EphemeralSecret::random(&mut OsRng);
        let public_key = PublicKey::from(&secret);
        let spki = public_key
            .to_public_key_der()
            .map_err(|e| CryptoError::InvalidInput(format!("Failed to encode SPKI key: {e}")))?;
        Ok(Self {
            secret,
            public_spki_der: spki.as_bytes().to_vec(),
        })
    }

    pub fn public_key_der(&self) -> &[u8] {
        &self.public_spki_der
    }

    pub fn compute_shared_secret(self, peer_public_key_der: &[u8]) -> Result<Zeroizing<[u8; KEY_BYTES]>, CryptoError> {
        if peer_public_key_der.is_empty() || peer_public_key_der.len() > MAX_EC_PUBLIC_KEY_BYTES {
            return Err(CryptoError::InvalidInput("Invalid ECDH public key length".into()));
        }
        let peer = PublicKey::from_public_key_der(peer_public_key_der)
            .map_err(|e| CryptoError::InvalidInput(format!("Invalid ECDH SPKI public key: {e}")))?;
        let shared = self.secret.diffie_hellman(&peer);
        let mut out = Zeroizing::new([0u8; KEY_BYTES]);
        out.copy_from_slice(shared.raw_secret_bytes());
        Ok(out)
    }
}

fn hmac_sha256(key: &[u8], parts: &[&[u8]]) -> Result<[u8; KEY_BYTES], CryptoError> {
    let mut mac = <HmacSha256 as Mac>::new_from_slice(key)
        .map_err(|_| CryptoError::InvalidInput("Invalid HMAC key".into()))?;
    for part in parts {
        mac.update(part);
    }
    let result = mac.finalize().into_bytes();
    let mut out = [0u8; KEY_BYTES];
    out.copy_from_slice(&result);
    Ok(out)
}

fn derive_session_keys(
    salt: &[u8],
    key_material: &[u8],
    transcript_hash: &[u8],
    mode: &str,
    issue_trust_secret: bool,
) -> Result<LanSyncSessionKeys, CryptoError> {
    if transcript_hash.len() != KEY_BYTES {
        return Err(CryptoError::InvalidInput("transcript_hash must be 32 bytes".into()));
    }
    let prk = Zeroizing::new(hmac_sha256(salt, &[key_material])?);
    let expand = |purpose: &str| -> Result<[u8; KEY_BYTES], CryptoError> {
        let info = format!("{HKDF_DOMAIN}/{mode}/{purpose}");
        hmac_sha256(&*prk, &[info.as_bytes(), transcript_hash, &HKDF_BLOCK])
    };
    Ok(LanSyncSessionKeys {
        session_key: expand("session-key")?,
        client_auth_tag: expand("confirm-client")?,
        server_auth_tag: expand("confirm-server")?,
        trusted_shared_secret: if issue_trust_secret {
            Some(expand("peer-trust")?)
        } else {
            None
        },
    })
}

pub fn derive_trusted_session_keys(
    ecdh_secret: &[u8],
    trusted_secret: &[u8],
    transcript_hash: &[u8],
) -> Result<LanSyncSessionKeys, CryptoError> {
    if ecdh_secret.len() != KEY_BYTES || trusted_secret.len() != KEY_BYTES {
        return Err(CryptoError::InvalidInput("ECDH and trusted secrets must be 32 bytes".into()));
    }
    derive_session_keys(trusted_secret, ecdh_secret, transcript_hash, "trusted-ecdh", false)
}

pub fn derive_pairing_session_keys(
    pake_secret: &[u8],
    transcript_hash: &[u8],
) -> Result<LanSyncSessionKeys, CryptoError> {
    derive_session_keys(transcript_hash, pake_secret, transcript_hash, "pin-jpake", true)
}

pub fn encrypt_frame(
    session_key: &[u8; KEY_BYTES],
    iv: &[u8; IV_BYTES],
    aad: &[u8],
    plaintext: &[u8],
) -> Result<Vec<u8>, CryptoError> {
    let cipher = Aes256Gcm::new_from_slice(session_key)
        .map_err(|_| CryptoError::InvalidInput("Invalid session key".into()))?;
    cipher
        .encrypt(
            Nonce::from_slice(iv),
            Payload {
                msg: plaintext,
                aad,
            },
        )
        .map_err(|_| CryptoError::AuthFailed)
}

pub fn decrypt_frame(
    session_key: &[u8; KEY_BYTES],
    iv: &[u8; IV_BYTES],
    aad: &[u8],
    ciphertext: &[u8],
) -> Result<Zeroizing<Vec<u8>>, CryptoError> {
    if ciphertext.len() < GCM_TAG_BYTES {
        return Err(CryptoError::InvalidInput("Ciphertext too short".into()));
    }
    let cipher = Aes256Gcm::new_from_slice(session_key)
        .map_err(|_| CryptoError::InvalidInput("Invalid session key".into()))?;
    cipher
        .decrypt(
            Nonce::from_slice(iv),
            Payload {
                msg: ciphertext,
                aad,
            },
        )
        .map(Zeroizing::new)
        .map_err(|_| CryptoError::AuthFailed)
}

pub fn is_pairing_pin(pin: &str) -> bool {
    pin.len() == PIN_LENGTH && pin.bytes().all(|b| b.is_ascii_digit())
}

pub fn generate_pairing_pin() -> String {
    let code: u32 = OsRng.gen_range(0..1_000_000);
    format!("{code:06}")
}

pub fn generate_device_id() -> String {
    let mut raw = [0u8; 8];
    OsRng.fill_bytes(&mut raw);
    hex::encode(raw)
}

pub fn sha256_chunks(chunks: &[&[u8]]) -> [u8; KEY_BYTES] {
    let mut hasher = Sha256::new();
    for chunk in chunks {
        hasher.update(chunk);
    }
    let digest = hasher.finalize();
    let mut out = [0u8; KEY_BYTES];
    out.copy_from_slice(&digest);
    out
}

pub fn device_fingerprint(device_id: &str) -> String {
    let digest = sha256_chunks(&[device_id.trim().as_bytes()]);
    format!(
        "{:02X}{:02X}-{:02X}{:02X}",
        digest[0], digest[1], digest[2], digest[3]
    )
}

pub fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    a.len() == b.len() && bool::from(a.ct_eq(b))
}

pub fn gzip_compress(plaintext: &[u8]) -> Result<Vec<u8>, CryptoError> {
    use std::io::Write;
    let mut encoder = GzEncoder::new(Vec::new(), Compression::default());
    encoder
        .write_all(plaintext)
        .map_err(|e| CryptoError::InvalidInput(format!("GZIP compress failed: {e}")))?;
    encoder
        .finish()
        .map_err(|e| CryptoError::InvalidInput(format!("GZIP finish failed: {e}")))
}

pub fn gzip_decompress_bounded(
    compressed: &[u8],
    max_plain_bytes: usize,
) -> Result<Zeroizing<Vec<u8>>, CryptoError> {
    let mut decoder = GzDecoder::new(compressed);
    let mut out = Zeroizing::new(Vec::new());
    let mut buf = [0u8; 8 * 1024];
    loop {
        let read = decoder
            .read(&mut buf)
            .map_err(|e| CryptoError::InvalidInput(format!("GZIP decompress failed: {e}")))?;
        if read == 0 {
            break;
        }
        if out.len().saturating_add(read) > max_plain_bytes {
            return Err(CryptoError::DecompressionLimitExceeded(max_plain_bytes));
        }
        out.extend_from_slice(&buf[..read]);
    }
    Ok(out)
}
