//! Typed LAN API. Positive statuses are RVNL errors, negative statuses are ABI errors.
use super::{facade, input_slice, write_output, RAVEN_INVALID_ARG, RAVEN_OK, RAVEN_PANIC};
use raven_core::lansync::Error;
use std::{net::Ipv4Addr, panic::catch_unwind, ptr};

fn guard(work: impl FnOnce() -> Result<(), Error> + std::panic::UnwindSafe) -> i32 {
    match catch_unwind(work) {
        Ok(Ok(())) => RAVEN_OK,
        Ok(Err(error)) => error as i32,
        Err(_) => RAVEN_PANIC,
    }
}

/// # Safety
/// Both output pointers must be writable, aligned, and nonoverlapping.
#[no_mangle]
pub unsafe extern "C" fn raven_lansync_start(
    port: u16,
    loopback: u8,
    capacity: u8,
    handshake_ms: u32,
    listener: *mut i32,
    bound: *mut u16,
) -> i32 {
    if loopback > 1 || listener.is_null() || bound.is_null() {
        return RAVEN_INVALID_ARG;
    }
    guard(|| {
        let result = facade::lansync_start(port, loopback != 0, capacity.into(), handshake_ms)?;
        unsafe {
            (*listener, *bound) = result;
        }
        Ok(())
    })
}

#[no_mangle]
pub extern "C" fn raven_lansync_stop(handle: i32) -> i32 {
    guard(|| facade::lansync_stop(handle))
}

/// # Safety
/// `peer` must be writable and aligned.
#[no_mangle]
pub unsafe extern "C" fn raven_lansync_connect(
    ipv4: u32,
    port: u16,
    loopback: u8,
    peer: *mut i32,
) -> i32 {
    if loopback > 1 || peer.is_null() {
        return RAVEN_INVALID_ARG;
    }
    guard(|| {
        let handle = facade::lansync_connect(Ipv4Addr::from_bits(ipv4), port, loopback != 0)?;
        unsafe {
            *peer = handle;
        }
        Ok(())
    })
}

/// # Safety
/// Both outputs must be writable, aligned and nonoverlapping.
#[no_mangle]
pub unsafe extern "C" fn raven_lansync_poll_event(
    listener: i32,
    peer: *mut i32,
    ipv4: *mut u32,
) -> i32 {
    if peer.is_null() || ipv4.is_null() {
        return RAVEN_INVALID_ARG;
    }
    guard(|| {
        let (id, ip) = facade::lansync_poll_event(listener)?;
        unsafe {
            *peer = id;
            *ipv4 = ip.to_bits();
        }
        Ok(())
    })
}

#[no_mangle]
pub extern "C" fn raven_lansync_authenticated(peer: i32, timeout_ms: u32) -> i32 {
    guard(|| facade::lansync_authenticated(peer, timeout_ms))
}

/// # Safety
/// `payload` must be readable for `len` bytes or null for an empty frame.
#[no_mangle]
pub unsafe extern "C" fn raven_lansync_send(
    peer: i32,
    kind: u8,
    payload: *const u8,
    len: usize,
) -> i32 {
    if (payload.is_null() && len != 0) || len > raven_core::MAX_CRYPTO_FRAME {
        return RAVEN_INVALID_ARG;
    }
    guard(|| facade::lansync_send(peer, kind, unsafe { input_slice(payload, len) }))
}

/// # Safety
/// Outputs must be aligned, writable and nonoverlapping. Free data with raven_bytes_free.
#[no_mangle]
pub unsafe extern "C" fn raven_lansync_receive(
    peer: i32,
    limit: usize,
    kind: *mut u8,
    data: *mut *mut u8,
    len: *mut usize,
) -> i32 {
    if kind.is_null() || data.is_null() || len.is_null() {
        return RAVEN_INVALID_ARG;
    }
    unsafe {
        *data = ptr::null_mut();
        *len = 0;
    }
    guard(|| {
        let (ty, payload) = facade::lansync_receive(peer, limit)?;
        unsafe {
            *kind = ty;
            write_output(payload, data, len);
        }
        Ok(())
    })
}

/// # Safety
/// Beacon must be readable for `size` bytes. Outputs must be writable, aligned, and disjoint.
#[no_mangle]
pub unsafe extern "C" fn raven_lansync_discovery_start(
    loopback: u8,
    beacon: *const u8,
    size: usize,
    handle: *mut i32,
    bound: *mut u16,
) -> i32 {
    if loopback > 1
        || handle.is_null()
        || bound.is_null()
        || beacon.is_null()
        || !(1..=1024).contains(&size)
    {
        return RAVEN_INVALID_ARG;
    }
    guard(|| {
        let result =
            facade::lansync_discovery_start(loopback != 0, unsafe { input_slice(beacon, size) })?;
        unsafe {
            (*handle, *bound) = result;
        }
        Ok(())
    })
}

/// # Safety
/// Targets must contain `count` aligned IPv4 integers. Outputs must be writable, aligned,
/// and disjoint. Free returned bytes with raven_bytes_free.
#[no_mangle]
pub unsafe extern "C" fn raven_lansync_discover(
    handle: i32,
    mode: i32,
    targets: *const u32,
    count: usize,
    data: *mut *mut u8,
    len: *mut usize,
) -> i32 {
    if data.is_null() || len.is_null() {
        return RAVEN_INVALID_ARG;
    }
    unsafe {
        *data = ptr::null_mut();
        *len = 0;
    }
    if count > 32 || (count != 0 && (targets.is_null() || mode == 0)) {
        return RAVEN_INVALID_ARG;
    }
    guard(|| {
        let addresses: Vec<_> = (0..count)
            .map(|i| Ipv4Addr::from_bits(unsafe { *targets.add(i) }))
            .collect();
        let mut output = Vec::new();
        facade::lansync_discover(handle, mode, &addresses, &mut output)?;
        unsafe {
            write_output(output, data, len);
        }
        Ok(())
    })
}

#[no_mangle]
pub extern "C" fn raven_lansync_discovery_stop(handle: i32) -> i32 {
    guard(|| facade::lansync_discovery_stop(handle))
}
