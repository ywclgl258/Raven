//! Pure Rust key derivation and encrypted backup wire format. Passwords, derived
//! keys and intermediate blocks are wiped with volatile writes before returning.
pub(crate) mod aes_cbc;
mod app_lock;
mod auth_policy;
pub mod backup_crypto;
pub(crate) mod backup_import;
mod cookie_import;
pub mod jpake;
pub mod kdf;
mod lan_address;
pub mod lan_sync;
pub mod manifest;

use crate::wire::Reader;
use std::sync::atomic::{compiler_fence, Ordering};

/// Overwrite `buf` with zeros in a way the optimizer cannot elide.
pub(crate) fn zeroize_bytes(buf: &mut [u8]) {
    for byte in buf {
        // SAFETY: `byte` is a valid, exclusively borrowed byte of `buf`.
        unsafe { std::ptr::write_volatile(byte, 0) };
    }
    compiler_fence(Ordering::SeqCst);
}

pub fn run(kind: i32, data: &mut [u8]) -> Option<Vec<u8>> {
    let output = match kind {
        780 => app_lock::run(Reader(data)),
        781 => lan_address::run(Reader(data)),
        782 => cookie_import::run(Reader(data)),
        783 => auth_policy::run(Reader(data)),
        760 => kdf::run(Reader(data)),
        761 => backup_crypto::encrypt(Reader(data)),
        762 => backup_crypto::decrypt(Reader(data)),
        765 => lan_sync::derive_session_keys(Reader(data)),
        766 => lan_sync::encrypt_frame(Reader(data)),
        767 => lan_sync::decrypt_frame(Reader(data)),
        768 => lan_sync::gzip_compress(Reader(data)),
        769 => lan_sync::gzip_decompress_bounded(Reader(data)),
        770 => lan_sync::digest(Reader(data)),
        771 => manifest::run(Reader(data)),
        772 => jpake::start_round1(Reader(data)),
        773 => jpake::accept_round1(Reader(data)),
        774 => jpake::derive_keying_material(Reader(data)),
        775 => jpake::close_session(Reader(data)),
        779 => aes_cbc::run(Reader(data)),
        776 => backup_import::import(Reader(data)),
        #[cfg(feature = "sqlite")]
        777 => crate::database::mutations::restore::run(Reader(data)),
        #[cfg(feature = "sqlite")]
        778 => backup_import::prepared::run(Reader(data)),
        _ => None,
    };
    // The JNI input buffer holds passwords and plaintext; wipe it after dispatch.
    zeroize_bytes(data);
    output
}

#[test]
fn cbc_interop_accepts_jce_lengths_and_rejects_truncation() {
    use crate::{put_int, wire::Reader};
    use aes::cipher::{block_padding::Pkcs7, BlockModeEncrypt, KeyIvInit};
    let key = [7u8; 32];
    let iv = [42u8; 16];
    let mut data = [0u8; 48];
    data[..17].copy_from_slice(b"media-stream-test");
    let ct = cbc::Encryptor::<aes::Aes256>::new(&key.into(), &iv.into())
        .encrypt_padded::<Pkcs7>(&mut data, 17)
        .unwrap();
    let decode = |bytes: &[u8]| {
        let mut req = Vec::new();
        put_int(&mut req, 1);
        for part in [key.as_slice(), iv.as_slice(), bytes] {
            put_int(&mut req, part.len() as i32);
            req.extend_from_slice(part);
        }
        let out = run(779, &mut req).unwrap();
        assert!(req.iter().all(|b| *b == 0));
        Reader(&out).bytes().unwrap().to_vec()
    };
    assert_eq!(decode(ct), b"media-stream-test");
    assert!(decode(&ct[1..]).is_empty());
    data[15] ^= 15;
    assert!(decode(&data[..32]).is_empty());
}
