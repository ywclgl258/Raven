//! SELECT templates for the Room connection. Only arity crosses JNI. Values, including
//! hidden site identifiers and search queries, remain bound parameters in the host.
use crate::{put_text, wire::Reader};

fn slots(n: usize) -> String {
    std::iter::repeat_n("?", n).collect::<Vec<_>>().join(",")
}

// The visibility branch must run before ORDER BY ... LIMIT.
fn recent(reading: bool, hidden: usize) -> String {
    let (table, expanded) = if reading {
        (
            "reading_progress",
            " OR h.media_id=COALESCE(NULLIF(p.series_id,''),CASE
          WHEN p.kind='SERIAL_COMIC' AND instr(p.media_id,':')>1
          THEN substr(p.media_id,1,instr(p.media_id,':')-1) ELSE p.media_id END)",
        )
    } else {
        ("watch_progress", "")
    };
    let exclude = if hidden == 0 {
        String::new()
    } else {
        format!("p.site_id NOT IN ({}) AND ", slots(hidden))
    };
    format!(
        "SELECT p.* FROM {table} p WHERE (? OR ({exclude}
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
SELECT d.* FROM download_items d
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
    SELECT d.*, r.runnable_count, (g.rid IS r.primary_id) AS is_primary, (g.rid IS r.next_id) AS is_next
    FROM roles r JOIN gallery g ON g.rid=r.primary_id OR g.rid=r.next_id OR g.status='RETRY_WAIT'
    JOIN download_items d ON d.rowid=g.rid
    ORDER BY g.status,g.priority DESC,g.updated_at DESC,g.rid")
}

fn sql(op: i32, n: usize) -> Option<String> {
    if n > 999 {
        return None;
    }
    let text = match (op, n) {
        (500, 2) => "SELECT * FROM watch_progress WHERE site_id=? AND media_id=?",
        (501, 2) => "SELECT * FROM reading_progress WHERE site_id=? AND media_id=?",
        (502, 0) => "SELECT * FROM watch_progress ORDER BY updated_at DESC",
        (503, 0) => "SELECT * FROM reading_progress ORDER BY updated_at DESC",
        (504, 1) => "SELECT * FROM watch_progress WHERE site_id=? ORDER BY updated_at DESC",
        (505, 1) => "SELECT * FROM reading_progress WHERE site_id=? ORDER BY updated_at DESC",
        (506, 1) => "SELECT * FROM watch_progress ORDER BY updated_at DESC LIMIT ?",
        (507, 1) => "SELECT * FROM reading_progress ORDER BY updated_at DESC LIMIT ?",
        (508 | 509, 2..) => return Some(recent(op == 509, n - 2)),
        (510, 0) => "SELECT * FROM favorites ORDER BY added_at DESC",
        (511, 0) => "SELECT * FROM favorites WHERE kind IN ('VIDEO','COMIC','PHOTO','AUDIO') ORDER BY added_at DESC",
        (512, 1) => "SELECT * FROM favorites WHERE site_id=? ORDER BY added_at DESC",
        (513, 1) => "SELECT * FROM favorites WHERE kind=? ORDER BY added_at DESC",
        (514, 2) => "SELECT * FROM favorites WHERE site_id=? AND kind=? ORDER BY added_at DESC",
        (515, 3) => "SELECT EXISTS(SELECT 1 FROM favorites WHERE site_id=? AND kind=? AND target_id=?)",
        (516, 0) => "SELECT * FROM media_likes ORDER BY liked_at DESC",
        (517, 1) => "SELECT * FROM media_likes WHERE site_id=? ORDER BY liked_at DESC",
        (518, 2) => "SELECT EXISTS(SELECT 1 FROM media_likes WHERE site_id=? AND media_id=?)",
        (519, 1) => "SELECT * FROM browse_positions WHERE position_key=?",
        (520, 0) => "SELECT * FROM browse_positions ORDER BY updated_at DESC",
        (521, 1) => "SELECT * FROM search_history ORDER BY searched_at DESC LIMIT ?",
        (522, 2) => "SELECT * FROM search_history WHERE site_id=? ORDER BY searched_at DESC LIMIT ?",
        (523, 3..) => return Some(format!(
            "SELECT * FROM search_history WHERE (? OR site_id NOT IN ({})) ORDER BY searched_at DESC LIMIT ?",slots(n - 2))),
        (524, 0) => "SELECT * FROM download_items ORDER BY status ASC, priority DESC, updated_at DESC",
        (525, 1) => "SELECT * FROM download_items WHERE status=? ORDER BY priority DESC, updated_at DESC",
        (526, 1..) => return Some(format!("SELECT * FROM download_items WHERE status IN ({}) ORDER BY status ASC, priority DESC, updated_at DESC",slots(n))),
        (527, 1) => "SELECT * FROM download_items WHERE site_id=? ORDER BY status ASC, priority DESC, updated_at DESC",
        (528, 1) => "SELECT * FROM download_items WHERE id=?",
        (529, 2) => "SELECT * FROM download_items WHERE site_id=? AND media_id=? ORDER BY updated_at DESC",
        (530, 0) => "SELECT COUNT(*) FROM download_items WHERE status='COMPLETED'",
        (531, 1) => "SELECT id,pinned_keep,group_name FROM download_items WHERE id=?",
        (532, 0) => "SELECT * FROM download_items WHERE kind IN ('COMIC','PHOTO') ORDER BY status ASC, priority DESC, updated_at DESC",
        (533, 0) => "SELECT * FROM media_tag_cache ORDER BY updated_at DESC",
        (534, 1) => "SELECT * FROM media_tag_cache WHERE site_id=? ORDER BY updated_at DESC",
        (535, 2) => "SELECT * FROM media_tag_cache WHERE site_id=? AND media_id=?",
        (536, 2..) => return Some(format!("SELECT * FROM media_tag_cache WHERE site_id=? AND media_id IN ({})",slots(n-1))),
        (537, 2) => "SELECT DISTINCT site_id||':'||media_id FROM feed_events WHERE event_type=? AND occurred_at>=?",
        (538, 1) => "SELECT DISTINCT site_id||':'||media_id FROM feed_events WHERE event_type=?",
        (539, 0) => "SELECT COUNT(*) FROM feed_events",
        (540, 0) => "SELECT * FROM shelves ORDER BY is_pinned DESC,modified_at DESC",
        (541, 1) => "SELECT * FROM shelves WHERE id=?",
        (542, 1) => "SELECT * FROM shelf_items WHERE shelf_id=? ORDER BY position ASC,added_at ASC",
        (543, 0) => "SELECT * FROM shelf_items ORDER BY shelf_id ASC,position ASC,added_at ASC",
        (544, 2) => "SELECT shelf_id FROM shelf_items WHERE site_id=? AND media_id=?",
        (545, 0) => "SELECT * FROM smart_shelves ORDER BY is_pinned DESC,created_at DESC",
        (546, 1) => "SELECT * FROM smart_shelves WHERE id=?",
        (547, 0) => "SELECT id,site_id,media_id,url,title,cover_url,kind,status,created_at,CASE WHEN status='COMPLETED' THEN updated_at ELSE created_at END AS updated_at FROM download_items ORDER BY status ASC,priority DESC,created_at DESC",
        (548, 0) => "SELECT * FROM page_bookmarks ORDER BY created_at DESC",
        (549, 2) => "SELECT * FROM page_bookmarks WHERE site_id=? AND media_id=? ORDER BY page ASC",
        (550, 3) => "SELECT * FROM page_bookmarks WHERE site_id=? AND media_id=? AND page=? LIMIT 1",
        (551, 0) => "SELECT * FROM time_bookmarks ORDER BY created_at DESC",
        (552, 2) => "SELECT * FROM time_bookmarks WHERE site_id=? AND media_id=? ORDER BY position_ms ASC",
        (553, 1) => "SELECT * FROM time_bookmarks WHERE id=? LIMIT 1",
        (554, 0) => "SELECT * FROM image_favorites ORDER BY added_at DESC",
        (555, 1) => "SELECT * FROM image_favorites WHERE site_id=? ORDER BY added_at DESC",
        (556, 2) => "SELECT * FROM image_favorites WHERE site_id=? AND media_id=? ORDER BY page_index ASC",
        (557, 3) => "SELECT * FROM image_favorites WHERE site_id=? AND media_id=? AND page_index=? LIMIT 1",
        (558, 3) => "SELECT EXISTS(SELECT 1 FROM image_favorites WHERE site_id=? AND media_id=? AND page_index=?)",
        (559, 1) => "SELECT EXISTS(SELECT 1 FROM image_favorites WHERE id=?)",
        (560, 0) => "SELECT COUNT(*) FROM image_favorites",
        (561, 0) => "SELECT * FROM update_inbox ORDER BY discovered_at DESC",
        (562, 0) => "SELECT * FROM update_inbox WHERE is_read=0 ORDER BY discovered_at DESC",
        (563, 0) => "SELECT COUNT(*) FROM update_inbox WHERE is_read=0",
        (564, 1) => "SELECT COUNT(*) FROM update_inbox WHERE is_read=0 AND source_kind=?",
        (565, 1..) => return Some(unread(false,n-1)),
        (566, 2..) => return Some(unread(true,n-2)),
        (567, 2) => "SELECT * FROM update_inbox WHERE source_kind=? AND source_id=? ORDER BY discovered_at DESC",
        (568, 1) => "SELECT * FROM update_inbox WHERE site_id=? ORDER BY discovered_at DESC",
        (569, 2) => "SELECT item_key FROM inbox_dismissed WHERE source_kind=? AND source_id=?",
        (570, 0) => "SELECT * FROM tag_subscriptions ORDER BY site_id,sort_order,created_at",
        (571, 1) => "SELECT * FROM tag_subscriptions WHERE site_id=? ORDER BY sort_order,created_at",
        (572, 3) => "SELECT EXISTS(SELECT 1 FROM tag_subscriptions WHERE site_id=? AND slug=? AND scope=?)",
        (573, 3) => "SELECT * FROM tag_subscriptions WHERE site_id=? AND slug=? AND scope=?",
        (574, 1) => "SELECT MAX(sort_order) FROM tag_subscriptions WHERE site_id=?",
        (575, 0) => "SELECT * FROM saved_searches ORDER BY created_at DESC",
        (576, 1) => "SELECT * FROM saved_searches WHERE id=?",
        (577, 0) => "SELECT * FROM series_follows ORDER BY created_at DESC",
        (578, 1) => "SELECT * FROM series_follows WHERE site_id=? ORDER BY created_at DESC",
        (579, 2) => "SELECT * FROM series_follows WHERE site_id=? AND series_id=?",
        (580, 2) => "SELECT site_id||':'||media_id FROM update_inbox WHERE source_kind=? AND source_id=?",
        (581, 0) => "SELECT * FROM blocked_terms ORDER BY site_id ASC,created_at DESC",
        (582, 0) => "SELECT * FROM search_history ORDER BY site_id ASC,searched_at DESC",
        (583, 0) => "SELECT * FROM playback_preferences",
        (584, 1) => "SELECT * FROM playback_preferences WHERE site_id=?",
        (585, 0) => "SELECT * FROM reader_preferences",
        (586, 2) => "SELECT * FROM reader_preferences WHERE site_id=? AND media_id=?",
        (587, 3) => "SELECT * FROM reader_preferences WHERE (site_id=? AND media_id IN (?,'')) OR (site_id='*' AND media_id='') ORDER BY (site_id=?) DESC, (media_id<>'') DESC LIMIT 1",
        (588, 1) => "SELECT * FROM tag_translations WHERE source=? ORDER BY updated_at DESC,raw_slug ASC",
        (589, 0) => "SELECT * FROM novel_annotations ORDER BY created_at DESC",
        (590, 2) => "SELECT * FROM novel_annotations WHERE site_id=? AND media_id=? ORDER BY chapter_index ASC,block_index ASC,start_offset ASC,created_at ASC",
        (591, 2) => "SELECT * FROM novel_annotations WHERE site_id=? AND media_id=? ORDER BY created_at DESC",
        (592, 0) => "SELECT * FROM reading_sessions ORDER BY started_at DESC",
        (593, 0) => "SELECT * FROM backup_restore_journal WHERE id=1",
        (594, 0) => "SELECT * FROM novel_preferences",
        (595, 2) => "SELECT * FROM novel_preferences WHERE site_id=? AND media_id=?",
        (596, 3) => "SELECT * FROM novel_preferences WHERE (site_id=? AND media_id IN (?,'')) OR (site_id='*' AND media_id='') ORDER BY (site_id=?) DESC,(media_id<>'') DESC LIMIT 1",
        (597, 0) => "SELECT * FROM favorite_folders ORDER BY position ASC,created_at ASC",
        (598, 0) => "SELECT COALESCE(MAX(position),-1)+1 FROM favorite_folders",
        (599, 0) => "SELECT * FROM favorite_folder_items",
        (600, 3) => "SELECT * FROM favorite_folder_items WHERE site_id=? AND kind=? AND target_id=?",
        (601, 0) => "SELECT * FROM media_author_overrides",
        (602, 2) => "SELECT * FROM media_author_overrides WHERE site_id=? AND media_id=?",
        (603, 0) => "SELECT * FROM media_tag_overrides",
        (604, 2) => "SELECT * FROM media_tag_overrides WHERE site_id=? AND media_id=?",
        (605, 0) => "SELECT * FROM series_skip_rules ORDER BY updated_at DESC",
        (606, 1) => "SELECT * FROM series_skip_rules WHERE site_id=? ORDER BY updated_at DESC",
        (607, 2) => "SELECT * FROM series_skip_rules WHERE site_id=? AND series_key=?",
        (608, 1) => "SELECT COUNT(*) FROM tag_translations WHERE source=?",
        (609, 3) => "SELECT * FROM tag_translations WHERE raw_slug LIKE '%'||?||'%' ESCAPE '\\' OR chinese_name LIKE '%'||?||'%' ESCAPE '\\' ORDER BY CASE WHEN source='USER_CUSTOM' THEN 0 ELSE 1 END,LENGTH(raw_slug) ASC,raw_slug ASC LIMIT ?",
        (610, 1) => "SELECT * FROM local_media_metadata WHERE local_id=?",
        (611, 0) => "SELECT * FROM local_media_metadata ORDER BY local_id",
        (612, 2) => "SELECT DISTINCT shelf_id FROM shelf_items WHERE site_id=? AND media_id=?",
        (613, 2) => "SELECT * FROM playback_preferences WHERE site_id IN (?,'*') ORDER BY (site_id=?) DESC LIMIT 1",
        (614, 0) => "SELECT restore_id FROM backup_restore_journal WHERE id=1",
        (615, 0) => "SELECT site_id,media_id AS target_id FROM hidden_media UNION ALL SELECT NULL AS site_id,id AS target_id FROM shelves WHERE is_hidden=1",
        (616, 0) => "SELECT shelf_id,site_id,media_id,cover_url,completed FROM shelf_items ORDER BY shelf_id ASC,position ASC,added_at ASC",
        (617, 1..) => return Some(format!("SELECT * FROM smart_shelves WHERE id IN ({})",slots(n))),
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
        )",
        (619, 0) => "SELECT site_id,kind,target_id FROM favorites",
        (620, 5..) => return Some(cleanup(n-5)),
        (621..=624, _) => return visible_keys(op, n),
        (625, _) => return Some(gallery_queue(n)),
        (626, 0) => "SELECT id,priority FROM download_items
            WHERE kind IN ('COMIC','PHOTO') AND status NOT IN ('COMPLETED','CANCELLED')
            ORDER BY priority DESC,created_at,status,updated_at DESC,rowid",
        _ => return None,
    };
    Some(text.to_owned())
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
            Some("SELECT * FROM watch_progress ORDER BY updated_at DESC")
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
                }
            }
            assert!(valid, "no valid parameters for {op}");
            assert!(sql(op, 1000).is_none());
        }
    }
}
