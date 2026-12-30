//! Resolve a private launcher action only after the host has granted owner access.
use super::{
    invalid, secure_work_page, unavailable, wit_media_kind_label, work_link, CoreFfiError,
    FfiOpenedWork, RavenCoreEngine, LIVE_HOSTS,
};

#[derive(uniffi::Record)]
pub struct FfiSharePreview {
    pub site_ids: Vec<String>,
    pub host: String,
}

fn unsupported() -> CoreFfiError {
    invalid("请分享一条可用的作品链接")
}

// Never forward the surrounding message to a component, a network call or the UI.
fn shared_url(text: &str) -> Result<url::Url, CoreFfiError> {
    if text.len() > 32 * 1024 {
        return Err(unsupported());
    }
    let mut links = text
        .split(|c: char| {
            c.is_whitespace()
                || matches!(
                    c,
                    '<' | '>' | '"' | '\'' | '“' | '”' | '【' | '】' | '：' | '，' | '。'
                )
        })
        .filter(|s| {
            s.get(..8)
                .is_some_and(|p| p.eq_ignore_ascii_case("https://"))
                || s.get(..7)
                    .is_some_and(|p| p.eq_ignore_ascii_case("http://"))
        });
    let link = links
        .next()
        .ok_or_else(unsupported)?
        .trim_end_matches(['.', ',', '!', '！']);
    if link.len() > 4096 || links.next().is_some() {
        return Err(unsupported());
    }
    let mut page = work_link(&secure_work_page(link.to_owned())?)?;
    if page.scheme() != "https" || page.port().is_some() {
        return Err(unsupported());
    }
    page.set_fragment(None);
    Ok(page)
}

impl RavenCoreEngine {
    fn shared_source(&self, text: &str) -> Result<(FfiSharePreview, url::Url), CoreFfiError> {
        let url = shared_url(text)?;
        let host = url.host_str().ok_or_else(unsupported)?;
        let privacy = self.db.privacy_settings()?;
        let site_ids: Vec<_> = LIVE_HOSTS
            .iter()
            .filter(|(site, hosts)| {
                hosts.contains(&host) && !privacy.hidden_site_ids.contains(*site)
            })
            .map(|(site, _)| (*site).to_owned())
            .collect();
        if site_ids.is_empty() || self.db.is_restoring()? {
            return Err(unsupported());
        }
        Ok((
            FfiSharePreview {
                site_ids,
                host: host.to_owned(),
            },
            url,
        ))
    }
}

#[uniffi::export]
impl RavenCoreEngine {
    /// No guest is loaded and no site is contacted for a preview.
    pub fn preview_shared_text(&self, text: String) -> Result<FfiSharePreview, CoreFfiError> {
        self.shared_source(&text).map(|(preview, _)| preview)
    }

    pub fn open_shared_text(&self, text: String) -> Result<FfiOpenedWork, CoreFfiError> {
        let (preview, url) = self.shared_source(&text)?;
        // Some hosts serve both novels and comics. Only a guest that recognizes
        // the actual work path may claim the link. Never choose by registry order.
        let mut matched = None;
        for site in preview.site_ids {
            self.require_browse_site(&site)?;
            let Some(link) = self
                .plugin_host
                .call_resolve_link(&site, url.as_str())
                .map_err(|_| unsupported())?
                .map_err(|_| unsupported())?
            else {
                continue;
            };
            if link.site_id != site || matched.is_some() {
                return Err(unsupported());
            }
            matched = Some(link);
        }
        let resolved = matched.ok_or_else(unsupported)?;
        let title = resolved.target_id.clone();
        self.open_browse_card(
            resolved.site_id,
            resolved.target_id,
            title,
            wit_media_kind_label(resolved.kind),
            resolved.canonical_url,
        )
    }

    pub fn open_latest_work(&self, reading_only: bool) -> Result<FfiOpenedWork, CoreFfiError> {
        if self.db.is_restoring()? {
            return Err(unavailable());
        }
        let (work, download) = self
            .db
            .latest_history_work(reading_only)?
            .ok_or_else(|| invalid("暂无可继续的记录"))?;
        if let Some(id) = download {
            let opened = self.open_download(id)?;
            if opened.site_id != work.site_id || opened.media_id != work.media_id {
                return Err(unavailable());
            }
            return Ok(opened);
        }
        if work.site_id == "local" {
            return self.open_favorite(work.site_id, work.kind, work.media_id);
        }
        self.open_browse_card(work.site_id, work.media_id, work.title, work.kind, work.url)
    }

    pub fn toggle_global_incognito(&self) -> Result<bool, CoreFfiError> {
        if self.db.is_restoring()? {
            return Err(unavailable());
        }
        Ok(self.db.toggle_global_incognito()?)
    }
}
