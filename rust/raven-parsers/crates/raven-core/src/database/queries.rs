//! SELECT templates for the Room connection. Only arity crosses JNI. Values, including
//! hidden site identifiers and search queries, remain bound parameters in the host.
use crate::{put_text, wire::Reader};

// Explicit v20 column projections matching core/database/schemas/.../20.json and
// RustRowMappers.kt positional decoders. Never use `SELECT *` / `alias.*`: SQLite
// `ALTER TABLE ... ADD COLUMN` appends new columns at the end, so upgraded databases
// can have a different physical column order than a fresh v20 table.
const BACKUP_RESTORE_JOURNAL_COLS: &str =
    "id,restore_id,created_at,settings_json,site_languages_json";
const BLOCKED_TERMS_COLS: &str = "site_id,term,created_at";
const BROWSE_POSITIONS_COLS: &str = "position_key,site_id,work_id,through_page,shelf_id,updated_at";
const DOWNLOAD_ITEMS_COLS: &str = "id,site_id,media_id,url,title,cover_url,kind,status,quality,group_name,progress_fraction,completed_units,total_units,downloaded_bytes,total_bytes,selected_pages,error_category,error_message,retry_at_epoch_ms,priority,storage_location,local_path,created_at,updated_at,pinned_keep,is_site_download,tags_json";
const FAVORITE_FOLDER_ITEMS_COLS: &str = "folder_id,site_id,kind,target_id,added_at";
const FAVORITE_FOLDERS_COLS: &str = "id,name,position,created_at,updated_at";
const FAVORITES_COLS: &str = "site_id,kind,target_id,title,url,cover_url,added_at,extra";
const IMAGE_FAVORITES_COLS: &str =
    "id,site_id,media_id,media_title,page_url,image_url,page_index,added_at";
const LOCAL_MEDIA_METADATA_COLS: &str =
    "local_id,title,author,series,language,tags_json,custom_cover_page,updated_at";
const MEDIA_AUTHOR_OVERRIDES_COLS: &str = "site_id,media_id,authors_json,updated_at";
const MEDIA_LIKES_COLS: &str =
    "site_id,media_id,kind,title,url,cover_url,author_name,tags_json,liked_at";
const MEDIA_TAG_CACHE_COLS: &str = "site_id,media_id,tags_json,authors_json,updated_at";
const MEDIA_TAG_OVERRIDES_COLS: &str = "site_id,media_id,tags_json,updated_at";
const NOVEL_ANNOTATIONS_COLS: &str = "id,site_id,media_id,chapter_id,chapter_title,chapter_index,block_index,start_offset,end_offset,text_excerpt,note,color,created_at,updated_at";
const NOVEL_PREFERENCES_COLS: &str = "site_id,media_id,font_size_sp,line_height,paragraph_spacing_dp,paragraph_indent_chars,horizontal_margin_dp,reading_direction,theme_id,keep_screen_on,brightness_percent,auto_scroll_speed_dp";
const PAGE_BOOKMARKS_COLS: &str =
    "id,site_id,media_id,url,title,cover_url,page,total_pages,scroll_offset_px,note,created_at";
const PLAYBACK_PREFERENCES_COLS: &str = "site_id,default_speed,long_press_speed,seek_step_seconds,gesture_sensitivity_seconds,preferred_quality,auto_fullscreen,auto_download,subtitle_offset_ms";
const READER_PREFERENCES_COLS: &str = "site_id,media_id,mode,fit,start_position,crop_percent,combine_cover,prefer_original_images,volume_key_paging,reverse_volume_keys,keep_screen_on,brightness_percent,color_filter,color_filter_intensity,auto_trim_margins,auto_scroll_speed_dp,spread_page_offset,spread_solo_wide_pages,spread_page_shift,tap_zone_preset,strip_page_gap_dp,smart_edge_background,auto_webtoon_detect,background_palette,page_animation,tap_zone_actions";
const READING_PROGRESS_COLS: &str = "site_id,media_id,url,title,cover_url,kind,current_page,total_pages,scroll_offset_px,updated_at,completed,series_id,series_title,series_url";
const READING_SESSIONS_COLS: &str =
    "id,site_id,media_id,media_title,media_kind,started_at,duration_ms,pages_read";
const SAVED_SEARCHES_COLS: &str = "id,name,query,scope,site_ids,media_kind,sort,language,filters,created_at,last_checked_at,baseline_site_ids";
const SEARCH_HISTORY_COLS: &str = "site_id,query,scope,searched_at";
const SERIES_FOLLOWS_COLS: &str = "site_id,series_id,title,url,cover_url,created_at,last_checked_at,seen_chapter_ids,auto_download,avg_update_interval_ms,next_check_after_ms";
const SERIES_SKIP_RULES_COLS: &str =
    "site_id,series_key,intro_start_ms,intro_end_ms,outro_start_ms,auto_skip,updated_at";
const SHELF_ITEMS_COLS: &str = "shelf_id,site_id,media_id,url,kind,title,cover_url,position,added_at,completed,duration_seconds,page_count,completion_changed_at";
const SHELVES_COLS: &str =
    "id,name,note,is_pinned,is_system,cover_composite_key,created_at,modified_at,is_hidden";
const SMART_SHELVES_COLS: &str =
    "id,name,rule,media_kind_filter,site_id_filter,is_pinned,created_at,filter_json";
const TAG_SUBSCRIPTIONS_COLS: &str = "site_id,slug,label,url,scope,sort_order,created_at,last_checked_at,avg_update_interval_ms,next_check_after_ms";
const TAG_TRANSLATIONS_COLS: &str = "namespace,raw_slug,source,chinese_name,intro,updated_at";
const TIME_BOOKMARKS_COLS: &str = "id,site_id,media_id,url,title,cover_url,position_ms,duration_ms,label,group_name,created_at,end_position_ms";
const UPDATE_INBOX_COLS: &str =
    "id,source_kind,source_id,source_label,site_id,media_id,item_json,discovered_at,is_read";
const WATCH_PROGRESS_COLS: &str =
    "site_id,media_id,url,title,cover_url,position_ms,duration_ms,updated_at,completed,quality";

#[cfg(all(test, feature = "sqlite"))]
pub(super) const TABLE_COLUMNS: &[(&str, &str)] = &[
    ("backup_restore_journal", BACKUP_RESTORE_JOURNAL_COLS),
    ("blocked_terms", BLOCKED_TERMS_COLS),
    ("browse_positions", BROWSE_POSITIONS_COLS),
    ("download_items", DOWNLOAD_ITEMS_COLS),
    ("favorite_folder_items", FAVORITE_FOLDER_ITEMS_COLS),
    ("favorite_folders", FAVORITE_FOLDERS_COLS),
    ("favorites", FAVORITES_COLS),
    ("image_favorites", IMAGE_FAVORITES_COLS),
    ("local_media_metadata", LOCAL_MEDIA_METADATA_COLS),
    ("media_author_overrides", MEDIA_AUTHOR_OVERRIDES_COLS),
    ("media_likes", MEDIA_LIKES_COLS),
    ("media_tag_cache", MEDIA_TAG_CACHE_COLS),
    ("media_tag_overrides", MEDIA_TAG_OVERRIDES_COLS),
    ("novel_annotations", NOVEL_ANNOTATIONS_COLS),
    ("novel_preferences", NOVEL_PREFERENCES_COLS),
    ("page_bookmarks", PAGE_BOOKMARKS_COLS),
    ("playback_preferences", PLAYBACK_PREFERENCES_COLS),
    ("reader_preferences", READER_PREFERENCES_COLS),
    ("reading_progress", READING_PROGRESS_COLS),
    ("reading_sessions", READING_SESSIONS_COLS),
    ("saved_searches", SAVED_SEARCHES_COLS),
    ("search_history", SEARCH_HISTORY_COLS),
    ("series_follows", SERIES_FOLLOWS_COLS),
    ("series_skip_rules", SERIES_SKIP_RULES_COLS),
    ("shelf_items", SHELF_ITEMS_COLS),
    ("shelves", SHELVES_COLS),
    ("smart_shelves", SMART_SHELVES_COLS),
    ("tag_subscriptions", TAG_SUBSCRIPTIONS_COLS),
    ("tag_translations", TAG_TRANSLATIONS_COLS),
    ("time_bookmarks", TIME_BOOKMARKS_COLS),
    ("update_inbox", UPDATE_INBOX_COLS),
    ("watch_progress", WATCH_PROGRESS_COLS),
];

fn qualified_cols(alias: &str, cols: &str) -> String {
    cols.split(',')
        .map(|col| format!("{alias}.{col}"))
        .collect::<Vec<_>>()
        .join(",")
}

fn slots(n: usize) -> String {
    std::iter::repeat_n("?", n).collect::<Vec<_>>().join(",")
}

// The visibility branch must run before ORDER BY ... LIMIT.
fn recent(reading: bool, hidden: usize) -> String {
    let (table, cols, expanded) = if reading {
        (
            "reading_progress",
            READING_PROGRESS_COLS,
            " OR h.media_id=COALESCE(NULLIF(p.series_id,''),CASE
          WHEN p.kind='SERIAL_COMIC' AND instr(p.media_id,':')>1
          THEN substr(p.media_id,1,instr(p.media_id,':')-1) ELSE p.media_id END)",
        )
    } else {
        ("watch_progress", WATCH_PROGRESS_COLS, "")
    };
    let exclude = if hidden == 0 {
        String::new()
    } else {
        format!("p.site_id NOT IN ({}) AND ", slots(hidden))
    };
    let projected = qualified_cols("p", cols);
    format!(
        "SELECT {projected} FROM {table} p WHERE (? OR ({exclude}
        NOT EXISTS (SELECT 1 FROM hidden_media h WHERE h.site_id=p.site_id
            AND (h.media_id=p.media_id{expanded}))))
        ORDER BY p.updated_at DESC LIMIT ?"
    )
}

fn unread(has_kind: bool, hidden: usize) -> String {
    let filter = if has_kind { " AND u.source_kind=?" } else { "" };
    let exclude = if hidden == 0 {
        String::new()
    } else {
        format!("u.site_id NOT IN ({}) AND ", slots(hidden))
    };
    format!(
        "SELECT COUNT(*) FROM update_inbox u WHERE u.is_read=0{filter} AND (? OR
        ({exclude}NOT EXISTS (SELECT 1 FROM hidden_media h WHERE h.site_id=u.site_id AND (
            h.media_id=u.media_id OR (u.source_kind='SERIES_FOLLOW'
            AND length(u.source_id)>length(u.site_id)+1
            AND substr(u.source_id,1,length(u.site_id)+1)=u.site_id||':'
            AND h.media_id=substr(u.source_id,length(u.site_id)+2))))))"
    )
}

// Recheck the same constraints for a single ID just before removal. Favorites,
// hidden or pinned shelves and incomplete progress always protect the download.
fn cleanup(hidden: usize) -> String {
    let exclude = if hidden == 0 {
        String::new()
    } else {
        format!("AND d.site_id NOT IN ({})", slots(hidden))
    };
    let download_cols = qualified_cols("d", DOWNLOAD_ITEMS_COLS);
    format!(
        "WITH download_works AS (
    SELECT d.id, d.site_id, d.media_id,
        COALESCE(
            (SELECT COALESCE(NULLIF(r.series_id, ''), CASE
                WHEN r.kind = 'SERIAL_COMIC' AND instr(r.media_id, ':') > 1
                    THEN substr(r.media_id, 1, instr(r.media_id, ':') - 1)
                ELSE r.media_id END)
             FROM reading_progress r
             WHERE r.site_id = d.site_id AND r.media_id = d.media_id
             LIMIT 1),
            CASE
                WHEN d.kind = 'COMIC' AND instr(d.media_id, ':') > 1
                    THEN substr(d.media_id, 1, instr(d.media_id, ':') - 1)
                ELSE d.media_id
            END
        ) AS work_id
    FROM download_items d
)
SELECT {download_cols} FROM download_items d
JOIN download_works dw ON dw.id = d.id
WHERE (? IS NULL OR d.id = ?)
    AND d.status = 'COMPLETED' AND d.pinned_keep = 0
    {exclude}
    AND d.updated_at < ?
    AND NOT EXISTS (
        SELECT 1 FROM favorites f
        WHERE f.site_id = d.site_id AND (f.target_id = d.media_id OR f.target_id = dw.work_id)
    )
    AND NOT EXISTS (
        SELECT 1 FROM shelf_items si JOIN shelves s ON s.id = si.shelf_id
        WHERE si.site_id = d.site_id
            AND (si.media_id = d.media_id OR si.media_id = dw.work_id)
            AND (s.is_pinned = 1 OR s.is_hidden = 1)
    )
    AND (
        (d.kind = 'VIDEO' AND EXISTS (
            SELECT 1 FROM watch_progress w WHERE w.site_id = d.site_id AND w.media_id = d.media_id
                AND w.completed = 1 AND w.updated_at < ?
        )) OR
        (d.kind IN ('COMIC', 'PHOTO') AND EXISTS (
            SELECT 1 FROM reading_progress r WHERE r.site_id = d.site_id AND r.media_id = d.media_id
                AND r.completed = 1 AND r.updated_at < ?
        ))
    )
ORDER BY d.updated_at ASC"
    )
}

// Project keys only. Recheck identities against the transaction's authorized
// policy before performing the batched deletes, including legacy site aliases.
fn visible_keys(op: i32, n: usize) -> Option<String> {
    let (projection, table, hidden) = match op {
        621 => (
            "p.site_id,p.media_id,NULL AS series_id",
            "watch_progress",
            n.checked_sub(2)?,
        ),
        622 => (
            "p.site_id,p.media_id,p.series_id",
            "reading_progress",
            n.checked_sub(2)?,
        ),
        623 => ("p.id,p.site_id,p.media_id", "image_favorites", n),
        624 if n == 1 => ("p.site_id,p.kind,p.target_id", "favorites", 0),
        _ => return None,
    };
    let scope = match op {
        621 | 622 => "(? IS NULL OR lower(trim(p.site_id, char(9,10,11,12,13,32)))=?) AND ",
        624 => "p.site_id=? AND ",
        _ => "",
    };
    let media = if op == 624 { "target_id" } else { "media_id" };
    let series = if op == 622 {
        " OR (trim(p.series_id, char(9,10,11,12,13,32))<>'' AND h.media_id=p.series_id)"
    } else {
        ""
    };
    let exclude = if hidden == 0 {
        String::new()
    } else {
        format!("p.site_id NOT IN ({}) AND ", slots(hidden))
    };
    Some(format!(
        "SELECT {projection} FROM {table} p WHERE {scope}{exclude}
         NOT EXISTS (SELECT 1 FROM hidden_media h WHERE h.site_id=p.site_id AND
             (h.media_id=p.{media}{series}))"
    ))
}

// Schedule from the small scalar columns and fetch full entities only for the
// notification, next runnable task and retry timers. The original query order
// breaks priority/time ties, including the implicit rowid on the covering index.
fn gallery_queue(excluded: usize) -> String {
    let filter = if excluded == 0 {
        String::new()
    } else {
        format!(" AND id NOT IN ({})", slots(excluded))
    };
    let download_cols = qualified_cols("d", DOWNLOAD_ITEMS_COLS);
    // Room maps a newer, unknown status to QUEUED. Keep it runnable here too.
    format!("WITH gallery AS (
        SELECT rowid AS rid, status, priority, created_at, updated_at, error_category,
               status NOT IN ('PAUSED','RETRY_WAIT','COMPLETED','FAILED','CANCELLED') AS runnable
        FROM download_items
        WHERE kind IN ('COMIC','PHOTO'){filter}
          AND (status NOT IN ('PAUSED','COMPLETED','FAILED','CANCELLED') OR error_category='STORAGE')
    ), roles AS (
        SELECT (SELECT COUNT(*) FROM gallery WHERE runnable) AS runnable_count,
               (SELECT rid FROM gallery WHERE status='DOWNLOADING' OR error_category='STORAGE'
                ORDER BY (status='DOWNLOADING') DESC,status,priority DESC,updated_at DESC,rid LIMIT 1) AS primary_id,
               (SELECT rid FROM gallery WHERE runnable
                ORDER BY priority DESC,created_at,status,updated_at DESC,rid LIMIT 1) AS next_id
    )
    SELECT {download_cols}, r.runnable_count, (g.rid IS r.primary_id) AS is_primary, (g.rid IS r.next_id) AS is_next
    FROM roles r JOIN gallery g ON g.rid=r.primary_id OR g.rid=r.next_id OR g.status='RETRY_WAIT'
    JOIN download_items d ON d.rowid=g.rid
    ORDER BY g.status,g.priority DESC,g.updated_at DESC,g.rid")
}

#[cfg(all(test, feature = "sqlite"))]
pub(super) fn sql_for_test(op: i32, n: usize) -> Option<String> {
    sql(op, n)
}

pub(super) fn sql(op: i32, n: usize) -> Option<String> {
    if n > 999 {
        return None;
    }
    let text = match (op, n) {
        (500, 2) => format!("SELECT {WATCH_PROGRESS_COLS} FROM watch_progress WHERE site_id=? AND media_id=?"),
        (501, 2) => format!("SELECT {READING_PROGRESS_COLS} FROM reading_progress WHERE site_id=? AND media_id=?"),
        (502, 0) => format!("SELECT {WATCH_PROGRESS_COLS} FROM watch_progress ORDER BY updated_at DESC"),
        (503, 0) => format!("SELECT {READING_PROGRESS_COLS} FROM reading_progress ORDER BY updated_at DESC"),
        (504, 1) => format!("SELECT {WATCH_PROGRESS_COLS} FROM watch_progress WHERE site_id=? ORDER BY updated_at DESC"),
        (505, 1) => format!("SELECT {READING_PROGRESS_COLS} FROM reading_progress WHERE site_id=? ORDER BY updated_at DESC"),
        (506, 1) => format!("SELECT {WATCH_PROGRESS_COLS} FROM watch_progress ORDER BY updated_at DESC LIMIT ?"),
        (507, 1) => format!("SELECT {READING_PROGRESS_COLS} FROM reading_progress ORDER BY updated_at DESC LIMIT ?"),
        (508 | 509, 2..) => return Some(recent(op == 509, n - 2)),
        (510, 0) => format!("SELECT {FAVORITES_COLS} FROM favorites ORDER BY added_at DESC"),
        (511, 0) => format!("SELECT {FAVORITES_COLS} FROM favorites WHERE kind IN ('VIDEO','COMIC','PHOTO','AUDIO') ORDER BY added_at DESC"),
        (512, 1) => format!("SELECT {FAVORITES_COLS} FROM favorites WHERE site_id=? ORDER BY added_at DESC"),
        (513, 1) => format!("SELECT {FAVORITES_COLS} FROM favorites WHERE kind=? ORDER BY added_at DESC"),
        (514, 2) => format!("SELECT {FAVORITES_COLS} FROM favorites WHERE site_id=? AND kind=? ORDER BY added_at DESC"),
        (515, 3) => "SELECT EXISTS(SELECT 1 FROM favorites WHERE site_id=? AND kind=? AND target_id=?)".to_owned(),
        (516, 0) => format!("SELECT {MEDIA_LIKES_COLS} FROM media_likes ORDER BY liked_at DESC"),
        (517, 1) => format!("SELECT {MEDIA_LIKES_COLS} FROM media_likes WHERE site_id=? ORDER BY liked_at DESC"),
        (518, 2) => "SELECT EXISTS(SELECT 1 FROM media_likes WHERE site_id=? AND media_id=?)".to_owned(),
        (519, 1) => format!("SELECT {BROWSE_POSITIONS_COLS} FROM browse_positions WHERE position_key=?"),
        (520, 0) => format!("SELECT {BROWSE_POSITIONS_COLS} FROM browse_positions ORDER BY updated_at DESC"),
        (521, 1) => format!("SELECT {SEARCH_HISTORY_COLS} FROM search_history ORDER BY searched_at DESC LIMIT ?"),
        (522, 2) => format!("SELECT {SEARCH_HISTORY_COLS} FROM search_history WHERE site_id=? ORDER BY searched_at DESC LIMIT ?"),
        (523, 3..) => return Some(format!(
            "SELECT {SEARCH_HISTORY_COLS} FROM search_history WHERE (? OR site_id NOT IN ({})) ORDER BY searched_at DESC LIMIT ?",slots(n - 2))),
        (524, 0) => format!("SELECT {DOWNLOAD_ITEMS_COLS} FROM download_items ORDER BY status ASC, priority DESC, updated_at DESC"),
        (525, 1) => format!("SELECT {DOWNLOAD_ITEMS_COLS} FROM download_items WHERE status=? ORDER BY priority DESC, updated_at DESC"),
        (526, 1..) => return Some(format!("SELECT {DOWNLOAD_ITEMS_COLS} FROM download_items WHERE status IN ({}) ORDER BY status ASC, priority DESC, updated_at DESC",slots(n))),
        (527, 1) => format!("SELECT {DOWNLOAD_ITEMS_COLS} FROM download_items WHERE site_id=? ORDER BY status ASC, priority DESC, updated_at DESC"),
        (528, 1) => format!("SELECT {DOWNLOAD_ITEMS_COLS} FROM download_items WHERE id=?"),
        (529, 2) => format!("SELECT {DOWNLOAD_ITEMS_COLS} FROM download_items WHERE site_id=? AND media_id=? ORDER BY updated_at DESC"),
        (530, 0) => "SELECT COUNT(*) FROM download_items WHERE status='COMPLETED'".to_owned(),
        (531, 1) => "SELECT id,pinned_keep,group_name FROM download_items WHERE id=?".to_owned(),
        (532, 0) => format!("SELECT {DOWNLOAD_ITEMS_COLS} FROM download_items WHERE kind IN ('COMIC','PHOTO') ORDER BY status ASC, priority DESC, updated_at DESC"),
        (533, 0) => format!("SELECT {MEDIA_TAG_CACHE_COLS} FROM media_tag_cache ORDER BY updated_at DESC"),
        (534, 1) => format!("SELECT {MEDIA_TAG_CACHE_COLS} FROM media_tag_cache WHERE site_id=? ORDER BY updated_at DESC"),
        (535, 2) => format!("SELECT {MEDIA_TAG_CACHE_COLS} FROM media_tag_cache WHERE site_id=? AND media_id=?"),
        (536, 2..) => return Some(format!("SELECT {MEDIA_TAG_CACHE_COLS} FROM media_tag_cache WHERE site_id=? AND media_id IN ({})",slots(n-1))),
        (537, 2) => "SELECT DISTINCT site_id||':'||media_id FROM feed_events WHERE event_type=? AND occurred_at>=?".to_owned(),
        (538, 1) => "SELECT DISTINCT site_id||':'||media_id FROM feed_events WHERE event_type=?".to_owned(),
        (539, 0) => "SELECT COUNT(*) FROM feed_events".to_owned(),
        (540, 0) => format!("SELECT {SHELVES_COLS} FROM shelves ORDER BY is_pinned DESC,modified_at DESC"),
        (541, 1) => format!("SELECT {SHELVES_COLS} FROM shelves WHERE id=?"),
        (542, 1) => format!("SELECT {SHELF_ITEMS_COLS} FROM shelf_items WHERE shelf_id=? ORDER BY position ASC,added_at ASC"),
        (543, 0) => format!("SELECT {SHELF_ITEMS_COLS} FROM shelf_items ORDER BY shelf_id ASC,position ASC,added_at ASC"),
        (544, 2) => "SELECT shelf_id FROM shelf_items WHERE site_id=? AND media_id=?".to_owned(),
        (545, 0) => format!("SELECT {SMART_SHELVES_COLS} FROM smart_shelves ORDER BY is_pinned DESC,created_at DESC"),
        (546, 1) => format!("SELECT {SMART_SHELVES_COLS} FROM smart_shelves WHERE id=?"),
        (547, 0) => "SELECT id,site_id,media_id,url,title,cover_url,kind,status,created_at,CASE WHEN status='COMPLETED' THEN updated_at ELSE created_at END AS updated_at FROM download_items ORDER BY status ASC,priority DESC,created_at DESC".to_owned(),
        (548, 0) => format!("SELECT {PAGE_BOOKMARKS_COLS} FROM page_bookmarks ORDER BY created_at DESC"),
        (549, 2) => format!("SELECT {PAGE_BOOKMARKS_COLS} FROM page_bookmarks WHERE site_id=? AND media_id=? ORDER BY page ASC"),
        (550, 3) => format!("SELECT {PAGE_BOOKMARKS_COLS} FROM page_bookmarks WHERE site_id=? AND media_id=? AND page=? LIMIT 1"),
        (551, 0) => format!("SELECT {TIME_BOOKMARKS_COLS} FROM time_bookmarks ORDER BY created_at DESC"),
        (552, 2) => format!("SELECT {TIME_BOOKMARKS_COLS} FROM time_bookmarks WHERE site_id=? AND media_id=? ORDER BY position_ms ASC"),
        (553, 1) => format!("SELECT {TIME_BOOKMARKS_COLS} FROM time_bookmarks WHERE id=? LIMIT 1"),
        (554, 0) => format!("SELECT {IMAGE_FAVORITES_COLS} FROM image_favorites ORDER BY added_at DESC"),
        (555, 1) => format!("SELECT {IMAGE_FAVORITES_COLS} FROM image_favorites WHERE site_id=? ORDER BY added_at DESC"),
        (556, 2) => format!("SELECT {IMAGE_FAVORITES_COLS} FROM image_favorites WHERE site_id=? AND media_id=? ORDER BY page_index ASC"),
        (557, 3) => format!("SELECT {IMAGE_FAVORITES_COLS} FROM image_favorites WHERE site_id=? AND media_id=? AND page_index=? LIMIT 1"),
        (558, 3) => "SELECT EXISTS(SELECT 1 FROM image_favorites WHERE site_id=? AND media_id=? AND page_index=?)".to_owned(),
        (559, 1) => "SELECT EXISTS(SELECT 1 FROM image_favorites WHERE id=?)".to_owned(),
        (560, 0) => "SELECT COUNT(*) FROM image_favorites".to_owned(),
        (561, 0) => format!("SELECT {UPDATE_INBOX_COLS} FROM update_inbox ORDER BY discovered_at DESC"),
        (562, 0) => format!("SELECT {UPDATE_INBOX_COLS} FROM update_inbox WHERE is_read=0 ORDER BY discovered_at DESC"),
        (563, 0) => "SELECT COUNT(*) FROM update_inbox WHERE is_read=0".to_owned(),
        (564, 1) => "SELECT COUNT(*) FROM update_inbox WHERE is_read=0 AND source_kind=?".to_owned(),
        (565, 1..) => return Some(unread(false,n-1)),
        (566, 2..) => return Some(unread(true,n-2)),
        (567, 2) => format!("SELECT {UPDATE_INBOX_COLS} FROM update_inbox WHERE source_kind=? AND source_id=? ORDER BY discovered_at DESC"),
        (568, 1) => format!("SELECT {UPDATE_INBOX_COLS} FROM update_inbox WHERE site_id=? ORDER BY discovered_at DESC"),
        (569, 2) => "SELECT item_key FROM inbox_dismissed WHERE source_kind=? AND source_id=?".to_owned(),
        (570, 0) => format!("SELECT {TAG_SUBSCRIPTIONS_COLS} FROM tag_subscriptions ORDER BY site_id,sort_order,created_at"),
        (571, 1) => format!("SELECT {TAG_SUBSCRIPTIONS_COLS} FROM tag_subscriptions WHERE site_id=? ORDER BY sort_order,created_at"),
        (572, 3) => "SELECT EXISTS(SELECT 1 FROM tag_subscriptions WHERE site_id=? AND slug=? AND scope=?)".to_owned(),
        (573, 3) => format!("SELECT {TAG_SUBSCRIPTIONS_COLS} FROM tag_subscriptions WHERE site_id=? AND slug=? AND scope=?"),
        (574, 1) => "SELECT MAX(sort_order) FROM tag_subscriptions WHERE site_id=?".to_owned(),
        (575, 0) => format!("SELECT {SAVED_SEARCHES_COLS} FROM saved_searches ORDER BY created_at DESC"),
        (576, 1) => format!("SELECT {SAVED_SEARCHES_COLS} FROM saved_searches WHERE id=?"),
        (577, 0) => format!("SELECT {SERIES_FOLLOWS_COLS} FROM series_follows ORDER BY created_at DESC"),
        (578, 1) => format!("SELECT {SERIES_FOLLOWS_COLS} FROM series_follows WHERE site_id=? ORDER BY created_at DESC"),
        (579, 2) => format!("SELECT {SERIES_FOLLOWS_COLS} FROM series_follows WHERE site_id=? AND series_id=?"),
        (580, 2) => "SELECT site_id||':'||media_id FROM update_inbox WHERE source_kind=? AND source_id=?".to_owned(),
        (581, 0) => format!("SELECT {BLOCKED_TERMS_COLS} FROM blocked_terms ORDER BY site_id ASC,created_at DESC"),
        (582, 0) => format!("SELECT {SEARCH_HISTORY_COLS} FROM search_history ORDER BY site_id ASC,searched_at DESC"),
        (583, 0) => format!("SELECT {PLAYBACK_PREFERENCES_COLS} FROM playback_preferences"),
        (584, 1) => format!("SELECT {PLAYBACK_PREFERENCES_COLS} FROM playback_preferences WHERE site_id=?"),
        (585, 0) => format!("SELECT {READER_PREFERENCES_COLS} FROM reader_preferences"),
        (586, 2) => format!("SELECT {READER_PREFERENCES_COLS} FROM reader_preferences WHERE site_id=? AND media_id=?"),
        (587, 3) => format!("SELECT {READER_PREFERENCES_COLS} FROM reader_preferences WHERE (site_id=? AND media_id IN (?,'')) OR (site_id='*' AND media_id='') ORDER BY (site_id=?) DESC, (media_id<>'') DESC LIMIT 1"),
        (588, 1) => format!("SELECT {TAG_TRANSLATIONS_COLS} FROM tag_translations WHERE source=? ORDER BY updated_at DESC,raw_slug ASC,namespace ASC"),
        (589, 0) => format!("SELECT {NOVEL_ANNOTATIONS_COLS} FROM novel_annotations ORDER BY created_at DESC"),
        (590, 2) => format!("SELECT {NOVEL_ANNOTATIONS_COLS} FROM novel_annotations WHERE site_id=? AND media_id=? ORDER BY chapter_index ASC,block_index ASC,start_offset ASC,created_at ASC"),
        (591, 2) => format!("SELECT {NOVEL_ANNOTATIONS_COLS} FROM novel_annotations WHERE site_id=? AND media_id=? ORDER BY created_at DESC"),
        (592, 0) => format!("SELECT {READING_SESSIONS_COLS} FROM reading_sessions ORDER BY started_at DESC"),
        (593, 0) => format!("SELECT {BACKUP_RESTORE_JOURNAL_COLS} FROM backup_restore_journal WHERE id=1"),
        (594, 0) => format!("SELECT {NOVEL_PREFERENCES_COLS} FROM novel_preferences"),
        (595, 2) => format!("SELECT {NOVEL_PREFERENCES_COLS} FROM novel_preferences WHERE site_id=? AND media_id=?"),
        (596, 3) => format!("SELECT {NOVEL_PREFERENCES_COLS} FROM novel_preferences WHERE (site_id=? AND media_id IN (?,'')) OR (site_id='*' AND media_id='') ORDER BY (site_id=?) DESC,(media_id<>'') DESC LIMIT 1"),
        (597, 0) => format!("SELECT {FAVORITE_FOLDERS_COLS} FROM favorite_folders ORDER BY position ASC,created_at ASC"),
        (598, 0) => "SELECT COALESCE(MAX(position),-1)+1 FROM favorite_folders".to_owned(),
        (599, 0) => format!("SELECT {FAVORITE_FOLDER_ITEMS_COLS} FROM favorite_folder_items"),
        (600, 3) => format!("SELECT {FAVORITE_FOLDER_ITEMS_COLS} FROM favorite_folder_items WHERE site_id=? AND kind=? AND target_id=?"),
        (601, 0) => format!("SELECT {MEDIA_AUTHOR_OVERRIDES_COLS} FROM media_author_overrides"),
        (602, 2) => format!("SELECT {MEDIA_AUTHOR_OVERRIDES_COLS} FROM media_author_overrides WHERE site_id=? AND media_id=?"),
        (603, 0) => format!("SELECT {MEDIA_TAG_OVERRIDES_COLS} FROM media_tag_overrides"),
        (604, 2) => format!("SELECT {MEDIA_TAG_OVERRIDES_COLS} FROM media_tag_overrides WHERE site_id=? AND media_id=?"),
        (605, 0) => format!("SELECT {SERIES_SKIP_RULES_COLS} FROM series_skip_rules ORDER BY updated_at DESC"),
        (606, 1) => format!("SELECT {SERIES_SKIP_RULES_COLS} FROM series_skip_rules WHERE site_id=? ORDER BY updated_at DESC"),
        (607, 2) => format!("SELECT {SERIES_SKIP_RULES_COLS} FROM series_skip_rules WHERE site_id=? AND series_key=?"),
        (608, 1) => "SELECT COUNT(*) FROM tag_translations WHERE source=?".to_owned(),
        (609, 3) => format!("SELECT {TAG_TRANSLATIONS_COLS} FROM tag_translations WHERE raw_slug LIKE '%'||?||'%' ESCAPE '\\' OR chinese_name LIKE '%'||?||'%' ESCAPE '\\' ORDER BY CASE WHEN source='USER_CUSTOM' THEN 0 ELSE 1 END,LENGTH(raw_slug) ASC,raw_slug ASC LIMIT ?"),
        (610, 1) => format!("SELECT {LOCAL_MEDIA_METADATA_COLS} FROM local_media_metadata WHERE local_id=?"),
        (611, 0) => format!("SELECT {LOCAL_MEDIA_METADATA_COLS} FROM local_media_metadata ORDER BY local_id"),
        (612, 2) => "SELECT DISTINCT shelf_id FROM shelf_items WHERE site_id=? AND media_id=?".to_owned(),
        (613, 2) => format!("SELECT {PLAYBACK_PREFERENCES_COLS} FROM playback_preferences WHERE site_id IN (?,'*') ORDER BY (site_id=?) DESC LIMIT 1"),
        (614, 0) => "SELECT restore_id FROM backup_restore_journal WHERE id=1".to_owned(),
        (615, 0) => "SELECT site_id,media_id AS target_id FROM hidden_media UNION ALL SELECT NULL AS site_id,id AS target_id FROM shelves WHERE is_hidden=1".to_owned(),
        (616, 0) => "SELECT shelf_id,site_id,media_id,cover_url,completed FROM shelf_items ORDER BY shelf_id ASC,position ASC,added_at ASC".to_owned(),
        (617, 1..) => return Some(format!("SELECT {SMART_SHELVES_COLS} FROM smart_shelves WHERE id IN ({})",slots(n))),
        (618, 8) => "SELECT EXISTS (
            SELECT 1 FROM download_items d
            LEFT JOIN reading_progress r ON r.site_id = d.site_id AND r.media_id = d.media_id
            WHERE d.site_id = ? AND d.status = 'COMPLETED' AND d.kind IN ('COMIC', 'PHOTO')
                AND (d.updated_at > ? OR (d.updated_at = ? AND (
                    d.created_at > ? OR (d.created_at = ? AND d.id > ?)
                )))
                AND COALESCE(
                    CASE WHEN trim(r.series_id, char(9, 10, 11, 12, 13, 32)) <> '' THEN r.series_id END,
                    CASE WHEN d.kind = 'COMIC' AND instr(d.media_id, ':') > 1
                        THEN substr(d.media_id, 1, instr(d.media_id, ':') - 1) END
                ) = ?
            LIMIT 1 OFFSET (? - 1)
        )".to_owned(),
        (619, 0) => "SELECT site_id,kind,target_id FROM favorites".to_owned(),
        (620, 5..) => return Some(cleanup(n-5)),
        (621..=624, _) => return visible_keys(op, n),
        (625, _) => return Some(gallery_queue(n)),
        (626, 0) => "SELECT id,priority FROM download_items
            WHERE kind IN ('COMIC','PHOTO') AND status NOT IN ('COMPLETED','CANCELLED')
            ORDER BY priority DESC,created_at,status,updated_at DESC,rowid".to_owned(),
        _ => return None,
    };
    Some(text)
}

pub(super) fn select(mut input: Reader<'_>, include_visibility: bool) -> Option<Vec<u8>> {
    let op = input.int()?;
    let count = input.int()?;
    input.finish()?;
    let mut result = Vec::new();
    let query = usize::try_from(count).ok().and_then(|n| sql(op, n));
    match query {
        Some(query) if !include_visibility => put_text(&mut result, &query),
        Some(query) if matches!(op, 508 | 509 | 565 | 566 | 615 | 621..=624) => put_text(
            &mut result,
            &format!("{}{query}", super::HIDDEN_LIBRARY_CTE),
        ),
        _ => put_text(&mut result, ""),
    }
    Some(result)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn select_frames_sql_or_an_explicit_empty_string_for_unsupported_shapes() {
        let request = [502i32.to_be_bytes(), 0i32.to_be_bytes()].concat();
        let frame = select(Reader(&request), false).unwrap();
        let mut reader = Reader(&frame);
        assert_eq!(
            reader.text(),
            Some("SELECT site_id,media_id,url,title,cover_url,position_ms,duration_ms,updated_at,completed,quality FROM watch_progress ORDER BY updated_at DESC")
        );
        assert!(reader.finish().is_some());

        for (op, count, visibility) in [
            (502i32, 1i32, false),
            (509, 1, true),
            (502, 0, true),
            (536, 1000, false),
            (625, -1, false),
            (-1, 0, false),
        ] {
            let packet = [op.to_be_bytes(), count.to_be_bytes()].concat();
            assert_eq!(select(Reader(&packet), visibility), Some(vec![0; 4]));
        }
    }

    #[test]
    fn select_rejects_truncated_packets_and_trailing_bytes() {
        for (op, visibility) in [(500i32, false), (508, true)] {
            let mut packet = [op.to_be_bytes(), 2i32.to_be_bytes()].concat();
            for end in 0..packet.len() {
                assert!(select(Reader(&packet[..end]), visibility).is_none());
            }
            packet.push(0);
            assert!(select(Reader(&packet), visibility).is_none());
        }
    }

    #[test]
    fn visibility_is_only_added_to_queries_that_use_the_hidden_set() {
        for (op, n) in [
            (508i32, 2i32),
            (509, 3),
            (565, 1),
            (566, 4),
            (615, 0),
            (621, 2),
            (622, 4),
            (623, 0),
            (624, 1),
        ] {
            let request = [op.to_be_bytes(), n.to_be_bytes()].concat();
            let frame = select(Reader(&request), true).unwrap();
            let mut reader = Reader(&frame);
            let sql = reader.text().unwrap();
            assert!(reader.finish().is_some());
            assert!(sql.starts_with(super::super::HIDDEN_LIBRARY_CTE));
            assert_eq!(sql.matches('?').count() as i32, n);
        }
    }

    #[test]
    fn every_query_has_exactly_the_requested_placeholders() {
        for op in 500..=626 {
            let mut valid = false;
            for n in [0, 1, 2, 3, 4, 5, 8, 199, 999] {
                if let Some(s) = sql(op, n) {
                    valid = true;
                    assert!(s.starts_with(match op {
                        620 => "WITH download_works AS (",
                        625 => "WITH gallery AS (",
                        _ => "SELECT ",
                    }));
                    assert_eq!(s.matches('?').count(), n, "{op}");
                    assert!(!s.contains("IN ()"));
                    assert!(
                        !s.contains("SELECT *") && !s.contains(".*"),
                        "wildcard projection in op {op} ({n}): {s}"
                    );
                }
            }
            assert!(valid, "no valid parameters for {op}");
            assert!(sql(op, 1000).is_none());
        }
    }
}
