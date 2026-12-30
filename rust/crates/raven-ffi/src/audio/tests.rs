use super::*;
use raven_download::{sha256_bytes_hex, write_manifest, OfflineFileManifest, OfflineFileUnit};
use raven_plugin_host::{
    HostHttpRequest, HostHttpResponse, PluginHttpTransport, TransportError, WasmPluginHost,
};
use std::{
    fs,
    sync::atomic::{AtomicUsize, Ordering},
};

const SITE: &str = "asmr100";
const PAGE: &str = "https://www.asmr-100.com/work/RJ01234567";
struct Guest(AtomicUsize);
impl PluginHttpTransport for Guest {
    fn send(&self, req: &HostHttpRequest) -> Result<HostHttpResponse, TransportError> {
        let body = if req.url.contains("/api/work/1234567") {
            r#"{"id":1234567,"source_id":"RJ01234567","title":"Fixture","tags":[],"vas":[]}"#.into()
        } else if req.url.contains("/api/search") || req.url.contains("/api/works") {
            r#"{"works":[{"id":1234567,"source_id":"RJ01234567","title":"Fixture"}]}"#.into()
        } else if req.url.contains("/api/tracks/1234567") {
            let count = self.0.fetch_add(1, Ordering::Relaxed);
            serde_json::to_string(&(1..=2).map(|n|serde_json::json!({
                "type":"audio","title":format!("{n}.mp3"),"duration":9,
                "mediaStreamUrl":format!("https://kiko-play-niptan.one/play/{n}.mp3"),
                "mediaDownloadUrl":format!("https://kiko-play-niptan.one/native/{n}.mp3?secret={count}")
            })).collect::<Vec<_>>()).expect("encode guest tracks")
        } else {
            panic!("unexpected guest request")
        };
        Ok(HostHttpResponse {
            status: 200,
            final_url: req.url.clone(),
            headers: vec![],
            body: body.into_bytes(),
        })
    }
}

fn open(
    root: &Path,
    guest: Arc<Guest>,
) -> Result<Arc<RavenCoreEngine>, Box<dyn std::error::Error>> {
    let mut engine = RavenCoreEngine::open(root.join("audio.db").to_string_lossy().into_owned())?;
    let host = WasmPluginHost::with_options(None, Some(guest), None)?;
    let wasm = Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../../../shared/core-bridge/build/generated/wasm-plugins/v2-plugins/asmr100.wasm");
    host.load_component(&fs::read(wasm)?)?;
    Arc::get_mut(&mut engine)
        .expect("unique engine before registration")
        .plugin_host = Arc::new(host);
    engine.configure_audio_downloads(root.to_string_lossy().into_owned())?;
    Ok(engine)
}

#[test]
fn playback_and_download_offer_share_a_single_guest_response(
) -> Result<(), Box<dyn std::error::Error>> {
    let root = std::env::temp_dir().join(format!(
        "raven-audio-playback-{}-{}",
        std::process::id(),
        now_epoch_ms()
    ));
    fs::create_dir(&root)?;
    let guest = Arc::new(Guest(AtomicUsize::new(0)));
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()?;
    let engine = open(&root, guest.clone())?;
    let request = runtime.block_on(engine.resolve_playback(
        SITE.into(),
        "RJ01234567".into(),
        "标题".into(),
        "AUDIO".into(),
        PAGE.into(),
    ))?;
    assert_eq!(
        request.stream_url,
        "https://kiko-play-niptan.one/play/1.mp3"
    );
    assert_eq!(request.headers["Referer"], "https://www.asmr-100.com/");
    assert!(!request.is_hls);
    assert_eq!(request.audio_offer.expect("native offer").track_count(), 2);
    assert_eq!(guest.0.load(Ordering::Relaxed), 1);
    drop(engine);
    fs::remove_dir_all(root)?;
    Ok(())
}

#[test]
fn real_guest_resume_revalidates_signed_tracks_and_opens_offline(
) -> Result<(), Box<dyn std::error::Error>> {
    let root = std::env::temp_dir().join(format!(
        "raven-album-{}-{}",
        std::process::id(),
        now_epoch_ms()
    ));
    fs::create_dir(&root)?;
    let guest = Arc::new(Guest(AtomicUsize::new(0)));
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()?;
    let engine = open(&root, guest.clone())?;
    let detail = runtime.block_on(engine.plugin_load_video_detail(SITE.into(), PAGE.into()))?;
    assert!(detail.streams[0].url.contains("/play/"));
    let offer = detail.audio_offer.expect("native tracks");
    assert_eq!(offer.track_count(), 2);
    let id = offer.id();
    runtime.block_on(engine.enqueue_audio(offer.clone()))?;
    assert!(runtime.block_on(engine.enqueue_audio(offer)).is_err());
    let mut job = engine
        .pending_audio_downloads()?
        .pop()
        .expect("pending work");
    job.created_at -= 1;
    runtime.block_on(engine.run_audio_download(job))?;
    assert_eq!(guest.0.load(Ordering::Relaxed), 1);
    engine.change_download_status(id.clone(), "PAUSED".into(), Some(0.9))?;
    assert!(engine.pending_audio_downloads()?.is_empty());
    let row = engine.db.file_download(&id)?.expect("persisted work");
    assert_eq!(row.progress_fraction, 0.);
    assert!(!format!("{row:?}").contains("secret="));
    drop(engine);

    let engine = open(&root, guest.clone())?;
    engine.change_download_status(id.clone(), "RUNNING".into(), None)?;
    let row = engine.db.file_download(&id)?.expect("persisted work");
    let (site, units) = runtime.block_on(engine.refresh_tracks(&row))?;
    assert!(units
        .iter()
        .all(|u| u.url.contains("/native/") && u.url.contains("?secret=1")));
    for url in [
        "https://kiko-play-niptan.one.invalid/a",
        "http://kiko-play-niptan.one/a",
        "https://a:b@kiko-play-niptan.one/a",
    ] {
        assert!(!allowed(&site, &Url::parse(url)?, true));
    }
    let folder = engine
        .coordinator()?
        .layout()
        .audio_item_dir(SITE, &row.media_id);
    fs::create_dir_all(&folder)?;
    let mut manifest = OfflineFileManifest {
        site_id: SITE.into(),
        media_id: row.media_id.clone(),
        title: row.title.clone(),
        kind: DownloadMediaKind::Audio,
        url: row.url.clone(),
        description: String::new(),
        cover_url: String::new(),
        group_name: String::new(),
        tags: vec![],
        authors: vec![],
        units: units
            .iter()
            .map(|u| {
                let bytes = u.file_name.as_bytes();
                fs::write(folder.join(&u.file_name), bytes)?;
                Ok(OfflineFileUnit {
                    key: u.key.clone(),
                    file_name: u.file_name.clone(),
                    label: u.label.clone(),
                    url: String::new(),
                    expected_bytes: None,
                    completed: true,
                    downloaded_bytes: bytes.len() as u64,
                    sha256: Some(sha256_bytes_hex(bytes)),
                    source_sha256: Some(sha256_hex(&u.key)),
                })
            })
            .collect::<std::io::Result<Vec<_>>>()?,
    };
    write_manifest(&folder, &manifest)?;
    let job = engine
        .pending_audio_downloads()?
        .pop()
        .expect("pending work");
    runtime.block_on(engine.run_audio_download(job))?;
    assert_eq!(guest.0.load(Ordering::Relaxed), 3);
    assert!(engine.pending_audio_downloads()?.is_empty());
    assert!(!fs::read_to_string(folder.join(OFFLINE_FILE_MANIFEST_NAME))?.contains("secret="));
    let offline = engine.open_download(id.clone())?;
    assert_eq!(offline.audio_tracks.len(), 2);
    assert_eq!(offline.url, offline.audio_tracks[0].url);
    assert!(offline.audio_tracks[1].url.ends_with("0002.mp3"));
    manifest.units[0].file_name = "../0002.mp3".into();
    write_manifest(&folder, &manifest)?;
    assert!(engine.open_download(id).is_err());
    drop(engine);
    fs::remove_dir_all(root)?;
    Ok(())
}

fn queued(media: &str, created_at: i64, priority: i64) -> DownloadItemRow {
    DownloadItemRow {
        id: job_id(SITE, media),
        site_id: SITE.to_owned(),
        media_id: media.to_owned(),
        kind: "AUDIO".to_owned(),
        title: media.to_owned(),
        url: PAGE.to_owned(),
        cover_url: String::new(),
        quality: Some("a".repeat(64)),
        status: "QUEUED".into(),
        group_name: String::new(),
        progress_fraction: 0.,
        completed_units: 0,
        total_units: 1,
        downloaded_bytes: 0,
        total_bytes: None,
        selected_pages: "[]".into(),
        error_category: None,
        error_message: None,
        retry_at_epoch_ms: None,
        priority,
        storage_location: "PRIVATE".into(),
        local_path: None,
        created_at,
        updated_at: created_at,
        pinned_keep: false,
        is_site_download: Some(true),
        tags_json: "[]".into(),
    }
}

#[test]
fn file_dispatch_orders_ready_jobs_by_priority_then_age() -> Result<(), Box<dyn std::error::Error>>
{
    let (root, engine) = dispatch_engine("priority")?;
    let low = queued("A", 1, 0);
    let first = queued("B", 2, 3);
    let same = queued("C", 3, 3);
    let mut later = queued("D", 4, 5);
    later.status = "RETRY_WAIT".into();
    later.retry_at_epoch_ms = Some(now_epoch_ms() + 60_000);
    for item in [&later, &low, &same, &first] {
        engine.db.upsert_download_item(item)?;
    }
    let jobs = engine.pending_audio_downloads()?;
    drop(engine);
    fs::remove_dir_all(root)?;
    assert_eq!(
        jobs.into_iter().map(|j| j.id).collect::<Vec<_>>(),
        [first.id, same.id, low.id, later.id]
    );
    Ok(())
}

fn dispatch_engine(
    name: &str,
) -> Result<(std::path::PathBuf, Arc<RavenCoreEngine>), Box<dyn std::error::Error>> {
    let root = std::env::temp_dir().join(format!(
        "raven-dispatch-{name}-{}-{}",
        std::process::id(),
        now_epoch_ms()
    ));
    fs::create_dir(&root)?;
    let engine = RavenCoreEngine::open(":memory:".into())?;
    engine.configure_audio_downloads(root.to_string_lossy().into_owned())?;
    Ok((root, engine))
}

#[test]
fn file_dispatch_deduplicates_progress_and_honors_visibility(
) -> Result<(), Box<dyn std::error::Error>> {
    use tokio::time::{timeout, Duration};
    let (root, engine) = dispatch_engine("schedule")?;
    let rt = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()?;
    rt.block_on(async {
        let watch = engine.watch_file_queue()?;
        let mut row = queued("visible", 1, 0);
        let id = row.id.clone();
        let short = Duration::from_millis(40);
        let limit = Duration::from_secs(2);
        assert!(timeout(short, watch.next_file_schedule()).await.is_err());
        engine.db.upsert_download_item(&row)?;
        assert_eq!(timeout(limit, watch.next_file_schedule()).await??[0].id, id);
        assert!(matches!(
            engine.file_wakeup(id.clone())?,
            FfiFileWakeup::Run { .. }
        ));
        row.status = "DOWNLOADING".into();
        row.downloaded_bytes = 100;
        engine.db.upsert_download_item(&row)?;
        assert!(timeout(short, watch.next_file_schedule()).await.is_err());
        engine.db.set_site_hidden(SITE, true)?;
        assert!(matches!(
            engine.file_wakeup(id.clone())?,
            FfiFileWakeup::Complete
        ));
        assert!(timeout(short, watch.next_file_schedule()).await.is_err());
        watch.file_schedule_finished(id.clone())?;
        engine.db.set_site_hidden(SITE, false)?;
        assert_eq!(timeout(limit, watch.next_file_schedule()).await??[0].id, id);
        row.status = "RETRY_WAIT".into();
        row.retry_at_epoch_ms = Some(now_epoch_ms() + 60_000);
        engine.db.upsert_download_item(&row)?;
        assert!(matches!(
            engine.file_wakeup(id.clone())?,
            FfiFileWakeup::Retry
        ));
        assert!(timeout(short, watch.next_file_schedule()).await.is_err());
        watch.file_schedule_finished(id.clone())?;
        assert!(timeout(limit, watch.next_file_schedule()).await??[0].delay_ms > 0);
        // A new consumer must replay the same generation if submission was interrupted.
        let replay = engine.watch_file_queue()?;
        assert_eq!(
            timeout(limit, replay.next_file_schedule()).await??[0].id,
            id
        );
        engine.db.delete_download_item(&id)?;
        assert!(matches!(engine.file_wakeup(id)?, FfiFileWakeup::Complete));
        Ok::<_, Box<dyn std::error::Error>>(())
    })?;
    fs::remove_dir_all(root)?;
    Ok(())
}

#[test]
fn file_dispatch_rechecks_after_worker_finishes_during_fast_resume(
) -> Result<(), Box<dyn std::error::Error>> {
    use tokio::time::{timeout, Duration};
    let (root, engine) = dispatch_engine("rapid-resume")?;
    let rt = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()?;
    rt.block_on(async {
        let watch = engine.watch_file_queue()?;
        let row = queued("quick", 1, 0);
        let id = row.id.clone();
        engine.db.upsert_download_item(&row)?;
        let limit = Duration::from_secs(1);
        assert_eq!(timeout(limit, watch.next_file_schedule()).await??[0].id, id);
        // The sleeping consumer observes both commits in a single snapshot.
        engine.control_file(&id, "PAUSED")?;
        assert!(matches!(
            engine.file_wakeup(id.clone())?,
            FfiFileWakeup::Complete
        ));
        engine.control_file(&id, "QUEUED")?;
        let next = watch.next_file_schedule();
        tokio::pin!(next);
        assert!(timeout(Duration::from_millis(40), &mut next).await.is_err());
        watch.file_schedule_finished(id.clone())?;
        assert_eq!(timeout(limit, next).await??[0].id, id);
        engine.db.delete_download_item(&id)?;
        watch.file_schedule_finished(id)?;
        assert!(
            timeout(Duration::from_millis(40), watch.next_file_schedule())
                .await
                .is_err()
        );
        Ok::<_, Box<dyn std::error::Error>>(())
    })?;
    fs::remove_dir_all(root)?;
    Ok(())
}

#[test]
fn file_dispatch_waits_for_deadlines_and_skips_blocked_generations(
) -> Result<(), Box<dyn std::error::Error>> {
    use tokio::time::{timeout, Duration};
    let (root, engine) = dispatch_engine("ready")?;
    let rt = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()?;
    rt.block_on(async {
        let watch = engine.watch_file_queue()?;
        let mut high = queued("busy", 1, 3);
        let low = queued("next", 2, 0);
        let limit = Duration::from_secs(2);
        engine.db.upsert_download_item(&high)?;
        engine.db.upsert_download_item(&low)?;
        assert_eq!(timeout(limit, watch.next_ready_file()).await??.id, high.id);
        assert_eq!(timeout(limit, watch.next_ready_file()).await??.id, low.id);
        assert!(timeout(Duration::from_millis(40), watch.next_ready_file())
            .await
            .is_err());
        engine.db.delete_download_item(&high.id)?;
        high.created_at = 3;
        engine.db.upsert_download_item(&high)?;
        let replacement = timeout(Duration::from_millis(500), watch.next_ready_file()).await??;
        assert_eq!(replacement.created_at, 3);
        engine.db.delete_download_item(&low.id)?;
        engine.db.delete_download_item(&high.id)?;
        high.created_at = 4;
        high.status = "RETRY_WAIT".into();
        let due = now_epoch_ms() + 100;
        high.retry_at_epoch_ms = Some(due);
        engine.db.upsert_download_item(&high)?;
        assert_eq!(
            timeout(limit, watch.next_ready_file()).await??.created_at,
            4
        );
        assert!(now_epoch_ms() >= due);
        Ok::<_, Box<dyn std::error::Error>>(())
    })?;
    fs::remove_dir_all(root)?;
    Ok(())
}

#[test]
fn file_dispatch_wakes_for_new_work_while_waiting_for_retry(
) -> Result<(), Box<dyn std::error::Error>> {
    use tokio::time::{timeout, Duration};
    let (root, engine) = dispatch_engine("new")?;
    let rt = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()?;
    rt.block_on(async {
        let watch = engine.watch_file_queue()?;
        let mut delayed = queued("later", 1, 5);
        delayed.status = "RETRY_WAIT".into();
        delayed.retry_at_epoch_ms = Some(i64::MAX);
        engine.db.upsert_download_item(&delayed)?;
        let ready = queued("now", 2, 0);
        let waiting = watch.next_ready_file();
        tokio::pin!(waiting);
        tokio::select! {
            biased;
            result = &mut waiting => panic!("early result: {result:?}"),
            _ = tokio::task::yield_now() => engine.db.upsert_download_item(&ready)?,
        }
        assert_eq!(
            timeout(Duration::from_secs(2), waiting).await??.id,
            ready.id
        );
        Ok::<_, Box<dyn std::error::Error>>(())
    })?;
    fs::remove_dir_all(root)?;
    Ok(())
}
