use std::collections::HashSet;

use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::raven_shared_engine::video::{
    extract_stream_urls_from_html_or_packed, parse_duration_seconds,
};
use raven_shared_kit::raven_shared_engine::{KitOps, ParsedCard, ParsedStream};
use raven_shared_kit::{
    host_matches, http_get_text, into_wit_media_card, into_wit_video_stream, parse_error,
    referer_header, unsupported_error, url_path, AuthMode, AuthSessionInfo, CapabilityFlags,
    CommentPage, DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo, HomeFeed,
    HomeSection, KvPair, MediaCard, MediaKind, NovelChapterContent, NovelDetail, PacingPolicy,
    PluginError, PluginErrorCode, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice,
    UnwrappedMedia, VideoDetail, WitHostKit,
};

const SITE_ID: &str = "leakgallery";
const BASE_URL: &str = "https://leakgallery.com";
const CDN_ROOT: &str = "https://cdn.leakgallery.com/";
const ALLOWED_HOSTS: &[&str] = &["leakgallery.com", "www.leakgallery.com"];
const MEDIA_HOSTS: &[&str] = &["leakgallery.com", "cdn.leakgallery.com"];
const NUMERIC_ID_RE: &str = r"^[1-9][0-9]*$";

struct LeakGalleryPlugin;

fn parse_video_link(raw_url: &str) -> Option<(String, String)> {
    let candidate = if raw_url.starts_with('/') {
        format!("{BASE_URL}{raw_url}")
    } else {
        raw_url.trim().to_string()
    };
    if !host_matches(&candidate, ALLOWED_HOSTS) {
        return None;
    }
    let path = url_path(&candidate).trim_end_matches('/');
    let parts: Vec<&str> = path.trim_start_matches('/').split('/').collect();
    if parts.len() != 2 || matches!(parts[0], "search" | "tag" | "tags") {
        return None;
    }
    let id = parts[1].rsplit('-').next()?;
    if id.is_empty() || !id.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    Some((id.to_string(), format!("{BASE_URL}{path}")))
}

fn build_feed_url(req: &FeedRequest) -> String {
    let query = req.query.as_deref().map(str::trim).unwrap_or("");
    if query.is_empty() {
        return format!("{BASE_URL}/");
    }
    let scope = req
        .filters
        .iter()
        .find(|kv| kv.key.eq_ignore_ascii_case("scope"))
        .map(|kv| kv.value.trim().to_ascii_lowercase())
        .unwrap_or_default();
    if scope == "tag" {
        let slug = query.split_whitespace().collect::<Vec<_>>().join("-");
        format!("{BASE_URL}/tag/{}", host_kit::encode_path_segment(&slug))
    } else {
        format!("{BASE_URL}/search/{}", host_kit::encode_path_segment(query))
    }
}

fn parse_cards(kit: &dyn KitOps, html: &str, exclude_id: Option<&str>) -> Vec<MediaCard> {
    let mut blocks = kit.html_select_html(html, "app-medias-album #scroller > a.media-content[href]");
    if blocks.is_empty() {
        blocks = kit.html_select_html(html, "a.media-content[href]");
    }
    let mut seen = HashSet::new();
    let mut items = Vec::with_capacity(blocks.len());
    for block in blocks {
        let Some(href) = kit.html_select_first_attr(&block, "a", "href") else {
            continue;
        };
        let Some((id, canonical)) = parse_video_link(&href) else {
            continue;
        };
        if exclude_id == Some(id.as_str()) || !seen.insert(id.clone()) {
            continue;
        }
        let title = kit
            .html_select_first_text(&block, "p.media-title")
            .filter(|s| !s.is_empty())
            .or_else(|| kit.html_select_first_attr(&block, "img", "alt").map(|s| kit.clean_text(&s)))
            .unwrap_or_else(|| format!("Video {id}"));
        let cover_url = kit
            .html_select_first_attr(&block, ".thumbnail-container img[src], img[src]", "src")
            .and_then(|s| kit.resolve_url(CDN_ROOT, &s))
            .unwrap_or_default();
        let duration_seconds = kit
            .html_select_first_text(&block, ".duration, span.time")
            .and_then(|d| parse_duration_seconds(&d));
        items.push(into_wit_media_card(
            ParsedCard {
                site_id: SITE_ID.to_string(),
                id,
                title,
                url: canonical,
                cover_url,
                subtitle: None,
                duration_seconds,
                page_count: None,
                tags: Vec::new(),
            },
            MediaKind::Video,
        ));
    }
    items
}

fn run_feed(req: &FeedRequest) -> Result<FeedPage, PluginError> {
    if req.page > 1 {
        return Ok(FeedPage {
            items: Vec::new(),
            page: req.page,
            has_next: false,
            next_cursor: None,
        });
    }
    let kit = WitHostKit;
    let html = http_get_text(&build_feed_url(req), referer_header(BASE_URL), "page")?;
    let items = parse_cards(&kit, &html, None);
    Ok(FeedPage {
        items,
        page: 1,
        has_next: false,
        next_cursor: None,
    })
}

impl CoreGuest for LeakGalleryPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "LeakGallery".to_string(),
            primary_kind: MediaKind::Video,
            supported_kinds: vec![MediaKind::Video],
            version: "1.0.0".to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: ALLOWED_HOSTS.iter().map(|s| (*s).to_string()).collect(),
            media_hosts: MEDIA_HOSTS.iter().map(|s| (*s).to_string()).collect(),
            account_bucket: SITE_ID.to_string(),
            capabilities: CapabilityFlags {
                feed: true,
                video: true,
                gallery: false,
                novel: false,
                search: true,
                directory: false,
                series: false,
                comments: false,
                auth: false,
                media_unwrap: false,
                image_unscramble: false,
                link_resolve: true,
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
        format!("{SITE_ID}:{}", host_kit::normalize_url(&input))
    }

    fn resolve_link(raw_url: String) -> Result<Option<ResolvedLink>, PluginError> {
        let Some((id, canonical)) = parse_video_link(&raw_url) else {
            return Ok(None);
        };
        let kit = WitHostKit;
        if kit.regex_find(NUMERIC_ID_RE, &id, 0).is_none() {
            return Ok(None);
        }
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Video,
            target_id: id,
            canonical_url: canonical,
        }))
    }
}

impl SourcesGuest for LeakGalleryPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let page = run_feed(&FeedRequest {
            section_id: "home".to_string(),
            query: None,
            sort: "default".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        })?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "home".to_string(),
                title: "首页视频".to_string(),
                items: page.items,
            }],
            has_more: false,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        run_feed(&req)
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        run_feed(&req)
    }

    fn load_video_detail(url: String) -> Result<VideoDetail, PluginError> {
        let kit = WitHostKit;
        let (id, canonical) = parse_video_link(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::HostNotAllowed,
            detail: "Invalid LeakGallery video URL".to_string(),
            retry_after_secs: None,
        })?;
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let mut parsed_streams: Vec<ParsedStream> = kit
            .html_select_attr(&html, r#"video > source[type="video/mp4"][src], video source[src]"#, "src")
            .into_iter()
            .filter_map(|s| kit.resolve_url(CDN_ROOT, &s))
            .map(|src| ParsedStream {
                label: "原画".to_string(),
                url: src,
                quality_height: None,
                mime_type: Some("video/mp4".to_string()),
                is_hls: false,
            })
            .collect();
        if parsed_streams.is_empty() {
            parsed_streams = extract_stream_urls_from_html_or_packed(&kit, &html, CDN_ROOT);
        }
        if parsed_streams.is_empty() {
            return Err(parse_error("LeakGallery detail has no playable MP4 stream"));
        }

        let headers = referer_header(BASE_URL);
        let streams = parsed_streams
            .into_iter()
            .map(|s| into_wit_video_stream(s, headers.clone()))
            .collect();
        let title = kit
            .html_select_first_attr(&html, r#"meta[property="og:title"]"#, "content")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| kit.html_select_first_text(&html, "h1"))
            .map(|s| kit.clean_text(&s))
            .unwrap_or_else(|| format!("Video {id}"));
        let cover_url = kit
            .html_select_first_attr(&html, r#"meta[property="og:image"]"#, "content")
            .and_then(|s| kit.resolve_url(CDN_ROOT, &s))
            .unwrap_or_default();
        let description = kit
            .html_select_first_attr(&html, r#"meta[property="og:description"]"#, "content")
            .map(|s| kit.clean_text(&s))
            .unwrap_or_default();
        let tags: Vec<String> = kit
            .html_select_text(&html, "a[href*='/tag/']")
            .into_iter()
            .map(|s| kit.clean_text(&s))
            .filter(|s| !s.is_empty())
            .collect();
        let related = parse_cards(&kit, &html, Some(&id));

        Ok(VideoDetail {
            item: into_wit_media_card(
                ParsedCard {
                    site_id: SITE_ID.to_string(),
                    id,
                    title,
                    url: canonical,
                    cover_url,
                    subtitle: None,
                    duration_seconds: None,
                    page_count: None,
                    tags,
                },
                MediaKind::Video,
            ),
            description,
            authors: Vec::new(),
            streams,
            download_streams: Vec::new(),
            subtitles: Vec::new(),
            related,
        })
    }

    fn load_gallery_detail(_url: String) -> Result<GalleryDetail, PluginError> {
        Err(unsupported_error("load-gallery-detail"))
    }

    fn load_gallery_page(
        _page_url: String,
        _prefer_original: bool,
        _force_reload: bool,
    ) -> Result<GalleryPageInfo, PluginError> {
        Err(unsupported_error("load-gallery-page"))
    }

    fn load_novel_detail(_url: String) -> Result<NovelDetail, PluginError> {
        Err(unsupported_error("load-novel-detail"))
    }

    fn load_novel_chapter(_chapter_url: String) -> Result<NovelChapterContent, PluginError> {
        Err(unsupported_error("load-novel-chapter"))
    }

    fn load_directory(_scope: String, _page: u32) -> Result<DirectoryPage, PluginError> {
        Err(unsupported_error("load-directory"))
    }

    fn load_series(_url: String) -> Result<SeriesDetail, PluginError> {
        Err(unsupported_error("load-series"))
    }

    fn load_comments(_target_id: String, _page: u32) -> Result<CommentPage, PluginError> {
        Err(unsupported_error("load-comments"))
    }
}

impl AuthGuest for LeakGalleryPlugin {
    fn get_auth_mode() -> AuthMode {
        AuthMode::None
    }

    fn default_cookies(_host: String) -> Vec<KvPair> {
        Vec::new()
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
        Err(unsupported_error("login-with-credentials"))
    }
}

impl MediaGuest for LeakGalleryPlugin {
    fn probe_media_bytes() -> u32 {
        0
    }

    fn should_buffer_media(_prefix: Vec<u8>, _content_length: Option<u64>) -> bool {
        false
    }

    fn unwrap_media(_payload: Vec<u8>) -> Result<UnwrappedMedia, PluginError> {
        Err(unsupported_error("unwrap-media"))
    }

    fn plan_unscramble(
        _chapter_id: i64,
        _filename_stem: String,
        _width: u32,
        _height: u32,
    ) -> Vec<StripSlice> {
        Vec::new()
    }

    fn reload_url_on_error(_page_url: String, _status_code: u16) -> Option<String> {
        None
    }
}

raven_shared_kit::export_raven_plugin!(LeakGalleryPlugin with_types_in raven_shared_kit);
