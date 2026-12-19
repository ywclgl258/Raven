use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::{parse_error, FeedRequest, PluginError};

pub const SITE_ID: &str = "jmcomic";
pub const SITE_NAME: &str = "JMComic";
pub const VERSION: &str = "1.0.0";
pub const BASE_URL: &str = "https://jmcomic-zzz.one";
pub const CATALOGUE_PATH: &str = "/albums";
pub const SEARCH_PATH: &str = "/search/photos";
pub const CHAPTERS_FRAGMENT: &str = "chapters";

pub const ALL_HOSTS: &[&str] = &[
    "jmcomic-zzz.one",
    "18comic.ink",
    "jmcomic-zzz.org",
    "18comic.vip",
];

pub const CDN_HOST_LIST: &[&str] = &[
    "cdn-msp.18comic.ink",
    "cdn-msp2.18comic.ink",
    "cdn-msp3.18comic.ink",
    "cdn-msp.jmcomic-zzz.one",
    "cdn-msp2.jmcomic-zzz.one",
    "cdn-msp3.jmcomic-zzz.one",
];

pub const MEDIA_DOMAINS: &[&str] = &[
    "cdn-msp.18comic.ink",
    "cdn-msp2.18comic.ink",
    "cdn-msp3.18comic.ink",
    "cdn-msp.jmcomic-zzz.one",
    "cdn-msp2.jmcomic-zzz.one",
    "cdn-msp3.jmcomic-zzz.one",
    "jmcomic-zzz.org",
    "18comic.vip",
];

pub const CATEGORY_SLUGS: &[&str] = &["doujin", "single", "short", "hanman", "another"];

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ResourceKind {
    Album,
    Photo,
}

impl ResourceKind {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Album => "album",
            Self::Photo => "photo",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ResourceIdentity {
    pub kind: ResourceKind,
    pub id: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParsedUrl<'a> {
    pub host: String,
    pub path: &'a str,
    pub query: Option<&'a str>,
    pub fragment: Option<&'a str>,
}

pub fn parse_strict_https(raw: &str) -> Option<ParsedUrl<'_>> {
    let trimmed = raw.trim();
    if trimmed.len() < 9 || !trimmed[..8].eq_ignore_ascii_case("https://") {
        return None;
    }
    let after_scheme = &trimmed[8..];
    let (without_frag, fragment) = match after_scheme.find('#') {
        Some(idx) => (&after_scheme[..idx], Some(&after_scheme[idx + 1..])),
        None => (after_scheme, None),
    };
    let (without_query, query) = match without_frag.find('?') {
        Some(idx) => (&without_frag[..idx], Some(&without_frag[idx + 1..])),
        None => (without_frag, None),
    };
    let (authority, path) = match without_query.find('/') {
        Some(idx) => (&without_query[..idx], &without_query[idx..]),
        None => (without_query, "/"),
    };
    if authority.is_empty() || authority.contains('@') {
        return None;
    }
    let host = match authority.split_once(':') {
        Some((h, port)) => {
            if port != "443" {
                return None;
            }
            h
        }
        None => authority,
    };
    if host.is_empty() {
        return None;
    }
    Some(ParsedUrl {
        host: host.to_ascii_lowercase(),
        path,
        query,
        fragment,
    })
}

pub fn is_site_host(host: &str) -> bool {
    ALL_HOSTS.iter().any(|h| h.eq_ignore_ascii_case(host))
}

pub fn is_cdn_host(host: &str) -> bool {
    let lower = host.to_ascii_lowercase();
    if CDN_HOST_LIST.iter().any(|h| *h == lower) {
        return true;
    }
    let Some(rest) = lower.strip_prefix("cdn-msp") else {
        return false;
    };
    let digits_end = rest
        .bytes()
        .position(|b| !b.is_ascii_digit())
        .unwrap_or(rest.len());
    let Some(domain) = rest.get(digits_end..).and_then(|s| s.strip_prefix('.')) else {
        return false;
    };
    matches!(
        domain,
        "18comic.ink" | "18comic.vip" | "jmcomic-zzz.one" | "jmcomic-zzz.org"
    )
}

pub fn is_valid_id(id: &str) -> bool {
    let mut bytes = id.bytes();
    let Some(first) = bytes.next() else {
        return false;
    };
    if !matches!(first, b'1'..=b'9') {
        return false;
    }
    bytes.all(|b| b.is_ascii_digit()) && id.parse::<u64>().is_ok()
}

pub fn parse_positive_u32(raw: &str) -> Option<u32> {
    if is_valid_id(raw) {
        raw.parse::<u32>().ok()
    } else {
        None
    }
}

pub fn parse_identity_from_path(path: &str) -> Option<ResourceIdentity> {
    let stripped = path.strip_prefix('/')?;
    let trimmed = stripped.strip_suffix('/').unwrap_or(stripped);
    let mut segs = trimmed.split('/');
    let kind_str = segs.next()?;
    let id = segs.next()?;
    // Allow optional trailing slug segment, reject deeper paths.
    if let Some(slug) = segs.next() {
        if slug.is_empty() || segs.next().is_some() {
            return None;
        }
    }
    if !is_valid_id(id) {
        return None;
    }
    let kind = match kind_str {
        "album" => ResourceKind::Album,
        "photo" => ResourceKind::Photo,
        _ => return None,
    };
    Some(ResourceIdentity {
        kind,
        id: id.to_string(),
    })
}

pub fn parse_identity(raw_url: &str) -> Option<ResourceIdentity> {
    let parsed = parse_strict_https(raw_url)?;
    if !is_site_host(&parsed.host) {
        return None;
    }
    parse_identity_from_path(parsed.path)
}

pub fn canonical_resource_url(kind: ResourceKind, id: &str) -> String {
    format!("{BASE_URL}/{}/{id}", kind.as_str())
}

pub fn build_page_url(chapter_id: &str, page_index: u32) -> String {
    format!("{BASE_URL}/photo/{chapter_id}#{page_index}")
}

pub fn query_param<'a>(query: Option<&'a str>, key: &str) -> Option<&'a str> {
    let q = query?;
    for pair in q.split('&') {
        if let Some((k, v)) = pair.split_once('=') {
            if k == key {
                return Some(v);
            }
        }
    }
    None
}

pub fn validate_media_url(base_url: &str, raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let resolved = host_kit::resolve_url(base_url, trimmed)?;
    let parsed = parse_strict_https(&resolved)?;
    if parsed.fragment.is_some() {
        return None;
    }
    if is_cdn_host(&parsed.host) || is_site_host(&parsed.host) {
        Some(resolved)
    } else {
        None
    }
}

pub fn has_media_ext(filename: &str, allow_dimensions: bool) -> bool {
    let Some((stem, ext)) = filename.rsplit_once('.') else {
        return false;
    };
    let ext_lower = ext.to_ascii_lowercase();
    if !matches!(
        ext_lower.as_str(),
        "jpg" | "jpeg" | "png" | "gif" | "webp" | "avif"
    ) {
        return false;
    }
    if stem.is_empty() {
        return false;
    }
    if stem.bytes().all(|b| b.is_ascii_digit()) {
        return true;
    }
    if allow_dimensions {
        if let Some((id_part, dim_part)) = stem.split_once('_') {
            if let Some((w, h)) = dim_part.split_once('x') {
                return !id_part.is_empty()
                    && !w.is_empty()
                    && !h.is_empty()
                    && id_part.bytes().all(|b| b.is_ascii_digit())
                    && w.bytes().all(|b| b.is_ascii_digit())
                    && h.bytes().all(|b| b.is_ascii_digit());
            }
        }
    }
    false
}

pub fn is_valid_cover_url(url: &str) -> bool {
    let Some(parsed) = parse_strict_https(url) else {
        return false;
    };
    let trimmed = parsed.path.strip_prefix('/').unwrap_or(parsed.path);
    let mut segs = trimmed.split('/');
    let (Some("media"), Some("albums"), Some(file), None) =
        (segs.next(), segs.next(), segs.next(), segs.next())
    else {
        return false;
    };
    has_media_ext(file, true)
}

pub fn sort_to_query_param(sort: &str) -> Option<&'static str> {
    match sort.trim().to_ascii_lowercase().as_str() {
        "newest" | "latest" | "mr" => Some("mr"),
        "views" | "mv" => Some("mv"),
        "likes" | "tf" => Some("tf"),
        "popular" | "mp" => Some("mp"),
        _ => None,
    }
}

pub fn parse_sort_query_param(raw: Option<&str>) -> &'static str {
    match raw.map(|s| s.to_ascii_lowercase()).as_deref() {
        Some("mr") => "mr",
        Some("mv") => "mv",
        Some("tf") => "tf",
        Some("mp") => "mp",
        _ => "",
    }
}

fn filter_value<'a>(req: &'a FeedRequest, key: &str) -> Option<&'a str> {
    req.filters
        .iter()
        .find(|kv| kv.key.eq_ignore_ascii_case(key))
        .map(|kv| kv.value.trim())
        .filter(|v| !v.is_empty())
}

pub fn build_feed_url(req: &FeedRequest) -> Result<String, PluginError> {
    let page = req.page.max(1);
    let query = req.query.as_deref().map(str::trim).unwrap_or("");
    if !query.is_empty() {
        return Ok(build_search_url(req, query, page));
    }

    let candidate_cat = filter_value(req, "category")
        .map(str::to_ascii_lowercase)
        .filter(|s| CATEGORY_SLUGS.contains(&s.as_str()))
        .or_else(|| {
            let sec = req.section_id.trim().to_ascii_lowercase();
            if CATEGORY_SLUGS.contains(&sec.as_str()) {
                Some(sec)
            } else {
                None
            }
        });

    let mut url = format!("{BASE_URL}{CATALOGUE_PATH}");
    if let Some(cat) = candidate_cat {
        url.push('/');
        url.push_str(&cat);
    }
    let default_order = if req.section_id.trim().eq_ignore_ascii_case("popular") {
        "mp"
    } else {
        "mr"
    };
    let order = sort_to_query_param(&req.sort).unwrap_or(default_order);
    url.push_str("?o=");
    url.push_str(order);
    if page > 1 {
        url.push_str("&page=");
        url.push_str(&page.to_string());
    }
    Ok(url)
}

pub fn build_search_url(req: &FeedRequest, query: &str, page: u32) -> String {
    let mut url = format!(
        "{BASE_URL}{SEARCH_PATH}?search_query={}",
        host_kit::encode_query_param(query)
    );
    if let Some(scope) = filter_value(req, "scope") {
        let main_tag = match scope.to_ascii_lowercase().as_str() {
            "author" | "2" => Some("2"),
            "tag" | "3" => Some("3"),
            "character" | "0" => Some("0"),
            _ => None,
        };
        if let Some(val) = main_tag {
            url.push_str("&main_tag=");
            url.push_str(val);
        }
    }
    if let Some(order) = sort_to_query_param(&req.sort) {
        url.push_str("&o=");
        url.push_str(order);
    }
    if page > 1 {
        url.push_str("&page=");
        url.push_str(&page.to_string());
    }
    url
}

pub fn rotate_cdn_host(raw_url: &str, cdn_offset: usize) -> String {
    if cdn_offset == 0 || CDN_HOST_LIST.is_empty() {
        return raw_url.to_string();
    }
    let Some(parsed) = parse_strict_https(raw_url) else {
        return raw_url.to_string();
    };
    let current_idx = CDN_HOST_LIST
        .iter()
        .position(|h| h.eq_ignore_ascii_case(&parsed.host));
    let next_idx = match current_idx {
        Some(idx) => (idx + cdn_offset) % CDN_HOST_LIST.len(),
        None => cdn_offset % CDN_HOST_LIST.len(),
    };
    let next_host = CDN_HOST_LIST[next_idx];
    let mut out = format!("https://{next_host}{}", parsed.path);
    if let Some(q) = parsed.query {
        out.push('?');
        out.push_str(q);
    }
    if let Some(f) = parsed.fragment {
        out.push('#');
        out.push_str(f);
    }
    out
}

pub fn parse_cdn_offset(page_url: &str) -> usize {
    parse_strict_https(page_url)
        .and_then(|p| query_param(p.query, "cdn"))
        .and_then(|v| v.parse::<usize>().ok())
        .unwrap_or(0)
}

pub fn parse_page_fragment(page_url: &str) -> Result<u32, PluginError> {
    let Some(parsed) = parse_strict_https(page_url) else {
        return Err(parse_error(format!("Invalid page URL: {page_url}")));
    };
    match parsed.fragment {
        None | Some("") => Ok(1),
        Some(frag) => parse_positive_u32(frag)
            .ok_or_else(|| parse_error(format!("Invalid page number fragment: #{frag}"))),
    }
}

pub fn bump_reload_url(page_url: &str) -> Option<String> {
    let parsed = parse_strict_https(page_url)?;
    let identity = parse_identity_from_path(parsed.path)?;
    if identity.kind != ResourceKind::Photo || !is_site_host(&parsed.host) {
        return None;
    }
    let next_offset = parse_cdn_offset(page_url).saturating_add(1);
    if next_offset >= CDN_HOST_LIST.len() {
        return None;
    }
    let page_num = parsed.fragment.filter(|f| !f.is_empty()).unwrap_or("1");
    Some(format!(
        "{BASE_URL}/photo/{}?cdn={next_offset}#{page_num}",
        identity.id
    ))
}
