//! P4 step 3: JNI-visible SQLite connection handles (feature `sqlite`).
//!
//! Reached through the existing `parseV1` operation dispatch, operations `550..=557`. Every
//! response starts with a status flag and then either the payload or an error message, so an
//! expected SQLite failure never looks like "no frame" to the host.

use super::connection::Connection;
use crate::wire::Reader;
use crate::{put_int, put_text};
use rusqlite::types::Value as SqlValue;
use std::collections::HashMap;
use std::path::Path;
use std::sync::{LazyLock, Mutex};

const TAG_NULL: i32 = 0;
const TAG_INTEGER: i32 = 1;
const TAG_REAL: i32 = 2;
const TAG_TEXT: i32 = 3;
const TAG_BLOB: i32 = 4;

struct Live {
    next: i32,
    connections: HashMap<i32, Connection>,
}

static LIVE: LazyLock<Mutex<Live>> =
    LazyLock::new(|| Mutex::new(Live { next: 1, connections: HashMap::new() }));

fn live() -> &'static Mutex<Live> {
    &LIVE
}

fn put_long(out: &mut Vec<u8>, value: i64) {
    out.extend_from_slice(&value.to_be_bytes());
}

fn fail(out: &mut Vec<u8>, message: &str) {
    put_int(out, 0);
    put_text(out, message);
}

pub(super) fn run(kind: i32, data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    let response = match kind {
        550 => open(&mut r),
        551 => execute(&mut r),
        552 => query(&mut r),
        553 => close(&mut r),
        554 => take_changes(&mut r),
        555 => snapshot(&mut r),
        556 => integrity(&mut r),
        557 => checkpoint(&mut r),
        _ => return None,
    };
    r.finish()?;
    Some(response)
}

fn read_value(r: &mut Reader<'_>) -> Option<SqlValue> {
    match r.int()? {
        TAG_NULL => Some(SqlValue::Null),
        TAG_INTEGER => Some(SqlValue::Integer(r.long()?)),
        TAG_REAL => Some(SqlValue::Real(f64::from_bits(r.long()? as u64))),
        TAG_TEXT => Some(SqlValue::Text(r.text()?.to_owned())),
        TAG_BLOB => {
            let size = usize::try_from(r.int()?).ok()?;
            let (bytes, rest) = r.0.split_at_checked(size)?;
            r.0 = rest;
            Some(SqlValue::Blob(bytes.to_vec()))
        }
        _ => None,
    }
}

fn write_value(out: &mut Vec<u8>, value: &SqlValue) {
    match value {
        SqlValue::Null => put_int(out, TAG_NULL),
        SqlValue::Integer(number) => {
            put_int(out, TAG_INTEGER);
            put_long(out, *number);
        }
        SqlValue::Real(number) => {
            put_int(out, TAG_REAL);
            put_long(out, number.to_bits() as i64);
        }
        SqlValue::Text(text) => {
            put_int(out, TAG_TEXT);
            put_text(out, text);
        }
        SqlValue::Blob(bytes) => {
            put_int(out, TAG_BLOB);
            put_int(out, bytes.len() as i32);
            out.extend_from_slice(bytes);
        }
    }
}

fn read_request(r: &mut Reader<'_>) -> Option<(i32, String, Vec<SqlValue>)> {
    let handle = r.int()?;
    let sql = r.text()?.to_owned();
    let count = r.count()?;
    let params = (0..count).map(|_| read_value(r)).collect::<Option<Vec<_>>>()?;
    Some((handle, sql, params))
}

fn open(r: &mut Reader<'_>) -> Vec<u8> {
    let mut out = Vec::new();
    let Some(path) = r.text() else {
        fail(&mut out, "missing path");
        return out;
    };
    let result = if path.is_empty() {
        Connection::open_in_memory()
    } else {
        Connection::open(Path::new(path))
    };
    match result {
        Ok(connection) => {
            let mut state = live().lock().unwrap_or_else(|poisoned| poisoned.into_inner());
            let handle = state.next;
            state.next = state.next.wrapping_add(1);
            state.connections.insert(handle, connection);
            put_int(&mut out, 1);
            put_int(&mut out, handle);
        }
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

fn execute(r: &mut Reader<'_>) -> Vec<u8> {
    let mut out = Vec::new();
    let Some((handle, sql, params)) = read_request(r) else {
        fail(&mut out, "malformed request");
        return out;
    };
    let state = live().lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    let Some(connection) = state.connections.get(&handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    match connection.execute(&sql, &params) {
        Ok(changes) => {
            put_int(&mut out, 1);
            put_int(&mut out, changes as i32);
        }
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

fn query(r: &mut Reader<'_>) -> Vec<u8> {
    let mut out = Vec::new();
    let Some((handle, sql, params)) = read_request(r) else {
        fail(&mut out, "malformed request");
        return out;
    };
    let state = live().lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    let Some(connection) = state.connections.get(&handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    match connection.query(&sql, &params) {
        Ok(rows) => {
            put_int(&mut out, 1);
            put_int(&mut out, rows.len() as i32);
            for row in &rows {
                put_int(&mut out, row.len() as i32);
                for value in row {
                    write_value(&mut out, value);
                }
            }
        }
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

fn close(r: &mut Reader<'_>) -> Vec<u8> {
    let mut out = Vec::new();
    let Some(handle) = r.int() else {
        fail(&mut out, "missing handle");
        return out;
    };
    let removed = live()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
        .connections
        .remove(&handle)
        .is_some();
    put_int(&mut out, 1);
    put_int(&mut out, i32::from(removed));
    out
}

fn take_changes(r: &mut Reader<'_>) -> Vec<u8> {
    let mut out = Vec::new();
    let Some(handle) = r.int() else {
        fail(&mut out, "missing handle");
        return out;
    };
    let state = live().lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    let Some(connection) = state.connections.get(&handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    let changes = connection.take_committed_changes();
    put_int(&mut out, 1);
    put_int(&mut out, changes.len() as i32);
    for name in &changes {
        put_text(&mut out, name);
    }
    out
}

fn snapshot(r: &mut Reader<'_>) -> Vec<u8> {
    let mut out = Vec::new();
    let (Some(handle), Some(path)) = (r.int(), r.text()) else {
        fail(&mut out, "malformed request");
        return out;
    };
    let state = live().lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    let Some(connection) = state.connections.get(&handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    match connection.snapshot_to(Path::new(path)) {
        Ok(()) => put_int(&mut out, 1),
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

fn integrity(r: &mut Reader<'_>) -> Vec<u8> {
    let mut out = Vec::new();
    let Some(handle) = r.int() else {
        fail(&mut out, "missing handle");
        return out;
    };
    let state = live().lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    let Some(connection) = state.connections.get(&handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    match connection.integrity_check() {
        Ok(result) => {
            put_int(&mut out, 1);
            put_text(&mut out, &result);
        }
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

fn checkpoint(r: &mut Reader<'_>) -> Vec<u8> {
    let mut out = Vec::new();
    let Some(handle) = r.int() else {
        fail(&mut out, "missing handle");
        return out;
    };
    let state = live().lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    let Some(connection) = state.connections.get(&handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    match connection.wal_checkpoint_truncate() {
        Ok((busy, log, checkpointed)) => {
            put_int(&mut out, 1);
            put_int(&mut out, busy as i32);
            put_int(&mut out, log as i32);
            put_int(&mut out, checkpointed as i32);
        }
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn int(value: i32) -> Vec<u8> {
        value.to_be_bytes().to_vec()
    }

    fn text(value: &str) -> Vec<u8> {
        let mut out = int(value.len() as i32);
        out.extend_from_slice(value.as_bytes());
        out
    }

    fn call(kind: i32, input: &[u8]) -> Vec<u8> {
        run(kind, input).expect("frame")
    }

    #[test]
    fn open_execute_query_changes_and_close_round_trip_over_the_wire() {
        let mut request = text("");
        let opened = call(550, &request);
        let mut r = Reader(&opened);
        assert_eq!(r.int(), Some(1));
        let handle = r.int().unwrap();
        assert!(r.finish().is_some());

        request.clear();
        request.extend(int(handle));
        request.extend(text("CREATE TABLE kv (k TEXT PRIMARY KEY, v INTEGER)"));
        request.extend(int(0));
        let created = call(551, &request);
        let mut r = Reader(&created);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(0));
        assert!(r.finish().is_some());

        request.clear();
        request.extend(int(handle));
        request.extend(text("INSERT INTO kv (k, v) VALUES (?1, ?2)"));
        request.extend(int(2));
        request.extend(int(TAG_TEXT));
        request.extend(text("a"));
        request.extend(int(TAG_INTEGER));
        request.extend(7i64.to_be_bytes());
        let inserted = call(551, &request);
        let mut r = Reader(&inserted);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(1));
        assert!(r.finish().is_some());

        let changes = call(554, &int(handle));
        let mut r = Reader(&changes);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("kv"));
        assert!(r.finish().is_some());

        request.clear();
        request.extend(int(handle));
        request.extend(text("SELECT k, v FROM kv WHERE k = ?1"));
        request.extend(int(1));
        request.extend(int(TAG_TEXT));
        request.extend(text("a"));
        let rows = call(552, &request);
        let mut r = Reader(&rows);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(2));
        assert_eq!(r.int(), Some(TAG_TEXT));
        assert_eq!(r.text(), Some("a"));
        assert_eq!(r.int(), Some(TAG_INTEGER));
        assert_eq!(r.long(), Some(7));
        assert!(r.finish().is_some());

        let closed = call(553, &int(handle));
        let mut r = Reader(&closed);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(1));
        let after = call(552, &{
            let mut request = int(handle);
            request.extend(text("SELECT 1"));
            request.extend(int(0));
            request
        });
        let mut r = Reader(&after);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("unknown connection"));
    }

    #[test]
    fn sqlite_failures_are_reported_as_flagged_messages() {
        let opened = call(550, &text(""));
        let mut r = Reader(&opened);
        let _ = r.int().unwrap();
        let handle = r.int().unwrap();
        let mut create = int(handle);
        create.extend(text("CREATE TABLE u (k TEXT PRIMARY KEY)"));
        create.extend(int(0));
        let _ = call(551, &create);
        for _ in 0..2 {
            let mut insert = int(handle);
            insert.extend(text("INSERT INTO u (k) VALUES (?1)"));
            insert.extend(int(1));
            insert.extend(int(TAG_TEXT));
            insert.extend(text("x"));
            let response = call(551, &insert);
            let mut r = Reader(&response);
            if r.int() == Some(0) {
                assert!(r.text().unwrap().contains("UNIQUE"), "expected unique constraint message");
                return;
            }
        }
        panic!("second insert must fail");
    }
}
