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
