mod catalog;
use self::catalog::{legacy_catalog, Candidate};
use super::{database, unavailable, ItemKey, Visibility};
use crate::{library::LibraryWork, repositories};
use crate::{now_epoch_ms, DbTable, DownloadItemRow, FavoriteRow, PrivateLibraryAccess, RavenDb};
use raven_library::{Matches, Rule, SMART_SHELF_LIMIT};
use raven_model::CoreError;
use rusqlite::{params, Connection, OptionalExtension};
use serde::Deserialize;
use serde_json::{Map, Value};
use std::collections::{HashMap, HashSet};

pub struct SmartShelf {
    pub id: String,
    pub name: String,
    pub site: Option<String>,
    pub kind: Option<String>,
    pub keyword: String,
    pub rule: String,
    pub matches: Vec<ItemKey>,
    pub total: usize,
    /// Only non-favorite, non-file rows need their own titles in the view.
    pub records: Vec<LibraryWork>,
    /// Maps each selected completed download ID to the exact matched key.
    pub download_keys: HashMap<String, ItemKey>,
}

#[derive(Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct Filter {
    v2_favorites: bool,
    title_keyword: String,
    site_ids: Vec<String>,
    media_kinds: Vec<String>,
    include_tags: Vec<String>,
    exclude_tags: Vec<String>,
    offline_only: bool,
    completed_state: String,
    updated_within_days: i32,
}

fn parse(raw: &str) -> Option<Filter> {
    if raw.trim().is_empty() {
        Some(Filter::default())
    } else {
        let mut filter: Filter = serde_json::from_str(raw).ok()?;
        for values in [
            &mut filter.site_ids,
            &mut filter.media_kinds,
            &mut filter.include_tags,
            &mut filter.exclude_tags,
        ] {
            values.retain_mut(|s| {
                *s = s.trim().to_string();
                !s.is_empty()
            });
        }
        filter
            .site_ids
            .iter_mut()
            .for_each(|s| s.make_ascii_lowercase());
        filter.completed_state = match filter.completed_state.trim().to_ascii_uppercase().as_str() {
            s @ ("ANY" | "UNFINISHED" | "COMPLETED") => s.to_owned(),
            _ => String::new(),
        };
        Some(filter)
    }
}

pub(super) fn visible(privacy: &PrivateLibraryAccess, site: Option<&str>, raw: &str) -> bool {
    let Some(filter) = parse(raw) else {
        return false;
    };
    filter_visible(privacy, site, &filter)
}

fn filter_visible(privacy: &PrivateLibraryAccess, site: Option<&str>, filter: &Filter) -> bool {
    if privacy.is_restoring() || privacy.hidden_sites().is_empty() {
        return true;
    }
    let allowed = |s: &str| {
        !privacy
            .hidden_sites()
            .iter()
            .any(|h| h.eq_ignore_ascii_case(s.trim()))
    };
    site.is_none_or(allowed) && filter.site_ids.iter().all(|s| allowed(s))
}

fn clean(value: Option<&str>) -> Option<&str> {
    value.map(str::trim).filter(|v| !v.is_empty())
}

impl RavenDb {
    pub fn save_smart_shelf(
        &self,
        id: &str,
        name: &str,
        site: Option<&str>,
        kind: Option<&str>,
        keyword: &str,
    ) -> Result<(), CoreError> {
        let site = clean(site);
        let kind = clean(kind);
        let name = name.trim();
        if name.is_empty() {
            return Err(unavailable());
        }
        let conn = self.lock_conn()?;
        let id = if id.is_empty() {
            conn.query_row("SELECT 'smart-' || lower(hex(randomblob(16)))", [], |r| {
                r.get::<_, String>(0)
            })
            .map_err(database)?
        } else {
            id.to_owned()
        };
        let privacy = self.lock_privacy()?;
        let current: Option<(Option<String>, String)> = conn
            .query_row(
                "SELECT site_id_filter,filter_json FROM smart_shelves WHERE id=?1",
                [&id],
                |row| Ok((row.get(0)?, row.get(1)?)),
            )
            .optional()
            .map_err(database)?;
        let mut fields = if let Some((old_site, json)) = current {
            if !visible(&privacy, old_site.as_deref(), &json)
                || !parse(&json).is_some_and(|f| f.v2_favorites)
            {
                return Err(unavailable());
            }
            serde_json::from_str::<Map<String, Value>>(&json).map_err(|_| unavailable())?
        } else {
            Map::new()
        };
        fields.insert("v2Favorites".into(), true.into());
        fields.insert("titleKeyword".into(), keyword.trim().into());
        let json = Value::Object(fields).to_string();
        if !visible(&privacy, site, &json) {
            return Err(unavailable());
        }
        conn.execute("INSERT INTO smart_shelves(id,name,rule,media_kind_filter,site_id_filter,is_pinned,created_at,filter_json)
            VALUES(?1,?2,'RECENT',?3,?4,0,?5,?6) ON CONFLICT(id) DO UPDATE SET
            name=excluded.name,media_kind_filter=excluded.media_kind_filter,site_id_filter=excluded.site_id_filter,filter_json=excluded.filter_json",
            params![id,name,kind,site,now_epoch_ms(),json]).map_err(database)?;
        self.emit_invalidation(vec![DbTable::SmartShelves, DbTable::LibrarySearchFts]);
        Ok(())
    }

    pub fn delete_smart_shelf(&self, id: &str) -> Result<(), CoreError> {
        let conn = self.lock_conn()?;
        let privacy = self.lock_privacy()?;
        let allowed = conn
            .query_row(
                "SELECT site_id_filter,filter_json FROM smart_shelves WHERE id=?1",
                [id],
                |row| {
                    Ok(visible(
                        &privacy,
                        row.get::<_, Option<String>>(0)?.as_deref(),
                        &row.get::<_, String>(1)?,
                    ))
                },
            )
            .optional()
            .map_err(database)?
            .unwrap_or(false);
        if !allowed {
            return Err(unavailable());
        }
        conn.execute("DELETE FROM smart_shelves WHERE id=?1", [id])
            .map_err(database)?;
        self.emit_invalidation(vec![DbTable::SmartShelves, DbTable::LibrarySearchFts]);
        Ok(())
    }
}

#[derive(Default)]
struct Tags {
    keys: HashSet<String>,
    invalid: bool,
}

fn tag(s: &str) -> String {
    s.trim().to_lowercase().replace(' ', "_")
}

impl Tags {
    fn read_tags(&mut self, raw: &str) {
        let Ok(values) = serde_json::from_str::<Vec<Value>>(raw) else {
            // Do not match exclusion rules when the tag cache cannot establish absence.
            self.invalid = true;
            return;
        };
        for value in values {
            for raw in [
                value.as_str(),
                value["slug"].as_str(),
                value["label"].as_str(),
            ]
            .into_iter()
            .flatten()
            {
                let key = tag(raw);
                if let Some((_, name)) = key.split_once(':') {
                    self.keys.insert(name.into());
                } else if let Some(ns) = value["namespace"].as_str().filter(|s| !s.is_empty()) {
                    self.keys.insert(format!("{}:{key}", tag(ns)));
                }
                self.keys.insert(key);
            }
        }
    }
}

impl SmartShelf {
    fn matches_scope(&self, site: &str, kind: &str) -> bool {
        self.site
            .as_ref()
            .is_none_or(|s| s.eq_ignore_ascii_case(site))
            && self
                .kind
                .as_ref()
                .is_none_or(|k| k.eq_ignore_ascii_case(kind))
    }
}

impl Filter {
    fn has_filters(&self) -> bool {
        !(self.site_ids.is_empty()
            && self.media_kinds.is_empty()
            && self.include_tags.is_empty()
            && self.exclude_tags.is_empty()
            && !self.offline_only
            && self.completed_state.is_empty()
            && self.updated_within_days <= 0)
    }

    fn select(&self, shelf: &mut SmartShelf, catalog: &[Candidate<'_>], now: i64) {
        let advanced = self.has_filters();
        let policy = Rule {
            name: if advanced { "" } else { &shelf.rule },
            now,
            offline_only: self.offline_only,
            completion: &self.completed_state,
            days: self.updated_within_days.max(0),
        };
        let include: Vec<_> = self.include_tags.iter().map(|t| tag(t)).collect();
        let exclude: Vec<_> = self.exclude_tags.iter().map(|t| tag(t)).collect();
        let mut hits = Matches::default();
        for (index, item) in catalog.iter().enumerate() {
            let in_scope = if advanced {
                (self.site_ids.is_empty() || self.site_ids.contains(&item.site))
                    && (self.media_kinds.is_empty()
                        || self
                            .media_kinds
                            .iter()
                            .any(|k| k.eq_ignore_ascii_case(&item.kind)))
            } else {
                shelf.matches_scope(&item.site, &item.kind)
            };
            if in_scope
                && policy.accepts(&item.activity, || {
                    (!item.tags.invalid || (include.is_empty() && exclude.is_empty()))
                        && include.iter().all(|key| item.tags.keys.contains(key))
                        && !exclude.iter().any(|key| item.tags.keys.contains(key))
                }) == Some(true)
            {
                hits.add(index, policy.rank(&item.activity));
            }
        }
        let (total, order) = hits.finish(SMART_SHELF_LIMIT);
        shelf.total = total;
        for index in order {
            let item = &catalog[index];
            let mut key = ItemKey {
                site: item.site.clone(),
                target: item.media.clone(),
                kind: item.kind.clone(),
            };
            if let Some(row) = item.completed_download {
                key.kind = row.kind.to_ascii_uppercase();
                shelf.download_keys.insert(row.id.clone(), key.clone());
            } else if let Some(kind) = item
                .favorite_kind
                .filter(|k| k.eq_ignore_ascii_case(&item.kind))
            {
                key.kind = kind.into();
            } else {
                shelf.records.push(LibraryWork {
                    site_id: key.site.clone(),
                    media_id: key.target.clone(),
                    kind: key.kind.clone(),
                    title: if item.title.trim().is_empty() {
                        key.target.clone()
                    } else {
                        item.title.clone()
                    },
                    url: item.url.clone(),
                    local_path: None,
                });
            }
            shelf.matches.push(key);
        }
    }
}

pub(super) fn list(
    conn: &Connection,
    v: &Visibility,
    favorites: &[FavoriteRow],
    downloads: &[DownloadItemRow],
    only: Option<&str>,
) -> Result<Vec<SmartShelf>, CoreError> {
    let mut stmt = conn
        .prepare(
            "SELECT id,name,site_id_filter,media_kind_filter,rule,filter_json FROM smart_shelves WHERE (?1 IS NULL OR id=?1)
         ORDER BY is_pinned DESC,created_at DESC,id",
        )
        .map_err(database)?;
    let mut rows = stmt.query([only]).map_err(database)?;
    let mut shelves = Vec::new();
    let mut catalog = None;
    let now = now_epoch_ms();
    while let Some(row) = rows.next().map_err(database)? {
        let site: Option<String> = row.get(2).map_err(database)?;
        let json: String = row.get(5).map_err(database)?;
        let Some(filter) = parse(&json) else { continue };
        if !filter_visible(&v.privacy, site.as_deref(), &filter) {
            continue;
        }
        let mut rule = SmartShelf {
            id: row.get(0).map_err(database)?,
            name: row.get(1).map_err(database)?,
            site,
            kind: row.get(3).map_err(database)?,
            keyword: filter.title_keyword.clone(),
            rule: if filter.v2_favorites {
                "FAVORITES".into()
            } else if filter.has_filters() {
                "FILTER".into()
            } else {
                row.get(4).map_err(database)?
            },
            matches: vec![],
            total: 0,
            records: vec![],
            download_keys: HashMap::new(),
        };
        if filter.v2_favorites {
            let keyword = rule.keyword.to_lowercase();
            rule.matches = favorites
                .iter()
                .filter(|f| rule.matches_scope(&f.site_id, &f.kind))
                .filter(|f| keyword.is_empty() || f.title.to_lowercase().contains(&keyword))
                .map(ItemKey::from)
                .collect();
            rule.total = rule.matches.len();
        } else {
            let candidates = match &catalog {
                Some(items) => items,
                None => catalog.insert(legacy_catalog(conn, v, favorites, downloads)?),
            };
            filter.select(&mut rule, candidates, now);
        }
        shelves.push(rule);
    }
    Ok(shelves)
}

impl RavenDb {
    /// Re-evaluate the selected rule against current visibility and progress. An expired
    /// row must not resolve to another source, including a newly completed local file.
    pub fn smart_record(
        &self,
        shelf: &str,
        key: &ItemKey,
    ) -> Result<Option<LibraryWork>, CoreError> {
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction().map_err(database)?;
        let visibility = Visibility::load(&tx, self.lock_privacy()?.clone())?;
        if !visibility.allows(&key.site, &key.target) {
            return Ok(None);
        }
        let favorites = repositories::visible_favorites(&tx, &visibility, None, None)?;
        let downloads = repositories::visible_downloads(&tx, &visibility, None)?;
        let record = list(&tx, &visibility, &favorites, &downloads, Some(shelf))?
            .into_iter()
            .flat_map(|s| s.records)
            .find(|row| {
                row.site_id == key.site && row.kind == key.kind && row.media_id == key.target
            });
        tx.commit().map_err(database)?;
        Ok(record)
    }
}
