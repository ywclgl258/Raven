//! P4 step 3: JNI-visible SQLite connection handles (feature `sqlite`).
//!
//! Reached through the existing `parseV1` operation dispatch, operations `550..=565` (550..=557
//! connection handles, 560..=564 preference store, 565 cutover takeover of a closed Room
//! database). Every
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

static LIVE: LazyLock<Mutex<Live>> = LazyLock::new(|| {
    Mutex::new(Live {
        next: 1,
        connections: HashMap::new(),
    })
});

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
    /// Cutover takeover (op 565): the caller confirmed Room's connection is closed and the Rust
    /// connection is the sole writer; a Room-owned file is allowed and keeps `room_master_table`.
    OpenCutover(String),
    /// P4 schema bootstrap / upgrade (op 566): create fresh v20 schema or migrate `1..20 -> 20`.
    BootstrapSchema(i32),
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
    QueryPage {
        handle: i32,
        sql: String,
        params: Vec<SqlValue>,
        offset: usize,
    },
    Close(i32),
    TakeChanges(i32),
    Snapshot {
        handle: i32,
        path: String,
    },
    Integrity(i32),
    Checkpoint(i32),
    PrefsRead {
        handle: i32,
        scope: String,
        key: Option<String>,
    },
    PrefsWrite {
        handle: i32,
        scope: String,
        key: String,
        kind: String,
        value: String,
        updated_at: i64,
    },
    PrefsImport {
        handle: i32,
        entries: Vec<PrefRow>,
    },
    PrefsDelete {
        handle: i32,
        scope: String,
        key: String,
    },
    PrefsApply {
        handle: i32,
        upserts: Vec<PrefRow>,
        deletes: Vec<(String, String)>,
    },
}

struct PrefRow {
    scope: String,
    key: String,
    kind: String,
    value: String,
    updated_at: i64,
}

fn parse(kind: i32, r: &mut Reader<'_>) -> Option<Request> {
    match kind {
        550 => Some(Request::Open(r.text()?.to_owned())),
        565 => Some(Request::OpenCutover(r.text()?.to_owned())),
        566 => Some(Request::BootstrapSchema(r.int()?)),
        568 => {
            let (handle, sql, params) = read_request(r)?;
            Some(Request::QueryPage {
                handle,
                sql,
                params,
                offset: r.int()?.try_into().ok()?,
            })
        }
        551 | 552 => {
            let (handle, sql, params) = read_request(r)?;
            if kind == 551 {
                Some(Request::Execute {
                    handle,
                    sql,
                    params,
                })
            } else {
                Some(Request::Query {
                    handle,
                    sql,
                    params,
                })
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
        560 => {
            let handle = r.int()?;
            let scope = r.text()?.to_owned();
            let has_key = r.int()?;
            if !(0..=1).contains(&has_key) {
                return None;
            }
            let key = if has_key == 1 {
                Some(r.text()?.to_owned())
            } else {
                None
            };
            Some(Request::PrefsRead { handle, scope, key })
        }
        561 => Some(Request::PrefsWrite {
            handle: r.int()?,
            scope: r.text()?.to_owned(),
            key: r.text()?.to_owned(),
            kind: r.text()?.to_owned(),
            value: r.text()?.to_owned(),
            updated_at: r.long()?,
        }),
        562 => {
            let handle = r.int()?;
            let count = r.count()?;
            let mut entries = Vec::with_capacity(count);
            for _ in 0..count {
                entries.push(PrefRow {
                    scope: r.text()?.to_owned(),
                    key: r.text()?.to_owned(),
                    kind: r.text()?.to_owned(),
                    value: r.text()?.to_owned(),
                    updated_at: r.long()?,
                });
            }
            Some(Request::PrefsImport { handle, entries })
        }
        563 => Some(Request::PrefsDelete {
            handle: r.int()?,
            scope: r.text()?.to_owned(),
            key: r.text()?.to_owned(),
        }),
        564 => {
            let handle = r.int()?;
            let upsert_count = r.count()?;
            let mut upserts = Vec::with_capacity(upsert_count);
            for _ in 0..upsert_count {
                upserts.push(PrefRow {
                    scope: r.text()?.to_owned(),
                    key: r.text()?.to_owned(),
                    kind: r.text()?.to_owned(),
                    value: r.text()?.to_owned(),
                    updated_at: r.long()?,
                });
            }
            let delete_count = r.count()?;
            let mut deletes = Vec::with_capacity(delete_count);
            for _ in 0..delete_count {
                deletes.push((r.text()?.to_owned(), r.text()?.to_owned()));
            }
            Some(Request::PrefsApply {
                handle,
                upserts,
                deletes,
            })
        }
        _ => None,
    }
}

fn dispatch(request: Request) -> Vec<u8> {
    match request {
        Request::Open(path) => open(&path, false),
        Request::OpenCutover(path) => open(&path, true),
        Request::BootstrapSchema(handle) => bootstrap_schema(handle),
        Request::Execute {
            handle,
            sql,
            params,
        } => execute(handle, &sql, &params),
        Request::Query {
            handle,
            sql,
            params,
        } => query(handle, &sql, &params),
        Request::QueryPage {
            handle,
            sql,
            params,
            offset,
        } => query_page(handle, &sql, &params, offset),
        Request::Close(handle) => close(handle),
        Request::TakeChanges(handle) => take_changes(handle),
        Request::Snapshot { handle, path } => snapshot(handle, &path),
        Request::Integrity(handle) => integrity(handle),
        Request::Checkpoint(handle) => checkpoint(handle),
        Request::PrefsRead { handle, scope, key } => prefs_read(handle, &scope, key.as_deref()),
        Request::PrefsWrite {
            handle,
            scope,
            key,
            kind,
            value,
            updated_at,
        } => prefs_write(handle, &scope, &key, &kind, &value, updated_at),
        Request::PrefsImport { handle, entries } => prefs_import(handle, &entries),
        Request::PrefsDelete { handle, scope, key } => prefs_delete(handle, &scope, &key),
        Request::PrefsApply {
            handle,
            upserts,
            deletes,
        } => prefs_apply(handle, &upserts, &deletes),
    }
}

pub(super) fn read_value(r: &mut Reader<'_>) -> Option<SqlValue> {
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
    let params = (0..count)
        .map(|_| read_value(r))
        .collect::<Option<Vec<_>>>()?;
    Some((handle, sql, params))
}

/// P4 plan line 135: Room and the Rust SQLite stack must never write the same database.
/// A Room-owned file is recognizable by its `room_master_table` (Room writes it during
/// initialization, before any entity table). Opening one through the Rust connection layer
/// is refused, so a miswired caller cannot clobber live application data.
fn contains_room_master_table(path: &Path) -> bool {
    use std::io::Read;
    const NEEDLE: &[u8] = b"room_master_table";
    let Ok(mut file) = std::fs::File::open(path) else {
        return false;
    };
    let mut buffer = vec![0u8; 64 * 1024];
    let mut carry: Vec<u8> = Vec::new();
    loop {
        let Ok(read) = file.read(&mut buffer) else {
            return false;
        };
        if read == 0 {
            return false;
        }
        let mut window = std::mem::take(&mut carry);
        window.extend_from_slice(&buffer[..read]);
        if window.windows(NEEDLE.len()).any(|slice| slice == NEEDLE) {
            return true;
        }
        // Keep the tail so a needle spanning two reads is still found.
        let keep = window.len().min(NEEDLE.len() - 1);
        carry = window[window.len() - keep..].to_vec();
    }
}

fn open(path: &str, takeover: bool) -> Vec<u8> {
    let mut out = Vec::new();
    let path = Path::new(path);
    let _scan_access = match raven_library::upgrade_gate::default_access(path) {
        Ok(access) => access,
        Err(error) => {
            fail(&mut out, &format!("Default database unavailable: {error}"));
            return out;
        }
    };
    if !takeover && !path.as_os_str().is_empty() && contains_room_master_table(path) {
        fail(
            &mut out,
            "refusing to open a Room-owned database through the Rust connection layer",
        );
        return out;
    }
    let result = if path.as_os_str().is_empty() {
        Connection::open_in_memory()
    } else {
        Connection::open(path)
    };
    match result {
        Ok(connection) => {
            let handle = register(connection);
            put_int(&mut out, 1);
            put_int(&mut out, handle);
        }
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

pub(super) fn register(connection: Connection) -> i32 {
    let mut state = live()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    let handle = state.next;
    state.next = state.next.wrapping_add(1);
    state
        .connections
        .insert(handle, Arc::new(Mutex::new(connection)));
    handle
}

pub(super) fn connection(handle: i32) -> Option<Arc<Mutex<Connection>>> {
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
    let connection = connection
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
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
    let connection = connection
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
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

// The host retains its read lock across pages. Avoid retaining a SQLite cursor
// after a JNI call, particularly if the host cancels before asking for the rest.
fn query_page(handle: i32, sql: &str, params: &[SqlValue], offset: usize) -> Vec<u8> {
    let result = (|| -> rusqlite::Result<Vec<u8>> {
        let connection = connection(handle).ok_or(rusqlite::Error::InvalidQuery)?;
        let db = connection.lock().unwrap_or_else(|p| p.into_inner());
        let mut statement = db.inner.prepare_cached(sql)?;
        if !statement.readonly() {
            return Err(rusqlite::Error::InvalidQuery);
        }
        let columns = statement.column_count();
        let mut rows = statement.query(rusqlite::params_from_iter(params))?;
        for _ in 0..offset {
            rows.next()?.ok_or(rusqlite::Error::QueryReturnedNoRows)?;
        }
        let mut out = vec![0; 12];
        let mut count = 0_i32;
        while let Some(row) = rows.next()? {
            if out.len() >= 4 << 20 {
                out[4..8].copy_from_slice(&1_i32.to_be_bytes());
                break;
            }
            let row_start = out.len();
            put_int(&mut out, columns as i32);
            for column in 0..columns {
                write_value(&mut out, &row.get(column)?);
            }
            if out.len() > crate::MAX_BYTES {
                if count == 0 {
                    return Err(rusqlite::Error::InvalidQuery);
                }
                // Retry the last (large) row by itself in the next page.
                out.truncate(row_start);
                out[4..8].copy_from_slice(&1_i32.to_be_bytes());
                break;
            }
            count += 1;
        }
        out[..4].copy_from_slice(&1_i32.to_be_bytes());
        out[8..12].copy_from_slice(&count.to_be_bytes());
        Ok(out)
    })();
    result.unwrap_or_else(|e| {
        let mut out = Vec::new();
        fail(&mut out, &e.to_string());
        out
    })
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
    let connection = connection
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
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
    let connection = connection
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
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
    let connection = connection
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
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
    let connection = connection
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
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

fn bootstrap_schema(handle: i32) -> Vec<u8> {
    let mut out = Vec::new();
    let Some(connection) = connection(handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    let mut connection = connection
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    match connection.bootstrap_schema() {
        Ok(status) => {
            put_int(&mut out, 1);
            put_text(&mut out, &status);
        }
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

const PREFERENCE_UPSERT: &str =
    "INSERT INTO preference_values (scope, key, type, value, updated_at) \
VALUES (?1, ?2, ?3, ?4, ?5) ON CONFLICT(scope, key) DO UPDATE SET \
type = excluded.type, value = excluded.value, updated_at = excluded.updated_at";

fn as_text(value: &SqlValue) -> &str {
    match value {
        SqlValue::Text(text) => text,
        _ => "",
    }
}

fn as_integer(value: &SqlValue) -> i64 {
    match value {
        SqlValue::Integer(number) => *number,
        _ => 0,
    }
}

fn valid_pref_type(kind: &str) -> bool {
    matches!(
        kind,
        "string" | "boolean" | "int" | "float" | "long" | "stringset"
    )
}

fn prefs_read(handle: i32, scope: &str, key: Option<&str>) -> Vec<u8> {
    let mut out = Vec::new();
    let Some(connection) = connection(handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    let guard = connection
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    if let Err(error) = guard.ensure_preference_values() {
        fail(&mut out, &error.to_string());
        return out;
    }
    // An empty scope reads every row across scopes (the key name is the full preference name,
    // so it stays unique); the `scope` column only groups dynamic site keys.
    let rows = match (scope.is_empty(), key) {
        (true, _) => guard.query(
            "SELECT key, type, value, updated_at FROM preference_values ORDER BY key",
            &[],
        ),
        (false, Some(key)) => guard.query(
            "SELECT key, type, value, updated_at FROM preference_values WHERE scope = ?1 AND key = ?2 ORDER BY key",
            &[SqlValue::Text(scope.to_owned()), SqlValue::Text(key.to_owned())],
        ),
        (false, None) => guard.query(
            "SELECT key, type, value, updated_at FROM preference_values WHERE scope = ?1 ORDER BY key",
            &[SqlValue::Text(scope.to_owned())],
        ),
    };
    match rows {
        Ok(rows) => {
            put_int(&mut out, 1);
            put_int(&mut out, rows.len() as i32);
            for row in rows {
                put_text(&mut out, as_text(&row[0]));
                put_text(&mut out, as_text(&row[1]));
                put_text(&mut out, as_text(&row[2]));
                put_long(&mut out, as_integer(&row[3]));
            }
        }
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

fn prefs_write(
    handle: i32,
    scope: &str,
    key: &str,
    kind: &str,
    value: &str,
    updated_at: i64,
) -> Vec<u8> {
    let mut out = Vec::new();
    if scope.is_empty() || key.is_empty() || !valid_pref_type(kind) {
        fail(&mut out, "invalid preference scope/key/type");
        return out;
    }
    let Some(connection) = connection(handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    let guard = connection
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    if let Err(error) = guard.ensure_preference_values() {
        fail(&mut out, &error.to_string());
        return out;
    }
    match guard.execute(
        PREFERENCE_UPSERT,
        &[
            SqlValue::Text(scope.to_owned()),
            SqlValue::Text(key.to_owned()),
            SqlValue::Text(kind.to_owned()),
            SqlValue::Text(value.to_owned()),
            SqlValue::Integer(updated_at),
        ],
    ) {
        Ok(1) => put_int(&mut out, 1),
        // A BEFORE trigger with RAISE(IGNORE) (or any other silent skip) reports `affected = 0`;
        // reporting success here would let callers believe the completion marker was persisted.
        Ok(affected) => fail(
            &mut out,
            &format!("preference row not written {scope}:{key} (affected {affected})"),
        ),
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

fn prefs_import(handle: i32, entries: &[PrefRow]) -> Vec<u8> {
    let mut out = Vec::new();
    if let Some(bad) = entries.iter().find(|entry| {
        entry.scope.is_empty() || entry.key.is_empty() || !valid_pref_type(&entry.kind)
    }) {
        fail(&mut out, &format!("invalid preference entry {}", bad.key));
        return out;
    }
    let mut seen = std::collections::HashSet::with_capacity(entries.len());
    if let Some(entry) = entries
        .iter()
        .find(|entry| !seen.insert((entry.scope.as_str(), entry.key.as_str())))
    {
        fail(
            &mut out,
            &format!("duplicate preference key {}:{}", entry.scope, entry.key),
        );
        return out;
    }
    let Some(connection) = connection(handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    let mut guard = connection
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    if let Err(error) = guard.ensure_preference_values() {
        fail(&mut out, &error.to_string());
        return out;
    }
    let result: Result<(), String> = (|| {
        let transaction = guard.transaction().map_err(|error| error.to_string())?;
        for entry in entries {
            let affected = transaction
                .execute(
                    PREFERENCE_UPSERT,
                    &[
                        SqlValue::Text(entry.scope.clone()),
                        SqlValue::Text(entry.key.clone()),
                        SqlValue::Text(entry.kind.clone()),
                        SqlValue::Text(entry.value.clone()),
                        SqlValue::Integer(entry.updated_at),
                    ],
                )
                .map_err(|error| error.to_string())?;
            if affected != 1 {
                return Err(format!(
                    "preference row not written {}:{} (affected {affected})",
                    entry.scope, entry.key
                ));
            }
        }
        transaction.commit().map_err(|error| error.to_string())
    })();
    match result {
        Ok(()) => {
            put_int(&mut out, 1);
            put_int(&mut out, entries.len() as i32);
        }
        Err(error) => fail(&mut out, &error),
    }
    out
}

/// Removes one preference row (op 563). Returns `(flag, affected)`; deleting an absent key is
/// not an error.
fn prefs_delete(handle: i32, scope: &str, key: &str) -> Vec<u8> {
    let mut out = Vec::new();
    if scope.is_empty() || key.is_empty() {
        fail(&mut out, "invalid preference scope/key");
        return out;
    }
    let Some(connection) = connection(handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    let guard = connection
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    if let Err(error) = guard.ensure_preference_values() {
        fail(&mut out, &error.to_string());
        return out;
    }
    match guard.execute(
        "DELETE FROM preference_values WHERE scope = ?1 AND key = ?2",
        &[
            SqlValue::Text(scope.to_owned()),
            SqlValue::Text(key.to_owned()),
        ],
    ) {
        Ok(affected) => {
            put_int(&mut out, 1);
            put_int(&mut out, affected as i32);
        }
        Err(error) => fail(&mut out, &error.to_string()),
    }
    out
}

/// Applies a batch of upserts and expected deletes in one transaction (op 564), used by
/// `SqlitePreferenceDataStore.updateData` so a mid-batch failure leaves neither the database
/// nor the caller's snapshot partially updated. Every delete must remove exactly one row.
fn prefs_apply(handle: i32, upserts: &[PrefRow], deletes: &[(String, String)]) -> Vec<u8> {
    let mut out = Vec::new();
    if let Some(bad) = upserts.iter().find(|entry| {
        entry.scope.is_empty() || entry.key.is_empty() || !valid_pref_type(&entry.kind)
    }) {
        fail(&mut out, &format!("invalid preference entry {}", bad.key));
        return out;
    }
    if let Some((scope, key)) = deletes
        .iter()
        .find(|(scope, key)| scope.is_empty() || key.is_empty())
    {
        fail(
            &mut out,
            &format!("invalid preference delete {scope}:{key}"),
        );
        return out;
    }
    let mut seen = std::collections::HashSet::with_capacity(upserts.len() + deletes.len());
    for entry in upserts {
        if !seen.insert((entry.scope.as_str(), entry.key.as_str())) {
            fail(
                &mut out,
                &format!("duplicate preference key {}:{}", entry.scope, entry.key),
            );
            return out;
        }
    }
    for (scope, key) in deletes {
        if !seen.insert((scope.as_str(), key.as_str())) {
            fail(&mut out, &format!("duplicate preference key {scope}:{key}"));
            return out;
        }
    }
    let Some(connection) = connection(handle) else {
        fail(&mut out, "unknown connection");
        return out;
    };
    let mut guard = connection
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    if let Err(error) = guard.ensure_preference_values() {
        fail(&mut out, &error.to_string());
        return out;
    }
    let result: Result<(), String> = (|| {
        let transaction = guard.transaction().map_err(|error| error.to_string())?;
        for entry in upserts {
            let affected = transaction
                .execute(
                    PREFERENCE_UPSERT,
                    &[
                        SqlValue::Text(entry.scope.clone()),
                        SqlValue::Text(entry.key.clone()),
                        SqlValue::Text(entry.kind.clone()),
                        SqlValue::Text(entry.value.clone()),
                        SqlValue::Integer(entry.updated_at),
                    ],
                )
                .map_err(|error| error.to_string())?;
            if affected != 1 {
                return Err(format!(
                    "preference row not written {}:{} (affected {affected})",
                    entry.scope, entry.key
                ));
            }
        }
        for (scope, key) in deletes {
            let affected = transaction
                .execute(
                    "DELETE FROM preference_values WHERE scope = ?1 AND key = ?2",
                    &[SqlValue::Text(scope.clone()), SqlValue::Text(key.clone())],
                )
                .map_err(|error| error.to_string())?;
            if affected != 1 {
                return Err(format!(
                    "preference row not deleted {scope}:{key} (affected {affected})"
                ));
            }
        }
        transaction.commit().map_err(|error| error.to_string())
    })();
    match result {
        Ok(()) => {
            put_int(&mut out, 1);
            put_int(&mut out, (upserts.len() + deletes.len()) as i32);
        }
        Err(error) => fail(&mut out, &error),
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
    fn v20_sources_and_maintenance_respect_the_writer_gate(
    ) -> Result<(), Box<dyn std::error::Error>> {
        use raven_library::upgrade_gate::freeze;
        let path = temp_path("writer_gate").with_file_name("raven.db");
        let dir = path.parent().ok_or("missing directory")?;
        let prefs = path.with_file_name("raven_preferences.db");
        let library = Connection::open(&path)?;
        let settings = Connection::open(&prefs)?;
        assert!(freeze(dir).is_err());
        drop(library);
        assert!(freeze(dir).is_err());
        drop(settings);
        let exclusive = freeze(dir)?;
        for kind in [550, 565] {
            let result = call(kind, &text(path.to_str().ok_or("utf8")?));
            assert_eq!(Reader(&result).int(), Some(0));
        }
        let result = call(550, &text(prefs.to_str().ok_or("utf8")?));
        assert_eq!(Reader(&result).int(), Some(0));
        drop(exclusive);
        let handle = open_handle(prefs.to_str().ok_or("utf8")?);
        assert!(freeze(dir).is_err());
        assert_eq!(call(553, &int(handle)).len(), 8);
        drop(freeze(dir)?);
        std::fs::remove_dir_all(dir)?;
        Ok(())
    }

    #[test]
    fn opening_a_room_database_is_refused() {
        let dir = std::env::temp_dir().join(format!(
            "raven_room_guard_{}_{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("raven.db");
        let file = std::fs::File::create(&path).unwrap();
        drop(file);
        let connection = Connection::open(&path).unwrap();
        connection
            .execute("CREATE TABLE room_master_table (identity_hash TEXT)", &[])
            .unwrap();
        connection
            .execute(
                "INSERT INTO room_master_table VALUES (?1)",
                &[SqlValue::Text("hash".into())],
            )
            .unwrap();
        drop(connection);

        let refused = call(550, &text(path.to_str().unwrap()));
        assert_eq!(Reader(&refused).int(), Some(0));

        // Cutover takeover (op 565) opens the same Room-marked file after Room is closed and
        // keeps the Room identity row intact.
        let taken = call(565, &text(path.to_str().unwrap()));
        let mut reader = Reader(&taken);
        assert_eq!(reader.int(), Some(1));
        let handle = reader.int().unwrap();
        let mut execute = int(handle);
        execute.extend(text("CREATE TABLE kv (k TEXT PRIMARY KEY)"));
        execute.extend(int(0));
        assert_eq!(Reader(&call(551, &execute)).int(), Some(1));
        assert_eq!(call(553, &int(handle)).len(), 8);
        let reopened = Connection::open(&path).unwrap();
        assert_eq!(
            reopened
                .query("SELECT identity_hash FROM room_master_table", &[])
                .unwrap(),
            vec![vec![SqlValue::Text("hash".into())]],
        );
        assert_eq!(
            reopened
                .query("SELECT count(*) FROM sqlite_master WHERE name = 'kv'", &[])
                .unwrap(),
            vec![vec![SqlValue::Integer(1)]],
        );
        drop(reopened);

        // Without the marker, a fresh path opens fine (and stays writable).
        let clean = dir.join("clean.db");
        let connection = Connection::open(&clean).unwrap();
        connection
            .execute("CREATE TABLE kv (k TEXT PRIMARY KEY)", &[])
            .unwrap();
        drop(connection);
        let accepted = call(550, &text(clean.to_str().unwrap()));
        let mut reader = Reader(&accepted);
        assert_eq!(reader.int(), Some(1));
        let handle = reader.int().unwrap();
        assert_eq!(call(553, &int(handle)).len(), 8);
        std::fs::remove_dir_all(&dir).unwrap();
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
        assert_eq!(
            r.int(),
            Some(1),
            "malformed take_changes must not drain the list"
        );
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
                assert!(
                    r.text().unwrap().contains("UNIQUE"),
                    "expected unique constraint message"
                );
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
