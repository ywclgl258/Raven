//! Exclusive startup and maintenance window. No handle is published until recovery,
//! schema bootstrap, and any same-directory switch have all succeeded.
use super::{connection::Connection, live, schema};
use crate::{put_int, put_text, wire::Reader};
use rusqlite::{params, Connection as Sqlite, OpenFlags, OptionalExtension};
use std::{
    fs::{self, File},
    io::{ErrorKind, Read, Write},
    path::{Path, PathBuf},
};

type Result<T> = std::result::Result<T, Box<dyn std::error::Error>>;

#[derive(Clone, Copy, PartialEq)]
enum Phase {
    Prepared,
    Sealed,
    Verified,
    Switching,
    Switched,
}

impl Phase {
    fn name(self) -> &'static str {
        match self {
            Self::Prepared => "PREPARED",
            Self::Sealed => "SEALED",
            Self::Verified => "VERIFIED",
            Self::Switching => "SWITCHING",
            Self::Switched => "SWITCHED",
        }
    }
}

fn sibling(file: &Path, suffix: &str) -> PathBuf {
    let mut name = file.as_os_str().to_owned();
    name.push(suffix);
    PathBuf::from(name)
}

// Only absence is a fresh-install signal. A directory, a symlink or a stat error
// must never cause SQLite to create a replacement database.
fn size(file: &Path) -> Result<Option<u64>> {
    match fs::symlink_metadata(file) {
        Ok(meta) if meta.is_file() => Ok(Some(meta.len())),
        Ok(_) => Err("Unexpected cutover file type".into()),
        Err(e) if e.kind() == ErrorKind::NotFound => Ok(None),
        Err(e) => Err(e.into()),
    }
}

fn remove(file: &Path) -> Result<()> {
    match fs::remove_file(file) {
        Ok(()) => Ok(()),
        Err(e) if e.kind() == ErrorKind::NotFound => Ok(()),
        Err(e) => Err(e.into()),
    }
}

fn replace(source: &Path, target: &Path) -> Result<()> {
    if source.parent() != target.parent() || source == target {
        return Err("Cutover requires distinct files in the same directory".into());
    }
    // Atomic rename(2) on Android including API 24/25, replace-existing on Windows.
    fs::rename(source, target)?;
    Ok(())
}

fn require_sealed(path: &Path) -> Result<()> {
    for suffix in ["-wal", "-journal"] {
        if size(&sibling(path, suffix))?.unwrap_or(0) != 0 {
            return Err("Unsealed SQLite log before cutover".into());
        }
    }
    Ok(())
}

fn clear_sidecars(path: &Path) -> Result<()> {
    require_sealed(path)?;
    for suffix in ["-wal", "-shm", "-journal"] {
        remove(&sibling(path, suffix))?;
    }
    Ok(())
}

struct Cutover {
    file: PathBuf,
    journal: PathBuf,
    snapshot: PathBuf,
    pending: PathBuf,
}

impl Cutover {
    fn new(file: &Path, journal: &Path, snapshot: &Path) -> Result<Self> {
        let pending = sibling(journal, ".tmp");
        let names = [file, journal, snapshot, &pending];
        for (index, path) in names.iter().enumerate() {
            if !path.is_absolute()
                || path.file_name().is_none()
                || path.parent() != file.parent()
                || names[..index].contains(path)
            {
                return Err("Invalid cutover paths".into());
            }
            for base in [file, snapshot] {
                for suffix in ["-wal", "-shm", "-journal"] {
                    if *path == sibling(base, suffix) {
                        return Err("Cutover file aliases a SQLite log".into());
                    }
                }
            }
        }
        Ok(Self {
            file: file.into(),
            journal: journal.into(),
            snapshot: snapshot.into(),
            pending,
        })
    }

    fn phase(&self) -> Result<Option<Phase>> {
        if size(&self.journal)?.is_none() {
            return Ok(None);
        }
        let mut text = String::new();
        File::open(&self.journal)?
            .take(65)
            .read_to_string(&mut text)?;
        if text.len() <= 64 {
            for phase in [
                Phase::Prepared,
                Phase::Sealed,
                Phase::Verified,
                Phase::Switching,
                Phase::Switched,
            ] {
                if phase.name() == text.trim() {
                    return Ok(Some(phase));
                }
            }
        }
        Err("Invalid cutover journal".into())
    }

    fn record(&self, phase: Phase) -> Result<()> {
        // Never truncate a dangling link or a hard link left in the temporary slot.
        remove(&self.pending)?;
        let mut file = File::options()
            .write(true)
            .create_new(true)
            .open(&self.pending)?;
        file.write_all(phase.name().as_bytes())?;
        file.sync_all()?;
        drop(file);
        replace(&self.pending, &self.journal)
    }

    fn open(&self, now: i64) -> Result<Connection> {
        let phase = self.phase()?;
        let existing = size(&self.file)?;
        let switched = self.resume(phase)?.is_some();
        if !switched && existing.unwrap_or(0) == 0 {
            if phase.is_some() || size(&self.pending)?.is_some() || size(&self.snapshot)?.is_some()
            {
                return Err("Missing library without a verified snapshot".into());
            }
            for base in [&self.file, &self.snapshot] {
                for suffix in ["-wal", "-shm", "-journal"] {
                    if size(&sibling(base, suffix))?.is_some() {
                        return Err("Missing library with orphan SQLite sidecar".into());
                    }
                }
            }
        }
        let mut db = if switched || existing.is_some() {
            Connection::open_existing(&self.file)?
        } else {
            Connection::open(&self.file)?
        };
        // A completed switch must already contain a valid v20 library.
        if !switched {
            db.bootstrap_schema()?;
        }
        check_identity(&db.inner)?;
        seed(&mut db, now)?;
        if switched {
            return Ok(db);
        }
        if existing.is_none() {
            // A fresh Rust database has no legacy file to replace. Mark it only
            // after full verification so a later launch retains the same file
            // identity as any v21 baseline created between launches.
            verify(&db.inner)?;
            self.record(Phase::Switched)?;
            return Ok(db);
        }
        drop(db);
        self.prepare()?;
        Ok(Connection::open_existing(&self.file)?)
    }

    // A surviving main database wins even when the row counts and WAL length match.
    // Only a consumed snapshot or the absence of the main database changes that rule.
    fn resume(&self, phase: Option<Phase>) -> Result<Option<i64>> {
        match phase {
            Some(Phase::Switched) => {
                if size(&self.file)?.unwrap_or(0) == 0 {
                    return Err("Missing or empty switched database".into());
                }
                if size(&self.snapshot)?.is_some() {
                    require_sealed(&self.snapshot)?;
                    verify_file(&self.file)?;
                    clear_sidecars(&self.snapshot)?;
                    remove(&self.snapshot)?;
                }
                Ok(Some(0))
            }
            Some(Phase::Verified | Phase::Switching) => {
                require_sealed(&self.snapshot)?;
                let count = if size(&self.snapshot)?.is_some() {
                    let count = verify_file(&self.snapshot)?;
                    if size(&self.file)?.unwrap_or(0) != 0 {
                        return self.prepare().map(Some);
                    }
                    require_sealed(&self.file)?;
                    self.switch()?;
                    count
                } else {
                    // The rename consumed the snapshot before the last journal write.
                    let count = verify_file(&self.file)?;
                    self.record(Phase::Switched)?;
                    count
                };
                Ok(Some(count))
            }
            _ => Ok(None),
        }
    }

    fn prepare(&self) -> Result<i64> {
        require_sealed(&self.snapshot)?;
        let db = Connection::open_existing(&self.file)?;
        let live = verify(&db.inner)?;
        self.record(Phase::Prepared)?;
        if db.wal_checkpoint_truncate()?.0 != 0 {
            return Err("WAL checkpoint is busy".into());
        }
        clear_sidecars(&self.snapshot)?;
        remove(&self.snapshot)?;
        db.snapshot_to(&self.snapshot)?;
        drop(db);
        self.record(Phase::Sealed)?;
        require_sealed(&self.snapshot)?;
        let copy = verify_file(&self.snapshot)?;
        if copy != live {
            return Err("Snapshot logical state differs from the live database".into());
        }
        self.record(Phase::Verified)?;
        self.switch()?;
        Ok(copy)
    }

    fn switch(&self) -> Result<()> {
        self.record(Phase::Switching)?;
        clear_sidecars(&self.snapshot)?;
        clear_sidecars(&self.file)?;
        replace(&self.snapshot, &self.file)?;
        self.record(Phase::Switched)
    }
}

fn check_identity(db: &Sqlite) -> Result<()> {
    let version: i64 = db.query_row("PRAGMA user_version", [], |r| r.get(0))?;
    if version != i64::from(schema::CURRENT_SCHEMA_VERSION) {
        return Err(format!("Unexpected user_version: {version}").into());
    }
    let actual: Option<String> = db
        .query_row(
            "SELECT identity_hash FROM room_master_table WHERE id = 42",
            [],
            |r| r.get(0),
        )
        .optional()?;
    if actual.as_deref() != Some(schema::identity_hash().ok_or("Invalid embedded v20 schema")?) {
        return Err("Invalid room_master_table identity_hash".into());
    }
    Ok(())
}

fn verify_file(path: &Path) -> Result<i64> {
    if size(path)?.unwrap_or(0) == 0 {
        return Err("Missing or empty cutover database".into());
    }
    // No CREATE, URI interpretation or journal-mode change during inspection.
    let db = Sqlite::open_with_flags(path, OpenFlags::SQLITE_OPEN_READ_WRITE)?;
    verify(&db)
}

fn verify(db: &Sqlite) -> Result<i64> {
    check_identity(db)?;
    let integrity: String = db.query_row("PRAGMA integrity_check", [], |r| r.get(0))?;
    if integrity != "ok" {
        return Err("SQLite integrity check failed".into());
    }
    if db.prepare("PRAGMA foreign_key_check")?.exists([])? {
        return Err("SQLite foreign key check failed".into());
    }
    db.execute(
        "INSERT INTO library_search_fts(library_search_fts) VALUES('integrity-check')",
        [],
    )?;
    Ok(db.query_row(
        "SELECT (SELECT COUNT(*) FROM favorites) + (SELECT COUNT(*) FROM watch_progress) +
            (SELECT COUNT(*) FROM reading_progress) + (SELECT COUNT(*) FROM shelves) +
            (SELECT COUNT(*) FROM shelf_items) + (SELECT COUNT(*) FROM download_items)",
        [],
        |r| r.get(0),
    )?)
}

fn seed(db: &mut Connection, now: i64) -> Result<()> {
    let later: bool = db.inner.query_row(
        "SELECT EXISTS(SELECT 1 FROM shelves WHERE id=?1)",
        [schema::LATER],
        |r| r.get(0),
    )?;
    // A stale trigger from an old table can hide a missing trigger in a COUNT(*).
    let triggers = db.inner.prepare(
        "SELECT name FROM sqlite_master WHERE type='trigger' AND name GLOB 'library_search_sync_*'",
    )?.query_map([], |r| r.get::<_, String>(0))?
    .collect::<rusqlite::Result<std::collections::HashSet<_>>>()?;
    let install = super::all().any(|source| {
        ["insert", "update", "delete"].iter().any(|action| {
            !triggers.contains(&format!("library_search_sync_{}_{action}", source.name))
        })
    });
    if !install && later {
        return Ok(());
    }
    let tx = db.inner.transaction()?;
    if install {
        // Re-index changes that occurred while a trigger was absent.
        for action in [12, 14] {
            for sql in super::maintenance_sql(action).ok_or("FTS maintenance unavailable")? {
                tx.execute_batch(&sql)?;
            }
        }
    }
    if !later {
        let sql = schema::step_statements(0, schema::CURRENT_SCHEMA_VERSION)
            .and_then(|mut batch| batch.pop())
            .ok_or("Default shelf seed unavailable")?;
        tx.execute(&sql, params![schema::LATER, schema::DEFAULT_NAME, now, now])?;
    }
    tx.commit()?;
    Ok(())
}

pub(super) fn run(mut input: Reader<'_>) -> Option<Vec<u8>> {
    let startup = crate::wire::flag(&mut input)?;
    let path = Path::new(input.text()?);
    let journal = Path::new(input.text()?);
    let snapshot = Path::new(input.text()?);
    let now = if startup { input.long()? } else { 0 };
    input.finish()?;
    let mut out = Vec::new();
    let result = (|| -> Result<()> {
        let _maintenance = raven_library::upgrade_gate::default_access(path)?;
        let cutover = Cutover::new(path, journal, snapshot)?;
        if startup {
            let db = cutover.open(now)?;
            put_int(&mut out, 1);
            put_int(&mut out, live::register(db));
        } else {
            let phase = cutover.phase()?;
            let count = match cutover.resume(phase)? {
                Some(records) => records,
                None => cutover.prepare()?,
            };
            put_int(&mut out, 1);
            put_text(&mut out, Phase::Switched.name());
            put_int(&mut out, i32::from(phase.is_some()));
            out.extend_from_slice(&count.to_be_bytes());
        }
        Ok(())
    })();
    if let Err(error) = result {
        put_int(&mut out, 0);
        put_text(&mut out, &error.to_string());
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn fixture(name: &str, test: impl FnOnce(&Cutover)) {
        let dir = std::env::temp_dir().join(format!(
            "raven-db-{name}-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        fs::create_dir(&dir).unwrap();
        let db = Cutover::new(
            &dir.join("书库.db"),
            &dir.join("journal"),
            &dir.join("snapshot"),
        )
        .unwrap();
        test(&db);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn fresh_rust_library_never_needs_a_replacement_on_second_start() {
        fixture("fresh", |db| {
            let first = db.open(1).expect("new library");
            first.inner.execute_batch(
                "INSERT INTO favorites VALUES ('local','COMIC','book','Original','','',1,'{}');"
            ).expect("durable favorite");
            drop(first);
            assert!(matches!(
                db.phase().expect("read phase"),
                Some(Phase::Switched)
            ));
            // A hard link to the first file must also see the second launch's edits.
            let alias = db.file.with_extension("original");
            fs::hard_link(&db.file, &alias).expect("alias");
            let reopened = db.open(2).expect("second launch");
            reopened
                .inner
                .execute_batch("UPDATE favorites SET title='Updated'")
                .expect("edit");
            drop(reopened);
            let original = Sqlite::open_with_flags(&alias, OpenFlags::SQLITE_OPEN_READ_ONLY)
                .expect("original");
            let title: String = original
                .query_row("SELECT title FROM favorites", [], |r| r.get(0))
                .expect("title");
            assert_eq!(title, "Updated");
            assert!(!db.snapshot.exists());
        });
    }

    #[test]
    fn failed_rename_preserves_main_and_journal_on_disk() {
        fixture("rename", |db| {
            for target in [&db.file, &db.journal] {
                fs::write(target, "original").unwrap();
                assert!(replace(&db.pending, target).is_err());
                assert_eq!(fs::read(target).unwrap(), b"original");
                fs::write(&db.pending, "next").unwrap();
                assert!(replace(&db.pending, &target.join("other")).is_err());
                replace(&db.pending, target).unwrap();
                assert_eq!(fs::read(target).unwrap(), b"next");
                assert!(!db.pending.exists());
            }
            assert!(Cutover::new(&db.file, &db.file, &db.snapshot).is_err());
            assert!(Cutover::new(&db.file, &db.journal, &sibling(&db.file, "-wal")).is_err());
        });
    }

    #[test]
    fn rejected_frames_cannot_create_a_library_or_publish_a_handle() {
        fixture("frame", |db| {
            let mut request = Vec::new();
            put_int(&mut request, 1);
            for path in [&db.file, &db.journal, &db.snapshot] {
                put_text(&mut request, path.to_str().unwrap());
            }
            request.extend_from_slice(&123_i64.to_be_bytes());
            let dispatch = |bytes: &[u8]| super::super::run(569, bytes);
            for end in 0..request.len() {
                assert!(dispatch(&request[..end]).is_none());
            }
            request.push(9);
            assert!(dispatch(&request).is_none());
            assert!(!db.file.exists());
            request.pop();
            let result = dispatch(&request).unwrap();
            let mut response = Reader(&result);
            assert_eq!(response.int(), Some(1));
            let handle = response.int().unwrap();
            assert!(response.finish().is_some());
            assert!(live::connection(handle).is_some());
            assert!(super::super::run(553, &handle.to_be_bytes()).is_some());
            assert!(live::connection(handle).is_none());
        });
    }

    #[test]
    fn oversized_journal_and_orphan_sidecars_never_trigger_creation() {
        fixture("orphan", |db| {
            fs::write(&db.journal, format!("VERIFIED{}", " ".repeat(60))).unwrap();
            assert!(db.phase().is_err());
            fs::remove_file(&db.journal).unwrap();
            for path in [&db.file, &db.snapshot] {
                for suffix in ["-wal", "-journal", "-shm"] {
                    let log = sibling(path, suffix);
                    fs::write(&log, "pending").unwrap();
                    assert!(db.open(0).is_err());
                    assert!(!db.file.exists());
                    assert_eq!(fs::read(&log).unwrap(), b"pending");
                    fs::remove_file(log).unwrap();
                }
            }
        });
    }

    #[test]
    fn missing_trigger_reindexes_rows_even_if_a_stale_trigger_masks_the_count() {
        fixture("index", |db| {
            let conn = db.open(1).unwrap();
            conn.inner.execute_batch("DROP TRIGGER library_search_sync_favorites_insert;
                CREATE TRIGGER library_search_sync_old_insert AFTER INSERT ON favorites BEGIN SELECT 1; END;
                INSERT INTO favorites VALUES ('local','COMIC','book','Lostbook','','',1,'{}');").unwrap();
            drop(conn);
            for now in [2, 3] {
                let conn = db.open(now).unwrap();
                let count: i64 = conn.inner.query_row(
                    "SELECT COUNT(*) FROM library_search_fts WHERE library_search_fts MATCH 'search_text:lostbook*'",
                    [], |row| row.get(0)).unwrap();
                assert_eq!(count, 1);
            }
        });
    }

    #[test]
    fn failed_seed_rolls_back_triggers_and_retry_preserves_system_shelf() {
        fixture("seed", |db| {
            let mut conn = Connection::open(&db.file).unwrap();
            conn.bootstrap_schema().unwrap();
            conn.inner
                .execute_batch(
                    "CREATE TRIGGER reject_shelf BEFORE INSERT ON shelves
                BEGIN SELECT RAISE(ABORT, 'seed blocked'); END;",
                )
                .unwrap();
            drop(conn);
            assert!(db.open(11).is_err());
            assert!(!db.journal.exists());
            let conn = Connection::open_existing(&db.file).unwrap();
            let count: i64 = conn
                .inner
                .query_row(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type='trigger'
                AND name GLOB 'library_search_sync_*'",
                    [],
                    |row| row.get(0),
                )
                .unwrap();
            assert_eq!(count, 0);
            conn.inner
                .execute_batch("DROP TRIGGER reject_shelf")
                .unwrap();
            drop(conn);
            for now in [22, 33, 44] {
                let opened = db.open(now).unwrap();
                let shelf: (String, i64) = opened
                    .inner
                    .query_row(
                        "SELECT name,created_at FROM shelves WHERE id='watch-later'",
                        [],
                        |r| Ok((r.get(0)?, r.get(1)?)),
                    )
                    .unwrap();
                assert_eq!(shelf, ("稍后看".to_owned(), 22));
                assert_eq!(verify(&opened.inner).unwrap(), 1);
            }
        });
    }
}
