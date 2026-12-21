//! Execute against the Android connection already held by Room.withTransaction.
//! The callback only binds existing host values and returns sqlite3_changes(). No
//! user-controlled identifiers, string interpolation of values, or retained JNI refs.
use crate::{put_int, wire::Reader};
use jni::{
    objects::{JObject, JValue},
    sys::jint,
    JNIEnv,
};
use std::panic::{catch_unwind, AssertUnwindSafe};

struct Statement {
    sql: String,
    columns: i32,
}
impl Statement {
    fn new(sql: impl Into<String>, columns: i32) -> Self {
        Self {
            sql: sql.into(),
            columns,
        }
    }
}

enum Mutation {
    Execute(Statement),
    DownloadPriorities,
    DownloadGroups,
    InsertRows {
        prefix: String,
        tuple: String,
        columns: i32,
        repair: Option<&'static Table>,
    },
    Upsert {
        update: Statement,
        insert: Statement,
        after: Option<Statement>,
    },
    Toggle {
        remove: Statement,
        insert: Statement,
    },
}
use Mutation::*;

struct Table {
    name: &'static str,
    keys: usize,
    fields: &'static str,
}

const WATCH: Table = Table {
    name: "watch_progress",
    keys: 2,
    fields:
        "site_id,media_id,url,title,cover_url,position_ms,duration_ms,updated_at,completed,quality",
};
const READING: Table = Table { name: "reading_progress", keys: 2,
    fields: "site_id,media_id,url,title,cover_url,kind,current_page,total_pages,scroll_offset_px,updated_at,completed,series_id,series_title,series_url" };
const FAVORITES: Table = Table {
    name: "favorites",
    keys: 3,
    fields: "site_id,kind,target_id,title,url,cover_url,added_at,extra",
};
const LIKES: Table = Table {
    name: "media_likes",
    keys: 2,
    fields: "site_id,media_id,kind,title,url,cover_url,author_name,tags_json,liked_at",
};
const POSITIONS: Table = Table {
    name: "browse_positions",
    keys: 1,
    fields: "position_key,site_id,work_id,through_page,shelf_id,updated_at",
};
const SEARCH: Table = Table {
    name: "search_history",
    keys: 3,
    fields: "site_id,query,scope,searched_at",
};
const DOWNLOADS: Table = Table { name: "download_items", keys: 1,
    fields: "id,site_id,media_id,url,title,cover_url,kind,status,quality,group_name,progress_fraction,completed_units,total_units,downloaded_bytes,total_bytes,selected_pages,error_category,error_message,retry_at_epoch_ms,priority,storage_location,local_path,created_at,updated_at,pinned_keep,is_site_download,tags_json" };
const TAGS: Table = Table {
    name: "media_tag_cache",
    keys: 2,
    fields: "site_id,media_id,tags_json,authors_json,updated_at",
};

const SHELVES: Table = Table {
    name: "shelves",
    keys: 1,
    fields: "id,name,note,is_pinned,is_system,cover_composite_key,created_at,modified_at,is_hidden",
};
const ITEMS: Table = Table {name:"shelf_items",keys:3,fields:"shelf_id,site_id,media_id,url,kind,title,cover_url,position,added_at,completed,duration_seconds,page_count,completion_changed_at"};
const SMART: Table = Table {
    name: "smart_shelves",
    keys: 1,
    fields: "id,name,rule,media_kind_filter,site_id_filter,is_pinned,created_at,filter_json",
};
const PAGES: Table = Table {
    name: "page_bookmarks",
    keys: 1,
    fields:
        "id,site_id,media_id,url,title,cover_url,page,total_pages,scroll_offset_px,note,created_at",
};
const TIMES: Table = Table {name:"time_bookmarks",keys:1,fields:"id,site_id,media_id,url,title,cover_url,position_ms,duration_ms,label,group_name,created_at,end_position_ms"};
const IMAGES: Table = Table {
    name: "image_favorites",
    keys: 1,
    fields: "id,site_id,media_id,media_title,page_url,image_url,page_index,added_at",
};

fn append_item() -> Statement {
    // Existing members keep their position and never consume a slot. The covering
    // index on (shelf_id, position) makes each lookup independent of shelf size.
    Statement::new(
        format!(
            "INSERT INTO shelf_items ({}) SELECT ?1,?2,?3,?4,?5,?6,?7,
        (SELECT COALESCE(MAX(position),-1)+1 FROM shelf_items WHERE shelf_id=?1),?8,?9,?10,?11,?12
        WHERE NOT EXISTS (SELECT 1 FROM shelf_items WHERE {})",
            ITEMS.fields,
            ITEMS.key()
        ),
        12,
    )
}

const INBOX: Table = Table {
    name: "update_inbox",
    keys: 1,
    fields:
        "id,source_kind,source_id,source_label,site_id,media_id,item_json,discovered_at,is_read",
};
const DISMISSED: Table = Table {
    name: "inbox_dismissed",
    keys: 1,
    fields: "entry_key,source_kind,source_id,item_key,dismissed_at",
};
const SUBSCRIPTIONS: Table = Table {name:"tag_subscriptions",keys:3,fields:"site_id,slug,scope,label,url,sort_order,created_at,last_checked_at,avg_update_interval_ms,next_check_after_ms"};
const SAVED: Table = Table {name:"saved_searches",keys:1,fields:"id,name,query,scope,site_ids,media_kind,sort,language,filters,created_at,last_checked_at,baseline_site_ids"};
const SERIES: Table = Table {name:"series_follows",keys:2,fields:"site_id,series_id,title,url,cover_url,created_at,last_checked_at,seen_chapter_ids,auto_download,avg_update_interval_ms,next_check_after_ms"};

const PLAYBACK: Table = Table {name:"playback_preferences",keys:1,fields:"site_id,default_speed,long_press_speed,seek_step_seconds,gesture_sensitivity_seconds,preferred_quality,auto_fullscreen,auto_download,subtitle_offset_ms"};
const READERS: Table = Table {name:"reader_preferences",keys:2,fields:"site_id,media_id,mode,fit,start_position,crop_percent,combine_cover,prefer_original_images,volume_key_paging,reverse_volume_keys,keep_screen_on,brightness_percent,color_filter,color_filter_intensity,auto_trim_margins,auto_scroll_speed_dp,spread_page_offset,spread_solo_wide_pages,spread_page_shift,tap_zone_preset,strip_page_gap_dp,smart_edge_background,auto_webtoon_detect,background_palette,page_animation,tap_zone_actions"};
const BLOCKED: Table = Table {
    name: "blocked_terms",
    keys: 2,
    fields: "site_id,term,created_at",
};
const TRANSLATIONS: Table = Table {
    name: "tag_translations",
    keys: 3,
    fields: "source,namespace,raw_slug,chinese_name,intro,updated_at",
};

const NOVEL: Table = Table {name:"novel_preferences",keys:2,fields:"site_id,media_id,font_size_sp,line_height,paragraph_spacing_dp,paragraph_indent_chars,horizontal_margin_dp,reading_direction,theme_id,keep_screen_on,brightness_percent,auto_scroll_speed_dp"};

const AUTHOR_OVERRIDE: Table = Table {
    name: "media_author_overrides",
    keys: 2,
    fields: "site_id,media_id,authors_json,updated_at",
};
const TAG_OVERRIDE: Table = Table {
    name: "media_tag_overrides",
    keys: 2,
    fields: "site_id,media_id,tags_json,updated_at",
};
const SKIP_RULES: Table = Table {
    name: "series_skip_rules",
    keys: 2,
    fields: "site_id,series_key,intro_start_ms,intro_end_ms,outro_start_ms,auto_skip,updated_at",
};

const LOCAL_METADATA: Table = Table {
    name: "local_media_metadata",
    keys: 1,
    fields: "local_id,title,author,series,language,tags_json,custom_cover_page,updated_at",
};

impl Table {
    fn key(&self) -> String {
        self.fields
            .split(',')
            .take(self.keys)
            .enumerate()
            .map(|(i, c)| format!("{c}=?{}", i + 1))
            .collect::<Vec<_>>()
            .join(" AND ")
    }
    fn delete(&self) -> Statement {
        Statement::new(
            format!("DELETE FROM {} WHERE {}", self.name, self.key()),
            self.keys as i32,
        )
    }
    fn insert(&self, guard_existing: bool) -> Statement {
        let n = self.fields.split(',').count() as i32;
        let mut sql = format!(
            "INSERT INTO {} ({}) SELECT {}",
            self.name,
            self.fields,
            (1..=n)
                .map(|i| format!("?{i}"))
                .collect::<Vec<_>>()
                .join(",")
        );
        if guard_existing {
            sql += &format!(
                " WHERE NOT EXISTS(SELECT 1 FROM {} WHERE {})",
                self.name,
                self.key()
            );
        }
        Statement::new(sql, n)
    }
    // API 24 SQLite lacks ON CONFLICT ... DO UPDATE. UPDATE first keeps rowids,
    // foreign keys and FTS delete/update triggers intact on all supported devices.
    fn upsert(&self, after: Option<Statement>, preserve: &[&str]) -> Mutation {
        self.build_upsert(after, preserve, false)
    }
    fn build_upsert(&self, after: Option<Statement>, preserve: &[&str], reading: bool) -> Mutation {
        let insert = self.insert(reading);
        let assignments = self
            .fields
            .split(',')
            .enumerate()
            .skip(self.keys)
            .filter(|(_, field)| !preserve.contains(field))
            .map(|(i, c)| {
                let p = i + 1;
                match (reading, c) {
                    (true, "series_id") => format!("series_id=COALESCE(?{p},series_id)"),
                    (true, "series_title" | "series_url") => format!(
                        "{c}=CASE WHEN series_id IS NOT NULL AND (?12 IS NULL OR series_id=?12)
                            THEN COALESCE(?{p},{c}) ELSE ?{p} END"
                    ),
                    _ => format!("{c}=?{p}"),
                }
            })
            .collect::<Vec<_>>()
            .join(",");
        let guard = if reading { " AND updated_at<=?10" } else { "" };
        let update = Statement::new(
            format!(
                "UPDATE {} SET {assignments} WHERE {}{guard}",
                self.name,
                self.key()
            ),
            insert.columns,
        );
        Upsert {
            update,
            insert,
            after,
        }
    }
    // Restores run after a table (or an entire source) is cleared. Preserve the
    // original upsert contract for duplicate keys within/across input batches.
    fn restore(&'static self) -> Mutation {
        let columns = self.fields.split(',').count();
        let slots = std::iter::repeat_n("?", columns)
            .collect::<Vec<_>>()
            .join(",");
        InsertRows {
            prefix: format!("INSERT OR IGNORE INTO {} ({})", self.name, self.fields),
            tuple: format!("({slots})"),
            columns: columns as i32,
            repair: Some(self),
        }
    }
    fn toggle(&self) -> Mutation {
        Toggle {
            remove: self.delete(),
            insert: self.insert(false),
        }
    }
}

fn insert_rows(prefix: &'static str, tuple: &'static str) -> Mutation {
    InsertRows {
        prefix: prefix.into(),
        tuple: tuple.into(),
        columns: tuple.matches('?').count() as i32,
        repair: None,
    }
}

fn mutation(kind: i32, columns: i32) -> Option<Mutation> {
    let sql = |s: &str, n| Execute(Statement::new(s, n));
    let op = match kind {
        510 => SHELVES.restore(),
        511 => SMART.restore(),
        512 => PAGES.restore(),
        513 => TIMES.restore(),
        514 => IMAGES.restore(),
        515 => SUBSCRIPTIONS.restore(),
        516 => SERIES.restore(),
        517 => SAVED.restore(),
        518 => BLOCKED.restore(),
        519 => PLAYBACK.restore(),
        520 => READERS.restore(),
        521 => TRANSLATIONS.restore(),
        522 => FAVORITES.restore(),
        523 => DownloadPriorities,
        524 => DownloadGroups,
        550 => WATCH.upsert(Some(Statement::new(
            "DELETE FROM watch_progress WHERE site_id=?1 AND media_id NOT IN
            (SELECT media_id FROM watch_progress WHERE site_id=?1 ORDER BY updated_at DESC LIMIT ?11)",11)),&[]),
        551 => Execute(WATCH.delete()),
        552 => sql("DELETE FROM watch_progress WHERE site_id=?",1),
        553 => sql("DELETE FROM watch_progress",0),
        554 => READING.build_upsert(None,&[],true),
        555 => sql("DELETE FROM reading_progress WHERE site_id=?1 AND COALESCE(series_id,media_id) NOT IN
            (SELECT COALESCE(series_id,media_id) AS work_id FROM reading_progress WHERE site_id=?1
            GROUP BY work_id ORDER BY MAX(updated_at) DESC,work_id ASC LIMIT ?2)",2),
        556 => Execute(READING.delete()),
        557 => sql("DELETE FROM reading_progress WHERE site_id=?1 AND (series_id=?2 OR
            (series_id IS NULL AND (media_id=?2 OR substr(media_id,1,length(?2)+1)=?2||':')))",2),
        558 => sql("DELETE FROM reading_progress WHERE site_id=?",1),
        559 => sql("DELETE FROM reading_progress",0),
        560 => FAVORITES.upsert(None,&[]),
        561 => FAVORITES.toggle(),
        562 => Execute(FAVORITES.delete()),
        563 => sql("DELETE FROM favorites WHERE site_id=?",1),
        564 => LIKES.upsert(None,&[]),
        565 => LIKES.toggle(),
        566 => Execute(LIKES.delete()),
        567 => sql("DELETE FROM media_likes WHERE site_id=?",1),
        568 => POSITIONS.upsert(Some(Statement::new(
            "DELETE FROM browse_positions WHERE position_key IN (SELECT position_key FROM browse_positions
            WHERE site_id=?2 ORDER BY updated_at DESC,position_key ASC LIMIT -1 OFFSET ?7)",7)),&[]),
        569 => Execute(POSITIONS.delete()),
        570 => sql("DELETE FROM browse_positions WHERE site_id=?",1),
        571 => sql("DELETE FROM browse_positions",0),
        572 => SEARCH.upsert(Some(Statement::new(
            "DELETE FROM search_history WHERE site_id=?1 AND rowid NOT IN
            (SELECT rowid FROM search_history WHERE site_id=?1 ORDER BY searched_at DESC LIMIT ?5)",5)),&[]),
        573 => Execute(SEARCH.delete()),
        574 => sql("DELETE FROM search_history WHERE site_id=?",1),
        575 => sql("DELETE FROM search_history",0),
        576 => sql("DELETE FROM search_history WHERE query=? AND scope=?",2),
        577 => DOWNLOADS.upsert(None,&["group_name","pinned_keep"]),
        578 => DOWNLOADS.upsert(None,&["pinned_keep"]),
        579 => DOWNLOADS.upsert(None,&[]),
        580 => sql("UPDATE download_items SET pinned_keep=?2 WHERE id=?1 AND pinned_keep<>?2",2),
        581 => sql("UPDATE download_items SET status=?2,error_category=?3,error_message=?4,
            retry_at_epoch_ms=?5,updated_at=?6 WHERE id=?1",6),
        582 => sql("UPDATE download_items SET progress_fraction=min(1.0,max(0.0,?2)),completed_units=max(0,?3),
            total_units=max(0,?4),downloaded_bytes=max(0,?5),total_bytes=max(0,?6),updated_at=?7 WHERE id=?1",7),
        583 => sql("UPDATE download_items SET priority=?2,updated_at=?3 WHERE id=?1",3),
        584 => sql("UPDATE download_items SET group_name=?2,updated_at=?3 WHERE id=?1",3),
        585 => sql("UPDATE download_items SET storage_location=?2,local_path=?3,updated_at=?4 WHERE id=?1",4),
        586 => Execute(DOWNLOADS.delete()),
        587 => sql("DELETE FROM download_items WHERE site_id=? AND media_id=?",2),
        588 => sql("DELETE FROM download_items WHERE status=?",1),
        589 => TAGS.upsert(None,&[]),
        590 => sql("DELETE FROM media_tag_cache WHERE rowid NOT IN
            (SELECT rowid FROM media_tag_cache ORDER BY updated_at DESC LIMIT ?)",1),
        591 => sql("DELETE FROM media_tag_cache WHERE site_id=?",1),
        592 => sql("DELETE FROM media_tag_cache",0),
        593 => insert_rows("INSERT INTO feed_events(site_id,media_id,event_type,occurred_at)", "(?,?,?,?)"),
        594 => sql("DELETE FROM feed_events WHERE event_type!=?1 AND occurred_at<?2",2),
        595 => sql("DELETE FROM feed_events WHERE event_type!=?1 AND id NOT IN
            (SELECT id FROM feed_events WHERE event_type!=?1 ORDER BY occurred_at DESC,id DESC LIMIT ?2)",2),
        596 => sql("DELETE FROM feed_events WHERE event_type=?1 AND id NOT IN
            (SELECT id FROM feed_events WHERE event_type=?1 ORDER BY occurred_at DESC,id DESC LIMIT ?2)",2),
        597 => sql("DELETE FROM feed_events WHERE event_type=?",1),
        598 => Execute(SHELVES.insert(true)),
        599 if (5..=904).contains(&columns) => {
            let slots = (5..=columns).map(|i| format!("?{i}")).collect::<Vec<_>>().join(",");
            Execute(Statement::new(format!("UPDATE reading_progress SET series_id=?2,
                series_title=COALESCE(series_title,?3),series_url=COALESCE(series_url,?4)
                WHERE site_id=?1 AND media_id IN ({slots}) AND (series_id IS NULL OR series_id=?2)
                AND (series_id IS NULL OR series_id<>?2 OR (series_title IS NULL AND ?3 IS NOT NULL)
                OR (series_url IS NULL AND ?4 IS NOT NULL))"),columns))
        }
        600 => SHELVES.upsert(None,&[]),
        601 => Execute(SHELVES.delete()),
        602 => Execute(append_item()),
        603 => Toggle {remove:ITEMS.delete(),insert:append_item()},
        604 => Execute(ITEMS.delete()),
        605 => sql("UPDATE shelves SET modified_at=?2 WHERE id=?1",2),
        606 => sql("UPDATE shelves SET modified_at=?4, cover_composite_key=CASE
            WHEN cover_composite_key=?2||':'||?3 THEN NULL ELSE cover_composite_key END WHERE id=?1",4),
        607 => sql("UPDATE shelf_items SET completed=?4,completion_changed_at=?5 WHERE shelf_id=?1 AND site_id=?2 AND media_id=?3",5),
        608 => sql("UPDATE shelf_items SET position=?4 WHERE shelf_id=?1 AND site_id=?2 AND media_id=?3",4),
        609 => SMART.upsert(None,&[]),
        610 => Execute(SMART.delete()),
        611 => PAGES.upsert(None,&[]),
        612 => Execute(PAGES.delete()),
        613 => sql("DELETE FROM page_bookmarks WHERE site_id=? AND media_id=?",2),
        614 => TIMES.upsert(None,&[]),
        615 => Execute(TIMES.delete()),
        616 => sql("DELETE FROM time_bookmarks WHERE site_id=? AND media_id=?",2),
        617 => IMAGES.upsert(None,&[]),
        618 => Execute(IMAGES.delete()),
        619 => sql("DELETE FROM image_favorites",0),
        620 => Upsert { update: Statement::new("UPDATE update_inbox SET source_kind=?2,source_id=?3,source_label=?4,site_id=?5,media_id=?6,item_json=?7,discovered_at=max(discovered_at,?8),is_read=(is_read OR ?9) WHERE id=?1",9), insert:INBOX.insert(false),after:None},
        621 => sql("DELETE FROM update_inbox WHERE id NOT IN (SELECT id FROM update_inbox ORDER BY discovered_at DESC LIMIT ?)",1),
        622 => sql("UPDATE update_inbox SET is_read=?2 WHERE id=?1",2),
        623 => sql("UPDATE update_inbox SET is_read=1 WHERE is_read=0",0),
        624 => sql("UPDATE update_inbox SET is_read=1 WHERE is_read=0 AND source_kind=?",1),
        625 => sql("UPDATE update_inbox SET is_read=1 WHERE is_read=0 AND source_kind=? AND source_id=?",2),
        626 => Execute(INBOX.delete()),
        627 => sql("DELETE FROM update_inbox WHERE source_kind=? AND source_id=?",2),
        628 => DISMISSED.upsert(Some(Statement::new("DELETE FROM inbox_dismissed WHERE entry_key NOT IN (SELECT entry_key FROM inbox_dismissed ORDER BY dismissed_at DESC LIMIT ?6)",6)),&[]),
        629 => sql("DELETE FROM inbox_dismissed WHERE source_kind=? AND source_id=?",2),
        630 => SUBSCRIPTIONS.upsert(None,&[]),
        631 => Execute(SUBSCRIPTIONS.delete()),
        632 => sql("UPDATE tag_subscriptions SET label=?4 WHERE site_id=?1 AND slug=?2 AND scope=?3",4),
        633 => sql("UPDATE tag_subscriptions SET sort_order=?4 WHERE site_id=?1 AND slug=?2 AND scope=?3",4),
        634 => sql("DELETE FROM tag_subscriptions WHERE site_id=?",1),
        635 => sql("UPDATE tag_subscriptions SET last_checked_at=?4,avg_update_interval_ms=?5,next_check_after_ms=?6 WHERE site_id=?1 AND slug=?2 AND scope=?3",6),
        636 => SAVED.upsert(None,&[]),
        637 => sql("UPDATE saved_searches SET name=?2 WHERE id=?1",2),
        638 => sql("UPDATE saved_searches SET last_checked_at=?2 WHERE id=?1",2),
        639 => Execute(SAVED.delete()),
        640 => SERIES.upsert(None,&[]),
        641 => Execute(SERIES.delete()),
        642 => sql("UPDATE series_follows SET auto_download=?3 WHERE site_id=?1 AND series_id=?2 AND auto_download<>?3",3),
        643 => sql("UPDATE series_follows SET seen_chapter_ids=?3 WHERE site_id=?1 AND series_id=?2",3),
        644 => PLAYBACK.upsert(None,&[]),
        645 => Execute(PLAYBACK.delete()),
        646 => READERS.upsert(None,&[]),
        647 => Execute(READERS.delete()),
        648 => insert_rows("INSERT OR REPLACE INTO novel_annotations(id,site_id,media_id,chapter_id,chapter_title,chapter_index,block_index,start_offset,end_offset,text_excerpt,note,color,created_at,updated_at)", "(NULLIF(?,0),?,?,?,?,?,?,?,?,?,?,?,?,?)"),
        649 => sql("DELETE FROM novel_annotations WHERE id=?",1),
        650 => insert_rows("INSERT INTO reading_sessions(site_id,media_id,media_title,media_kind,started_at,duration_ms,pages_read)", "(?,?,?,?,?,?,?)"),
        651 => WATCH.restore(),
        652 => ITEMS.restore(),
        653 => INBOX.restore(),
        654 => SEARCH.restore(),
        655 => BLOCKED.upsert(None,&[]),
        656 => TRANSLATIONS.upsert(None,&[]),
        657 => sql("DELETE FROM shelf_items",0),
        658 => sql("DELETE FROM shelves",0),
        659 => sql("DELETE FROM smart_shelves",0),
        660 => sql("DELETE FROM page_bookmarks",0),
        661 => sql("DELETE FROM time_bookmarks",0),
        662 => sql("DELETE FROM tag_subscriptions",0),
        663 => sql("DELETE FROM series_follows",0),
        664 => sql("DELETE FROM saved_searches",0),
        665 => sql("DELETE FROM update_inbox",0),
        666 => sql("DELETE FROM blocked_terms",0),
        667 => sql("DELETE FROM playback_preferences",0),
        668 => sql("DELETE FROM reader_preferences",0),
        669 => sql("DELETE FROM tag_translations WHERE source=?",1),
        670 => sql("DELETE FROM novel_annotations",0),
        671 => sql("DELETE FROM reading_sessions",0),
        672 => READING.restore(),
        673 => sql("INSERT OR REPLACE INTO backup_restore_journal(id,restore_id,created_at,settings_json,site_languages_json) VALUES(1,?,?,?,?)",4),
        674 => sql("DELETE FROM backup_restore_journal WHERE id=1 AND restore_id=?",1),
        675 => NOVEL.upsert(None,&[]),
        676 => Execute(NOVEL.delete()),
        677 => Execute(NOVEL.insert(true)),
        678 => sql("INSERT INTO favorite_folders(id,name,position,created_at,updated_at) VALUES(?,?,?,?,?)",5),
        679 => sql("UPDATE favorite_folders SET name=?,updated_at=? WHERE id=?",3),
        680 => sql("DELETE FROM favorite_folders WHERE id=?",1),
        681 => sql("UPDATE favorite_folders SET position=?,updated_at=? WHERE id=?",3),
        682 => insert_rows("INSERT OR IGNORE INTO favorite_folder_items(folder_id,site_id,kind,target_id,added_at)", "(?,?,?,?,?)"),
        683 => sql("DELETE FROM favorite_folder_items WHERE folder_id=? AND site_id=? AND kind=? AND target_id=?",4),
        684 => sql("DELETE FROM favorite_folder_items WHERE site_id=? AND kind=? AND target_id=?",3),
        685 => AUTHOR_OVERRIDE.upsert(None,&[]),
        686 => Execute(AUTHOR_OVERRIDE.delete()),
        687 => sql("DELETE FROM media_author_overrides WHERE site_id=?",1),
        688 => TAG_OVERRIDE.upsert(None,&[]),
        689 => Execute(TAG_OVERRIDE.delete()),
        690 => sql("DELETE FROM media_tag_overrides WHERE site_id=?",1),
        691 => SKIP_RULES.upsert(None,&[]),
        692 => Execute(SKIP_RULES.delete()),
        693 => sql("DELETE FROM series_skip_rules WHERE site_id=?",1),
        694 => sql("DELETE FROM series_skip_rules",0),
        695 => Execute(TRANSLATIONS.delete()),
        696 => insert_rows("INSERT INTO tag_translations(source,namespace,raw_slug,chinese_name,intro,updated_at)", "(?,?,?,?,?,?)"),
        697 => LOCAL_METADATA.upsert(None,&[]),
        698 => Execute(LOCAL_METADATA.delete()),
        699 => sql("DELETE FROM favorites WHERE site_id=? AND target_id=? AND kind IN ('VIDEO','COMIC','PHOTO','AUDIO','NOVEL')",2),
        700 => sql("DELETE FROM image_favorites WHERE site_id=? AND media_id=?",2),
        701 => sql("DELETE FROM shelf_items WHERE site_id=? AND media_id=?",2),
        _ => return None,
    };
    let expected = match &op {
        DownloadPriorities | DownloadGroups => 3,
        Execute(s) => s.columns,
        InsertRows { columns, .. } => *columns,
        Upsert { after: Some(s), .. } => s.columns,
        Upsert { insert, .. } | Toggle { insert, .. } => insert.columns,
    };
    (columns == expected).then_some(op)
}

// Input is already ordered by query 626. Move one index and emit only changed
// ranks, preserving the exact order of the old map without exposing task IDs.
pub(super) fn priority_changes(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let from = r.int()?;
    let delta = r.int()?;
    let count = r.count()? as i32;
    if !(0..count).contains(&from) || r.0.len() != count as usize * 4 {
        return None;
    }
    let to = from.saturating_add(delta);
    if delta == 0 || !(0..count).contains(&to) {
        return Some(Vec::new());
    }
    let mut out = Vec::new();
    for position in 0..count {
        let index = if position == to {
            from
        } else if (from..to).contains(&position) {
            position + 1
        } else if (to + 1..=from).contains(&position) {
            position - 1
        } else {
            position
        };
        let start = index as usize * 4;
        let current = i32::from_be_bytes(r.0[start..start + 4].try_into().ok()?);
        let rank = count - position;
        if rank != current {
            put_int(&mut out, index);
            put_int(&mut out, rank);
        }
    }
    Some(out)
}

// Each input row is (id, value, timestamp). A batch shares one timestamp,
// and group assignments also share one name. Only parameter numbers enter SQL.
fn download_update(rows: i32, priorities: bool) -> Statement {
    let ids = (0..rows)
        .map(|i| format!("?{}", i * 3 + 1))
        .collect::<Vec<_>>()
        .join(",");
    let assignment = if priorities {
        let cases = (0..rows)
            .map(|i| format!("WHEN ?{} THEN ?{}", i * 3 + 1, i * 3 + 2))
            .collect::<Vec<_>>()
            .join(" ");
        format!("priority=CASE id {cases} END")
    } else {
        "group_name=?2".to_owned()
    };
    let columns = 3 * rows;
    Statement::new(
        format!("UPDATE download_items SET {assignment},updated_at=?{columns} WHERE id IN ({ids})"),
        columns,
    )
}

fn run(
    op: &Mutation,
    rows: i32,
    mut execute: impl FnMut(&Statement, i32) -> Option<i32>,
) -> Option<i32> {
    let mut total: i32 = 0;
    let mut i = 0;
    while i < rows {
        let mut consumed = 1;
        let changed = match op {
            Execute(statement) => execute(statement, i)?,
            DownloadPriorities | DownloadGroups => {
                let priorities = matches!(op, DownloadPriorities);
                // Limit CASE scans per task. A uniform group update can use all 900 slots.
                consumed = (rows - i).min(if priorities { 64 } else { 300 });
                execute(&download_update(consumed, priorities), i)?
            }
            InsertRows {
                prefix,
                tuple,
                columns,
                repair,
            } => {
                // A callback starts at row i and binds complete contiguous rows. Keep
                // every statement below the API 24 SQLite parameter limit.
                consumed = (rows - i).min(900 / columns);
                let values = vec![tuple.as_str(); consumed as usize].join(",");
                let statement =
                    Statement::new(format!("{prefix} VALUES {values}"), columns * consumed);
                let inserted = execute(&statement, i)?;
                if let Some(table) = repair.filter(|_| inserted != consumed) {
                    // IGNORE may skip a row for any constraint. Replay the entire
                    // window in order so the final value wins and an invalid row
                    // still throws in the normal non-ignoring INSERT or UPDATE.
                    let Upsert { update, insert, .. } = table.upsert(None, &[]) else {
                        return None;
                    };
                    let mut applied = 0i32;
                    for row in i..i + consumed {
                        let count = match execute(&update, row)? {
                            0 => execute(&insert, row)?,
                            n => n,
                        };
                        applied = applied.checked_add(count)?;
                    }
                    applied
                } else {
                    inserted
                }
            }
            Toggle { remove, insert } => {
                if execute(remove, i)? > 0 {
                    0
                } else {
                    execute(insert, i)?
                }
            }
            Upsert {
                update,
                insert,
                after,
            } => {
                let changed = match execute(update, i)? {
                    0 => execute(insert, i)?,
                    n => n,
                };
                if let Some(prune) = after {
                    execute(prune, i)?;
                }
                changed
            }
        };
        total = total.checked_add(changed)?;
        i += consumed;
    }
    Some(total)
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_database_NativeWriter_mutateV1(
    mut env: JNIEnv,
    writer: JObject,
    kind: jint,
    columns: jint,
    rows: jint,
) -> jint {
    // A negative result aborts the entire Room transaction. An exception from
    // SQLite or cancellation stays pending and is delivered to the Kotlin caller.
    catch_unwind(AssertUnwindSafe(|| {
        if writer.is_null() || rows <= 0 {
            return None;
        }
        let op = mutation(kind, columns)?;
        // One operation has at most two batch sizes and two repair statements.
        // Reuse the Java string across callbacks without retaining it past this JNI call.
        let mut prepared = Vec::new();
        let result = run(&op, rows, |statement, index| {
            let slot = prepared.iter().position(|(key, _)| *key == statement.sql);
            let sql = if let Some(slot) = slot {
                &prepared[slot].1
            } else {
                let sql = env.auto_local(env.new_string(&statement.sql).ok()?);
                if env.exception_check().ok()? {
                    return None;
                }
                prepared.push((statement.sql.clone(), sql));
                &prepared.last()?.1
            };
            let changed = env
                .call_method(
                    &writer,
                    "execute",
                    "(Ljava/lang/String;II)I",
                    &[
                        JValue::Object(sql),
                        JValue::Int(index),
                        JValue::Int(statement.columns),
                    ],
                )
                .ok()?
                .i()
                .ok()?;
            if changed < 0 || env.exception_check().ok()? {
                return None;
            }
            Some(changed)
        });
        #[cfg(feature = "device-metrics")]
        {
            crate::device_metrics::record(803, result.is_some());
            crate::device_metrics::record(1000 + kind, result.is_some());
        }
        result
    }))
    .ok()
    .flatten()
    .unwrap_or(-1)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn arity_and_identifiers_fail_before_writes() {
        for id in (510..=524).chain(550..=701) {
            let count = (0..=27).filter(|&n| mutation(id, n).is_some()).count();
            let expected = match id {
                599 => 23,
                _ => 1,
            };
            assert_eq!(count, expected, "{id}");
        }
        assert!(mutation(599, 905).is_none());
        assert!(mutation(599, 904).is_some());
        assert!(mutation(696, 6).is_some());
        assert!(mutation(696, 899).is_none());
        assert!(mutation(696, 906).is_none());
        assert!(mutation(550, -1).is_none());
        assert!(mutation(549, 0).is_none());
    }
    #[test]
    fn ordered_download_changes_return_only_new_ranks() {
        fn changed(from: i32, delta: i32) -> Option<Vec<u8>> {
            let data: Vec<_> = [from, delta, 4, 4, 3, 2, 1]
                .into_iter()
                .flat_map(i32::to_be_bytes)
                .collect();
            crate::database::run(511, &data)
        }
        let expected: Vec<_> = [3i32, 3, 1, 2, 2, 1]
            .into_iter()
            .flat_map(i32::to_be_bytes)
            .collect();
        assert_eq!(changed(3, -2), Some(expected));
        let expected: Vec<_> = [1i32, 4, 2, 3, 0, 2]
            .into_iter()
            .flat_map(i32::to_be_bytes)
            .collect();
        assert_eq!(changed(0, 2), Some(expected));
        assert_eq!(changed(0, -1), Some(Vec::new()));
        assert_eq!(changed(3, i32::MAX), Some(Vec::new()));
        assert_eq!(changed(4, -1), None);
    }

    #[test]
    fn batch_download_updates_never_exceed_the_parameter_limit() {
        for (kind, size) in [(523, 64), (524, 300)] {
            let mut first = 0;
            let applied = run(&mutation(kind, 3).unwrap(), 705, |s, row| {
                assert_eq!(first, row);
                assert_eq!(s.columns, (705 - row).min(size) * 3);
                assert!(s.sql.contains(&format!("updated_at=?{}", s.columns)));
                first += s.columns / 3;
                Some(s.columns / 3)
            });
            assert_eq!(applied, Some(705));
        }
    }

    #[test]
    fn packed_values_never_split_a_tuple_or_mix_operations() {
        for (kind, width) in [(593, 4), (648, 14), (650, 7), (682, 5), (696, 6)] {
            let mut next = 0;
            let mut calls = 0;
            let op = mutation(kind, width).unwrap();
            let changed = run(&op, 451, |statement, start| {
                assert_eq!(start, next);
                assert_eq!(statement.columns % width, 0);
                assert!(statement.columns <= 900);
                assert_eq!(
                    statement.sql.matches('?').count(),
                    statement.columns as usize
                );
                next += statement.columns / width;
                calls += 1;
                Some(statement.columns / width)
            });
            assert_eq!(changed, Some(451));
            assert_eq!(calls, 1 + 450 / (900 / width));
        }
    }
    #[test]
    fn toggles_and_updates_do_not_replace_existing_rows() {
        let mut sql = Vec::new();
        let op = mutation(561, 8).unwrap();
        assert_eq!(
            run(&op, 1, |s, _| {
                sql.push(s.sql.clone());
                Some(1)
            }),
            Some(0)
        );
        assert_eq!(sql.len(), 1);
        assert!(sql[0].starts_with("DELETE FROM favorites"));
        let op = mutation(577, 27).unwrap();
        assert_eq!(
            run(&op, 1, |s, _| {
                assert!(!s.sql.contains("pinned_keep"));
                assert!(!s.sql.contains("group_name"));
                Some(1)
            }),
            Some(1)
        );
    }
    #[test]
    fn aborts_batch_on_the_first_failure() {
        let op = mutation(550, 11).unwrap();
        let mut calls = 0;
        assert_eq!(
            run(&op, 3, |s, i| {
                calls += 1;
                if i == 1 {
                    return None;
                }
                Some(i32::from(!s.sql.starts_with("UPDATE")))
            }),
            None
        );
        assert_eq!(calls, 4);
    }
}
