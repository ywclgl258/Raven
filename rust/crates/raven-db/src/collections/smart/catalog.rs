//! Legacy smart shelves combine visible sources in the same order as the Android catalog.
use super::{database, Visibility};
use crate::{
    repositories::read_reading_progress_row, DownloadItemRow, FavoriteRow, ReadingProgressRow,
};
use raven_library::{Activity, Chapter, History};
use raven_model::CoreError;
use rusqlite::Connection;
use std::collections::HashMap;

pub(super) struct Candidate<'a> {
    pub site: String,
    pub media: String,
    pub kind: String,
    pub title: String,
    pub url: String,
    pub favorite_kind: Option<&'a str>,
    pub completed_download: Option<&'a DownloadItemRow>,
    pub activity: Activity,
    pub tags: super::Tags,
}

#[derive(Default)]
struct Catalog<'a> {
    positions: HashMap<(String, String), usize>,
    entries: Vec<Candidate<'a>>,
}

impl<'a> Catalog<'a> {
    fn seed(
        &mut self,
        site: &str,
        media: &str,
        kind: &str,
        title: &str,
        url: &str,
        added: i64,
    ) -> &mut Candidate<'a> {
        let key = (site.to_owned(), media.to_owned());
        let index = *self.positions.entry(key).or_insert_with(|| {
            let index = self.entries.len();
            self.entries.push(Candidate {
                site: site.into(),
                media: media.into(),
                kind: kind.to_ascii_uppercase(),
                title: String::new(),
                url: String::new(),
                favorite_kind: None,
                completed_download: None,
                activity: Activity {
                    offline: site == "local",
                    ..Default::default()
                },
                tags: Default::default(),
            });
            index
        });
        let entry = &mut self.entries[index];
        if entry.title.trim().is_empty() {
            title.clone_into(&mut entry.title);
        }
        if entry.url.trim().is_empty() {
            url.clone_into(&mut entry.url);
        }
        entry.activity.added = entry.activity.added.max(added);
        entry.activity.updated = entry.activity.updated.max(added);
        entry
    }
}

impl Candidate<'_> {
    fn update(&mut self, title: &str, url: &str, updated: i64) {
        if !title.trim().is_empty() {
            title.clone_into(&mut self.title);
        }
        if !url.trim().is_empty() {
            url.clone_into(&mut self.url);
        }
        self.activity.updated = self.activity.updated.max(updated);
    }
}

fn media_kind(kind: &str) -> bool {
    matches!(
        kind.to_ascii_uppercase().as_str(),
        "VIDEO" | "COMIC" | "SERIAL_COMIC" | "PHOTO" | "AUDIO" | "NOVEL"
    )
}

fn work_title(row: &ReadingProgressRow) -> &str {
    if let Some(title) = row.series_title.as_deref() {
        return title;
    }
    if row.work_id() != row.media_id {
        if let Some((title, _)) = row
            .title
            .split_once(" · ")
            .filter(|(t, _)| !t.trim().is_empty())
        {
            return title;
        }
    }
    &row.title
}

fn add_readings(
    conn: &Connection,
    v: &Visibility,
    catalog: &mut Catalog<'_>,
) -> Result<(), CoreError> {
    let mut query = conn
        .prepare(&format!(
            "SELECT {} FROM reading_progress ORDER BY updated_at DESC",
            crate::reader::COLUMNS
        ))
        .map_err(database)?;
    let mut rows = Vec::new();
    for r in query
        .query_map([], read_reading_progress_row)
        .map_err(database)?
    {
        let r = r.map_err(database)?;
        if v.allows(&r.site_id, &r.media_id)
            && v.allows(&r.site_id, r.work_id())
            && media_kind(&r.kind)
        {
            rows.push(r);
        }
    }
    let mut history = History::default();
    for (i, row) in rows.iter().enumerate() {
        history.push(
            i,
            Chapter {
                site: &row.site_id,
                work: row.work_id(),
                media: &row.media_id,
                updated: row.updated_at,
                implicit_series: row.series_id.is_none(),
                has_title: row.series_title.is_some(),
                has_url: row.series_url.is_some(),
                has_fallback_title: work_title(row) != row.work_id(),
                has_cover: !row.cover_url.trim().is_empty(),
            },
        );
    }
    for merged in history.finish() {
        let row = &rows[merged.latest];
        let title = work_title(&rows[merged.title.unwrap_or(merged.latest)]);
        let source = &rows[merged.url.unwrap_or(merged.latest)];
        let url = source.series_url.as_deref().unwrap_or(&source.url);
        let entry = catalog.seed(&row.site_id, row.work_id(), &row.kind, title, url, 0);
        entry.kind = row.kind.to_ascii_uppercase();
        entry.update(title, url, row.updated_at);
        entry.activity.started |= row.current_page > 0 || row.completed;
        entry.activity.completed = !merged.set_series
            && row.series_id.is_none()
            && raven_library::reading_done(row.current_page, row.total_pages, row.completed);
    }
    Ok(())
}

pub(super) fn legacy_catalog<'a>(
    conn: &Connection,
    v: &Visibility,
    favorites: &'a [FavoriteRow],
    downloads: &'a [DownloadItemRow],
) -> Result<Vec<Candidate<'a>>, CoreError> {
    let mut catalog = Catalog::default();
    let mut shelf = conn
        .prepare(
            "SELECT shelf_id,site_id,media_id,kind,title,url,added_at FROM shelf_items
         ORDER BY shelf_id,position,added_at",
        )
        .map_err(database)?;
    let mut rows = shelf.query([]).map_err(database)?;
    while let Some(row) = rows.next().map_err(database)? {
        let shelf: String = row.get(0).map_err(database)?;
        let site: String = row.get(1).map_err(database)?;
        let media: String = row.get(2).map_err(database)?;
        let kind: String = row.get(3).map_err(database)?;
        if !v.privacy.allows_shelf(&shelf) || !v.allows(&site, &media) || !media_kind(&kind) {
            continue;
        }
        catalog.seed(
            &site,
            &media,
            &kind,
            &row.get::<_, String>(4).map_err(database)?,
            &row.get::<_, String>(5).map_err(database)?,
            row.get(6).map_err(database)?,
        );
    }
    for row in favorites.iter().filter(|f| media_kind(&f.kind)) {
        let e = catalog.seed(
            &row.site_id,
            &row.target_id,
            &row.kind,
            &row.title,
            &row.url,
            row.added_at,
        );
        if e.kind.eq_ignore_ascii_case(&row.kind) {
            e.favorite_kind = Some(&row.kind);
        }
    }
    let mut watches = conn
        .prepare(
            "SELECT site_id,media_id,title,url,position_ms,duration_ms,updated_at,completed,quality
         FROM watch_progress ORDER BY updated_at DESC",
        )
        .map_err(database)?;
    let mut rows = watches.query([]).map_err(database)?;
    while let Some(row) = rows.next().map_err(database)? {
        let site: String = row.get(0).map_err(database)?;
        let media: String = row.get(1).map_err(database)?;
        if !v.allows(&site, &media) {
            continue;
        }
        let title: String = row.get(2).map_err(database)?;
        let url: String = row.get(3).map_err(database)?;
        let position = row.get(4).map_err(database)?;
        let completed = row.get(7).map_err(database)?;
        let quality: Option<String> = row.get(8).map_err(database)?;
        let audio = raven_library::is_audio_track(quality.as_deref());
        let e = catalog.seed(
            &site,
            &media,
            if audio { "AUDIO" } else { "VIDEO" },
            &title,
            &url,
            0,
        );
        e.update(&title, &url, row.get(6).map_err(database)?);
        e.activity.started |= position > 0 || completed;
        e.activity.completed =
            raven_library::watch_done(position, row.get(5).map_err(database)?, completed, audio);
    }
    add_readings(conn, v, &mut catalog)?;
    // Ignore intermediate writer ticks when ranking pending downloads.
    let mut ordered: Vec<_> = downloads.iter().filter(|r| media_kind(&r.kind)).collect();
    ordered.sort_by_key(|r| {
        (
            &r.status,
            std::cmp::Reverse(r.priority),
            std::cmp::Reverse(r.created_at),
        )
    });
    for row in ordered {
        let ready = row.status.eq_ignore_ascii_case("COMPLETED");
        let updated = if ready {
            row.updated_at
        } else {
            row.created_at
        };
        let added = if row.created_at > 0 {
            row.created_at
        } else {
            updated
        };
        let e = catalog.seed(
            &row.site_id,
            &row.media_id,
            &row.kind,
            &row.title,
            &row.url,
            added,
        );
        e.update(&row.title, &row.url, updated);
        if ready
            && (e.kind.eq_ignore_ascii_case(&row.kind)
                || (e.kind == "SERIAL_COMIC" && row.kind.eq_ignore_ascii_case("COMIC")))
            && e.completed_download
                .is_none_or(|old| (row.updated_at, &row.id) > (old.updated_at, &old.id))
        {
            e.completed_download = Some(row);
            e.activity.offline = true;
        }
    }
    if !catalog.entries.is_empty() {
        let mut tags = conn
            .prepare("SELECT site_id,media_id,tags_json FROM media_tag_cache")
            .map_err(database)?;
        let mut rows = tags.query([]).map_err(database)?;
        while let Some(row) = rows.next().map_err(database)? {
            let key = (row.get(0).map_err(database)?, row.get(1).map_err(database)?);
            if let Some(&i) = catalog.positions.get(&key) {
                catalog.entries[i]
                    .tags
                    .read_tags(&row.get::<_, String>(2).map_err(database)?);
            }
        }
    }
    catalog
        .entries
        .sort_by_key(|e| std::cmp::Reverse(e.activity.updated));
    Ok(catalog.entries)
}
