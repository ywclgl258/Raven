wit_bindgen::generate!({
    path: "../../wit",
    world: "site-world",
});

use exports::raven::plugin::auth::{AuthMode, AuthSessionInfo, Guest as AuthGuest};
use exports::raven::plugin::core::Guest as CoreGuest;
use exports::raven::plugin::media::{Guest as MediaGuest, StripSlice, UnwrappedMedia};
use exports::raven::plugin::sources::{
    CommentPage, DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo,
    Guest as SourcesGuest, HomeFeed, NovelChapterContent, NovelDetail, SeriesDetail, VideoDetail,
};
use raven::plugin::host_http;
use raven::plugin::host_kit;
use raven::plugin::types::{
    CapabilityFlags, HomeSection, HttpRequest, KvPair, MediaCard, MediaKind, PacingPolicy,
    PluginError, PluginErrorCode, ResolvedLink, SiteDescriptor,
};

struct SampleEchoPlugin;

fn unsupported(op: &str) -> PluginError {
    PluginError {
        code: PluginErrorCode::Unsupported,
        detail: format!("sample-echo does not implement {op}"),
        retry_after_secs: None,
    }
}

impl CoreGuest for SampleEchoPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: "sample-echo".to_string(),
            name: "Sample Echo (WASM v1.0)".to_string(),
            primary_kind: MediaKind::Comic,
            supported_kinds: vec![MediaKind::Comic],
            version: "1.0.0".to_string(),
            base_url: "https://example.com".to_string(),
            allowed_hosts: vec!["example.com".to_string()],
            media_hosts: vec!["cdn.example.com".to_string()],
            account_bucket: "sample-echo".to_string(),
            capabilities: CapabilityFlags {
                feed: true,
                video: false,
                gallery: false,
                novel: false,
                search: false,
                directory: false,
                series: false,
                comments: false,
                auth: true,
                media_unwrap: false,
                image_unscramble: true,
                link_resolve: false,
                account_write: false,
            },
            pacing: PacingPolicy {
                min_interval_ms: 400,
                image_interval_ms: 150,
                burst: 2,
                rate_limit_cooldown_ms: 5_000,
                pace_media_requests: false,
                pace_image_hosts: false,
            },
        }
    }

    fn ping(input: String) -> String {
        let normalized = host_kit::normalize_url(&input);
        let hash = host_kit::sha256_hex(&normalized);
        format!("echo|{normalized}|{hash}")
    }

    fn resolve_link(_raw_url: String) -> Result<Option<ResolvedLink>, PluginError> {
        Ok(None)
    }
}

impl SourcesGuest for SampleEchoPlugin {
    fn load_home(language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let target_url = if language == "forbidden-host-test" {
            "https://evil.invalid/blocked".to_string()
        } else {
            "https://example.com/home".to_string()
        };
        let resp = host_http::send(&HttpRequest {
            method: "GET".to_string(),
            url: target_url,
            headers: vec![],
            body: None,
            profile: "page".to_string(),
            timeout_ms: Some(5_000),
        })?;
        let html = String::from_utf8_lossy(&resp.body);
        let title = host_kit::html_select_first_text(&html, "h1.title")
            .unwrap_or_else(|| "Untitled".to_string());
        let packed = host_kit::html_select_first_attr(&html, "div#meta", "data-packed")
            .unwrap_or_default();
        let unpacked = host_kit::base62_unpack(&packed);
        let subtitle = host_kit::json_get_string(&unpacked, "subtitle");
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "latest".to_string(),
                title: "Latest".to_string(),
                items: vec![MediaCard {
                    site_id: "sample-echo".to_string(),
                    id: "item-1".to_string(),
                    title,
                    url: "https://example.com/item/1".to_string(),
                    cover_url: "https://cdn.example.com/cover/1.jpg".to_string(),
                    kind: MediaKind::Comic,
                    subtitle,
                    duration_seconds: None,
                    page_count: Some(12),
                    tags: vec!["wit-v1".to_string()],
                    extra: vec![],
                }],
            }],
            has_more: false,
        })
    }

    fn load_feed(_req: FeedRequest) -> Result<FeedPage, PluginError> {
        Err(unsupported("load-feed"))
    }

    fn search(_req: FeedRequest) -> Result<FeedPage, PluginError> {
        Err(unsupported("search"))
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported("load-video-detail"))
    }

    fn load_gallery_detail(_url: String) -> Result<GalleryDetail, PluginError> {
        Err(unsupported("load-gallery-detail"))
    }

    fn load_gallery_page(
        _page_url: String,
        _prefer_original: bool,
        _force_reload: bool,
    ) -> Result<GalleryPageInfo, PluginError> {
        Err(unsupported("load-gallery-page"))
    }

    fn load_novel_detail(_url: String) -> Result<NovelDetail, PluginError> {
        Err(unsupported("load-novel-detail"))
    }

    fn load_novel_chapter(_chapter_url: String) -> Result<NovelChapterContent, PluginError> {
        Err(unsupported("load-novel-chapter"))
    }

    fn load_directory(_scope: String, _page: u32) -> Result<DirectoryPage, PluginError> {
        Err(unsupported("load-directory"))
    }

    fn load_series(_url: String) -> Result<SeriesDetail, PluginError> {
        Err(unsupported("load-series"))
    }

    fn load_comments(_target_id: String, _page: u32) -> Result<CommentPage, PluginError> {
        Err(unsupported("load-comments"))
    }
}

impl AuthGuest for SampleEchoPlugin {
    fn get_auth_mode() -> AuthMode {
        AuthMode::None
    }

    fn default_cookies(_host: String) -> Vec<KvPair> {
        vec![KvPair {
            key: "nw".to_string(),
            value: "1".to_string(),
        }]
    }

    fn validate_session() -> Result<AuthSessionInfo, PluginError> {
        Ok(AuthSessionInfo {
            logged_in: false,
            account_label: None,
            expires_at_ms: None,
        })
    }

    fn login_with_credentials(
        _username: String,
        _password: String,
    ) -> Result<AuthSessionInfo, PluginError> {
        Err(unsupported("login-with-credentials"))
    }
}

impl MediaGuest for SampleEchoPlugin {
    fn probe_media_bytes() -> u32 {
        0
    }

    fn should_buffer_media(_prefix: Vec<u8>, _content_length: Option<u64>) -> bool {
        false
    }

    fn unwrap_media(_payload: Vec<u8>) -> Result<UnwrappedMedia, PluginError> {
        Err(unsupported("unwrap-media"))
    }

    fn plan_unscramble(
        _chapter_id: i64,
        _filename_stem: String,
        _width: u32,
        height: u32,
    ) -> Vec<StripSlice> {
        if height == 0 {
            return vec![];
        }
        vec![StripSlice {
            source_top: 0,
            destination_top: 0,
            height,
        }]
    }

    fn reload_url_on_error(_page_url: String, _status_code: u16) -> Option<String> {
        None
    }
}

export!(SampleEchoPlugin);
