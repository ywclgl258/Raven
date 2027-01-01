use std::collections::HashSet;

use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::raven_shared_engine::video::{
    extract_stream_urls_from_html_or_packed, parse_duration_seconds,
};
use raven_shared_kit::raven_shared_engine::{KitOps, ParsedCard};
use raven_shared_kit::{
    host_matches, http_get_text, into_wit_media_card, into_wit_video_stream, parse_error,
    referer_header, unsupported_error, url_path, AuthMode, AuthSessionInfo, CapabilityFlags,
    CommentPage, DirectoryEntry, DirectoryPage, FeedPage, FeedRequest, GalleryDetail,
    GalleryPageInfo, HomeFeed, HomeSection, KvPair, MediaCard, MediaKind, NovelChapterContent,
    NovelDetail, PacingPolicy, PluginError, PluginErrorCode, ResolvedLink, SeriesDetail,
    SiteDescriptor, StripSlice, UnwrappedMedia, VideoDetail, WitHostKit,
};

const SITE_ID: &str = "missav";
const BASE_URL: &str = "https://missav.ws";
const ALLOWED_HOSTS: &[&str] = &["missav.ws", "missav.media", "missav.live", "missav123.com", "www.missav.ws"];
const PAGE_PARAM_RE: &str = r"[?&]page=(\d+)";
const NON_VIDEO_SEGMENTS: &[&str] = &[
    "new",
    "release",
    "search",
    "genres",
    "actresses",
    "makers",
    "series",
    "labels",
    "tags",
    "today-hot",
    "weekly-hot",
    "monthly-hot",
    "uncensored-leak",
    "chinese-subtitle",
];

struct MissavPlugin;

fn is_lang_segment(seg: &str) -> bool {
    matches!(
        seg.to_ascii_lowercase().as_str(),
        "cn" | "zh" | "en" | "ja" | "ko" | "ms" | "th" | "de" | "fr" | "vi" | "id" | "fil" | "pt"
    )
}

fn is_mirror_segment(seg: &str) -> bool {
    seg.len() >= 3
        && seg.to_ascii_lowercase().starts_with("dm")
        && seg[2..].bytes().all(|b| b.is_ascii_digit())
}

fn canonical_video_url(raw: &str) -> Option<(String, String)> {
    let candidate = if raw.starts_with('/') {
        format!("{BASE_URL}{raw}")
    } else {
        raw.trim().to_string()
    };
    if !host_matches(&candidate, ALLOWED_HOSTS) {
        return None;
    }
    let parts: Vec<&str> = url_path(&candidate)
        .trim_matches('/')
        .split('/')
        .filter(|s| !s.is_empty())
        .collect();
    let code = match parts.as_slice() {
        [c] => *c,
        [a, c] if is_lang_segment(a) || is_mirror_segment(a) => *c,
        [m, l, c] if is_mirror_segment(m) && is_lang_segment(l) => *c,
        _ => return None,
    };
    let lower = code.to_ascii_lowercase();
    if NON_VIDEO_SEGMENTS.contains(&lower.as_str()) {
        return None;
    }
    if !code.bytes().any(|b| b.is_ascii_digit())
        || !code
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
    {
        return None;
    }
    Some((code.to_string(), format!("{BASE_URL}/{code}")))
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
    let section = req.section_id.trim();
    let scope = req
        .filters
        .iter()
        .find(|kv| kv.key.eq_ignore_ascii_case("scope"))
        .map(|kv| kv.value.trim().to_ascii_lowercase())
        .unwrap_or_default();

    let sort_param = match req.sort.trim().to_ascii_lowercase().as_str() {
        "views" => Some("views"),
        "views_today" => Some("today_views"),
        "views_week" => Some("weekly_views"),
        "views_month" | "popular" => Some("monthly_views"),
        "likes" | "saved" => Some("saved"),
        "newest" | "recent" if !query.is_empty() && scope != "tag" && scope != "author" => {
            Some("released_at")
        }
        _ => None,
    };
    let with_sort = |u: String| match sort_param {
        Some(s) => format!("{u}?sort={s}"),
        None => u,
    };

    if !query.is_empty() {
        let enc = host_kit::encode_path_segment(query);
        let url = match scope.as_str() {
            "tag" => with_sort(format!("{BASE_URL}/genres/{enc}")),
            "author" => with_sort(format!("{BASE_URL}/actresses/{enc}")),
            _ => with_sort(format!("{BASE_URL}/search/{enc}")),
        };
        return append_page(&url, page);
    }

    let base_route = match section {
        "popular" => format!("{BASE_URL}/new?sort=monthly_views"),
        "today-hot" | "weekly-hot" | "monthly-hot" => format!("{BASE_URL}/{section}"),
        "" => with_sort(format!("{BASE_URL}/new")),
        other => with_sort(format!("{BASE_URL}/{}", other.trim_matches('/'))),
    };
    append_page(&base_route, page)
}

fn parse_cards(kit: &dyn KitOps, html: &str, exclude_id: Option<&str>) -> Vec<MediaCard> {
    let cards = kit.html_select_html(html, "div.thumbnail.group");
    let mut seen = HashSet::new();
    let mut items = Vec::with_capacity(cards.len());
    for card in cards {
        let Some(href) = kit.html_select_first_attr(&card, "a[href]", "href") else {
            continue;
        };
        let Some((id, canonical)) = canonical_video_url(&href) else {
            continue;
        };
        if exclude_id == Some(id.as_str()) || !seen.insert(id.clone()) {
            continue;
        }
        let title = kit
            .html_select_first_text(&card, "div.truncate a")
            .filter(|s| !s.is_empty())
            .or_else(|| kit.html_select_first_attr(&card, "img[alt]", "alt").map(|s| kit.clean_text(&s)))
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        let thumb = kit
            .html_select_first_attr(&card, "img", "data-src")
            .or_else(|| kit.html_select_first_attr(&card, "img", "src"))
            .unwrap_or_default();
        let cover_url = kit.resolve_url(BASE_URL, &thumb).unwrap_or_default();
        let duration_seconds = kit
            .html_select_first_text(&card, "span.absolute")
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
    kit.html_select_attr(html, r#"a[href*="page="]"#, "href")
        .into_iter()
        .filter_map(|h| kit.regex_find(PAGE_PARAM_RE, &h, 1))
        .filter_map(|s| s.parse::<u32>().ok())
        .max()
        .is_some_and(|last| current_page < last)
}

fn run_feed(req: &FeedRequest) -> Result<FeedPage, PluginError> {
    let kit = WitHostKit;
    let url = build_feed_url(req);
    let html = http_get_text(&url, referer_header(BASE_URL), "page")?;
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

impl CoreGuest for MissavPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "MissAV".to_string(),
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
                min_interval_ms: 500,
                image_interval_ms: 200,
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
        let Some((code, canonical)) = canonical_video_url(&raw_url) else {
            return Ok(None);
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Video,
            target_id: code,
            canonical_url: canonical,
        }))
    }
}

impl SourcesGuest for MissavPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let latest = run_feed(&FeedRequest {
            section_id: "new".to_string(),
            query: None,
            sort: "default".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        })?;
        let mut sections = vec![HomeSection {
            id: "new".to_string(),
            title: "最近更新".to_string(),
            items: latest.items,
        }];
        if let Ok(hot) = run_feed(&FeedRequest {
            section_id: "today-hot".to_string(),
            query: None,
            sort: "popular".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        }) {
            if !hot.items.is_empty() {
                sections.push(HomeSection {
                    id: "today-hot".to_string(),
                    title: "今日热门".to_string(),
                    items: hot.items,
                });
            }
        }
        Ok(HomeFeed {
            sections,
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
        let (id, canonical) = canonical_video_url(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::HostNotAllowed,
            detail: "Invalid MissAV video URL".to_string(),
            retry_after_secs: None,
        })?;
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let parsed_streams = extract_stream_urls_from_html_or_packed(&kit, &html, BASE_URL);
        if parsed_streams.is_empty() {
            return Err(parse_error("MissAV detail has no playable HLS/MP4 streams"));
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
            .html_select_first_attr(&html, "video.player", "data-poster")
            .or_else(|| kit.html_select_first_attr(&html, r#"meta[property="og:image"]"#, "content"))
            .and_then(|s| kit.resolve_url(BASE_URL, &s))
            .unwrap_or_default();
        let duration_seconds = kit
            .html_select_first_attr(&html, r#"meta[property="og:video:duration"]"#, "content")
            .and_then(|s| parse_duration_seconds(&s));
        let description = kit
            .html_select_first_attr(&html, r#"meta[property="og:description"]"#, "content")
            .map(|s| kit.clean_text(&s))
            .unwrap_or_default();
        let authors: Vec<String> = kit
            .html_select_text(&html, r#"a[href*="/actresses/"]"#)
            .into_iter()
            .map(|s| kit.clean_text(&s))
            .filter(|s| !s.is_empty())
            .collect();
        let tags: Vec<String> = kit
            .html_select_text(&html, r#"a[href*="/genres/"], a[href*="/tags/"]"#)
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
                    subtitle: authors.first().cloned(),
                    duration_seconds,
                    page_count: None,
                    tags,
                },
                MediaKind::Video,
            ),
            description,
            authors,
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
        let seg = match scope.trim() {
            "genres" | "actresses" | "makers" => scope.trim(),
            _ => return Err(unsupported_error("load-directory")),
        };
        let url = append_page(&format!("{BASE_URL}/{seg}"), page);
        let html = http_get_text(&url, referer_header(BASE_URL), "page")?;
        let sel = format!(r#"a[href*="/{seg}/"]"#);
        let mut seen = HashSet::new();
        let mut entries = Vec::new();
        for a_html in kit.html_select_html(&html, &sel) {
            let Some(href) = kit.html_select_first_attr(&a_html, "a", "href") else {
                continue;
            };
            let Some(abs) = kit.resolve_url(BASE_URL, &href) else {
                continue;
            };
            let slug = url_path(&abs)
                .trim_end_matches('/')
                .rsplit('/')
                .next()
                .unwrap_or("")
                .to_string();
            if slug.is_empty() || slug == "ranking" || !seen.insert(slug.clone()) {
                continue;
            }
            let name = kit
                .html_select_first_text(&a_html, "a")
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| slug.clone());
            entries.push(DirectoryEntry {
                id: slug.clone(),
                name,
                slug,
                url: abs,
                count: None,
                cover_url: None,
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

impl AuthGuest for MissavPlugin {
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

impl MediaGuest for MissavPlugin {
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

raven_shared_kit::export_raven_plugin!(MissavPlugin with_types_in raven_shared_kit);
