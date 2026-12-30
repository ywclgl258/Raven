use crate::{
    collections::{database, Visibility},
    repositories::{read_reading_progress_row, resolve_reading_progress, write_reading_progress},
    DbTable, RavenDb, ReadingProgressRow,
};
use raven_model::CoreError;
use rusqlite::{params, OptionalExtension};

pub(crate) const COLUMNS: &str =
    "site_id, media_id, url, title, cover_url, kind, current_page, total_pages,
    scroll_offset_px, updated_at, completed, series_id, series_title, series_url";

// SQLite reads, retention and search must identify legacy chapters exactly as the shelf does.
pub(crate) fn register_work_id(conn: &rusqlite::Connection) -> Result<(), CoreError> {
    use rusqlite::functions::FunctionFlags;
    conn.create_scalar_function(
        "raven_work_id",
        3,
        FunctionFlags::SQLITE_UTF8
            | FunctionFlags::SQLITE_DETERMINISTIC
            | FunctionFlags::SQLITE_DIRECTONLY,
        |ctx| {
            let series = ctx.get::<Option<String>>(0)?;
            let media = ctx.get::<String>(1)?;
            let kind = ctx.get::<String>(2)?;
            Ok(raven_library::work_id(series.as_deref(), &media, &kind).to_owned())
        },
    )
    .map_err(database)
}

impl ReadingProgressRow {
    pub(crate) fn work_id(&self) -> &str {
        raven_library::work_id(self.series_id.as_deref(), &self.media_id, &self.kind)
    }
}

impl RavenDb {
    pub fn reader_visible(&self, site: &str, work: &str, chapter: &str) -> Result<bool, CoreError> {
        let conn = self.lock_conn()?;
        Ok(self.allows_work(&conn, site, work)?
            && (chapter == work || self.allows_work(&conn, site, chapter)?))
    }

    /// Check the entire directory in one privacy snapshot before exposing its labels.
    pub fn reader_chapters_visible(
        &self,
        site: &str,
        work: &str,
        mut chapters: impl Iterator<Item = String>,
    ) -> Result<bool, CoreError> {
        let conn = self.lock_conn()?;
        let visibility = Visibility::load(&conn, self.lock_privacy()?.clone())?;
        Ok(visibility.allows(site, work) && chapters.all(|id| visibility.allows(site, &id)))
    }

    /// Without an explicit chapter, resume the newest visible chapter in this work.
    pub fn reading_position(
        &self,
        site: &str,
        work: &str,
        kind: &str,
        chapter: Option<&str>,
    ) -> Result<Option<ReadingProgressRow>, CoreError> {
        let conn = self.lock_conn()?;
        if !self.allows_work(&conn, site, work)? {
            return Ok(None);
        }
        let mut stmt = conn
            .prepare_cached(&format!(
                "SELECT {COLUMNS} FROM reading_progress
             WHERE site_id=?1 AND raven_work_id(series_id,media_id,kind)=?2 AND kind=?3 COLLATE NOCASE
             AND (?4 IS NULL OR media_id=?4) ORDER BY updated_at DESC"
            ))
            .map_err(database)?;
        let rows = stmt
            .query_map(
                params![site, work, kind, chapter],
                read_reading_progress_row,
            )
            .map_err(database)?;
        let mut latest: Option<ReadingProgressRow> = None;
        for row in rows {
            let row = row.map_err(database)?;
            if latest
                .as_ref()
                .is_some_and(|old| old.updated_at > row.updated_at)
            {
                break;
            }
            if self.allows_work(&conn, site, &row.media_id)?
                && latest.as_ref().is_none_or(|old| {
                    raven_library::newer(
                        row.updated_at,
                        &row.media_id,
                        old.updated_at,
                        &old.media_id,
                    )
                })
            {
                latest = Some(row);
            }
        }
        Ok(latest)
    }

    /// Only the reading position changes. Keep imported links, covers and series metadata
    /// without copying temporary page URLs or local file paths into history.
    pub fn save_reader_position(&self, mut row: ReadingProgressRow) -> Result<bool, CoreError> {
        {
            let mut conn = self.lock_conn()?;
            let site = &row.site_id;
            let work = row.work_id().to_owned();
            if self.should_block_write(site, false)?
                || !self.allows_work(&conn, site, &work)?
                || (work != row.media_id && !self.allows_work(&conn, site, &row.media_id)?)
            {
                return Ok(false);
            }
            let existing = conn
                .query_row(
                    &format!(
                        "SELECT {COLUMNS} FROM reading_progress WHERE site_id=?1 AND media_id=?2"
                    ),
                    params![site, row.media_id],
                    read_reading_progress_row,
                )
                .optional()
                .map_err(database)?;
            if let Some(old) = existing {
                if old.work_id() != work || !old.kind.eq_ignore_ascii_case(&row.kind) {
                    return Err(CoreError::Database("章节标识与已有阅读记录冲突".into()));
                }
                if !old.url.is_empty() {
                    row.url = old.url;
                }
                row.cover_url = old.cover_url;
                row.series_url = old
                    .series_url
                    .filter(|url| !url.is_empty())
                    .or(row.series_url);
            }
            let last: Option<i64>=conn.query_row(
                "SELECT MAX(updated_at) FROM reading_progress WHERE site_id=?1 AND raven_work_id(series_id,media_id,kind)=?2",
                params![site,work],|r| r.get(0)).map_err(database)?;
            if let Some(last) = last {
                row.updated_at = row.updated_at.max(last.saturating_add(1));
            }
            write_reading_progress(&mut conn, &resolve_reading_progress(row))?;
        }
        self.emit_invalidation(vec![DbTable::ReadingProgress, DbTable::LibrarySearchFts]);
        Ok(true)
    }

    pub fn list_reading_progress(
        &self,
        site_id: Option<&str>,
        limit: usize,
    ) -> Result<Vec<ReadingProgressRow>, CoreError> {
        let conn = self.lock_conn()?;
        let visibility = Visibility::load(&conn, self.lock_privacy()?.clone())?;
        let mut stmt = conn
            .prepare_cached(&format!(
                "SELECT {COLUMNS} FROM reading_progress WHERE (?1 IS NULL OR site_id=?1)
             ORDER BY updated_at DESC,media_id"
            ))
            .map_err(database)?;
        let rows = stmt
            .query_map([site_id], read_reading_progress_row)
            .map_err(database)?;
        rows.filter(|r| {
            r.as_ref().map_or(true, |r| {
                visibility.allows(&r.site_id, &r.media_id)
                    && visibility.allows(&r.site_id, r.work_id())
            })
        })
        .take(limit)
        .collect::<rusqlite::Result<_>>()
        .map_err(database)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ShelfItemRow;

    #[test]
    fn hidden_series_filters_chapters_before_limit_and_blocks_stale_writers(
    ) -> Result<(), CoreError> {
        let db = RavenDb::open(":memory:")?;
        let mut row = ReadingProgressRow {
            site_id: "site".into(),
            media_id: "chapter".into(),
            url: String::new(),
            title: "RavenChapter".into(),
            cover_url: String::new(),
            kind: "SERIAL_COMIC".into(),
            current_page: 2,
            total_pages: 3,
            scroll_offset_px: 0,
            updated_at: 10,
            completed: false,
            series_id: Some("parent".into()),
            series_title: Some("RavenSeries".into()),
            series_url: None,
        };
        let mut other = row.clone();
        other.media_id = "another".into();
        other.series_id = Some("visible".into());
        other.updated_at = 1;
        other.title = "Other".into();
        assert!(db.save_reader_position(other)?);
        assert!(db.save_reader_position(row.clone())?);
        row.series_id = Some("unrelated".into());
        assert!(db.save_reader_position(row.clone()).is_err());
        row.series_id = Some("parent".into());
        let shelf = db.create_library_shelf("Private")?;
        db.upsert_shelf_item(&ShelfItemRow {
            shelf_id: shelf.id.clone(),
            site_id: "site".into(),
            media_id: "parent".into(),
            title: "Work".into(),
            url: String::new(),
            kind: row.kind.clone(),
            cover_url: String::new(),
            position: 0,
            added_at: 1,
            completed: false,
            duration_seconds: None,
            page_count: None,
            completion_changed_at: None,
        })?;
        assert_eq!(db.search_library("RavenChapter", 10)?.len(), 1);
        db.set_shelf_hidden(&shelf.id, true)?;
        assert!(!db.save_reader_position(row.clone())?);
        assert!(db
            .reading_position("site", "parent", &row.kind, None)?
            .is_none());
        assert!(db.search_library("RavenChapter", 10)?.is_empty());
        assert_eq!(
            db.list_reading_progress(Some("site"), 1)?[0].media_id,
            "another"
        );
        assert_eq!(db.list_reading_progress(None, 1)?[0].media_id, "another");
        db.set_shelf_hidden(&shelf.id, false)?;
        assert_eq!(
            db.reading_position("site", "parent", &row.kind, None)?,
            Some(row)
        );
        Ok(())
    }
}
