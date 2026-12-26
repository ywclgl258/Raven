//! C ABI over `raven-core::facade` for iOS, desktop and C/C++ hosts.
//!
//! Every entry point catches panics, validates raw pointers and lengths, and
//! reports status codes instead of unwinding across the FFI boundary. Buffers
//! returned through `out_ptr`/`out_len` are owned by the caller and must be
//! released with [`raven_bytes_free`].

#![deny(unsafe_op_in_unsafe_fn)]

mod lansync;
mod scheduling;
pub use lansync::*;
use raven_core::facade;
pub use scheduling::*;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr;

/// Operation completed and produced a buffer (possibly empty).
pub const RAVEN_OK: i32 = 0;
/// Operation is unsupported or has no result.
pub const RAVEN_EMPTY: i32 = 1;
/// A required pointer or length argument was invalid.
pub const RAVEN_INVALID_ARG: i32 = -1;
/// The operation panicked and was contained at the boundary.
pub const RAVEN_PANIC: i32 = -2;

/// Store an owned buffer in the caller's output pair.
///
/// Empty buffers are represented as `(null, 0)` so freeing them is a no-op.
///
/// # Safety
/// `out_ptr` and `out_len` must be valid, non-null pointers for writes.
unsafe fn write_output(bytes: Vec<u8>, out_ptr: *mut *mut u8, out_len: *mut usize) {
    if bytes.is_empty() {
        // SAFETY: guaranteed non-null and writable by the caller.
        unsafe {
            *out_ptr = ptr::null_mut();
            *out_len = 0;
        }
        return;
    }
    let boxed = bytes.into_boxed_slice();
    let len = boxed.len();
    let ptr = Box::into_raw(boxed) as *mut u8;
    // SAFETY: guaranteed non-null and writable by the caller.
    unsafe {
        *out_ptr = ptr;
        *out_len = len;
    }
}

/// Read a caller-provided byte region into a slice.
///
/// # Safety
/// When `len > 0`, `ptr` must point to `len` readable bytes that stay valid for
/// the duration of the returned slice.
unsafe fn input_slice<'a>(ptr: *const u8, len: usize) -> &'a [u8] {
    if len == 0 {
        &[]
    } else {
        // SAFETY: `len > 0` and the caller guarantees `ptr` covers `len` bytes.
        unsafe { std::slice::from_raw_parts(ptr, len) }
    }
}

/// Return the facade ABI version.
///
/// # Safety
/// This function takes no pointers and is always safe to call across FFI.
#[no_mangle]
pub unsafe extern "C" fn raven_abi_version() -> u32 {
    facade::abi_version()
}

/// Free a buffer previously returned through an `out_ptr`/`out_len` pair.
///
/// Passing `(null, 0)` (or any null pointer / zero length) is a safe no-op.
///
/// # Safety
/// `ptr` must be null, or a pointer returned by this library with the exact
/// `len` reported alongside it, and it must not be freed twice.
#[no_mangle]
pub unsafe extern "C" fn raven_bytes_free(ptr: *mut u8, len: usize) {
    if ptr.is_null() || len == 0 {
        return;
    }
    let _ = catch_unwind(AssertUnwindSafe(|| {
        // SAFETY: `ptr` and `len` came from `Box::<[u8]>::into_raw` in `write_output`.
        let slice = std::ptr::slice_from_raw_parts_mut(ptr, len);
        drop(unsafe { Box::<[u8]>::from_raw(slice) });
    }));
}

/// Run one numbered operation (V1 tuple) and return its encoded result.
///
/// # Safety
/// `input_ptr` must point to `input_len` readable bytes when `input_len > 0`;
/// `out_ptr` and `out_len` must be non-null and writable. The returned buffer
/// must be released with [`raven_bytes_free`].
#[no_mangle]
pub unsafe extern "C" fn raven_run_op(
    kind: i32,
    input_ptr: *const u8,
    input_len: usize,
    argument: i64,
    limit: i32,
    ascending: u8,
    out_ptr: *mut *mut u8,
    out_len: *mut usize,
) -> i32 {
    if out_ptr.is_null() || out_len.is_null() {
        return RAVEN_INVALID_ARG;
    }
    // SAFETY: both output pointers are non-null and writable.
    unsafe {
        *out_ptr = ptr::null_mut();
        *out_len = 0;
    }
    if input_len > 0 && input_ptr.is_null() {
        return RAVEN_INVALID_ARG;
    }
    let result = catch_unwind(AssertUnwindSafe(|| {
        // Copy the input: the core may wipe it (security ops) and the caller's
        // buffer is const, so it must never be mutated in place.
        // SAFETY: `input_ptr` covers `input_len` bytes when non-empty.
        let mut input = unsafe { input_slice(input_ptr, input_len) }.to_vec();
        facade::execute_op(kind, &mut input, argument, limit, ascending != 0)
    }));
    match result {
        Ok(Some(bytes)) => {
            // SAFETY: both output pointers are non-null and writable.
            unsafe { write_output(bytes, out_ptr, out_len) };
            RAVEN_OK
        }
        Ok(None) => RAVEN_EMPTY,
        Err(_) => RAVEN_PANIC,
    }
}

/// Run one V2 request frame and return the encoded result frame.
///
/// # Safety
/// `frame_ptr` must point to `frame_len` readable bytes when `frame_len > 0`;
/// `out_ptr` and `out_len` must be non-null and writable. The returned buffer
/// must be released with [`raven_bytes_free`].
#[no_mangle]
pub unsafe extern "C" fn raven_dispatch_v2(
    frame_ptr: *const u8,
    frame_len: usize,
    out_ptr: *mut *mut u8,
    out_len: *mut usize,
) -> i32 {
    if out_ptr.is_null() || out_len.is_null() {
        return RAVEN_INVALID_ARG;
    }
    // SAFETY: both output pointers are non-null and writable.
    unsafe {
        *out_ptr = ptr::null_mut();
        *out_len = 0;
    }
    if frame_len > 0 && frame_ptr.is_null() {
        return RAVEN_INVALID_ARG;
    }
    let result = catch_unwind(AssertUnwindSafe(|| {
        // SAFETY: `frame_ptr` covers `frame_len` bytes when non-empty.
        let frame = unsafe { input_slice(frame_ptr, frame_len) };
        facade::dispatch_v2(frame)
    }));
    match result {
        Ok(bytes) => {
            // SAFETY: both output pointers are non-null and writable.
            unsafe { write_output(bytes, out_ptr, out_len) };
            RAVEN_OK
        }
        Err(_) => RAVEN_PANIC,
    }
}

/// Cancel one in-flight V2 request and return its encoded result frame.
///
/// # Safety
/// `out_ptr` and `out_len` must be non-null and writable. The returned buffer
/// must be released with [`raven_bytes_free`].
#[no_mangle]
pub unsafe extern "C" fn raven_cancel_v2(
    request_id: i64,
    out_ptr: *mut *mut u8,
    out_len: *mut usize,
) -> i32 {
    if out_ptr.is_null() || out_len.is_null() {
        return RAVEN_INVALID_ARG;
    }
    // SAFETY: both output pointers are non-null and writable.
    unsafe {
        *out_ptr = ptr::null_mut();
        *out_len = 0;
    }
    match catch_unwind(AssertUnwindSafe(|| facade::cancel_v2(request_id))) {
        Ok(Some(bytes)) => {
            // SAFETY: both output pointers are non-null and writable.
            unsafe { write_output(bytes, out_ptr, out_len) };
            RAVEN_OK
        }
        Ok(None) => RAVEN_EMPTY,
        Err(_) => RAVEN_PANIC,
    }
}

/// Open one streaming V2 HTTP/HTTPS transport.
///
/// Returns a positive stream handle on success, or `0` on failure, invalid
/// arguments or panic.
///
/// # Safety
/// Each pointer must point to its stated number of readable bytes when the
/// matching length is non-zero.
#[no_mangle]
pub unsafe extern "C" fn raven_http_open_v2(
    packet_ptr: *const u8,
    packet_len: usize,
    roots_ptr: *const u8,
    roots_len: usize,
    body_ptr: *const u8,
    body_len: usize,
) -> i64 {
    if (packet_len > 0 && packet_ptr.is_null())
        || (roots_len > 0 && roots_ptr.is_null())
        || (body_len > 0 && body_ptr.is_null())
    {
        return 0;
    }
    let opened = catch_unwind(AssertUnwindSafe(|| {
        // SAFETY: each pointer covers its length when non-empty.
        let packet = unsafe { input_slice(packet_ptr, packet_len) };
        // SAFETY: each pointer covers its length when non-empty.
        let roots = unsafe { input_slice(roots_ptr, roots_len) };
        // SAFETY: `body_ptr` covers `body_len` bytes when non-empty.
        let body = unsafe { input_slice(body_ptr, body_len) }.to_vec();
        facade::http_open_v2(packet, roots, body)
    }));
    match opened {
        Ok(Ok(handle)) => i64::try_from(handle).unwrap_or(0),
        Ok(Err(_)) | Err(_) => 0,
    }
}

/// Pull the next encoded event from one V2 stream.
///
/// # Safety
/// `out_ptr` and `out_len` must be non-null and writable. The returned buffer
/// must be released with [`raven_bytes_free`].
#[no_mangle]
pub unsafe extern "C" fn raven_http_next_v2(
    handle: i64,
    wait_ms: i32,
    out_ptr: *mut *mut u8,
    out_len: *mut usize,
) -> i32 {
    if out_ptr.is_null() || out_len.is_null() {
        return RAVEN_INVALID_ARG;
    }
    // SAFETY: both output pointers are non-null and writable.
    unsafe {
        *out_ptr = ptr::null_mut();
        *out_len = 0;
    }
    let handle = u64::try_from(handle).unwrap_or(0);
    match catch_unwind(AssertUnwindSafe(|| facade::http_next_v2(handle, wait_ms))) {
        Ok(Some(bytes)) => {
            // SAFETY: both output pointers are non-null and writable.
            unsafe { write_output(bytes, out_ptr, out_len) };
            RAVEN_OK
        }
        Ok(None) => RAVEN_EMPTY,
        Err(_) => RAVEN_PANIC,
    }
}

/// Release one V2 stream handle and abort its background read.
///
/// Non-positive handles are ignored.
///
/// # Safety
/// The handle must be one returned by [`raven_http_open_v2`] (or `0`); closing
/// an already closed handle is safe.
#[no_mangle]
pub unsafe extern "C" fn raven_http_close_v2(handle: i64) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Ok(handle) = u64::try_from(handle) {
            facade::http_close_v2(handle);
        }
    }));
}

/// Advance transport generations and evict idle clients.
///
/// # Safety
/// This function takes no pointers and is always safe to call across FFI.
#[no_mangle]
pub unsafe extern "C" fn raven_http_evict_v2() {
    let _ = catch_unwind(AssertUnwindSafe(facade::http_evict_v2));
}
