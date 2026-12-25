//! JNI wrappers for the unified V2 streaming transport. Transport execution,
//! routing and connection pools live in `raven-core::network::transport_v2`.
use super::https::throw_failure;
use jni::{
    objects::{JByteArray, JClass},
    sys::{jbyteArray, jint, jlong},
    JNIEnv,
};
use raven_core::network::https::{Failure, MAX_BODY, MAX_PACKET, MAX_ROOTS};
use raven_core::network::transport_v2::{close_transport, evict, next_frame, open_transport};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr::null_mut;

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
        let rlen = env.get_array_length(&roots).map_err(|_| Failure::Setup)?;
        let blen = env.get_array_length(&body).map_err(|_| Failure::Setup)?;
        if !(1..=MAX_PACKET as i32).contains(&plen)
            || !(0..=MAX_ROOTS as i32).contains(&rlen)
            || !(0..=MAX_BODY as i32).contains(&blen)
        {
            return Err(Failure::Setup);
        }
        let packet_bytes = env
            .convert_byte_array(&packet)
            .map_err(|_| Failure::Setup)?;
        let roots_bytes = if rlen > 0 {
            env.convert_byte_array(&roots).map_err(|_| Failure::Setup)?
        } else {
            Vec::new()
        };
        let body_bytes = if blen > 0 {
            env.convert_byte_array(&body).map_err(|_| Failure::Setup)?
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
    let encoded = catch_unwind(AssertUnwindSafe(|| -> Option<Vec<u8>> {
        if handle <= 0 {
            return None;
        }
        next_frame(handle as u64, wait_ms)
    }))
    .ok()
    .flatten();
    let Some(encoded) = encoded else {
        return null_mut();
    };
    env.byte_array_from_slice(&encoded)
        .map(|array| array.into_raw())
        .unwrap_or(null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_NativeHttpBridge_closeV2(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    if handle > 0 {
        close_transport(handle as u64);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_NativeHttpBridge_evictV2(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) {
    evict();
}
