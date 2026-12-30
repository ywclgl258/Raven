use raven_crypto::verify_ed25519_signature;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

pub const PLUGIN_MANIFEST_SCHEMA_V2: u32 = 2;
pub const WIT_CONTRACT_VERSION: &str = "1.0.0";
/// Stable `wasm32-wasip2` + WIT v1.0 carries a ~91 KB WASI p2 / `std` runtime floor
/// (before optional `wasm-opt`); target uncompressed cap is 256 KB, hard cap stays 512 KB.
pub const TARGET_PLUGIN_WASM_BYTES: usize = 256 * 1024;
pub const MAX_PLUGIN_WASM_BYTES: usize = 512 * 1024;

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginManifestEntry {
    pub id: String,
    pub name: String,
    pub version: String,
    pub primary_kind: String,
    pub wit_version: String,
    pub wasm_url: String,
    pub sha256: String,
    pub size_bytes: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginIndexManifest {
    pub schema_version: u32,
    pub wit_version: String,
    pub generated_at_ms: i64,
    pub plugins: Vec<PluginManifestEntry>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SignedPluginManifest {
    pub payload_json: String,
    pub signature_hex: String,
}

#[derive(Debug, thiserror::Error, PartialEq, Eq)]
pub enum ManifestError {
    #[error("Invalid signature encoding: {0}")]
    InvalidEncoding(String),
    #[error("Ed25519 signature verification failed: {0}")]
    SignatureInvalid(String),
    #[error("Malformed manifest JSON: {0}")]
    MalformedJson(String),
    #[error("Unsupported manifest schema version: {0}")]
    UnsupportedSchema(u32),
    #[error("Duplicate plugin ID '{0}'")]
    DuplicateId(String),
    #[error("Incompatible WIT version: expected {expected}, got {actual}")]
    IncompatibleWit { expected: String, actual: String },
    #[error("Plugin '{id}' exceeds maximum allowed size ({size} > {limit} bytes)")]
    SizeLimitExceeded { id: String, size: usize, limit: usize },
    #[error("Plugin '{id}' size mismatch: expected {expected}, actual {actual}")]
    SizeMismatch { id: String, expected: u64, actual: u64 },
    #[error("Plugin '{id}' SHA-256 mismatch")]
    DigestMismatch { id: String },
}

/// Strictly verifies a signed `wasm/v2/index.json` envelope with an Ed25519 public key.
/// Fail-closed: rejects invalid signatures, unsupported schema versions, and incompatible WIT versions.
pub fn verify_signed_manifest(
    envelope: &SignedPluginManifest,
    public_key: &[u8; 32],
) -> Result<PluginIndexManifest, ManifestError> {
    let sig_bytes = hex::decode(envelope.signature_hex.trim())
        .map_err(|e| ManifestError::InvalidEncoding(e.to_string()))?;
    let sig: [u8; 64] = sig_bytes
        .try_into()
        .map_err(|_| ManifestError::InvalidEncoding("Ed25519 signature must be 64 bytes".into()))?;
    verify_ed25519_signature(envelope.payload_json.as_bytes(), &sig, public_key)
        .map_err(|e| ManifestError::SignatureInvalid(e.to_string()))?;

    let manifest: PluginIndexManifest = serde_json::from_str(&envelope.payload_json)
        .map_err(|e| ManifestError::MalformedJson(e.to_string()))?;

    if manifest.schema_version != PLUGIN_MANIFEST_SCHEMA_V2 {
        return Err(ManifestError::UnsupportedSchema(manifest.schema_version));
    }
    if manifest.wit_version != WIT_CONTRACT_VERSION {
        return Err(ManifestError::IncompatibleWit {
            expected: WIT_CONTRACT_VERSION.to_string(),
            actual: manifest.wit_version,
        });
    }
    let mut ids = std::collections::HashSet::with_capacity(manifest.plugins.len());
    for entry in &manifest.plugins {
        if !ids.insert(entry.id.as_str()) {
            return Err(ManifestError::DuplicateId(entry.id.clone()));
        }
    }
    Ok(manifest)
}

/// Verifies downloaded `.wasm` bytes against a trusted [`PluginManifestEntry`].
pub fn verify_plugin_wasm_bytes(
    entry: &PluginManifestEntry,
    wasm_bytes: &[u8],
) -> Result<(), ManifestError> {
    if entry.wit_version != WIT_CONTRACT_VERSION {
        return Err(ManifestError::IncompatibleWit {
            expected: WIT_CONTRACT_VERSION.to_string(),
            actual: entry.wit_version.clone(),
        });
    }
    if wasm_bytes.len() > MAX_PLUGIN_WASM_BYTES {
        return Err(ManifestError::SizeLimitExceeded {
            id: entry.id.clone(),
            size: wasm_bytes.len(),
            limit: MAX_PLUGIN_WASM_BYTES,
        });
    }
    let actual_size = wasm_bytes.len() as u64;
    if actual_size != entry.size_bytes {
        return Err(ManifestError::SizeMismatch {
            id: entry.id.clone(),
            expected: entry.size_bytes,
            actual: actual_size,
        });
    }
    let actual_sha256 = hex::encode(Sha256::digest(wasm_bytes));
    if !actual_sha256.eq_ignore_ascii_case(entry.sha256.trim()) {
        return Err(ManifestError::DigestMismatch {
            id: entry.id.clone(),
        });
    }
    Ok(())
}
