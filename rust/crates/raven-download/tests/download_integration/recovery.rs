use super::*;
use raven_download::{sha256_bytes_hex, DownloadError, ResolvedFileSource};
use raven_transfer::{Plan, ResponseHead, Target};
use std::io::Write;
use std::process::{Child, Command};
use tokio::net::TcpStream;
use tokio::time::{sleep, timeout};

const ID: &str = "asmr100:record";
const TAG: &str = "\"strong-origin-version\"";

fn spec() -> DownloadTaskSpec {
    DownloadTaskSpec {
        download_id: ID.into(),
        site_id: "asmr100".into(),
        media_id: "record".into(),
        url: String::new(),
        title: "Audio".into(),
        cover_url: String::new(),
        kind: DownloadMediaKind::Audio,
        quality: None,
        group_name: String::new(),
        selected_pages: vec![],
        total_units: 1,
        total_bytes: None,
        priority: 1,
        storage_location: StorageLocation::Private,
        pinned_keep: false,
        is_site_download: None,
        tags: vec![],
    }
}

fn request(port: u16) -> FileUnitRequest {
    FileUnitRequest {
        key: "track".into(),
        file_name: "01.mp3".into(),
        url: format!("http://127.0.0.1:{port}/audio?temporary=private-value"),
        label: "Track".into(),
        expected_bytes: None,
        referer: None,
    }
}

fn open(root: &Path) -> (DownloadCoordinator, Arc<RavenDb>) {
    let layout = StorageLayout::private(root);
    layout.ensure_dirs().unwrap();
    let db = Arc::new(RavenDb::open(root.join("queue.db").to_str().unwrap()).unwrap());
    let worker = DownloadCoordinator::new(
        db.clone(),
        Arc::new(RavenHttpPool::new().unwrap()),
        Arc::new(HostPacer::default()),
        Arc::new(DeletionGenerationGuard::new()),
        layout,
    )
    .with_pacing_policy(fast_pacing());
    (worker, db)
}

async fn accept(listener: &TcpListener, offset: Option<u64>) -> TcpStream {
    timeout(Duration::from_secs(12), async {
        let (mut stream, _) = listener.accept().await.unwrap();
        let mut header = Vec::new();
        while !header.ends_with(b"\r\n\r\n") {
            header.push(stream.read_u8().await.unwrap());
            assert!(header.len() < 16384);
        }
        let text = String::from_utf8(header).unwrap().to_ascii_lowercase();
        assert!(text.contains("accept-encoding: identity\r\n"), "{text}");
        assert!(
            !text.contains("if-range:")
                && !text.contains("authorization:")
                && !text.contains("cookie:")
        );
        assert_eq!(
            text.lines()
                .find_map(|s| s.strip_prefix("range: "))
                .map(str::to_owned),
            offset.map(|n| format!("bytes={n}-"))
        );
        stream
    })
    .await
    .expect("worker did not request source")
}

async fn send(stream: &mut TcpStream, status: u16, length: usize, extra: &str, bytes: &[u8]) {
    let head = format!(
        "HTTP/1.1 {status} Test\r\nContent-Length: {length}\r\n{extra}Connection: close\r\n\r\n"
    );
    stream.write_all(head.as_bytes()).await.unwrap();
    if !bytes.is_empty() {
        stream.write_all(bytes).await.unwrap();
    }
}

struct Worker(Child);
impl Drop for Worker {
    fn drop(&mut self) {
        if self.0.try_wait().unwrap().is_none() {
            self.0.kill().unwrap();
            self.0.wait().unwrap();
        }
    }
}

#[tokio::test]
async fn forced_restart_resumes_verified_bytes_once() {
    const ROOT: &str = "RAVEN_DOWNLOAD_TEST_CHILD_ROOT";
    const PORT: &str = "RAVEN_DOWNLOAD_TEST_CHILD_PORT";
    if let Some(root) = std::env::var_os(ROOT) {
        let (worker, _) = open(Path::new(&root));
        let unit = request(std::env::var(PORT).unwrap().parse().unwrap());
        let report = worker.run_file_download(ID, &[unit], 2000).await.unwrap();
        assert_eq!(report.downloaded_units, ["track"]);
        return;
    }
    let temp = TempDirGuard::new("killed");
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port = listener.local_addr().unwrap().port();
    let launch = || {
        Worker(
            Command::new(std::env::current_exe().unwrap())
                .args([
                    "--exact",
                    "recovery::forced_restart_resumes_verified_bytes_once",
                    "--quiet",
                ])
                .env(ROOT, temp.path())
                .env(PORT, port.to_string())
                .spawn()
                .unwrap(),
        )
    };
    let (parent, db) = open(temp.path());
    parent.enqueue(spec(), 1000).await.unwrap();
    let folder = parent.layout().audio_item_dir("asmr100", "record");
    let final_path = folder.join("01.mp3");
    let part = folder.join("01.mp3.part");
    let marker = folder.join("01.mp3.part.resume.part");
    let payload: Vec<u8> = (0..600_000).map(|i| (i % 239) as u8).collect();
    let mut first = launch();
    let mut socket = accept(&listener, None).await;
    send(
        &mut socket,
        200,
        payload.len(),
        &format!("ETag: {TAG}\r\n"),
        &payload[..300_000],
    )
    .await;
    let version = Target::new(&part, &request(port).url, -1);
    timeout(Duration::from_secs(8), async {
        while version.offset() == 0 {
            sleep(Duration::from_millis(10)).await;
        }
    })
    .await
    .expect("no committed prefix");
    let offset = version.offset() as usize;
    assert!((1..=300_000).contains(&offset));
    assert_eq!(db.file_download(ID).unwrap().unwrap().status, "DOWNLOADING");
    assert!(!final_path.exists());
    let duplicate = parent.run_file_download(ID, &[request(port)], 2000).await;
    assert!(matches!(duplicate, Err(DownloadError::Cancelled(_))));
    db.edit_library_download(ID, None, None, Some(true))
        .unwrap();
    let old_pid = first.0.id();
    first.0.kill().unwrap();
    assert!(!first.0.wait().unwrap().success());
    drop(socket);
    let data = fs::read(&marker).unwrap();
    assert_eq!(data.len(), 112);
    assert!(!String::from_utf8_lossy(&data).contains("strong-origin"));
    assert!(!String::from_utf8_lossy(&data).contains("private-value"));
    assert!(!fs::read_to_string(folder.join("raven-download.json"))
        .unwrap()
        .contains("private-value"));
    assert!(!read_manifest(&folder).unwrap().unwrap().units[0].completed);
    fs::OpenOptions::new()
        .append(true)
        .open(&part)
        .unwrap()
        .write_all(b"unverified tail")
        .unwrap();

    let mut second = launch();
    assert_ne!(second.0.id(), old_pid);
    let mut resumed = accept(&listener, Some(offset as u64)).await;
    let extra = format!(
        "ETag: {TAG}\r\nContent-Range: bytes {offset}-{}/{}\r\n",
        payload.len() - 1,
        payload.len()
    );
    send(
        &mut resumed,
        206,
        payload.len() - offset,
        &extra,
        &payload[offset..],
    )
    .await;
    drop(resumed);
    timeout(Duration::from_secs(10), async {
        loop {
            if let Some(status) = second.0.try_wait().unwrap() {
                assert!(status.success());
                break;
            }
            sleep(Duration::from_millis(10)).await;
        }
    })
    .await
    .unwrap();
    let (_, fresh) = open(temp.path());
    let row = fresh.file_download(ID).unwrap().unwrap();
    assert_eq!(
        (
            row.status.as_str(),
            row.completed_units,
            row.downloaded_bytes
        ),
        ("COMPLETED", 1, payload.len() as i64)
    );
    assert_eq!(row.created_at, 1000);
    assert!(row.pinned_keep);
    assert_eq!(row.local_path.as_deref(), final_path.to_str());
    assert_eq!(fs::read(&final_path).unwrap(), payload);
    let manifest = read_manifest(&folder).unwrap().unwrap();
    assert_eq!(
        manifest.units[0].sha256.as_deref(),
        Some(sha256_bytes_hex(&payload).as_str())
    );
    assert!(manifest.units[0].completed && !marker.exists() && !part.exists());
    assert!(matches!(
        parent.run_file_download(ID, &[request(port)], 3000).await,
        Err(DownloadError::Cancelled(_))
    ));
    println!("pid {old_pid} -> {}, Range bytes={offset}-, full length {}, identical file and persisted digest",second.0.id(),payload.len());
}

fn checkpoint(folder: &Path, unit: &FileUnitRequest, prefix: &[u8], length: usize) {
    fs::create_dir_all(folder).unwrap();
    let target = Target::new(&folder.join("01.mp3.part"), &unit.url, -1);
    let Plan::Write(mut body) = target
        .accept(
            0,
            ResponseHead {
                code: 200,
                url: &unit.url,
                etag: TAG,
                content_range: "",
                length: length as i64,
                encoding: "",
            },
        )
        .unwrap()
    else {
        panic!("expected writable part")
    };
    body.write_all(prefix).unwrap();
    body.flush().unwrap();
}

#[tokio::test]
async fn revoked_or_removed_resources_stop_and_cooldown_survives_reopen() {
    for status in [401, 403, 404, 410, 429, 503] {
        let temp = TempDirGuard::new("status");
        let (worker, db) = open(temp.path());
        worker.enqueue(spec(), 1).await.unwrap();
        let folder = worker.layout().audio_item_dir("asmr100", "record");
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let unit = request(listener.local_addr().unwrap().port());
        checkpoint(&folder, &unit, b"abc", 6);
        let retry = matches!(status, 429 | 503);
        let service = async {
            let mut socket = accept(&listener, Some(3)).await;
            send(&mut socket, status, 0, "Retry-After: 90\r\n", &[]).await;
        };
        let units = [unit];
        let (out, ()) = tokio::join!(worker.run_file_download(ID, &units, 1000), service);
        assert!(out.is_err());
        let row = db.file_download(ID).unwrap().unwrap();
        assert!(!row.error_message.unwrap().contains("private-value"));
        assert_eq!(row.status, if retry { "RETRY_WAIT" } else { "FAILED" });
        if retry {
            assert!(row.retry_at_epoch_ms.unwrap() >= 91_000);
        } else {
            assert!(row.retry_at_epoch_ms.is_none());
        }
        assert!(!folder.join("01.mp3").exists());
        assert_eq!(folder.join("01.mp3.part").exists(), retry);
        let (reopened, _) = open(temp.path());
        assert!(matches!(
            reopened.run_file_download(ID, &units, 90_999).await,
            Err(DownloadError::Cancelled(_))
        ));
        if retry {
            let service = async {
                let mut socket = accept(&listener, Some(3)).await;
                send(
                    &mut socket,
                    206,
                    3,
                    &format!("ETag: {TAG}\r\nContent-Range: bytes 3-5/6\r\n"),
                    b"def",
                )
                .await;
            };
            let (out, ()) = tokio::join!(
                reopened.run_file_download(ID, &units, row.retry_at_epoch_ms.unwrap()),
                service
            );
            out.unwrap();
            assert_eq!(fs::read(folder.join("01.mp3")).unwrap(), b"abcdef");
        }
    }
}

#[tokio::test]
async fn pause_delete_or_visibility_change_prevents_publication() {
    for operation in ["pause", "delete", "hide", "replace"] {
        let temp = TempDirGuard::new(operation);
        let (worker, db) = open(temp.path());
        worker.enqueue(spec(), 1).await.unwrap();
        let folder = worker.layout().audio_item_dir("asmr100", "record");
        fs::create_dir_all(&folder).unwrap();
        let original = folder.join("01.mp3");
        fs::write(&original, b"previous").unwrap();
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let units = [request(listener.local_addr().unwrap().port())];
        let service = async {
            let mut socket = accept(&listener, None).await;
            send(&mut socket, 200, 6, &format!("ETag: {TAG}\r\n"), b"abc").await;
            let marker = folder.join("01.mp3.part.resume.part");
            timeout(Duration::from_secs(4), async {
                while !marker.is_file() {
                    sleep(Duration::from_millis(5)).await;
                }
            })
            .await
            .unwrap();
            let (other, rows) = open(temp.path());
            assert!(matches!(
                other.enqueue(spec(), 2).await,
                Err(DownloadError::Cancelled(_))
            ));
            match operation {
                "pause" => {
                    other.pause(ID, 3).unwrap();
                }
                "delete" => {
                    rows.delete_download_item(ID).unwrap();
                }
                "replace" => {
                    rows.delete_download_item(ID).unwrap();
                    other.enqueue(spec(), 4).await.unwrap();
                }
                "hide" => db.set_site_hidden("asmr100", true).unwrap(),
                _ => unreachable!(),
            }
            // Keep the body blocked. The owner must notice the control without more traffic.
            let mut buf = [0u8; 16];
            let read = timeout(Duration::from_secs(3), socket.read(&mut buf))
                .await
                .unwrap();
            assert!(read.is_err() || read.unwrap() == 0);
        };
        let (out, ()) = tokio::join!(worker.run_file_download(ID, &units, 2), service);
        assert!(out.is_err());
        assert_eq!(fs::read(&original).unwrap(), b"previous");
        if operation == "hide" {
            assert!(db.list_download_items(None).unwrap().is_empty());
            assert!(worker.run_file_download(ID, &units, 5).await.is_err());
            db.set_site_hidden("asmr100", false).unwrap();
        }
        let saved = db.file_download(ID).unwrap();
        if operation == "delete" {
            assert!(saved.is_none());
            continue;
        }
        let saved = saved.unwrap();
        assert_eq!(saved.completed_units, 0);
        if operation == "replace" {
            assert_eq!((saved.created_at, saved.status.as_str()), (4, "QUEUED"));
            continue;
        }
        let (reopened, _) = open(temp.path());
        if operation == "pause" {
            assert_eq!(saved.status, "PAUSED");
            assert!(reopened.run_file_download(ID, &units, 6).await.is_err());
            reopened.resume(ID, 7).unwrap();
        }
        let service = async {
            let mut socket = accept(&listener, Some(3)).await;
            send(
                &mut socket,
                206,
                3,
                &format!("ETag: {TAG}\r\nContent-Range: bytes 3-5/6\r\n"),
                b"def",
            )
            .await;
        };
        let (out, ()) = tokio::join!(reopened.run_file_download(ID, &units, 8), service);
        out.unwrap();
        assert_eq!(fs::read(&original).unwrap(), b"abcdef");
    }
}

#[tokio::test]
async fn malformed_ranges_changed_validators_and_corrupt_files_never_mix_versions() {
    for mode in [
        "offset",
        "version",
        "weak",
        "ignored",
        "corrupt",
        "complete",
        "mismatched416",
        "legacy",
        "encoding",
        "duplicate",
        "truncated",
    ] {
        let temp = TempDirGuard::new(mode);
        let (worker, db) = open(temp.path());
        worker.enqueue(spec(), 1).await.unwrap();
        let folder = worker.layout().audio_item_dir("asmr100", "record");
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let units = [request(listener.local_addr().unwrap().port())];
        let prefix = if mode == "complete" {
            b"abcdef".as_slice()
        } else {
            b"abc"
        };
        checkpoint(&folder, &units[0], prefix, 6);
        if mode == "corrupt" {
            fs::write(folder.join("01.mp3.part"), b"BAD").unwrap();
        }
        if mode == "legacy" {
            fs::write(folder.join("01.mp3.part.resume.part"), [0; 72]).unwrap();
        }
        let service = async {
            if mode != "legacy" {
                let mut socket = accept(&listener, Some(prefix.len() as u64)).await;
                match mode {
                    "ignored" => {
                        send(&mut socket, 200, 6, "", b"UVWXYZ").await;
                        return;
                    }
                    "complete" | "mismatched416" => {
                        send(
                            &mut socket,
                            416,
                            0,
                            &format!("ETag: {TAG}\r\nContent-Range: bytes */6\r\n"),
                            &[],
                        )
                        .await;
                        if mode == "complete" {
                            return;
                        }
                    }
                    "encoding" | "duplicate" => {
                        let extra = if mode == "encoding" {
                            "Content-Encoding: gzip\r\n"
                        } else {
                            "ETag: \"other\"\r\n"
                        };
                        send(
                            &mut socket,
                            206,
                            3,
                            &format!("ETag: {TAG}\r\nContent-Range: bytes 3-5/6\r\n{extra}"),
                            b"def",
                        )
                        .await;
                        return;
                    }
                    "truncated" => {
                        send(
                            &mut socket,
                            206,
                            3,
                            &format!("ETag: {TAG}\r\nContent-Range: bytes 3-5/6\r\n"),
                            b"d",
                        )
                        .await;
                        drop(socket);
                        let mut retry = accept(&listener, Some(4)).await;
                        send(
                            &mut retry,
                            206,
                            2,
                            &format!("ETag: {TAG}\r\nContent-Range: bytes 4-5/6\r\n"),
                            b"ef",
                        )
                        .await;
                        return;
                    }
                    _ => {
                        let start = if mode == "offset" { 2 } else { 3 };
                        let version = match mode {
                            "version" => "\"other\"",
                            "weak" => "W/\"strong-origin-version\"",
                            _ => TAG,
                        };
                        send(
                            &mut socket,
                            206,
                            3,
                            &format!("ETag: {version}\r\nContent-Range: bytes {start}-5/6\r\n"),
                            b"def",
                        )
                        .await;
                    }
                }
            }
            let mut full = accept(&listener, None).await;
            send(&mut full, 200, 6, "", b"UVWXYZ").await;
        };
        let (out, ()) = tokio::join!(worker.run_file_download(ID, &units, 2), service);
        let row = db.file_download(ID).unwrap().unwrap();
        if matches!(mode, "encoding" | "duplicate") {
            assert!(matches!(out, Err(DownloadError::Integrity(_))));
            assert_eq!(row.status, "FAILED");
            assert!(!folder.join("01.mp3").exists());
            continue;
        }
        out.unwrap();
        let expected = if matches!(mode, "complete" | "truncated") {
            b"abcdef"
        } else {
            b"UVWXYZ"
        };
        assert_eq!(
            &fs::read(folder.join("01.mp3")).unwrap(),
            expected,
            "{mode}"
        );
        assert_eq!(row.downloaded_bytes, 6);
        assert_eq!(row.status, "COMPLETED");
    }
}

#[tokio::test]
async fn novel_restart_audits_completed_files_and_reuses_only_valid_chapters() {
    let temp = TempDirGuard::new("chapters");
    let mut task = spec();
    task.download_id = "novel:many".into();
    task.site_id = "novel".into();
    task.kind = DownloadMediaKind::Novel;
    task.total_units = 3;
    let id = task.download_id.clone();
    let routes = (1..=3)
        .map(|n| (format!("/{n}"), vec![n as u8; n]))
        .collect();
    let server = MockHttpServer::start(routes).await;
    let units: Vec<_> = (1..=3)
        .map(|i| FileUnitRequest {
            key: format!("chapter-{i}"),
            file_name: format!("{i}.txt"),
            url: format!("{}/{i}", server.base_url),
            label: String::new(),
            expected_bytes: None,
            referer: None,
        })
        .collect();
    let (worker, db) = open(temp.path());
    let folder = worker.layout().novel_item_dir("novel", "record");
    worker.enqueue(task, 100).await.unwrap();
    let mut duplicate = units.clone();
    duplicate[1].file_name = "1.TXT".into();
    assert!(worker
        .run_file_download(&id, &duplicate, 101)
        .await
        .is_err());
    duplicate[1].file_name = "../1.txt".into();
    assert!(worker
        .run_file_download(&id, &duplicate, 101)
        .await
        .is_err());
    assert!(server.take_requests().is_empty());
    worker.run_file_download(&id, &units, 102).await.unwrap();
    assert_eq!(server.take_requests(), ["/1", "/2", "/3"]);
    db.edit_library_download(&id, Some("QUEUED"), None, Some(true))
        .unwrap();
    fs::write(folder.join("2.txt"), [9, 9]).unwrap();
    fs::remove_file(folder.join("3.txt")).unwrap();
    let (later, db) = open(temp.path());
    let report = later.run_file_download(&id, &units, 103).await.unwrap();
    assert_eq!(report.skipped_units, ["chapter-1"]);
    assert_eq!(report.downloaded_bytes, 5);
    assert_eq!(server.take_requests(), ["/2", "/3"]);
    let row = db.file_download(&id).unwrap().unwrap();
    assert!(row.pinned_keep);
    assert_eq!((row.completed_units, row.downloaded_bytes), (3, 6));
    assert_eq!(fs::read(folder.join("2.txt")).unwrap(), [2, 2]);
    assert_eq!(fs::read(folder.join("3.txt")).unwrap(), [3, 3, 3]);
    let manifest = read_manifest(&folder).unwrap().unwrap();
    assert!(manifest
        .units
        .iter()
        .all(|u| u.completed && u.url.is_empty() && u.source_sha256.is_some()));
}

#[tokio::test]
async fn resolved_download_rejects_redirect_before_contacting_other_origin() {
    let root = TempDirGuard::new("blocked-redirect");
    let (worker, db) = open(root.path());
    worker.enqueue(spec(), 1).await.unwrap();
    let first = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let blocked = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port = first.local_addr().unwrap().port();
    let serve = async {
        let mut socket = accept(&first, None).await;
        let location = format!(
            "Location: http://{}/target\r\n",
            blocked.local_addr().unwrap()
        );
        send(&mut socket, 302, 0, &location, &[]).await;
    };
    let units = [request(port)];
    let allow = |url: &url::Url| url.port() == Some(port);
    let row = db.file_download(ID).unwrap().unwrap();
    let (out, ()) = tokio::join!(
        worker.run_resolved_file_download(
            row,
            &units,
            2,
            Some(ResolvedFileSource {
                allows: &allow,
                refresh_expired: true
            })
        ),
        serve
    );
    assert!(matches!(out, Err(DownloadError::Integrity(_))));
    assert!(
        timeout(std::time::Duration::from_millis(100), blocked.accept())
            .await
            .is_err()
    );
    assert_eq!(db.file_download(ID).unwrap().unwrap().status, "FAILED");
}

#[tokio::test]
async fn expired_resolved_source_can_refresh_without_requeueing_a_paused_generation() {
    for last_status in [200, 403, 410] {
        let root = TempDirGuard::new("refresh");
        let (worker, db) = open(root.path());
        worker.enqueue(spec(), 1).await.unwrap();
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = listener.local_addr().unwrap().port();
        let allow = |url: &url::Url| url.port() == Some(port);
        let mut unit = request(port);
        for (i, status) in [403, last_status].into_iter().enumerate() {
            let serve = async {
                let mut socket = accept(&listener, None).await;
                send(&mut socket, status, 3, "", b"abc").await;
            };
            let row = db.file_download(ID).unwrap().unwrap();
            unit.url = format!("http://127.0.0.1:{port}/audio?signature={i}");
            let policy = ResolvedFileSource {
                allows: &allow,
                refresh_expired: i == 0,
            };
            let (result, ()) = tokio::join!(
                worker.run_resolved_file_download(
                    row,
                    std::slice::from_ref(&unit),
                    2,
                    Some(policy)
                ),
                serve
            );
            assert_eq!(result.is_ok(), status == 200);
            let status = db.file_download(ID).unwrap().unwrap().status;
            assert_eq!(
                status,
                if i == 0 {
                    "DOWNLOADING"
                } else if last_status == 200 {
                    "COMPLETED"
                } else {
                    "FAILED"
                }
            );
            if i == 0 {
                worker.pause(ID, 3).unwrap();
                let row = db.file_download(ID).unwrap().unwrap();
                assert!(matches!(
                    worker
                        .run_resolved_file_download(row, std::slice::from_ref(&unit), 4, None)
                        .await,
                    Err(DownloadError::Cancelled(_))
                ));
                worker.resume(ID, 5).unwrap();
            }
        }
    }
}
