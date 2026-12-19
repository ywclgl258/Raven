use std::path::Path;
use std::sync::Mutex;

use raven_model::{CoreError, DbStatus};
use rusqlite::{params, Connection, OptionalExtension};

pub struct RavenDb {
    conn: Mutex<Connection>,
}

impl RavenDb {
    /// Opens a SQLite database file (or `:memory:`) without altering existing v1-v20 tables.
    pub fn open(path: &str) -> Result<Self, CoreError> {
        let is_memory = path == ":memory:";
        let conn = if is_memory {
            Connection::open_in_memory()
        } else {
            if let Some(parent) = Path::new(path).parent() {
                if !parent.as_os_str().is_empty() {
                    std::fs::create_dir_all(parent).map_err(|e| {
                        CoreError::Database(format!("Failed to create DB directory: {e}"))
                    })?;
                }
            }
            Connection::open(path)
        }
        .map_err(|e| CoreError::Database(format!("Failed to open SQLite DB: {e}")))?;

        conn.execute_batch("PRAGMA foreign_keys = ON;")
            .map_err(|e| CoreError::Database(format!("Failed to enable foreign_keys: {e}")))?;

        if !is_memory {
            // WAL improves concurrent read/write behavior; ignore errors only if unsupported on FS.
            let _ = conn.execute_batch("PRAGMA journal_mode = WAL;");
        }

        // Additive v2 metadata table only; never drops or alters legacy Room v1-v20 tables.
        conn.execute_batch(
            "CREATE TABLE IF NOT EXISTS raven_v2_kv (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );",
        )
        .map_err(|e| CoreError::Database(format!("Failed to init raven_v2_kv: {e}")))?;

        Ok(Self {
            conn: Mutex::new(conn),
        })
    }

    pub fn status(&self) -> Result<DbStatus, CoreError> {
        let conn = self
            .conn
            .lock()
            .map_err(|_| CoreError::Internal("DB mutex poisoned".to_string()))?;
        let sqlite_version: String = conn
            .query_row("SELECT sqlite_version()", [], |row| row.get(0))
            .map_err(|e| CoreError::Database(format!("Failed to query sqlite_version: {e}")))?;
        let user_version: i32 = conn
            .query_row("PRAGMA user_version", [], |row| row.get(0))
            .map_err(|e| CoreError::Database(format!("Failed to query user_version: {e}")))?;
        Ok(DbStatus {
            sqlite_version,
            user_version,
        })
    }

    pub fn kv_put(&self, key: &str, value: &str) -> Result<(), CoreError> {
        let conn = self
            .conn
            .lock()
            .map_err(|_| CoreError::Internal("DB mutex poisoned".to_string()))?;
        conn.execute(
            "INSERT INTO raven_v2_kv (key, value) VALUES (?1, ?2)
             ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            params![key, value],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write kv entry: {e}")))?;
        Ok(())
    }

    pub fn kv_get(&self, key: &str) -> Result<Option<String>, CoreError> {
        let conn = self
            .conn
            .lock()
            .map_err(|_| CoreError::Internal("DB mutex poisoned".to_string()))?;
        let value = conn
            .query_row(
                "SELECT value FROM raven_v2_kv WHERE key = ?1",
                params![key],
                |row| row.get(0),
            )
            .optional()
            .map_err(|e| CoreError::Database(format!("Failed to read kv entry: {e}")))?;
        Ok(value)
    }

    #[cfg(test)]
    fn with_conn<T>(&self, f: impl FnOnce(&Connection) -> rusqlite::Result<T>) -> T {
        let conn = self.conn.lock().expect("lock poisoned");
        f(&conn).expect("test sql failed")
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn unique_temp_db(label: &str) -> std::path::PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .expect("time")
            .as_nanos();
        std::env::temp_dir().join(format!("raven_db_{label}_{nanos}.db"))
    }

    #[test]
    fn kv_roundtrip_and_reopen_persist() {
        let path = unique_temp_db("kv");
        let path_str = path.to_string_lossy().to_string();
        {
            let db = RavenDb::open(&path_str).expect("open db");
            assert_eq!(db.kv_get("missing").expect("get"), None);
            db.kv_put("phase", "p0").expect("put");
            assert_eq!(db.kv_get("phase").expect("get").as_deref(), Some("p0"));
            db.kv_put("phase", "p0-updated").expect("update");
        }
        {
            let db = RavenDb::open(&path_str).expect("reopen db");
            assert_eq!(
                db.kv_get("phase").expect("get").as_deref(),
                Some("p0-updated")
            );
            let status = db.status().expect("status");
            assert!(!status.sqlite_version.is_empty());
        }
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(path.with_extension("db-wal"));
        let _ = std::fs::remove_file(path.with_extension("db-shm"));
    }

    #[test]
    fn bundled_sqlite_supports_fts4() {
        let db = RavenDb::open(":memory:").expect("open mem db");
        db.with_conn(|conn| {
            conn.execute_batch(
                "CREATE VIRTUAL TABLE _fts4_probe USING fts4(title);
                 INSERT INTO _fts4_probe(title) VALUES ('Raven obsidian cinema');",
            )?;
            let count: i64 = conn.query_row(
                "SELECT count(*) FROM _fts4_probe WHERE _fts4_probe MATCH 'obsidian'",
                [],
                |row| row.get(0),
            )?;
            assert_eq!(count, 1);
            Ok(())
        });
    }

    #[test]
    fn preserves_legacy_schema_v20_user_version_and_tables() {
        let path = unique_temp_db("legacy_v20");
        let path_str = path.to_string_lossy().to_string();
        {
            let legacy = Connection::open(&path).expect("open legacy");
            legacy
                .execute_batch(
                    "CREATE TABLE watch_progress (
                        site_id TEXT NOT NULL,
                        media_id TEXT NOT NULL,
                        PRIMARY KEY (site_id, media_id)
                    );
                    INSERT INTO watch_progress(site_id, media_id) VALUES ('hanime1', '12345');
                    PRAGMA user_version = 20;",
                )
                .expect("seed legacy");
        }
        {
            let db = RavenDb::open(&path_str).expect("reopen via RavenDb");
            let status = db.status().expect("status");
            assert_eq!(status.user_version, 20);
            db.with_conn(|conn| {
                let media_id: String = conn.query_row(
                    "SELECT media_id FROM watch_progress WHERE site_id = 'hanime1'",
                    [],
                    |row| row.get(0),
                )?;
                assert_eq!(media_id, "12345");
                Ok(())
            });
        }
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(path.with_extension("db-wal"));
        let _ = std::fs::remove_file(path.with_extension("db-shm"));
    }
}
