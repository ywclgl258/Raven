//! Android 7 kernels can lack renameat2 and forbid hard links. Create an
//! exclusive file and keep it invalid to SQLite until all bytes are durable.
//! The preparation lock gates engine opens and survives a process interruption.
use super::{regular_file, Preparation, Result, MARKER, OUTPUT};
use std::fs::{self, File};
use std::io::{Read, Seek, Write};

const SQLITE: &[u8; 16] = b"SQLite format 3\0";

pub(super) fn copy_exclusive(
    pending: &Preparation,
    source: &rusqlite::Connection,
    verify: impl FnOnce() -> Result<()>,
) -> Result<()> {
    let destination = pending.path.with_file_name(OUTPUT);
    super::space::require(
        destination.parent().ok_or("Missing database directory")?,
        fs::metadata(&pending.path)?.len(),
    )?;
    let mut input = File::open(&pending.path)?;
    let mut header = [0u8; 16];
    input.read_exact(&mut header)?;
    if &header != SQLITE {
        return Err("Invalid sealed SQLite header".into());
    }
    // Tie interrupted files to this one attempt. Never infer ownership from a
    // common SQLite prefix or the destination filename.
    let tag: [u8; 16] = source.query_row("SELECT randomblob(16)", [], |r| r.get(0))?;
    if tag.starts_with(b"SQLite") {
        return Err("Invalid staging token".into());
    }
    let mut lock = &pending.lock;
    lock.seek(std::io::SeekFrom::End(0))?;
    lock.write_all(&tag)?;
    lock.sync_all()?;
    let mut out = File::create_new(destination)?;
    out.write_all(&tag)?;
    out.sync_all()?;
    if std::io::copy(&mut input, &mut out)? + 16 != input.metadata()?.len() {
        return Err("Incomplete database copy".into());
    }
    out.sync_all()?;
    verify()?;
    out.rewind()?;
    out.write_all(SQLITE)?;
    out.sync_all()?;
    Ok(())
}

// Only reached with our durable preparation marker under the exclusive lock.
// Empty, unrecognized or fully committed destinations are never removed.
pub(super) fn discard_partial(pending: &Preparation) -> Result<()> {
    let mut lock = &pending.lock;
    if lock.metadata()?.len() != (MARKER.len() + 16) as u64 {
        return Ok(());
    }
    let mut tag = [0u8; 16];
    lock.seek(std::io::SeekFrom::Start(MARKER.len() as u64))?;
    lock.read_exact(&mut tag)?;
    let dest = pending.path.with_file_name(OUTPUT);
    if tag.starts_with(b"SQLite") || !regular_file(&pending.path)? || !regular_file(&dest)? {
        return Ok(());
    }
    let mut prefix = Vec::new();
    File::open(&dest)?.take(16).read_to_end(&mut prefix)?;
    if prefix == tag {
        fs::remove_file(dest)?;
    }
    Ok(())
}
