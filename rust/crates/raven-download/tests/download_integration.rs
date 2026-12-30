use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use raven_db::RavenDb;
use raven_download::{
    atomic_write_bytes, execute_cleanup, inspect_gallery_dir, migrate_private_to_shared,
    plan_cleanup_candidates, read_manifest, read_sidecar, remove_candidate_files, sha256_file,
    write_sidecar, CleanupReason, DeletionGenerationGuard, DiskSidecarRecord, DownloadCoordinator,
    DownloadErrorClassifier, DownloadFailureCategory, DownloadMediaKind, DownloadNetworkPolicy,
    DownloadStatus, DownloadTaskSpec, FileUnitRequest, GalleryPageRequest, OfflineCleanupPolicy,
    OfflineFileManifest, OfflineItemRecord, RetryDecision, StorageLayout,
    StorageLocation, DAY_MS, GALLERY_COMPLETE_MARKER,
};
use raven_net::{HostPacer, RavenHttpPool, SitePacingPolicy};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;

#[path = "download_integration/recovery.rs"]
mod recovery;

const VALID_1X1_PNG: &[u8] = &[
    0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, // PNG signature
    0x00, 0x00, 0x00, 0x0D, // IHDR length
    0x49, 0x48, 0x44, 0x52, // "IHDR"
    0x00, 0x00, 0x00, 0x01, // width = 1
    0x00, 0x00, 0x00, 0x01, // height = 1
    0x08, 0x06, 0x00, 0x00, 0x00, // 8-bit RGBA
    0x1F, 0x15, 0xC4, 0x89, // IHDR CRC
    0x00, 0x00, 0x00, 0x0A, // IDAT length
    0x49, 0x44, 0x41, 0x54, // "IDAT"
    0x78, 0x9C, 0x63, 0x00, 0x01, 0x00, 0x00, 0x05, 0x00, 0x01, // zlib stream
    0x0D, 0x0A, 0x2D, 0xB4, // IDAT CRC
    0x00, 0x00, 0x00, 0x00, // IEND length
    0x49, 0x45, 0x4E, 0x44, // "IEND"
    0xAE, 0x42, 0x60, 0x82, // IEND CRC
];

struct TempDirGuard {
    path: PathBuf,
}

impl TempDirGuard {
    fn new(label: &str) -> Self {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .expect("system time")
            .as_nanos();
        let pid = std::process::id();
        let path = std::env::temp_dir().join(format!("raven_dl_test_{label}_{pid}_{nanos}"));
        fs::create_dir_all(&path).expect("create temp dir");
        Self { path }
    }

    fn path(&self) -> &Path {
        &self.path
    }
}

impl Drop for TempDirGuard {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.path);
    }
}

struct MockHttpServer {
    base_url: String,
    requests: Arc<Mutex<Vec<String>>>,
    handle: tokio::task::JoinHandle<()>,
}

impl MockHttpServer {
    async fn start(routes: HashMap<String, Vec<u8>>) -> Self {
        let listener = TcpListener::bind("127.0.0.1:0")
            .await
            .expect("bind local mock server");
        let addr = listener.local_addr().expect("local addr");
        let requests = Arc::new(Mutex::new(Vec::new()));
        let req_log = Arc::clone(&requests);
        let routes = Arc::new(routes);

        let handle = tokio::spawn(async move {
            loop {
                let Ok((mut socket, _)) = listener.accept().await else {
                    break;
                };
                let req_log = Arc::clone(&req_log);
                let routes = Arc::clone(&routes);
                tokio::spawn(async move {
                    let mut buf = Vec::with_capacity(1024);
                    let mut chunk = [0u8; 512];
                    loop {
                        match socket.read(&mut chunk).await {
                            Ok(0) => return,
                            Ok(n) => {
                                buf.extend_from_slice(&chunk[..n]);
                                if buf.windows(4).any(|w| w == b"\r\n\r\n") || buf.len() > 16_384 {
                                    break;
                                }
                            }
                            Err(_) => return,
                        }
                    }
                    let req_text = String::from_utf8_lossy(&buf);
                    let path = req_text
                        .lines()
                        .next()
                        .and_then(|line| line.split_whitespace().nth(1))
                        .unwrap_or("/")
                        .to_owned();
                    if let Ok(mut guard) = req_log.lock() {
                        guard.push(path.clone());
                    }
                    let (status_line, body) = match routes.get(&path) {
                        Some(data) => ("HTTP/1.1 200 OK", data.as_slice()),
                        None => ("HTTP/1.1 404 Not Found", b"not found".as_slice()),
                    };
                    let header = format!(
                        "{status_line}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                        body.len()
                    );
                    let _ = socket.write_all(header.as_bytes()).await;
                    let _ = socket.write_all(body).await;
                    let _ = socket.flush().await;
                });
            }
        });

        Self {
            base_url: format!("http://{addr}"),
            requests,
            handle,
        }
    }

    fn take_requests(&self) -> Vec<String> {
        let mut guard = self.requests.lock().expect("requests lock");
        std::mem::take(&mut *guard)
    }
}

impl Drop for MockHttpServer {
    fn drop(&mut self) {
        self.handle.abort();
    }
}

fn fast_pacing() -> SitePacingPolicy {
    SitePacingPolicy {
        min_interval: Duration::ZERO,
        burst: 8,
        default_cooldown: Duration::from_millis(10),
        max_cooldown: Duration::from_millis(50),
    }
}

fn make_coordinator(layout: StorageLayout) -> (DownloadCoordinator, Arc<RavenDb>) {
    let db = Arc::new(RavenDb::open(":memory:").expect("open in-memory db"));
    let http = Arc::new(RavenHttpPool::new().expect("build http pool"));
    let pacer = Arc::new(HostPacer::default());
    let guard = Arc::new(DeletionGenerationGuard::new());
    let coordinator =
        DownloadCoordinator::new(Arc::clone(&db), http, pacer, guard, layout)
            .with_pacing_policy(fast_pacing());
    (coordinator, db)
}

#[test]
fn error_classifier_matches_v1_backoff_retry_after_and_tls_rules() {
    assert_eq!(DownloadErrorClassifier::MAX_ATTEMPTS, 3);
    assert_eq!(DownloadErrorClassifier::MAX_AUTO_WAIT, Duration::from_secs(30));
    assert_eq!(
        DownloadErrorClassifier::MAX_RETRY_AFTER,
        Duration::from_secs(7 * 24 * 60 * 60)
    );

    // Backoff schedule: 1s -> 2s -> 4s
    assert_eq!(DownloadErrorClassifier::backoff_delay(1), Duration::from_secs(1));
    assert_eq!(DownloadErrorClassifier::backoff_delay(2), Duration::from_secs(2));
    assert_eq!(DownloadErrorClassifier::backoff_delay(3), Duration::from_secs(4));
    assert_eq!(DownloadErrorClassifier::backoff_delay(9), Duration::from_secs(4));

    let now = SystemTime::UNIX_EPOCH + Duration::from_secs(1_700_000_000);

    // 429/503 with Retry-After <= 30s -> RetryInPlace
    assert_eq!(
        DownloadErrorClassifier::classify_http_status(429, Some("12"), now, 1),
        RetryDecision::RetryInPlace(Duration::from_secs(12))
    );
    assert_eq!(
        DownloadErrorClassifier::classify_http_status(503, Some("30"), now, 1),
        RetryDecision::RetryInPlace(Duration::from_secs(30))
    );

    // 429/503 with Retry-After > 30s -> RetryWait clamped to 7 days
    assert_eq!(
        DownloadErrorClassifier::classify_http_status(429, Some("31"), now, 1),
        RetryDecision::RetryWait(Duration::from_secs(31))
    );
    let huge = (30 * 24 * 60 * 60).to_string();
    assert_eq!(
        DownloadErrorClassifier::classify_http_status(503, Some(&huge), now, 1),
        RetryDecision::RetryWait(DownloadErrorClassifier::MAX_RETRY_AFTER)
    );

    // Retry exhaustion at MAX_ATTEMPTS
    assert_eq!(
        DownloadErrorClassifier::classify_http_status(429, Some("5"), now, 3),
        RetryDecision::Fail(DownloadFailureCategory::RateLimited)
    );
    assert_eq!(
        DownloadErrorClassifier::classify_http_status(404, None, now, 1),
        RetryDecision::Fail(DownloadFailureCategory::HttpFatal)
    );

    // Transient network/TLS interruption vs genuine certificate failure
    let (cat_transient, dec_transient) =
        DownloadErrorClassifier::classify_message("tls handshake connection reset by peer", 1);
    assert_eq!(cat_transient, DownloadFailureCategory::Network);
    assert_eq!(dec_transient, RetryDecision::RetryInPlace(Duration::from_secs(1)));

    let (cat_tls, dec_tls) = DownloadErrorClassifier::classify_message(
        "invalid peer certificate: UnknownIssuer",
        1,
    );
    assert_eq!(cat_tls, DownloadFailureCategory::Tls);
    assert_eq!(dec_tls, RetryDecision::Fail(DownloadFailureCategory::Tls));
}

#[tokio::test]
async fn deletion_generation_guard_fences_stale_commits_and_blocks_waiters() {
    let guard = Arc::new(DeletionGenerationGuard::new());
    let id = "site:item-1";

    let g0 = guard.capture_generation(id);
    assert!(guard.can_commit(id, g0));

    let removal = guard.begin_removal(id);
    assert!(guard.is_removing(id));
    assert!(!guard.can_commit(id, g0));

    let waiter_guard = Arc::clone(&guard);
    let unblocked = Arc::new(std::sync::atomic::AtomicBool::new(false));
    let flag_clone = Arc::clone(&unblocked);
    let waiter = tokio::spawn(async move {
        waiter_guard.wait_for_removal(id).await;
        flag_clone.store(true, std::sync::atomic::Ordering::SeqCst);
    });

    tokio::time::sleep(Duration::from_millis(30)).await;
    assert!(
        !unblocked.load(std::sync::atomic::Ordering::SeqCst),
        "waiter must remain blocked while RemovalGuard is held"
    );

    drop(removal);
    waiter.await.expect("waiter task completed");
    assert!(unblocked.load(std::sync::atomic::Ordering::SeqCst));
    assert!(!guard.is_removing(id));
    assert!(!guard.can_commit(id, g0));

    let g1 = guard.capture_generation(id);
    assert!(g1 > g0);
    assert!(guard.can_commit(id, g1));
}

#[test]
fn storage_migration_verifies_sha256_preserves_private_and_creates_nomedia() {
    let temp = TempDirGuard::new("migration");
    let private = StorageLayout::private(temp.path().join("private"));
    let shared = StorageLayout::shared(temp.path().join("shared"));
    private.ensure_dirs().expect("ensure private");

    let video_cache_file = private.video_cache_dir().join("span-0.exo");
    atomic_write_bytes(&video_cache_file, b"video-span-payload").expect("write video cache");

    let video_sidecar = private.video_sidecar_path("hanime1", "v1", "1080p");
    write_sidecar(
        &video_sidecar,
        &DiskSidecarRecord {
            schema: 1,
            download_id: "hanime1:v1:1080p".to_owned(),
            site_id: "hanime1".to_owned(),
            media_id: "v1".to_owned(),
            quality: "1080p".to_owned(),
            title: "Sample Video".to_owned(),
            url: "https://example.test/v1".to_owned(),
            cover_url: String::new(),
            kind: "VIDEO".to_owned(),
            source_root: StorageLocation::Private,
            total_pages: 0,
            completed_pages: 0,
            bytes: 18,
            tags: vec!["tag-a".to_owned()],
            authors: vec![],
            description: String::new(),
            status: "COMPLETED".to_owned(),
            completed_at_ms: 1_000,
            updated_at_ms: 1_000,
            is_site_download: Some(false),
        },
    )
    .expect("write sidecar");

    let gallery_dir = private.gallery_item_dir("ehentai", "g1");
    let page_1 = gallery_dir.join("0001.png");
    let book_json = private.gallery_book_meta_path(&gallery_dir);
    let complete = private.gallery_complete_marker(&gallery_dir);
    atomic_write_bytes(&page_1, VALID_1X1_PNG).expect("write page 1");
    atomic_write_bytes(&book_json, br#"{"title":"Book"}"#).expect("write book.json");
    atomic_write_bytes(&complete, b"ok").expect("write complete");

    let report = migrate_private_to_shared(&private, &shared).expect("migrate");
    assert!(report.verified_sha256);
    assert_eq!(report.copied_files, 5);
    assert_eq!(report.skipped_files, 0);
    assert_eq!(report.gallery_dirs_completed, 1);

    // SHA-256 parity across migrated files
    assert_eq!(
        sha256_file(&video_cache_file).expect("src hash"),
        sha256_file(&shared.video_cache_dir().join("span-0.exo")).expect("dst hash")
    );
    let dst_gallery = shared.gallery_item_dir("ehentai", "g1");
    assert_eq!(
        sha256_file(&page_1).expect("src page hash"),
        sha256_file(&dst_gallery.join("0001.png")).expect("dst page hash")
    );
    assert!(shared.gallery_complete_marker(&dst_gallery).is_file());

    // Sidecar roundtrip
    let loaded = read_sidecar(&shared.video_sidecar_path("hanime1", "v1", "1080p"))
        .expect("read sidecar")
        .expect("sidecar present");
    assert_eq!(loaded.download_id, "hanime1:v1:1080p");
    assert_eq!(loaded.tags, vec!["tag-a".to_owned()]);

    // .nomedia created in shared directories
    assert!(shared.root.join(".nomedia").is_file());
    assert!(shared.comics_dir().join(".nomedia").is_file());
    assert!(shared.videos_dir().join(".nomedia").is_file());

    // Private source files MUST remain intact
    assert!(video_cache_file.is_file());
    assert!(video_sidecar.is_file());
    assert!(page_1.is_file());
    assert!(complete.is_file());

    // Re-running migration skips already-identical verified files
    let rerun = migrate_private_to_shared(&private, &shared).expect("re-migrate");
    assert_eq!(rerun.copied_files, 0);
    assert_eq!(rerun.skipped_files, 5);
}

#[tokio::test]
async fn cleanup_enforces_all_rules_protects_pinned_and_preserves_source_root() {
    let temp = TempDirGuard::new("cleanup");
    let private = StorageLayout::private(temp.path().join("private"));
    let shared = StorageLayout::shared(temp.path().join("shared"));
    private.ensure_dirs().expect("private dirs");
    shared.ensure_dirs().expect("shared dirs");

    let now_ms = 40 * DAY_MS;

    // Seed two real gallery directories in different roots (Private vs Shared)
    let priv_item_dir = private.gallery_item_dir("s1", "old-priv");
    let shared_item_dir = shared.gallery_item_dir("s1", "read-shared");
    atomic_write_bytes(&priv_item_dir.join("0001.png"), VALID_1X1_PNG).expect("seed priv");
    atomic_write_bytes(&shared_item_dir.join("0001.png"), VALID_1X1_PNG).expect("seed shared");

    let items = vec![
        OfflineItemRecord {
            download_id: "s1:old-priv".to_owned(),
            site_id: "s1".to_owned(),
            media_id: "old-priv".to_owned(),
            series_id: None,
            kind: DownloadMediaKind::Gallery,
            source_root: StorageLocation::Private,
            completed: true,
            pinned_keep: false,
            is_read: false,
            last_accessed_at_ms: now_ms - 10 * DAY_MS,
            updated_at_ms: 10,
            size_bytes: 100,
        },
        OfflineItemRecord {
            download_id: "s1:pinned-old".to_owned(),
            site_id: "s1".to_owned(),
            media_id: "pinned-old".to_owned(),
            series_id: Some("ser1".to_owned()),
            kind: DownloadMediaKind::Gallery,
            source_root: StorageLocation::Private,
            completed: true,
            pinned_keep: true,
            is_read: true,
            last_accessed_at_ms: now_ms - 30 * DAY_MS,
            updated_at_ms: 5,
            size_bytes: 200,
        },
        OfflineItemRecord {
            download_id: "s1:ser1:ch1".to_owned(),
            site_id: "s1".to_owned(),
            media_id: "ser1:ch1".to_owned(),
            series_id: Some("ser1".to_owned()),
            kind: DownloadMediaKind::Gallery,
            source_root: StorageLocation::Shared,
            completed: true,
            pinned_keep: false,
            is_read: false,
            last_accessed_at_ms: now_ms - DAY_MS,
            updated_at_ms: 20,
            size_bytes: 300,
        },
        OfflineItemRecord {
            download_id: "s1:ser1:ch2".to_owned(),
            site_id: "s1".to_owned(),
            media_id: "ser1:ch2".to_owned(),
            series_id: Some("ser1".to_owned()),
            kind: DownloadMediaKind::Gallery,
            source_root: StorageLocation::Shared,
            completed: true,
            pinned_keep: false,
            is_read: false,
            last_accessed_at_ms: now_ms - DAY_MS,
            updated_at_ms: 30,
            size_bytes: 300,
        },
        OfflineItemRecord {
            download_id: "s1:ser1:ch3".to_owned(),
            site_id: "s1".to_owned(),
            media_id: "ser1:ch3".to_owned(),
            series_id: Some("ser1".to_owned()),
            kind: DownloadMediaKind::Gallery,
            source_root: StorageLocation::Shared,
            completed: true,
            pinned_keep: false,
            is_read: false,
            last_accessed_at_ms: now_ms - DAY_MS,
            updated_at_ms: 40,
            size_bytes: 300,
        },
        OfflineItemRecord {
            download_id: "s1:read-shared".to_owned(),
            site_id: "s1".to_owned(),
            media_id: "read-shared".to_owned(),
            series_id: None,
            kind: DownloadMediaKind::Gallery,
            source_root: StorageLocation::Shared,
            completed: true,
            pinned_keep: false,
            is_read: true,
            last_accessed_at_ms: now_ms - DAY_MS,
            updated_at_ms: 50,
            size_bytes: 400,
        },
    ];

    let policy = OfflineCleanupPolicy {
        cleanup_days: Some(7),
        series_retention_max_chapters: Some(2),
        auto_delete_read_chapters: true,
    };

    let candidates = plan_cleanup_candidates(&items, &policy, now_ms);
    let ids: Vec<&str> = candidates.iter().map(|c| c.download_id.as_str()).collect();
    assert!(!ids.contains(&"s1:pinned-old"), "pinned_keep must NEVER be deleted");
    assert!(ids.contains(&"s1:old-priv"));
    assert!(ids.contains(&"s1:ser1:ch1"));
    assert!(ids.contains(&"s1:read-shared"));
    assert!(!ids.contains(&"s1:ser1:ch2"));
    assert!(!ids.contains(&"s1:ser1:ch3"));

    let old_priv = candidates
        .iter()
        .find(|c| c.download_id == "s1:old-priv")
        .expect("old-priv candidate");
    assert_eq!(old_priv.source_root, StorageLocation::Private);
    assert!(old_priv.reasons.contains(&CleanupReason::ExpiredByDays));

    let ch1 = candidates
        .iter()
        .find(|c| c.download_id == "s1:ser1:ch1")
        .expect("ch1 candidate");
    assert_eq!(ch1.source_root, StorageLocation::Shared);
    assert!(ch1.reasons.contains(&CleanupReason::SeriesRetentionLimit));

    let read_shared = candidates
        .iter()
        .find(|c| c.download_id == "s1:read-shared")
        .expect("read-shared candidate");
    assert_eq!(read_shared.source_root, StorageLocation::Shared);
    assert!(read_shared.reasons.contains(&CleanupReason::ReadCompleted));

    // Create a decoy copy in the WRONG root to prove deletion only touches `candidate.source_root`
    let decoy_shared = shared.gallery_item_dir("s1", "old-priv");
    let decoy_priv = private.gallery_item_dir("s1", "read-shared");
    atomic_write_bytes(&decoy_shared.join("0001.png"), VALID_1X1_PNG).expect("decoy shared");
    atomic_write_bytes(&decoy_priv.join("0001.png"), VALID_1X1_PNG).expect("decoy priv");

    let guard = DeletionGenerationGuard::new();
    let active = HashSet::new();
    let report = execute_cleanup(&candidates, &guard, &active, |cand| {
        let res = remove_candidate_files(&private, &shared, cand);
        async move { res }
    })
    .await;

    assert_eq!(report.failed.len(), 0);
    assert_eq!(report.deleted_ids.len(), 3);
    assert!(!priv_item_dir.exists(), "deleted from Private root");
    assert!(!shared_item_dir.exists(), "deleted from Shared root");
    assert!(decoy_shared.exists(), "must NOT delete from wrong root (Shared)");
    assert!(decoy_priv.exists(), "must NOT delete from wrong root (Private)");
}

#[tokio::test]
async fn network_policy_never_overrides_manual_pause_and_db_projection_roundtrips() {
    let temp = TempDirGuard::new("network_policy");
    let layout = StorageLayout::private(temp.path());
    layout.ensure_dirs().expect("dirs");
    let (coord, db) = make_coordinator(layout);

    let spec_a = DownloadTaskSpec {
        download_id: "s1:a".to_owned(),
        site_id: "s1".to_owned(),
        media_id: "a".to_owned(),
        url: "https://example.test/a".to_owned(),
        title: "Task A".to_owned(),
        cover_url: String::new(),
        kind: DownloadMediaKind::Gallery,
        quality: None,
        group_name: "Series".to_owned(),
        selected_pages: vec![1, 2, 3],
        total_units: 3,
        total_bytes: Some(300),
        priority: 10,
        storage_location: StorageLocation::Private,
        pinned_keep: true,
        is_site_download: Some(false),
        tags: vec!["fav".to_owned()],
    };
    let mut spec_b = spec_a.clone();
    spec_b.download_id = "s1:b".to_owned();
    spec_b.media_id = "b".to_owned();
    spec_b.title = "Task B".to_owned();

    coord.enqueue(spec_a, 100).await.expect("enqueue A");
    coord.enqueue(spec_b, 100).await.expect("enqueue B");
    coord.pause("s1:a", 110).expect("manual pause A");

    // Switch to metered + unmetered_only => auto-pauses B, leaves A manually paused
    coord
        .apply_network_policy(
            DownloadNetworkPolicy {
                is_connected: true,
                is_metered: true,
                unmetered_only: true,
            },
            120,
        )
        .expect("apply metered");
    let a = coord.get_task("s1:a").expect("get A");
    let b = coord.get_task("s1:b").expect("get B");
    assert!(a.manual_paused);
    assert!(!a.auto_waiting_network);
    assert_eq!(a.status, DownloadStatus::Paused);
    assert!(!b.manual_paused);
    assert!(b.auto_waiting_network);
    assert_eq!(b.status, DownloadStatus::Paused);

    // Switch back to unmetered => auto-resumes B, MUST NOT override manually paused A
    coord
        .apply_network_policy(
            DownloadNetworkPolicy {
                is_connected: true,
                is_metered: false,
                unmetered_only: true,
            },
            130,
        )
        .expect("apply unmetered");
    let a2 = coord.get_task("s1:a").expect("get A");
    let b2 = coord.get_task("s1:b").expect("get B");
    assert!(a2.manual_paused);
    assert_eq!(a2.status, DownloadStatus::Paused);
    assert!(!b2.auto_waiting_network);
    assert_eq!(b2.status, DownloadStatus::Queued);

    // Verify DB projection roundtrip
    let rows = db.list_download_items(None).expect("list download items");
    assert_eq!(rows.len(), 2);
    let row_a = rows.iter().find(|r| r.id == "s1:a").expect("row A");
    assert_eq!(row_a.status, "PAUSED");
    assert_eq!(row_a.kind, "COMIC");
    assert_eq!(row_a.storage_location, "PRIVATE");
    assert!(row_a.pinned_keep);
    assert_eq!(row_a.selected_pages, "[1,2,3]");
    assert_eq!(row_a.tags_json, "[\"fav\"]");
}

#[tokio::test]
async fn gallery_download_and_targeted_repair_only_fetch_broken_or_missing_pages() {
    let mut routes = HashMap::new();
    routes.insert("/p1.png".to_owned(), VALID_1X1_PNG.to_vec());
    routes.insert("/p2.png".to_owned(), VALID_1X1_PNG.to_vec());
    routes.insert("/p3.png".to_owned(), VALID_1X1_PNG.to_vec());
    let server = MockHttpServer::start(routes).await;

    let temp = TempDirGuard::new("gallery_repair");
    let layout = StorageLayout::private(temp.path());
    layout.ensure_dirs().expect("dirs");
    let (coord, _db) = make_coordinator(layout);

    let gallery_dir = coord.layout().gallery_item_dir("mock", "g1");
    let pages = vec![
        GalleryPageRequest {
            index: 1,
            file_name: "0001.png".to_owned(),
            url: format!("{}/p1.png", server.base_url),
            referer: None,
        },
        GalleryPageRequest {
            index: 2,
            file_name: "0002.png".to_owned(),
            url: format!("{}/p2.png", server.base_url),
            referer: None,
        },
        GalleryPageRequest {
            index: 3,
            file_name: "0003.png".to_owned(),
            url: format!("{}/p3.png", server.base_url),
            referer: None,
        },
    ];

    let dl = coord
        .download_gallery_pages("mock:g1", &gallery_dir, &pages, 1_000)
        .await
        .expect("initial download");
    assert_eq!(dl.downloaded_pages, vec![1, 2, 3]);
    assert!(dl.wrote_complete_marker);
    assert_eq!(server.take_requests().len(), 3);
    assert!(inspect_gallery_dir(&gallery_dir, &pages).is_healthy());

    // Corrupt page 2 and delete page 3 -> repair must fetch ONLY p2 and p3
    atomic_write_bytes(&gallery_dir.join("0002.png"), b"corrupt-bytes").expect("corrupt p2");
    fs::remove_file(gallery_dir.join("0003.png")).expect("delete p3");
    let audit = inspect_gallery_dir(&gallery_dir, &pages);
    assert_eq!(audit.valid_pages, vec![1]);
    assert_eq!(audit.corrupt_pages, vec![2]);
    assert_eq!(audit.missing_pages, vec![3]);

    let repaired = coord
        .repair_gallery("mock:g1", &gallery_dir, &pages, 2_000)
        .await
        .expect("repair p2 and p3");
    assert_eq!(repaired.downloaded_pages, vec![2, 3]);
    assert!(repaired.wrote_complete_marker);
    let mut fetched = server.take_requests();
    fetched.sort();
    assert_eq!(fetched, vec!["/p2.png".to_owned(), "/p3.png".to_owned()]);
    assert!(inspect_gallery_dir(&gallery_dir, &pages).is_healthy());

    // Remove ONLY the `complete` marker -> repair must restore it with ZERO HTTP requests
    fs::remove_file(gallery_dir.join(GALLERY_COMPLETE_MARKER)).expect("remove marker");
    let marker_only = coord
        .repair_gallery("mock:g1", &gallery_dir, &pages, 3_000)
        .await
        .expect("repair marker only");
    assert!(marker_only.downloaded_pages.is_empty());
    assert!(marker_only.wrote_complete_marker);
    assert!(
        server.take_requests().is_empty(),
        "marker-only repair must make ZERO HTTP requests"
    );
    assert!(inspect_gallery_dir(&gallery_dir, &pages).is_healthy());
}

#[tokio::test]
async fn file_units_persist_manifest_and_resume_skips_completed_units() {
    let mut routes = HashMap::new();
    let ch1 = b"chapter-1-content".to_vec();
    let ch2 = b"chapter-2-content".to_vec();
    routes.insert("/ch1.txt".to_owned(), ch1.clone());
    routes.insert("/ch2.txt".to_owned(), ch2.clone());
    let server = MockHttpServer::start(routes).await;

    let temp = TempDirGuard::new("file_units");
    let layout = StorageLayout::private(temp.path());
    layout.ensure_dirs().expect("dirs");
    let (coord, _db) = make_coordinator(layout);
    let folder = coord.layout().novel_item_dir("mock", "n1");

    let manifest = OfflineFileManifest {
        site_id: "mock".to_owned(),
        media_id: "n1".to_owned(),
        kind: DownloadMediaKind::Novel,
        title: "Sample Novel".to_owned(),
        cover_url: String::new(),
        group_name: String::new(),
        url: "https://example.test/n1".to_owned(),
        description: String::new(),
        authors: vec!["Author".to_owned()],
        tags: vec![],
        units: vec![],
    };

    let units_first = vec![FileUnitRequest {
        key: "ch-1".to_owned(),
        file_name: "ch1.txt".to_owned(),
        url: format!("{}/ch1.txt", server.base_url),
        label: "Chapter 1".to_owned(),
        expected_bytes: Some(ch1.len() as u64),
        referer: None,
    }];
    let r1 = coord
        .download_file_units("mock:n1", &folder, manifest.clone(), &units_first, 1_000)
        .await
        .expect("download ch1");
    assert_eq!(r1.downloaded_units, vec!["ch-1".to_owned()]);
    assert_eq!(server.take_requests(), vec!["/ch1.txt".to_owned()]);

    // Resume with both chapters -> MUST skip ch-1 and only fetch ch-2
    let units_both = vec![
        units_first[0].clone(),
        FileUnitRequest {
            key: "ch-2".to_owned(),
            file_name: "ch2.txt".to_owned(),
            url: format!("{}/ch2.txt", server.base_url),
            label: "Chapter 2".to_owned(),
            expected_bytes: Some(ch2.len() as u64),
            referer: None,
        },
    ];
    let r2 = coord
        .download_file_units("mock:n1", &folder, manifest, &units_both, 2_000)
        .await
        .expect("resume with ch1+ch2");
    assert_eq!(r2.skipped_units, vec!["ch-1".to_owned()]);
    assert_eq!(r2.downloaded_units, vec!["ch-2".to_owned()]);
    assert_eq!(server.take_requests(), vec!["/ch2.txt".to_owned()]);

    let saved = read_manifest(&folder)
        .expect("read manifest")
        .expect("manifest exists");
    assert_eq!(saved.units.len(), 2);
    assert!(saved.units.iter().all(|u| u.completed && u.sha256.is_some()));
}
