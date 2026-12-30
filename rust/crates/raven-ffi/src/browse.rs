//! Stateless browse requests. A cancelled caller cannot advance another page's cursor.
use std::collections::{BTreeSet, HashMap, HashSet};
use std::sync::Arc;

use raven_plugin_host::raven::plugin::types::KvPair;
use raven_plugin_host::{FeedPage, FeedRequest, HomeFeed, MediaCard, WitMediaKind};

use crate::{map_plugin_error, CoreFfiError, FfiMediaCard, RavenCoreEngine};

#[derive(Debug, Default, uniffi::Record)]
pub struct FfiBrowseRequest {
    pub site_id: String,
    pub language: String,
    pub query: String,
    pub sort: String,
    pub kind: Option<String>,
    pub tags: Vec<String>,
    pub page: u32,
    pub cursor: Option<String>,
    pub existing: Vec<FfiBrowseItemRef>,
    pub known_tags: Vec<String>,
    pub section_id: Option<String>,
    pub category: Option<String>,
    pub scope: Option<String>,
}

#[derive(Debug, uniffi::Record)]
pub struct FfiBrowseItemRef {
    pub id: String,
    pub title: String,
}

#[derive(Debug, uniffi::Record)]
pub struct FfiBrowseSection {
    pub id: String,
    pub title: String,
    pub indices: Vec<u32>,
}

#[derive(Debug, uniffi::Record)]
pub struct FfiBrowsePage {
    pub sections: Vec<FfiBrowseSection>,
    /// Only new cards cross the bridge. Section indices reference this list.
    pub items: Vec<FfiMediaCard>,
    /// For title sort only, index the previous cards followed by the new cards.
    pub order: Vec<u32>,
    pub page: u32,
    pub next_page: Option<u32>,
    pub next_cursor: Option<String>,
    pub available_tags: Vec<String>,
}

fn invalid(detail: &str) -> CoreFfiError {
    CoreFfiError::InvalidInput {
        detail: detail.to_owned(),
    }
}

// WIT v1 advertises feed/search, but not which filters a guest actually consumes.
// Keep this capability list conservative: many guests silently load their default
// feed for an unknown section, or drop a section when a query takes precedence.
const TAG_SEARCH: &[&str] = &[
    "asmr100",
    "ehentai",
    "hanime1",
    "hitomi",
    "iwara",
    "jmcomic",
    "leakgallery",
    "missav",
    "r34v",
    "rouvideo",
];
const AUTHOR_SEARCH: &[&str] = &[
    "asmr100", "ehentai", "hanime1", "hitomi", "iwara", "jmcomic", "missav", "pornhub", "r34v",
];
const CHARACTER_SEARCH: &[&str] = &["ehentai", "hitomi", "jmcomic", "r34v"];
const ASMR_CATEGORIES: &[&str] = &[
    "subtitled",
    "chinese",
    "all-ages",
    "r15",
    "r18",
    "binaural",
    "ear-cleaning",
    "whisper",
];
const HANIME_GENRES: &[&str] = &[
    "裏番",
    "泡麵番",
    "Motion Anime",
    "3DCG",
    "2.5D",
    "2D動畫",
    "AI生成",
    "MMD",
    "Cosplay",
    "新番預告",
];
const GALLERY_CATEGORIES: &[&str] = &[
    "1",
    "2",
    "4",
    "8",
    "16",
    "32",
    "64",
    "128",
    "256",
    "512",
    "同人志",
    "漫画",
    "画师 CG",
    "游戏 CG",
    "西方作品",
    "非成人",
    "图集",
    "真人",
    "其他",
    "doujinshi",
    "manga",
    "artist cg",
    "artistcg",
    "game cg",
    "gamecg",
    "western",
    "non-h",
    "image set",
    "imageset",
    "cosplay",
    "asian porn",
    "misc",
];
const JM_CATEGORIES: &[&str] = &["doujin", "single", "short", "hanman", "another"];
const AUTHOR_SECTIONS: &[&str] = &["pornstar", "model", "channels", "users"];
const FEED_SECTIONS: &[(&str, &[&str])] = &[
    (
        "asmr100",
        &[
            "recent",
            "popular",
            "recommender",
            "recommend",
            "top-rated",
            "random",
        ],
    ),
    ("buondua", &["latest"]),
    ("copynovel", &["latest", "popular"]),
    ("coswives", &["latest", "popular"]),
    ("ehentai", &["popular", "toplist"]),
    ("exhentai", &["popular", "toplist"]),
    (
        "everia",
        &["japan", "korea", "china", "thailand", "cosplay"],
    ),
    ("fourkhd", &["popular", "cosplay", "album"]),
    ("guazimanhua", &["latest", "popular"]),
    (
        "hanime1",
        &[
            "recent",
            "upload",
            "newest",
            "today",
            "views_today",
            "popular",
            "week",
            "views_week",
            "month",
            "views_month",
            "views",
            "liked",
            "likes",
            "rating",
            "longest",
            "duration",
            "watching",
            "trending",
        ],
    ),
    ("hipmh", &["latest", "popular"]),
    (
        "hitomi",
        &[
            "popular_today",
            "popular_week",
            "popular_month",
            "popular",
            "doujinshi",
            "manga",
            "artistcg",
            "gamecg",
            "imageset",
        ],
    ),
    (
        "hohoj",
        &["latest", "uncensored", "chinese", "censored", "europe"],
    ),
    (
        "iwara",
        &[
            "latest", "trending", "popular", "views", "likes", "liked", "rating", "recent",
            "newest",
        ],
    ),
    (
        "javmenu",
        &[
            "censored",
            "uncensored",
            "western",
            "fc2",
            "rank_censored_day",
            "rank_censored_week",
            "rank_censored_month",
            "rank_uncensored_day",
            "rank_uncensored_week",
            "rank_uncensored_month",
        ],
    ),
    (
        "linovelib",
        &[
            "lastupdate",
            "postdate",
            "newhot",
            "weekvisit",
            "monthvisit",
            "goodnum",
            "weekvote",
            "monthvote",
            "weekflower",
            "monthflower",
            "weekegg",
            "monthegg",
            "full",
            "allvisit",
        ],
    ),
    (
        "mangacopy",
        &[
            "latest",
            "popular",
            "finish",
            "recs",
            "rank_day",
            "rank_week",
            "rank_month",
        ],
    ),
    (
        "manwa2",
        &[
            "latest",
            "popular",
            "ongoing",
            "completed",
            "area_kr",
            "area_jp",
            "area_cn",
        ],
    ),
    (
        "missav",
        &[
            "new",
            "release",
            "popular",
            "today-hot",
            "weekly-hot",
            "monthly-hot",
            "uncensored-leak",
            "chinese-subtitle",
        ],
    ),
    ("mxfuns", &["1", "2", "3", "4", "5", "24"]),
    (
        "nhentai",
        &[
            "doujinshi",
            "manga",
            "misc",
            "artistcg",
            "gamecg",
            "western",
            "imageset",
            "cosplay",
            "popular",
            "popular_week",
        ],
    ),
    ("pixibb", &["albums", "videos", "home"]),
    (
        "pornhub",
        &["newest", "featured", "mostviewed", "toprated", "longest"],
    ),
    (
        "r34v",
        &[
            "latest",
            "latest-updates",
            "popular",
            "most-popular",
            "rated",
            "top-rated",
            "foryou",
            "for-you",
        ],
    ),
    (
        "relamanhua",
        &["latest", "popular", "rank_day", "rank_week", "rank_month"],
    ),
    ("rouvideo", &["home", "v"]),
    (
        "xasiat",
        &[
            "latest-updates",
            "most-popular",
            "popular",
            "top-rated",
            "rated",
        ],
    ),
];

pub(crate) fn slug(value: &str) -> bool {
    !value.is_empty()
        && value
            .chars()
            .all(|ch| ch.is_alphanumeric() || matches!(ch, '-' | '_'))
        && value.chars().any(char::is_alphanumeric)
}

fn fixed_category(site: &str, value: &str) -> bool {
    (site == "asmr100" && ASMR_CATEGORIES.contains(&value))
        || (site == "hanime1" && HANIME_GENRES.contains(&value))
        || (site == "jmcomic" && JM_CATEGORIES.contains(&value))
        || (["ehentai", "exhentai"].contains(&site)
            && GALLERY_CATEGORIES
                .iter()
                .any(|key| key.eq_ignore_ascii_case(value)))
}

fn supported_section(site: &str, section: &str) -> bool {
    FEED_SECTIONS
        .iter()
        .any(|(id, keys)| *id == site && keys.contains(&section))
        || fixed_category(site, section)
        || (site == "copynovel" && section.strip_prefix("theme_").is_some_and(slug))
        || (site == "missav" && section.strip_prefix("makers/").is_some_and(slug))
        || (site == "r34v" && section.strip_prefix("channel:").is_some_and(slug))
        || (["cosblay", "cosplaytele", "fourkup"].contains(&site) && slug(section))
        || (["huazidm", "wnacg"].contains(&site)
            && !section.is_empty()
            && section.bytes().all(|b| b.is_ascii_digit()))
        || (site == "linovelib"
            && section
                .strip_prefix("wenku_")
                .and_then(|v| v.parse::<u8>().ok())
                .is_some_and(|id| matches!(id, 1..=15 | 17 | 18)))
}

impl FfiBrowseRequest {
    fn validate_target(&self) -> Result<(), CoreFfiError> {
        let site = self.site_id.as_str();
        let query = self.query.trim();
        let category = self.category.as_deref();
        let section = self.section_id.as_deref();
        let scope = self.scope.as_deref();
        let unsupported = || invalid("当前站点不支持此栏目或筛选组合");
        if let Some(key) = scope {
            let sites = match key {
                "TAG" => TAG_SEARCH,
                "AUTHOR" => AUTHOR_SEARCH,
                "CHARACTER" => CHARACTER_SEARCH,
                _ => return Err(unsupported()),
            };
            if query.is_empty() || !sites.contains(&site) {
                return Err(unsupported());
            }
            // This guest interpolates its author slug directly into a path.
            if site == "pornhub" && !slug(&query.replace(' ', "-")) {
                return Err(unsupported());
            }
        }
        if site == "iwara" && self.kind.as_deref().is_some_and(|kind| kind != "VIDEO") {
            return Err(unsupported());
        }
        if let Some(key) = section {
            let author_path =
                site == "pornhub" && scope == Some("AUTHOR") && AUTHOR_SECTIONS.contains(&key);
            if !author_path && !supported_section(site, key) {
                return Err(unsupported());
            }
            // Other guests route nonempty text to an independent search endpoint.
            if !query.is_empty()
                && !author_path
                && ![
                    "asmr100", "ehentai", "exhentai", "hanime1", "hohoj", "iwara", "nhentai",
                ]
                .contains(&site)
            {
                return Err(unsupported());
            }
            if site == "r34v" && matches!(key, "for-you" | "foryou") && self.page > 1 {
                return Err(unsupported());
            }
        }
        if let Some(value) = category {
            // A section spec can repeat its own category. No second filter is lost.
            if section == Some(value) {
                return Ok(());
            }
            let direct_path = ["pornhub", "r34v"].contains(&site) && slug(value);
            if !direct_path && !fixed_category(site, value) {
                return Err(unsupported());
            }
            if (direct_path || site == "jmcomic") && !query.is_empty() {
                return Err(unsupported());
            }
            if let Some(key) = section {
                if direct_path || fixed_category(site, key) {
                    return Err(unsupported());
                }
            }
        }
        Ok(())
    }

    fn guest_query(&self) -> Result<Option<String>, CoreFfiError> {
        let query = self.query.trim();
        if query.is_empty() {
            return Ok(None);
        }
        if self.site_id != "hitomi" {
            return Ok(Some(query.to_owned()));
        }

        // This guest needs a named index; a bare search silently loads its home feed.
        let (field, value) = query.split_once(':').unwrap_or(("", query));
        let field = field.trim().to_ascii_lowercase();
        let name = match (self.scope.as_deref(), field.as_str()) {
            (Some("TAG"), "" | "tag") => "tag",
            (Some("AUTHOR"), "" | "artist") => "artist",
            (Some("AUTHOR"), "group") => "group",
            (Some("CHARACTER"), "" | "character") => "character",
            (None, index @ ("artist" | "group" | "series" | "character" | "tag" | "type")) => index,
            _ => return Err(invalid("该站需要指定标签、作者或角色等搜索范围")),
        };
        let value = value.trim();
        if !slug(&value.replace(' ', "_")) {
            return Err(invalid("该站不支持此索引名称"));
        }
        Ok(Some(format!("{name}:{value}")))
    }

    fn home(&self) -> bool {
        self.page == 1
            && self.query.trim().is_empty()
            && self.sort == "latest"
            && self.kind.is_none()
            && self.tags.is_empty()
            && self.section_id.is_none()
            && self.category.is_none()
            && self.scope.is_none()
    }

    pub(crate) fn feed_request(&self) -> Result<FeedRequest, CoreFfiError> {
        self.validate_target()?;
        let media_kind = match self.kind.as_deref() {
            None => None,
            Some("VIDEO") => Some(WitMediaKind::Video),
            Some("COMIC") => Some(WitMediaKind::Comic),
            Some("SERIAL_COMIC") => Some(WitMediaKind::SerialComic),
            Some("PHOTO") => Some(WitMediaKind::Photo),
            Some("AUDIO") => Some(WitMediaKind::Audio),
            Some("NOVEL") => Some(WitMediaKind::Novel),
            _ => return Err(invalid("Unsupported media kind")),
        };
        let mut filters = Vec::new();
        if let Some(scope) = &self.scope {
            filters.push(KvPair {
                key: "scope".into(),
                value: scope.to_ascii_lowercase(),
            });
        }
        if let Some(category) = &self.category {
            filters.push(KvPair {
                key: "category".into(),
                value: category.clone(),
            });
        }
        if let Some(cursor) = &self.cursor {
            filters.push(KvPair {
                key: "cursor".into(),
                value: cursor.clone(),
            });
        }
        // Guest v1 uses a comma-separated list. Labels containing commas stay local.
        let tags: Vec<_> = self
            .tags
            .iter()
            .filter(|t| !t.contains(','))
            .cloned()
            .collect();
        if !tags.is_empty() {
            filters.push(KvPair {
                key: "include_tags".into(),
                value: tags.join(","),
            });
        }
        Ok(FeedRequest {
            section_id: self.section_id.clone().unwrap_or_default(),
            query: self.guest_query()?,
            sort: self.sort.clone(),
            page: self.page,
            language: self.language.clone(),
            media_kind,
            filters,
        })
    }
}

impl RavenCoreEngine {
    pub(crate) async fn load_home(
        &self,
        site: &str,
        language: &str,
    ) -> Result<HomeFeed, CoreFfiError> {
        self.require_browse_site(site)?;
        let host = Arc::clone(&self.plugin_host);
        let id = site.to_owned();
        let language = language.to_owned();
        let result = tokio::task::spawn_blocking(move || host.call_load_home(&id, &language, None))
            .await
            .map_err(|e| CoreFfiError::Internal {
                detail: format!("Plugin home task failed: {e}"),
            })??
            .map_err(map_plugin_error)?;
        self.require_browse_site(site)?;
        Ok(result)
    }

    pub(crate) async fn load_feed(
        &self,
        site: &str,
        req: FeedRequest,
    ) -> Result<FeedPage, CoreFfiError> {
        self.require_browse_site(site)?;
        let host = Arc::clone(&self.plugin_host);
        let id = site.to_owned();
        let result = tokio::task::spawn_blocking(move || {
            if req.query.is_some() {
                host.call_search(&id, &req)
            } else {
                host.call_load_feed(&id, &req)
            }
        })
        .await
        .map_err(|e| CoreFfiError::Internal {
            detail: format!("Plugin feed task failed: {e}"),
        })??
        .map_err(map_plugin_error)?;
        self.require_browse_site(site)?;
        Ok(result)
    }
}

#[uniffi::export(async_runtime = "tokio")]
impl RavenCoreEngine {
    pub async fn browse_page(
        &self,
        mut request: FfiBrowseRequest,
    ) -> Result<FfiBrowsePage, CoreFfiError> {
        // Reject unavailable sites before even parsing guest-specific search or paging options.
        self.require_browse_site(&request.site_id)?;
        if request.page == 0
            || request.page > i32::MAX as u32
            || (request.page == 1 && (!request.existing.is_empty() || request.cursor.is_some()))
            || request
                .cursor
                .as_ref()
                .is_some_and(|value| value.trim().is_empty())
        {
            return Err(invalid("Invalid page continuation"));
        }
        request.tags = request
            .tags
            .into_iter()
            .map(|t| t.trim().to_owned())
            .filter(|t| !t.is_empty())
            .collect::<BTreeSet<_>>()
            .into_iter()
            .collect();
        if request.home() {
            let home = self.load_home(&request.site_id, &request.language).await?;
            if home.sections.iter().any(|s| !s.items.is_empty()) {
                return from_home(&request, home);
            }
            // Only a successful, empty home permits one feed call. Never retry an error.
        }
        let page = self
            .load_feed(&request.site_id, request.feed_request()?)
            .await?;
        from_feed(&request, page)
    }
}

fn validate_card(site: &str, card: &MediaCard) -> Result<(), CoreFfiError> {
    if card.site_id != site || card.id.trim().is_empty() {
        return Err(CoreFfiError::Plugin {
            detail: "Invalid browse card identity".into(),
        });
    }
    Ok(())
}

fn from_home(request: &FfiBrowseRequest, home: HomeFeed) -> Result<FfiBrowsePage, CoreFfiError> {
    let mut indices = HashMap::new();
    let mut sections = Vec::new();
    let mut items = Vec::new();
    let mut section_ids = HashSet::new();
    let mut cursor = None;
    for section in home.sections {
        if section.items.is_empty() {
            continue;
        }
        if !section_ids.insert(section.id.clone()) {
            return Err(CoreFfiError::Plugin {
                detail: "Duplicate home section".into(),
            });
        }
        let mut section_seen = HashSet::new();
        let mut positions = Vec::new();
        for card in section.items {
            validate_card(&request.site_id, &card)?;
            if items.is_empty() {
                cursor = card
                    .extra
                    .iter()
                    .find(|p| p.key == "raven.home.next_cursor")
                    .map(|p| p.value.clone());
            }
            let index = *indices.entry(card.id.clone()).or_insert_with(|| {
                let n = items.len() as u32;
                items.push(FfiMediaCard::from(card));
                n
            });
            if section_seen.insert(index) {
                positions.push(index);
            }
        }
        sections.push(FfiBrowseSection {
            id: section.id,
            title: section.title,
            indices: positions,
        });
    }
    Ok(finish(request, sections, items, home.has_more, cursor))
}

fn from_feed(request: &FfiBrowseRequest, page: FeedPage) -> Result<FfiBrowsePage, CoreFfiError> {
    if page.page != request.page {
        return Err(CoreFfiError::Plugin {
            detail: "Unexpected feed page".into(),
        });
    }
    let mut seen: HashSet<_> = request
        .existing
        .iter()
        .map(|item| item.id.clone())
        .collect();
    let mut items = Vec::new();
    for card in page.items {
        validate_card(&request.site_id, &card)?;
        let item = FfiMediaCard::from(card);
        if request.kind.as_ref().is_some_and(|kind| kind != &item.kind)
            || !request.tags.iter().all(|tag| {
                item.tags
                    .iter()
                    .any(|raw| raw.trim().eq_ignore_ascii_case(tag))
            })
            || !seen.insert(item.id.clone())
        {
            continue;
        }
        items.push(item);
    }
    Ok(finish(
        request,
        Vec::new(),
        items,
        page.has_next,
        page.next_cursor,
    ))
}

fn finish(
    request: &FfiBrowseRequest,
    sections: Vec<FfiBrowseSection>,
    items: Vec<FfiMediaCard>,
    has_more: bool,
    cursor: Option<String>,
) -> FfiBrowsePage {
    let cursor = cursor.filter(|s| !s.trim().is_empty());
    let repeated = cursor.is_some() && cursor == request.cursor;
    let next_page =
        (has_more && !repeated && request.page < i32::MAX as u32).then(|| request.page + 1);
    let order = if request.sort == "title" {
        let mut titles: Vec<_> = request
            .existing
            .iter()
            .map(|c| &c.title)
            .chain(items.iter().map(|c| &c.title))
            .enumerate()
            .collect();
        titles.sort_by_cached_key(|(_, title)| title.trim().to_lowercase());
        titles.into_iter().map(|(index, _)| index as u32).collect()
    } else {
        Vec::new()
    };
    let tags: BTreeSet<_> = request
        .known_tags
        .iter()
        .chain(request.tags.iter())
        .chain(items.iter().flat_map(|c| c.tags.iter()))
        .map(|tag| tag.trim())
        .filter(|tag| !tag.is_empty())
        .collect();
    let available_tags = tags.into_iter().map(str::to_owned).collect();
    FfiBrowsePage {
        sections,
        items,
        order,
        page: request.page,
        next_page,
        next_cursor: next_page.and(cursor),
        available_tags,
    }
}

#[cfg(test)]
mod tests;
