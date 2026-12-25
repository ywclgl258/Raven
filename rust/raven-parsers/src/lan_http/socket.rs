//! DLNA control has a single request per connection. Resolve no hostnames and never
//! feed an address received in a response back into this transport.
use jni::{
    objects::{JByteArray, JClass, JObject},
    sys::jbyteArray,
    JNIEnv,
};
use raven_core::lan_http::socket::{renderer, transfer};
use raven_core::lan_http::{head, invalid, BODY, HEAD};
use raven_core::wire::Reader;
use std::{
    io,
    panic::{catch_unwind, AssertUnwindSafe},
    ptr::null_mut,
};

fn read_bytes(env: &mut JNIEnv<'_>, bytes: &JByteArray<'_>, max: usize) -> Option<Vec<u8>> {
    if bytes.is_null() {
        return None;
    }
    let size = env.get_array_length(bytes).ok()? as usize;
    if env.exception_check().ok()? || size > max {
        return None;
    }
    let mut out = vec![0u8; size];
    if size > 0 {
        env.get_byte_array_region(bytes, 0, crate::as_i8_mut(&mut out))
            .ok()?;
    }
    (!env.exception_check().ok()?).then_some(out)
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_media_cast_NativeLanHttp_requestV1(
    mut env: JNIEnv,
    _: JClass,
    packet: JByteArray,
    body: JByteArray,
    guard: JObject,
) -> jbyteArray {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if guard.is_null() {
            return None;
        }
        let bytes = read_bytes(&mut env, &packet, HEAD)?;
        let mut reader = Reader(&bytes);
        reader.text()?;
        reader.text()?;
        let endpoint = renderer(reader.text()?)?;
        let payload = if body.is_null() {
            None
        } else {
            Some(read_bytes(&mut env, &body, BODY)?)
        };
        let header = head(&bytes, payload.as_ref().map(Vec::len))?;
        let reply = transfer(
            endpoint,
            &header,
            payload.as_deref().unwrap_or_default(),
            || {
                env.call_method(&guard, "run", "()V", &[])
                    .map_err(|_| invalid())?;
                Ok(())
            },
        );
        if env.exception_check().ok()? {
            return None;
        }
        let data = match reply {
            Ok(data) => data,
            Err(e)
                if matches!(
                    e.kind(),
                    io::ErrorKind::TimedOut | io::ErrorKind::WouldBlock
                ) =>
            {
                let _ = env.throw_new("java/net/SocketTimeoutException", "LAN control timeout");
                return None;
            }
            Err(_) => return None,
        };
        let out = env.byte_array_from_slice(&data).ok()?;
        (!env.exception_check().ok()?).then(|| out.into_raw())
    }))
    .ok()
    .flatten();
    #[cfg(feature = "device-metrics")]
    crate::device_metrics::record(804, result.is_some());
    if let Some(out) = result {
        return out;
    }
    if matches!(env.exception_check(), Ok(false)) {
        let _ = env.throw_new("java/io/IOException", "LAN HTTP transport failed");
    }
    null_mut()
}
