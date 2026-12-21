//! Versioned dispatch contract for the native core (V2).
#![allow(dead_code)] // JNI 桥接在 P1 下一步接入，当前仅由契约测试驱动。
//!
//! V1 frames stay untouched. V2 adds an explicit version handshake, typed outcomes,
//! cancellation and durable write idempotency so a bad frame is always reported as
//! [Outcome::ProtocolError] instead of returning nothing and letting the host fall back to Kotlin.

use std::collections::{BTreeMap, BTreeSet};
use std::io::{self, Read, Write};
use std::path::{Path, PathBuf};

pub const VERSION: i32 = 2;
pub const MAX_PAYLOAD: usize = 16 << 20;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Outcome {
    Ok = 0,
    Empty = 1,
    Unsupported = 2,
    AuthRequired = 3,
    Challenge = 4,
    Cancelled = 5,
    Timeout = 6,
    NetworkError = 7,
    ParseError = 8,
    StorageError = 9,
    ProtocolError = 10,
}

impl Outcome {
    pub fn from_tag(tag: i32) -> Option<Self> {
        Some(match tag {
            0 => Self::Ok,
            1 => Self::Empty,
            2 => Self::Unsupported,
            3 => Self::AuthRequired,
            4 => Self::Challenge,
            5 => Self::Cancelled,
            6 => Self::Timeout,
            7 => Self::NetworkError,
            8 => Self::ParseError,
            9 => Self::StorageError,
            10 => Self::ProtocolError,
            _ => return None,
        })
    }

    pub fn tag(self) -> i32 {
        self as i32
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Request<'a> {
    pub version: i32,
    pub request_id: i64,
    pub operation: i32,
    pub session_epoch: i64,
    pub route_epoch: i64,
    pub payload: &'a [u8],
}

fn take_int(bytes: &mut &[u8]) -> Option<i32> {
    let (head, rest) = bytes.split_first_chunk::<4>()?;
    *bytes = rest;
    Some(i32::from_be_bytes(*head))
}

fn take_long(bytes: &mut &[u8]) -> Option<i64> {
    let (head, rest) = bytes.split_first_chunk::<8>()?;
    *bytes = rest;
    Some(i64::from_be_bytes(*head))
}

/// Decode one request frame. Every malformed input is a protocol error, never a silent empty result.
pub fn decode_request(frame: &[u8]) -> Result<Request<'_>, Outcome> {
    if frame.is_empty() {
        return Err(Outcome::ProtocolError);
    }
    let mut rest = frame;
    let version = take_int(&mut rest).ok_or(Outcome::ProtocolError)?;
    if version != VERSION {
        return Err(Outcome::ProtocolError);
    }
    let request_id = take_long(&mut rest).ok_or(Outcome::ProtocolError)?;
    if request_id <= 0 {
        return Err(Outcome::ProtocolError);
    }
    let operation = take_int(&mut rest).ok_or(Outcome::ProtocolError)?;
    if operation <= 0 {
        return Err(Outcome::ProtocolError);
    }
    let session_epoch = take_long(&mut rest).ok_or(Outcome::ProtocolError)?;
    let route_epoch = take_long(&mut rest).ok_or(Outcome::ProtocolError)?;
    let length = take_int(&mut rest).ok_or(Outcome::ProtocolError)?;
    let length = usize::try_from(length).map_err(|_| Outcome::ProtocolError)?;
    if length > MAX_PAYLOAD || length != rest.len() {
        return Err(Outcome::ProtocolError);
    }
    Ok(Request {
        version,
        request_id,
        operation,
        session_epoch,
        route_epoch,
        payload: rest,
    })
}

pub fn encode_request(request: &Request<'_>) -> Vec<u8> {
    let mut out = Vec::with_capacity(40 + request.payload.len());
    out.extend_from_slice(&request.version.to_be_bytes());
    out.extend_from_slice(&request.request_id.to_be_bytes());
    out.extend_from_slice(&request.operation.to_be_bytes());
    out.extend_from_slice(&request.session_epoch.to_be_bytes());
    out.extend_from_slice(&request.route_epoch.to_be_bytes());
    out.extend_from_slice(&(request.payload.len() as i32).to_be_bytes());
    out.extend_from_slice(request.payload);
    out
}

/// Encode one result frame: version, request id, outcome tag and length-prefixed payload.
pub fn encode_result(request_id: i64, outcome: Outcome, payload: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(20 + payload.len());
    out.extend_from_slice(&VERSION.to_be_bytes());
    out.extend_from_slice(&request_id.to_be_bytes());
    out.extend_from_slice(&outcome.tag().to_be_bytes());
    out.extend_from_slice(&(payload.len() as i32).to_be_bytes());
    out.extend_from_slice(payload);
    out
}

pub fn decode_result(frame: &[u8]) -> Result<(i64, Outcome, &[u8]), Outcome> {
    let mut rest = frame;
    if take_int(&mut rest) != Some(VERSION) {
        return Err(Outcome::ProtocolError);
    }
    let request_id = take_long(&mut rest).ok_or(Outcome::ProtocolError)?;
    let outcome = Outcome::from_tag(take_int(&mut rest).ok_or(Outcome::ProtocolError)?)
        .ok_or(Outcome::ProtocolError)?;
    let length = take_int(&mut rest).ok_or(Outcome::ProtocolError)?;
    let length = usize::try_from(length).map_err(|_| Outcome::ProtocolError)?;
    if length != rest.len() {
        return Err(Outcome::ProtocolError);
    }
    Ok((request_id, outcome, rest))
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Completion {
    Delivered,
    Stale,
    Unknown,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Cancel {
    Cancelled,
    AlreadyFinished,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WriteResult {
    Applied,
    AlreadyApplied,
    NotInflight,
}

/// Durable record of applied write keys. Survives a process restart.
pub trait WriteJournal {
    fn contains(&self, key: &str) -> bool;
    fn record(&mut self, key: &str) -> io::Result<()>;
}

#[derive(Debug, Default)]
pub struct MemoryJournal {
    keys: BTreeSet<String>,
}

impl WriteJournal for MemoryJournal {
    fn contains(&self, key: &str) -> bool {
        self.keys.contains(key)
    }

    fn record(&mut self, key: &str) -> io::Result<()> {
        self.keys.insert(key.to_owned());
        Ok(())
    }
}

/// Append-only journal: one key per line, synced before the caller reports success.
pub struct FileJournal {
    path: PathBuf,
    keys: BTreeSet<String>,
}

impl FileJournal {
    pub fn open(path: &Path) -> io::Result<Self> {
        let mut keys = BTreeSet::new();
        match std::fs::File::open(path) {
            Ok(mut file) => {
                let mut text = String::new();
                file.read_to_string(&mut text)?;
                for line in text.lines() {
                    if !line.is_empty() {
                        keys.insert(line.to_owned());
                    }
                }
            }
            Err(error) if error.kind() == io::ErrorKind::NotFound => {}
            Err(error) => return Err(error),
        }
        Ok(Self {
            path: path.to_path_buf(),
            keys,
        })
    }
}

impl WriteJournal for FileJournal {
    fn contains(&self, key: &str) -> bool {
        self.keys.contains(key)
    }

    fn record(&mut self, key: &str) -> io::Result<()> {
        if self.keys.contains(key) {
            return Ok(());
        }
        if let Some(parent) = self.path.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let mut file = std::fs::OpenOptions::new()
            .create(true)
            .append(true)
            .open(&self.path)?;
        writeln!(file, "{key}")?;
        file.sync_data()?;
        self.keys.insert(key.to_owned());
        Ok(())
    }
}

struct Pending {
    session_epoch: i64,
    route_epoch: i64,
    idempotency: Option<String>,
}

pub struct Dispatcher {
    session_epoch: i64,
    route_epoch: i64,
    inflight: BTreeMap<i64, Pending>,
    journal: Box<dyn WriteJournal>,
}

impl Dispatcher {
    pub fn new(session_epoch: i64, route_epoch: i64, journal: Box<dyn WriteJournal>) -> Self {
        Self {
            session_epoch,
            route_epoch,
            inflight: BTreeMap::new(),
            journal,
        }
    }

    /// A new session or route generation invalidates everything still in flight.
    pub fn advance_epochs(&mut self, session_epoch: i64, route_epoch: i64) {
        self.session_epoch = session_epoch;
        self.route_epoch = route_epoch;
    }

    pub fn begin(
        &mut self,
        request: &Request<'_>,
        idempotency: Option<String>,
    ) -> Result<(), Outcome> {
        if request.version != VERSION {
            return Err(Outcome::ProtocolError);
        }
        if request.session_epoch != self.session_epoch || request.route_epoch != self.route_epoch {
            return Err(Outcome::Cancelled);
        }
        if self.inflight.contains_key(&request.request_id) {
            return Err(Outcome::ProtocolError);
        }
        self.inflight.insert(
            request.request_id,
            Pending {
                session_epoch: request.session_epoch,
                route_epoch: request.route_epoch,
                idempotency,
            },
        );
        Ok(())
    }

    /// Complete an in-flight request. Results from an older session or route generation are
    /// discarded and reported as [Completion::Stale]; they never reach the new session.
    pub fn complete(&mut self, request_id: i64, outcome: Outcome) -> Completion {
        let Some(pending) = self.inflight.get(&request_id) else {
            return Completion::Unknown;
        };
        let fresh =
            pending.session_epoch == self.session_epoch && pending.route_epoch == self.route_epoch;
        let _ = outcome;
        if !fresh {
            self.inflight.remove(&request_id);
            return Completion::Stale;
        }
        self.inflight.remove(&request_id);
        Completion::Delivered
    }

    pub fn cancel(&mut self, request_id: i64) -> Cancel {
        match self.inflight.remove(&request_id) {
            Some(_) => Cancel::Cancelled,
            None => Cancel::AlreadyFinished,
        }
    }

    /// Apply one write at most once. A repeated key (same process or after restart) is
    /// reported as [WriteResult::AlreadyApplied] and the closure never runs again.
    pub fn apply_write(
        &mut self,
        request_id: i64,
        key: &str,
        apply: impl FnOnce() -> bool,
    ) -> WriteResult {
        let Some(pending) = self.inflight.get(&request_id) else {
            return WriteResult::NotInflight;
        };
        if pending.session_epoch != self.session_epoch || pending.route_epoch != self.route_epoch {
            self.inflight.remove(&request_id);
            return WriteResult::NotInflight;
        }
        if self.journal.contains(key) {
            self.inflight.remove(&request_id);
            return WriteResult::AlreadyApplied;
        }
        if !apply() {
            return WriteResult::NotInflight;
        }
        let _ = self.journal.record(key);
        self.inflight.remove(&request_id);
        WriteResult::Applied
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn request(id: i64, session: i64, route: i64) -> Vec<u8> {
        encode_request(&Request {
            version: VERSION,
            request_id: id,
            operation: 1,
            session_epoch: session,
            route_epoch: route,
            payload: b"body",
        })
    }

    #[test]
    fn stale_result_is_discarded() {
        let mut dispatcher = Dispatcher::new(1, 1, Box::new(MemoryJournal::default()));
        let first = request(1, 1, 1);
        let decoded = decode_request(&first).expect("valid frame");
        assert_eq!(dispatcher.begin(&decoded, None), Ok(()));

        dispatcher.advance_epochs(2, 1);
        assert_eq!(dispatcher.complete(1, Outcome::Ok), Completion::Stale);

        let second = request(2, 2, 1);
        let decoded = decode_request(&second).expect("valid frame");
        assert_eq!(dispatcher.begin(&decoded, None), Ok(()));
        assert_eq!(dispatcher.complete(2, Outcome::Ok), Completion::Delivered);
        assert_eq!(dispatcher.complete(99, Outcome::Ok), Completion::Unknown);
    }

    #[test]
    fn write_is_not_replayed() {
        let path =
            std::env::temp_dir().join(format!("raven-write-journal-{}.txt", std::process::id()));
        let _ = std::fs::remove_file(&path);
        let mut applied = 0;

        {
            let journal = FileJournal::open(&path).expect("open journal");
            let mut dispatcher = Dispatcher::new(1, 1, Box::new(journal));
            let frame = request(10, 1, 1);
            let decoded = decode_request(&frame).expect("valid frame");
            assert_eq!(
                dispatcher.begin(&decoded, Some("favorite:hanime1:42".into())),
                Ok(())
            );
            let result = dispatcher.apply_write(10, "favorite:hanime1:42", || {
                applied += 1;
                true
            });
            assert_eq!(result, WriteResult::Applied);

            let frame = request(11, 1, 1);
            let decoded = decode_request(&frame).expect("valid frame");
            assert_eq!(
                dispatcher.begin(&decoded, Some("favorite:hanime1:42".into())),
                Ok(())
            );
            let result = dispatcher.apply_write(11, "favorite:hanime1:42", || {
                applied += 1;
                true
            });
            assert_eq!(result, WriteResult::AlreadyApplied);
            assert_eq!(applied, 1);
        }

        // A fresh process reopens the same journal and must still refuse the replay.
        let journal = FileJournal::open(&path).expect("reopen journal");
        let mut restarted = Dispatcher::new(1, 1, Box::new(journal));
        let frame = request(12, 1, 1);
        let decoded = decode_request(&frame).expect("valid frame");
        assert_eq!(
            restarted.begin(&decoded, Some("favorite:hanime1:42".into())),
            Ok(())
        );
        let result = restarted.apply_write(12, "favorite:hanime1:42", || {
            applied += 1;
            true
        });
        assert_eq!(result, WriteResult::AlreadyApplied);
        assert_eq!(applied, 1);
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn bad_frame_never_falls_back() {
        let valid = request(7, 1, 1);
        assert_eq!(decode_request(&[]), Err(Outcome::ProtocolError));
        assert_eq!(
            decode_request(&valid[..valid.len() - 1]),
            Err(Outcome::ProtocolError)
        );
        let mut trailing = valid.clone();
        trailing.push(0);
        assert_eq!(decode_request(&trailing), Err(Outcome::ProtocolError));

        let mut old = valid.clone();
        old[..4].copy_from_slice(&1i32.to_be_bytes());
        assert_eq!(decode_request(&old), Err(Outcome::ProtocolError));

        let mut overflow = valid.clone();
        overflow[..4].copy_from_slice(&VERSION.to_be_bytes());
        let length_at = 4 + 8 + 4 + 8 + 8;
        overflow[length_at..length_at + 4].copy_from_slice(&(-1i32).to_be_bytes());
        assert_eq!(decode_request(&overflow), Err(Outcome::ProtocolError));

        let mut zero_id = valid.clone();
        zero_id[4..12].copy_from_slice(&0i64.to_be_bytes());
        assert_eq!(decode_request(&zero_id), Err(Outcome::ProtocolError));

        let mut zero_operation = valid.clone();
        zero_operation[12..16].copy_from_slice(&0i32.to_be_bytes());
        assert_eq!(decode_request(&zero_operation), Err(Outcome::ProtocolError));

        let encoded = encode_result(7, Outcome::ProtocolError, &[]);
        let (id, outcome, payload) = decode_result(&encoded).expect("decodable result");
        assert_eq!((id, outcome, payload), (7, Outcome::ProtocolError, &[][..]));
        assert_eq!(
            decode_result(&encoded[..encoded.len() - 1]),
            Err(Outcome::ProtocolError)
        );
    }
}
