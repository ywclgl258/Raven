//! Read-only rollback inspection. The v20 and v21 writers must both be idle.
//! Only salted digests live in the copy. No key, payload or digest crosses the bridge.
use super::{
    check_cutover, check_identity, check_preferences, counts, database_error, legacy_digest,
    open_lock, regular_file, validate, validate_paths, Result, Source, LIBRARY, LOCK, OUTPUT,
    PENDING, PREFERENCES, SIDECARS, TABLES,
};
use crate::{schema, PrivacySettings, RavenDb};
use raven_model::CoreError;
use rusqlite::{params, types::ValueRef, Connection};
use sha2::{Digest, Sha256};
use std::{collections::HashMap, fs::File, path::Path};

type Hash = [u8; 32];
const ADDITIONS: [&str; 4] = [
    "app_settings",
    "raven_v2_subscription_totals",
    "raven_v2_local_books",
    "raven_v2_kv",
];

#[derive(Debug, PartialEq, Eq)]
pub struct RollbackChange {
    pub table: String,
    pub added: u64,
    pub updated: u64,
    pub removed: u64,
}

/// Mutually exclusive key counts for a shared table. No merge policy is implied.
#[derive(Debug, Default, PartialEq, Eq)]
pub struct RollbackComparison {
    pub table: String,
    pub only_v20: u64,
    pub only_v21: u64,
    pub same_result: u64,
    pub different_writes: u64,
    pub delete_vs_write: u64,
    pub different_baselines: u64,
}

/// A point-in-time report, valid until the caller releases both writer gates.
pub struct RollbackInspection {
    pub v20: Vec<RollbackChange>,
    pub v21: Vec<RollbackChange>,
    pub shared: Vec<RollbackComparison>,
    _copy: File,
    _default: File,
}

fn bytes(hash: &mut Sha256, value: &[u8]) {
    hash.update((value.len() as u64).to_le_bytes());
    hash.update(value);
}

fn field(hash: &mut Sha256, value: ValueRef<'_>) {
    match value {
        ValueRef::Null => hash.update([0]),
        ValueRef::Integer(n) => {
            hash.update([1]);
            hash.update(n.to_le_bytes());
        }
        ValueRef::Real(n) => {
            hash.update([2]);
            hash.update(n.to_bits().to_le_bytes());
        }
        ValueRef::Text(s) => {
            hash.update([3]);
            bytes(hash, s);
        }
        ValueRef::Blob(b) => {
            hash.update([4]);
            bytes(hash, b);
        }
    }
}

// Table names are compile-time constants or generated from the checked-in Room schema.
// Sort column names to allow historical migrations with a different physical order.
fn scan(
    db: &Connection,
    table: &str,
    salt: &Hash,
    mut visit: impl FnMut(Hash, Hash) -> Result<()>,
) -> Result<()> {
    let mut stmt = db.prepare(&format!("SELECT * FROM `{table}`"))?;
    let mut shape =
        db.prepare("SELECT name, pk, hidden FROM pragma_table_xinfo(?1) ORDER BY name")?;
    let mut rows = shape.query([table])?;
    let mut columns = Vec::new();
    let mut prefix = Sha256::new();
    prefix.update(salt);
    bytes(&mut prefix, table.as_bytes());
    while let Some(row) = rows.next()? {
        let name: String = row.get(0)?;
        let pk = row.get::<_, u32>(1)?;
        if row.get::<_, i32>(2)? != 0 {
            return Err("Unexpected generated or hidden column".into());
        }
        bytes(&mut prefix, name.as_bytes());
        prefix.update(pk.to_le_bytes());
        columns.push((stmt.column_index(&name)?, pk > 0));
    }
    if columns.len() != stmt.column_count() || !columns.iter().any(|(_, pk)| *pk) {
        return Err("Missing rollback row identity".into());
    }
    let mut data = stmt.query([])?;
    while let Some(row) = data.next()? {
        let mut key = prefix.clone();
        key.update([0]);
        let mut record = prefix.clone();
        record.update([1]);
        for &(i, primary) in &columns {
            let value = row.get_ref(i)?;
            if primary {
                if matches!(value, ValueRef::Null) {
                    return Err("Missing rollback primary key".into());
                }
                field(&mut key, value);
            }
            field(&mut record, value);
        }
        visit(key.finalize().into(), record.finalize().into())?;
    }
    Ok(())
}

fn shared() -> impl Iterator<Item = &'static str> {
    TABLES
        .iter()
        .map(|pair| pair.0)
        .filter(|table| *table != "library_search_fts")
}

// Use the same baseline for unchanged tables. Migration can seed a missing
// watch-later shelf, so only shelves need an extra copy of their initial state.
fn bucket(table: &str, v21: bool) -> &str {
    if table == "shelves" && v21 {
        "v21.shelves"
    } else {
        table
    }
}

#[cfg(unix)]
fn identify(hash: &mut Sha256, path: &Path) -> Result<()> {
    let (device, inode) = super::identity(path)?;
    hash.update(device.to_le_bytes());
    hash.update(inode.to_le_bytes());
    Ok(())
}

#[cfg(windows)]
use windows_sys::Win32::Storage::FileSystem::BY_HANDLE_FILE_INFORMATION;

#[cfg(windows)]
fn file_info(path: &Path) -> Result<BY_HANDLE_FILE_INFORMATION> {
    use std::os::windows::io::AsRawHandle;
    use windows_sys::Win32::Storage::FileSystem::GetFileInformationByHandle;
    let file = File::open(path)?;
    let mut info = BY_HANDLE_FILE_INFORMATION::default();
    // SAFETY: file remains open and info is a writable structure of the required size.
    if unsafe { GetFileInformationByHandle(file.as_raw_handle(), &mut info) } == 0 {
        return Err(std::io::Error::last_os_error().into());
    }
    Ok(info)
}

#[cfg(windows)]
fn identify(hash: &mut Sha256, path: &Path) -> Result<()> {
    let info = file_info(path)?;
    for part in [
        info.dwVolumeSerialNumber,
        info.nFileIndexHigh,
        info.nFileIndexLow,
        info.ftCreationTime.dwHighDateTime,
        info.ftCreationTime.dwLowDateTime,
    ] {
        hash.update(part.to_le_bytes());
    }
    Ok(())
}

// A second pathname would use a different lock or independent WAL sidecars.
pub(super) fn check_copy_path(path: &Path) -> Result<()> {
    #[cfg(unix)]
    let single = {
        use std::os::unix::fs::MetadataExt;
        std::fs::symlink_metadata(path)?.nlink() == 1
    };
    #[cfg(windows)]
    let single = file_info(path)?.nNumberOfLinks == 1;
    if !single
        || !regular_file(path)?
        || !path
            .file_name()
            .is_some_and(|name| name.eq_ignore_ascii_case(OUTPUT))
    {
        return Err("Unexpected rollback copy path or file alias".into());
    }
    Ok(())
}

fn seal(
    dir: &Path,
    library: &Connection,
    prefs: &Connection,
    copy: &Connection,
    salt: &Hash,
) -> Result<Hash> {
    let mut h = Sha256::new();
    h.update(b"raven-rollback-index-v1");
    h.update(salt);
    identify(&mut h, &dir.join(LIBRARY))?;
    identify(&mut h, &dir.join(PREFERENCES))?;
    bytes(&mut h, legacy_digest(dir)?.unwrap_or_default().as_bytes());
    // Include the stored schemas, including empty tables. Derived FTS pages and
    // internal SQLite bookkeeping are not user rows.
    for (store, db) in [(LIBRARY, library), (PREFERENCES, prefs), (OUTPUT, copy)] {
        let mut stmt = db.prepare(
            "SELECT name,sql FROM sqlite_master WHERE type='table'
             AND name NOT GLOB 'sqlite_*'
             AND name NOT IN ('android_metadata','room_master_table')
             ORDER BY name",
        )?;
        let mut rows = stmt.query([])?;
        while let Some(row) = rows.next()? {
            let name: String = row.get(0)?;
            if store != PREFERENCES
                && matches!(
                    name.as_str(),
                    "library_search_fts"
                        | "library_search_fts_content"
                        | "library_search_fts_segments"
                        | "library_search_fts_segdir"
                        | "library_search_fts_docsize"
                        | "library_search_fts_stat"
                )
            {
                continue;
            }
            let known = match store {
                PREFERENCES => name == "preference_values",
                LIBRARY => shared().any(|n| n == name),
                OUTPUT => {
                    shared().any(|n| n == name)
                        || ADDITIONS.contains(&name.as_str())
                        || matches!(
                            name.as_str(),
                            "raven_v2_rollback_rows" | "raven_v2_rollback_meta"
                        )
                }
                _ => false,
            };
            if !known {
                return Err("Unrecognized table in rollback source".into());
            }
            field(&mut h, row.get_ref(0)?);
            field(&mut h, row.get_ref(1)?);
        }
        h.update([0xff]);
    }
    let mut stmt = copy.prepare(
        "SELECT bucket,key_hash,row_hash FROM raven_v2_rollback_rows ORDER BY bucket,key_hash",
    )?;
    let mut rows = stmt.query([])?;
    while let Some(row) = rows.next()? {
        for i in 0..3 {
            field(&mut h, row.get_ref(i)?);
        }
    }
    Ok(h.finalize().into())
}

pub(super) fn record(
    dir: &Path,
    library: &Connection,
    prefs: &Connection,
    copy: &Connection,
    now: i64,
) -> Result<()> {
    // Minimum additional payload, without B-tree overhead or journal space.
    // Table names are fixed and every row stores two 32-byte hashes.
    let mut needed = 0u64;
    for (db, name) in shared()
        .map(|n| (library, n))
        .chain([(prefs, "preference_values")])
        .chain(ADDITIONS.into_iter().chain(["shelves"]).map(|n| (copy, n)))
    {
        let rows: i64 =
            db.query_row(&format!("SELECT count(*) FROM `{name}`"), [], |r| r.get(0))?;
        needed = needed.saturating_add(u64::try_from(rows)?.saturating_mul(64 + name.len() as u64));
    }
    let reusable: i64 = copy.query_row(
        "SELECT freelist_count * page_size FROM pragma_freelist_count,pragma_page_size",
        [],
        |r| r.get(0),
    )?;
    super::space::require(dir, needed.saturating_sub(u64::try_from(reusable)?))?;

    copy.execute_batch(
        "CREATE TABLE raven_v2_rollback_meta (
            id INTEGER PRIMARY KEY CHECK(id=1), salt BLOB NOT NULL, checksum BLOB NOT NULL
         );
         CREATE TABLE raven_v2_rollback_rows (
            bucket TEXT NOT NULL, key_hash BLOB NOT NULL, row_hash BLOB NOT NULL,
            PRIMARY KEY(bucket,key_hash)
         ) WITHOUT ROWID;",
    )?;
    let salt: Hash = copy.query_row("SELECT randomblob(32)", [], |row| row.get(0))?;
    let mut insert = copy.prepare("INSERT INTO raven_v2_rollback_rows VALUES (?1,?2,?3)")?;
    let mut save = |db: &Connection, table: &str, v21| {
        scan(db, table, &salt, |key, digest| {
            if insert.execute(params![bucket(table, v21), key, digest])? != 1 {
                return Err("Incomplete rollback baseline".into());
            }
            Ok(())
        })
    };
    for table in shared() {
        save(library, table, false)?;
    }
    save(prefs, "preference_values", false)?;
    for table in ADDITIONS.into_iter().chain(["shelves"]) {
        save(copy, table, true)?;
    }
    // The migration must leave shared rows byte-for-byte equivalent, not just
    // retain their counts. Reject unexpected writes by legacy triggers.
    let mut changed = Vec::new();
    for table in shared() {
        compare(copy, copy, &salt, table, false, &mut changed)?;
        if table == "shelves"
            && !library
                .prepare("SELECT 1 FROM shelves WHERE id=?1")?
                .exists([schema::WATCH_LATER_ID])?
        {
            // Only the row created by schema::seed_watch_later may be new.
            if matches!(
                changed.as_slice(),
                [RollbackChange {
                    added: 1,
                    updated: 0,
                    removed: 0,
                    ..
                }]
            ) && copy
                .prepare(
                    "SELECT 1 FROM shelves WHERE id=?1 AND name=?2 AND note='' AND is_pinned=0
                     AND is_system=1 AND cover_composite_key IS NULL AND created_at=?3
                     AND modified_at=?3 AND is_hidden=0",
                )?
                .exists(params![
                    schema::WATCH_LATER_ID,
                    schema::DEFAULT_WATCH_LATER_NAME,
                    now
                ])?
            {
                changed.clear();
                continue;
            }
            return Err("Migration changed a shared row".into());
        }
        if !changed.is_empty() {
            return Err("Migration changed a shared row".into());
        }
    }
    let checksum = seal(dir, library, prefs, copy, &salt)?;
    if copy.execute(
        "INSERT INTO raven_v2_rollback_meta VALUES (1,?1,?2)",
        params![salt, checksum],
    )? != 1
    {
        return Err("Incomplete rollback metadata".into());
    }
    Ok(())
}

// None denotes a deletion. Keys and values stay hashed, even while comparing.
type Delta = HashMap<Hash, Option<Hash>>;

fn compare(
    db: &Connection,
    baseline: &Connection,
    salt: &Hash,
    table: &str,
    v21: bool,
    changes: &mut Vec<RollbackChange>,
) -> Result<Delta> {
    let group = bucket(table, v21);
    let total: i64 = baseline.query_row(
        "SELECT count(*) FROM raven_v2_rollback_rows WHERE bucket=?1",
        [group],
        |row| row.get(0),
    )?;
    // Keep only one table's sorted index at a time, plus changed keys on both sides.
    let mut index = Vec::new();
    index.try_reserve_exact(usize::try_from(total)?)?;
    let mut stmt = baseline.prepare(
        "SELECT key_hash,row_hash FROM raven_v2_rollback_rows WHERE bucket=?1 ORDER BY key_hash",
    )?;
    let mut rows = stmt.query([group])?;
    while let Some(row) = rows.next()? {
        index.push((row.get::<_, Hash>(0)?, row.get::<_, Hash>(1)?, false));
    }
    let mut delta = Delta::new();
    let mut added = 0;
    let mut updated = 0;
    scan(db, table, salt, |key, digest| {
        match index.binary_search_by_key(&key, |row| row.0) {
            Ok(i) => {
                let (_, old, seen) = &mut index[i];
                if *seen {
                    return Err("Inconsistent rollback keys".into());
                }
                *seen = true;
                if *old == digest {
                    return Ok(());
                }
                updated += 1;
            }
            Err(_) => added += 1,
        }
        delta.try_reserve(1)?;
        delta.insert(key, Some(digest));
        Ok(())
    })?;
    let mut removed = 0;
    for (key, _, seen) in index {
        if !seen {
            delta.try_reserve(1)?;
            delta.insert(key, None);
            removed += 1;
        }
    }
    if !delta.is_empty() {
        changes.push(RollbackChange {
            table: table.into(),
            added,
            updated,
            removed,
        });
    }
    Ok(delta)
}

fn classify(
    copy: &Connection,
    table: &str,
    mut left: Delta,
    mut right: Delta,
) -> Result<RollbackComparison> {
    let mut counts = RollbackComparison {
        table: table.into(),
        ..Default::default()
    };
    if table == "shelves" {
        // A seeded watch-later row was absent from v20. A later change to it
        // needs explicit review, even when only one side changed.
        let mut stmt = copy.prepare(
            "SELECT key_hash FROM raven_v2_rollback_rows WHERE bucket='v21.shelves'
             EXCEPT SELECT key_hash FROM raven_v2_rollback_rows WHERE bucket='shelves'",
        )?;
        let mut keys = stmt.query([])?;
        while let Some(row) = keys.next()? {
            let key: Hash = row.get(0)?;
            let a = left.remove(&key);
            let b = right.remove(&key);
            if a.is_some() || b.is_some() {
                counts.different_baselines += 1;
            }
        }
    }
    for (key, v20) in left {
        match right.remove(&key) {
            None => counts.only_v20 += 1,
            Some(v21) if v20 == v21 => counts.same_result += 1,
            Some(v21) if v20.is_none() || v21.is_none() => counts.delete_vs_write += 1,
            Some(_) => counts.different_writes += 1,
        }
    }
    counts.only_v21 = u64::try_from(right.len())?;
    Ok(counts)
}

fn inspect(source: &Path, destination: &Path) -> Result<RollbackInspection> {
    let dir = validate_paths(source, destination)?;
    #[cfg(unix)]
    let resolved = std::fs::canonicalize(dir)?;
    #[cfg(unix)]
    let dir = resolved.as_path();
    let writers = raven_library::upgrade_gate::freeze(dir)?;
    let gate = open_lock(&dir.join(LOCK))?;
    gate.try_lock()?;
    if gate.metadata()?.len() != 0 {
        return Err("Pending copy recovery".into());
    }
    for suffix in SIDECARS {
        if regular_file(&dir.join(format!("{PENDING}{suffix}")))? {
            return Err("Unfinished v21 copy".into());
        }
    }
    check_cutover(dir)?;
    let library = Source::begin(&dir.join(LIBRARY))?;
    let prefs = Source::begin(&dir.join(PREFERENCES))?;
    check_copy_path(&dir.join(OUTPUT))?;
    let copy = Source::begin(&dir.join(OUTPUT))?;
    for db in [&library.db, &prefs.db, &copy.db] {
        validate(db)?;
    }
    check_identity(&library.db, schema::SCHEMA_VERSION_V20)?;
    check_identity(&copy.db, schema::SCHEMA_VERSION_V21)?;
    check_preferences(&prefs.db)?;
    counts(&library.db)?;
    counts(&copy.db)?;
    PrivacySettings::load(&copy.db)?;
    let (salt, checksum): (Hash, Hash) = copy.db.query_row(
        "SELECT salt,checksum FROM raven_v2_rollback_meta WHERE id=1",
        [],
        |r| Ok((r.get(0)?, r.get(1)?)),
    )?;
    if seal(dir, &library.db, &prefs.db, &copy.db, &salt)? != checksum {
        return Err("Missing or incompatible rollback baseline".into());
    }
    let mut v20 = Vec::new();
    let mut v21 = Vec::new();
    let mut comparisons = Vec::new();
    for table in shared() {
        let left = compare(&library.db, &copy.db, &salt, table, false, &mut v20)?;
        let right = compare(&copy.db, &copy.db, &salt, table, true, &mut v21)?;
        if !left.is_empty() || !right.is_empty() {
            comparisons.push(classify(&copy.db, table, left, right)?);
        }
    }
    compare(
        &prefs.db,
        &copy.db,
        &salt,
        "preference_values",
        false,
        &mut v20,
    )?;
    for table in ADDITIONS {
        compare(&copy.db, &copy.db, &salt, table, true, &mut v21)?;
    }
    // Verify outside the read transactions so data_version can observe later commits.
    let sources = [(&library, LIBRARY), (&prefs, PREFERENCES), (&copy, OUTPUT)];
    for (source, _) in sources {
        source.db.execute_batch("ROLLBACK")?;
    }
    check_cutover(dir)?;
    for (source, name) in sources {
        source.verify(&dir.join(name))?;
    }
    Ok(RollbackInspection {
        v20,
        v21,
        shared: comparisons,
        _copy: gate,
        _default: writers,
    })
}

impl RavenDb {
    /// Compares the original pair and its copy to their committed state at cutover.
    /// An untracked copy, outstanding migration or live writer is never "no changes".
    pub fn inspect_v20_rollback(
        source: &Path,
        destination: &Path,
    ) -> std::result::Result<RollbackInspection, CoreError> {
        inspect(source, destination).map_err(database_error)
    }
}
