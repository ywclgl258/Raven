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
    referer_header, unsupported_error, url_encode_component, url_path, AuthMode, AuthSessionInfo,
    CapabilityFlags, CommentPage, DirectoryEntry, DirectoryPage, FeedPage, FeedRequest,
    GalleryDetail, GalleryPageInfo, HomeFeed, HomeSection, KvPair, MediaCard, MediaKind,
    NovelChapterContent, NovelDetail, PacingPolicy, PluginError, PluginErrorCode, ResolvedLink,
    SeriesDetail, SiteDescriptor, StripSlice, UnwrappedMedia, VideoDetail, WitHostKit,
};

const SITE_ID: &str = "hohoj";
const BASE_URL: &str = "https://hohoj.tv";
const ALLOWED_HOSTS: &[&str] = &["hohoj.tv", "www.hohoj.tv"];
const MEDIA_HOSTS: &[&str] = &["hohoj.tv", "cdn-1.ggjav.com", "video-7.ggjav.com", "video-8.ggjav.com"];
const ID_PARAM_RE: &str = r"[?&]id=(\d+)";
const CHANGE_PAGE_RE: &str = r"changePage\(\s*(\d+)\s*\)";

struct HohojPlugin;

fn extract_video_id(kit: &dyn KitOps, url: &str) -> Option<String> {
    if !host_matches(url, ALLOWED_HOSTS) {
        return None;
    }
    if url_path(url) != "/video" {
        return None;
    }
    kit.regex_find(ID_PARAM_RE, url, 1)
}

fn build_feed_url(req: &FeedRequest) -> String {
    let page = req.page.max(1);
    let query = req.query.as_deref().map(str::trim).unwrap_or("");
    let section = req.section_id.trim();
    let mut params = Vec::new();
    if matches!(section, "uncensored" | "chinese" | "censored" | "europe") {
        params.push(format!("type={section}"));
    }
    if !query.is_empty() {
        params.push(format!("text={}", url_encode_component(query)));
    }
    if section == "latest" || req.sort.eq_ignore_ascii_case("newest") {
        params.push("order=latest".to_string());
    }
    let url = if !params.is_empty() {
        format!("{BASE_URL}/search?{}", params.join("&"))
    } else {
        format!("{BASE_URL}/")
    };
    if page > 1 {
        let sep = if url.contains('?') { '&' } else { '?' };
        format!("{url}{sep}p={page}")
    } else {
        url
    }
}

fn parse_cards(kit: &dyn KitOps, html: &str, exclude_id: Option<&str>) -> Vec<MediaCard> {
    let mut seen = HashSet::new();
    let mut items = Vec::new();
    for block in kit.html_select_html(html, ".video-item") {
        let Some(href) = kit.html_select_first_attr(&block, "a[href]", "href") else {
            continue;
        };
        let Some(abs) = kit.resolve_url(BASE_URL, &href) else {
            continue;
        };
        let Some(id) = extract_video_id(kit, &abs) else {
            continue;
        };
        if exclude_id == Some(id.as_str()) || !seen.insert(id.clone()) {
            continue;
        }
        let title = kit
            .html_select_first_text(&block, ".video-item-title")
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        let cover_url = kit
            .html_select_first_attr(&block, "img[src]", "src")
            .and_then(|s| kit.resolve_url(BASE_URL, &s))
            .unwrap_or_default();
        let duration_seconds = kit
            .html_select_first_text(&block, ".duration, .video-item-duration")
            .and_then(|d| parse_duration_seconds(&d));
        items.push(into_wit_media_card(
            ParsedCard {
                site_id: SITE_ID.to_string(),
                id: id.clone(),
                title,
                url: format!("{BASE_URL}/video?id={id}"),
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
    let max_page = kit
        .html_select_attr(html, "ul.pagination a.page-link", "onclick")
        .into_iter()
        .chain(kit.html_select_attr(html, "ul.pagination a.page-link", "href"))
        .filter_map(|s| kit.regex_find(CHANGE_PAGE_RE, &s, 1))
        .filter_map(|s| s.parse::<u32>().ok())
        .max();
    max_page.is_some_and(|last| current_page < last)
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

impl CoreGuest for HohojPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "HohoJ".to_string(),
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
                directory: true,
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
        let kit = WitHostKit;
        let Some(id) = extract_video_id(&kit, &raw_url) else {
            return Ok(None);
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Video,
            target_id: id.clone(),
            canonical_url: format!("{BASE_URL}/video?id={id}"),
        }))
    }
}

impl SourcesGuest for HohojPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let home = run_feed(&FeedRequest {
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
                title: "为你推荐".to_string(),
                items: home.items,
            }],
            has_more: home.has_next,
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
        let resolved = host_kit::resolve_url(BASE_URL, &url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: "Invalid HohoJ URL".to_string(),
            retry_after_secs: None,
        })?;
        let id = extract_video_id(&kit, &resolved).ok_or_else(|| PluginError {
            code: PluginErrorCode::HostNotAllowed,
            detail: "Invalid HohoJ video URL".to_string(),
            retry_after_secs: None,
        })?;
        let detail_url = format!("{BASE_URL}/video?id={id}");
        let html = http_get_text(&detail_url, referer_header(BASE_URL), "page")?;

        let mut parsed_streams: Vec<ParsedStream> = Vec::new();
        if let Ok(embed_html) = http_get_text(&format!("{BASE_URL}/embed?id={id}"), referer_header(BASE_URL), "page") {
            if let Some(src) = kit
                .html_select_first_attr(&embed_html, "video#my-video source[src], video#my-video[src]", "src")
                .or_else(|| kit.js_extract_string_var(&embed_html, "videoSrc"))
                .and_then(|s| kit.resolve_url(BASE_URL, &s))
            {
                let is_hls = src.to_ascii_lowercase().contains(".m3u8");
                parsed_streams.push(ParsedStream {
                    label: if is_hls { "HLS".to_string() } else { "MP4".to_string() },
                    url: src,
                    quality_height: None,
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
                parsed_streams = extract_stream_urls_from_html_or_packed(&kit, &embed_html, BASE_URL);
            }
        }
        if parsed_streams.is_empty() {
            parsed_streams = extract_stream_urls_from_html_or_packed(&kit, &html, BASE_URL);
        }
        if parsed_streams.is_empty() {
            return Err(parse_error("HohoJ detail has no playable HLS stream"));
        }

        let headers = referer_header(BASE_URL);
        let streams = parsed_streams
            .into_iter()
            .map(|s| into_wit_video_stream(s, headers.clone()))
            .collect();
        let title = kit
            .html_select_first_attr(&html, r#"meta[property="og:title"]"#, "content")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| kit.html_select_first_text(&html, "h1.hh-watch__title, h1"))
            .map(|s| kit.clean_text(&s))
            .unwrap_or_else(|| format!("Video {id}"));
        let cover_url = kit
            .html_select_first_attr(&html, r#"meta[property="og:image"]"#, "content")
            .and_then(|s| kit.resolve_url(BASE_URL, &s))
            .unwrap_or_default();
        let description = kit
            .html_select_first_attr(&html, r#"meta[property="og:description"]"#, "content")
            .map(|s| kit.clean_text(&s))
            .unwrap_or_default();
        let tags: Vec<String> = kit
            .html_select_attr(&html, r#"meta[property="video:tag"][content]"#, "content")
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
                    url: detail_url,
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

    fn load_directory(scope: String, page: u32) -> Result<DirectoryPage, PluginError> {
        if scope.trim() != "categories" || page > 1 {
            return Ok(DirectoryPage {
                entries: Vec::new(),
                page,
                has_next: false,
            });
        }
        let kit = WitHostKit;
        let html = http_get_text(&format!("{BASE_URL}/"), referer_header(BASE_URL), "page")?;
        let mut seen = HashSet::new();
        let mut entries = Vec::new();
        for a_html in kit.html_select_html(&html, "a[href*='/main_ctg?']") {
            let Some(href) = kit.html_select_first_attr(&a_html, "a", "href") else {
                continue;
            };
            let Some(abs) = kit.resolve_url(BASE_URL, &href) else {
                continue;
            };
            let Some(id) = kit.regex_find(ID_PARAM_RE, &abs, 1) else {
                continue;
            };
            if !seen.insert(id.clone()) {
                continue;
            }
            let name = kit
                .html_select_first_text(&a_html, "a")
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| id.clone());
            entries.push(DirectoryEntry {
                id: id.clone(),
                name,
                slug: id,
                url: abs,
                count: None,
                cover_url: None,
            });
        }
        Ok(DirectoryPage {
            entries,
            page: 1,
            has_next: false,
        })
    }

    fn load_series(_url: String) -> Result<SeriesDetail, PluginError> {
        Err(unsupported_error("load-series"))
    }

    fn load_comments(_target_id: String, _page: u32) -> Result<CommentPage, PluginError> {
        Err(unsupported_error("load-comments"))
    }
}

impl AuthGuest for HohojPlugin {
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

impl MediaGuest for HohojPlugin {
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

raven_shared_kit::export_raven_plugin!(HohojPlugin with_types_in raven_shared_kit);
