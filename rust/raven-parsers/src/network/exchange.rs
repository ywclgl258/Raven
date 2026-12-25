//! Drive the shared OkHttp adapter synchronously. Only opaque operations touch
//! a URL, user-supplied headers or a request body. The async call and its
//! cancellation handler are owned entirely by the managed continuation.
use jni::{
    objects::{JByteArray, JObject, JValue},
    sys::jboolean,
    JNIEnv,
};
use raven_core::network::exchange::MAX_POLICY;
use raven_core::network::{policy, Plan};
use raven_core::wire::Reader;
use std::panic::{catch_unwind, AssertUnwindSafe};

fn dispatch(
    env: &mut JNIEnv<'_>,
    target: &JObject<'_>,
    plan: Plan<'_>,
    signed: bool,
    headers: bool,
    range: bool,
) -> Option<()> {
    // The dedicated signed client enforces its own DNS and origin allowlist.
    let route = if signed { "signed" } else { &plan.variant };
    let route = env.new_string(route).ok()?;
    let method = env.new_string(plan.method).ok()?;
    for (apply, name) in [
        (plan.single, "singleExchange"),
        (headers, "copyHeaders"),
        (range, "applyRange"),
        (plan.no_store, "disableCache"),
    ] {
        if apply {
            env.call_method(target, name, "()V", &[]).ok()?;
        }
    }
    if plan.public_read && !signed && (!range || plan.allow_range) {
        env.call_method(target, "publicRead", "(J)V", &[JValue::Long(plan.limit)])
            .ok()?;
    }
    env.call_method(
        target,
        "applyMethod",
        "(Ljava/lang/String;ZZ)V",
        &[
            JValue::Object(&method),
            JValue::Bool(plan.has_body.into()),
            JValue::Bool(plan.one_shot.into()),
        ],
    )
    .ok()?;
    // Only this final operation can queue a call. No retry path is permitted
    // after a JVM exception, including one thrown from the queue itself.
    env.call_method(
        target,
        "submit",
        "(Ljava/lang/String;JJ)V",
        &[
            JValue::Object(&route),
            JValue::Long(plan.timeout),
            JValue::Long(plan.limit),
        ],
    )
    .ok()?;
    Some(())
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_network_NativeSiteExchange_enqueueV1(
    mut env: JNIEnv<'_>,
    target: JObject<'_>,
    packet: JByteArray<'_>,
    signed: jboolean,
    headers: jboolean,
    range: jboolean,
) {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if packet.is_null() || target.is_null() {
            return None;
        }
        let size = usize::try_from(env.get_array_length(&packet).ok()?).ok()?;
        if !(1..=MAX_POLICY).contains(&size) || env.exception_check().ok()? {
            return None;
        }
        let mut buf = [0u8; MAX_POLICY];
        let data = &mut buf[..size];
        env.get_byte_array_region(&packet, 0, crate::as_i8_mut(data))
            .ok()?;
        if env.exception_check().ok()? {
            return None;
        }
        let Some(plan) = policy(Reader(data)) else {
            let _ = env.throw_new(
                "java/lang/IllegalArgumentException",
                "Invalid HTTP request policy",
            );
            return None;
        };
        dispatch(
            &mut env,
            &target,
            plan,
            signed != 0,
            headers != 0,
            range != 0,
        )
    }));
    #[cfg(feature = "device-metrics")]
    crate::device_metrics::record(801, matches!(result, Ok(Some(()))));
    if !matches!(result, Ok(Some(()))) && matches!(env.exception_check(), Ok(false)) {
        let _ = env.throw_new("java/io/IOException", "Cannot submit HTTP request");
    }
}
