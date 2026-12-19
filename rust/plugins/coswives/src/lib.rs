use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::{
    host_matches, http_get_text, parse_error, referer_header, unsupported_error,
    url_encode_component, url_path, AuthMode, AuthSessionInfo, CapabilityFlags, CommentPage,
    DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo, GalleryPageRef, HomeFeed,
    HomeSection, KvPair, MediaCard, MediaKind, NovelChapterContent, NovelDetail, PacingPolicy,
    PluginError, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice, UnwrappedMedia,
    VideoDetail,
};

const SITE_ID: &str = "coswives";
const BASE_URL: &str = "https://coswives.com";
const ALLOWED_HOSTS: &[&str] = &["coswives.com", "www.coswives.com"];
const POST_PATH_RE: &str = r"^/post/([^/]+)/?$";
const CDN_IMG_RE: &str =
    r#"https://(?:media\.coswives\.com|coswives-cdn\.b-cdn\.net)/collections/[^"\\]+"#;

struct CoswivesPlugin;

fn parse_post_link(raw_url: &str) -> Option<(String, String)> {
    if !host_matches(raw_url, ALLOWED_HOSTS) {
        return None;
    }
    let id = host_kit::regex_find(POST_PATH_RE, url_path(raw_url), 1)?;
    if id.is_empty() {
        return None;
    }
    Some((id.clone(), format!("{BASE_URL}/post/{id}")))
}

fn parse_cards(html: &str) -> Vec<MediaCard> {
    let mut seen = Vec::new();
    let mut items = Vec::new();
    for card_html in host_kit::html_select_html(html, "article.post-card") {
        let Some(href) = host_kit::html_select_first_attr(
            &card_html,
            "a.card-title[href], a[href^=\"/post/\"]",
            "href",
        ) else {
            continue;
        };
        let Some(abs_url) = host_kit::resolve_url(BASE_URL, &href) else {
            continue;
        };
        let Some((id, canonical)) = parse_post_link(&abs_url) else {
            continue;
        };
        if seen.iter().any(|s: &String| s == &id) {
            continue;
        }
        let title = host_kit::html_select_first_text(&card_html, "a.card-title")
            .or_else(|| host_kit::html_select_first_attr(&card_html, "img", "alt"))
            .map(|t| host_kit::clean_text(&host_kit::decode_html_entities(&t)))
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        let cover_url = host_kit::html_select_first_attr(&card_html, "a.card-thumb-link img, img", "src")
            .or_else(|| host_kit::html_select_first_attr(&card_html, "img", "data-src"))
            .and_then(|s| host_kit::resolve_url(BASE_URL, &s))
            .unwrap_or_default();
        let tags = host_kit::html_select_text(&card_html, "span.card-tag")
            .into_iter()
            .map(|t| host_kit::clean_text(&t))
            .filter(|t| !t.is_empty())
            .collect();
        seen.push(id.clone());
        items.push(MediaCard {
            site_id: SITE_ID.to_string(),
            id,
            title,
            url: canonical,
            cover_url,
            kind: MediaKind::Photo,
            subtitle: None,
            duration_seconds: None,
            page_count: None,
            tags,
            extra: Vec::new(),
        });
    }
    items
}

fn append_page(base: &str, page: u32) -> String {
    if page <= 1 {
        base.to_string()
    } else if base.contains('?') {
        format!("{base}&page={page}")
    } else {
        format!("{base}?page={page}")
    }
}

fn load_feed_url(url: &str, page: u32) -> Result<FeedPage, PluginError> {
    let html = http_get_text(url, referer_header(BASE_URL), "page")?;
    let items = parse_cards(&html);
    let has_next = html.contains(&format!("page={}", page.max(1) + 1));
    Ok(FeedPage {
        items,
        page: page.max(1),
        has_next,
        next_cursor: None,
    })
}

fn extract_images(html: &str) -> Vec<String> {
    let mut urls = Vec::new();
    for m in host_kit::regex_find_all(CDN_IMG_RE, html, 0) {
        let clean = host_kit::js_unescape_string(&m);
        if !urls.iter().any(|u: &String| u == &clean) {
            urls.push(clean);
        }
    }
    if urls.is_empty() {
        for raw in host_kit::html_select_attr(html, "article img, img", "src") {
            if raw.contains("/collections/") && !urls.iter().any(|u: &String| u == &raw) {
                urls.push(raw);
            }
        }
    }
    urls
}

impl CoreGuest for CoswivesPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "CosWives".to_string(),
            primary_kind: MediaKind::Photo,
            supported_kinds: vec![MediaKind::Photo],
            version: "1.0.0".to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: ALLOWED_HOSTS.iter().map(|s| s.to_string()).collect(),
            media_hosts: vec![
                "media.coswives.com".to_string(),
                "coswives-cdn.b-cdn.net".to_string(),
            ],
            account_bucket: SITE_ID.to_string(),
            capabilities: CapabilityFlags {
                feed: true,
                video: false,
                gallery: true,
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
        format!("{SITE_ID}:{}", host_kit::clean_text(&input))
    }

    fn resolve_link(raw_url: String) -> Result<Option<ResolvedLink>, PluginError> {
        let Some((id, canonical)) = parse_post_link(&raw_url) else {
            return Ok(None);
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Photo,
            target_id: id,
            canonical_url: canonical,
        }))
    }
}

impl SourcesGuest for CoswivesPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let latest = load_feed_url(&format!("{BASE_URL}/"), 1)?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "latest".to_string(),
                title: "最新写真".to_string(),
                items: latest.items,
            }],
            has_more: latest.has_next,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let page = req.page.max(1);
        let base = if req.section_id == "popular" || req.sort.eq_ignore_ascii_case("popular") {
            format!("{BASE_URL}/popular")
        } else {
            format!("{BASE_URL}/")
        };
        load_feed_url(&append_page(&base, page), page)
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let query = req.query.as_deref().unwrap_or("").trim();
        if query.is_empty() {
            return Self::load_feed(req);
        }
        let page = req.page.max(1);
        let url = append_page(
            &format!("{BASE_URL}/?q={}", url_encode_component(query)),
            page,
        );
        load_feed_url(&url, page)
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let (id, canonical) = parse_post_link(&url)
            .ok_or_else(|| parse_error(format!("无效 CosWives 地址：{url}")))?;
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let title = host_kit::html_select_first_text(&html, "h1")
            .or_else(|| {
                host_kit::html_select_first_attr(&html, "meta[property=\"og:title\"]", "content")
            })
            .map(|t| host_kit::clean_text(&host_kit::decode_html_entities(&t)))
            .filter(|t| !t.is_empty())
            .unwrap_or_else(|| "CosWives".to_string());
        let imgs = extract_images(&html);
        let cover_url =
            host_kit::html_select_first_attr(&html, "meta[property=\"og:image\"]", "content")
                .filter(|s| !s.is_empty())
                .or_else(|| imgs.first().cloned())
                .unwrap_or_default();
        let authors = host_kit::html_select_text(&html, "a.post-hero-tag[href^=\"/cosplayer/\"]")
            .into_iter()
            .map(|s| host_kit::clean_text(&s))
            .filter(|s| !s.is_empty())
            .collect();
        let tags = host_kit::html_select_text(&html, "a.post-hero-tag[href*=\"?tag=\"]")
            .into_iter()
            .map(|s| host_kit::clean_text(&s))
            .filter(|s| !s.is_empty())
            .collect();
        let pages: Vec<GalleryPageRef> = imgs
            .into_iter()
            .enumerate()
            .map(|(i, img)| GalleryPageRef {
                index: i as u32,
                page_url: img.clone(),
                thumbnail_url: Some(img),
            })
            .collect();
        let total = pages.len() as u32;
        Ok(GalleryDetail {
            item: MediaCard {
                site_id: SITE_ID.to_string(),
                id,
                title,
                url: canonical,
                cover_url,
                kind: MediaKind::Photo,
                subtitle: None,
                duration_seconds: None,
                page_count: Some(total),
                tags,
                extra: Vec::new(),
            },
            description: String::new(),
            authors,
            pages,
            total_pages: total,
            related: Vec::new(),
        })
    }

    fn load_gallery_page(
        page_url: String,
        _prefer_original: bool,
        _force_reload: bool,
    ) -> Result<GalleryPageInfo, PluginError> {
        Ok(GalleryPageInfo {
            index: 0,
            page_url: page_url.clone(),
            image_url: page_url.clone(),
            original_url: Some(page_url),
            headers: referer_header(BASE_URL),
        })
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

impl AuthGuest for CoswivesPlugin {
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
    fn login_with_credentials(_u: String, _p: String) -> Result<AuthSessionInfo, PluginError> {
        Err(unsupported_error("login-with-credentials"))
    }
}

impl MediaGuest for CoswivesPlugin {
    fn probe_media_bytes() -> u32 {
        0
    }
    fn should_buffer_media(_prefix: Vec<u8>, _content_length: Option<u64>) -> bool {
        false
    }
    fn unwrap_media(_payload: Vec<u8>) -> Result<UnwrappedMedia, PluginError> {
        Err(unsupported_error("unwrap-media"))
    }
    fn plan_unscramble(_c: i64, _f: String, _w: u32, _h: u32) -> Vec<StripSlice> {
        Vec::new()
    }
    fn reload_url_on_error(_page_url: String, _status_code: u16) -> Option<String> {
        None
    }
}

raven_shared_kit::export_raven_plugin!(CoswivesPlugin with_types_in raven_shared_kit);
