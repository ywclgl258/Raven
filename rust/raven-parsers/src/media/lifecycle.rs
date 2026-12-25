//! JNI wrapper for the media command lifecycle. Pure state machine lives in `raven-core`.
use jni::{
    objects::{JObject, JValue},
    sys::{jboolean, jint},
    JNIEnv,
};
use raven_core::media::lifecycle::execute;
use std::panic::{catch_unwind, AssertUnwindSafe};

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_media_NativeMediaCommands_executeV1(
    mut env: JNIEnv,
    bridge: JObject,
    event: jint,
    state: jint,
) -> jboolean {
    let accepted = catch_unwind(AssertUnwindSafe(|| {
        // A JVM/linkage exception must cross JNI untouched. Callback-reported
        // platform failures, in contrast, still allow compensating calls.
        let mut jni_failed = false;
        let accepted = execute(event, state, |effect| {
            if jni_failed {
                return false;
            }
            match env
                .call_method(
                    &bridge,
                    "applyEffect",
                    "(I)Z",
                    &[JValue::Int(effect.code())],
                )
                .and_then(|v| v.z())
            {
                Ok(ok) => ok,
                Err(_) => {
                    jni_failed = true;
                    false
                }
            }
        });
        accepted && !jni_failed
    }))
    .unwrap_or(false);
    #[cfg(feature = "device-metrics")]
    crate::device_metrics::record(723, accepted);
    jboolean::from(accepted)
}
