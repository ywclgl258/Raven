use std::collections::HashMap;

use raven_db::{FavoriteRow, LibrarySearchHit};
use raven_download::MigrationReport;
use raven_media_utils::CbzMetadata;
use raven_model::PluginSummary;
use raven_plugin_host::{
    FeedPage, GalleryDetail, GalleryPageInfo, HomeFeed, HomeSection, MediaCard, WitMediaKind,
    VideoDetail,
};

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiCoreHealth {
    pub core_version: String,
    pub sqlite_version: String,
    pub db_user_version: i32,
    pub loaded_plugin_count: u32,
    pub target_arch: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiPluginSummary {
    pub id: String,
    pub name: String,
    pub primary_kind: String,
    pub version: String,
}

impl From<PluginSummary> for FfiPluginSummary {
    fn from(summary: PluginSummary) -> Self {
        Self {
            id: summary.id,
            name: summary.name,
            primary_kind: summary.primary_kind,
            version: summary.version,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiFavoriteRecord {
    pub site_id: String,
    pub kind: String,
    pub target_id: String,
    pub title: String,
    pub url: String,
    pub cover_url: String,
    pub added_at: i64,
    pub extra: String,
}

impl From<FfiFavoriteRecord> for FavoriteRow {
    fn from(r: FfiFavoriteRecord) -> Self {
        Self {
            site_id: r.site_id,
            kind: r.kind,
            target_id: r.target_id,
            title: r.title,
            url: r.url,
            cover_url: r.cover_url,
            added_at: r.added_at,
            extra: r.extra,
        }
    }
}

impl From<FavoriteRow> for FfiFavoriteRecord {
    fn from(r: FavoriteRow) -> Self {
        Self {
            site_id: r.site_id,
            kind: r.kind,
            target_id: r.target_id,
            title: r.title,
            url: r.url,
            cover_url: r.cover_url,
            added_at: r.added_at,
            extra: r.extra,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiPrivacySettings {
    pub global_incognito: bool,
    pub site_incognito_ids: Vec<String>,
    pub hidden_site_ids: Vec<String>,
    pub hidden_shelf_ids: Vec<String>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiLibrarySearchHit {
    pub row_id: i64,
    pub source: String,
    pub site_id: String,
    pub target_id: String,
    pub media_id: String,
    pub kind: String,
    pub title: String,
    pub subtitle: String,
    pub url: String,
    pub page_number: i64,
    pub position_ms: i64,
}

impl From<LibrarySearchHit> for FfiLibrarySearchHit {
    fn from(hit: LibrarySearchHit) -> Self {
        Self {
            row_id: hit.row_id,
            source: hit.source,
            site_id: hit.site_id,
            target_id: hit.target_id,
            media_id: hit.media_id,
            kind: hit.kind,
            title: hit.title,
            subtitle: hit.subtitle,
            url: hit.url,
            page_number: hit.page_number,
            position_ms: hit.position_ms,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiImageValidationResult {
    pub format: String,
    pub mime_type: String,
    pub default_extension: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiCbzInspectResult {
    pub page_count: u32,
    pub total_bytes: u64,
    pub book_sha256: String,
}

impl From<CbzMetadata> for FfiCbzInspectResult {
    fn from(meta: CbzMetadata) -> Self {
        Self {
            page_count: meta.page_count as u32,
            total_bytes: meta.total_bytes,
            book_sha256: meta.book_sha256,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiProxyStatus {
    pub running: bool,
    pub port: u16,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiProxyStreamRegistration {
    pub site_id: Option<String>,
    pub stream_id: String,
    pub target_url: String,
    pub headers_json: String,
    pub content_type: Option<String>,
    pub incognito: bool,
    pub stream_cache_enabled: bool,
    pub seek_cache_enabled: bool,
    pub allow_upstream: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiMigrationSummary {
    pub copied_files: u64,
    pub skipped_files: u64,
    pub total_bytes: u64,
    pub verified_sha256: bool,
    pub gallery_dirs_completed: u64,
}

impl From<MigrationReport> for FfiMigrationSummary {
    fn from(r: MigrationReport) -> Self {
        Self {
            copied_files: r.copied_files as u64,
            skipped_files: r.skipped_files as u64,
            total_bytes: r.total_bytes,
            verified_sha256: r.verified_sha256,
            gallery_dirs_completed: r.gallery_dirs_completed as u64,
        }
    }
}

pub(crate) fn wit_media_kind_label(kind: WitMediaKind) -> String {
    match kind {
        WitMediaKind::Video => "VIDEO",
        WitMediaKind::Comic => "COMIC",
        WitMediaKind::SerialComic => "SERIAL_COMIC",
        WitMediaKind::Photo => "PHOTO",
        WitMediaKind::Audio => "AUDIO",
        WitMediaKind::Novel => "NOVEL",
    }
    .to_owned()
}

fn encode_kv_headers_json(pairs: &[raven_plugin_host::raven::plugin::types::KvPair]) -> String {
    if pairs.is_empty() {
        return "{}".to_owned();
    }
    let map: HashMap<&str, &str> = pairs
        .iter()
        .map(|kv| (kv.key.as_str(), kv.value.as_str()))
        .collect();
    serde_json::to_string(&map).unwrap_or_else(|_| "{}".to_owned())
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiMediaCard {
    pub site_id: String,
    pub id: String,
    pub title: String,
    pub url: String,
    pub cover_url: String,
    pub kind: String,
    pub subtitle: Option<String>,
    pub duration_seconds: Option<u32>,
    pub page_count: Option<u32>,
    pub tags: Vec<String>,
}

impl From<MediaCard> for FfiMediaCard {
    fn from(c: MediaCard) -> Self {
        Self {
            site_id: c.site_id,
            id: c.id,
            title: c.title,
            url: c.url,
            cover_url: c.cover_url,
            kind: wit_media_kind_label(c.kind),
            subtitle: c.subtitle,
            duration_seconds: c.duration_seconds,
            page_count: c.page_count,
            tags: c.tags,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiHomeSection {
    pub id: String,
    pub title: String,
    pub items: Vec<FfiMediaCard>,
}

impl From<HomeSection> for FfiHomeSection {
    fn from(s: HomeSection) -> Self {
        Self {
            id: s.id,
            title: s.title,
            items: s.items.into_iter().map(FfiMediaCard::from).collect(),
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiHomeFeed {
    pub sections: Vec<FfiHomeSection>,
    pub has_more: bool,
}

impl From<HomeFeed> for FfiHomeFeed {
    fn from(f: HomeFeed) -> Self {
        Self {
            sections: f.sections.into_iter().map(FfiHomeSection::from).collect(),
            has_more: f.has_more,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiFeedPage {
    pub items: Vec<FfiMediaCard>,
    pub page: u32,
    pub has_next: bool,
}

impl From<FeedPage> for FfiFeedPage {
    fn from(p: FeedPage) -> Self {
        Self {
            items: p.items.into_iter().map(FfiMediaCard::from).collect(),
            page: p.page,
            has_next: p.has_next,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiVideoStream {
    pub label: String,
    pub url: String,
    pub quality_height: Option<u32>,
    pub mime_type: Option<String>,
    pub is_hls: bool,
    pub headers_json: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiSubtitleTrack {
    pub label: String,
    pub language: String,
    pub url: String,
    pub mime_type: Option<String>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiVideoDetail {
    pub item: FfiMediaCard,
    pub description: String,
    pub authors: Vec<String>,
    pub audio_offer: Option<std::sync::Arc<crate::FfiAudioOffer>>,
    pub streams: Vec<FfiVideoStream>,
    pub subtitles: Vec<FfiSubtitleTrack>,
}

impl From<VideoDetail> for FfiVideoDetail {
    fn from(d: VideoDetail) -> Self {
        Self {
            item: FfiMediaCard::from(d.item),
            description: d.description,
            authors: d.authors,
            audio_offer: None,
            streams: d
                .streams
                .into_iter()
                .map(|s| FfiVideoStream {
                    label: s.label,
                    url: s.url,
                    quality_height: s.quality_height,
                    mime_type: s.mime_type,
                    is_hls: s.is_hls,
                    headers_json: encode_kv_headers_json(&s.headers),
                })
                .collect(),
            subtitles: d
                .subtitles
                .into_iter()
                .map(|t| FfiSubtitleTrack {
                    label: t.label,
                    language: t.language,
                    url: t.url,
                    mime_type: t.mime_type,
                })
                .collect(),
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiGalleryPageRef {
    pub index: u32,
    pub page_url: String,
    pub thumbnail_url: Option<String>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiGalleryDetail {
    pub item: FfiMediaCard,
    pub description: String,
    pub authors: Vec<String>,
    pub pages: Vec<FfiGalleryPageRef>,
    pub total_pages: u32,
}

impl From<GalleryDetail> for FfiGalleryDetail {
    fn from(d: GalleryDetail) -> Self {
        Self {
            item: FfiMediaCard::from(d.item),
            description: d.description,
            authors: d.authors,
            pages: d
                .pages
                .into_iter()
                .map(|p| FfiGalleryPageRef {
                    index: p.index,
                    page_url: p.page_url,
                    thumbnail_url: p.thumbnail_url,
                })
                .collect(),
            total_pages: d.total_pages,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiGalleryPageInfo {
    pub index: u32,
    pub page_url: String,
    pub image_url: String,
    pub original_url: Option<String>,
    pub headers_json: String,
}

impl From<GalleryPageInfo> for FfiGalleryPageInfo {
    fn from(p: GalleryPageInfo) -> Self {
        Self {
            index: p.index,
            page_url: p.page_url,
            image_url: p.image_url,
            original_url: p.original_url,
            headers_json: encode_kv_headers_json(&p.headers),
        }
    }
}
