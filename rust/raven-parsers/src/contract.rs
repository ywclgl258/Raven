//! JNI wrappers for the versioned dispatch contract. Frame codecs, cancellation,
//! the write journal, telemetry and epoch state live in `raven-core::contract`.
use jni::{
    objects::{JByteArray, JClass},
    sys::{jboolean, jbyteArray, jint, jlong},
    JNIEnv,
};
use raven_core::contract::{
    cancel_frame, dispatch_global, legacy_counts_frame, legacy_forbidden, legacy_observed,
    legacy_violation, open_journal, reset_telemetry, set_epochs, telemetry_frame, MAX_PAYLOAD,
    VERSION,
};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr::null_mut;

/// Handshake: the host asks which contract version this library speaks.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_contractVersionV2(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    VERSION
}

/// Open a durable write journal. The path arrives as UTF-8 bytes so the bridge does
/// not depend on a string conversion that can fail. Returns true when the journal is ready.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_openJournalV2(
    env: JNIEnv,
    _class: JClass,
    path: JByteArray,
) -> jboolean {
    if path.is_null() {
        return jboolean::from(false);
    }
    let size = env.get_array_length(&path).unwrap_or(0) as usize;
    if size == 0 || size > 4096 {
        return jboolean::from(false);
    }
    let mut bytes = vec![0u8; size];
    if env
        .get_byte_array_region(&path, 0, crate::as_i8_mut(&mut bytes))
        .is_err()
    {
        return jboolean::from(false);
    }
    let Ok(path) = String::from_utf8(bytes) else {
        return jboolean::from(false);
    };
    jboolean::from(open_journal(std::path::Path::new(&path)))
}

/// Move the host to a new session and route generation. Results still in flight from an
/// older generation are discarded when they arrive.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_setEpochsV2(
    _env: JNIEnv,
    _class: JClass,
    session_epoch: jlong,
    route_epoch: jlong,
) -> jboolean {
    jboolean::from(set_epochs(session_epoch, route_epoch))
}

/// V2 native entry: dispatch one versioned request frame and return a result frame.
/// Returns null only for a JVM-side error (bad JNI arguments); protocol problems are
/// reported in the frame as [Outcome::ProtocolError] so the host never falls back.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_dispatchV2<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    frame: JByteArray<'a>,
) -> jbyteArray {
    if frame.is_null() {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "Missing dispatch frame",
        );
        return null_mut();
    }
    let size = env.get_array_length(&frame).unwrap_or(0) as usize;
    if size > MAX_PAYLOAD {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "Dispatch frame too large",
        );
        return null_mut();
    }
    // The region must be filled, so the buffer starts at full length.
    let mut data = vec![0u8; size];
    if env
        .get_byte_array_region(&frame, 0, crate::as_i8_mut(&mut data))
        .is_err()
    {
        return null_mut();
    }
    let result = catch_unwind(AssertUnwindSafe(|| dispatch_global(&data)));
    match result {
        Ok(bytes) => env
            .byte_array_from_slice(&bytes)
            .ok()
            .filter(|_| !env.exception_check().unwrap_or(true))
            .map(|array| array.into_raw())
            .unwrap_or(null_mut()),
        _ => null_mut(),
    }
}

/// V2 cancel: return whether the request was still in flight.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_cancelV2<'a>(
    env: JNIEnv<'a>,
    _class: JClass<'a>,
    request_id: jlong,
) -> jbyteArray {
    let Some(bytes) = cancel_frame(request_id) else {
        return null_mut();
    };
    env.byte_array_from_slice(&bytes)
        .ok()
        .filter(|_| !env.exception_check().unwrap_or(true))
        .map(|array| array.into_raw())
        .unwrap_or(null_mut())
}

/// V2 telemetry snapshot. Frame layout: i32 version, i64 totalDispatched,
/// i64 totalElapsedMicros, i32 rowCount, then per row i32 operation and 9 i64 counters.
/// Only aggregate counters leave the core: no payload, URL, credential or identifier.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_telemetryV2<'a>(
    env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> jbyteArray {
    let Some(out) = telemetry_frame() else {
        return null_mut();
    };
    env.byte_array_from_slice(&out)
        .ok()
        .filter(|_| !env.exception_check().unwrap_or(true))
        .map(|array| array.into_raw())
        .unwrap_or(null_mut())
}

/// Reset the telemetry counters. Used by tests between cases.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_resetTelemetryV2(
    _env: JNIEnv,
    _class: JClass,
) {
    reset_telemetry();
}

/// Record one legacy (Kotlin) execution of an operation. Returns the sticky violation flag:
/// true when the forbid-legacy test mode is armed, so the caller fails immediately.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_legacyObservedV2(
    _env: JNIEnv,
    _class: JClass,
    operation: jint,
) -> jboolean {
    legacy_observed(operation);
    jboolean::from(legacy_violation())
}

/// Arm or disarm the forbid-legacy test mode. While armed every legacy execution is a violation.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_setLegacyForbiddenV2(
    _env: JNIEnv,
    _class: JClass,
    enabled: jboolean,
) {
    legacy_forbidden(enabled != 0);
}

/// True while the forbid-legacy test mode is armed.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_legacyViolationV2(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    jboolean::from(legacy_violation())
}

/// Legacy execution counts per operation, for the negative control that proves the meter works.
/// Frame: i32 version, i32 rowCount, then per row i32 operation and i64 count.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_legacyCountsV2<'a>(
    env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> jbyteArray {
    let out = legacy_counts_frame();
    env.byte_array_from_slice(&out)
        .ok()
        .filter(|_| !env.exception_check().unwrap_or(true))
        .map(|array| array.into_raw())
        .unwrap_or(null_mut())
}
