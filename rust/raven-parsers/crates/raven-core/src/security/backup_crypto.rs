//! Encrypted backup wire format: `RVNBK02` (Argon2id), `RVNBK01` and `R34VBK01`
//! (PBKDF2-HMAC-SHA1), all authenticated with AES-256-GCM over the 36-byte header.
use super::kdf::{argon2id_v13, pbkdf2};
use super::zeroize_bytes;
use crate::put_int;
use crate::wire::Reader;
use ring::aead::{Aad, LessSafeKey, Nonce, UnboundKey, AES_256_GCM};

pub const RAVEN_V2_MAGIC: &[u8; 8] = b"RVNBK02\0";
pub const RAVEN_V1_MAGIC: &[u8; 8] = b"RVNBK01\0";
pub const LEGACY_R34V_MAGIC: &[u8; 8] = b"R34VBK01";

pub const SALT_BYTES: usize = 16;
pub const IV_BYTES: usize = 12;
pub const HEADER_BYTES: usize = 8 + SALT_BYTES + IV_BYTES;
pub const GCM_TAG_BYTES: usize = 16;
pub const MAX_PLAINTEXT_BYTES: usize = 16 << 20;
pub const KEY_BYTES: usize = 32;
pub const ARGON2_MEMORY_KIB: u32 = 32 * 1024;
pub const ARGON2_ITERATIONS: u32 = 3;
pub const ARGON2_PARALLELISM: u32 = 1;

const FORMAT_RAVEN_V2: i32 = 0;
const FORMAT_RAVEN_V1: i32 = 1;
pub(super) const FORMAT_LEGACY_R34V: i32 = 2;

const ERR_FORMAT: i32 = 1;
const ERR_AUTH: i32 = 2;
const ERR_OVERSIZED: i32 = 3;

pub(super) fn error(code: i32) -> Vec<u8> {
    let mut out = Vec::with_capacity(8);
    put_int(&mut out, 0);
    put_int(&mut out, code);
    out
}

fn format_id(magic: &[u8]) -> Option<i32> {
    if magic == RAVEN_V2_MAGIC.as_slice() {
        Some(FORMAT_RAVEN_V2)
    } else if magic == RAVEN_V1_MAGIC.as_slice() {
        Some(FORMAT_RAVEN_V1)
    } else if magic == LEGACY_R34V_MAGIC.as_slice() {
        Some(FORMAT_LEGACY_R34V)
    } else {
        None
    }
}

fn derive_key(
    format: i32,
    password: &[u8],
    salt: &[u8],
    pbkdf2_iterations: i32,
) -> Option<Vec<u8>> {
    match format {
        FORMAT_RAVEN_V2 => argon2id_v13(
            password,
            salt,
            ARGON2_MEMORY_KIB,
            ARGON2_ITERATIONS,
            ARGON2_PARALLELISM,
            KEY_BYTES as u32,
        )
        .ok(),
        FORMAT_RAVEN_V1 | FORMAT_LEGACY_R34V => {
            let iterations = u32::try_from(pbkdf2_iterations).ok()?;
            pbkdf2(1, iterations, KEY_BYTES, password, salt)
        }
        _ => None,
    }
}

/// Op 761: encrypt `(magic, salt, iv, iterations, password, plaintext)` into a backup frame.
/// Result: `(ok = 1, wire_bytes)` or `(ok = 0, error_code)`.
pub fn encrypt(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let magic = r.bytes()?;
    let salt = r.bytes()?;
    let iv = r.bytes()?;
    let pbkdf2_iterations = r.int()?;
    let password = r.bytes()?;
    let plaintext = r.bytes()?;
    r.finish()?;

    let Some(format) = format_id(magic) else {
        return Some(error(ERR_FORMAT));
    };
    if salt.len() != SALT_BYTES || iv.len() != IV_BYTES {
        return Some(error(ERR_FORMAT));
    }
    if plaintext.len() > MAX_PLAINTEXT_BYTES {
        return Some(error(ERR_OVERSIZED));
    }
    let mut header = [0u8; HEADER_BYTES];
    header[..8].copy_from_slice(magic);
    header[8..8 + SALT_BYTES].copy_from_slice(salt);
    header[8 + SALT_BYTES..].copy_from_slice(iv);

    let mut key = match derive_key(format, password, salt, pbkdf2_iterations) {
        Some(key) => key,
        None => return Some(error(ERR_FORMAT)),
    };
    let mut buffer = Vec::with_capacity(plaintext.len() + GCM_TAG_BYTES);
    buffer.extend_from_slice(plaintext);
    let result = (|| -> Option<Vec<u8>> {
        let unbound = UnboundKey::new(&AES_256_GCM, &key).ok()?;
        let sealing = LessSafeKey::new(unbound);
        let nonce = Nonce::assume_unique_for_key(iv.try_into().ok()?);
        sealing
            .seal_in_place_append_tag(nonce, Aad::from(&header[..]), &mut buffer)
            .ok()?;
        let mut wire = Vec::with_capacity(HEADER_BYTES + buffer.len());
        wire.extend_from_slice(&header);
        wire.extend_from_slice(&buffer);
        Some(wire)
    })();
    zeroize_bytes(&mut key);
    zeroize_bytes(&mut buffer);

    match result {
        Some(wire) => {
            let mut out = Vec::with_capacity(8 + wire.len());
            put_int(&mut out, 1);
            put_int(&mut out, wire.len() as i32);
            out.extend_from_slice(&wire);
            Some(out)
        }
        None => Some(error(ERR_FORMAT)),
    }
}

/// Op 762: decrypt `(wire_bytes, iterations, password)`.
/// Result: `(ok = 1, format_id, plaintext)` or `(ok = 0, error_code)`.
pub fn decrypt(r: Reader<'_>) -> Option<Vec<u8>> {
    decrypt_with(r, frame)
}

pub(super) fn frame(format: i32, plaintext: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(12 + plaintext.len());
    put_int(&mut out, 1);
    put_int(&mut out, format);
    put_int(&mut out, plaintext.len() as i32);
    out.extend_from_slice(plaintext);
    out
}

pub(super) fn decrypt_with(
    mut r: Reader<'_>,
    authenticated: impl FnOnce(i32, &[u8]) -> Vec<u8>,
) -> Option<Vec<u8>> {
    let wire = r.bytes()?;
    let pbkdf2_iterations = r.int()?;
    let password = r.bytes()?;
    r.finish()?;

    let min_size = HEADER_BYTES + GCM_TAG_BYTES;
    let max_size = MAX_PLAINTEXT_BYTES + HEADER_BYTES + GCM_TAG_BYTES;
    if wire.len() < min_size || wire.len() > max_size {
        return Some(error(ERR_FORMAT));
    }
    let header = &wire[..HEADER_BYTES];
    let Some(format) = format_id(&header[..8]) else {
        return Some(error(ERR_FORMAT));
    };
    let salt = &header[8..8 + SALT_BYTES];
    let iv = &header[8 + SALT_BYTES..HEADER_BYTES];
    let mut key = match derive_key(format, password, salt, pbkdf2_iterations) {
        Some(key) => key,
        None => return Some(error(ERR_FORMAT)),
    };
    let mut sealed = wire[HEADER_BYTES..].to_vec();
    let opened = (|| -> Option<usize> {
        let unbound = UnboundKey::new(&AES_256_GCM, &key).ok()?;
        let opening = LessSafeKey::new(unbound);
        let nonce = Nonce::assume_unique_for_key(iv.try_into().ok()?);
        let plaintext = opening
            .open_in_place(nonce, Aad::from(header), &mut sealed)
            .ok()?;
        Some(plaintext.len())
    })();
    zeroize_bytes(&mut key);
    let out = match opened {
        Some(n) if n > MAX_PLAINTEXT_BYTES => error(ERR_OVERSIZED),
        Some(n) => authenticated(format, &sealed[..n]),
        None => error(ERR_AUTH),
    };
    zeroize_bytes(&mut sealed);
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wire::Reader;

    fn push_bytes(out: &mut Vec<u8>, bytes: &[u8]) {
        put_int(out, bytes.len() as i32);
        out.extend_from_slice(bytes);
    }

    fn encrypt_frame(
        magic: &[u8],
        salt: &[u8],
        iv: &[u8],
        iterations: i32,
        password: &[u8],
        plaintext: &[u8],
    ) -> Vec<u8> {
        let mut input = Vec::new();
        push_bytes(&mut input, magic);
        push_bytes(&mut input, salt);
        push_bytes(&mut input, iv);
        put_int(&mut input, iterations);
        push_bytes(&mut input, password);
        push_bytes(&mut input, plaintext);
        encrypt(Reader(&input)).unwrap()
    }

    fn decrypt_frame(wire: &[u8], iterations: i32, password: &[u8]) -> Vec<u8> {
        let mut input = Vec::new();
        push_bytes(&mut input, wire);
        put_int(&mut input, iterations);
        push_bytes(&mut input, password);
        decrypt(Reader(&input)).unwrap()
    }

    fn parse_encrypt(frame: &[u8]) -> (i32, Vec<u8>) {
        let ok = i32::from_be_bytes(frame[..4].try_into().unwrap());
        if ok == 1 {
            let len = i32::from_be_bytes(frame[4..8].try_into().unwrap()) as usize;
            (ok, frame[8..8 + len].to_vec())
        } else {
            let code = i32::from_be_bytes(frame[4..8].try_into().unwrap());
            (code, Vec::new())
        }
    }

    fn parse_decrypt(frame: &[u8]) -> (i32, i32, Vec<u8>) {
        let ok = i32::from_be_bytes(frame[..4].try_into().unwrap());
        if ok == 1 {
            let format = i32::from_be_bytes(frame[4..8].try_into().unwrap());
            let len = i32::from_be_bytes(frame[8..12].try_into().unwrap()) as usize;
            (ok, format, frame[12..12 + len].to_vec())
        } else {
            let code = i32::from_be_bytes(frame[4..8].try_into().unwrap());
            (code, 0, Vec::new())
        }
    }

    fn v1_roundtrip(password: &[u8], plaintext: &[u8]) -> Vec<u8> {
        let salt = [0x11u8; SALT_BYTES];
        let iv = [0x22u8; IV_BYTES];
        let frame = encrypt_frame(RAVEN_V1_MAGIC, &salt, &iv, 1_000, password, plaintext);
        let (ok, wire) = parse_encrypt(&frame);
        assert_eq!(ok, 1);
        assert_eq!(&wire[..8], RAVEN_V1_MAGIC.as_slice());
        let decrypted = decrypt_frame(&wire, 1_000, password);
        let (ok, format, plain) = parse_decrypt(&decrypted);
        assert_eq!(ok, 1);
        assert_eq!(format, FORMAT_RAVEN_V1);
        assert_eq!(plain, plaintext);
        wire
    }

    #[test]
    fn roundtrips_v2_v1_and_legacy() {
        let password = b"raven-backup-pass!";
        let plaintext = br#"{"schemaVersion":1,"exportedAt":1}"#;
        let salt = [0x11u8; SALT_BYTES];
        let iv = [0x22u8; IV_BYTES];

        let frame = encrypt_frame(RAVEN_V2_MAGIC, &salt, &iv, 1_000, password, plaintext);
        let (ok, wire) = parse_encrypt(&frame);
        assert_eq!(ok, 1);
        assert_eq!(&wire[..8], RAVEN_V2_MAGIC.as_slice());
        assert_eq!(wire.len(), HEADER_BYTES + plaintext.len() + GCM_TAG_BYTES);
        let decrypted = decrypt_frame(&wire, 1_000, password);
        let (ok, format, plain) = parse_decrypt(&decrypted);
        assert_eq!(ok, 1);
        assert_eq!(format, FORMAT_RAVEN_V2);
        assert_eq!(plain, plaintext);

        v1_roundtrip(password, plaintext);

        let frame = encrypt_frame(LEGACY_R34V_MAGIC, &salt, &iv, 1_000, password, plaintext);
        let (ok, wire) = parse_encrypt(&frame);
        assert_eq!(ok, 1);
        assert_eq!(&wire[..8], LEGACY_R34V_MAGIC.as_slice());
        let decrypted = decrypt_frame(&wire, 1_000, password);
        let (ok, format, plain) = parse_decrypt(&decrypted);
        assert_eq!(ok, 1);
        assert_eq!(format, FORMAT_LEGACY_R34V);
        assert_eq!(plain, plaintext);
    }

    #[test]
    fn rejects_wrong_password_and_tampering() {
        let password = b"raven-backup-pass!";
        let plaintext = b"backup payload";
        let wire = v1_roundtrip(password, plaintext);

        let wrong = decrypt_frame(&wire, 1_000, b"wrong-password-123");
        assert_eq!(parse_decrypt(&wrong).0, ERR_AUTH);

        let mut tampered = wire.clone();
        tampered[0] ^= 1;
        let result = decrypt_frame(&tampered, 1_000, password);
        assert_eq!(parse_decrypt(&result).0, ERR_FORMAT);

        for index in [9usize, 25, HEADER_BYTES, wire.len() - 1] {
            let mut tampered = wire.clone();
            tampered[index] ^= 0x40;
            let result = decrypt_frame(&tampered, 1_000, password);
            assert_eq!(parse_decrypt(&result).0, ERR_AUTH);
        }
    }

    #[test]
    fn rejects_truncated_and_oversized_frames() {
        let password = b"raven-backup-pass!";
        let salt = [0x11u8; SALT_BYTES];
        let iv = [0x22u8; IV_BYTES];

        let truncated = decrypt_frame(&[0u8; HEADER_BYTES + GCM_TAG_BYTES - 1], 1_000, password);
        assert_eq!(parse_decrypt(&truncated).0, ERR_FORMAT);

        let mut bad_header = Vec::new();
        push_bytes(&mut bad_header, &[0u8; SALT_BYTES]);
        push_bytes(&mut bad_header, &iv);
        push_bytes(&mut bad_header, &iv);
        put_int(&mut bad_header, 1_000);
        push_bytes(&mut bad_header, password);
        push_bytes(&mut bad_header, b"payload");
        assert_eq!(
            parse_encrypt(&encrypt(Reader(&bad_header)).unwrap()).0,
            ERR_FORMAT
        );

        let oversized = vec![0u8; MAX_PLAINTEXT_BYTES + 1];
        let frame = encrypt_frame(RAVEN_V1_MAGIC, &salt, &iv, 1_000, password, &oversized);
        assert_eq!(parse_encrypt(&frame).0, ERR_OVERSIZED);
    }
}
