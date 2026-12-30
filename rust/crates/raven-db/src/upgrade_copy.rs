//! Create an isolated, fully verified v21 copy. The Android v20 pair stays authoritative.
use crate::{
    legacy_preferences, now_epoch_ms, schema, PrivacySettings, RavenDb,
    KEY_MIGRATED_FROM_DATASTORE_V1,
};
use raven_model::CoreError;
use rusqlite::{
    backup::{Backup, StepResult},
    Connection, OpenFlags,
};
use std::{
    fs::{self, File, OpenOptions},
    io::{ErrorKind, Read, Write},
    path::{Path, PathBuf},
};

#[cfg(any(target_os = "android", test))]
mod legacy_publish;

mod rollback;
pub use rollback::{RollbackChange, RollbackComparison, RollbackInspection};
mod space;

const LIBRARY: &str = "raven.db";
const PREFERENCES: &str = "raven_preferences.db";
const OUTPUT: &str = "raven-v2.db";
const MARKER: &[u8] = b"Raven v21 copy in progress";
const LOCK: &str = ".raven-v21.prepare.lock";
const PENDING: &str = ".raven-v21.preparing";
const SIDECARS: [&str; 4] = ["-journal", "-shm", "-wal", ""];
const IDENTITY: &str = env!("RAVEN_ROOM_V20_IDENTITY");
const TABLES: &[(&str, &[&str])] = include!(concat!(env!("OUT_DIR"), "/room_v20.rs"));
type Result<T> = std::result::Result<T, Box<dyn std::error::Error>>;

fn regular_file(path: &Path) -> Result<bool> {
    match fs::symlink_metadata(path) {
        Ok(m) if m.is_file() => Ok(true),
        Ok(_) => Err("Unexpected file type in database copy".into()),
        Err(e) if e.kind() == ErrorKind::NotFound => Ok(false),
        Err(e) => Err(e.into()),
    }
}

fn read_only(path: &Path) -> Result<Connection> {
    if !regular_file(path)? || fs::metadata(path)?.len() == 0 {
        return Err("Missing or empty source database".into());
    }
    let conn = Connection::open_with_flags(
        path,
        OpenFlags::SQLITE_OPEN_READ_ONLY | OpenFlags::SQLITE_OPEN_NOFOLLOW,
    )?;
    conn.set_db_config(
        rusqlite::config::DbConfig::SQLITE_DBCONFIG_NO_CKPT_ON_CLOSE,
        true,
    )?;
    conn.execute_batch("PRAGMA query_only = ON;")?;
    Ok(conn)
}

pub(super) fn check_name(path: &Path) -> std::result::Result<(), CoreError> {
    // The bridge accepts filesystem paths. SQLite URI options could alias
    // reserved paths or select a different open mode.
    if path.to_str().is_some_and(|s| s.starts_with("file:")) {
        return Err(CoreError::Database("Expected database file path".into()));
    }
    if let Some(name) = path.file_name().and_then(|name| name.to_str()) {
        let name = name.to_ascii_lowercase();
        let android = cfg!(target_os = "android")
            || path
                .parent()
                .and_then(Path::file_name)
                .is_some_and(|dir| dir.eq_ignore_ascii_case("databases"));
        if (android && name == LIBRARY)
            || [
                PREFERENCES,
                PENDING,
                LOCK,
                raven_library::upgrade_gate::WRITERS,
            ]
            .contains(&name.as_str())
            || [LIBRARY, PREFERENCES, PENDING, OUTPUT].iter().any(|base| {
                name.strip_prefix(base)
                    .is_some_and(|suffix| suffix.starts_with('-'))
            })
            || name.starts_with("raven.db.cutover-")
        {
            return Err(CoreError::Database("Reserved Android database path".into()));
        }
    }
    Ok(())
}

// Check before changing journal mode. A renamed Android library or preferences
// file must not become a v21 database just because it was opened by the new engine.
pub(super) fn protect_source(db: &Connection, path: &Path) -> std::result::Result<(), CoreError> {
    let version: i32 = db
        .query_row("PRAGMA user_version", [], |r| r.get(0))
        .map_err(database_error)?;
    if version == schema::SCHEMA_VERSION_V21
        && db
            .prepare("SELECT 1 FROM sqlite_master WHERE name='raven_v2_rollback_meta'")
            .and_then(|mut stmt| stmt.exists([]))
            .map_err(database_error)?
    {
        rollback::check_copy_path(path).map_err(database_error)?;
    }
    let named_library = path
        .file_name()
        .is_some_and(|name| name.eq_ignore_ascii_case(LIBRARY));
    if version <= schema::SCHEMA_VERSION_V20 && ((version == schema::SCHEMA_VERSION_V20 && named_library)
        || db.prepare("SELECT 1 FROM sqlite_master WHERE lower(name) IN ('room_master_table','preference_values')")
            .and_then(|mut stmt| stmt.exists([])).map_err(database_error)?)
    {
        return Err(CoreError::Database("Use an independent v21 copy of the Android library".into()));
    }
    Ok(())
}

fn database_error(error: impl std::fmt::Display) -> CoreError {
    CoreError::Database(format!("Cannot prepare v21 database: {error}"))
}

fn require_vacant(dir: &Path) -> Result<()> {
    for suffix in SIDECARS {
        if regular_file(&dir.join(format!("{OUTPUT}{suffix}")))? {
            return Err("Destination database or sidecars already exist".into());
        }
    }
    Ok(())
}

fn open_lock(path: &Path) -> Result<File> {
    regular_file(path)?;
    Ok(OpenOptions::new()
        .create(true)
        .truncate(false)
        .read(true)
        .write(true)
        .open(path)?)
}

// Keep the shared lock through connection shutdown, even when the target
// was initially absent. Preparing or inspecting a copy requires exclusive access.
pub(super) fn opening_lease(path: &Path) -> std::result::Result<Option<File>, CoreError> {
    if !path
        .file_name()
        .is_some_and(|name| name.eq_ignore_ascii_case(OUTPUT))
    {
        return Ok(None);
    }
    let lease = open_lock(&path.with_file_name(LOCK)).map_err(database_error)?;
    lease.try_lock_shared().map_err(database_error)?;
    if lease.metadata().map_err(database_error)?.len() != 0
        || (regular_file(path).map_err(database_error)?
            && fs::metadata(path).map_err(database_error)?.len() == 0)
    {
        return Err(CoreError::Database(
            "Finish database copy recovery before opening".into(),
        ));
    }
    Ok(Some(lease))
}

struct Preparation {
    lock: File,
    path: PathBuf,
}

impl Preparation {
    fn acquire(dir: &Path) -> Result<Self> {
        let mut lock = open_lock(&dir.join(LOCK))?;
        lock.try_lock()?;
        let mut marker = Vec::new();
        (&mut lock)
            .take(MARKER.len() as u64 + 17)
            .read_to_end(&mut marker)?;
        let pending = Self {
            lock,
            path: dir.join(PENDING),
        };
        if marker == MARKER || (marker.len() == MARKER.len() + 16 && marker.starts_with(MARKER)) {
            pending.discard()?;
        } else if !marker.is_empty() || pending.files()?.iter().any(|(_, present)| *present) {
            return Err("Unrecognized files at staging path".into());
        }
        require_vacant(dir)?;
        let mut pending = pending;
        use std::io::Seek;
        pending.lock.rewind()?;
        pending.lock.write_all(MARKER)?;
        pending.lock.sync_all()?;
        File::create_new(&pending.path)?;
        Ok(pending)
    }

    fn files(&self) -> Result<Vec<(PathBuf, bool)>> {
        SIDECARS
            .iter()
            .map(|suffix| {
                let path = self.path.with_file_name(format!("{PENDING}{suffix}"));
                let present = regular_file(&path)?;
                Ok((path, present))
            })
            .collect()
    }

    fn discard(&self) -> Result<()> {
        #[cfg(any(target_os = "android", test))]
        legacy_publish::discard_partial(self)?;
        for (file, present) in self.files()? {
            if present {
                fs::remove_file(file)?;
            }
        }
        self.lock.set_len(0)?;
        self.lock.sync_all()?;
        Ok(())
    }
}

fn legacy_digest(dir: &Path) -> Result<Option<String>> {
    use sha2::{Digest, Sha256};
    let pb = if dir.file_name().is_some_and(|name| name == "databases") {
        dir.parent()
            .ok_or("Missing app directory")?
            .join("files/datastore/raven_settings.preferences_pb")
    } else {
        dir.join("datastore/raven_settings.preferences_pb")
    };
    if !regular_file(&pb)? {
        return Ok(None);
    }
    let mut hash = Sha256::new();
    std::io::copy(&mut File::open(pb)?, &mut hash)?;
    Ok(Some(format!("{:x}", hash.finalize())))
}

fn data_version(db: &Connection) -> rusqlite::Result<i64> {
    db.query_row("PRAGMA data_version", [], |row| row.get(0))
}

fn check_cutover(dir: &Path) -> Result<()> {
    let marker = dir.join("raven.db.cutover-journal");
    if regular_file(&marker)? {
        let mut status = String::new();
        File::open(marker)?.take(65).read_to_string(&mut status)?;
        if status.len() > 64 || status.trim() != "SWITCHED" {
            return Err("Pending Android database cutover".into());
        }
    }
    if regular_file(&dir.join("raven.db.cutover-journal.tmp"))? {
        return Err("Pending cutover journal".into());
    }
    for suffix in SIDECARS {
        if regular_file(&dir.join(format!("raven.db.cutover-snapshot{suffix}")))? {
            return Err("Pending cutover snapshot".into());
        }
    }
    Ok(())
}

// data_version observes commits on one SQLite file. Also guard against the
// default updater replacing that file under an active read transaction.
struct Source {
    db: Connection,
    version: i64,
    #[cfg(windows)]
    _lease: File,
    #[cfg(unix)]
    identity: (u64, u64),
}

#[cfg(unix)]
fn identity(path: &Path) -> Result<(u64, u64)> {
    use std::os::unix::fs::MetadataExt;
    let meta = fs::symlink_metadata(path)?;
    Ok((meta.dev(), meta.ino()))
}

impl Source {
    fn begin(path: &Path) -> Result<Self> {
        #[cfg(windows)]
        let _lease = {
            use std::os::windows::fs::OpenOptionsExt;
            OpenOptions::new().read(true).share_mode(3).open(path)?
        };
        #[cfg(unix)]
        let identity = identity(path)?;
        let db = read_only(path)?;
        let version = data_version(&db)?;
        db.execute_batch("BEGIN")?;
        Ok(Self {
            db,
            version,
            #[cfg(windows)]
            _lease,
            #[cfg(unix)]
            identity,
        })
    }

    fn verify(&self, path: &Path) -> Result<()> {
        #[cfg(unix)]
        if self.identity != identity(path)? {
            return Err("Source replaced during database copy".into());
        }
        if !regular_file(path)? || self.version != data_version(&self.db)? {
            return Err("Source changed during database copy".into());
        }
        Ok(())
    }
}

fn check_identity(db: &Connection, expected: i32) -> Result<()> {
    let version: i32 = db.query_row("PRAGMA user_version", [], |row| row.get(0))?;
    let identity: String = db.query_row(
        "SELECT identity_hash FROM room_master_table WHERE id = 42",
        [],
        |row| row.get(0),
    )?;
    if version != expected || identity != IDENTITY {
        return Err("Unexpected Room schema version or identity".into());
    }
    Ok(())
}

fn counts(db: &Connection) -> Result<Vec<i64>> {
    let mut rows = Vec::new();
    for &(table, columns) in TABLES {
        if table == "library_search_fts" {
            continue;
        }
        if !db
            .prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?1")?
            .exists([table])?
        {
            return Err(format!("Missing v20 table {table}").into());
        }
        let shape = db.prepare(&format!("SELECT * FROM `{table}` LIMIT 0"))?;
        if columns.iter().any(|name| shape.column_index(name).is_err()) {
            return Err(format!("Missing v20 columns in {table}").into());
        }
        let sql = format!("SELECT count(*) FROM {table}");
        let n: i64 = db.query_row(&sql, [], |r| r.get(0))?;
        if table == "backup_restore_journal" && n != 0 {
            return Err("Finish the outstanding backup restore before copying".into());
        }
        // Startup can seed a missing system shelf, but cannot drop any user shelves.
        rows.push(
            if table == "shelves"
                && !db
                    .prepare("SELECT 1 FROM shelves WHERE id=?1")?
                    .exists([schema::WATCH_LATER_ID])?
            {
                n + 1
            } else {
                n
            },
        );
    }
    Ok(rows)
}

fn validate(db: &Connection) -> Result<()> {
    let integrity: String = db.query_row("PRAGMA integrity_check", [], |r| r.get(0))?;
    if integrity != "ok" || db.prepare("PRAGMA foreign_key_check")?.exists([])? {
        return Err("Database integrity check failed".into());
    }
    Ok(())
}

fn check_preferences(prefs: &Connection) -> Result<()> {
    if !prefs
        .prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name='preference_values'")?
        .exists([])?
    {
        return Err("Expected an Android settings table".into());
    }
    let mut schema = prefs.prepare("PRAGMA table_xinfo('preference_values')")?;
    let mut rows = schema.query([])?;
    for (name, kind, primary) in [
        ("scope", "TEXT", 1),
        ("key", "TEXT", 2),
        ("type", "TEXT", 0),
        ("value", "TEXT", 0),
        ("updated_at", "INTEGER", 0),
    ] {
        let row = rows.next()?.ok_or("Missing Android settings column")?;
        if row.get::<_, String>(1)? != name
            || !row.get::<_, String>(2)?.eq_ignore_ascii_case(kind)
            || row.get::<_, i32>(3)? != 1
            || row.get::<_, i32>(5)? != primary
            || row.get::<_, i32>(6)? != 0
        {
            return Err("Unexpected Android settings column".into());
        }
    }
    if rows.next()?.is_some() {
        return Err("Unrecognized Android settings schema".into());
    }
    Ok(())
}

fn backup_into(library: &Connection, copy: &mut Connection) -> Result<()> {
    // sqlite3_backup includes committed WAL frames and never checkpoints the source.
    {
        let backup = Backup::new(library, copy)?;
        loop {
            match backup.step(256)? {
                StepResult::Done => break,
                StepResult::More => continue,
                _ => return Err("Source busy during database copy".into()),
            }
        }
    }
    Ok(())
}

fn stage_copy(
    library: &Connection,
    prefs: &Connection,
    path: &Path,
    legacy_pb: bool,
) -> Result<()> {
    check_identity(library, schema::SCHEMA_VERSION_V20)?;
    if library.prepare("SELECT 1 FROM sqlite_master WHERE lower(name) IN ('app_settings','preference_values') OR lower(name) GLOB 'raven_v2_*'")?.exists([])? {
        return Err("Unexpected settings or v21 tables in v20 source".into());
    }
    validate(prefs)?;
    let expected = counts(library)?;
    let mut copy = Connection::open_with_flags(
        path,
        OpenFlags::SQLITE_OPEN_READ_WRITE | OpenFlags::SQLITE_OPEN_NOFOLLOW,
    )?;
    backup_into(library, &mut copy)?;
    copy.execute_batch(
        "PRAGMA journal_mode=DELETE; PRAGMA synchronous=FULL; PRAGMA foreign_keys=ON;",
    )?;
    let now = now_epoch_ms();
    schema::migrate_schema(&mut copy, now)?;
    let tx = copy.transaction()?;
    legacy_preferences::import(prefs, &tx, now, legacy_pb)?;
    tx.execute(
        "INSERT INTO library_search_fts(library_search_fts) VALUES('integrity-check')",
        [],
    )?;
    rollback::record(
        path.parent().ok_or("Missing copy parent")?,
        library,
        prefs,
        &tx,
        now,
    )?;
    tx.commit()?;
    copy.close().map_err(|(_, e)| e)?;

    let reopened = read_only(path)?;
    validate(&reopened)?;
    check_identity(&reopened, schema::SCHEMA_VERSION_V21)?;
    if counts(&reopened)? != expected || !reopened.prepare(
        "SELECT 1 FROM app_settings WHERE key=?1 AND value_type='bool' AND value_text='true'",
    )?.exists([KEY_MIGRATED_FROM_DATASTORE_V1])? {
        return Err("Incomplete v21 snapshot".into());
    }
    PrivacySettings::load(&reopened)?;
    Ok(())
}

fn validate_paths<'a>(source: &'a Path, destination: &Path) -> Result<&'a Path> {
    let dir = source.parent().ok_or("Missing database directory")?;
    if !source.is_absolute() || source != dir.join(LIBRARY) || destination != dir.join(OUTPUT) {
        return Err("Expected adjacent raven.db and raven-v2.db".into());
    }
    Ok(dir)
}

fn prepare(source: &Path, destination: &Path) -> Result<()> {
    let dir = validate_paths(source, destination)?;
    // Android's /data/user/0 can be a system alias for /data/data. SQLite
    // NOFOLLOW rejects aliases anywhere in the path. Resolve only the parent
    // and keep NOFOLLOW on both source files and the staging file.
    #[cfg(unix)]
    let canonical = fs::canonicalize(dir).map_err(|e| format!("Resolve library directory: {e}"))?;
    #[cfg(unix)]
    let dir = canonical.as_path();
    let pending = Preparation::acquire(dir).map_err(|e| format!("Acquire staging file: {e}"))?;
    let result = copy_and_publish(&dir.join(LIBRARY), &dir.join(OUTPUT), dir, &pending);
    pending
        .discard()
        .map_err(|e| format!("Clear staging file: {e}"))?;
    result
}

fn copy_and_publish(
    source: &Path,
    destination: &Path,
    dir: &Path,
    pending: &Preparation,
) -> Result<()> {
    check_cutover(dir)?;
    let library = Source::begin(source).map_err(|e| format!("Open library snapshot: {e}"))?;
    let preferences = dir.join(PREFERENCES);
    let prefs = Source::begin(&preferences).map_err(|e| format!("Open settings snapshot: {e}"))?;
    check_preferences(&prefs.db)?;
    let digest = legacy_digest(dir).map_err(|e| format!("Read old preference digest: {e}"))?;
    if let Some(expected) = &digest {
        let actual: String = prefs.db.query_row(
            "SELECT value FROM preference_values WHERE scope='global' AND key='prefs_import_state' AND type='string'",
            [], |row| row.get(0),
        )?;
        if &actual != expected {
            return Err("Pending Android DataStore import".into());
        }
    }
    // Only confirmed fresh installations may omit the old import marker.
    let require_marker = digest.is_some() || dir.file_name().is_none_or(|name| name != "databases");
    // The online backup writes all logical pages, including committed WAL
    // frames. Later schema and FTS writes can still need additional space.
    space::require(dir, space::logical_bytes(&library.db)?)?;
    stage_copy(&library.db, &prefs.db, &pending.path, require_marker)
        .map_err(|e| format!("Stage database: {e}"))?;
    for suffix in ["-wal", "-shm", "-journal"] {
        if regular_file(&dir.join(format!("{PENDING}{suffix}")))? {
            return Err("Unsealed v21 staging database".into());
        }
    }
    OpenOptions::new()
        .write(true)
        .open(&pending.path)?
        .sync_all()?;
    require_vacant(dir)?;
    library.db.execute_batch("ROLLBACK")?;
    prefs.db.execute_batch("ROLLBACK")?;
    let verify_sources = || -> Result<()> {
        check_cutover(dir)?;
        if legacy_digest(dir)? != digest {
            return Err("DataStore changed during database copy".into());
        }
        library.verify(source)?;
        prefs.verify(&preferences)?;
        Ok(())
    };
    verify_sources()?;
    #[cfg(target_os = "android")]
    {
        use rustix::fs::{renameat_with, RenameFlags, CWD};
        use rustix::io::Errno;
        match renameat_with(CWD, &pending.path, CWD, destination, RenameFlags::NOREPLACE) {
            Ok(()) => (),
            Err(Errno::NOSYS | Errno::OPNOTSUPP | Errno::INVAL) => {
                legacy_publish::copy_exclusive(pending, &library.db, verify_sources)?;
            }
            Err(e) => return Err(format!("Publish database: {e}").into()),
        }
    }
    #[cfg(not(target_os = "android"))]
    publish(&pending.path, destination).map_err(|e| format!("Publish database: {e}"))?;
    #[cfg(unix)]
    File::open(dir)
        .and_then(|dir| dir.sync_all())
        .map_err(|e| format!("Sync library directory: {e}"))?;
    Ok(())
}

#[cfg(any(not(target_os = "android"), test))]
fn publish(staged: &Path, destination: &Path) -> std::io::Result<()> {
    fs::hard_link(staged, destination)
}

/// Keeps both default Android sources and the recovery command closed until
/// the caller has verified the new engine or abandoned the cutover.
pub struct V20Cutover {
    _exclusive: File,
}

fn begin_cutover(source: &Path, destination: &Path) -> Result<V20Cutover> {
    let dir = validate_paths(source, destination)?;
    let exclusive = raven_library::upgrade_gate::freeze(dir)
        .map_err(|e| format!("Default Android databases still active or unavailable: {e}"))?;
    prepare(source, destination)?;
    Ok(V20Cutover {
        _exclusive: exclusive,
    })
}

impl RavenDb {
    /// Requires the default process lease and both database handles to be closed.
    /// Does not change startup selection or reuse a pre-existing target.
    pub fn begin_v20_cutover(
        source: &Path,
        destination: &Path,
    ) -> std::result::Result<V20Cutover, CoreError> {
        begin_cutover(source, destination).map_err(database_error)
    }

    /// Creates an independent snapshot. The caller retains both original v20 files for rollback.
    pub fn prepare_v20_copy(
        source: &Path,
        destination: &Path,
    ) -> std::result::Result<(), CoreError> {
        prepare(source, destination).map_err(database_error)
    }
}

#[cfg(test)]
mod tests;
