use std::path::PathBuf;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};

use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Nonce};
use ed25519_dalek::{Signer, SigningKey};
use raven_plugin_host::{
    is_host_allowed, kit, resolve_account_bucket, verify_plugin_wasm_bytes, verify_signed_manifest,
    HostHttpRequest, HostHttpResponse, ManifestError, PluginHttpTransport, PluginIndexManifest,
    PluginManifestEntry, PluginErrorCode, SignedPluginManifest, TransportError, WasmPluginHost,
    PLUGIN_MANIFEST_SCHEMA_V2, TARGET_PLUGIN_WASM_BYTES, WIT_CONTRACT_VERSION,
};
use sha2::{Digest, Sha256};

fn unique_temp_dir(label: &str) -> PathBuf {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .expect("clock")
        .as_nanos();
    std::env::temp_dir().join(format!("raven_plugin_host_{label}_{nanos}"))
}

#[test]
fn host_kit_html_regex_base62_js_json_and_crypto() {
    assert_eq!(
        kit::normalize_url("  https://Example.COM/path#frag "),
        "https://example.com/path"
    );
    assert_eq!(
        kit::resolve_url("https://example.com/a/b", "../c#frag").as_deref(),
        Some("https://example.com/c")
    );
    assert_eq!(
        kit::decode_html_entities("A &amp; B &#65; &#x42; &lt;tag&gt;"),
        "A & B A B <tag>"
    );
    assert_eq!(kit::encode_path_segment(".."), "%2E%2E");
    assert_eq!(kit::encode_path_segment("a b"), "a%20b");
    assert_eq!(
        kit::deduplicate_image_ext("https://cdn.test/1.webp.webp?t=1"),
        "https://cdn.test/1.webp?t=1"
    );

    let html = r#"<html><body><h1 class="title">  Raven  &nbsp; <b>v2</b>  </h1><a class="link" href="/g/1">one</a><a class="link" href="/g/2">two</a></body></html>"#;
    assert_eq!(
        kit::html_select_first_text(html, "h1.title").as_deref(),
        Some("Raven v2")
    );
    assert_eq!(
        kit::html_select_attr(html, "a.link", "href"),
        vec!["/g/1", "/g/2"]
    );

    assert_eq!(
        kit::regex_find(r"id=(\d+)", "https://x.test/?id=42", 1).as_deref(),
        Some("42")
    );
    assert!(kit::regex_find(&"a".repeat(kit::MAX_REGEX_PATTERN_BYTES + 1), "aaa", 0).is_none());

    // Dean Edwards Base62 unpack
    let packed = r#"eval(function(p,a,c,k,e,d){return p}('0 1 = "2";',3,3,'const|msg|hello'.split('|'),0,{}))"#;
    assert_eq!(kit::base62_unpack(packed), r#"const msg = "hello";"#);
    assert_eq!(kit::base62_unpack_all(packed).len(), 1);

    let js = r#"var flashvars = { title: "a}b", nested: { id: 9 } }; const token = "abc\u0041";"#;
    assert_eq!(
        kit::js_extract_brace_object(js, "flashvars").as_deref(),
        Some(r#"{ title: "a}b", nested: { id: 9 } }"#)
    );
    assert_eq!(kit::js_extract_string_var(js, "token").as_deref(), Some("abcA"));

    let json = r#"{"a":{"b":[{"name":"渡鸦","count":7,"ok":true}]}}"#;
    assert_eq!(kit::json_get_string(json, "a.b.0.name").as_deref(), Some("渡鸦"));
    assert_eq!(kit::json_get_i64(json, "a.b.0.count"), Some(7));
    assert_eq!(kit::json_get_bool(json, "a.b.0.ok"), Some(true));
    assert_eq!(kit::json_get_string(json, "/a/b/0/name").as_deref(), Some("渡鸦"));

    assert_eq!(kit::md5_hex("abc"), "900150983cd24fb0d6963f7d28e17f72");
    assert_eq!(
        kit::sha256_hex("abc"),
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    );
    assert_eq!(kit::hmac_sha256_hex("key", "msg").len(), 64);

    let key = [7u8; 32];
    let nonce = [3u8; 12];
    let aad = b"raven-host-kit";
    let cipher = Aes256Gcm::new_from_slice(&key).unwrap();
    let ct = cipher
        .encrypt(Nonce::from_slice(&nonce), Payload { msg: b"secret".as_ref(), aad })
        .unwrap();
    assert_eq!(
        kit::aes256_gcm_decrypt(&key, &nonce, &ct, aad).as_deref(),
        Some(b"secret".as_slice())
    );
    assert!(kit::aes256_gcm_decrypt(&key, &nonce, &ct, b"wrong").is_none());
}

#[test]
fn host_allowlist_and_shared_account_buckets() {
    let allowed = vec!["example.com".to_string()];
    let media = vec!["cdn.example.org".to_string()];
    assert!(is_host_allowed("https://example.com/a", &allowed, &media));
    assert!(is_host_allowed("https://sub.example.com/a", &allowed, &media));
    assert!(is_host_allowed("https://cdn.example.org/1.jpg", &allowed, &media));
    assert!(!is_host_allowed("https://evilexample.com/a", &allowed, &media));
    assert!(!is_host_allowed("https://other.test/a", &allowed, &media));
    assert!(!is_host_allowed("file:///etc/passwd", &allowed, &media));

    assert_eq!(resolve_account_bucket("exhentai", "exhentai"), "ehentai");
    assert_eq!(resolve_account_bucket("copynovel", "copynovel"), "mangacopy");
    assert_eq!(resolve_account_bucket("hanime1", ""), "hanime1");
}

#[test]
fn signed_manifest_and_wasm_verification_fail_closed() {
    let signing_key = SigningKey::from_bytes(&[11u8; 32]);
    let verifying_key = signing_key.verifying_key().to_bytes();
    let fake_wasm = b"\x00asm\x01\x00\x00\x00payload";
    let wasm_sha = hex::encode(Sha256::digest(fake_wasm));

    let entry = PluginManifestEntry {
        id: "sample-echo".to_string(),
        name: "Sample".to_string(),
        version: "1.0.0".to_string(),
        primary_kind: "COMIC".to_string(),
        wit_version: WIT_CONTRACT_VERSION.to_string(),
        wasm_url: "https://example.com/sample.wasm".to_string(),
        sha256: wasm_sha,
        size_bytes: fake_wasm.len() as u64,
    };
    let manifest = PluginIndexManifest {
        schema_version: PLUGIN_MANIFEST_SCHEMA_V2,
        wit_version: WIT_CONTRACT_VERSION.to_string(),
        generated_at_ms: 1_700_000_000_000,
        plugins: vec![entry.clone()],
    };
    let payload_json = serde_json::to_string(&manifest).unwrap();
    let sig = signing_key.sign(payload_json.as_bytes());
    let envelope = SignedPluginManifest {
        payload_json: payload_json.clone(),
        signature_hex: hex::encode(sig.to_bytes()),
    };

    let verified = verify_signed_manifest(&envelope, &verifying_key).expect("valid manifest");
    assert_eq!(verified.plugins.len(), 1);
    verify_plugin_wasm_bytes(&entry, fake_wasm).expect("valid wasm bytes");

    let mut duplicate = manifest.clone();
    duplicate.plugins.push(entry.clone());
    let duplicate_json = serde_json::to_string(&duplicate).unwrap();
    let duplicate_env = SignedPluginManifest {
        signature_hex: hex::encode(signing_key.sign(duplicate_json.as_bytes()).to_bytes()),
        payload_json: duplicate_json,
    };
    assert!(matches!(
        verify_signed_manifest(&duplicate_env, &verifying_key),
        Err(ManifestError::DuplicateId(_))
    ));

    // Tampered manifest rejected
    let mut bad_env = envelope.clone();
    bad_env.payload_json = payload_json.replace("Sample", "Evil");
    assert!(matches!(
        verify_signed_manifest(&bad_env, &verifying_key),
        Err(ManifestError::SignatureInvalid(_))
    ));

    // Wrong key rejected
    let wrong_key = SigningKey::from_bytes(&[99u8; 32]).verifying_key().to_bytes();
    assert!(matches!(
        verify_signed_manifest(&envelope, &wrong_key),
        Err(ManifestError::SignatureInvalid(_))
    ));

    // Tampered wasm bytes rejected
    let mut bad_wasm = fake_wasm.to_vec();
    bad_wasm[0] ^= 0xFF;
    assert!(matches!(
        verify_plugin_wasm_bytes(&entry, &bad_wasm),
        Err(ManifestError::DigestMismatch { .. })
    ));

    // Wrong schema version rejected
    let mut old_manifest = manifest;
    old_manifest.schema_version = 1;
    let old_json = serde_json::to_string(&old_manifest).unwrap();
    let old_sig = signing_key.sign(old_json.as_bytes());
    assert!(matches!(
        verify_signed_manifest(
            &SignedPluginManifest {
                payload_json: old_json,
                signature_hex: hex::encode(old_sig.to_bytes()),
            },
            &verifying_key,
        ),
        Err(ManifestError::UnsupportedSchema(1))
    ));
}

struct MockHttp {
    calls: AtomicUsize,
}

impl PluginHttpTransport for MockHttp {
    fn send(&self, req: &HostHttpRequest) -> Result<HostHttpResponse, TransportError> {
        self.calls.fetch_add(1, Ordering::SeqCst);
        let packed = r#"eval(function(p,a,c,k,e,d){return p}('{&quot;0&quot;:&quot;1-2&quot;}',3,3,'subtitle|packed|ok'.split('|'),0,{}))"#;
        let html = format!(
            r#"<html><body><h1 class="title">  Raven &amp; Friends </h1><div id="meta" data-packed="{packed}"></div></body></html>"#
        );
        Ok(HostHttpResponse {
            status: 200,
            final_url: req.url.clone(),
            headers: vec![("content-type".to_string(), "text/html".to_string())],
            body: html.into_bytes(),
        })
    }
}

#[test]
fn sample_echo_wit_v1_end_to_end_cache_and_sandbox() {
    let wasm_path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../../shared/core-bridge/build/generated/wasm/sample_echo.wasm");
    let bytes = std::fs::read(&wasm_path).expect("read sample_echo.wasm");
    assert!(
        bytes.len() < TARGET_PLUGIN_WASM_BYTES,
        "sample_echo.wasm exceeded 150 KB budget: {} bytes",
        bytes.len()
    );

    let cache_dir = unique_temp_dir("cwasm_cache");
    let mock_http = Arc::new(MockHttp {
        calls: AtomicUsize::new(0),
    });

    // Cold compile writes .cwasm cache
    {
        let host = WasmPluginHost::with_options(
            Some(cache_dir.clone()),
            Some(mock_http.clone()),
            None,
        )
        .expect("host");
        let (summary, metrics) = host.load_component_with_metrics(&bytes).expect("cold load");
        assert_eq!(summary.id, "sample-echo");
        assert_eq!(summary.primary_kind, "COMIC");
        assert!(!metrics.cache_hit);

        let reply = host
            .ping("sample-echo", "https://Example.COM/path#frag")
            .expect("ping");
        let expected_hash = hex::encode(Sha256::digest(b"https://example.com/path"));
        assert_eq!(reply, format!("echo|https://example.com/path|{expected_hash}"));

        // Allowed host succeeds via Host Kit + mock HTTP
        let home = host
            .call_load_home("sample-echo", "en", None)
            .expect("no trap")
            .expect("home ok");
        assert_eq!(home.sections[0].items[0].title, "Raven & Friends");
        assert_eq!(
            home.sections[0].items[0].subtitle.as_deref(),
            Some("packed-ok")
        );
        assert_eq!(mock_http.calls.load(Ordering::SeqCst), 1);

        // Disallowed host blocked by host sandbox without touching transport
        let blocked = host
            .call_load_home("sample-echo", "forbidden-host-test", None)
            .expect("no trap")
            .expect_err("must block evil.invalid");
        assert_eq!(blocked.code, PluginErrorCode::HostNotAllowed);
        assert_eq!(mock_http.calls.load(Ordering::SeqCst), 1);

        let cookies = host
            .call_default_cookies("sample-echo", "example.com")
            .expect("default cookies");
        assert_eq!(cookies, vec![("nw".to_string(), "1".to_string())]);
    }

    // Warm load from fresh host instance hits disk cache
    {
        let host = WasmPluginHost::with_options(Some(cache_dir.clone()), None, None).expect("host");
        let (_, metrics) = host.load_component_with_metrics(&bytes).expect("warm load");
        assert!(metrics.cache_hit, "expected disk cache hit on second host");
        eprintln!("Warm .cwasm load time: {:.3} ms", metrics.compile_or_load_ms);
    }

    // Corrupted .cwasm gracefully falls back to cold compile
    for entry in std::fs::read_dir(&cache_dir).expect("read cache dir") {
        let p = entry.expect("entry").path();
        if p.extension().and_then(|e| e.to_str()) == Some("cwasm") {
            std::fs::write(&p, b"CORRUPTED_GARBAGE").expect("corrupt cache");
        }
    }
    {
        let host = WasmPluginHost::with_options(Some(cache_dir.clone()), None, None).expect("host");
        let (summary, metrics) = host
            .load_component_with_metrics(&bytes)
            .expect("fallback cold load");
        assert_eq!(summary.id, "sample-echo");
        assert!(!metrics.cache_hit);
    }

    let _ = std::fs::remove_dir_all(&cache_dir);
}
