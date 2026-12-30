use std::collections::{BTreeMap, BTreeSet};

use raven_model::CoreError;
use rusqlite::{params, Connection};

#[cfg(test)]
mod tests;

pub const SCHEMA_VERSION_V20: i32 = 20;
pub const SCHEMA_VERSION_V21: i32 = 21;
pub const WATCH_LATER_ID: &str = "watch-later";
pub const DEFAULT_WATCH_LATER_NAME: &str = "稍后看";

/// Exact Room v20 table DDL (35 entities: 34 regular tables + 1 FTS4 virtual table),
/// sourced verbatim from `core/database/schemas/com.raven.app.core.database.RavenDatabase/20.json`.
pub const V20_TABLE_DDLS: &[(&str, &str)] = &[
    (
        "watch_progress",
        "CREATE TABLE IF NOT EXISTS `watch_progress` (`site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `url` TEXT NOT NULL, `title` TEXT NOT NULL, `cover_url` TEXT NOT NULL, `position_ms` INTEGER NOT NULL, `duration_ms` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, `completed` INTEGER NOT NULL, `quality` TEXT, PRIMARY KEY(`site_id`, `media_id`))",
    ),
    (
        "reading_progress",
        "CREATE TABLE IF NOT EXISTS `reading_progress` (`site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `url` TEXT NOT NULL, `title` TEXT NOT NULL, `cover_url` TEXT NOT NULL, `kind` TEXT NOT NULL, `current_page` INTEGER NOT NULL, `total_pages` INTEGER NOT NULL, `scroll_offset_px` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, `completed` INTEGER NOT NULL, `series_id` TEXT, `series_title` TEXT, `series_url` TEXT, PRIMARY KEY(`site_id`, `media_id`))",
    ),
    (
        "favorites",
        "CREATE TABLE IF NOT EXISTS `favorites` (`site_id` TEXT NOT NULL, `kind` TEXT NOT NULL, `target_id` TEXT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `cover_url` TEXT NOT NULL, `added_at` INTEGER NOT NULL, `extra` TEXT NOT NULL, PRIMARY KEY(`site_id`, `kind`, `target_id`))",
    ),
    (
        "shelves",
        "CREATE TABLE IF NOT EXISTS `shelves` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `note` TEXT NOT NULL, `is_pinned` INTEGER NOT NULL, `is_system` INTEGER NOT NULL, `cover_composite_key` TEXT, `created_at` INTEGER NOT NULL, `modified_at` INTEGER NOT NULL, `is_hidden` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))",
    ),
    (
        "shelf_items",
        "CREATE TABLE IF NOT EXISTS `shelf_items` (`shelf_id` TEXT NOT NULL, `site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `url` TEXT NOT NULL, `kind` TEXT NOT NULL, `title` TEXT NOT NULL, `cover_url` TEXT NOT NULL, `position` INTEGER NOT NULL, `added_at` INTEGER NOT NULL, `completed` INTEGER NOT NULL, `duration_seconds` INTEGER, `page_count` INTEGER, `completion_changed_at` INTEGER, PRIMARY KEY(`shelf_id`, `site_id`, `media_id`), FOREIGN KEY(`shelf_id`) REFERENCES `shelves`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    ),
    (
        "smart_shelves",
        "CREATE TABLE IF NOT EXISTS `smart_shelves` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `rule` TEXT NOT NULL, `media_kind_filter` TEXT, `site_id_filter` TEXT, `is_pinned` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `filter_json` TEXT NOT NULL DEFAULT '', PRIMARY KEY(`id`))",
    ),
    (
        "page_bookmarks",
        "CREATE TABLE IF NOT EXISTS `page_bookmarks` (`id` TEXT NOT NULL, `site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `url` TEXT NOT NULL, `title` TEXT NOT NULL, `cover_url` TEXT NOT NULL, `page` INTEGER NOT NULL, `total_pages` INTEGER NOT NULL, `scroll_offset_px` INTEGER NOT NULL, `note` TEXT NOT NULL, `created_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    ),
    (
        "time_bookmarks",
        "CREATE TABLE IF NOT EXISTS `time_bookmarks` (`id` TEXT NOT NULL, `site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `url` TEXT NOT NULL, `title` TEXT NOT NULL, `cover_url` TEXT NOT NULL, `position_ms` INTEGER NOT NULL, `duration_ms` INTEGER NOT NULL, `label` TEXT NOT NULL, `group_name` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `end_position_ms` INTEGER, PRIMARY KEY(`id`))",
    ),
    (
        "image_favorites",
        "CREATE TABLE IF NOT EXISTS `image_favorites` (`id` TEXT NOT NULL, `site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `media_title` TEXT NOT NULL, `page_url` TEXT NOT NULL, `image_url` TEXT NOT NULL, `page_index` INTEGER NOT NULL, `added_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    ),
    (
        "tag_subscriptions",
        "CREATE TABLE IF NOT EXISTS `tag_subscriptions` (`site_id` TEXT NOT NULL, `slug` TEXT NOT NULL, `label` TEXT NOT NULL, `url` TEXT NOT NULL, `scope` TEXT NOT NULL, `sort_order` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `last_checked_at` INTEGER, `avg_update_interval_ms` INTEGER, `next_check_after_ms` INTEGER, PRIMARY KEY(`site_id`, `slug`, `scope`))",
    ),
    (
        "saved_searches",
        "CREATE TABLE IF NOT EXISTS `saved_searches` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `query` TEXT NOT NULL, `scope` TEXT NOT NULL, `site_ids` TEXT NOT NULL, `media_kind` TEXT, `sort` TEXT NOT NULL, `language` TEXT NOT NULL, `filters` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `last_checked_at` INTEGER, `baseline_site_ids` TEXT NOT NULL DEFAULT '[]', PRIMARY KEY(`id`))",
    ),
    (
        "update_inbox",
        "CREATE TABLE IF NOT EXISTS `update_inbox` (`id` TEXT NOT NULL, `source_kind` TEXT NOT NULL, `source_id` TEXT NOT NULL, `source_label` TEXT NOT NULL, `site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `item_json` TEXT NOT NULL, `discovered_at` INTEGER NOT NULL, `is_read` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    ),
    (
        "inbox_dismissed",
        "CREATE TABLE IF NOT EXISTS `inbox_dismissed` (`entry_key` TEXT NOT NULL, `source_kind` TEXT NOT NULL, `source_id` TEXT NOT NULL, `item_key` TEXT NOT NULL, `dismissed_at` INTEGER NOT NULL, PRIMARY KEY(`entry_key`))",
    ),
    (
        "blocked_terms",
        "CREATE TABLE IF NOT EXISTS `blocked_terms` (`site_id` TEXT NOT NULL, `term` TEXT NOT NULL, `created_at` INTEGER NOT NULL, PRIMARY KEY(`site_id`, `term`))",
    ),
    (
        "search_history",
        "CREATE TABLE IF NOT EXISTS `search_history` (`site_id` TEXT NOT NULL, `query` TEXT NOT NULL, `scope` TEXT NOT NULL, `searched_at` INTEGER NOT NULL, PRIMARY KEY(`site_id`, `query`, `scope`))",
    ),
    (
        "download_items",
        "CREATE TABLE IF NOT EXISTS `download_items` (`id` TEXT NOT NULL, `site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `url` TEXT NOT NULL, `title` TEXT NOT NULL, `cover_url` TEXT NOT NULL, `kind` TEXT NOT NULL, `status` TEXT NOT NULL, `quality` TEXT, `group_name` TEXT NOT NULL, `progress_fraction` REAL NOT NULL, `completed_units` INTEGER NOT NULL, `total_units` INTEGER NOT NULL, `downloaded_bytes` INTEGER NOT NULL, `total_bytes` INTEGER, `selected_pages` TEXT NOT NULL, `error_category` TEXT, `error_message` TEXT, `retry_at_epoch_ms` INTEGER, `priority` INTEGER NOT NULL, `storage_location` TEXT NOT NULL, `local_path` TEXT, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, `pinned_keep` INTEGER NOT NULL DEFAULT 0, `is_site_download` INTEGER, `tags_json` TEXT NOT NULL DEFAULT '[]', PRIMARY KEY(`id`))",
    ),
    (
        "playback_preferences",
        "CREATE TABLE IF NOT EXISTS `playback_preferences` (`site_id` TEXT NOT NULL, `default_speed` REAL NOT NULL, `long_press_speed` REAL NOT NULL, `seek_step_seconds` INTEGER NOT NULL, `gesture_sensitivity_seconds` INTEGER NOT NULL, `preferred_quality` TEXT NOT NULL, `auto_fullscreen` INTEGER NOT NULL, `auto_download` INTEGER NOT NULL, `subtitle_offset_ms` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`site_id`))",
    ),
    (
        "reader_preferences",
        "CREATE TABLE IF NOT EXISTS `reader_preferences` (`site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `mode` TEXT NOT NULL, `fit` TEXT NOT NULL, `start_position` TEXT NOT NULL, `crop_percent` INTEGER NOT NULL, `combine_cover` INTEGER NOT NULL, `prefer_original_images` INTEGER NOT NULL, `volume_key_paging` INTEGER NOT NULL, `reverse_volume_keys` INTEGER NOT NULL, `keep_screen_on` INTEGER NOT NULL, `brightness_percent` INTEGER NOT NULL, `color_filter` TEXT NOT NULL DEFAULT 'NONE', `color_filter_intensity` INTEGER NOT NULL DEFAULT 100, `auto_trim_margins` INTEGER NOT NULL DEFAULT 0, `auto_scroll_speed_dp` INTEGER NOT NULL DEFAULT 80, `spread_page_offset` INTEGER NOT NULL DEFAULT 0, `spread_solo_wide_pages` INTEGER NOT NULL DEFAULT 1, `spread_page_shift` INTEGER NOT NULL DEFAULT 0, `tap_zone_preset` TEXT NOT NULL DEFAULT 'CLASSIC', `strip_page_gap_dp` INTEGER NOT NULL DEFAULT 0, `smart_edge_background` INTEGER NOT NULL DEFAULT 0, `auto_webtoon_detect` INTEGER NOT NULL DEFAULT 1, `background_palette` TEXT NOT NULL DEFAULT 'OBSIDIAN', `page_animation` TEXT NOT NULL DEFAULT 'SLIDE', `tap_zone_actions` TEXT, PRIMARY KEY(`site_id`, `media_id`))",
    ),
    (
        "browse_positions",
        "CREATE TABLE IF NOT EXISTS `browse_positions` (`position_key` TEXT NOT NULL, `site_id` TEXT NOT NULL, `work_id` TEXT NOT NULL, `through_page` INTEGER NOT NULL, `shelf_id` TEXT NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`position_key`))",
    ),
    (
        "tag_translations",
        "CREATE TABLE IF NOT EXISTS `tag_translations` (`namespace` TEXT NOT NULL, `raw_slug` TEXT NOT NULL, `source` TEXT NOT NULL, `chinese_name` TEXT NOT NULL, `intro` TEXT NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`source`, `namespace`, `raw_slug`))",
    ),
    (
        "media_tag_cache",
        "CREATE TABLE IF NOT EXISTS `media_tag_cache` (`site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `tags_json` TEXT NOT NULL, `authors_json` TEXT NOT NULL DEFAULT '[]', `updated_at` INTEGER NOT NULL, PRIMARY KEY(`site_id`, `media_id`))",
    ),
    (
        "media_likes",
        "CREATE TABLE IF NOT EXISTS `media_likes` (`site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `kind` TEXT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `cover_url` TEXT NOT NULL, `author_name` TEXT NOT NULL, `tags_json` TEXT NOT NULL, `liked_at` INTEGER NOT NULL, PRIMARY KEY(`site_id`, `media_id`))",
    ),
    (
        "backup_restore_journal",
        "CREATE TABLE IF NOT EXISTS `backup_restore_journal` (`id` INTEGER NOT NULL, `restore_id` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `settings_json` TEXT NOT NULL, `site_languages_json` TEXT NOT NULL, PRIMARY KEY(`id`))",
    ),
    (
        "series_follows",
        "CREATE TABLE IF NOT EXISTS `series_follows` (`site_id` TEXT NOT NULL, `series_id` TEXT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `cover_url` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `last_checked_at` INTEGER, `seen_chapter_ids` TEXT NOT NULL, `auto_download` INTEGER NOT NULL DEFAULT 0, `avg_update_interval_ms` INTEGER, `next_check_after_ms` INTEGER, PRIMARY KEY(`site_id`, `series_id`))",
    ),
    (
        "library_search_fts",
        "CREATE VIRTUAL TABLE IF NOT EXISTS `library_search_fts` USING FTS4(`source` TEXT NOT NULL, `site_id` TEXT NOT NULL, `target_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `kind` TEXT NOT NULL, `title` TEXT NOT NULL, `subtitle` TEXT NOT NULL, `url` TEXT NOT NULL, `page_number` INTEGER NOT NULL, `position_ms` INTEGER NOT NULL, `search_text` TEXT NOT NULL, `sync_key` TEXT NOT NULL, tokenize=unicode61, notindexed=`source`, notindexed=`site_id`, notindexed=`target_id`, notindexed=`media_id`, notindexed=`kind`, notindexed=`title`, notindexed=`subtitle`, notindexed=`url`, notindexed=`page_number`, notindexed=`position_ms`, notindexed=`sync_key`, prefix=`2,3,4`)",
    ),
    (
        "local_media_metadata",
        "CREATE TABLE IF NOT EXISTS `local_media_metadata` (`local_id` TEXT NOT NULL, `title` TEXT, `author` TEXT, `series` TEXT, `language` TEXT, `tags_json` TEXT, `custom_cover_page` INTEGER, `updated_at` INTEGER, PRIMARY KEY(`local_id`))",
    ),
    (
        "series_skip_rules",
        "CREATE TABLE IF NOT EXISTS `series_skip_rules` (`site_id` TEXT NOT NULL, `series_key` TEXT NOT NULL, `intro_start_ms` INTEGER NOT NULL DEFAULT 0, `intro_end_ms` INTEGER NOT NULL DEFAULT 0, `outro_start_ms` INTEGER NOT NULL DEFAULT 0, `auto_skip` INTEGER NOT NULL DEFAULT 1, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`site_id`, `series_key`))",
    ),
    (
        "favorite_folders",
        "CREATE TABLE IF NOT EXISTS `favorite_folders` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `position` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    ),
    (
        "favorite_folder_items",
        "CREATE TABLE IF NOT EXISTS `favorite_folder_items` (`folder_id` TEXT NOT NULL, `site_id` TEXT NOT NULL, `kind` TEXT NOT NULL, `target_id` TEXT NOT NULL, `added_at` INTEGER NOT NULL, PRIMARY KEY(`folder_id`, `site_id`, `kind`, `target_id`), FOREIGN KEY(`folder_id`) REFERENCES `favorite_folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`site_id`, `kind`, `target_id`) REFERENCES `favorites`(`site_id`, `kind`, `target_id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    ),
    (
        "media_author_overrides",
        "CREATE TABLE IF NOT EXISTS `media_author_overrides` (`site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `authors_json` TEXT NOT NULL DEFAULT '[]', `updated_at` INTEGER NOT NULL, PRIMARY KEY(`site_id`, `media_id`))",
    ),
    (
        "media_tag_overrides",
        "CREATE TABLE IF NOT EXISTS `media_tag_overrides` (`site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `tags_json` TEXT NOT NULL DEFAULT '[]', `updated_at` INTEGER NOT NULL, PRIMARY KEY(`site_id`, `media_id`))",
    ),
    (
        "novel_preferences",
        "CREATE TABLE IF NOT EXISTS `novel_preferences` (`site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `font_size_sp` INTEGER NOT NULL, `line_height` REAL NOT NULL, `paragraph_spacing_dp` INTEGER NOT NULL, `paragraph_indent_chars` INTEGER NOT NULL, `horizontal_margin_dp` INTEGER NOT NULL, `reading_direction` TEXT NOT NULL, `theme_id` TEXT NOT NULL, `keep_screen_on` INTEGER NOT NULL, `brightness_percent` INTEGER NOT NULL DEFAULT 100, `auto_scroll_speed_dp` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`site_id`, `media_id`))",
    ),
    (
        "novel_annotations",
        "CREATE TABLE IF NOT EXISTS `novel_annotations` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `chapter_id` TEXT NOT NULL, `chapter_title` TEXT NOT NULL DEFAULT '', `chapter_index` INTEGER NOT NULL DEFAULT 0, `block_index` INTEGER NOT NULL DEFAULT 0, `start_offset` INTEGER NOT NULL DEFAULT -1, `end_offset` INTEGER NOT NULL DEFAULT -1, `text_excerpt` TEXT, `note` TEXT, `color` TEXT, `created_at` INTEGER NOT NULL DEFAULT 0, `updated_at` INTEGER NOT NULL DEFAULT 0)",
    ),
    (
        "reading_sessions",
        "CREATE TABLE IF NOT EXISTS `reading_sessions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `media_title` TEXT NOT NULL DEFAULT '', `media_kind` TEXT NOT NULL, `started_at` INTEGER NOT NULL, `duration_ms` INTEGER NOT NULL, `pages_read` INTEGER NOT NULL DEFAULT 0)",
    ),
    (
        "feed_events",
        "CREATE TABLE IF NOT EXISTS `feed_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `site_id` TEXT NOT NULL, `media_id` TEXT NOT NULL, `event_type` TEXT NOT NULL, `occurred_at` INTEGER NOT NULL)",
    ),
];

/// Exact Room v20 index DDL (47 indices), sourced verbatim from `20.json`.
pub const V20_INDEX_DDLS: &[(&str, &str)] = &[
    (
        "index_watch_progress_updated_at",
        "CREATE INDEX IF NOT EXISTS `index_watch_progress_updated_at` ON `watch_progress` (`updated_at` DESC)",
    ),
    (
        "index_watch_progress_site_id_updated_at",
        "CREATE INDEX IF NOT EXISTS `index_watch_progress_site_id_updated_at` ON `watch_progress` (`site_id` ASC, `updated_at` DESC)",
    ),
    (
        "index_reading_progress_updated_at",
        "CREATE INDEX IF NOT EXISTS `index_reading_progress_updated_at` ON `reading_progress` (`updated_at` DESC)",
    ),
    (
        "index_reading_progress_site_id_updated_at",
        "CREATE INDEX IF NOT EXISTS `index_reading_progress_site_id_updated_at` ON `reading_progress` (`site_id` ASC, `updated_at` DESC)",
    ),
    (
        "index_favorites_added_at",
        "CREATE INDEX IF NOT EXISTS `index_favorites_added_at` ON `favorites` (`added_at` DESC)",
    ),
    (
        "index_favorites_kind_added_at",
        "CREATE INDEX IF NOT EXISTS `index_favorites_kind_added_at` ON `favorites` (`kind` ASC, `added_at` DESC)",
    ),
    (
        "index_favorites_site_id_kind_added_at",
        "CREATE INDEX IF NOT EXISTS `index_favorites_site_id_kind_added_at` ON `favorites` (`site_id` ASC, `kind` ASC, `added_at` DESC)",
    ),
    (
        "index_shelves_is_pinned_modified_at",
        "CREATE INDEX IF NOT EXISTS `index_shelves_is_pinned_modified_at` ON `shelves` (`is_pinned` DESC, `modified_at` DESC)",
    ),
    (
        "index_shelf_items_shelf_id_position",
        "CREATE INDEX IF NOT EXISTS `index_shelf_items_shelf_id_position` ON `shelf_items` (`shelf_id` ASC, `position` ASC)",
    ),
    (
        "index_shelf_items_shelf_id_added_at",
        "CREATE INDEX IF NOT EXISTS `index_shelf_items_shelf_id_added_at` ON `shelf_items` (`shelf_id` ASC, `added_at` DESC)",
    ),
    (
        "index_shelf_items_site_id_media_id",
        "CREATE INDEX IF NOT EXISTS `index_shelf_items_site_id_media_id` ON `shelf_items` (`site_id`, `media_id`)",
    ),
    (
        "index_smart_shelves_is_pinned_created_at",
        "CREATE INDEX IF NOT EXISTS `index_smart_shelves_is_pinned_created_at` ON `smart_shelves` (`is_pinned` DESC, `created_at` DESC)",
    ),
    (
        "index_page_bookmarks_site_id_media_id_page",
        "CREATE INDEX IF NOT EXISTS `index_page_bookmarks_site_id_media_id_page` ON `page_bookmarks` (`site_id`, `media_id`, `page`)",
    ),
    (
        "index_page_bookmarks_created_at",
        "CREATE INDEX IF NOT EXISTS `index_page_bookmarks_created_at` ON `page_bookmarks` (`created_at` DESC)",
    ),
    (
        "index_time_bookmarks_site_id_media_id_position_ms",
        "CREATE INDEX IF NOT EXISTS `index_time_bookmarks_site_id_media_id_position_ms` ON `time_bookmarks` (`site_id`, `media_id`, `position_ms`)",
    ),
    (
        "index_time_bookmarks_created_at",
        "CREATE INDEX IF NOT EXISTS `index_time_bookmarks_created_at` ON `time_bookmarks` (`created_at` DESC)",
    ),
    (
        "index_image_favorites_site_id_media_id_page_index",
        "CREATE INDEX IF NOT EXISTS `index_image_favorites_site_id_media_id_page_index` ON `image_favorites` (`site_id`, `media_id`, `page_index`)",
    ),
    (
        "index_image_favorites_added_at",
        "CREATE INDEX IF NOT EXISTS `index_image_favorites_added_at` ON `image_favorites` (`added_at` DESC)",
    ),
    (
        "index_tag_subscriptions_site_id_sort_order",
        "CREATE INDEX IF NOT EXISTS `index_tag_subscriptions_site_id_sort_order` ON `tag_subscriptions` (`site_id` ASC, `sort_order` ASC)",
    ),
    (
        "index_saved_searches_created_at",
        "CREATE INDEX IF NOT EXISTS `index_saved_searches_created_at` ON `saved_searches` (`created_at` DESC)",
    ),
    (
        "index_update_inbox_is_read_discovered_at",
        "CREATE INDEX IF NOT EXISTS `index_update_inbox_is_read_discovered_at` ON `update_inbox` (`is_read` ASC, `discovered_at` DESC)",
    ),
    (
        "index_update_inbox_source_kind_source_id",
        "CREATE INDEX IF NOT EXISTS `index_update_inbox_source_kind_source_id` ON `update_inbox` (`source_kind`, `source_id`)",
    ),
    (
        "index_update_inbox_site_id_discovered_at",
        "CREATE INDEX IF NOT EXISTS `index_update_inbox_site_id_discovered_at` ON `update_inbox` (`site_id` ASC, `discovered_at` DESC)",
    ),
    (
        "index_inbox_dismissed_source_kind_source_id",
        "CREATE INDEX IF NOT EXISTS `index_inbox_dismissed_source_kind_source_id` ON `inbox_dismissed` (`source_kind`, `source_id`)",
    ),
    (
        "index_blocked_terms_site_id",
        "CREATE INDEX IF NOT EXISTS `index_blocked_terms_site_id` ON `blocked_terms` (`site_id`)",
    ),
    (
        "index_search_history_site_id_searched_at",
        "CREATE INDEX IF NOT EXISTS `index_search_history_site_id_searched_at` ON `search_history` (`site_id` ASC, `searched_at` DESC)",
    ),
    (
        "index_download_items_status_priority_updated_at",
        "CREATE INDEX IF NOT EXISTS `index_download_items_status_priority_updated_at` ON `download_items` (`status` ASC, `priority` DESC, `updated_at` DESC)",
    ),
    (
        "index_download_items_status_priority_created_at",
        "CREATE INDEX IF NOT EXISTS `index_download_items_status_priority_created_at` ON `download_items` (`status` ASC, `priority` DESC, `created_at` DESC)",
    ),
    (
        "index_download_items_site_id_media_id",
        "CREATE INDEX IF NOT EXISTS `index_download_items_site_id_media_id` ON `download_items` (`site_id`, `media_id`)",
    ),
    (
        "index_reader_preferences_site_id",
        "CREATE INDEX IF NOT EXISTS `index_reader_preferences_site_id` ON `reader_preferences` (`site_id`)",
    ),
    (
        "index_browse_positions_updated_at",
        "CREATE INDEX IF NOT EXISTS `index_browse_positions_updated_at` ON `browse_positions` (`updated_at` DESC)",
    ),
    (
        "index_tag_translations_raw_slug",
        "CREATE INDEX IF NOT EXISTS `index_tag_translations_raw_slug` ON `tag_translations` (`raw_slug`)",
    ),
    (
        "index_tag_translations_chinese_name",
        "CREATE INDEX IF NOT EXISTS `index_tag_translations_chinese_name` ON `tag_translations` (`chinese_name`)",
    ),
    (
        "index_tag_translations_source",
        "CREATE INDEX IF NOT EXISTS `index_tag_translations_source` ON `tag_translations` (`source`)",
    ),
    (
        "index_media_tag_cache_updated_at",
        "CREATE INDEX IF NOT EXISTS `index_media_tag_cache_updated_at` ON `media_tag_cache` (`updated_at` DESC)",
    ),
    (
        "index_media_likes_liked_at",
        "CREATE INDEX IF NOT EXISTS `index_media_likes_liked_at` ON `media_likes` (`liked_at` DESC)",
    ),
    (
        "index_series_follows_site_id",
        "CREATE INDEX IF NOT EXISTS `index_series_follows_site_id` ON `series_follows` (`site_id`)",
    ),
    (
        "index_favorite_folders_position",
        "CREATE INDEX IF NOT EXISTS `index_favorite_folders_position` ON `favorite_folders` (`position`)",
    ),
    (
        "index_favorite_folder_items_site_id_kind_target_id",
        "CREATE INDEX IF NOT EXISTS `index_favorite_folder_items_site_id_kind_target_id` ON `favorite_folder_items` (`site_id`, `kind`, `target_id`)",
    ),
    (
        "index_favorite_folder_items_folder_id",
        "CREATE INDEX IF NOT EXISTS `index_favorite_folder_items_folder_id` ON `favorite_folder_items` (`folder_id`)",
    ),
    (
        "index_novel_preferences_site_id",
        "CREATE INDEX IF NOT EXISTS `index_novel_preferences_site_id` ON `novel_preferences` (`site_id`)",
    ),
    (
        "index_novel_annotations_site_id_media_id_chapter_id",
        "CREATE INDEX IF NOT EXISTS `index_novel_annotations_site_id_media_id_chapter_id` ON `novel_annotations` (`site_id`, `media_id`, `chapter_id`)",
    ),
    (
        "index_novel_annotations_created_at",
        "CREATE INDEX IF NOT EXISTS `index_novel_annotations_created_at` ON `novel_annotations` (`created_at` DESC)",
    ),
    (
        "index_reading_sessions_media_kind_started_at",
        "CREATE INDEX IF NOT EXISTS `index_reading_sessions_media_kind_started_at` ON `reading_sessions` (`media_kind` ASC, `started_at` DESC)",
    ),
    (
        "index_reading_sessions_site_id_media_id_started_at",
        "CREATE INDEX IF NOT EXISTS `index_reading_sessions_site_id_media_id_started_at` ON `reading_sessions` (`site_id` ASC, `media_id` ASC, `started_at` DESC)",
    ),
    (
        "index_feed_events_site_id_media_id",
        "CREATE INDEX IF NOT EXISTS `index_feed_events_site_id_media_id` ON `feed_events` (`site_id`, `media_id`)",
    ),
    (
        "index_feed_events_occurred_at",
        "CREATE INDEX IF NOT EXISTS `index_feed_events_occurred_at` ON `feed_events` (`occurred_at`)",
    ),
];

/// Additive v21 tables introduced on top of Room v20 without altering any existing v20 table.
pub const V21_ADDITIVE_DDLS: &[&str] = &[
    "CREATE TABLE IF NOT EXISTS `app_settings` (`key` TEXT PRIMARY KEY, `value_type` TEXT NOT NULL, `value_text` TEXT NOT NULL, `updated_at` INTEGER NOT NULL)",
    // Aggregate-only sources have no per-item inbox payload and cannot be represented as tag rows.
    "CREATE TABLE IF NOT EXISTS `raven_v2_subscription_totals` (site_id TEXT NOT NULL, id TEXT NOT NULL, title TEXT NOT NULL, unread_count INTEGER NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY(site_id,id))",
    "CREATE TABLE IF NOT EXISTS `raven_v2_local_books` (media_id TEXT PRIMARY KEY NOT NULL, location TEXT NOT NULL, owns_read INTEGER NOT NULL)",
    "CREATE TABLE IF NOT EXISTS `raven_v2_kv` (`key` TEXT PRIMARY KEY, `value` TEXT NOT NULL)",
];

const FTS_INSERT_PREFIX: &str =
    "INSERT INTO library_search_fts (source, site_id, target_id, media_id, kind, title, subtitle, url, page_number, position_ms, search_text, sync_key)";

const REMOTE_URL_EXPR: &str =
    "CASE WHEN src.site_id <> 'local' AND (src.url LIKE 'https://%' OR src.url LIKE 'http://%') THEN src.url ELSE '' END";

struct FtsSource {
    table: &'static str,
    key: &'static [&'static str],
    target: &'static str,
    site: &'static str,
    media: &'static str,
    kind: &'static str,
    title: &'static str,
    subtitle: &'static str,
    url: &'static str,
    page: &'static str,
    position: &'static str,
    search_text: Option<&'static str>,
}

impl FtsSource {
    const fn default_with(table: &'static str, key: &'static [&'static str]) -> Self {
        Self {
            table,
            key,
            target: "src.media_id",
            site: "src.site_id",
            media: "src.media_id",
            kind: "''",
            title: "src.title",
            subtitle: "''",
            url: REMOTE_URL_EXPR,
            page: "0",
            position: "-1",
            search_text: None,
        }
    }

    fn sync_key(&self) -> String {
        let mut parts = Vec::with_capacity(self.key.len() + 1);
        parts.push(format!("hex('{}')", self.table));
        for col in self.key {
            parts.push(format!("hex(src.{col})"));
        }
        parts.join(" || 'x' || ")
    }

    fn projection(&self) -> String {
        let search_text = match self.search_text {
            Some(custom) => custom.to_string(),
            None => format!("{} || ' ' || {}", self.title, self.subtitle),
        };
        [
            format!("'{}'", self.table),
            self.site.to_string(),
            self.target.to_string(),
            self.media.to_string(),
            self.kind.to_string(),
            self.title.to_string(),
            self.subtitle.to_string(),
            self.url.to_string(),
            self.page.to_string(),
            self.position.to_string(),
            search_text,
            self.sync_key(),
        ]
        .join(", ")
    }

    fn update_condition(&self, projection: &str) -> String {
        let mut cols = BTreeSet::new();
        let mut ordered = Vec::new();
        let bytes = projection.as_bytes();
        let mut i = 0;
        while i + 4 <= bytes.len() {
            if &bytes[i..i + 4] == b"src." {
                let start = i + 4;
                let mut end = start;
                while end < bytes.len() && (bytes[end].is_ascii_lowercase() || bytes[end] == b'_') {
                    end += 1;
                }
                if end > start {
                    let col = &projection[start..end];
                    if cols.insert(col) {
                        ordered.push(format!("OLD.{col} IS NOT NEW.{col}"));
                    }
                    i = end;
                    continue;
                }
            }
            i += 1;
        }
        ordered.join(" OR ")
    }
}

/// All 14 FTS4 source tables verbatim from v1 `LibrarySearchIndex.kt`.
const FTS_SOURCES: &[FtsSource] = &[
    FtsSource {
        target: "src.target_id",
        media: "src.target_id",
        kind: "src.kind",
        ..FtsSource::default_with("favorites", &["site_id", "kind", "target_id"])
    },
    FtsSource {
        kind: "CASE WHEN src.quality GLOB 'track:[0-9]*' AND substr(src.quality, 7) NOT GLOB '*[^0-9]*' THEN 'AUDIO' ELSE 'VIDEO' END",
        ..FtsSource::default_with("watch_progress", &["site_id", "media_id"])
    },
    FtsSource {
        kind: "src.kind",
        subtitle: "COALESCE(src.series_title, '')",
        ..FtsSource::default_with("reading_progress", &["site_id", "media_id"])
    },
    FtsSource {
        target: "src.id",
        site: "''",
        media: "''",
        title: "src.name",
        url: "''",
        ..FtsSource::default_with("shelves", &["id"])
    },
    FtsSource {
        target: "src.id",
        site: "''",
        media: "''",
        title: "src.name",
        url: "''",
        ..FtsSource::default_with("smart_shelves", &["id"])
    },
    FtsSource {
        kind: "src.kind",
        ..FtsSource::default_with("shelf_items", &["shelf_id", "site_id", "media_id"])
    },
    FtsSource {
        target: "src.id",
        subtitle: "src.note",
        page: "src.page",
        ..FtsSource::default_with("page_bookmarks", &["id"])
    },
    FtsSource {
        target: "src.id",
        kind: "'VIDEO'",
        subtitle: "src.label",
        position: "src.position_ms",
        ..FtsSource::default_with("time_bookmarks", &["id"])
    },
    FtsSource {
        target: "src.id",
        title: "src.media_title",
        url: "''",
        page: "src.page_index",
        ..FtsSource::default_with("image_favorites", &["id"])
    },
    FtsSource {
        target: "src.id",
        kind: "src.kind",
        ..FtsSource::default_with("download_items", &["id"])
    },
    FtsSource {
        kind: "src.kind",
        subtitle: "src.author_name",
        ..FtsSource::default_with("media_likes", &["site_id", "media_id"])
    },
    FtsSource {
        target: "src.raw_slug",
        site: "''",
        media: "''",
        title: "src.chinese_name",
        subtitle: "src.raw_slug",
        url: "''",
        ..FtsSource::default_with("tag_translations", &["source", "namespace", "raw_slug"])
    },
    FtsSource {
        target: "src.series_id",
        media: "src.series_id",
        kind: "'SERIAL_COMIC'",
        ..FtsSource::default_with("series_follows", &["site_id", "series_id"])
    },
    FtsSource {
        target: "src.local_id",
        site: "'local'",
        media: "src.local_id",
        kind: "'COMIC'",
        title: "COALESCE(src.title, '')",
        subtitle: "COALESCE(src.author, '')",
        url: "''",
        search_text: Some(
            "COALESCE(src.title, '') || ' ' || COALESCE(src.author, '') || ' ' || COALESCE(src.series, '') || ' ' || COALESCE(src.language, '') || ' ' || COALESCE(src.tags_json, '')",
        ),
        ..FtsSource::default_with("local_media_metadata", &["local_id"])
    },
];

pub fn fts_source_table_names() -> Vec<&'static str> {
    FTS_SOURCES.iter().map(|s| s.table).collect()
}

/// Applies the schema version state machine on open:
/// - `0`: fresh install -> creates all 35 v20 tables, 47 indices, 42 FTS4 triggers,
///   seeds `watch-later`, creates additive v21 tables, sets `user_version = 21`.
/// - `20`: additive upgrade -> ensures missing tables/indices/FTS4/seed/v21 tables exist
///   in a single transaction without altering existing v20 rows, sets `user_version = 21`.
/// - `21`: idempotently ensures additive v21 tables exist.
/// - `1..=19` or `< 0` or `> 21`: explicit error (refuse silent corruption or downgrade).
pub fn migrate_schema(conn: &mut Connection, now_ms: i64) -> Result<(), CoreError> {
    let version: i32 = conn
        .query_row("PRAGMA user_version", [], |row| row.get(0))
        .map_err(|e| CoreError::Database(format!("Failed to query user_version: {e}")))?;

    match version {
        0 => {
            let tx = conn
                .transaction()
                .map_err(|e| CoreError::Database(format!("Failed to begin v21 init tx: {e}")))?;
            create_v20_tables_and_indices(&tx)?;
            install_fts_triggers(&tx)?;
            seed_watch_later(&tx, now_ms)?;
            create_v21_additive_tables(&tx)?;
            tx.execute_batch(&format!("PRAGMA user_version = {SCHEMA_VERSION_V21};"))
                .map_err(|e| CoreError::Database(format!("Failed to set user_version=21: {e}")))?;
            tx.commit()
                .map_err(|e| CoreError::Database(format!("Failed to commit v21 init tx: {e}")))?;
            Ok(())
        }
        SCHEMA_VERSION_V20 => {
            let tx = conn.transaction().map_err(|e| {
                CoreError::Database(format!("Failed to begin v20->v21 migration tx: {e}"))
            })?;
            // Inspect before creating missing tables: source triggers survive a dropped FTS table.
            let indexed: bool = tx
                .query_row(
                    "SELECT EXISTS(SELECT 1 FROM sqlite_master WHERE type='table' AND name='library_search_fts')",
                    [],
                    |row| row.get(0),
                )
                .map_err(|e| CoreError::Database(format!("Failed to inspect FTS4 table: {e}")))?;
            create_v20_tables_and_indices(&tx)?;
            let repaired = ensure_fts_triggers(&tx)?;
            if !indexed || repaired {
                rebuild_fts_index(&tx)?;
            }
            seed_watch_later(&tx, now_ms)?;
            create_v21_additive_tables(&tx)?;
            tx.execute_batch(&format!("PRAGMA user_version = {SCHEMA_VERSION_V21};"))
                .map_err(|e| CoreError::Database(format!("Failed to set user_version=21: {e}")))?;
            tx.commit().map_err(|e| {
                CoreError::Database(format!("Failed to commit v20->v21 migration tx: {e}"))
            })?;
            Ok(())
        }
        SCHEMA_VERSION_V21 => {
            create_v21_additive_tables(conn)?;
            Ok(())
        }
        v if v > SCHEMA_VERSION_V21 => Err(CoreError::Database(format!(
            "Refusing to downgrade database schema from v{v} to v{SCHEMA_VERSION_V21}"
        ))),
        v => Err(CoreError::Database(format!(
            "Unsupported legacy database schema version v{v}; expected 0, 20, or 21"
        ))),
    }
}

fn create_v20_tables_and_indices(conn: &Connection) -> Result<(), CoreError> {
    for (name, ddl) in V20_TABLE_DDLS {
        conn.execute_batch(ddl)
            .map_err(|e| CoreError::Database(format!("Failed to create table `{name}`: {e}")))?;
    }
    for (name, ddl) in V20_INDEX_DDLS {
        conn.execute_batch(ddl)
            .map_err(|e| CoreError::Database(format!("Failed to create index `{name}`: {e}")))?;
    }
    Ok(())
}

fn create_v21_additive_tables(conn: &Connection) -> Result<(), CoreError> {
    for ddl in V21_ADDITIVE_DDLS {
        conn.execute_batch(ddl).map_err(|e| {
            CoreError::Database(format!("Failed to create v21 additive table: {e}"))
        })?;
    }
    Ok(())
}

pub fn seed_watch_later(conn: &Connection, now_ms: i64) -> Result<(), CoreError> {
    conn.execute(
        "INSERT OR IGNORE INTO shelves
         (id, name, note, is_pinned, is_system, cover_composite_key, created_at, modified_at, is_hidden)
         VALUES (?1, ?2, '', 0, 1, NULL, ?3, ?4, 0)",
        params![WATCH_LATER_ID, DEFAULT_WATCH_LATER_NAME, now_ms, now_ms],
    )
    .map_err(|e| CoreError::Database(format!("Failed to seed watch-later shelf: {e}")))?;
    Ok(())
}

pub fn install_fts_triggers(conn: &Connection) -> Result<(), CoreError> {
    ensure_fts_triggers(conn).map(|_| ())
}

/// A missing or stale trigger may have left changes unindexed before this upgrade.
/// Compare the expected SQL for each reserved name, ignoring unrelated triggers.
fn ensure_fts_triggers(conn: &Connection) -> Result<bool, CoreError> {
    let inspect = |e| CoreError::Database(format!("Failed to inspect FTS4 triggers: {e}"));
    let existing = conn
        .prepare(
            "SELECT name, sql FROM sqlite_master
             WHERE type='trigger' AND name GLOB 'library_search_sync_*'",
        )
        .map_err(inspect)?
        .query_map([], |row| {
            Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?))
        })
        .map_err(inspect)?
        .collect::<rusqlite::Result<BTreeMap<_, _>>>()
        .map_err(inspect)?;
    let mut changed = false;
    for (name, sql) in FTS_SOURCES.iter().flat_map(source_triggers) {
        if let Some(installed) = existing.get(&name) {
            if installed == &sql {
                continue;
            }
            conn.execute(&format!("DROP TRIGGER {name}"), [])
                .map_err(|e| {
                    CoreError::Database(format!("Failed to replace FTS4 trigger `{name}`: {e}"))
                })?;
        }
        conn.execute(&sql, []).map_err(|e| {
            CoreError::Database(format!("Failed to install FTS4 trigger `{name}`: {e}"))
        })?;
        changed = true;
    }
    Ok(changed)
}

pub fn drop_fts_triggers(conn: &Connection) -> Result<(), CoreError> {
    for source in FTS_SOURCES {
        let prefix = format!("library_search_sync_{}", source.table);
        let sql = format!(
            "DROP TRIGGER IF EXISTS {prefix}_insert;\
             DROP TRIGGER IF EXISTS {prefix}_update;\
             DROP TRIGGER IF EXISTS {prefix}_delete;"
        );
        conn.execute_batch(&sql).map_err(|e| {
            CoreError::Database(format!(
                "Failed to drop FTS4 triggers for `{}`: {e}",
                source.table
            ))
        })?;
    }
    Ok(())
}

pub fn rebuild_fts_index(conn: &Connection) -> Result<(), CoreError> {
    conn.execute("DELETE FROM `library_search_fts`", [])
        .map_err(|e| CoreError::Database(format!("Failed to clear library_search_fts: {e}")))?;
    for source in FTS_SOURCES {
        let projection = source.projection();
        let sql = format!(
            "{FTS_INSERT_PREFIX} SELECT {projection} FROM `{}` AS src",
            source.table
        );
        conn.execute(&sql, []).map_err(|e| {
            CoreError::Database(format!(
                "Failed to rebuild FTS4 index for `{}`: {e}",
                source.table
            ))
        })?;
    }
    Ok(())
}

fn source_triggers(source: &FtsSource) -> [(String, String); 3] {
    let trigger = |operation: &str, body: String| {
        let name = format!("library_search_sync_{}_{operation}", source.table);
        let sql = format!("CREATE TRIGGER {name} {body}");
        (name, sql)
    };
    let table = format!("`{}`", source.table);
    let projection = source.projection();
    let sync_key = source.sync_key();
    let update_cond = source.update_condition(&projection);

    let insert_values = projection.replace("src.", "NEW.");
    let delete_new = format!(
        "DELETE FROM library_search_fts WHERE sync_key = {};",
        sync_key.replace("src.", "NEW.")
    );
    let delete_old = format!(
        "DELETE FROM library_search_fts WHERE sync_key = {};",
        sync_key.replace("src.", "OLD.")
    );
    let insert_stmt = format!("{FTS_INSERT_PREFIX} VALUES ({insert_values});");

    [
        trigger(
            "insert",
            format!("AFTER INSERT ON {table} BEGIN {delete_new} {insert_stmt} END"),
        ),
        trigger(
            "update",
            format!(
                "AFTER UPDATE ON {table} WHEN {update_cond} BEGIN {delete_old} {insert_stmt} END"
            ),
        ),
        trigger(
            "delete",
            format!("AFTER DELETE ON {table} BEGIN {delete_old} END"),
        ),
    ]
}
