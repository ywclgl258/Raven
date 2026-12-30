//! Acquire before publishing the default runtime, including WorkerFactory.
//! A startup lease covers the gap before SQLite takes its own shared leases.
use crate::{put_int, wire::Reader};
use raven_library::upgrade_gate::default_access;
use std::collections::HashMap;
use std::fs::File;
use std::io::{self, ErrorKind};
use std::path::Path;
use std::sync::{LazyLock, Mutex};

#[derive(Default)]
struct Leases {
    sequence: i32,
    active: HashMap<i32, File>,
}
static LEASES: LazyLock<Mutex<Leases>> = LazyLock::new(Default::default);

fn busy(error: &io::Error) -> bool {
    error.kind() == ErrorKind::WouldBlock || (cfg!(windows) && error.raw_os_error() == Some(32))
}

pub(super) fn run(kind: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    match kind {
        574 => {
            let path = Path::new(r.text()?);
            r.finish()?;
            if !path.is_absolute() || path.file_name()? != "raven.db" {
                return None;
            }
            match default_access(path) {
                Ok(Some(lease)) => {
                    let mut state = LEASES.lock().ok()?;
                    state.sequence = state.sequence.checked_add(1)?;
                    let id = state.sequence;
                    state.active.insert(id, lease);
                    put_int(&mut out, id);
                }
                Err(e) if busy(&e) => {
                    put_int(&mut out, 0);
                    // The caller suspends on IO before rechecking. Never select
                    // an empty settings store on contention.
                    put_int(&mut out, 500);
                }
                _ => put_int(&mut out, -1),
            }
        }
        575 => {
            let id = r.int()?;
            r.finish()?;
            put_int(
                &mut out,
                i32::from(LEASES.lock().ok()?.active.remove(&id).is_some()),
            );
        }
        _ => return None,
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_text;
    use raven_library::upgrade_gate::{freeze, WRITERS};
    use std::fs;

    #[test]
    fn busy_does_not_admit_startup_or_create_databases() -> Result<(), Box<dyn std::error::Error>> {
        let dir = std::env::temp_dir().join(format!("raven-admission-{}", std::process::id()));
        fs::create_dir(&dir)?;
        let db = dir.join("raven.db");
        let mut input = Vec::new();
        put_text(&mut input, db.to_str().ok_or("utf8")?);
        let invoke = || run(574, Reader(&input)).expect("valid request");
        let frozen = freeze(&dir)?;
        let reply = invoke();
        let mut r = Reader(&reply);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(500));
        assert!(!db.exists());
        drop(frozen);
        let first = invoke();
        let second = invoke();
        assert_ne!(first, second);
        assert!(freeze(&dir).is_err());
        assert_eq!(run(575, Reader(&first)), Some(1i32.to_be_bytes().to_vec()));
        assert_eq!(run(575, Reader(&first)), Some(0i32.to_be_bytes().to_vec()));
        assert!(freeze(&dir).is_err());
        assert_eq!(run(575, Reader(&second)), Some(1i32.to_be_bytes().to_vec()));
        drop(freeze(&dir)?);
        fs::write(dir.join(WRITERS), b"unexpected")?;
        assert_eq!(invoke(), (-1i32).to_be_bytes());
        assert_eq!(fs::read(dir.join(WRITERS))?, b"unexpected");
        assert!(!db.exists());
        fs::remove_dir_all(dir)?;
        Ok(())
    }
}
