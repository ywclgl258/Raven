// Keep Android's established JNI symbols and the shared UniFFI API in one linker unit.
#[cfg(target_os = "android")]
pub use raven_parsers as android_jni;

mod audio;
mod browse;
mod callbacks;
mod directory;
mod discovery;
mod documents;
mod error;
mod collections;
mod library;
mod models;
mod playback;
mod reader;
mod sessions;
mod rollback;
mod navigation;

use std::collections::HashMap;
use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, RwLock};
use std::time::{SystemTime, UNIX_EPOCH};

use raven_crypto::{
    create_pin_record, decrypt_backup, encrypt_backup_v2, open_utf8, seal_utf8, verify_pin_record,
    OsVaultCipher, PinRecord,
};
use raven_db::{DbTable, RavenDb, SettingValue};
use raven_download::{migrate_private_to_shared, StorageLayout};
use raven_media_proxy::{LocalMediaProxyServer, StreamRegistration};
use raven_media_utils::{inspect_cbz, unscramble_image, validate_image_bytes, OutputImageFormat};
use raven_net::{HostPacer, RavenHttpPool};
use raven_plugin_host::{PluginError, RavenNetPluginTransport, WasmPluginHost};
use tokio::sync::broadcast;

pub use audio::{FfiAudioJob, FfiAudioOffer, FfiFileQueue, FfiFileWakeup, FfiLocalAudioTrack};
pub use browse::{FfiBrowseItemRef, FfiBrowsePage, FfiBrowseRequest, FfiBrowseSection};
pub use callbacks::{FfiDbInvalidationEvent, FfiDbInvalidationListener, FfiOsVaultPort};
use callbacks::FfiVaultCipherAdapter;
pub use directory::{FfiDirectoryEntry, FfiDirectoryPage, FfiDirectoryScope, FfiDirectoryTarget};
pub use discovery::*;
pub use documents::{FfiDocumentChild, FfiDocumentInfo, FfiDocumentPort};
pub use error::CoreFfiError;
pub use navigation::{FfiBrowseNavigation, FfiBrowseSite, FfiBrowserLogin, FfiSiteAuth};
pub use collections::*;
pub use library::{FfiLibraryDownload, FfiLocalBook, FfiOpenedWork, FfiSharePreview, FfiWorkRoute};
pub use playback::{FfiPlaybackRequest, FfiPlaybackSubtitle};
pub use sessions::{FfiAccountPort, FfiPageAccount};
pub use rollback::{FfiRollbackChange, FfiRollbackComparison, FfiRollbackInspection};
pub use reader::novel::FfiNovelOffer;
pub use reader::{FfiReaderChapter, FfiReaderContent, FfiReadingTarget};
pub use models::{
    FfiCbzInspectResult, FfiCoreHealth, FfiFavoriteRecord, FfiFeedPage, FfiGalleryDetail,
    FfiGalleryPageInfo, FfiGalleryPageRef, FfiHomeFeed, FfiHomeSection,
    FfiImageValidationResult, FfiLibrarySearchHit, FfiMediaCard, FfiMigrationSummary,
    FfiPluginSummary, FfiProxyStatus, FfiProxyStreamRegistration, FfiSubtitleTrack,
    FfiPrivacySettings, FfiVideoDetail, FfiVideoStream,
};

uniffi::setup_scaffolding!();

/// The returned handle holds the default engine's writer gate. Dropping
/// it releases the lease without touching either database.
#[derive(uniffi::Object)]
pub struct FfiV20Cutover {
    _lease: raven_db::V20Cutover,
}

#[uniffi::export]
pub fn begin_v20_cutover(source_path:String, destination_path:String) -> Result<Arc<FfiV20Cutover>, CoreFfiError> {
    let lease = RavenDb::begin_v20_cutover(source_path.as_ref(), destination_path.as_ref())?;
    Ok(Arc::new(FfiV20Cutover { _lease: lease }))
}

/// Prepare an independent database before creating an engine. Never replaces an existing target.
#[uniffi::export]
pub fn prepare_v20_copy(source_path: String, destination_path: String) -> Result<(), CoreFfiError> {
    RavenDb::prepare_v20_copy(source_path.as_ref(), destination_path.as_ref())?;
    Ok(())
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis().min(i64::MAX as u128) as i64)
        .unwrap_or(0)
}

fn db_table_name(table: DbTable) -> &'static str {
    match table {
        DbTable::WatchProgress => "watch_progress",
        DbTable::ReadingProgress => "reading_progress",
        DbTable::Favorites => "favorites",
        DbTable::FavoriteFolders => "favorite_folders",
        DbTable::FavoriteFolderItems => "favorite_folder_items",
        DbTable::Shelves => "shelves",
        DbTable::ShelfItems => "shelf_items",
        DbTable::SmartShelves => "smart_shelves",
        DbTable::PageBookmarks => "page_bookmarks",
        DbTable::TimeBookmarks => "time_bookmarks",
        DbTable::ImageFavorites => "image_favorites",
        DbTable::TagSubscriptions => "tag_subscriptions",
        DbTable::SavedSearches => "saved_searches",
        DbTable::SubscriptionTotals => "raven_v2_subscription_totals",
        DbTable::UpdateInbox => "update_inbox",
        DbTable::InboxDismissed => "inbox_dismissed",
        DbTable::BlockedTerms => "blocked_terms",
        DbTable::SearchHistory => "search_history",
        DbTable::DownloadItems => "download_items",
        DbTable::PlaybackPreferences => "playback_preferences",
        DbTable::ReaderPreferences => "reader_preferences",
        DbTable::BrowsePositions => "browse_positions",
        DbTable::TagTranslations => "tag_translations",
        DbTable::MediaTagCache => "media_tag_cache",
        DbTable::MediaLikes => "media_likes",
        DbTable::BackupRestoreJournal => "backup_restore_journal",
        DbTable::SeriesFollows => "series_follows",
        DbTable::LibrarySearchFts => "library_search_fts",
        DbTable::LocalMediaMetadata => "local_media_metadata",
        DbTable::SeriesSkipRules => "series_skip_rules",
        DbTable::MediaAuthorOverrides => "media_author_overrides",
        DbTable::MediaTagOverrides => "media_tag_overrides",
        DbTable::NovelPreferences => "novel_preferences",
        DbTable::NovelAnnotations => "novel_annotations",
        DbTable::ReadingSessions => "reading_sessions",
        DbTable::FeedEvents => "feed_events",
        DbTable::AppSettings => "app_settings",
        DbTable::Kv => "raven_v2_kv",
    }
}

fn parse_output_format(name: &str) -> Result<OutputImageFormat, CoreFfiError> {
    match name.trim().to_ascii_lowercase().as_str() {
        "png" => Ok(OutputImageFormat::Png),
        "jpg" | "jpeg" => Ok(OutputImageFormat::Jpeg),
        "webp" => Ok(OutputImageFormat::Webp),
        other => Err(CoreFfiError::InvalidInput {
            detail: format!("Unsupported output image format: {other}"),
        }),
    }
}

fn map_plugin_error(err: PluginError) -> CoreFfiError {
    CoreFfiError::Plugin {
        detail: format!("{:?}: {}", err.code, err.detail),
    }
}

fn parse_headers_json(raw: &str) -> Result<Vec<(String, String)>, CoreFfiError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed == "{}" {
        return Ok(Vec::new());
    }
    let map: HashMap<String, String> =
        serde_json::from_str(trimmed).map_err(|err| CoreFfiError::InvalidInput {
            detail: format!("Invalid headers JSON: {err}"),
        })?;
    Ok(map.into_iter().collect())
}

#[derive(uniffi::Object)]
pub struct RavenCoreEngine {
    db: Arc<RavenDb>,
    plugin_host: Arc<WasmPluginHost>,
    http_pool: Arc<RavenHttpPool>,
    host_pacer: Arc<HostPacer>,
    downloads: std::sync::OnceLock<raven_download::DownloadCoordinator>,
    documents: std::sync::OnceLock<Arc<dyn FfiDocumentPort>>,
    local_changes: Mutex<()>,
    vault: sessions::Vault,
    accounts: Arc<sessions::PageAccounts>,
    proxy: tokio::sync::Mutex<Option<Arc<LocalMediaProxyServer>>>,
    listeners: Arc<Mutex<HashMap<u64, Arc<dyn FfiDbInvalidationListener>>>>,
    next_listener_id: AtomicU64,
    stop_flag: Arc<AtomicBool>,
}

impl Drop for RavenCoreEngine {
    fn drop(&mut self) {
        self.stop_flag.store(true, Ordering::SeqCst);
        if let Ok(mut guard) = self.listeners.lock() {
            guard.clear();
        }
        if let Ok(mut proxy_guard) = self.proxy.try_lock() {
            if let Some(server) = proxy_guard.take() {
                server.shutdown();
            }
        }
    }
}

impl RavenCoreEngine {
    fn build(db_path: &str, vault: Option<Arc<dyn OsVaultCipher>>) -> Result<Arc<Self>, CoreFfiError> {
        let db = Arc::new(RavenDb::open(db_path)?);
        let http_pool = Arc::new(RavenHttpPool::new()?);
        let host_pacer = Arc::new(HostPacer::default());
        let cache_dir = Path::new(db_path)
            .parent()
            .filter(|p| !p.as_os_str().is_empty())
            .map(|p| p.join("wasm-cache"));
        let vault = Arc::new(RwLock::new(vault));
        let accounts = Arc::new(sessions::PageAccounts::new(db.clone(), vault.clone()));
        let transport = Arc::new(
            RavenNetPluginTransport::new(Arc::clone(&http_pool), Arc::clone(&host_pacer))
                .map_err(|detail| CoreFfiError::Internal { detail })?
                .with_page_sessions(accounts.clone()),
        );
        let plugin_host = Arc::new(WasmPluginHost::with_options(cache_dir, Some(transport), None)?);
        let listeners: Arc<Mutex<HashMap<u64, Arc<dyn FfiDbInvalidationListener>>>> =
            Arc::new(Mutex::new(HashMap::new()));
        let stop_flag = Arc::new(AtomicBool::new(false));

        let mut rx = db.subscribe();
        let thread_listeners = Arc::clone(&listeners);
        let thread_stop = Arc::clone(&stop_flag);
        std::thread::Builder::new()
            .name("raven-db-invalidation".to_owned())
            .spawn(move || loop {
                if thread_stop.load(Ordering::SeqCst) {
                    break;
                }
                let event = match rx.blocking_recv() {
                    Ok(ev) => FfiDbInvalidationEvent {
                        tables: ev
                            .tables
                            .into_iter()
                            .map(|t| db_table_name(t).to_owned())
                            .collect(),
                        timestamp_ms: ev.timestamp_ms,
                    },
                    Err(broadcast::error::RecvError::Lagged(_)) => FfiDbInvalidationEvent {
                        tables: Vec::new(),
                        timestamp_ms: now_epoch_ms(),
                    },
                    Err(broadcast::error::RecvError::Closed) => break,
                };
                if thread_stop.load(Ordering::SeqCst) {
                    break;
                }
                let snapshot: Vec<_> = match thread_listeners.lock() {
                    Ok(map) => map.values().cloned().collect(),
                    Err(_) => break,
                };
                for listener in snapshot {
                    listener.on_invalidated(event.clone());
                }
            })
            .map_err(|err| CoreFfiError::Internal {
                detail: format!("Failed to spawn DB invalidation dispatcher: {err}"),
            })?;

        Ok(Arc::new(Self {
            db,
            plugin_host,
            http_pool,
            host_pacer,
            downloads: std::sync::OnceLock::new(),
            documents: std::sync::OnceLock::new(),
            local_changes: Mutex::new(()),
            vault,
            accounts,
            proxy: tokio::sync::Mutex::new(None),
            listeners,
            next_listener_id: AtomicU64::new(1),
            stop_flag,
        }))
    }

    fn require_vault(&self) -> Result<Arc<dyn OsVaultCipher>, CoreFfiError> {
        let guard = self.vault.read().map_err(|_| CoreFfiError::Internal {
            detail: "Vault lock poisoned".to_owned(),
        })?;
        guard.clone().ok_or_else(|| CoreFfiError::Crypto {
            detail: "OS vault port is not configured".to_owned(),
        })
    }
}

#[uniffi::export]
impl RavenCoreEngine {
    #[uniffi::constructor]
    pub fn open(db_path: String) -> Result<Arc<Self>, CoreFfiError> {
        Self::build(&db_path, None)
    }

    #[uniffi::constructor]
    pub fn open_with_vault(
        db_path: String,
        vault: Box<dyn FfiOsVaultPort>,
    ) -> Result<Arc<Self>, CoreFfiError> {
        let adapter: Arc<dyn OsVaultCipher> = Arc::new(FfiVaultCipherAdapter::new(vault));
        Self::build(&db_path, Some(adapter))
    }

    pub fn health_check(&self) -> Result<FfiCoreHealth, CoreFfiError> {
        let status = self.db.status()?;
        let loaded_plugin_count = self.plugin_host.loaded_plugins().len() as u32;
        Ok(FfiCoreHealth {
            core_version: env!("CARGO_PKG_VERSION").to_owned(),
            sqlite_version: status.sqlite_version,
            db_user_version: status.user_version,
            loaded_plugin_count,
            target_arch: std::env::consts::ARCH.to_owned(),
        })
    }

    pub fn kv_put(&self, key: String, value: String) -> Result<(), CoreFfiError> {
        self.db.kv_put(&key, &value)?;
        Ok(())
    }

    pub fn kv_get(&self, key: String) -> Result<Option<String>, CoreFfiError> {
        Ok(self.db.kv_get(&key)?)
    }

    pub fn list_plugins(&self) -> Vec<FfiPluginSummary> {
        self.plugin_host
            .loaded_plugins()
            .into_iter()
            .map(FfiPluginSummary::from)
            .collect()
    }

    pub fn set_system_proxy(
        &self,
        proxy_url: Option<String>,
        bypass_hosts: Vec<String>,
    ) -> Result<(), CoreFfiError> {
        self.http_pool
            .set_system_proxy(proxy_url.as_deref(), bypass_hosts)?;
        Ok(())
    }

    // ---- Vault & Crypto ----

    pub fn set_vault_port(&self, vault: Box<dyn FfiOsVaultPort>) -> Result<(), CoreFfiError> {
        let adapter: Arc<dyn OsVaultCipher> = Arc::new(FfiVaultCipherAdapter::new(vault));
        let mut guard = self.vault.write().map_err(|_| CoreFfiError::Internal {
            detail: "Vault lock poisoned".to_owned(),
        })?;
        *guard = Some(adapter);
        Ok(())
    }

    pub fn has_vault_port(&self) -> bool {
        self.vault.read().map(|g| g.is_some()).unwrap_or(false)
    }

    pub fn vault_seal_utf8(&self, plaintext: String, aad: String) -> Result<String, CoreFfiError> {
        let cipher = self.require_vault()?;
        Ok(seal_utf8(cipher.as_ref(), &plaintext, &aad)?)
    }

    pub fn vault_open_utf8(&self, ciphertext: String, aad: String) -> Result<String, CoreFfiError> {
        let cipher = self.require_vault()?;
        Ok((*open_utf8(cipher.as_ref(), &ciphertext, &aad)?).clone())
    }

    pub fn encrypt_backup_v2(
        &self,
        payload_json: String,
        passphrase: String,
    ) -> Result<Vec<u8>, CoreFfiError> {
        Ok(encrypt_backup_v2(payload_json.as_bytes(), &passphrase)?)
    }

    pub fn decrypt_backup_any(
        &self,
        blob: Vec<u8>,
        passphrase: String,
    ) -> Result<String, CoreFfiError> {
        let (_fmt, plain) = decrypt_backup(&blob, &passphrase)?;
        String::from_utf8(plain.to_vec()).map_err(|err| CoreFfiError::Crypto {
            detail: format!("Backup plaintext is not valid UTF-8: {err}"),
        })
    }

    pub fn hash_pin_v2(&self, pin: String) -> Result<String, CoreFfiError> {
        let record = create_pin_record(&pin, now_epoch_ms())?;
        serde_json::to_string(&record).map_err(|err| CoreFfiError::Crypto {
            detail: format!("Failed to serialize PIN record: {err}"),
        })
    }

    pub fn verify_pin(&self, pin: String, stored_record_json: String) -> Result<bool, CoreFfiError> {
        let record: PinRecord =
            serde_json::from_str(&stored_record_json).map_err(|err| CoreFfiError::InvalidInput {
                detail: format!("Invalid PIN record JSON: {err}"),
            })?;
        Ok(verify_pin_record(&pin, &record)?.matched)
    }

    // ---- Settings, Incognito, Privacy, Favorites, FTS4, Invalidation ----

    pub fn setting_put_string(&self, key: String, value: String) -> Result<(), CoreFfiError> {
        self.db.setting_put(&key, &SettingValue::String(value))?;
        Ok(())
    }

    pub fn setting_get_string(&self, key: String) -> Result<Option<String>, CoreFfiError> {
        match self.db.setting_get(&key)? {
            Some(SettingValue::String(v)) => Ok(Some(v)),
            Some(other) => Err(CoreFfiError::Database {
                detail: format!("Setting '{key}' is not a string: {other:?}"),
            }),
            None => Ok(None),
        }
    }

    pub fn setting_put_bool(&self, key: String, value: bool) -> Result<(), CoreFfiError> {
        self.db.setting_put(&key, &SettingValue::Bool(value))?;
        Ok(())
    }

    pub fn setting_get_bool(&self, key: String) -> Result<Option<bool>, CoreFfiError> {
        match self.db.setting_get(&key)? {
            Some(SettingValue::Bool(v)) => Ok(Some(v)),
            Some(other) => Err(CoreFfiError::Database {
                detail: format!("Setting '{key}' is not a bool: {other:?}"),
            }),
            None => Ok(None),
        }
    }

    pub fn is_datastore_v1_migrated(&self) -> Result<bool, CoreFfiError> {
        Ok(self.db.is_datastore_v1_migrated()?)
    }

    pub fn mark_datastore_v1_migrated(&self) -> Result<(), CoreFfiError> {
        self.db.mark_datastore_v1_migrated()?;
        Ok(())
    }

    pub fn set_global_incognito(&self, enabled: bool) -> Result<(), CoreFfiError> {
        self.db.set_global_incognito(enabled)?;
        Ok(())
    }

    pub fn set_site_incognito(&self, site_id: String, enabled: bool) -> Result<(), CoreFfiError> {
        self.db.set_site_incognito(&site_id, enabled)?;
        Ok(())
    }

    pub fn is_incognito(&self, site_id: String) -> Result<bool, CoreFfiError> {
        Ok(self.db.is_incognito(&site_id)?)
    }

    pub fn set_hidden_sites(&self, site_ids: Vec<String>) -> Result<(), CoreFfiError> {
        self.db.set_hidden_sites(site_ids)?;
        Ok(())
    }

    pub fn set_hidden_shelves(&self, shelf_ids: Vec<String>) -> Result<(), CoreFfiError> {
        self.db.set_hidden_shelves(shelf_ids)?;
        Ok(())
    }

    pub fn privacy_settings(&self) -> Result<FfiPrivacySettings, CoreFfiError> {
        let settings = self.db.privacy_settings()?;
        Ok(FfiPrivacySettings {
            global_incognito: settings.global_incognito,
            site_incognito_ids: settings.site_incognito_ids.into_iter().collect(),
            hidden_site_ids: settings.hidden_site_ids.into_iter().collect(),
            hidden_shelf_ids: settings.hidden_shelf_ids.into_iter().collect(),
        })
    }

    pub fn set_site_hidden(&self, site_id: String, hidden: bool) -> Result<(), CoreFfiError> {
        self.db.set_site_hidden(&site_id, hidden)?;
        Ok(())
    }

    pub fn set_shelf_hidden(&self, shelf_id: String, hidden: bool) -> Result<(), CoreFfiError> {
        self.db.set_shelf_hidden(&shelf_id, hidden)?;
        Ok(())
    }

    pub fn list_favorites(&self) -> Result<Vec<FfiFavoriteRecord>, CoreFfiError> {
        let favorites = self.db.list_favorites(None, None)?;
        Ok(favorites.into_iter().map(FfiFavoriteRecord::from).collect())
    }

    pub fn upsert_favorite(&self, record: FfiFavoriteRecord) -> Result<(), CoreFfiError> {
        self.db.upsert_favorite(&record.into())?;
        Ok(())
    }

    pub fn delete_favorite(
        &self,
        site_id: String,
        kind: String,
        target_id: String,
    ) -> Result<(), CoreFfiError> {
        if site_id == "local" && kind == "COMIC" {
            return self.remove_local_book(&target_id);
        }
        self.db.delete_favorite(&site_id, &kind, &target_id)?;
        Ok(())
    }

    pub fn search_library(
        &self,
        query: String,
        limit: u32,
    ) -> Result<Vec<FfiLibrarySearchHit>, CoreFfiError> {
        let hits = self.db.search_library(&query, limit as usize)?;
        Ok(hits.into_iter().map(FfiLibrarySearchHit::from).collect())
    }

    pub fn subscribe_db_invalidation(
        &self,
        listener: Box<dyn FfiDbInvalidationListener>,
    ) -> Result<u64, CoreFfiError> {
        let id = self.next_listener_id.fetch_add(1, Ordering::Relaxed);
        let mut guard = self.listeners.lock().map_err(|_| CoreFfiError::Internal {
            detail: "Invalidation listener lock poisoned".to_owned(),
        })?;
        guard.insert(id, Arc::from(listener));
        Ok(id)
    }

    pub fn unsubscribe_db_invalidation(&self, subscription_id: u64) -> Result<(), CoreFfiError> {
        let mut guard = self.listeners.lock().map_err(|_| CoreFfiError::Internal {
            detail: "Invalidation listener lock poisoned".to_owned(),
        })?;
        guard.remove(&subscription_id);
        Ok(())
    }

    // ---- Media Utils ----

    pub fn validate_image_bytes(
        &self,
        bytes: Vec<u8>,
    ) -> Result<FfiImageValidationResult, CoreFfiError> {
        let fmt = validate_image_bytes(&bytes)?;
        Ok(FfiImageValidationResult {
            format: format!("{fmt:?}").to_ascii_lowercase(),
            mime_type: fmt.mime_type().to_owned(),
            default_extension: fmt.default_extension().to_owned(),
        })
    }

    pub fn unscramble_jm_image(
        &self,
        bytes: Vec<u8>,
        chapter_id: i64,
        filename_stem: String,
        output_format: String,
    ) -> Result<Vec<u8>, CoreFfiError> {
        let fmt = parse_output_format(&output_format)?;
        Ok(unscramble_image(&bytes, chapter_id, &filename_stem, fmt)?)
    }

    pub fn inspect_cbz_file(&self, path: String) -> Result<FfiCbzInspectResult, CoreFfiError> {
        Ok(FfiCbzInspectResult::from(inspect_cbz(Path::new(&path))?))
    }

    // ---- Storage Migration ----

    pub fn migrate_storage_private_to_shared(
        &self,
        private_root: String,
        shared_root: String,
    ) -> Result<FfiMigrationSummary, CoreFfiError> {
        let private = StorageLayout::private(private_root);
        let shared = StorageLayout::shared(shared_root);
        Ok(FfiMigrationSummary::from(migrate_private_to_shared(
            &private, &shared,
        )?))
    }
}

impl RavenCoreEngine {
    async fn video_detail(&self, site_id: String, url: String) -> Result<raven_plugin_host::VideoDetail, CoreFfiError> {
        self.require_browse_site(&site_id)?;
        let id = site_id.clone();
        let host = Arc::clone(&self.plugin_host);
        let detail = tokio::task::spawn_blocking(move || {
            host.call_load_video_detail(&id, &url)
        })
        .await
        .map_err(|e| CoreFfiError::Internal {
            detail: format!("Plugin load_video_detail task failed: {e}"),
        })??
        .map_err(map_plugin_error)?;
        self.require_browse_site(&site_id)?;
        Ok(detail)
    }
}

#[uniffi::export(async_runtime = "tokio")]
impl RavenCoreEngine {
    pub async fn load_wasm_plugin(
        &self,
        wasm_bytes: Vec<u8>,
        expected_id: String,
        expected_kind: String,
    ) -> Result<FfiPluginSummary, CoreFfiError> {
        let (summary, _) = self
            .plugin_host
            .load_component_for_async(wasm_bytes, expected_id, expected_kind)
            .await?;
        Ok(FfiPluginSummary::from(summary))
    }

    pub async fn ping_plugin(&self, site_id: String, input: String) -> Result<String, CoreFfiError> {
        let host = Arc::clone(&self.plugin_host);
        let reply = tokio::task::spawn_blocking(move || host.ping(&site_id, &input))
            .await
            .map_err(|e| CoreFfiError::Internal {
                detail: format!("Plugin ping task failed: {e}"),
            })??;
        Ok(reply)
    }

    pub async fn plugin_load_home(
        &self,
        site_id: String,
        language: String,
    ) -> Result<FfiHomeFeed, CoreFfiError> {
        Ok(self.load_home(&site_id, &language).await?.into())
    }

    pub async fn plugin_search(
        &self,
        site_id: String,
        query: String,
        sort: String,
        page: u32,
        language: String,
    ) -> Result<FfiFeedPage, CoreFfiError> {
        self.require_browse_site(&site_id)?;
        let request = FfiBrowseRequest {
            site_id,
            query,
            sort,
            page: page.max(1),
            language,
            ..Default::default()
        };
        Ok(self
            .load_feed(&request.site_id, request.feed_request()?)
            .await?
            .into())
    }

    pub async fn plugin_load_video_detail(
        &self,
        site_id: String,
        url: String,
    ) -> Result<FfiVideoDetail, CoreFfiError> {
        let detail = self.video_detail(site_id.clone(), url).await?;
        let audio_offer = self.audio_offer(&site_id, &detail);
        Ok(FfiVideoDetail { audio_offer, ..detail.into() })
    }

    pub async fn plugin_load_gallery_detail(
        &self,
        site_id: String,
        url: String,
    ) -> Result<FfiGalleryDetail, CoreFfiError> {
        self.require_browse_site(&site_id)?;
        let id = site_id.clone();
        let host = Arc::clone(&self.plugin_host);
        let detail = tokio::task::spawn_blocking(move || {
            host.call_load_gallery_detail(&id, &url)
        })
        .await
        .map_err(|e| CoreFfiError::Internal {
            detail: format!("Plugin load_gallery_detail task failed: {e}"),
        })??
        .map_err(map_plugin_error)?;
        self.require_browse_site(&site_id)?;
        Ok(FfiGalleryDetail::from(detail))
    }

    pub async fn plugin_load_gallery_page(
        &self,
        site_id: String,
        page_url: String,
        prefer_original: bool,
    ) -> Result<FfiGalleryPageInfo, CoreFfiError> {
        self.require_browse_site(&site_id)?;
        let id = site_id.clone();
        let host = Arc::clone(&self.plugin_host);
        let info = tokio::task::spawn_blocking(move || {
            host.call_load_gallery_page(&id, &page_url, prefer_original, false)
        })
        .await
        .map_err(|e| CoreFfiError::Internal {
            detail: format!("Plugin load_gallery_page task failed: {e}"),
        })??
        .map_err(map_plugin_error)?;
        self.require_browse_site(&site_id)?;
        Ok(FfiGalleryPageInfo::from(info))
    }

    pub async fn start_media_proxy(&self) -> Result<FfiProxyStatus, CoreFfiError> {
        let mut guard = self.proxy.lock().await;
        if let Some(existing) = guard.as_ref() {
            return Ok(FfiProxyStatus {
                running: true,
                port: existing.port(),
            });
        }
        let server = Arc::new(
            LocalMediaProxyServer::start_with_pool(self.http_pool.as_ref().clone()).await?,
        );
        let port = server.port();
        *guard = Some(server);
        Ok(FfiProxyStatus {
            running: true,
            port,
        })
    }

    pub async fn stop_media_proxy(&self) -> Result<(), CoreFfiError> {
        let mut guard = self.proxy.lock().await;
        if let Some(server) = guard.take() {
            server.shutdown();
        }
        Ok(())
    }

    pub async fn register_proxy_stream(
        &self,
        reg: FfiProxyStreamRegistration,
    ) -> Result<String, CoreFfiError> {
        let server = {
            let guard = self.proxy.lock().await;
            guard.clone().ok_or_else(|| CoreFfiError::Proxy {
                detail: "Media proxy server is not running".to_owned(),
            })?
        };
        let headers = parse_headers_json(&reg.headers_json)?;
        let mut stream_reg = StreamRegistration::new(reg.stream_id, reg.target_url);
        stream_reg.headers = headers;
        stream_reg.content_type = reg.content_type;
        stream_reg.incognito = reg.incognito;
        stream_reg.stream_cache_enabled = reg.stream_cache_enabled;
        stream_reg.seek_cache_enabled = reg.seek_cache_enabled;
        stream_reg.allow_upstream = reg.allow_upstream;
        if let Some(site) = reg.site_id {
            self.require_browse_site(&site)?;
            if self.db.is_incognito(&site)? {
                stream_reg.incognito = true;
                stream_reg.stream_cache_enabled = false;
                stream_reg.seek_cache_enabled = false;
            }
            if self.plugin_host.descriptor(&site)?.capabilities.media_unwrap {
                stream_reg.unwrapper = Some(Arc::new(raven_media_proxy::PngHeaderUnwrapper::new()));
            }
        }
        Ok(server.register_stream(stream_reg))
    }

    pub async fn unregister_proxy_stream(&self, stream_id: String) -> Result<(), CoreFfiError> {
        let guard = self.proxy.lock().await;
        if let Some(server) = guard.as_ref() {
            server.unregister_stream(&stream_id);
        }
        Ok(())
    }
}

#[cfg(test)]
mod proxy_tests;

#[cfg(test)]
mod tests {
    use super::*;
    use std::future::Future;
    use std::sync::mpsc;
    use std::task::{Context, Waker};

    #[test]
    fn lagging_listener_is_told_to_refresh_before_remaining_events() {
        struct SlowListener {
            entered: mpsc::Sender<()>,
            deliver: mpsc::SyncSender<Vec<String>>,
        }
        impl FfiDbInvalidationListener for SlowListener {
            fn on_invalidated(&self, event: FfiDbInvalidationEvent) {
                if self.entered.send(()).is_ok() {
                    let _ = self.deliver.send(event.tables);
                }
            }
        }
        let engine = RavenCoreEngine::open(":memory:".into()).unwrap();
        let (entered, ready) = mpsc::channel();
        let (deliver, events) = mpsc::sync_channel(0);
        let id = engine
            .subscribe_db_invalidation(Box::new(SlowListener { entered, deliver }))
            .unwrap();
        let timeout = std::time::Duration::from_secs(5);
        engine.db.kv_put("first", "1").unwrap();
        ready.recv_timeout(timeout).unwrap();
        // The dispatcher is in the first callback. Evict the only privacy notification.
        engine.db.set_site_hidden("hitomi", true).unwrap();
        for _ in 0..80 {
            engine.db.emit_invalidation(vec![DbTable::Kv]);
        }
        assert_eq!(events.recv_timeout(timeout).unwrap(), ["raven_v2_kv"]);
        assert!(events.recv_timeout(timeout).unwrap().is_empty());
        assert_eq!(events.recv_timeout(timeout).unwrap(), ["raven_v2_kv"]);
        engine.unsubscribe_db_invalidation(id).unwrap();
    }

    #[test]
    fn cancelled_plugin_load_never_publishes_the_component() {
        let root = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../../shared/core-bridge/build/generated/wasm-plugins/v2-plugins");
        let bytes = std::fs::read(root.join("hanime1.wasm")).expect("stage the WASM plugins first");
        let engine = RavenCoreEngine::open(":memory:".into()).unwrap();
        let runtime = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .max_blocking_threads(1)
            .build()
            .unwrap();
        runtime.block_on(async {
            // Hold the only blocking worker until the caller drops the pending UniFFI future.
            let (release, wait) = mpsc::channel();
            let gate = tokio::task::spawn_blocking(move || wait.recv());
            let load = || engine.load_wasm_plugin(bytes.clone(), "hanime1".into(), "VIDEO".into());
            let mut pending = Box::pin(load());
            assert!(pending
                .as_mut()
                .poll(&mut Context::from_waker(Waker::noop()))
                .is_pending());
            drop(pending);
            release.send(()).unwrap();
            gate.await.unwrap().unwrap();
            tokio::task::spawn_blocking(|| ()).await.unwrap();
            assert!(
                engine.list_plugins().is_empty(),
                "cancelled load changed the registry"
            );
            let loaded = load().await.unwrap();
            assert_eq!(loaded.id, "hanime1");
            assert_eq!(engine.list_plugins().len(), 1);
        });
    }
}
