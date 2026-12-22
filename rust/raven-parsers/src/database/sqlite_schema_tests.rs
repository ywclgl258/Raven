//! P4 step 2: load the exported v20 schema plus the real trigger batch (op 50 command 12)
//! into a throwaway SQLite database and prove INSERT/UPDATE/DELETE on a source table keep
//! the FTS4 index in sync. No application database is touched.

use super::run;
use crate::wire::Reader;
use rusqlite::Connection;
use serde_json::Value;
use std::path::PathBuf;

fn schema_v20() -> Value {
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("..")
        .join("..")
        .join("core")
        .join("database")
        .join("schemas")
        .join("com.raven.app.core.database.RavenDatabase")
        .join("20.json");
    let text = std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{}: {e}", path.display()));
    serde_json::from_str(&text).unwrap()
}

fn create_v20() -> Connection {
    let conn = Connection::open_in_memory().unwrap();
    let doc = schema_v20();
    let db = &doc["database"];
    for query in db["setupQueries"].as_array().unwrap() {
        conn.execute_batch(query.as_str().unwrap()).unwrap();
    }
    for entity in db["entities"].as_array().unwrap() {
        let table = entity["tableName"].as_str().unwrap();
        let create = entity["createSql"].as_str().unwrap().replace("${TABLE_NAME}", table);
        conn.execute_batch(&create).unwrap_or_else(|e| panic!("create {table}: {e}"));
    }
    conn
}

fn maintenance_batch(command: i32) -> Vec<String> {
    let payload = run(50, &command.to_be_bytes()).unwrap();
    let mut r = Reader(&payload);
    let count = usize::try_from(r.int().unwrap()).unwrap();
    let statements = (0..count).map(|_| r.text().unwrap().to_owned()).collect();
    assert!(r.finish().is_some(), "maintenance batch must consume its payload");
    statements
}

#[test]
fn install_batch_triggers_keep_the_fts_index_in_sync() {
    let conn = create_v20();
    let statements = maintenance_batch(12);
    assert_eq!(statements.len(), 42);
    for statement in &statements {
        conn.execute_batch(statement).unwrap_or_else(|e| panic!("install: {e}\n{statement}"));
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

    conn.execute("UPDATE favorites SET title = '火影忍者' WHERE target_id = 't-alpha'", [])
        .unwrap();
    assert_eq!(hit("海贼王").0, 0);
    assert_eq!(hit("火影忍者"), (1, "favorites".to_string()));

    conn.execute("DELETE FROM favorites WHERE target_id = 't-alpha'", []).unwrap();
    assert_eq!(hit("火影忍者").0, 0);
}
