//! A saved search is scoped to one opted-in site. A normal search never creates a subscription.
use super::{database, saved_searches, unavailable, visit_inbox, DbTable, RavenDb, Visibility};
use crate::{now_epoch_ms, UpdateInboxRow};
use raven_model::CoreError;
use rusqlite::{params, Connection, OptionalExtension};
use sha2::{Digest, Sha256};

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FollowedSearch {
    pub id: String,
    pub site: String,
    pub query: String,
}

#[derive(serde::Serialize, serde::Deserialize)]
pub struct InboxItem {
    pub id: String,
    pub title: String,
    pub kind: String,
    pub url: String,
}

const SCOPE: &str = "RAVEN_SITE_V2";

const BACKGROUND_SEARCH: &str = "android.subscriptions.background";

fn background_enabled(conn: &Connection) -> Result<bool, CoreError> {
    conn.query_row(
        "SELECT EXISTS(SELECT 1 FROM raven_v2_kv WHERE key=?1 AND value='true')",
        [BACKGROUND_SEARCH],
        |row| row.get(0),
    )
    .map_err(database)
}

fn digest(values: &[&str]) -> String {
    let mut hash = Sha256::new();
    for value in values {
        hash.update((value.len() as u64).to_le_bytes());
        hash.update(value.as_bytes());
    }
    format!("{:x}", hash.finalize())
}

// A restored row with a blank query must never turn a subscription into a site's default feed.
fn valid_source(site: &str, query: &str) -> bool {
    !site.trim().is_empty()
        && !query.trim().is_empty()
        && query.chars().count() <= 128
        && !query.chars().any(char::is_control)
}

fn followed(conn: &Connection, visibility: &Visibility) -> Result<Vec<FollowedSearch>, CoreError> {
    let mut stmt = conn.prepare(
        "SELECT id,site_ids,query FROM saved_searches WHERE scope=?1 ORDER BY created_at DESC,id"
    ).map_err(database)?;
    let mut rows = stmt.query([SCOPE]).map_err(database)?;
    let mut requests = Vec::new();
    while let Some(row) = rows.next().map_err(database)? {
        let encoded: String = row.get(1).map_err(database)?;
        let Ok([site]) = serde_json::from_str::<[String; 1]>(&encoded) else {
            continue;
        };
        if !visibility.privacy.allows_site(&site) {
            continue;
        }
        let query: String = row.get(2).map_err(database)?;
        let id: String = row.get(0).map_err(database)?;
        if valid_source(&site, &query) && id == digest(&[SCOPE, &site, &query]) {
            requests.push(FollowedSearch { id, site, query });
        }
    }
    Ok(requests)
}

fn visible_rows(
    conn: &Connection,
    visibility: &Visibility,
    only: Option<&str>,
) -> Result<Vec<UpdateInboxRow>, CoreError> {
    let mut result = Vec::new();
    visit_inbox(
        conn,
        visibility,
        &saved_searches(conn, visibility)?,
        false,
        |_, row| {
            let id: String = row.get(0)?;
            if only.is_none_or(|target| id == target) {
                result.push(UpdateInboxRow {
                    id,
                    source_kind: row.get(1)?,
                    source_id: row.get(2)?,
                    source_label: row.get(3)?,
                    site_id: row.get(4)?,
                    media_id: row.get(5)?,
                    discovered_at: row.get(6)?,
                    is_read: row.get(7)?,
                    item_json: row.get(8)?,
                });
            }
            Ok(())
        },
    )?;
    Ok(result)
}

impl RavenDb {
    pub fn background_search_enabled(&self) -> Result<bool, CoreError> {
        Ok(self.kv_get(BACKGROUND_SEARCH)?.as_deref() == Some("true"))
    }

    pub fn set_background_search(&self, enabled: bool) -> Result<(), CoreError> {
        self.kv_put(BACKGROUND_SEARCH, if enabled { "true" } else { "false" })
    }

    /// A background refresh only needs source IDs, sites and the number of unread visible works.
    pub fn background_searches(&self) -> Result<(Vec<FollowedSearch>, u32), CoreError> {
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction().map_err(database)?;
        if !background_enabled(&tx)? {
            return Ok((Vec::new(), 0));
        }
        let visibility = Visibility::load(&tx, self.lock_privacy()?.clone())?;
        if visibility.privacy.is_restoring() {
            return Ok((Vec::new(), 0));
        }
        let mut sources = Vec::new();
        for source in followed(&tx, &visibility)? {
            if !self.is_incognito(&source.site)? {
                sources.push(source);
            }
        }
        let eligible: std::collections::HashSet<_> = sources
            .iter()
            .map(|s| (s.id.as_str(), s.site.as_str()))
            .collect();
        let mut unread = 0u32;
        let mut stmt = tx.prepare(
            "SELECT source_id,site_id,media_id FROM update_inbox WHERE source_kind='SAVED_SEARCH' AND is_read=0"
        ).map_err(database)?;
        let mut rows = stmt.query([]).map_err(database)?;
        while let Some(row) = rows.next().map_err(database)? {
            let source: String = row.get(0).map_err(database)?;
            let site: String = row.get(1).map_err(database)?;
            if eligible.contains(&(source.as_str(), site.as_str()))
                && visibility.allows(&site, &row.get::<_, String>(2).map_err(database)?)
            {
                unread = unread.saturating_add(1);
            }
        }
        Ok((sources, unread))
    }

    pub fn followed_search(&self, id: &str, background: bool) -> Result<FollowedSearch, CoreError> {
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction().map_err(database)?;
        let visibility = Visibility::load(&tx, self.lock_privacy()?.clone())?;
        if visibility.privacy.is_restoring() || (background && !background_enabled(&tx)?) {
            return Err(unavailable());
        }
        followed(&tx, &visibility)?
            .into_iter()
            .find(|s| s.id == id)
            .ok_or_else(unavailable)
    }

    pub fn search_inbox(&self) -> Result<(Vec<FollowedSearch>, Vec<UpdateInboxRow>), CoreError> {
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction().map_err(database)?;
        let visibility = Visibility::load(&tx, self.lock_privacy()?.clone())?;
        if visibility.privacy.is_restoring() {
            return Err(unavailable());
        }
        Ok((
            followed(&tx, &visibility)?,
            visible_rows(&tx, &visibility, None)?,
        ))
    }

    pub fn inbox_item(
        &self,
        id: &str,
        expected: Option<&UpdateInboxRow>,
    ) -> Result<UpdateInboxRow, CoreError> {
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction().map_err(database)?;
        let visibility = Visibility::load(&tx, self.lock_privacy()?.clone())?;
        if visibility.privacy.is_restoring() {
            return Err(unavailable());
        }
        let item = visible_rows(&tx, &visibility, Some(id))?
            .pop()
            .ok_or_else(unavailable)?;
        if expected.is_some_and(|old| *old != item) {
            return Err(unavailable());
        }
        if expected.is_some() && !item.is_read && !self.is_incognito(&item.site_id)? {
            tx.execute("UPDATE update_inbox SET is_read=1 WHERE id=?1", [id])
                .map_err(database)?;
            tx.commit().map_err(database)?;
            self.emit_invalidation(vec![DbTable::UpdateInbox]);
        }
        Ok(item)
    }

    pub fn remember_search_page(
        &self,
        site: &str,
        query: &str,
        items: &[InboxItem],
        refresh: Option<&str>,
        background: bool,
    ) -> Result<u32, CoreError> {
        if !valid_source(site, query) {
            return Err(unavailable());
        }
        let source = digest(&[SCOPE, site, query]);
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction().map_err(database)?;
        let visibility = Visibility::load(&tx, self.lock_privacy()?.clone())?;
        if visibility.privacy.is_restoring()
            || (background && !background_enabled(&tx)?)
            || !visibility.privacy.allows_site(site)
            || self.is_incognito(site)?
        {
            return Err(unavailable());
        }
        let now = now_epoch_ms();
        let encoded = serde_json::to_string(&[site]).map_err(|_| unavailable())?;
        let exists: Option<String> = tx.query_row(
            "SELECT id FROM saved_searches WHERE id=?1 AND scope=?2 AND site_ids=?3 AND query=?4",
            params![source,SCOPE,encoded,query], |r| r.get(0)
        ).optional().map_err(database)?;
        if refresh.is_none() && !items.iter().any(|item| visibility.allows(site, &item.id)) {
            return Err(unavailable());
        }
        if let Some(id) = refresh {
            if exists.as_deref() != Some(id) {
                return Err(unavailable());
            }
        } else if exists.is_some() {
            return Ok(0);
        } else {
            tx.execute(
                "INSERT INTO saved_searches
                 (id,name,query,scope,site_ids,sort,language,filters,created_at,last_checked_at,baseline_site_ids)
                 VALUES (?1,?2,?2,?3,?4,'latest','zh','{}',?5,?5,?4)",
                params![source,query,SCOPE,encoded,now]
            ).map_err(database)?;
        }
        let mut added = 0;
        for card in items {
            if !visibility.allows(site, &card.id) {
                continue;
            }
            let id = digest(&[&source, site, &card.id]);
            let json = serde_json::to_string(card).map_err(|_| unavailable())?;
            added += tx.execute(
                "INSERT INTO update_inbox
                 (id,source_kind,source_id,source_label,site_id,media_id,item_json,discovered_at,is_read)
                 VALUES (?1,'SAVED_SEARCH',?2,?3,?4,?5,?6,?7,?8) ON CONFLICT(id) DO NOTHING",
                params![id,source,query,site,card.id,json,now,refresh.is_none()]
            ).map_err(database)? as u32;
        }
        tx.execute(
            "UPDATE saved_searches SET last_checked_at=?2 WHERE id=?1",
            params![source, now],
        )
        .map_err(database)?;
        tx.commit().map_err(database)?;
        self.emit_invalidation(vec![DbTable::SavedSearches, DbTable::UpdateInbox]);
        Ok(added)
    }

    pub fn forget_search(&self, id: &str) -> Result<(), CoreError> {
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction().map_err(database)?;
        let visibility = Visibility::load(&tx, self.lock_privacy()?.clone())?;
        if visibility.privacy.is_restoring()
            || !followed(&tx, &visibility)?.iter().any(|s| s.id == id)
        {
            return Err(unavailable());
        }
        tx.execute(
            "DELETE FROM saved_searches WHERE scope=?1 AND id=?2",
            params![SCOPE, id],
        )
        .map_err(database)?;
        tx.execute(
            "DELETE FROM update_inbox WHERE source_kind='SAVED_SEARCH' AND source_id=?1",
            [id],
        )
        .map_err(database)?;
        tx.commit().map_err(database)?;
        self.emit_invalidation(vec![DbTable::SavedSearches, DbTable::UpdateInbox]);
        Ok(())
    }
}
