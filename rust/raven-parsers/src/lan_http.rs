//! HTTP/1.1 for the DLNA control channel only. Use a numeric RFC1918 endpoint or caller-owned
//! streams, never follow redirects, replay a POST or retain handles.
mod socket;
use jni::{
    objects::{JByteArray, JClass, JObject, JValue},
    sys::jbyteArray,
    JNIEnv,
};
use raven_core::lan_http::{head, invalid, response, Result, BODY, HEAD, LINE};
use std::{
    io::{BufReader, Read},
    panic::{catch_unwind, AssertUnwindSafe},
    ptr::null_mut,
};

struct Incoming<'a, 'local> {
    env: &'a mut JNIEnv<'local>,
    input: JObject<'local>,
    scratch: JByteArray<'local>,
    guard: JObject<'local>,
}
impl Read for Incoming<'_, '_> {
    fn read(&mut self, bytes: &mut [u8]) -> Result<usize> {
        if bytes.is_empty() {
            return Ok(0);
        }
        let len = bytes.len().min(LINE) as i32;
        self.env
            .call_method(&self.guard, "run", "()V", &[])
            .map_err(|_| invalid())?;
        let n = self
            .env
            .call_method(
                &self.input,
                "read",
                "([BII)I",
                &[
                    JValue::Object(&self.scratch),
                    JValue::Int(0),
                    JValue::Int(len),
                ],
            )
            .and_then(|v| v.i())
            .map_err(|_| invalid())?;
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
        env.call_method(&guard, "run", "()V", &[]).ok()?;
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
