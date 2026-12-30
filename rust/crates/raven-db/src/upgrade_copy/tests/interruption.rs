use super::*;
use crate::upgrade_copy::Preparation;

#[test]
fn exclusive_preparation_does_not_overlap_or_mutate_sources() -> Result<()> {
    let f = Fixture::new()?;
    let before = f.source_bytes()?;
    let lease = Preparation::acquire(f.source.parent().expect("database directory"))?;
    assert!(f.copy().is_err());
    assert!(!f.destination.exists());
    assert_eq!(before, f.source_bytes()?);
    drop(lease);
    f.copy()?;
    f.assert_readable()?;
    Ok(())
}

#[test]
fn changing_datastore_requires_a_new_successful_default_import() -> Result<()> {
    let f = Fixture::new()?;
    let data = f.root.0.join("files/datastore");
    fs::create_dir_all(&data)?;
    let pb = data.join("raven_settings.preferences_pb");
    fs::write(&pb, b"last imported")?;
    f.assert_rejected()?;
    let digest = super::super::legacy_digest(f.source.parent().expect("database directory"))?
        .expect("known legacy file");
    f.prefs.execute(
        "UPDATE preference_values SET value=?1 WHERE key='prefs_import_state'",
        [&digest],
    )?;
    fs::write(&pb, b"changed")?;
    f.assert_rejected()?;
    fs::write(&pb, b"last imported")?;
    f.copy()?;
    f.assert_readable()?;
    Ok(())
}

// Exit the *child* test process while it still owns its SQLite connections and
// file lock. No unwinding, transaction destructor, or scratch cleanup is run.
#[test]
fn crash_recovery_uses_only_complete_snapshots() -> Result<()> {
    const STEP: &str = "RAVEN_V21_TEST_STEP";
    use super::super::{read_only, stage_copy, LIBRARY, OUTPUT, PENDING, PREFERENCES};
    if let Ok(step) = std::env::var(STEP) {
        let dir = std::env::current_dir()?;
        assert!(
            dir.ends_with("databases")
                && dir
                    .parent()
                    .and_then(Path::file_name)
                    .and_then(|n| n.to_str())
                    .is_some_and(|n| n.starts_with("raven-v20-copy-"))
        );
        let lease = Preparation::acquire(&dir)?;
        let library = read_only(&dir.join(LIBRARY))?;
        let prefs = read_only(&dir.join(PREFERENCES))?;
        match step.as_str() {
            "backup" => {
                let mut partial = Connection::open(&lease.path)?;
                let backup = rusqlite::backup::Backup::new(&library, &mut partial)?;
                assert!(matches!(
                    backup.step(1)?,
                    rusqlite::backup::StepResult::More
                ));
                std::process::exit(81);
            }
            "transaction" => {
                let conn = Connection::open(&lease.path)?;
                conn.execute_batch("CREATE TABLE sentinel(i INTEGER); BEGIN IMMEDIATE; INSERT INTO sentinel VALUES (1);")?;
                std::process::exit(81);
            }
            "sealed" | "published" => {
                stage_copy(&library, &prefs, &lease.path, false)?;
                if step == "published" {
                    super::super::publish(&lease.path, &dir.join(OUTPUT))?;
                }
                std::process::exit(81);
            }
            _ => panic!("unknown step"),
        }
    }
    for step in ["backup", "transaction", "sealed", "published"] {
        let f = Fixture::new()?;
        let before = f.source_bytes()?;
        let dir = f.source.parent().expect("database directory");
        let result = std::process::Command::new(std::env::current_exe()?)
            .arg("--exact")
            .arg(std::thread::current().name().expect("test name"))
            .current_dir(dir)
            .env(STEP, step)
            .output()?;
        assert_eq!(
            result.status.code(),
            Some(81),
            "{step}: {}",
            String::from_utf8_lossy(&result.stdout)
        );
        assert_eq!(before, f.source_bytes()?);
        assert_eq!(
            dir.join(PENDING).is_file(),
            step != "published" || !cfg!(target_os = "android")
        );
        if step == "published" {
            let committed = fs::read(&f.destination)?;
            assert!(f.copy().is_err());
            assert_eq!(committed, fs::read(&f.destination)?);
        } else {
            assert!(!f.destination.try_exists()?);
            // A retry must use the new source, not a sealed but stale prior attempt.
            f.prefs.execute("INSERT INTO preference_values VALUES('global','reduce_motion','boolean','true',99)",[])?;
            f.copy()?;
            let new = RavenDb::open(f.destination.to_str().expect("UTF8"))?;
            assert_eq!(
                new.setting_get("ui.reduce_motion")?,
                Some(SettingValue::Bool(true))
            );
        }
        f.assert_readable()?;
        for suffix in super::super::SIDECARS {
            assert!(!dir.join(format!("{PENDING}{suffix}")).try_exists()?);
        }
    }
    Ok(())
}

#[test]
fn old_kernel_publication_recovers_only_its_own_partial_file() -> Result<()> {
    use super::super::{legacy_publish, stage_copy};
    for step in ["partial", "changed", "complete"] {
        let f = Fixture::new()?;
        let dir = f.source.parent().expect("library parent");
        let lease = Preparation::acquire(dir)?;
        stage_copy(&f.library, &f.prefs, &lease.path, false)?;
        let name = f.destination.to_str().expect("UTF8");
        let result = legacy_publish::copy_exclusive(&lease, &f.library, || {
            assert!(RavenDb::open(name).is_err());
            if step == "complete" {
                Ok(())
            } else {
                Err("source changed".into())
            }
        });
        assert_eq!(result.is_ok(), step == "complete");
        drop(lease);
        assert!(RavenDb::open(name).is_err());
        if step == "changed" {
            fs::write(&f.destination, b"foreign after failure")?;
            assert!(f.copy().is_err());
            assert_eq!(fs::read(&f.destination)?, b"foreign after failure");
        } else {
            assert_eq!(f.copy().is_ok(), step == "partial");
            f.assert_readable()?;
        }
    }
    Ok(())
}

#[test]
fn first_open_and_copy_are_serialized_and_empty_reservations_stay_closed() -> Result<()> {
    let f = Fixture::new()?;
    let lease = super::super::opening_lease(&f.destination)?.expect("v21 lease");
    f.assert_rejected()?;
    drop(lease);
    fs::write(&f.destination, [])?;
    assert!(f.copy().is_err());
    assert!(RavenDb::open(f.destination.to_str().expect("UTF8")).is_err());
    assert_eq!(fs::metadata(&f.destination)?.len(), 0);
    Ok(())
}
