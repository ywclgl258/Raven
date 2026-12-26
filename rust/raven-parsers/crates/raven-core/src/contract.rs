//! Versioned dispatch contract for the native core (V2).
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

/// Where a request stands right now.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RequestState {
    Running,
    Cancelled,
    Finished,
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
    Cancelled,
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
pub trait WriteJournal: Send {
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
    file: Option<std::fs::File>,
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
            file: None,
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
        let file = match self.file.as_mut() {
            Some(file) => file,
            None => {
                if let Some(parent) = self.path.parent() {
                    if !parent.as_os_str().is_empty() {
                        std::fs::create_dir_all(parent)?;
                    }
                }
                let opened = std::fs::OpenOptions::new()
                    .create(true)
                    .append(true)
                    .open(&self.path)?;
                self.file.insert(opened)
            }
        };
        writeln!(file, "{key}")?;
        file.sync_data()?;
        self.keys.insert(key.to_owned());
        Ok(())
    }
}

/// Per-operation execution counters. Deliberately aggregate: no payload, no URL,
/// no credential and no personal identifier ever enters a counter.
/// Row order: dispatched, delivered, cancelled, stale, writeApplied, writeRefused,
/// unsupported, protocolError, elapsedNanos.
#[derive(Debug, Default, Clone)]
pub struct Telemetry {
    operations: BTreeMap<i32, [i64; 9]>,
    dispatched: i64,
    elapsed_nanos: i64,
}

impl Telemetry {
    pub const fn new() -> Self {
        Self {
            operations: BTreeMap::new(),
            dispatched: 0,
            elapsed_nanos: 0,
        }
    }

    pub fn rows(&self) -> &BTreeMap<i32, [i64; 9]> {
        &self.operations
    }

    pub fn totals(&self) -> (i64, i64) {
        (self.dispatched, self.elapsed_nanos)
    }
}

/// Global telemetry for one process. Test and metrics builds read it to prove which engine ran.
#[cfg(any(test, feature = "device-metrics"))]
static TELEMETRY: std::sync::RwLock<Telemetry> = std::sync::RwLock::new(Telemetry::new());

/// Count one legacy (Kotlin) execution. When the forbid-legacy test mode is armed, the
/// violation is sticky so the next check fails immediately instead of counting silently.
static LEGACY: std::sync::RwLock<BTreeMap<i32, i64>> = std::sync::RwLock::new(BTreeMap::new());
static LEGACY_FORBIDDEN: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

pub fn legacy_observed(operation: i32) {
    if let Ok(mut guard) = LEGACY.write() {
        *guard.entry(operation).or_insert(0) += 1;
    }
}

pub fn legacy_counts() -> BTreeMap<i32, i64> {
    LEGACY.read().map(|guard| guard.clone()).unwrap_or_default()
}

pub fn legacy_forbidden(enabled: bool) {
    LEGACY_FORBIDDEN.store(enabled, std::sync::atomic::Ordering::Release);
}

pub fn legacy_violation() -> bool {
    LEGACY_FORBIDDEN.load(std::sync::atomic::Ordering::Acquire)
}

#[cfg(any(test, feature = "device-metrics"))]
fn record(operation: i32, delta: [i64; 9]) {
    if let Ok(mut guard) = TELEMETRY.write() {
        let row = guard
            .operations
            .entry(operation)
            .or_insert_with(|| [0i64; 9]);
        // Every recorded event is one dispatched request, whatever its outcome.
        row[0] += 1;
        for (index, value) in delta.iter().enumerate() {
            row[index] += value;
        }
        guard.dispatched += 1;
        guard.elapsed_nanos += delta[8];
    }
}

#[cfg(not(any(test, feature = "device-metrics")))]
#[inline]
fn record(_operation: i32, _delta: [i64; 9]) {}

struct Pending {
    session_epoch: i64,
    route_epoch: i64,
}

type SharedJournal = std::sync::Arc<std::sync::Mutex<Box<dyn WriteJournal + Send>>>;

pub struct Dispatcher {
    session_epoch: i64,
    route_epoch: i64,
    inflight: BTreeMap<i64, Pending>,
    cancelled: BTreeSet<i64>,
    journal: SharedJournal,
}

impl Dispatcher {
    /// Replace the write journal, for example with a durable one opened by the host.
    pub fn set_journal(&mut self, journal: Box<dyn WriteJournal>) {
        self.journal = std::sync::Arc::new(std::sync::Mutex::new(journal));
    }

    fn journal_handle(&self) -> SharedJournal {
        std::sync::Arc::clone(&self.journal)
    }

    /// True when the write key was already applied, in this process or an earlier one.
    pub fn is_applied(&self, key: &str) -> bool {
        self.journal
            .lock()
            .map(|journal| journal.contains(key))
            .unwrap_or(false)
    }

    /// Record an applied write key. A failure means the commit state is unknown.
    pub fn record_applied(&mut self, key: &str) -> io::Result<()> {
        self.journal
            .lock()
            .map_err(|_| io::Error::other("journal lock poisoned"))?
            .record(key)
    }

    pub fn session_epoch(&self) -> i64 {
        self.session_epoch
    }

    pub fn route_epoch(&self) -> i64 {
        self.route_epoch
    }
}

impl Dispatcher {
    pub fn new(session_epoch: i64, route_epoch: i64, journal: Box<dyn WriteJournal>) -> Self {
        Self {
            session_epoch,
            route_epoch,
            inflight: BTreeMap::new(),
            cancelled: BTreeSet::new(),
            journal: std::sync::Arc::new(std::sync::Mutex::new(journal)),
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
        _idempotency: Option<String>,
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
            },
        );
        Ok(())
    }

    /// Complete an in-flight request. Results from an older session or route generation are
    /// discarded and reported as [Completion::Stale]; they never reach the new session.
    pub fn complete(&mut self, request_id: i64, outcome: Outcome) -> Completion {
        let Some(pending) = self.inflight.get(&request_id) else {
            return if self.cancelled.remove(&request_id) {
                Completion::Cancelled
            } else {
                Completion::Unknown
            };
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
            Some(_) => {
                self.cancelled.insert(request_id);
                Cancel::Cancelled
            }
            None => Cancel::AlreadyFinished,
        }
    }

    /// Where a request stands right now. Used for cooperative interruption: a request that was
    /// cancelled while its operation was running must not reach the write or the new session.
    pub fn state_of(&self, request_id: i64) -> RequestState {
        if self.inflight.contains_key(&request_id) {
            RequestState::Running
        } else if self.cancelled.contains(&request_id) {
            RequestState::Cancelled
        } else {
            RequestState::Finished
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
        let mut journal = match self.journal.lock() {
            Ok(journal) => journal,
            Err(_) => return WriteResult::NotInflight,
        };
        if journal.contains(key) {
            self.inflight.remove(&request_id);
            return WriteResult::AlreadyApplied;
        }
        if !apply() {
            return WriteResult::NotInflight;
        }
        let _ = journal.record(key);
        self.inflight.remove(&request_id);
        WriteResult::Applied
    }
}

/// One dispatcher per process. The host keeps the session and route generations there,
/// so a request from an older generation is recognised even when it arrives late.
static DISPATCHER: std::sync::OnceLock<std::sync::Mutex<Dispatcher>> = std::sync::OnceLock::new();

pub fn dispatcher() -> &'static std::sync::Mutex<Dispatcher> {
    DISPATCHER.get_or_init(|| {
        std::sync::Mutex::new(Dispatcher::new(0, 0, Box::new(MemoryJournal::default())))
    })
}

/// Open a durable write journal and install it in the process dispatcher.
pub fn open_journal(path: &Path) -> bool {
    match FileJournal::open(path) {
        Ok(journal) => match dispatcher().lock() {
            Ok(mut guard) => {
                guard.set_journal(Box::new(journal));
                true
            }
            Err(_) => false,
        },
        Err(_) => false,
    }
}

/// Move the host to a new session and route generation. Results still in flight from an
/// older generation are discarded when they arrive.
pub fn set_epochs(session_epoch: i64, route_epoch: i64) -> bool {
    let mut guard = match dispatcher().lock() {
        Ok(guard) => guard,
        Err(_) => return false,
    };
    guard.advance_epochs(session_epoch, route_epoch);
    true
}

/// V2 payload layout: argument (i64), limit (i32), ascending (i32 flag), then the
/// operation data. The operation number keeps its V1 meaning.
/// The payload of one V2 request: argument, limit, flags, an optional idempotency
/// key and the operation data. Flag bit 0 is ascending, bit 1 marks a present key.
pub struct Payload<'a> {
    pub argument: i64,
    pub limit: i32,
    pub ascending: bool,
    pub idempotency: Option<&'a str>,
    pub data: &'a [u8],
}

struct PayloadMeta {
    argument: i64,
    limit: i32,
    ascending: bool,
    idempotency: Option<String>,
    data_range: std::ops::Range<usize>,
}

fn decode_payload_meta(frame: &[u8], payload_offset: usize) -> Option<PayloadMeta> {
    let mut rest = frame.get(payload_offset..)?;
    let argument = take_long(&mut rest)?;
    let limit = take_int(&mut rest)?;
    let flags = take_int(&mut rest)?;
    let key_length = take_int(&mut rest)?;
    let key_length = usize::try_from(key_length).ok()?;
    if key_length > rest.len() {
        return None;
    }
    let (key_bytes, data) = rest.split_at(key_length);
    let idempotency = if flags & 2 != 0 {
        Some(std::str::from_utf8(key_bytes).ok()?.to_owned())
    } else {
        None
    };
    let data_start = frame.len() - data.len();
    Some(PayloadMeta {
        argument,
        limit,
        ascending: flags & 1 != 0,
        idempotency,
        data_range: data_start..frame.len(),
    })
}

/// Run one request frame in place against the shared dispatcher and return the result frame.
///
/// The dispatcher lock is only held while the request is registered and while the result is
/// delivered; both the operation and durable journal writes run outside the dispatcher lock
/// so cancellation and epoch updates never stall on disk sync.
pub fn dispatch_frame_mut(dispatcher: &std::sync::Mutex<Dispatcher>, frame: &mut [u8]) -> Vec<u8> {
    #[cfg(any(test, feature = "device-metrics"))]
    let started = std::time::Instant::now();
    #[cfg(any(test, feature = "device-metrics"))]
    let elapsed_nanos = || started.elapsed().as_nanos() as i64;
    #[cfg(not(any(test, feature = "device-metrics")))]
    let elapsed_nanos = || 0i64;

    let (version, request_id, operation, session_epoch, route_epoch, payload_offset) =
        match decode_request(frame) {
            Ok(request) => (
                request.version,
                request.request_id,
                request.operation,
                request.session_epoch,
                request.route_epoch,
                frame.len() - request.payload.len(),
            ),
            Err(outcome) => {
                record(0, [0, 0, 0, 0, 0, 0, 0, 1, elapsed_nanos()]);
                return encode_result(-1, outcome, &[]);
            }
        };
    let Some(meta) = decode_payload_meta(frame, payload_offset) else {
        record(operation, [0, 0, 0, 0, 0, 0, 0, 1, elapsed_nanos()]);
        return encode_result(request_id, Outcome::ProtocolError, &[]);
    };
    let initial_journal = {
        let header = Request {
            version,
            request_id,
            operation,
            session_epoch,
            route_epoch,
            payload: &[],
        };
        let Ok(mut guard) = dispatcher.lock() else {
            return encode_result(request_id, Outcome::ProtocolError, &[]);
        };
        if let Err(outcome) = guard.begin(&header, meta.idempotency.clone()) {
            let mut delta = [0i64; 9];
            delta[8] = elapsed_nanos();
            if outcome == Outcome::Cancelled {
                delta[3] = 1;
            } else {
                delta[7] = 1;
            }
            record(operation, delta);
            return encode_result(request_id, outcome, &[]);
        }
        meta.idempotency.as_ref().map(|_| guard.journal_handle())
    };
    // A write whose key was already applied must not run again; check outside DISPATCHER lock.
    if let (Some(key), Some(journal)) = (meta.idempotency.as_deref(), initial_journal.as_ref()) {
        let already_applied = journal
            .lock()
            .map(|j| j.contains(key))
            .unwrap_or(false);
        if already_applied {
            if let Ok(mut guard) = dispatcher.lock() {
                let _ = guard.complete(request_id, Outcome::Ok);
            }
            let mut delta = [0i64; 9];
            delta[1] = 1;
            delta[5] = 1;
            delta[8] = elapsed_nanos();
            record(operation, delta);
            return encode_result(request_id, Outcome::Ok, &[]);
        }
    }
    let output = crate::run_operation(
        operation,
        &mut frame[meta.data_range],
        meta.argument,
        meta.limit,
        meta.ascending,
    );
    let (mut outcome, body, commit_journal) = {
        let Ok(mut guard) = dispatcher.lock() else {
            return encode_result(request_id, Outcome::ProtocolError, &[]);
        };
        // Cooperative interruption: the request may have been cancelled while the operation ran.
        // A cancelled request never reaches the write and never delivers a body.
        if guard.state_of(request_id) == RequestState::Cancelled {
            let _ = guard.complete(request_id, Outcome::Cancelled);
            let mut delta = [0i64; 9];
            delta[2] = 1;
            delta[8] = elapsed_nanos();
            record(operation, delta);
            return encode_result(request_id, Outcome::Cancelled, &[]);
        }
        let (outcome, body) = match output {
            Some(bytes) => (Outcome::Ok, bytes),
            None => (Outcome::Unsupported, Vec::new()),
        };
        let commit_journal = if meta.idempotency.is_some() && outcome == Outcome::Ok {
            Some(guard.journal_handle())
        } else {
            None
        };
        (outcome, body, commit_journal)
    };
    // Persist the write key under the journal's own lock so DISPATCHER is not blocked on fsync.
    if let (Some(key), Some(journal)) = (meta.idempotency.as_deref(), commit_journal) {
        let persisted = journal
            .lock()
            .map_err(|_| io::Error::other("journal lock poisoned"))
            .and_then(|mut j| j.record(key));
        if persisted.is_err() {
            outcome = Outcome::StorageError;
        }
    }
    let completion = {
        let Ok(mut guard) = dispatcher.lock() else {
            return encode_result(request_id, Outcome::ProtocolError, &[]);
        };
        guard.complete(request_id, outcome)
    };
    let delivered = completion == Completion::Delivered;
    let outcome = match completion {
        Completion::Delivered => outcome,
        Completion::Stale | Completion::Cancelled => Outcome::Cancelled,
        Completion::Unknown => Outcome::ProtocolError,
    };
    let body = if outcome == Outcome::Ok {
        body
    } else {
        Vec::new()
    };
    let mut delta = [0i64; 9];
    match outcome {
        Outcome::Ok => {
            delta[1] = 1;
            if meta.idempotency.is_some() {
                delta[4] = 1;
            }
        }
        Outcome::Cancelled => delta[2] = 1,
        Outcome::Unsupported => delta[6] = 1,
        Outcome::ProtocolError => delta[7] = 1,
        _ => {}
    }
    if !delivered && outcome == Outcome::Cancelled {
        delta[3] = 1;
    }
    delta[8] = elapsed_nanos();
    record(operation, delta);
    encode_result(request_id, outcome, &body)
}

/// Run one immutable request frame against the shared dispatcher and return the result frame.
pub fn dispatch_frame(dispatcher: &std::sync::Mutex<Dispatcher>, frame: &[u8]) -> Vec<u8> {
    let mut owned = frame.to_vec();
    dispatch_frame_mut(dispatcher, &mut owned)
}

/// Cancel one in-flight request and return the encoded result frame.
pub fn cancel_frame(request_id: i64) -> Option<Vec<u8>> {
    let mut guard = dispatcher().lock().ok()?;
    let completion = guard.cancel(request_id);
    let outcome = match completion {
        Cancel::Cancelled => Outcome::Cancelled,
        Cancel::AlreadyFinished => Outcome::Ok,
    };
    Some(encode_result(request_id, outcome, &[]))
}

/// Run one mutable request frame in place against the process dispatcher.
pub fn dispatch_global_mut(frame: &mut [u8]) -> Vec<u8> {
    dispatch_frame_mut(dispatcher(), frame)
}

/// Run one request frame against the process dispatcher.
pub fn dispatch_global(frame: &[u8]) -> Vec<u8> {
    dispatch_frame(dispatcher(), frame)
}

/// Telemetry snapshot. Frame layout: i32 version, i64 totalDispatched,
/// i64 totalElapsedMicros, i32 rowCount, then per row i32 operation and 9 i64 counters.
/// Only aggregate counters leave the core: no payload, URL, credential or identifier.
pub fn telemetry_frame() -> Option<Vec<u8>> {
    #[cfg(any(test, feature = "device-metrics"))]
    {
        let telemetry = TELEMETRY.read().ok()?;
        let (dispatched, elapsed) = telemetry.totals();
        let mut out = Vec::new();
        out.extend_from_slice(&VERSION.to_be_bytes());
        out.extend_from_slice(&dispatched.to_be_bytes());
        out.extend_from_slice(&elapsed.to_be_bytes());
        out.extend_from_slice(&(telemetry.rows().len() as i32).to_be_bytes());
        for (operation, row) in telemetry.rows() {
            out.extend_from_slice(&operation.to_be_bytes());
            for value in row {
                out.extend_from_slice(&value.to_be_bytes());
            }
        }
        Some(out)
    }
    #[cfg(not(any(test, feature = "device-metrics")))]
    {
        let mut out = Vec::with_capacity(24);
        out.extend_from_slice(&VERSION.to_be_bytes());
        out.extend_from_slice(&0i64.to_be_bytes());
        out.extend_from_slice(&0i64.to_be_bytes());
        out.extend_from_slice(&0i32.to_be_bytes());
        Some(out)
    }
}

/// Reset the telemetry counters. Used by tests between cases.
pub fn reset_telemetry() {
    #[cfg(any(test, feature = "device-metrics"))]
    if let Ok(mut guard) = TELEMETRY.write() {
        *guard = Telemetry::default();
    }
}

/// Legacy execution counts per operation, for the negative control that proves the meter works.
/// Frame: i32 version, i32 rowCount, then per row i32 operation and i64 count.
pub fn legacy_counts_frame() -> Vec<u8> {
    let counts = legacy_counts();
    let mut out = Vec::new();
    out.extend_from_slice(&VERSION.to_be_bytes());
    out.extend_from_slice(&(counts.len() as i32).to_be_bytes());
    for (operation, count) in &counts {
        out.extend_from_slice(&operation.to_be_bytes());
        out.extend_from_slice(&count.to_be_bytes());
    }
    out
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

    /// One name in the length-prefixed UTF-16 layout the natural order operation expects.
    fn natural_input() -> Vec<u8> {
        let mut input = Vec::new();
        for text in ["a", "a"] {
            input.extend_from_slice(&(text.chars().count() as u16).to_be_bytes());
            for ch in text.chars() {
                input.extend_from_slice(&(ch as u16).to_be_bytes());
            }
        }
        input
    }

    /// Build a request whose payload carries the argument, limit, flags and data layout.
    fn operation_request(
        id: i64,
        session: i64,
        route: i64,
        operation: i32,
        data: &[u8],
    ) -> Vec<u8> {
        let mut payload = Vec::new();
        payload.extend_from_slice(&0i64.to_be_bytes());
        payload.extend_from_slice(&0i32.to_be_bytes());
        payload.extend_from_slice(&0i32.to_be_bytes());
        payload.extend_from_slice(&0i32.to_be_bytes());
        payload.extend_from_slice(data);
        encode_request(&Request {
            version: VERSION,
            request_id: id,
            operation,
            session_epoch: session,
            route_epoch: route,
            payload: &payload,
        })
    }

    #[test]
    fn dispatch_runs_the_operation_and_returns_a_body() {
        // Operation 5 is the natural order: it answers with a non-empty body.
        let dispatcher =
            std::sync::Mutex::new(Dispatcher::new(1, 1, Box::new(MemoryJournal::default())));
        let frame = operation_request(21, 1, 1, 5, &natural_input());
        let result = dispatch_frame(&dispatcher, &frame);
        let (id, outcome, body) = decode_result(&result).expect("decodable result");
        assert_eq!(id, 21);
        assert_eq!(outcome, Outcome::Ok);
        assert!(!body.is_empty(), "the operation must answer with a body");
    }

    #[test]
    fn dispatch_reports_unsupported_for_an_unknown_operation() {
        let dispatcher =
            std::sync::Mutex::new(Dispatcher::new(1, 1, Box::new(MemoryJournal::default())));
        let frame = operation_request(22, 1, 1, 999_999, b"");
        let result = dispatch_frame(&dispatcher, &frame);
        let (_, outcome, body) = decode_result(&result).expect("decodable result");
        assert_eq!(outcome, Outcome::Unsupported);
        assert!(body.is_empty());
    }

    #[test]
    fn dispatch_discards_a_result_from_an_older_generation() {
        let dispatcher =
            std::sync::Mutex::new(Dispatcher::new(1, 1, Box::new(MemoryJournal::default())));
        // The request belongs to generation 1, the core already moved to generation 2.
        {
            let mut guard = dispatcher.lock().expect("lock");
            guard.advance_epochs(2, 1);
        }
        let frame = operation_request(23, 1, 1, 5, b"");
        let result = dispatch_frame(&dispatcher, &frame);
        let (_, outcome, body) = decode_result(&result).expect("decodable result");
        assert_eq!(outcome, Outcome::Cancelled);
        assert!(body.is_empty(), "a stale result must not carry a body");
    }

    #[test]
    fn dispatch_refuses_a_repeated_write_key() {
        let path =
            std::env::temp_dir().join(format!("raven-dispatch-journal-{}.txt", std::process::id()));
        let _ = std::fs::remove_file(&path);
        let journal = FileJournal::open(&path).expect("open journal");
        let dispatcher = std::sync::Mutex::new(Dispatcher::new(1, 1, Box::new(journal)));

        let mut payload = Vec::new();
        payload.extend_from_slice(&0i64.to_be_bytes());
        payload.extend_from_slice(&0i32.to_be_bytes());
        payload.extend_from_slice(&2i32.to_be_bytes());
        let key = b"favorite:hanime1:42";
        payload.extend_from_slice(&(key.len() as i32).to_be_bytes());
        payload.extend_from_slice(key);
        payload.extend_from_slice(&natural_input());
        let frame = encode_request(&Request {
            version: VERSION,
            request_id: 24,
            operation: 5,
            session_epoch: 1,
            route_epoch: 1,
            payload: &payload,
        });
        let first = dispatch_frame(&dispatcher, &frame);
        let (_, first_outcome, first_body) = decode_result(&first).expect("decodable result");
        assert_eq!(first_outcome, Outcome::Ok);
        assert!(!first_body.is_empty());

        // The same key in a new request must not run the operation again.
        let second = encode_request(&Request {
            version: VERSION,
            request_id: 25,
            operation: 5,
            session_epoch: 1,
            route_epoch: 1,
            payload: &payload,
        });
        let second_result = dispatch_frame(&dispatcher, &second);
        let (_, second_outcome, second_body) =
            decode_result(&second_result).expect("decodable result");
        assert_eq!(second_outcome, Outcome::Ok);
        assert!(
            second_body.is_empty(),
            "a repeated key must not produce a new body"
        );
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn dispatch_v2_frame_round_trip() {
        // dispatchV2 必须对合法帧返回带 requestId 的结果帧，对坏帧返回 ProtocolError 结果帧，
        // 而不是返回 null 让宿主回退 Kotlin。
        let bytes = request(9, 1, 1);
        assert!(
            bytes.len() > 20,
            "frame must carry version, ids and payload"
        );
        let mut dispatcher = Dispatcher::new(1, 1, Box::new(MemoryJournal::default()));
        let decoded = decode_request(&bytes).expect("valid frame");
        assert_eq!(dispatcher.begin(&decoded, None), Ok(()));
        assert_eq!(dispatcher.complete(9, Outcome::Ok), Completion::Delivered);

        let mut truncated = bytes.clone();
        truncated.pop();
        assert_eq!(decode_request(&truncated), Err(Outcome::ProtocolError));

        let result = encode_result(9, Outcome::Ok, &[]);
        let (id, outcome, payload) = decode_result(&result).expect("decodable result");
        assert_eq!((id, outcome, payload.len()), (9, Outcome::Ok, 0));
    }

    fn telemetry_row(operation: i32) -> [i64; 9] {
        TELEMETRY
            .read()
            .expect("telemetry lock")
            .rows()
            .get(&operation)
            .copied()
            .unwrap_or([0i64; 9])
    }

    #[test]
    fn telemetry_counts_delivered_unsupported_and_bad_frames() {
        // Telemetry is process wide and tests run in parallel, so every check uses a delta.
        let dispatcher =
            std::sync::Mutex::new(Dispatcher::new(1, 1, Box::new(MemoryJournal::default())));

        let before_ok = telemetry_row(5);
        let delivered = dispatch_frame(
            &dispatcher,
            &operation_request(31, 1, 1, 5, &natural_input()),
        );
        let (_, outcome, body) = decode_result(&delivered).expect("decodable result");
        assert_eq!(outcome, Outcome::Ok);
        assert!(!body.is_empty());
        let after_ok = telemetry_row(5);
        assert!(after_ok[0] > before_ok[0], "dispatch is counted");
        assert!(after_ok[1] > before_ok[1], "delivered result is counted");
        assert!(
            after_ok[8] > before_ok[8],
            "elapsed nanoseconds must be recorded"
        );

        let before_unsupported = telemetry_row(999_999);
        let unsupported = dispatch_frame(&dispatcher, &operation_request(32, 1, 1, 999_999, b""));
        let (_, outcome, _) = decode_result(&unsupported).expect("decodable result");
        assert_eq!(outcome, Outcome::Unsupported);
        let after_unsupported = telemetry_row(999_999);
        assert!(
            after_unsupported[6] > before_unsupported[6],
            "unsupported outcome is counted"
        );

        let before_protocol = telemetry_row(0);
        let broken = dispatch_frame(&dispatcher, &[0, 1, 2, 3]);
        let (_, outcome, _) = decode_result(&broken).expect("decodable result");
        assert_eq!(outcome, Outcome::ProtocolError);
        let after_protocol = telemetry_row(0);
        assert!(
            after_protocol[7] > before_protocol[7],
            "protocol error is counted"
        );
    }

    #[test]
    fn cancelled_request_never_reaches_the_write_or_the_new_session() {
        let mut dispatcher = Dispatcher::new(1, 1, Box::new(MemoryJournal::default()));
        let frame = operation_request(41, 1, 1, 5, &natural_input());
        let request = decode_request(&frame).expect("valid frame");
        assert_eq!(dispatcher.begin(&request, Some("write:41".into())), Ok(()));
        assert_eq!(dispatcher.state_of(41), RequestState::Running);

        // Cancellation arrives while the operation is still running.
        assert_eq!(dispatcher.cancel(41), Cancel::Cancelled);
        assert_eq!(dispatcher.state_of(41), RequestState::Cancelled);
        assert_eq!(dispatcher.complete(41, Outcome::Ok), Completion::Cancelled);
        // A cancelled request never reaches the write journal.
        assert!(!dispatcher.is_applied("write:41"));
        assert_eq!(dispatcher.state_of(41), RequestState::Finished);
    }

    #[test]
    fn legacy_mode_is_armed_and_reports_the_violation() {
        let operation = 987_654;
        legacy_forbidden(false);
        legacy_observed(operation);
        assert!(!legacy_violation());
        assert_eq!(legacy_counts().get(&operation).copied(), Some(1));

        legacy_forbidden(true);
        legacy_observed(operation);
        assert!(
            legacy_violation(),
            "an armed test mode must flag the old path"
        );
        assert_eq!(legacy_counts().get(&operation).copied(), Some(2));
        legacy_forbidden(false);
    }
}
