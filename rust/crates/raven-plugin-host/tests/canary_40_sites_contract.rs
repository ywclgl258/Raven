use std::collections::{BTreeMap, BTreeSet};
use std::path::{Path, PathBuf};

use ed25519_dalek::{Signer, SigningKey};
use raven_plugin_host::{
    verify_plugin_wasm_bytes, verify_signed_manifest, PluginIndexManifest, PluginManifestEntry,
    SignedPluginManifest, WasmPluginHost, WitMediaKind, PLUGIN_MANIFEST_SCHEMA_V2,
    TARGET_PLUGIN_WASM_BYTES, WIT_CONTRACT_VERSION,
};
#[path = "../../../tools/site_manifest.rs"]
mod site_manifest;
use site_manifest::parse_site_manifest_entries;
use sha2::{Digest, Sha256};

fn repo_root() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .and_then(Path::parent)
        .and_then(Path::parent)
        .expect("workspace repo root")
        .to_path_buf()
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

#[test]
fn canary_live_sites_match_staged_manifest_and_verify_ed25519_bundle() {
    let root = repo_root();
    let entries = parse_site_manifest_entries(&root);
    let ids: BTreeSet<_> = entries.iter().map(|(id, _)| id.as_str()).collect();
    assert_eq!(ids.len(), entries.len(), "duplicate SiteManifest IDs");
    let index: serde_json::Value = serde_json::from_slice(
        &std::fs::read(root.join("app/src/main/assets/site-base-index.json")).unwrap(),
    )
    .unwrap();
    let base = index["entries"].as_array().unwrap();
    let all_ids: BTreeSet<_> = base
        .iter()
        .map(|entry| entry["id"].as_str().unwrap())
        .collect();
    assert_eq!(all_ids.len(), base.len(), "duplicate base index IDs");
    let active: BTreeSet<_> = base
        .iter()
        .filter(|e| e["status"] == "active")
        .map(|entry| entry["id"].as_str().unwrap())
        .collect();
    assert_eq!(ids, active, "SiteManifest does not match active base index");
    let staged = root.join("shared/core-bridge/build/generated/wasm-plugins/v2-plugins");
    let files: BTreeSet<_> = std::fs::read_dir(&staged)
        .expect("run scripts/stage-wasm-plugins.ps1 -BuildMissing first")
        .map(|item| item.unwrap().file_name().into_string().unwrap())
        .filter(|name| name.to_lowercase().ends_with(".wasm"))
        .collect();
    assert_eq!(
        files,
        ids.iter().map(|id| format!("{id}.wasm")).collect(),
        "missing or unexpected staged components"
    );
    let catalog = std::fs::read_to_string(staged.join("manifest.sha256")).expect("staged manifest");
    assert_eq!(catalog.lines().count(), entries.len(), "manifest length");

    let host = WasmPluginHost::new().expect("create host");
    let mut manifest_entries = Vec::with_capacity(entries.len());
    let mut wasm_blobs = BTreeMap::new();
    let mut counts = BTreeMap::<String, usize>::new();

    for ((site_id, group), row) in entries.iter().zip(catalog.lines()) {
        let wasm_path = staged.join(format!("{site_id}.wasm"));
        let bytes = std::fs::read(&wasm_path)
            .unwrap_or_else(|e| panic!("failed reading {}: {e}", wasm_path.display()));
        assert!(
            bytes.len() < TARGET_PLUGIN_WASM_BYTES,
            "site {site_id} exceeds budget: {} >= {TARGET_PLUGIN_WASM_BYTES}",
            bytes.len()
        );

        let sha256 = hex::encode(Sha256::digest(&bytes));
        assert_eq!(
            row,
            format!("{sha256}  {site_id}.wasm  {}  {group}", bytes.len()),
            "wrong ID, type, length or digest in staged manifest"
        );
        let summary = host.load_component(&bytes).unwrap_or_else(|e| {
            panic!("failed loading {site_id} from {}: {e}", wasm_path.display())
        });
        assert_eq!(summary.id, *site_id, "plugin id mismatch for {site_id}");

        let desc = host.descriptor(site_id).expect("descriptor present");
        let expected_kind = expected_kind_for_group(group);
        assert_eq!(
            desc.primary_kind, expected_kind,
            "kind mismatch for {site_id}"
        );
        assert!(
            desc.base_url.starts_with("https://"),
            "non-HTTPS base_url for {site_id}"
        );
        assert!(
            !desc.allowed_hosts.is_empty(),
            "empty allowed_hosts for {site_id}"
        );
        if site_id == "exhentai" {
            assert_eq!(desc.account_bucket, "ehentai");
        }
        if site_id == "copynovel" {
            assert_eq!(desc.account_bucket, "mangacopy");
        }

        manifest_entries.push(PluginManifestEntry {
            id: desc.id.clone(),
            name: desc.name.clone(),
            version: desc.version.clone(),
            primary_kind: summary.primary_kind,
            wit_version: WIT_CONTRACT_VERSION.to_string(),
            wasm_url: format!("https://example.invalid/wasm/v2/{site_id}.wasm"),
            sha256,
            size_bytes: bytes.len() as u64,
        });
        wasm_blobs.insert(site_id.clone(), bytes);
        *counts.entry(group.clone()).or_insert(0) += 1;
    }

    assert_eq!(counts.get("VIDEO").copied(), Some(13));
    assert_eq!(counts.get("COMIC").copied(), Some(6));
    assert_eq!(counts.get("SERIAL_COMIC").copied(), Some(6));
    assert_eq!(counts.get("PHOTO").copied(), Some(11));
    assert_eq!(counts.get("AUDIO").copied(), Some(1));
    assert_eq!(counts.get("NOVEL").copied(), Some(2));

    // Sign and verify full staged manifest with ephemeral Ed25519 key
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

    let verified = verify_signed_manifest(&signed, &pubkey_bytes).expect("verify staged manifest");
    assert_eq!(verified.plugins.len(), entries.len());
    for entry in &verified.plugins {
        let blob = wasm_blobs.get(&entry.id).expect("wasm blob");
        verify_plugin_wasm_bytes(entry, blob).expect("verify plugin sha256 & size");
    }

    // Tampered byte must fail closed
    let first = &verified.plugins[0];
    let isolated = WasmPluginHost::new().expect("create isolated host");
    let bytes = wasm_blobs.get(&first.id).unwrap();
    let mut substituted = first.clone();
    substituted.id = "cospie".into();
    assert!(isolated
        .load_component_verified(&substituted, bytes)
        .is_err());
    assert!(isolated.descriptor(&first.id).is_err());
    substituted = first.clone();
    substituted.primary_kind = "UNKNOWN".into();
    assert!(isolated
        .load_component_verified(&substituted, bytes)
        .is_err());
    assert!(isolated.descriptor(&first.id).is_err());
    isolated.load_component_verified(first, bytes).unwrap();
    assert!(isolated.descriptor(&first.id).is_ok());

    let mut tampered = wasm_blobs.get(&first.id).expect("first blob").clone();
    tampered[0] ^= 0xFF;
    assert!(verify_plugin_wasm_bytes(first, &tampered).is_err());
}
