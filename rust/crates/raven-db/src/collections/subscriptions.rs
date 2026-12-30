use super::{database, unavailable, Visibility};
use crate::{DbTable, RavenDb};
use raven_model::CoreError;
use rusqlite::{params, Connection};
use std::collections::{BTreeMap, HashMap};

mod inbox;
pub use inbox::{InboxItem, FollowedSearch};

#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord)]
pub struct Source {
    pub site: String,
    pub kind: String,
    pub id: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Subscription {
    pub source: Source,
    pub title: String,
    pub unread: i32,
    pub updated: i64,
}

// Summary-only imports have no item JSON. Keep them separate from the real inbox and follow rows.
const SOURCES: &str =
    "SELECT site_id,'SUMMARY',id,title,unread_count,updated_at FROM raven_v2_subscription_totals
    UNION ALL SELECT site_id,'TAG_SUBSCRIPTION',site_id||':'||scope||':'||slug,label,0,
        coalesce(last_checked_at,created_at) FROM tag_subscriptions
    UNION ALL SELECT site_id,'SERIES_FOLLOW',site_id||':'||series_id,title,0,
        coalesce(last_checked_at,created_at) FROM series_follows";

fn saved_searches(
    conn: &Connection,
    visibility: &Visibility,
) -> Result<HashMap<String, Option<Subscription>>, CoreError> {
    let mut stmt = conn
        .prepare("SELECT id,name,site_ids,coalesce(last_checked_at,created_at) FROM saved_searches")
        .map_err(database)?;
    let mut rows = stmt.query([]).map_err(database)?;
    let mut sources = HashMap::new();
    while let Some(row) = rows.next().map_err(database)? {
        let id: String = row.get(0).map_err(database)?;
        let sites =
            serde_json::from_str::<Vec<String>>(&row.get::<_, String>(2).map_err(database)?);
        let source = match sites {
            Ok(sites)
                if sites.iter().all(|s| {
                    visibility
                        .privacy
                        .allows_site(&s.trim().to_ascii_lowercase())
                }) =>
            {
                let site = if sites.len() == 1 {
                    sites[0].clone()
                } else {
                    String::new()
                };
                Some(Subscription {
                    source: Source {
                        site,
                        kind: "SAVED_SEARCH".into(),
                        id: id.clone(),
                    },
                    title: row.get(1).map_err(database)?,
                    unread: 0,
                    updated: row.get(3).map_err(database)?,
                })
            }
            _ => None,
        };
        sources.insert(id, source);
    }
    Ok(sources)
}

fn visit_inbox(
    conn: &Connection,
    visibility: &Visibility,
    searches: &HashMap<String, Option<Subscription>>,
    unread_only: bool,
    mut accept: impl FnMut(Source, &rusqlite::Row<'_>) -> rusqlite::Result<()>,
) -> Result<(), CoreError> {
    let mut stmt = conn
        .prepare(
            "SELECT id,source_kind,source_id,source_label,site_id,media_id,discovered_at,is_read,item_json
         FROM update_inbox WHERE ?1=0 OR is_read=0 ORDER BY discovered_at DESC,id",
        )
        .map_err(database)?;
    let mut rows = stmt.query([unread_only]).map_err(database)?;
    while let Some(row) = rows.next().map_err(database)? {
        let site: String = row.get(4).map_err(database)?;
        if !visibility.allows(&site, &row.get::<_, String>(5).map_err(database)?) {
            continue;
        }
        let kind: String = row.get(1).map_err(database)?;
        let id: String = row.get(2).map_err(database)?;
        let owner = match kind.as_str() {
            "TAG_SUBSCRIPTION" | "SERIES_FOLLOW" => {
                id.split_once(':').map(|(s, _)| s).unwrap_or(&site)
            }
            "SAVED_SEARCH" => match searches.get(&id) {
                Some(Some(search)) => &search.source.site,
                Some(None) => continue,
                None => &site,
            },
            _ => continue,
        };
        if !visibility.privacy.allows_site(owner) {
            continue;
        }
        accept(
            Source {
                site: owner.to_owned(),
                kind,
                id,
            },
            row,
        )
        .map_err(database)?;
    }
    Ok(())
}

pub(super) fn list(conn: &Connection, v: &Visibility) -> Result<Vec<Subscription>, CoreError> {
    let mut sources = BTreeMap::new();
    let mut stmt = conn.prepare(SOURCES).map_err(database)?;
    let mut rows = stmt.query([]).map_err(database)?;
    while let Some(row) = rows.next().map_err(database)? {
        let site: String = row.get(0).map_err(database)?;
        if !v.privacy.allows_site(&site) {
            continue;
        }
        let source = Source {
            site,
            kind: row.get(1).map_err(database)?,
            id: row.get(2).map_err(database)?,
        };
        sources.insert(
            source.clone(),
            Subscription {
                source,
                title: row.get(3).map_err(database)?,
                unread: row.get(4).map_err(database)?,
                updated: row.get(5).map_err(database)?,
            },
        );
    }
    let searches = saved_searches(conn, v)?;
    for search in searches.values().flatten() {
        sources.insert(search.source.clone(), search.clone());
    }
    visit_inbox(conn, v, &searches, false, |source, row| {
        let sub = match sources.entry(source) {
            std::collections::btree_map::Entry::Occupied(entry) => entry.into_mut(),
            std::collections::btree_map::Entry::Vacant(entry) => {
                let source = entry.key().clone();
                entry.insert(Subscription {
                    source,
                    title: row.get(3)?,
                    unread: 0,
                    updated: 0,
                })
            }
        };
        sub.updated = sub.updated.max(row.get(6)?);
        if !row.get::<_, bool>(7)? {
            sub.unread = sub.unread.saturating_add(1);
        }
        Ok(())
    })?;
    let mut rows: Vec<_> = sources.into_values().collect();
    rows.sort_by_key(|s| std::cmp::Reverse(s.updated));
    Ok(rows)
}

impl RavenDb {
    pub fn save_subscription_total(&self, sub: Subscription) -> Result<(), CoreError> {
        let source = sub.source;
        if source.kind != "SUMMARY"
            || source.site.trim().is_empty()
            || source.id.trim().is_empty()
            || sub.title.trim().is_empty()
            || sub.unread < 0
            || sub.updated < 0
        {
            return Err(CoreError::Database("无效的订阅摘要".into()));
        }
        let conn = self.lock_conn()?;
        if !self.lock_privacy()?.allows_site(&source.site) {
            return Err(unavailable());
        }
        let changed = conn
            .execute(
                "INSERT INTO raven_v2_subscription_totals(site_id,id,title,unread_count,updated_at)
             VALUES(?1,?2,?3,?4,?5) ON CONFLICT(site_id,id) DO UPDATE SET
             title=excluded.title,unread_count=excluded.unread_count,updated_at=excluded.updated_at
             WHERE excluded.updated_at>raven_v2_subscription_totals.updated_at",
                params![source.site, source.id, sub.title, sub.unread, sub.updated],
            )
            .map_err(database)?;
        if changed > 0 {
            self.emit_invalidation(vec![DbTable::SubscriptionTotals]);
        }
        Ok(())
    }

    pub fn mark_subscriptions_read(&self, source: Option<Source>) -> Result<(), CoreError> {
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction().map_err(database)?;
        let visibility = Visibility::load(&tx, self.lock_privacy()?.clone())?;
        let mut tables = Vec::new();
        if source.as_ref().is_none_or(|s| s.kind == "SUMMARY") {
            let mut stmt = tx
                .prepare("SELECT site_id,id FROM raven_v2_subscription_totals WHERE unread_count>0")
                .map_err(database)?;
            let totals = stmt
                .query_map([], |row| {
                    Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?))
                })
                .map_err(database)?
                .collect::<rusqlite::Result<Vec<_>>>()
                .map_err(database)?;
            let mut reset = tx.prepare("UPDATE raven_v2_subscription_totals SET unread_count=0 WHERE site_id=?1 AND id=?2").map_err(database)?;
            for (site, id) in totals {
                if visibility.privacy.allows_site(&site)
                    && source.as_ref().is_none_or(|s| s.site == site && s.id == id)
                {
                    reset.execute(params![site, id]).map_err(database)?;
                    if tables.is_empty() {
                        tables.push(DbTable::SubscriptionTotals);
                    }
                }
            }
        }
        if source.as_ref().is_none_or(|s| s.kind != "SUMMARY") {
            let mut ids = Vec::<String>::new();
            visit_inbox(
                &tx,
                &visibility,
                &saved_searches(&tx, &visibility)?,
                true,
                |key, row| {
                    if source.as_ref().is_none_or(|s| *s == key) {
                        ids.push(row.get(0)?);
                    }
                    Ok(())
                },
            )?;
            if !ids.is_empty() {
                let mut read = tx
                    .prepare("UPDATE update_inbox SET is_read=1 WHERE id=?1")
                    .map_err(database)?;
                for id in ids {
                    read.execute([id]).map_err(database)?;
                }
                tables.push(DbTable::UpdateInbox);
            }
        }
        tx.commit().map_err(database)?;
        self.emit_invalidation(tables);
        Ok(())
    }
}
