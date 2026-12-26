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

const SITE_ID: &str = "javmenu";
const BASE_URL: &str = "https://javmenu.com";
const ALLOWED_HOSTS: &[&str] = &["javmenu.com", "www.javmenu.com"];
const MEDIA_HOSTS: &[&str] = &[
    "javmenu.com",
    "2608.xbv2608.com",
    "c0.jdbstatic.com",
    "pp2.xbp261111.top",
];
const WORK_CODE_RE: &str = r"^[A-Za-z0-9]+(?:-[A-Za-z0-9]+)+$";
const PAGE_PARAM_RE: &str = r"[?&]page=(\d+)";

struct JavMenuPlugin;

fn parse_video_link(kit: &dyn KitOps, raw_url: &str) -> Option<(String, String)> {
    let candidate = if raw_url.starts_with('/') {
        format!("{BASE_URL}{raw_url}")
    } else {
        raw_url.trim().to_string()
    };
    if !host_matches(&candidate, ALLOWED_HOSTS) {
        return None;
    }
    let raw_path = url_path(&candidate).trim_end_matches('/');
    let stripped = raw_path
        .strip_prefix("/zh/")
        .unwrap_or_else(|| raw_path.trim_start_matches('/'));
    if stripped.contains('/') || kit.regex_find(WORK_CODE_RE, stripped, 0).is_none() {
        return None;
    }
    let code = stripped.to_ascii_uppercase();
    Some((code, format!("{BASE_URL}/{stripped}")))
}

fn append_page(url: &str, page: u32) -> String {
    if page <= 1 {
        return url.to_string();
    }
    let sep = if url.contains('?') { '&' } else { '?' };
    format!("{url}{sep}page={page}")
}

fn build_feed_url(req: &FeedRequest) -> String {
    let page = req.page.max(1);
    let query = req.query.as_deref().map(str::trim).unwrap_or("");
    if !query.is_empty() {
        return append_page(&format!("{BASE_URL}/search?wd={}", url_encode_component(query)), page);
    }
    let endpoint = match req.section_id.trim() {
        "uncensored" => "/uncensored/filter",
        "western" => "/western/filter",
        "fc2" => "/fc2/filter",
        s if s.starts_with("rank_") => {
            let mut it = s.strip_prefix("rank_").unwrap_or("").splitn(2, '_');
            let group = it.next().unwrap_or("censored");
            let period = it.next().unwrap_or("day");
            return append_page(&format!("{BASE_URL}/rank/{group}/{period}"), page);
        }
        _ => "/censored/filter",
    };
    append_page(&format!("{BASE_URL}{endpoint}"), page)
}

fn parse_cards(kit: &dyn KitOps, html: &str, exclude_id: Option<&str>) -> Vec<MediaCard> {
    let mut seen = HashSet::new();
    let mut items = Vec::new();
    for card in kit.html_select_html(html, ".video-list-item .card") {
        let link = kit
            .html_select_attr(&card, "a[href]", "href")
            .into_iter()
            .find_map(|h| parse_video_link(kit, &h));
        let Some((id, canonical)) = link else {
            continue;
        };
        if exclude_id == Some(id.as_str()) || !seen.insert(id.clone()) {
            continue;
        }
        let title = kit
            .html_select_first_text(&card, ".card-title")
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        let cover_url = kit
            .html_select_first_attr(&card, "img", "data-src")
            .or_else(|| kit.html_select_first_attr(&card, "img", "data-original"))
            .or_else(|| kit.html_select_first_attr(&card, "img", "src"))
            .and_then(|s| kit.resolve_url(BASE_URL, &s))
            .unwrap_or_default();
        let duration_seconds = kit
            .html_select_first_text(&card, ".duration, .video-card__meta span")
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
    kit.html_select_attr(html, "ul.pagination a.page-link[href]", "href")
        .into_iter()
        .filter_map(|h| kit.regex_find(PAGE_PARAM_RE, &h, 1))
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

impl CoreGuest for JavMenuPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "JavMenu".to_string(),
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
        let Some((id, canonical)) = parse_video_link(&kit, &raw_url) else {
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

impl SourcesGuest for JavMenuPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let page = run_feed(&FeedRequest {
            section_id: "censored".to_string(),
            query: None,
            sort: "default".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        })?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "censored".to_string(),
                title: "有码".to_string(),
                items: page.items,
            }],
            has_more: page.has_next,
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
        let (id, canonical) = parse_video_link(&kit, &url).ok_or_else(|| PluginError {
            code: PluginErrorCode::HostNotAllowed,
            detail: "Invalid JavMenu video URL".to_string(),
            retry_after_secs: None,
        })?;
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let mut parsed_streams: Vec<ParsedStream> = Vec::new();
        if let Some(m3u8) = kit
            .html_select_first_attr(&html, "#primary-player video#seo-main-video", "data-m3u8")
            .or_else(|| {
                kit.html_select_first_attr(
                    &html,
                    "#primary-player video#seo-main-video source[src], video source[src]",
                    "src",
                )
            })
            .and_then(|s| kit.resolve_url(BASE_URL, &s))
        {
            let is_hls = m3u8.to_ascii_lowercase().contains(".m3u8");
            parsed_streams.push(ParsedStream {
                label: if is_hls { "HLS".to_string() } else { "MP4".to_string() },
                url: m3u8,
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
            parsed_streams = extract_stream_urls_from_html_or_packed(&kit, &html, BASE_URL);
        }
        if parsed_streams.is_empty() {
            return Err(parse_error("JavMenu detail has no playable stream"));
        }

        let headers = referer_header(BASE_URL);
        let streams = parsed_streams
            .into_iter()
            .map(|s| into_wit_video_stream(s, headers.clone()))
            .collect();
        let title = kit
            .html_select_first_text(&html, "h1")
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| id.clone());
        let cover_url = kit
            .html_select_first_attr(&html, "#primary-player video#seo-main-video", "data-poster")
            .or_else(|| kit.html_select_first_attr(&html, "#primary-player video#seo-main-video", "poster"))
            .or_else(|| kit.html_select_first_attr(&html, r#"meta[property="og:image"]"#, "content"))
            .and_then(|s| kit.resolve_url(BASE_URL, &s))
            .unwrap_or_default();
        let description = kit
            .html_select_first_attr(&html, r#"meta[property="og:description"]"#, "content")
            .map(|s| kit.clean_text(&s))
            .unwrap_or_default();
        let tags: Vec<String> = kit
            .html_select_text(&html, ".code a[href]")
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

    fn load_directory(scope: String, page: u32) -> Result<DirectoryPage, PluginError> {
        let kit = WitHostKit;
        let page = page.max(1);
        let (path, prefix) = match scope.trim() {
            "actors_censored" => ("/rank/censored/actress", "/actor/"),
            "actors_uncensored" => ("/rank/uncensored/actress", "/actor/"),
            "series_censored" => ("/series/censored", "/censored/series/"),
            "series_uncensored" => ("/series/uncensored", "/uncensored/series/"),
            _ => return Err(unsupported_error("load-directory")),
        };
        let url = append_page(&format!("{BASE_URL}{path}"), page);
        let html = http_get_text(&url, referer_header(BASE_URL), "page")?;
        let mut seen = HashSet::new();
        let mut entries = Vec::new();
        for card in kit.html_select_html(&html, ".page-content .card") {
            let Some(href) = kit.html_select_first_attr(&card, "a[href]", "href") else {
                continue;
            };
            let Some(abs) = kit.resolve_url(BASE_URL, &href) else {
                continue;
            };
            let p = url_path(&abs);
            let p = p.strip_prefix("/zh").unwrap_or(p);
            let Some(key) = p.strip_prefix(prefix).map(|s| s.trim_end_matches('/')) else {
                continue;
            };
            if key.is_empty() || !seen.insert(key.to_string()) {
                continue;
            }
            let name = kit
                .html_select_first_text(&card, "h4, .series-card-text")
                .unwrap_or_else(|| key.to_string());
            let cover_url = kit
                .html_select_first_attr(&card, "img", "data-src")
                .or_else(|| kit.html_select_first_attr(&card, "img", "src"))
                .and_then(|s| kit.resolve_url(BASE_URL, &s));
            entries.push(DirectoryEntry {
                id: key.to_string(),
                name,
                slug: key.to_string(),
                url: abs,
                count: None,
                cover_url,
            });
        }
        let has_next = parse_has_next(&kit, &html, page);
        Ok(DirectoryPage {
            entries,
            page,
            has_next,
        })
    }

    fn load_series(_url: String) -> Result<SeriesDetail, PluginError> {
        Err(unsupported_error("load-series"))
    }

    fn load_comments(_target_id: String, _page: u32) -> Result<CommentPage, PluginError> {
        Err(unsupported_error("load-comments"))
    }
}

impl AuthGuest for JavMenuPlugin {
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

impl MediaGuest for JavMenuPlugin {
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

raven_shared_kit::export_raven_plugin!(JavMenuPlugin with_types_in raven_shared_kit);
