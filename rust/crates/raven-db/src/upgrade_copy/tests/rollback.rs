use super::*;
use crate::RollbackComparison;
use raven_library::upgrade_gate::default_access;
use std::sync::Arc;

#[test]
fn both_copy_paths_start_clean_and_inspection_is_read_only() -> Result<()> {
    for gated in [false, true] {
        let f = Fixture::new()?;
        // Only v21 startup will seed the system shelf. It is part of the
        // initial v21 state, not an edit the user made after switching.
        f.library.execute_batch(
            "DELETE FROM shelf_items WHERE shelf_id='watch-later';
             DELETE FROM shelves WHERE id='watch-later';",
        )?;
        let before = f.source_bytes()?;
        if gated {
            drop(RavenDb::begin_v20_cutover(&f.source, &f.destination)?);
        } else {
            f.copy()?;
        }
        let copy = fs::read(&f.destination)?;
        for _ in 0..2 {
            let check = RavenDb::inspect_v20_rollback(&f.source, &f.destination)?;
            assert!(check.v20.is_empty());
            assert!(check.v21.is_empty());
        }
        assert_eq!(f.source_bytes()?, before);
        assert_eq!(fs::read(&f.destination)?, copy);
    }
    Ok(())
}

#[test]
fn unchanged_counts_and_timestamps_do_not_mask_row_changes() -> Result<()> {
    let f = Fixture::new()?;
    f.copy()?;
    Connection::open(&f.destination)?.execute_batch(
        "BEGIN;
         UPDATE favorites SET title='Renamed' WHERE site_id='hitomi';
         DELETE FROM favorites WHERE site_id='hanime1';
         INSERT INTO favorites VALUES ('hanime1','VIDEO','102','PublicVolume','','',8,'');
         COMMIT;",
    )?;
    {
        let check = RavenDb::inspect_v20_rollback(&f.source, &f.destination)?;
        assert!(check.v20.is_empty());
        assert_eq!(check.v21.len(), 1);
        let change = &check.v21[0];
        assert_eq!(change.table, "favorites");
        assert_eq!((change.added, change.updated, change.removed), (1, 1, 1));
    }
    // The same change on each side still differs from its own baseline.
    f.library
        .execute_batch("UPDATE favorites SET title='Renamed' WHERE site_id='hitomi'")?;
    let before = f.source_bytes()?;
    let copy = fs::read(&f.destination)?;
    let check = RavenDb::inspect_v20_rollback(&f.source, &f.destination)?;
    assert_eq!(check.v20.len(), 1);
    let old = &check.v20[0];
    assert_eq!(old.table, "favorites");
    assert_eq!((old.added, old.updated, old.removed), (0, 1, 0));
    assert_eq!(check.v21.len(), 1);
    let new = &check.v21[0];
    assert_eq!(new.table, "favorites");
    assert_eq!((new.added, new.updated, new.removed), (1, 1, 1));
    drop(check);
    assert_eq!(f.source_bytes()?, before);
    assert_eq!(fs::read(&f.destination)?, copy);
    Ok(())
}

#[test]
fn privacy_only_changes_are_reported_on_the_correct_side() -> Result<()> {
    let f = Fixture::new()?;
    f.copy()?;
    f.prefs.execute_batch(
        "UPDATE preference_values SET value='true'
         WHERE scope='global' AND key='incognito_mode'",
    )?;
    {
        let check = RavenDb::inspect_v20_rollback(&f.source, &f.destination)?;
        assert!(check.v21.is_empty());
        assert!(check.shared.is_empty());
        assert_eq!(check.v20.len(), 1);
        let change = &check.v20[0];
        assert_eq!(change.table, "preference_values");
        assert_eq!((change.added, change.updated, change.removed), (0, 1, 0));
    }
    f.prefs.execute_batch(
        "UPDATE preference_values SET value='false'
         WHERE scope='global' AND key='incognito_mode'",
    )?;
    let before = f.source_bytes()?;
    let name = f.destination.to_str().ok_or("non-UTF8 path")?;
    RavenDb::open(name)?.set_global_incognito(true)?;
    let check = RavenDb::inspect_v20_rollback(&f.source, &f.destination)?;
    assert!(check.v20.is_empty());
    assert_eq!(check.v21.len(), 1);
    let change = &check.v21[0];
    assert!(check.shared.is_empty());
    assert_eq!(change.table, "app_settings");
    assert_eq!((change.added, change.updated, change.removed), (0, 1, 0));
    drop(check);
    assert_eq!(f.source_bytes()?, before);
    assert!(RavenDb::open(name)?.is_incognito("copynovel")?);
    Ok(())
}

#[test]
fn inspection_excludes_both_engines_until_the_last_handle_is_dropped() -> Result<()> {
    let f = Fixture::new()?;
    f.copy()?;
    let name = f.destination.to_str().ok_or("non-UTF8 path")?;
    for path in [&f.source, &f.preferences] {
        let writer = default_access(path)?.ok_or("missing default lease")?;
        assert!(RavenDb::inspect_v20_rollback(&f.source, &f.destination).is_err());
        drop(writer);
    }
    let engine = Arc::new(RavenDb::open(name)?);
    let worker = Arc::clone(&engine);
    drop(engine);
    assert!(RavenDb::inspect_v20_rollback(&f.source, &f.destination).is_err());
    assert!(default_access(&f.source)?.is_some());
    worker.kv_put("worker", "finished")?;
    drop(worker);

    let check = RavenDb::inspect_v20_rollback(&f.source, &f.destination)?;
    assert_eq!(check.v21.len(), 1);
    assert_eq!(check.v21[0].table, "raven_v2_kv");
    assert_eq!(check.v21[0].added, 1);
    assert!(default_access(&f.source).is_err());
    assert!(default_access(&f.preferences).is_err());
    assert!(RavenDb::open(name).is_err());
    assert!(RavenDb::inspect_v20_rollback(&f.source, &f.destination).is_err());
    drop(check);
    assert!(default_access(&f.source)?.is_some());
    assert!(default_access(&f.preferences)?.is_some());
    assert_eq!(
        RavenDb::open(name)?.kv_get("worker")?.as_deref(),
        Some("finished")
    );
    Ok(())
}

#[test]
fn inspection_after_process_exit_keeps_only_committed_wal_changes() -> Result<()> {
    const CHILD: &str = "RAVEN_TEST_ROLLBACK_WAL_CHILD";
    if let Some(root) = std::env::var_os(CHILD) {
        let root = PathBuf::from(root);
        assert_eq!(root.parent(), Some(std::env::temp_dir().as_path()));
        assert!(root
            .file_name()
            .and_then(|s| s.to_str())
            .is_some_and(|s| s.starts_with("raven-v20-copy-")));
        let target = root.join("databases/raven-v2.db");
        assert!(target.is_file());
        let db = open_wal(&target)?;
        db.execute_batch(
            "INSERT INTO raven_v2_kv VALUES ('committed','keep');
             BEGIN;
             INSERT INTO raven_v2_kv VALUES ('uncommitted','discard');",
        )?;
        std::process::exit(84);
    }
    let f = Fixture::new()?;
    let before = f.source_bytes()?;
    f.copy()?;
    let child = std::process::Command::new(std::env::current_exe()?)
        .arg("--exact")
        .arg(std::thread::current().name().ok_or("missing test name")?)
        .env(CHILD, &f.root.0)
        .output()?;
    assert_eq!(child.status.code(), Some(84));
    let wal = f.destination.with_extension("db-wal");
    let log = fs::read(&wal)?;
    assert!(log.len() > 32);
    let copy = fs::read(&f.destination)?;
    let check = RavenDb::inspect_v20_rollback(&f.source, &f.destination)?;
    assert!(check.v20.is_empty());
    assert_eq!(check.v21.len(), 1);
    let change = &check.v21[0];
    assert_eq!(change.table, "raven_v2_kv");
    assert_eq!((change.added, change.updated, change.removed), (1, 0, 0));
    drop(check);
    assert_eq!(fs::read(&wal)?, log);
    assert_eq!(fs::read(&f.destination)?, copy);
    assert_eq!(f.source_bytes()?, before);
    let db = RavenDb::open(f.destination.to_str().ok_or("non-UTF8 path")?)?;
    assert_eq!(db.kv_get("committed")?.as_deref(), Some("keep"));
    assert_eq!(db.kv_get("uncommitted")?, None);
    Ok(())
}

#[test]
fn missing_or_damaged_baselines_never_report_a_clean_rollback() -> Result<()> {
    for sql in [
        "DROP TABLE raven_v2_rollback_rows; DROP TABLE raven_v2_rollback_meta",
        "DELETE FROM raven_v2_rollback_rows",
        "DELETE FROM raven_v2_rollback_meta",
        "UPDATE raven_v2_rollback_rows SET row_hash=zeroblob(32) WHERE bucket='favorites'",
        "ALTER TABLE favorites ADD COLUMN untracked TEXT",
        "CREATE TABLE unknown_user_data (id INTEGER PRIMARY KEY)",
    ] {
        let f = Fixture::new()?;
        let before = f.source_bytes()?;
        assert!(RavenDb::inspect_v20_rollback(&f.source, &f.destination).is_err());
        assert!(!f.destination.try_exists()?);
        f.copy()?;
        Connection::open(&f.destination)?.execute_batch(sql)?;
        let damaged = fs::read(&f.destination)?;
        assert!(
            RavenDb::inspect_v20_rollback(&f.source, &f.destination).is_err(),
            "{sql}"
        );
        assert_eq!(fs::read(&f.destination)?, damaged);
        assert_eq!(f.source_bytes()?, before);
        assert!(default_access(&f.source)?.is_some());
        assert!(default_access(&f.preferences)?.is_some());
        assert!(crate::upgrade_copy::opening_lease(&f.destination)?.is_some());
    }
    Ok(())
}

#[test]
fn a_replaced_library_or_preferences_file_is_not_the_original_pair() -> Result<()> {
    for replace_library in [true, false] {
        let f = Fixture::new()?;
        f.copy()?;
        drop(f.library);
        drop(f.prefs);
        let path = if replace_library {
            &f.source
        } else {
            &f.preferences
        };
        let original = f.root.0.join("saved.db");
        fs::rename(path, &original)?;
        fs::copy(&original, path)?;
        assert!(RavenDb::inspect_v20_rollback(&f.source, &f.destination).is_err());
        assert_eq!(fs::read(&original)?, fs::read(path)?);
        fs::remove_file(path)?;
        fs::rename(&original, path)?;
        let check = RavenDb::inspect_v20_rollback(&f.source, &f.destination)?;
        assert!(check.v20.is_empty() && check.v21.is_empty());
    }
    Ok(())
}

#[test]
fn a_primary_key_is_typed_and_delimited_and_the_index_never_stores_raw_values() -> Result<()> {
    let f = Fixture::new()?;
    f.library.execute_batch(
        "INSERT INTO favorites VALUES ('ab','c','def','One','','',9,'');
         INSERT INTO favorites VALUES ('a','bc','def','Two','','',9,'');",
    )?;
    f.copy()?;
    let copy = Connection::open(&f.destination)?;
    assert_eq!(
        copy.query_row(
            "SELECT count(*) FROM raven_v2_rollback_rows WHERE bucket='favorites'
         AND typeof(key_hash)='blob' AND length(key_hash)=32
         AND typeof(row_hash)='blob' AND length(row_hash)=32",
            [],
            |r| r.get::<_, i64>(0)
        )?,
        4
    );
    // Same bytes, different SQLite storage class.
    copy.execute_batch("UPDATE favorites SET title=CAST(title AS BLOB) WHERE site_id='ab'")?;
    drop(copy);
    let check = RavenDb::inspect_v20_rollback(&f.source, &f.destination)?;
    assert_eq!(check.v21.len(), 1);
    assert_eq!(check.v21[0].updated, 1);
    assert_eq!(check.v21[0].table, "favorites");
    Ok(())
}

#[test]
fn a_migration_trigger_cannot_silently_rewrite_shared_records() -> Result<()> {
    let f = Fixture::new()?;
    f.library.execute_batch(
        "DELETE FROM shelf_items WHERE shelf_id='watch-later';
         DELETE FROM shelves WHERE id='watch-later';
         CREATE TRIGGER unexpected_seed_edit AFTER INSERT ON shelves
         BEGIN UPDATE favorites SET title='Changed by trigger'; END;",
    )?;
    let before = f.source_bytes()?;
    let failure = f.copy().expect_err("same count but different shared data");
    assert!(failure
        .to_string()
        .contains("Migration changed a shared row"));
    assert!(!f.destination.exists());
    assert_eq!(before, f.source_bytes()?);
    Ok(())
}

#[test]
fn a_new_legacy_preference_file_requires_reconciliation() -> Result<()> {
    let f = Fixture::new()?;
    f.copy()?;
    let before = f.source_bytes()?;
    let folder = f.root.0.join("files/datastore");
    fs::create_dir_all(&folder)?;
    fs::write(
        folder.join("raven_settings.preferences_pb"),
        b"needs import",
    )?;
    assert!(RavenDb::inspect_v20_rollback(&f.source, &f.destination).is_err());
    assert_eq!(before, f.source_bytes()?);
    assert!(default_access(&f.preferences)?.is_some());
    f.assert_readable()
}

#[test]
fn migration_only_allows_the_exact_system_shelf_to_be_seeded() -> Result<()> {
    for target in ["personal", "watch-later"] {
        let f = Fixture::new()?;
        f.library.execute_batch(&format!(
            "INSERT INTO shelves VALUES ('personal','Original','',0,0,NULL,7,8,0);
             DELETE FROM shelf_items WHERE shelf_id='watch-later';
             DELETE FROM shelves WHERE id='watch-later';
             CREATE TRIGGER unexpected_shelf_edit AFTER INSERT ON shelves
             BEGIN UPDATE shelves SET name='Changed by trigger' WHERE id='{target}'; END;"
        ))?;
        let before = f.source_bytes()?;
        let failure = f.copy().expect_err("unexpected shelf changes");
        assert!(failure
            .to_string()
            .contains("Migration changed a shared row"));
        assert!(!f.destination.exists());
        assert_eq!(before, f.source_bytes()?);
    }
    Ok(())
}

#[test]
fn misplaced_tables_in_the_preference_store_cannot_hide_untracked_data() -> Result<()> {
    for table in ["favorites", "raven_v2_kv", "library_search_fts"] {
        let f = Fixture::new()?;
        f.prefs
            .execute_batch(&format!("CREATE TABLE {table} (id INTEGER PRIMARY KEY)"))?;
        let before = f.source_bytes()?;
        let failure = f.copy().expect_err("unexpected preference table");
        assert!(failure
            .to_string()
            .contains("Unrecognized table in rollback source"));
        assert!(!f.destination.exists());
        assert_eq!(before, f.source_bytes()?);
    }
    Ok(())
}

#[test]
fn compare_shared_rows_by_identity_and_final_value_not_counts() -> Result<()> {
    let f = Fixture::new()?;
    for key in 1..=7 {
        f.library.execute(
            "INSERT INTO favorites VALUES ('site','COMIC',?1,'old','','',1,'')",
            [key.to_string()],
        )?;
    }
    f.copy()?;
    let other = Connection::open(&f.destination)?;
    for (conn, title, deleted, edited, added) in [
        (&f.library, "left", "3,4", "1,2,5,6", "10"),
        (&other, "right", "3,5", "1,2,4,7", "11"),
    ] {
        conn.execute_batch(&format!(
            "DELETE FROM favorites WHERE site_id='site' AND target_id IN ({deleted});
             UPDATE favorites SET title='{title}' WHERE site_id='site' AND target_id IN ({edited});
             UPDATE favorites SET title='same' WHERE site_id='site' AND target_id='1';
             INSERT INTO favorites VALUES ('site','COMIC','8','same','','',1,'');
             INSERT INTO favorites VALUES ('site','COMIC','9','{title}','','',1,'');
             INSERT INTO favorites VALUES ('site','COMIC','{added}','{title}','','',1,'');"
        ))?;
    }
    drop(other);
    let original = f.source_bytes()?;
    let copy = fs::read(&f.destination)?;
    for _ in 0..2 {
        let report = RavenDb::inspect_v20_rollback(&f.source, &f.destination)?;
        assert_eq!(
            report.shared,
            vec![RollbackComparison {
                table: "favorites".into(),
                only_v20: 2,
                only_v21: 2,
                same_result: 3,
                different_writes: 2,
                delete_vs_write: 2,
                different_baselines: 0,
            }]
        );
        assert_eq!(report.v20, report.v21);
        assert_eq!(
            (
                report.v20[0].added,
                report.v20[0].updated,
                report.v20[0].removed
            ),
            (3, 4, 2)
        );
    }
    assert_eq!(original, f.source_bytes()?);
    assert_eq!(copy, fs::read(&f.destination)?);
    Ok(())
}

#[test]
fn edits_to_a_seeded_system_shelf_need_separate_review() -> Result<()> {
    let f = Fixture::new()?;
    f.library.execute_batch(
        "DELETE FROM shelf_items WHERE shelf_id='watch-later';
         DELETE FROM shelves WHERE id='watch-later';",
    )?;
    f.copy()?;
    assert!(RavenDb::inspect_v20_rollback(&f.source, &f.destination)?
        .shared
        .is_empty());
    Connection::open(&f.destination)?
        .execute_batch("UPDATE shelves SET name='Renamed' WHERE id='watch-later'")?;
    let check = RavenDb::inspect_v20_rollback(&f.source, &f.destination)?;
    assert_eq!(
        check.shared,
        vec![RollbackComparison {
            table: "shelves".into(),
            different_baselines: 1,
            ..Default::default()
        }]
    );
    Ok(())
}

#[test]
fn a_copy_cannot_be_opened_or_inspected_through_a_second_link() -> Result<()> {
    let f = Fixture::new()?;
    f.copy()?;
    let alias = f.root.0.join("alias.db");
    let other = f.root.0.join("raven-v2.db");
    for name in [alias, other] {
        fs::hard_link(&f.destination, &name)?;
        assert!(RavenDb::open(name.to_str().ok_or("non-UTF8 alias")?).is_err());
        assert!(RavenDb::inspect_v20_rollback(&f.source, &f.destination).is_err());
        fs::remove_file(name)?;
    }
    assert!(RavenDb::inspect_v20_rollback(&f.source, &f.destination)?
        .shared
        .is_empty());
    Ok(())
}
