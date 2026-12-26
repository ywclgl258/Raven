//! LAN sync primitives: HKDF-SHA256 session derivation (op 765), AES-256-GCM frame
//! sealing (ops 766/767), bounded GZIP (ops 768/769) and digest helpers (op 770).
use super::zeroize_bytes;
use crate::put_int;
use crate::put_text;
use crate::wire::Reader;
use flate2::read::GzDecoder;
use flate2::write::GzEncoder;
use flate2::Compression;
use ring::aead::{Aad, LessSafeKey, Nonce, Tag, UnboundKey, AES_256_GCM};
#[allow(deprecated)]
use ring::constant_time;
use ring::digest;
use ring::hmac;
use std::io::{Read, Write};

const KEY_BYTES: usize = 32;
pub(crate) const IV_BYTES: usize = 12;
pub(crate) const GCM_TAG_BYTES: usize = 16;
const HKDF_DOMAIN: &str = "raven-lan-sync/v2";

const DIGEST_SHA256: i32 = 0;
const DIGEST_DEVICE_FINGERPRINT: i32 = 1;
const DIGEST_CONSTANT_TIME_EQUALS: i32 = 2;

pub(crate) fn valid_device_id(id: &str) -> bool {
    (1..=64).contains(&id.len())
        && id
            .bytes()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, b'-' | b'_'))
}

fn push_bytes(out: &mut Vec<u8>, bytes: &[u8]) {
    put_int(out, bytes.len() as i32);
    out.extend_from_slice(bytes);
}

fn error(message: &str) -> Vec<u8> {
    let mut out = Vec::new();
    put_int(&mut out, 0);
    put_text(&mut out, message);
    out
}

fn ok_bytes(bytes: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(8 + bytes.len());
    put_int(&mut out, 1);
    push_bytes(&mut out, bytes);
    out
}

fn expand(prk: &[u8], mode: &str, purpose: &str, transcript: &[u8]) -> [u8; KEY_BYTES] {
    let mut message = Vec::with_capacity(
        HKDF_DOMAIN.len() + mode.len() + purpose.len() + 2 + transcript.len() + 1,
    );
    message.extend_from_slice(HKDF_DOMAIN.as_bytes());
    message.push(b'/');
    message.extend_from_slice(mode.as_bytes());
    message.push(b'/');
    message.extend_from_slice(purpose.as_bytes());
    message.extend_from_slice(transcript);
    message.push(1);
    let key = hmac::Key::new(hmac::HMAC_SHA256, prk);
    let tag = hmac::sign(&key, &message);
    let mut out = [0u8; KEY_BYTES];
    out.copy_from_slice(tag.as_ref());
    out
}

/// Op 765: `(salt, key_material, transcript_hash, mode, issue_trust)`.
/// Result: `(session_key, client_auth_tag, server_auth_tag, has_trust, trusted_shared_secret)`.
pub fn derive_session_keys(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let salt = r.bytes()?;
    let key_material = r.bytes()?;
    let transcript = r.bytes()?;
    let mode = r.text()?;
    let issue_trust = match r.int()? {
        0 => false,
        1 => true,
        _ => return None,
    };
    r.finish()?;
    derive_keys(salt, key_material, transcript, mode, issue_trust)
}

pub(crate) fn derive_keys(
    salt: &[u8],
    key_material: &[u8],
    transcript: &[u8],
    mode: &str,
    issue_trust: bool,
) -> Option<Vec<u8>> {
    if transcript.len() != KEY_BYTES {
        return None;
    }

    let mut prk = [0u8; KEY_BYTES];
    let extracted = hmac::sign(&hmac::Key::new(hmac::HMAC_SHA256, salt), key_material);
    prk.copy_from_slice(extracted.as_ref());

    let session_key = expand(&prk, mode, "session-key", transcript);
    let client_auth_tag = expand(&prk, mode, "confirm-client", transcript);
    let server_auth_tag = expand(&prk, mode, "confirm-server", transcript);
    let trusted = if issue_trust {
        Some(expand(&prk, mode, "peer-trust", transcript))
    } else {
        None
    };
    zeroize_bytes(&mut prk);

    let mut out = Vec::new();
    push_bytes(&mut out, &session_key);
    push_bytes(&mut out, &client_auth_tag);
    push_bytes(&mut out, &server_auth_tag);
    put_int(&mut out, i32::from(trusted.is_some()));
    push_bytes(
        &mut out,
        trusted.as_ref().map_or(&[], |secret| secret.as_slice()),
    );
    Some(out)
}

/// Shared by individual control frames and streaming media. A caller must supply
/// a fresh IV per seal and the protocol's exact identity/sequence AAD.
pub(crate) struct FrameKey(LessSafeKey);

impl FrameKey {
    pub(crate) fn new(key: &[u8]) -> Option<Self> {
        let key = UnboundKey::new(&AES_256_GCM, key).ok()?;
        Some(Self(LessSafeKey::new(key)))
    }

    pub(crate) fn seal(&self, iv: &[u8], aad: &[u8], buffer: &mut [u8]) -> Option<Tag> {
        let nonce = Nonce::try_assume_unique_for_key(iv).ok()?;
        self.0
            .seal_in_place_separate_tag(nonce, Aad::from(aad), buffer)
            .ok()
    }

    pub(crate) fn open<'a>(
        &self,
        iv: &[u8],
        aad: &[u8],
        buffer: &'a mut [u8],
    ) -> Option<&'a mut [u8]> {
        let nonce = Nonce::try_assume_unique_for_key(iv).ok()?;
        self.0.open_in_place(nonce, Aad::from(aad), buffer).ok()
    }
}

/// Op 766: `(session_key, iv, aad, plaintext)`.
/// Result: `(ok = 1, ciphertext_with_tag)` or `(ok = 0, message)`.
pub fn encrypt_frame(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let key = r.bytes()?;
    let iv = r.bytes()?;
    let aad = r.bytes()?;
    let plaintext = r.bytes()?;
    r.finish()?;
    if key.len() != KEY_BYTES {
        return Some(error("Session key must be 32 bytes"));
    }
    if iv.len() != IV_BYTES {
        return Some(error("GCM IV must be 12 bytes"));
    }

    let mut buffer = plaintext.to_vec();
    Some(
        match FrameKey::new(key).and_then(|key| key.seal(iv, aad, &mut buffer)) {
            Some(tag) => {
                buffer.extend_from_slice(tag.as_ref());
                ok_bytes(&buffer)
            }
            None => {
                zeroize_bytes(&mut buffer);
                error("Frame encryption failed")
            }
        },
    )
}

/// Op 767: `(session_key, iv, aad, ciphertext_with_tag)`.
/// Result: `(ok = 1, plaintext)` or `(ok = 0, message)`.
pub fn decrypt_frame(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let key = r.bytes()?;
    let iv = r.bytes()?;
    let aad = r.bytes()?;
    let ciphertext = r.bytes()?;
    r.finish()?;
    if key.len() != KEY_BYTES {
        return Some(error("Session key must be 32 bytes"));
    }
    if iv.len() != IV_BYTES {
        return Some(error("GCM IV must be 12 bytes"));
    }
    if ciphertext.len() < GCM_TAG_BYTES {
        return Some(error("Ciphertext too short"));
    }

    let mut sealed = ciphertext.to_vec();
    let opened = FrameKey::new(key)
        .and_then(|key| key.open(iv, aad, &mut sealed))
        .map(|plain| ok_bytes(plain));
    zeroize_bytes(&mut sealed);
    Some(opened.unwrap_or_else(|| error("Frame authentication failed")))
}

/// Op 768: `(plaintext)`.
/// Result: `(ok = 1, compressed)` or `(ok = 0, message)`.
pub fn gzip_compress(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let plaintext = r.bytes()?;
    r.finish()?;
    Some(match compress(plaintext) {
        Ok(compressed) => ok_bytes(&compressed),
        Err(_) => error("GZIP compression failed"),
    })
}

pub(crate) fn compress(plaintext: &[u8]) -> std::io::Result<Vec<u8>> {
    let mut encoder = GzEncoder::new(Vec::new(), Compression::default());
    encoder.write_all(plaintext)?;
    encoder.finish()
}

/// Op 769: `(max_plain_bytes, compressed)`.
/// Result: `(ok = 1, plaintext)` or `(ok = 0, message)`.
pub fn gzip_decompress_bounded(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let max_plain_bytes = r.int()?;
    let compressed = r.bytes()?;
    r.finish()?;
    if max_plain_bytes < 0 {
        return Some(error("Invalid maximum plaintext size"));
    }
    let max_plain_bytes = max_plain_bytes as usize;

    Some(match decompress(compressed, max_plain_bytes) {
        Ok(mut plain) => {
            let result = ok_bytes(&plain);
            zeroize_bytes(&mut plain);
            result
        }
        Err(message) => error(&message),
    })
}

pub(crate) fn decompress(compressed: &[u8], max_plain_bytes: usize) -> Result<Vec<u8>, String> {
    let mut decoder = GzDecoder::new(compressed);
    let mut plaintext = Vec::new();
    let mut buffer = [0u8; 8 * 1024];
    loop {
        match decoder.read(&mut buffer) {
            Ok(0) => break,
            Ok(read) => {
                if plaintext.len() + read > max_plain_bytes {
                    zeroize_bytes(&mut plaintext);
                    return Err(format!(
                        "Decompressed sync snapshot exceeds size limit ({max_plain_bytes} bytes)"
                    ));
                }
                plaintext.extend_from_slice(&buffer[..read]);
            }
            Err(_) => {
                zeroize_bytes(&mut plaintext);
                return Err("Invalid GZIP stream".to_owned());
            }
        }
    }
    Ok(plaintext)
}

/// Op 770: mode 0 `(chunk_count, chunks...)`, mode 1 `(device_id)`, mode 2 `(a, b)`.
#[allow(deprecated)]
pub fn digest(mut r: Reader<'_>) -> Option<Vec<u8>> {
    match r.int()? {
        DIGEST_SHA256 => {
            let count = r.count()?;
            let mut context = digest::Context::new(&digest::SHA256);
            for _ in 0..count {
                context.update(r.bytes()?);
            }
            r.finish()?;
            let hash = context.finish();
            let mut out = Vec::with_capacity(4 + hash.as_ref().len());
            push_bytes(&mut out, hash.as_ref());
            Some(out)
        }
        DIGEST_DEVICE_FINGERPRINT => {
            let device_id = r.text()?;
            r.finish()?;
            let hash = digest::digest(&digest::SHA256, device_id.trim().as_bytes());
            let bytes = hash.as_ref();
            let fingerprint = format!(
                "{:02X}{:02X}-{:02X}{:02X}",
                bytes[0], bytes[1], bytes[2], bytes[3]
            );
            let mut out = Vec::new();
            put_text(&mut out, &fingerprint);
            Some(out)
        }
        DIGEST_CONSTANT_TIME_EQUALS => {
            let a = r.bytes()?;
            let b = r.bytes()?;
            r.finish()?;
            let equal = constant_time::verify_slices_are_equal(a, b).is_ok();
            let mut out = Vec::with_capacity(4);
            put_int(&mut out, i32::from(equal));
            Some(out)
        }
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hex(text: &str) -> Vec<u8> {
        let digits: Vec<u8> = text
            .bytes()
            .filter(|b| !b.is_ascii_whitespace())
            .map(|b| match b {
                b'0'..=b'9' => b - b'0',
                b'a'..=b'f' => b - b'a' + 10,
                b'A'..=b'F' => b - b'A' + 10,
                _ => panic!("invalid hex digit"),
            })
            .collect();
        let (pairs, remainder) = digits.as_chunks::<2>();
        assert!(remainder.is_empty());
        pairs.iter().map(|pair| (pair[0] << 4) | pair[1]).collect()
    }

    fn derive(mode: &str, issue_trust: bool) -> (Vec<u8>, Option<Vec<u8>>) {
        let transcript: Vec<u8> = (0..32).collect();
        let mut input = Vec::new();
        push_bytes(&mut input, b"salt");
        push_bytes(&mut input, b"key-material");
        push_bytes(&mut input, &transcript);
        put_text(&mut input, mode);
        put_int(&mut input, i32::from(issue_trust));
        let out = derive_session_keys(Reader(&input)).unwrap();
        let mut r = Reader(&out);
        let session_key = r.bytes().unwrap().to_vec();
        let client_tag = r.bytes().unwrap().to_vec();
        let server_tag = r.bytes().unwrap().to_vec();
        let has_trust = r.int().unwrap();
        let trusted = r.bytes().unwrap().to_vec();
        r.finish().unwrap();
        assert_eq!(session_key.len(), 32);
        assert_eq!(client_tag.len(), 32);
        assert_eq!(server_tag.len(), 32);
        assert_eq!(has_trust, i32::from(issue_trust));
        if issue_trust {
            assert_eq!(trusted.len(), 32);
            (session_key, Some(trusted))
        } else {
            assert!(trusted.is_empty());
            (session_key, None)
        }
    }

    #[test]
    fn hkdf_matches_reference_vectors_with_and_without_trust_secret() {
        let (session_key, trusted) = derive("pin-jpake", true);
        assert_eq!(
            session_key,
            hex("319f2460 4573b2e2 21a8daf3 a091043c 1c915412 aca774c9 bb378259 21321598")
        );
        assert_eq!(
            trusted.unwrap(),
            hex("a0a4dfdc 02bc7d75 1f3faeff 175df5e2 65cb2949 a873ba67 1915682e 372c71b9")
        );

        let (session_key, trusted) = derive("trusted-ecdh", false);
        assert_eq!(
            session_key,
            hex("f17823a9 ad049c87 7217ec1b 06351585 5dbff694 7d621b03 8bd65289 91a3411d")
        );
        assert!(trusted.is_none());
    }

    #[test]
    fn hkdf_rejects_short_transcript() {
        let mut input = Vec::new();
        push_bytes(&mut input, b"salt");
        push_bytes(&mut input, b"key-material");
        push_bytes(&mut input, &[0u8; 31]);
        put_text(&mut input, "pin-jpake");
        put_int(&mut input, 1);
        assert!(derive_session_keys(Reader(&input)).is_none());
    }

    fn encrypt(key: &[u8], iv: &[u8], aad: &[u8], plaintext: &[u8]) -> Vec<u8> {
        let mut input = Vec::new();
        push_bytes(&mut input, key);
        push_bytes(&mut input, iv);
        push_bytes(&mut input, aad);
        push_bytes(&mut input, plaintext);
        encrypt_frame(Reader(&input)).unwrap()
    }

    fn decrypt(key: &[u8], iv: &[u8], aad: &[u8], ciphertext: &[u8]) -> (i32, Vec<u8>, String) {
        let mut input = Vec::new();
        push_bytes(&mut input, key);
        push_bytes(&mut input, iv);
        push_bytes(&mut input, aad);
        push_bytes(&mut input, ciphertext);
        let out = decrypt_frame(Reader(&input)).unwrap();
        let mut r = Reader(&out);
        let ok = r.int().unwrap();
        if ok == 1 {
            let plaintext = r.bytes().unwrap().to_vec();
            r.finish().unwrap();
            (1, plaintext, String::new())
        } else {
            let message = r.text().unwrap().to_owned();
            r.finish().unwrap();
            (0, Vec::new(), message)
        }
    }

    #[test]
    fn aes_gcm_roundtrips_and_rejects_tampered_aad_and_tag() {
        let key = [0x11u8; 32];
        let iv = [0x22u8; 12];
        let aad = b"1|5|1|c1|s1";
        let plaintext = b"Raven encrypted sync snapshot";

        let frame = encrypt(&key, &iv, aad, plaintext);
        let mut r = Reader(&frame);
        assert_eq!(r.int().unwrap(), 1);
        let ciphertext = r.bytes().unwrap().to_vec();
        assert_eq!(ciphertext.len(), plaintext.len() + GCM_TAG_BYTES);

        let (ok, decrypted, _) = decrypt(&key, &iv, aad, &ciphertext);
        assert_eq!(ok, 1);
        assert_eq!(decrypted, plaintext);

        let (ok, _, message) = decrypt(&key, &iv, b"1|5|2|c1|s1", &ciphertext);
        assert_eq!(ok, 0);
        assert!(!message.is_empty());

        let mut tampered = ciphertext.clone();
        *tampered.last_mut().unwrap() ^= 0xFF;
        let (ok, _, _) = decrypt(&key, &iv, aad, &tampered);
        assert_eq!(ok, 0);

        let (ok, _, _) = decrypt(&key, &iv, aad, &[0u8; 15]);
        assert_eq!(ok, 0);
    }

    fn compress(plaintext: &[u8]) -> Vec<u8> {
        let mut input = Vec::new();
        push_bytes(&mut input, plaintext);
        let out = gzip_compress(Reader(&input)).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int().unwrap(), 1);
        let compressed = r.bytes().unwrap().to_vec();
        r.finish().unwrap();
        compressed
    }

    fn decompress(max_plain: i32, compressed: &[u8]) -> (i32, Vec<u8>, String) {
        let mut input = Vec::new();
        put_int(&mut input, max_plain);
        push_bytes(&mut input, compressed);
        let out = gzip_decompress_bounded(Reader(&input)).unwrap();
        let mut r = Reader(&out);
        let ok = r.int().unwrap();
        if ok == 1 {
            let plaintext = r.bytes().unwrap().to_vec();
            r.finish().unwrap();
            (1, plaintext, String::new())
        } else {
            let message = r.text().unwrap().to_owned();
            r.finish().unwrap();
            (0, Vec::new(), message)
        }
    }

    #[test]
    fn gzip_roundtrips_and_rejects_bombs() {
        let sample = format!("Raven-Sync-Chunk-{}", "A".repeat(200)).into_bytes();
        let compressed = compress(&sample);
        let (ok, plaintext, _) = decompress(4096, &compressed);
        assert_eq!(ok, 1);
        assert_eq!(plaintext, sample);

        let (ok, _, message) = decompress(32, &compressed);
        assert_eq!(ok, 0);
        assert!(message.contains("exceeds size limit"));

        let (ok, _, _) = decompress(-1, &compressed);
        assert_eq!(ok, 0);

        let (ok, _, _) = decompress(4096, b"not a gzip stream");
        assert_eq!(ok, 0);
    }

    #[test]
    fn digest_helpers_match_expected_values() {
        let mut input = Vec::new();
        put_int(&mut input, 0);
        put_int(&mut input, 2);
        push_bytes(&mut input, b"hello ");
        push_bytes(&mut input, b"world");
        let out = digest(Reader(&input)).unwrap();
        let mut r = Reader(&out);
        assert_eq!(
            r.bytes().unwrap(),
            hex("b94d27b9 934d3e08 a52e52d7 da7dabfa c484efe3 7a5380ee 9088f7ac e2efcde9")
        );
        r.finish().unwrap();

        let mut input = Vec::new();
        put_int(&mut input, 1);
        put_text(&mut input, "  abc  ");
        let out = digest(Reader(&input)).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.text().unwrap(), "BA78-16BF");
        r.finish().unwrap();

        let mut input = Vec::new();
        put_int(&mut input, 2);
        push_bytes(&mut input, b"same");
        push_bytes(&mut input, b"same");
        let out = digest(Reader(&input)).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int().unwrap(), 1);
        r.finish().unwrap();

        let mut input = Vec::new();
        put_int(&mut input, 2);
        push_bytes(&mut input, b"same");
        push_bytes(&mut input, b"diff");
        let out = digest(Reader(&input)).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int().unwrap(), 0);
        r.finish().unwrap();
    }
}
