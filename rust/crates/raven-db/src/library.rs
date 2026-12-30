//! The library edits only the queue fields it owns. Worker metadata survives UI updates.
use crate::collections::Visibility;
use raven_model::CoreError;
use rusqlite::{params, OptionalExtension};

use crate::{now_epoch_ms, DbTable, RavenDb};

pub struct LibraryDownload {
    pub id: String,
    pub site_id: String,
    pub media_id: String,
    pub title: String,
    pub kind: String,
    pub status: String,
    pub progress: f64,
    pub pinned_keep: bool,
    pub storage_location: String,
    pub size_bytes: i64,
    pub local_path: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct LibraryWork {
    pub site_id: String,
    pub media_id: String,
    pub kind: String,
    pub title: String,
    pub url: String,
    pub local_path: Option<String>,
}

fn database(error: rusqlite::Error) -> CoreError {
    CoreError::Database(format!("Library records: {error}"))
}

/// Linked documents are device-local. Neither portable favorites nor FTS carry provider URIs.
pub(crate) fn unlink_book(
    conn: &rusqlite::Connection,
    target: &str,
) -> Result<Option<String>, CoreError> {
    let location = conn.query_row(
        "SELECT location FROM raven_v2_local_books b WHERE media_id=?1 AND owns_read=1
         AND NOT EXISTS (SELECT 1 FROM download_items WHERE local_path=b.location OR instr(local_path,b.location||'/')=1)
         AND NOT EXISTS (SELECT 1 FROM favorites WHERE url=b.location OR instr(url,b.location||'/')=1)",
        [target],|r|r.get(0),
    ).optional().map_err(database)?;
    conn.execute(
        "DELETE FROM raven_v2_local_books WHERE media_id=?1",
        [target],
    )
    .map_err(database)?;
    Ok(location)
}

impl RavenDb {
    pub fn save_library_download(&self, row: &LibraryDownload) -> Result<(), CoreError> {
        let conn = self.lock_conn()?;
        if !self.allows_work(&conn, &row.site_id, &row.media_id)? {
            return Err(CoreError::Database("下载记录不可用".into()));
        }
        let changed = conn.execute(
            "INSERT INTO download_items
             (id, site_id, media_id, title, kind, status, progress_fraction, pinned_keep,
              storage_location, downloaded_bytes, local_path, created_at, updated_at,
              url, cover_url, group_name, completed_units, total_units, selected_pages, priority)
             VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?12,'','','',0,0,'[]',0)
             ON CONFLICT(id) DO UPDATE SET title=excluded.title, status=excluded.status,
              progress_fraction=excluded.progress_fraction, pinned_keep=excluded.pinned_keep,
              storage_location=excluded.storage_location, downloaded_bytes=excluded.downloaded_bytes,
              local_path=excluded.local_path, updated_at=excluded.updated_at
             WHERE site_id=excluded.site_id AND media_id=excluded.media_id AND upper(kind)=excluded.kind",
            params![row.id,row.site_id,row.media_id,row.title,row.kind,row.status,row.progress,
                row.pinned_keep,row.storage_location,row.size_bytes,row.local_path,now_epoch_ms()],
        ).map_err(database)?;
        if changed == 0 {
            return Err(CoreError::Database("下载任务与作品标识不匹配".into()));
        }
        drop(conn);
        self.emit_invalidation(vec![DbTable::DownloadItems, DbTable::LibrarySearchFts]);
        Ok(())
    }

    pub fn edit_library_download(
        &self,
        id: &str,
        status: Option<&str>,
        progress: Option<f64>,
        pinned: Option<bool>,
    ) -> Result<(), CoreError> {
        let conn = self.lock_conn()?;
        let item: Option<(String, String)> = conn
            .query_row(
                "SELECT site_id,media_id FROM download_items WHERE id=?1",
                [id],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()
            .map_err(database)?;
        if let Some((site, media)) = item {
            if self.allows_work(&conn, &site, &media)? {
                conn.execute(
                    "UPDATE download_items SET status=coalesce(?2,status),
                     progress_fraction=coalesce(?3,progress_fraction), pinned_keep=coalesce(?4,pinned_keep),
                     updated_at=?5 WHERE id=?1",
                    params![id,status,progress,pinned,now_epoch_ms()],
                ).map_err(database)?;
                drop(conn);
                self.emit_invalidation(vec![DbTable::DownloadItems]);
                return Ok(());
            }
        }
        Err(CoreError::Database("下载记录不可用".into()))
    }

    /// Removes queue records only. Do not infer file ownership from local_path.
    pub fn cleanup_completed_downloads(&self) -> Result<usize, CoreError> {
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction().map_err(database)?;
        let visibility = Visibility::load(&tx, self.lock_privacy()?.clone())?;
        let ids = {
            let mut stmt = tx
                .prepare(
                    "SELECT id,site_id,media_id FROM download_items
                 WHERE upper(status)='COMPLETED' AND pinned_keep=0",
                )
                .map_err(database)?;
            let mut rows = stmt.query([]).map_err(database)?;
            let mut ids = Vec::<String>::new();
            while let Some(row) = rows.next().map_err(database)? {
                if visibility.allows(
                    &row.get::<_, String>(1).map_err(database)?,
                    &row.get::<_, String>(2).map_err(database)?,
                ) {
                    ids.push(row.get(0).map_err(database)?);
                }
            }
            ids
        };
        let removed = ids.len();
        if removed > 0 {
            let mut delete = tx
                .prepare("DELETE FROM download_items WHERE id=?1")
                .map_err(database)?;
            for id in ids {
                delete.execute([id]).map_err(database)?;
            }
        }
        tx.commit().map_err(database)?;
        if removed > 0 {
            self.emit_invalidation(vec![DbTable::DownloadItems, DbTable::LibrarySearchFts]);
        }
        Ok(removed)
    }

    pub fn link_local_book(
        &self,
        target: &str,
        title: &str,
        location: &str,
        owns_read: bool,
    ) -> Result<crate::FavoriteRow, CoreError> {
        let mut row = crate::FavoriteRow {
            site_id: "local".into(),
            kind: "COMIC".into(),
            target_id: target.into(),
            title: title.into(),
            url: format!("ravenlocal://{target}"),
            cover_url: String::new(),
            added_at: now_epoch_ms(),
            extra: "{}".into(),
        };
        {
            let mut conn = self.lock_conn()?;
            let tx = conn.transaction().map_err(database)?;
            if !self.allows_work(&tx, "local", target)? {
                return Err(CoreError::Database("本地收藏不可用".into()));
            }
            // A repeat selection restores access to the same book. Keep custom metadata and shelves.
            let existing = tx.query_row(
                "SELECT site_id,kind,target_id,title,url,cover_url,added_at,extra FROM favorites
                 WHERE site_id='local' AND kind='COMIC' AND target_id=?1",
                [target],
                crate::repositories::read_favorite,
            ).optional().map_err(database)?;
            if let Some(old) = existing {
                if old.url != row.url {
                    return Err(CoreError::Database("本地收藏标识冲突".into()));
                }
                row = old;
            } else {
                crate::repositories::write_favorite(&tx, &row)?;
            }
            let changed = tx.execute(
                "INSERT INTO raven_v2_local_books(media_id,location,owns_read) VALUES (?1,?2,?3)
                 ON CONFLICT(media_id) DO UPDATE SET owns_read=MAX(owns_read,excluded.owns_read)
                 WHERE location=excluded.location",
                params![target,location,owns_read],
            ).map_err(database)?;
            if changed == 0 {
                return Err(CoreError::Database("本地文件标识冲突".into()));
            }
            tx.commit().map_err(database)?;
        }
        self.emit_invalidation(vec![DbTable::Favorites, DbTable::LibrarySearchFts]);
        Ok(row)
    }

    pub fn favorite_work(
        &self,
        site: &str,
        kind: &str,
        target: &str,
    ) -> Result<Option<LibraryWork>, CoreError> {
        let conn = self.lock_conn()?;
        if !self.allows_work(&conn, site, target)? {
            return Ok(None);
        }
        // A serial's chapter IDs stay distinct from its series ID. Never match on title.
        conn.query_row(
            "SELECT f.site_id, f.target_id, f.kind, f.title, f.url,
               COALESCE((SELECT location FROM raven_v2_local_books b
                  WHERE f.site_id='local' AND f.kind='COMIC' AND f.url='ravenlocal://'||f.target_id AND b.media_id=f.target_id),
                 (SELECT d.local_path FROM download_items d
                WHERE d.site_id=f.site_id AND d.media_id=f.target_id
                  AND upper(d.status)='COMPLETED' AND trim(d.local_path)<>''
                  AND (upper(d.kind)=upper(f.kind) OR (upper(f.kind)='SERIAL_COMIC' AND upper(d.kind)='COMIC'))
                ORDER BY d.updated_at DESC, d.id ASC LIMIT 1))
             FROM favorites f WHERE f.site_id=?1 AND f.kind=?2 AND f.target_id=?3",
            params![site,kind,target],read_work,
        ).optional().map_err(database)
    }

    /// Choose the most recent visible work. The shortcut carries no private identifiers.
    pub fn latest_history_work(
        &self,
        reading_only: bool,
    ) -> Result<Option<(LibraryWork, Option<String>)>, CoreError> {
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction().map_err(database)?;
        let visibility = Visibility::load(&tx, self.lock_privacy()?.clone())?;
        let mut stmt = tx.prepare(
            "SELECT site_id,media_id AS item,media_id AS work,title,url,NULL AS kind,quality,updated_at
             FROM watch_progress WHERE NOT ?1
             UNION ALL
             SELECT site_id,media_id,raven_work_id(series_id,media_id,kind),
                    coalesce(nullif(series_title,''),title),coalesce(nullif(series_url,''),url),
                    upper(kind),NULL,updated_at
             FROM reading_progress
             ORDER BY 8 DESC,1,2,6"
        ).map_err(database)?;
        let mut rows = stmt.query([reading_only]).map_err(database)?;
        while let Some(row) = rows.next().map_err(database)? {
            let site_id: String = row.get(0).map_err(database)?;
            let item: String = row.get(1).map_err(database)?;
            let media_id: String = row.get(2).map_err(database)?;
            if media_id.trim().is_empty()
                || !visibility.allows(&site_id, &media_id)
                || !visibility.allows(&site_id, &item)
            {
                continue;
            }
            let quality: Option<String> = row.get(6).map_err(database)?;
            let kind = row
                .get::<_, Option<String>>(5)
                .map_err(database)?
                .unwrap_or_else(|| {
                    (if raven_library::is_audio_track(quality.as_deref()) {
                        "AUDIO"
                    } else {
                        "VIDEO"
                    })
                    .into()
                });
            let download = tx
                .query_row(
                    "SELECT id FROM download_items WHERE site_id=?1 AND media_id=?2
                 AND (upper(kind)=?3 OR (?3='SERIAL_COMIC' AND upper(kind)='COMIC'))
                 AND upper(status)='COMPLETED' AND trim(local_path)<>''
                 ORDER BY updated_at DESC,id LIMIT 1",
                    params![site_id, media_id, kind],
                    |r| r.get(0),
                )
                .optional()
                .map_err(database)?;
            let work = LibraryWork {
                site_id,
                media_id,
                kind,
                title: row.get(3).map_err(database)?,
                url: row.get(4).map_err(database)?,
                local_path: None,
            };
            return Ok(Some((work, download)));
        }
        Ok(None)
    }

    /// Only an explicit series:chapter identity can group independent downloads.
    /// The URL and local path are deliberately absent from the returned directory.
    pub fn downloaded_chapters(
        &self,
        site: &str,
        series: &str,
    ) -> Result<Vec<(String, String, String)>, CoreError> {
        let conn = self.lock_conn()?;
        let visibility = Visibility::load(&conn, self.lock_privacy()?.clone())?;
        if series.trim().is_empty() || series.contains(':') || visibility.privacy.is_restoring()
            || !visibility.allows(site, series)
        {
            return Ok(Vec::new());
        }
        let prefix = format!("{series}:");
        let mut stmt = conn.prepare_cached(
            "SELECT id, media_id, title FROM download_items
             WHERE site_id=?1 AND upper(kind) IN ('SERIAL_COMIC','COMIC')
               AND upper(status)='COMPLETED' AND trim(local_path)<>''
               AND substr(media_id, 1, length(?2))=?2
             ORDER BY created_at, id",
        ).map_err(database)?;
        let mut entries = Vec::new();
        let mut seen = std::collections::HashSet::new();
        let mut rows = stmt.query(params![site, prefix]).map_err(database)?;
        while let Some(row) = rows.next().map_err(database)? {
            let media: String = row.get(1).map_err(database)?;
            let Some(leaf) = media.strip_prefix(&prefix) else { continue };
            if leaf.trim().is_empty() || leaf.contains(':') || !visibility.allows(site, leaf)
                || !visibility.allows(site, &media) || !seen.insert(media.clone())
            {
                continue;
            }
            let title: String = row.get(2).map_err(database)?;
            let title = if title.trim().is_empty() { leaf.to_string() } else { title };
            entries.push((row.get(0).map_err(database)?, media, title));
        }
        Ok(entries)
    }

    pub fn offline_work_id(
        &self,
        site: &str,
        media: &str,
        kind: Option<&str>,
    ) -> Result<Option<String>, CoreError> {
        let conn = self.lock_conn()?;
        if !self.allows_work(&conn, site, media)? {
            return Ok(None);
        }
        conn.query_row(
            "SELECT id FROM download_items
             WHERE site_id=?1 AND media_id=?2 AND upper(status)='COMPLETED' AND trim(local_path)<>''
               AND ((?3 IS NULL AND upper(kind) IN ('PHOTO','COMIC','SERIAL_COMIC'))
                    OR upper(kind)=?3)
             ORDER BY updated_at DESC,id LIMIT 1",
            params![site, media, kind], |row| row.get(0),
        ).optional().map_err(database)
    }

    pub fn completed_work(&self, id: &str) -> Result<Option<LibraryWork>, CoreError> {
        let conn = self.lock_conn()?;
        let work = conn
            .query_row(
                "SELECT site_id, media_id, kind, title, url, local_path
             FROM download_items WHERE id=?1 AND upper(status)='COMPLETED'",
                [id],
                read_work,
            )
            .optional()
            .map_err(database)?;
        match work {
            Some(w) if self.allows_work(&conn, &w.site_id, &w.media_id)? => Ok(Some(w)),
            _ => Ok(None),
        }
    }
}

fn read_work(row: &rusqlite::Row<'_>) -> rusqlite::Result<LibraryWork> {
    Ok(LibraryWork {
        site_id: row.get(0)?,
        media_id: row.get(1)?,
        kind: row.get(2)?,
        title: row.get(3)?,
        url: row.get(4)?,
        local_path: row.get(5)?,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn document_links_keep_metadata_respect_hiding_and_do_not_revoke_shared_sources(
    ) -> Result<(), CoreError> {
        let db = RavenDb::open(":memory:")?;
        let uri = "content://books/tree/42";
        let mut linked = db.link_local_book("42", "Title", uri, true)?;
        linked.title = "Edited".into();
        linked.extra = "kept".into();
        db.upsert_favorite(&linked)?;
        assert_eq!(db.link_local_book("42", "Title", uri, false)?, linked);
        db.set_site_hidden("local", true)?;
        assert!(db.favorite_work("local", "COMIC", "42")?.is_none());
        assert!(db.link_local_book("42", "Title", uri, false).is_err());
        assert_eq!(
            db.delete_favorite_and_link("local", "COMIC", "42")?,
            (0, None)
        );
        db.set_site_hidden("local", false)?;
        assert_eq!(
            db.delete_favorite_and_link("local", "COMIC", "42")?,
            (1, Some(uri.into()))
        );
        db.link_local_book("42", "Title", uri, true)?;
        db.save_library_download(&LibraryDownload {
            id: "job".into(),
            site_id: "local".into(),
            media_id: "other".into(),
            title: "File".into(),
            kind: "COMIC".into(),
            status: "COMPLETED".into(),
            progress: 1.0,
            pinned_keep: true,
            storage_location: "SHARED".into(),
            size_bytes: 1,
            local_path: Some(format!("{uri}/document/photo")),
        })?;
        assert_eq!(
            db.delete_favorite_and_link("local", "COMIC", "42")?,
            (1, None)
        );
        Ok(())
    }

    #[test]
    fn queue_updates_preserve_worker_fields_and_index_visibility(
    ) -> Result<(), Box<dyn std::error::Error>> {
        let db = RavenDb::open(":memory:")?;
        let mut row = LibraryDownload {
            id: "job".into(),
            site_id: "cospie".into(),
            media_id: "42".into(),
            title: "oldtitle".into(),
            kind: "VIDEO".into(),
            status: "DOWNLOADING".into(),
            progress: 0.5,
            pinned_keep: false,
            storage_location: "PRIVATE".into(),
            size_bytes: 101,
            local_path: None,
        };
        db.save_library_download(&row)?;
        db.lock_conn()?.execute(
            "UPDATE download_items SET quality='HD', priority=7, completed_units=3,
             selected_pages='[2,3,4]', url='source' WHERE id='job'",
            [],
        )?;
        row.title = "newtitle".into();
        db.save_library_download(&row)?;
        assert!(db.search_library("oldtitle", 10)?.is_empty());
        assert_eq!(db.search_library("newtitle", 10)?.len(), 1);
        db.edit_library_download("job", Some("COMPLETED"), Some(1.), None)?;
        db.edit_library_download("job", None, None, Some(true))?;
        assert_eq!(db.cleanup_completed_downloads()?, 0);
        let preserved: bool = db.lock_conn()?.query_row(
            "SELECT quality='HD' AND priority=7 AND completed_units=3 AND selected_pages='[2,3,4]'
              AND url='source' AND status='COMPLETED' AND progress_fraction=1 AND pinned_keep=1
              FROM download_items WHERE id='job'",
            [],
            |r| r.get(0),
        )?;
        assert!(preserved);
        db.edit_library_download("job", None, None, Some(false))?;
        db.set_site_hidden(&row.site_id, true)?;
        let mut changes = db.subscribe();
        assert!(db.search_library("newtitle", 10)?.is_empty());
        assert!(db.completed_work("job")?.is_none());
        assert!(db
            .edit_library_download("job", None, None, Some(true))
            .is_err());
        assert!(db.save_library_download(&row).is_err());
        assert_eq!(db.cleanup_completed_downloads()?, 0);
        assert!(matches!(
            changes.try_recv(),
            Err(tokio::sync::broadcast::error::TryRecvError::Empty)
        ));
        db.set_site_hidden(&row.site_id, false)?;
        assert!(db.completed_work("job")?.is_some());
        assert_eq!(db.cleanup_completed_downloads()?, 1);
        assert!(db.search_library("newtitle", 10)?.is_empty());
        Ok(())
    }
}
