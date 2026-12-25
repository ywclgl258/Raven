//! Drive Android SQLite through the current Room handle. No raw database pointer,
//! secondary connection or reference to the coroutine survives this JNI call.
use jni::{
    objects::{JObject, JValue},
    sys::{jboolean, JNI_FALSE, JNI_TRUE},
    JNIEnv,
};
use raven_core::database::transaction::{transaction, Step};
use std::panic::{catch_unwind, AssertUnwindSafe};

fn finish(env: &mut JNIEnv, bridge: &JObject) -> Option<()> {
    if !env.exception_check().ok()? {
        return env.call_method(bridge, "end", "()V", &[]).ok()?.v().ok();
    }
    // JNI cannot invoke the rollback callback with a pending SQLite exception or
    // coroutine cancellation. Preserve its identity even if cleanup also fails.
    let primary = env.exception_occurred().ok()?;
    env.exception_clear().ok()?;
    let result = env.call_method(bridge, "end", "()V", &[]);
    if result.is_err() && env.exception_check().ok()? {
        let cleanup = env.exception_occurred().ok()?;
        env.exception_clear().ok()?;
        let suppressed = env.call_method(
            &primary,
            "addSuppressed",
            "(Ljava/lang/Throwable;)V",
            &[JValue::Object(&cleanup)],
        );
        if suppressed.is_err() && env.exception_check().ok()? {
            env.exception_clear().ok()?;
        }
    }
    env.throw(primary).ok()?;
    None
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_database_NativeRoomTransaction_transactionV1(
    mut env: JNIEnv,
    bridge: JObject,
    bulk: jboolean,
) -> jboolean {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if bridge.is_null() || !matches!(bulk, JNI_FALSE | JNI_TRUE) {
            return None;
        }
        transaction(bulk == JNI_TRUE, |step| {
            let name = match step {
                Step::Begin => "begin",
                Step::Work => "work",
                Step::Successful => "successful",
                Step::End => return finish(&mut env, &bridge),
                Step::Sql(sql) => {
                    let statement = env.auto_local(env.new_string(sql).ok()?);
                    return env
                        .call_method(
                            &bridge,
                            "execute",
                            "(Ljava/lang/String;)V",
                            &[JValue::Object(&statement)],
                        )
                        .ok()?
                        .v()
                        .ok();
                }
            };
            env.call_method(&bridge, name, "()V", &[]).ok()?.v().ok()
        })
    }));
    let ok = matches!(result, Ok(Some(())));
    #[cfg(feature = "device-metrics")]
    crate::device_metrics::record(if bulk == JNI_TRUE { 821 } else { 820 }, ok);
    jboolean::from(ok)
}
