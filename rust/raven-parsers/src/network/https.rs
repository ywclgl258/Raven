//! JNI wrappers for public HTTPS reads and exchanges. Transport, pools, trust
//! anchors and stream state live in `raven-core::network::https`.
use jni::{
    objects::{JByteArray, JClass, JObject},
    sys::{jbyteArray, jint, jlong},
    JNIEnv,
};
use raven_core::network::https::{
    cached_roots, close_stream, decode_roots, encode_event, evict_generations, next_event,
    parse_exchange_public, parse_public, spawn_public, Failure, Roots, MAX_BODY, MAX_PACKET,
    MAX_ROOTS, STREAM_WAIT_LIMIT_MS,
};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr::null_mut;

fn decode_roots_array(env: &JNIEnv<'_>, data: JByteArray<'_>) -> Option<Roots> {
    if let Some(roots) = cached_roots() {
        return Some(roots);
    }
    if data.is_null() || env.exception_check().unwrap_or(true) {
        return None;
    }
    let len = env.get_array_length(&data).ok()?;
    if env.exception_check().unwrap_or(true) || !(1..=MAX_ROOTS as i32).contains(&len) {
        return None;
    }
    let encoded = env.convert_byte_array(data).ok()?;
    if env.exception_check().unwrap_or(true) {
        return None;
    }
    decode_roots(&encoded)
}

fn load_roots(env: &mut JNIEnv<'_>, bridge: &JObject<'_>) -> Option<Roots> {
    if let Some(roots) = cached_roots() {
        return Some(roots);
    }
    if env.exception_check().unwrap_or(true) {
        return None;
    }
    let data = JByteArray::from(
        env.call_method(bridge, "trustAnchors", "()[B", &[])
            .ok()?
            .l()
            .ok()?,
    );
    if env.exception_check().unwrap_or(true) {
        return None;
    }
    decode_roots_array(env, data)
}

pub(super) fn throw_failure(env: &mut JNIEnv<'_>, error: Failure) {
    if matches!(env.exception_check(), Ok(false)) {
        let (class, message) = match error {
            Failure::Timeout => ("java/net/SocketTimeoutException", "HTTPS read timeout"),
            Failure::Cancelled => ("java/io/InterruptedIOException", "HTTPS request cancelled"),
            Failure::Limit => (
                "com/raven/app/core/common/ResponseLimitExceeded",
                "HTTPS response exceeds configured limit",
            ),
            Failure::Network | Failure::Connect => {
                ("java/io/IOException", "HTTPS transport failed")
            }
            Failure::Tls => ("javax/net/ssl/SSLException", "HTTPS TLS handshake failed"),
            Failure::Setup => ("java/io/IOException", "Cannot initialize HTTPS transport"),
        };
        let _ = env.throw_new(class, message);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_network_NativePublicHttp_evictV1(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) {
    let _ = catch_unwind(AssertUnwindSafe(evict_generations));
}

/// Opens one native read stream and returns its handle. Zero means ineligible before dispatch.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_network_NativePublicHttp_openV1(
    mut env: JNIEnv<'_>,
    bridge: JObject<'_>,
    packet: JByteArray<'_>,
) -> jlong {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Option<u64>, Failure> {
        if bridge.is_null() || packet.is_null() || env.exception_check().unwrap_or(true) {
            return Err(Failure::Setup);
        }
        let length = env.get_array_length(&packet).map_err(|_| Failure::Setup)?;
        if env.exception_check().unwrap_or(true) {
            return Err(Failure::Setup);
        }
        if !(1..=MAX_PACKET as i32).contains(&length) {
            return Ok(None);
        }
        let bytes = env
            .convert_byte_array(&packet)
            .map_err(|_| Failure::Setup)?;
        if env.exception_check().unwrap_or(true) {
            return Err(Failure::Setup);
        }
        let Some(read) = parse_public(&bytes) else {
            return Ok(None);
        };
        let roots = load_roots(&mut env, &bridge).ok_or(Failure::Setup)?;
        Ok(Some(spawn_public(read, roots)?))
    }));
    match result {
        Ok(Ok(Some(id))) => id as jlong,
        Ok(Ok(None)) => 0,
        Ok(Err(error)) => {
            throw_failure(&mut env, error);
            0
        }
        Err(_) => {
            throw_failure(&mut env, Failure::Setup);
            0
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_network_NativePublicHttp_openExchangeV1(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    packet: JByteArray<'_>,
    roots: JByteArray<'_>,
    body: JByteArray<'_>,
) -> jlong {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<jlong, Failure> {
        if packet.is_null()
            || body.is_null()
            || roots.is_null()
            || env.exception_check().unwrap_or(true)
        {
            return Err(Failure::Setup);
        }
        let length = env.get_array_length(&packet).map_err(|_| Failure::Setup)?;
        if env.exception_check().unwrap_or(true) {
            return Err(Failure::Setup);
        }
        let size = env.get_array_length(&body).map_err(|_| Failure::Setup)?;
        if env.exception_check().unwrap_or(true) {
            return Err(Failure::Setup);
        }
        if !(1..=MAX_PACKET as i32).contains(&length) || !(0..=MAX_BODY as i32).contains(&size) {
            return Ok(0);
        }
        let bytes = env.convert_byte_array(packet).map_err(|_| Failure::Setup)?;
        if env.exception_check().unwrap_or(true) {
            return Err(Failure::Setup);
        }
        let body = env.convert_byte_array(body).map_err(|_| Failure::Setup)?;
        if env.exception_check().unwrap_or(true) {
            return Err(Failure::Setup);
        }
        let Some(read) = parse_exchange_public(&bytes, body) else {
            return Ok(0);
        };
        let roots = decode_roots_array(&env, roots).ok_or(Failure::Setup)?;
        Ok(spawn_public(read, roots)? as jlong)
    }));
    match result.unwrap_or(Err(Failure::Setup)) {
        Ok(id) => id,
        Err(error) => {
            throw_failure(&mut env, error);
            0
        }
    }
}

/// Pulls the next stream event. A null without an exception means the handle is closed.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_network_NativePublicHttp_nextV1(
    env: JNIEnv<'_>,
    _bridge: JObject<'_>,
    handle: jlong,
    wait_ms: jint,
) -> jbyteArray {
    catch_unwind(AssertUnwindSafe(|| -> jbyteArray {
        if handle <= 0 || env.exception_check().unwrap_or(true) {
            return null_mut();
        }
        let wait = u64::try_from(wait_ms)
            .unwrap_or(0)
            .min(STREAM_WAIT_LIMIT_MS);
        let Some(event) = next_event(handle as u64, wait) else {
            return null_mut();
        };
        let encoded = encode_event(&event);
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

/// Releases a stream handle and aborts its background read.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_network_NativePublicHttp_closeV1(
    _env: JNIEnv<'_>,
    _bridge: JObject<'_>,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if handle > 0 {
            close_stream(handle as u64);
        }
    }));
}
