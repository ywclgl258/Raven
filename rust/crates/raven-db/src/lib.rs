pub mod backup_merger;
pub mod events;
pub mod incognito;
pub mod privacy;
pub mod repositories;
pub mod schema;
pub mod settings;

use std::path::Path;
use std::sync::{Mutex, MutexGuard};
use std::time::{SystemTime, UNIX_EPOCH};

use raven_model::{CoreError, DbStatus};
use rusqlite::{params, Connection, OptionalExtension};
use tokio::sync::broadcast;

pub use backup_merger::{
    BackupMergePayload, BackupMergeReport, BackupRestoreJournalRow, BACKUP_SCHEMA_VERSION,
};
pub use events::{DbInvalidationEvent, DbTable};
pub use incognito::IncognitoPolicy;
pub use privacy::{PrivateLibraryAccess, RestoreScopeGuard};
pub use repositories::{
    sanitize_fts4_prefix_query, BlockedTermRow, DownloadItemRow, FavoriteFolderItemRow,
    FavoriteFolderRow, FavoriteRow, FeedEventRow, ImageFavoriteRow, LibrarySearchHit,
    MediaLikeRow, NovelAnnotationRow, PageBookmarkRow, PlaybackPreferencesRow,
    ReaderPreferencesRow, ReadingProgressRow, ReadingSessionRow, SavedSearchRow, SearchHistoryRow,
    SeriesFollowRow, ShelfItemRow, ShelfRow, SmartShelfRow, TagSubscriptionRow, TagTranslationRow,
    TimeBookmarkRow, UpdateInboxRow, WatchProgressRow, MAX_FEED_EVENTS, MAX_IMAGE_FAVORITES,
    MAX_READING_HISTORY_PER_SITE, MAX_SEARCH_HISTORY_PER_SITE, MAX_WATCH_HISTORY_PER_SITE,
};
pub use schema::{
    DEFAULT_WATCH_LATER_NAME, SCHEMA_VERSION_V20, SCHEMA_VERSION_V21, WATCH_LATER_ID,
};
pub use settings::{SettingValue, KEY_MIGRATED_FROM_DATASTORE_V1};

const INVALIDATION_CHANNEL_CAPACITY: usize = 64;

pub(crate) fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis().min(i64::MAX as u128) as i64)
        .unwrap_or(0)
}

pub struct RavenDb {
    conn: Mutex<Connection>,
    incognito: Mutex<IncognitoPolicy>,
    privacy: Mutex<PrivateLibraryAccess>,
    invalidation_tx: broadcast::Sender<DbInvalidationEvent>,
}

impl RavenDb {
    /// Opens a SQLite database file (or `:memory:`) and runs the schema version state machine:
    /// - `user_version == 0`: creates all 35 v20 tables, 47 indices, 42 FTS4 triggers, seeds
    ///   `watch-later`, creates additive v21 tables, sets `user_version = 21`.
    /// - `user_version == 20`: single-transaction additive upgrade to v21 without altering
    ///   existing v20 tables/data.
    /// - `user_version == 21`: idempotently ensures additive v21 tables exist.
    /// - `0 < user_version < 20` or `user_version > 21`: returns an explicit error.
    pub fn open(path: &str) -> Result<Self, CoreError> {
        let is_memory = path == ":memory:";
        let mut conn = if is_memory {
            Connection::open_in_memory()
        } else {
            if let Some(parent) = Path::new(path).parent() {
                if !parent.as_os_str().is_empty() {
                    std::fs::create_dir_all(parent).map_err(|e| {
                        CoreError::Database(format!("Failed to create DB directory: {e}"))
                    })?;
                }
            }
            Connection::open(path)
        }
        .map_err(|e| CoreError::Database(format!("Failed to open SQLite DB: {e}")))?;

        conn.execute_batch("PRAGMA foreign_keys = ON;")
            .map_err(|e| CoreError::Database(format!("Failed to enable foreign_keys: {e}")))?;

        if !is_memory {
            // WAL improves concurrent read/write behavior; ignore errors only if unsupported on FS.
            let _ = conn.execute_batch("PRAGMA journal_mode = WAL;");
        }

        schema::migrate_schema(&mut conn, now_epoch_ms())?;

        let (invalidation_tx, _) = broadcast::channel(INVALIDATION_CHANNEL_CAPACITY);

        Ok(Self {
            conn: Mutex::new(conn),
            incognito: Mutex::new(IncognitoPolicy::new()),
            privacy: Mutex::new(PrivateLibraryAccess::new()),
            invalidation_tx,
        })
    }

    pub fn status(&self) -> Result<DbStatus, CoreError> {
        let conn = self.lock_conn()?;
        let sqlite_version: String = conn
            .query_row("SELECT sqlite_version()", [], |row| row.get(0))
            .map_err(|e| CoreError::Database(format!("Failed to query sqlite_version: {e}")))?;
        let user_version: i32 = conn
            .query_row("PRAGMA user_version", [], |row| row.get(0))
            .map_err(|e| CoreError::Database(format!("Failed to query user_version: {e}")))?;
        Ok(DbStatus {
            sqlite_version,
            user_version,
        })
    }

    pub fn kv_put(&self, key: &str, value: &str) -> Result<(), CoreError> {
        {
            let conn = self.lock_conn()?;
            conn.execute(
                "INSERT INTO raven_v2_kv (key, value) VALUES (?1, ?2)
                 ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                params![key, value],
            )
            .map_err(|e| CoreError::Database(format!("Failed to write kv entry: {e}")))?;
        }
        self.emit_invalidation(vec![DbTable::Kv]);
        Ok(())
    }

    pub fn kv_get(&self, key: &str) -> Result<Option<String>, CoreError> {
        let conn = self.lock_conn()?;
        let value = conn
            .query_row(
                "SELECT value FROM raven_v2_kv WHERE key = ?1",
                params![key],
                |row| row.get(0),
            )
            .optional()
            .map_err(|e| CoreError::Database(format!("Failed to read kv entry: {e}")))?;
        Ok(value)
    }

    // ---- Invalidation broadcasts ----

    pub fn subscribe(&self) -> broadcast::Receiver<DbInvalidationEvent> {
        self.invalidation_tx.subscribe()
    }

    pub fn emit_invalidation(&self, tables: Vec<DbTable>) {
        if tables.is_empty() {
            return;
        }
        let _ = self.invalidation_tx.send(DbInvalidationEvent {
            tables,
            timestamp_ms: now_epoch_ms(),
        });
    }

    // ---- Incognito policy ----

    pub fn set_global_incognito(&self, enabled: bool) -> Result<(), CoreError> {
        let mut policy = self.lock_incognito()?;
        policy.set_global(enabled);
        Ok(())
    }

    pub fn set_site_incognito(&self, site_id: &str, enabled: bool) -> Result<(), CoreError> {
        let mut policy = self.lock_incognito()?;
        policy.set_site(site_id, enabled);
        Ok(())
    }

    pub fn is_incognito(&self, site_id: &str) -> Result<bool, CoreError> {
        let policy = self.lock_incognito()?;
        Ok(policy.is_incognito(site_id))
    }

    pub fn should_block_write(
        &self,
        site_id: &str,
        bypass_incognito: bool,
    ) -> Result<bool, CoreError> {
        let policy = self.lock_incognito()?;
        Ok(policy.should_block_write(site_id, bypass_incognito))
    }

    // ---- Private library visibility ----

    pub fn set_hidden_sites(
        &self,
        sites: impl IntoIterator<Item = String>,
    ) -> Result<(), CoreError> {
        let mut privacy = self.lock_privacy()?;
        privacy.set_hidden_sites(sites);
        Ok(())
    }

    pub fn set_hidden_shelves(
        &self,
        shelves: impl IntoIterator<Item = String>,
    ) -> Result<(), CoreError> {
        let mut privacy = self.lock_privacy()?;
        privacy.set_hidden_shelves(shelves);
        Ok(())
    }

    pub fn is_restoring(&self) -> Result<bool, CoreError> {
        let privacy = self.lock_privacy()?;
        Ok(privacy.is_restoring())
    }

    pub fn enter_restore_scope(&self) -> RestoreScopeGuard<'_> {
        RestoreScopeGuard::enter(&self.privacy)
    }

    pub(crate) fn lock_conn(&self) -> Result<MutexGuard<'_, Connection>, CoreError> {
        self.conn
            .lock()
            .map_err(|_| CoreError::Internal("DB mutex poisoned".to_string()))
    }

    pub(crate) fn lock_incognito(&self) -> Result<MutexGuard<'_, IncognitoPolicy>, CoreError> {
        self.incognito
            .lock()
            .map_err(|_| CoreError::Internal("Incognito policy mutex poisoned".to_string()))
    }

    pub(crate) fn lock_privacy(&self) -> Result<MutexGuard<'_, PrivateLibraryAccess>, CoreError> {
        self.privacy
            .lock()
            .map_err(|_| CoreError::Internal("Privacy policy mutex poisoned".to_string()))
    }

    #[cfg(test)]
    fn with_conn<T>(&self, f: impl FnOnce(&Connection) -> rusqlite::Result<T>) -> T {
        let conn = self.conn.lock().expect("lock poisoned");
        f(&conn).expect("test sql failed")
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::{BTreeMap, HashSet};

    fn unique_temp_db(label: &str) -> std::path::PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .expect("time")
            .as_nanos();
        std::env::temp_dir().join(format!("raven_db_{label}_{nanos}.db"))
    }

    fn cleanup_db(path: &Path) {
        let _ = std::fs::remove_file(path);
        let _ = std::fs::remove_file(path.with_extension("db-wal"));
        let _ = std::fs::remove_file(path.with_extension("db-shm"));
    }

    #[test]
    fn kv_roundtrip_and_reopen_persist() {
        let path = unique_temp_db("kv");
        let path_str = path.to_string_lossy().to_string();
        {
            let db = RavenDb::open(&path_str).expect("open db");
            assert_eq!(db.kv_get("missing").expect("get"), None);
            db.kv_put("phase", "wp1.2").expect("put");
            assert_eq!(db.kv_get("phase").expect("get").as_deref(), Some("wp1.2"));
            db.kv_put("phase", "wp1.2-updated").expect("update");
        }
        {
            let db = RavenDb::open(&path_str).expect("reopen db");
            assert_eq!(
                db.kv_get("phase").expect("get").as_deref(),
                Some("wp1.2-updated")
            );
            let status = db.status().expect("status");
            assert!(!status.sqlite_version.is_empty());
            assert_eq!(status.user_version, SCHEMA_VERSION_V21);
        }
        cleanup_db(&path);
    }

    #[test]
    fn creates_all_35_v20_tables_47_indices_and_42_fts_triggers() {
        let db = RavenDb::open(":memory:").expect("open mem db");
        assert_eq!(schema::V20_TABLE_DDLS.len(), 35);
        assert_eq!(schema::V20_INDEX_DDLS.len(), 47);
        assert_eq!(schema::fts_source_table_names().len(), 14);

        db.with_conn(|conn| {
            let mut stmt = conn.prepare(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'",
            )?;
            let tables: HashSet<String> = stmt
                .query_map([], |row| row.get(0))?
                .collect::<rusqlite::Result<_>>()?;
            for (expected, _) in schema::V20_TABLE_DDLS {
                assert!(tables.contains(*expected), "missing v20 table: {expected}");
            }
            assert!(tables.contains("app_settings"));
            assert!(tables.contains("raven_v2_kv"));

            let mut idx_stmt = conn.prepare(
                "SELECT name FROM sqlite_master WHERE type = 'index' AND name LIKE 'index_%'",
            )?;
            let indices: HashSet<String> = idx_stmt
                .query_map([], |row| row.get(0))?
                .collect::<rusqlite::Result<_>>()?;
            for (expected, _) in schema::V20_INDEX_DDLS {
                assert!(indices.contains(*expected), "missing v20 index: {expected}");
            }

            let trigger_count: i64 = conn.query_row(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'library_search_sync_%'",
                [],
                |row| row.get(0),
            )?;
            assert_eq!(trigger_count, 42);
            Ok(())
        });
    }

    #[test]
    fn upgrades_v20_to_v21_additively_without_data_loss() {
        let path = unique_temp_db("upgrade_v20");
        let path_str = path.to_string_lossy().to_string();
        {
            let legacy = Connection::open(&path).expect("open legacy");
            legacy
                .execute_batch(
                    "CREATE TABLE `watch_progress` (
                        `site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `url` TEXT NOT NULL,
                        `title` TEXT NOT NULL, `cover_url` TEXT NOT NULL, `position_ms` INTEGER NOT NULL,
                        `duration_ms` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL,
                        `completed` INTEGER NOT NULL, `quality` TEXT,
                        PRIMARY KEY(`site_id`, `media_id`)
                    );
                    INSERT INTO watch_progress VALUES
                        ('hanime1', '12345', 'https://example.com/12345', 'Legacy Clip', '', 5000, 60000, 1000, 0, NULL);
                    PRAGMA user_version = 20;",
                )
                .expect("seed legacy v20");
        }
        {
            let db = RavenDb::open(&path_str).expect("reopen and upgrade");
            let status = db.status().expect("status");
            assert_eq!(status.user_version, SCHEMA_VERSION_V21);

            let items = db.list_watch_progress(Some("hanime1"), 10).expect("list");
            assert_eq!(items.len(), 1);
            assert_eq!(items[0].media_id, "12345");
            assert_eq!(items[0].title, "Legacy Clip");

            // FTS4 index should have been rebuilt from existing v20 rows during upgrade.
            let hits = db.search_library("Legacy", 10).expect("fts search");
            assert_eq!(hits.len(), 1);
            assert_eq!(hits[0].source, "watch_progress");
            assert_eq!(hits[0].media_id, "12345");
        }
        cleanup_db(&path);
    }

    #[test]
    fn refuses_unsupported_older_and_newer_schema_versions() {
        let old_path = unique_temp_db("too_old");
        {
            let conn = Connection::open(&old_path).expect("open old");
            conn.execute_batch("PRAGMA user_version = 19;").expect("set 19");
        }
        assert!(RavenDb::open(&old_path.to_string_lossy()).is_err());
        cleanup_db(&old_path);

        let new_path = unique_temp_db("too_new");
        {
            let conn = Connection::open(&new_path).expect("open new");
            conn.execute_batch("PRAGMA user_version = 22;").expect("set 22");
        }
        assert!(RavenDb::open(&new_path.to_string_lossy()).is_err());
        cleanup_db(&new_path);
    }

    #[test]
    fn watch_later_is_seeded_and_protected() {
        let db = RavenDb::open(":memory:").expect("open");
        let shelves = db.list_shelves().expect("list shelves");
        let wl = shelves
            .iter()
            .find(|s| s.id == WATCH_LATER_ID)
            .expect("watch-later seeded");
        assert!(wl.is_system);
        assert_eq!(wl.name, DEFAULT_WATCH_LATER_NAME);

        assert!(db.rename_shelf(WATCH_LATER_ID, "Renamed", 100).is_err());
        assert!(db.delete_shelf(WATCH_LATER_ID).is_err());

        // Custom system shelf is also protected.
        db.create_shelf(&ShelfRow {
            id: "sys-custom".to_string(),
            name: "System".to_string(),
            note: String::new(),
            is_pinned: false,
            is_system: true,
            cover_composite_key: None,
            created_at: 1,
            modified_at: 1,
            is_hidden: false,
        })
        .expect("create sys shelf");
        assert!(db.rename_shelf("sys-custom", "New", 2).is_err());
        assert!(db.delete_shelf("sys-custom").is_err());
    }

    #[test]
    fn fts4_triggers_sync_and_handle_cjk_and_special_chars() {
        let db = RavenDb::open(":memory:").expect("open");
        db.upsert_favorite(&FavoriteRow {
            site_id: "ehentai".to_string(),
            kind: "COMIC".to_string(),
            target_id: "g-1".to_string(),
            title: "渡鸦星空幻想曲 \"Special\" - Edition".to_string(),
            url: "https://example.com/g/1".to_string(),
            cover_url: String::new(),
            added_at: 100,
            extra: "{}".to_string(),
        })
        .expect("insert fav");

        // CJK infix match
        let cjk_hits = db.search_library("星空", 10).expect("cjk search");
        assert_eq!(cjk_hits.len(), 1);
        assert_eq!(cjk_hits[0].target_id, "g-1");

        // Special characters / FTS operators must not error
        let _ = db
            .search_library("\"Special\" AND NOT OR - Edition:()", 10)
            .expect("operator-like special query must not error");
        let special_hits = db
            .search_library("\"Special\" - Edition:()", 10)
            .expect("special punctuation search");
        assert_eq!(special_hits.len(), 1);
        assert_eq!(special_hits[0].target_id, "g-1");
        assert!(db.search_library(":::\"***---", 10).expect("punct only").is_empty());

        // Update syncs trigger
        db.upsert_favorite(&FavoriteRow {
            site_id: "ehentai".to_string(),
            kind: "COMIC".to_string(),
            target_id: "g-1".to_string(),
            title: "Updated Raven Title".to_string(),
            url: "https://example.com/g/1".to_string(),
            cover_url: String::new(),
            added_at: 200,
            extra: "{}".to_string(),
        })
        .expect("update fav");
        assert!(db.search_library("星空", 10).expect("old removed").is_empty());
        assert_eq!(db.search_library("Updated", 10).expect("new found").len(), 1);

        // Delete syncs trigger
        db.delete_favorite("ehentai", "COMIC", "g-1").expect("delete fav");
        assert!(db.search_library("Updated", 10).expect("deleted").is_empty());
    }

    #[test]
    fn incognito_blocks_writes_unless_bypassed() {
        let db = RavenDb::open(":memory:").expect("open");
        let watch = WatchProgressRow {
            site_id: "hanime1".to_string(),
            media_id: "w1".to_string(),
            url: "https://example.com/w1".to_string(),
            title: "Clip".to_string(),
            cover_url: String::new(),
            position_ms: 5_000,
            duration_ms: 60_000,
            updated_at: 100,
            completed: false,
            quality: None,
        };

        db.set_site_incognito("hanime1", true).expect("set site incognito");
        assert!(!db.upsert_watch_progress(&watch, false).expect("blocked"));
        assert!(db.list_watch_progress(Some("hanime1"), 10).expect("list").is_empty());
        assert!(db.upsert_watch_progress(&watch, true).expect("bypass"));
        assert_eq!(db.list_watch_progress(Some("hanime1"), 10).expect("list").len(), 1);

        db.set_site_incognito("hanime1", false).expect("clear site");
        db.set_global_incognito(true).expect("global on");
        let search = SearchHistoryRow {
            site_id: "other".to_string(),
            query: "secret".to_string(),
            scope: "ALL".to_string(),
            searched_at: 200,
        };
        assert!(!db.record_search_history(&search, false).expect("blocked search"));
        assert!(db.record_search_history(&search, true).expect("bypass search"));
        assert_eq!(db.list_search_history(Some("other"), 10).expect("list").len(), 1);
    }

    #[test]
    fn privacy_filters_hidden_and_restore_guard_recovers_on_drop_and_panic() {
        let db = RavenDb::open(":memory:").expect("open");
        db.upsert_favorite(&FavoriteRow {
            site_id: "secret_site".to_string(),
            kind: "VIDEO".to_string(),
            target_id: "s1".to_string(),
            title: "Hidden Gem".to_string(),
            url: "https://example.com/s1".to_string(),
            cover_url: String::new(),
            added_at: 10,
            extra: "{}".to_string(),
        })
        .expect("insert secret fav");
        db.create_shelf(&ShelfRow {
            id: "priv-shelf".to_string(),
            name: "Private Shelf".to_string(),
            note: String::new(),
            is_pinned: false,
            is_system: false,
            cover_composite_key: None,
            created_at: 10,
            modified_at: 10,
            is_hidden: false,
        })
        .expect("create shelf");

        db.set_hidden_sites(vec!["secret_site".to_string()])
            .expect("hide site");
        db.set_hidden_shelves(vec!["priv-shelf".to_string()])
            .expect("hide shelf");

        assert!(db.list_favorites(None, None).expect("filtered favs").is_empty());
        assert!(db.search_library("Hidden", 10).expect("filtered fts").is_empty());
        assert!(!db
            .list_shelves()
            .expect("filtered shelves")
            .iter()
            .any(|s| s.id == "priv-shelf"));

        {
            let _guard = db.enter_restore_scope();
            assert!(db.is_restoring().expect("restoring"));
            assert_eq!(db.list_favorites(None, None).expect("all favs").len(), 1);
            assert!(db
                .list_shelves()
                .expect("all shelves")
                .iter()
                .any(|s| s.id == "priv-shelf"));
        }
        assert!(!db.is_restoring().expect("restored"));
        assert!(db.list_favorites(None, None).expect("re-filtered").is_empty());

        let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            let _guard = db.enter_restore_scope();
            assert!(db.is_restoring().expect("restoring before panic"));
            panic!("simulated restore panic");
        }));
        assert!(result.is_err());
        assert!(!db.is_restoring().expect("restored after panic"));
    }

    #[test]
    fn settings_typed_roundtrip_and_migration_flag() {
        let db = RavenDb::open(":memory:").expect("open");
        assert!(!db.is_datastore_v1_migrated().expect("flag initially false"));

        db.setting_put("flag", &SettingValue::Bool(true)).expect("bool");
        db.setting_put("count", &SettingValue::I64(-42)).expect("i64");
        db.setting_put("speed", &SettingValue::F64(1.25)).expect("f64");
        db.setting_put("theme", &SettingValue::String("harmony".to_string()))
            .expect("string");
        db.setting_put(
            "sites",
            &SettingValue::StringSet(vec!["hanime1".to_string(), "ehentai".to_string()]),
        )
        .expect("string_set");

        assert_eq!(db.setting_get("flag").expect("get"), Some(SettingValue::Bool(true)));
        assert_eq!(db.setting_get("count").expect("get"), Some(SettingValue::I64(-42)));
        assert_eq!(db.setting_get("speed").expect("get"), Some(SettingValue::F64(1.25)));
        assert_eq!(
            db.setting_get("theme").expect("get"),
            Some(SettingValue::String("harmony".to_string()))
        );
        assert_eq!(
            db.setting_get("sites").expect("get"),
            Some(SettingValue::StringSet(vec![
                "hanime1".to_string(),
                "ehentai".to_string(),
            ]))
        );

        assert!(db.setting_delete("theme").expect("delete"));
        assert_eq!(db.setting_get("theme").expect("get deleted"), None);

        db.mark_datastore_v1_migrated().expect("mark migrated");
        assert!(db.is_datastore_v1_migrated().expect("flag true"));
    }

    #[test]
    fn invalidation_broadcast_receives_commit_events() {
        let db = RavenDb::open(":memory:").expect("open");
        let mut rx = db.subscribe();
        db.kv_put("k", "v").expect("kv put");
        let evt = rx.try_recv().expect("received event");
        assert_eq!(evt.tables, vec![DbTable::Kv]);
        assert!(evt.timestamp_ms >= 0);

        db.setting_put("s", &SettingValue::Bool(true)).expect("setting put");
        let evt2 = rx.try_recv().expect("received setting event");
        assert_eq!(evt2.tables, vec![DbTable::AppSettings]);
    }

    #[test]
    fn cap_pruning_enforces_500_history_30_search_and_feed_limit() {
        let db = RavenDb::open(":memory:").expect("open");
        for i in 0..505 {
            db.upsert_watch_progress(
                &WatchProgressRow {
                    site_id: "hanime1".to_string(),
                    media_id: format!("m-{i}"),
                    url: String::new(),
                    title: format!("Title {i}"),
                    cover_url: String::new(),
                    position_ms: 1000,
                    duration_ms: 60_000,
                    updated_at: i,
                    completed: false,
                    quality: None,
                },
                false,
            )
            .expect("upsert watch");
        }
        let watch = db.list_watch_progress(Some("hanime1"), 600).expect("list watch");
        assert_eq!(watch.len(), MAX_WATCH_HISTORY_PER_SITE);
        assert_eq!(watch[0].media_id, "m-504");

        for i in 0..35 {
            db.record_search_history(
                &SearchHistoryRow {
                    site_id: "hanime1".to_string(),
                    query: format!("q-{i}"),
                    scope: "ALL".to_string(),
                    searched_at: i,
                },
                false,
            )
            .expect("record search");
        }
        let searches = db.list_search_history(Some("hanime1"), 50).expect("list search");
        assert_eq!(searches.len(), MAX_SEARCH_HISTORY_PER_SITE);
        assert_eq!(searches[0].query, "q-34");

        // Verify feed event pruning helper (use small keep & default constant value check).
        assert_eq!(MAX_FEED_EVENTS, 20_000);
        for i in 0..50 {
            db.record_feed_event("hanime1", &format!("f-{i}"), "IMPRESSION", i, false)
                .expect("feed event");
        }
        let pruned = db.prune_feed_events(20).expect("prune feed");
        assert_eq!(pruned, 30);
        let remaining = db.list_feed_events(100).expect("list feed");
        assert_eq!(remaining.len(), 20);
        assert_eq!(remaining[0].media_id, "f-49");
    }

    #[test]
    fn backup_merger_merges_conflicts_atomically_and_rebuilds_fts() {
        let db = RavenDb::open(":memory:").expect("open");
        let mut rx = db.subscribe();

        // Local state: older watch progress + favorite folder + incognito enabled + hidden site
        db.upsert_watch_progress(
            &WatchProgressRow {
                site_id: "hanime1".to_string(),
                media_id: "shared".to_string(),
                url: "https://example.com/shared".to_string(),
                title: "Old Title".to_string(),
                cover_url: String::new(),
                position_ms: 10_000,
                duration_ms: 100_000,
                updated_at: 100,
                completed: false,
                quality: None,
            },
            false,
        )
        .expect("local watch");
        db.upsert_favorite(&FavoriteRow {
            site_id: "hanime1".to_string(),
            kind: "VIDEO".to_string(),
            target_id: "fav1".to_string(),
            title: "Local Fav".to_string(),
            url: "https://example.com/fav1".to_string(),
            cover_url: String::new(),
            added_at: 50,
            extra: "{}".to_string(),
        })
        .expect("local fav");
        db.upsert_favorite_folder(&FavoriteFolderRow {
            id: "folder-1".to_string(),
            name: "Keep Folder".to_string(),
            position: 0,
            created_at: 1,
            updated_at: 1,
        })
        .expect("folder");
        db.add_favorite_folder_item(&FavoriteFolderItemRow {
            folder_id: "folder-1".to_string(),
            site_id: "hanime1".to_string(),
            kind: "VIDEO".to_string(),
            target_id: "fav1".to_string(),
            added_at: 1,
        })
        .expect("folder item");

        db.set_global_incognito(true).expect("enable incognito");
        db.set_hidden_sites(vec!["hanime1".to_string()])
            .expect("hide hanime1");

        let mut settings = BTreeMap::new();
        settings.insert("translate_tags".to_string(), "true".to_string());
        let payload = BackupMergePayload {
            schema_version: BACKUP_SCHEMA_VERSION,
            exported_at: 500,
            app_version: "2.0.0".to_string(),
            watch_progress: vec![WatchProgressRow {
                site_id: "hanime1".to_string(),
                media_id: "shared".to_string(),
                url: "https://example.com/shared".to_string(),
                title: "Merged Newer Title".to_string(),
                cover_url: String::new(),
                position_ms: 90_000, // within 20s grace -> completed = true
                duration_ms: 100_000,
                updated_at: 500,
                completed: false,
                quality: None,
            }],
            favorites: vec![FavoriteRow {
                site_id: "hanime1".to_string(),
                kind: "VIDEO".to_string(),
                target_id: "fav1".to_string(),
                title: "Updated Fav".to_string(),
                url: "https://example.com/fav1".to_string(),
                cover_url: String::new(),
                added_at: 200,
                extra: "{}".to_string(),
            }],
            settings,
            ..Default::default()
        };

        let report = db.merge_backup_payload(&payload).expect("merge backup");
        assert!(report.fts_rebuilt);
        assert_eq!(report.watch_progress_count, 1);
        assert_eq!(report.favorites_count, 1);
        assert_eq!(report.shelves_count, 1); // watch-later preserved
        assert!(!db.is_restoring().expect("restore guard dropped"));

        let journal = db
            .read_backup_restore_journal()
            .expect("read journal")
            .expect("journal exists");
        assert_eq!(journal.restore_id, report.restore_id);
        assert!(journal.settings_json.contains("translate_tags"));

        // Verify inside restore scope (bypassing hidden site)
        {
            let _g = db.enter_restore_scope();
            let wp = db.list_watch_progress(Some("hanime1"), 10).expect("wp");
            assert_eq!(wp[0].title, "Merged Newer Title");
            assert!(wp[0].completed);
            let hits = db.search_library("Merged", 10).expect("fts rebuilt");
            assert_eq!(hits.len(), 1);
        }

        // Verify `favorite_folder_items` survived favorites merge (no FK CASCADE wipeout!)
        db.with_conn(|conn| {
            let count: i64 =
                conn.query_row("SELECT COUNT(*) FROM favorite_folder_items", [], |r| r.get(0))?;
            assert_eq!(count, 1);
            Ok(())
        });

        // Drain earlier events and confirm merge broadcast was emitted
        let mut saw_journal = false;
        while let Ok(evt) = rx.try_recv() {
            if evt.tables.contains(&DbTable::BackupRestoreJournal) {
                saw_journal = true;
            }
        }
        assert!(saw_journal);
    }
}
