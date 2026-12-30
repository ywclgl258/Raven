//! The default JNI and UniFFI libraries each embed SQLite. SQLite's own
//! process-wide record locks cannot arbitrate these separate copies.
use std::fs::{self, File, OpenOptions};
use std::io::{self, ErrorKind};
use std::path::Path;

pub const WRITERS: &str = ".raven-v20.writers.lock";

fn acquire(dir: &Path, exclusive: bool) -> io::Result<File> {
    let path = dir.join(WRITERS);
    match fs::symlink_metadata(&path) {
        Ok(m) if !m.is_file() || m.len() != 0 => {
            return Err(io::Error::new(
                ErrorKind::InvalidData,
                "Unexpected writer lock file",
            ))
        }
        Err(e) if e.kind() != ErrorKind::NotFound => return Err(e),
        _ => {}
    }
    let mut options = OpenOptions::new();
    options.read(true).write(true).create(true).truncate(false);
    #[cfg(windows)]
    {
        use std::os::windows::fs::OpenOptionsExt;
        // Never share deletion. The exclusive handle also denies read/write.
        options.share_mode(if exclusive { 0 } else { 3 });
    }
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        options.custom_flags(rustix::fs::OFlags::NOFOLLOW.bits() as i32);
    }
    let lock = options.open(path)?;
    #[cfg(unix)]
    {
        use rustix::fs::{flock, FlockOperation};
        flock(
            &lock,
            if exclusive {
                FlockOperation::NonBlockingLockExclusive
            } else {
                FlockOperation::NonBlockingLockShared
            },
        )?;
    }
    #[cfg(not(any(unix, windows)))]
    return Err(io::Error::new(
        ErrorKind::Unsupported,
        "Missing writer lock implementation",
    ));
    Ok(lock)
}

/// Acquire before inspecting the Room identity or touching any recovery file.
/// Keep this handle until the last SQLite handle for the connection closes.
pub fn default_access(path: &Path) -> io::Result<Option<File>> {
    let Some(name) = path.file_name() else {
        return Ok(None);
    };
    if name.eq_ignore_ascii_case(WRITERS) {
        return Err(io::Error::new(
            ErrorKind::InvalidInput,
            "Reserved writer lock path",
        ));
    }
    if name.eq_ignore_ascii_case("raven.db") || name.eq_ignore_ascii_case("raven_preferences.db") {
        return acquire(path.parent().unwrap_or(Path::new(".")), false).map(Some);
    }
    Ok(None)
}

/// The caller keeps this lease while validating or adopting its v21 copy.
pub fn freeze(dir: &Path) -> io::Result<File> {
    acquire(dir, true)
}
