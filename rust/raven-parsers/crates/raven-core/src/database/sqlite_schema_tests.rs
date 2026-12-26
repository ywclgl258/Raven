//! P4 step 2: load the exported v20 schema plus the real trigger batch (op 50 command 12)
//! into a throwaway SQLite database and prove INSERT/UPDATE/DELETE on a source table keep
//! the FTS4 index in sync. No application database is touched.

use super::run;
use crate::put_int;
use crate::wire::Reader;
use rusqlite::Connection;
use serde_json::Value;
use std::collections::{BTreeMap, BTreeSet};
use std::path::PathBuf;

fn load_schema(version: u32) -> Value {
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("..")
        .join("..")
        .join("..")
        .join("..")
        .join("core")
        .join("database")
        .join("schemas")
        .join("com.raven.app.core.database.RavenDatabase")
        .join(format!("{version}.json"));
    let text = std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{}: {e}", path.display()));
    serde_json::from_str(&text).unwrap()
}

fn create_schema(version: u32) -> Connection {
    let conn = Connection::open_in_memory().unwrap();
    let doc = load_schema(version);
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
            .unwrap_or_else(|e| panic!("v{version} create {table}: {e}"));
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
                .unwrap_or_else(|e| panic!("v{version} index on {table}: {e}"));
        }
    }
    conn
}

fn create_v20() -> Connection {
    create_schema(20)
}

fn read_batch(payload: &[u8]) -> Vec<String> {
    let mut r = Reader(payload);
    let count = usize::try_from(r.int().unwrap()).unwrap();
    let statements = (0..count).map(|_| r.text().unwrap().to_owned()).collect();
    assert!(r.finish().is_some(), "batch must consume its payload");
    statements
}

fn maintenance_batch(command: i32) -> Vec<String> {
    read_batch(&run(50, &command.to_be_bytes()).unwrap())
}

#[test]
fn install_batch_triggers_keep_the_fts_index_in_sync() {
    let conn = create_v20();
    let statements = maintenance_batch(12);
    assert_eq!(statements.len(), 42);
    for statement in &statements {
        conn.execute_batch(statement)
            .unwrap_or_else(|e| panic!("install: {e}\n{statement}"));
    }
    let triggers: i64 = conn
        .query_row(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'library_search_sync_%'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(triggers, 42);

    conn.execute(
        "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra)
         VALUES ('mangacopy', 'SERIAL_COMIC', 't-alpha', '海贼王', 'https://example.invalid/c', '', 1, '{}')",
        [],
    )
    .unwrap();
    let hit = |term: &str| -> (i64, String) {
        conn.query_row(
            "SELECT COUNT(*), COALESCE(MAX(source), '') FROM library_search_fts WHERE library_search_fts MATCH ?1",
            [term],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .unwrap()
    };
    assert_eq!(hit("海贼王"), (1, "favorites".to_string()));

    conn.execute(
        "UPDATE favorites SET title = '火影忍者' WHERE target_id = 't-alpha'",
        [],
    )
    .unwrap();
    assert_eq!(hit("海贼王").0, 0);
    assert_eq!(hit("火影忍者"), (1, "favorites".to_string()));

    conn.execute("DELETE FROM favorites WHERE target_id = 't-alpha'", [])
        .unwrap();
    assert_eq!(hit("火影忍者").0, 0);
}

type Column = (String, String, i64, Option<String>);
type Snapshot = (
    BTreeSet<String>,
    BTreeMap<String, Vec<Column>>,
    BTreeSet<String>,
);

fn snapshot(conn: &Connection) -> Snapshot {
    let mut tables = BTreeSet::new();
    {
        let mut stmt = conn
            .prepare(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'",
            )
            .unwrap();
        tables.extend(
            stmt.query_map([], |r| r.get::<_, String>(0))
                .unwrap()
                .map(Result::unwrap),
        );
    }
    let mut columns = BTreeMap::new();
    for table in &tables {
        let mut stmt = conn
            .prepare(&format!("PRAGMA table_info(`{table}`)"))
            .unwrap();
        let mut rows: Vec<Column> = stmt
            .query_map([], |r| Ok((r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?)))
            .unwrap()
            .map(Result::unwrap)
            .collect();
        // ALTER TABLE appends added columns at the end (media_tag_cache.authors_json), while a
        // fresh CREATE lists them mid-table; Room compares columns as a set, so sort by name.
        rows.sort_by(|a, b| a.0.cmp(&b.0));
        columns.insert(table.clone(), rows);
    }
    let mut indexes = BTreeSet::new();
    {
        let mut stmt = conn
            .prepare(
                "SELECT name FROM sqlite_master WHERE type = 'index' AND name NOT LIKE 'sqlite_%'",
            )
            .unwrap();
        indexes.extend(
            stmt.query_map([], |r| r.get::<_, String>(0))
                .unwrap()
                .map(Result::unwrap),
        );
    }
    (tables, columns, indexes)
}

#[test]
fn step_migrations_from_v1_to_v20_match_the_fresh_v20_schema() {
    let migrated = create_schema(1);
    // Seed a legacy row BEFORE migrating: the FTS backfill in versions 8..11 must index it,
    // and every later trigger must keep it in sync.
    migrated
        .execute(
            "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra)
             VALUES ('mangacopy', 'SERIAL_COMIC', 't-legacy', '进击的巨人', 'https://example.invalid/c', '', 42, '{}')",
            [],
        )
        .unwrap();
    let legacy_row = |conn: &Connection| -> (String, String, i64) {
        let (count, site, title, added): (i64, String, String, i64) = conn
            .query_row(
                "SELECT COUNT(*), COALESCE(MAX(site_id), ''), COALESCE(MAX(title), ''), COALESCE(MAX(added_at), 0)
                 FROM favorites WHERE target_id = 't-legacy'",
                [],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
            )
            .unwrap();
        assert_eq!(count, 1, "legacy row must exist exactly once");
        (site, title, added)
    };
    assert_eq!(
        legacy_row(&migrated),
        ("mangacopy".to_string(), "进击的巨人".to_string(), 42)
    );
    for from in 1..20i32 {
        let to = from + 1;
        let mut request = Vec::new();
        put_int(&mut request, from);
        put_int(&mut request, to);
        let statements = read_batch(&run(507, &request).unwrap());
        for sql in statements {
            migrated
                .execute_batch(&sql)
                .unwrap_or_else(|e| panic!("v{from}->{to}: {e}\n{sql}"));
        }
    }
    let fresh = create_v20();
    let (tables_m, columns_m, indexes_m) = snapshot(&migrated);
    let (tables_f, columns_f, indexes_f) = snapshot(&fresh);
    assert_eq!(tables_m, tables_f, "tables");
    assert_eq!(indexes_m, indexes_f, "indexes");
    for table in &tables_f {
        assert_eq!(
            columns_m.get(table),
            columns_f.get(table),
            "columns of {table}"
        );
    }
    let triggers: i64 = migrated
        .query_row(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(triggers, 42);
    // The pre-migration row must have survived every upgrade with its fields intact.
    assert_eq!(
        legacy_row(&migrated),
        ("mangacopy".to_string(), "进击的巨人".to_string(), 42)
    );

    // The 8..11 FTS backfill must have indexed the legacy row exactly once.
    let legacy_hits: i64 = migrated
        .query_row(
            "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH '进击的巨人'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(legacy_hits, 1);
    let legacy_source: String = migrated
        .query_row(
            "SELECT source FROM library_search_fts WHERE library_search_fts MATCH '进击的巨人'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(legacy_source, "favorites");

    // New writes keep syncing through the triggers on top of the migrated index.
    migrated
        .execute(
            "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra)
             VALUES ('mangacopy', 'SERIAL_COMIC', 't-migrated', '海贼王', 'https://example.invalid/c', '', 1, '{}')",
            [],
        )
        .unwrap();
    let hits: i64 = migrated
        .query_row(
            "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH '海贼王'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(hits, 1);
    migrated
        .execute(
            "UPDATE favorites SET title = '火影忍者' WHERE target_id = 't-legacy'",
            [],
        )
        .unwrap();
    let old_hits: i64 = migrated
        .query_row(
            "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH '进击的巨人'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(old_hits, 0);
    let new_hits: i64 = migrated
        .query_row(
            "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH '火影忍者'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(new_hits, 1);
    migrated
        .execute("DELETE FROM favorites WHERE target_id = 't-legacy'", [])
        .unwrap();
    let gone_hits: i64 = migrated
        .query_row(
            "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH '火影忍者'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(gone_hits, 0);
}

fn temp_db_path(label: &str) -> PathBuf {
    let stamp = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap()
        .as_nanos();
    std::env::temp_dir().join(format!("raven_{label}_{}_{stamp}.db", std::process::id()))
}

#[test]
fn bootstrap_schema_creates_fresh_v20_matching_room_and_is_idempotent() {
    let path = temp_db_path("bootstrap_fresh");
    let _ = std::fs::remove_file(&path);
    let mut rust_conn = super::connection::Connection::open(&path).unwrap();
    assert_eq!(rust_conn.bootstrap_schema().unwrap(), "created");
    assert_eq!(rust_conn.bootstrap_schema().unwrap(), "up_to_date");

    let fresh = create_v20();
    let migrated_raw = Connection::open(&path).unwrap();
    let version: i32 = migrated_raw
        .query_row("PRAGMA user_version", [], |r| r.get(0))
        .unwrap();
    assert_eq!(version, 20);
    let expected_hash = load_schema(20)["database"]["identityHash"]
        .as_str()
        .unwrap()
        .to_string();
    let actual_hash: String = migrated_raw
        .query_row(
            "SELECT identity_hash FROM room_master_table WHERE id = 42",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(actual_hash, expected_hash);

    let (tables_m, columns_m, indexes_m) = snapshot(&migrated_raw);
    let (tables_f, columns_f, indexes_f) = snapshot(&fresh);
    assert_eq!(tables_m, tables_f);
    assert_eq!(indexes_m, indexes_f);
    for table in &tables_f {
        assert_eq!(
            columns_m.get(table),
            columns_f.get(table),
            "columns of {table}"
        );
    }

    rust_conn
        .execute(
            "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra)
             VALUES ('nhentai', 'COMIC', 'boot-1', 'Boot', 'https://example.invalid', '', 1, '{}')",
            &[],
        )
        .unwrap();
    assert_eq!(
        rust_conn.take_committed_changes(),
        vec!["favorites".to_string()]
    );
    drop(migrated_raw);
    drop(rust_conn);
    let _ = std::fs::remove_file(&path);
    let _ = std::fs::remove_file(format!("{}-wal", path.display()));
    let _ = std::fs::remove_file(format!("{}-shm", path.display()));
}

#[test]
fn bootstrap_schema_migrates_v1_to_v20_preserving_rows_and_updating_identity() {
    let path = temp_db_path("bootstrap_v1");
    let _ = std::fs::remove_file(&path);
    {
        let v1 = Connection::open(&path).unwrap();
        let doc = load_schema(1);
        let db = &doc["database"];
        for query in db["setupQueries"].as_array().unwrap() {
            v1.execute_batch(query.as_str().unwrap()).unwrap();
        }
        for entity in db["entities"].as_array().unwrap() {
            let table = entity["tableName"].as_str().unwrap();
            let create = entity["createSql"]
                .as_str()
                .unwrap()
                .replace("${TABLE_NAME}", table);
            v1.execute_batch(&create).unwrap();
            for index in entity
                .get("indices")
                .and_then(Value::as_array)
                .map_or(&[][..], Vec::as_slice)
            {
                let sql = index["createSql"]
                    .as_str()
                    .unwrap()
                    .replace("${TABLE_NAME}", table);
                v1.execute_batch(&sql).unwrap();
            }
        }
        v1.execute(
            "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra)
             VALUES ('mangacopy', 'SERIAL_COMIC', 't-boot-v1', '钢之炼金术师', 'https://example.invalid/fma', '', 7, '{}')",
            [],
        )
        .unwrap();
        v1.execute_batch("PRAGMA user_version = 1;").unwrap();
    }

    let mut rust_conn = super::connection::Connection::open(&path).unwrap();
    assert_eq!(rust_conn.bootstrap_schema().unwrap(), "migrated:1->20");
    assert_eq!(rust_conn.bootstrap_schema().unwrap(), "up_to_date");

    let verify = Connection::open(&path).unwrap();
    let version: i32 = verify
        .query_row("PRAGMA user_version", [], |r| r.get(0))
        .unwrap();
    assert_eq!(version, 20);
    let expected_hash = load_schema(20)["database"]["identityHash"]
        .as_str()
        .unwrap()
        .to_string();
    let actual_hash: String = verify
        .query_row(
            "SELECT identity_hash FROM room_master_table WHERE id = 42",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(actual_hash, expected_hash);
    let title: String = verify
        .query_row(
            "SELECT title FROM favorites WHERE target_id = 't-boot-v1'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(title, "钢之炼金术师");
    let hits: i64 = verify
        .query_row(
            "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH '钢之炼金术师'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(hits, 1);

    drop(verify);
    drop(rust_conn);
    let _ = std::fs::remove_file(&path);
    let _ = std::fs::remove_file(format!("{}-wal", path.display()));
    let _ = std::fs::remove_file(format!("{}-shm", path.display()));
}

#[test]
fn bootstrap_schema_rejects_future_version() {
    let mut rust_conn = super::connection::Connection::open_in_memory().unwrap();
    rust_conn
        .execute_batch("PRAGMA user_version = 21;")
        .unwrap();
    let err = rust_conn.bootstrap_schema().unwrap_err();
    assert!(err.to_string().contains("21"), "unexpected error: {err}");
    let version = rust_conn.query("PRAGMA user_version", &[]).unwrap();
    assert_eq!(version[0][0], rusqlite::types::Value::Integer(21));
}

#[test]
fn query_column_lists_match_v20_schema_exactly() {
    let doc = load_schema(20);
    let entities = doc["database"]["entities"].as_array().unwrap();
    let schema_cols: BTreeMap<&str, Vec<&str>> = entities
        .iter()
        .map(|entity| {
            let table = entity["tableName"].as_str().unwrap();
            let fields = entity["fields"]
                .as_array()
                .unwrap()
                .iter()
                .map(|field| field["columnName"].as_str().unwrap())
                .collect::<Vec<_>>();
            (table, fields)
        })
        .collect();
    for (table, cols) in super::queries::TABLE_COLUMNS {
        let expected = schema_cols
            .get(table)
            .unwrap_or_else(|| panic!("missing table {table} in v20 schema"));
        let actual: Vec<&str> = cols.split(',').collect();
        assert_eq!(
            &actual, expected,
            "explicit column list mismatch for {table}"
        );
    }
}

#[test]
fn migrated_v1_to_v20_media_tag_cache_queries_return_v20_column_order() {
    let conn = create_schema(1);
    for stmt in super::schema::step_statements(1, 2).unwrap() {
        conn.execute_batch(&stmt).unwrap();
    }
    conn.execute(
        "INSERT INTO media_tag_cache (site_id, media_id, tags_json, updated_at)
         VALUES ('eh', '123', '[\"a\"]', 999)",
        [],
    )
    .unwrap();
    for from in 2..20 {
        for stmt in super::schema::step_statements(from, from + 1).unwrap() {
            conn.execute_batch(&stmt).unwrap();
        }
    }

    let physical_cols: Vec<String> = {
        let mut stmt = conn
            .prepare("PRAGMA table_info(`media_tag_cache`)")
            .unwrap();
        stmt.query_map([], |r| r.get::<_, String>(1))
            .unwrap()
            .map(Result::unwrap)
            .collect()
    };
    assert_eq!(
        physical_cols,
        vec![
            "site_id",
            "media_id",
            "tags_json",
            "updated_at",
            "authors_json",
        ]
    );

    let expected_row = vec![
        rusqlite::types::Value::Text("eh".to_owned()),
        rusqlite::types::Value::Text("123".to_owned()),
        rusqlite::types::Value::Text("[\"a\"]".to_owned()),
        rusqlite::types::Value::Text("[]".to_owned()),
        rusqlite::types::Value::Integer(999),
    ];
    let read_row = |sql: &str, params: &[&dyn rusqlite::ToSql]| -> Vec<rusqlite::types::Value> {
        let mut stmt = conn.prepare(sql).unwrap();
        let mut rows = stmt.query(params).unwrap();
        let row = rows.next().unwrap().expect("expected one row");
        (0..5).map(|i| row.get(i).unwrap()).collect()
    };
    let q533 = super::queries::sql_for_test(533, 0).unwrap();
    let q534 = super::queries::sql_for_test(534, 1).unwrap();
    let q535 = super::queries::sql_for_test(535, 2).unwrap();
    let q536 = super::queries::sql_for_test(536, 2).unwrap();
    assert_eq!(read_row(&q533, &[]), expected_row);
    assert_eq!(read_row(&q534, &[&"eh"]), expected_row);
    assert_eq!(read_row(&q535, &[&"eh", &"123"]), expected_row);
    assert_eq!(read_row(&q536, &[&"eh", &"123"]), expected_row);

    // Every zero-arg query template must prepare and execute cleanly on the migrated DB.
    for op in 500..=626 {
        if let Some(raw_sql) = super::queries::sql_for_test(op, 0) {
            let sql = if matches!(op, 508 | 509 | 565 | 566 | 615 | 621..=624) {
                format!("{}{raw_sql}", super::HIDDEN_LIBRARY_CTE)
            } else {
                raw_sql
            };
            let mut stmt = conn
                .prepare(&sql)
                .unwrap_or_else(|e| panic!("prepare op {op} failed: {e}: {sql}"));
            let mut rows = stmt
                .query([])
                .unwrap_or_else(|e| panic!("query op {op} failed: {e}: {sql}"));
            let _ = rows.next().unwrap();
        }
    }
}

#[test]
fn stats_filters_before_grouping_and_uses_utc_windows() {
    let db = create_schema(20);
    let frame = run(570, &1_i32.to_be_bytes()).expect("stats template");
    let sql = Reader(&frame).text().unwrap();
    assert!(run(570, &[0]).is_none());
    let rows = |cutoff: i64, reveal: i32| {
        db.prepare(sql)
            .unwrap()
            .query_map(
                rusqlite::params![cutoff, reveal, r#"["private"]"#, 0],
                |r| {
                    Ok((
                        r.get::<_, String>(0)?,
                        r.get::<_, String>(1)?,
                        r.get::<_, String>(2)?,
                        r.get::<_, i64>(3)?,
                        r.get::<_, i64>(4)?,
                        r.get::<_, i64>(5)?,
                    ))
                },
            )
            .unwrap()
            .collect::<Result<Vec<_>, _>>()
            .unwrap()
    };
    assert_eq!(rows(0, 0), [("meta".into(), "".into(), "".into(), 0, 0, 0)]);
    db.execute_batch("INSERT INTO watch_progress VALUES
        ('a','w','','','',40001,60001,86400000,0,NULL),
        ('a','song','','','',100,100,86399999,0,'track:1'),
        ('private','w','','','',100,100,86400001,1,NULL);
        INSERT INTO reading_progress VALUES
        ('a','b:1','','','','SERIAL_COMIC',4,4,0,86400000,1,NULL,NULL,NULL),
        ('a','b:2','','','','SERIAL_COMIC',5,5,0,86400001,1,'b',NULL,NULL);
        INSERT INTO favorites VALUES ('a','VIDEO','w','','','',86400000,'{}');
        INSERT INTO media_tag_cache VALUES ('a','w','[]','[]',1);
        INSERT INTO download_items VALUES
        ('d','a','w','','','','PHOTO','COMPLETED',NULL,'',1,1,1,10,NULL,'',NULL,NULL,NULL,0,'',NULL,0,86400001,0,NULL,'[]');").unwrap();
    let day = rows(86_400_000, 0);
    let has = |ty: &str, k: &str, v: &str, n, amount, done| {
        assert!(
            day.contains(&(ty.into(), k.into(), v.into(), n, amount, done)),
            "{day:?}"
        );
    };
    has("site", "a", "watch", 1, 40001, 1);
    has("site", "a", "read", 1, 9, 0);
    has("site", "a", "download", 1, 10, 0);
    has("kind", "a", "watch", 1, 0, 0);
    has("day", "", "", 4, 86400000, 0);
    has("tag", "a", "w", 1, 0, 0);
    assert!(!day.iter().any(|r| r.1 == "private"));
    for days in [7, 30] {
        assert_eq!(
            rows(86_400_000 - (days - 1) * 86_400_000, 0),
            rows(i64::MIN, 0)
        );
    }
    assert!(rows(0, 0)
        .iter()
        .any(|r| r.2 == "watch" && r.0 == "site" && r.3 == 2 && r.5 == 1));
    db.execute_batch(
        "INSERT INTO shelves VALUES ('s','','',0,0,NULL,0,1,1);
        INSERT INTO shelf_items VALUES ('s','a','b:1','','COMIC','','',0,0,0,NULL,NULL,NULL);",
    )
    .unwrap();
    assert!(!rows(0, 0).iter().any(|r| r.2 == "read"));
    assert!(rows(0, 1).iter().any(|r| r.2 == "read"));
    assert!(rows(0, 1).iter().any(|r| r.1 == "private"));
}
