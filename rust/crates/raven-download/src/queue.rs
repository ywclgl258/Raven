use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::SystemTime;

use futures_util::StreamExt;
use http::header::{HeaderMap, HeaderValue, REFERER, RETRY_AFTER};
use http::Method;
use raven_db::{DownloadItemRow, RavenDb};
use raven_media_utils::validate_image_file;
use raven_net::{
    execute_with_redirect_guard, image_referer_for_target, ClientProfile, HostPacer,
    RavenHttpPool, SitePacingPolicy, DEFAULT_MAX_REDIRECTS,
};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use tokio::io::AsyncWriteExt;
use url::Url;

use crate::error::{DownloadError, DownloadErrorClassifier, DownloadFailureCategory, RetryDecision};
use crate::guard::DeletionGenerationGuard;
use crate::storage::{
    atomic_write_bytes_async, atomic_write_json, ensure_confined, publish_staged_file_async,
    safe_child_path, sha256_file, StorageLayout, StorageLocation, GALLERY_COMPLETE_MARKER,
};

/// Filename used for portable audio/novel offline manifests matching v1 `OFFLINE_FILE_MANIFEST_NAME`.
pub const OFFLINE_FILE_MANIFEST_NAME: &str = "raven-download.json";

/// Maximum manifest size accepted when reading from disk (2 MiB).
pub const MAX_OFFLINE_FILE_MANIFEST_BYTES: u64 = 2 * 1024 * 1024;

/// Media category for a download task.
#[derive(Copy, Clone, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum DownloadMediaKind {
    Video,
    Gallery,
    Audio,
    Novel,
}

impl DownloadMediaKind {
    /// Returns the DB string matching v1 `DownloadKind` (`VIDEO`, `COMIC`, `AUDIO`, `NOVEL`).
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Video => "VIDEO",
            Self::Gallery => "COMIC",
            Self::Audio => "AUDIO",
            Self::Novel => "NOVEL",
        }
    }

    /// Parses a download kind string case-insensitively (accepts both `COMIC` and `GALLERY`).
    pub fn parse(raw: &str) -> Option<Self> {
        match raw.trim().to_ascii_uppercase().as_str() {
            "VIDEO" => Some(Self::Video),
            "COMIC" | "GALLERY" => Some(Self::Gallery),
            "AUDIO" => Some(Self::Audio),
            "NOVEL" => Some(Self::Novel),
            _ => None,
        }
    }
}

/// Lifecycle state for a download task.
#[derive(Copy, Clone, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum DownloadStatus {
    Queued,
    Downloading,
    RetryWait,
    Paused,
    Completed,
    Failed,
    Cancelled,
}

impl DownloadStatus {
    /// Returns the DB string matching v1 `DownloadStatus`.
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Queued => "QUEUED",
            Self::Downloading => "DOWNLOADING",
            Self::RetryWait => "RETRY_WAIT",
            Self::Paused => "PAUSED",
            Self::Completed => "COMPLETED",
            Self::Failed => "FAILED",
            Self::Cancelled => "CANCELLED",
        }
    }
}

/// Network gating policy evaluated when transitioning tasks between queued and auto-waiting.
#[derive(Copy, Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct DownloadNetworkPolicy {
    pub is_connected: bool,
    pub is_metered: bool,
    pub unmetered_only: bool,
}

impl Default for DownloadNetworkPolicy {
    fn default() -> Self {
        Self {
            is_connected: true,
            is_metered: false,
            unmetered_only: false,
        }
    }
}

impl DownloadNetworkPolicy {
    /// Returns `true` when automatic downloads may run under the current network conditions.
    pub fn is_allowed(&self) -> bool {
        self.is_connected && (!self.unmetered_only || !self.is_metered)
    }
}

/// Declarative input spec for enqueuing a download task.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct DownloadTaskSpec {
    pub download_id: String,
    pub site_id: String,
    pub media_id: String,
    pub url: String,
    pub title: String,
    pub cover_url: String,
    pub kind: DownloadMediaKind,
    pub quality: Option<String>,
    pub group_name: String,
    pub selected_pages: Vec<usize>,
    pub total_units: usize,
    pub total_bytes: Option<u64>,
    pub priority: i32,
    pub storage_location: StorageLocation,
    pub pinned_keep: bool,
    pub is_site_download: Option<bool>,
    pub tags: Vec<String>,
}

/// Runtime state of a managed download task.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct DownloadTaskState {
    pub download_id: String,
    pub site_id: String,
    pub media_id: String,
    pub url: String,
    pub title: String,
    pub cover_url: String,
    pub kind: DownloadMediaKind,
    pub quality: Option<String>,
    pub group_name: String,
    pub selected_pages: Vec<usize>,
    pub status: DownloadStatus,
    pub source_root: StorageLocation,
    pub local_path: Option<String>,
    pub pinned_keep: bool,
    pub is_site_download: Option<bool>,
    pub tags: Vec<String>,
    pub priority: i32,
    pub manual_paused: bool,
    pub auto_waiting_network: bool,
    pub retry_after_ms: Option<i64>,
    pub attempts: u32,
    pub progress_bytes: u64,
    pub total_bytes: Option<u64>,
    pub completed_units: usize,
    pub total_units: usize,
    pub error_category: Option<DownloadFailureCategory>,
    pub error_message: Option<String>,
    pub created_at_ms: i64,
    pub updated_at_ms: i64,
}

impl DownloadTaskState {
    /// Computes normalized progress in `[0.0, 1.0]`.
    pub fn progress_fraction(&self) -> f64 {
        if self.status == DownloadStatus::Completed {
            return 1.0;
        }
        if self.total_units > 0 {
            return (self.completed_units as f64 / self.total_units as f64).clamp(0.0, 1.0);
        }
        if let Some(total) = self.total_bytes {
            if total > 0 {
                return (self.progress_bytes as f64 / total as f64).clamp(0.0, 1.0);
            }
        }
        0.0
    }

    /// Projects this task into an exact [`raven_db::DownloadItemRow`].
    pub fn to_db_row(&self) -> DownloadItemRow {
        let selected_pages =
            serde_json::to_string(&self.selected_pages).unwrap_or_else(|_| "[]".to_owned());
        let tags_json = serde_json::to_string(&self.tags).unwrap_or_else(|_| "[]".to_owned());
        DownloadItemRow {
            id: self.download_id.clone(),
            site_id: self.site_id.clone(),
            media_id: self.media_id.clone(),
            url: self.url.clone(),
            title: self.title.clone(),
            cover_url: self.cover_url.clone(),
            kind: self.kind.as_str().to_owned(),
            status: self.status.as_str().to_owned(),
            quality: self.quality.clone(),
            group_name: self.group_name.clone(),
            progress_fraction: self.progress_fraction(),
            completed_units: self.completed_units as i64,
            total_units: self.total_units as i64,
            downloaded_bytes: self.progress_bytes.min(i64::MAX as u64) as i64,
            total_bytes: self.total_bytes.map(|b| b.min(i64::MAX as u64) as i64),
            selected_pages,
            error_category: self.error_category.map(|c| c.as_str().to_owned()),
            error_message: self.error_message.clone(),
            retry_at_epoch_ms: self.retry_after_ms,
            priority: i64::from(self.priority),
            storage_location: self.source_root.as_str().to_owned(),
            local_path: self.local_path.clone(),
            created_at: self.created_at_ms,
            updated_at: self.updated_at_ms,
            pinned_keep: self.pinned_keep,
            is_site_download: self.is_site_download,
            tags_json,
        }
    }
}

/// One persisted audio track or novel chapter inside an [`OfflineFileManifest`].
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct OfflineFileUnit {
    pub key: String,
    #[serde(default)]
    pub file_name: String,
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub label: String,
    #[serde(default)]
    pub expected_bytes: Option<u64>,
    #[serde(default)]
    pub completed: bool,
    #[serde(default)]
    pub downloaded_bytes: u64,
    #[serde(default)]
    pub sha256: Option<String>,
}

/// Portable manifest written next to audio and novel downloads, matching v1 `OfflineFileManifest`.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct OfflineFileManifest {
    pub site_id: String,
    pub media_id: String,
    pub kind: DownloadMediaKind,
    pub title: String,
    #[serde(default)]
    pub cover_url: String,
    #[serde(default)]
    pub group_name: String,
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub authors: Vec<String>,
    #[serde(default)]
    pub tags: Vec<String>,
    #[serde(default)]
    pub units: Vec<OfflineFileUnit>,
}

/// Reads an [`OfflineFileManifest`] from `folder/raven-download.json`.
/// Returns `Ok(None)` when the manifest does not exist.
pub fn read_manifest(folder: &Path) -> Result<Option<OfflineFileManifest>, DownloadError> {
    let path = folder.join(OFFLINE_FILE_MANIFEST_NAME);
    if !path.is_file() {
        return Ok(None);
    }
    let len = std::fs::metadata(&path)?.len();
    if len == 0 || len > MAX_OFFLINE_FILE_MANIFEST_BYTES {
        return Err(DownloadError::Integrity(format!(
            "Offline manifest size out of bounds ({len} bytes): {}",
            path.display()
        )));
    }
    let bytes = std::fs::read(&path)?;
    let manifest: OfflineFileManifest = serde_json::from_slice(&bytes)?;
    Ok(Some(manifest))
}

/// Atomically writes an [`OfflineFileManifest`] to `folder/raven-download.json`.
pub fn write_manifest(folder: &Path, manifest: &OfflineFileManifest) -> Result<(), DownloadError> {
    let path = folder.join(OFFLINE_FILE_MANIFEST_NAME);
    atomic_write_json(&path, manifest)
}

/// Descriptor for one gallery page to inspect, download, or repair.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct GalleryPageRequest {
    pub index: usize,
    pub file_name: String,
    pub url: String,
    pub referer: Option<String>,
}

/// Result of inspecting a gallery folder on disk via [`inspect_gallery_dir`].
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct GalleryAuditReport {
    pub total_pages: usize,
    pub valid_pages: Vec<usize>,
    pub missing_pages: Vec<usize>,
    pub corrupt_pages: Vec<usize>,
    pub missing_complete_marker: bool,
}

impl GalleryAuditReport {
    /// Returns `true` iff every expected page is structurally valid and the `complete` marker exists.
    pub fn is_healthy(&self) -> bool {
        self.missing_pages.is_empty()
            && self.corrupt_pages.is_empty()
            && !self.missing_complete_marker
            && self.valid_pages.len() == self.total_pages
    }
}

/// Audits every expected page in `dir` using [`raven_media_utils::validate_image_file`].
pub fn inspect_gallery_dir(dir: &Path, pages: &[GalleryPageRequest]) -> GalleryAuditReport {
    let mut report = GalleryAuditReport {
        total_pages: pages.len(),
        missing_complete_marker: !dir.join(GALLERY_COMPLETE_MARKER).is_file(),
        ..GalleryAuditReport::default()
    };

    for page in pages {
        let Ok(target) = safe_child_path(dir, &page.file_name) else {
            report.corrupt_pages.push(page.index);
            continue;
        };
        if !target.is_file() {
            report.missing_pages.push(page.index);
            continue;
        }
        match validate_image_file(&target) {
            Ok(_) => report.valid_pages.push(page.index),
            Err(_) => report.corrupt_pages.push(page.index),
        }
    }
    report
}

/// Outcome summary of a gallery download or targeted repair run.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct GalleryDownloadReport {
    pub total_pages: usize,
    pub downloaded_pages: Vec<usize>,
    pub skipped_valid_pages: Vec<usize>,
    pub wrote_complete_marker: bool,
    pub downloaded_bytes: u64,
}

/// Descriptor for one audio track or novel chapter download unit.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct FileUnitRequest {
    pub key: String,
    pub file_name: String,
    pub url: String,
    pub label: String,
    pub expected_bytes: Option<u64>,
    pub referer: Option<String>,
}

/// Outcome summary of a multi-unit audio/novel download.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct FileDownloadReport {
    pub total_units: usize,
    pub downloaded_units: Vec<String>,
    pub skipped_units: Vec<String>,
    pub downloaded_bytes: u64,
}

/// Unified async download coordinator managing queue state, network policy gating,
/// deletion-generation fences, DB projection, serial gallery downloads/repairs, and resumable
/// audio/novel unit downloads.
pub struct DownloadCoordinator {
    db: Arc<RavenDb>,
    http: Arc<RavenHttpPool>,
    pacer: Arc<HostPacer>,
    guard: Arc<DeletionGenerationGuard>,
    layout: StorageLayout,
    pacing_policy: SitePacingPolicy,
    tasks: Mutex<HashMap<String, DownloadTaskState>>,
    network_policy: Mutex<DownloadNetworkPolicy>,
}

impl DownloadCoordinator {
    pub fn new(
        db: Arc<RavenDb>,
        http: Arc<RavenHttpPool>,
        pacer: Arc<HostPacer>,
        guard: Arc<DeletionGenerationGuard>,
        layout: StorageLayout,
    ) -> Self {
        Self {
            db,
            http,
            pacer,
            guard,
            layout,
            pacing_policy: SitePacingPolicy::default(),
            tasks: Mutex::new(HashMap::new()),
            network_policy: Mutex::new(DownloadNetworkPolicy::default()),
        }
    }

    pub fn with_pacing_policy(mut self, pacing_policy: SitePacingPolicy) -> Self {
        self.pacing_policy = pacing_policy;
        self
    }

    pub fn layout(&self) -> &StorageLayout {
        &self.layout
    }

    pub fn guard(&self) -> &Arc<DeletionGenerationGuard> {
        &self.guard
    }

    fn lock_tasks(&self) -> MutexGuard<'_, HashMap<String, DownloadTaskState>> {
        match self.tasks.lock() {
            Ok(guard) => guard,
            Err(poisoned) => poisoned.into_inner(),
        }
    }

    fn lock_network(&self) -> MutexGuard<'_, DownloadNetworkPolicy> {
        match self.network_policy.lock() {
            Ok(guard) => guard,
            Err(poisoned) => poisoned.into_inner(),
        }
    }

    /// Returns a cloned snapshot of a single tracked task.
    pub fn get_task(&self, download_id: &str) -> Option<DownloadTaskState> {
        self.lock_tasks().get(download_id).cloned()
    }

    /// Returns cloned snapshots of all tracked tasks.
    pub fn list_tasks(&self) -> Vec<DownloadTaskState> {
        self.lock_tasks().values().cloned().collect()
    }

    /// Persists `task` into SQLite `download_items`.
    pub fn sync_task_to_db(&self, task: &DownloadTaskState) -> Result<(), DownloadError> {
        let row = task.to_db_row();
        self.db.upsert_download_item(&row)?;
        Ok(())
    }

    /// Waits for any in-flight removal of `spec.download_id`, registers the new task respecting
    /// the current [`DownloadNetworkPolicy`], and projects it to SQLite.
    pub async fn enqueue(
        &self,
        spec: DownloadTaskSpec,
        now_ms: i64,
    ) -> Result<DownloadTaskState, DownloadError> {
        self.guard.wait_for_removal(&spec.download_id).await;
        let network_allowed = self.lock_network().is_allowed();
        let (status, auto_waiting_network) = if network_allowed {
            (DownloadStatus::Queued, false)
        } else {
            (DownloadStatus::Paused, true)
        };

        let task = DownloadTaskState {
            download_id: spec.download_id,
            site_id: spec.site_id,
            media_id: spec.media_id,
            url: spec.url,
            title: spec.title,
            cover_url: spec.cover_url,
            kind: spec.kind,
            quality: spec.quality,
            group_name: spec.group_name,
            selected_pages: spec.selected_pages,
            status,
            source_root: spec.storage_location,
            local_path: Some(self.layout.root.to_string_lossy().into_owned()),
            pinned_keep: spec.pinned_keep,
            is_site_download: spec.is_site_download,
            tags: spec.tags,
            priority: spec.priority,
            manual_paused: false,
            auto_waiting_network,
            retry_after_ms: None,
            attempts: 0,
            progress_bytes: 0,
            total_bytes: spec.total_bytes,
            completed_units: 0,
            total_units: spec.total_units,
            error_category: None,
            error_message: None,
            created_at_ms: now_ms,
            updated_at_ms: now_ms,
        };

        self.sync_task_to_db(&task)?;
        self.lock_tasks()
            .insert(task.download_id.clone(), task.clone());
        Ok(task)
    }

    /// Manually pauses `download_id`. Auto network-policy transitions will NEVER override this.
    pub fn pause(&self, download_id: &str, now_ms: i64) -> Result<DownloadTaskState, DownloadError> {
        let updated = {
            let mut tasks = self.lock_tasks();
            let task = tasks
                .get_mut(download_id)
                .ok_or_else(|| DownloadError::NotFound(download_id.to_owned()))?;
            task.manual_paused = true;
            task.auto_waiting_network = false;
            task.status = DownloadStatus::Paused;
            task.updated_at_ms = now_ms;
            task.clone()
        };
        self.sync_task_to_db(&updated)?;
        Ok(updated)
    }

    /// Clears `manual_paused` and queues the task (or puts it in `auto_waiting_network` if the
    /// active network policy currently disallows downloads).
    pub fn resume(&self, download_id: &str, now_ms: i64) -> Result<DownloadTaskState, DownloadError> {
        let network_allowed = self.lock_network().is_allowed();
        let updated = {
            let mut tasks = self.lock_tasks();
            let task = tasks
                .get_mut(download_id)
                .ok_or_else(|| DownloadError::NotFound(download_id.to_owned()))?;
            task.manual_paused = false;
            if network_allowed {
                task.auto_waiting_network = false;
                task.status = DownloadStatus::Queued;
            } else {
                task.auto_waiting_network = true;
                task.status = DownloadStatus::Paused;
            }
            task.error_category = None;
            task.error_message = None;
            task.updated_at_ms = now_ms;
            task.clone()
        };
        self.sync_task_to_db(&updated)?;
        Ok(updated)
    }

    /// Applies a new [`DownloadNetworkPolicy`], toggling ONLY `auto_waiting_network` tasks.
    /// Tasks with `manual_paused == true` are **NEVER** overridden.
    pub fn apply_network_policy(
        &self,
        policy: DownloadNetworkPolicy,
        now_ms: i64,
    ) -> Result<Vec<DownloadTaskState>, DownloadError> {
        *self.lock_network() = policy;
        let allowed = policy.is_allowed();

        let changed = {
            let mut tasks = self.lock_tasks();
            let mut out = Vec::new();
            for task in tasks.values_mut() {
                if matches!(
                    task.status,
                    DownloadStatus::Completed | DownloadStatus::Failed | DownloadStatus::Cancelled
                ) {
                    continue;
                }
                if task.manual_paused {
                    continue;
                }
                if !allowed {
                    if matches!(
                        task.status,
                        DownloadStatus::Queued
                            | DownloadStatus::Downloading
                            | DownloadStatus::RetryWait
                    ) {
                        task.auto_waiting_network = true;
                        task.status = DownloadStatus::Paused;
                        task.updated_at_ms = now_ms;
                        out.push(task.clone());
                    }
                } else if task.auto_waiting_network {
                    task.auto_waiting_network = false;
                    task.status = DownloadStatus::Queued;
                    task.updated_at_ms = now_ms;
                    out.push(task.clone());
                }
            }
            out
        };

        for task in &changed {
            self.sync_task_to_db(task)?;
        }
        Ok(changed)
    }

    /// Removes a download task, its on-disk files, and its SQLite row inside a
    /// [`DeletionGenerationGuard::begin_removal`] fence.
    pub async fn remove(
        &self,
        download_id: &str,
        alternate_layout: Option<&StorageLayout>,
    ) -> Result<(), DownloadError> {
        let _removal = self.guard.begin_removal(download_id);
        let removed_task = self.lock_tasks().remove(download_id);

        if let Some(task) = removed_task {
            let layout = if task.source_root == self.layout.location {
                &self.layout
            } else if let Some(alt) = alternate_layout.filter(|l| l.location == task.source_root) {
                alt
            } else {
                &self.layout
            };

            if layout.root.exists() {
                match task.kind {
                    DownloadMediaKind::Gallery => {
                        let dir = layout.gallery_item_dir(&task.site_id, &task.media_id);
                        if dir.exists() {
                            ensure_confined(&layout.root, &dir)?;
                            tokio::fs::remove_dir_all(&dir).await?;
                        }
                        let sidecar = layout.gallery_sidecar_path(&task.site_id, &task.media_id);
                        if sidecar.exists() {
                            ensure_confined(&layout.root, &sidecar)?;
                            tokio::fs::remove_file(&sidecar).await?;
                        }
                    }
                    DownloadMediaKind::Audio => {
                        let dir = layout.audio_item_dir(&task.site_id, &task.media_id);
                        if dir.exists() {
                            ensure_confined(&layout.root, &dir)?;
                            tokio::fs::remove_dir_all(&dir).await?;
                        }
                    }
                    DownloadMediaKind::Novel => {
                        let dir = layout.novel_item_dir(&task.site_id, &task.media_id);
                        if dir.exists() {
                            ensure_confined(&layout.root, &dir)?;
                            tokio::fs::remove_dir_all(&dir).await?;
                        }
                    }
                    DownloadMediaKind::Video => {
                        let quality = task.quality.as_deref().unwrap_or_default();
                        let sidecar =
                            layout.video_sidecar_path(&task.site_id, &task.media_id, quality);
                        if sidecar.exists() {
                            ensure_confined(&layout.root, &sidecar)?;
                            tokio::fs::remove_file(&sidecar).await?;
                        }
                    }
                }
            }
        }

        self.db.delete_download_item(download_id)?;
        Ok(())
    }

    /// Downloads gallery pages serially using `ClientProfile::Image` and `HostPacer`,
    /// writing `.part` temp files, validating each with [`validate_image_file`], renaming
    /// atomically, and writing the `complete` marker strictly after every page succeeds.
    pub async fn download_gallery_pages(
        &self,
        download_id: &str,
        gallery_dir: &Path,
        pages: &[GalleryPageRequest],
        now_ms: i64,
    ) -> Result<GalleryDownloadReport, DownloadError> {
        let captured_gen = self.guard.capture_generation(download_id);
        tokio::fs::create_dir_all(gallery_dir).await?;

        let mut report = GalleryDownloadReport {
            total_pages: pages.len(),
            ..GalleryDownloadReport::default()
        };

        for page in pages {
            if !self.guard.can_commit(download_id, captured_gen) {
                return Err(DownloadError::Cancelled(format!(
                    "Task {download_id} was removed while downloading gallery"
                )));
            }
            let target = safe_child_path(gallery_dir, &page.file_name)?;
            if target.is_file() && validate_image_file(&target).is_ok() {
                report.skipped_valid_pages.push(page.index);
                continue;
            }

            let part = part_path_for(&target)?;
            let (downloaded, _) = self
                .fetch_url_to_part_with_retry(
                    ClientProfile::Image,
                    &page.url,
                    page.referer.as_deref(),
                    &part,
                )
                .await?;

            if let Err(err) = validate_image_file(&part) {
                let _ = tokio::fs::remove_file(&part).await;
                let dl_err = DownloadError::Integrity(format!(
                    "Downloaded gallery page {} failed validation: {err}",
                    page.index
                ));
                self.record_task_failure(download_id, &dl_err, now_ms)?;
                return Err(dl_err);
            }

            if !self.guard.can_commit(download_id, captured_gen) {
                let _ = tokio::fs::remove_file(&part).await;
                return Err(DownloadError::Cancelled(format!(
                    "Task {download_id} was removed before committing page {}",
                    page.index
                )));
            }

            publish_staged_file_async(&part, &target).await?;
            report.downloaded_pages.push(page.index);
            report.downloaded_bytes = report.downloaded_bytes.saturating_add(downloaded);

            let completed = report.skipped_valid_pages.len() + report.downloaded_pages.len();
            self.record_task_progress(
                download_id,
                completed,
                pages.len(),
                report.downloaded_bytes,
                now_ms,
            )?;
        }

        if !self.guard.can_commit(download_id, captured_gen) {
            return Err(DownloadError::Cancelled(format!(
                "Task {download_id} was removed before writing complete marker"
            )));
        }

        let marker = gallery_dir.join(GALLERY_COMPLETE_MARKER);
        atomic_write_bytes_async(&marker, b"ok").await?;
        report.wrote_complete_marker = true;
        self.record_task_completed(download_id, pages.len(), report.downloaded_bytes, now_ms)?;
        Ok(report)
    }

    /// Inspects `gallery_dir` and performs targeted repair:
    /// - If all pages are valid and only the `complete` marker is missing, writes `complete` with
    ///   **zero network requests**.
    /// - Otherwise re-downloads **only** missing or structurally corrupt pages, re-verifies the
    ///   entire gallery, and writes `complete` strictly when every page is valid.
    pub async fn repair_gallery(
        &self,
        download_id: &str,
        gallery_dir: &Path,
        pages: &[GalleryPageRequest],
        now_ms: i64,
    ) -> Result<GalleryDownloadReport, DownloadError> {
        let captured_gen = self.guard.capture_generation(download_id);
        let audit = inspect_gallery_dir(gallery_dir, pages);

        if audit.missing_pages.is_empty() && audit.corrupt_pages.is_empty() {
            let mut wrote_marker = false;
            if audit.missing_complete_marker {
                if !self.guard.can_commit(download_id, captured_gen) {
                    return Err(DownloadError::Cancelled(format!(
                        "Task {download_id} was removed before restoring complete marker"
                    )));
                }
                let marker = gallery_dir.join(GALLERY_COMPLETE_MARKER);
                atomic_write_bytes_async(&marker, b"ok").await?;
                wrote_marker = true;
            }
            return Ok(GalleryDownloadReport {
                total_pages: pages.len(),
                downloaded_pages: Vec::new(),
                skipped_valid_pages: audit.valid_pages,
                wrote_complete_marker: wrote_marker,
                downloaded_bytes: 0,
            });
        }

        let repair_indices: HashSet<usize> = audit
            .missing_pages
            .iter()
            .chain(audit.corrupt_pages.iter())
            .copied()
            .collect();

        tokio::fs::create_dir_all(gallery_dir).await?;
        let mut report = GalleryDownloadReport {
            total_pages: pages.len(),
            skipped_valid_pages: audit.valid_pages,
            ..GalleryDownloadReport::default()
        };

        for page in pages.iter().filter(|p| repair_indices.contains(&p.index)) {
            if !self.guard.can_commit(download_id, captured_gen) {
                return Err(DownloadError::Cancelled(format!(
                    "Task {download_id} was removed during gallery repair"
                )));
            }
            let target = safe_child_path(gallery_dir, &page.file_name)?;
            let part = part_path_for(&target)?;
            let (downloaded, _) = self
                .fetch_url_to_part_with_retry(
                    ClientProfile::Image,
                    &page.url,
                    page.referer.as_deref(),
                    &part,
                )
                .await?;

            if let Err(err) = validate_image_file(&part) {
                let _ = tokio::fs::remove_file(&part).await;
                let dl_err = DownloadError::Integrity(format!(
                    "Repaired gallery page {} failed validation: {err}",
                    page.index
                ));
                self.record_task_failure(download_id, &dl_err, now_ms)?;
                return Err(dl_err);
            }

            if !self.guard.can_commit(download_id, captured_gen) {
                let _ = tokio::fs::remove_file(&part).await;
                return Err(DownloadError::Cancelled(format!(
                    "Task {download_id} was removed before committing repaired page {}",
                    page.index
                )));
            }

            publish_staged_file_async(&part, &target).await?;
            report.downloaded_pages.push(page.index);
            report.downloaded_bytes = report.downloaded_bytes.saturating_add(downloaded);
        }

        let final_audit = inspect_gallery_dir(gallery_dir, pages);
        if !final_audit.missing_pages.is_empty() || !final_audit.corrupt_pages.is_empty() {
            return Err(DownloadError::Integrity(format!(
                "Gallery repair incomplete: missing={:?}, corrupt={:?}",
                final_audit.missing_pages, final_audit.corrupt_pages
            )));
        }

        if !self.guard.can_commit(download_id, captured_gen) {
            return Err(DownloadError::Cancelled(format!(
                "Task {download_id} was removed before writing complete marker"
            )));
        }
        let marker = gallery_dir.join(GALLERY_COMPLETE_MARKER);
        atomic_write_bytes_async(&marker, b"ok").await?;
        report.wrote_complete_marker = true;
        self.record_task_completed(download_id, pages.len(), report.downloaded_bytes, now_ms)?;
        Ok(report)
    }

    /// Downloads `Audio` or `Novel` units atomically, persisting [`OfflineFileManifest`] after
    /// each completed unit so subsequent runs skip already-completed units without re-fetching.
    pub async fn download_file_units(
        &self,
        download_id: &str,
        folder: &Path,
        mut manifest: OfflineFileManifest,
        units: &[FileUnitRequest],
        now_ms: i64,
    ) -> Result<FileDownloadReport, DownloadError> {
        let captured_gen = self.guard.capture_generation(download_id);
        tokio::fs::create_dir_all(folder).await?;

        if let Some(existing) = read_manifest(folder)? {
            for prev_unit in existing.units {
                if prev_unit.completed {
                    if let Some(slot) = manifest.units.iter_mut().find(|u| u.key == prev_unit.key) {
                        slot.completed = true;
                        slot.downloaded_bytes = prev_unit.downloaded_bytes;
                        slot.sha256 = prev_unit.sha256;
                    } else {
                        manifest.units.push(prev_unit);
                    }
                }
            }
        }

        let mut report = FileDownloadReport {
            total_units: units.len(),
            ..FileDownloadReport::default()
        };

        for unit in units {
            if !self.guard.can_commit(download_id, captured_gen) {
                return Err(DownloadError::Cancelled(format!(
                    "Task {download_id} was removed while downloading file units"
                )));
            }
            let target = safe_child_path(folder, &unit.file_name)?;
            let existing_entry = manifest.units.iter().find(|u| u.key == unit.key);
            if unit_is_intact(&target, unit, existing_entry) {
                report.skipped_units.push(unit.key.clone());
                continue;
            }

            let part = part_path_for(&target)?;
            let (downloaded, digest) = self
                .fetch_url_to_part_with_retry(
                    ClientProfile::Media,
                    &unit.url,
                    unit.referer.as_deref(),
                    &part,
                )
                .await?;

            if let Some(expected) = unit.expected_bytes {
                if downloaded != expected {
                    let _ = tokio::fs::remove_file(&part).await;
                    let dl_err = DownloadError::Integrity(format!(
                        "Unit {} size mismatch: expected {expected} bytes, got {downloaded}",
                        unit.key
                    ));
                    self.record_task_failure(download_id, &dl_err, now_ms)?;
                    return Err(dl_err);
                }
            }

            if !self.guard.can_commit(download_id, captured_gen) {
                let _ = tokio::fs::remove_file(&part).await;
                return Err(DownloadError::Cancelled(format!(
                    "Task {download_id} was removed before committing unit {}",
                    unit.key
                )));
            }

            publish_staged_file_async(&part, &target).await?;

            if let Some(slot) = manifest.units.iter_mut().find(|u| u.key == unit.key) {
                slot.file_name = unit.file_name.clone();
                slot.url = unit.url.clone();
                slot.label = unit.label.clone();
                slot.expected_bytes = unit.expected_bytes;
                slot.completed = true;
                slot.downloaded_bytes = downloaded;
                slot.sha256 = Some(digest);
            } else {
                manifest.units.push(OfflineFileUnit {
                    key: unit.key.clone(),
                    file_name: unit.file_name.clone(),
                    url: unit.url.clone(),
                    label: unit.label.clone(),
                    expected_bytes: unit.expected_bytes,
                    completed: true,
                    downloaded_bytes: downloaded,
                    sha256: Some(digest),
                });
            }

            write_manifest(folder, &manifest)?;
            report.downloaded_units.push(unit.key.clone());
            report.downloaded_bytes = report.downloaded_bytes.saturating_add(downloaded);

            let completed = report.skipped_units.len() + report.downloaded_units.len();
            let total_unit_bytes: u64 = manifest
                .units
                .iter()
                .filter(|u| u.completed)
                .map(|u| u.downloaded_bytes)
                .sum();
            self.record_task_progress(download_id, completed, units.len(), total_unit_bytes, now_ms)?;
        }

        let total_unit_bytes: u64 = manifest
            .units
            .iter()
            .filter(|u| u.completed)
            .map(|u| u.downloaded_bytes)
            .sum();
        self.record_task_completed(download_id, units.len(), total_unit_bytes, now_ms)?;
        Ok(report)
    }

    async fn fetch_url_to_part_with_retry(
        &self,
        profile: ClientProfile,
        raw_url: &str,
        referer: Option<&str>,
        part_path: &Path,
    ) -> Result<(u64, String), DownloadError> {
        let parsed_url = Url::parse(raw_url)?;
        let host = parsed_url.host_str().unwrap_or_default().to_owned();

        let mut attempt = 0u32;
        loop {
            attempt = attempt.saturating_add(1);
            self.pacer.acquire(&host, &self.pacing_policy).await;

            let mut headers = HeaderMap::new();
            if let Some(ref_str) = referer {
                if let Some(safe_ref) = image_referer_for_target(ref_str, &parsed_url) {
                    if let Ok(val) = HeaderValue::from_str(&safe_ref) {
                        headers.insert(REFERER, val);
                    }
                }
            }

            let resp_result = execute_with_redirect_guard(
                &self.http,
                profile,
                Method::GET,
                &parsed_url,
                headers,
                None,
                DEFAULT_MAX_REDIRECTS,
            )
            .await;

            let response = match resp_result {
                Ok(resp) => resp,
                Err(net_err) => {
                    let dl_err = DownloadError::from(net_err);
                    match DownloadErrorClassifier::classify(&dl_err, attempt) {
                        RetryDecision::RetryInPlace(delay) => {
                            tokio::time::sleep(delay).await;
                            continue;
                        }
                        RetryDecision::RetryWait(_) | RetryDecision::Fail(_) => {
                            return Err(dl_err);
                        }
                    }
                }
            };

            let status = response.status().as_u16();
            if !(200..300).contains(&status) {
                let retry_after_raw = response
                    .headers()
                    .get(RETRY_AFTER)
                    .and_then(|v| v.to_str().ok())
                    .map(str::to_owned);
                let retry_after = retry_after_raw
                    .as_deref()
                    .and_then(|v| DownloadErrorClassifier::parse_retry_after_clamped(v, SystemTime::now()));
                if matches!(status, 429 | 503) {
                    self.pacer
                        .record_rate_limit(&host, retry_after_raw.as_deref(), &self.pacing_policy)
                        .await;
                }
                let dl_err = if matches!(status, 429 | 503) {
                    DownloadError::RateLimited {
                        message: format!("HTTP {status} for {raw_url}"),
                        retry_after,
                    }
                } else {
                    DownloadError::HttpStatus {
                        status,
                        message: format!("Unexpected HTTP {status} for {raw_url}"),
                        retry_after,
                    }
                };
                match DownloadErrorClassifier::classify_http_status_with_delay(
                    status,
                    retry_after,
                    attempt,
                ) {
                    RetryDecision::RetryInPlace(delay) => {
                        tokio::time::sleep(delay).await;
                        continue;
                    }
                    RetryDecision::RetryWait(_) | RetryDecision::Fail(_) => {
                        return Err(dl_err);
                    }
                }
            }

            match stream_response_to_file(response, part_path).await {
                Ok(written) => return Ok(written),
                Err(err) => {
                    let _ = tokio::fs::remove_file(part_path).await;
                    match DownloadErrorClassifier::classify(&err, attempt) {
                        RetryDecision::RetryInPlace(delay) => {
                            tokio::time::sleep(delay).await;
                            continue;
                        }
                        RetryDecision::RetryWait(_) | RetryDecision::Fail(_) => {
                            return Err(err);
                        }
                    }
                }
            }
        }
    }

    fn record_task_progress(
        &self,
        download_id: &str,
        completed_units: usize,
        total_units: usize,
        progress_bytes: u64,
        now_ms: i64,
    ) -> Result<(), DownloadError> {
        let snapshot = {
            let mut tasks = self.lock_tasks();
            let Some(task) = tasks.get_mut(download_id) else {
                return Ok(());
            };
            task.status = DownloadStatus::Downloading;
            task.completed_units = completed_units;
            task.total_units = total_units;
            task.progress_bytes = progress_bytes;
            task.updated_at_ms = now_ms;
            task.clone()
        };
        self.sync_task_to_db(&snapshot)
    }

    fn record_task_completed(
        &self,
        download_id: &str,
        total_units: usize,
        total_bytes: u64,
        now_ms: i64,
    ) -> Result<(), DownloadError> {
        let snapshot = {
            let mut tasks = self.lock_tasks();
            let Some(task) = tasks.get_mut(download_id) else {
                return Ok(());
            };
            task.status = DownloadStatus::Completed;
            task.completed_units = total_units;
            task.total_units = total_units;
            task.progress_bytes = total_bytes;
            task.error_category = None;
            task.error_message = None;
            task.retry_after_ms = None;
            task.updated_at_ms = now_ms;
            task.clone()
        };
        self.sync_task_to_db(&snapshot)
    }

    fn record_task_failure(
        &self,
        download_id: &str,
        err: &DownloadError,
        now_ms: i64,
    ) -> Result<(), DownloadError> {
        let category = DownloadErrorClassifier::category_of(err);
        let snapshot = {
            let mut tasks = self.lock_tasks();
            let Some(task) = tasks.get_mut(download_id) else {
                return Ok(());
            };
            task.status = DownloadStatus::Failed;
            task.error_category = Some(category);
            task.error_message = Some(err.to_string());
            task.updated_at_ms = now_ms;
            task.clone()
        };
        self.sync_task_to_db(&snapshot)
    }
}

fn part_path_for(target: &Path) -> Result<PathBuf, DownloadError> {
    let name = target
        .file_name()
        .and_then(|n| n.to_str())
        .ok_or_else(|| DownloadError::Storage(format!("Invalid target path: {}", target.display())))?;
    Ok(target.with_file_name(format!("{name}.part")))
}

fn unit_is_intact(
    target: &Path,
    unit: &FileUnitRequest,
    manifest_entry: Option<&OfflineFileUnit>,
) -> bool {
    let Some(entry) = manifest_entry else {
        return false;
    };
    if !entry.completed || !target.is_file() {
        return false;
    }
    let Ok(meta) = std::fs::metadata(target) else {
        return false;
    };
    let len = meta.len();
    if len == 0 {
        return false;
    }
    if let Some(expected) = unit.expected_bytes {
        if len != expected {
            return false;
        }
    }
    if let Some(expected_hash) = entry.sha256.as_deref() {
        match sha256_file(target) {
            Ok((_, actual)) => actual.eq_ignore_ascii_case(expected_hash),
            Err(_) => false,
        }
    } else {
        true
    }
}

async fn stream_response_to_file(
    response: reqwest::Response,
    part_path: &Path,
) -> Result<(u64, String), DownloadError> {
    let mut file = tokio::fs::File::create(part_path).await?;
    let mut stream = response.bytes_stream();
    let mut total = 0u64;
    let mut hasher = Sha256::new();
    while let Some(chunk_res) = stream.next().await {
        let chunk = chunk_res.map_err(|e| DownloadError::from_reqwest_error(&e))?;
        file.write_all(&chunk).await?;
        hasher.update(&chunk);
        total = total.saturating_add(chunk.len() as u64);
    }
    file.flush().await?;
    file.sync_all().await?;
    Ok((total, hex::encode(hasher.finalize())))
}
