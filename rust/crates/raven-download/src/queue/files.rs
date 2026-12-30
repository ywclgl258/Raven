//! A worker owns one directory. Reopening a queue always needs fresh, authorized
//! requests. The portable manifest is evidence of completed bytes, never a request list.
use super::*;
use crate::storage::{publish_staged_file, sha256_file, sha256_hex};
use http::header::{
    HeaderName, ACCEPT_ENCODING, CONTENT_ENCODING, CONTENT_LENGTH, CONTENT_RANGE, ETAG, RANGE,
};
use raven_transfer::{Plan, Receipt, ResponseHead, Target};
use std::fs::{self, File, OpenOptions, TryLockError};
use std::io::{self, Write};

fn cancelled() -> DownloadError {
    DownloadError::Cancelled("Download is not runnable".into())
}

fn invalid(message: &str) -> DownloadError {
    DownloadError::Integrity(message.into())
}

fn file_folder(
    layout: &StorageLayout,
    kind: DownloadMediaKind,
    site: &str,
    work: &str,
) -> Result<PathBuf, DownloadError> {
    Ok(match kind {
        DownloadMediaKind::Audio => layout.audio_item_dir(site, work),
        DownloadMediaKind::Novel => layout.novel_item_dir(site, work),
        _ => return Err(invalid("Not a file download")),
    })
}

fn runnable(row: &DownloadItemRow, now_ms: i64) -> bool {
    matches!(row.status.as_str(), "QUEUED" | "DOWNLOADING")
        || (row.status == "RETRY_WAIT" && row.retry_at_epoch_ms.is_some_and(|n| n <= now_ms))
}

/// One generation owns the directory from guest resolution through the final write.
/// Only one transfer at a time may borrow this lease, even for a refreshed URL.
pub struct FileDownloadLease<'a> {
    coordinator: &'a DownloadCoordinator,
    row: DownloadItemRow,
    folder: PathBuf,
    generation: u64,
    lock: Arc<File>,
}

fn validate_units(units: &[FileUnitRequest]) -> Result<(), DownloadError> {
    let mut names = HashSet::new();
    let mut keys = HashSet::new();
    if units.is_empty() {
        return Err(invalid("No file units"));
    }
    for unit in units {
        let name = unit.file_name.to_lowercase();
        safe_child_path(Path::new(""), &name)?;
        if unit.key.trim().is_empty()
            || !keys.insert(&unit.key)
            || !names.insert(name.clone())
            || !raven_transfer::valid_name(&name)
            || name.trim() != name
            || name.ends_with('.')
            || name.chars().any(char::is_control)
            || name == ".raven-download.lock"
            || name.ends_with(".part")
            || unit
                .expected_bytes
                .is_some_and(|n| n == 0 || n > i64::MAX as u64)
        {
            return Err(invalid("Invalid or duplicate unit"));
        }
        let url = Url::parse(&unit.url)?;
        if !matches!(url.scheme(), "http" | "https")
            || !url.username().is_empty()
            || url.password().is_some()
        {
            return Err(invalid("Invalid source URL"));
        }
    }
    Ok(())
}

fn regular_or_missing(path: &Path) -> Result<bool, DownloadError> {
    match fs::symlink_metadata(path) {
        Ok(m) if m.is_file() => Ok(true),
        Ok(_) => Err(invalid("Expected a regular file")),
        Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(false),
        Err(e) => Err(e.into()),
    }
}

async fn verify_file(path: &Path) -> Result<(u64, String), DownloadError> {
    let path = path.to_owned();
    tokio::task::spawn_blocking(move || sha256_file(&path))
        .await
        .map_err(|_| DownloadError::Storage("File verification stopped".into()))?
}

fn portable_url(value: &str) -> String {
    match Url::parse(value) {
        Ok(url)
            if matches!(url.scheme(), "http" | "https")
                && url.username().is_empty()
                && url.password().is_none()
                && url.query().is_none()
                && url.fragment().is_none() =>
        {
            value.into()
        }
        _ => String::new(),
    }
}

fn lock_folder(folder: &Path) -> Result<Arc<File>, DownloadError> {
    let path = folder.join(".raven-download.lock");
    regular_or_missing(&path)?;
    let file = OpenOptions::new()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .open(path)?;
    match file.try_lock() {
        Ok(()) => Ok(Arc::new(file)),
        Err(TryLockError::WouldBlock) => Err(cancelled()),
        Err(TryLockError::Error(e)) => Err(e.into()),
    }
}

fn restored(
    row: DownloadItemRow,
    kind: DownloadMediaKind,
    storage: StorageLocation,
) -> Result<DownloadTaskState, DownloadError> {
    Ok(DownloadTaskState {
        download_id: row.id,
        site_id: row.site_id,
        media_id: row.media_id,
        url: row.url,
        title: row.title,
        cover_url: row.cover_url,
        kind,
        quality: row.quality,
        group_name: row.group_name,
        selected_pages: serde_json::from_str(&row.selected_pages)?,
        status: DownloadStatus::Downloading,
        source_root: storage,
        local_path: row.local_path,
        pinned_keep: row.pinned_keep,
        is_site_download: row.is_site_download,
        tags: serde_json::from_str(&row.tags_json)?,
        priority: row.priority.clamp(i32::MIN as i64, i32::MAX as i64) as i32,
        manual_paused: false,
        auto_waiting_network: false,
        retry_after_ms: None,
        attempts: 0,
        progress_bytes: row.downloaded_bytes.max(0) as u64,
        total_bytes: row.total_bytes.and_then(|n| n.try_into().ok()),
        completed_units: row.completed_units.max(0) as usize,
        total_units: row.total_units.max(0) as usize,
        error_category: None,
        error_message: None,
        created_at_ms: row.created_at,
        updated_at_ms: row.updated_at,
    })
}

/// The caller binds each unit key to a stable track identity and permits a fresh
/// resolution only for an expired URL. The generic file API keeps exact-URL binding.
pub struct ResolvedFileSource<'a> {
    pub allows: &'a (dyn Fn(&Url) -> bool + Sync),
    pub refresh_expired: bool,
}

// A site plugin produces a complete chapter. HTTP range requests apply only to raw files.
pub trait ChapterLoader: Send + Sync {
    fn load(
        &self,
        index: usize,
    ) -> futures_util::future::BoxFuture<'_, Result<Vec<u8>, DownloadError>>;
}

enum FileSource<'a> {
    Direct,
    Tracks(ResolvedFileSource<'a>),
    Chapters(&'a dyn ChapterLoader),
}

struct FileRun<'a> {
    source: FileSource<'a>,
    coordinator: &'a DownloadCoordinator,
    id: &'a str,
    generation: u64,
    task: Option<DownloadTaskState>,
    lock: Arc<File>,
    started: std::time::Instant,
    now_ms: i64,
}

impl FileRun<'_> {
    fn current(&self) -> Result<(), DownloadError> {
        let c = self.coordinator;
        if !c.guard.can_commit(self.id, self.generation) || !c.lock_network().is_allowed() {
            return Err(cancelled());
        }
        if let Some(task) = &self.task {
            let row = c.db.file_download(self.id)?.ok_or_else(cancelled)?;
            if row.created_at != task.created_at_ms
                || row.status != "DOWNLOADING"
                || row.site_id != task.site_id
                || row.media_id != task.media_id
                || row.storage_location != task.source_root.as_str()
                || row.kind != task.kind.as_str()
            {
                return Err(cancelled());
            }
        }
        Ok(())
    }

    fn commit(&mut self) -> Result<(), DownloadError> {
        let c = self.coordinator;
        if let Some(task) = &mut self.task {
            task.updated_at_ms = self
                .now_ms
                .saturating_add(self.started.elapsed().as_millis() as i64);
            let mut tasks = c.lock_tasks();
            if !c.guard.can_commit(self.id, self.generation)
                || !c.db.commit_file_download(&task.to_db_row())?
            {
                return Err(cancelled());
            }
            tasks.insert(self.id.to_owned(), task.clone());
        }
        Ok(())
    }

    fn failure(&mut self, err: &DownloadError) -> Result<(), DownloadError> {
        if matches!(err, DownloadError::Cancelled(_)) {
            return Ok(());
        }
        if let Some(task) = &mut self.task {
            let category = DownloadErrorClassifier::category_of(err);
            task.error_category = Some(category);
            // External errors may contain a complete signed URL or a local path.
            task.error_message = Some(match err {
                DownloadError::HttpStatus { status, .. } => format!("HTTP {status}"),
                _ => category.as_str().to_owned(),
            });
            if let RetryDecision::RetryWait(delay) = DownloadErrorClassifier::classify(err, 1) {
                task.status = DownloadStatus::RetryWait;
                task.retry_after_ms = Some(
                    self.now_ms
                        .saturating_add((self.started.elapsed() + delay).as_millis() as i64),
                );
            } else {
                task.status = DownloadStatus::Failed;
            }
            self.commit()?;
        }
        Ok(())
    }
}

fn single(headers: &HeaderMap, name: HeaderName) -> Result<&str, DownloadError> {
    let mut values = headers.get_all(name).iter();
    match (values.next(), values.next()) {
        (None, _) => Ok(""),
        (Some(value), None) => value
            .to_str()
            .map_err(|_| invalid("Invalid response header")),
        _ => Err(invalid("Ambiguous response header")),
    }
}

pub(super) struct UnitTransfer<'a> {
    run: &'a FileRun<'a>,
    target: Arc<Target>,
}

impl UnitTransfer<'_> {
    pub(super) fn allows(&self, url: &Url) -> bool {
        self.run.current().is_ok()
            && match &self.run.source {
                FileSource::Direct => true,
                FileSource::Tracks(source) => (source.allows)(url),
                FileSource::Chapters(_) => false,
            }
    }

    pub(super) fn prepare_request(&self, headers: &mut HeaderMap) -> Result<i64, DownloadError> {
        self.run.current()?;
        headers.insert(ACCEPT_ENCODING, HeaderValue::from_static("identity"));
        let offset = self.target.offset();
        if offset > 0 {
            let range = HeaderValue::from_str(&format!("bytes={offset}-"))
                .map_err(|_| invalid("Invalid range"))?;
            headers.insert(RANGE, range);
        }
        Ok(offset)
    }

    pub(super) async fn receive(
        &self,
        response: reqwest::Response,
        offset: i64,
    ) -> Result<Option<Receipt>, DownloadError> {
        self.run.current()?;
        let target = self.target.clone();
        let lock = self.run.lock.clone();
        let (cancel, mut stop) = tokio::sync::oneshot::channel::<()>();
        // Keep blocking file I/O and prefix validation off socket workers. A dropped
        // future closes the channel and the writer retains the lock until it exits.
        let mut worker = tokio::task::spawn_blocking(move || {
            let _lock = lock;
            let headers = response.headers();
            let length = single(headers, CONTENT_LENGTH)?;
            let head = ResponseHead {
                code: i32::from(response.status().as_u16()),
                url: response.url().as_str(),
                etag: single(headers, ETAG)?,
                content_range: single(headers, CONTENT_RANGE)?,
                encoding: single(headers, CONTENT_ENCODING)?,
                length: if length.is_empty() {
                    -1
                } else {
                    length
                        .parse::<u64>()
                        .ok()
                        .and_then(|n| n.try_into().ok())
                        .ok_or_else(|| invalid("Invalid Content-Length"))?
                },
            };
            let mut body = match target.accept(offset, head)? {
                Plan::Restart => return Ok(None),
                Plan::Invalid => return Err(invalid("Invalid response range or encoding")),
                Plan::Complete(receipt) => return Ok(Some(receipt)),
                Plan::Write(body) => body,
            };
            let mut stream = response.bytes_stream();
            let result = tokio::runtime::Handle::current().block_on(async {
                loop {
                    let chunk = tokio::select! {
                        biased;
                        _ = &mut stop => return Err(cancelled()),
                        next = stream.next() => next,
                    };
                    let Some(chunk) = chunk else { break };
                    let chunk =
                        chunk.map_err(|_| DownloadError::Network("Response interrupted".into()))?;
                    if body.remaining().is_some_and(|n| n < chunk.len() as u64) {
                        return Err(invalid("Response exceeds range"));
                    }
                    body.write_all(&chunk)?;
                }
                Ok(())
            });
            if let Err(err) = result {
                if !matches!(err, DownloadError::Io(_)) {
                    body.flush()?;
                }
                drop(body);
                if matches!(err, DownloadError::Integrity(_)) || target.offset() == 0 {
                    target.reset()?;
                }
                return Err(err);
            }
            match body.finish()? {
                Some(receipt) => Ok(Some(receipt)),
                None => {
                    if target.offset() == 0 {
                        target.reset()?;
                    }
                    Err(invalid("Incomplete response"))
                }
            }
        });
        let mut poll = tokio::time::interval(std::time::Duration::from_millis(250));
        loop {
            tokio::select! {
                result = &mut worker => {
                    drop(cancel);
                    return result.map_err(|_| DownloadError::Storage("File worker stopped".into()))?;
                }
                _ = poll.tick() => {
                    if let Err(e) = self.run.current() {
                        drop(cancel);
                        worker.await.map_err(|_| DownloadError::Storage("File worker stopped".into()))??;
                        return Err(e);
                    }
                }
            }
        }
    }
}

impl DownloadCoordinator {
    pub(super) fn save_control(&self, state: &DownloadTaskState) -> Result<(), DownloadError> {
        if !matches!(
            state.kind,
            DownloadMediaKind::Audio | DownloadMediaKind::Novel
        ) {
            return self.sync_task_to_db(state);
        }
        if !self.db.control_file_download(&state.to_db_row())? {
            self.lock_tasks().remove(&state.download_id);
            return Err(cancelled());
        }
        Ok(())
    }

    pub(super) fn restore_file_control(&self, id: &str) -> Result<(), DownloadError> {
        if self
            .get_task(id)
            .is_some_and(|t| !matches!(t.kind, DownloadMediaKind::Audio | DownloadMediaKind::Novel))
        {
            return Ok(());
        }
        let row = self
            .db
            .file_download(id)?
            .ok_or_else(|| DownloadError::NotFound(id.into()))?;
        let kind = match DownloadMediaKind::parse(&row.kind) {
            Some(kind @ (DownloadMediaKind::Audio | DownloadMediaKind::Novel)) => kind,
            _ => return Err(cancelled()),
        };
        if row.storage_location != self.layout.location.as_str()
            || matches!(row.status.as_str(), "COMPLETED" | "CANCELLED")
        {
            return Err(cancelled());
        }
        let status = match row.status.as_str() {
            "PAUSED" => DownloadStatus::Paused,
            "RETRY_WAIT" => DownloadStatus::RetryWait,
            "FAILED" => DownloadStatus::Failed,
            "QUEUED" => DownloadStatus::Queued,
            "DOWNLOADING" => DownloadStatus::Downloading,
            _ => return Err(cancelled()),
        };
        let retry = row.retry_at_epoch_ms;
        let mut state = restored(row, kind, self.layout.location)?;
        state.status = status;
        state.manual_paused = status == DownloadStatus::Paused;
        state.retry_after_ms = retry;
        self.lock_tasks().insert(id.to_owned(), state);
        Ok(())
    }

    /// Run a queued or interrupted file task using fresh requests from its source.
    /// Never follow a local_path or a network address recovered from an imported manifest.
    pub async fn run_file_download(
        &self,
        id: &str,
        units: &[FileUnitRequest],
        now_ms: i64,
    ) -> Result<FileDownloadReport, DownloadError> {
        let row = self.db.file_download(id)?.ok_or_else(cancelled)?;
        self.run_resolved_file_download(row, units, now_ms, None)
            .await
    }

    pub fn claim_file_download(
        &self,
        row: DownloadItemRow,
        now_ms: i64,
    ) -> Result<FileDownloadLease<'_>, DownloadError> {
        let generation = self.guard.capture_generation(&row.id);
        if !self.guard.can_commit(&row.id, generation)
            || !self.lock_network().is_allowed()
            || row.storage_location != self.layout.location.as_str()
            || !runnable(&row, now_ms)
        {
            return Err(cancelled());
        }
        let kind = DownloadMediaKind::parse(&row.kind).ok_or_else(cancelled)?;
        let folder = file_folder(&self.layout, kind, &row.site_id, &row.media_id)?;
        ensure_confined(&self.layout.root, &folder)?;
        fs::create_dir_all(&folder)?;
        let lock = lock_folder(&folder)?;
        // The previous owner may have completed, or a new generation may have
        // replaced this job between the scheduler snapshot and try_lock.
        let current = self.db.file_download(&row.id)?.ok_or_else(cancelled)?;
        if current.created_at != row.created_at
            || current.site_id != row.site_id
            || current.media_id != row.media_id
            || current.kind != row.kind
            || current.storage_location != row.storage_location
            || !runnable(&current, now_ms)
            || !self.guard.can_commit(&row.id, generation)
        {
            return Err(cancelled());
        }
        Ok(FileDownloadLease {
            coordinator: self,
            row: current,
            folder,
            generation,
            lock,
        })
    }

    pub async fn run_resolved_file_download(
        &self,
        row: DownloadItemRow,
        units: &[FileUnitRequest],
        now_ms: i64,
        source: Option<ResolvedFileSource<'_>>,
    ) -> Result<FileDownloadReport, DownloadError> {
        self.claim_file_download(row, now_ms)?
            .run_resolved(units, now_ms, source)
            .await
    }

    pub async fn run_novel_download(
        &self,
        row: DownloadItemRow,
        units: &[FileUnitRequest],
        now_ms: i64,
        load: &dyn ChapterLoader,
    ) -> Result<FileDownloadReport, DownloadError> {
        self.claim_file_download(row, now_ms)?
            .run_novel(units, now_ms, load)
            .await
    }
}

impl FileDownloadLease<'_> {
    pub fn row(&self) -> &DownloadItemRow {
        &self.row
    }

    pub async fn run_resolved(
        &mut self,
        units: &[FileUnitRequest],
        now_ms: i64,
        source: Option<ResolvedFileSource<'_>>,
    ) -> Result<FileDownloadReport, DownloadError> {
        self.run_file_source(
            units,
            now_ms,
            source.map_or(FileSource::Direct, FileSource::Tracks),
        )
        .await
    }

    pub async fn run_novel(
        &mut self,
        units: &[FileUnitRequest],
        now_ms: i64,
        load: &dyn ChapterLoader,
    ) -> Result<FileDownloadReport, DownloadError> {
        if self.row.kind != "NOVEL" {
            return Err(invalid("Expected a novel task"));
        }
        self.run_file_source(units, now_ms, FileSource::Chapters(load))
            .await
    }

    async fn run_file_source(
        &mut self,
        units: &[FileUnitRequest],
        now_ms: i64,
        source: FileSource<'_>,
    ) -> Result<FileDownloadReport, DownloadError> {
        let row = self.row.clone();
        let id = row.id.clone();
        let manifest = OfflineFileManifest {
            site_id: row.site_id.clone(),
            media_id: row.media_id.clone(),
            kind: DownloadMediaKind::parse(&row.kind).ok_or_else(cancelled)?,
            title: row.title.clone(),
            cover_url: row.cover_url.clone(),
            group_name: row.group_name.clone(),
            url: row.url.clone(),
            description: String::new(),
            authors: vec![],
            tags: serde_json::from_str(&row.tags_json)?,
            units: vec![],
        };
        self.coordinator
            .execute_units(
                &id,
                &self.folder,
                manifest,
                units,
                now_ms,
                Some(row),
                source,
                Some(self),
            )
            .await
    }
}

impl DownloadCoordinator {
    /// Also supports standalone file downloads with no queue row, as before.
    pub async fn download_file_units(
        &self,
        id: &str,
        folder: &Path,
        manifest: OfflineFileManifest,
        units: &[FileUnitRequest],
        now_ms: i64,
    ) -> Result<FileDownloadReport, DownloadError> {
        let row = self.db.file_download(id)?;
        self.execute_units(
            id,
            folder,
            manifest,
            units,
            now_ms,
            row,
            FileSource::Direct,
            None,
        )
        .await
    }

    async fn execute_units(
        &self,
        id: &str,
        folder: &Path,
        manifest: OfflineFileManifest,
        units: &[FileUnitRequest],
        now_ms: i64,
        row: Option<DownloadItemRow>,
        source: FileSource<'_>,
        lease: Option<&FileDownloadLease<'_>>,
    ) -> Result<FileDownloadReport, DownloadError> {
        let generation =
            lease.map_or_else(|| self.guard.capture_generation(id), |held| held.generation);
        if !self.lock_network().is_allowed() || !self.guard.can_commit(id, generation) {
            return Err(cancelled());
        }
        let task = if let Some(row) = row {
            if row.site_id != manifest.site_id
                || row.media_id != manifest.media_id
                || row.kind != manifest.kind.as_str()
                || row.storage_location != self.layout.location.as_str()
                || !runnable(&row, now_ms)
                || (row.total_units > 0 && row.total_units != units.len() as i64)
                || folder
                    != file_folder(
                        &self.layout,
                        manifest.kind,
                        &manifest.site_id,
                        &manifest.media_id,
                    )?
            {
                return Err(cancelled());
            }
            let mut task = restored(row, manifest.kind, self.layout.location)?;
            task.updated_at_ms = now_ms;
            task.total_units = units.len();
            task.completed_units = 0;
            task.progress_bytes = 0;
            task.local_path = Some(folder.to_string_lossy().into_owned());
            Some(task)
        } else {
            if generation != 0 || self.get_task(id).is_some() {
                return Err(cancelled());
            }
            None
        };
        validate_units(units)?;
        ensure_confined(&self.layout.root, folder)?;
        let lock = match lease {
            Some(held) => held.lock.clone(),
            None => {
                fs::create_dir_all(folder)?;
                lock_folder(folder)?
            }
        };
        let mut run = FileRun {
            source,
            coordinator: self,
            id,
            generation,
            task,
            lock,
            started: std::time::Instant::now(),
            now_ms,
        };
        run.commit()?;
        let result = run.download(folder, manifest, units).await;
        if let Err(err) = &result {
            if matches!(&run.source, FileSource::Tracks(s) if s.refresh_expired)
                && matches!(
                    err,
                    DownloadError::HttpStatus {
                        status: 403 | 410,
                        ..
                    }
                )
            {
                // Keep the active generation. Never revive a paused task to refresh a URL.
                return result;
            }
            run.failure(err)?;
        }
        result
    }
}

impl FileRun<'_> {
    async fn download(
        &mut self,
        folder: &Path,
        mut manifest: OfflineFileManifest,
        units: &[FileUnitRequest],
    ) -> Result<FileDownloadReport, DownloadError> {
        self.current()?;
        regular_or_missing(&folder.join(OFFLINE_FILE_MANIFEST_NAME))?;
        let mut prior = HashMap::new();
        if let Some(existing) = read_manifest(folder)? {
            if existing.site_id != manifest.site_id
                || existing.media_id != manifest.media_id
                || existing.kind != manifest.kind
            {
                return Err(invalid("Manifest belongs to another work"));
            }
            if manifest.authors.is_empty() {
                manifest.authors = existing.authors;
            }
            if manifest.description.is_empty() {
                manifest.description = existing.description;
            }
            for item in existing.units {
                if prior.insert(item.key.clone(), item).is_some() {
                    return Err(invalid("Duplicate manifest key"));
                }
            }
        }
        manifest.url = portable_url(&manifest.url);
        manifest.cover_url = portable_url(&manifest.cover_url);
        manifest.units.clear();
        let mut report = FileDownloadReport {
            total_units: units.len(),
            ..Default::default()
        };
        for unit in units {
            self.current()?;
            let target = safe_child_path(folder, &unit.file_name)?;
            // Resolved plugin keys bind the source identity and track order. Partial
            // checkpoints still require the exact URL and a strong validator.
            let source = if matches!(self.source, FileSource::Tracks(_)) {
                sha256_hex(&unit.key)
            } else {
                sha256_hex(&unit.url)
            };
            let mut slot = OfflineFileUnit {
                key: unit.key.clone(),
                file_name: unit.file_name.clone(),
                url: String::new(),
                label: unit.label.clone(),
                expected_bytes: unit.expected_bytes,
                completed: false,
                downloaded_bytes: 0,
                sha256: None,
                source_sha256: Some(source.clone()),
            };
            if regular_or_missing(&target)? {
                if let Some(prev) = prior.get(&unit.key).filter(|p| {
                    p.completed
                        && p.file_name == unit.file_name
                        && (!matches!(self.source, FileSource::Chapters(_))
                            || p.label == unit.label)
                        && p.downloaded_bytes > 0
                        && p.sha256.is_some()
                        && unit.expected_bytes.is_none_or(|n| n == p.downloaded_bytes)
                        && (p.source_sha256.as_ref() == Some(&source)
                            || (matches!(self.source, FileSource::Direct)
                                && p.source_sha256.is_none()
                                && p.url == unit.url))
                }) {
                    let (bytes, digest) = verify_file(&target).await?;
                    if bytes == prev.downloaded_bytes && prev.sha256.as_ref() == Some(&digest) {
                        slot.completed = true;
                        slot.downloaded_bytes = bytes;
                        slot.sha256 = Some(digest);
                    }
                }
            }
            manifest.units.push(slot);
        }
        self.current()?;
        write_manifest(folder, &manifest)?;
        let mut bytes = 0u64;
        for (index, unit) in units.iter().enumerate() {
            self.current()?;
            let reused = manifest.units[index].completed;
            if reused {
                report.skipped_units.push(unit.key.clone());
            } else {
                let target = safe_child_path(folder, &unit.file_name)?;
                let part = part_path_for(&target)?;
                regular_or_missing(&part)?;
                let mut checkpoint = None;
                let (size, digest) = if let FileSource::Chapters(chapters) = &self.source {
                    let chapter = chapters.load(index);
                    tokio::pin!(chapter);
                    let mut poll = tokio::time::interval(std::time::Duration::from_millis(250));
                    let bytes = loop {
                        tokio::select! {
                            result = &mut chapter => break result?,
                            _ = poll.tick() => self.current()?,
                        }
                    };
                    self.current()?;
                    if bytes.is_empty() {
                        return Err(invalid("Empty chapter"));
                    }
                    let size = bytes.len() as u64;
                    let digest = crate::storage::sha256_bytes_hex(&bytes);
                    atomic_write_bytes(&part, &bytes)?;
                    (size, digest)
                } else {
                    let transfer = UnitTransfer {
                        run: self,
                        target: Arc::new(Target::new(
                            &part,
                            &unit.url,
                            unit.expected_bytes.map_or(-1, |n| n as i64),
                        )),
                    };
                    let result = self
                        .coordinator
                        .fetch_url_to_part_with_retry(
                            ClientProfile::Media,
                            &unit.url,
                            unit.referer.as_deref(),
                            &part,
                            Some(&transfer),
                        )
                        .await;
                    if let Err(DownloadError::HttpStatus {
                        status: 401 | 403 | 404 | 410,
                        ..
                    }) = result
                    {
                        transfer.target.reset()?;
                    }
                    let receipt = result?;
                    checkpoint = Some(transfer.target);
                    receipt
                };
                self.current()?;
                if verify_file(&part).await? != (size, digest.clone()) {
                    if let Some(target) = checkpoint {
                        target.reset()?;
                    }
                    return Err(invalid("Staged file changed"));
                }
                self.current()?;
                publish_staged_file(&part, &target)?;
                if let Some(target) = checkpoint {
                    target.clear_checkpoint()?;
                }
                let slot = &mut manifest.units[index];
                slot.completed = true;
                slot.downloaded_bytes = size;
                slot.sha256 = Some(digest);
                write_manifest(folder, &manifest)?;
                report.downloaded_units.push(unit.key.clone());
                report.downloaded_bytes = report.downloaded_bytes.saturating_add(size);
            }
            bytes = bytes
                .checked_add(manifest.units[index].downloaded_bytes)
                .ok_or_else(|| invalid("Size overflow"))?;
            if let Some(task) = &mut self.task {
                task.completed_units = index + 1;
                task.progress_bytes = bytes;
                if index + 1 == units.len() {
                    task.status = DownloadStatus::Completed;
                    if units.len() == 1 && task.kind == DownloadMediaKind::Audio {
                        task.local_path =
                            Some(folder.join(&unit.file_name).to_string_lossy().into_owned());
                    }
                }
                // Project a continuous run of intact chapters only once.
                if !reused || !manifest.units.get(index + 1).is_some_and(|u| u.completed) {
                    self.commit()?;
                }
            }
        }
        Ok(report)
    }
}
