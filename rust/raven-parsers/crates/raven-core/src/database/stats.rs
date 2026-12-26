//! One snapshot for the stats screen. Bind cutoff, reveal-private, JSON hidden sites,
//! and chart start. Use the same work/hidden identity rules as history and search.
use super::HIDDEN_LIBRARY_CTE;
use crate::put_text;

pub(super) fn template() -> Vec<u8> {
    let mut frame = Vec::new();
    put_text(&mut frame, &format!("{HIDDEN_LIBRARY_CTE}{STATS}"));
    frame
}

// Rows have the shape (section, site, key, count, amount, completed).
// Keep page counts on all chapters, but only the latest chapter contributes an
// interaction. The marker 'watch' lets the host resolve legacy audio-only sites.
const STATS: &str = r#",
events(site_id,media_id,work_id,source,kind,stamp,amount,done,priority) AS (
    SELECT site_id,media_id,media_id,'watch',
        CASE WHEN quality GLOB 'track:[0-9]*' AND substr(quality,7) NOT GLOB '*[^0-9]*'
             THEN 'AUDIO' ELSE 'watch' END,
        updated_at,max(position_ms,0),
        CASE WHEN completed OR (duration_ms>0 AND
            NOT (coalesce(quality,'') GLOB 'track:[0-9]*' AND substr(quality,7) NOT GLOB '*[^0-9]*')
            AND position_ms>=duration_ms-CASE WHEN duration_ms>40000 THEN 20000 ELSE 0 END)
            THEN 1 ELSE 0 END, 2
    FROM watch_progress
    UNION ALL
    SELECT p.site_id,p.media_id,w.work_id,'read',p.kind,p.updated_at,max(p.current_page,0),
        p.series_id IS NULL AND p.media_id=w.work_id AND
            (p.completed OR (p.total_pages>0 AND p.current_page>=p.total_pages)), 1
    FROM reading_progress p JOIN reading_works w USING(site_id,media_id)
    UNION ALL
    SELECT site_id,target_id,target_id,'favorite',kind,added_at,0,0,3 FROM favorites
    UNION ALL
    SELECT site_id,media_id,media_id,'download',kind,updated_at,
        max(coalesce(total_bytes,downloaded_bytes),0),0,4
    FROM download_items WHERE status='COMPLETED'
), visible AS (
    SELECT e.* FROM events e WHERE ?2 OR (
        e.site_id NOT IN (SELECT value FROM json_each(?3))
        AND NOT EXISTS (SELECT 1 FROM hidden_media h WHERE h.site_id=e.site_id
            AND h.media_id IN (e.media_id,e.work_id)))
), ranged AS (
    SELECT *, source<>'read' OR row_number() OVER (
        PARTITION BY site_id,source,work_id ORDER BY stamp DESC,media_id DESC)=1 AS active
    FROM visible WHERE stamp>=?1
), works AS (
    SELECT site_id,kind,row_number() OVER (
        PARTITION BY site_id,work_id ORDER BY priority,stamp DESC,kind) AS rank
    FROM ranged WHERE active AND (source<>'favorite' OR kind IN ('VIDEO','COMIC','PHOTO','AUDIO','NOVEL'))
)
SELECT 'meta','','',EXISTS(SELECT 1 FROM visible),
    (SELECT count(*) FROM shelves WHERE modified_at>=?1 AND (?2 OR NOT is_hidden)),0
UNION ALL
SELECT 'site',site_id,source,sum(active),sum(amount),sum(active*done)
    FROM ranged GROUP BY site_id,source
UNION ALL
SELECT 'kind',site_id,kind,count(*),0,0 FROM works WHERE rank=1 GROUP BY site_id,kind
UNION ALL
SELECT 'day','','',count(*),stamp/86400000*86400000,0 FROM ranged
    WHERE active AND stamp>0 AND stamp>=?4 GROUP BY stamp/86400000
UNION ALL
SELECT 'tag',site_id,media_id,1,0,0 FROM ranged JOIN media_tag_cache USING(site_id,media_id)
    WHERE source<>'download' GROUP BY site_id,media_id
"#;
