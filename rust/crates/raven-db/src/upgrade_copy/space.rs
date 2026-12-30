//! Reject impossible copies before filling the filesystem. No reservation
//! survives this check, so SQLite and I/O failures remain authoritative.
use super::Result;
use rusqlite::Connection;
use std::path::Path;

pub(super) fn logical_bytes(db: &Connection) -> Result<u64> {
    let pages: i64 = db.query_row("PRAGMA page_count", [], |r| r.get(0))?;
    let size: i64 = db.query_row("PRAGMA page_size", [], |r| r.get(0))?;
    u64::try_from(pages)?
        .checked_mul(u64::try_from(size)?)
        .ok_or_else(|| "Database size overflow".into())
}

#[cfg(unix)]
fn available(path: &Path) -> Result<u64> {
    let stat = rustix::fs::statvfs(path)?;
    let unit = if stat.f_frsize > 0 {
        stat.f_frsize
    } else {
        stat.f_bsize
    };
    Ok(stat.f_bavail.saturating_mul(unit))
}

#[cfg(windows)]
fn available(path: &Path) -> Result<u64> {
    use std::os::windows::ffi::OsStrExt;
    use std::ptr::null_mut;
    use windows_sys::Win32::Storage::FileSystem::GetDiskFreeSpaceExW;
    let directory: Vec<u16> = path.as_os_str().encode_wide().chain([0]).collect();
    let mut bytes = 0;
    // SAFETY: directory is NUL terminated and bytes is a writable u64.
    // Only the free space available to this caller is requested.
    if unsafe { GetDiskFreeSpaceExW(directory.as_ptr(), &mut bytes, null_mut(), null_mut()) } == 0 {
        return Err(std::io::Error::last_os_error().into());
    }
    Ok(bytes)
}

pub(super) fn require(dir: &Path, needed: u64) -> Result<()> {
    let free = available(dir)?;
    if free < needed {
        return Err(format!("Insufficient storage for database copy: need at least {needed} bytes, available {free}").into());
    }
    Ok(())
}
