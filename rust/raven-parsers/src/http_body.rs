//! Read a decoded response into a JVM byte[] without copying its contents into Rust.
//! OkHttp retains TLS, transparent compression and ownership of the input stream.
use jni::{
    objects::{JByteArray, JClass, JMethodID, JObject, JValue},
    signature::{Primitive, ReturnType},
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

fn resolve_method<'a>(
    env: &mut JNIEnv<'a>,
    obj: &JObject<'a>,
    name: &str,
    sig: &str,
) -> Option<JMethodID> {
    if obj.is_null() || env.exception_check().unwrap_or(true) {
        return None;
    }
    let class = env.get_object_class(obj).ok()?;
    let id = env.get_method_id(&class, name, sig).ok();
    let _ = env.delete_local_ref(class);
    if env.exception_check().unwrap_or(true) {
        return None;
    }
    id
}

struct JniRead<'a, 'local> {
    env: &'a mut JNIEnv<'local>,
    stream: JObject<'local>,
    guard: JObject<'local>,
    buffer: Option<JByteArray<'local>>,
    guard_run: JMethodID,
    stream_read_byte: JMethodID,
    stream_read_buf: JMethodID,
}

impl ReadSink for JniRead<'_, '_> {
    fn guard(&mut self) -> bool {
        // Preserve the pending exception. Diagnostics only identify the failed phase.
        // SAFETY: guard_run was resolved from guard's runtime class with signature ()V.
        let call = unsafe {
            self.env.call_method_unchecked(
                &self.guard,
                self.guard_run,
                ReturnType::Primitive(Primitive::Void),
                &[],
            )
        };
        let failed = call.is_err() || self.env.exception_check().unwrap_or(true);
        #[cfg(feature = "device-metrics")]
        if failed {
            crate::device_metrics::record(808, false);
        }
        !failed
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
        // SAFETY: stream_read_byte was resolved from stream's runtime class with signature ()I.
        let value = match unsafe {
            self.env.call_method_unchecked(
                &self.stream,
                self.stream_read_byte,
                ReturnType::Primitive(Primitive::Int),
                &[],
            )
        } {
            Ok(value) if !self.env.exception_check().unwrap_or(true) => value,
            _ => {
                #[cfg(feature = "device-metrics")]
                crate::device_metrics::record(809, false);
                return None;
            }
        };
        value.i().ok()
    }

    fn read(&mut self, offset: i32, len: i32) -> Option<i32> {
        let buffer = self.buffer.as_ref()?;
        let args = [
            JValue::Object(buffer).as_jni(),
            JValue::Int(offset).as_jni(),
            JValue::Int(len).as_jni(),
        ];
        // SAFETY: stream_read_buf was resolved from stream's runtime class with signature ([BII)I.
        let value = match unsafe {
            self.env.call_method_unchecked(
                &self.stream,
                self.stream_read_buf,
                ReturnType::Primitive(Primitive::Int),
                &args,
            )
        } {
            Ok(value) if !self.env.exception_check().unwrap_or(true) => value,
            _ => {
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
    let guard_run = resolve_method(env, &guard, "run", "()V")?;
    let stream_read_byte = resolve_method(env, &stream, "read", "()I")?;
    let stream_read_buf = resolve_method(env, &stream, "read", "([BII)I")?;
    let mut target = JniRead {
        env: &mut *env,
        stream,
        guard,
        buffer: None,
        guard_run,
        stream_read_byte,
        stream_read_buf,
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
    guard_run: JMethodID,
    input_read_buf: Option<JMethodID>,
    input_read_range: Option<JMethodID>,
    output_write: Option<JMethodID>,
    progress_accept: Option<JMethodID>,
}

impl TransferIo for JniTransfer<'_, '_> {
    fn guard(&mut self) -> bool {
        // SAFETY: guard_run was resolved from guard's runtime class with signature ()V.
        unsafe {
            self.env.call_method_unchecked(
                &self.guard,
                self.guard_run,
                ReturnType::Primitive(Primitive::Void),
                &[],
            )
        }
        .is_ok()
            && !self.env.exception_check().unwrap_or(true)
    }

    fn capacity(&mut self) -> Option<i32> {
        let len = self.env.get_array_length(&self.buffer).ok()?;
        (!self.env.exception_check().unwrap_or(true)).then_some(len)
    }

    fn read(&mut self, requested: i32, relay: bool) -> Option<i32> {
        let value = if relay {
            let method_id = self.input_read_range?;
            let args = [
                JValue::Object(&self.buffer).as_jni(),
                JValue::Int(0).as_jni(),
                JValue::Int(requested).as_jni(),
            ];
            // SAFETY: input_read_range was resolved from input's runtime class with signature ([BII)I.
            unsafe {
                self.env.call_method_unchecked(
                    &self.input,
                    method_id,
                    ReturnType::Primitive(Primitive::Int),
                    &args,
                )
            }
        } else {
            let method_id = self.input_read_buf?;
            let args = [JValue::Object(&self.buffer).as_jni()];
            // SAFETY: input_read_buf was resolved from input's runtime class with signature ([B)I.
            unsafe {
                self.env.call_method_unchecked(
                    &self.input,
                    method_id,
                    ReturnType::Primitive(Primitive::Int),
                    &args,
                )
            }
        };
        let value = value.ok()?;
        if self.env.exception_check().unwrap_or(true) {
            return None;
        }
        value.i().ok()
    }

    fn write(&mut self, count: i32) -> bool {
        if self.output.is_null() {
            return true;
        }
        let Some(method_id) = self.output_write else {
            return false;
        };
        let args = [
            JValue::Object(&self.buffer).as_jni(),
            JValue::Int(0).as_jni(),
            JValue::Int(count).as_jni(),
        ];
        // SAFETY: output_write was resolved from output's runtime class with signature ([BII)V.
        unsafe {
            self.env.call_method_unchecked(
                &self.output,
                method_id,
                ReturnType::Primitive(Primitive::Void),
                &args,
            )
        }
        .is_ok()
            && !self.env.exception_check().unwrap_or(true)
    }

    fn progress(&mut self, total: i64) -> bool {
        if self.progress.is_null() {
            return true;
        }
        let Some(method_id) = self.progress_accept else {
            return false;
        };
        let args = [JValue::Long(total).as_jni()];
        // SAFETY: progress_accept was resolved from progress's runtime class with signature (J)V.
        unsafe {
            self.env.call_method_unchecked(
                &self.progress,
                method_id,
                ReturnType::Primitive(Primitive::Void),
                &args,
            )
        }
        .is_ok()
            && !self.env.exception_check().unwrap_or(true)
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
        let guard_run = resolve_method(&mut env, &guard, "run", "()V")?;
        let input_read_buf = Some(resolve_method(&mut env, &input, "read", "([B)I")?);
        let output_write = if output.is_null() {
            None
        } else {
            Some(resolve_method(&mut env, &output, "write", "([BII)V")?)
        };
        let progress_accept = if progress.is_null() {
            None
        } else {
            Some(resolve_method(&mut env, &progress, "accept", "(J)V")?)
        };
        let buffer = env.new_byte_array(CHUNK).ok()?;
        if buffer.is_null() || env.exception_check().unwrap_or(true) {
            return None;
        }
        let mut io = JniTransfer {
            env: &mut env,
            input,
            output,
            buffer,
            guard,
            progress,
            guard_run,
            input_read_buf,
            input_read_range: None,
            output_write,
            progress_accept,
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
        let guard_run = resolve_method(&mut env, &guard, "run", "()V")?;
        let input_read_range = Some(resolve_method(&mut env, &source, "read", "([BII)I")?);
        let output_write = Some(resolve_method(&mut env, &output, "write", "([BII)V")?);
        let mut io = JniTransfer {
            env: &mut env,
            input: source,
            output,
            buffer,
            guard,
            progress: JObject::null(),
            guard_run,
            input_read_buf: None,
            input_read_range,
            output_write,
            progress_accept: None,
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
