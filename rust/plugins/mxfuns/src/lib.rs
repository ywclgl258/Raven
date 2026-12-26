use std::collections::HashSet;

use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::raven_shared_engine::video::extract_stream_urls_from_html_or_packed;
use raven_shared_kit::raven_shared_engine::{KitOps, ParsedCard, ParsedStream};
use raven_shared_kit::{
    host_matches, http_get_text, into_wit_media_card, into_wit_video_stream, parse_error,
    referer_header, unsupported_error, url_path, AuthMode, AuthSessionInfo, CapabilityFlags,
    CommentPage, DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo, HomeFeed,
    HomeSection, KvPair, MediaCard, MediaKind, NovelChapterContent, NovelDetail, PacingPolicy,
    PluginError, PluginErrorCode, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice,
    UnwrappedMedia, VideoDetail, WitHostKit,
};

const SITE_ID: &str = "mxfuns";
const BASE_URL: &str = "https://www.mxfuns.com";
const ALLOWED_HOSTS: &[&str] = &["www.mxfuns.com", "mxfuns.com"];
const TYPE_PAGE_RE: &str = r"/type/\d+-(\d+)\.html";
const SEARCH_PAGE_RE: &str = r"----------(\d+)---\.html";

struct MxFunsPlugin;

#[derive(Clone)]
struct AnimeLink {
    series: String,
    source: String,
    ep: u32,
}

impl AnimeLink {
    fn id(&self) -> String {
        if self.source.is_empty() && self.ep == 1 {
            self.series.clone()
        } else {
            format!("{}:{}:{}", self.series, self.source, self.ep)
        }
    }

    fn url(&self) -> String {
        if self.source.is_empty() {
            format!("{BASE_URL}/anime/{}.html", self.series)
        } else {
            format!("{BASE_URL}/anime/{}/play/{}/{}.html", self.series, self.source, self.ep)
        }
    }
}

fn parse_anime_link(raw_url: &str) -> Option<AnimeLink> {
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
    if parts.first() != Some(&"anime") || !parts.last()?.ends_with(".html") {
        return None;
    }
    let key = parts.get(1)?.trim_end_matches(".html");
    if key.is_empty() || !key.bytes().all(|b| b.is_ascii_alphanumeric()) {
        return None;
    }
    if parts.len() == 2 {
        return Some(AnimeLink {
            series: key.to_string(),
            source: String::new(),
            ep: 1,
        });
    }
    if parts.len() == 5 && parts[2] == "play" {
        let source = parts[3];
        let ep = parts[4].trim_end_matches(".html").parse::<u32>().ok()?;
        if !source.is_empty() && source.bytes().all(|b| b.is_ascii_digit()) && ep > 0 {
            return Some(AnimeLink {
                series: key.to_string(),
                source: source.to_string(),
                ep,
            });
        }
    }
    None
}

fn build_feed_url(req: &FeedRequest) -> String {
    let page = req.page.max(1);
    let query = req.query.as_deref().map(str::trim).unwrap_or("");
    if !query.is_empty() {
        let term = host_kit::encode_path_segment(query).replace('-', "%2D");
        let p = if page > 1 { page.to_string() } else { String::new() };
        return format!("{BASE_URL}/search/{term}----------{p}---.html");
    }
    let sec = req.section_id.trim();
    let type_id = if matches!(sec, "1" | "2" | "3" | "4" | "5" | "24") {
        sec
    } else {
        "1"
    };
    if page > 1 {
        format!("{BASE_URL}/type/{type_id}-{page}.html")
    } else {
        format!("{BASE_URL}/type/{type_id}.html")
    }
}

fn parse_cards(kit: &dyn KitOps, html: &str) -> Vec<MediaCard> {
    let mut seen = HashSet::new();
    let mut items = Vec::new();
    for a_html in kit.html_select_html(html, "a[href][data-original], a[href]") {
        let Some(href) = kit.html_select_first_attr(&a_html, "a", "href") else {
            continue;
        };
        let Some(link) = parse_anime_link(&href) else {
            continue;
        };
        if !link.source.is_empty() || !seen.insert(link.series.clone()) {
            continue;
        }
        let title = kit
            .html_select_first_attr(&a_html, "a", "title")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| kit.html_select_first_attr(&a_html, "img", "alt").filter(|s| !s.trim().is_empty()))
            .map(|s| kit.clean_text(&s))
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        let raw_cover = kit
            .html_select_first_attr(&a_html, "a", "data-original")
            .or_else(|| kit.html_select_first_attr(&a_html, "img", "data-original"))
            .or_else(|| kit.html_select_first_attr(&a_html, "img", "src"))
            .unwrap_or_default()
            .replace("//upload/", "/upload/");
        let cover_url = kit.resolve_url(BASE_URL, &raw_cover).unwrap_or_default();
        let subtitle = kit.html_select_text(&a_html, "span b").into_iter().last();
        items.push(into_wit_media_card(
            ParsedCard {
                site_id: SITE_ID.to_string(),
                id: link.series.clone(),
                title,
                url: link.url(),
                cover_url,
                subtitle,
                duration_seconds: None,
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
        .html_select_attr(html, "a[href]", "href")
        .into_iter()
        .filter_map(|h| {
            kit.regex_find(TYPE_PAGE_RE, &h, 1)
                .or_else(|| kit.regex_find(SEARCH_PAGE_RE, &h, 1))
        })
        .filter_map(|s| s.parse::<u32>().ok())
        .max();
    max_page.is_some_and(|last| current_page < last)
}

fn extract_player_aaaa(kit: &dyn KitOps, html: &str) -> Vec<ParsedStream> {
    if let Some(json) = kit.js_extract_brace_object(html, "player_aaaa=") {
        if let Some(raw_url) = kit.json_get_string(&json, "url").filter(|s| !s.is_empty()) {
            let encrypt = kit.json_get_i64(&json, "encrypt").unwrap_or(0);
            let final_url = match encrypt {
                0 => raw_url,
                1 => host_kit::decode_url_component(&raw_url),
                _ => String::new(),
            };
            if final_url.starts_with("http://") || final_url.starts_with("https://") {
                let is_hls = final_url.to_ascii_lowercase().contains(".m3u8");
                return vec![ParsedStream {
                    label: if is_hls { "HLS".to_string() } else { "MP4".to_string() },
                    url: final_url,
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
                }];
            }
        }
    }
    extract_stream_urls_from_html_or_packed(kit, html, BASE_URL)
}

fn run_feed(req: &FeedRequest) -> Result<FeedPage, PluginError> {
    let kit = WitHostKit;
    let html = http_get_text(&build_feed_url(req), referer_header(BASE_URL), "page")?;
    let page = req.page.max(1);
    let items = parse_cards(&kit, &html);
    let has_next = parse_has_next(&kit, &html, page);
    Ok(FeedPage {
        items,
        page,
        has_next,
        next_cursor: has_next.then(|| page.saturating_add(1).to_string()),
    })
}

impl CoreGuest for MxFunsPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "MX动漫".to_string(),
            primary_kind: MediaKind::Video,
            supported_kinds: vec![MediaKind::Video],
            version: "1.0.0".to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: ALLOWED_HOSTS.iter().map(|s| (*s).to_string()).collect(),
            media_hosts: ALLOWED_HOSTS.iter().map(|s| (*s).to_string()).collect(),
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
        let Some(link) = parse_anime_link(&raw_url) else {
            return Ok(None);
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Video,
            target_id: link.id(),
            canonical_url: link.url(),
        }))
    }
}

impl SourcesGuest for MxFunsPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let page = run_feed(&FeedRequest {
            section_id: "1".to_string(),
            query: None,
            sort: "default".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        })?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "1".to_string(),
                title: "日漫".to_string(),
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
        let target = parse_anime_link(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::HostNotAllowed,
            detail: "Invalid MXFuns anime URL".to_string(),
            retry_after_secs: None,
        })?;
        let series_url = format!("{BASE_URL}/anime/{}.html", target.series);
        let series_html = http_get_text(&series_url, referer_header(BASE_URL), "page")?;
        let title = kit
            .html_select_first_text(&series_html, "h1")
            .filter(|s| !s.is_empty())
            .ok_or_else(|| parse_error("MXFuns detail missing anime title"))?;
        let cover_url = kit
            .html_select_first_attr(&series_html, "img[data-original]", "data-original")
            .or_else(|| kit.html_select_first_attr(&series_html, "img[src]", "src"))
            .map(|s| s.replace("//upload/", "/upload/"))
            .and_then(|s| kit.resolve_url(BASE_URL, &s))
            .unwrap_or_default();
        let description = kit
            .html_select_first_text(&series_html, "p.desc")
            .map(|s| s.trim_start_matches("简介：").to_string())
            .unwrap_or_default();

        let mut seen_eps = HashSet::new();
        let mut related = Vec::new();
        let mut selected: Option<AnimeLink> = None;
        for a_html in kit.html_select_html(&series_html, "a[href*='/play/']") {
            let Some(href) = kit.html_select_first_attr(&a_html, "a", "href") else {
                continue;
            };
            let Some(ep_link) = parse_anime_link(&href) else {
                continue;
            };
            if ep_link.series != target.series || ep_link.source.is_empty() {
                continue;
            }
            let ep_label = kit
                .html_select_first_text(&a_html, "a")
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| format!("第{}集", ep_link.ep));
            if ep_label == "立即播放" || !seen_eps.insert(ep_link.id()) {
                continue;
            }
            if selected.is_none()
                && ep_link.ep == target.ep
                && (target.source.is_empty() || target.source == ep_link.source)
            {
                selected = Some(ep_link.clone());
            }
            related.push(MediaCard {
                site_id: SITE_ID.to_string(),
                id: ep_link.id(),
                title: format!("{title} · {ep_label}"),
                url: ep_link.url(),
                cover_url: cover_url.clone(),
                kind: MediaKind::Video,
                subtitle: Some(format!("线路 {}", ep_link.source)),
                duration_seconds: None,
                page_count: None,
                tags: Vec::new(),
                extra: vec![KvPair {
                    key: "episode".to_string(),
                    value: ep_label,
                }],
            });
        }

        let active = selected.unwrap_or_else(|| target.clone());
        let headers = referer_header(BASE_URL);
        let mut streams = Vec::new();
        if !active.source.is_empty() {
            if let Ok(play_html) = http_get_text(&active.url(), referer_header(BASE_URL), "page") {
                streams = extract_player_aaaa(&kit, &play_html)
                    .into_iter()
                    .map(|s| into_wit_video_stream(s, headers.clone()))
                    .collect();
            }
        }
        if streams.is_empty() {
            streams = extract_player_aaaa(&kit, &series_html)
                .into_iter()
                .map(|s| into_wit_video_stream(s, headers.clone()))
                .collect();
        }

        Ok(VideoDetail {
            item: into_wit_media_card(
                ParsedCard {
                    site_id: SITE_ID.to_string(),
                    id: active.id(),
                    title,
                    url: active.url(),
                    cover_url,
                    subtitle: None,
                    duration_seconds: None,
                    page_count: None,
                    tags: Vec::new(),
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

impl AuthGuest for MxFunsPlugin {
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

impl MediaGuest for MxFunsPlugin {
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

raven_shared_kit::export_raven_plugin!(MxFunsPlugin with_types_in raven_shared_kit);
