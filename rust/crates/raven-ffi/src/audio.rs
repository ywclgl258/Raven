//! Only an offer created by the loaded guest can enqueue a work. The queue contains
//! its public page and ordered revision, never a playable URL or request headers.
use crate::library::allowed_resource as allowed;
use crate::{navigation::LIVE_SITES, now_epoch_ms, CoreFfiError, RavenCoreEngine};
use raven_db::DownloadItemRow;
use raven_download::{
    ensure_confined, read_manifest, sha256_hex, DeletionGenerationGuard, DownloadCoordinator,
    DownloadError, DownloadMediaKind, DownloadTaskSpec, FileUnitRequest, ResolvedFileSource,
    StorageLayout, StorageLocation, OFFLINE_FILE_MANIFEST_NAME,
};
use raven_plugin_host::{SiteDescriptor, VideoDetail, WitMediaKind};
use std::{path::Path, sync::Arc};
use url::Url;

mod dispatch;
pub use dispatch::{FfiFileQueue, FfiFileWakeup};

pub(crate) const PREFIX: &str = "audio-v2-";
const FORMATS: &[(&str, &str)] = &[
    ("audio/mpeg", "mp3"),
    ("audio/mp4", "m4a"),
    ("audio/ogg", "ogg"),
    ("audio/wav", "wav"),
    ("audio/flac", "flac"),
    ("audio/aac", "aac"),
    ("audio/opus", "opus"),
];

fn invalid() -> CoreFfiError {
    CoreFfiError::InvalidInput {
        detail: "下载任务不可用，请检查作品和存储位置".into(),
    }
}

#[derive(Debug, uniffi::Object)]
pub struct FfiAudioOffer {
    spec: DownloadTaskSpec,
}

#[uniffi::export]
impl FfiAudioOffer {
    pub fn id(&self) -> String {
        self.spec.download_id.clone()
    }
    pub fn track_count(&self) -> u32 {
        self.spec.total_units as u32
    }
}

#[derive(Debug, uniffi::Record)]
pub struct FfiAudioJob {
    pub id: String,
    pub site_id: String,
    pub delay_ms: i64,
    pub created_at: i64,
}

#[derive(Debug, uniffi::Record)]
pub struct FfiLocalAudioTrack {
    pub label: String,
    pub url: String,
}

fn job_id(site: &str, work: &str) -> String {
    format!("{PREFIX}{}", sha256_hex(&format!("{site}\0{work}")))
}

fn valid_label(s: &str) -> bool {
    !s.trim().is_empty() && s.len() <= 512 && !s.chars().any(char::is_control)
}

fn revision<'a>(keys: impl Iterator<Item = &'a str>) -> String {
    sha256_hex(&keys.collect::<String>())
}

fn resolve(
    site: &SiteDescriptor,
    detail: &VideoDetail,
) -> Option<(DownloadTaskSpec, Vec<FileUnitRequest>)> {
    let item = &detail.item;
    if !matches!(item.kind, WitMediaKind::Audio)
        || item.site_id != site.id
        || !valid_label(&item.id)
        || !valid_label(&item.title)
        || !allowed(site, &Url::parse(&item.url).ok()?, false)
        || !(1..=1024).contains(&detail.download_streams.len())
    {
        return None;
    }
    let download_id = job_id(&site.id, &item.id);
    let units = detail
        .download_streams
        .iter()
        .enumerate()
        .map(|(idx, track)| {
            let url = Url::parse(&track.url).ok()?;
            if !allowed(site, &url, true)
                || track.is_hls
                || !valid_label(&track.label)
                || track
                    .headers
                    .iter()
                    .any(|h| !h.key.eq_ignore_ascii_case("referer"))
            {
                return None;
            }
            let mime = track.mime_type.as_deref()?;
            let (_, ext) = FORMATS.iter().find(|(kind, _)| *kind == mime)?;
            let referer = track
                .headers
                .first()
                .and_then(|h| Url::parse(&h.value).ok())
                .filter(|r| allowed(site, r, false))
                .map(|r| format!("{}/", r.origin().ascii_serialization()));
            let file_name = format!("{:04}.{ext}", idx + 1);
            let key = sha256_hex(&format!(
                "{download_id}\0{file_name}\0{}\0{}",
                track.label,
                url.path()
            ));
            Some(FileUnitRequest {
                key,
                file_name,
                url: track.url.clone(),
                referer,
                label: track.label.clone(),
                expected_bytes: None,
            })
        })
        .collect::<Option<Vec<_>>>()?;
    let spec = DownloadTaskSpec {
        download_id,
        site_id: site.id.clone(),
        media_id: item.id.clone(),
        title: item.title.clone(),
        url: item.url.clone(),
        cover_url: String::new(),
        kind: DownloadMediaKind::Audio,
        quality: Some(revision(units.iter().map(|u| u.key.as_str()))),
        total_units: units.len(),
        total_bytes: None,
        group_name: String::new(),
        selected_pages: vec![],
        priority: 0,
        storage_location: StorageLocation::Private,
        pinned_keep: false,
        is_site_download: Some(true),
        tags: vec![],
    };
    Some((spec, units))
}

fn owned(row: &DownloadItemRow) -> bool {
    row.kind == "AUDIO"
        && row.storage_location == "PRIVATE"
        && row.id == job_id(&row.site_id, &row.media_id)
        && (1..=1024).contains(&row.total_units)
        && row.quality.as_ref().is_some_and(|q| q.len() == 64)
}

pub(crate) fn managed_file(id: &str) -> bool {
    id.starts_with(PREFIX) || id.starts_with(crate::reader::novel::PREFIX)
}

fn owned_file(row: &DownloadItemRow) -> bool {
    managed_file(&row.id) && (owned(row) || crate::reader::novel::owned(row))
}

fn pending(row: &DownloadItemRow, now: i64) -> Option<i64> {
    if !owned_file(row) || !LIVE_SITES.contains(&(row.site_id.as_str(), row.kind.as_str())) {
        return None;
    }
    match row.status.as_str() {
        "QUEUED" | "DOWNLOADING" => Some(0),
        "RETRY_WAIT" => Some(row.retry_at_epoch_ms?.saturating_sub(now).max(0)),
        _ => None,
    }
}

impl RavenCoreEngine {
    pub(crate) fn coordinator(&self) -> Result<&DownloadCoordinator, CoreFfiError> {
        self.downloads.get().ok_or_else(invalid)
    }

    pub(crate) fn audio_offer(
        &self,
        site_id: &str,
        detail: &VideoDetail,
    ) -> Option<Arc<FfiAudioOffer>> {
        if detail.download_streams.is_empty() {
            return None;
        }
        self.downloads.get()?;
        let site = self.plugin_host.descriptor(site_id).ok()?;
        let (spec, _) = resolve(&site, detail)?;
        Some(Arc::new(FfiAudioOffer { spec }))
    }

    pub(crate) fn control_file(&self, id: &str, status: &str) -> Result<(), CoreFfiError> {
        let row = self
            .db
            .file_download(id)?
            .filter(owned_file)
            .ok_or_else(invalid)?;
        let worker = self.coordinator()?;
        match status {
            "PAUSED" => worker.pause(id, now_epoch_ms()),
            "QUEUED" | "RUNNING"
                if matches!(row.status.as_str(), "PAUSED" | "FAILED" | "RETRY_WAIT") =>
            {
                worker.resume(id, now_epoch_ms())
            }
            _ => return Err(invalid()),
        }
        .map_err(|_| invalid())?;
        Ok(())
    }

    pub(crate) fn open_audio(
        &self,
        id: &str,
        raw: &str,
    ) -> Result<Vec<FfiLocalAudioTrack>, CoreFfiError> {
        let row = self
            .db
            .file_download(id)?
            .filter(owned)
            .ok_or_else(invalid)?;
        let layout = self.coordinator()?.layout();
        let folder = layout.audio_item_dir(&row.site_id, &row.media_id);
        ensure_confined(&layout.root, &folder).map_err(|_| invalid())?;
        let regular = |path: &Path| {
            std::fs::symlink_metadata(path)
                .ok()
                .filter(|m| m.is_file() && m.len() > 0)
                .ok_or_else(invalid)
        };
        regular(&folder.join(OFFLINE_FILE_MANIFEST_NAME))?;
        let manifest = read_manifest(&folder)
            .map_err(|_| invalid())?
            .ok_or_else(invalid)?;
        if row.status != "COMPLETED"
            || manifest.kind != DownloadMediaKind::Audio
            || manifest.media_id != row.media_id
            || manifest.site_id != row.site_id
            || manifest.units.len() as i64 != row.total_units
            || Some(revision(manifest.units.iter().map(|u| u.key.as_str()))) != row.quality
            || (manifest.units.len() > 1 && Path::new(raw) != folder)
        {
            return Err(invalid());
        }
        manifest
            .units
            .iter()
            .enumerate()
            .map(|(idx, u)| {
                if !u.completed
                    || !valid_label(&u.label)
                    || u.key.len() != 64
                    || !FORMATS
                        .iter()
                        .any(|(_, ext)| u.file_name == format!("{:04}.{ext}", idx + 1))
                {
                    return Err(invalid());
                }
                let path = folder.join(&u.file_name);
                if (manifest.units.len() == 1 && Path::new(raw) != path)
                    || regular(&path)?.len() != u.downloaded_bytes
                {
                    return Err(invalid());
                }
                Ok(FfiLocalAudioTrack {
                    label: u.label.clone(),
                    url: Url::from_file_path(path)
                        .map_err(|_| invalid())?
                        .to_string(),
                })
            })
            .collect()
    }

    fn active_job(&self, job: &FfiAudioJob) -> Result<Option<DownloadItemRow>, CoreFfiError> {
        Ok(self.db.file_download(&job.id)?.filter(|row| {
            row.created_at == job.created_at
                && row.site_id == job.site_id
                && pending(row, now_epoch_ms()) == Some(0)
        }))
    }

    async fn refresh_tracks(
        &self,
        row: &DownloadItemRow,
    ) -> Result<(SiteDescriptor, Vec<FileUnitRequest>), CoreFfiError> {
        self.require_browse_site(&row.site_id)?;
        let site = self.plugin_host.descriptor(&row.site_id)?;
        if !allowed(&site, &Url::parse(&row.url).map_err(|_| invalid())?, false) {
            return Err(invalid());
        }
        let detail = self
            .video_detail(row.site_id.clone(), row.url.clone())
            .await?;
        let (spec, units) = resolve(&site, &detail).ok_or_else(invalid)?;
        if spec.download_id != row.id
            || spec.url != row.url
            || spec.quality != row.quality
            || spec.total_units as i64 != row.total_units
        {
            return Err(invalid());
        }
        Ok((site, units))
    }
}

#[uniffi::export]
impl RavenCoreEngine {
    pub fn configure_audio_downloads(&self, directory: String) -> Result<(), CoreFfiError> {
        if !Path::new(&directory).is_absolute() {
            return Err(invalid());
        }
        let layout = StorageLayout::private(directory);
        layout.ensure_dirs().map_err(|_| invalid())?;
        self.downloads
            .set(DownloadCoordinator::new(
                self.db.clone(),
                self.http_pool.clone(),
                self.host_pacer.clone(),
                Arc::new(DeletionGenerationGuard::new()),
                layout,
            ))
            .map_err(|_| invalid())
    }

    pub fn fail_audio_download(&self, job: FfiAudioJob) -> Result<(), CoreFfiError> {
        if let Some(mut row) = self.active_job(&job)? {
            row.status = "FAILED".into();
            row.updated_at = now_epoch_ms();
            row.error_category = Some("SOURCE".into());
            row.error_message = Some("下载来源已变化或暂时不可用，请重试".into());
            row.retry_at_epoch_ms = None;
            self.db.commit_file_download(&row)?;
        }
        Ok(())
    }
}

#[uniffi::export(async_runtime = "tokio")]
impl RavenCoreEngine {
    pub async fn enqueue_audio(&self, offer: Arc<FfiAudioOffer>) -> Result<(), CoreFfiError> {
        self.require_browse_site(&offer.spec.site_id)?;
        self.coordinator()?
            .enqueue(offer.spec.clone(), now_epoch_ms())
            .await
            .map_err(|_| invalid())?;
        Ok(())
    }

    pub async fn run_audio_download(&self, job: FfiAudioJob) -> Result<(), CoreFfiError> {
        let Some(row) = self.active_job(&job)? else {
            return Ok(());
        };
        let mut lease = match self.coordinator()?.claim_file_download(row, now_epoch_ms()) {
            Ok(lease) => lease,
            Err(DownloadError::Cancelled(_)) => return Ok(()),
            Err(_) => return self.fail_audio_download(job),
        };
        if lease.row().kind == "NOVEL" {
            if self.run_novel_job(&mut lease).await.is_err() {
                return self.fail_audio_download(job);
            }
            return Ok(());
        }
        let mut refresh_expired = true;
        loop {
            if self.active_job(&job)?.is_none() {
                return Ok(());
            }
            let Ok((site, units)) = self.refresh_tracks(lease.row()).await else {
                return self.fail_audio_download(job);
            };
            if self.active_job(&job)?.is_none() {
                return Ok(());
            }
            let allow = |url: &Url| allowed(&site, url, true);
            let source = ResolvedFileSource {
                allows: &allow,
                refresh_expired,
            };
            match lease
                .run_resolved(&units, now_epoch_ms(), Some(source))
                .await
            {
                Ok(_) | Err(DownloadError::Cancelled(_)) => return Ok(()),
                Err(DownloadError::HttpStatus {
                    status: 403 | 410, ..
                }) if refresh_expired => refresh_expired = false,
                // Only pre-transfer errors (e.g. storage) still have an active row.
                Err(_) => return self.fail_audio_download(job),
            }
        }
    }
}

#[cfg(test)]
mod tests;
