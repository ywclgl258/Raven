use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::{
    FeedRequest, KvPair, MediaKind, PluginError, PluginErrorCode, ResolvedLink,
};

pub const SITE_ID: &str = "ehentai";
pub const DEFAULT_HOST: &str = "e-hentai.org";
pub const BASE_URL: &str = "https://e-hentai.org";
pub const MAX_URL_LENGTH: usize = 4096;
pub const ALL_CATEGORIES_MASK: i32 = 1023;

pub const ALLOWED_HOSTS: &[&str] = &[
    "e-hentai.org",
    "www.e-hentai.org",
    "forums.e-hentai.org",
];
pub const MEDIA_HOSTS: &[&str] = &["ehgt.org", "hath.network"];
const EH_GALLERY_HOSTS: &[&str] = &["e-hentai.org", "www.e-hentai.org"];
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

const EH_SEARCH_NAMESPACES: &[&str] = &[
    "artist",
    "group",
    "cosplayer",
    "character",
    "female",
    "male",
    "mixed",
    "other",
    "parody",
    "reclass",
    "language",
    "studio",
    "circle",
    "uploader",
    "tag",
    "category",
    "pages",
    "rating",
];

/// Split a raw URL into `(scheme_lower, host_lower, path, query)`.
pub fn split_url(raw: &str) -> Option<(String, String, String, String)> {
    let trimmed = raw.trim();
    let scheme_end = trimmed.find("://")?;
    let scheme = trimmed[..scheme_end].to_ascii_lowercase();
    if scheme != "http" && scheme != "https" {
        return None;
    }
    let rest = &trimmed[scheme_end + 3..];
    let rest_no_frag = rest.split('#').next().unwrap_or(rest);
    let authority_end = rest_no_frag.find(['/', '?']).unwrap_or(rest_no_frag.len());
    let authority = &rest_no_frag[..authority_end];
    // Strip optional userinfo and port.
    let host_port = authority.rsplit('@').next().unwrap_or(authority);
    let host = host_port
        .split(':')
        .next()
        .unwrap_or(host_port)
        .to_ascii_lowercase();
    if host.is_empty() {
        return None;
    }
    let path_and_query = &rest_no_frag[authority_end..];
    let (path, query) = match path_and_query.find('?') {
        Some(idx) => (&path_and_query[..idx], &path_and_query[idx + 1..]),
        None => (path_and_query, ""),
    };
    let normalized_path = if path.is_empty() {
        "/".to_string()
    } else {
        path.to_string()
    };
    Some((scheme, host, normalized_path, query.to_string()))
}

pub fn matches_auth_host(host: &str) -> bool {
    let lower = host.trim().to_ascii_lowercase();
    ALLOWED_HOSTS.iter().any(|h| *h == lower)
}

pub fn matches_eh_host(host: &str) -> bool {
    let lower = host.trim().to_ascii_lowercase();
    EH_GALLERY_HOSTS.iter().any(|h| *h == lower)
}

pub fn parse_gallery_path(path: &str) -> Option<(String, String)> {
    let mut segs = path.trim_matches('/').split('/');
    let first = segs.next()?;
    let gid = segs.next()?;
    let token = segs.next()?;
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
    let first = segs.next()?;
    let ptoken = segs.next()?;
    let tail = segs.next()?;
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
    let page = page_str.parse::<u32>().ok()?;
    if page == 0 {
        return None;
    }
    Some((ptoken.to_ascii_lowercase(), gid.to_string(), page))
}

pub fn canonical_gallery_url(raw: &str) -> Option<(String, String, String)> {
    let (scheme, host, path, _) = split_url(raw)?;
    if scheme != "https" || !matches_eh_host(&host) {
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
        if !matches_eh_host(&host) {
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
    if scheme != "https" || !matches_eh_host(&host) {
        return None;
    }
    let (_, _, page) = parse_image_path(&path)?;
    Some(page)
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

/// Rewrites ExHentai `/t/` thumbnail paths to the public `ehgt.org` mirror so
/// unauthenticated image transports can load them (matching v1 `ehNormalizeThumbUrl`).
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
    if !matches_eh_host(&host) {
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
    for &(bit, zh_label, alias) in CATEGORY_MAP {
        if trimmed == bit || zh_label.eq_ignore_ascii_case(trimmed) || lower == alias {
            return Some(bit);
        }
    }
    None
}

pub fn compute_f_cats(bit: i32) -> i32 {
    ALL_CATEGORIES_MASK ^ bit
}

pub fn parse_query_params(query: &str) -> Vec<(String, String)> {
    let mut out = Vec::new();
    for part in query.split('&') {
        if part.is_empty() {
            continue;
        }
        let (k, v) = match part.split_once('=') {
            Some((k, v)) => (k, v),
            None => (part, ""),
        };
        out.push((
            host_kit::decode_url_component(k),
            host_kit::decode_url_component(v),
        ));
    }
    out
}

pub fn upsert_query_param(raw_url: &str, key: &str, value: &str) -> String {
    let base_no_frag = host_kit::strip_fragment(raw_url);
    let (base, query) = match base_no_frag.split_once('?') {
        Some((b, q)) => (b, q),
        None => (base_no_frag.as_str(), ""),
    };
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
        let (base, query) = match trimmed.split_once('?') {
            Some((b, q)) => (b, q),
            None => (trimmed, ""),
        };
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
    if scheme != "https" || !matches_eh_host(&host) {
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
    let ptt_anchors = host_kit::html_select_html(html, ".ptt a[href]");
    if let Some(last_html) = ptt_anchors.last() {
        let text = host_kit::html_select_first_text(last_html, "a").unwrap_or_default();
        if text.contains('>') {
            if let Some(href) = host_kit::html_select_first_attr(last_html, "a", "href") {
                let resolved = resolve_https(&href, base_url);
                if let Some(cursor) = compact_cursor_url(&resolved) {
                    if cursor != base_url {
                        return Some(cursor);
                    }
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

fn language_terms(lang: &str) -> Vec<String> {
    let lower = lang.trim().to_ascii_lowercase();
    let keys: &[&str] = match lower.as_str() {
        "" | "all" => return Vec::new(),
        "zh" | "zh-cn" | "zh-tw" | "chinese" | "cn" => &["chinese"],
        "en" | "english" => &["english"],
        "ja" | "jp" | "japanese" => &["japanese"],
        "ko" | "kr" | "korean" => &["korean"],
        other => {
            return vec![format!("language:{other}$")];
        }
    };
    let prefix = if keys.len() > 1 { "~" } else { "" };
    keys.iter().map(|k| format!("{prefix}language:{k}$")).collect()
}

fn format_search_tag(raw: &str, exclude: bool) -> Option<String> {
    let trimmed = raw.trim();
    let cleaned = if exclude {
        trimmed.strip_prefix('-').unwrap_or(trimmed).trim()
    } else {
        trimmed
    };
    if cleaned.is_empty() {
        return None;
    }
    if !exclude && cleaned.contains('"') {
        return Some(cleaned.to_string());
    }
    let (ns, raw_val) = match cleaned.split_once(':') {
        Some((cand, rest)) if !cand.is_empty() && !rest.is_empty() => {
            let lower = cand.trim().to_ascii_lowercase();
            if EH_SEARCH_NAMESPACES.contains(&lower.as_str()) {
                (lower, rest.trim())
            } else {
                (String::new(), cleaned)
            }
        }
        _ => (String::new(), cleaned),
    };
    let unquoted = raw_val
        .strip_prefix('"')
        .and_then(|s| s.strip_suffix('"'))
        .unwrap_or(raw_val)
        .trim();
    if unquoted.is_empty() {
        return None;
    }
    let value = if exclude && !unquoted.ends_with('$') {
        let normalized = unquoted
            .split(|c: char| c == '_' || c.is_whitespace())
            .filter(|s| !s.is_empty())
            .collect::<Vec<_>>()
            .join(" ");
        if normalized.is_empty() {
            return None;
        }
        format!("{normalized}$")
    } else {
        unquoted.to_string()
    };
    let needs_quote = value.chars().any(char::is_whitespace) || value.contains(':');
    let formatted = if needs_quote {
        format!("\"{value}\"")
    } else {
        value
    };
    let prefix = if exclude { "-" } else { "" };
    if ns.is_empty() {
        Some(format!("{prefix}{formatted}"))
    } else {
        Some(format!("{prefix}{ns}:{formatted}"))
    }
}

fn build_primary_query(req: &FeedRequest) -> String {
    let query = req.query.as_deref().unwrap_or("").trim();
    if query.is_empty() {
        return String::new();
    }
    let scope = filter_value(&req.filters, "scope")
        .unwrap_or("")
        .to_ascii_lowercase();
    match scope.as_str() {
        "author" => {
            let lower = query.to_ascii_lowercase();
            if lower.starts_with("artist:")
                || lower.starts_with("group:")
                || lower.starts_with("uploader:")
            {
                format_search_tag(query, false).unwrap_or_else(|| query.to_string())
            } else {
                format!("artist:\"{}\"", query.replace('"', "\\\""))
            }
        }
        "tag" => format_search_tag(query, false).unwrap_or_else(|| query.to_string()),
        "character" => {
            let has_ns = query
                .split_once(':')
                .map(|(ns, _)| EH_SEARCH_NAMESPACES.contains(&ns.trim().to_ascii_lowercase().as_str()))
                .unwrap_or(false);
            let formatted = format_search_tag(query, false).unwrap_or_else(|| query.to_string());
            if has_ns {
                formatted
            } else {
                format!("character:{formatted}")
            }
        }
        _ => query.to_string(),
    }
}

pub fn build_feed_url(req: &FeedRequest, allow_tag_exclusions: bool) -> Result<String, PluginError> {
    let section = req.section_id.trim();
    if section.eq_ignore_ascii_case("mytags") {
        return Err(PluginError {
            code: PluginErrorCode::Unsupported,
            detail: "Manage E-Hentai tag settings on the website (/mytags)".to_string(),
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
            detail: format!("Invalid E-Hentai cursor URL: {cursor_raw}"),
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

    if section.eq_ignore_ascii_case("favorites") {
        if let Some(cat) = filter_value(&req.filters, "category") {
            if let Some(fav_idx) = cat.strip_prefix("favcat-") {
                if fav_idx.len() == 1 && fav_idx.bytes().all(|b| b.is_ascii_digit()) {
                    url = upsert_query_param(&url, "favcat", fav_idx);
                }
            }
        }
    }

    let cat_bit = filter_value(&req.filters, "category")
        .and_then(resolve_category_bit)
        .or_else(|| resolve_category_bit(section));
    if let Some(bit_str) = cat_bit {
        if let Ok(bit) = bit_str.parse::<i32>() {
            url = upsert_query_param(&url, "f_cats", &compute_f_cats(bit).to_string());
        }
    }

    let mut terms = Vec::new();
    let primary = build_primary_query(req);
    if !primary.is_empty() {
        terms.push(primary);
    }
    let lang_terms = language_terms(&req.language);
    let has_lang_filter = !lang_terms.is_empty();
    terms.extend(lang_terms);

    let mut adv_search = false;
    if let Some(include_raw) = filter_value(&req.filters, "include_tags") {
        for part in include_raw.split(',') {
            if let Some(term) = format_search_tag(part, false) {
                terms.push(term);
                adv_search = true;
            }
        }
    }
    if allow_tag_exclusions && !is_popular && section != "toplist" && section != "watched" && section != "favorites" {
        if let Some(exclude_raw) = filter_value(&req.filters, "exclude_tags") {
            for part in exclude_raw.split(',') {
                if let Some(term) = format_search_tag(part, true) {
                    terms.push(term);
                    adv_search = true;
                }
            }
        }
    }

    let mut deduped = Vec::new();
    for term in terms {
        let t = term.trim();
        if !t.is_empty() && !deduped.iter().any(|existing: &String| existing == t) {
            deduped.push(t.to_string());
        }
    }
    if !deduped.is_empty() {
        url = upsert_query_param(&url, "f_search", &deduped.join(" "));
    }
    if has_lang_filter {
        url = upsert_query_param(&url, "f_sfl", "on");
    }

    if let Some(min_p) = filter_value(&req.filters, "min_pages").and_then(|v| v.parse::<u32>().ok()) {
        if min_p > 0 {
            url = upsert_query_param(&url, "f_spf", &min_p.to_string());
            adv_search = true;
        }
    }
    if let Some(max_p) = filter_value(&req.filters, "max_pages").and_then(|v| v.parse::<u32>().ok()) {
        if max_p > 0 {
            url = upsert_query_param(&url, "f_spt", &max_p.to_string());
            adv_search = true;
        }
    }
    if let Some(min_r) = filter_value(&req.filters, "min_rating").and_then(|v| v.parse::<u32>().ok()) {
        if (1..=5).contains(&min_r) {
            url = upsert_query_param(&url, "f_sr", "on");
            url = upsert_query_param(&url, "f_srdd", &min_r.to_string());
            adv_search = true;
        }
    }
    if adv_search {
        url = upsert_query_param(&url, "advsearch", "1");
    }

    if req.page > 1 {
        url = upsert_query_param(&url, "page", &(req.page - 1).to_string());
    }
    url = upsert_query_param(&url, "inline_set", "dm_l");
    Ok(url)
}

/// Stateless `?nl=reload` fallback on retryable image/page errors.
pub fn reload_url_on_error(page_url: &str, status_code: u16) -> Option<String> {
    if !matches!(status_code, 403 | 404 | 410 | 502 | 503 | 504) {
        return None;
    }
    let (_, host, path, query) = split_url(page_url)?;
    if !matches_eh_host(&host) || parse_image_path(&path).is_none() {
        return None;
    }
    let already_reload = parse_query_params(&query)
        .iter()
        .any(|(k, v)| k.eq_ignore_ascii_case("nl") && v.eq_ignore_ascii_case("reload"));
    if already_reload {
        return None;
    }
    Some(upsert_query_param(page_url, "nl", "reload"))
}
