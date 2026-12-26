//! JNI wrappers for the unified V2 streaming transport. Transport execution,
//! routing and connection pools live in `raven-core::network::transport_v2`.
use super::https::throw_failure;
use jni::{
    objects::{JByteArray, JClass},
    sys::{jboolean, jbyteArray, jint, jlong},
    JNIEnv,
};
use raven_core::network::https::{Failure, MAX_BODY, MAX_PACKET, MAX_ROOTS};
use raven_core::network::transport_v2::{
    close_transport, evict, install_default_roots, next_frame, open_transport, read_into_slice,
};
use std::cell::RefCell;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr::null_mut;

thread_local! {
    static READ_SCRATCH: RefCell<Vec<u8>> = const { RefCell::new(Vec::new()) };
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_NativeHttpBridge_installDefaultRootsV2(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    roots: JByteArray<'_>,
) -> jboolean {
    let ok = catch_unwind(AssertUnwindSafe(|| -> bool {
        if roots.is_null() || env.exception_check().unwrap_or(true) {
            return false;
        }
        let Ok(rlen) = env.get_array_length(&roots) else {
            return false;
        };
        if env.exception_check().unwrap_or(true) || !(1..=MAX_ROOTS as i32).contains(&rlen) {
            return false;
        }
        let size = rlen as usize;
        let mut bytes = Vec::new();
        if bytes.try_reserve_exact(size).is_err() {
            return false;
        }
        bytes.resize(size, 0u8);
        if env
            .get_byte_array_region(&roots, 0, crate::as_i8_mut(&mut bytes))
            .is_err()
            || env.exception_check().unwrap_or(true)
        {
            return false;
        }
        install_default_roots(&bytes)
    }))
    .unwrap_or(false);
    jboolean::from(ok)
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_NativeHttpBridge_openTransportV2(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    packet: JByteArray<'_>,
    roots: JByteArray<'_>,
    body: JByteArray<'_>,
) -> jlong {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<jlong, Failure> {
        if packet.is_null()
            || roots.is_null()
            || body.is_null()
            || env.exception_check().unwrap_or(true)
        {
            return Err(Failure::Setup);
        }
        let plen = env.get_array_length(&packet).map_err(|_| Failure::Setup)?;
        if env.exception_check().unwrap_or(true) {
            return Err(Failure::Setup);
        }
        let rlen = env.get_array_length(&roots).map_err(|_| Failure::Setup)?;
        if env.exception_check().unwrap_or(true) {
            return Err(Failure::Setup);
        }
        let blen = env.get_array_length(&body).map_err(|_| Failure::Setup)?;
        if env.exception_check().unwrap_or(true) {
            return Err(Failure::Setup);
        }
        if !(1..=MAX_PACKET as i32).contains(&plen)
            || !(0..=MAX_ROOTS as i32).contains(&rlen)
            || !(0..=MAX_BODY as i32).contains(&blen)
        {
            return Err(Failure::Setup);
        }
        let packet_bytes = env
            .convert_byte_array(&packet)
            .map_err(|_| Failure::Setup)?;
        if env.exception_check().unwrap_or(true) {
            return Err(Failure::Setup);
        }
        let roots_bytes = if rlen > 0 {
            let bytes = env.convert_byte_array(&roots).map_err(|_| Failure::Setup)?;
            if env.exception_check().unwrap_or(true) {
                return Err(Failure::Setup);
            }
            bytes
        } else {
            Vec::new()
        };
        let body_bytes = if blen > 0 {
            let bytes = env.convert_byte_array(&body).map_err(|_| Failure::Setup)?;
            if env.exception_check().unwrap_or(true) {
                return Err(Failure::Setup);
            }
            bytes
        } else {
            Vec::new()
        };
        Ok(open_transport(&packet_bytes, &roots_bytes, body_bytes)? as jlong)
    }));
    match result.unwrap_or(Err(Failure::Setup)) {
        Ok(id) => id,
        Err(error) => {
            throw_failure(&mut env, error);
            0
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_NativeHttpBridge_nextV2(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    wait_ms: jint,
) -> jbyteArray {
    catch_unwind(AssertUnwindSafe(|| -> jbyteArray {
        if handle <= 0 || env.exception_check().unwrap_or(true) {
            return null_mut();
        }
        let Some(encoded) = next_frame(handle as u64, wait_ms) else {
            return null_mut();
        };
        if env.exception_check().unwrap_or(true) {
            return null_mut();
        }
        env.byte_array_from_slice(&encoded)
            .ok()
            .filter(|_| !env.exception_check().unwrap_or(true))
            .map(|array| array.into_raw())
            .unwrap_or(null_mut())
    }))
    .unwrap_or(null_mut())
}

/// Upper bound for one JNI read into the caller's reusable byte array.
const READ_INTO_CHUNK: usize = 64 * 1024;

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_NativeHttpBridge_readIntoV2(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    dst: JByteArray<'_>,
    offset: jint,
    max_len: jint,
    wait_ms: jint,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| -> jint {
        if handle <= 0
            || dst.is_null()
            || offset < 0
            || max_len < 0
            || env.exception_check().unwrap_or(true)
        {
            return -2;
        }
        let Ok(array_len) = env.get_array_length(&dst) else {
            return -2;
        };
        if env.exception_check().unwrap_or(true) {
            return -2;
        }
        if i64::from(offset) + i64::from(max_len) > i64::from(array_len) {
            return -2;
        }
        if max_len == 0 {
            return 0;
        }
        let cap = usize::try_from(max_len)
            .unwrap_or(READ_INTO_CHUNK)
            .min(READ_INTO_CHUNK);
        READ_SCRATCH.with(|cell| {
            let Ok(mut buffer) = cell.try_borrow_mut() else {
                return -2;
            };
            if buffer.len() < cap {
                let needed = cap - buffer.len();
                if buffer.try_reserve(needed).is_err() {
                    return -2;
                }
                buffer.resize(cap, 0);
            }
            let written = read_into_slice(handle as u64, &mut buffer[..cap], wait_ms);
            if written > 0
                && (env
                    .set_byte_array_region(
                        &dst,
                        offset,
                        crate::as_i8_mut(&mut buffer[..written as usize]),
                    )
                    .is_err()
                    || env.exception_check().unwrap_or(true))
            {
                return -2;
            }
            written
        })
    }))
    .unwrap_or(-2)
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_NativeHttpBridge_closeV2(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if handle > 0 {
            close_transport(handle as u64);
        }
    }));
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_NativeHttpBridge_evictV2(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) {
    let _ = catch_unwind(AssertUnwindSafe(evict));
}
