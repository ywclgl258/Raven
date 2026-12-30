//! The WIT directory capability has no scope list. Only advertise scopes implemented
//! by the bundled guests. Never hand a guest's arbitrary links to a platform browser.
use std::collections::HashSet;
use std::sync::Arc;

use raven_model::CoreError;
use raven_plugin_host::SiteDescriptor;
use url::Url;

use crate::library::allowed_resource;
use crate::models::wit_media_kind_label;
use crate::navigation::LIVE_SITES;
use crate::{map_plugin_error, CoreFfiError, RavenCoreEngine};

#[derive(uniffi::Record)]
pub struct FfiDirectoryScope {
    pub key: String,
    pub label: String,
}

#[derive(Default, uniffi::Record)]
pub struct FfiDirectoryTarget {
    pub section_id: Option<String>,
    pub category: Option<String>,
    pub scope: Option<String>,
    pub query: String,
}

#[derive(uniffi::Record)]
pub struct FfiDirectoryEntry {
    pub id: String,
    pub name: String,
    pub count: Option<u32>,
    pub target: Option<FfiDirectoryTarget>,
}

#[derive(uniffi::Record)]
pub struct FfiDirectoryPage {
    pub entries: Vec<FfiDirectoryEntry>,
    pub next_page: Option<u32>,
}

fn scopes(site: &str) -> &'static [(&'static str, &'static str)] {
    match site {
        "asmr100" => &[("tags", "标签"), ("vas", "声优"), ("circles", "社团")],
        "copynovel" => &[("themes", "题材")],
        "galleryepic" => &[
            ("cosers", "模特"),
            ("parodies", "原作"),
            ("characters", "角色"),
        ],
        "hohoj" => &[("categories", "分类")],
        "javmenu" => &[
            ("actors_censored", "有码演员"),
            ("actors_uncensored", "无码演员"),
            ("series_censored", "有码系列"),
            ("series_uncensored", "无码系列"),
        ],
        "missav" => &[
            ("genres", "类型"),
            ("actresses", "演员"),
            ("makers", "厂商"),
        ],
        "pixibb" => &[("models", "模特")],
        "pornhub" => &[
            ("categories", "分类"),
            ("pornstars", "演员"),
            ("channels", "频道"),
        ],
        "r34v" => &[
            ("categories", "分类"),
            ("tags", "标签"),
            ("models", "模特"),
            ("channels", "频道"),
            ("works", "作品"),
            ("artists", "创作者"),
        ],
        "xxcosplay" => &[("artists", "创作者"), ("tags", "标签")],
        _ => &[],
    }
}

fn target(
    site: &str,
    descriptor: &SiteDescriptor,
    key: &str,
    slug: &str,
    link: &str,
    name: &str,
) -> Option<FfiDirectoryTarget> {
    // Only these guest scopes lack a corresponding feed filter but accept a plain
    // keyword. A query without any filters is shown as a separate search action.
    if matches!(
        (site, key),
        ("galleryepic", "cosers" | "parodies" | "characters")
            | ("hohoj", "categories")
            | (
                "javmenu",
                "actors_censored" | "actors_uncensored" | "series_censored" | "series_uncensored"
            )
            | ("pixibb", "models")
            | ("r34v", "works")
            | ("xxcosplay", "artists" | "tags")
    ) {
        if !descriptor.capabilities.search
            || name.len() > 256
            || !name.chars().any(char::is_alphanumeric)
            || name.contains("://")
            || name.starts_with('/')
            || name.starts_with('\\')
        {
            return None;
        }
        let mut url = Url::parse(link).ok()?;
        // Some directory links include a query string. Validate the origin and
        // discard all parameters. Only the displayed name enters guest search.
        if site == "hohoj"
            && (name == slug
                || url.path() != "/main_ctg"
                || !url.query_pairs().any(|(k, v)| k == "id" && v == slug))
        {
            return None;
        }
        url.set_query(None);
        return allowed_resource(descriptor, &url, false).then(|| FfiDirectoryTarget {
            query: name.to_owned(),
            ..Default::default()
        });
    }
    if slug.trim().is_empty() || slug.len() > 256 || slug.chars().any(char::is_control) {
        return None;
    }
    let mut result = FfiDirectoryTarget::default();
    if site == "asmr100" {
        // Use the canonical name (not a translated display label) inside the guest's DSL.
        if slug.contains('$') || slug.contains("://") {
            return None;
        }
        let (scope, prefix) = match key {
            "tags" => ("TAG", ""),
            "vas" => ("AUTHOR", "va:"),
            "circles" => ("AUTHOR", "circle:"),
            _ => return None,
        };
        result.query = format!("{prefix}{slug}");
        result.scope = Some(scope.into());
        return Some(result);
    }
    if !crate::browse::slug(slug) {
        return None;
    }
    if (site, key) == ("copynovel", "themes") {
        result.section_id = Some(format!("theme_{slug}"));
        return Some(result);
    }
    // These guests extract slugs from HTML links. Reject cross-origin or unrelated
    // links even though only a typed filter will ever be returned.
    let url = Url::parse(link).ok()?;
    let segment = match (site, key) {
        ("pornhub", "pornstars") => "pornstar",
        ("r34v", "artists") => "models",
        _ => key,
    };
    if !allowed_resource(descriptor, &url, false)
        || !url
            .path()
            .trim_end_matches('/')
            .ends_with(&format!("/{segment}/{slug}"))
    {
        return None;
    }
    let scope = match (site, key) {
        ("missav", "makers") => {
            result.section_id = Some(format!("makers/{slug}"));
            return Some(result);
        }
        ("r34v", "channels") => {
            result.section_id = Some(format!("channel:{slug}"));
            return Some(result);
        }
        ("r34v" | "pornhub", "categories") => {
            result.category = Some(slug.into());
            return Some(result);
        }
        ("pornhub", "pornstars" | "channels") => {
            result.section_id = Some(segment.into());
            "AUTHOR"
        }
        ("r34v", "models" | "artists") | ("missav", "actresses") => "AUTHOR",
        ("r34v", "tags") | ("missav", "genres") => "TAG",
        _ => return None,
    };
    result.scope = Some(scope.into());
    result.query = slug.into();
    Some(result)
}

#[uniffi::export]
impl RavenCoreEngine {
    /// Used before the user opens a directory. Never instantiate a guest for tab discovery.
    pub fn directory_scopes(
        &self,
        site_id: String,
    ) -> Result<Vec<FfiDirectoryScope>, CoreFfiError> {
        let known = scopes(&site_id);
        let Some(&(_, kind)) = LIVE_SITES.iter().find(|&&(id, _)| id == site_id) else {
            return Ok(Vec::new());
        };
        if known.is_empty()
            || self.db.is_restoring()?
            || self
                .db
                .privacy_settings()?
                .hidden_site_ids
                .contains(&site_id)
        {
            return Ok(Vec::new());
        }
        match self.plugin_host.descriptor(&site_id) {
            Ok(site) => {
                if !site.capabilities.directory || wit_media_kind_label(site.primary_kind) != kind {
                    return Ok(Vec::new());
                }
            }
            Err(CoreError::PluginNotFound(_)) => {}
            Err(error) => return Err(error.into()),
        }
        Ok(known
            .iter()
            .map(|&(key, label)| FfiDirectoryScope {
                key: key.into(),
                label: label.into(),
            })
            .collect())
    }
}

impl RavenCoreEngine {
    fn require_directory(&self, site: &str) -> Result<SiteDescriptor, CoreFfiError> {
        self.require_browse_site(site)?;
        let descriptor = self.plugin_host.descriptor(site)?;
        if self.db.is_restoring()? || !descriptor.capabilities.directory {
            return Err(CoreFfiError::PluginNotFound {
                site_id: site.into(),
            });
        }
        Ok(descriptor)
    }
}

#[uniffi::export(async_runtime = "tokio")]
impl RavenCoreEngine {
    pub async fn directory_page(
        &self,
        site_id: String,
        key: String,
        page: u32,
    ) -> Result<FfiDirectoryPage, CoreFfiError> {
        self.require_directory(&site_id)?;
        if !(1..=10_000).contains(&page) || !scopes(&site_id).iter().any(|&(k, _)| k == key) {
            return Err(CoreFfiError::InvalidInput {
                detail: "目录类型或页码无效".into(),
            });
        }
        let host = Arc::clone(&self.plugin_host);
        let id = site_id.clone();
        let scope = key.clone();
        let raw = tokio::task::spawn_blocking(move || host.call_load_directory(&id, &scope, page))
            .await
            .map_err(|_| CoreFfiError::Internal {
                detail: "目录任务中断".into(),
            })??
            .map_err(map_plugin_error)?;
        let descriptor = self.require_directory(&site_id)?;
        if raw.page != page || raw.entries.len() > 10_000 {
            return Err(CoreFfiError::Plugin {
                detail: "目录分页响应无效".into(),
            });
        }
        let mut seen = HashSet::new();
        let entries: Vec<_> = raw
            .entries
            .into_iter()
            .filter_map(|item| {
                let id = item.id.trim();
                let name = item.name.trim();
                if [id, name]
                    .iter()
                    .any(|s| s.is_empty() || s.len() > 1024 || s.chars().any(char::is_control))
                    || !seen.insert(id.to_owned())
                {
                    return None;
                }
                Some(FfiDirectoryEntry {
                    id: id.to_owned(),
                    name: name.to_owned(),
                    count: item.count,
                    target: target(&site_id, &descriptor, &key, &item.slug, &item.url, name),
                })
            })
            .collect();
        // A few ranking pages ignore page entirely and repeat the first response.
        let fixed = matches!(
            (site_id.as_str(), key.as_str()),
            ("r34v", "works" | "artists") | ("galleryepic", "parodies")
        );
        let more = raw.has_next && !entries.is_empty() && !fixed && page < 10_000;
        Ok(FfiDirectoryPage {
            entries,
            next_page: more.then_some(page + 1),
        })
    }
}
