//! JNI wrappers for windowed image inspection. Pure format checks live in `raven-core`.
use jni::{
    objects::{JByteArray, JObject, JString},
    sys::{jint, jlong},
    JNIEnv,
};
use raven_core::media::image_structure::{inspect_file, Image};
use std::{
    panic::{catch_unwind, AssertUnwindSafe},
    path::Path,
};

fn checked(operation: i32, action: impl FnOnce() -> Option<i32>) -> i32 {
    let result = catch_unwind(AssertUnwindSafe(action)).ok().flatten();
    #[cfg(feature = "device-metrics")]
    crate::device_metrics::record(operation, result.is_some());
    #[cfg(not(feature = "device-metrics"))]
    let _ = operation;
    result.unwrap_or(-1)
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_media_reader_NativeImageStructure_fileV1(
    mut env: JNIEnv,
    _bridge: JObject,
    path: JString,
    expected: jlong,
    mode: jint,
) -> jint {
    checked(726, || {
        let path: String = env.get_string(&path).ok()?.into();
        inspect_file(Path::new(&path), expected, mode)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_media_reader_NativeImageStructure_bytesV1(
    env: JNIEnv,
    _bridge: JObject,
    bytes: JByteArray,
    mode: jint,
) -> jint {
    checked(727, || {
        if bytes.is_null() || env.exception_check().unwrap_or(true) {
            return None;
        }
        let len = env.get_array_length(&bytes).ok()?;
        if env.exception_check().unwrap_or(true) {
            return None;
        }
        let len = u64::try_from(len).ok()?;
        Image::new(len, |pos, buffer| {
            env.get_byte_array_region(&bytes, pos as jint, crate::as_i8_mut(buffer))
                .is_ok()
                && !env.exception_check().unwrap_or(true)
        })
        .inspect(mode)
    })
}
