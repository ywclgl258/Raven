use crate::{schema, RavenDb, SettingValue};
use rusqlite::{Connection, OpenFlags};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

mod interruption;
mod rollback;
mod writer_gate;

type Result<T> = std::result::Result<T, Box<dyn std::error::Error>>;

const ROOM: &str = include_str!(
    "../../../../../core/database/schemas/com.raven.app.core.database.RavenDatabase/20.json"
);

struct TempRoot(PathBuf);

impl TempRoot {
    fn new() -> Result<Self> {
        static SEQUENCE: AtomicU64 = AtomicU64::new(0);
        let name = format!(
            "raven-v20-copy-{}-{}-{}",
            std::process::id(),
            SystemTime::now().duration_since(UNIX_EPOCH)?.as_nanos(),
            SEQUENCE.fetch_add(1, Ordering::Relaxed),
        );
        let root = std::env::temp_dir().join(name);
        fs::create_dir(&root)?;
        Ok(Self(root))
    }
}

impl Drop for TempRoot {
    fn drop(&mut self) {
        if let Err(error) = fs::remove_dir_all(&self.0) {
            eprintln!("Failed to remove temporary copy fixture: {error}");
        }
    }
}

struct Fixture {
    source: PathBuf,
    preferences: PathBuf,
    destination: PathBuf,
    library: Connection,
    prefs: Connection,
    // Drop both database handles before their directory on Windows.
    root: TempRoot,
}

fn open_wal(path: &Path) -> Result<Connection> {
    let db = Connection::open(path)?;
    db.execute_batch(
        "PRAGMA journal_mode=WAL;
         PRAGMA wal_autocheckpoint=0;
         PRAGMA foreign_keys=ON",
    )?;
    Ok(db)
}

fn create_room_schema(conn: &Connection) -> Result<()> {
    let room: serde_json::Value = serde_json::from_str(ROOM)?;
    let database = &room["database"];
    assert_eq!(database["version"], 20);
    let tx = conn.unchecked_transaction()?;
    for entity in database["entities"]
        .as_array()
        .ok_or("missing Room entities")?
    {
        let table = entity["tableName"].as_str().ok_or("missing Room table")?;
        let indices = entity["indices"].as_array().into_iter().flatten();
        for ddl in std::iter::once(entity).chain(indices) {
            let statement = ddl["createSql"].as_str().ok_or("missing Room DDL")?;
            tx.execute_batch(&statement.replace("${TABLE_NAME}", table))?;
        }
    }
    for sql in database["setupQueries"]
        .as_array()
        .ok_or("missing Room identity")?
    {
        tx.execute_batch(sql.as_str().ok_or("missing Room setup query")?)?;
    }
    schema::install_fts_triggers(&tx)?;
    schema::seed_watch_later(&tx, 1)?;
    tx.execute_batch("PRAGMA user_version=20")?;
    tx.commit()?;
    Ok(())
}

impl Fixture {
    fn new() -> Result<Self> {
        let root = TempRoot::new()?;
        let dir = root.0.join("databases");
        fs::create_dir(&dir)?;
        let source = dir.join("raven.db");
        let preferences = dir.join("raven_preferences.db");
        let destination = dir.join("raven-v2.db");
        let library = open_wal(&source)?;
        create_room_schema(&library)?;
        let prefs = open_wal(&preferences)?;
        prefs.execute_batch(
            "CREATE TABLE preference_values (
                scope TEXT NOT NULL, key TEXT NOT NULL, type TEXT NOT NULL, value TEXT NOT NULL,
                updated_at INTEGER NOT NULL, PRIMARY KEY(scope,key)
             )",
        )?;
        // The base files contain only schema. All representative rows require WAL-aware reads.
        library.execute_batch("PRAGMA wal_checkpoint(TRUNCATE)")?;
        prefs.execute_batch("PRAGMA wal_checkpoint(TRUNCATE)")?;
        library.execute_batch(
            "BEGIN;
             INSERT INTO favorites VALUES ('hitomi','COMIC','42','HiddenVolume','','',7,'');
             INSERT INTO favorites VALUES ('hanime1','VIDEO','101','PublicVolume','','',8,'');
             INSERT INTO watch_progress VALUES ('hanime1','101','','RecordedClip','',321,45000,8,0,'720p');
             INSERT INTO reading_progress VALUES
                 ('copynovel','book:1','','OpeningChapter','','NOVEL',3,12,17,9,0,'book','Novel','');
             INSERT INTO shelf_items
                 (shelf_id,site_id,media_id,url,kind,title,cover_url,position,added_at,completed)
                 VALUES ('watch-later','hanime1','101','','VIDEO','SavedClip','',0,8,0);
             COMMIT;",
        )?;
        prefs.execute_batch(
            r#"INSERT INTO preference_values VALUES
                ('global','prefs_import_state','string',lower(hex(zeroblob(32))),1),
                ('global','hidden_site_ids','stringset','["hitomi"]',2),
                ('global','incognito_mode','boolean','false',3),
                ('global','incognito_site_ids','stringset','["hanime1"]',4),
                ('global','theme_mode','string','DARK',5)"#,
        )?;
        Ok(Self {
            source,
            preferences,
            destination,
            library,
            prefs,
            root,
        })
    }

    fn copy(&self) -> std::result::Result<(), raven_model::CoreError> {
        RavenDb::prepare_v20_copy(&self.source, &self.destination)
    }

    fn source_bytes(&self) -> Result<[Vec<u8>; 4]> {
        let files = [
            fs::read(&self.source)?,
            fs::read(self.source.with_extension("db-wal"))?,
            fs::read(&self.preferences)?,
            fs::read(self.preferences.with_extension("db-wal"))?,
        ];
        assert!(files.iter().all(|file| !file.is_empty()));
        Ok(files)
    }

    fn assert_readable(&self) -> Result<()> {
        let db = RavenDb::open(self.destination.to_str().ok_or("non-UTF8 path")?)?;
        assert_eq!(db.status()?.user_version, 21);
        assert!(db.is_datastore_v1_migrated()?);
        assert_eq!(
            db.setting_get("ui.theme_mode")?,
            Some(SettingValue::String("DARK".into()))
        );
        assert!(db.is_incognito("hanime1")?);
        assert!(!db.is_incognito("copynovel")?);
        let visible = db.list_favorites(None, None)?;
        assert_eq!(visible.len(), 1);
        assert_eq!(visible[0].target_id, "101");
        assert!(db.search_library("HiddenVolume", 10)?.is_empty());
        assert_eq!(db.search_library("PublicVolume", 10)?.len(), 1);
        assert_eq!(db.list_shelf_items("watch-later")?[0].media_id, "101");
        let read = db.list_reading_progress(None, 10)?;
        assert_eq!(read[0].series_id.as_deref(), Some("book"));
        assert_eq!((read[0].current_page, read[0].scroll_offset_px), (3, 17));
        let mut watched = db.list_watch_progress(None, 10)?.remove(0);
        assert_eq!(watched.position_ms, 321);
        watched.position_ms = 2000;
        assert!(!db.upsert_watch_progress(&watched, false)?);

        let source = Connection::open_with_flags(&self.source, OpenFlags::SQLITE_OPEN_READ_ONLY)?;
        let original: (i32, i32, i32) = source.query_row(
            "SELECT (SELECT user_version FROM pragma_user_version),
                    (SELECT count(*) FROM favorites),
                    (SELECT count(*) FROM sqlite_master WHERE name='app_settings')",
            [],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
        )?;
        assert_eq!(original, (20, 2, 0));
        Ok(())
    }

    fn assert_rejected(&self) -> Result<()> {
        let before = self.source_bytes()?;
        assert!(self.copy().is_err());
        assert_eq!(self.source_bytes()?, before);
        assert!(!self.destination.try_exists()?);
        Ok(())
    }
}

#[test]
fn legacy_site_sets_keep_privacy_after_case_normalization() -> Result<()> {
    let f = Fixture::new()?;
    f.prefs.execute_batch(
        r#"
        UPDATE preference_values SET value='[" HiToMi ","HITOMI"]' WHERE key='hidden_site_ids';
        UPDATE preference_values SET value='[" HanIme1 ","HANIME1"]' WHERE key='incognito_site_ids';
    "#,
    )?;
    f.copy()?;
    f.assert_readable()?;
    let db = RavenDb::open(f.destination.to_str().expect("UTF8"))?;
    assert_eq!(
        db.setting_get("privacy.hidden_site_ids")?,
        Some(SettingValue::String(r#"["hitomi"]"#.into()))
    );
    assert_eq!(
        db.setting_get("privacy.site_incognito_ids")?,
        Some(SettingValue::String(r#"["hanime1"]"#.into()))
    );
    Ok(())
}

#[test]
fn copy_reads_both_wals_and_never_writes_back_to_the_v20_pair() -> Result<()> {
    let f = Fixture::new()?;
    let before = f.source_bytes()?;
    assert!(RavenDb::open(f.source.to_str().ok_or("non-UTF8 path")?).is_err());
    f.copy()?;
    f.assert_readable()?;
    let name = f.destination.to_str().ok_or("non-UTF8 path")?;
    {
        let copy = RavenDb::open(name)?;
        copy.set_hidden_sites(Vec::new())?;
        assert_eq!(copy.search_library("HiddenVolume", 10)?.len(), 1);
        copy.kv_put("new-session", "keep")?;
    }
    assert!(f.copy().is_err());
    let reopened = RavenDb::open(name)?;
    assert_eq!(reopened.kv_get("new-session")?.as_deref(), Some("keep"));
    assert_eq!(reopened.list_favorites(None, None)?.len(), 2);
    assert_eq!(f.source_bytes()?, before);
    Ok(())
}

#[test]
fn missing_trigger_is_repaired_while_the_original_remains_unchanged() -> Result<()> {
    let f = Fixture::new()?;
    f.library.execute_batch(
        "DROP TRIGGER library_search_sync_favorites_update;
         UPDATE favorites SET title='RecoveredWord' WHERE target_id='101'",
    )?;
    let before = f.source_bytes()?;
    f.copy()?;
    let db = RavenDb::open(f.destination.to_str().ok_or("non-UTF8 path")?)?;
    assert_eq!(db.search_library("RecoveredWord", 10)?.len(), 1);
    assert!(db.search_library("PublicVolume", 10)?.is_empty());
    assert_eq!(f.source_bytes()?, before);
    Ok(())
}

#[test]
fn missing_search_table_is_rebuilt_only_in_the_copy() -> Result<()> {
    let f = Fixture::new()?;
    f.library.execute_batch("DROP TABLE library_search_fts")?;
    let before = f.source_bytes()?;
    f.copy()?;
    f.assert_readable()?;
    assert_eq!(f.source_bytes()?, before);
    assert!(!f
        .library
        .prepare("SELECT 1 FROM sqlite_master WHERE name='library_search_fts'")?
        .exists([])?);
    Ok(())
}

#[test]
fn uncommitted_writes_in_either_source_remain_private_to_the_writer() -> Result<()> {
    let f = Fixture::new()?;
    f.library.execute_batch(
        "BEGIN IMMEDIATE;
         UPDATE favorites SET title='NotCommitted' WHERE target_id='101'",
    )?;
    f.prefs.execute_batch(
        "BEGIN IMMEDIATE;
         UPDATE preference_values SET value='[]' WHERE key='hidden_site_ids'",
    )?;
    let before = f.source_bytes()?;
    f.copy()?;
    f.assert_readable()?;
    assert_eq!(f.source_bytes()?, before);
    f.library.execute_batch("ROLLBACK")?;
    f.prefs.execute_batch("ROLLBACK")?;
    Ok(())
}

#[test]
fn rejects_untrusted_incomplete_or_restoring_libraries() -> Result<()> {
    for sql in [
        "PRAGMA user_version=19",
        "PRAGMA user_version=21",
        "UPDATE room_master_table SET identity_hash='wrong' WHERE id=42",
        "DROP TABLE page_bookmarks",
        "ALTER TABLE reader_preferences RENAME COLUMN tap_zone_actions TO unknown_field",
        "CREATE TABLE app_settings (key TEXT PRIMARY KEY, value TEXT)",
        "CREATE TABLE raven_v2_kv (key TEXT PRIMARY KEY, value TEXT)",
        "INSERT INTO backup_restore_journal VALUES(1,'pending',1,'{}','{}')",
    ] {
        let f = Fixture::new()?;
        f.library.execute_batch(sql)?;
        f.assert_rejected()?;
    }
    Ok(())
}

#[test]
fn missing_preference_database_is_not_created_or_treated_as_empty() -> Result<()> {
    let f = Fixture::new()?;
    drop(f.prefs);
    fs::remove_file(&f.preferences)?;
    assert!(RavenDb::prepare_v20_copy(&f.source, &f.destination).is_err());
    assert!(!f.preferences.try_exists()?);
    assert!(!f.destination.try_exists()?);
    Ok(())
}

#[test]
fn fresh_install_requires_no_protobuf_marker_if_there_is_no_legacy_file() -> Result<()> {
    let f = Fixture::new()?;
    f.prefs.execute(
        "DELETE FROM preference_values WHERE key='prefs_import_state'",
        [],
    )?;
    let before = f.source_bytes()?;
    f.copy()?;
    f.assert_readable()?;
    assert_eq!(f.source_bytes()?, before);
    Ok(())
}

#[test]
fn privacy_import_must_succeed_before_publishing_the_copy() -> Result<()> {
    for sql in [
        "UPDATE preference_values SET value='not-json' WHERE key='hidden_site_ids'",
        "UPDATE preference_values SET type='string' WHERE key='incognito_mode'",
        "UPDATE preference_values SET value='invalid' WHERE key='prefs_import_state'",
        "DELETE FROM preference_values WHERE key='prefs_import_state'",
    ] {
        let f = Fixture::new()?;
        let data = f.root.0.join("files/datastore");
        fs::create_dir_all(&data)?;
        let pb = data.join("raven_settings.preferences_pb");
        fs::write(&pb, b"legacy")?;
        let digest = super::legacy_digest(f.source.parent().expect("database directory"))?
            .expect("found pb");
        f.prefs.execute(
            "UPDATE preference_values SET value=?1 WHERE key='prefs_import_state'",
            [&digest],
        )?;
        f.prefs.execute_batch(sql)?;
        f.assert_rejected()?;
        assert_eq!(fs::read(pb)?, b"legacy");
    }
    Ok(())
}

#[test]
fn destination_and_orphaned_sidecars_are_never_replaced_or_deleted() -> Result<()> {
    for ext in ["db", "db-wal", "db-journal", "db-shm"] {
        let f = Fixture::new()?;
        let occupied = f.destination.with_extension(ext);
        fs::write(&occupied, b"keep existing data")?;
        let before = f.source_bytes()?;
        assert!(f.copy().is_err());
        assert_eq!(fs::read(&occupied)?, b"keep existing data");
        assert_eq!(f.source_bytes()?, before);
        assert_eq!(f.destination.try_exists()?, ext == "db");
    }
    Ok(())
}

#[test]
fn repeated_attempts_never_claim_preexisting_staging_files() -> Result<()> {
    for suffix in ["", "-journal", "-wal", "-shm"] {
        let f = Fixture::new()?;
        let occupied = f
            .destination
            .with_file_name(format!(".raven-v21.preparing{suffix}"));
        fs::write(&occupied, b"unrelated file")?;
        for _ in 0..2 {
            f.assert_rejected()?;
            assert_eq!(fs::read(&occupied)?, b"unrelated file");
        }
    }
    Ok(())
}

#[test]
fn renamed_v20_library_is_protected_even_when_its_name_is_not_reserved() -> Result<()> {
    let f = Fixture::new()?;
    // The checkpointed base file contains the full v20 schema and Room identity.
    let alias = f.source.with_file_name("other.db");
    fs::copy(&f.source, &alias)?;
    let before = fs::read(&alias)?;
    assert!(RavenDb::open(alias.to_str().ok_or("non-UTF8 path")?).is_err());
    assert_eq!(before, fs::read(&alias)?);
    Ok(())
}

#[cfg(windows)]
#[test]
fn windows_case_aliases_cannot_migrate_either_android_source_in_place() -> Result<()> {
    let f = Fixture::new()?;
    let before = f.source_bytes()?;
    for file in ["RAVEN.DB", "RAVEN_PREFERENCES.DB"] {
        let alias = f.source.with_file_name(file);
        if alias.try_exists()? {
            assert!(RavenDb::open(alias.to_str().ok_or("non-UTF8 path")?).is_err());
        }
    }
    assert_eq!(f.source_bytes()?, before);
    Ok(())
}

#[test]
fn default_android_paths_cannot_be_created_by_the_v21_engine() -> Result<()> {
    let root = TempRoot::new()?;
    let db = root.0.join("databases");
    for name in [
        "raven.db",
        "RAVEN.DB",
        "raven_preferences.db",
        "raven.db-wal",
        "raven.db.cutover-snapshot",
        "raven.db.cutover-journal",
        "raven_preferences.db-shm",
        ".raven-v21.prepare.lock",
    ] {
        let path = db.join(name);
        assert!(
            RavenDb::open(path.to_str().expect("UTF8")).is_err(),
            "{name}"
        );
        assert!(!path.try_exists()?);
    }
    assert!(RavenDb::open(&format!("file:{}/raven.db?mode=rwc", db.display())).is_err());
    assert!(!db.try_exists()?);
    fs::create_dir_all(&db)?;
    let path = db.join("raven.db");
    fs::write(&path, [])?;
    fs::write(db.join("raven.db-wal"), b"pending")?;
    assert!(RavenDb::open(path.to_str().expect("UTF8")).is_err());
    assert_eq!(fs::metadata(&path)?.len(), 0);
    assert_eq!(fs::read(db.join("raven.db-wal"))?, b"pending");
    // A clean Windows installation still owns this plain filename outside Android's directory.
    let _db = RavenDb::open(root.0.join("raven.db").to_str().expect("UTF8"))?;
    Ok(())
}

#[test]
fn pending_default_cutover_cannot_be_used_for_v21() -> Result<()> {
    let f = Fixture::new()?;
    let marker = f.source.with_file_name("raven.db.cutover-journal");
    for stage in ["PREPARED", "SEALED", "VERIFIED", "SWITCHING", "unknown"] {
        fs::write(&marker, stage)?;
        f.assert_rejected()?;
    }
    fs::write(&marker, "SWITCHED")?;
    for file in [
        "raven.db.cutover-journal.tmp",
        "raven.db.cutover-snapshot",
        "raven.db.cutover-snapshot-wal",
    ] {
        let path = f.source.with_file_name(file);
        fs::write(&path, b"pending")?;
        f.assert_rejected()?;
        assert_eq!(fs::read(&path)?, b"pending");
        fs::remove_file(path)?;
    }
    f.copy()?;
    f.assert_readable()?;
    Ok(())
}

#[test]
fn a_commit_during_the_snapshot_invalidates_the_source() -> Result<()> {
    let f = Fixture::new()?;
    let source = super::Source::begin(&f.preferences)?;
    source
        .db
        .query_row("SELECT count(*) FROM preference_values", [], |_| Ok(()))?;
    f.prefs.execute(
        "INSERT INTO preference_values VALUES('global','reduce_motion','boolean','true',99)",
        [],
    )?;
    source.db.execute_batch("ROLLBACK")?;
    assert!(source.verify(&f.preferences).is_err());
    Ok(())
}

#[test]
fn replacement_is_blocked_or_detected_while_copying() -> Result<()> {
    let root = TempRoot::new()?;
    let path = root.0.join("raven.db");
    Connection::open(&path)?.execute_batch("CREATE TABLE original (id INTEGER)")?;
    let source = super::Source::begin(&path)?;
    let moved = fs::rename(&path, root.0.join("backup.db"));
    #[cfg(windows)]
    {
        assert!(moved.is_err());
        source.verify(&path)?;
    }
    #[cfg(unix)]
    {
        moved?;
        Connection::open(&path)?.execute_batch("CREATE TABLE replacement (id INTEGER)")?;
        assert!(source.verify(&path).is_err());
    }
    Ok(())
}

#[test]
fn foreign_v21_tables_cannot_bypass_the_import_allowlist() -> Result<()> {
    for ddl in ["CREATE TABLE APP_SETTINGS (key TEXT PRIMARY KEY NOT NULL,value_type TEXT NOT NULL,value_text TEXT NOT NULL,updated_at INTEGER NOT NULL)", "CREATE TABLE RAVEN_V2_FOREIGN (id INTEGER)"] {
        let f = Fixture::new()?;
        f.library.execute_batch(ddl)?;
        f.assert_rejected()?;
    }
    Ok(())
}

#[test]
fn filtered_or_non_unique_preference_sources_are_not_authoritative() -> Result<()> {
    for ddl in [
        "CREATE VIEW preference_values AS SELECT * FROM old_values WHERE key != 'hidden_site_ids'",
        "CREATE TABLE preference_values AS SELECT * FROM old_values",
    ] {
        let f = Fixture::new()?;
        f.prefs
            .execute_batch("ALTER TABLE preference_values RENAME TO old_values")?;
        f.prefs.execute_batch(ddl)?;
        f.assert_rejected()?;
    }
    Ok(())
}

#[cfg(unix)]
#[test]
fn system_directory_aliases_work_but_symlinked_files_are_rejected() -> Result<()> {
    use std::os::unix::fs::symlink;
    let f = Fixture::new()?;
    let dir = f.source.parent().expect("library parent");
    let outer = TempRoot::new()?;
    let alias = outer.0.join("user");
    symlink(dir, &alias)?;
    RavenDb::prepare_v20_copy(&alias.join("raven.db"), &alias.join("raven-v2.db"))?;
    f.assert_readable()?;
    let f = Fixture::new()?;
    let other = outer.0.join("library");
    fs::create_dir(&other)?;
    symlink(&f.source, other.join("raven.db"))?;
    symlink(&f.preferences, other.join("raven_preferences.db"))?;
    assert!(
        RavenDb::prepare_v20_copy(&other.join("raven.db"), &other.join("raven-v2.db")).is_err()
    );
    assert!(!other.join("raven-v2.db").try_exists()?);
    Ok(())
}

#[test]
fn publication_never_clobbers_a_target_created_after_preflight() -> Result<()> {
    let root = TempRoot::new()?;
    let staged = root.0.join(super::PENDING);
    let target = root.0.join(super::OUTPUT);
    fs::write(&staged, b"prepared")?;
    super::require_vacant(&root.0)?;
    fs::write(&target, b"keep")?;
    assert_eq!(
        super::publish(&staged, &target)
            .expect_err("occupied")
            .kind(),
        std::io::ErrorKind::AlreadyExists
    );
    assert_eq!(fs::read(&target)?, b"keep");
    assert_eq!(fs::read(&staged)?, b"prepared");
    Ok(())
}
