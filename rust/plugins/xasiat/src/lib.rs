use std::collections::HashSet;

use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::raven_shared_engine::video::{
    extract_stream_urls_from_html_or_packed, parse_duration_seconds, parse_quality_height,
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

const SITE_ID: &str = "xasiat";
const BASE_URL: &str = "https://www.xasiat.com";
const ALLOWED_HOSTS: &[&str] = &["www.xasiat.com", "xasiat.com"];
const MEDIA_HOSTS: &[&str] = &["www.xasiat.com", "xasiat.com", "pic.xascdn.li"];
const PATH_PAGE_RE: &str = r"/(\d+)/?(?:\?.*)?$";
const KVS_STREAM_RE: &str = r#"\b(video_(?:alt_)?url\d*)\s*['"]?\s*:\s*['"](https?:[^'"]+)['"]"#;

struct XasiatPlugin;

fn parse_video_link(raw_url: &str) -> Option<(String, String)> {
    let candidate = if raw_url.starts_with('/') {
        format!("{BASE_URL}{raw_url}")
    } else {
        raw_url.trim().to_string()
    };
    if !host_matches(&candidate, ALLOWED_HOSTS) {
        return None;
    }
    let parts: Vec<&str> = url_path(&candidate)
        .trim_matches('/')
        .split('/')
        .filter(|s| !s.is_empty())
        .collect();
    if parts.first() == Some(&"videos") && (2..=3).contains(&parts.len()) {
        let id = parts[1];
        if !id.is_empty() && id.bytes().all(|b| b.is_ascii_digit()) {
            return Some((id.to_string(), format!("{BASE_URL}/{}/", parts.join("/"))));
        }
    }
    None
}

fn build_feed_url(req: &FeedRequest) -> String {
    let page = req.page.max(1);
    let page_suffix = if page > 1 {
        format!("{page}/")
    } else {
        String::new()
    };
    let query = req.query.as_deref().map(str::trim).unwrap_or("");
    if !query.is_empty() {
        return format!(
            "{BASE_URL}/search/{}/{page_suffix}",
            host_kit::encode_path_segment(query)
        );
    }
    let sec = match req.section_id.trim() {
        "most-popular" | "popular" => "most-popular",
        "top-rated" | "rated" => "top-rated",
        _ => "latest-updates",
    };
    format!("{BASE_URL}/{sec}/{page_suffix}")
}

fn parse_cards(kit: &dyn KitOps, html: &str, exclude_id: Option<&str>) -> Vec<MediaCard> {
    let blocks = kit.html_select_html(
        html,
        ".list-videos .item, .list-videos .video, .thumb-holder, .video-item",
    );
    let mut seen = HashSet::new();
    let mut items = Vec::with_capacity(blocks.len());
    for block in blocks {
        let link = kit
            .html_select_attr(&block, "a[href]", "href")
            .into_iter()
            .find_map(|h| parse_video_link(&h));
        let Some((id, canonical)) = link else {
            continue;
        };
        if exclude_id == Some(id.as_str()) || !seen.insert(id.clone()) {
            continue;
        }
        let title = kit
            .html_select_first_text(&block, "h2, h3, .title")
            .filter(|s| !s.is_empty())
            .or_else(|| kit.html_select_first_attr(&block, "a[title]", "title").map(|s| kit.clean_text(&s)))
            .or_else(|| kit.html_select_first_attr(&block, "img[alt]", "alt").map(|s| kit.clean_text(&s)))
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        let cover_url = kit
            .html_select_first_attr(&block, "img", "data-original")
            .or_else(|| kit.html_select_first_attr(&block, "img", "data-webp"))
            .or_else(|| kit.html_select_first_attr(&block, "img", "data-src"))
            .or_else(|| kit.html_select_first_attr(&block, "img", "src"))
            .and_then(|s| kit.resolve_url(BASE_URL, &s))
            .unwrap_or_default();
        let duration_seconds = kit
            .html_select_first_text(&block, ".duration, .time")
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

fn parse_has_next(kit: &dyn KitOps, html: &str, current_page: u32) -> bool {
    kit.html_select_attr(html, ".pagination a[href], nav a[href]", "href")
        .into_iter()
        .filter_map(|h| kit.regex_find(PATH_PAGE_RE, &h, 1))
        .filter_map(|s| s.parse::<u32>().ok())
        .max()
        .is_some_and(|last| current_page < last)
}

fn run_feed(req: &FeedRequest) -> Result<FeedPage, PluginError> {
    let kit = WitHostKit;
    let html = http_get_text(&build_feed_url(req), referer_header(BASE_URL), "page")?;
    let page = req.page.max(1);
    let items = parse_cards(&kit, &html, None);
    let has_next = parse_has_next(&kit, &html, page);
    Ok(FeedPage {
        items,
        page,
        has_next,
        next_cursor: has_next.then(|| page.saturating_add(1).to_string()),
    })
}

impl CoreGuest for XasiatPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "Xasiat".to_string(),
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
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Video,
            target_id: id,
            canonical_url: canonical,
        }))
    }
}

impl SourcesGuest for XasiatPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let latest = run_feed(&FeedRequest {
            section_id: "latest-updates".to_string(),
            query: None,
            sort: "default".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        })?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "latest-updates".to_string(),
                title: "最新更新".to_string(),
                items: latest.items,
            }],
            has_more: latest.has_next,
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
            detail: "Invalid Xasiat video URL".to_string(),
            retry_after_secs: None,
        })?;
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;

        let mut parsed_streams: Vec<ParsedStream> = Vec::new();
        let mut seen = HashSet::new();
        for raw in kit.regex_find_all(KVS_STREAM_RE, &html, 2) {
            let cleaned = host_kit::js_unescape_string(&raw);
            if !seen.insert(cleaned.clone()) {
                continue;
            }
            let is_hls = cleaned.to_ascii_lowercase().contains(".m3u8");
            let quality_height = parse_quality_height(&cleaned);
            let label = quality_height
                .map(|h| format!("{h}p"))
                .unwrap_or_else(|| if is_hls { "HLS".to_string() } else { "MP4".to_string() });
            parsed_streams.push(ParsedStream {
                label,
                url: cleaned,
                quality_height,
                mime_type: Some(
                    if is_hls {
                        "application/vnd.apple.mpegurl"
                    } else {
                        "video/mp4"
                    }
                    .to_string(),
                ),
                is_hls,
            });
        }
        if parsed_streams.is_empty() {
            parsed_streams = extract_stream_urls_from_html_or_packed(&kit, &html, BASE_URL);
        }
        if parsed_streams.is_empty() {
            return Err(parse_error("Xasiat detail has no playable stream"));
        }

        let headers = referer_header(BASE_URL);
        let streams = parsed_streams
            .into_iter()
            .map(|s| into_wit_video_stream(s, headers.clone()))
            .collect();
        let title = kit
            .html_select_first_text(&html, "h1")
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| format!("Video {id}"));
        let cover_url = kit
            .html_select_first_attr(&html, r#"meta[property="og:image"]"#, "content")
            .or_else(|| kit.html_select_first_attr(&html, "video[poster]", "poster"))
            .and_then(|s| kit.resolve_url(BASE_URL, &s))
            .unwrap_or_default();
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
                    tags: Vec::new(),
                },
                MediaKind::Video,
            ),
            description: String::new(),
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

impl AuthGuest for XasiatPlugin {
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

impl MediaGuest for XasiatPlugin {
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

raven_shared_kit::export_raven_plugin!(XasiatPlugin with_types_in raven_shared_kit);
