//! A live file run owns its verified prefix, never the request URLs or headers.
//! Filesystem probes precede the short SQLite transaction. Only a committed
//! transition permits the host to start the next authorized unit.
use super::file_download::{size, valid_name};
use crate::wire::Reader;
use std::collections::{HashMap, VecDeque};
use std::path::Path;
use std::sync::{Arc, LazyLock, Mutex};

pub type Window = VecDeque<(String, i64)>;

pub const MAX_UNITS: usize = 128;
pub const MAX_NAME_BYTES: usize = 4096;

#[derive(Default)]
struct Runs {
    next: i64,
    active: HashMap<i64, Arc<Mutex<FileRun>>>,
}
static RUNS: LazyLock<Mutex<Runs>> = LazyLock::new(Default::default);

#[derive(Debug, PartialEq, Clone, Copy)]
pub(crate) enum Step {
    Fetch = 0,
    Invalid = 1,
    Refill = 2,
    Complete = 3,
    Queue = 4,
}

pub(crate) struct FileRun {
    pub id: String,
    pub kind: String,
    pub created: i64,
    pub folder: String,
    pub storage: String,
    pub total: i32,
    pub expected: Option<i64>,
    pub done: i32,
    pub bytes: i64,
    pub first: bool,
    waiting: Window,
    fetched: bool,
    pending: Option<Step>,
    closed: bool,
}

pub(crate) fn units(r: &mut Reader<'_>) -> Option<Window> {
    let count = r.count()?;
    if count > MAX_UNITS {
        return None;
    }
    (0..count)
        .map(|_| {
            let name = r.text()?;
            let expected = r.long()?;
            if name.len() > MAX_NAME_BYTES {
                return None;
            }
            Some((name.to_owned(), expected))
        })
        .collect()
}

pub fn start_file(
    id: &str,
    kind: &str,
    created: i64,
    folder: &str,
    storage: &str,
    total: i32,
    expected: Option<i64>,
) -> Option<i64> {
    if id.is_empty()
        || id.len() > 16_384
        || !matches!(kind, "AUDIO" | "NOVEL")
        || !matches!(storage, "PRIVATE" | "SHARED")
        || total <= 0
        || expected.is_some_and(|n| n < 0)
        || folder.len() > 4096
        || !Path::new(folder).is_absolute()
    {
        return None;
    }
    let mut runs = RUNS.lock().ok()?;
    if runs.active.len() >= 64 {
        // Backing off tasks keep their manifest, but yield the transfer permit.
        // A full registry is transient and must not be treated as corrupt input.
        return Some(0);
    }
    let job = runs.next.checked_add(1)?;
    runs.next = job;
    runs.active.insert(
        job,
        Arc::new(Mutex::new(FileRun {
            id: id.into(),
            kind: kind.into(),
            created,
            folder: folder.into(),
            storage: storage.into(),
            total,
            expected,
            done: 0,
            bytes: 0,
            first: true,
            waiting: Window::new(),
            fetched: false,
            pending: None,
            closed: false,
        })),
    );
    Some(job)
}

fn find(job: i64) -> Option<Arc<Mutex<FileRun>>> {
    RUNS.lock().ok()?.active.get(&job).cloned()
}

impl FileRun {
    fn probe(&mut self, online: bool, units: Window) -> Option<Step> {
        if self.closed
            || self.pending.is_some()
            || self.waiting.is_empty() == units.is_empty()
            || units.len() > (self.total - self.done) as usize
        {
            return None;
        }
        let folder = Path::new(&self.folder);
        if !std::fs::symlink_metadata(folder).ok()?.is_dir() {
            return None;
        }
        if !units.is_empty() {
            self.waiting = units;
        }
        if !online && !self.fetched {
            return Some(Step::Queue);
        }
        while let Some((name, expected)) = self.waiting.front() {
            let actual = size(folder, name)?;
            if actual <= 0 || (*expected >= 0 && *expected != actual) {
                return Some(if self.fetched {
                    Step::Invalid
                } else if online {
                    Step::Fetch
                } else {
                    Step::Queue
                });
            }
            self.fetched = false;
            self.done += 1;
            self.bytes = self.bytes.saturating_add(actual);
            self.waiting.pop_front();
        }
        Some(if self.done == self.total {
            Step::Complete
        } else if online {
            Step::Refill
        } else {
            Step::Queue
        })
    }
}

pub fn probe_file(job: i64, online: bool, units: Window) -> Option<(i32, i32, bool)> {
    if units.len() > MAX_UNITS
        || units.iter().any(|(name, expected)| {
            !valid_name(name) || name.len() > MAX_NAME_BYTES || *expected < -1
        })
    {
        return None;
    }
    let run = find(job)?;
    let mut run = run.lock().ok()?;
    let step = run.probe(online, units)?;
    run.pending = Some(step);
    Some((step as i32, run.done, run.waiting.is_empty()))
}

pub fn save_file(job: i64, connection: i32, now: i64) -> Option<bool> {
    let run = find(job)?;
    let mut run = run.lock().ok()?;
    let step = run.pending.take()?;
    run.closed = true;
    let applied = run.persist(connection, step, now)?;
    run.closed = !applied || !matches!(step, Step::Fetch | Step::Refill);
    run.first = false;
    run.fetched = step == Step::Fetch;
    Some(applied)
}

pub fn close_file(job: i64) -> Option<bool> {
    Some(RUNS.lock().ok()?.active.remove(&job).is_some())
}
