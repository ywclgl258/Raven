//! Execute against the Android connection already held by Room.withTransaction.
//! The callback only binds existing host values and returns sqlite3_changes(). No
//! user-controlled identifiers, string interpolation of values, or retained JNI refs.
use jni::{
    objects::{JObject, JValue},
    sys::jint,
    JNIEnv,
};
use raven_core::database::mutations::mutate;
use std::panic::{catch_unwind, AssertUnwindSafe};

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_database_NativeWriter_mutateV1(
    mut env: JNIEnv,
    writer: JObject,
    kind: jint,
    columns: jint,
    rows: jint,
) -> jint {
    // A negative result aborts the entire Room transaction. An exception from
    // SQLite or cancellation stays pending and is delivered to the Kotlin caller.
    catch_unwind(AssertUnwindSafe(|| {
        if writer.is_null() || rows <= 0 {
            return None;
        }
        // One operation has at most two batch sizes and two repair statements.
        // Reuse the Java string across callbacks without retaining it past this JNI call.
        let mut prepared = Vec::new();
        let result = mutate(kind, columns, rows, |statement, index| {
            let slot = prepared.iter().position(|(key, _)| *key == statement.sql);
            let sql = if let Some(slot) = slot {
                &prepared[slot].1
            } else {
                let sql = env.auto_local(env.new_string(&statement.sql).ok()?);
                if env.exception_check().ok()? {
                    return None;
                }
                prepared.push((statement.sql.clone(), sql));
                &prepared.last()?.1
            };
            let changed = env
                .call_method(
                    &writer,
                    "execute",
                    "(Ljava/lang/String;II)I",
                    &[
                        JValue::Object(sql),
                        JValue::Int(index),
                        JValue::Int(statement.columns),
                    ],
                )
                .ok()?
                .i()
                .ok()?;
            if changed < 0 || env.exception_check().ok()? {
                return None;
            }
            Some(changed)
        });
        #[cfg(feature = "device-metrics")]
        {
            crate::device_metrics::record(803, result.is_some());
            crate::device_metrics::record(1000 + kind, result.is_some());
        }
        result
    }))
    .ok()
    .flatten()
    .unwrap_or(-1)
}
