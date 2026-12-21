//! Read a decoded response into a JVM byte[] without copying its contents into Rust.
//! OkHttp retains TLS, transparent compression and ownership of the input stream.
use jni::{
    objects::{JByteArray, JClass, JObject, JValue},
    sys::{jboolean, jbyteArray},
    JNIEnv,
};
use std::{
    panic::{catch_unwind, AssertUnwindSafe},
    ptr::null_mut,
};

const MAX: i32 = 48 << 20;
const LIMIT_ERROR: &str = "com/raven/app/core/common/ResponseLimitExceeded";
const STEP: i32 = 32 << 10;

fn resize<'a>(env: &mut JNIEnv<'a>, buffer: JByteArray<'a>, len: i32) -> Option<JByteArray<'a>> {
    let next = env
        .call_static_method(
            "java/util/Arrays",
            "copyOf",
            "([BI)[B",
            &[JValue::Object(&buffer), JValue::Int(len)],
        )
        .ok()?
        .l()
        .ok()?;
    if next.is_null() || env.exception_check().ok()? {
        return None;
    }
    env.delete_local_ref(buffer).ok()?;
    Some(next.into())
}

fn read<'a>(
    env: &mut JNIEnv<'a>,
    stream: JObject<'a>,
    expected: i64,
    limit: i32,
    guard: JObject<'a>,
    exact: bool,
) -> Option<JByteArray<'a>> {
    if stream.is_null() || guard.is_null() || !(0..=MAX).contains(&limit) {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "Invalid response stream or limit",
        );
        return None;
    }
    if expected > i64::from(limit) {
        #[cfg(feature = "device-metrics")]
        crate::device_metrics::record(807, false);
        let _ = env.throw_new(
            LIMIT_ERROR,
            format!("响应体过大 ({expected} bytes)，超过上限 {limit} bytes"),
        );
        return None;
    }
    let hint = i32::try_from(expected).unwrap_or(0);
    let mut capacity = if hint > 0 { hint.min(256 << 10) } else { 8192 }.min(limit);
    let mut buffer = env.new_byte_array(capacity).ok()?;
    if env.exception_check().ok()? {
        return None;
    }
    let mut used = 0;
    loop {
        // Preserve the pending exception. Diagnostics only identify the failed phase.
        if env.call_method(&guard, "run", "()V", &[]).is_err() {
            #[cfg(feature = "device-metrics")]
            crate::device_metrics::record(808, false);
            return None;
        }
        if used == capacity {
            // Probe before growing. An exact-length response returns the original array.
            let next = env
                .call_method(&stream, "read", "()I", &[])
                .inspect_err(|_| {
                    #[cfg(feature = "device-metrics")]
                    crate::device_metrics::record(809, false);
                })
                .ok()?
                .i()
                .ok()?;
            if next == -1 {
                break;
            }
            if used == limit {
                #[cfg(feature = "device-metrics")]
                crate::device_metrics::record(807, false);
                let _ = env.throw_new(LIMIT_ERROR, format!("响应体读取超过上限 ({limit} bytes)"));
                return None;
            }
            let byte = u8::try_from(next).ok()?;
            capacity = (capacity * 2).max(hint).max(1).min(limit);
            buffer = resize(env, buffer, capacity)?;
            env.set_byte_array_region(&buffer, used, &[byte as i8])
                .ok()?;
            if env.exception_check().ok()? {
                return None;
            }
            used += 1;
            continue;
        }
        let requested = (capacity - used).min(STEP);
        let n = env
            .call_method(
                &stream,
                "read",
                "([BII)I",
                &[
                    JValue::Object(&buffer),
                    JValue::Int(used),
                    JValue::Int(requested),
                ],
            )
            .inspect_err(|_| {
                #[cfg(feature = "device-metrics")]
                crate::device_metrics::record(809, false);
            })
            .ok()?
            .i()
            .ok()?;
        if n == -1 {
            break;
        }
        if !(1..=requested).contains(&n) {
            return None;
        }
        used += n;
    }
    if exact && i64::from(used) != expected {
        #[cfg(feature = "device-metrics")]
        crate::device_metrics::record(810, false);
        let _ = env.throw_new("java/net/ProtocolException", "响应体长度不匹配");
        return None;
    }
    if used == capacity {
        Some(buffer)
    } else {
        resize(env, buffer, used)
    }
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_ResponseStreams_readV2<'a>(
    mut env: JNIEnv<'a>,
    _: JClass<'a>,
    stream: JObject<'a>,
    expected: i64,
    limit: i32,
    guard: JObject<'a>,
    exact: jboolean,
) -> jbyteArray {
    let result = catch_unwind(AssertUnwindSafe(|| {
        read(&mut env, stream, expected, limit, guard, exact != 0)
    }));
    #[cfg(feature = "device-metrics")]
    crate::device_metrics::record(802, matches!(result, Ok(Some(_))));
    if let Ok(Some(bytes)) = result {
        return bytes.into_raw();
    }
    if matches!(env.exception_check(), Ok(false)) {
        let _ = env.throw_new("java/io/IOException", "Invalid HTTP response stream");
    }
    null_mut()
}

// One JVM array, including for files larger than 2 GiB. On error the caller owns
// cleanup of the staged file and the original JVM exception remains pending.
fn transfer<'a>(
    env: &mut JNIEnv<'a>,
    input: JObject,
    output: JObject,
    limit: i64,
    guard: JObject,
    progress: JObject,
    relay_buffer: Option<JByteArray<'a>>,
) -> Option<i64> {
    const CHUNK: i32 = 64 << 10;
    if input.is_null() || guard.is_null() || limit < 0 {
        return None;
    }
    let relay = relay_buffer.is_some();
    let buffer = match relay_buffer {
        Some(buffer) if !buffer.is_null() => buffer,
        Some(_) => return None,
        None => env.new_byte_array(CHUNK).ok()?,
    };
    let capacity = env.get_array_length(&buffer).ok()?;
    if capacity <= 0 {
        return None;
    }
    let mut total = 0;
    loop {
        // Range responses stop exactly at their declared end. A file transfer
        // instead checks for trailing data before accepting the file.
        if relay && total == limit {
            return Some(total);
        }
        env.call_method(&guard, "run", "()V", &[]).ok()?;
        let requested = if relay {
            (limit - total).min(i64::from(capacity)) as i32
        } else {
            capacity
        };
        let count = if relay {
            env.call_method(
                &input,
                "read",
                "([BII)I",
                &[
                    JValue::Object(&buffer),
                    JValue::Int(0),
                    JValue::Int(requested),
                ],
            )
        } else {
            env.call_method(&input, "read", "([B)I", &[JValue::Object(&buffer)])
        }
        .ok()?
        .i()
        .ok()?;
        if count == -1 || relay && count == 0 {
            return Some(total);
        }
        if !(1..=requested).contains(&count) {
            return None;
        }
        if i64::from(count) > limit - total {
            let _ = env.throw_new(LIMIT_ERROR, format!("响应体读取超过上限 ({limit} bytes)"));
            return None;
        }
        env.call_method(&guard, "run", "()V", &[]).ok()?;
        if !output.is_null() {
            env.call_method(
                &output,
                "write",
                "([BII)V",
                &[JValue::Object(&buffer), JValue::Int(0), JValue::Int(count)],
            )
            .ok()?;
        }
        total += i64::from(count);
        if !progress.is_null() {
            env.call_method(&progress, "accept", "(J)V", &[JValue::Long(total)])
                .ok()?;
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_ResponseStreams_transferV1(
    mut env: JNIEnv,
    _: JClass,
    input: JObject,
    output: JObject,
    limit: i64,
    guard: JObject,
    progress: JObject,
) -> i64 {
    let result = catch_unwind(AssertUnwindSafe(|| {
        transfer(&mut env, input, output, limit, guard, progress, None)
    }));
    #[cfg(feature = "device-metrics")]
    crate::device_metrics::record(805, matches!(result, Ok(Some(_))));
    if let Ok(Some(count)) = result {
        return count;
    }
    if matches!(env.exception_check(), Ok(false)) {
        let _ = env.throw_new("java/io/IOException", "Invalid HTTP response stream");
    }
    -1
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_media_cast_NativeLanHttp_relayV1<'a>(
    mut env: JNIEnv<'a>,
    _: JClass,
    source: JObject,
    output: JObject,
    buffer: JByteArray<'a>,
    length: i64,
    guard: JObject,
) -> i64 {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if output.is_null() {
            return None;
        }
        transfer(
            &mut env,
            source,
            output,
            length,
            guard,
            JObject::null(),
            Some(buffer),
        )
    }));
    #[cfg(feature = "device-metrics")]
    crate::device_metrics::record(806, matches!(result, Ok(Some(_))));
    if let Ok(Some(count)) = result {
        return count;
    }
    if matches!(env.exception_check(), Ok(false)) {
        let _ = env.throw_new("java/io/IOException", "Invalid media relay source");
    }
    -1
}
