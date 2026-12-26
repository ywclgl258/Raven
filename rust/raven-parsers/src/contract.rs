//! JNI wrappers for the versioned dispatch contract. Frame codecs, cancellation,
//! the write journal, telemetry and epoch state live in `raven-core::contract`.
use jni::{
    objects::{JByteArray, JClass},
    sys::{jboolean, jbyteArray, jint, jlong},
    JNIEnv,
};
use raven_core::contract::{
    cancel_frame, dispatch_global_mut, legacy_counts_frame, legacy_forbidden, legacy_observed,
    legacy_violation, open_journal, reset_telemetry, set_epochs, telemetry_frame, MAX_PAYLOAD,
    VERSION,
};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr::null_mut;

fn to_jbyte_array(env: &JNIEnv<'_>, bytes: &[u8]) -> jbyteArray {
    if env.exception_check().unwrap_or(true) {
        return null_mut();
    }
    env.byte_array_from_slice(bytes)
        .ok()
        .filter(|_| !env.exception_check().unwrap_or(true))
        .map(|array| array.into_raw())
        .unwrap_or(null_mut())
}

/// Handshake: the host asks which contract version this library speaks.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_contractVersionV2(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| VERSION)).unwrap_or(0)
}

/// Open a durable write journal. The path arrives as UTF-8 bytes so the bridge does
/// not depend on a string conversion that can fail. Returns true when the journal is ready.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_openJournalV2(
    env: JNIEnv,
    _class: JClass,
    path: JByteArray,
) -> jboolean {
    let ok = catch_unwind(AssertUnwindSafe(|| -> bool {
        if path.is_null() || env.exception_check().unwrap_or(true) {
            return false;
        }
        let Ok(len) = env.get_array_length(&path) else {
            return false;
        };
        if env.exception_check().unwrap_or(true) || !(1..=4096).contains(&len) {
            return false;
        }
        let size = len as usize;
        let mut bytes = Vec::new();
        if bytes.try_reserve_exact(size).is_err() {
            return false;
        }
        bytes.resize(size, 0u8);
        if env
            .get_byte_array_region(&path, 0, crate::as_i8_mut(&mut bytes))
            .is_err()
            || env.exception_check().unwrap_or(true)
        {
            return false;
        }
        let Ok(path) = String::from_utf8(bytes) else {
            return false;
        };
        open_journal(std::path::Path::new(&path))
    }))
    .unwrap_or(false);
    jboolean::from(ok)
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
    let ok = catch_unwind(AssertUnwindSafe(|| set_epochs(session_epoch, route_epoch)))
        .unwrap_or(false);
    jboolean::from(ok)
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
    catch_unwind(AssertUnwindSafe(|| -> jbyteArray {
        if frame.is_null() {
            if matches!(env.exception_check(), Ok(false)) {
                let _ = env.throw_new(
                    "java/lang/IllegalArgumentException",
                    "Missing dispatch frame",
                );
            }
            return null_mut();
        }
        if env.exception_check().unwrap_or(true) {
            return null_mut();
        }
        let Ok(len) = env.get_array_length(&frame) else {
            return null_mut();
        };
        if env.exception_check().unwrap_or(true) {
            return null_mut();
        }
        if len < 0 || len as usize > MAX_PAYLOAD {
            let _ = env.throw_new(
                "java/lang/IllegalArgumentException",
                "Dispatch frame too large",
            );
            return null_mut();
        }
        let size = len as usize;
        // Fallible reserve prevents aborting the process if an oversized frame hits OOM.
        let mut data = Vec::new();
        if data.try_reserve_exact(size).is_err() {
            return null_mut();
        }
        data.resize(size, 0u8);
        if size > 0
            && (env
                .get_byte_array_region(&frame, 0, crate::as_i8_mut(&mut data))
                .is_err()
                || env.exception_check().unwrap_or(true))
        {
            return null_mut();
        }
        let bytes = dispatch_global_mut(&mut data);
        to_jbyte_array(&env, &bytes)
    }))
    .unwrap_or(null_mut())
}

/// V2 cancel: return whether the request was still in flight.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_cancelV2<'a>(
    env: JNIEnv<'a>,
    _class: JClass<'a>,
    request_id: jlong,
) -> jbyteArray {
    catch_unwind(AssertUnwindSafe(|| -> jbyteArray {
        let Some(bytes) = cancel_frame(request_id) else {
            return null_mut();
        };
        to_jbyte_array(&env, &bytes)
    }))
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
    catch_unwind(AssertUnwindSafe(|| -> jbyteArray {
        let Some(out) = telemetry_frame() else {
            return null_mut();
        };
        to_jbyte_array(&env, &out)
    }))
    .unwrap_or(null_mut())
}

/// Reset the telemetry counters. Used by tests between cases.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_resetTelemetryV2(
    _env: JNIEnv,
    _class: JClass,
) {
    let _ = catch_unwind(AssertUnwindSafe(reset_telemetry));
}

/// Record one legacy (Kotlin) execution of an operation. Returns the sticky violation flag:
/// true when the forbid-legacy test mode is armed, so the caller fails immediately.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_legacyObservedV2(
    _env: JNIEnv,
    _class: JClass,
    operation: jint,
) -> jboolean {
    let violated = catch_unwind(AssertUnwindSafe(|| {
        legacy_observed(operation);
        legacy_violation()
    }))
    .unwrap_or(false);
    jboolean::from(violated)
}

/// Arm or disarm the forbid-legacy test mode. While armed every legacy execution is a violation.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_setLegacyForbiddenV2(
    _env: JNIEnv,
    _class: JClass,
    enabled: jboolean,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| legacy_forbidden(enabled != 0)));
}

/// True while the forbid-legacy test mode is armed.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_legacyViolationV2(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    let violated = catch_unwind(AssertUnwindSafe(legacy_violation)).unwrap_or(false);
    jboolean::from(violated)
}

/// Legacy execution counts per operation, for the negative control that proves the meter works.
/// Frame: i32 version, i32 rowCount, then per row i32 operation and i64 count.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_legacyCountsV2<'a>(
    env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> jbyteArray {
    catch_unwind(AssertUnwindSafe(|| -> jbyteArray {
        let out = legacy_counts_frame();
        to_jbyte_array(&env, &out)
    }))
    .unwrap_or(null_mut())
}
