use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::{
    FeedRequest, KvPair, MediaKind, PluginError, PluginErrorCode, ResolvedLink,
};

pub const SITE_ID: &str = "exhentai";
pub const DEFAULT_HOST: &str = "exhentai.org";
pub const BASE_URL: &str = "https://exhentai.org";
pub const ACCOUNT_BUCKET: &str = "ehentai";
pub const MAX_URL_LENGTH: usize = 4096;
pub const ALL_CATEGORIES_MASK: i32 = 1023;

pub const ALLOWED_HOSTS: &[&str] = &["exhentai.org", "forums.e-hentai.org"];
pub const MEDIA_HOSTS: &[&str] = &["ehgt.org", "hath.network"];
const EX_GALLERY_HOSTS: &[&str] = &["exhentai.org", "www.exhentai.org"];
const EX_THUMB_MIRROR_HOSTS: &[&str] = &["exhentai.org", "www.exhentai.org", "s.exhentai.org"];

const CATEGORY_MAP: &[(&str, &str, &str)] = &[
    ("2", "同人志", "doujinshi"),
    ("4", "漫画", "manga"),
    ("8", "画师 CG", "artist cg"),
    ("8", "画师 CG", "artistcg"),
    ("16", "游戏 CG", "game cg"),
    ("16", "游戏 CG", "gamecg"),
    ("512", "西方作品", "western"),
    ("256", "非成人", "non-h"),
    ("32", "图集", "image set"),
    ("32", "图集", "imageset"),
    ("64", "Cosplay", "cosplay"),
    ("128", "真人", "asian porn"),
    ("1", "其他", "misc"),
];

pub fn split_url(raw: &str) -> Option<(String, String, String, String)> {
    let trimmed = raw.trim();
    let (scheme, rest) = trimmed.split_once("://")?;
    let scheme_lower = scheme.to_ascii_lowercase();
    if scheme_lower != "http" && scheme_lower != "https" {
        return None;
    }
    let no_frag = rest.split('#').next().unwrap_or(rest);
    let authority_end = no_frag.find(['/', '?']).unwrap_or(no_frag.len());
    let authority = &no_frag[..authority_end];
    let host_port = authority.rsplit('@').next().unwrap_or(authority);
    let host = host_port.split(':').next().unwrap_or(host_port).to_ascii_lowercase();
    if host.is_empty() {
        return None;
    }
    let tail = &no_frag[authority_end..];
    let (path, query) = match tail.find('?') {
        Some(idx) => (&tail[..idx], &tail[idx + 1..]),
        None => (tail, ""),
    };
    let normalized_path = if path.is_empty() { "/" } else { path };
    Some((scheme_lower, host, normalized_path.to_string(), query.to_string()))
}

pub fn matches_auth_host(host: &str) -> bool {
    let lower = host.trim().to_ascii_lowercase();
    ALLOWED_HOSTS.contains(&lower.as_str())
}

pub fn matches_ex_host(host: &str) -> bool {
    let lower = host.trim().to_ascii_lowercase();
    EX_GALLERY_HOSTS.contains(&lower.as_str())
}

pub fn parse_gallery_path(path: &str) -> Option<(String, String)> {
    let mut segs = path.trim_matches('/').split('/');
    let (first, gid, token) = (segs.next()?, segs.next()?, segs.next()?);
    if first != "g" || segs.next().is_some() {
        return None;
    }
    if gid.is_empty() || !gid.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    if token.is_empty() || !token.bytes().all(|b| b.is_ascii_hexdigit()) {
        return None;
    }
    Some((gid.to_string(), token.to_ascii_lowercase()))
}

pub fn parse_image_path(path: &str) -> Option<(String, String, u32)> {
    let mut segs = path.trim_matches('/').split('/');
    let (first, ptoken, tail) = (segs.next()?, segs.next()?, segs.next()?);
    if first != "s" || segs.next().is_some() {
        return None;
    }
    if ptoken.is_empty() || !ptoken.bytes().all(|b| b.is_ascii_hexdigit()) {
        return None;
    }
    let (gid, page_str) = tail.split_once('-')?;
    if gid.is_empty() || !gid.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    let page = page_str.parse::<u32>().ok().filter(|&p| p > 0)?;
    Some((ptoken.to_ascii_lowercase(), gid.to_string(), page))
}

pub fn canonical_gallery_url(raw: &str) -> Option<(String, String, String)> {
    let (scheme, host, path, _) = split_url(raw)?;
    if scheme != "https" || !matches_ex_host(&host) {
        return None;
    }
    let (gid, token) = parse_gallery_path(&path)?;
    Some((
        gid.clone(),
        token.clone(),
        format!("https://{DEFAULT_HOST}/g/{gid}/{token}/"),
    ))
}

pub fn canonical_gallery_from_target(target_id: &str) -> Option<(String, String, String)> {
    let trimmed = target_id.trim();
    if trimmed.starts_with("http://") || trimmed.starts_with("https://") {
        let (_, host, path, _) = split_url(trimmed)?;
        if !matches_ex_host(&host) {
            return None;
        }
        let (gid, token) = parse_gallery_path(&path)?;
        return Some((
            gid.clone(),
            token.clone(),
            format!("https://{DEFAULT_HOST}/g/{gid}/{token}/"),
        ));
    }
    let path_like = if trimmed.starts_with('/') {
        trimmed.to_string()
    } else if trimmed.starts_with("g/") {
        format!("/{trimmed}")
    } else {
        format!("/g/{trimmed}")
    };
    let (gid, token) = parse_gallery_path(&path_like)?;
    Some((
        gid.clone(),
        token.clone(),
        format!("https://{DEFAULT_HOST}/g/{gid}/{token}/"),
    ))
}

pub fn extract_page_index(raw: &str) -> Option<u32> {
    let (scheme, host, path, _) = split_url(raw)?;
    if scheme != "https" || !matches_ex_host(&host) {
        return None;
    }
    Some(parse_image_path(&path)?.2)
}

pub fn resolve_https(raw: &str, base_url: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let resolved = host_kit::resolve_url(base_url, trimmed)
        .unwrap_or_else(|| host_kit::normalize_url(trimmed));
    let decoded = host_kit::decode_html_entities(&resolved);
    if decoded.starts_with("https://") {
        decoded
    } else if let Some(rest) = decoded.strip_prefix("http://") {
        format!("https://{rest}")
    } else {
        String::new()
    }
}

pub fn normalize_thumb_url(raw: &str, base_url: &str) -> String {
    let resolved = resolve_https(raw, base_url);
    if resolved.is_empty() {
        return String::new();
    }
    let Some((_, host, path, query)) = split_url(&resolved) else {
        return String::new();
    };
    if EX_THUMB_MIRROR_HOSTS.contains(&host.as_str()) {
        if let Some(suffix) = path.strip_prefix("/t/") {
            if !suffix.is_empty() {
                return if query.is_empty() {
                    format!("https://ehgt.org/{suffix}")
                } else {
                    format!("https://ehgt.org/{suffix}?{query}")
                };
            }
        }
    }
    resolved
}

pub fn resolve_link(raw_url: &str) -> Option<ResolvedLink> {
    let (_, host, path, _) = split_url(raw_url)?;
    if !matches_ex_host(&host) {
        return None;
    }
    if let Some((gid, token)) = parse_gallery_path(&path) {
        return Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Comic,
            target_id: format!("{gid}/{token}"),
            canonical_url: format!("https://{DEFAULT_HOST}/g/{gid}/{token}/"),
        });
    }
    if let Some((ptoken, gid, page)) = parse_image_path(&path) {
        return Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Comic,
            target_id: gid.clone(),
            canonical_url: format!("https://{DEFAULT_HOST}/s/{ptoken}/{gid}-{page}"),
        });
    }
    None
}

pub fn resolve_category_bit(raw: &str) -> Option<&'static str> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let lower = trimmed.to_ascii_lowercase();
    CATEGORY_MAP
        .iter()
        .find(|&&(bit, zh, alias)| trimmed == bit || zh.eq_ignore_ascii_case(trimmed) || lower == alias)
        .map(|&(bit, _, _)| bit)
}

pub fn parse_query_params(query: &str) -> Vec<(String, String)> {
    query
        .split('&')
        .filter(|p| !p.is_empty())
        .map(|part| {
            let (k, v) = part.split_once('=').unwrap_or((part, ""));
            (
                host_kit::decode_url_component(k),
                host_kit::decode_url_component(v),
            )
        })
        .collect()
}

pub fn upsert_query_param(raw_url: &str, key: &str, value: &str) -> String {
    let no_frag = host_kit::strip_fragment(raw_url);
    let (base, query) = no_frag.split_once('?').unwrap_or((no_frag.as_str(), ""));
    let mut params = parse_query_params(query);
    if let Some(existing) = params.iter_mut().find(|(k, _)| k.eq_ignore_ascii_case(key)) {
        existing.1 = value.to_string();
    } else {
        params.push((key.to_string(), value.to_string()));
    }
    let encoded = params
        .iter()
        .map(|(k, v)| {
            format!(
                "{}={}",
                host_kit::encode_query_param(k),
                host_kit::encode_query_param(v)
            )
        })
        .collect::<Vec<_>>()
        .join("&");
    if encoded.is_empty() {
        base.to_string()
    } else {
        format!("{base}?{encoded}")
    }
}

pub fn compact_cursor_url(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let candidate = if trimmed.len() <= MAX_URL_LENGTH {
        trimmed.to_string()
    } else {
        let (base, query) = trimmed.split_once('?').unwrap_or((trimmed, ""));
        let kept: Vec<&str> = query
            .split('&')
            .filter(|p| !p.is_empty() && !p.to_ascii_lowercase().starts_with("f_search="))
            .collect();
        if kept.is_empty() {
            base.to_string()
        } else {
            format!("{base}?{}", kept.join("&"))
        }
    };
    let (scheme, host, _, _) = split_url(&candidate)?;
    if scheme != "https" || !matches_ex_host(&host) {
        return None;
    }
    Some(candidate)
}

pub fn extract_next_cursor(html: &str, base_url: &str) -> Option<String> {
    for selector in ["a#dnext[href]", "a#unext[href]"] {
        if let Some(href) = host_kit::html_select_first_attr(html, selector, "href") {
            let resolved = resolve_https(&href, base_url);
            if let Some(cursor) = compact_cursor_url(&resolved) {
                if cursor != base_url {
                    return Some(cursor);
                }
            }
        }
    }
    None
}

fn filter_value<'a>(filters: &'a [KvPair], key: &str) -> Option<&'a str> {
    filters
        .iter()
        .find(|kv| kv.key.eq_ignore_ascii_case(key))
        .map(|kv| kv.value.trim())
        .filter(|v| !v.is_empty())
}

pub fn build_feed_url(req: &FeedRequest) -> Result<String, PluginError> {
    let section = req.section_id.trim();
    if section.eq_ignore_ascii_case("mytags") {
        return Err(PluginError {
            code: PluginErrorCode::Unsupported,
            detail: "Manage ExHentai tag settings on the website (/mytags)".to_string(),
            retry_after_secs: None,
        });
    }
    if let Some(cursor_raw) = filter_value(&req.filters, "cursor")
        .or_else(|| filter_value(&req.filters, "next"))
    {
        if let Some(cursor) = compact_cursor_url(cursor_raw) {
            return Ok(upsert_query_param(&cursor, "inline_set", "dm_l"));
        }
        return Err(PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid ExHentai cursor URL: {cursor_raw}"),
            retry_after_secs: None,
        });
    }

    let is_popular = section.eq_ignore_ascii_case("popular")
        || (req.sort.eq_ignore_ascii_case("popular")
            && req.query.as_deref().unwrap_or("").trim().is_empty()
            && filter_value(&req.filters, "category").is_none());

    let mut url = match section.to_ascii_lowercase().as_str() {
        "toplist" => format!("{BASE_URL}/toplist.php?tl=13"),
        "watched" => format!("{BASE_URL}/watched"),
        "favorites" => format!("{BASE_URL}/favorites.php"),
        _ if is_popular => format!("{BASE_URL}/popular"),
        _ => format!("{BASE_URL}/"),
    };

    if let Some(bit) = filter_value(&req.filters, "category")
        .and_then(resolve_category_bit)
        .or_else(|| resolve_category_bit(section))
        .and_then(|s| s.parse::<i32>().ok())
    {
        url = upsert_query_param(&url, "f_cats", &(ALL_CATEGORIES_MASK ^ bit).to_string());
    }

    let mut terms = Vec::new();
    if let Some(q) = req.query.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        terms.push(q.to_string());
    }
    match req.language.trim().to_ascii_lowercase().as_str() {
        "zh" | "zh-cn" | "zh-tw" | "chinese" | "cn" => {
            terms.push("language:chinese$".to_string());
            url = upsert_query_param(&url, "f_sfl", "on");
        }
        "en" | "english" => {
            terms.push("language:english$".to_string());
            url = upsert_query_param(&url, "f_sfl", "on");
        }
        "ja" | "jp" | "japanese" => {
            terms.push("language:japanese$".to_string());
            url = upsert_query_param(&url, "f_sfl", "on");
        }
        _ => {}
    }
    if !terms.is_empty() {
        url = upsert_query_param(&url, "f_search", &terms.join(" "));
    }
    if req.page > 1 {
        url = upsert_query_param(&url, "page", &(req.page - 1).to_string());
    }
    Ok(upsert_query_param(&url, "inline_set", "dm_l"))
}

pub fn reload_url_on_error(page_url: &str, status_code: u16) -> Option<String> {
    if !matches!(status_code, 403 | 404 | 410 | 502 | 503 | 504) {
        return None;
    }
    let (_, host, path, query) = split_url(page_url)?;
    if !matches_ex_host(&host) || parse_image_path(&path).is_none() {
        return None;
    }
    if parse_query_params(&query)
        .iter()
        .any(|(k, v)| k.eq_ignore_ascii_case("nl") && v.eq_ignore_ascii_case("reload"))
    {
        return None;
    }
    Some(upsert_query_param(page_url, "nl", "reload"))
}
