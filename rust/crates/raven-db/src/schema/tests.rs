use super::*;

type Result<T> = std::result::Result<T, Box<dyn std::error::Error>>;

fn legacy() -> Result<Connection> {
    let db = Connection::open_in_memory()?;
    create_v20_tables_and_indices(&db)?;
    // The default v20 installer includes IF NOT EXISTS. SQLite normalizes it in sqlite_master.
    for (_, sql) in FTS_SOURCES.iter().flat_map(source_triggers) {
        db.execute_batch(&sql.replacen("CREATE TRIGGER", "CREATE TRIGGER IF NOT EXISTS", 1))?;
    }
    seed_watch_later(&db, 1)?;
    db.execute_batch(
        "PRAGMA user_version = 20;
         INSERT INTO favorites VALUES ('sample','VIDEO','42','Original','','',7,'')",
    )?;
    Ok(db)
}

fn matches(db: &Connection, term: &str) -> rusqlite::Result<i64> {
    db.query_row(
        "SELECT count(*) FROM library_search_fts
         WHERE library_search_fts MATCH ?1 AND source = 'favorites' AND target_id = '42'",
        [term],
        |r| r.get(0),
    )
}

#[test]
fn missing_update_trigger_is_not_masked_by_an_obsolete_trigger() -> Result<()> {
    let mut db = legacy()?;
    db.execute_batch(
        "DROP TRIGGER library_search_sync_favorites_update;
         CREATE TRIGGER library_search_sync_obsolete_update AFTER UPDATE ON shelves BEGIN SELECT 1; END;
         UPDATE favorites SET title = 'Revised'",
    )?;
    assert_eq!(matches(&db, "Revised")?, 0);
    migrate_schema(&mut db, 2)?;
    assert_eq!(matches(&db, "Revised")?, 1);
    assert_eq!(matches(&db, "Original")?, 0);
    db.execute("UPDATE favorites SET title = 'Final'", [])?;
    assert_eq!(matches(&db, "Final")?, 1);
    assert_eq!(matches(&db, "Revised")?, 0);
    assert!(db
        .prepare("SELECT 1 FROM sqlite_master WHERE name='library_search_sync_obsolete_update'")?
        .exists([])?);
    Ok(())
}

#[test]
fn reserved_insert_name_attached_to_another_table_cannot_mask_missing_favorites() -> Result<()> {
    let mut db = legacy()?;
    db.execute_batch(
        "DROP TRIGGER library_search_sync_favorites_insert;
         CREATE TRIGGER library_search_sync_favorites_insert AFTER INSERT ON shelves BEGIN SELECT 1; END;
         DELETE FROM favorites;
         INSERT INTO favorites VALUES ('sample','VIDEO','42','Absent','','',8,'')",
    )?;
    assert_eq!(matches(&db, "Absent")?, 0);
    migrate_schema(&mut db, 2)?;
    assert_eq!(matches(&db, "Absent")?, 1);
    db.execute_batch(
        "DELETE FROM favorites;
         INSERT INTO favorites VALUES ('sample','VIDEO','42','Present','','',9,'')",
    )?;
    assert_eq!(matches(&db, "Present")?, 1);
    Ok(())
}

#[test]
fn wrong_trigger_body_does_not_leave_deleted_rows_searchable() -> Result<()> {
    let mut db = legacy()?;
    db.execute_batch(
        "DROP TRIGGER library_search_sync_favorites_delete;
         CREATE TRIGGER library_search_sync_favorites_delete AFTER DELETE ON favorites BEGIN SELECT 1; END;
         DELETE FROM favorites",
    )?;
    assert_eq!(matches(&db, "Original")?, 1);
    migrate_schema(&mut db, 2)?;
    assert_eq!(matches(&db, "Original")?, 0);
    db.execute_batch(
        "INSERT INTO favorites VALUES ('sample','VIDEO','42','Original','','',9,'');
         DELETE FROM favorites",
    )?;
    assert_eq!(matches(&db, "Original")?, 0);
    Ok(())
}

#[test]
fn missing_virtual_table_is_refilled_even_if_all_source_triggers_survive() -> Result<()> {
    let mut db = legacy()?;
    db.execute_batch("DROP TABLE library_search_fts")?;
    migrate_schema(&mut db, 2)?;
    assert_eq!(matches(&db, "Original")?, 1);
    Ok(())
}

#[test]
fn complete_index_survives_without_reinserting_any_rows() -> Result<()> {
    let mut db = legacy()?;
    let before = db.total_changes();
    migrate_schema(&mut db, 2)?;
    assert_eq!(db.total_changes(), before);
    assert_eq!(matches(&db, "Original")?, 1);
    Ok(())
}

#[test]
fn later_migration_failure_rolls_back_both_trigger_repair_and_refill() -> Result<()> {
    let mut db = legacy()?;
    db.execute_batch(
        "DROP TRIGGER library_search_sync_favorites_update;
         UPDATE favorites SET title = 'Revised';
         CREATE TRIGGER stop_upgrade BEFORE INSERT ON shelves
         BEGIN SELECT RAISE(ABORT,'stopped'); END",
    )?;
    assert!(migrate_schema(&mut db, 2).is_err());
    let version: i32 = db.query_row("PRAGMA user_version", [], |r| r.get(0))?;
    assert_eq!(version, 20);
    assert_eq!(matches(&db, "Original")?, 1);
    assert!(!db
        .prepare("SELECT 1 FROM sqlite_master WHERE name='library_search_sync_favorites_update'")?
        .exists([])?);
    db.execute_batch("DROP TRIGGER stop_upgrade")?;
    migrate_schema(&mut db, 3)?;
    assert_eq!(matches(&db, "Revised")?, 1);
    Ok(())
}
