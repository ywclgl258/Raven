use std::collections::BTreeMap;
use std::path::{Path, PathBuf};

use ed25519_dalek::{Signer, SigningKey};
use raven_plugin_host::{
    verify_plugin_wasm_bytes, verify_signed_manifest, PluginIndexManifest, PluginManifestEntry,
    SignedPluginManifest, WasmPluginHost, WitMediaKind, PLUGIN_MANIFEST_SCHEMA_V2,
    TARGET_PLUGIN_WASM_BYTES, WIT_CONTRACT_VERSION,
};
use regex::Regex;
use sha2::{Digest, Sha256};

fn repo_root() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .and_then(Path::parent)
        .and_then(Path::parent)
        .expect("workspace repo root")
        .to_path_buf()
}

fn crate_dir_for_site_id(site_id: &str) -> &str {
    match site_id {
        "4khd" => "fourkhd",
        "4kup" => "fourkup",
        "javguru" => "jav_guru",
        other => other,
    }
}

fn expected_kind_for_group(group: &str) -> WitMediaKind {
    match group {
        "VIDEO" => WitMediaKind::Video,
        "COMIC" => WitMediaKind::Comic,
        "SERIAL_COMIC" => WitMediaKind::SerialComic,
        "PHOTO" => WitMediaKind::Photo,
        "AUDIO" => WitMediaKind::Audio,
        "NOVEL" => WitMediaKind::Novel,
        other => panic!("unknown SiteGroup: {other}"),
    }
}

fn parse_site_manifest_entries(root: &Path) -> Vec<(String, String)> {
    let site_id_src = std::fs::read_to_string(
        root.join("core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt"),
    )
    .expect("read SiteModels.kt");
    let id_re = Regex::new(r#"val\s+([A-Z0-9_]+)\s*=\s*SiteId\(\s*"([^"]+)"\s*\)"#).expect("id regex");
    let mut enum_to_id = BTreeMap::new();
    for cap in id_re.captures_iter(&site_id_src) {
        enum_to_id.insert(cap[1].to_string(), cap[2].to_string());
    }

    let manifest_src = std::fs::read_to_string(
        root.join("core/model/src/main/kotlin/com/raven/app/core/model/SiteManifest.kt"),
    )
    .expect("read SiteManifest.kt");
    let entry_re = Regex::new(r#"entry\(\s*SiteId\.([A-Z0-9_]+)\s*,\s*SiteGroup\.([A-Z_]+)"#)
        .expect("entry regex");
    let mut entries = Vec::new();
    for cap in entry_re.captures_iter(&manifest_src) {
        let enum_name = &cap[1];
        let group = cap[2].to_string();
        let site_id = enum_to_id
            .get(enum_name)
            .cloned()
            .unwrap_or_else(|| panic!("SiteId.{enum_name} missing in SiteModels.kt"));
        entries.push((site_id, group));
    }
    entries
}

fn locate_wasm(root: &Path, crate_name: &str) -> PathBuf {
    let file_name = format!("{crate_name}.wasm");
    let candidates = [
        root.join("rust/plugins").join(crate_name).join("target/wasm32-wasip2/release").join(&file_name),
        root.join("rust/target/wasm-wp42/wasm32-wasip2/release").join(&file_name),
        root.join("rust/target/wasm-wp43/wasm32-wasip2/release").join(&file_name),
        root.join("rust/target/wasm-wp44/wasm32-wasip2/release").join(&file_name),
    ];
    for candidate in &candidates {
        if candidate.is_file() {
            return candidate.clone();
        }
    }
    let manifest = root.join("rust/plugins").join(crate_name).join("Cargo.toml");
    let target_dir = root.join("rust/target/wasm-canary");
    let status = std::process::Command::new("cargo")
        .args(["build", "--manifest-path"])
        .arg(&manifest)
        .args(["--target", "wasm32-wasip2", "--release", "--target-dir"])
        .arg(&target_dir)
        .status()
        .expect("spawn cargo build for missing plugin wasm");
    assert!(status.success(), "cargo build failed for plugin {crate_name}");
    target_dir.join("wasm32-wasip2/release").join(&file_name)
}

#[test]
fn canary_all_40_live_sites_match_manifest_and_verify_ed25519_bundle() {
    let root = repo_root();
    let entries = parse_site_manifest_entries(&root);
    assert_eq!(entries.len(), 40, "expected exactly 40 live sites in SiteManifest.kt");

    let host = WasmPluginHost::new().expect("create host");
    let mut manifest_entries = Vec::with_capacity(entries.len());
    let mut wasm_blobs = BTreeMap::new();
    let mut counts = BTreeMap::<String, usize>::new();

    for (site_id, group) in &entries {
        let crate_name = crate_dir_for_site_id(site_id);
        let wasm_path = locate_wasm(&root, crate_name);
        let bytes = std::fs::read(&wasm_path)
            .unwrap_or_else(|e| panic!("failed reading {}: {e}", wasm_path.display()));
        assert!(
            bytes.len() < TARGET_PLUGIN_WASM_BYTES,
            "site {site_id} exceeds budget: {} >= {TARGET_PLUGIN_WASM_BYTES}",
            bytes.len()
        );

        let summary = host
            .load_component(&bytes)
            .unwrap_or_else(|e| panic!("failed loading {site_id} from {}: {e}", wasm_path.display()));
        assert_eq!(summary.id, *site_id, "plugin id mismatch for {crate_name}");

        let desc = host.descriptor(site_id).expect("descriptor present");
        let expected_kind = expected_kind_for_group(group);
        assert_eq!(desc.primary_kind, expected_kind, "kind mismatch for {site_id}");
        assert!(desc.base_url.starts_with("https://"), "non-HTTPS base_url for {site_id}");
        assert!(!desc.allowed_hosts.is_empty(), "empty allowed_hosts for {site_id}");
        if site_id == "exhentai" {
            assert_eq!(desc.account_bucket, "ehentai");
        }
        if site_id == "copynovel" {
            assert_eq!(desc.account_bucket, "mangacopy");
        }

        let sha256 = hex::encode(Sha256::digest(&bytes));
        manifest_entries.push(PluginManifestEntry {
            id: desc.id.clone(),
            name: desc.name.clone(),
            version: desc.version.clone(),
            primary_kind: format!("{:?}", desc.primary_kind),
            wit_version: WIT_CONTRACT_VERSION.to_string(),
            wasm_url: format!("https://example.invalid/wasm/v2/{site_id}.wasm"),
            sha256,
            size_bytes: bytes.len() as u64,
        });
        wasm_blobs.insert(site_id.clone(), bytes);
        *counts.entry(group.clone()).or_insert(0) += 1;
    }

    assert_eq!(counts.get("VIDEO").copied(), Some(14));
    assert_eq!(counts.get("COMIC").copied(), Some(6));
    assert_eq!(counts.get("SERIAL_COMIC").copied(), Some(6));
    assert_eq!(counts.get("PHOTO").copied(), Some(11));
    assert_eq!(counts.get("AUDIO").copied(), Some(1));
    assert_eq!(counts.get("NOVEL").copied(), Some(2));

    // Sign and verify full 40-site manifest with ephemeral Ed25519 key
    let manifest = PluginIndexManifest {
        schema_version: PLUGIN_MANIFEST_SCHEMA_V2,
        wit_version: WIT_CONTRACT_VERSION.to_string(),
        generated_at_ms: 1_795_910_400_000,
        plugins: manifest_entries,
    };
    let raw_manifest = serde_json::to_vec(&manifest).expect("serialize manifest");
    let signing_key = SigningKey::from_bytes(&[0x42u8; 32]);
    let pubkey_bytes = signing_key.verifying_key().to_bytes();
    let signature_hex = hex::encode(signing_key.sign(&raw_manifest).to_bytes());
    let signed = SignedPluginManifest {
        payload_json: String::from_utf8(raw_manifest).expect("utf8 manifest"),
        signature_hex,
    };

    let verified = verify_signed_manifest(&signed, &pubkey_bytes).expect("verify 40-site manifest");
    assert_eq!(verified.plugins.len(), 40);
    for entry in &verified.plugins {
        let blob = wasm_blobs.get(&entry.id).expect("wasm blob");
        verify_plugin_wasm_bytes(entry, blob).expect("verify plugin sha256 & size");
    }

    // Tampered byte must fail closed
    let first = &verified.plugins[0];
    let mut tampered = wasm_blobs.get(&first.id).expect("first blob").clone();
    tampered[0] ^= 0xFF;
    assert!(verify_plugin_wasm_bytes(first, &tampered).is_err());
}
