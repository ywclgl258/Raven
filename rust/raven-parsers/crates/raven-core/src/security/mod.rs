//! Pure Rust key derivation and encrypted backup wire format. Passwords, derived
//! keys and intermediate blocks are wiped with volatile writes before returning.
pub mod backup_crypto;
pub mod kdf;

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
        _ => None,
    };
    // The JNI input buffer holds passwords and plaintext; wipe it after dispatch.
    zeroize_bytes(data);
    output
}
