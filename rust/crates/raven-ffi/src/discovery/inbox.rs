use super::{
    invalid, CoreFfiError, FfiBrowseRequest, FfiMediaCard, FfiOpenedWork, InboxItem,
    RavenCoreEngine,
};
use crate::library::{secure_work_page, work_link};

#[derive(uniffi::Record)]
pub struct FfiFollowedSearch {
    pub id: String,
    pub site_id: String,
    pub query: String,
}

#[derive(uniffi::Record)]
pub struct FfiBackgroundSource {
    pub id: String,
    pub site_id: String,
}

#[derive(uniffi::Record)]
pub struct FfiBackgroundInbox {
    pub follows: Vec<FfiBackgroundSource>,
    pub unread: u32,
}

#[derive(uniffi::Record)]
pub struct FfiInboxEntry {
    pub id: String,
    pub site_id: String,
    pub source: String,
    pub title: String,
    pub read: bool,
    pub can_open: bool,
}

#[derive(uniffi::Record)]
pub struct FfiInboxSnapshot {
    pub follows: Vec<FfiFollowedSearch>,
    pub entries: Vec<FfiInboxEntry>,
}

// Never persist request headers, cover URLs, media links or authentication parameters.
pub(super) fn saved_card(engine: &RavenCoreEngine, card: &FfiMediaCard) -> Option<InboxItem> {
    let page = secure_work_page(card.url.clone()).ok()?;
    engine
        .require_live_work(&card.site_id, &card.id, &card.kind, &page)
        .ok()?;
    let url = work_link(&page).ok()?;
    if url.scheme() != "https"
        || url.port().is_some()
        || url.fragment().is_some()
        || card.title.trim().is_empty()
        || url
            .query_pairs()
            .any(|(key, _)| !matches!(key.as_ref(), "v" | "id" | "p" | "page" | "gid"))
    {
        return None;
    }
    Some(InboxItem {
        id: card.id.clone(),
        title: card.title.clone(),
        kind: card.kind.clone(),
        url: page,
    })
}

#[uniffi::export(async_runtime = "tokio")]
impl RavenCoreEngine {
    pub fn search_inbox(&self) -> Result<FfiInboxSnapshot, CoreFfiError> {
        let (follows, entries) = self.db.search_inbox()?;
        Ok(FfiInboxSnapshot {
            follows: follows
                .into_iter()
                .map(|s| FfiFollowedSearch {
                    id: s.id,
                    site_id: s.site,
                    query: s.query,
                })
                .collect(),
            entries: entries
                .into_iter()
                .map(|entry| {
                    let card = serde_json::from_str::<InboxItem>(&entry.item_json)
                        .ok()
                        .filter(|c| c.id == entry.media_id);
                    FfiInboxEntry {
                        id: entry.id,
                        site_id: entry.site_id,
                        read: entry.is_read,
                        source: entry.source_label,
                        can_open: card.is_some(),
                        title: card
                            .map(|c| c.title)
                            .unwrap_or_else(|| "此条目暂时无法打开".to_owned()),
                    }
                })
                .collect(),
        })
    }

    pub fn open_inbox_item(&self, id: String) -> Result<FfiOpenedWork, CoreFfiError> {
        let row = self.db.inbox_item(&id, None)?;
        let card: InboxItem =
            serde_json::from_str(&row.item_json).map_err(|_| invalid("条目格式不可用"))?;
        if card.id != row.media_id {
            return Err(invalid("条目已变化"));
        }
        let work = self.open_browse_card(
            row.site_id.clone(),
            card.id,
            card.title,
            card.kind,
            card.url,
        )?;
        self.db.inbox_item(&id, Some(&row))?;
        Ok(work)
    }

    pub fn background_inbox(&self) -> Result<FfiBackgroundInbox, CoreFfiError> {
        let (sources, unread) = self.db.background_searches()?;
        Ok(FfiBackgroundInbox {
            follows: sources
                .into_iter()
                .map(|s| FfiBackgroundSource {
                    id: s.id,
                    site_id: s.site,
                })
                .collect(),
            unread,
        })
    }

    pub fn background_search_enabled(&self) -> Result<bool, CoreFfiError> {
        Ok(self.db.background_search_enabled()?)
    }

    pub fn set_background_search(&self, enabled: bool) -> Result<(), CoreFfiError> {
        Ok(self.db.set_background_search(enabled)?)
    }

    pub async fn refresh_search(&self, id: String, background: bool) -> Result<u32, CoreFfiError> {
        let source = self.db.followed_search(&id, background)?;
        if self.db.is_incognito(&source.site)? {
            return Err(invalid("无痕模式下无法更新订阅"));
        }
        let result = self
            .browse_page(FfiBrowseRequest {
                site_id: source.site.clone(),
                query: super::query_text(&source.query)?,
                language: "zh".into(),
                sort: "latest".into(),
                page: 1,
                ..Default::default()
            })
            .await?;
        let rows: Vec<_> = result
            .items
            .iter()
            .filter(|card| card.site_id == source.site)
            .filter_map(|card| saved_card(self, card))
            .collect();
        Ok(self.db.remember_search_page(
            &source.site,
            &source.query,
            &rows,
            Some(&id),
            background,
        )?)
    }

    pub fn forget_search(&self, id: String) -> Result<(), CoreFfiError> {
        Ok(self.db.forget_search(&id)?)
    }
}
