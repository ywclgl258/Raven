//! Zero-copy streaming drain (op 630): moves the remaining bytes of one native read
//! stream straight into a local file, optionally hashing them with `ring::digest::SHA256`
//! inside Rust. No response body byte ever crosses the JNI boundary.
use super::https::{self, Event, Failure};
use crate::wire::Reader;
use crate::{put_int, put_text};
use ring::digest::{Context, SHA256};
use std::fs::{self, File};
use std::io::{BufWriter, Write};
use std::path::PathBuf;

pub(crate) const FAILURE_TIMEOUT: i32 = 0;
pub(super) const FAILURE_CANCELLED: i32 = 1;
pub(super) const FAILURE_LIMIT: i32 = 2;
pub(crate) const FAILURE_TRANSPORT: i32 = 3;
// Keep disk errors distinguishable inside the pump. The original 630/636 wire
// contract reports these in the general transport category.
pub(crate) const FAILURE_WRITE: i32 = 6;
const FAILURE_TLS: i32 = 4;
pub(super) const FAILURE_SETUP: i32 = 5;

const WRITE_BUFFER_BYTES: usize = 64 * 1024;
const DEFAULT_WAIT_MS: u64 = 250;
const MAX_WAIT_MS: u64 = 5_000;

pub(super) fn failure_code(failure: Failure) -> i32 {
    match failure {
        Failure::Timeout => FAILURE_TIMEOUT,
        Failure::Cancelled => FAILURE_CANCELLED,
        Failure::Limit => FAILURE_LIMIT,
        Failure::Network | Failure::Connect => FAILURE_TRANSPORT,
        Failure::Tls => FAILURE_TLS,
        Failure::Setup => FAILURE_SETUP,
    }
}

pub(super) fn failure_message(failure: Failure) -> &'static str {
    match failure {
        Failure::Timeout => "Stream timed out",
        Failure::Cancelled => "Stream cancelled",
        Failure::Limit => "Response exceeded size limit",
        Failure::Network | Failure::Connect => "Transport failed",
        Failure::Tls => "TLS handshake failed",
        Failure::Setup => "Transport setup failed",
    }
}

pub(super) fn hex(bytes: &[u8]) -> String {
    use std::fmt::Write as _;
    let mut out = String::with_capacity(bytes.len() * 2);
    for byte in bytes {
        let _ = write!(out, "{byte:02x}");
    }
    out
}

fn success_frame(written: u64, sha256_hex: &str) -> Vec<u8> {
    let mut out = Vec::new();
    put_int(&mut out, 1);
    out.extend_from_slice(&i64::try_from(written).unwrap_or(i64::MAX).to_be_bytes());
    put_text(&mut out, sha256_hex);
    out
}

pub(super) fn failure_frame(code: i32, message: &str) -> Vec<u8> {
    let mut out = Vec::new();
    put_int(&mut out, 0);
    put_int(&mut out, code);
    put_text(&mut out, message);
    out
}

/// Deletes the partially written temp file on every path that does not commit.
struct TempFileGuard {
    path: PathBuf,
    committed: bool,
}

impl TempFileGuard {
    fn new(path: PathBuf) -> Self {
        Self {
            path,
            committed: false,
        }
    }

    fn commit(mut self) {
        self.committed = true;
    }
}

impl Drop for TempFileGuard {
    fn drop(&mut self) {
        if !self.committed {
            let _ = fs::remove_file(&self.path);
        }
    }
}

pub(super) fn run(r: Reader<'_>) -> Option<Vec<u8>> {
    request(r, false)
}

pub(super) fn decrypt(r: Reader<'_>) -> Option<Vec<u8>> {
    request(r, true)
}

fn request(mut r: Reader<'_>, encrypted: bool) -> Option<Vec<u8>> {
    let handle = r.long()?;
    let temp_path = r.text()?.to_owned();
    let max_bytes = r.long()?;
    let has_expected = super::flag(&mut r)?;
    let expected_bytes = r.long()?;
    let compute_sha256 = super::flag(&mut r)?;
    let allow_empty = super::flag(&mut r)?;
    let wait_ms = r.int()?;
    let key = if encrypted {
        let key = r.bytes()?;
        if key.len() != 32 || max_bytes <= 0 {
            return None;
        }
        Some(key)
    } else {
        None
    };
    // Older drains and foreground reader/cache requests carry no pacing flag.
    let offline = !r.0.is_empty() && super::flag(&mut r)?;
    r.finish()?;
    if temp_path.is_empty() {
        return None;
    }
    let limit = if max_bytes > 0 {
        Some(u64::try_from(max_bytes).ok()?)
    } else {
        None
    };
    let expected = if has_expected {
        Some(u64::try_from(expected_bytes).ok()?)
    } else {
        None
    };
    let wait = if wait_ms <= 0 {
        DEFAULT_WAIT_MS
    } else {
        u64::try_from(wait_ms)
            .unwrap_or(DEFAULT_WAIT_MS)
            .min(MAX_WAIT_MS)
    };
    let frame = drain(
        handle,
        &temp_path,
        limit,
        expected,
        compute_sha256,
        allow_empty,
        wait,
        key,
        offline,
    );
    // The drain consumes the body stream; always release the handle before returning.
    https::close_stream(u64::try_from(handle).unwrap_or(0));
    Some(frame)
}

#[allow(clippy::too_many_arguments)]
fn drain(
    handle: i64,
    temp_path: &str,
    limit: Option<u64>,
    expected: Option<u64>,
    compute_sha256: bool,
    allow_empty: bool,
    wait_ms: u64,
    key: Option<&[u8]>,
    offline: bool,
) -> Vec<u8> {
    let path = PathBuf::from(temp_path);
    let disk_failure = if offline {
        FAILURE_WRITE
    } else {
        FAILURE_TRANSPORT
    };
    if let Some(parent) = path.parent() {
        if !parent.as_os_str().is_empty() {
            if let Err(error) = fs::create_dir_all(parent) {
                return failure_frame(
                    disk_failure,
                    &format!("Cannot create temp directory: {error}"),
                );
            }
        }
    }
    let guard = TempFileGuard::new(path.clone());
    let file = match File::create(&path) {
        Ok(file) => file,
        Err(error) => {
            return failure_frame(disk_failure, &format!("Cannot create temp file: {error}"));
        }
    };
    let writer = BufWriter::with_capacity(WRITE_BUFFER_BYTES, file);
    match drain_stream(handle, writer, limit, compute_sha256, wait_ms, key, offline) {
        Ok((written, sha256_hex)) => {
            if !allow_empty && written == 0 {
                return failure_frame(FAILURE_TRANSPORT, "Empty response body");
            }
            if let Some(expected) = expected {
                if written != expected {
                    return failure_frame(
                        FAILURE_TRANSPORT,
                        &format!("Length mismatch: expected {expected}, got {written}"),
                    );
                }
            }
            guard.commit();
            success_frame(written, &sha256_hex)
        }
        Err((FAILURE_WRITE, message)) => failure_frame(disk_failure, &message),
        Err((code, message)) => failure_frame(code, &message),
    }
}

pub(crate) fn drain_stream(
    handle: i64,
    mut writer: BufWriter<File>,
    limit: Option<u64>,
    compute_sha256: bool,
    wait_ms: u64,
    key: Option<&[u8]>,
    offline: bool,
) -> Result<(u64, String), (i32, String)> {
    let stream_id = u64::try_from(handle).unwrap_or(0);
    let runtime = https::runtime()
        .map_err(|failure| (failure_code(failure), failure_message(failure).to_owned()))?;
    let mut pump = super::file_flow::Pump::take(stream_id)
        .ok_or_else(|| (FAILURE_CANCELLED, "Stream closed or cancelled".to_owned()))?;
    let mut hasher = compute_sha256.then(|| Context::new(&SHA256));
    let mut written: u64 = 0;
    let mut stream = key.map(crate::security::aes_cbc::ImageStream::new);
    let mut received = 0u64;
    let invalid = || (FAILURE_TRANSPORT, "Invalid image envelope".to_owned());
    let mut emit = |bytes: &[u8]| -> Result<(), (i32, String)> {
        writer.write_all(bytes).map_err(|error| {
            (
                FAILURE_WRITE,
                format!("Failed to write response body: {error}"),
            )
        })?;
        if let Some(hash) = hasher.as_mut() {
            hash.update(bytes);
        }
        written += bytes.len() as u64;
        Ok(())
    };
    // A single Tokio future runs on the calling I/O thread. Blocking file writes
    // never run on the socket workers, and no per-chunk runtime entry is needed.
    runtime.block_on(async {
        loop {
            match pump.next(wait_ms, offline).await {
                Event::Pending => continue,
                Event::Chunk(bytes) => {
                    received = received.saturating_add(bytes.len() as u64);
                    if limit.is_some_and(|limit| received > limit) {
                        return Err((FAILURE_LIMIT, "Response exceeded size limit".to_owned()));
                    }
                    if let Some(stream) = stream.as_mut() {
                        emit(&stream.push(bytes).ok_or_else(invalid)?)?;
                    } else {
                        emit(&bytes)?;
                    }
                }
                Event::Done => {
                    if let Some(stream) = stream.take() {
                        emit(&stream.finish().ok_or_else(invalid)?)?;
                    }
                    break;
                }
                Event::Failed(failure) => {
                    return Err((failure_code(failure), failure_message(failure).to_owned()));
                }
                Event::Head { .. } | Event::HeadV2 { .. } => {
                    return Err((
                        FAILURE_SETUP,
                        "Unexpected head event before body drain".to_owned(),
                    ));
                }
            }
        }
        Ok(())
    })?;
    writer.flush().map_err(|error| {
        (
            FAILURE_WRITE,
            format!("Failed to flush response body: {error}"),
        )
    })?;
    let sha256_hex = match hasher {
        Some(context) => hex(context.finish().as_ref()),
        None => String::new(),
    };
    Ok((written, sha256_hex))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::network::transport_v2;
    use crate::{put_int, put_text};
    use std::io::Read as _;
    use std::net::{SocketAddr, TcpListener, TcpStream};
    use std::sync::mpsc;
    use std::time::{Duration, Instant};

    const MODE_LAN_OR_LOOPBACK_HTTP: i32 = 4;

    #[derive(Debug, PartialEq, Eq)]
    enum Outcome {
        Ok { bytes: i64, sha256: String },
        Failed { code: i32, message: String },
    }

    fn sha256_hex(bytes: &[u8]) -> String {
        hex(ring::digest::digest(&SHA256, bytes).as_ref())
    }

    fn drain_packet(
        handle: i64,
        path: &str,
        max_bytes: i64,
        expected: Option<i64>,
        compute_sha256: bool,
        allow_empty: bool,
        wait_ms: i32,
    ) -> Vec<u8> {
        let mut out = Vec::new();
        out.extend_from_slice(&handle.to_be_bytes());
        put_text(&mut out, path);
        out.extend_from_slice(&max_bytes.to_be_bytes());
        put_int(&mut out, i32::from(expected.is_some()));
        out.extend_from_slice(&expected.unwrap_or(0).to_be_bytes());
        put_int(&mut out, i32::from(compute_sha256));
        put_int(&mut out, i32::from(allow_empty));
        put_int(&mut out, wait_ms);
        out
    }

    fn decode_outcome(frame: &[u8]) -> Outcome {
        let mut r = Reader(frame);
        let ok = r.int().unwrap();
        let outcome = if ok == 1 {
            Outcome::Ok {
                bytes: r.long().unwrap(),
                sha256: r.text().unwrap().to_owned(),
            }
        } else {
            assert_eq!(ok, 0);
            Outcome::Failed {
                code: r.int().unwrap(),
                message: r.text().unwrap().to_owned(),
            }
        };
        assert_eq!(r.finish(), Some(()));
        outcome
    }

    fn run_drain(packet: &[u8]) -> Outcome {
        decode_outcome(&run(Reader(packet)).unwrap())
    }

    fn read_request_head(socket: &mut TcpStream) {
        let mut head = Vec::new();
        let mut byte = [0u8; 1];
        while !head.ends_with(b"\r\n\r\n") {
            match socket.read(&mut byte) {
                Ok(0) | Err(_) => break,
                Ok(_) => head.push(byte[0]),
            }
        }
        assert!(
            head.starts_with(b"GET "),
            "unexpected request head: {}",
            String::from_utf8_lossy(&head)
        );
    }

    fn serve_once<F>(handler: F) -> SocketAddr
    where
        F: FnOnce(TcpStream) + Send + 'static,
    {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let address = listener.local_addr().unwrap();
        std::thread::spawn(move || {
            let (mut socket, _) = listener.accept().unwrap();
            read_request_head(&mut socket);
            handler(socket);
        });
        address
    }

    fn serve_body(body: Vec<u8>) -> SocketAddr {
        serve_once(move |mut socket| {
            let head = format!(
                "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                body.len()
            );
            let _ = socket.write_all(head.as_bytes());
            let _ = socket.write_all(&body);
        })
    }

    fn loopback_packet(url: &str) -> Vec<u8> {
        let mut buf = Vec::new();
        put_int(&mut buf, MODE_LAN_OR_LOOPBACK_HTTP);
        put_text(&mut buf, url);
        put_text(&mut buf, "GET");
        for n in [1000, 5000, 0, 0, 0] {
            put_int(&mut buf, n);
        }
        buf.extend_from_slice(&transport_v2::current_generation_v2().to_be_bytes());
        buf.extend_from_slice(&0i64.to_be_bytes());
        put_int(&mut buf, 0);
        put_text(&mut buf, "");
        put_int(&mut buf, 1);
        put_text(&mut buf, "127.0.0.1");
        put_int(&mut buf, 0);
        put_int(&mut buf, 0);
        buf
    }

    /// Opens a loopback stream and consumes the response head, leaving body events next.
    fn open_body_stream(address: SocketAddr, path: &str) -> u64 {
        let packet = loopback_packet(&format!("http://{address}{path}"));
        let handle = transport_v2::open_transport(&packet, &[], Vec::new()).unwrap();
        assert!(handle > 0, "expected a live stream handle");
        loop {
            match https::next_event(handle, 5_000).expect("stream closed before head") {
                Event::Pending => continue,
                Event::HeadV2 { code, .. } => {
                    assert_eq!(code, 200);
                    break;
                }
                other => panic!("unexpected event before head: {other:?}"),
            }
        }
        handle
    }

    fn temp_root(name: &str) -> PathBuf {
        let root = std::env::temp_dir().join(format!("raven-drain-{}-{name}", std::process::id()));
        let _ = fs::remove_dir_all(&root);
        root
    }

    #[test]
    fn encrypted_drain_hashes_plaintext_and_removes_failed_outputs() {
        use aes::cipher::{block_padding::Pkcs7, BlockModeEncrypt, KeyIvInit};
        let key = [5u8; 32];
        let iv = [7u8; 16];
        let mut plain = vec![8; 180001];
        plain[..4].copy_from_slice(b"GIF8");
        let mut buf = plain.clone();
        buf.resize(plain.len() + 16, 0);
        let ciphertext = cbc::Encryptor::<aes::Aes256>::new(&key.into(), &iv.into())
            .encrypt_padded::<Pkcs7>(&mut buf, plain.len())
            .unwrap();
        let mut body = iv.to_vec();
        body.extend_from_slice(ciphertext);
        let root = temp_root("encrypted");
        let path = root.join("tmp");
        let drain_image = |bytes| {
            let handle = open_body_stream(serve_body(bytes), "/image");
            let mut input = drain_packet(
                handle as i64,
                path.to_str().unwrap(),
                200000,
                None,
                true,
                false,
                100,
            );
            put_int(&mut input, 32);
            input.extend_from_slice(&key);
            decode_outcome(&crate::run_operation(636, &mut input, 0, 0, false).unwrap())
        };
        let expected = Outcome::Ok {
            bytes: plain.len() as i64,
            sha256: sha256_hex(&plain),
        };
        assert_eq!(drain_image(body.clone()), expected);
        assert_eq!(fs::read(&path).unwrap(), plain);
        assert_eq!(drain_image(plain), expected);
        body.pop();
        assert!(matches!(drain_image(body), Outcome::Failed { .. }));
        assert!(!path.exists());
        let _ = fs::remove_dir(root);
    }

    #[test]
    fn drains_body_to_file_and_matches_ring_sha256() {
        let body: Vec<u8> = (0..150_000u32).map(|i| (i % 251) as u8).collect();
        let address = serve_body(body.clone());
        let handle = open_body_stream(address, "/body");
        let root = temp_root("full");
        let path = root.join("nested").join("body.bin");
        let packet = drain_packet(
            i64::try_from(handle).unwrap(),
            path.to_str().unwrap(),
            -1,
            None,
            true,
            false,
            50,
        );
        assert_eq!(
            run_drain(&packet),
            Outcome::Ok {
                bytes: i64::try_from(body.len()).unwrap(),
                sha256: sha256_hex(&body),
            }
        );
        assert_eq!(fs::read(&path).unwrap(), body);
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn max_bytes_exceeded_fails_with_limit_and_removes_temp_file() {
        let address = serve_body(vec![7u8; 4096]);
        let handle = open_body_stream(address, "/large");
        let root = temp_root("limit");
        let path = root.join("body.bin");
        let packet = drain_packet(
            i64::try_from(handle).unwrap(),
            path.to_str().unwrap(),
            1024,
            None,
            false,
            true,
            50,
        );
        match run_drain(&packet) {
            Outcome::Failed { code, message } => {
                assert_eq!(code, FAILURE_LIMIT);
                assert!(message.contains("size limit"), "message={message}");
            }
            other => panic!("expected limit failure, got {other:?}"),
        }
        assert!(!path.exists());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn expected_bytes_mismatch_fails_and_removes_temp_file() {
        let address = serve_body(vec![5u8; 100]);
        let handle = open_body_stream(address, "/short");
        let root = temp_root("expected");
        let path = root.join("body.bin");
        let packet = drain_packet(
            i64::try_from(handle).unwrap(),
            path.to_str().unwrap(),
            -1,
            Some(101),
            true,
            true,
            50,
        );
        match run_drain(&packet) {
            Outcome::Failed { code, message } => {
                assert_eq!(code, FAILURE_TRANSPORT);
                assert!(message.contains("Length mismatch"), "message={message}");
            }
            other => panic!("expected length mismatch, got {other:?}"),
        }
        assert!(!path.exists());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn truncated_connection_fails_and_removes_temp_file() {
        let address = serve_once(|mut socket| {
            let _ = socket
                .write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 1000\r\nConnection: close\r\n\r\n");
            let _ = socket.write_all(&[9u8; 100]);
            // Dropping the socket closes the connection before the declared length arrives.
        });
        let handle = open_body_stream(address, "/truncated");
        let root = temp_root("truncated");
        let path = root.join("body.bin");
        let packet = drain_packet(
            i64::try_from(handle).unwrap(),
            path.to_str().unwrap(),
            -1,
            Some(1000),
            true,
            false,
            50,
        );
        match run_drain(&packet) {
            Outcome::Failed { code, .. } => assert_eq!(code, FAILURE_TRANSPORT),
            other => panic!("expected transport failure, got {other:?}"),
        }
        assert!(!path.exists());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn empty_body_is_rejected_and_temp_file_removed() {
        let address = serve_once(|mut socket| {
            let _ = socket
                .write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
        });
        let handle = open_body_stream(address, "/empty");
        let root = temp_root("empty");
        let path = root.join("body.bin");
        let packet = drain_packet(
            i64::try_from(handle).unwrap(),
            path.to_str().unwrap(),
            -1,
            Some(0),
            false,
            false,
            50,
        );
        match run_drain(&packet) {
            Outcome::Failed { code, message } => {
                assert_eq!(code, FAILURE_TRANSPORT);
                assert!(message.contains("Empty response body"), "message={message}");
            }
            other => panic!("expected empty-body failure, got {other:?}"),
        }
        assert!(!path.exists());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn concurrent_close_aborts_stalled_drain_and_removes_temp_file() {
        let (release_tx, release_rx) = mpsc::channel::<()>();
        let address = serve_once(move |mut socket| {
            let _ = socket.write_all(
                b"HTTP/1.1 200 OK\r\nContent-Length: 300000\r\nConnection: close\r\n\r\n",
            );
            let _ = socket.write_all(&vec![3u8; 128 * 1024]);
            let _ = socket.flush();
            let _ = release_rx.recv_timeout(Duration::from_secs(5));
        });
        let handle = open_body_stream(address, "/stalled");
        let root = temp_root("cancel");
        let path = root.join("body.bin");
        let packet = drain_packet(
            i64::try_from(handle).unwrap(),
            path.to_str().unwrap(),
            -1,
            None,
            false,
            false,
            50,
        );
        let (result_tx, result_rx) = mpsc::channel();
        let worker = std::thread::spawn(move || {
            let _ = result_tx.send(run_drain(&packet));
        });
        let deadline = Instant::now() + Duration::from_secs(5);
        while path.metadata().map(|meta| meta.len()).unwrap_or(0) < 64 * 1024 {
            assert!(
                Instant::now() < deadline,
                "drain never wrote the first block"
            );
            std::thread::sleep(Duration::from_millis(10));
        }
        let closed_at = Instant::now();
        https::close_stream(handle);
        let outcome = result_rx
            .recv_timeout(Duration::from_secs(2))
            .expect("drain did not stop after close_stream");
        assert!(closed_at.elapsed() < Duration::from_secs(2));
        match outcome {
            Outcome::Failed { code, .. } => assert_eq!(code, FAILURE_CANCELLED),
            other => panic!("expected cancellation, got {other:?}"),
        }
        assert!(!path.exists());
        let _ = release_tx.send(());
        worker.join().unwrap();
        let _ = fs::remove_dir_all(&root);
    }
}
