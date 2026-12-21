//! Drive Android SQLite through the current Room handle. No raw database pointer,
//! secondary connection or reference to the coroutine survives this JNI call.
use super::maintenance_sql;
use jni::{
    objects::{JObject, JValue},
    sys::{jboolean, JNI_FALSE, JNI_TRUE},
    JNIEnv,
};
use std::panic::{catch_unwind, AssertUnwindSafe};

#[derive(Debug, PartialEq)]
enum Step<'a> {
    Begin,
    Sql(&'a str),
    Work,
    Successful,
    End,
}

fn transaction(bulk: bool, mut call: impl FnMut(Step<'_>) -> Option<()>) -> Option<()> {
    call(Step::Begin)?;
    // The schema changes are transactional too. On failure SQLite rolls back the
    // trigger drops together with the data, without running more DDL on a failed DB.
    let outcome = (|| {
        if bulk {
            for sql in maintenance_sql(13)? {
                call(Step::Sql(&sql))?;
            }
        }
        call(Step::Work)?;
        if bulk {
            for action in [14, 12] {
                for sql in maintenance_sql(action)? {
                    call(Step::Sql(&sql))?;
                }
            }
        }
        call(Step::Successful)
    })();
    // Room ends without a success mark on any error. Only the outermost end
    // releases the SQLite connection and refreshes Room invalidation observers.
    call(Step::End)?;
    outcome
}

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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn failures_before_success_end_without_a_commit() {
        for bulk in [false, true] {
            let mut trace = Vec::new();
            assert!(transaction(bulk, |step| {
                trace.push(format!("{step:?}"));
                Some(())
            })
            .is_some());
            assert_eq!(trace.first().unwrap(), "Begin");
            assert_eq!(trace[trace.len() - 2], "Successful");
            assert_eq!(trace.last().unwrap(), "End");
            assert_eq!(
                trace.iter().position(|s| s == "Work"),
                Some(if bulk { 43 } else { 1 })
            );
            assert_eq!(trace.len(), if bulk { 103 } else { 4 });
            for failed in 0..trace.len() {
                let mut calls = Vec::new();
                let result = transaction(bulk, |step| {
                    calls.push(format!("{step:?}"));
                    (calls.len() != failed + 1).then_some(())
                });
                assert!(result.is_none());
                let mut expected = trace[..=failed].to_vec();
                if failed > 0 && failed + 1 < trace.len() {
                    expected.push("End".into());
                }
                assert_eq!(calls, expected);
            }
        }
    }
}
