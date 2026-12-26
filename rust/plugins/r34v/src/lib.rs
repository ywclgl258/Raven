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
    referer_header, session_get, unsupported_error, url_path, AuthMode, AuthSessionInfo,
    CapabilityFlags, CommentItem, CommentPage, DirectoryEntry, DirectoryPage, FeedPage,
    FeedRequest, GalleryDetail, GalleryPageInfo, HomeFeed, HomeSection, KvPair, MediaCard,
    MediaKind, NovelChapterContent, NovelDetail, PacingPolicy, PluginError, PluginErrorCode,
    ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice, UnwrappedMedia, VideoDetail,
    WitHostKit,
};

const SITE_ID: &str = "r34v";
const BASE_URL: &str = "https://rule34video.com";
const ALLOWED_HOSTS: &[&str] = &["rule34video.com", "www.rule34video.com"];
const VIDEO_ID_RE: &str = r"/video/(\d+)/?";
const PAGE_OF_RE: &str = r"Page\s+([\d,]+)\s+of\s+([\d,]+)";
const PATH_PAGE_RE: &str = r"/(\d+)/?(?:\?.*)?$";
const FLASHVAR_FIELD_RE: &str = r#"([A-Za-z_][A-Za-z0-9_]*)\s*:\s*['"]([^'"]*)['"]"#;
const DL_QUALITY_RE: &str = r"(?i)(\d{3,4})p?\.mp4";

struct R34vPlugin;

fn is_challenge_html(html: &str) -> bool {
    let lower = html.to_ascii_lowercase();
    lower.contains("just a moment")
        || lower.contains("checking your browser")
        || lower.contains("cf-mitigated")
}

fn fetch_page(url: &str) -> Result<String, PluginError> {
    let html = http_get_text(url, referer_header(BASE_URL), "page")?;
    if is_challenge_html(&html) {
        return Err(PluginError {
            code: PluginErrorCode::ChallengeRequired,
            detail: "Rule34Video Cloudflare challenge required".to_string(),
            retry_after_secs: None,
        });
    }
    Ok(html)
}

fn slugify(raw: &str) -> String {
    raw.trim()
        .to_ascii_lowercase()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join("-")
}

fn sort_param(sort: &str) -> &'static str {
    match sort.trim().to_ascii_lowercase().as_str() {
        "newest" | "recent" => "post_date",
        "views" => "video_viewed",
        "views_today" | "today" => "video_viewed_today",
        "views_week" | "week" | "popular" => "video_viewed_week",
        "views_month" | "month" => "video_viewed_month",
        "likes" | "liked" => "most_favourited",
        "rating" | "rated" => "rating",
        "duration" | "longest" => "duration",
        "random" => "pseudo_rand",
        _ => "",
    }
}

fn build_feed_url(req: &FeedRequest) -> String {
    let page = req.page.max(1);
    let section = req.section_id.trim();
    let query = req.query.as_deref().map(str::trim).unwrap_or("");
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

    let mut is_search = false;
    let path = if section == "favorites" {
        return if page > 1 {
            format!("{BASE_URL}/my/favourites/videos/{page}/")
        } else {
            format!("{BASE_URL}/my/favourites/videos/")
        };
    } else if section == "watch-later" {
        return if page > 1 {
            format!("{BASE_URL}/my/favourites/videos-watch-later/{page}/")
        } else {
            format!("{BASE_URL}/my/favourites/videos-watch-later/")
        };
    } else if !query.is_empty() {
        match scope.as_str() {
            "tag" | "character" => format!("/tags/{}/", host_kit::encode_path_segment(&slugify(query))),
            "author" | "model" => format!("/models/{}/", host_kit::encode_path_segment(&slugify(query))),
            _ => {
                is_search = true;
                format!("/search/{}/", host_kit::encode_path_segment(query))
            }
        }
    } else if !category.is_empty() {
        format!("/categories/{}/", host_kit::encode_path_segment(category))
    } else if let Some(slug) = section.strip_prefix("channel:") {
        format!("/channels/{}/", host_kit::encode_path_segment(slug.trim()))
    } else {
        match section {
            "popular" | "most-popular" => "/most-popular/".to_string(),
            "rated" | "top-rated" => "/top-rated/".to_string(),
            "foryou" | "for-you" => "/for-you/".to_string(),
            _ => "/latest-updates/".to_string(),
        }
    };

    let page_suffix = if page > 1 && path != "/for-you/" {
        format!("{page}/")
    } else {
        String::new()
    };
    let sp = sort_param(&req.sort);
    let qs = if !sp.is_empty() && (sp != "post_date" || is_search) {
        format!("?sort_by={sp}")
    } else {
        String::new()
    };
    format!("{BASE_URL}{path}{page_suffix}{qs}")
}

fn parse_cards(kit: &dyn KitOps, html: &str, exclude_id: Option<&str>) -> Vec<MediaCard> {
    let mut blocks = kit.html_select_html(html, "div[data-video-card-id]");
    if blocks.is_empty() {
        blocks = kit.html_select_html(html, "div.item.thumb");
    }
    let mut seen = HashSet::new();
    let mut items = Vec::with_capacity(blocks.len());
    for block in blocks {
        let Some(href) = kit.html_select_first_attr(&block, r#"a.th, a[href*="/video/"]"#, "href") else {
            continue;
        };
        let Some(abs_url) = kit.resolve_url(BASE_URL, &href) else {
            continue;
        };
        let Some(id) = kit.regex_find(VIDEO_ID_RE, &abs_url, 1) else {
            continue;
        };
        if exclude_id == Some(id.as_str()) || !seen.insert(id.clone()) {
            continue;
        }
        let title = kit
            .html_select_first_text(&block, ".thumb_title")
            .filter(|s| !s.is_empty())
            .or_else(|| kit.html_select_first_attr(&block, "img", "alt").map(|s| kit.clean_text(&s)))
            .or_else(|| kit.html_select_first_attr(&block, r#"a.th, a[href*="/video/"]"#, "title").map(|s| kit.clean_text(&s)))
            .unwrap_or_else(|| format!("Video {id}"));
        let thumb = kit
            .html_select_first_attr(&block, "img", "data-rd-src")
            .or_else(|| kit.html_select_first_attr(&block, "img", "src"))
            .or_else(|| kit.html_select_first_attr(&block, "img", "data-src"))
            .filter(|s| !s.trim().is_empty() && !s.trim().to_ascii_lowercase().starts_with("data:"));
        let cover_url = thumb
            .as_deref()
            .and_then(|s| kit.resolve_url(BASE_URL, s))
            .unwrap_or_default();
        let duration_seconds = kit
            .html_select_first_text(&block, ".time")
            .and_then(|d| parse_duration_seconds(&d));
        let views = kit.html_select_first_text(&block, ".video-views-count").unwrap_or_default();
        let rating = kit
            .html_select_first_text(&block, ".video-card-meta__rating, .rating")
            .unwrap_or_default();
        let subtitle_parts: Vec<&str> = [views.as_str(), rating.as_str()]
            .into_iter()
            .filter(|s| !s.is_empty())
            .collect();
        let subtitle = (!subtitle_parts.is_empty()).then(|| subtitle_parts.join(" · "));
        let badge = kit.html_select_first_text(&block, ".futa").unwrap_or_default();
        let tags = if badge.is_empty() {
            Vec::new()
        } else {
            vec![badge]
        };
        items.push(into_wit_media_card(
            ParsedCard {
                site_id: SITE_ID.to_string(),
                id,
                title,
                url: abs_url,
                cover_url,
                subtitle,
                duration_seconds,
                page_count: None,
                tags,
            },
            MediaKind::Video,
        ));
    }
    items
}

fn parse_has_next(kit: &dyn KitOps, html: &str, current_page: u32) -> bool {
    for text in kit.html_select_text(html, "button.page-of, [data-rd-jump], nav.fs-pager button") {
        if let Some(total_s) = kit.regex_find(PAGE_OF_RE, &text, 2) {
            if let Ok(total) = total_s.replace(',', "").parse::<u32>() {
                return current_page < total;
            }
        }
    }
    let max_page = kit
        .html_select_attr(html, "nav a[data-page], .pagination a, .fs-pager a", "data-page")
        .into_iter()
        .chain(
            kit.html_select_attr(html, "nav a[data-page], .pagination a, .fs-pager a", "href")
                .into_iter()
                .filter_map(|h| kit.regex_find(PATH_PAGE_RE, &h, 1)),
        )
        .filter_map(|s| s.parse::<u32>().ok())
        .max();
    max_page.is_some_and(|total| current_page < total)
}

fn extract_flashvars(kit: &dyn KitOps, html: &str) -> Vec<(String, String)> {
    let Some(block) = kit.js_extract_brace_object(html, "flashvars") else {
        return Vec::new();
    };
    let keys = kit.regex_find_all(FLASHVAR_FIELD_RE, &block, 1);
    let vals = kit.regex_find_all(FLASHVAR_FIELD_RE, &block, 2);
    keys.into_iter()
        .zip(vals)
        .map(|(k, v)| (k, host_kit::js_unescape_string(&v)))
        .collect()
}

fn fv_get<'a>(fv: &'a [(String, String)], key: &str) -> Option<&'a str> {
    fv.iter()
        .find(|(k, _)| k == key)
        .map(|(_, v)| v.as_str())
        .filter(|s| !s.is_empty())
}

fn parse_detail(kit: &dyn KitOps, html: &str, url: &str) -> Result<VideoDetail, PluginError> {
    let fv = extract_flashvars(kit, html);
    let id = fv_get(&fv, "video_id")
        .map(str::to_string)
        .or_else(|| kit.regex_find(VIDEO_ID_RE, url, 1))
        .ok_or_else(|| parse_error("Rule34Video detail missing video ID"))?;

    let stream_keys = [
        "video_url",
        "video_alt_url",
        "video_alt_url2",
        "video_alt_url3",
        "video_alt_url4",
    ];
    let mut parsed_streams = Vec::new();
    let mut seen_labels = HashSet::new();
    for key in stream_keys {
        let Some(raw) = fv_get(&fv, key) else {
            continue;
        };
        let Some(resolved) = kit.resolve_url(BASE_URL, raw) else {
            continue;
        };
        let label_key = format!("{key}_text");
        let label = fv_get(&fv, &label_key)
            .map(|s| kit.clean_text(s))
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| "原画".to_string());
        if !seen_labels.insert(label.clone()) {
            continue;
        }
        let is_hls = resolved
            .split('?')
            .next()
            .unwrap_or(&resolved)
            .to_ascii_lowercase()
            .ends_with(".m3u8");
        let quality_height = parse_quality_height(&label).or_else(|| parse_quality_height(&resolved));
        parsed_streams.push(ParsedStream {
            label,
            url: resolved,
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
        parsed_streams = extract_stream_urls_from_html_or_packed(kit, html, BASE_URL);
    }
    parsed_streams.sort_by(|a, b| b.quality_height.unwrap_or(0).cmp(&a.quality_height.unwrap_or(0)));
    if parsed_streams.is_empty() {
        return Err(parse_error("Rule34Video detail has no playable streams"));
    }

    let headers = referer_header(BASE_URL);
    let streams: Vec<_> = parsed_streams
        .into_iter()
        .map(|s| into_wit_video_stream(s, headers.clone()))
        .collect();

    let mut download_streams = Vec::new();
    for href in kit.html_select_attr(html, r#"a[href*="download=true"]"#, "href") {
        let Some(resolved) = kit.resolve_url(BASE_URL, &href) else {
            continue;
        };
        let q = kit
            .regex_find(DL_QUALITY_RE, &href, 1)
            .and_then(|s| s.parse::<u32>().ok());
        let label = q.map(|h| format!("{h}p")).unwrap_or_else(|| "原画".to_string());
        download_streams.push(into_wit_video_stream(
            ParsedStream {
                label,
                url: resolved,
                quality_height: q,
                mime_type: Some("video/mp4".to_string()),
                is_hls: false,
            },
            headers.clone(),
        ));
    }

    let title = kit
        .html_select_first_text(html, "h1")
        .filter(|s| !s.is_empty())
        .or_else(|| fv_get(&fv, "video_title").map(|s| kit.clean_text(s)))
        .unwrap_or_else(|| format!("Video {id}"));
    let cover_url = fv_get(&fv, "preview_url")
        .and_then(|s| kit.resolve_url(BASE_URL, s))
        .or_else(|| {
            kit.html_select_first_attr(html, r#"meta[property="og:image"]"#, "content")
                .and_then(|s| kit.resolve_url(BASE_URL, &s))
        })
        .unwrap_or_default();
    let duration_seconds = fv_get(&fv, "video_duration")
        .and_then(parse_duration_seconds)
        .or_else(|| {
            kit.html_select_first_attr(html, "meta[itemprop=duration]", "content")
                .and_then(|s| parse_duration_seconds(&s))
        });
    let description = kit
        .html_select_first_text(html, ".vp-desc, .js-vp-desc")
        .unwrap_or_default();
    let authors: Vec<String> = kit
        .html_select_text(html, r#"a[href*="/models/"], a[href*="/artists/"]"#)
        .into_iter()
        .map(|s| kit.clean_text(&s))
        .filter(|s| !s.is_empty())
        .collect();
    let tags: Vec<String> = kit
        .html_select_text(html, r#"a[href*="/tags/"]"#)
        .into_iter()
        .map(|s| kit.clean_text(&s))
        .filter(|s| !s.is_empty())
        .take(40)
        .collect();
    let related = kit
        .html_select_first_attr(&html.replace("id=\"custom_list_videos_related_videos_items\"", "data-rel=\"1\""), "[data-rel]", "data-rel")
        .map(|_| parse_cards(kit, html, Some(&id)))
        .unwrap_or_default();

    Ok(VideoDetail {
        item: into_wit_media_card(
            ParsedCard {
                site_id: SITE_ID.to_string(),
                id,
                title,
                url: url.to_string(),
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

fn run_feed(req: &FeedRequest) -> Result<FeedPage, PluginError> {
    let kit = WitHostKit;
    let url = build_feed_url(req);
    let html = fetch_page(&url)?;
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

impl CoreGuest for R34vPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "Rule34Video".to_string(),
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
                auth: true,
                media_unwrap: false,
                image_unscramble: false,
                link_resolve: true,
                account_write: false,
            },
            pacing: PacingPolicy {
                min_interval_ms: 1_200,
                image_interval_ms: 350,
                burst: 1,
                rate_limit_cooldown_ms: 30_000,
                pace_media_requests: true,
                pace_image_hosts: false,
            },
        }
    }

    fn ping(input: String) -> String {
        format!("{SITE_ID}:{}", host_kit::normalize_url(&input))
    }

    fn resolve_link(raw_url: String) -> Result<Option<ResolvedLink>, PluginError> {
        if !host_matches(&raw_url, ALLOWED_HOSTS) {
            return Ok(None);
        }
        let kit = WitHostKit;
        let path = url_path(&raw_url);
        if let Some(id) = kit.regex_find(VIDEO_ID_RE, path, 1) {
            return Ok(Some(ResolvedLink {
                site_id: SITE_ID.to_string(),
                kind: MediaKind::Video,
                target_id: id.clone(),
                canonical_url: format!("{BASE_URL}/video/{id}/"),
            }));
        }
        Ok(None)
    }
}

impl SourcesGuest for R34vPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let latest = run_feed(&FeedRequest {
            section_id: "latest".to_string(),
            query: None,
            sort: "newest".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        })?;
        let mut sections = vec![HomeSection {
            id: "latest".to_string(),
            title: "最新更新".to_string(),
            items: latest.items,
        }];
        if let Ok(pop) = run_feed(&FeedRequest {
            section_id: "popular".to_string(),
            query: None,
            sort: "views_week".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        }) {
            if !pop.items.is_empty() {
                sections.push(HomeSection {
                    id: "popular".to_string(),
                    title: "本周热门".to_string(),
                    items: pop.items,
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
        let target = host_kit::resolve_url(BASE_URL, &url)
            .filter(|r| host_matches(r, ALLOWED_HOSTS))
            .ok_or_else(|| PluginError {
                code: PluginErrorCode::HostNotAllowed,
                detail: "Invalid Rule34Video URL".to_string(),
                retry_after_secs: None,
            })?;
        let html = fetch_page(&target)?;
        parse_detail(&kit, &html, &target)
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
        let suffix = if page > 1 { format!("{page}/") } else { String::new() };
        let url = match scope.trim() {
            "categories" | "tags" | "models" | "channels" => format!("{BASE_URL}/{}/{suffix}", scope.trim()),
            "works" => format!("{BASE_URL}/top-characters/"),
            "artists" => format!("{BASE_URL}/top-model/?sort=az"),
            _ => return Err(unsupported_error("load-directory")),
        };
        let html = fetch_page(&url)?;
        let selector = match scope.trim() {
            "works" => r#"a[href*="/top-characters/"]"#,
            "artists" => r#"a[href*="/models/"]"#,
            s if s == "categories" => r#"a[href*="/categories/"]"#,
            s if s == "tags" => r#"a[href*="/tags/"]"#,
            s if s == "models" => r#"a[href*="/models/"]"#,
            _ => r#"a[href*="/channels/"]"#,
        };
        let mut seen = HashSet::new();
        let mut entries = Vec::new();
        for a_html in kit.html_select_html(&html, selector) {
            let Some(href) = kit.html_select_first_attr(&a_html, "a", "href") else {
                continue;
            };
            let Some(abs_url) = kit.resolve_url(BASE_URL, &href) else {
                continue;
            };
            let slug = url_path(&abs_url)
                .trim_end_matches('/')
                .rsplit('/')
                .next()
                .unwrap_or("")
                .to_string();
            if slug.is_empty() || !seen.insert(slug.clone()) {
                continue;
            }
            let name = kit
                .html_select_first_text(&a_html, ".thumb_title, .name, .title, a")
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| slug.replace('-', " "));
            let cover_url = kit
                .html_select_first_attr(&a_html, "img", "data-rd-src")
                .or_else(|| kit.html_select_first_attr(&a_html, "img", "src"))
                .and_then(|s| kit.resolve_url(BASE_URL, &s));
            entries.push(DirectoryEntry {
                id: slug.clone(),
                name,
                slug,
                url: abs_url,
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

    fn load_comments(target_id: String, page: u32) -> Result<CommentPage, PluginError> {
        let page = page.max(1);
        if page > 1 {
            return Ok(CommentPage {
                comments: Vec::new(),
                page,
                has_next: false,
            });
        }
        let trimmed = target_id.trim();
        let url = if host_matches(trimmed, ALLOWED_HOSTS) {
            trimmed.to_string()
        } else if !trimmed.is_empty() && trimmed.bytes().all(|b| b.is_ascii_digit()) {
            format!("{BASE_URL}/video/{trimmed}/")
        } else {
            return Ok(CommentPage {
                comments: Vec::new(),
                page,
                has_next: false,
            });
        };
        let html = fetch_page(&url)?;
        let kit = WitHostKit;
        let blocks = kit.html_select_html(&html, ".comment-item, .comment_item, .comments_list .item");
        let mut comments = Vec::new();
        for (idx, block) in blocks.into_iter().take(100).enumerate() {
            let body = kit
                .html_select_first_text(&block, ".comment_text, .comment-body, p")
                .unwrap_or_default();
            if body.is_empty() {
                continue;
            }
            let author = kit
                .html_select_first_text(&block, ".username, .author, a")
                .unwrap_or_else(|| "User".to_string());
            let created_label = kit
                .html_select_first_text(&block, ".date, time")
                .unwrap_or_default();
            comments.push(CommentItem {
                id: format!("r34v-c-{idx}"),
                author,
                body,
                created_label,
                likes: 0,
                parent_id: None,
            });
        }
        Ok(CommentPage {
            comments,
            page,
            has_next: false,
        })
    }
}

impl AuthGuest for R34vPlugin {
    fn get_auth_mode() -> AuthMode {
        AuthMode::WebviewCookie
    }

    fn default_cookies(_host: String) -> Vec<KvPair> {
        Vec::new()
    }

    fn validate_session() -> Result<AuthSessionInfo, PluginError> {
        let logged_in = session_get("r34v_session_ok").as_deref() == Some("1");
        let label = if logged_in {
            session_get("r34v_username")
        } else {
            None
        };
        Ok(AuthSessionInfo {
            logged_in,
            account_label: label,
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

impl MediaGuest for R34vPlugin {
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

raven_shared_kit::export_raven_plugin!(R34vPlugin with_types_in raven_shared_kit);
