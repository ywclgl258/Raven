#![cfg(feature = "sqlite")]
//! P4 step 2: validate the Rust-owned SQLite driver (rusqlite + bundled SQLite) against the
//! exported Room v20 schema on a throwaway database. Nothing here opens an application
//! database: every connection is in-memory.

use rusqlite::Connection;
use serde_json::Value;
use std::path::PathBuf;

fn schema_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("..")
        .join("..")
        .join("..")
        .join("..")
        .join("core")
        .join("database")
        .join("schemas")
        .join("com.raven.app.core.database.RavenDatabase")
}

fn load_schema(version: u32) -> Value {
    let path = schema_dir().join(format!("{version}.json"));
    let text = std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{}: {e}", path.display()));
    serde_json::from_str(&text).unwrap()
}

fn create_v20() -> Connection {
    let conn = Connection::open_in_memory().unwrap();
    let doc = load_schema(20);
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
    conn
}

#[test]
fn v20_schema_creates_all_thirty_five_entities_with_columns_defaults_and_indices() {
    let conn = create_v20();
    let doc = load_schema(20);
    let entities = doc["database"]["entities"].as_array().unwrap();
    assert_eq!(entities.len(), 35);
    let mut index_count = 0usize;
    let mut default_count = 0usize;
    for entity in entities {
        let table = entity["tableName"].as_str().unwrap();
        let fields = entity["fields"].as_array().unwrap();
        let virtual_table = entity["createSql"].as_str().unwrap().contains("USING FTS4");
        let mut stmt = conn
            .prepare(&format!("PRAGMA table_info(`{table}`)"))
            .unwrap();
        let columns: Vec<(String, i64, Option<String>)> = stmt
            .query_map([], |row| {
                Ok((
                    row.get::<_, String>(1)?,
                    row.get::<_, i64>(3)?,
                    row.get::<_, Option<String>>(4)?,
                ))
            })
            .unwrap()
            .map(Result::unwrap)
            .collect();
        let expected: Vec<&str> = fields
            .iter()
            .map(|f| f["columnName"].as_str().unwrap())
            .collect();
        let actual: Vec<&str> = columns.iter().map(|(name, _, _)| name.as_str()).collect();
        assert_eq!(actual, expected, "columns of {table}");
        if !virtual_table {
            for (field, (column, not_null, default)) in fields.iter().zip(&columns) {
                let declared_not_null = field["notNull"].as_bool().unwrap_or(false);
                assert_eq!(
                    *not_null != 0,
                    declared_not_null,
                    "{table}.{column} NOT NULL"
                );
                if let Some(value) = field.get("defaultValue").and_then(Value::as_str) {
                    default_count += 1;
                    assert_eq!(default.as_deref(), Some(value), "{table}.{column} default");
                } else {
                    assert!(default.is_none(), "{table}.{column} declares no default");
                }
            }
        }
        for index in entity
            .get("indices")
            .and_then(Value::as_array)
            .map_or(&[][..], Vec::as_slice)
        {
            let name = index["name"].as_str().unwrap();
            index_count += 1;
            let found: i64 = conn
                .query_row(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = ?1",
                    [name],
                    |r| r.get(0),
                )
                .unwrap();
            assert_eq!(found, 1, "index {name} on {table}");
        }
    }
    assert_eq!(index_count, 47);
    assert_eq!(default_count, 38);
}

#[test]
fn fts4_table_accepts_rows_and_matches_with_the_exported_tokenizer() {
    let conn = create_v20();
    let sql: String = conn
        .query_row(
            "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'library_search_fts'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert!(sql.contains("USING FTS4"));
    conn.execute(
        "INSERT INTO library_search_fts (source, site_id, target_id, media_id, kind, title, subtitle, url, page_number, position_ms, search_text, sync_key)
         VALUES ('shelf', 'mangacopy', 't-1', 'm-1', 'comic', 'overlord', '', 'https://example.invalid/c', 1, 0, 'overlord overlord', 'mangacopy:t-1')",
        [],
    )
    .unwrap();
    let matched: i64 = conn
        .query_row(
            "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH 'overlord'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(matched, 1);
    let not_matched: i64 = conn
        .query_row(
            "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH 'berserk'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(not_matched, 0);
}

#[test]
fn foreign_keys_are_enforced_when_enabled() {
    let conn = create_v20();
    conn.execute_batch("PRAGMA foreign_keys = ON;").unwrap();
    let targets = |table: &str| -> Vec<String> {
        let mut stmt = conn
            .prepare(&format!("PRAGMA foreign_key_list(`{table}`)"))
            .unwrap();
        stmt.query_map([], |r| r.get::<_, String>(2))
            .unwrap()
            .map(Result::unwrap)
            .collect()
    };
    assert_eq!(targets("shelf_items"), vec!["shelves".to_string()]);
    let folder_targets = targets("favorite_folder_items");
    assert_eq!(
        folder_targets
            .iter()
            .filter(|t| t.as_str() == "favorites")
            .count(),
        3
    );
    assert_eq!(
        folder_targets
            .iter()
            .filter(|t| t.as_str() == "favorite_folders")
            .count(),
        1
    );
    let rejected = conn.execute(
        "INSERT INTO shelf_items (shelf_id, site_id, media_id, url, kind, title, cover_url, position, added_at, completed)
         VALUES ('missing-shelf', 'mangacopy', 'm', 'https://example.invalid/c', 'COMIC', 't', '', 0, 1, 0)",
        [],
    );
    assert!(
        rejected.is_err(),
        "missing shelf must be rejected by the foreign key"
    );
}

#[test]
fn long_integers_and_binary_collation_round_trip() {
    let conn = create_v20();
    conn.execute(
        "INSERT INTO watch_progress (site_id, media_id, url, title, cover_url, position_ms, duration_ms, updated_at, completed)
         VALUES ('s', 'm', 'u', 't', '', ?1, ?2, ?3, 0)",
        rusqlite::params![i64::MAX, i64::MIN, 0i64],
    )
    .unwrap();
    let (position, duration): (i64, i64) = conn
        .query_row(
            "SELECT position_ms, duration_ms FROM watch_progress",
            [],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .unwrap();
    assert_eq!((position, duration), (i64::MAX, i64::MIN));
    // Default BINARY collation orders by UTF-8 bytes, equal to code point order.
    conn.execute_batch(
        "CREATE TEMP TABLE ordering_probe (value TEXT NOT NULL);
         INSERT INTO ordering_probe VALUES ('b'), ('A'), ('a'), ('中'), ('😀'), ('');",
    )
    .unwrap();
    let ordered: Vec<String> = {
        let mut stmt = conn
            .prepare("SELECT value FROM ordering_probe ORDER BY value")
            .unwrap();
        stmt.query_map([], |r| r.get(0))
            .unwrap()
            .map(Result::unwrap)
            .collect()
    };
    assert_eq!(
        ordered,
        vec![
            "".to_string(),
            "A".to_string(),
            "a".to_string(),
            "b".to_string(),
            "中".to_string(),
            "😀".to_string()
        ]
    );
}

#[test]
fn exported_history_schemas_declare_their_versions() {
    for version in 1..=20u32 {
        let doc = load_schema(version);
        assert_eq!(
            doc["database"]["version"].as_u64(),
            Some(u64::from(version)),
            "schema {version} declares the wrong version"
        );
    }
}

#[test]
fn bundled_driver_reports_its_sqlite_version_and_fts_support() {
    let conn = Connection::open_in_memory().unwrap();
    let version: String = conn
        .query_row("SELECT sqlite_version()", [], |r| r.get(0))
        .unwrap();
    assert!(!version.is_empty());
    let mut stmt = conn.prepare("PRAGMA compile_options").unwrap();
    let options: Vec<String> = stmt
        .query_map([], |r| r.get(0))
        .unwrap()
        .map(Result::unwrap)
        .collect();
    assert!(
        options.iter().any(|o| o == "ENABLE_FTS3"),
        "bundled SQLite lacks ENABLE_FTS3 (needed for FTS4): {options:?}"
    );
    assert!(options.iter().any(|o| o == "ENABLE_FTS3_PARENTHESIS"));
    eprintln!(
        "sqlite={version} rusqlite={} options={}",
        rusqlite::version(),
        options.join(" ")
    );
}
