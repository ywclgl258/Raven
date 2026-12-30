//! Shared library reads use one transaction and one visibility policy, including search and opens.
mod smart;
mod subscriptions;

use crate::{
    now_epoch_ms, repositories, DbTable, DownloadItemRow, FavoriteRow, LibrarySearchHit,
    PrivateLibraryAccess, RavenDb, WATCH_LATER_ID,
};
use raven_model::CoreError;
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::{HashMap, HashSet};

pub use smart::SmartShelf;
pub use subscriptions::{FollowedSearch, InboxItem, Source, Subscription};

pub(crate) fn database(e: rusqlite::Error) -> CoreError {
    CoreError::Database(format!("Library collection: {e}"))
}

fn unavailable() -> CoreError {
    CoreError::Database("书架或作品不存在、已隐藏或不可修改".into())
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ItemKey {
    pub site: String,
    pub kind: String,
    pub target: String,
}

impl From<&FavoriteRow> for ItemKey {
    fn from(row: &FavoriteRow) -> Self {
        Self {
            site: row.site_id.clone(),
            kind: row.kind.clone(),
            target: row.target_id.clone(),
        }
    }
}

pub struct Shelf {
    pub id: String,
    pub name: String,
    pub created_at: i64,
    pub protected: bool,
    pub hidden: bool,
    pub items: Vec<ItemKey>,
}

pub struct LibrarySnapshot {
    pub favorites: Vec<FavoriteRow>,
    pub downloads: Vec<DownloadItemRow>,
    pub shelves: Vec<Shelf>,
    pub smart: Vec<SmartShelf>,
    pub subscriptions: Vec<Subscription>,
    pub hidden_ids: Vec<String>,
}

pub(crate) struct Visibility {
    pub(crate) privacy: PrivateLibraryAccess,
    hidden: HashMap<String, HashSet<String>>,
}

impl Visibility {
    pub(crate) fn load(
        conn: &Connection,
        mut privacy: PrivateLibraryAccess,
    ) -> Result<Self, CoreError> {
        let mut hidden = HashMap::<String, HashSet<String>>::new();
        if !privacy.is_restoring() {
            let mut stmt = conn
                .prepare("SELECT id FROM shelves WHERE is_hidden=1")
                .map_err(database)?;
            let ids = stmt
                .query_map([], |row| row.get::<_, String>(0))
                .map_err(database)?;
            for id in ids {
                privacy.add_hidden_shelf(&id.map_err(database)?);
            }
            if !privacy.hidden_shelves().is_empty() {
                let mut entries = conn
                    .prepare("SELECT site_id,media_id FROM shelf_items WHERE shelf_id=?1")
                    .map_err(database)?;
                for id in privacy.hidden_shelves() {
                    let mut rows = entries.query([id]).map_err(database)?;
                    while let Some(row) = rows.next().map_err(database)? {
                        hidden
                            .entry(row.get(0).map_err(database)?)
                            .or_default()
                            .insert(row.get(1).map_err(database)?);
                    }
                }
            }
        }
        Ok(Self { privacy, hidden })
    }

    pub(crate) fn allows(&self, site: &str, target: &str) -> bool {
        self.privacy.allows_site(site)
            && !self
                .hidden
                .get(site)
                .is_some_and(|set| set.contains(target))
    }

    pub(crate) fn allows_hit(
        &self,
        conn: &Connection,
        hit: &LibrarySearchHit,
    ) -> Result<bool, CoreError> {
        if !self.allows(&hit.site_id, &hit.media_id) {
            return Ok(false);
        }
        match hit.source.as_str() {
            "reading_progress" if !self.hidden.is_empty() => conn
                .query_row(
                    "SELECT raven_work_id(series_id,media_id,kind) FROM reading_progress
                     WHERE site_id=?1 AND media_id=?2",
                    params![hit.site_id, hit.media_id],
                    |row| row.get::<_, String>(0),
                )
                .optional()
                .map(|id| id.is_some_and(|id| self.allows(&hit.site_id, &id)))
                .map_err(database),
            "shelves" => Ok(self.privacy.allows_shelf(&hit.target_id)),
            "smart_shelves" => conn
                .query_row(
                    "SELECT site_id_filter,filter_json FROM smart_shelves WHERE id=?1",
                    [&hit.target_id],
                    |row| {
                        Ok(smart::visible(
                            &self.privacy,
                            row.get::<_, Option<String>>(0)?.as_deref(),
                            &row.get::<_, String>(1)?,
                        ))
                    },
                )
                .optional()
                .map(|ok| ok.unwrap_or(false))
                .map_err(database),
            _ => Ok(true),
        }
    }
}

fn shelves(conn: &Connection, visibility: &Visibility) -> Result<Vec<Shelf>, CoreError> {
    let mut stmt = conn
        .prepare(
            "SELECT id,name,created_at,is_system FROM shelves
        ORDER BY is_system DESC,is_pinned DESC,modified_at DESC,id",
        )
        .map_err(database)?;
    let mut shelves = stmt
        .query_map([], |row| {
            let id: String = row.get(0)?;
            Ok(Shelf {
                hidden: !visibility.privacy.allows_shelf(&id),
                protected: id == WATCH_LATER_ID || row.get(3)?,
                id,
                name: row.get(1)?,
                created_at: row.get(2)?,
                items: Vec::new(),
            })
        })
        .map_err(database)?
        .collect::<rusqlite::Result<Vec<_>>>()
        .map_err(database)?;
    let positions: HashMap<_, _> = shelves
        .iter()
        .enumerate()
        .filter(|(_, s)| !s.hidden)
        .map(|(idx, s)| (s.id.clone(), idx))
        .collect();
    let mut items=conn.prepare("SELECT shelf_id,site_id,kind,media_id FROM shelf_items ORDER BY shelf_id,position,added_at,site_id,media_id").map_err(database)?;
    let mut rows = items.query([]).map_err(database)?;
    while let Some(row) = rows.next().map_err(database)? {
        let Some(&idx) = positions.get(&row.get::<_, String>(0).map_err(database)?) else {
            continue;
        };
        let item = ItemKey {
            site: row.get(1).map_err(database)?,
            kind: row.get(2).map_err(database)?,
            target: row.get(3).map_err(database)?,
        };
        if visibility.allows(&item.site, &item.target) {
            shelves[idx].items.push(item);
        }
    }
    Ok(shelves)
}

impl RavenDb {
    // Individual page/command checks use the site-media index instead of loading all hidden items.
    pub(crate) fn allows_work(
        &self,
        conn: &Connection,
        site: &str,
        target: &str,
    ) -> Result<bool, CoreError> {
        let privacy = self.lock_privacy()?;
        if privacy.is_restoring() {
            return Ok(true);
        }
        if !privacy.allows_site(site) {
            return Ok(false);
        }
        let mut stmt = conn
            .prepare_cached(
                "SELECT s.id,s.is_hidden FROM shelf_items i JOIN shelves s ON s.id=i.shelf_id
             WHERE i.site_id=?1 AND i.media_id=?2",
            )
            .map_err(database)?;
        let mut rows = stmt.query(params![site, target]).map_err(database)?;
        while let Some(row) = rows.next().map_err(database)? {
            if row.get::<_, bool>(1).map_err(database)?
                || !privacy.allows_shelf(&row.get::<_, String>(0).map_err(database)?)
            {
                return Ok(false);
            }
        }
        Ok(true)
    }

    pub fn library_snapshot(&self) -> Result<LibrarySnapshot, CoreError> {
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction().map_err(database)?;
        let visibility = Visibility::load(&tx, self.lock_privacy()?.clone())?;
        let favorites = repositories::visible_favorites(&tx, &visibility, None, None)?;
        let downloads = repositories::visible_downloads(&tx, &visibility, None)?;
        let shelves = shelves(&tx, &visibility)?;
        let smart = smart::list(&tx, &visibility, &favorites, &downloads, None)?;
        let subscriptions = subscriptions::list(&tx, &visibility)?;
        let mut hidden_ids: Vec<_> = visibility
            .privacy
            .hidden_shelves()
            .iter()
            .cloned()
            .collect();
        hidden_ids.sort();
        tx.commit().map_err(database)?;
        Ok(LibrarySnapshot {
            favorites,
            downloads,
            shelves,
            smart,
            subscriptions,
            hidden_ids,
        })
    }

    pub fn create_library_shelf(&self, name: &str) -> Result<Shelf, CoreError> {
        let name = name.trim();
        if name.is_empty() {
            return Err(unavailable());
        }
        let conn = self.lock_conn()?;
        let id: String = conn
            .query_row("SELECT 'shelf-' || lower(hex(randomblob(16)))", [], |r| {
                r.get(0)
            })
            .map_err(database)?;
        let created_at = now_epoch_ms();
        conn.execute(
            "INSERT INTO shelves(id,name,note,is_pinned,is_system,created_at,modified_at)
            VALUES(?1,?2,'',0,0,?3,?3)",
            params![id, name, created_at],
        )
        .map_err(database)?;
        self.emit_invalidation(vec![DbTable::Shelves, DbTable::LibrarySearchFts]);
        Ok(Shelf {
            id,
            name: name.into(),
            created_at,
            protected: false,
            hidden: false,
            items: vec![],
        })
    }

    pub fn set_shelf_favorite(&self, id: &str, key: ItemKey, add: bool) -> Result<(), CoreError> {
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction().map_err(database)?;
        let visibility = Visibility::load(&tx, self.lock_privacy()?.clone())?;
        if !visibility.privacy.allows_shelf(id)
            || !visibility.allows(&key.site, &key.target)
            || !tx
                .query_row(
                    "SELECT EXISTS(SELECT 1 FROM shelves WHERE id=?1)",
                    [id],
                    |r| r.get::<_, bool>(0),
                )
                .map_err(database)?
        {
            return Err(unavailable());
        }
        let now = now_epoch_ms();
        let changed = if add {
            // The v20 shelf key omits kind. Never replace another kind with the same site and ID.
            let existing: Option<String> = tx
                .query_row(
                    "SELECT kind FROM shelf_items WHERE shelf_id=?1 AND site_id=?2 AND media_id=?3",
                    params![id, key.site, key.target],
                    |r| r.get(0),
                )
                .optional()
                .map_err(database)?;
            if let Some(kind) = existing {
                if kind == key.kind {
                    return Ok(());
                }
                return Err(CoreError::Database(
                    "书架中已有同站同编号的其他类型作品".into(),
                ));
            }
            let inserted=tx.execute("INSERT INTO shelf_items(shelf_id,site_id,kind,media_id,title,url,cover_url,position,added_at,completed)
                SELECT ?1,site_id,kind,target_id,title,url,cover_url,
                  (SELECT coalesce(max(position)+1,0) FROM shelf_items WHERE shelf_id=?1),?5,0 FROM favorites
                WHERE site_id=?2 AND kind=?3 AND target_id=?4",params![id,key.site,key.kind,key.target,now]).map_err(database)?;
            if inserted == 0 {
                return Err(unavailable());
            }
            inserted
        } else {
            tx.execute("DELETE FROM shelf_items WHERE shelf_id=?1 AND site_id=?2 AND kind=?3 AND media_id=?4",
                params![id,key.site,key.kind,key.target]).map_err(database)?
        };
        if changed > 0 {
            tx.execute(
                "UPDATE shelves SET modified_at=?2 WHERE id=?1",
                params![id, now],
            )
            .map_err(database)?;
            tx.commit().map_err(database)?;
            self.emit_invalidation(vec![
                DbTable::Shelves,
                DbTable::ShelfItems,
                DbTable::LibrarySearchFts,
            ]);
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests;
