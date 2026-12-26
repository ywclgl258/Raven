use std::fs;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::{SystemTime, UNIX_EPOCH};

use ed25519_dalek::{Signer, SigningKey};
use rand::rngs::OsRng;
use rand::RngCore;
use raven_plugin_host::{
    verify_plugin_wasm_bytes, verify_signed_manifest, PluginIndexManifest, PluginManifestEntry,
    SignedPluginManifest, WasmPluginHost, MAX_PLUGIN_WASM_BYTES, PLUGIN_MANIFEST_SCHEMA_V2,
    TARGET_PLUGIN_WASM_BYTES, WIT_CONTRACT_VERSION,
};
use sha2::{Digest, Sha256};

#[derive(Debug, Clone)]
pub struct PackOptions {
    pub plugin_dirs: Vec<PathBuf>,
    pub out_dir: PathBuf,
    pub base_url: String,
    pub signing_key_file: Option<PathBuf>,
    pub optimize: bool,
    pub strict_size: bool,
}

#[derive(Debug, Clone)]
pub struct PackSummary {
    pub manifest: PluginIndexManifest,
    pub index_path: PathBuf,
    pub signed_index_path: Option<PathBuf>,
    pub warnings: Vec<String>,
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis().min(i64::MAX as u128) as i64)
        .unwrap_or(0)
}

/// Generates an Ed25519 keypair and writes hex-encoded key files.
/// Never prints secret key material.
pub fn generate_keypair(out_key: &Path, out_pub: &Path) -> Result<(), String> {
    let mut seed = [0u8; 32];
    OsRng.fill_bytes(&mut seed);
    let signing_key = SigningKey::from_bytes(&seed);
    let verifying_bytes = signing_key.verifying_key().to_bytes();

    if let Some(parent) = out_key.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent).map_err(|e| format!("Failed to create key dir: {e}"))?;
        }
    }
    if let Some(parent) = out_pub.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent).map_err(|e| format!("Failed to create pubkey dir: {e}"))?;
        }
    }

    fs::write(out_key, hex::encode(seed))
        .map_err(|e| format!("Failed to write signing key file: {e}"))?;
    fs::write(out_pub, hex::encode(verifying_bytes))
        .map_err(|e| format!("Failed to write public key file: {e}"))?;
    Ok(())
}

pub fn load_signing_key(path: &Path) -> Result<SigningKey, String> {
    let raw = fs::read_to_string(path).map_err(|e| format!("Failed to read signing key: {e}"))?;
    let bytes = hex::decode(raw.trim()).map_err(|_| "Signing key must be 64 hex chars".to_string())?;
    let arr: [u8; 32] = bytes
        .try_into()
        .map_err(|_| "Signing key must be exactly 32 bytes".to_string())?;
    Ok(SigningKey::from_bytes(&arr))
}

pub fn load_public_key(path: &Path) -> Result<[u8; 32], String> {
    let raw = fs::read_to_string(path).map_err(|e| format!("Failed to read public key: {e}"))?;
    let bytes = hex::decode(raw.trim()).map_err(|_| "Public key must be 64 hex chars".to_string())?;
    bytes
        .try_into()
        .map_err(|_| "Public key must be exactly 32 bytes".to_string())
}

fn find_built_wasm(plugin_dir: &Path) -> Result<PathBuf, String> {
    let release_dir = plugin_dir.join("target/wasm32-wasip2/release");
    let entries = fs::read_dir(&release_dir).map_err(|e| {
        format!(
            "Failed to read WASM output dir {}: {e}",
            release_dir.display()
        )
    })?;
    let mut candidates = Vec::new();
    for entry in entries.flatten() {
        let path = entry.path();
        if path.is_file() && path.extension().and_then(|e| e.to_str()) == Some("wasm") {
            candidates.push(path);
        }
    }
    candidates.sort();
    candidates
        .into_iter()
        .next()
        .ok_or_else(|| format!("No .wasm output found in {}", release_dir.display()))
}

fn try_wasm_opt(wasm_path: &Path) -> (Vec<u8>, Option<String>) {
    let opt_out = wasm_path.with_extension("opt.wasm");
    let status = Command::new("wasm-opt")
        .args(["-Oz", "--strip-debug"])
        .arg(wasm_path)
        .arg("-o")
        .arg(&opt_out)
        .status();
    match status {
        Ok(s) if s.success() => {
            let bytes = fs::read(&opt_out);
            let _ = fs::remove_file(&opt_out);
            match bytes {
                Ok(b) => (b, None),
                Err(e) => (
                    fs::read(wasm_path).unwrap_or_default(),
                    Some(format!("wasm-opt output unreadable, keeping original: {e}")),
                ),
            }
        }
        Ok(s) => {
            let _ = fs::remove_file(&opt_out);
            (
                fs::read(wasm_path).unwrap_or_default(),
                Some(format!(
                    "wasm-opt exited with {s} (may not support component model); keeping original stripped wasm"
                )),
            )
        }
        Err(_) => (
            fs::read(wasm_path).unwrap_or_default(),
            Some("wasm-opt not found in PATH; keeping rustc release-stripped wasm".to_string()),
        ),
    }
}

pub fn build_and_pack(options: &PackOptions) -> Result<PackSummary, String> {
    if options.plugin_dirs.is_empty() {
        return Err("At least one --plugin directory is required".to_string());
    }

    let wasm_out_dir = options.out_dir.join("wasm");
    let manifest_dir = wasm_out_dir.join("v2");
    fs::create_dir_all(&manifest_dir)
        .map_err(|e| format!("Failed to create manifest output dir: {e}"))?;

    let host = WasmPluginHost::new().map_err(|e| format!("Failed to init WasmPluginHost: {e}"))?;
    let mut entries = Vec::with_capacity(options.plugin_dirs.len());
    let mut warnings = Vec::new();
    let base_url = options.base_url.trim_end_matches('/');

    for plugin_dir in &options.plugin_dirs {
        let manifest_path = plugin_dir.join("Cargo.toml");
        if !manifest_path.is_file() {
            return Err(format!("Missing Cargo.toml at {}", manifest_path.display()));
        }

        let status = Command::new("cargo")
            .args([
                "build",
                "--manifest-path",
                &manifest_path.to_string_lossy(),
                "--target",
                "wasm32-wasip2",
                "--release",
            ])
            .status()
            .map_err(|e| format!("Failed to run cargo build for {}: {e}", plugin_dir.display()))?;
        if !status.success() {
            return Err(format!(
                "cargo build failed for {} with status {status}",
                plugin_dir.display()
            ));
        }

        let wasm_src = find_built_wasm(plugin_dir)?;
        let wasm_bytes = if options.optimize {
            let (bytes, warn) = try_wasm_opt(&wasm_src);
            if let Some(w) = warn {
                warnings.push(w);
            }
            if bytes.is_empty() {
                fs::read(&wasm_src).map_err(|e| format!("Failed to read wasm: {e}"))?
            } else {
                bytes
            }
        } else {
            fs::read(&wasm_src).map_err(|e| format!("Failed to read wasm: {e}"))?
        };

        if wasm_bytes.len() > MAX_PLUGIN_WASM_BYTES {
            return Err(format!(
                "Plugin at {} exceeds MAX_PLUGIN_WASM_BYTES ({} > {} bytes)",
                plugin_dir.display(),
                wasm_bytes.len(),
                MAX_PLUGIN_WASM_BYTES
            ));
        }

        let summary = host
            .load_component(&wasm_bytes)
            .map_err(|e| format!("Built wasm failed host validation: {e}"))?;

        if wasm_bytes.len() > TARGET_PLUGIN_WASM_BYTES {
            let msg = format!(
                "Plugin '{}' size {} bytes exceeds 150 KB target ({TARGET_PLUGIN_WASM_BYTES} bytes)",
                summary.id,
                wasm_bytes.len()
            );
            if options.strict_size {
                return Err(msg);
            }
            warnings.push(msg);
        }

        let sha256 = hex::encode(Sha256::digest(&wasm_bytes));
        let dst = wasm_out_dir.join(format!("{}.wasm", summary.id));
        fs::write(&dst, &wasm_bytes)
            .map_err(|e| format!("Failed to copy wasm to {}: {e}", dst.display()))?;

        let entry = PluginManifestEntry {
            id: summary.id.clone(),
            name: summary.name,
            version: summary.version,
            primary_kind: summary.primary_kind,
            wit_version: WIT_CONTRACT_VERSION.to_string(),
            wasm_url: format!("{base_url}/{}.wasm", summary.id),
            sha256,
            size_bytes: wasm_bytes.len() as u64,
        };
        verify_plugin_wasm_bytes(&entry, &wasm_bytes)
            .map_err(|e| format!("Self-verification failed for '{}': {e}", entry.id))?;
        entries.push(entry);
    }

    entries.sort_by(|a, b| a.id.cmp(&b.id));
    let manifest = PluginIndexManifest {
        schema_version: PLUGIN_MANIFEST_SCHEMA_V2,
        wit_version: WIT_CONTRACT_VERSION.to_string(),
        generated_at_ms: now_epoch_ms(),
        plugins: entries,
    };

    let payload_json = serde_json::to_string_pretty(&manifest)
        .map_err(|e| format!("Failed to serialize manifest: {e}"))?;
    let index_path = manifest_dir.join("index.json");
    fs::write(&index_path, &payload_json)
        .map_err(|e| format!("Failed to write {}: {e}", index_path.display()))?;

    let signed_index_path = if let Some(key_file) = options.signing_key_file.as_deref() {
        let signing_key = load_signing_key(key_file)?;
        let sig = signing_key.sign(payload_json.as_bytes());
        let envelope = SignedPluginManifest {
            payload_json,
            signature_hex: hex::encode(sig.to_bytes()),
        };
        let pub_bytes = signing_key.verifying_key().to_bytes();
        verify_signed_manifest(&envelope, &pub_bytes)
            .map_err(|e| format!("Signed manifest self-check failed: {e}"))?;
        let signed_path = manifest_dir.join("index.signed.json");
        let signed_json = serde_json::to_string_pretty(&envelope)
            .map_err(|e| format!("Failed to serialize signed manifest: {e}"))?;
        fs::write(&signed_path, signed_json)
            .map_err(|e| format!("Failed to write {}: {e}", signed_path.display()))?;
        Some(signed_path)
    } else {
        None
    };

    Ok(PackSummary {
        manifest,
        index_path,
        signed_index_path,
        warnings,
    })
}

/// Offline full verification of a signed `index.signed.json`, SHA-256 digests, and Wasmtime load.
pub fn verify_bundle(
    signed_manifest_path: &Path,
    pub_key_file: &Path,
    wasm_dir: &Path,
) -> Result<PluginIndexManifest, String> {
    let raw = fs::read_to_string(signed_manifest_path)
        .map_err(|e| format!("Failed to read signed manifest: {e}"))?;
    let envelope: SignedPluginManifest = serde_json::from_str(&raw)
        .map_err(|e| format!("Failed to parse signed manifest JSON: {e}"))?;
    let pub_key = load_public_key(pub_key_file)?;
    let manifest = verify_signed_manifest(&envelope, &pub_key)
        .map_err(|e| format!("Manifest signature verification failed: {e}"))?;

    let host = WasmPluginHost::new().map_err(|e| format!("Failed to init WasmPluginHost: {e}"))?;
    for entry in &manifest.plugins {
        let wasm_path = wasm_dir.join(format!("{}.wasm", entry.id));
        let wasm_bytes = fs::read(&wasm_path)
            .map_err(|e| format!("Failed to read {}: {e}", wasm_path.display()))?;
        host.load_component_verified(entry, &wasm_bytes)
            .map_err(|e| format!("Plugin '{}' failed verification: {e}", entry.id))?;
    }
    Ok(manifest)
}
