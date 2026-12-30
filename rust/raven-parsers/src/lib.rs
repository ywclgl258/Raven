//! Bounded parsers, domain rules, SQL and HTTP streams. No JVM references outlive a call.
//! This crate is the thin JNI shell; all pure Rust logic lives in `raven-core`.
mod contract;
mod database;
mod http_body;
mod lan_http;
mod media;
mod network;
mod site_worker;

#[cfg(feature = "device-metrics")]
pub(crate) use raven_core::device_metrics;
pub(crate) use raven_core::{as_i8_mut, MAX_BYTES, MAX_CRYPTO_FRAME, MAX_TEXT};

use jni::{
    objects::{JByteArray, JClass},
    sys::{jboolean, jbyteArray, jint, jlong},
    JNIEnv,
};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr::null_mut;

// V1 returns a single big-endian frame. Unsupported content or resource pressure
// returns null, so the original parser can still report its precise domain errors.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_RustParsers_parseV1(
    mut env: JNIEnv,
    _: JClass,
    kind: jint,
    input: JByteArray,
    argument: jlong,
    limit: jint,
    ascending: jboolean,
) -> jbyteArray {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if input.is_null() {
            let _ = env.throw_new("java/lang/IllegalArgumentException", "Missing parser input");
            return None;
        }
        let size = env.get_array_length(&input).ok()? as usize;
        if env.exception_check().ok()? {
            return None;
        }
        let max = if kind == 804 {
            MAX_CRYPTO_FRAME + 12
        } else if matches!(kind, 761 | 762 | 766..=769 | 776..=778 | 810..=812 | 814) {
            MAX_CRYPTO_FRAME
        } else if matches!(
            kind,
            1 | 5
                | 31
                | 33
                | 36
                | 63
                | 80
                | 82
                | 83
                | 96
                | 110
                | 127
                | 318
                | 319
                | 323
                | 340
                | 341
                | 342
                | 343
                | 366
                | 367
                | 372
                | 395
                | 396
                | 512
                | 620
                | 621
                | 635
                | 651
                | 701
                | 740
                | 741
                | 779
                | 847..=849
        ) {
            MAX_BYTES
        } else {
            MAX_TEXT
        };
        if !(1..=max).contains(&size) {
            let _ = env.throw_new(
                "java/lang/IllegalArgumentException",
                "Invalid parser input size",
            );
            return None;
        }
        let mut data = Vec::new();
        data.try_reserve_exact(size).ok()?;
        data.resize(size, 0u8);
        env.get_byte_array_region(&input, 0, crate::as_i8_mut(&mut data))
            .ok()?;
        if env.exception_check().ok()? {
            return None;
        }
        let output = raven_core::run_operation(kind, &mut data, argument, limit, ascending != 0);
        let mut output = output?;
        let bytes = env.byte_array_from_slice(&output);
        if matches!(kind, 778 | 815 | 868..=869) {
            output.fill(0);
            std::hint::black_box(&output);
        }
        let bytes = bytes.ok()?;
        (!env.exception_check().ok()?).then(|| bytes.into_raw())
    }))
    .ok()
    .flatten()
    .unwrap_or(null_mut());
    #[cfg(feature = "device-metrics")]
    device_metrics::record_operation(kind, !result.is_null());
    result
}
