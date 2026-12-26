use std::fs;
use std::path::PathBuf;
use std::time::{SystemTime, UNIX_EPOCH};

use plugin_pack::{build_and_pack, generate_keypair, verify_bundle, PackOptions};

fn unique_temp_dir(label: &str) -> PathBuf {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .expect("clock")
        .as_nanos();
    std::env::temp_dir().join(format!("raven_plugin_pack_{label}_{nanos}"))
}

#[test]
fn packs_signs_verifies_sample_echo_and_detects_tampering() {
    let temp = unique_temp_dir("e2e");
    fs::create_dir_all(&temp).expect("mkdir");
    let key_file = temp.join("ed25519.key");
    let pub_file = temp.join("ed25519.pub");
    let out_dir = temp.join("dist");
    let plugin_dir = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../plugins/sample-echo");

    generate_keypair(&key_file, &pub_file).expect("keygen");
    let summary = build_and_pack(&PackOptions {
        plugin_dirs: vec![plugin_dir],
        out_dir: out_dir.clone(),
        base_url: "https://cdn.example.test/wasm".to_string(),
        signing_key_file: Some(key_file),
        optimize: false,
        strict_size: true,
    })
    .expect("build_and_pack");

    assert_eq!(summary.manifest.plugins.len(), 1);
    assert_eq!(summary.manifest.plugins[0].id, "sample-echo");
    let signed_path = summary.signed_index_path.expect("signed manifest path");
    let wasm_dir = out_dir.join("wasm");

    let verified = verify_bundle(&signed_path, &pub_file, &wasm_dir).expect("verify bundle");
    assert_eq!(verified.plugins.len(), 1);

    // Tampering a copied .wasm must fail verification.
    let wasm_file = wasm_dir.join("sample-echo.wasm");
    let mut bytes = fs::read(&wasm_file).expect("read wasm");
    bytes[10] ^= 0xFF;
    fs::write(&wasm_file, &bytes).expect("tamper wasm");
    assert!(verify_bundle(&signed_path, &pub_file, &wasm_dir).is_err());

    let _ = fs::remove_dir_all(&temp);
}
