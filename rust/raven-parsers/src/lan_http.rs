//! HTTP/1.1 for the DLNA control channel only. Use a numeric RFC1918 endpoint or caller-owned
//! streams, never follow redirects, replay a POST or retain handles.
mod socket;
use jni::{
    objects::{JByteArray, JClass, JMethodID, JObject, JValue},
    signature::{Primitive, ReturnType},
    sys::jbyteArray,
    JNIEnv,
};
use raven_core::lan_http::{head, invalid, response, Result, BODY, HEAD, LINE};
use std::{
    io::{BufReader, Read},
    panic::{catch_unwind, AssertUnwindSafe},
    ptr::null_mut,
};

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

struct Incoming<'a, 'local> {
    env: &'a mut JNIEnv<'local>,
    input: JObject<'local>,
    scratch: JByteArray<'local>,
    guard: JObject<'local>,
    guard_run: JMethodID,
    input_read: JMethodID,
}
impl Read for Incoming<'_, '_> {
    fn read(&mut self, bytes: &mut [u8]) -> Result<usize> {
        if bytes.is_empty() {
            return Ok(0);
        }
        let len = bytes.len().min(LINE) as i32;
        // SAFETY: guard_run was resolved from guard's runtime class with signature ()V.
        unsafe {
            self.env.call_method_unchecked(
                &self.guard,
                self.guard_run,
                ReturnType::Primitive(Primitive::Void),
                &[],
            )
        }
        .map_err(|_| invalid())?;
        if self.env.exception_check().unwrap_or(true) {
            return Err(invalid());
        }
        let args = [
            JValue::Object(&self.scratch).as_jni(),
            JValue::Int(0).as_jni(),
            JValue::Int(len).as_jni(),
        ];
        // SAFETY: input_read was resolved from input's runtime class with signature ([BII)I.
        let n = unsafe {
            self.env.call_method_unchecked(
                &self.input,
                self.input_read,
                ReturnType::Primitive(Primitive::Int),
                &args,
            )
        }
        .and_then(|v| v.i())
        .map_err(|_| invalid())?;
        if self.env.exception_check().unwrap_or(true) {
            return Err(invalid());
        }
        if n == -1 {
            return Ok(0);
        }
        if n <= 0 || n > len {
            return Err(invalid());
        }
        self.env
            .get_byte_array_region(&self.scratch, 0, crate::as_i8_mut(&mut bytes[..n as usize]))
            .map_err(|_| invalid())?;
        if self.env.exception_check().map_err(|_| invalid())? {
            return Err(invalid());
        }
        Ok(n as usize)
    }
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_media_cast_NativeLanHttp_exchangeV1<'local>(
    mut env: JNIEnv<'local>,
    _: JClass<'local>,
    input: JObject<'local>,
    output: JObject<'local>,
    packet: JByteArray<'local>,
    body: JByteArray<'local>,
    guard: JObject<'local>,
) -> jbyteArray {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if packet.is_null() || input.is_null() || output.is_null() || guard.is_null() {
            let _ = env.throw_new("java/lang/IllegalArgumentException", "Missing HTTP input");
            return None;
        }
        if env.exception_check().unwrap_or(true) {
            return None;
        }
        let n = env.get_array_length(&packet).ok()? as usize;
        if env.exception_check().ok()? {
            return None;
        }
        let size = if body.is_null() {
            None
        } else {
            Some(env.get_array_length(&body).ok()? as usize)
        };
        if env.exception_check().ok()? {
            return None;
        }
        if !(1..=HEAD).contains(&n) || size.is_some_and(|s| s > BODY) {
            let _ = env.throw_new(
                "java/lang/IllegalArgumentException",
                "Invalid HTTP input size",
            );
            return None;
        }
        let mut data = vec![0; n];
        env.get_byte_array_region(&packet, 0, crate::as_i8_mut(&mut data))
            .ok()?;
        if env.exception_check().ok()? {
            return None;
        }
        let header = head(&data, size)?;
        let encoded = env.byte_array_from_slice(&header).ok()?;
        if env.exception_check().ok()? {
            return None;
        }
        let scratch = env.new_byte_array(LINE as i32).ok()?;
        if env.exception_check().ok()? {
            return None;
        }
        let guard_run = resolve_method(&mut env, &guard, "run", "()V")?;
        let input_read = resolve_method(&mut env, &input, "read", "([BII)I")?;
        // SAFETY: guard_run was resolved from guard's runtime class with signature ()V.
        unsafe {
            env.call_method_unchecked(
                &guard,
                guard_run,
                ReturnType::Primitive(Primitive::Void),
                &[],
            )
        }
        .ok()?;
        if env.exception_check().unwrap_or(true) {
            return None;
        }
        env.call_method(&output, "write", "([B)V", &[JValue::Object(&encoded)])
            .ok()?;
        // SOAP payloads can contain relay URLs. Forward the JVM array without copying to Rust.
        if size.is_some() {
            env.call_method(&output, "write", "([B)V", &[JValue::Object(&body)])
                .ok()?;
        }
        env.call_method(&output, "flush", "()V", &[]).ok()?;
        let incoming = Incoming {
            env: &mut env,
            input,
            scratch,
            guard,
            guard_run,
            input_read,
        };
        let payload = response(&mut BufReader::with_capacity(LINE, incoming)).ok()?;
        let bytes = env.byte_array_from_slice(&payload).ok()?;
        (!env.exception_check().ok()?).then(|| bytes.into_raw())
    }))
    .ok()
    .flatten();
    if let Some(bytes) = result {
        return bytes;
    }
    if matches!(env.exception_check(), Ok(false)) {
        let _ = env.throw_new(
            "java/io/IOException",
            "Invalid or incomplete LAN HTTP exchange",
        );
    }
    null_mut()
}
