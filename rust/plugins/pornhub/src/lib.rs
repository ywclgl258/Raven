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
    referer_header, unsupported_error, url_encode_component, url_path, AuthMode, AuthSessionInfo,
    CapabilityFlags, CommentItem, CommentPage, DirectoryEntry, DirectoryPage, FeedPage,
    FeedRequest, GalleryDetail, GalleryPageInfo, HomeFeed, HomeSection, KvPair, MediaCard,
    MediaKind, NovelChapterContent, NovelDetail, PacingPolicy, PluginError, PluginErrorCode,
    ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice, UnwrappedMedia, VideoDetail,
    WitHostKit,
};

const SITE_ID: &str = "pornhub";
const BASE_URL: &str = "https://www.pornhub.com";
const ALLOWED_HOSTS: &[&str] = &["www.pornhub.com", "pornhub.com"];
const VIEWKEY_RE: &str = r"(?i)[?&]viewkey=([0-9a-z]{6,24})";
const EMBED_RE: &str = r"(?i)^/embed/([0-9a-z]{6,24})/?$";
const PAGE_PARAM_RE: &str = r"[?&]page=(\d+)";
const MEDIA_DEF_RE: &str =
    r#""height"\s*:\s*(\d+)[^\{\}]*?"format"\s*:\s*"(hls|mp4)"[^\{\}]*?"videoUrl"\s*:\s*"(https?:[^"]+)""#;

struct PornhubPlugin;

fn extract_viewkey(kit: &dyn KitOps, raw_url: &str) -> Option<String> {
    if !host_matches(raw_url, ALLOWED_HOSTS) {
        return None;
    }
    kit.regex_find(VIEWKEY_RE, raw_url, 1)
        .or_else(|| kit.regex_find(EMBED_RE, url_path(raw_url), 1))
}

fn append_page(url: &str, page: u32) -> String {
    if page <= 1 {
        return url.to_string();
    }
    let sep = if url.contains('?') { '&' } else { '?' };
    format!("{url}{sep}page={page}")
}

fn sort_to_order(sort: &str) -> &'static str {
    match sort.trim().to_ascii_lowercase().as_str() {
        "featured" | "trending" => "ht",
        "mostviewed" | "views" | "popular" => "mv",
        "toprated" | "rating" | "likes" => "tr",
        "longest" | "duration" => "lg",
        _ => "cm",
    }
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
    let category = req
        .filters
        .iter()
        .find(|kv| kv.key.eq_ignore_ascii_case("category"))
        .map(|kv| kv.value.trim())
        .unwrap_or("");

    if !query.is_empty() {
        if scope == "author" {
            let slug = query
                .to_ascii_lowercase()
                .replace(' ', "-")
                .trim_matches('-')
                .to_string();
            let kind = match section {
                "pornstar" | "model" | "channels" | "users" => section,
                _ => "model",
            };
            return append_page(&format!("{BASE_URL}/{kind}/{slug}/videos"), page);
        }
        let order = match req.sort.trim().to_ascii_lowercase().as_str() {
            "newest" | "recent" => "&o=mr",
            "views" | "popular" => "&o=mv",
            "rating" | "likes" => "&o=tr",
            "duration" => "&o=lg",
            _ => "",
        };
        return append_page(
            &format!("{BASE_URL}/video/search?search={}{order}", url_encode_component(query)),
            page,
        );
    }
    if !category.is_empty() {
        let ord = sort_to_order(&req.sort);
        return if category.bytes().all(|b| b.is_ascii_digit()) {
            append_page(&format!("{BASE_URL}/video?c={category}&o={ord}"), page)
        } else {
            append_page(
                &format!(
                    "{BASE_URL}/categories/{}?o={ord}",
                    host_kit::encode_path_segment(category)
                ),
                page,
            )
        };
    }
    let ord = match section {
        "featured" => "ht",
        "mostviewed" => "mv",
        "toprated" => "tr",
        "longest" => "lg",
        _ => sort_to_order(&req.sort),
    };
    append_page(&format!("{BASE_URL}/video?o={ord}"), page)
}

fn parse_cards(kit: &dyn KitOps, html: &str, exclude_id: Option<&str>) -> Vec<MediaCard> {
    let mut blocks = kit.html_select_html(html, "li.pcVideoListItem, div.pcVideoListItem");
    if blocks.is_empty() {
        blocks = kit.html_select_html(html, "li[data-video-vkey], div[data-video-vkey], li.videoblock");
    }
    let mut seen = HashSet::new();
    let mut items = Vec::with_capacity(blocks.len());
    for block in blocks {
        let href = kit
            .html_select_first_attr(&block, "a[href*=viewkey]", "href")
            .unwrap_or_default();
        let key = kit
            .html_select_first_attr(&block, "li, div", "data-video-vkey")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| kit.regex_find(VIEWKEY_RE, &href, 1))
            .unwrap_or_default();
        if key.is_empty() || exclude_id == Some(key.as_str()) || !seen.insert(key.clone()) {
            continue;
        }
        let title = kit
            .html_select_first_attr(&block, "span.title a[href*=viewkey], div.title a[href*=viewkey]", "title")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| kit.html_select_first_text(&block, "span.title a[href*=viewkey], div.title a[href*=viewkey]"))
            .or_else(|| kit.html_select_first_attr(&block, "a[href*=viewkey]", "title"))
            .or_else(|| kit.html_select_first_text(&block, "a[href*=viewkey]"))
            .map(|s| kit.clean_text(&s))
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        let cover = kit
            .html_select_first_attr(&block, "img", "data-image")
            .or_else(|| kit.html_select_first_attr(&block, "img", "data-src"))
            .or_else(|| kit.html_select_first_attr(&block, "img", "data-thumb_url"))
            .or_else(|| kit.html_select_first_attr(&block, "img", "src"))
            .filter(|s| !s.trim().is_empty() && !s.trim().to_ascii_lowercase().starts_with("data:"))
            .and_then(|s| kit.resolve_url(BASE_URL, &s))
            .unwrap_or_default();
        let duration_seconds = kit
            .html_select_first_text(&block, "var.duration, div.duration span.time, span.time")
            .and_then(|d| parse_duration_seconds(&d));
        let author = kit
            .html_select_first_text(&block, ".usernameWrap a, .videoUploaderBlock a")
            .filter(|s| !s.is_empty());
        items.push(into_wit_media_card(
            ParsedCard {
                site_id: SITE_ID.to_string(),
                id: key.clone(),
                title,
                url: format!("{BASE_URL}/view_video.php?viewkey={key}"),
                cover_url: cover,
                subtitle: author,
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
    kit.html_select_attr(html, r#"a[href*="page="], li.page_number a[href]"#, "href")
        .into_iter()
        .filter_map(|h| kit.regex_find(PAGE_PARAM_RE, &h, 1))
        .filter_map(|s| s.parse::<u32>().ok())
        .max()
        .is_some_and(|last| current_page < last)
}

fn extract_streams(kit: &dyn KitOps, html: &str) -> Vec<ParsedStream> {
    let mut streams = Vec::new();
    let mut seen = HashSet::new();

    // 1. Structured JSON array after mediaDefinitions
    if let Some(idx) = html.find("mediaDefinitions") {
        let rest = &html[idx..];
        if let Some(start) = rest.find('[') {
            if let Some(arr_slice) = extract_balanced_brackets(&rest[start..]) {
                for item in kit.json_get_array(arr_slice, "") {
                    let raw = kit
                        .json_get_string(&item, "videoUrl")
                        .unwrap_or_default()
                        .replace("\\/", "/");
                    if !raw.starts_with("http://") && !raw.starts_with("https://") {
                        continue;
                    }
                    if raw.contains("/video/get_media") {
                        continue;
                    }
                    if !seen.insert(raw.clone()) {
                        continue;
                    }
                    let fmt = kit
                        .json_get_string(&item, "format")
                        .unwrap_or_default()
                        .to_ascii_lowercase();
                    let is_hls = fmt == "hls"
                        || raw
                            .split('?')
                            .next()
                            .unwrap_or(&raw)
                            .to_ascii_lowercase()
                            .ends_with(".m3u8");
                    let height = kit
                        .json_get_i64(&item, "height")
                        .filter(|&h| h > 0)
                        .map(|h| h as u32)
                        .or_else(|| {
                            kit.json_get_string(&item, "quality")
                                .and_then(|q| parse_quality_height(&q))
                        });
                    let label = match (is_hls, height) {
                        (false, Some(h)) => format!("{h}p MP4"),
                        (false, None) => "MP4 原画".to_string(),
                        (true, Some(h)) => format!("{h}p"),
                        (true, None) => "HLS".to_string(),
                    };
                    streams.push(ParsedStream {
                        label,
                        url: raw,
                        quality_height: height,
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
            }
        }
    }

    // 2. Regex fallback for non-strict JS object literals
    if streams.is_empty() {
        let hs = kit.regex_find_all(MEDIA_DEF_RE, html, 1);
        let fmts = kit.regex_find_all(MEDIA_DEF_RE, html, 2);
        let urls = kit.regex_find_all(MEDIA_DEF_RE, html, 3);
        for ((h_s, fmt), raw) in hs.into_iter().zip(fmts).zip(urls) {
            let cleaned = host_kit::js_unescape_string(&raw);
            if cleaned.contains("/video/get_media") || !seen.insert(cleaned.clone()) {
                continue;
            }
            let is_hls = fmt.eq_ignore_ascii_case("hls");
            let height = h_s.parse::<u32>().ok().filter(|&h| h > 0);
            let label = height
                .map(|h| if is_hls { format!("{h}p") } else { format!("{h}p MP4") })
                .unwrap_or_else(|| if is_hls { "HLS".to_string() } else { "MP4".to_string() });
            streams.push(ParsedStream {
                label,
                url: cleaned,
                quality_height: height,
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
    }

    if streams.is_empty() {
        streams = extract_stream_urls_from_html_or_packed(kit, html, BASE_URL);
    }
    streams.sort_by(|a, b| {
        b.is_hls
            .cmp(&a.is_hls)
            .then_with(|| b.quality_height.unwrap_or(0).cmp(&a.quality_height.unwrap_or(0)))
    });
    streams
}

fn extract_balanced_brackets(s: &str) -> Option<&str> {
    let mut depth: i32 = 0;
    let mut in_str = false;
    let mut escaped = false;
    for (idx, b) in s.bytes().enumerate() {
        if in_str {
            if escaped {
                escaped = false;
            } else if b == b'\\' {
                escaped = true;
            } else if b == b'"' {
                in_str = false;
            }
            continue;
        }
        match b {
            b'"' => in_str = true,
            b'[' => depth += 1,
            b']' => {
                depth -= 1;
                if depth == 0 {
                    return Some(&s[..=idx]);
                }
            }
            _ => {}
        }
    }
    None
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

impl CoreGuest for PornhubPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "Pornhub".to_string(),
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
                comments: true,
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
        let Some(key) = extract_viewkey(&kit, &raw_url) else {
            return Ok(None);
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Video,
            target_id: key.clone(),
            canonical_url: format!("{BASE_URL}/view_video.php?viewkey={key}"),
        }))
    }
}

impl SourcesGuest for PornhubPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let latest = run_feed(&FeedRequest {
            section_id: "newest".to_string(),
            query: None,
            sort: "newest".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        })?;
        let mut sections = vec![HomeSection {
            id: "newest".to_string(),
            title: "最新".to_string(),
            items: latest.items,
        }];
        if let Ok(featured) = run_feed(&FeedRequest {
            section_id: "featured".to_string(),
            query: None,
            sort: "trending".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        }) {
            if !featured.items.is_empty() {
                sections.push(HomeSection {
                    id: "featured".to_string(),
                    title: "热门精选".to_string(),
                    items: featured.items,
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
        let key = extract_viewkey(&kit, &url).ok_or_else(|| PluginError {
            code: PluginErrorCode::HostNotAllowed,
            detail: "Invalid Pornhub video URL".to_string(),
            retry_after_secs: None,
        })?;
        let canonical = format!("{BASE_URL}/view_video.php?viewkey={key}");
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let parsed_streams = extract_streams(&kit, &html);
        if parsed_streams.is_empty() {
            return Err(parse_error("Pornhub detail has no playable streams"));
        }
        let headers = referer_header(BASE_URL);
        let download_streams = parsed_streams
            .iter()
            .filter(|s| !s.is_hls)
            .cloned()
            .map(|s| into_wit_video_stream(s, headers.clone()))
            .collect();
        let streams = parsed_streams
            .into_iter()
            .map(|s| into_wit_video_stream(s, headers.clone()))
            .collect();
        let title = kit
            .html_select_first_text(&html, "h1.title span, h1.title")
            .filter(|s| !s.is_empty())
            .or_else(|| {
                kit.html_select_first_attr(&html, r#"meta[property="og:title"]"#, "content")
                    .map(|s| kit.clean_text(&s))
            })
            .unwrap_or_else(|| format!("Video {key}"));
        let cover_url = kit
            .html_select_first_attr(&html, r#"meta[property="og:image"]"#, "content")
            .and_then(|s| kit.resolve_url(BASE_URL, &s))
            .unwrap_or_default();
        let duration_seconds = kit
            .html_select_first_attr(
                &html,
                r#"meta[property="video:duration"], meta[property="og:video:duration"]"#,
                "content",
            )
            .and_then(|s| parse_duration_seconds(&s))
            .or_else(|| {
                kit.regex_find(r#""video_duration"\s*:\s*"?(\d+)"?"#, &html, 1)
                    .and_then(|s| s.parse::<u32>().ok())
            });
        let description = kit
            .html_select_first_attr(&html, r#"meta[property="og:description"]"#, "content")
            .map(|s| kit.clean_text(&s))
            .unwrap_or_default();
        let authors: Vec<String> = kit
            .html_select_text(
                &html,
                ".pornstarsWrapper a, .video-detailed-info a[href*='/pornstar/'], a[href*='/model/']",
            )
            .into_iter()
            .map(|s| kit.clean_text(&s))
            .filter(|s| !s.is_empty())
            .take(12)
            .collect();
        let tags: Vec<String> = kit
            .html_select_text(&html, ".tagsWrapper a, a[href*='tags/']")
            .into_iter()
            .map(|s| kit.clean_text(&s))
            .filter(|s| !s.is_empty())
            .take(24)
            .collect();
        let related = parse_cards(&kit, &html, Some(&key));

        Ok(VideoDetail {
            item: into_wit_media_card(
                ParsedCard {
                    site_id: SITE_ID.to_string(),
                    id: key,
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
            download_streams,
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
        if page > 1 {
            return Ok(DirectoryPage {
                entries: Vec::new(),
                page,
                has_next: false,
            });
        }
        let seg = match scope.trim() {
            "categories" => "/categories/",
            "pornstars" => "/pornstar/",
            "channels" => "/channels/",
            _ => return Err(unsupported_error("load-directory")),
        };
        let url = format!("{BASE_URL}/{}", scope.trim());
        let html = http_get_text(&url, referer_header(BASE_URL), "page")?;
        let sel = format!(r#"a[href*="{seg}"]"#);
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
                .split(seg)
                .nth(1)
                .unwrap_or("")
                .trim_end_matches('/')
                .to_string();
            if slug.is_empty() || slug.contains('/') || !seen.insert(slug.clone()) {
                continue;
            }
            let name = kit
                .html_select_first_attr(&a_html, "a", "title")
                .filter(|s| !s.trim().is_empty())
                .or_else(|| kit.html_select_first_text(&a_html, "strong, span.title, .performerCardName, a"))
                .unwrap_or_else(|| slug.clone());
            let cover_url = kit
                .html_select_first_attr(&a_html, "img", "data-thumb_url")
                .or_else(|| kit.html_select_first_attr(&a_html, "img", "src"))
                .and_then(|s| kit.resolve_url(BASE_URL, &s));
            entries.push(DirectoryEntry {
                id: slug.clone(),
                name,
                slug,
                url: abs,
                count: None,
                cover_url,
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

    fn load_comments(target_id: String, page: u32) -> Result<CommentPage, PluginError> {
        let kit = WitHostKit;
        if page > 1 {
            return Ok(CommentPage {
                comments: Vec::new(),
                page,
                has_next: false,
            });
        }
        let key = extract_viewkey(&kit, &target_id).unwrap_or_else(|| target_id.trim().to_string());
        let html = http_get_text(
            &format!("{BASE_URL}/view_video.php?viewkey={key}"),
            referer_header(BASE_URL),
            "page",
        )?;
        let mut comments = Vec::new();
        for (idx, block) in kit
            .html_select_html(&html, "#cmtContent .commentBlock, .commentBlock")
            .into_iter()
            .take(100)
            .enumerate()
        {
            let body = kit
                .html_select_first_text(&block, ".commentMessage span, .commentMessage")
                .unwrap_or_default();
            if body.is_empty() {
                continue;
            }
            let author = kit
                .html_select_first_text(&block, ".usernameLink, .usernameWrap a, .userName")
                .unwrap_or_else(|| "User".to_string());
            let created_label = kit
                .html_select_first_text(&block, ".date, .commentDate")
                .unwrap_or_default();
            comments.push(CommentItem {
                id: format!("ph-c-{idx}"),
                author,
                body,
                created_label,
                likes: 0,
                parent_id: None,
            });
        }
        Ok(CommentPage {
            comments,
            page: 1,
            has_next: false,
        })
    }
}

impl AuthGuest for PornhubPlugin {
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

impl MediaGuest for PornhubPlugin {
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

raven_shared_kit::export_raven_plugin!(PornhubPlugin with_types_in raven_shared_kit);
