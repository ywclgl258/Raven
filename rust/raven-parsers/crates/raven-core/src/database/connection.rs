//! P4 step 3: Rust-owned SQLite connection layer (feature `sqlite`).
//!
//! Owns connection lifecycle, pragmas, parameter binding, prepared statements, cursor → row
//! mapping, and transactions that roll back on drop. Dirty-table notification uses a TEMP
//! table fed by TEMP triggers so SAVEPOINT rollbacks and failed COMMITs can never publish a
//! table that was not committed. See cutover for exclusive startup and live for JNI handles.

use rusqlite::types::Value as SqlValue;
use rusqlite::{
    params_from_iter, Connection as RawConnection, Error as SqliteError, InterruptHandle, OpenFlags,
};
use std::path::Path;
use std::sync::Mutex;
use std::time::Duration;

pub(crate) type Row = Vec<SqlValue>;

/// TEMP (connection-scoped) table listing main-schema tables touched by the open
/// transaction. TEMP changes share the transaction and savepoint stack of the main
/// database, so `ROLLBACK` and `ROLLBACK TO` undo the entries together with the data.
const DIRTY_TABLES: &str = "raven_dirty_tables";

/// Upper bound for rusqlite's per-connection prepared-statement cache.
const STATEMENT_CACHE_CAPACITY: usize = 32;

/// P4 step 5: Rust-owned preference store. Additive table provisioned on first preference
/// access instead of a Room schema bump.
const PREFERENCE_VALUES_DDL: &str = "CREATE TABLE IF NOT EXISTS preference_values (
    scope TEXT NOT NULL,
    key TEXT NOT NULL,
    type TEXT NOT NULL,
    value TEXT NOT NULL,
    updated_at INTEGER NOT NULL,
    PRIMARY KEY (scope, key)
)";

pub(crate) struct Connection {
    pub(super) inner: RawConnection,
    pub(super) restore: std::cell::RefCell<Option<super::mutations::restore::Pending>>,
    // Fields drop in declaration order, so SQLite closes before releasing this lease.
    _v20_access: Option<std::fs::File>,
    committed: Mutex<Vec<String>>,
}

pub(crate) struct Tx<'a> {
    conn: &'a mut Connection,
    open: bool,
}

fn execute_on(inner: &RawConnection, sql: &str, params: &[SqlValue]) -> Result<usize, SqliteError> {
    inner
        .prepare_cached(sql)?
        .execute(params_from_iter(params.iter()))
}

pub(super) fn query_on(
    inner: &RawConnection,
    sql: &str,
    params: &[SqlValue],
) -> Result<Vec<Row>, SqliteError> {
    let mut statement = inner.prepare_cached(sql)?;
    let columns = statement.column_count();
    let mut rows = statement.query(params_from_iter(params.iter()))?;
    let mut out = Vec::new();
    while let Some(row) = rows.next()? {
        let mut values = Vec::with_capacity(columns);
        for index in 0..columns {
            values.push(row.get::<_, SqlValue>(index)?);
        }
        out.push(values);
    }
    Ok(out)
}

fn quote_identifier(name: &str) -> String {
    name.replace('"', "\"\"")
}

fn escape_literal(value: &str) -> String {
    value.replace('\'', "''")
}

/// Installs TEMP triggers (insert/update/delete) on every real rowid table in `main`
/// (virtual tables and FTS shadow tables are skipped). Running this again only adds triggers
/// for tables created since the previous call.
fn install_dirty_tracking(conn: &RawConnection) -> Result<(), SqliteError> {
    conn.execute_batch(&format!(
        "CREATE TEMP TABLE IF NOT EXISTS {DIRTY_TABLES} (name TEXT PRIMARY KEY) WITHOUT ROWID;"
    ))?;
    let mut existing = Vec::new();
    {
        let mut stmt = conn.prepare(
            "SELECT name FROM sqlite_temp_master WHERE type = 'trigger' AND name LIKE 'raven_dirty_%'",
        )?;
        let mut rows = stmt.query([])?;
        while let Some(row) = rows.next()? {
            existing.push(row.get::<_, String>(0)?);
        }
    }
    for table in main_table_names(conn)? {
        for (suffix, event) in [
            ("insert", "INSERT"),
            ("update", "UPDATE"),
            ("delete", "DELETE"),
        ] {
            let trigger = format!("raven_dirty_{table}_{suffix}");
            if existing.iter().any(|name| name == &trigger) {
                continue;
            }
            let literal = escape_literal(&table);
            // `INSERT OR IGNORE` inside a trigger does not suppress a conflict when the outer
            // statement is an UPSERT (`ON CONFLICT DO UPDATE`): SQLite inherits the outer
            // statement's conflict resolution for trigger bodies, so a second upsert-update on
            // the same table would fail with `UNIQUE constraint failed: raven_dirty_tables.name`.
            // The guarded INSERT has no constraint conflict to resolve at all.
            let sql = format!(
                "CREATE TEMP TRIGGER \"{}\" AFTER {event} ON main.\"{}\" BEGIN \
                 INSERT INTO {DIRTY_TABLES} (name) SELECT '{literal}' \
                 WHERE NOT EXISTS (SELECT 1 FROM {DIRTY_TABLES} WHERE name = '{literal}'); END",
                quote_identifier(&trigger),
                quote_identifier(&table),
            );
            conn.execute_batch(&sql)?;
        }
    }
    Ok(())
}

fn main_table_names(conn: &RawConnection) -> Result<Vec<String>, SqliteError> {
    let mut names = Vec::new();
    let mut stmt = conn.prepare("PRAGMA main.table_list")?;
    let mut rows = stmt.query([])?;
    while let Some(row) = rows.next()? {
        let schema: String = row.get(0)?;
        let name: String = row.get(1)?;
        let kind: String = row.get(2)?;
        if schema == "main" && kind == "table" && !name.starts_with("sqlite_") {
            names.push(name);
        }
    }
    Ok(names)
}

/// Main-schema tables that already carry the dirty insert trigger on this connection.
fn tracked_tables(conn: &RawConnection) -> Result<Vec<String>, SqliteError> {
    let mut triggers = Vec::new();
    {
        let mut stmt = conn.prepare(
            "SELECT name FROM sqlite_temp_master WHERE type = 'trigger' AND name LIKE 'raven_dirty_%_insert'",
        )?;
        let mut rows = stmt.query([])?;
        while let Some(row) = rows.next()? {
            triggers.push(row.get::<_, String>(0)?);
        }
    }
    Ok(main_table_names(conn)?
        .into_iter()
        .filter(|table| {
            triggers
                .iter()
                .any(|name| name == &format!("raven_dirty_{table}_insert"))
        })
        .collect())
}

fn table_has_rows(conn: &RawConnection, table: &str) -> Result<bool, SqliteError> {
    let sql = format!(
        "SELECT EXISTS(SELECT 1 FROM main.\"{}\" LIMIT 1)",
        quote_identifier(table)
    );
    conn.query_row(&sql, [], |row| row.get::<_, i64>(0))
        .map(|exists| exists != 0)
}

fn mark_dirty(conn: &RawConnection, tables: &[String]) -> Result<(), SqliteError> {
    if tables.is_empty() {
        return Ok(());
    }
    let mut stmt = conn.prepare(&format!(
        "INSERT OR IGNORE INTO {DIRTY_TABLES} (name) VALUES (?1)"
    ))?;
    for table in tables {
        stmt.execute([table])?;
    }
    Ok(())
}

fn schema_may_change(sql: &str) -> bool {
    let head = sql.trim_start();
    ["CREATE", "DROP", "ALTER"].iter().any(|keyword| {
        head.len() >= keyword.len() && head[..keyword.len()].eq_ignore_ascii_case(keyword)
    })
}

fn configure(inner: &RawConnection, wal: bool) -> Result<(), SqliteError> {
    inner.busy_timeout(Duration::from_secs(5))?;
    inner.set_prepared_statement_cache_capacity(STATEMENT_CACHE_CAPACITY);
    // Same explicit contract as Room: foreign keys are enabled per connection, not left to
    // whatever the compile-time default happens to be.
    inner.execute_batch("PRAGMA foreign_keys = ON;")?;
    if wal {
        inner.execute_batch("PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL;")?;
    }
    install_dirty_tracking(inner)
}

impl Connection {
    pub(crate) fn open_in_memory() -> Result<Self, SqliteError> {
        let inner = RawConnection::open_in_memory()?;
        configure(&inner, false)?;
        Ok(Self {
            inner,
            restore: Default::default(),
            _v20_access: None,
            committed: Mutex::new(Vec::new()),
        })
    }

    pub(crate) fn open(path: &Path) -> Result<Self, SqliteError> {
        Self::open_file(path, OpenFlags::default())
    }

    pub(super) fn open_existing(path: &Path) -> Result<Self, SqliteError> {
        Self::open_file(path, OpenFlags::SQLITE_OPEN_READ_WRITE)
    }

    fn open_file(path: &Path, flags: OpenFlags) -> Result<Self, SqliteError> {
        let access = raven_library::upgrade_gate::default_access(path).map_err(|e| {
            SqliteError::SqliteFailure(
                rusqlite::ffi::Error::new(rusqlite::ffi::SQLITE_CANTOPEN),
                Some(format!("Default database unavailable: {e}")),
            )
        })?;
        let inner = RawConnection::open_with_flags(path, flags)?;
        configure(&inner, true)?;
        Ok(Self {
            inner,
            restore: Default::default(),
            _v20_access: access,
            committed: Mutex::new(Vec::new()),
        })
    }

    pub(crate) fn execute(&self, sql: &str, params: &[SqlValue]) -> Result<usize, SqliteError> {
        let changed = execute_on(&self.inner, sql, params)?;
        if schema_may_change(sql) {
            install_dirty_tracking(&self.inner)?;
        }
        self.publish_committed()?;
        Ok(changed)
    }

    pub(crate) fn execute_batch(&self, sql: &str) -> Result<(), SqliteError> {
        // Split the batch with SQLite's own statement parser so each statement can be
        // followed by tracking maintenance and a publish when the connection is back in
        // autocommit mode. A later statement (e.g. BEGIN ... ROLLBACK) therefore cannot
        // roll back the notification of an earlier committed INSERT.
        use rusqlite::fallible_iterator::FallibleIterator;

        let mut batch = rusqlite::Batch::new(&self.inner, sql);
        loop {
            let statement = batch.next();
            match statement {
                Ok(Some(mut statement)) => {
                    // Statements that return rows have no effect; execute_batch simply runs
                    // their query logic. `raw_execute` is not available, so a non-DML result
                    // (ExecuteReturnedResults) from a read-only statement is accepted.
                    let ran = statement.execute([]).or_else(|error| {
                        if matches!(error, rusqlite::Error::ExecuteReturnedResults) {
                            Ok(0)
                        } else {
                            Err(error)
                        }
                    });
                    drop(statement);
                    self.maintain_tracking_after(ran.is_ok())?;
                    self.publish_committed()?;
                    ran?;
                }
                Ok(None) => break,
                Err(error) => {
                    self.publish_committed()?;
                    return Err(error);
                }
            }
        }
        self.publish_committed()
    }

    /// P4 step 5: ensures the Rust-owned `preference_values` table exists. Idempotent and
    /// additive (never touches existing tables). TEMP dirty triggers are installed in the
    /// same call, so a committed preference write publishes `["preference_values"]`.
    pub(crate) fn ensure_preference_values(&self) -> Result<(), SqliteError> {
        self.inner.execute_batch(PREFERENCE_VALUES_DDL)?;
        install_dirty_tracking(&self.inner)
    }

    /// Conservatively marks tables that have rows but no TEMP dirty trigger. Called after a
    /// statement that may have created (or dropped and recreated) a table: the new table has
    /// no triggers yet, so anything already inserted into it must be reported at commit.
    fn maintain_tracking_after(&self, changed_schema: bool) -> Result<(), SqliteError> {
        let tracked = tracked_tables(&self.inner)?;
        install_dirty_tracking(&self.inner)?;
        if !changed_schema {
            return Ok(());
        }
        let mut missed = Vec::new();
        for table in main_table_names(&self.inner)? {
            if !tracked.contains(&table) && table_has_rows(&self.inner, &table)? {
                missed.push(table);
            }
        }
        mark_dirty(&self.inner, &missed)
    }

    pub(crate) fn query(&self, sql: &str, params: &[SqlValue]) -> Result<Vec<Row>, SqliteError> {
        query_on(&self.inner, sql, params)
    }

    /// True when no explicit transaction is open on this connection.
    #[cfg(test)]
    pub(crate) fn is_autocommit(&self) -> bool {
        self.inner.is_autocommit()
    }

    pub(crate) fn busy_timeout(&self, timeout: Duration) -> Result<(), SqliteError> {
        self.inner.busy_timeout(timeout)
    }

    /// Shrinks or grows the bound of cached statements for this connection.
    pub(crate) fn statement_cache_capacity(&self, capacity: usize) {
        self.inner.set_prepared_statement_cache_capacity(capacity);
    }

    /// Tables touched by already-committed transactions since the last call (deduplicated).
    pub(crate) fn take_committed_changes(&self) -> Vec<String> {
        let mut committed = self
            .committed
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        std::mem::take(&mut *committed)
    }

    /// Cancels whatever statement is running on this connection from another thread.
    pub(crate) fn interrupt_handle(&self) -> InterruptHandle {
        self.inner.get_interrupt_handle()
    }

    /// Writes a transactionally consistent copy of the live database (WAL included) to
    /// `target` using `VACUUM INTO`. The target must not exist yet.
    pub(crate) fn snapshot_to(&self, target: &Path) -> Result<(), SqliteError> {
        let target = target
            .to_str()
            .ok_or_else(|| SqliteError::InvalidPath(target.to_path_buf()))?;
        self.inner.execute("VACUUM INTO ?1", [target])?;
        Ok(())
    }

    /// Runs SQLite's full `PRAGMA integrity_check` and returns `"ok"` or the first problem.
    pub(crate) fn integrity_check(&self) -> Result<String, SqliteError> {
        let rows = self.query("PRAGMA integrity_check", &[])?;
        let value = rows
            .first()
            .and_then(|row| row.first())
            .cloned()
            .unwrap_or(SqlValue::Null);
        match value {
            SqlValue::Text(text) => Ok(text),
            other => Ok(format!("{other:?}")),
        }
    }

    /// `PRAGMA foreign_key_check`; empty means every foreign key is satisfied.
    pub(crate) fn foreign_key_check(&self) -> Result<Vec<Row>, SqliteError> {
        self.query("PRAGMA foreign_key_check", &[])
    }

    /// `PRAGMA wal_checkpoint(TRUNCATE)` → `(busy, log, checkpointed)`.
    pub(crate) fn wal_checkpoint_truncate(&self) -> Result<(i64, i64, i64), SqliteError> {
        let rows = self.query("PRAGMA wal_checkpoint(TRUNCATE)", &[])?;
        let row = rows.first().ok_or(SqliteError::QueryReturnedNoRows)?;
        let value = |index: usize| match row.get(index) {
            Some(SqlValue::Integer(number)) => Ok(*number),
            _ => Err(SqliteError::InvalidQuery),
        };
        Ok((value(0)?, value(1)?, value(2)?))
    }

    /// Creates the fresh v20 schema or runs step migrations `v -> 20` on this connection without
    /// opening Room. Rejects future schema versions and rolls back atomically on any failure.
    pub(crate) fn bootstrap_schema(&mut self) -> Result<String, SqliteError> {
        let target = super::schema::CURRENT_SCHEMA_VERSION;
        let version = self
            .inner
            .query_row("PRAGMA user_version", [], |row| row.get::<_, i32>(0))?;
        if version == target {
            return Ok("up_to_date".to_string());
        }
        if version > target {
            return Err(SqliteError::InvalidParameterName(format!(
                "unsupported future schema version {version}"
            )));
        }
        let (setup, ddl) = super::schema::v20_setup_and_ddl().ok_or_else(|| {
            SqliteError::InvalidParameterName("embedded v20 schema JSON is invalid".to_string())
        })?;
        if version == 0 {
            self.inner.execute_batch("BEGIN IMMEDIATE;")?;
            let result = (|| -> Result<(), SqliteError> {
                for sql in &ddl {
                    self.inner.execute_batch(sql)?;
                }
                for sql in &setup {
                    self.inner.execute_batch(sql)?;
                }
                self.inner
                    .execute_batch(&format!("PRAGMA user_version = {target};"))?;
                Ok(())
            })();
            if let Err(error) = result {
                let _ = self.inner.execute_batch("ROLLBACK;");
                return Err(error);
            }
            self.inner.execute_batch("COMMIT;")?;
            install_dirty_tracking(&self.inner)?;
            return Ok("created".to_string());
        }
        if version < 0 {
            return Err(SqliteError::InvalidParameterName(format!(
                "unsupported negative schema version {version}"
            )));
        }
        self.inner.execute_batch("PRAGMA foreign_keys = OFF;")?;
        let migrated = (|| -> Result<(), SqliteError> {
            self.inner.execute_batch("BEGIN IMMEDIATE;")?;
            let step_result = (|| -> Result<(), SqliteError> {
                for from in version..target {
                    let statements =
                        super::schema::step_statements(from, from + 1).ok_or_else(|| {
                            SqliteError::InvalidParameterName(format!(
                                "missing migration step {from}->{}",
                                from + 1
                            ))
                        })?;
                    for sql in statements {
                        self.inner.execute_batch(&sql)?;
                    }
                }
                for sql in &setup {
                    self.inner.execute_batch(sql)?;
                }
                self.inner
                    .execute_batch(&format!("PRAGMA user_version = {target};"))?;
                Ok(())
            })();
            if let Err(error) = step_result {
                let _ = self.inner.execute_batch("ROLLBACK;");
                return Err(error);
            }
            self.inner.execute_batch("COMMIT;")?;
            Ok(())
        })();
        let _ = self.inner.execute_batch("PRAGMA foreign_keys = ON;");
        migrated?;
        let fk_violations = self.foreign_key_check()?;
        if !fk_violations.is_empty() {
            return Err(SqliteError::InvalidParameterName(format!(
                "foreign key check failed after migrating {version}->{target}: {} violation(s)",
                fk_violations.len()
            )));
        }
        install_dirty_tracking(&self.inner)?;
        Ok(format!("migrated:{version}->{target}"))
    }

    /// `BEGIN IMMEDIATE`: a transaction that rolls back when dropped without `commit`.
    pub(crate) fn transaction(&mut self) -> Result<Tx<'_>, SqliteError> {
        self.inner.execute_batch("BEGIN IMMEDIATE;")?;
        Ok(Tx {
            conn: self,
            open: true,
        })
    }

    /// Publishes TEMP dirty tables only after the connection is back in autocommit mode,
    /// i.e. after COMMIT actually succeeded.
    fn publish_committed(&self) -> Result<(), SqliteError> {
        if !self.inner.is_autocommit() {
            return Ok(());
        }
        // A rollback (including coroutine cancellation) must discard any incomplete collection.
        self.restore.take();
        let mut names = Vec::new();
        {
            let mut stmt = self
                .inner
                .prepare(&format!("SELECT name FROM {DIRTY_TABLES};"))?;
            let mut rows = stmt.query([])?;
            while let Some(row) = rows.next()? {
                names.push(row.get::<_, String>(0)?);
            }
        }
        if names.is_empty() {
            return Ok(());
        }
        self.inner
            .execute_batch(&format!("DELETE FROM {DIRTY_TABLES};"))?;
        let mut committed = self
            .committed
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        for name in names {
            if !committed.contains(&name) {
                committed.push(name);
            }
        }
        Ok(())
    }
}

impl Tx<'_> {
    pub(crate) fn execute(&self, sql: &str, params: &[SqlValue]) -> Result<usize, SqliteError> {
        execute_on(&self.conn.inner, sql, params)
    }

    /// True when SQLite already rolled the transaction back (for example after an interrupted
    /// write inside an explicit transaction).
    pub(crate) fn is_autocommit(&self) -> bool {
        self.conn.inner.is_autocommit()
    }

    pub(crate) fn query(&self, sql: &str, params: &[SqlValue]) -> Result<Vec<Row>, SqliteError> {
        query_on(&self.conn.inner, sql, params)
    }

    pub(crate) fn commit(mut self) -> Result<(), SqliteError> {
        self.conn.inner.execute_batch("COMMIT;")?;
        self.open = false;
        self.conn.publish_committed()
    }
}

impl Drop for Tx<'_> {
    fn drop(&mut self) {
        if self.open {
            let _ = self.conn.inner.execute_batch("ROLLBACK;");
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use rusqlite::ErrorCode;
    use serde_json::Value;
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicU32, Ordering};

    static NEXT_DB: AtomicU32 = AtomicU32::new(0);

    fn text(value: &str) -> SqlValue {
        SqlValue::Text(value.to_owned())
    }

    fn int(value: i64) -> SqlValue {
        SqlValue::Integer(value)
    }

    fn temp_path(tag: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "raven-connection-{tag}-{}-{}",
            std::process::id(),
            NEXT_DB.fetch_add(1, Ordering::Relaxed)
        ));
        std::fs::create_dir_all(&dir).unwrap();
        dir.join("db.sqlite")
    }

    fn schema_v20() -> Value {
        let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("..")
            .join("..")
            .join("..")
            .join("..")
            .join("core")
            .join("database")
            .join("schemas")
            .join("com.raven.app.core.database.RavenDatabase")
            .join("20.json");
        let text = std::fs::read_to_string(&path).unwrap();
        serde_json::from_str(&text).unwrap()
    }

    /// Builds the exported v20 schema on a file database and closes it so WAL is flushed.
    fn create_v20_file(path: &Path) {
        let conn = Connection::open(path).unwrap();
        let doc = schema_v20();
        let db = &doc["database"];
        for query in db["setupQueries"].as_array().unwrap() {
            conn.execute_batch(query.as_str().unwrap()).unwrap();
        }
        for entity in db["entities"].as_array().unwrap() {
            let table = entity["tableName"].as_str().unwrap();
            let create = entity["createSql"]
                .as_str()
                .unwrap()
                .replace("${TABLE_NAME}", table);
            conn.execute_batch(&create)
                .unwrap_or_else(|e| panic!("create {table}: {e}"));
            for index in entity
                .get("indices")
                .and_then(Value::as_array)
                .map_or(&[][..], Vec::as_slice)
            {
                let sql = index["createSql"]
                    .as_str()
                    .unwrap()
                    .replace("${TABLE_NAME}", table);
                conn.execute_batch(&sql)
                    .unwrap_or_else(|e| panic!("index on {table}: {e}"));
            }
        }
    }

    fn logical_state(conn: &Connection) -> Vec<(String, Vec<Row>)> {
        let tables = conn
            .query(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name",
                &[],
            )
            .unwrap();
        tables
            .into_iter()
            .filter_map(|row| match &row[0] {
                SqlValue::Text(name) if !name.starts_with("library_search_fts_") => {
                    Some(name.clone())
                }
                _ => None,
            })
            .map(|name| {
                let rows = conn
                    .query(&format!("SELECT * FROM \"{name}\" ORDER BY rowid"), &[])
                    .unwrap();
                (name, rows)
            })
            .collect()
    }

    fn insert_favorite(conn: &mut Connection, target_id: &str, title: &str) {
        let tx = conn.transaction().unwrap();
        tx.execute(
            "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
            &[
                text("mangacopy"),
                text("SERIAL_COMIC"),
                text(target_id),
                text(title),
                text("https://example.invalid/c"),
                text(""),
                int(1),
                text("{}"),
            ],
        )
        .unwrap();
        tx.commit().unwrap();
    }

    #[test]
    fn prepared_queries_bind_values_and_map_rows_in_column_order() {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch(
            "CREATE TABLE items (id INTEGER PRIMARY KEY, label TEXT, score INTEGER, note TEXT);",
        )
        .unwrap();
        let insert = "INSERT INTO items (id, label, score, note) VALUES (?1, ?2, ?3, ?4)";
        assert_eq!(
            conn.execute(
                insert,
                &[int(1), text("海贼王"), int(i64::MAX), SqlValue::Null]
            )
            .unwrap(),
            1
        );
        assert_eq!(
            conn.execute(insert, &[int(2), text("Berserk"), int(i64::MIN), text("")])
                .unwrap(),
            1
        );
        let rows = conn
            .query(
                "SELECT note, score, label FROM items WHERE id >= ?1 ORDER BY id",
                &[int(1)],
            )
            .unwrap();
        assert_eq!(
            rows,
            vec![
                vec![SqlValue::Null, int(i64::MAX), text("海贼王")],
                vec![text(""), int(i64::MIN), text("Berserk")],
            ]
        );
        let none: Vec<Row> = conn
            .query("SELECT id FROM items WHERE id = ?1", &[int(99)])
            .unwrap();
        assert!(none.is_empty());
    }

    #[test]
    fn transaction_rolls_back_on_drop_and_commits_on_commit() {
        let mut conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("CREATE TABLE t (v TEXT NOT NULL);")
            .unwrap();
        {
            let tx = conn.transaction().unwrap();
            tx.execute("INSERT INTO t (v) VALUES (?1)", &[text("rolled-back")])
                .unwrap();
            // dropped without commit → rollback
        }
        assert!(conn.query("SELECT v FROM t", &[]).unwrap().is_empty());
        {
            let tx = conn.transaction().unwrap();
            tx.execute("INSERT INTO t (v) VALUES (?1)", &[text("kept")])
                .unwrap();
            assert_eq!(
                tx.query("SELECT v FROM t", &[]).unwrap(),
                vec![vec![text("kept")]]
            );
            tx.commit().unwrap();
        }
        assert_eq!(
            conn.query("SELECT v FROM t", &[]).unwrap(),
            vec![vec![text("kept")]]
        );
    }

    #[test]
    fn isolated_copies_match_full_logical_state_until_one_writes() {
        let base = temp_path("copies");
        create_v20_file(&base);
        let copy_a = base.with_file_name("a.sqlite");
        let copy_b = base.with_file_name("b.sqlite");
        std::fs::copy(&base, &copy_a).unwrap();
        std::fs::copy(&base, &copy_b).unwrap();
        let mut a = Connection::open(&copy_a).unwrap();
        let mut b = Connection::open(&copy_b).unwrap();
        insert_favorite(&mut a, "same-1", "进击的巨人");
        insert_favorite(&mut b, "same-1", "进击的巨人");
        assert_eq!(logical_state(&a), logical_state(&b));
        assert!(!logical_state(&a).is_empty());

        insert_favorite(&mut a, "only-a", "海贼王");
        assert_ne!(logical_state(&a), logical_state(&b));
    }

    #[test]
    fn second_writer_hits_busy_until_the_immediate_transaction_commits() {
        let path = temp_path("busy");
        {
            let setup = Connection::open(&path).unwrap();
            setup
                .execute_batch("CREATE TABLE t (v TEXT NOT NULL);")
                .unwrap();
        }
        let mut first = Connection::open(&path).unwrap();
        let second = Connection::open(&path).unwrap();
        second.busy_timeout(Duration::from_millis(0)).unwrap();
        let tx = first.transaction().unwrap();
        tx.execute("INSERT INTO t (v) VALUES (?1)", &[text("first")])
            .unwrap();
        let blocked = second
            .execute("INSERT INTO t (v) VALUES (?1)", &[text("second")])
            .unwrap_err();
        assert_eq!(blocked.sqlite_error_code(), Some(ErrorCode::DatabaseBusy));
        tx.commit().unwrap();
        second
            .execute("INSERT INTO t (v) VALUES (?1)", &[text("second")])
            .unwrap();
        assert_eq!(
            second.query("SELECT v FROM t ORDER BY rowid", &[]).unwrap(),
            vec![vec![text("first")], vec![text("second")]]
        );
    }

    #[test]
    fn committed_table_changes_are_published_only_after_commit() {
        let mut conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("CREATE TABLE a (v TEXT NOT NULL); CREATE TABLE b (v TEXT NOT NULL);")
            .unwrap();
        assert!(conn.take_committed_changes().is_empty());
        {
            let tx = conn.transaction().unwrap();
            tx.execute("INSERT INTO a (v) VALUES (?1)", &[text("rolled-back")])
                .unwrap();
        }
        assert!(conn.take_committed_changes().is_empty());

        {
            let tx = conn.transaction().unwrap();
            tx.execute("INSERT INTO a (v) VALUES (?1)", &[text("one")])
                .unwrap();
            tx.execute("INSERT INTO a (v) VALUES (?1)", &[text("two")])
                .unwrap();
            tx.execute("INSERT INTO b (v) VALUES (?1)", &[text("three")])
                .unwrap();
            tx.commit().unwrap();
        }
        let mut changed = conn.take_committed_changes();
        changed.sort();
        assert_eq!(changed, vec!["a".to_string(), "b".to_string()]);
        assert!(conn.take_committed_changes().is_empty());

        conn.execute("INSERT INTO b (v) VALUES (?1)", &[text("autocommit")])
            .unwrap();
        assert_eq!(conn.take_committed_changes(), vec!["b".to_string()]);
    }

    #[test]
    fn savepoint_rollback_table_is_not_published_by_the_outer_commit() {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("CREATE TABLE a (v TEXT NOT NULL); CREATE TABLE b (v TEXT NOT NULL);")
            .unwrap();
        conn.execute_batch(
            "BEGIN;
             INSERT INTO a (v) VALUES ('kept');
             SAVEPOINT nested;
             INSERT INTO b (v) VALUES ('rolled-back');
             ROLLBACK TO nested;
             RELEASE nested;
             COMMIT;",
        )
        .unwrap();
        assert_eq!(conn.take_committed_changes(), vec!["a".to_string()]);
        assert_eq!(
            conn.query("SELECT v FROM a", &[]).unwrap(),
            vec![vec![text("kept")]]
        );
        assert!(conn.query("SELECT v FROM b", &[]).unwrap().is_empty());
        assert!(conn.take_committed_changes().is_empty());
    }

    #[test]
    fn cached_statements_reuse_by_sql_and_respect_capacity_bound() {
        use rusqlite::StatementStatus;

        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("CREATE TABLE kv (k TEXT PRIMARY KEY, v INTEGER NOT NULL);")
            .unwrap();
        conn.statement_cache_capacity(2);

        let insert = "INSERT INTO kv (k, v) VALUES (?1, ?2)";
        conn.execute(insert, &[text("a"), int(1)]).unwrap();
        {
            let once = conn.inner.prepare_cached(insert).unwrap();
            // rusqlite increments SQLITE_STMTSTATUS_RUN once per step/reset cycle, i.e. twice
            // per execute() through the cache wrapper.
            assert_eq!(once.get_status(StatementStatus::Run), 2);
        }
        conn.execute(insert, &[text("b"), int(2)]).unwrap();
        {
            let cached = conn.inner.prepare_cached(insert).unwrap();
            assert_eq!(
                cached.get_status(StatementStatus::Run),
                4,
                "the second execute must reuse the same cached statement"
            );
        }

        conn.query("SELECT count(*) FROM kv", &[]).unwrap();
        conn.query("SELECT k FROM kv WHERE k = ?1", &[text("a")])
            .unwrap();
        {
            let evicted = conn.inner.prepare_cached(insert).unwrap();
            assert_eq!(
                evicted.get_status(StatementStatus::Run),
                0,
                "capacity 2 must evict the least-recent entry"
            );
        }
    }

    #[test]
    fn large_import_with_delete_vacuum_and_wal_checkpoint_stays_consistent() {
        let path = temp_path("vacuum");
        let mut conn = Connection::open(&path).unwrap();
        conn.execute_batch("CREATE TABLE bulk (id INTEGER PRIMARY KEY, body TEXT NOT NULL);")
            .unwrap();
        {
            let tx = conn.transaction().unwrap();
            for id in 0..20_000i64 {
                tx.execute(
                    "INSERT INTO bulk (id, body) VALUES (?1, ?2)",
                    &[int(id), text("payload")],
                )
                .unwrap();
            }
            tx.commit().unwrap();
        }
        assert_eq!(
            conn.query("SELECT COUNT(*) FROM bulk", &[]).unwrap(),
            vec![vec![int(20_000)]]
        );
        assert_eq!(conn.take_committed_changes(), vec!["bulk".to_string()]);
        conn.execute("DELETE FROM bulk WHERE id >= ?1", &[int(10_000)])
            .unwrap();
        assert_eq!(conn.take_committed_changes(), vec!["bulk".to_string()]);
        conn.execute_batch("VACUUM;").unwrap();
        assert!(
            conn.take_committed_changes().is_empty(),
            "VACUUM itself must publish nothing"
        );
        assert_eq!(
            conn.query("PRAGMA wal_checkpoint(TRUNCATE)", &[]).unwrap(),
            vec![vec![int(0), int(0), int(0)]],
            "checkpoint must not be busy or retain WAL frames"
        );
        assert_eq!(
            conn.query("SELECT COUNT(*), MAX(id) FROM bulk", &[])
                .unwrap(),
            vec![vec![int(10_000), int(9_999)]]
        );
        assert_eq!(
            conn.query("PRAGMA integrity_check", &[]).unwrap(),
            vec![vec![text("ok")]]
        );
        // TEMP triggers must stay effective after VACUUM rebuilt the main database.
        conn.execute(
            "INSERT INTO bulk (id, body) VALUES (?1, ?2)",
            &[int(10_000), text("after")],
        )
        .unwrap();
        assert_eq!(conn.take_committed_changes(), vec!["bulk".to_string()]);
        assert_eq!(
            conn.query("SELECT COUNT(*) FROM bulk", &[]).unwrap(),
            vec![vec![int(10_001)]]
        );
        assert!(conn.take_committed_changes().is_empty());
    }

    #[test]
    fn snapshot_copy_is_consistent_and_passes_integrity_and_foreign_key_checks() {
        let source_path = temp_path("snapshot-source");
        let snapshot_path = source_path.with_file_name("snapshot.sqlite");
        let mut source = Connection::open(&source_path).unwrap();
        source
            .execute_batch(
                "CREATE TABLE parent (id INTEGER PRIMARY KEY, name TEXT NOT NULL);
                 CREATE TABLE child (id INTEGER PRIMARY KEY, parent_id INTEGER NOT NULL REFERENCES parent(id));",
            )
            .unwrap();
        {
            let tx = source.transaction().unwrap();
            tx.execute(
                "INSERT INTO parent (id, name) VALUES (?1, ?2)",
                &[int(1), text("海贼王")],
            )
            .unwrap();
            tx.execute(
                "INSERT INTO child (id, parent_id) VALUES (?1, ?2)",
                &[int(10), int(1)],
            )
            .unwrap();
            tx.commit().unwrap();
        }
        source.snapshot_to(&snapshot_path).unwrap();
        assert_eq!(source.foreign_key_check().unwrap(), Vec::<Row>::new());
        assert_eq!(source.integrity_check().unwrap(), "ok");
        assert_eq!(source.wal_checkpoint_truncate().unwrap(), (0, 0, 0));

        let snapshot = Connection::open(&snapshot_path).unwrap();
        assert_eq!(snapshot.integrity_check().unwrap(), "ok");
        assert_eq!(snapshot.foreign_key_check().unwrap(), Vec::<Row>::new());
        assert_eq!(snapshot.wal_checkpoint_truncate().unwrap(), (0, 0, 0));
        assert_eq!(logical_state(&source), logical_state(&snapshot));
    }

    #[test]
    fn interrupt_inside_a_transaction_keeps_a_read_transaction_open() {
        let mut conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("CREATE TABLE t (v TEXT NOT NULL);")
            .unwrap();
        let interrupt = conn.interrupt_handle();
        let (error, pending) = std::thread::scope(|scope| {
            let tx = conn.transaction().unwrap();
            tx.execute("INSERT INTO t (v) VALUES (?1)", &[text("pending")])
                .unwrap();
            let worker = scope.spawn(move || {
                let error = tx
                    .query(
                        "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < 1000000000)
                         SELECT count(*) FROM n",
                        &[],
                    )
                    .unwrap_err();
                // Interrupting a SELECT only aborts the statement; the explicit transaction stays open.
                let pending = tx.query("SELECT COUNT(*) FROM t", &[]).unwrap()[0][0].clone();
                (error, pending)
            });
            std::thread::sleep(Duration::from_millis(30));
            interrupt.interrupt();
            worker.join().unwrap()
        });
        assert_eq!(
            error.sqlite_error_code(),
            Some(ErrorCode::OperationInterrupted)
        );
        assert_eq!(
            pending,
            int(1),
            "an interrupted SELECT must not roll back the transaction"
        );
        assert!(conn.is_autocommit());
        assert!(conn.query("SELECT v FROM t", &[]).unwrap().is_empty());
        assert!(conn.take_committed_changes().is_empty());
    }

    #[test]
    fn interrupt_of_a_write_inside_a_transaction_rolls_the_transaction_back() {
        let mut conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("CREATE TABLE t (v TEXT NOT NULL);")
            .unwrap();
        let interrupt = conn.interrupt_handle();
        let (error, autocommit) = std::thread::scope(|scope| {
            let tx = conn.transaction().unwrap();
            tx.execute("INSERT INTO t (v) VALUES (?1)", &[text("pending")])
                .unwrap();
            let worker = scope.spawn(move || {
                let error = tx
                    .execute(
                        "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < 1000000000)
                         INSERT INTO t (v) SELECT 'x' FROM n",
                        &[],
                    )
                    .unwrap_err();
                (error, tx.is_autocommit())
            });
            std::thread::sleep(Duration::from_millis(30));
            interrupt.interrupt();
            worker.join().unwrap()
        });
        assert_eq!(
            error.sqlite_error_code(),
            Some(ErrorCode::OperationInterrupted)
        );
        assert!(
            autocommit,
            "SQLite rolls an explicit transaction back when an interrupted INSERT/UPDATE/DELETE runs inside it"
        );
        assert_eq!(
            conn.query("SELECT COUNT(*) FROM t", &[]).unwrap(),
            vec![vec![int(0)]]
        );
        assert!(conn.take_committed_changes().is_empty());
    }

    #[test]
    fn interrupt_handle_cancels_a_running_query() {
        let conn = Connection::open_in_memory().unwrap();
        let handle = conn.interrupt_handle();
        let worker = std::thread::spawn(move || {
            conn.query(
                "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < 1000000000)
                 SELECT count(*) FROM n",
                &[],
            )
        });
        std::thread::sleep(Duration::from_millis(30));
        handle.interrupt();
        let error = worker.join().unwrap().unwrap_err();
        assert_eq!(
            error.sqlite_error_code(),
            Some(ErrorCode::OperationInterrupted)
        );
    }

    #[test]
    fn empty_database_has_no_schema_and_enforces_foreign_keys() {
        let conn = Connection::open_in_memory().unwrap();
        assert!(conn
            .query("SELECT name FROM sqlite_master WHERE type = 'table'", &[])
            .unwrap()
            .is_empty());
        assert_eq!(
            conn.query("PRAGMA foreign_keys", &[]).unwrap(),
            vec![vec![int(1)]]
        );
        assert_eq!(
            conn.query("PRAGMA quick_check", &[]).unwrap(),
            vec![vec![text("ok")]]
        );
    }

    #[test]
    fn dirty_tracking_survives_repeated_upsert_updates_in_one_transaction() {
        let mut conn = Connection::open_in_memory().unwrap();
        conn.execute("CREATE TABLE kv (k TEXT PRIMARY KEY, v TEXT)", &[])
            .unwrap();
        conn.execute(
            "INSERT INTO kv (k, v) VALUES (?1, ?2)",
            &[text("a"), text("1")],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO kv (k, v) VALUES (?1, ?2)",
            &[text("b"), text("1")],
        )
        .unwrap();
        conn.take_committed_changes();
        let upsert =
            "INSERT INTO kv (k, v) VALUES (?1, ?2) ON CONFLICT(k) DO UPDATE SET v = excluded.v";
        let tx = conn.transaction().unwrap();
        tx.execute(upsert, &[text("a"), text("9")]).unwrap();
        tx.execute(upsert, &[text("b"), text("9")]).unwrap();
        tx.commit().unwrap();
        assert_eq!(conn.take_committed_changes(), vec!["kv".to_string()]);
        assert_eq!(
            conn.query("SELECT v FROM kv ORDER BY k", &[]).unwrap(),
            vec![vec![text("9")], vec![text("9")]]
        );
    }

    #[test]
    fn duplicate_writes_report_constraint_errors_without_partial_state() {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("CREATE TABLE kv (k TEXT PRIMARY KEY, v INTEGER NOT NULL);")
            .unwrap();
        conn.execute(
            "INSERT INTO kv (k, v) VALUES (?1, ?2)",
            &[text("a"), int(1)],
        )
        .unwrap();
        let duplicate = conn
            .execute(
                "INSERT INTO kv (k, v) VALUES (?1, ?2)",
                &[text("a"), int(2)],
            )
            .unwrap_err();
        assert_eq!(
            duplicate.sqlite_error_code(),
            Some(ErrorCode::ConstraintViolation)
        );
        let ignored = conn
            .execute(
                "INSERT OR IGNORE INTO kv (k, v) VALUES (?1, ?2)",
                &[text("a"), int(3)],
            )
            .unwrap();
        assert_eq!(ignored, 0);
        assert_eq!(
            conn.query("SELECT k, v FROM kv ORDER BY k", &[]).unwrap(),
            vec![vec![text("a"), int(1)]]
        );
        assert_eq!(conn.take_committed_changes(), vec!["kv".to_string()]);
    }

    #[test]
    fn large_batch_stays_consistent_across_commit_and_rollback() {
        let mut conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("CREATE TABLE bulk (id INTEGER PRIMARY KEY, body TEXT NOT NULL);")
            .unwrap();
        {
            let tx = conn.transaction().unwrap();
            for id in 0..5_000i64 {
                tx.execute(
                    "INSERT INTO bulk (id, body) VALUES (?1, ?2)",
                    &[int(id), text("row")],
                )
                .unwrap();
            }
            tx.commit().unwrap();
        }
        assert_eq!(
            conn.query("SELECT COUNT(*), MIN(id), MAX(id) FROM bulk", &[])
                .unwrap(),
            vec![vec![int(5_000), int(0), int(4_999)]]
        );
        {
            let tx = conn.transaction().unwrap();
            tx.execute(
                "INSERT INTO bulk (id, body) VALUES (?1, ?2)",
                &[int(10_000), text("new")],
            )
            .unwrap();
            let error = tx
                .execute(
                    "INSERT INTO bulk (id, body) VALUES (?1, ?2)",
                    &[int(1), text("dup")],
                )
                .unwrap_err();
            assert_eq!(
                error.sqlite_error_code(),
                Some(ErrorCode::ConstraintViolation)
            );
            // Dropped without commit: the accepted 10_000 row must vanish as well.
        }
        assert_eq!(
            conn.query("SELECT COUNT(*), MAX(id) FROM bulk", &[])
                .unwrap(),
            vec![vec![int(5_000), int(4_999)]]
        );
    }

    #[test]
    fn disk_full_failure_keeps_committed_state_and_reports_no_change() {
        let path = temp_path("disk-full");
        let conn = Connection::open(&path).unwrap();
        conn.execute_batch(
            "CREATE TABLE blobstore (id INTEGER PRIMARY KEY, payload BLOB NOT NULL);",
        )
        .unwrap();
        conn.execute(
            "INSERT INTO blobstore (id, payload) VALUES (?1, ?2)",
            &[int(1), SqlValue::Blob(vec![1; 512])],
        )
        .unwrap();
        assert_eq!(conn.take_committed_changes(), vec!["blobstore".to_string()]);
        let pages = match conn.query("PRAGMA page_count", &[]).unwrap()[0][0] {
            SqlValue::Integer(value) => value,
            _ => unreachable!("page_count is an integer"),
        };
        conn.execute_batch(&format!("PRAGMA max_page_count = {};", pages + 1))
            .unwrap();
        let error = conn
            .execute(
                "INSERT INTO blobstore (id, payload) VALUES (?1, ?2)",
                &[int(2), SqlValue::Blob(vec![2; 1_000_000])],
            )
            .unwrap_err();
        assert_eq!(error.sqlite_error_code(), Some(ErrorCode::DiskFull));
        assert!(
            conn.take_committed_changes().is_empty(),
            "a failed write must not publish table changes"
        );
        assert_eq!(
            conn.query("SELECT COUNT(*) FROM blobstore", &[]).unwrap(),
            vec![vec![int(1)]]
        );
        conn.execute_batch("PRAGMA max_page_count = 100000000;")
            .unwrap();
        conn.execute(
            "INSERT INTO blobstore (id, payload) VALUES (?1, ?2)",
            &[int(2), SqlValue::Blob(vec![2; 2048])],
        )
        .unwrap();
        assert_eq!(
            conn.query("SELECT COUNT(*) FROM blobstore", &[]).unwrap(),
            vec![vec![int(2)]]
        );
    }

    #[test]
    fn ddl_changes_in_a_batch_report_tables_that_received_rows() {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("CREATE TABLE seed (v TEXT NOT NULL);")
            .unwrap();
        assert!(conn.take_committed_changes().is_empty());

        conn.execute_batch(
            "CREATE TABLE fresh (v TEXT NOT NULL);
             INSERT INTO fresh (v) VALUES ('a');
             INSERT INTO seed (v) VALUES ('s');",
        )
        .unwrap();
        let mut changed = conn.take_committed_changes();
        changed.sort();
        assert_eq!(changed, vec!["fresh".to_string(), "seed".to_string()]);

        // Dropping a table discards its TEMP triggers; a recreated table in the same batch
        // is reported again once it holds rows.
        conn.execute_batch(
            "DROP TABLE fresh;
             CREATE TABLE fresh (v TEXT NOT NULL);
             INSERT INTO fresh (v) VALUES ('b');",
        )
        .unwrap();
        assert_eq!(conn.take_committed_changes(), vec!["fresh".to_string()]);
        assert_eq!(
            conn.query("SELECT v FROM fresh", &[]).unwrap(),
            vec![vec![text("b")]]
        );

        // A batch that only creates empty tables publishes nothing.
        conn.execute_batch("CREATE TABLE empty_one (v TEXT); CREATE TABLE empty_two (v TEXT);")
            .unwrap();
        assert!(conn.take_committed_changes().is_empty());
    }

    #[test]
    fn batch_publishes_committed_inserts_before_a_later_begin_and_rollback() {
        let conn = Connection::open_in_memory().unwrap();
        assert!(conn
            .execute_batch(
                "CREATE TABLE x (v INTEGER NOT NULL);
                 INSERT INTO x (v) VALUES (1);
                 BEGIN;
                 INSERT INTO x (v) VALUES (2);
                 ROLLBACK;"
            )
            .is_ok());
        // The first INSERT committed in autocommit mode and must be published even though the
        // batch later opened a transaction and rolled it back.
        assert_eq!(conn.take_committed_changes(), vec!["x".to_string()]);
        assert_eq!(
            conn.query("SELECT v FROM x", &[]).unwrap(),
            vec![vec![int(1)]]
        );

        // A batch whose whole content is inside one transaction publishes once at commit.
        conn.execute_batch(
            "BEGIN; INSERT INTO x (v) VALUES (3); INSERT INTO x (v) VALUES (4); COMMIT;",
        )
        .unwrap();
        assert_eq!(conn.take_committed_changes(), vec!["x".to_string()]);
        assert_eq!(
            conn.query("SELECT COUNT(*) FROM x", &[]).unwrap(),
            vec![vec![int(3)]]
        );
    }

    #[test]
    fn batch_publishes_committed_insert_before_an_open_transaction_starts() {
        let conn = Connection::open_in_memory().unwrap();
        // The batch ends inside an explicit transaction, but the INSERT before BEGIN ran in
        // autocommit mode and must already be published before any later ROLLBACK.
        conn.execute_batch(
            "CREATE TABLE x (v INTEGER NOT NULL);
             INSERT INTO x (v) VALUES (1);
             BEGIN;
             INSERT INTO x (v) VALUES (2);",
        )
        .unwrap();
        assert_eq!(conn.take_committed_changes(), vec!["x".to_string()]);

        conn.execute("ROLLBACK", &[]).unwrap();
        assert!(conn.take_committed_changes().is_empty());
        assert_eq!(
            conn.query("SELECT v FROM x", &[]).unwrap(),
            vec![vec![int(1)]]
        );
    }
}
