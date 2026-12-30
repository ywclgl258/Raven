//! Search only after an explicit submission. Android and Windows lend this session
//! the verified components it requests, never a query-specific list of endpoints.
use crate::{
    CoreFfiError, FfiBrowseItemRef, FfiBrowseRequest, FfiMediaCard, FfiOpenedWork,
    FfiPluginSummary, RavenCoreEngine,
};
use raven_db::{collections::InboxItem, RavenDb};
use std::{
    collections::{HashMap, HashSet, VecDeque},
    sync::{Arc, Weak},
};
use tokio::sync::Mutex;

mod inbox;
pub use inbox::*;

fn invalid(detail: &str) -> CoreFfiError {
    CoreFfiError::InvalidInput {
        detail: detail.into(),
    }
}

fn query_text(raw: &str) -> Result<String, CoreFfiError> {
    let query = raw.trim();
    if query.is_empty() || query.chars().count() > 128 || query.chars().any(char::is_control) {
        return Err(invalid("请输入 1 到 128 个字符的关键词"));
    }
    Ok(query.to_owned())
}

struct SitePage {
    site: String,
    number: u32,
    cursor: Option<String>,
    seen: HashSet<String>,
}

struct SearchState {
    pending: VecDeque<SitePage>,
    more: VecDeque<SitePage>,
    failed: VecDeque<SitePage>,
    first: HashMap<String, Vec<InboxItem>>,
}

#[derive(uniffi::Object)]
pub struct FfiCrossSearch {
    db: Weak<RavenDb>,
    query: String,
    kind: Option<String>,
    state: Mutex<SearchState>,
}

#[derive(uniffi::Record)]
pub struct FfiSearchBatch {
    pub items: Vec<FfiMediaCard>,
    pub pending: Vec<String>,
    pub failed: Vec<String>,
    pub has_more: bool,
}

impl SearchState {
    fn report(&self, items: Vec<FfiMediaCard>) -> FfiSearchBatch {
        FfiSearchBatch {
            items,
            pending: self
                .pending
                .iter()
                .take(2)
                .map(|p| p.site.clone())
                .collect(),
            failed: self.failed.iter().map(|p| p.site.clone()).collect(),
            has_more: !self.more.is_empty(),
        }
    }
}

#[uniffi::export(async_runtime = "tokio")]
impl FfiCrossSearch {
    pub async fn plan(&self, retry: bool) -> Result<FfiSearchBatch, CoreFfiError> {
        let mut state = self.state.lock().await;
        if state.pending.is_empty() {
            state.pending = if retry {
                std::mem::take(&mut state.failed)
            } else {
                std::mem::take(&mut state.more)
            };
        }
        Ok(state.report(Vec::new()))
    }

    pub async fn follow_site(&self, site_id: String) -> Result<(), CoreFfiError> {
        let db = self.db.upgrade().ok_or_else(|| invalid("搜索已结束"))?;
        let state = self.state.lock().await;
        let items = state
            .first
            .get(&site_id)
            .ok_or_else(|| invalid("请先加载此站点的搜索结果"))?;
        if items.is_empty() {
            return Err(invalid("此页没有可保存的作品链接"));
        }
        db.remember_search_page(&site_id, &self.query, items, None, false)?;
        Ok(())
    }
}

#[uniffi::export(async_runtime = "tokio")]
impl RavenCoreEngine {
    pub fn begin_cross_search(
        &self,
        query: String,
        catalog: Option<Vec<FfiPluginSummary>>,
        kind: Option<String>,
    ) -> Result<Arc<FfiCrossSearch>, CoreFfiError> {
        let query = query_text(&query)?;
        let mut navigation = self.browse_navigation(catalog, None)?;
        if let Some(kind) = &kind {
            navigation
                .sites
                .retain(|entry| &entry.plugin.primary_kind == kind);
        }
        if self.db.is_restoring()? || navigation.sites.is_empty() {
            return Err(invalid("没有可用于搜索的站点"));
        }
        let pending = navigation
            .sites
            .into_iter()
            .map(|entry| SitePage {
                site: entry.plugin.id,
                number: 1,
                cursor: None,
                seen: HashSet::new(),
            })
            .collect();
        Ok(Arc::new(FfiCrossSearch {
            db: Arc::downgrade(&self.db),
            query,
            kind,
            state: Mutex::new(SearchState {
                pending,
                more: VecDeque::new(),
                failed: VecDeque::new(),
                first: HashMap::new(),
            }),
        }))
    }

    pub async fn search_batch(
        &self,
        session: Arc<FfiCrossSearch>,
        loaded: Vec<String>,
    ) -> Result<FfiSearchBatch, CoreFfiError> {
        if !session.db.ptr_eq(&Arc::downgrade(&self.db)) || self.db.is_restoring()? {
            return Err(invalid("搜索已结束"));
        }
        let mut state = session.state.lock().await;
        // No cursor is advanced until both calls finish. Dropping a future leaves a resumable plan.
        let fetch = |index: usize| {
            let request = state
                .pending
                .get(index)
                .filter(|p| loaded.contains(&p.site))
                .map(|p| FfiBrowseRequest {
                    site_id: p.site.clone(),
                    query: session.query.clone(),
                    language: "zh".into(),
                    sort: "latest".into(),
                    page: p.number,
                    cursor: p.cursor.clone(),
                    existing: p
                        .seen
                        .iter()
                        .map(|id| FfiBrowseItemRef {
                            id: id.clone(),
                            title: String::new(),
                        })
                        .collect(),
                    ..Default::default()
                });
            async move {
                if let Some(request) = request {
                    self.browse_page(request).await.ok()
                } else {
                    None
                }
            }
        };
        let (left, right) = tokio::join!(fetch(0), fetch(1));
        let mut items = Vec::new();
        for result in [left, right] {
            let Some(mut page) = state.pending.pop_front() else {
                break;
            };
            let Some(result) = result else {
                state.failed.push_back(page);
                continue;
            };
            if self.require_browse_site(&page.site).is_err() {
                continue;
            }
            let mut first = Vec::new();
            let start = items.len();
            for card in result.items {
                if card.site_id != page.site
                    || session.kind.as_ref().is_some_and(|kind| kind != &card.kind)
                    || !self.db.reader_visible(&page.site, &card.id, &card.id)?
                    || !page.seen.insert(card.id.clone())
                {
                    continue;
                }
                if page.number == 1 {
                    if let Some(row) = inbox::saved_card(self, &card) {
                        first.push(row);
                    }
                }
                items.push(card);
            }
            if page.number == 1 {
                state.first.insert(page.site.clone(), first);
            }
            if let Some(number) = result.next_page.filter(|_| items.len() > start) {
                page.number = number;
                page.cursor = result.next_cursor;
                state.more.push_back(page);
            }
        }
        Ok(state.report(items))
    }

    pub fn active_audio_visible(
        &self,
        site_id: String,
        media_id: String,
    ) -> Result<bool, CoreFfiError> {
        self.active_media_visible(site_id, media_id, "AUDIO")
    }

    pub fn active_video_visible(
        &self,
        site_id: String,
        media_id: String,
    ) -> Result<bool, CoreFfiError> {
        self.active_media_visible(site_id, media_id, "VIDEO")
    }
}

impl RavenCoreEngine {
    fn active_media_visible(
        &self,
        site_id: String,
        media_id: String,
        kind: &str,
    ) -> Result<bool, CoreFfiError> {
        let known =
            site_id == "local" || crate::navigation::LIVE_SITES.contains(&(site_id.as_str(), kind));
        Ok(known
            && !media_id.trim().is_empty()
            && !self.db.is_restoring()?
            && self.db.reader_visible(&site_id, &media_id, &media_id)?)
    }
}
