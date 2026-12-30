use crate::{CoreFfiError, FfiFavoriteRecord, FfiLibraryDownload, RavenCoreEngine};
use raven_db::collections::{ItemKey, Shelf, Source, Subscription};
use std::collections::HashMap;

#[derive(uniffi::Record)]
pub struct FfiShelfItemKey {
    pub site_id: String,
    pub kind: String,
    pub target_id: String,
}

impl From<ItemKey> for FfiShelfItemKey {
    fn from(key: ItemKey) -> Self {
        Self {
            site_id: key.site,
            kind: key.kind,
            target_id: key.target,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiLibraryShelf {
    pub id: String,
    pub name: String,
    pub created_at_ms: i64,
    pub is_system: bool,
    pub hidden: bool,
    pub items: Vec<FfiShelfItemKey>,
}

impl From<Shelf> for FfiLibraryShelf {
    fn from(s: Shelf) -> Self {
        Self {
            id: s.id,
            name: s.name,
            created_at_ms: s.created_at,
            is_system: s.protected,
            hidden: s.hidden,
            items: s.items.into_iter().map(Into::into).collect(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiSmartRecord {
    pub key: FfiShelfItemKey,
    pub title: String,
}

#[derive(uniffi::Record)]
pub struct FfiSmartShelf {
    pub id: String,
    pub name: String,
    pub site_id: Option<String>,
    pub kind: Option<String>,
    pub title_keyword: String,
    pub rule: String,
    pub matches: Vec<FfiShelfItemKey>,
    pub total_matches: i32,
    pub records: Vec<FfiSmartRecord>,
    pub download_keys: HashMap<String, FfiShelfItemKey>,
}

#[derive(uniffi::Record)]
pub struct FfiLibrarySubscription {
    pub id: String,
    pub site_id: String,
    pub title: String,
    pub unread_count: i32,
    pub last_updated_ms: i64,
    pub source_kind: String,
}

#[derive(uniffi::Record)]
pub struct FfiLibraryStats {
    pub favorite_count: i32,
    pub shelf_count: i32,
    pub smart_shelf_count: i32,
    pub download_total_count: i32,
    pub download_completed_count: i32,
    pub download_pinned_count: i32,
    pub download_total_bytes: i64,
    pub unread_subscription_count: i32,
    pub favorites_by_kind: HashMap<String, i32>,
    pub favorites_by_site: HashMap<String, i32>,
}

#[derive(uniffi::Record)]
pub struct FfiLibrarySnapshot {
    pub favorites: Vec<FfiFavoriteRecord>,
    pub downloads: Vec<FfiLibraryDownload>,
    pub shelves: Vec<FfiLibraryShelf>,
    pub smart_shelves: Vec<FfiSmartShelf>,
    pub subscriptions: Vec<FfiLibrarySubscription>,
    pub hidden_shelf_ids: Vec<String>,
    pub stats: FfiLibraryStats,
}

#[uniffi::export]
impl RavenCoreEngine {
    pub fn library_snapshot(&self) -> Result<FfiLibrarySnapshot, CoreFfiError> {
        let snapshot = self.db.library_snapshot()?;
        let mut by_kind = HashMap::new();
        let mut by_site = HashMap::new();
        for f in &snapshot.favorites {
            *by_kind.entry(f.kind.clone()).or_insert(0) += 1;
            *by_site.entry(f.site_id.clone()).or_insert(0) += 1;
        }
        let stats = FfiLibraryStats {
            favorite_count: snapshot.favorites.len() as i32,
            shelf_count: snapshot.shelves.iter().filter(|s| !s.hidden).count() as i32,
            smart_shelf_count: snapshot.smart.len() as i32,
            download_total_count: snapshot.downloads.len() as i32,
            download_completed_count: snapshot
                .downloads
                .iter()
                .filter(|d| d.status.eq_ignore_ascii_case("COMPLETED"))
                .count() as i32,
            download_pinned_count: snapshot.downloads.iter().filter(|d| d.pinned_keep).count()
                as i32,
            download_total_bytes: snapshot
                .downloads
                .iter()
                .fold(0i64, |sum, d| sum.saturating_add(d.downloaded_bytes.max(0))),
            unread_subscription_count: snapshot
                .subscriptions
                .iter()
                .fold(0i32, |sum, s| sum.saturating_add(s.unread)),
            favorites_by_kind: by_kind,
            favorites_by_site: by_site,
        };
        Ok(FfiLibrarySnapshot {
            favorites: snapshot.favorites.into_iter().map(Into::into).collect(),
            downloads: snapshot.downloads.into_iter().map(Into::into).collect(),
            shelves: snapshot.shelves.into_iter().map(Into::into).collect(),
            smart_shelves: snapshot
                .smart
                .into_iter()
                .map(|s| FfiSmartShelf {
                    id: s.id,
                    name: s.name,
                    site_id: s.site,
                    kind: s.kind,
                    title_keyword: s.keyword,
                    rule: s.rule,
                    matches: s.matches.into_iter().map(Into::into).collect(),
                    total_matches: s.total as i32,
                    records: s
                        .records
                        .into_iter()
                        .map(|row| FfiSmartRecord {
                            key: FfiShelfItemKey {
                                site_id: row.site_id,
                                kind: row.kind,
                                target_id: row.media_id,
                            },
                            title: row.title,
                        })
                        .collect(),
                    download_keys: s
                        .download_keys
                        .into_iter()
                        .map(|(id, key)| (id, key.into()))
                        .collect(),
                })
                .collect(),
            subscriptions: snapshot
                .subscriptions
                .into_iter()
                .map(|s| FfiLibrarySubscription {
                    id: s.source.id,
                    site_id: s.source.site,
                    title: s.title,
                    unread_count: s.unread,
                    last_updated_ms: s.updated,
                    source_kind: s.source.kind,
                })
                .collect(),
            hidden_shelf_ids: snapshot.hidden_ids,
            stats,
        })
    }

    pub fn create_library_shelf(&self, name: String) -> Result<FfiLibraryShelf, CoreFfiError> {
        Ok(self.db.create_library_shelf(&name)?.into())
    }
    pub fn delete_library_shelf(&self, id: String) -> Result<bool, CoreFfiError> {
        Ok(self.db.delete_library_shelf(&id)?)
    }
    pub fn set_shelf_favorite(
        &self,
        id: String,
        item: FfiShelfItemKey,
        add: bool,
    ) -> Result<(), CoreFfiError> {
        self.db.set_shelf_favorite(
            &id,
            ItemKey {
                site: item.site_id,
                kind: item.kind,
                target: item.target_id,
            },
            add,
        )?;
        Ok(())
    }
    pub fn save_smart_shelf(
        &self,
        id: String,
        name: String,
        site_id: Option<String>,
        kind: Option<String>,
        keyword: String,
    ) -> Result<(), CoreFfiError> {
        self.db
            .save_smart_shelf(&id, &name, site_id.as_deref(), kind.as_deref(), &keyword)?;
        Ok(())
    }
    pub fn delete_smart_shelf(&self, id: String) -> Result<(), CoreFfiError> {
        self.db.delete_smart_shelf(&id)?;
        Ok(())
    }
    pub fn save_subscription_total(
        &self,
        item: FfiLibrarySubscription,
    ) -> Result<(), CoreFfiError> {
        self.db.save_subscription_total(Subscription {
            source: Source {
                site: item.site_id,
                kind: item.source_kind,
                id: item.id,
            },
            title: item.title,
            unread: item.unread_count,
            updated: item.last_updated_ms,
        })?;
        Ok(())
    }
    pub fn mark_subscription_read(
        &self,
        site_id: String,
        source_kind: String,
        id: String,
    ) -> Result<(), CoreFfiError> {
        self.db.mark_subscriptions_read(Some(Source {
            site: site_id,
            kind: source_kind,
            id,
        }))?;
        Ok(())
    }
    pub fn mark_all_subscriptions_read(&self) -> Result<(), CoreFfiError> {
        self.db.mark_subscriptions_read(None)?;
        Ok(())
    }
}
