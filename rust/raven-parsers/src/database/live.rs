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
use std::sync::{Arc, LazyLock, Mutex};

const TAG_NULL: i32 = 0;
const TAG_INTEGER: i32 = 1;
const TAG_REAL: i32 = 2;
const TAG_TEXT: i32 = 3;
const TAG_BLOB: i32 = 4;

struct Live {
    next: i32,
    connections: HashMap<i32, Arc<Mutex<Connection>>>,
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
    let request = parse(kind, &mut r)?;
    // Reject trailing bytes before anything is opened, executed or drained.
    r.finish()?;
    Some(dispatch(request))
}

enum Request {
    Open(String),
    Execute {
        handle: i32,
        sql: String,
        params: Vec<SqlValue>,
    },
    Query {
        handle: i32,
        sql: String,
        params: Vec<SqlValue>,
    },
    Close(i32),
    TakeChanges(i32),
    Snapshot {
        handle: i32,
        path: String,
    },
    Integrity(i32),
    Checkpoint(i32),
}

fn parse(kind: i32, r: &mut Reader<'_>) -> Option<Request> {
    match kind {
        550 => Some(Request::Open(r.text()?.to_owned())),
        551 | 552 => {
            let (handle, sql, params) = read_request(r)?;
            if kind == 551 {
                Some(Request::Execute { handle, sql, params })
            } else {
                Some(Request::Query { handle, sql, params })
            }
        }
        553 => Some(Request::Close(r.int()?)),
        554 => Some(Request::TakeChanges(r.int()?)),
        555 => {
            let handle = r.int()?;
            let path = r.text()?.to_owned();
            Some(Request::Snapshot { handle, path })
        }
        556 => Some(Request::Integrity(r.int()?)),
        557 => Some(Request::Checkpoint(r.int()?)),
        _ => None,
    }
}

fn dispatch(request: Request) -> Vec<u8> {
    match request {
        Request::Open(path) => open(&path),
        Request::Execute { handle, sql, params } => execute(handle, &sql, &params),
        Request::Query { handle, sql, params } => query(handle, &sql, &params),
        Request::Close(handle) => close(handle),
        Request::TakeChanges(handle) => take_changes(handle),
        Request::Snapshot { handle, path } => snapshot(handle, &path),
        Request::Integrity(handle) => integrity(handle),
        Request::Checkpoint(handle) => checkpoint(handle),
    }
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

fn open(path: &str) -> Vec<u8> {
    let mut out = Vec::new();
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
            state.connections.insert(handle, Arc::new(Mutex::new(connection)));
            put_int(&mut out, 1);
            put_int(&mut out, handle);
        }
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

fn connection(handle: i32) -> Option<Arc<Mutex<Connection>>> {
    live()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
        .connections
        .get(&handle)
        .cloned()
}

fn execute(handle: i32, sql: &str, params: &[SqlValue]) -> Vec<u8> {
    let mut out = Vec::new();
    let Some(connection) = connection(handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    let connection = connection.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    match connection.execute(sql, params) {
        Ok(changes) => {
            put_int(&mut out, 1);
            put_int(&mut out, changes as i32);
        }
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

fn query(handle: i32, sql: &str, params: &[SqlValue]) -> Vec<u8> {
    let mut out = Vec::new();
    let Some(connection) = connection(handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    let connection = connection.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    match connection.query(sql, params) {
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

fn close(handle: i32) -> Vec<u8> {
    let mut out = Vec::new();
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

fn take_changes(handle: i32) -> Vec<u8> {
    let mut out = Vec::new();
    let Some(connection) = connection(handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    let connection = connection.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    let changes = connection.take_committed_changes();
    put_int(&mut out, 1);
    put_int(&mut out, changes.len() as i32);
    for name in &changes {
        put_text(&mut out, name);
    }
    out
}

fn snapshot(handle: i32, path: &str) -> Vec<u8> {
    let mut out = Vec::new();
    let Some(connection) = connection(handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    let connection = connection.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    match connection.snapshot_to(Path::new(path)) {
        Ok(()) => put_int(&mut out, 1),
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

fn integrity(handle: i32) -> Vec<u8> {
    let mut out = Vec::new();
    let Some(connection) = connection(handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    let connection = connection.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    match connection.integrity_check() {
        Ok(result) => {
            put_int(&mut out, 1);
            put_text(&mut out, &result);
        }
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

fn checkpoint(handle: i32) -> Vec<u8> {
    let mut out = Vec::new();
    let Some(connection) = connection(handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    let connection = connection.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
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
    fn malformed_requests_with_trailing_bytes_have_no_side_effects() {
        let before = live()
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
            .connections
            .len();
        let mut malformed_open = text("");
        malformed_open.push(0);
        assert!(run(550, &malformed_open).is_none());
        assert_eq!(
            live()
                .lock()
                .unwrap_or_else(|poisoned| poisoned.into_inner())
                .connections
                .len(),
            before,
            "malformed open must not leak a handle"
        );

        let opened = call(550, &text(""));
        let mut r = Reader(&opened);
        assert_eq!(r.int(), Some(1));
        let handle = r.int().unwrap();
        let mut create = int(handle);
        create.extend(text("CREATE TABLE kv (k TEXT PRIMARY KEY)"));
        create.extend(int(0));
        assert_eq!(Reader(&call(551, &create)).int(), Some(1));

        let mut insert = int(handle);
        insert.extend(text("INSERT INTO kv (k) VALUES (?1)"));
        insert.extend(int(1));
        insert.extend(int(TAG_TEXT));
        insert.extend(text("x"));
        let mut malformed_insert = insert.clone();
        malformed_insert.push(0);
        let _ = call(554, &int(handle));
        assert!(run(551, &malformed_insert).is_none());
        let mut count = int(handle);
        count.extend(text("SELECT COUNT(*) FROM kv"));
        count.extend(int(0));
        let rows = call(552, &count);
        let mut r = Reader(&rows);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(TAG_INTEGER));
        assert_eq!(r.long(), Some(0), "malformed insert must not commit a row");

        let _ = call(551, &insert);
        let mut malformed_changes = int(handle);
        malformed_changes.push(0);
        assert!(run(554, &malformed_changes).is_none());
        let changes = call(554, &int(handle));
        let mut r = Reader(&changes);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(1), "malformed take_changes must not drain the list");
        assert_eq!(r.text(), Some("kv"));

        let mut malformed_close = int(handle);
        malformed_close.push(0);
        assert!(run(553, &malformed_close).is_none());
        let alive = call(552, &count);
        let mut r = Reader(&alive);
        assert_eq!(r.int(), Some(1), "malformed close must keep the connection");
        let _ = call(553, &int(handle));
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

    fn execute_request(handle: i32, sql: &str, params: Vec<Vec<u8>>) -> Vec<u8> {
        let mut out = int(handle);
        out.extend(text(sql));
        out.extend(int(params.len() as i32));
        for param in params {
            out.extend(param);
        }
        out
    }

    fn text_param(value: &str) -> Vec<u8> {
        let mut out = int(TAG_TEXT);
        out.extend(text(value));
        out
    }

    fn temp_path(name: &str) -> std::path::PathBuf {
        let dir = std::env::temp_dir().join(format!("raven-live-{}-{}", name, std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("db.sqlite");
        for suffix in ["", "-wal", "-shm"] {
            let _ = std::fs::remove_file(format!("{}{suffix}", path.display()));
        }
        path
    }

    fn open_handle(path: &str) -> i32 {
        let opened = call(550, &text(path));
        let mut r = Reader(&opened);
        assert_eq!(r.int(), Some(1));
        r.int().unwrap()
    }

    #[test]
    fn a_busy_writer_on_one_handle_does_not_block_another_handles_commit() {
        let path = temp_path("busy-window");
        let path = path.to_str().unwrap().to_owned();
        let handle_a = open_handle(&path);
        let handle_b = open_handle(&path);
        for (handle, sql) in [
            (handle_a, "CREATE TABLE t (v TEXT NOT NULL)"),
            (handle_a, "BEGIN IMMEDIATE"),
        ] {
            let response = call(551, &execute_request(handle, sql, vec![]));
            let mut r = Reader(&response);
            assert_eq!(r.int(), Some(1), "{sql}");
            assert!(r.int().is_some(), "{sql} changes");
            assert!(r.finish().is_some());
        }
        let inserted = call(
            551,
            &execute_request(
                handle_a,
                "INSERT INTO t (v) VALUES (?1)",
                vec![text_param("first")],
            ),
        );
        assert_eq!(Reader(&inserted).int(), Some(1));

        // B waits in SQLite's busy handler while A owns the write lock. It must not hold the
        // handle registry lock, or A could never commit and B would just time out.
        let waiting = execute_request(
            handle_b,
            "INSERT INTO t (v) VALUES (?1)",
            vec![text_param("second")],
        );
        let worker = std::thread::spawn(move || call(551, &waiting));
        std::thread::sleep(std::time::Duration::from_millis(150));
        let started = std::time::Instant::now();
        let committed = call(551, &execute_request(handle_a, "COMMIT", vec![]));
        let mut r = Reader(&committed);
        assert_eq!(r.int(), Some(1));
        assert!(r.int().is_some());
        assert!(r.finish().is_some());
        assert!(
            started.elapsed() < std::time::Duration::from_secs(2),
            "COMMIT was blocked by the waiting writer"
        );
        let second = worker.join().unwrap();
        let mut r = Reader(&second);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(1));
        assert!(r.finish().is_some());

        let rows = call(
            552,
            &execute_request(handle_a, "SELECT v FROM t ORDER BY rowid", vec![]),
        );
        let mut r = Reader(&rows);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(2));
        for expected in ["first", "second"] {
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.int(), Some(TAG_TEXT));
            assert_eq!(r.text(), Some(expected));
        }
        assert!(r.finish().is_some());
    }
}
