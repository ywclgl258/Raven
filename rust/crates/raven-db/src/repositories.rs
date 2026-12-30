use raven_model::CoreError;
use rusqlite::{params, params_from_iter, types::Value, Connection};
use serde::{Deserialize, Serialize};

use crate::collections::Visibility;
use crate::events::DbTable;
use crate::schema;
use crate::RavenDb;

pub const MAX_WATCH_HISTORY_PER_SITE: usize = 500;
pub const MAX_READING_HISTORY_PER_SITE: usize = 500;
pub const MAX_SEARCH_HISTORY_PER_SITE: usize = 30;
pub const MAX_FEED_EVENTS: usize = 20_000;
pub const MAX_IMAGE_FAVORITES: usize = 20_000;

// ---------------------------------------------------------------------------
// Row models matching exact v20 schema columns
// ---------------------------------------------------------------------------

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct WatchProgressRow {
    pub site_id: String,
    pub media_id: String,
    pub url: String,
    pub title: String,
    pub cover_url: String,
    pub position_ms: i64,
    pub duration_ms: i64,
    pub updated_at: i64,
    pub completed: bool,
    pub quality: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct ReadingProgressRow {
    pub site_id: String,
    pub media_id: String,
    pub url: String,
    pub title: String,
    pub cover_url: String,
    pub kind: String,
    pub current_page: i64,
    pub total_pages: i64,
    pub scroll_offset_px: i64,
    pub updated_at: i64,
    pub completed: bool,
    pub series_id: Option<String>,
    pub series_title: Option<String>,
    pub series_url: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct FavoriteRow {
    pub site_id: String,
    pub kind: String,
    pub target_id: String,
    pub title: String,
    pub url: String,
    pub cover_url: String,
    pub added_at: i64,
    pub extra: String,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct FavoriteFolderRow {
    pub id: String,
    pub name: String,
    pub position: i64,
    pub created_at: i64,
    pub updated_at: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct FavoriteFolderItemRow {
    pub folder_id: String,
    pub site_id: String,
    pub kind: String,
    pub target_id: String,
    pub added_at: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct MediaLikeRow {
    pub site_id: String,
    pub media_id: String,
    pub kind: String,
    pub title: String,
    pub url: String,
    pub cover_url: String,
    pub author_name: String,
    pub tags_json: String,
    pub liked_at: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct ShelfRow {
    pub id: String,
    pub name: String,
    pub note: String,
    pub is_pinned: bool,
    pub is_system: bool,
    pub cover_composite_key: Option<String>,
    pub created_at: i64,
    pub modified_at: i64,
    pub is_hidden: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct ShelfItemRow {
    pub shelf_id: String,
    pub site_id: String,
    pub media_id: String,
    pub url: String,
    pub kind: String,
    pub title: String,
    pub cover_url: String,
    pub position: i64,
    pub added_at: i64,
    pub completed: bool,
    pub duration_seconds: Option<i64>,
    pub page_count: Option<i64>,
    pub completion_changed_at: Option<i64>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct SmartShelfRow {
    pub id: String,
    pub name: String,
    pub rule: String,
    pub media_kind_filter: Option<String>,
    pub site_id_filter: Option<String>,
    pub is_pinned: bool,
    pub created_at: i64,
    pub filter_json: String,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct PageBookmarkRow {
    pub id: String,
    pub site_id: String,
    pub media_id: String,
    pub url: String,
    pub title: String,
    pub cover_url: String,
    pub page: i64,
    pub total_pages: i64,
    pub scroll_offset_px: i64,
    pub note: String,
    pub created_at: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct TimeBookmarkRow {
    pub id: String,
    pub site_id: String,
    pub media_id: String,
    pub url: String,
    pub title: String,
    pub cover_url: String,
    pub position_ms: i64,
    pub duration_ms: i64,
    pub label: String,
    pub group_name: String,
    pub created_at: i64,
    pub end_position_ms: Option<i64>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct ImageFavoriteRow {
    pub id: String,
    pub site_id: String,
    pub media_id: String,
    pub media_title: String,
    pub page_url: String,
    pub image_url: String,
    pub page_index: i64,
    pub added_at: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct SearchHistoryRow {
    pub site_id: String,
    pub query: String,
    pub scope: String,
    pub searched_at: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct TagSubscriptionRow {
    pub site_id: String,
    pub slug: String,
    pub label: String,
    pub url: String,
    pub scope: String,
    pub sort_order: i64,
    pub created_at: i64,
    pub last_checked_at: Option<i64>,
    pub avg_update_interval_ms: Option<i64>,
    pub next_check_after_ms: Option<i64>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct SeriesFollowRow {
    pub site_id: String,
    pub series_id: String,
    pub title: String,
    pub url: String,
    pub cover_url: String,
    pub created_at: i64,
    pub last_checked_at: Option<i64>,
    pub seen_chapter_ids: String,
    pub auto_download: bool,
    pub avg_update_interval_ms: Option<i64>,
    pub next_check_after_ms: Option<i64>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct SavedSearchRow {
    pub id: String,
    pub name: String,
    pub query: String,
    pub scope: String,
    pub site_ids: String,
    pub media_kind: Option<String>,
    pub sort: String,
    pub language: String,
    pub filters: String,
    pub created_at: i64,
    pub last_checked_at: Option<i64>,
    pub baseline_site_ids: String,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct UpdateInboxRow {
    pub id: String,
    pub source_kind: String,
    pub source_id: String,
    pub source_label: String,
    pub site_id: String,
    pub media_id: String,
    pub item_json: String,
    pub discovered_at: i64,
    pub is_read: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct BlockedTermRow {
    pub site_id: String,
    pub term: String,
    pub created_at: i64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct PlaybackPreferencesRow {
    pub site_id: String,
    pub default_speed: f64,
    pub long_press_speed: f64,
    pub seek_step_seconds: i64,
    pub gesture_sensitivity_seconds: i64,
    pub preferred_quality: String,
    pub auto_fullscreen: bool,
    pub auto_download: bool,
    pub subtitle_offset_ms: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct ReaderPreferencesRow {
    pub site_id: String,
    pub media_id: String,
    pub mode: String,
    pub fit: String,
    pub start_position: String,
    pub crop_percent: i64,
    pub combine_cover: bool,
    pub prefer_original_images: bool,
    pub volume_key_paging: bool,
    pub reverse_volume_keys: bool,
    pub keep_screen_on: bool,
    pub brightness_percent: i64,
    pub color_filter: String,
    pub color_filter_intensity: i64,
    pub auto_trim_margins: bool,
    pub auto_scroll_speed_dp: i64,
    pub spread_page_offset: i64,
    pub spread_solo_wide_pages: bool,
    pub spread_page_shift: i64,
    pub tap_zone_preset: String,
    pub strip_page_gap_dp: i64,
    pub smart_edge_background: bool,
    pub auto_webtoon_detect: bool,
    pub background_palette: String,
    pub page_animation: String,
    pub tap_zone_actions: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct TagTranslationRow {
    pub namespace: String,
    pub raw_slug: String,
    pub source: String,
    pub chinese_name: String,
    pub intro: String,
    pub updated_at: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct NovelAnnotationRow {
    pub id: i64,
    pub site_id: String,
    pub media_id: String,
    pub chapter_id: String,
    pub chapter_title: String,
    pub chapter_index: i64,
    pub block_index: i64,
    pub start_offset: i64,
    pub end_offset: i64,
    pub text_excerpt: Option<String>,
    pub note: Option<String>,
    pub color: Option<String>,
    pub created_at: i64,
    pub updated_at: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct ReadingSessionRow {
    pub id: i64,
    pub site_id: String,
    pub media_id: String,
    pub media_title: String,
    pub media_kind: String,
    pub started_at: i64,
    pub duration_ms: i64,
    pub pages_read: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct FeedEventRow {
    pub id: i64,
    pub site_id: String,
    pub media_id: String,
    pub event_type: String,
    pub occurred_at: i64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct DownloadItemRow {
    pub id: String,
    pub site_id: String,
    pub media_id: String,
    pub url: String,
    pub title: String,
    pub cover_url: String,
    pub kind: String,
    pub status: String,
    pub quality: Option<String>,
    pub group_name: String,
    pub progress_fraction: f64,
    pub completed_units: i64,
    pub total_units: i64,
    pub downloaded_bytes: i64,
    pub total_bytes: Option<i64>,
    pub selected_pages: String,
    pub error_category: Option<String>,
    pub error_message: Option<String>,
    pub retry_at_epoch_ms: Option<i64>,
    pub priority: i64,
    pub storage_location: String,
    pub local_path: Option<String>,
    pub created_at: i64,
    pub updated_at: i64,
    pub pinned_keep: bool,
    pub is_site_download: Option<bool>,
    pub tags_json: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct LibrarySearchHit {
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

// ---------------------------------------------------------------------------
// Completion policy helpers (verbatim parity with v1 CompletionPolicy.kt)
// ---------------------------------------------------------------------------

pub(crate) fn resolve_watch_progress(mut row: WatchProgressRow) -> WatchProgressRow {
    row.position_ms = row.position_ms.max(0);
    row.duration_ms = row.duration_ms.max(0);
    let is_audio = raven_library::is_audio_track(row.quality.as_deref());
    row.completed = raven_library::watch_done(row.position_ms, row.duration_ms, row.completed, is_audio);
    row
}

pub(crate) fn resolve_reading_progress(mut row: ReadingProgressRow) -> ReadingProgressRow {
    row.total_pages = row.total_pages.max(0);
    row.current_page = if row.total_pages > 0 {
        row.current_page.clamp(1, row.total_pages)
    } else {
        row.current_page.max(1)
    };
    row.completed = raven_library::reading_done(row.current_page, row.total_pages, row.completed);
    row
}

// ---------------------------------------------------------------------------
// FTS4 query sanitization (mirrors v1 LibraryFtsDao.kt)
// ---------------------------------------------------------------------------

/// Converts arbitrary user text (including CJK, quotes, hyphens, and FTS operators)
/// into a safe SQLite FTS4 prefix MATCH expression targeting `search_text`.
pub fn sanitize_fts4_prefix_query(raw: &str) -> Option<String> {
    let fragment: String = raw.trim().chars().take(256).collect();
    let mut tokens = Vec::new();
    let mut current = String::new();

    for ch in fragment.chars() {
        if ch.is_alphanumeric() {
            current.extend(ch.to_lowercase());
        } else if !current.is_empty() {
            tokens.push(format!("search_text:{}*", current));
            current.clear();
            if tokens.len() >= 16 {
                break;
            }
        }
    }
    if !current.is_empty() && tokens.len() < 16 {
        tokens.push(format!("search_text:{}*", current));
    }

    if tokens.is_empty() {
        None
    } else {
        Some(tokens.join(" "))
    }
}

// ---------------------------------------------------------------------------
// Repository methods on RavenDb
// ---------------------------------------------------------------------------

impl RavenDb {
    // ---- Watch progress ----

    pub fn upsert_watch_progress(
        &self,
        row: &WatchProgressRow,
        bypass_incognito: bool,
    ) -> Result<bool, CoreError> {
        if self.should_block_write(&row.site_id, bypass_incognito)? {
            return Ok(false);
        }
        let resolved = resolve_watch_progress(row.clone());
        {
            let mut conn = self.lock_conn()?;
            let tx = conn
                .transaction()
                .map_err(|e| CoreError::Database(format!("Failed to begin watch tx: {e}")))?;
            tx.execute(
                "INSERT INTO watch_progress
                 (site_id, media_id, url, title, cover_url, position_ms, duration_ms, updated_at, completed, quality)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)
                 ON CONFLICT(site_id, media_id) DO UPDATE SET
                   url = excluded.url,
                   title = excluded.title,
                   cover_url = excluded.cover_url,
                   position_ms = excluded.position_ms,
                   duration_ms = excluded.duration_ms,
                   updated_at = excluded.updated_at,
                   completed = excluded.completed,
                   quality = excluded.quality",
                params![
                    resolved.site_id,
                    resolved.media_id,
                    resolved.url,
                    resolved.title,
                    resolved.cover_url,
                    resolved.position_ms,
                    resolved.duration_ms,
                    resolved.updated_at,
                    resolved.completed,
                    resolved.quality,
                ],
            )
            .map_err(|e| CoreError::Database(format!("Failed to upsert watch_progress: {e}")))?;
            prune_watch_progress_conn(&tx, &resolved.site_id, MAX_WATCH_HISTORY_PER_SITE)?;
            tx.commit()
                .map_err(|e| CoreError::Database(format!("Failed to commit watch tx: {e}")))?;
        }
        self.emit_invalidation(vec![DbTable::WatchProgress, DbTable::LibrarySearchFts]);
        Ok(true)
    }

    pub fn list_watch_progress(
        &self,
        site_id: Option<&str>,
        limit: usize,
    ) -> Result<Vec<WatchProgressRow>, CoreError> {
        let privacy = self.lock_privacy()?.clone();
        let conn = self.lock_conn()?;
        let rows = match site_id {
            Some(site) => {
                if !privacy.allows_site(site) {
                    return Ok(Vec::new());
                }
                let mut stmt = conn
                    .prepare(
                        "SELECT site_id, media_id, url, title, cover_url, position_ms, duration_ms, updated_at, completed, quality
                         FROM watch_progress WHERE site_id = ?1 ORDER BY updated_at DESC, media_id ASC LIMIT ?2",
                    )
                    .map_err(|e| CoreError::Database(format!("Failed to prepare watch query: {e}")))?;
                let mapped = stmt
                    .query_map(params![site, limit as i64], read_watch_progress_row)
                    .map_err(|e| CoreError::Database(format!("Failed to query watch_progress: {e}")))?;
                collect_rows(mapped, "watch_progress")?
            }
            None => {
                let mut stmt = conn
                    .prepare(
                        "SELECT site_id, media_id, url, title, cover_url, position_ms, duration_ms, updated_at, completed, quality
                         FROM watch_progress ORDER BY updated_at DESC, media_id ASC",
                    )
                    .map_err(|e| CoreError::Database(format!("Failed to prepare watch query: {e}")))?;
                let mapped = stmt
                    .query_map([], read_watch_progress_row)
                    .map_err(|e| CoreError::Database(format!("Failed to query watch_progress: {e}")))?;
                let mut filtered = privacy.filter_sites(collect_rows(mapped, "watch_progress")?, |r| &r.site_id);
                filtered.truncate(limit);
                filtered
            }
        };
        Ok(rows)
    }

    pub fn delete_watch_progress(&self, site_id: &str, media_id: &str) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            conn.execute(
                "DELETE FROM watch_progress WHERE site_id = ?1 AND media_id = ?2",
                params![site_id, media_id],
            )
            .map_err(|e| CoreError::Database(format!("Failed to delete watch_progress: {e}")))?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::WatchProgress, DbTable::LibrarySearchFts]);
        }
        Ok(changed)
    }

    pub fn prune_watch_progress_site(&self, site_id: &str, limit: usize) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            prune_watch_progress_conn(&conn, site_id, limit)?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::WatchProgress, DbTable::LibrarySearchFts]);
        }
        Ok(changed)
    }

    // ---- Reading progress ----

    pub fn upsert_reading_progress(
        &self,
        row: &ReadingProgressRow,
        bypass_incognito: bool,
    ) -> Result<bool, CoreError> {
        {
            let mut conn = self.lock_conn()?;
            if self.should_block_write(&row.site_id, bypass_incognito)? {
                return Ok(false);
            }
            write_reading_progress(&mut conn, &resolve_reading_progress(row.clone()))?;
        }
        self.emit_invalidation(vec![DbTable::ReadingProgress, DbTable::LibrarySearchFts]);
        Ok(true)
    }

    pub fn delete_reading_progress(&self, site_id: &str, media_id: &str) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            conn.execute(
                "DELETE FROM reading_progress WHERE site_id = ?1 AND media_id = ?2",
                params![site_id, media_id],
            )
            .map_err(|e| CoreError::Database(format!("Failed to delete reading_progress: {e}")))?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::ReadingProgress, DbTable::LibrarySearchFts]);
        }
        Ok(changed)
    }

    // ---- Favorites, folders, and likes ----

    pub fn upsert_favorite(&self, row: &FavoriteRow) -> Result<(), CoreError> {
        {
            let conn = self.lock_conn()?;
            if !self.allows_work(&conn, &row.site_id, &row.target_id)? {
                return Err(CoreError::Database("收藏不可用".into()));
            }
            write_favorite(&conn, row)?;
        }
        self.emit_invalidation(vec![DbTable::Favorites, DbTable::LibrarySearchFts]);
        Ok(())
    }

    pub fn list_favorites(
        &self,
        site_id: Option<&str>,
        kind: Option<&str>,
    ) -> Result<Vec<FavoriteRow>, CoreError> {
        let conn = self.lock_conn()?;
        let visibility = Visibility::load(&conn, self.lock_privacy()?.clone())?;
        visible_favorites(&conn, &visibility, site_id, kind)
    }

    pub fn delete_favorite(
        &self,
        site_id: &str,
        kind: &str,
        target_id: &str,
    ) -> Result<usize, CoreError> {
        self.delete_favorite_and_link(site_id, kind, target_id).map(|(count, _)| count)
    }

    pub fn delete_favorite_and_link(
        &self,
        site_id: &str,
        kind: &str,
        target_id: &str,
    ) -> Result<(usize, Option<String>), CoreError> {
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction().map_err(crate::collections::database)?;
        if !self.allows_work(&tx, site_id, target_id)? {
            return Ok((0, None));
        }
        let changed = tx
            .execute(
                "DELETE FROM favorites WHERE site_id = ?1 AND kind = ?2 AND target_id = ?3",
                params![site_id, kind, target_id],
            )
            .map_err(crate::collections::database)?;
        if changed == 0 {
            return Ok((0, None));
        }
        let detached = tx
            .execute(
                "DELETE FROM shelf_items WHERE site_id=?1 AND kind=?2 AND media_id=?3",
                params![site_id, kind, target_id],
            )
            .map_err(crate::collections::database)?;
        let release = if site_id == "local" && kind == "COMIC" {
            crate::library::unlink_book(&tx, target_id)?
        } else {
            None
        };
        tx.commit().map_err(crate::collections::database)?;
        let mut tables = vec![
            DbTable::Favorites,
            DbTable::FavoriteFolderItems,
            DbTable::LibrarySearchFts,
        ];
        if detached > 0 {
            tables.push(DbTable::ShelfItems);
        }
        self.emit_invalidation(tables);
        Ok((changed, release))
    }

    pub fn upsert_favorite_folder(&self, row: &FavoriteFolderRow) -> Result<(), CoreError> {
        {
            let conn = self.lock_conn()?;
            conn.execute(
                "INSERT INTO favorite_folders (id, name, position, created_at, updated_at)
                 VALUES (?1, ?2, ?3, ?4, ?5)
                 ON CONFLICT(id) DO UPDATE SET
                   name = excluded.name,
                   position = excluded.position,
                   updated_at = excluded.updated_at",
                params![row.id, row.name, row.position, row.created_at, row.updated_at],
            )
            .map_err(|e| CoreError::Database(format!("Failed to upsert favorite_folder: {e}")))?;
        }
        self.emit_invalidation(vec![DbTable::FavoriteFolders]);
        Ok(())
    }

    pub fn list_favorite_folders(&self) -> Result<Vec<FavoriteFolderRow>, CoreError> {
        let conn = self.lock_conn()?;
        let mut stmt = conn
            .prepare(
                "SELECT id, name, position, created_at, updated_at
                 FROM favorite_folders ORDER BY position ASC, created_at ASC",
            )
            .map_err(|e| CoreError::Database(format!("Failed to prepare folders query: {e}")))?;
        let mapped = stmt
            .query_map([], |row| {
                Ok(FavoriteFolderRow {
                    id: row.get(0)?,
                    name: row.get(1)?,
                    position: row.get(2)?,
                    created_at: row.get(3)?,
                    updated_at: row.get(4)?,
                })
            })
            .map_err(|e| CoreError::Database(format!("Failed to query favorite_folders: {e}")))?;
        collect_rows(mapped, "favorite_folders")
    }

    pub fn delete_favorite_folder(&self, id: &str) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            conn.execute("DELETE FROM favorite_folders WHERE id = ?1", params![id])
                .map_err(|e| CoreError::Database(format!("Failed to delete favorite_folder: {e}")))?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::FavoriteFolders, DbTable::FavoriteFolderItems]);
        }
        Ok(changed)
    }

    pub fn add_favorite_folder_item(&self, row: &FavoriteFolderItemRow) -> Result<(), CoreError> {
        {
            let conn = self.lock_conn()?;
            conn.execute(
                "INSERT INTO favorite_folder_items (folder_id, site_id, kind, target_id, added_at)
                 VALUES (?1, ?2, ?3, ?4, ?5)
                 ON CONFLICT(folder_id, site_id, kind, target_id) DO UPDATE SET
                   added_at = excluded.added_at",
                params![row.folder_id, row.site_id, row.kind, row.target_id, row.added_at],
            )
            .map_err(|e| CoreError::Database(format!("Failed to add favorite_folder_item: {e}")))?;
        }
        self.emit_invalidation(vec![DbTable::FavoriteFolderItems]);
        Ok(())
    }

    pub fn remove_favorite_folder_item(
        &self,
        folder_id: &str,
        site_id: &str,
        kind: &str,
        target_id: &str,
    ) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            conn.execute(
                "DELETE FROM favorite_folder_items
                 WHERE folder_id = ?1 AND site_id = ?2 AND kind = ?3 AND target_id = ?4",
                params![folder_id, site_id, kind, target_id],
            )
            .map_err(|e| CoreError::Database(format!("Failed to remove favorite_folder_item: {e}")))?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::FavoriteFolderItems]);
        }
        Ok(changed)
    }

    pub fn upsert_media_like(
        &self,
        row: &MediaLikeRow,
        bypass_incognito: bool,
    ) -> Result<bool, CoreError> {
        if self.should_block_write(&row.site_id, bypass_incognito)? {
            return Ok(false);
        }
        {
            let conn = self.lock_conn()?;
            conn.execute(
                "INSERT INTO media_likes
                 (site_id, media_id, kind, title, url, cover_url, author_name, tags_json, liked_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)
                 ON CONFLICT(site_id, media_id) DO UPDATE SET
                   kind = excluded.kind,
                   title = excluded.title,
                   url = excluded.url,
                   cover_url = excluded.cover_url,
                   author_name = excluded.author_name,
                   tags_json = excluded.tags_json,
                   liked_at = excluded.liked_at",
                params![
                    row.site_id,
                    row.media_id,
                    row.kind,
                    row.title,
                    row.url,
                    row.cover_url,
                    row.author_name,
                    row.tags_json,
                    row.liked_at,
                ],
            )
            .map_err(|e| CoreError::Database(format!("Failed to upsert media_like: {e}")))?;
        }
        self.emit_invalidation(vec![DbTable::MediaLikes, DbTable::LibrarySearchFts]);
        Ok(true)
    }

    pub fn list_media_likes(&self, site_id: Option<&str>) -> Result<Vec<MediaLikeRow>, CoreError> {
        let privacy = self.lock_privacy()?.clone();
        let conn = self.lock_conn()?;
        let rows = match site_id {
            Some(site) => {
                if !privacy.allows_site(site) {
                    return Ok(Vec::new());
                }
                let mut stmt = conn
                    .prepare(
                        "SELECT site_id, media_id, kind, title, url, cover_url, author_name, tags_json, liked_at
                         FROM media_likes WHERE site_id = ?1 ORDER BY liked_at DESC",
                    )
                    .map_err(|e| CoreError::Database(format!("Failed to prepare likes query: {e}")))?;
                let mapped = stmt
                    .query_map(params![site], read_media_like_row)
                    .map_err(|e| CoreError::Database(format!("Failed to query media_likes: {e}")))?;
                collect_rows(mapped, "media_likes")?
            }
            None => {
                let mut stmt = conn
                    .prepare(
                        "SELECT site_id, media_id, kind, title, url, cover_url, author_name, tags_json, liked_at
                         FROM media_likes ORDER BY liked_at DESC",
                    )
                    .map_err(|e| CoreError::Database(format!("Failed to prepare likes query: {e}")))?;
                let mapped = stmt
                    .query_map([], read_media_like_row)
                    .map_err(|e| CoreError::Database(format!("Failed to query media_likes: {e}")))?;
                privacy.filter_sites(collect_rows(mapped, "media_likes")?, |r| &r.site_id)
            }
        };
        Ok(rows)
    }

    pub fn delete_media_like(&self, site_id: &str, media_id: &str) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            conn.execute(
                "DELETE FROM media_likes WHERE site_id = ?1 AND media_id = ?2",
                params![site_id, media_id],
            )
            .map_err(|e| CoreError::Database(format!("Failed to delete media_like: {e}")))?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::MediaLikes, DbTable::LibrarySearchFts]);
        }
        Ok(changed)
    }

    // ---- Shelves and shelf items (protecting system shelf `watch-later`) ----

    pub fn create_shelf(&self, row: &ShelfRow) -> Result<(), CoreError> {
        let is_system = row.is_system || row.id == schema::WATCH_LATER_ID;
        {
            let conn = self.lock_conn()?;
            conn.execute(
                "INSERT INTO shelves
                 (id, name, note, is_pinned, is_system, cover_composite_key, created_at, modified_at, is_hidden)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)
                 ON CONFLICT(id) DO UPDATE SET
                   name = excluded.name,
                   note = excluded.note,
                   is_pinned = excluded.is_pinned,
                   is_system = CASE WHEN shelves.is_system = 1 OR excluded.id = 'watch-later' THEN 1 ELSE excluded.is_system END,
                   cover_composite_key = excluded.cover_composite_key,
                   modified_at = excluded.modified_at,
                   is_hidden = excluded.is_hidden",
                params![
                    row.id,
                    row.name,
                    row.note,
                    row.is_pinned,
                    is_system,
                    row.cover_composite_key,
                    row.created_at,
                    row.modified_at,
                    row.is_hidden,
                ],
            )
            .map_err(|e| CoreError::Database(format!("Failed to create shelf: {e}")))?;
        }
        self.emit_invalidation(vec![DbTable::Shelves, DbTable::LibrarySearchFts]);
        Ok(())
    }

    pub fn rename_shelf(&self, id: &str, new_name: &str, modified_at: i64) -> Result<(), CoreError> {
        let trimmed = new_name.trim();
        if trimmed.is_empty() {
            return Err(CoreError::Database("Shelf name must not be empty".to_string()));
        }
        {
            let conn = self.lock_conn()?;
            ensure_shelf_mutable(&conn, id, "rename")?;
            let changed = conn
                .execute(
                    "UPDATE shelves SET name = ?1, modified_at = ?2 WHERE id = ?3 AND is_system = 0",
                    params![trimmed, modified_at, id],
                )
                .map_err(|e| CoreError::Database(format!("Failed to rename shelf: {e}")))?;
            if changed == 0 {
                return Err(CoreError::Database(format!("Shelf `{id}` not found")));
            }
        }
        self.emit_invalidation(vec![DbTable::Shelves, DbTable::LibrarySearchFts]);
        Ok(())
    }

    pub fn delete_shelf(&self, id: &str) -> Result<(), CoreError> {
        if !self.delete_library_shelf(id)? {
            let conn = self.lock_conn()?;
            ensure_shelf_mutable(&conn, id, "delete")?;
            return Err(CoreError::Database(format!("Shelf `{id}` not found")));
        }
        Ok(())
    }

    pub fn delete_library_shelf(&self, id: &str) -> Result<bool, CoreError> {
        let conn = self.lock_conn()?;
        if id == schema::WATCH_LATER_ID || !self.lock_privacy()?.allows_shelf(id) {
            return Ok(false);
        }
        let changed = conn
            .execute(
                "DELETE FROM shelves WHERE id = ?1 AND is_system = 0 AND is_hidden = 0",
                [id],
            )
            .map_err(crate::collections::database)?;
        if changed > 0 {
            self.emit_invalidation(vec![
                DbTable::Shelves,
                DbTable::ShelfItems,
                DbTable::LibrarySearchFts,
            ]);
        }
        Ok(changed > 0)
    }

    pub fn list_shelves(&self) -> Result<Vec<ShelfRow>, CoreError> {
        let privacy = self.lock_privacy()?.clone();
        let conn = self.lock_conn()?;
        let mut stmt = conn
            .prepare(
                "SELECT id, name, note, is_pinned, is_system, cover_composite_key, created_at, modified_at, is_hidden
                 FROM shelves ORDER BY is_pinned DESC, modified_at DESC",
            )
            .map_err(|e| CoreError::Database(format!("Failed to prepare shelves query: {e}")))?;
        let mapped = stmt
            .query_map([], read_shelf_row)
            .map_err(|e| CoreError::Database(format!("Failed to query shelves: {e}")))?;
        let rows = collect_rows(mapped, "shelves")?;
        if privacy.is_restoring() {
            return Ok(rows);
        }
        Ok(rows
            .into_iter()
            .filter(|shelf| !shelf.is_hidden && privacy.allows_shelf(&shelf.id))
            .collect())
    }

    pub fn upsert_shelf_item(&self, row: &ShelfItemRow) -> Result<(), CoreError> {
        {
            let conn = self.lock_conn()?;
            conn.execute(
                "INSERT INTO shelf_items
                 (shelf_id, site_id, media_id, url, kind, title, cover_url, position, added_at, completed, duration_seconds, page_count, completion_changed_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)
                 ON CONFLICT(shelf_id, site_id, media_id) DO UPDATE SET
                   url = excluded.url,
                   kind = excluded.kind,
                   title = excluded.title,
                   cover_url = excluded.cover_url,
                   position = excluded.position,
                   added_at = excluded.added_at,
                   completed = excluded.completed,
                   duration_seconds = excluded.duration_seconds,
                   page_count = excluded.page_count,
                   completion_changed_at = excluded.completion_changed_at",
                params![
                    row.shelf_id,
                    row.site_id,
                    row.media_id,
                    row.url,
                    row.kind,
                    row.title,
                    row.cover_url,
                    row.position,
                    row.added_at,
                    row.completed,
                    row.duration_seconds,
                    row.page_count,
                    row.completion_changed_at,
                ],
            )
            .map_err(|e| CoreError::Database(format!("Failed to upsert shelf_item: {e}")))?;
        }
        self.emit_invalidation(vec![DbTable::ShelfItems, DbTable::LibrarySearchFts]);
        Ok(())
    }

    pub fn list_shelf_items(&self, shelf_id: &str) -> Result<Vec<ShelfItemRow>, CoreError> {
        let conn = self.lock_conn()?;
        let visibility = Visibility::load(&conn, self.lock_privacy()?.clone())?;
        if !visibility.privacy.allows_shelf(shelf_id) {
            return Ok(Vec::new());
        }
        let mut stmt = conn
            .prepare(
                "SELECT shelf_id, site_id, media_id, url, kind, title, cover_url, position, added_at, completed, duration_seconds, page_count, completion_changed_at
                 FROM shelf_items WHERE shelf_id = ?1 ORDER BY position ASC, added_at ASC",
            )
            .map_err(|e| CoreError::Database(format!("Failed to prepare shelf_items query: {e}")))?;
        let mapped = stmt
            .query_map(params![shelf_id], read_shelf_item_row)
            .map_err(|e| CoreError::Database(format!("Failed to query shelf_items: {e}")))?;
        Ok(collect_rows(mapped, "shelf_items")?.into_iter()
            .filter(|row| visibility.allows(&row.site_id, &row.media_id))
            .collect())
    }

    pub fn delete_shelf_item(
        &self,
        shelf_id: &str,
        site_id: &str,
        media_id: &str,
    ) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            conn.execute(
                "DELETE FROM shelf_items WHERE shelf_id = ?1 AND site_id = ?2 AND media_id = ?3",
                params![shelf_id, site_id, media_id],
            )
            .map_err(|e| CoreError::Database(format!("Failed to delete shelf_item: {e}")))?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::ShelfItems, DbTable::LibrarySearchFts]);
        }
        Ok(changed)
    }

    // ---- Bookmarks ----

    pub fn upsert_page_bookmark(&self, row: &PageBookmarkRow) -> Result<(), CoreError> {
        {
            let conn = self.lock_conn()?;
            conn.execute(
                "INSERT INTO page_bookmarks
                 (id, site_id, media_id, url, title, cover_url, page, total_pages, scroll_offset_px, note, created_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)
                 ON CONFLICT(id) DO UPDATE SET
                   url = excluded.url,
                   title = excluded.title,
                   cover_url = excluded.cover_url,
                   page = excluded.page,
                   total_pages = excluded.total_pages,
                   scroll_offset_px = excluded.scroll_offset_px,
                   note = excluded.note,
                   created_at = excluded.created_at",
                params![
                    row.id,
                    row.site_id,
                    row.media_id,
                    row.url,
                    row.title,
                    row.cover_url,
                    row.page,
                    row.total_pages,
                    row.scroll_offset_px,
                    row.note,
                    row.created_at,
                ],
            )
            .map_err(|e| CoreError::Database(format!("Failed to upsert page_bookmark: {e}")))?;
        }
        self.emit_invalidation(vec![DbTable::PageBookmarks, DbTable::LibrarySearchFts]);
        Ok(())
    }

    pub fn list_page_bookmarks(
        &self,
        site_id: &str,
        media_id: &str,
    ) -> Result<Vec<PageBookmarkRow>, CoreError> {
        let privacy = self.lock_privacy()?.clone();
        if !privacy.allows_site(site_id) {
            return Ok(Vec::new());
        }
        let conn = self.lock_conn()?;
        let mut stmt = conn
            .prepare(
                "SELECT id, site_id, media_id, url, title, cover_url, page, total_pages, scroll_offset_px, note, created_at
                 FROM page_bookmarks WHERE site_id = ?1 AND media_id = ?2 ORDER BY page ASC",
            )
            .map_err(|e| CoreError::Database(format!("Failed to prepare page_bookmarks query: {e}")))?;
        let mapped = stmt
            .query_map(params![site_id, media_id], read_page_bookmark_row)
            .map_err(|e| CoreError::Database(format!("Failed to query page_bookmarks: {e}")))?;
        collect_rows(mapped, "page_bookmarks")
    }

    pub fn delete_page_bookmark(&self, id: &str) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            conn.execute("DELETE FROM page_bookmarks WHERE id = ?1", params![id])
                .map_err(|e| CoreError::Database(format!("Failed to delete page_bookmark: {e}")))?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::PageBookmarks, DbTable::LibrarySearchFts]);
        }
        Ok(changed)
    }

    pub fn upsert_time_bookmark(&self, row: &TimeBookmarkRow) -> Result<(), CoreError> {
        {
            let conn = self.lock_conn()?;
            conn.execute(
                "INSERT INTO time_bookmarks
                 (id, site_id, media_id, url, title, cover_url, position_ms, duration_ms, label, group_name, created_at, end_position_ms)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)
                 ON CONFLICT(id) DO UPDATE SET
                   url = excluded.url,
                   title = excluded.title,
                   cover_url = excluded.cover_url,
                   position_ms = excluded.position_ms,
                   duration_ms = excluded.duration_ms,
                   label = excluded.label,
                   group_name = excluded.group_name,
                   created_at = excluded.created_at,
                   end_position_ms = excluded.end_position_ms",
                params![
                    row.id,
                    row.site_id,
                    row.media_id,
                    row.url,
                    row.title,
                    row.cover_url,
                    row.position_ms,
                    row.duration_ms,
                    row.label,
                    row.group_name,
                    row.created_at,
                    row.end_position_ms,
                ],
            )
            .map_err(|e| CoreError::Database(format!("Failed to upsert time_bookmark: {e}")))?;
        }
        self.emit_invalidation(vec![DbTable::TimeBookmarks, DbTable::LibrarySearchFts]);
        Ok(())
    }

    pub fn list_time_bookmarks(
        &self,
        site_id: &str,
        media_id: &str,
    ) -> Result<Vec<TimeBookmarkRow>, CoreError> {
        let privacy = self.lock_privacy()?.clone();
        if !privacy.allows_site(site_id) {
            return Ok(Vec::new());
        }
        let conn = self.lock_conn()?;
        let mut stmt = conn
            .prepare(
                "SELECT id, site_id, media_id, url, title, cover_url, position_ms, duration_ms, label, group_name, created_at, end_position_ms
                 FROM time_bookmarks WHERE site_id = ?1 AND media_id = ?2 ORDER BY position_ms ASC",
            )
            .map_err(|e| CoreError::Database(format!("Failed to prepare time_bookmarks query: {e}")))?;
        let mapped = stmt
            .query_map(params![site_id, media_id], read_time_bookmark_row)
            .map_err(|e| CoreError::Database(format!("Failed to query time_bookmarks: {e}")))?;
        collect_rows(mapped, "time_bookmarks")
    }

    pub fn delete_time_bookmark(&self, id: &str) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            conn.execute("DELETE FROM time_bookmarks WHERE id = ?1", params![id])
                .map_err(|e| CoreError::Database(format!("Failed to delete time_bookmark: {e}")))?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::TimeBookmarks, DbTable::LibrarySearchFts]);
        }
        Ok(changed)
    }

    pub fn upsert_image_favorite(&self, row: &ImageFavoriteRow) -> Result<(), CoreError> {
        {
            let conn = self.lock_conn()?;
            conn.execute(
                "INSERT INTO image_favorites
                 (id, site_id, media_id, media_title, page_url, image_url, page_index, added_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)
                 ON CONFLICT(id) DO UPDATE SET
                   media_title = excluded.media_title,
                   page_url = excluded.page_url,
                   image_url = excluded.image_url,
                   page_index = excluded.page_index,
                   added_at = excluded.added_at",
                params![
                    row.id,
                    row.site_id,
                    row.media_id,
                    row.media_title,
                    row.page_url,
                    row.image_url,
                    row.page_index.max(1),
                    row.added_at,
                ],
            )
            .map_err(|e| CoreError::Database(format!("Failed to upsert image_favorite: {e}")))?;
        }
        self.emit_invalidation(vec![DbTable::ImageFavorites, DbTable::LibrarySearchFts]);
        Ok(())
    }

    pub fn list_image_favorites(
        &self,
        site_id: Option<&str>,
    ) -> Result<Vec<ImageFavoriteRow>, CoreError> {
        let privacy = self.lock_privacy()?.clone();
        let conn = self.lock_conn()?;
        let rows = match site_id {
            Some(site) => {
                if !privacy.allows_site(site) {
                    return Ok(Vec::new());
                }
                let mut stmt = conn
                    .prepare(
                        "SELECT id, site_id, media_id, media_title, page_url, image_url, page_index, added_at
                         FROM image_favorites WHERE site_id = ?1 ORDER BY added_at DESC",
                    )
                    .map_err(|e| CoreError::Database(format!("Failed to prepare image_favorites query: {e}")))?;
                let mapped = stmt
                    .query_map(params![site], read_image_favorite_row)
                    .map_err(|e| CoreError::Database(format!("Failed to query image_favorites: {e}")))?;
                collect_rows(mapped, "image_favorites")?
            }
            None => {
                let mut stmt = conn
                    .prepare(
                        "SELECT id, site_id, media_id, media_title, page_url, image_url, page_index, added_at
                         FROM image_favorites ORDER BY added_at DESC",
                    )
                    .map_err(|e| CoreError::Database(format!("Failed to prepare image_favorites query: {e}")))?;
                let mapped = stmt
                    .query_map([], read_image_favorite_row)
                    .map_err(|e| CoreError::Database(format!("Failed to query image_favorites: {e}")))?;
                privacy.filter_sites(collect_rows(mapped, "image_favorites")?, |r| &r.site_id)
            }
        };
        Ok(rows)
    }

    pub fn delete_image_favorite(&self, id: &str) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            conn.execute("DELETE FROM image_favorites WHERE id = ?1", params![id])
                .map_err(|e| CoreError::Database(format!("Failed to delete image_favorite: {e}")))?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::ImageFavorites, DbTable::LibrarySearchFts]);
        }
        Ok(changed)
    }

    // ---- Search history ----

    pub fn record_search_history(
        &self,
        row: &SearchHistoryRow,
        bypass_incognito: bool,
    ) -> Result<bool, CoreError> {
        let trimmed = row.query.trim();
        if trimmed.is_empty() {
            return Ok(false);
        }
        if self.should_block_write(&row.site_id, bypass_incognito)? {
            return Ok(false);
        }
        {
            let mut conn = self.lock_conn()?;
            let tx = conn
                .transaction()
                .map_err(|e| CoreError::Database(format!("Failed to begin search_history tx: {e}")))?;
            tx.execute(
                "INSERT INTO search_history (site_id, query, scope, searched_at)
                 VALUES (?1, ?2, ?3, ?4)
                 ON CONFLICT(site_id, query, scope) DO UPDATE SET
                   searched_at = excluded.searched_at",
                params![row.site_id, trimmed, row.scope, row.searched_at],
            )
            .map_err(|e| CoreError::Database(format!("Failed to record search_history: {e}")))?;
            prune_search_history_conn(&tx, &row.site_id, MAX_SEARCH_HISTORY_PER_SITE)?;
            tx.commit()
                .map_err(|e| CoreError::Database(format!("Failed to commit search_history tx: {e}")))?;
        }
        self.emit_invalidation(vec![DbTable::SearchHistory]);
        Ok(true)
    }

    pub fn list_search_history(
        &self,
        site_id: Option<&str>,
        limit: usize,
    ) -> Result<Vec<SearchHistoryRow>, CoreError> {
        let privacy = self.lock_privacy()?.clone();
        let conn = self.lock_conn()?;
        let rows = match site_id {
            Some(site) => {
                if !privacy.allows_site(site) {
                    return Ok(Vec::new());
                }
                let mut stmt = conn
                    .prepare(
                        "SELECT site_id, query, scope, searched_at
                         FROM search_history WHERE site_id = ?1 ORDER BY searched_at DESC, query ASC LIMIT ?2",
                    )
                    .map_err(|e| CoreError::Database(format!("Failed to prepare search_history query: {e}")))?;
                let mapped = stmt
                    .query_map(params![site, limit as i64], read_search_history_row)
                    .map_err(|e| CoreError::Database(format!("Failed to query search_history: {e}")))?;
                collect_rows(mapped, "search_history")?
            }
            None => {
                let mut stmt = conn
                    .prepare(
                        "SELECT site_id, query, scope, searched_at
                         FROM search_history ORDER BY searched_at DESC, query ASC",
                    )
                    .map_err(|e| CoreError::Database(format!("Failed to prepare search_history query: {e}")))?;
                let mapped = stmt
                    .query_map([], read_search_history_row)
                    .map_err(|e| CoreError::Database(format!("Failed to query search_history: {e}")))?;
                let mut filtered =
                    privacy.filter_sites(collect_rows(mapped, "search_history")?, |r| &r.site_id);
                filtered.truncate(limit);
                filtered
            }
        };
        Ok(rows)
    }

    pub fn delete_search_history(
        &self,
        site_id: &str,
        query: &str,
        scope: &str,
    ) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            conn.execute(
                "DELETE FROM search_history WHERE site_id = ?1 AND query = ?2 AND scope = ?3",
                params![site_id, query, scope],
            )
            .map_err(|e| CoreError::Database(format!("Failed to delete search_history: {e}")))?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::SearchHistory]);
        }
        Ok(changed)
    }

    pub fn prune_search_history_site(&self, site_id: &str, limit: usize) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            prune_search_history_conn(&conn, site_id, limit)?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::SearchHistory]);
        }
        Ok(changed)
    }

    // ---- FTS4 full-text search (prefix + CJK-safe infix fallback, privacy-filtered) ----

    pub fn search_library(&self, query: &str, limit: usize) -> Result<Vec<LibrarySearchHit>, CoreError> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        let fragment: String = query.trim().chars().take(256).collect();
        let match_query = match sanitize_fts4_prefix_query(&fragment) {
            Some(q) => q,
            None => return Ok(Vec::new()),
        };
        let bounded = limit.min(200);
        let conn = self.lock_conn()?;
        let visibility = Visibility::load(&conn, self.lock_privacy()?.clone())?;

        let mut results = Vec::with_capacity(bounded);
        let mut seen_rowids = std::collections::HashSet::new();

        // Pass 1: FTS4 prefix match
        let prefix_sql = "SELECT rowid, source, site_id, target_id, media_id, kind, title, subtitle, url, \
            CASE WHEN source = 'reading_progress' THEN COALESCE((SELECT current_page FROM reading_progress WHERE site_id = library_search_fts.site_id AND media_id = library_search_fts.media_id), 0) ELSE page_number END AS page_number, \
            CASE WHEN source = 'watch_progress' THEN COALESCE((SELECT position_ms FROM watch_progress WHERE site_id = library_search_fts.site_id AND media_id = library_search_fts.media_id), -1) ELSE position_ms END AS position_ms \
            FROM library_search_fts WHERE library_search_fts MATCH ?1 ORDER BY rowid DESC";
        {
            let mut stmt = conn
                .prepare(prefix_sql)
                .map_err(|e| CoreError::Database(format!("Failed to prepare FTS prefix search: {e}")))?;
            let mapped = stmt
                .query_map(params![match_query], read_fts_hit_row)
                .map_err(|e| CoreError::Database(format!("Failed to execute FTS prefix search: {e}")))?;
            for hit in collect_rows(mapped, "library_search_fts")? {
                if visibility.allows_hit(&conn, &hit)? {
                    seen_rowids.insert(hit.row_id);
                    results.push(hit);
                    if results.len() >= bounded {
                        return Ok(results);
                    }
                }
            }
        }

        // Pass 2: CJK-safe literal infix fallback for substrings inside unicode61 tokens
        let infix_sql = "SELECT rowid, source, site_id, target_id, media_id, kind, title, subtitle, url, \
            CASE WHEN source = 'reading_progress' THEN COALESCE((SELECT current_page FROM reading_progress WHERE site_id = library_search_fts.site_id AND media_id = library_search_fts.media_id), 0) ELSE page_number END AS page_number, \
            CASE WHEN source = 'watch_progress' THEN COALESCE((SELECT position_ms FROM watch_progress WHERE site_id = library_search_fts.site_id AND media_id = library_search_fts.media_id), -1) ELSE position_ms END AS position_ms \
            FROM library_search_fts WHERE instr(lower(search_text), lower(?1)) > 0 ORDER BY rowid DESC";
        {
            let mut stmt = conn
                .prepare(infix_sql)
                .map_err(|e| CoreError::Database(format!("Failed to prepare FTS infix search: {e}")))?;
            let mapped = stmt
                .query_map(params![fragment], read_fts_hit_row)
                .map_err(|e| CoreError::Database(format!("Failed to execute FTS infix search: {e}")))?;
            for hit in collect_rows(mapped, "library_search_fts")? {
                if seen_rowids.contains(&hit.row_id) {
                    continue;
                }
                if visibility.allows_hit(&conn, &hit)? {
                    seen_rowids.insert(hit.row_id);
                    results.push(hit);
                    if results.len() >= bounded {
                        break;
                    }
                }
            }
        }

        Ok(results)
    }

    // ---- Subscriptions & feed events ----

    pub fn upsert_tag_subscription(&self, row: &TagSubscriptionRow) -> Result<(), CoreError> {
        {
            let conn = self.lock_conn()?;
            conn.execute(
                "INSERT INTO tag_subscriptions
                 (site_id, slug, label, url, scope, sort_order, created_at, last_checked_at, avg_update_interval_ms, next_check_after_ms)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)
                 ON CONFLICT(site_id, slug, scope) DO UPDATE SET
                   label = excluded.label,
                   url = excluded.url,
                   sort_order = excluded.sort_order,
                   last_checked_at = excluded.last_checked_at,
                   avg_update_interval_ms = excluded.avg_update_interval_ms,
                   next_check_after_ms = excluded.next_check_after_ms",
                params![
                    row.site_id,
                    row.slug,
                    row.label,
                    row.url,
                    row.scope,
                    row.sort_order,
                    row.created_at,
                    row.last_checked_at,
                    row.avg_update_interval_ms,
                    row.next_check_after_ms,
                ],
            )
            .map_err(|e| CoreError::Database(format!("Failed to upsert tag_subscription: {e}")))?;
        }
        self.emit_invalidation(vec![DbTable::TagSubscriptions]);
        Ok(())
    }

    pub fn list_tag_subscriptions(
        &self,
        site_id: Option<&str>,
    ) -> Result<Vec<TagSubscriptionRow>, CoreError> {
        let privacy = self.lock_privacy()?.clone();
        let conn = self.lock_conn()?;
        let rows = match site_id {
            Some(site) => {
                if !privacy.allows_site(site) {
                    return Ok(Vec::new());
                }
                let mut stmt = conn
                    .prepare(
                        "SELECT site_id, slug, label, url, scope, sort_order, created_at, last_checked_at, avg_update_interval_ms, next_check_after_ms
                         FROM tag_subscriptions WHERE site_id = ?1 ORDER BY sort_order ASC, created_at ASC",
                    )
                    .map_err(|e| CoreError::Database(format!("Failed to prepare tag_subscriptions query: {e}")))?;
                let mapped = stmt
                    .query_map(params![site], read_tag_subscription_row)
                    .map_err(|e| CoreError::Database(format!("Failed to query tag_subscriptions: {e}")))?;
                collect_rows(mapped, "tag_subscriptions")?
            }
            None => {
                let mut stmt = conn
                    .prepare(
                        "SELECT site_id, slug, label, url, scope, sort_order, created_at, last_checked_at, avg_update_interval_ms, next_check_after_ms
                         FROM tag_subscriptions ORDER BY site_id ASC, sort_order ASC, created_at ASC",
                    )
                    .map_err(|e| CoreError::Database(format!("Failed to prepare tag_subscriptions query: {e}")))?;
                let mapped = stmt
                    .query_map([], read_tag_subscription_row)
                    .map_err(|e| CoreError::Database(format!("Failed to query tag_subscriptions: {e}")))?;
                privacy.filter_sites(collect_rows(mapped, "tag_subscriptions")?, |r| &r.site_id)
            }
        };
        Ok(rows)
    }

    pub fn delete_tag_subscription(
        &self,
        site_id: &str,
        slug: &str,
        scope: &str,
    ) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            conn.execute(
                "DELETE FROM tag_subscriptions WHERE site_id = ?1 AND slug = ?2 AND scope = ?3",
                params![site_id, slug, scope],
            )
            .map_err(|e| CoreError::Database(format!("Failed to delete tag_subscription: {e}")))?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::TagSubscriptions]);
        }
        Ok(changed)
    }

    pub fn upsert_series_follow(&self, row: &SeriesFollowRow) -> Result<(), CoreError> {
        {
            let conn = self.lock_conn()?;
            conn.execute(
                "INSERT INTO series_follows
                 (site_id, series_id, title, url, cover_url, created_at, last_checked_at, seen_chapter_ids, auto_download, avg_update_interval_ms, next_check_after_ms)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)
                 ON CONFLICT(site_id, series_id) DO UPDATE SET
                   title = excluded.title,
                   url = excluded.url,
                   cover_url = excluded.cover_url,
                   last_checked_at = excluded.last_checked_at,
                   seen_chapter_ids = excluded.seen_chapter_ids,
                   auto_download = excluded.auto_download,
                   avg_update_interval_ms = excluded.avg_update_interval_ms,
                   next_check_after_ms = excluded.next_check_after_ms",
                params![
                    row.site_id,
                    row.series_id,
                    row.title,
                    row.url,
                    row.cover_url,
                    row.created_at,
                    row.last_checked_at,
                    row.seen_chapter_ids,
                    row.auto_download,
                    row.avg_update_interval_ms,
                    row.next_check_after_ms,
                ],
            )
            .map_err(|e| CoreError::Database(format!("Failed to upsert series_follow: {e}")))?;
        }
        self.emit_invalidation(vec![DbTable::SeriesFollows, DbTable::LibrarySearchFts]);
        Ok(())
    }

    pub fn list_series_follows(
        &self,
        site_id: Option<&str>,
    ) -> Result<Vec<SeriesFollowRow>, CoreError> {
        let privacy = self.lock_privacy()?.clone();
        let conn = self.lock_conn()?;
        let rows = match site_id {
            Some(site) => {
                if !privacy.allows_site(site) {
                    return Ok(Vec::new());
                }
                let mut stmt = conn
                    .prepare(
                        "SELECT site_id, series_id, title, url, cover_url, created_at, last_checked_at, seen_chapter_ids, auto_download, avg_update_interval_ms, next_check_after_ms
                         FROM series_follows WHERE site_id = ?1 ORDER BY created_at DESC",
                    )
                    .map_err(|e| CoreError::Database(format!("Failed to prepare series_follows query: {e}")))?;
                let mapped = stmt
                    .query_map(params![site], read_series_follow_row)
                    .map_err(|e| CoreError::Database(format!("Failed to query series_follows: {e}")))?;
                collect_rows(mapped, "series_follows")?
            }
            None => {
                let mut stmt = conn
                    .prepare(
                        "SELECT site_id, series_id, title, url, cover_url, created_at, last_checked_at, seen_chapter_ids, auto_download, avg_update_interval_ms, next_check_after_ms
                         FROM series_follows ORDER BY created_at DESC",
                    )
                    .map_err(|e| CoreError::Database(format!("Failed to prepare series_follows query: {e}")))?;
                let mapped = stmt
                    .query_map([], read_series_follow_row)
                    .map_err(|e| CoreError::Database(format!("Failed to query series_follows: {e}")))?;
                privacy.filter_sites(collect_rows(mapped, "series_follows")?, |r| &r.site_id)
            }
        };
        Ok(rows)
    }

    pub fn record_feed_event(
        &self,
        site_id: &str,
        media_id: &str,
        event_type: &str,
        occurred_at: i64,
        bypass_incognito: bool,
    ) -> Result<Option<i64>, CoreError> {
        if self.should_block_write(site_id, bypass_incognito)? {
            return Ok(None);
        }
        let id = {
            let conn = self.lock_conn()?;
            conn.execute(
                "INSERT INTO feed_events (site_id, media_id, event_type, occurred_at)
                 VALUES (?1, ?2, ?3, ?4)",
                params![site_id, media_id, event_type, occurred_at],
            )
            .map_err(|e| CoreError::Database(format!("Failed to insert feed_event: {e}")))?;
            conn.last_insert_rowid()
        };
        self.emit_invalidation(vec![DbTable::FeedEvents]);
        Ok(Some(id))
    }

    pub fn list_feed_events(&self, limit: usize) -> Result<Vec<FeedEventRow>, CoreError> {
        let privacy = self.lock_privacy()?.clone();
        let conn = self.lock_conn()?;
        let mut stmt = conn
            .prepare(
                "SELECT id, site_id, media_id, event_type, occurred_at
                 FROM feed_events ORDER BY occurred_at DESC, id DESC LIMIT ?1",
            )
            .map_err(|e| CoreError::Database(format!("Failed to prepare feed_events query: {e}")))?;
        let mapped = stmt
            .query_map(params![limit as i64], |row| {
                Ok(FeedEventRow {
                    id: row.get(0)?,
                    site_id: row.get(1)?,
                    media_id: row.get(2)?,
                    event_type: row.get(3)?,
                    occurred_at: row.get(4)?,
                })
            })
            .map_err(|e| CoreError::Database(format!("Failed to query feed_events: {e}")))?;
        Ok(privacy.filter_sites(collect_rows(mapped, "feed_events")?, |r| &r.site_id))
    }

    pub fn prune_feed_events(&self, keep: usize) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            conn.execute(
                "DELETE FROM feed_events WHERE id NOT IN (
                   SELECT id FROM feed_events ORDER BY occurred_at DESC, id DESC LIMIT ?1
                 )",
                params![keep as i64],
            )
            .map_err(|e| CoreError::Database(format!("Failed to prune feed_events: {e}")))?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::FeedEvents]);
        }
        Ok(changed)
    }

    pub fn prune_feed_events_default(&self) -> Result<usize, CoreError> {
        self.prune_feed_events(MAX_FEED_EVENTS)
    }

    // ---- Download items ----

    pub fn upsert_download_item(&self, row: &DownloadItemRow) -> Result<(), CoreError> {
        self.write_download_item(row, false).map(|_| ())
    }

    /// Enqueue cannot take ownership from a paused, completed or running task.
    pub fn insert_file_download(&self, row: &DownloadItemRow) -> Result<bool, CoreError> {
        self.write_download_item(row, true)
    }

    fn write_download_item(
        &self,
        row: &DownloadItemRow,
        new_only: bool,
    ) -> Result<bool, CoreError> {
        {
            let conn = self.lock_conn()?;
            if new_only && !self.allows_work(&conn, &row.site_id, &row.media_id)? {
                return Ok(false);
            }
            let changed = conn.execute(
                "INSERT INTO download_items
                 (id, site_id, media_id, url, title, cover_url, kind, status, quality, group_name,
                  progress_fraction, completed_units, total_units, downloaded_bytes, total_bytes,
                  selected_pages, error_category, error_message, retry_at_epoch_ms, priority,
                  storage_location, local_path, created_at, updated_at, pinned_keep, is_site_download, tags_json)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22, ?23, ?24, ?25, ?26, ?27)
                 ON CONFLICT(id) DO UPDATE SET
                   url = excluded.url,
                   title = excluded.title,
                   cover_url = excluded.cover_url,
                   kind = excluded.kind,
                   status = excluded.status,
                   quality = excluded.quality,
                   group_name = excluded.group_name,
                   progress_fraction = excluded.progress_fraction,
                   completed_units = excluded.completed_units,
                   total_units = excluded.total_units,
                   downloaded_bytes = excluded.downloaded_bytes,
                   total_bytes = excluded.total_bytes,
                   selected_pages = excluded.selected_pages,
                   error_category = excluded.error_category,
                   error_message = excluded.error_message,
                   retry_at_epoch_ms = excluded.retry_at_epoch_ms,
                   priority = excluded.priority,
                   storage_location = excluded.storage_location,
                   local_path = excluded.local_path,
                   updated_at = excluded.updated_at,
                   pinned_keep = excluded.pinned_keep,
                   is_site_download = excluded.is_site_download,
                   tags_json = excluded.tags_json
                 WHERE ?28=0",
                params![
                    row.id,
                    row.site_id,
                    row.media_id,
                    row.url,
                    row.title,
                    row.cover_url,
                    row.kind,
                    row.status,
                    row.quality,
                    row.group_name,
                    row.progress_fraction,
                    row.completed_units,
                    row.total_units,
                    row.downloaded_bytes,
                    row.total_bytes,
                    row.selected_pages,
                    row.error_category,
                    row.error_message,
                    row.retry_at_epoch_ms,
                    row.priority,
                    row.storage_location,
                    row.local_path,
                    row.created_at,
                    row.updated_at,
                    row.pinned_keep,
                    row.is_site_download,
                    row.tags_json,
                    new_only,
                ],
            )
            .map_err(|e| CoreError::Database(format!("Failed to upsert download_item: {e}")))?;
            if changed == 0 {
                return Ok(false);
            }
        }
        self.emit_invalidation(vec![DbTable::DownloadItems, DbTable::LibrarySearchFts]);
        Ok(true)
    }

    /// An invisible row must never be mistaken for a new untracked download.
    pub fn file_download(&self, id: &str) -> Result<Option<DownloadItemRow>, CoreError> {
        use rusqlite::OptionalExtension;
        let conn = self.lock_conn()?;
        let row = conn
            .query_row(
                &format!("{DOWNLOAD_SELECT} WHERE id=?1"),
                [id],
                read_download_item_row,
            )
            .optional()
            .map_err(|e| CoreError::Database(format!("Read download: {e}")))?;
        if let Some(item) = &row {
            if !self.allows_work(&conn, &item.site_id, &item.media_id)? {
                return Err(CoreError::Database("下载记录不可用".into()));
            }
        }
        Ok(row)
    }

    /// Apply a control without projecting an old in-memory snapshot over current progress.
    pub fn control_file_download(&self, row: &DownloadItemRow) -> Result<bool, CoreError> {
        let conn = self.lock_conn()?;
        if !self.allows_work(&conn, &row.site_id, &row.media_id)? {
            return Ok(false);
        }
        let changed = conn
            .execute(
                "UPDATE download_items SET status=?1, updated_at=?2, error_category=NULL,
             error_message=NULL, retry_at_epoch_ms=CASE WHEN ?1='PAUSED' THEN retry_at_epoch_ms END
             WHERE id=?3 AND created_at=?4 AND site_id=?5 AND media_id=?6 AND kind=?7
             AND storage_location=?8 AND kind IN ('AUDIO','NOVEL') AND ?1 IN ('QUEUED','PAUSED')
             AND status NOT IN ('CANCELLED','COMPLETED')",
                params![
                    row.status,
                    row.updated_at,
                    row.id,
                    row.created_at,
                    row.site_id,
                    row.media_id,
                    row.kind,
                    row.storage_location
                ],
            )
            .map_err(|e| CoreError::Database(format!("Control download: {e}")))?;
        drop(conn);
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::DownloadItems, DbTable::LibrarySearchFts]);
        }
        Ok(changed != 0)
    }

    /// Workers update only owned columns. A pause, replacement or deletion wins over stale progress.
    pub fn commit_file_download(&self, row: &DownloadItemRow) -> Result<bool, CoreError> {
        let conn = self.lock_conn()?;
        if !self.allows_work(&conn, &row.site_id, &row.media_id)? {
            return Ok(false);
        }
        let changed = conn
            .execute(
                "UPDATE download_items SET status=?1, progress_fraction=?2, completed_units=?3,
             total_units=?4, downloaded_bytes=?5, local_path=?6, updated_at=?7,
             error_category=?8, error_message=?9, retry_at_epoch_ms=?10
             WHERE id=?11 AND created_at=?12 AND site_id=?13 AND media_id=?14
             AND kind=?15 AND storage_location=?16 AND kind IN ('AUDIO','NOVEL')
             AND (status IN ('QUEUED','DOWNLOADING') OR
                  (status='RETRY_WAIT' AND retry_at_epoch_ms <= ?7))",
                params![
                    row.status,
                    row.progress_fraction,
                    row.completed_units,
                    row.total_units,
                    row.downloaded_bytes,
                    row.local_path,
                    row.updated_at,
                    row.error_category,
                    row.error_message,
                    row.retry_at_epoch_ms,
                    row.id,
                    row.created_at,
                    row.site_id,
                    row.media_id,
                    row.kind,
                    row.storage_location
                ],
            )
            .map_err(|e| CoreError::Database(format!("Commit download: {e}")))?;
        drop(conn);
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::DownloadItems, DbTable::LibrarySearchFts]);
        }
        Ok(changed != 0)
    }

    /// Restrict scheduling reads to live private file tasks, using an indexed lookup
    /// for a single OS wakeup. A hidden or deleted job has no work for that wakeup.
    pub fn pending_file_items(&self, id: Option<&str>) -> Result<Vec<DownloadItemRow>, CoreError> {
        let conn = self.lock_conn()?;
        let visibility = Visibility::load(&conn, self.lock_privacy()?.clone())?;
        let by_id = if id.is_some() { " AND id=?1" } else { "" };
        let mut stmt = conn
            .prepare(&format!(
                "{DOWNLOAD_SELECT} WHERE storage_location='PRIVATE' AND kind IN ('AUDIO','NOVEL')
             AND status IN ('QUEUED','DOWNLOADING','RETRY_WAIT'){by_id}
             ORDER BY priority DESC, created_at ASC, id ASC"
            ))
            .map_err(|e| CoreError::Database(format!("Prepare pending files: {e}")))?;
        let rows = collect_rows(
            stmt.query_map(params_from_iter(id), read_download_item_row)
                .map_err(|e| CoreError::Database(format!("Query pending files: {e}")))?,
            "download_items",
        )?;
        Ok(rows
            .into_iter()
            .filter(|r| visibility.allows(&r.site_id, &r.media_id))
            .collect())
    }

    pub fn list_download_items(
        &self,
        status: Option<&str>,
    ) -> Result<Vec<DownloadItemRow>, CoreError> {
        let conn = self.lock_conn()?;
        let visibility = Visibility::load(&conn, self.lock_privacy()?.clone())?;
        visible_downloads(&conn, &visibility, status)
    }

    pub fn update_download_status(
        &self,
        id: &str,
        status: &str,
        progress_fraction: f64,
        completed_units: i64,
        downloaded_bytes: i64,
        updated_at: i64,
        error_message: Option<&str>,
    ) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            conn.execute(
                "UPDATE download_items
                 SET status = ?1, progress_fraction = ?2, completed_units = ?3,
                     downloaded_bytes = ?4, updated_at = ?5, error_message = ?6
                 WHERE id = ?7",
                params![
                    status,
                    progress_fraction,
                    completed_units,
                    downloaded_bytes,
                    updated_at,
                    error_message,
                    id,
                ],
            )
            .map_err(|e| CoreError::Database(format!("Failed to update download status: {e}")))?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::DownloadItems]);
        }
        Ok(changed)
    }

    pub fn delete_download_item(&self, id: &str) -> Result<usize, CoreError> {
        let changed = {
            let conn = self.lock_conn()?;
            conn.execute("DELETE FROM download_items WHERE id = ?1", params![id])
                .map_err(|e| CoreError::Database(format!("Failed to delete download_item: {e}")))?
        };
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::DownloadItems, DbTable::LibrarySearchFts]);
        }
        Ok(changed)
    }
}

// ---------------------------------------------------------------------------
// Internal helpers
// ---------------------------------------------------------------------------

fn ensure_shelf_mutable(conn: &Connection, id: &str, action: &str) -> Result<(), CoreError> {
    if id == schema::WATCH_LATER_ID {
        return Err(CoreError::Database(format!(
            "Cannot {action} system shelf `{}`",
            schema::WATCH_LATER_ID
        )));
    }
    let is_system: Option<bool> = conn
        .query_row("SELECT is_system FROM shelves WHERE id = ?1", params![id], |row| {
            row.get(0)
        })
        .ok();
    if is_system == Some(true) {
        return Err(CoreError::Database(format!(
            "Cannot {action} system shelf `{id}`"
        )));
    }
    Ok(())
}

fn prune_watch_progress_conn(conn: &Connection, site_id: &str, limit: usize) -> Result<usize, CoreError> {
    conn.execute(
        "DELETE FROM watch_progress
         WHERE site_id = ?1
           AND media_id NOT IN (
             SELECT media_id FROM watch_progress
             WHERE site_id = ?1
             ORDER BY updated_at DESC, media_id ASC
             LIMIT ?2
           )",
        params![site_id, limit as i64],
    )
    .map_err(|e| CoreError::Database(format!("Failed to prune watch_progress: {e}")))
}

pub(crate) fn read_favorite(row: &rusqlite::Row<'_>) -> rusqlite::Result<FavoriteRow> {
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
}

pub(crate) fn write_favorite(conn: &Connection, row: &FavoriteRow) -> Result<(), CoreError> {
    conn.execute(
        "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)
         ON CONFLICT(site_id, kind, target_id) DO UPDATE SET
           title = excluded.title,
           url = excluded.url,
           cover_url = excluded.cover_url,
           added_at = excluded.added_at,
           extra = excluded.extra",
        params![
            row.site_id,
            row.kind,
            row.target_id,
            row.title,
            row.url,
            row.cover_url,
            row.added_at,
            row.extra,
        ],
    )
    .map_err(|e| CoreError::Database(format!("Failed to upsert favorite: {e}")))?;
    Ok(())
}

pub(crate) fn write_reading_progress(
    conn: &mut Connection,
    resolved: &ReadingProgressRow,
) -> Result<(), CoreError> {
    let tx = conn
        .transaction()
        .map_err(|e| CoreError::Database(format!("Failed to begin reading tx: {e}")))?;
    tx.execute(
        "INSERT INTO reading_progress
         (site_id, media_id, url, title, cover_url, kind, current_page, total_pages, scroll_offset_px, updated_at, completed, series_id, series_title, series_url)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14)
         ON CONFLICT(site_id, media_id) DO UPDATE SET
           url = excluded.url,
           title = excluded.title,
           cover_url = excluded.cover_url,
           kind = excluded.kind,
           current_page = excluded.current_page,
           total_pages = excluded.total_pages,
           scroll_offset_px = excluded.scroll_offset_px,
           updated_at = excluded.updated_at,
           completed = excluded.completed,
           series_id = excluded.series_id,
           series_title = excluded.series_title,
           series_url = excluded.series_url",
        params![
            resolved.site_id,
            resolved.media_id,
            resolved.url,
            resolved.title,
            resolved.cover_url,
            resolved.kind,
            resolved.current_page,
            resolved.total_pages,
            resolved.scroll_offset_px,
            resolved.updated_at,
            resolved.completed,
            resolved.series_id,
            resolved.series_title,
            resolved.series_url,
        ],
    )
    .map_err(|e| CoreError::Database(format!("Failed to upsert reading_progress: {e}")))?;
    prune_reading_progress_conn(&tx, &resolved.site_id, MAX_READING_HISTORY_PER_SITE)?;
    tx.commit()
        .map_err(|e| CoreError::Database(format!("Failed to commit reading tx: {e}")))?;
    Ok(())
}

fn prune_reading_progress_conn(
    conn: &Connection,
    site_id: &str,
    limit: usize,
) -> Result<usize, CoreError> {
    conn.execute(
        "DELETE FROM reading_progress
         WHERE site_id = ?1
           AND raven_work_id(series_id,media_id,kind) NOT IN (
             SELECT raven_work_id(series_id,media_id,kind) AS work_id
             FROM reading_progress
             WHERE site_id = ?1
             GROUP BY work_id
             ORDER BY MAX(updated_at) DESC, work_id ASC
             LIMIT ?2
           )",
        params![site_id, limit as i64],
    )
    .map_err(|e| CoreError::Database(format!("Failed to prune reading_progress: {e}")))
}

fn prune_search_history_conn(conn: &Connection, site_id: &str, limit: usize) -> Result<usize, CoreError> {
    conn.execute(
        "DELETE FROM search_history
         WHERE site_id = ?1
           AND (query || char(31) || scope) NOT IN (
             SELECT query || char(31) || scope
             FROM search_history
             WHERE site_id = ?1
             ORDER BY searched_at DESC, query ASC, scope ASC
             LIMIT ?2
           )",
        params![site_id, limit as i64],
    )
    .map_err(|e| CoreError::Database(format!("Failed to prune search_history: {e}")))
}

pub(crate) fn collect_rows<T>(
    mapped: impl Iterator<Item = rusqlite::Result<T>>,
    table: &str,
) -> Result<Vec<T>, CoreError> {
    mapped
        .collect::<rusqlite::Result<Vec<T>>>()
        .map_err(|e| CoreError::Database(format!("Failed to decode row from `{table}`: {e}")))
}

pub(crate) fn read_watch_progress_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<WatchProgressRow> {
    Ok(WatchProgressRow {
        site_id: row.get(0)?,
        media_id: row.get(1)?,
        url: row.get(2)?,
        title: row.get(3)?,
        cover_url: row.get(4)?,
        position_ms: row.get(5)?,
        duration_ms: row.get(6)?,
        updated_at: row.get(7)?,
        completed: row.get(8)?,
        quality: row.get(9)?,
    })
}

pub(crate) fn read_reading_progress_row(
    row: &rusqlite::Row<'_>,
) -> rusqlite::Result<ReadingProgressRow> {
    Ok(ReadingProgressRow {
        site_id: row.get(0)?,
        media_id: row.get(1)?,
        url: row.get(2)?,
        title: row.get(3)?,
        cover_url: row.get(4)?,
        kind: row.get(5)?,
        current_page: row.get(6)?,
        total_pages: row.get(7)?,
        scroll_offset_px: row.get(8)?,
        updated_at: row.get(9)?,
        completed: row.get(10)?,
        series_id: row.get(11)?,
        series_title: row.get(12)?,
        series_url: row.get(13)?,
    })
}

pub(crate) fn read_media_like_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<MediaLikeRow> {
    Ok(MediaLikeRow {
        site_id: row.get(0)?,
        media_id: row.get(1)?,
        kind: row.get(2)?,
        title: row.get(3)?,
        url: row.get(4)?,
        cover_url: row.get(5)?,
        author_name: row.get(6)?,
        tags_json: row.get(7)?,
        liked_at: row.get(8)?,
    })
}

pub(crate) fn read_shelf_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<ShelfRow> {
    Ok(ShelfRow {
        id: row.get(0)?,
        name: row.get(1)?,
        note: row.get(2)?,
        is_pinned: row.get(3)?,
        is_system: row.get(4)?,
        cover_composite_key: row.get(5)?,
        created_at: row.get(6)?,
        modified_at: row.get(7)?,
        is_hidden: row.get(8)?,
    })
}

pub(crate) fn read_shelf_item_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<ShelfItemRow> {
    Ok(ShelfItemRow {
        shelf_id: row.get(0)?,
        site_id: row.get(1)?,
        media_id: row.get(2)?,
        url: row.get(3)?,
        kind: row.get(4)?,
        title: row.get(5)?,
        cover_url: row.get(6)?,
        position: row.get(7)?,
        added_at: row.get(8)?,
        completed: row.get(9)?,
        duration_seconds: row.get(10)?,
        page_count: row.get(11)?,
        completion_changed_at: row.get(12)?,
    })
}

pub(crate) fn read_page_bookmark_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<PageBookmarkRow> {
    Ok(PageBookmarkRow {
        id: row.get(0)?,
        site_id: row.get(1)?,
        media_id: row.get(2)?,
        url: row.get(3)?,
        title: row.get(4)?,
        cover_url: row.get(5)?,
        page: row.get(6)?,
        total_pages: row.get(7)?,
        scroll_offset_px: row.get(8)?,
        note: row.get(9)?,
        created_at: row.get(10)?,
    })
}

pub(crate) fn read_time_bookmark_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<TimeBookmarkRow> {
    Ok(TimeBookmarkRow {
        id: row.get(0)?,
        site_id: row.get(1)?,
        media_id: row.get(2)?,
        url: row.get(3)?,
        title: row.get(4)?,
        cover_url: row.get(5)?,
        position_ms: row.get(6)?,
        duration_ms: row.get(7)?,
        label: row.get(8)?,
        group_name: row.get(9)?,
        created_at: row.get(10)?,
        end_position_ms: row.get(11)?,
    })
}

pub(crate) fn read_image_favorite_row(
    row: &rusqlite::Row<'_>,
) -> rusqlite::Result<ImageFavoriteRow> {
    Ok(ImageFavoriteRow {
        id: row.get(0)?,
        site_id: row.get(1)?,
        media_id: row.get(2)?,
        media_title: row.get(3)?,
        page_url: row.get(4)?,
        image_url: row.get(5)?,
        page_index: row.get(6)?,
        added_at: row.get(7)?,
    })
}

pub(crate) fn read_search_history_row(
    row: &rusqlite::Row<'_>,
) -> rusqlite::Result<SearchHistoryRow> {
    Ok(SearchHistoryRow {
        site_id: row.get(0)?,
        query: row.get(1)?,
        scope: row.get(2)?,
        searched_at: row.get(3)?,
    })
}

pub(crate) fn read_tag_subscription_row(
    row: &rusqlite::Row<'_>,
) -> rusqlite::Result<TagSubscriptionRow> {
    Ok(TagSubscriptionRow {
        site_id: row.get(0)?,
        slug: row.get(1)?,
        label: row.get(2)?,
        url: row.get(3)?,
        scope: row.get(4)?,
        sort_order: row.get(5)?,
        created_at: row.get(6)?,
        last_checked_at: row.get(7)?,
        avg_update_interval_ms: row.get(8)?,
        next_check_after_ms: row.get(9)?,
    })
}

pub(crate) fn read_series_follow_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<SeriesFollowRow> {
    Ok(SeriesFollowRow {
        site_id: row.get(0)?,
        series_id: row.get(1)?,
        title: row.get(2)?,
        url: row.get(3)?,
        cover_url: row.get(4)?,
        created_at: row.get(5)?,
        last_checked_at: row.get(6)?,
        seen_chapter_ids: row.get(7)?,
        auto_download: row.get(8)?,
        avg_update_interval_ms: row.get(9)?,
        next_check_after_ms: row.get(10)?,
    })
}

fn read_fts_hit_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<LibrarySearchHit> {
    Ok(LibrarySearchHit {
        row_id: row.get(0)?,
        source: row.get(1)?,
        site_id: row.get(2)?,
        target_id: row.get(3)?,
        media_id: row.get(4)?,
        kind: row.get(5)?,
        title: row.get(6)?,
        subtitle: row.get(7)?,
        url: row.get(8)?,
        page_number: row.get(9)?,
        position_ms: row.get(10)?,
    })
}

fn read_download_item_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<DownloadItemRow> {
    Ok(DownloadItemRow {
        id: row.get(0)?,
        site_id: row.get(1)?,
        media_id: row.get(2)?,
        url: row.get(3)?,
        title: row.get(4)?,
        cover_url: row.get(5)?,
        kind: row.get(6)?,
        status: row.get(7)?,
        quality: row.get(8)?,
        group_name: row.get(9)?,
        progress_fraction: row.get(10)?,
        completed_units: row.get(11)?,
        total_units: row.get(12)?,
        downloaded_bytes: row.get(13)?,
        total_bytes: row.get(14)?,
        selected_pages: row.get(15)?,
        error_category: row.get(16)?,
        error_message: row.get(17)?,
        retry_at_epoch_ms: row.get(18)?,
        priority: row.get(19)?,
        storage_location: row.get(20)?,
        local_path: row.get(21)?,
        created_at: row.get(22)?,
        updated_at: row.get(23)?,
        pinned_keep: row.get(24)?,
        is_site_download: row.get(25)?,
        tags_json: row.get(26)?,
    })
}

pub(crate) fn visible_favorites(
    conn: &Connection,
    visibility: &Visibility,
    site_id: Option<&str>,
    kind: Option<&str>,
) -> Result<Vec<FavoriteRow>, CoreError> {
    let mut sql = String::from(
            "SELECT site_id, kind, target_id, title, url, cover_url, added_at, extra FROM favorites WHERE 1=1",
        );
    let mut bind: Vec<Value> = Vec::new();
    if let Some(site) = site_id {
        bind.push(Value::Text(site.to_string()));
        sql.push_str(&format!(" AND site_id = ?{}", bind.len()));
    }
    if let Some(k) = kind {
        bind.push(Value::Text(k.to_string()));
        sql.push_str(&format!(" AND kind = ?{}", bind.len()));
    }
    sql.push_str(" ORDER BY added_at DESC, target_id ASC, site_id ASC, kind ASC");

    let mut stmt = conn
        .prepare(&sql)
        .map_err(|e| CoreError::Database(format!("Failed to prepare favorites query: {e}")))?;
    let mapped = stmt
        .query_map(params_from_iter(bind), read_favorite)
        .map_err(|e| CoreError::Database(format!("Failed to query favorites: {e}")))?;
    let rows = collect_rows(mapped, "favorites")?;
    Ok(rows
        .into_iter()
        .filter(|r| visibility.allows(&r.site_id, &r.target_id))
        .collect())
}

const DOWNLOAD_SELECT: &str = "SELECT id, site_id, media_id, url, title, cover_url, kind, status, quality, group_name,
                                progress_fraction, completed_units, total_units, downloaded_bytes, total_bytes,
                                selected_pages, error_category, error_message, retry_at_epoch_ms, priority,
                                storage_location, local_path, created_at, updated_at, pinned_keep, is_site_download, tags_json
                         FROM download_items";

pub(crate) fn visible_downloads(
    conn: &Connection,
    visibility: &Visibility,
    status: Option<&str>,
) -> Result<Vec<DownloadItemRow>, CoreError> {
    let suffix = if status.is_some() {
        " WHERE status = ?1 ORDER BY priority DESC, updated_at DESC"
    } else {
        " ORDER BY status ASC, priority DESC, updated_at DESC"
    };
    let mut stmt = conn
        .prepare(&format!("{DOWNLOAD_SELECT}{suffix}"))
        .map_err(|e| CoreError::Database(format!("Failed to prepare download_items: {e}")))?;
    let rows = collect_rows(
        stmt.query_map(params_from_iter(status), read_download_item_row)
            .map_err(|e| CoreError::Database(format!("Failed to query download_items: {e}")))?,
        "download_items",
    )?;
    Ok(rows
        .into_iter()
        .filter(|r| visibility.allows(&r.site_id, &r.media_id))
        .collect())
}
