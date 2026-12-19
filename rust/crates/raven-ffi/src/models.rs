use raven_db::{FavoriteRow, LibrarySearchHit};
use raven_download::MigrationReport;
use raven_media_utils::CbzMetadata;
use raven_model::PluginSummary;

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
