use std::collections::{BTreeMap, HashMap, HashSet};

use raven_model::CoreError;
use rusqlite::{params, Connection};
use serde::{Deserialize, Serialize};

use crate::events::DbTable;
use crate::repositories::{
    collect_rows, read_image_favorite_row, read_page_bookmark_row, read_reading_progress_row,
    read_search_history_row, read_series_follow_row, read_shelf_item_row, read_shelf_row,
    read_tag_subscription_row, read_time_bookmark_row, read_watch_progress_row,
    resolve_reading_progress, resolve_watch_progress, BlockedTermRow, FavoriteRow,
    ImageFavoriteRow, NovelAnnotationRow, PageBookmarkRow, PlaybackPreferencesRow,
    ReaderPreferencesRow, ReadingProgressRow, ReadingSessionRow, SavedSearchRow, SearchHistoryRow,
    SeriesFollowRow, ShelfItemRow, ShelfRow, SmartShelfRow, TagSubscriptionRow, TagTranslationRow,
    TimeBookmarkRow, UpdateInboxRow, WatchProgressRow, MAX_IMAGE_FAVORITES,
    MAX_READING_HISTORY_PER_SITE, MAX_SEARCH_HISTORY_PER_SITE, MAX_WATCH_HISTORY_PER_SITE,
};
use crate::schema::{self, DEFAULT_WATCH_LATER_NAME, WATCH_LATER_ID};
use crate::{now_epoch_ms, RavenDb};

pub const BACKUP_SCHEMA_VERSION: i32 = 1;
pub const MAX_SHELVES: usize = 1_000;
pub const MAX_ITEMS_PER_SHELF: usize = 50_000;
pub const MAX_SMART_SHELVES: usize = 1_000;
pub const MAX_PAGE_BOOKMARKS: usize = 50_000;
pub const MAX_TIME_BOOKMARKS: usize = 5_000;
pub const MAX_SAVED_SEARCHES: usize = 1_000;
pub const MAX_INBOX_ITEMS: usize = 10_000;
pub const MAX_CUSTOM_TAG_TRANSLATIONS: usize = 50_000;
pub const MAX_NOVEL_ANNOTATIONS: usize = 50_000;
pub const MAX_READING_SESSIONS: usize = 200_000;
pub const MAX_FAVORITES_PER_SITE: usize = 50_000;
pub const MAX_SUBSCRIPTIONS_PER_SITE: usize = 5_000;
pub const MAX_BLOCKED_PER_SITE: usize = 10_000;

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct BackupMergePayload {
    pub schema_version: i32,
    pub exported_at: i64,
    pub app_version: String,
    pub watch_progress: Vec<WatchProgressRow>,
    pub reading_progress: Vec<ReadingProgressRow>,
    pub favorites: Vec<FavoriteRow>,
    pub shelves: Vec<ShelfRow>,
    pub shelf_items: Vec<ShelfItemRow>,
    pub smart_shelves: Vec<SmartShelfRow>,
    pub page_bookmarks: Vec<PageBookmarkRow>,
    pub time_bookmarks: Vec<TimeBookmarkRow>,
    pub image_favorites: Vec<ImageFavoriteRow>,
    pub tag_subscriptions: Vec<TagSubscriptionRow>,
    pub series_follows: Vec<SeriesFollowRow>,
    pub saved_searches: Vec<SavedSearchRow>,
    pub update_inbox: Vec<UpdateInboxRow>,
    pub blocked_terms: Vec<BlockedTermRow>,
    pub search_history: Vec<SearchHistoryRow>,
    pub playback_preferences: Vec<PlaybackPreferencesRow>,
    pub reader_preferences: Vec<ReaderPreferencesRow>,
    pub custom_tag_translations: Vec<TagTranslationRow>,
    pub novel_annotations: Vec<NovelAnnotationRow>,
    pub reading_sessions: Vec<ReadingSessionRow>,
    pub settings: BTreeMap<String, String>,
    pub site_languages: BTreeMap<String, String>,
}

impl Default for BackupMergePayload {
    fn default() -> Self {
        Self {
            schema_version: BACKUP_SCHEMA_VERSION,
            exported_at: 0,
            app_version: String::new(),
            watch_progress: Vec::new(),
            reading_progress: Vec::new(),
            favorites: Vec::new(),
            shelves: Vec::new(),
            shelf_items: Vec::new(),
            smart_shelves: Vec::new(),
            page_bookmarks: Vec::new(),
            time_bookmarks: Vec::new(),
            image_favorites: Vec::new(),
            tag_subscriptions: Vec::new(),
            series_follows: Vec::new(),
            saved_searches: Vec::new(),
            update_inbox: Vec::new(),
            blocked_terms: Vec::new(),
            search_history: Vec::new(),
            playback_preferences: Vec::new(),
            reader_preferences: Vec::new(),
            custom_tag_translations: Vec::new(),
            novel_annotations: Vec::new(),
            reading_sessions: Vec::new(),
            settings: BTreeMap::new(),
            site_languages: BTreeMap::new(),
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct BackupMergeReport {
    pub restore_id: String,
    pub watch_progress_count: usize,
    pub reading_progress_count: usize,
    pub favorites_count: usize,
    pub shelves_count: usize,
    pub shelf_items_count: usize,
    pub smart_shelves_count: usize,
    pub page_bookmarks_count: usize,
    pub time_bookmarks_count: usize,
    pub image_favorites_count: usize,
    pub tag_subscriptions_count: usize,
    pub series_follows_count: usize,
    pub saved_searches_count: usize,
    pub update_inbox_count: usize,
    pub blocked_terms_count: usize,
    pub search_history_count: usize,
    pub playback_preferences_count: usize,
    pub reader_preferences_count: usize,
    pub custom_tag_translations_count: usize,
    pub novel_annotations_count: usize,
    pub reading_sessions_count: usize,
    pub fts_rebuilt: bool,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct BackupRestoreJournalRow {
    pub id: i64,
    pub restore_id: String,
    pub created_at: i64,
    pub settings_json: String,
    pub site_languages_json: String,
}

impl RavenDb {
    /// Atomically merges an incoming backup payload using v1 `BackupMerger.kt` conflict rules:
    /// - Enters `RestoreScopeGuard` (suspending private filtering, always restored on drop).
    /// - Explicitly bypasses incognito policy (`bypass_incognito = true`).
    /// - Drops FTS4 triggers inside the single transaction before bulk writes.
    /// - Writes the merged snapshot + `backup_restore_journal` singleton row (`id = 1`).
    /// - Reinstalls FTS4 triggers and runs `rebuild_fts_index()` once before committing.
    /// - Emits `DbInvalidationEvent` after commit.
    pub fn merge_backup_payload(
        &self,
        payload: &BackupMergePayload,
    ) -> Result<BackupMergeReport, CoreError> {
        if payload.schema_version != BACKUP_SCHEMA_VERSION {
            return Err(CoreError::Database(format!(
                "Unsupported backup schema_version: {}; expected {BACKUP_SCHEMA_VERSION}",
                payload.schema_version
            )));
        }

        // Restore operations always bypass incognito guards and private library filtering.
        let bypass_incognito = true;
        if self.should_block_write("", bypass_incognito)? {
            return Err(CoreError::Internal(
                "Restore unexpectedly blocked by incognito guard".to_string(),
            ));
        }
        let _restore_guard = self.enter_restore_scope();
        let now = now_epoch_ms();
        let restore_id = format!(
            "{}{}",
            raven_crypto::generate_device_id(),
            raven_crypto::generate_device_id()
        );

        let settings_json = serde_json::to_string(&payload.settings).map_err(|e| {
            CoreError::Database(format!("Failed to serialize backup settings: {e}"))
        })?;
        let site_languages_json = serde_json::to_string(&payload.site_languages).map_err(|e| {
            CoreError::Database(format!("Failed to serialize backup site_languages: {e}"))
        })?;

        let report = {
            let mut conn = self.lock_conn()?;
            let tx = conn.transaction().map_err(|e| {
                CoreError::Database(format!("Failed to begin backup merge transaction: {e}"))
            })?;

            let local = read_local_snapshot(&tx)?;
            let merged = merge_snapshots(local, payload, now)?;

            schema::drop_fts_triggers(&tx)?;
            write_merged_snapshot(&tx, &merged)?;

            tx.execute(
                "INSERT INTO backup_restore_journal (id, restore_id, created_at, settings_json, site_languages_json)
                 VALUES (1, ?1, ?2, ?3, ?4)
                 ON CONFLICT(id) DO UPDATE SET
                   restore_id = excluded.restore_id,
                   created_at = excluded.created_at,
                   settings_json = excluded.settings_json,
                   site_languages_json = excluded.site_languages_json",
                params![restore_id, now, settings_json, site_languages_json],
            )
            .map_err(|e| {
                CoreError::Database(format!("Failed to write backup_restore_journal: {e}"))
            })?;

            schema::install_fts_triggers(&tx)?;
            schema::rebuild_fts_index(&tx)?;

            tx.commit().map_err(|e| {
                CoreError::Database(format!("Failed to commit backup merge transaction: {e}"))
            })?;

            BackupMergeReport {
                restore_id,
                watch_progress_count: merged.watch_progress.len(),
                reading_progress_count: merged.reading_progress.len(),
                favorites_count: merged.favorites.len(),
                shelves_count: merged.shelves.len(),
                shelf_items_count: merged.shelf_items.len(),
                smart_shelves_count: merged.smart_shelves.len(),
                page_bookmarks_count: merged.page_bookmarks.len(),
                time_bookmarks_count: merged.time_bookmarks.len(),
                image_favorites_count: merged.image_favorites.len(),
                tag_subscriptions_count: merged.tag_subscriptions.len(),
                series_follows_count: merged.series_follows.len(),
                saved_searches_count: merged.saved_searches.len(),
                update_inbox_count: merged.update_inbox.len(),
                blocked_terms_count: merged.blocked_terms.len(),
                search_history_count: merged.search_history.len(),
                playback_preferences_count: merged.playback_preferences.len(),
                reader_preferences_count: merged.reader_preferences.len(),
                custom_tag_translations_count: merged.custom_tag_translations.len(),
                novel_annotations_count: merged.novel_annotations.len(),
                reading_sessions_count: merged.reading_sessions.len(),
                fts_rebuilt: true,
            }
        };

        self.emit_invalidation(vec![
            DbTable::WatchProgress,
            DbTable::ReadingProgress,
            DbTable::Favorites,
            DbTable::Shelves,
            DbTable::ShelfItems,
            DbTable::SmartShelves,
            DbTable::PageBookmarks,
            DbTable::TimeBookmarks,
            DbTable::ImageFavorites,
            DbTable::TagSubscriptions,
            DbTable::SeriesFollows,
            DbTable::SavedSearches,
            DbTable::UpdateInbox,
            DbTable::BlockedTerms,
            DbTable::SearchHistory,
            DbTable::PlaybackPreferences,
            DbTable::ReaderPreferences,
            DbTable::TagTranslations,
            DbTable::NovelAnnotations,
            DbTable::ReadingSessions,
            DbTable::BackupRestoreJournal,
            DbTable::LibrarySearchFts,
        ]);

        Ok(report)
    }

    pub fn read_backup_restore_journal(&self) -> Result<Option<BackupRestoreJournalRow>, CoreError> {
        use rusqlite::OptionalExtension;
        let conn = self.lock_conn()?;
        conn.query_row(
            "SELECT id, restore_id, created_at, settings_json, site_languages_json
             FROM backup_restore_journal WHERE id = 1",
            [],
            |row| {
                Ok(BackupRestoreJournalRow {
                    id: row.get(0)?,
                    restore_id: row.get(1)?,
                    created_at: row.get(2)?,
                    settings_json: row.get(3)?,
                    site_languages_json: row.get(4)?,
                })
            },
        )
        .optional()
        .map_err(|e| CoreError::Database(format!("Failed to read backup_restore_journal: {e}")))
    }
}

// ---------------------------------------------------------------------------
// Snapshot read / write
// ---------------------------------------------------------------------------

struct MergedSnapshot {
    watch_progress: Vec<WatchProgressRow>,
    reading_progress: Vec<ReadingProgressRow>,
    favorites: Vec<FavoriteRow>,
    shelves: Vec<ShelfRow>,
    shelf_items: Vec<ShelfItemRow>,
    smart_shelves: Vec<SmartShelfRow>,
    page_bookmarks: Vec<PageBookmarkRow>,
    time_bookmarks: Vec<TimeBookmarkRow>,
    image_favorites: Vec<ImageFavoriteRow>,
    tag_subscriptions: Vec<TagSubscriptionRow>,
    series_follows: Vec<SeriesFollowRow>,
    saved_searches: Vec<SavedSearchRow>,
    update_inbox: Vec<UpdateInboxRow>,
    blocked_terms: Vec<BlockedTermRow>,
    search_history: Vec<SearchHistoryRow>,
    playback_preferences: Vec<PlaybackPreferencesRow>,
    reader_preferences: Vec<ReaderPreferencesRow>,
    custom_tag_translations: Vec<TagTranslationRow>,
    novel_annotations: Vec<NovelAnnotationRow>,
    reading_sessions: Vec<ReadingSessionRow>,
}

fn read_local_snapshot(conn: &Connection) -> Result<MergedSnapshot, CoreError> {
    let watch_progress = query_all(
        conn,
        "SELECT site_id, media_id, url, title, cover_url, position_ms, duration_ms, updated_at, completed, quality FROM watch_progress",
        "watch_progress",
        read_watch_progress_row,
    )?;
    let reading_progress = query_all(
        conn,
        "SELECT site_id, media_id, url, title, cover_url, kind, current_page, total_pages, scroll_offset_px, updated_at, completed, series_id, series_title, series_url FROM reading_progress",
        "reading_progress",
        read_reading_progress_row,
    )?;
    let favorites = query_all(
        conn,
        "SELECT site_id, kind, target_id, title, url, cover_url, added_at, extra FROM favorites",
        "favorites",
        |row| {
            Ok(FavoriteRow {
                site_id: row.get(0)?,
                kind: row.get(1)?,
                target_id: row.get(2)?,
                title: row.get(3)?,
                url: row.get(4)?,
                cover_url: row.get(5)?,
                added_at: row.get(6)?,
                extra: row.get(7)?,
            })
        },
    )?;
    let shelves = query_all(
        conn,
        "SELECT id, name, note, is_pinned, is_system, cover_composite_key, created_at, modified_at, is_hidden FROM shelves",
        "shelves",
        read_shelf_row,
    )?;
    let shelf_items = query_all(
        conn,
        "SELECT shelf_id, site_id, media_id, url, kind, title, cover_url, position, added_at, completed, duration_seconds, page_count, completion_changed_at FROM shelf_items",
        "shelf_items",
        read_shelf_item_row,
    )?;
    let smart_shelves = query_all(
        conn,
        "SELECT id, name, rule, media_kind_filter, site_id_filter, is_pinned, created_at, filter_json FROM smart_shelves",
        "smart_shelves",
        |row| {
            Ok(SmartShelfRow {
                id: row.get(0)?,
                name: row.get(1)?,
                rule: row.get(2)?,
                media_kind_filter: row.get(3)?,
                site_id_filter: row.get(4)?,
                is_pinned: row.get(5)?,
                created_at: row.get(6)?,
                filter_json: row.get(7)?,
            })
        },
    )?;
    let page_bookmarks = query_all(
        conn,
        "SELECT id, site_id, media_id, url, title, cover_url, page, total_pages, scroll_offset_px, note, created_at FROM page_bookmarks",
        "page_bookmarks",
        read_page_bookmark_row,
    )?;
    let time_bookmarks = query_all(
        conn,
        "SELECT id, site_id, media_id, url, title, cover_url, position_ms, duration_ms, label, group_name, created_at, end_position_ms FROM time_bookmarks",
        "time_bookmarks",
        read_time_bookmark_row,
    )?;
    let image_favorites = query_all(
        conn,
        "SELECT id, site_id, media_id, media_title, page_url, image_url, page_index, added_at FROM image_favorites",
        "image_favorites",
        read_image_favorite_row,
    )?;
    let tag_subscriptions = query_all(
        conn,
        "SELECT site_id, slug, label, url, scope, sort_order, created_at, last_checked_at, avg_update_interval_ms, next_check_after_ms FROM tag_subscriptions",
        "tag_subscriptions",
        read_tag_subscription_row,
    )?;
    let series_follows = query_all(
        conn,
        "SELECT site_id, series_id, title, url, cover_url, created_at, last_checked_at, seen_chapter_ids, auto_download, avg_update_interval_ms, next_check_after_ms FROM series_follows",
        "series_follows",
        read_series_follow_row,
    )?;
    let saved_searches = query_all(
        conn,
        "SELECT id, name, query, scope, site_ids, media_kind, sort, language, filters, created_at, last_checked_at, baseline_site_ids FROM saved_searches",
        "saved_searches",
        |row| {
            Ok(SavedSearchRow {
                id: row.get(0)?,
                name: row.get(1)?,
                query: row.get(2)?,
                scope: row.get(3)?,
                site_ids: row.get(4)?,
                media_kind: row.get(5)?,
                sort: row.get(6)?,
                language: row.get(7)?,
                filters: row.get(8)?,
                created_at: row.get(9)?,
                last_checked_at: row.get(10)?,
                baseline_site_ids: row.get(11)?,
            })
        },
    )?;
    let update_inbox = query_all(
        conn,
        "SELECT id, source_kind, source_id, source_label, site_id, media_id, item_json, discovered_at, is_read FROM update_inbox",
        "update_inbox",
        |row| {
            Ok(UpdateInboxRow {
                id: row.get(0)?,
                source_kind: row.get(1)?,
                source_id: row.get(2)?,
                source_label: row.get(3)?,
                site_id: row.get(4)?,
                media_id: row.get(5)?,
                item_json: row.get(6)?,
                discovered_at: row.get(7)?,
                is_read: row.get(8)?,
            })
        },
    )?;
    let blocked_terms = query_all(
        conn,
        "SELECT site_id, term, created_at FROM blocked_terms",
        "blocked_terms",
        |row| {
            Ok(BlockedTermRow {
                site_id: row.get(0)?,
                term: row.get(1)?,
                created_at: row.get(2)?,
            })
        },
    )?;
    let search_history = query_all(
        conn,
        "SELECT site_id, query, scope, searched_at FROM search_history",
        "search_history",
        read_search_history_row,
    )?;
    let playback_preferences = query_all(
        conn,
        "SELECT site_id, default_speed, long_press_speed, seek_step_seconds, gesture_sensitivity_seconds, preferred_quality, auto_fullscreen, auto_download, subtitle_offset_ms FROM playback_preferences",
        "playback_preferences",
        |row| {
            Ok(PlaybackPreferencesRow {
                site_id: row.get(0)?,
                default_speed: row.get(1)?,
                long_press_speed: row.get(2)?,
                seek_step_seconds: row.get(3)?,
                gesture_sensitivity_seconds: row.get(4)?,
                preferred_quality: row.get(5)?,
                auto_fullscreen: row.get(6)?,
                auto_download: row.get(7)?,
                subtitle_offset_ms: row.get(8)?,
            })
        },
    )?;
    let reader_preferences = query_all(
        conn,
        "SELECT site_id, media_id, mode, fit, start_position, crop_percent, combine_cover, prefer_original_images, volume_key_paging, reverse_volume_keys, keep_screen_on, brightness_percent, color_filter, color_filter_intensity, auto_trim_margins, auto_scroll_speed_dp, spread_page_offset, spread_solo_wide_pages, spread_page_shift, tap_zone_preset, strip_page_gap_dp, smart_edge_background, auto_webtoon_detect, background_palette, page_animation, tap_zone_actions FROM reader_preferences",
        "reader_preferences",
        |row| {
            Ok(ReaderPreferencesRow {
                site_id: row.get(0)?,
                media_id: row.get(1)?,
                mode: row.get(2)?,
                fit: row.get(3)?,
                start_position: row.get(4)?,
                crop_percent: row.get(5)?,
                combine_cover: row.get(6)?,
                prefer_original_images: row.get(7)?,
                volume_key_paging: row.get(8)?,
                reverse_volume_keys: row.get(9)?,
                keep_screen_on: row.get(10)?,
                brightness_percent: row.get(11)?,
                color_filter: row.get(12)?,
                color_filter_intensity: row.get(13)?,
                auto_trim_margins: row.get(14)?,
                auto_scroll_speed_dp: row.get(15)?,
                spread_page_offset: row.get(16)?,
                spread_solo_wide_pages: row.get(17)?,
                spread_page_shift: row.get(18)?,
                tap_zone_preset: row.get(19)?,
                strip_page_gap_dp: row.get(20)?,
                smart_edge_background: row.get(21)?,
                auto_webtoon_detect: row.get(22)?,
                background_palette: row.get(23)?,
                page_animation: row.get(24)?,
                tap_zone_actions: row.get(25)?,
            })
        },
    )?;
    let custom_tag_translations = query_all(
        conn,
        "SELECT namespace, raw_slug, source, chinese_name, intro, updated_at FROM tag_translations WHERE source = 'USER_CUSTOM'",
        "tag_translations",
        |row| {
            Ok(TagTranslationRow {
                namespace: row.get(0)?,
                raw_slug: row.get(1)?,
                source: row.get(2)?,
                chinese_name: row.get(3)?,
                intro: row.get(4)?,
                updated_at: row.get(5)?,
            })
        },
    )?;
    let novel_annotations = query_all(
        conn,
        "SELECT id, site_id, media_id, chapter_id, chapter_title, chapter_index, block_index, start_offset, end_offset, text_excerpt, note, color, created_at, updated_at FROM novel_annotations",
        "novel_annotations",
        |row| {
            Ok(NovelAnnotationRow {
                id: row.get(0)?,
                site_id: row.get(1)?,
                media_id: row.get(2)?,
                chapter_id: row.get(3)?,
                chapter_title: row.get(4)?,
                chapter_index: row.get(5)?,
                block_index: row.get(6)?,
                start_offset: row.get(7)?,
                end_offset: row.get(8)?,
                text_excerpt: row.get(9)?,
                note: row.get(10)?,
                color: row.get(11)?,
                created_at: row.get(12)?,
                updated_at: row.get(13)?,
            })
        },
    )?;
    let reading_sessions = query_all(
        conn,
        "SELECT id, site_id, media_id, media_title, media_kind, started_at, duration_ms, pages_read FROM reading_sessions",
        "reading_sessions",
        |row| {
            Ok(ReadingSessionRow {
                id: row.get(0)?,
                site_id: row.get(1)?,
                media_id: row.get(2)?,
                media_title: row.get(3)?,
                media_kind: row.get(4)?,
                started_at: row.get(5)?,
                duration_ms: row.get(6)?,
                pages_read: row.get(7)?,
            })
        },
    )?;

    Ok(MergedSnapshot {
        watch_progress,
        reading_progress,
        favorites,
        shelves,
        shelf_items,
        smart_shelves,
        page_bookmarks,
        time_bookmarks,
        image_favorites,
        tag_subscriptions,
        series_follows,
        saved_searches,
        update_inbox,
        blocked_terms,
        search_history,
        playback_preferences,
        reader_preferences,
        custom_tag_translations,
        novel_annotations,
        reading_sessions,
    })
}

fn write_merged_snapshot(conn: &Connection, m: &MergedSnapshot) -> Result<(), CoreError> {
    // Delete child table `shelf_items` before parent `shelves` (FK constraint).
    exec_delete(conn, "DELETE FROM shelf_items", "shelf_items")?;
    exec_delete(conn, "DELETE FROM shelves", "shelves")?;
    for s in &m.shelves {
        conn.execute(
            "INSERT INTO shelves (id, name, note, is_pinned, is_system, cover_composite_key, created_at, modified_at, is_hidden)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
            params![
                s.id,
                s.name,
                s.note,
                s.is_pinned,
                s.is_system,
                s.cover_composite_key,
                s.created_at,
                s.modified_at,
                s.is_hidden,
            ],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write shelf: {e}")))?;
    }
    for i in &m.shelf_items {
        conn.execute(
            "INSERT INTO shelf_items (shelf_id, site_id, media_id, url, kind, title, cover_url, position, added_at, completed, duration_seconds, page_count, completion_changed_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)",
            params![
                i.shelf_id,
                i.site_id,
                i.media_id,
                i.url,
                i.kind,
                i.title,
                i.cover_url,
                i.position,
                i.added_at,
                i.completed,
                i.duration_seconds,
                i.page_count,
                i.completion_changed_at,
            ],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write shelf_item: {e}")))?;
    }

    // Watch progress
    exec_delete(conn, "DELETE FROM watch_progress", "watch_progress")?;
    for w in &m.watch_progress {
        conn.execute(
            "INSERT INTO watch_progress (site_id, media_id, url, title, cover_url, position_ms, duration_ms, updated_at, completed, quality)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
            params![w.site_id, w.media_id, w.url, w.title, w.cover_url, w.position_ms, w.duration_ms, w.updated_at, w.completed, w.quality],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write watch_progress: {e}")))?;
    }

    // Reading progress
    exec_delete(conn, "DELETE FROM reading_progress", "reading_progress")?;
    for r in &m.reading_progress {
        conn.execute(
            "INSERT INTO reading_progress (site_id, media_id, url, title, cover_url, kind, current_page, total_pages, scroll_offset_px, updated_at, completed, series_id, series_title, series_url)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14)",
            params![r.site_id, r.media_id, r.url, r.title, r.cover_url, r.kind, r.current_page, r.total_pages, r.scroll_offset_px, r.updated_at, r.completed, r.series_id, r.series_title, r.series_url],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write reading_progress: {e}")))?;
    }

    // Favorites: upsert & prune only dropped keys so `favorite_folder_items` FK CASCADE is preserved.
    let kept_fav_keys: HashSet<(&str, &str, &str)> = m
        .favorites
        .iter()
        .map(|f| (f.site_id.as_str(), f.kind.as_str(), f.target_id.as_str()))
        .collect();
    let existing_fav_keys = query_all(
        conn,
        "SELECT site_id, kind, target_id FROM favorites",
        "favorites",
        |row| Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?, row.get::<_, String>(2)?)),
    )?;
    for (site_id, kind, target_id) in existing_fav_keys {
        if !kept_fav_keys.contains(&(site_id.as_str(), kind.as_str(), target_id.as_str())) {
            conn.execute(
                "DELETE FROM favorites WHERE site_id = ?1 AND kind = ?2 AND target_id = ?3",
                params![site_id, kind, target_id],
            )
            .map_err(|e| CoreError::Database(format!("Failed to prune favorite: {e}")))?;
        }
    }
    for f in &m.favorites {
        conn.execute(
            "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)
             ON CONFLICT(site_id, kind, target_id) DO UPDATE SET
               title = excluded.title,
               url = excluded.url,
               cover_url = excluded.cover_url,
               added_at = excluded.added_at,
               extra = excluded.extra",
            params![f.site_id, f.kind, f.target_id, f.title, f.url, f.cover_url, f.added_at, f.extra],
        )
        .map_err(|e| CoreError::Database(format!("Failed to upsert favorite: {e}")))?;
    }

    // Smart shelves
    exec_delete(conn, "DELETE FROM smart_shelves", "smart_shelves")?;
    for s in &m.smart_shelves {
        conn.execute(
            "INSERT INTO smart_shelves (id, name, rule, media_kind_filter, site_id_filter, is_pinned, created_at, filter_json)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
            params![s.id, s.name, s.rule, s.media_kind_filter, s.site_id_filter, s.is_pinned, s.created_at, s.filter_json],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write smart_shelf: {e}")))?;
    }

    // Page bookmarks
    exec_delete(conn, "DELETE FROM page_bookmarks", "page_bookmarks")?;
    for b in &m.page_bookmarks {
        conn.execute(
            "INSERT INTO page_bookmarks (id, site_id, media_id, url, title, cover_url, page, total_pages, scroll_offset_px, note, created_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)",
            params![b.id, b.site_id, b.media_id, b.url, b.title, b.cover_url, b.page, b.total_pages, b.scroll_offset_px, b.note, b.created_at],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write page_bookmark: {e}")))?;
    }

    // Time bookmarks
    exec_delete(conn, "DELETE FROM time_bookmarks", "time_bookmarks")?;
    for b in &m.time_bookmarks {
        conn.execute(
            "INSERT INTO time_bookmarks (id, site_id, media_id, url, title, cover_url, position_ms, duration_ms, label, group_name, created_at, end_position_ms)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)",
            params![b.id, b.site_id, b.media_id, b.url, b.title, b.cover_url, b.position_ms, b.duration_ms, b.label, b.group_name, b.created_at, b.end_position_ms],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write time_bookmark: {e}")))?;
    }

    // Image favorites
    exec_delete(conn, "DELETE FROM image_favorites", "image_favorites")?;
    for f in &m.image_favorites {
        conn.execute(
            "INSERT INTO image_favorites (id, site_id, media_id, media_title, page_url, image_url, page_index, added_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
            params![f.id, f.site_id, f.media_id, f.media_title, f.page_url, f.image_url, f.page_index, f.added_at],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write image_favorite: {e}")))?;
    }

    // Tag subscriptions
    exec_delete(conn, "DELETE FROM tag_subscriptions", "tag_subscriptions")?;
    for s in &m.tag_subscriptions {
        conn.execute(
            "INSERT INTO tag_subscriptions (site_id, slug, label, url, scope, sort_order, created_at, last_checked_at, avg_update_interval_ms, next_check_after_ms)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
            params![s.site_id, s.slug, s.label, s.url, s.scope, s.sort_order, s.created_at, s.last_checked_at, s.avg_update_interval_ms, s.next_check_after_ms],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write tag_subscription: {e}")))?;
    }

    // Series follows
    exec_delete(conn, "DELETE FROM series_follows", "series_follows")?;
    for f in &m.series_follows {
        conn.execute(
            "INSERT INTO series_follows (site_id, series_id, title, url, cover_url, created_at, last_checked_at, seen_chapter_ids, auto_download, avg_update_interval_ms, next_check_after_ms)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)",
            params![f.site_id, f.series_id, f.title, f.url, f.cover_url, f.created_at, f.last_checked_at, f.seen_chapter_ids, f.auto_download, f.avg_update_interval_ms, f.next_check_after_ms],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write series_follow: {e}")))?;
    }

    // Saved searches
    exec_delete(conn, "DELETE FROM saved_searches", "saved_searches")?;
    for s in &m.saved_searches {
        conn.execute(
            "INSERT INTO saved_searches (id, name, query, scope, site_ids, media_kind, sort, language, filters, created_at, last_checked_at, baseline_site_ids)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)",
            params![s.id, s.name, s.query, s.scope, s.site_ids, s.media_kind, s.sort, s.language, s.filters, s.created_at, s.last_checked_at, s.baseline_site_ids],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write saved_search: {e}")))?;
    }

    // Update inbox
    exec_delete(conn, "DELETE FROM update_inbox", "update_inbox")?;
    for u in &m.update_inbox {
        conn.execute(
            "INSERT INTO update_inbox (id, source_kind, source_id, source_label, site_id, media_id, item_json, discovered_at, is_read)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
            params![u.id, u.source_kind, u.source_id, u.source_label, u.site_id, u.media_id, u.item_json, u.discovered_at, u.is_read],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write update_inbox: {e}")))?;
    }

    // Blocked terms
    exec_delete(conn, "DELETE FROM blocked_terms", "blocked_terms")?;
    for b in &m.blocked_terms {
        conn.execute(
            "INSERT INTO blocked_terms (site_id, term, created_at) VALUES (?1, ?2, ?3)",
            params![b.site_id, b.term, b.created_at],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write blocked_term: {e}")))?;
    }

    // Search history
    exec_delete(conn, "DELETE FROM search_history", "search_history")?;
    for s in &m.search_history {
        conn.execute(
            "INSERT INTO search_history (site_id, query, scope, searched_at) VALUES (?1, ?2, ?3, ?4)",
            params![s.site_id, s.query, s.scope, s.searched_at],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write search_history: {e}")))?;
    }

    // Playback preferences
    exec_delete(conn, "DELETE FROM playback_preferences", "playback_preferences")?;
    for p in &m.playback_preferences {
        conn.execute(
            "INSERT INTO playback_preferences (site_id, default_speed, long_press_speed, seek_step_seconds, gesture_sensitivity_seconds, preferred_quality, auto_fullscreen, auto_download, subtitle_offset_ms)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
            params![p.site_id, p.default_speed, p.long_press_speed, p.seek_step_seconds, p.gesture_sensitivity_seconds, p.preferred_quality, p.auto_fullscreen, p.auto_download, p.subtitle_offset_ms],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write playback_preferences: {e}")))?;
    }

    // Reader preferences
    exec_delete(conn, "DELETE FROM reader_preferences", "reader_preferences")?;
    for p in &m.reader_preferences {
        conn.execute(
            "INSERT INTO reader_preferences (site_id, media_id, mode, fit, start_position, crop_percent, combine_cover, prefer_original_images, volume_key_paging, reverse_volume_keys, keep_screen_on, brightness_percent, color_filter, color_filter_intensity, auto_trim_margins, auto_scroll_speed_dp, spread_page_offset, spread_solo_wide_pages, spread_page_shift, tap_zone_preset, strip_page_gap_dp, smart_edge_background, auto_webtoon_detect, background_palette, page_animation, tap_zone_actions)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22, ?23, ?24, ?25, ?26)",
            params![
                p.site_id, p.media_id, p.mode, p.fit, p.start_position, p.crop_percent,
                p.combine_cover, p.prefer_original_images, p.volume_key_paging, p.reverse_volume_keys,
                p.keep_screen_on, p.brightness_percent, p.color_filter, p.color_filter_intensity,
                p.auto_trim_margins, p.auto_scroll_speed_dp, p.spread_page_offset, p.spread_solo_wide_pages,
                p.spread_page_shift, p.tap_zone_preset, p.strip_page_gap_dp, p.smart_edge_background,
                p.auto_webtoon_detect, p.background_palette, p.page_animation, p.tap_zone_actions,
            ],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write reader_preferences: {e}")))?;
    }

    // Custom tag translations (preserve non-USER_CUSTOM dictionary entries)
    exec_delete(
        conn,
        "DELETE FROM tag_translations WHERE source = 'USER_CUSTOM'",
        "tag_translations",
    )?;
    for t in &m.custom_tag_translations {
        conn.execute(
            "INSERT INTO tag_translations (namespace, raw_slug, source, chinese_name, intro, updated_at)
             VALUES (?1, ?2, 'USER_CUSTOM', ?3, ?4, ?5)",
            params![t.namespace, t.raw_slug, t.chinese_name, t.intro, t.updated_at],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write tag_translation: {e}")))?;
    }

    // Novel annotations
    exec_delete(conn, "DELETE FROM novel_annotations", "novel_annotations")?;
    for a in &m.novel_annotations {
        conn.execute(
            "INSERT INTO novel_annotations (id, site_id, media_id, chapter_id, chapter_title, chapter_index, block_index, start_offset, end_offset, text_excerpt, note, color, created_at, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14)",
            params![
                a.id, a.site_id, a.media_id, a.chapter_id, a.chapter_title, a.chapter_index,
                a.block_index, a.start_offset, a.end_offset, a.text_excerpt, a.note, a.color,
                a.created_at, a.updated_at,
            ],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write novel_annotation: {e}")))?;
    }

    // Reading sessions
    exec_delete(conn, "DELETE FROM reading_sessions", "reading_sessions")?;
    for s in &m.reading_sessions {
        conn.execute(
            "INSERT INTO reading_sessions (site_id, media_id, media_title, media_kind, started_at, duration_ms, pages_read)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
            params![s.site_id, s.media_id, s.media_title, s.media_kind, s.started_at, s.duration_ms, s.pages_read],
        )
        .map_err(|e| CoreError::Database(format!("Failed to write reading_session: {e}")))?;
    }

    Ok(())
}

// ---------------------------------------------------------------------------
// Deterministic conflict resolution (mirrors v1 Backup*Merge*.kt)
// ---------------------------------------------------------------------------

fn merge_snapshots(
    local: MergedSnapshot,
    incoming: &BackupMergePayload,
    now: i64,
) -> Result<MergedSnapshot, CoreError> {
    let (shelves, shelf_items) = merge_shelves_and_items(
        &local.shelves,
        &local.shelf_items,
        &incoming.shelves,
        &incoming.shelf_items,
        now,
    )?;
    Ok(MergedSnapshot {
        watch_progress: merge_watch_progress(&local.watch_progress, &incoming.watch_progress),
        reading_progress: merge_reading_progress(
            &local.reading_progress,
            &incoming.reading_progress,
        ),
        favorites: merge_favorites(&local.favorites, &incoming.favorites),
        shelves,
        shelf_items,
        smart_shelves: merge_smart_shelves(&local.smart_shelves, &incoming.smart_shelves),
        page_bookmarks: merge_page_bookmarks(&local.page_bookmarks, &incoming.page_bookmarks),
        time_bookmarks: merge_time_bookmarks(&local.time_bookmarks, &incoming.time_bookmarks),
        image_favorites: merge_image_favorites(&local.image_favorites, &incoming.image_favorites),
        tag_subscriptions: merge_tag_subscriptions(
            &local.tag_subscriptions,
            &incoming.tag_subscriptions,
        ),
        series_follows: merge_series_follows(&local.series_follows, &incoming.series_follows),
        saved_searches: merge_saved_searches(&local.saved_searches, &incoming.saved_searches),
        update_inbox: merge_update_inbox(&local.update_inbox, &incoming.update_inbox),
        blocked_terms: merge_blocked_terms(&local.blocked_terms, &incoming.blocked_terms),
        search_history: merge_search_history(&local.search_history, &incoming.search_history),
        playback_preferences: merge_playback_preferences(
            &local.playback_preferences,
            &incoming.playback_preferences,
        ),
        reader_preferences: merge_reader_preferences(
            &local.reader_preferences,
            &incoming.reader_preferences,
        ),
        custom_tag_translations: merge_custom_tag_translations(
            &local.custom_tag_translations,
            &incoming.custom_tag_translations,
        ),
        novel_annotations: merge_novel_annotations(
            &local.novel_annotations,
            &incoming.novel_annotations,
        ),
        reading_sessions: merge_reading_sessions(
            &local.reading_sessions,
            &incoming.reading_sessions,
        ),
    })
}

fn is_newer_than(candidate: i64, previous: i64, prefer_on_tie: bool) -> bool {
    candidate > previous || (prefer_on_tie && candidate == previous)
}

fn min_positive(a: i64, b: i64) -> i64 {
    if a <= 0 {
        b.max(0)
    } else if b > 0 {
        a.min(b)
    } else {
        a
    }
}

fn unique_backup_id(raw: &str, used: &mut HashSet<String>) -> String {
    if !raw.trim().is_empty() && used.insert(raw.to_string()) {
        raw.to_string()
    } else {
        loop {
            let candidate = format!(
                "{}{}",
                raven_crypto::generate_device_id(),
                raven_crypto::generate_device_id()
            );
            if used.insert(candidate.clone()) {
                return candidate;
            }
        }
    }
}

fn keep_local_first<T, K: Eq + std::hash::Hash>(
    merged: Vec<T>,
    local: &[T],
    limit: usize,
    key: impl Fn(&T) -> K,
) -> Vec<T> {
    if merged.len() <= limit {
        return merged;
    }
    let local_keys: HashSet<K> = local.iter().map(&key).collect();
    let mut kept_local = Vec::new();
    let mut kept_incoming = Vec::new();
    for item in merged {
        if local_keys.contains(&key(&item)) {
            kept_local.push(item);
        } else {
            kept_incoming.push(item);
        }
    }
    if kept_local.len() >= limit {
        kept_local.truncate(limit);
        return kept_local;
    }
    let remaining = limit - kept_local.len();
    kept_local.extend(kept_incoming.into_iter().take(remaining));
    kept_local
}

fn merge_watch_progress(
    local: &[WatchProgressRow],
    incoming: &[WatchProgressRow],
) -> Vec<WatchProgressRow> {
    let mut map: HashMap<(String, String), WatchProgressRow> = HashMap::new();
    let mut accept = |entry: &WatchProgressRow, prefer_on_tie: bool| {
        if entry.media_id.trim().is_empty() {
            return;
        }
        let resolved = resolve_watch_progress(entry.clone());
        let key = (resolved.site_id.clone(), resolved.media_id.clone());
        match map.get(&key) {
            Some(prev) if !is_newer_than(resolved.updated_at, prev.updated_at, prefer_on_tie) => {}
            _ => {
                map.insert(key, resolved);
            }
        }
    };
    for e in local {
        accept(e, false);
    }
    for e in incoming {
        accept(e, true);
    }
    let mut by_site: BTreeMap<String, Vec<WatchProgressRow>> = BTreeMap::new();
    for row in map.into_values() {
        by_site.entry(row.site_id.clone()).or_default().push(row);
    }
    let mut out = Vec::new();
    for mut list in by_site.into_values() {
        list.sort_by(|a, b| b.updated_at.cmp(&a.updated_at).then_with(|| a.media_id.cmp(&b.media_id)));
        list.truncate(MAX_WATCH_HISTORY_PER_SITE);
        out.extend(list);
    }
    out.sort_by(|a, b| b.updated_at.cmp(&a.updated_at).then_with(|| a.media_id.cmp(&b.media_id)));
    out
}

fn reading_work_id(r: &ReadingProgressRow) -> String {
    if let Some(ref sid) = r.series_id {
        if !sid.trim().is_empty() {
            return sid.clone();
        }
    }
    if r.kind == "SERIAL_COMIC" {
        if let Some(pos) = r.media_id.find(':') {
            if pos > 0 {
                return r.media_id[..pos].to_string();
            }
        }
    }
    r.media_id.clone()
}

fn inherit_series_metadata(
    mut newer: ReadingProgressRow,
    older: &ReadingProgressRow,
) -> ReadingProgressRow {
    let newer_sid = newer.series_id.as_deref().filter(|s| !s.trim().is_empty());
    let older_sid = older.series_id.as_deref().filter(|s| !s.trim().is_empty());
    if newer_sid.is_some() && older_sid.is_some() && newer_sid != older_sid {
        return newer;
    }
    if newer_sid.is_none() {
        newer.series_id = older_sid.map(str::to_string);
    }
    if newer.series_title.as_deref().map(|s| s.trim().is_empty()).unwrap_or(true) {
        newer.series_title = older.series_title.as_deref().filter(|s| !s.trim().is_empty()).map(str::to_string);
    }
    if newer.series_url.as_deref().map(|s| s.trim().is_empty()).unwrap_or(true) {
        newer.series_url = older.series_url.as_deref().filter(|s| !s.trim().is_empty()).map(str::to_string);
    }
    newer
}

fn merge_reading_progress(
    local: &[ReadingProgressRow],
    incoming: &[ReadingProgressRow],
) -> Vec<ReadingProgressRow> {
    let mut map: HashMap<(String, String), ReadingProgressRow> = HashMap::new();
    let mut accept = |entry: &ReadingProgressRow, prefer_on_tie: bool| {
        if entry.media_id.trim().is_empty() {
            return;
        }
        let resolved = resolve_reading_progress(entry.clone());
        let key = (resolved.site_id.clone(), resolved.media_id.clone());
        let merged = match map.remove(&key) {
            None => resolved,
            Some(prev) if is_newer_than(resolved.updated_at, prev.updated_at, prefer_on_tie) => {
                inherit_series_metadata(resolved, &prev)
            }
            Some(prev) => inherit_series_metadata(prev, &resolved),
        };
        map.insert(key, merged);
    };
    for e in local {
        accept(e, false);
    }
    for e in incoming {
        accept(e, true);
    }
    let mut by_site: BTreeMap<String, Vec<ReadingProgressRow>> = BTreeMap::new();
    for row in map.into_values() {
        by_site.entry(row.site_id.clone()).or_default().push(row);
    }
    let mut out = Vec::new();
    for list in by_site.into_values() {
        let mut work_latest: HashMap<String, i64> = HashMap::new();
        for item in &list {
            let wid = reading_work_id(item);
            let entry = work_latest.entry(wid).or_insert(item.updated_at);
            if item.updated_at > *entry {
                *entry = item.updated_at;
            }
        }
        let mut ranked: Vec<(String, i64)> = work_latest.into_iter().collect();
        ranked.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
        ranked.truncate(MAX_READING_HISTORY_PER_SITE);
        let retained: HashSet<String> = ranked.into_iter().map(|(k, _)| k).collect();
        out.extend(list.into_iter().filter(|r| retained.contains(&reading_work_id(r))));
    }
    out.sort_by(|a, b| b.updated_at.cmp(&a.updated_at).then_with(|| a.media_id.cmp(&b.media_id)));
    out
}

fn merge_favorites(local: &[FavoriteRow], incoming: &[FavoriteRow]) -> Vec<FavoriteRow> {
    let mut map: HashMap<(String, String, String), FavoriteRow> = HashMap::new();
    let mut accept = |entry: &FavoriteRow, prefer_on_tie: bool| {
        if entry.target_id.trim().is_empty() {
            return;
        }
        let key = (entry.site_id.clone(), entry.kind.clone(), entry.target_id.clone());
        match map.get(&key) {
            Some(prev) if !is_newer_than(entry.added_at, prev.added_at, prefer_on_tie) => {}
            _ => {
                map.insert(key, entry.clone());
            }
        }
    };
    for e in local {
        accept(e, false);
    }
    for e in incoming {
        accept(e, true);
    }
    let mut by_site: BTreeMap<String, Vec<FavoriteRow>> = BTreeMap::new();
    for row in map.into_values() {
        by_site.entry(row.site_id.clone()).or_default().push(row);
    }
    let mut out = Vec::new();
    for mut list in by_site.into_values() {
        list.sort_by(|a, b| b.added_at.cmp(&a.added_at).then_with(|| a.target_id.cmp(&b.target_id)));
        list.truncate(MAX_FAVORITES_PER_SITE);
        out.extend(list);
    }
    out.sort_by(|a, b| b.added_at.cmp(&a.added_at).then_with(|| a.target_id.cmp(&b.target_id)));
    out
}

fn merge_shelves_and_items(
    local_shelves: &[ShelfRow],
    local_items: &[ShelfItemRow],
    incoming_shelves: &[ShelfRow],
    incoming_items: &[ShelfItemRow],
    now: i64,
) -> Result<(Vec<ShelfRow>, Vec<ShelfItemRow>), CoreError> {
    let local_by_id: HashMap<&str, &ShelfRow> = local_shelves
        .iter()
        .filter(|s| !s.id.trim().is_empty())
        .map(|s| (s.id.as_str(), s))
        .collect();
    let incoming_by_id: HashMap<&str, &ShelfRow> = incoming_shelves
        .iter()
        .filter(|s| !s.id.trim().is_empty())
        .map(|s| (s.id.as_str(), s))
        .collect();

    let mut shelf_ids: Vec<String> = Vec::new();
    let mut seen_ids: HashSet<String> = HashSet::new();
    for s in local_shelves.iter().chain(incoming_shelves.iter()) {
        if !s.id.trim().is_empty() && seen_ids.insert(s.id.clone()) {
            shelf_ids.push(s.id.clone());
        }
    }
    if seen_ids.insert(WATCH_LATER_ID.to_string()) {
        shelf_ids.push(WATCH_LATER_ID.to_string());
    }

    let mut merged_shelves: Vec<ShelfRow> = shelf_ids
        .iter()
        .map(|id| {
            let mut s = merge_single_shelf(
                id,
                local_by_id.get(id.as_str()).copied(),
                incoming_by_id.get(id.as_str()).copied(),
                now,
            );
            if s.cover_composite_key
                .as_deref()
                .map(|c| c.trim().is_empty())
                .unwrap_or(false)
            {
                s.cover_composite_key = None;
            }
            s
        })
        .collect();

    merged_shelves.sort_by(|a, b| {
        b.is_pinned
            .cmp(&a.is_pinned)
            .then_with(|| b.modified_at.cmp(&a.modified_at))
            .then_with(|| a.id.cmp(&b.id))
    });

    if merged_shelves.len() > MAX_SHELVES {
        let (required, rest): (Vec<_>, Vec<_>) = merged_shelves
            .into_iter()
            .partition(|s| local_by_id.contains_key(s.id.as_str()) || s.id == WATCH_LATER_ID);
        if required.len() > MAX_SHELVES {
            return Err(CoreError::Database(format!(
                "Local shelves plus watch-later exceed backup limit ({MAX_SHELVES})"
            )));
        }
        let take_n = MAX_SHELVES - required.len();
        merged_shelves = required.into_iter().chain(rest.into_iter().take(take_n)).collect();
        merged_shelves.sort_by(|a, b| {
            b.is_pinned
                .cmp(&a.is_pinned)
                .then_with(|| b.modified_at.cmp(&a.modified_at))
                .then_with(|| a.id.cmp(&b.id))
        });
    }

    let retained_ids: HashSet<String> = merged_shelves.iter().map(|s| s.id.clone()).collect();
    let mut local_items_by_shelf: HashMap<&str, Vec<&ShelfItemRow>> = HashMap::new();
    for item in local_items {
        if retained_ids.contains(&item.shelf_id) && !item.media_id.trim().is_empty() {
            local_items_by_shelf.entry(&item.shelf_id).or_default().push(item);
        }
    }
    let mut incoming_items_by_shelf: HashMap<&str, Vec<&ShelfItemRow>> = HashMap::new();
    for item in incoming_items {
        if retained_ids.contains(&item.shelf_id) && !item.media_id.trim().is_empty() {
            incoming_items_by_shelf.entry(&item.shelf_id).or_default().push(item);
        }
    }

    let mut all_items = Vec::new();
    let mut valid_covers: HashMap<String, HashSet<String>> = HashMap::new();
    for id in &shelf_ids {
        if !retained_ids.contains(id) {
            continue;
        }
        let l_mod = local_by_id.get(id.as_str()).map(|s| s.modified_at).unwrap_or(0);
        let i_mod = incoming_by_id.get(id.as_str()).map(|s| s.modified_at).unwrap_or(0);
        let merged_items = merge_shelf_items(
            local_items_by_shelf.get(id.as_str()).map(Vec::as_slice).unwrap_or(&[]),
            incoming_items_by_shelf.get(id.as_str()).map(Vec::as_slice).unwrap_or(&[]),
            l_mod,
            i_mod,
        );
        let cover_set = valid_covers.entry(id.clone()).or_default();
        for item in &merged_items {
            cover_set.insert(format!("{}:{}", item.site_id, item.media_id));
        }
        all_items.extend(merged_items);
    }

    // Retain only cover_composite_key referencing an existing item in that shelf.
    for shelf in &mut merged_shelves {
        if let Some(ref cover) = shelf.cover_composite_key {
            let ok = valid_covers
                .get(&shelf.id)
                .map(|set| set.contains(cover))
                .unwrap_or(false);
            if !ok {
                shelf.cover_composite_key = None;
            }
        }
    }

    Ok((merged_shelves, all_items))
}

fn merge_single_shelf(
    id: &str,
    local: Option<&ShelfRow>,
    incoming: Option<&ShelfRow>,
    now: i64,
) -> ShelfRow {
    let is_watch_later = id == WATCH_LATER_ID;
    match (local, incoming) {
        (None, None) => ShelfRow {
            id: WATCH_LATER_ID.to_string(),
            name: DEFAULT_WATCH_LATER_NAME.to_string(),
            note: String::new(),
            is_pinned: false,
            is_system: true,
            cover_composite_key: None,
            created_at: now,
            modified_at: now,
            is_hidden: false,
        },
        (Some(s), None) | (None, Some(s)) => {
            let mut out = s.clone();
            if is_watch_later {
                out.is_system = true;
            }
            out
        }
        (Some(l), Some(inc)) => {
            let local_is_pristine_seed = is_watch_later
                && l.note.trim().is_empty()
                && l.cover_composite_key.as_deref().map(|c| c.trim().is_empty()).unwrap_or(true)
                && !l.is_pinned
                && l.name == DEFAULT_WATCH_LATER_NAME;
            let winner = if local_is_pristine_seed || inc.modified_at > l.modified_at {
                inc
            } else {
                l
            };
            let mut out = winner.clone();
            if out.name.trim().is_empty() {
                out.name = DEFAULT_WATCH_LATER_NAME.to_string();
            }
            out.is_system = is_watch_later || l.is_system || inc.is_system;
            out.is_hidden = l.is_hidden || inc.is_hidden;
            out.created_at = min_positive(l.created_at, inc.created_at);
            out.modified_at = l.modified_at.max(inc.modified_at);
            out
        }
    }
}

fn merge_shelf_items(
    local: &[&ShelfItemRow],
    incoming: &[&ShelfItemRow],
    local_shelf_mod: i64,
    incoming_shelf_mod: i64,
) -> Vec<ShelfItemRow> {
    let order_items = |items: &[&ShelfItemRow]| -> (Vec<(String, String)>, HashMap<(String, String), ShelfItemRow>) {
        let mut sorted: Vec<&ShelfItemRow> = items.to_vec();
        sorted.sort_by(|a, b| a.position.cmp(&b.position).then_with(|| a.added_at.cmp(&b.added_at)));
        let mut keys = Vec::new();
        let mut map = HashMap::new();
        for item in sorted {
            let key = (item.site_id.clone(), item.media_id.clone());
            if !map.contains_key(&key) {
                keys.push(key.clone());
                map.insert(key, item.clone());
            }
        }
        (keys, map)
    };
    let (local_keys, mut local_map) = order_items(local);
    let (incoming_keys, mut incoming_map) = order_items(incoming);

    let mut ordered_keys = Vec::new();
    let mut seen = HashSet::new();
    for k in local_keys.into_iter().chain(incoming_keys.into_iter()) {
        if seen.insert(k.clone()) {
            ordered_keys.push(k);
        }
    }

    ordered_keys
        .into_iter()
        .take(MAX_ITEMS_PER_SHELF)
        .enumerate()
        .filter_map(|(pos, key)| {
            let mut resolved = match (local_map.remove(&key), incoming_map.remove(&key)) {
                (Some(l), None) => l,
                (None, Some(i)) => i,
                (Some(l), Some(i)) => {
                    let shelf_cmp = incoming_shelf_mod.cmp(&local_shelf_mod);
                    let recency = if shelf_cmp != std::cmp::Ordering::Equal {
                        shelf_cmp
                    } else {
                        i.added_at.cmp(&l.added_at)
                    };
                    let mut latest = match recency {
                        std::cmp::Ordering::Greater => i.clone(),
                        std::cmp::Ordering::Less => l.clone(),
                        std::cmp::Ordering::Equal => {
                            let mut c = i.clone();
                            c.completed = l.completed || i.completed;
                            c
                        }
                    };
                    let explicit_completion = match (l.completion_changed_at, i.completion_changed_at) {
                        (Some(la), Some(ia)) => {
                            if ia >= la {
                                Some((i.completed, ia))
                            } else {
                                Some((l.completed, la))
                            }
                        }
                        (Some(la), None) => Some((l.completed, la)),
                        (None, Some(ia)) => Some((i.completed, ia)),
                        (None, None) => None,
                    };
                    if let Some((comp, ts)) = explicit_completion {
                        latest.completed = comp;
                        latest.completion_changed_at = Some(ts);
                    }
                    latest.added_at = min_positive(l.added_at, i.added_at);
                    if latest.cover_url.trim().is_empty() {
                        latest.cover_url = if !l.cover_url.trim().is_empty() {
                            l.cover_url.clone()
                        } else {
                            i.cover_url.clone()
                        };
                    }
                    latest.duration_seconds = latest
                        .duration_seconds
                        .or(l.duration_seconds)
                        .or(i.duration_seconds);
                    latest.page_count = latest.page_count.or(l.page_count).or(i.page_count);
                    latest
                }
                (None, None) => return None,
            };
            resolved.position = pos as i64;
            Some(resolved)
        })
        .collect()
}

fn merge_smart_shelves(local: &[SmartShelfRow], incoming: &[SmartShelfRow]) -> Vec<SmartShelfRow> {
    let mut map: HashMap<String, SmartShelfRow> = HashMap::new();
    for s in local.iter().chain(incoming.iter()) {
        if !s.id.trim().is_empty() {
            map.insert(s.id.clone(), s.clone());
        }
    }
    let mut merged: Vec<SmartShelfRow> = map.into_values().collect();
    merged.sort_by(|a, b| {
        b.is_pinned
            .cmp(&a.is_pinned)
            .then_with(|| b.created_at.cmp(&a.created_at))
            .then_with(|| a.id.cmp(&b.id))
    });
    keep_local_first(merged, local, MAX_SMART_SHELVES, |s| s.id.clone())
}

fn merge_page_bookmarks(
    local: &[PageBookmarkRow],
    incoming: &[PageBookmarkRow],
) -> Vec<PageBookmarkRow> {
    let mut map: HashMap<(String, String, i64), PageBookmarkRow> = HashMap::new();
    let mut accept = |b: &PageBookmarkRow, prefer_on_tie: bool| {
        if b.media_id.trim().is_empty() || b.page < 1 {
            return;
        }
        let key = (b.site_id.clone(), b.media_id.clone(), b.page);
        let merged = match map.remove(&key) {
            None => b.clone(),
            Some(prev) => {
                let (mut winner, other) = if is_newer_than(b.created_at, prev.created_at, prefer_on_tie) {
                    (b.clone(), prev)
                } else {
                    (prev, b.clone())
                };
                if winner.note.trim().is_empty() {
                    winner.note = other.note;
                }
                if winner.cover_url.trim().is_empty() {
                    winner.cover_url = other.cover_url;
                }
                winner.total_pages = winner.total_pages.max(other.total_pages);
                winner
            }
        };
        map.insert(key, merged);
    };
    for b in local {
        accept(b, false);
    }
    for b in incoming {
        accept(b, true);
    }
    let mut list: Vec<PageBookmarkRow> = map.into_values().collect();
    list.sort_by(|a, b| b.created_at.cmp(&a.created_at).then_with(|| a.id.cmp(&b.id)));
    let mut used = HashSet::new();
    for b in &mut list {
        b.id = unique_backup_id(&b.id, &mut used);
    }
    keep_local_first(list, local, MAX_PAGE_BOOKMARKS, |b| b.id.clone())
}

fn merge_time_bookmarks(
    local: &[TimeBookmarkRow],
    incoming: &[TimeBookmarkRow],
) -> Vec<TimeBookmarkRow> {
    let mut by_id: HashMap<String, TimeBookmarkRow> = HashMap::new();
    let mut anonymous: Vec<TimeBookmarkRow> = Vec::new();
    let mut accept = |b: &TimeBookmarkRow, prefer_on_tie: bool| {
        if b.media_id.trim().is_empty() || b.position_ms < 0 {
            return;
        }
        let id = b.id.trim();
        if id.is_empty() {
            anonymous.push(b.clone());
            return;
        }
        let merged = match by_id.remove(id) {
            None => b.clone(),
            Some(prev) => {
                let (mut winner, other) = if is_newer_than(b.created_at, prev.created_at, prefer_on_tie) {
                    (b.clone(), prev)
                } else {
                    (prev, b.clone())
                };
                if winner.label.trim().is_empty() {
                    winner.label = other.label;
                }
                if winner.group_name.trim().is_empty() {
                    winner.group_name = other.group_name;
                }
                if winner.cover_url.trim().is_empty() {
                    winner.cover_url = other.cover_url;
                }
                winner.duration_ms = winner.duration_ms.max(other.duration_ms);
                winner
            }
        };
        by_id.insert(id.to_string(), merged);
    };
    for b in local {
        accept(b, false);
    }
    for b in incoming {
        accept(b, true);
    }
    for mut mark in anonymous {
        let dup = by_id.values().any(|e| {
            e.site_id == mark.site_id
                && e.media_id == mark.media_id
                && e.position_ms == mark.position_ms
                && e.label == mark.label
                && e.group_name == mark.group_name
        });
        if !dup {
            let new_id = format!(
                "{}{}",
                raven_crypto::generate_device_id(),
                raven_crypto::generate_device_id()
            );
            mark.id = new_id.clone();
            by_id.insert(new_id, mark);
        }
    }
    let mut list: Vec<TimeBookmarkRow> = by_id.into_values().collect();
    list.sort_by(|a, b| b.created_at.cmp(&a.created_at).then_with(|| a.id.cmp(&b.id)));
    keep_local_first(list, local, MAX_TIME_BOOKMARKS, |b| b.id.clone())
}

fn merge_image_favorites(
    local: &[ImageFavoriteRow],
    incoming: &[ImageFavoriteRow],
) -> Vec<ImageFavoriteRow> {
    let mut by_page: HashMap<(String, String, i64), ImageFavoriteRow> = HashMap::new();
    let mut local_ids: HashSet<String> = HashSet::new();
    for f in local {
        if f.media_id.trim().is_empty() || f.page_index < 0 {
            continue;
        }
        let mut norm = f.clone();
        norm.page_index = norm.page_index.max(1);
        let key = (norm.site_id.clone(), norm.media_id.clone(), norm.page_index);
        if !norm.id.trim().is_empty() {
            local_ids.insert(norm.id.clone());
        }
        by_page.entry(key).or_insert(norm);
    }
    for f in incoming {
        if f.media_id.trim().is_empty() || f.page_index < 0 {
            continue;
        }
        let mut norm = f.clone();
        norm.page_index = norm.page_index.max(1);
        if local_ids.contains(&norm.id) {
            norm.id.clear();
        }
        let key = (norm.site_id.clone(), norm.media_id.clone(), norm.page_index);
        let merged = match by_page.remove(&key) {
            None => norm,
            Some(prev) => {
                let prev_id = prev.id.clone();
                let (mut winner, other) = if is_newer_than(norm.added_at, prev.added_at, true) {
                    (norm, prev)
                } else {
                    (prev, norm)
                };
                if local_ids.contains(&prev_id) {
                    winner.id = prev_id;
                }
                if winner.media_title.trim().is_empty() {
                    winner.media_title = other.media_title;
                }
                if winner.page_url.trim().is_empty() {
                    winner.page_url = other.page_url;
                }
                if winner.image_url.trim().is_empty() {
                    winner.image_url = other.image_url;
                }
                winner
            }
        };
        by_page.insert(key, merged);
    }
    let mut list: Vec<ImageFavoriteRow> = by_page.into_values().collect();
    list.sort_by(|a, b| b.added_at.cmp(&a.added_at).then_with(|| a.id.cmp(&b.id)));
    let mut retained = keep_local_first(list, local, MAX_IMAGE_FAVORITES, |f| {
        (f.site_id.clone(), f.media_id.clone(), f.page_index.max(1))
    });
    let mut used = HashSet::new();
    for f in &mut retained {
        f.id = unique_backup_id(&f.id, &mut used);
    }
    retained
}

fn merge_tag_subscriptions(
    local: &[TagSubscriptionRow],
    incoming: &[TagSubscriptionRow],
) -> Vec<TagSubscriptionRow> {
    let mut by_site: BTreeMap<String, Vec<TagSubscriptionRow>> = BTreeMap::new();
    let mut index_map: HashMap<(String, String, String), usize> = HashMap::new();

    let mut l_sorted: Vec<&TagSubscriptionRow> = local.iter().collect();
    l_sorted.sort_by(|a, b| {
        a.site_id
            .cmp(&b.site_id)
            .then_with(|| a.sort_order.cmp(&b.sort_order))
            .then_with(|| a.created_at.cmp(&b.created_at))
    });
    for s in l_sorted {
        if s.slug.trim().is_empty() {
            continue;
        }
        let key = (s.site_id.clone(), s.slug.clone(), s.scope.clone());
        if !index_map.contains_key(&key) {
            let list = by_site.entry(s.site_id.clone()).or_default();
            index_map.insert(key, list.len());
            list.push(s.clone());
        }
    }

    let mut i_sorted: Vec<&TagSubscriptionRow> = incoming.iter().collect();
    i_sorted.sort_by(|a, b| {
        a.site_id
            .cmp(&b.site_id)
            .then_with(|| a.sort_order.cmp(&b.sort_order))
            .then_with(|| a.created_at.cmp(&b.created_at))
    });
    for s in i_sorted {
        if s.slug.trim().is_empty() {
            continue;
        }
        let key = (s.site_id.clone(), s.slug.clone(), s.scope.clone());
        if let Some(&idx) = index_map.get(&key) {
            if let Some(existing) = by_site.get_mut(&s.site_id).and_then(|l| l.get_mut(idx)) {
                if existing.label.trim().is_empty() || existing.label == existing.slug {
                    existing.label = if s.label.trim().is_empty() {
                        existing.slug.clone()
                    } else {
                        s.label.clone()
                    };
                }
                if existing.url.trim().is_empty() {
                    existing.url = s.url.clone();
                }
                existing.created_at = min_positive(existing.created_at, s.created_at);
                let max_checked = existing.last_checked_at.unwrap_or(0).max(s.last_checked_at.unwrap_or(0));
                existing.last_checked_at = if max_checked > 0 { Some(max_checked) } else { None };
                existing.avg_update_interval_ms = existing.avg_update_interval_ms.or(s.avg_update_interval_ms);
                existing.next_check_after_ms = existing.next_check_after_ms.or(s.next_check_after_ms);
            }
        } else {
            let list = by_site.entry(s.site_id.clone()).or_default();
            index_map.insert(key, list.len());
            list.push(s.clone());
        }
    }

    let mut out = Vec::new();
    for mut list in by_site.into_values() {
        list.truncate(MAX_SUBSCRIPTIONS_PER_SITE);
        for (idx, item) in list.iter_mut().enumerate() {
            item.sort_order = idx as i64;
        }
        out.extend(list);
    }
    out
}

fn merge_series_follows(
    local: &[SeriesFollowRow],
    incoming: &[SeriesFollowRow],
) -> Vec<SeriesFollowRow> {
    let mut map: HashMap<(String, String), SeriesFollowRow> = HashMap::new();
    for f in local {
        if !f.series_id.trim().is_empty() {
            map.insert((f.site_id.clone(), f.series_id.clone()), f.clone());
        }
    }
    for f in incoming {
        if f.series_id.trim().is_empty() {
            continue;
        }
        let key = (f.site_id.clone(), f.series_id.clone());
        if let Some(existing) = map.get_mut(&key) {
            if existing.title.trim().is_empty() {
                existing.title = f.title.clone();
            }
            if existing.url.trim().is_empty() {
                existing.url = f.url.clone();
            }
            if existing.cover_url.trim().is_empty() {
                existing.cover_url = f.cover_url.clone();
            }
            existing.created_at = min_positive(existing.created_at, f.created_at);
            let max_checked = existing.last_checked_at.unwrap_or(0).max(f.last_checked_at.unwrap_or(0));
            existing.last_checked_at = if max_checked > 0 { Some(max_checked) } else { None };
            existing.seen_chapter_ids = merge_json_string_arrays(&existing.seen_chapter_ids, &f.seen_chapter_ids, MAX_INBOX_ITEMS);
            existing.auto_download = existing.auto_download || f.auto_download;
            existing.avg_update_interval_ms = existing.avg_update_interval_ms.or(f.avg_update_interval_ms);
            existing.next_check_after_ms = existing.next_check_after_ms.or(f.next_check_after_ms);
        } else {
            map.insert(key, f.clone());
        }
    }
    let mut by_site: BTreeMap<String, Vec<SeriesFollowRow>> = BTreeMap::new();
    for row in map.into_values() {
        by_site.entry(row.site_id.clone()).or_default().push(row);
    }
    let mut out = Vec::new();
    for mut list in by_site.into_values() {
        list.truncate(MAX_SUBSCRIPTIONS_PER_SITE);
        out.extend(list);
    }
    out
}

fn merge_json_string_arrays(a: &str, b: &str, limit: usize) -> String {
    let parse = |s: &str| -> Vec<String> {
        serde_json::from_str::<Vec<String>>(s).unwrap_or_default()
    };
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for item in parse(a).into_iter().chain(parse(b).into_iter()) {
        if seen.insert(item.clone()) {
            out.push(item);
            if out.len() >= limit {
                break;
            }
        }
    }
    serde_json::to_string(&out).unwrap_or_else(|_| "[]".to_string())
}

fn merge_saved_searches(local: &[SavedSearchRow], incoming: &[SavedSearchRow]) -> Vec<SavedSearchRow> {
    let mut map: HashMap<String, SavedSearchRow> = HashMap::new();
    for s in local {
        if !s.id.trim().is_empty() {
            map.insert(s.id.clone(), s.clone());
        }
    }
    for s in incoming {
        if s.id.trim().is_empty() {
            continue;
        }
        let merged = match map.remove(&s.id) {
            None => s.clone(),
            Some(prev) => {
                let prev_stamp = prev.last_checked_at.unwrap_or(prev.created_at);
                let next_stamp = s.last_checked_at.unwrap_or(s.created_at);
                let mut winner = if next_stamp >= prev_stamp { s.clone() } else { prev.clone() };
                winner.created_at = min_positive(prev.created_at, s.created_at);
                winner.last_checked_at = match (prev.last_checked_at, s.last_checked_at) {
                    (Some(a), Some(b)) => Some(a.max(b)),
                    (Some(a), None) => Some(a),
                    (None, Some(b)) => Some(b),
                    (None, None) => None,
                };
                winner
            }
        };
        map.insert(s.id.clone(), merged);
    }
    let mut list: Vec<SavedSearchRow> = map.into_values().collect();
    list.sort_by(|a, b| b.created_at.cmp(&a.created_at).then_with(|| a.id.cmp(&b.id)));
    keep_local_first(list, local, MAX_SAVED_SEARCHES, |s| s.id.clone())
}

fn merge_update_inbox(local: &[UpdateInboxRow], incoming: &[UpdateInboxRow]) -> Vec<UpdateInboxRow> {
    let mut map: HashMap<(String, String, String, String), UpdateInboxRow> = HashMap::new();
    let mut accept = |e: &UpdateInboxRow, prefer_on_tie: bool| {
        if e.source_id.trim().is_empty() || e.media_id.trim().is_empty() {
            return;
        }
        let key = (e.source_kind.clone(), e.source_id.clone(), e.site_id.clone(), e.media_id.clone());
        let merged = match map.remove(&key) {
            None => e.clone(),
            Some(prev) => {
                let mut winner = if is_newer_than(e.discovered_at, prev.discovered_at, prefer_on_tie) {
                    e.clone()
                } else {
                    prev.clone()
                };
                winner.is_read = prev.is_read || e.is_read;
                winner
            }
        };
        map.insert(key, merged);
    };
    for e in local {
        accept(e, false);
    }
    for e in incoming {
        accept(e, true);
    }
    let mut list: Vec<UpdateInboxRow> = map.into_values().collect();
    list.sort_by(|a, b| b.discovered_at.cmp(&a.discovered_at).then_with(|| a.id.cmp(&b.id)));
    list.truncate(MAX_INBOX_ITEMS);
    let mut used = HashSet::new();
    for item in &mut list {
        item.id = unique_backup_id(&item.id, &mut used);
    }
    list
}

fn merge_blocked_terms(local: &[BlockedTermRow], incoming: &[BlockedTermRow]) -> Vec<BlockedTermRow> {
    let mut map: HashMap<(String, String), BlockedTermRow> = HashMap::new();
    for b in local.iter().chain(incoming.iter()) {
        let normalized = b
            .term
            .split_whitespace()
            .collect::<Vec<_>>()
            .join(" ")
            .to_lowercase();
        if normalized.is_empty() {
            continue;
        }
        let key = (b.site_id.clone(), normalized.clone());
        if let Some(prev) = map.get_mut(&key) {
            prev.created_at = min_positive(prev.created_at, b.created_at);
        } else {
            map.insert(
                key,
                BlockedTermRow {
                    site_id: b.site_id.clone(),
                    term: normalized,
                    created_at: b.created_at,
                },
            );
        }
    }
    let mut by_site: BTreeMap<String, Vec<BlockedTermRow>> = BTreeMap::new();
    for row in map.into_values() {
        by_site.entry(row.site_id.clone()).or_default().push(row);
    }
    let mut out = Vec::new();
    for mut list in by_site.into_values() {
        list.sort_by(|a, b| b.created_at.cmp(&a.created_at).then_with(|| a.term.cmp(&b.term)));
        list.truncate(MAX_BLOCKED_PER_SITE);
        out.extend(list);
    }
    out
}

fn merge_search_history(
    local: &[SearchHistoryRow],
    incoming: &[SearchHistoryRow],
) -> Vec<SearchHistoryRow> {
    let mut map: HashMap<(String, String, String), SearchHistoryRow> = HashMap::new();
    let mut accept = |e: &SearchHistoryRow, prefer_on_tie: bool| {
        let query = e.query.trim();
        if query.is_empty() {
            return;
        }
        let key = (e.site_id.clone(), e.scope.clone(), query.to_string());
        match map.get(&key) {
            Some(prev) if !is_newer_than(e.searched_at, prev.searched_at, prefer_on_tie) => {}
            _ => {
                map.insert(
                    key,
                    SearchHistoryRow {
                        site_id: e.site_id.clone(),
                        query: query.to_string(),
                        scope: e.scope.clone(),
                        searched_at: e.searched_at,
                    },
                );
            }
        }
    };
    for e in local {
        accept(e, false);
    }
    for e in incoming {
        accept(e, true);
    }
    let mut by_site: BTreeMap<String, Vec<SearchHistoryRow>> = BTreeMap::new();
    for row in map.into_values() {
        by_site.entry(row.site_id.clone()).or_default().push(row);
    }
    let mut out = Vec::new();
    for mut list in by_site.into_values() {
        list.sort_by(|a, b| b.searched_at.cmp(&a.searched_at).then_with(|| a.query.cmp(&b.query)));
        list.truncate(MAX_SEARCH_HISTORY_PER_SITE);
        out.extend(list);
    }
    out.sort_by(|a, b| b.searched_at.cmp(&a.searched_at).then_with(|| a.query.cmp(&b.query)));
    out
}

fn merge_playback_preferences(
    local: &[PlaybackPreferencesRow],
    incoming: &[PlaybackPreferencesRow],
) -> Vec<PlaybackPreferencesRow> {
    let mut map: BTreeMap<String, PlaybackPreferencesRow> = BTreeMap::new();
    for p in local.iter().chain(incoming.iter()) {
        map.insert(p.site_id.clone(), p.clone());
    }
    map.into_values().collect()
}

fn merge_reader_preferences(
    local: &[ReaderPreferencesRow],
    incoming: &[ReaderPreferencesRow],
) -> Vec<ReaderPreferencesRow> {
    let mut map: BTreeMap<(String, String), ReaderPreferencesRow> = BTreeMap::new();
    for p in local.iter().chain(incoming.iter()) {
        map.insert((p.site_id.clone(), p.media_id.clone()), p.clone());
    }
    map.into_values().collect()
}

fn merge_custom_tag_translations(
    local: &[TagTranslationRow],
    incoming: &[TagTranslationRow],
) -> Vec<TagTranslationRow> {
    let mut map: HashMap<(String, String), TagTranslationRow> = HashMap::new();
    let mut accept = |e: &TagTranslationRow, prefer_on_tie: bool| {
        let slug = e.raw_slug.trim().to_lowercase();
        let ns = e.namespace.trim().to_lowercase();
        let zh = e.chinese_name.trim();
        if slug.is_empty() || zh.is_empty() {
            return;
        }
        let normalized = TagTranslationRow {
            namespace: ns.clone(),
            raw_slug: slug.clone(),
            source: "USER_CUSTOM".to_string(),
            chinese_name: zh.to_string(),
            intro: e.intro.trim().to_string(),
            updated_at: e.updated_at.max(0),
        };
        let key = (ns, slug);
        match map.get(&key) {
            Some(prev) if !is_newer_than(normalized.updated_at, prev.updated_at, prefer_on_tie) => {}
            _ => {
                map.insert(key, normalized);
            }
        }
    };
    for e in local {
        accept(e, false);
    }
    for e in incoming {
        accept(e, true);
    }
    let mut list: Vec<TagTranslationRow> = map.into_values().collect();
    list.sort_by(|a, b| {
        b.updated_at
            .cmp(&a.updated_at)
            .then_with(|| a.namespace.cmp(&b.namespace))
            .then_with(|| a.raw_slug.cmp(&b.raw_slug))
    });
    keep_local_first(list, local, MAX_CUSTOM_TAG_TRANSLATIONS, |t| {
        (t.namespace.trim().to_lowercase(), t.raw_slug.trim().to_lowercase())
    })
}

#[derive(Hash, PartialEq, Eq)]
struct AnnotationKey {
    site: String,
    book: String,
    chapter: String,
    block: i64,
    start: i64,
    end: i64,
    created: i64,
    legacy_id: Option<i64>,
}

fn annotation_key(a: &NovelAnnotationRow) -> AnnotationKey {
    AnnotationKey {
        site: a.site_id.clone(),
        book: a.media_id.clone(),
        chapter: a.chapter_id.clone(),
        block: a.block_index,
        start: a.start_offset,
        end: a.end_offset,
        created: a.created_at,
        legacy_id: if a.created_at == 0 { Some(a.id) } else { None },
    }
}

fn merge_novel_annotations(
    local: &[NovelAnnotationRow],
    incoming: &[NovelAnnotationRow],
) -> Vec<NovelAnnotationRow> {
    let mut rows: BTreeMap<i64, NovelAnnotationRow> = BTreeMap::new();
    let mut ids: HashMap<AnnotationKey, i64> = HashMap::new();
    let mut next_id: i64 = 1;
    for r in local {
        rows.insert(r.id, r.clone());
        ids.insert(annotation_key(r), r.id);
        if r.id >= next_id {
            next_id = r.id.saturating_add(1);
        }
    }
    for r in incoming {
        let key = annotation_key(r);
        if let Some(&existing_id) = ids.get(&key) {
            if let Some(current) = rows.get(&existing_id) {
                if r.updated_at > current.updated_at {
                    let mut updated = r.clone();
                    updated.id = existing_id;
                    rows.insert(existing_id, updated);
                }
            }
        } else {
            let alloc = if r.id > 0 && !rows.contains_key(&r.id) {
                r.id
            } else {
                while rows.contains_key(&next_id) {
                    next_id = next_id.saturating_add(1);
                }
                let id = next_id;
                next_id = next_id.saturating_add(1);
                id
            };
            let mut inserted = r.clone();
            inserted.id = alloc;
            rows.insert(alloc, inserted);
            if r.created_at > 0 || r.id > 0 {
                ids.insert(key, alloc);
            }
        }
    }
    let mut list: Vec<NovelAnnotationRow> = rows.into_values().collect();
    list.sort_by(|a, b| b.updated_at.cmp(&a.updated_at).then_with(|| a.id.cmp(&b.id)));
    list.truncate(MAX_NOVEL_ANNOTATIONS);
    list
}

fn merge_reading_sessions(
    local: &[ReadingSessionRow],
    incoming: &[ReadingSessionRow],
) -> Vec<ReadingSessionRow> {
    let mut seen = HashSet::new();
    let mut list = Vec::new();
    for s in local.iter().chain(incoming.iter()) {
        let key = (
            s.site_id.clone(),
            s.media_id.clone(),
            s.media_kind.clone(),
            s.started_at,
            s.duration_ms,
            s.pages_read,
        );
        if seen.insert(key) {
            list.push(s.clone());
        }
    }
    list.sort_by(|a, b| b.started_at.cmp(&a.started_at).then_with(|| a.media_id.cmp(&b.media_id)));
    list.truncate(MAX_READING_SESSIONS);
    list
}

fn query_all<T>(
    conn: &Connection,
    sql: &str,
    table: &str,
    mapper: impl FnMut(&rusqlite::Row<'_>) -> rusqlite::Result<T>,
) -> Result<Vec<T>, CoreError> {
    let mut stmt = conn
        .prepare(sql)
        .map_err(|e| CoreError::Database(format!("Failed to prepare snapshot query for `{table}`: {e}")))?;
    let mapped = stmt
        .query_map([], mapper)
        .map_err(|e| CoreError::Database(format!("Failed to query snapshot for `{table}`: {e}")))?;
    collect_rows(mapped, table)
}

fn exec_delete(conn: &Connection, sql: &str, table: &str) -> Result<(), CoreError> {
    conn.execute(sql, [])
        .map_err(|e| CoreError::Database(format!("Failed to clear `{table}` during merge: {e}")))?;
    Ok(())
}
