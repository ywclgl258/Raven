//! Guest-side WIT v1.0 adapter shared by Raven WASM site plugins (WP-2.2).

pub use raven_shared_engine;

wit_bindgen::generate!({
    path: "../../wit",
    world: "site-world",
    pub_export_macro: true,
    export_macro_name: "export_raven_plugin",
});

pub use raven::plugin::types::{
    AuthMode, AuthSessionInfo, CapabilityFlags, CommentItem, CommentPage, DirectoryEntry,
    DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo, GalleryPageRef,
    HomeFeed, HomeSection, HttpRequest, HttpResponse, KvPair, MediaCard, MediaKind,
    NovelChapterContent, NovelChapterRef, NovelDetail, NovelVolume, PacingPolicy, PluginError,
    PluginErrorCode, ResolvedLink, SeriesChapterRef, SeriesDetail, SiteDescriptor, StripSlice,
    SubtitleTrack, UnwrappedMedia, VideoDetail, VideoStream,
};

use raven_shared_engine::{
    KitOps, ParsedCard, ParsedChapter, ParsedStream, ParsedStripSlice, ParsedSubtitle,
};

/// Zero-overhead `KitOps` bridge forwarding directly to the host's WIT `host-kit` imports.
#[derive(Debug, Default, Clone, Copy)]
pub struct WitHostKit;

impl KitOps for WitHostKit {
    fn normalize_url(&self, raw: &str) -> String {
        raven::plugin::host_kit::normalize_url(raw)
    }
    fn resolve_url(&self, base: &str, relative: &str) -> Option<String> {
        raven::plugin::host_kit::resolve_url(base, relative)
    }
    fn clean_text(&self, raw: &str) -> String {
        raven::plugin::host_kit::clean_text(raw)
    }
    fn decode_html_entities(&self, raw: &str) -> String {
        raven::plugin::host_kit::decode_html_entities(raw)
    }
    fn deduplicate_image_ext(&self, raw: &str) -> String {
        raven::plugin::host_kit::deduplicate_image_ext(raw)
    }
    fn strip_fragment(&self, raw: &str) -> String {
        raven::plugin::host_kit::strip_fragment(raw)
    }
    fn html_select_text(&self, html: &str, selector: &str) -> Vec<String> {
        raven::plugin::host_kit::html_select_text(html, selector)
    }
    fn html_select_attr(&self, html: &str, selector: &str, attr: &str) -> Vec<String> {
        raven::plugin::host_kit::html_select_attr(html, selector, attr)
    }
    fn html_select_html(&self, html: &str, selector: &str) -> Vec<String> {
        raven::plugin::host_kit::html_select_html(html, selector)
    }
    fn html_select_first_text(&self, html: &str, selector: &str) -> Option<String> {
        raven::plugin::host_kit::html_select_first_text(html, selector)
    }
    fn html_select_first_attr(&self, html: &str, selector: &str, attr: &str) -> Option<String> {
        raven::plugin::host_kit::html_select_first_attr(html, selector, attr)
    }
    fn regex_find(&self, pattern: &str, input: &str, group: u32) -> Option<String> {
        raven::plugin::host_kit::regex_find(pattern, input, group)
    }
    fn regex_find_all(&self, pattern: &str, input: &str, group: u32) -> Vec<String> {
        raven::plugin::host_kit::regex_find_all(pattern, input, group)
    }
    fn base62_unpack_all(&self, html: &str) -> Vec<String> {
        raven::plugin::host_kit::base62_unpack_all(html)
    }
    fn js_extract_brace_object(&self, source: &str, marker: &str) -> Option<String> {
        raven::plugin::host_kit::js_extract_brace_object(source, marker)
    }
    fn js_extract_string_var(&self, source: &str, var_name: &str) -> Option<String> {
        raven::plugin::host_kit::js_extract_string_var(source, var_name)
    }
    fn json_get_string(&self, json: &str, path: &str) -> Option<String> {
        raven::plugin::host_kit::json_get_string(json, path)
    }
    fn json_get_i64(&self, json: &str, path: &str) -> Option<i64> {
        raven::plugin::host_kit::json_get_i64(json, path)
    }
    fn json_get_array(&self, json: &str, path: &str) -> Vec<String> {
        raven::plugin::host_kit::json_get_array(json, path)
    }
    fn md5_hex(&self, input: &str) -> String {
        raven::plugin::host_kit::md5_hex(input)
    }
}

pub fn unsupported_error(op: &str) -> PluginError {
    PluginError {
        code: PluginErrorCode::Unsupported,
        detail: format!("Operation not supported: {op}"),
        retry_after_secs: None,
    }
}

pub fn parse_error(detail: impl Into<String>) -> PluginError {
    PluginError {
        code: PluginErrorCode::ParseFailed,
        detail: detail.into(),
        retry_after_secs: None,
    }
}

pub fn http_get_text(url: &str, headers: Vec<KvPair>, profile: &str) -> Result<String, PluginError> {
    let resp = raven::plugin::host_http::send(&HttpRequest {
        method: "GET".to_string(),
        url: url.to_string(),
        headers,
        body: None,
        profile: profile.to_string(),
        timeout_ms: Some(15_000),
    })?;
    Ok(String::from_utf8_lossy(&resp.body).into_owned())
}

pub fn session_get(key: &str) -> Option<String> {
    raven::plugin::host_session::get_secret(key)
}

pub fn session_put(key: &str, value: &str) -> Result<(), PluginError> {
    raven::plugin::host_session::put_secret(key, value)
}

pub fn into_wit_media_card(card: ParsedCard, kind: MediaKind) -> MediaCard {
    MediaCard {
        site_id: card.site_id,
        id: card.id,
        title: card.title,
        url: card.url,
        cover_url: card.cover_url,
        kind,
        subtitle: card.subtitle,
        duration_seconds: card.duration_seconds,
        page_count: card.page_count,
        tags: card.tags,
        extra: Vec::new(),
    }
}

pub fn into_wit_video_stream(stream: ParsedStream, headers: Vec<KvPair>) -> VideoStream {
    VideoStream {
        label: stream.label,
        url: stream.url,
        quality_height: stream.quality_height,
        mime_type: stream.mime_type,
        is_hls: stream.is_hls,
        headers,
    }
}

pub fn into_wit_subtitle(sub: ParsedSubtitle) -> SubtitleTrack {
    SubtitleTrack {
        label: sub.label,
        language: sub.language,
        url: sub.url,
        mime_type: sub.mime_type,
    }
}

pub fn into_wit_series_chapter(ch: ParsedChapter) -> SeriesChapterRef {
    SeriesChapterRef {
        id: ch.id,
        title: ch.title,
        url: ch.url,
        order: ch.order,
        updated_label: ch.updated_label,
    }
}

pub fn into_wit_strip_slice(slice: ParsedStripSlice) -> StripSlice {
    StripSlice {
        source_top: slice.source_top,
        destination_top: slice.destination_top,
        height: slice.height,
    }
}

/// Checks whether `url`'s host matches (or is a subdomain of) any entry in `allowed_hosts`.
pub fn host_matches(url: &str, allowed_hosts: &[&str]) -> bool {
    let trimmed = url.trim();
    let rest = if let Some(r) = trimmed.strip_prefix("https://") {
        r
    } else if let Some(r) = trimmed.strip_prefix("http://") {
        r
    } else {
        return false;
    };
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    let host = authority
        .rsplit('@')
        .next()
        .unwrap_or(authority)
        .split(':')
        .next()
        .unwrap_or("")
        .to_ascii_lowercase();
    if host.is_empty() {
        return false;
    }
    allowed_hosts.iter().any(|allowed| {
        host == *allowed
            || (host.len() > allowed.len()
                && host.ends_with(allowed)
                && host.as_bytes()[host.len() - allowed.len() - 1] == b'.')
    })
}

/// Returns the URL path component without scheme, authority, query, or fragment.
pub fn url_path(url: &str) -> &str {
    let trimmed = url.trim();
    let rest = trimmed
        .strip_prefix("https://")
        .or_else(|| trimmed.strip_prefix("http://"))
        .unwrap_or(trimmed);
    let after_host = match rest.find('/') {
        Some(idx) => &rest[idx..],
        None => "/",
    };
    after_host.split(['?', '#']).next().unwrap_or("/")
}

/// Returns the last non-empty path segment of `url` (stripped of query/fragment).
pub fn last_path_segment(url: &str) -> String {
    url_path(url)
        .trim_end_matches('/')
        .rsplit('/')
        .find(|s| !s.is_empty())
        .unwrap_or("")
        .to_string()
}

/// Standard `Referer: <base_url>/` header list.
pub fn referer_header(base_url: &str) -> Vec<KvPair> {
    vec![KvPair {
        key: "Referer".to_string(),
        value: format!("{}/", base_url.trim_end_matches('/')),
    }]
}

/// Sends a POST request with JSON body via `host-http` and returns UTF-8 text.
pub fn http_post_json(
    url: &str,
    body_json: &str,
    mut headers: Vec<KvPair>,
    profile: &str,
) -> Result<String, PluginError> {
    if !headers
        .iter()
        .any(|h| h.key.eq_ignore_ascii_case("content-type"))
    {
        headers.push(KvPair {
            key: "Content-Type".to_string(),
            value: "application/json".to_string(),
        });
    }
    let resp = raven::plugin::host_http::send(&HttpRequest {
        method: "POST".to_string(),
        url: url.to_string(),
        headers,
        body: Some(body_json.as_bytes().to_vec()),
        profile: profile.to_string(),
        timeout_ms: Some(15_000),
    })?;
    Ok(String::from_utf8_lossy(&resp.body).into_owned())
}

/// Builds a WordPress photo [GalleryDetail] directly from `raven_shared_engine::wordpress`.
pub fn build_wp_gallery_detail(
    kit: &WitHostKit,
    cfg: &raven_shared_engine::WordPressSiteConfig<'_>,
    url: &str,
    html: &str,
) -> GalleryDetail {
    let parsed = raven_shared_engine::parse_wp_gallery_pages(kit, cfg, html, url);
    let title = kit
        .html_select_first_text(html, "h1.entry-title, h1")
        .map(|t| kit.clean_text(&kit.decode_html_entities(&t)))
        .filter(|t| !t.is_empty())
        .unwrap_or_else(|| last_path_segment(url));
    let cover_url = parsed.image_urls.first().cloned().unwrap_or_default();
    let tags = raven_shared_engine::parse_wp_tags(kit, html, "a[rel=\"tag\"], .tags a, .tagcloud a");
    let pages: Vec<GalleryPageRef> = parsed
        .image_urls
        .iter()
        .enumerate()
        .map(|(i, img)| GalleryPageRef {
            index: i as u32,
            page_url: img.clone(),
            thumbnail_url: Some(img.clone()),
        })
        .collect();
    let total = pages.len() as u32;
    GalleryDetail {
        item: MediaCard {
            site_id: cfg.site_id.to_string(),
            id: last_path_segment(url),
            title,
            url: url.to_string(),
            cover_url,
            kind: MediaKind::Photo,
            subtitle: None,
            duration_seconds: None,
            page_count: Some(total),
            tags,
            extra: Vec::new(),
        },
        description: String::new(),
        authors: Vec::new(),
        pages,
        total_pages: total,
        related: Vec::new(),
    }
}

/// Minimal percent-encoding for URL query values (keeps RFC 3986 unreserved chars).
pub fn url_encode_component(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for byte in raw.bytes() {
        if byte.is_ascii_alphanumeric() || matches!(byte, b'-' | b'_' | b'.' | b'~') {
            out.push(byte as char);
        } else {
            out.push('%');
            let hex = b"0123456789ABCDEF";
            out.push(hex[(byte >> 4) as usize] as char);
            out.push(hex[(byte & 0x0F) as usize] as char);
        }
    }
    out
}

/// WIT v1 HomeFeed omits the feed cursor. Preserve it in the first card's extension
/// for hosts that support paginated single-section homes. Earlier hosts ignore it.
pub fn single_section_home(id: &str, title: &str, mut page: FeedPage) -> HomeFeed {
    if page.has_next {
        if let (Some(first), Some(value)) = (page.items.first_mut(), page.next_cursor) {
            first.extra.push(KvPair { key: "raven.home.next_cursor".into(), value });
        }
    }
    HomeFeed {
        has_more: page.has_next,
        sections: vec![HomeSection { id: id.into(), title: title.into(), items: page.items }],
    }
}
