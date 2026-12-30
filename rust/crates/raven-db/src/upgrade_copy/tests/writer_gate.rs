use super::*;
use crate::upgrade_copy::{backup_into, space, Preparation};
use raven_library::upgrade_gate::default_access;

#[test]
fn shared_copy_lock_follows_the_last_open_handle() -> Result<()> {
    let f = Fixture::new()?;
    f.copy()?;
    let opened = std::sync::Arc::new(RavenDb::open(f.destination.to_str().ok_or("path")?)?);
    let pending = opened.clone();
    let lock = super::super::open_lock(&f.source.with_file_name(super::super::LOCK))?;
    drop(opened);
    assert!(
        lock.try_lock().is_err(),
        "a background reader still owns the copy"
    );
    drop(pending);
    lock.try_lock()?;
    Ok(())
}

#[test]
fn writers_and_cutover_exclude_each_other_until_drop() -> Result<()> {
    let f = Fixture::new()?;
    let before = f.source_bytes()?;
    for path in [&f.source, &f.preferences] {
        let active = default_access(path)?.ok_or("missing lease")?;
        assert!(RavenDb::begin_v20_cutover(&f.source, &f.destination).is_err());
        assert!(!f.destination.exists());
        drop(active);
    }
    let frozen = RavenDb::begin_v20_cutover(&f.source, &f.destination)?;
    assert!(default_access(&f.source).is_err());
    assert!(default_access(&f.preferences).is_err());
    f.assert_readable()?;
    assert_eq!(before, f.source_bytes()?);
    drop(frozen);
    assert!(default_access(&f.source)?.is_some());
    assert!(default_access(&f.preferences)?.is_some());
    assert!(RavenDb::begin_v20_cutover(&f.source, &f.destination).is_err());
    assert!(default_access(&f.source)?.is_some());
    Ok(())
}

#[test]
fn a_failed_copy_releases_both_sources_without_publishing() -> Result<()> {
    let f = Fixture::new()?;
    f.library.execute_batch("PRAGMA user_version=19")?;
    assert!(RavenDb::begin_v20_cutover(&f.source, &f.destination).is_err());
    assert!(default_access(&f.source)?.is_some());
    assert!(default_access(&f.preferences)?.is_some());
    assert!(!f.destination.exists());
    f.library.execute_batch("PRAGMA user_version=20")?;
    drop(RavenDb::begin_v20_cutover(&f.source, &f.destination)?);
    f.assert_readable()
}

#[test]
fn crash_releases_the_gate_without_overwriting_the_published_copy() -> Result<()> {
    const CHILD: &str = "RAVEN_TEST_GATE_CHILD";
    if std::env::var_os(CHILD).is_some() {
        let dir = std::env::current_dir()?;
        let _lease = RavenDb::begin_v20_cutover(&dir.join("raven.db"), &dir.join("raven-v2.db"))?;
        assert!(default_access(&dir.join("raven.db")).is_err());
        std::process::exit(83);
    }
    let f = Fixture::new()?;
    let before = f.source_bytes()?;
    let result = std::process::Command::new(std::env::current_exe()?)
        .arg("--exact")
        .arg(std::thread::current().name().ok_or("missing test name")?)
        .env(CHILD, "1")
        .current_dir(f.source.parent().ok_or("missing directory")?)
        .output()?;
    assert_eq!(result.status.code(), Some(83));
    assert!(default_access(&f.source)?.is_some());
    assert!(default_access(&f.preferences)?.is_some());
    assert!(f.copy().is_err());
    assert_eq!(before, f.source_bytes()?);
    f.assert_readable()
}

#[test]
fn backup_full_preserves_both_sources_and_retry_restarts_cleanly() -> Result<()> {
    let f = Fixture::new()?;
    let dir = f.source.parent().ok_or("missing directory")?;
    let before = f.source_bytes()?;
    assert!(space::require(dir, u64::MAX).is_err());
    let logical = space::logical_bytes(&f.library)?;
    space::require(dir, logical)?;
    let lease = Preparation::acquire(dir)?;
    let mut target = Connection::open(&lease.path)?;
    target.execute_batch("PRAGMA max_page_count=1")?;
    let error = backup_into(&f.library, &mut target).expect_err("backup should run out of pages");
    let sqlite = error
        .downcast_ref::<rusqlite::Error>()
        .ok_or("missing SQLite error")?;
    assert_eq!(
        sqlite.sqlite_error_code(),
        Some(rusqlite::ErrorCode::DiskFull)
    );
    drop(target);
    drop(lease);
    assert_eq!(before, f.source_bytes()?);
    assert!(!f.destination.exists());
    f.copy()?;
    f.assert_readable()
}

#[test]
fn size_preflight_counts_committed_pages_in_wal() -> Result<()> {
    let f = Fixture::new()?;
    let bytes = fs::metadata(&f.source)?.len();
    f.library.execute_batch(
        "CREATE TABLE extra_space(value BLOB); INSERT INTO extra_space VALUES(zeroblob(1048576))",
    )?;
    assert_eq!(bytes, fs::metadata(&f.source)?.len());
    assert!(space::logical_bytes(&f.library)? >= bytes + 524288);
    Ok(())
}
