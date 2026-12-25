//! Read a decoded response into a JVM byte[] without copying its contents into Rust.
//! OkHttp retains TLS, transparent compression and ownership of the input stream.
use jni::{
    objects::{JByteArray, JClass, JObject, JValue},
    sys::{jboolean, jbyteArray},
    JNIEnv,
};
use raven_core::http_body::{
    read_body, transfer, ReadFailure, ReadSink, TransferIo, CHUNK, LIMIT_ERROR, MAX,
};
use std::{
    panic::{catch_unwind, AssertUnwindSafe},
    ptr::null_mut,
};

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

struct JniRead<'a, 'local> {
    env: &'a mut JNIEnv<'local>,
    stream: JObject<'local>,
    guard: JObject<'local>,
    buffer: Option<JByteArray<'local>>,
}

impl ReadSink for JniRead<'_, '_> {
    fn guard(&mut self) -> bool {
        // Preserve the pending exception. Diagnostics only identify the failed phase.
        if self
            .env
            .call_method(&self.guard, "run", "()V", &[])
            .is_err()
        {
            #[cfg(feature = "device-metrics")]
            crate::device_metrics::record(808, false);
            return false;
        }
        true
    }

    fn allocate(&mut self, len: i32) -> bool {
        let Ok(buffer) = self.env.new_byte_array(len) else {
            return false;
        };
        if buffer.is_null() || self.env.exception_check().unwrap_or(true) {
            return false;
        }
        self.buffer = Some(buffer);
        true
    }

    fn resize(&mut self, len: i32) -> bool {
        let Some(buffer) = self.buffer.take() else {
            return false;
        };
        match resize(&mut *self.env, buffer, len) {
            Some(next) => {
                self.buffer = Some(next);
                true
            }
            None => false,
        }
    }

    fn set(&mut self, index: i32, byte: u8) -> bool {
        let Some(buffer) = self.buffer.as_ref() else {
            return false;
        };
        if self
            .env
            .set_byte_array_region(buffer, index, &[byte as i8])
            .is_err()
        {
            return false;
        }
        !self.env.exception_check().unwrap_or(true)
    }

    fn read_byte(&mut self) -> Option<i32> {
        let value = match self.env.call_method(&self.stream, "read", "()I", &[]) {
            Ok(value) => value,
            Err(_) => {
                #[cfg(feature = "device-metrics")]
                crate::device_metrics::record(809, false);
                return None;
            }
        };
        value.i().ok()
    }

    fn read(&mut self, offset: i32, len: i32) -> Option<i32> {
        let buffer = self.buffer.as_ref()?;
        let value = match self.env.call_method(
            &self.stream,
            "read",
            "([BII)I",
            &[
                JValue::Object(buffer),
                JValue::Int(offset),
                JValue::Int(len),
            ],
        ) {
            Ok(value) => value,
            Err(_) => {
                #[cfg(feature = "device-metrics")]
                crate::device_metrics::record(809, false);
                return None;
            }
        };
        value.i().ok()
    }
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
    let mut target = JniRead {
        env: &mut *env,
        stream,
        guard,
        buffer: None,
    };
    let outcome = read_body(&mut target, expected, limit, exact);
    let buffer = target.buffer.take();
    match outcome {
        Ok(()) => buffer,
        Err(error) => {
            match error {
                ReadFailure::LimitBefore { expected, limit } => {
                    #[cfg(feature = "device-metrics")]
                    crate::device_metrics::record(807, false);
                    let _ = env.throw_new(
                        LIMIT_ERROR,
                        format!("响应体过大 ({expected} bytes)，超过上限 {limit} bytes"),
                    );
                }
                ReadFailure::LimitDuring { limit } => {
                    #[cfg(feature = "device-metrics")]
                    crate::device_metrics::record(807, false);
                    let _ =
                        env.throw_new(LIMIT_ERROR, format!("响应体读取超过上限 ({limit} bytes)"));
                }
                ReadFailure::LengthMismatch => {
                    #[cfg(feature = "device-metrics")]
                    crate::device_metrics::record(810, false);
                    let _ = env.throw_new("java/net/ProtocolException", "响应体长度不匹配");
                }
                ReadFailure::Io => {}
            }
            None
        }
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

struct JniTransfer<'a, 'local> {
    env: &'a mut JNIEnv<'local>,
    input: JObject<'local>,
    output: JObject<'local>,
    buffer: JByteArray<'local>,
    guard: JObject<'local>,
    progress: JObject<'local>,
}

impl TransferIo for JniTransfer<'_, '_> {
    fn guard(&mut self) -> bool {
        self.env.call_method(&self.guard, "run", "()V", &[]).is_ok()
    }

    fn capacity(&mut self) -> Option<i32> {
        self.env.get_array_length(&self.buffer).ok()
    }

    fn read(&mut self, requested: i32, relay: bool) -> Option<i32> {
        let value = if relay {
            self.env.call_method(
                &self.input,
                "read",
                "([BII)I",
                &[
                    JValue::Object(&self.buffer),
                    JValue::Int(0),
                    JValue::Int(requested),
                ],
            )
        } else {
            self.env.call_method(
                &self.input,
                "read",
                "([B)I",
                &[JValue::Object(&self.buffer)],
            )
        };
        value.ok()?.i().ok()
    }

    fn write(&mut self, count: i32) -> bool {
        if self.output.is_null() {
            return true;
        }
        self.env
            .call_method(
                &self.output,
                "write",
                "([BII)V",
                &[
                    JValue::Object(&self.buffer),
                    JValue::Int(0),
                    JValue::Int(count),
                ],
            )
            .is_ok()
    }

    fn progress(&mut self, total: i64) -> bool {
        if self.progress.is_null() {
            return true;
        }
        self.env
            .call_method(&self.progress, "accept", "(J)V", &[JValue::Long(total)])
            .is_ok()
    }

    fn throw_limit(&mut self, limit: i64) {
        let _ = self
            .env
            .throw_new(LIMIT_ERROR, format!("响应体读取超过上限 ({limit} bytes)"));
    }
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_ResponseStreams_transferV1<'a>(
    mut env: JNIEnv<'a>,
    _: JClass<'a>,
    input: JObject<'a>,
    output: JObject<'a>,
    limit: i64,
    guard: JObject<'a>,
    progress: JObject<'a>,
) -> i64 {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if input.is_null() || guard.is_null() || limit < 0 {
            return None;
        }
        let buffer = env.new_byte_array(CHUNK).ok()?;
        let mut io = JniTransfer {
            env: &mut env,
            input,
            output,
            buffer,
            guard,
            progress,
        };
        transfer(&mut io, limit, false)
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
    _: JClass<'a>,
    source: JObject<'a>,
    output: JObject<'a>,
    buffer: JByteArray<'a>,
    length: i64,
    guard: JObject<'a>,
) -> i64 {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if output.is_null() || source.is_null() || guard.is_null() || buffer.is_null() || length < 0
        {
            return None;
        }
        let mut io = JniTransfer {
            env: &mut env,
            input: source,
            output,
            buffer,
            guard,
            progress: JObject::null(),
        };
        transfer(&mut io, length, true)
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
