use raven_db::{
    collections::ItemKey,
    library::{LibraryDownload, LibraryWork},
    RavenDb,
};
use raven_media_utils::local_book::LocalBook;
use raven_model::CoreError;
use raven_plugin_host::{is_host_allowed, SiteDescriptor};
use std::fs::{self, File};
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Weak};
use url::Url;

use crate::{models::wit_media_kind_label, navigation::LIVE_SITES, CoreFfiError, RavenCoreEngine};

mod launch;
pub use launch::FfiSharePreview;

const LIVE_HOSTS: &[(&str, &[&str])] = include!(concat!(env!("OUT_DIR"), "/live_hosts.rs"));

pub(crate) fn allowed_resource(site: &SiteDescriptor, url: &Url, media: bool) -> bool {
    url.scheme() == "https"
        && url.port().is_none()
        && url.username().is_empty()
        && url.password().is_none()
        && url.fragment().is_none()
        && (media || url.query().is_none())
        && is_host_allowed(
            url.as_str(),
            &site.allowed_hosts,
            if media { &site.media_hosts } else { &[] },
        )
}

#[derive(uniffi::Record)]
pub struct FfiLibraryDownload {
    pub id: String,
    pub site_id: String,
    pub media_id: String,
    pub title: String,
    pub kind: String,
    pub status: String,
    pub progress: f32,
    pub pinned_keep: bool,
    pub storage_location: String,
    pub size_bytes: i64,
    pub local_path: Option<String>,
}

impl From<raven_db::DownloadItemRow> for FfiLibraryDownload {
    fn from(r: raven_db::DownloadItemRow) -> Self {
        Self {
            id: r.id,
            site_id: r.site_id,
            media_id: r.media_id,
            title: r.title,
            kind: r.kind.to_ascii_uppercase(),
            status: match r.status.to_ascii_uppercase().as_str() {
                "DOWNLOADING" => "RUNNING".into(),
                s => s.to_owned(),
            },
            progress: r.progress_fraction.clamp(0., 1.) as f32,
            pinned_keep: r.pinned_keep,
            storage_location: r.storage_location,
            size_bytes: r.downloaded_bytes,
            local_path: r.local_path,
        }
    }
}

fn invalid(detail: &str) -> CoreFfiError {
    CoreFfiError::InvalidInput {
        detail: detail.into(),
    }
}
fn unavailable() -> CoreFfiError {
    invalid("记录已移除、已隐藏或尚未下载完成")
}
fn missing_file() -> CoreFfiError {
    invalid("无法读取本地文件，请检查文件位置和访问权限")
}

fn status(raw: &str) -> Result<&str, CoreFfiError> {
    match raw {
        "RUNNING" => Ok("DOWNLOADING"),
        "QUEUED" | "PAUSED" | "COMPLETED" | "FAILED" | "RETRY_WAIT" | "CANCELLED" => Ok(raw),
        _ => Err(invalid("未知下载状态")),
    }
}

fn progress(value: f32) -> Result<f64, CoreFfiError> {
    if !value.is_finite() {
        return Err(invalid("下载进度无效"));
    }
    Ok(f64::from(value.clamp(0., 1.)))
}

#[derive(uniffi::Enum, Debug, PartialEq, Eq)]
pub enum FfiWorkRoute {
    LiveReader,
    LivePlayer,
    LocalReader,
    LocalPlayer,
    SavedInfo,
}

#[derive(uniffi::Record)]
pub struct FfiOpenedWork {
    pub site_id: String,
    pub media_id: String,
    pub title: String,
    pub kind: String,
    pub route: FfiWorkRoute,
    pub url: String,
    pub audio_tracks: Vec<crate::FfiLocalAudioTrack>,
    pub book: Option<Arc<FfiLocalBook>>,
}

pub(crate) fn work_link(raw: &str) -> Result<Url, CoreFfiError> {
    let authority = raw
        .split_once("://")
        .and_then(|(_, rest)| rest.split(['/', '?', '#']).next())
        .filter(|part| !part.is_empty())
        .ok_or_else(|| invalid("作品链接无效"))?;
    let url = Url::parse(raw).map_err(|_| invalid("作品链接无效"))?;
    if !matches!(url.scheme(), "http" | "https")
        || authority.contains('@')
        || !url.has_host()
        || !url.username().is_empty()
        || url.password().is_some()
        || raw.trim() != raw
        || raw.chars().any(char::is_control)
        || raw.contains('\\')
    {
        return Err(invalid("作品链接无效"));
    }
    Ok(url)
}

// Some guest feeds retain historic HTTP links. Only the upgraded address may reach a guest.
pub(crate) fn secure_work_page(raw: String) -> Result<String, CoreFfiError> {
    if !raw
        .get(..5)
        .is_some_and(|p| p.eq_ignore_ascii_case("http:"))
    {
        return Ok(raw);
    }
    let mut url = work_link(&raw)?;
    if url.port().is_some() || url.set_scheme("https").is_err() {
        return Err(invalid("作品链接无效"));
    }
    Ok(url.into())
}

fn live_route(kind: &str) -> Option<FfiWorkRoute> {
    match kind {
        "VIDEO" | "AUDIO" => Some(FfiWorkRoute::LivePlayer),
        "PHOTO" | "COMIC" | "SERIAL_COMIC" | "NOVEL" => Some(FfiWorkRoute::LiveReader),
        _ => None,
    }
}

enum RecordKey {
    Favorite {
        site: String,
        kind: String,
        target: String,
    },
    Download(String),
    Smart {
        shelf: String,
        key: ItemKey,
    },
}

impl RecordKey {
    fn lookup(&self, db: &RavenDb) -> Result<LibraryWork, CoreFfiError> {
        match self {
            Self::Favorite { site, kind, target } => db.favorite_work(site, kind, target)?,
            Self::Download(id) => db.completed_work(id)?,
            Self::Smart { shelf, key } => db.smart_record(shelf, key)?,
        }
        .ok_or_else(unavailable)
    }
}

/// No caller-provided file path crosses the page-reading API.
#[derive(uniffi::Object)]
pub struct FfiLocalBook {
    db: Weak<RavenDb>,
    key: RecordKey,
    source: LibraryWork,
    book: LocalBook,
    cache_id: u64,
}

#[uniffi::export]
impl FfiLocalBook {
    pub fn page_count(&self) -> u32 {
        self.book.page_count() as u32
    }
    pub fn cache_id(&self) -> u64 {
        self.cache_id
    }
    pub fn read_page(&self, index: u32) -> Result<Vec<u8>, CoreFfiError> {
        let db = self.db.upgrade().ok_or_else(unavailable)?;
        let visible = || -> Result<(), CoreFfiError> {
            if self.key.lookup(&db)? != self.source {
                return Err(unavailable());
            }
            if let Some((work, chapter)) = self.source.media_id.split_once(':') {
                if !db.reader_visible(&self.source.site_id, work, chapter)? {
                    return Err(unavailable());
                }
            }
            Ok(())
        };
        visible()?;
        let bytes = self
            .book
            .read_page(index as usize)
            .map_err(|_| missing_file())?;
        visible()?;
        Ok(bytes)
    }
}

pub(crate) fn local_path(raw: &str) -> Result<PathBuf, CoreFfiError> {
    let path = if raw.starts_with("file:") {
        Url::parse(raw)
            .ok()
            .and_then(|url| url.to_file_path().ok())
            .ok_or_else(missing_file)?
    } else {
        PathBuf::from(raw)
    };
    if !path.is_absolute() || path.to_string_lossy().replace('\\', "/").starts_with("//") {
        return Err(missing_file());
    }
    let metadata = fs::symlink_metadata(&path).map_err(|_| missing_file())?;
    if metadata.is_symlink() || (!metadata.is_file() && !metadata.is_dir()) {
        return Err(missing_file());
    }
    Ok(path)
}

impl RavenCoreEngine {
    /// A card can outlive a tab or privacy change. A cold link is limited to
    /// the bundled catalogue, while a loaded guest can supply alternate hosts
    /// and secondary media kinds without turning a media CDN into a work page.
    pub(crate) fn require_live_work(
        &self,
        site_id: &str,
        media_id: &str,
        kind: &str,
        url: &str,
    ) -> Result<(), CoreFfiError> {
        let Some(&(_, primary)) = LIVE_SITES.iter().find(|&&(site, _)| site == site_id) else {
            return Err(unavailable());
        };
        if media_id.trim().is_empty()
            || media_id.chars().any(char::is_control)
            || self.db.is_restoring()?
            || !self.db.reader_visible(site_id, media_id, media_id)?
        {
            return Err(unavailable());
        }
        let parsed = work_link(url)?;
        if parsed.scheme() != "https" || parsed.port().is_some() {
            return Err(invalid("作品链接无效"));
        }
        let allowed = match self.plugin_host.descriptor(site_id) {
            Ok(site) => {
                wit_media_kind_label(site.primary_kind) == primary
                    && site
                        .supported_kinds
                        .iter()
                        .any(|&k| wit_media_kind_label(k) == kind)
                    && is_host_allowed(parsed.as_str(), &site.allowed_hosts, &[])
            }
            Err(CoreError::PluginNotFound(_)) => {
                let host = parsed.host_str().ok_or_else(unavailable)?;
                kind == primary
                    && LIVE_HOSTS
                        .iter()
                        .any(|&(site, hosts)| site == site_id && hosts.contains(&host))
            }
            Err(error) => return Err(error.into()),
        };
        if !allowed {
            return Err(invalid("站点不支持此作品类型或地址"));
        }
        Ok(())
    }

    fn open_record(&self, key: RecordKey) -> Result<FfiOpenedWork, CoreFfiError> {
        let source = key.lookup(&self.db)?;
        let kind = source.kind.to_ascii_uppercase();
        let live = live_route(&kind);
        let mut opened = FfiOpenedWork {
            site_id: source.site_id.clone(),
            media_id: source.media_id.clone(),
            kind,
            title: source.title.clone(),
            route: FfiWorkRoute::SavedInfo,
            url: String::new(),
            audio_tracks: vec![],
            book: None,
        };
        let local = match (&key, source.local_path.as_deref()) {
            (_, Some(path)) => Some(path),
            (RecordKey::Download(_), None) => return Err(missing_file()),
            (RecordKey::Favorite { .. }, None) if source.site_id == "local" => {
                Some(source.url.as_str())
            }
            _ => None,
        };
        if let Some(raw) = local {
            if let RecordKey::Download(id) = &key {
                if id.starts_with(crate::audio::PREFIX) {
                    opened.audio_tracks = self.open_audio(id, raw)?;
                    opened.url = opened
                        .audio_tracks
                        .first()
                        .ok_or_else(missing_file)?
                        .url
                        .clone();
                    opened.route = FfiWorkRoute::LocalPlayer;
                    if key.lookup(&self.db)? != source {
                        return Err(unavailable());
                    }
                    return Ok(opened);
                }
            }
            if opened.kind == "NOVEL" {
                self.check_local_novel(&source.site_id, &source.media_id, raw)?;
                opened.route = FfiWorkRoute::LocalReader;
            } else if live == Some(FfiWorkRoute::LivePlayer) {
                let path = local_path(raw)?;
                let ext = path
                    .extension()
                    .and_then(|s| s.to_str())
                    .unwrap_or_default()
                    .to_ascii_lowercase();
                if !matches!(
                    ext.as_str(),
                    "mp4"
                        | "mkv"
                        | "mov"
                        | "m4v"
                        | "webm"
                        | "mp3"
                        | "m4a"
                        | "wav"
                        | "ogg"
                        | "flac"
                        | "aac"
                        | "opus"
                ) {
                    return Err(invalid("暂不支持此离线媒体格式"));
                }
                let file = File::open(&path).map_err(|_| missing_file())?;
                let metadata = file.metadata().map_err(|_| missing_file())?;
                if !metadata.is_file() || metadata.len() == 0 {
                    return Err(missing_file());
                }
                opened.route = FfiWorkRoute::LocalPlayer;
                opened.url = Url::from_file_path(path)
                    .map_err(|_| missing_file())?
                    .to_string();
            } else if live == Some(FfiWorkRoute::LiveReader) {
                static NEXT_BOOK: AtomicU64 = AtomicU64::new(1);
                let (book, _) = self.open_book(raw)?;
                if key.lookup(&self.db)? != source {
                    return Err(unavailable());
                }
                opened.route = FfiWorkRoute::LocalReader;
                opened.book = Some(Arc::new(FfiLocalBook {
                    db: Arc::downgrade(&self.db),
                    key,
                    source,
                    book,
                    cache_id: NEXT_BOOK.fetch_add(1, Ordering::Relaxed),
                }));
                return Ok(opened);
            } else {
                return Err(invalid("暂不支持此离线作品类型"));
            }
        } else if let Some(route) = live.filter(|_| {
            LIVE_SITES.iter().any(|(site, _)| *site == source.site_id)
                && !(matches!(&key, RecordKey::Smart { .. }) && source.url.trim().is_empty())
        }) {
            work_link(&source.url)?;
            opened.route = route;
            opened.url = source.url.clone();
        }
        if key.lookup(&self.db)? != source {
            return Err(unavailable());
        }
        Ok(opened)
    }
}

#[uniffi::export]
impl RavenCoreEngine {
    pub fn open_browse_card(
        &self,
        site_id: String,
        media_id: String,
        title: String,
        kind: String,
        url: String,
    ) -> Result<FfiOpenedWork, CoreFfiError> {
        let url = secure_work_page(url)?;
        self.require_live_work(&site_id, &media_id, &kind, &url)?;
        let route = live_route(&kind).ok_or_else(unavailable)?;
        Ok(FfiOpenedWork {
            site_id,
            media_id,
            kind,
            title,
            route,
            url,
            audio_tracks: vec![],
            book: None,
        })
    }

    pub fn open_favorite(
        &self,
        site_id: String,
        kind: String,
        target_id: String,
    ) -> Result<FfiOpenedWork, CoreFfiError> {
        self.open_record(RecordKey::Favorite {
            site: site_id,
            kind,
            target: target_id,
        })
    }

    pub fn open_smart_record(
        &self,
        shelf_id: String,
        key: crate::FfiShelfItemKey,
    ) -> Result<FfiOpenedWork, CoreFfiError> {
        self.open_record(RecordKey::Smart {
            shelf: shelf_id,
            key: ItemKey {
                site: key.site_id,
                kind: key.kind,
                target: key.target_id,
            },
        })
    }

    pub fn open_offline_work(
        &self,
        site_id: String,
        media_id: String,
        kind: Option<String>,
    ) -> Result<FfiOpenedWork, CoreFfiError> {
        if kind.as_deref() == Some("SERIAL_COMIC") {
            if self.db.downloaded_chapters(&site_id, &media_id)?.is_empty() {
                return Err(missing_file());
            }
            return Ok(FfiOpenedWork {
                site_id,
                title: media_id.clone(),
                media_id,
                kind: "SERIAL_COMIC".into(),
                route: FfiWorkRoute::LocalReader,
                url: String::new(),
                audio_tracks: Vec::new(),
                book: None,
            });
        }
        if self.db.is_restoring()? || media_id.trim().is_empty()
            || !matches!(kind.as_deref(), None | Some("NOVEL" | "AUDIO"))
        {
            return Err(unavailable());
        }
        let opened = match self.db.offline_work_id(&site_id, &media_id, kind.as_deref())? {
            Some(id) => self.open_download(id)?,
            None if site_id == "local" && kind.is_none() =>
                self.open_favorite(site_id.clone(), "COMIC".into(), media_id.clone())?,
            None => return Err(missing_file()),
        };
        let matches = match kind.as_deref() {
            None => matches!(opened.kind.as_str(), "PHOTO" | "COMIC" | "SERIAL_COMIC"),
            Some(expected) => opened.kind == expected,
        };
        if !matches || opened.site_id != site_id || opened.media_id != media_id
            || !matches!(opened.route, FfiWorkRoute::LocalReader | FfiWorkRoute::LocalPlayer)
        {
            return Err(unavailable());
        }
        Ok(opened)
    }

    pub fn open_download(&self, id: String) -> Result<FfiOpenedWork, CoreFfiError> {
        self.open_record(RecordKey::Download(id))
    }

    pub fn list_library_downloads(&self) -> Result<Vec<FfiLibraryDownload>, CoreFfiError> {
        Ok(self
            .db
            .list_download_items(None)?
            .into_iter()
            .map(FfiLibraryDownload::from)
            .collect())
    }

    pub fn save_library_download(&self, item: FfiLibraryDownload) -> Result<(), CoreFfiError> {
        if [&item.id, &item.site_id, &item.media_id, &item.title]
            .iter()
            .any(|s| s.trim().is_empty())
            || !matches!(
                item.kind.as_str(),
                "COMIC" | "PHOTO" | "VIDEO" | "AUDIO" | "NOVEL" | "SERIAL_COMIC"
            )
            || crate::audio::managed_file(&item.id)
            || item.size_bytes < 0
            || !matches!(item.storage_location.as_str(), "PRIVATE" | "SHARED")
        {
            return Err(invalid("无效下载记录"));
        }
        self.db.save_library_download(&LibraryDownload {
            id: item.id,
            site_id: item.site_id,
            media_id: item.media_id,
            title: item.title,
            kind: item.kind,
            status: status(&item.status)?.into(),
            progress: progress(item.progress)?,
            pinned_keep: item.pinned_keep,
            storage_location: item.storage_location,
            size_bytes: item.size_bytes,
            local_path: item.local_path,
        })?;
        Ok(())
    }
    pub fn change_download_status(
        &self,
        id: String,
        new_status: String,
        fraction: Option<f32>,
    ) -> Result<(), CoreFfiError> {
        if crate::audio::managed_file(&id) {
            return self.control_file(&id, &new_status);
        }
        self.db.edit_library_download(
            &id,
            Some(status(&new_status)?),
            fraction.map(progress).transpose()?,
            None,
        )?;
        Ok(())
    }
    pub fn pin_library_download(&self, id: String, pinned: bool) -> Result<(), CoreFfiError> {
        self.db
            .edit_library_download(&id, None, None, Some(pinned))?;
        Ok(())
    }
    pub fn cleanup_completed_downloads(&self) -> Result<u32, CoreFfiError> {
        Ok(self.db.cleanup_completed_downloads()? as u32)
    }
}

#[cfg(test)]
mod cards;

#[cfg(test)]
mod tests {
    use super::*;
    use crate::FfiFavoriteRecord;

    #[test]
    fn saved_links_never_promote_inactive_sites_or_bypass_visibility() -> Result<(), CoreFfiError> {
        let engine = RavenCoreEngine::open(":memory:".into())?;
        let open = |site: &str, kind: &str, url: &str| {
            engine.upsert_favorite(FfiFavoriteRecord {
                site_id: site.into(),
                kind: kind.into(),
                target_id: "42".into(),
                title: "title".into(),
                url: url.into(),
                cover_url: String::new(),
                added_at: 1,
                extra: String::new(),
            })?;
            engine.open_favorite(site.into(), kind.into(), "42".into())
        };
        let link = "https://example.invalid/42";
        for site in ["cospie", "coserslove", "removed"] {
            let saved = open(site, "VIDEO", link)?;
            assert_eq!(saved.route, FfiWorkRoute::SavedInfo);
            assert!(saved.url.is_empty() && saved.book.is_none());
        }
        let live = LIVE_SITES[0].0;
        assert_eq!(open(live, "COMIC", link)?.route, FfiWorkRoute::LiveReader);
        assert_eq!(open(live, "VIDEO", link)?.route, FfiWorkRoute::LivePlayer);
        for invalid in [
            "file:///video.mp4",
            "https://user@example.invalid/42",
            "relative",
        ] {
            assert!(open(live, "VIDEO", invalid).is_err());
        }
        assert!(open("local", "VIDEO", link).is_err());
        engine.set_site_hidden(live.into(), true)?;
        assert!(engine
            .open_favorite(live.into(), "COMIC".into(), "42".into())
            .is_err());
        assert!(engine.list_plugins().is_empty());
        Ok(())
    }

    #[test]
    fn rejects_invalid_queue_inputs_before_writing() {
        assert!(progress(f32::NAN).is_err());
        assert!(progress(f32::INFINITY).is_err());
        assert!(status("UNKNOWN").is_err());
        assert_eq!(status("RUNNING").unwrap(), "DOWNLOADING");
        for path in [
            "",
            "../book.png",
            "https://example.invalid/a.mp4",
            "//remote/video.mp4",
        ] {
            assert!(local_path(path).is_err());
        }
    }
}
