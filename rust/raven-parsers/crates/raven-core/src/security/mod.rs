//! Pure Rust key derivation and encrypted backup wire format. Passwords, derived
//! keys and intermediate blocks are wiped with volatile writes before returning.
pub mod backup_crypto;
pub mod jpake;
pub mod kdf;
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
        _ => None,
    };
    // The JNI input buffer holds passwords and plaintext; wipe it after dispatch.
    zeroize_bytes(data);
    output
}
