pub mod backup;
pub mod error;
pub mod lan_sync;
pub mod manifest;
pub mod pake;
pub mod pin;
pub mod vault;

pub use backup::{
    decrypt_backup, decrypt_backup_with_pbkdf2_iters, detect_format, encrypt_backup_v2,
    encrypt_wire_with_nonce, BackupFormat, ARGON2_ITERATIONS, ARGON2_MEMORY_KIB,
    ARGON2_PARALLELISM, GCM_TAG_BYTES, HEADER_BYTES, IV_BYTES, LEGACY_R34V_MAGIC, MAGIC_BYTES,
    MAX_PLAINTEXT_BYTES, MIN_PASSWORD_CHARS, PBKDF2_V1_ITERATIONS, RAVEN_V1_MAGIC, RAVEN_V2_MAGIC,
    SALT_BYTES,
};
pub use error::CryptoError;
pub use lan_sync::{
    constant_time_eq, decrypt_frame, derive_pairing_session_keys, derive_trusted_session_keys,
    device_fingerprint, encrypt_frame, generate_device_id, generate_pairing_pin, gzip_compress,
    gzip_decompress_bounded, is_pairing_pin, sha256_chunks, EphemeralEcKeyPair, LanSyncSessionKeys,
};
pub use manifest::{verify_ed25519_signature, ED25519_PUBLIC_KEY_LEN, ED25519_SIGNATURE_LEN};
pub use pake::{LanSyncPake, PakeRole, GROUP_BYTES, ROUND1_LEN, ROUND2_LEN, SCALAR_BYTES};
pub use pin::{
    create_pin_record, derive_pin_hash, evaluate_attempt_state, open_attempt_record,
    register_failed_attempt, seal_attempt_record, verify_pin_record, AttemptRecord,
    PinAttemptState, PinRecord, PinVerifyOutcome, ATTEMPT_AAD, KEY_ATTEMPT_RECORD,
    PIN_KDF_CURRENT_ITERATIONS, PIN_KDF_CURRENT_VERSION, PIN_KDF_LEGACY_ITERATIONS,
    PIN_KDF_LEGACY_VERSION,
};
pub use vault::{
    challenge_aad, challenge_storage_key, open_utf8, seal_utf8, session_aad, session_storage_key,
    OsVaultCipher, SoftwareAesGcmVaultCipher, CHALLENGE_AAD_PREFIX, CHALLENGE_KEY_PREFIX,
    SESSION_AAD_PREFIX, SESSION_KEY_PREFIX, SESSION_VAULT_PREFS_NAME, VAULT_IV_LEN,
    VAULT_KEY_LEN, VAULT_MIN_CIPHERTEXT_LEN, VAULT_TAG_LEN,
};

#[cfg(test)]
mod tests {
    use super::*;
    use ed25519_dalek::{Signer, SigningKey};
    use rand::rngs::OsRng;

    #[test]
    fn vault_seal_open_and_aad_isolation() {
        let cipher = SoftwareAesGcmVaultCipher::from_random();
        let aad = session_aad("hanime1");
        let sealed = seal_utf8(&cipher, "cookie=abc123", &aad).expect("seal");
        assert_eq!(open_utf8(&cipher, &sealed, &aad).expect("open").as_str(), "cookie=abc123");
        assert!(open_utf8(&cipher, &sealed, &session_aad("ehentai")).is_err());
        assert!(cipher.decrypt(&[0u8; VAULT_MIN_CIPHERTEXT_LEN - 1], b"aad").is_err());
        assert_eq!(session_storage_key("hanime1"), "vault:v1:hanime1");
        assert_eq!(challenge_storage_key("javmenu"), "challenge:v1:javmenu");
    }

    #[test]
    fn backup_decodes_real_v1_bouncycastle_golden_rvnbk02_and_rvnbk01() {
        let rvnbk02_hex = "52564e424b303200000102030405060708090a0b0c0d0e0f101112131415161718191a1b4d0a2f8bd0bf658777f67f2b43d114333bfc816ee627ea58644cfec1fd1a0a40eb70c228";
        let rvnbk01_hex = "52564e424b303100000102030405060708090a0b0c0d0e0f101112131415161718191a1b36d0e375ab6d70256a2dcb8d23e2f7f13e9d9262194d905dde3f12f1296fac7a8fb12147";
        let expected = br#"{"hello":"raven-v2"}"#;
        let pass = "correct-horse-battery";

        let (fmt2, plain2) = decrypt_backup(&hex::decode(rvnbk02_hex).unwrap(), pass).expect("decrypt rvnbk02");
        assert_eq!(fmt2, BackupFormat::RavenV2);
        assert_eq!(&*plain2, expected);

        let (fmt1, plain1) = decrypt_backup_with_pbkdf2_iters(&hex::decode(rvnbk01_hex).unwrap(), pass, 1000)
            .expect("decrypt rvnbk01");
        assert_eq!(fmt1, BackupFormat::RavenV1);
        assert_eq!(&*plain1, expected);

        // Tampering header magic/salt/iv must fail GCM AAD check.
        let mut tampered = hex::decode(rvnbk02_hex).unwrap();
        tampered[10] ^= 0x01;
        assert!(decrypt_backup(&tampered, pass).is_err());

        // Weak password rejected on export.
        assert!(encrypt_backup_v2(expected, "short").is_err());
    }

    #[test]
    fn backup_v2_roundtrip() {
        let plain = b"{\"schemaVersion\":2,\"items\":[1,2,3]}";
        let wire = encrypt_backup_v2(plain, "strong-backup-passphrase").expect("encrypt");
        assert_eq!(detect_format(&wire), Some(BackupFormat::RavenV2));
        let (fmt, out) = decrypt_backup(&wire, "strong-backup-passphrase").expect("decrypt");
        assert_eq!(fmt, BackupFormat::RavenV2);
        assert_eq!(&*out, plain);
        assert!(decrypt_backup(&wire, "wrong-backup-passphrase").is_err());
    }

    #[test]
    fn pin_kdf_matches_v1_bouncycastle_golden_hashes_and_monotonic_lockout() {
        let salt = hex::decode("a0a1a2a3a4a5a6a7a8a9aaabacadaeaf").unwrap();
        let v1 = derive_pin_hash("246810", &salt, PIN_KDF_LEGACY_VERSION, PIN_KDF_LEGACY_ITERATIONS).unwrap();
        let v2 = derive_pin_hash("246810", &salt, PIN_KDF_CURRENT_VERSION, PIN_KDF_CURRENT_ITERATIONS).unwrap();
        assert_eq!(
            hex::encode(*v1),
            "53b1c1f2b9056fe031ed5d7931e44b016c3b402cfd0f7b35a78e89de261492d3"
        );
        assert_eq!(
            hex::encode(*v2),
            "a12165577e49899f9699eb7f43b918f539be885aefdc50614400c18e47a0f3e5"
        );

        let cipher = SoftwareAesGcmVaultCipher::from_random();
        let (rec, st) = register_failed_attempt(None, 1_000, 5_000, 1, 30_000);
        assert_eq!(st.remaining_lockout_ms, 30_000);
        let sealed = seal_attempt_record(&cipher, &rec).unwrap();
        let reopened = open_attempt_record(&cipher, &sealed).unwrap();
        // Wall-clock rolled back must NOT clear lockout.
        let (still_locked, clear1) = evaluate_attempt_state(&reopened, 0, 10_000);
        assert!(!clear1);
        assert_eq!(still_locked.remaining_lockout_ms, 25_000);
        // Reboot detected (monotonic clock reset below recorded) clears safely.
        let (_, clear2) = evaluate_attempt_state(&reopened, 50_000, 100);
        assert!(clear2);
    }

    #[test]
    fn lan_sync_ecdh_frames_and_bounded_gzip() {
        let a = EphemeralEcKeyPair::generate().unwrap();
        let b = EphemeralEcKeyPair::generate().unwrap();
        let b_pub = b.public_key_der().to_vec();
        let a_pub = a.public_key_der().to_vec();
        let sa = a.compute_shared_secret(&b_pub).unwrap();
        let sb = b.compute_shared_secret(&a_pub).unwrap();
        assert_eq!(*sa, *sb);

        let trust = [0x42u8; 32];
        let transcript = sha256_chunks(&[b"raven-lan-sync-transcript"]);
        let ka = derive_trusted_session_keys(&*sa, &trust, &transcript).unwrap();
        let kb = derive_trusted_session_keys(&*sb, &trust, &transcript).unwrap();
        assert!(constant_time_eq(&ka.session_key, &kb.session_key));
        assert!(ka.trusted_shared_secret.is_none());

        let iv = [7u8; IV_BYTES];
        let ct = encrypt_frame(&ka.session_key, &iv, b"hdr", b"payload").unwrap();
        let pt = decrypt_frame(&kb.session_key, &iv, b"hdr", &ct).unwrap();
        assert_eq!(&*pt, b"payload");
        assert!(decrypt_frame(&kb.session_key, &iv, b"bad", &ct).is_err());

        let gz = gzip_compress(&vec![b'A'; 4096]).unwrap();
        assert_eq!(gzip_decompress_bounded(&gz, 4096).unwrap().len(), 4096);
        assert!(matches!(
            gzip_decompress_bounded(&gz, 1024),
            Err(CryptoError::DecompressionLimitExceeded(1024))
        ));
    }

    #[test]
    fn jpake_matches_rust_peer_and_validates_real_bouncycastle_transcript() {
        let c_nonce = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16u8];
        let s_nonce = [17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32u8];

        // Rust <-> Rust handshake
        let mut client = LanSyncPake::new(PakeRole::Client, "dev1", &c_nonce, "123456").unwrap();
        let mut server = LanSyncPake::new(PakeRole::Server, "dev2", &s_nonce, "123456").unwrap();
        let c_r1 = client.create_round1().unwrap();
        let s_r1 = server.create_round1().unwrap();
        let c_r2 = client.accept_round1("dev2", &s_nonce, &s_r1).unwrap();
        let s_r2 = server.accept_round1("dev1", &c_nonce, &c_r1).unwrap();
        let transcript = sha256_chunks(&[&c_r1, &s_r1, &c_r2, &s_r2]);
        let ck = client.derive_session_keys(&s_r2, &transcript).unwrap();
        let sk = server.derive_session_keys(&c_r2, &transcript).unwrap();
        assert!(constant_time_eq(&ck.session_key, &sk.session_key));
        assert!(constant_time_eq(&ck.client_auth_tag, &sk.client_auth_tag));
        assert!(constant_time_eq(&ck.server_auth_tag, &sk.server_auth_tag));
        assert!(constant_time_eq(
            &ck.trusted_shared_secret.unwrap(),
            &sk.trusted_shared_secret.unwrap()
        ));

        // Verify real BouncyCastle 1.87 Round1 + Round2 ZKPs validate cleanly in Rust!
        let fixture = include_str!("../tests/fixtures/bc_jpake_golden.txt");
        let get_hex = |prefix: &str| {
            let line = fixture.lines().find(|l| l.starts_with(prefix)).expect("fixture line");
            hex::decode(line[prefix.len()..].trim()).expect("valid hex")
        };
        let bc_c_r1 = get_hex("BC_C_R1_HEX=");
        let bc_c_r2 = get_hex("BC_C_R2_HEX=");
        let bc_s_r1 = get_hex("BC_S_R1_HEX=");
        let bc_s_r2 = get_hex("BC_S_R2_HEX=");
        assert_eq!(bc_c_r1.len(), ROUND1_LEN);
        assert_eq!(bc_c_r2.len(), ROUND2_LEN);

        // Full BouncyCastle 1.87 Round1 + Round2 transcript verifies all 6 ZKPs in Rust!
        pake::verify_round1_and_round2_zkps(
            "raven-lan-sync/v2/CLIENT/dev1/AQIDBAUGBwgJCgsMDQ4PEA==",
            &bc_c_r1,
            &bc_c_r2,
            "raven-lan-sync/v2/SERVER/dev2/ERITFBUWFxgZGhscHR4fIA==",
            &bc_s_r1,
            &bc_s_r2,
        )
        .expect("All 6 BouncyCastle 1.87 J-PAKE ZKPs must verify in Rust");

        // Mismatched PIN produces different keying material.
        let mut wrong_pin = LanSyncPake::new(PakeRole::Server, "dev2", &s_nonce, "654321").unwrap();
        let w_r1 = wrong_pin.create_round1().unwrap();
        let mut c2 = LanSyncPake::new(PakeRole::Client, "dev1", &c_nonce, "123456").unwrap();
        let c2_r1 = c2.create_round1().unwrap();
        let c2_r2 = c2.accept_round1("dev2", &s_nonce, &w_r1).unwrap();
        let w_r2 = wrong_pin.accept_round1("dev1", &c_nonce, &c2_r1).unwrap();
        let k1 = c2.calculate_keying_material(&w_r2).unwrap();
        let k2 = wrong_pin.calculate_keying_material(&c2_r2).unwrap();
        assert!(!constant_time_eq(&k1, &k2));
    }

    #[test]
    fn ed25519_manifest_verification() {
        let signing = SigningKey::generate(&mut OsRng);
        let payload = br#"{"schemaVersion":2,"plugins":[]}"#;
        let sig = signing.sign(payload);
        assert!(verify_ed25519_signature(payload, &sig.to_bytes(), signing.verifying_key().as_bytes()).is_ok());
        assert!(verify_ed25519_signature(b"tampered", &sig.to_bytes(), signing.verifying_key().as_bytes()).is_err());
    }
}
