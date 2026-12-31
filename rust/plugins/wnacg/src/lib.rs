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
    PluginError, PluginErrorCode, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice,
    UnwrappedMedia, VideoDetail,
};

const SITE_ID: &str = "wnacg";
const BASE_URL: &str = "https://www.wnacg.com";
const ALLOWED_HOSTS: &[&str] = &["www.wnacg.com", "wnacg.com"];
const MEDIA_HOSTS: &[&str] = &[
    "t2.wnimg1.ru",
    "t3.wnimg1.ru",
    "t4.qy0.ru",
    "img2.wnimg1.ru",
    "img5.wnimg1.ru",
    "img5.qy0.ru",
];
const FAVORITE_REMINDER_PATH: &str = "/themes/weitu/images/bg/shoucang.jpg";

struct WnacgPlugin;

fn extract_aid(url: &str) -> Option<String> {
    if !host_matches(url, ALLOWED_HOSTS) {
        return None;
    }
    let path = url_path(url);
    host_kit::regex_find(
        r"^/photos-(?:index|gallery|slide|list|item)(?:-page-\d+)?-aid-([1-9]\d*)(?:-page-\d+)?\.html$",
        path,
        1,
    )
}

fn resolve_media(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    if let Some(rest) = trimmed.strip_prefix("//") {
        format!("https://{rest}")
    } else if let Some(rest) = trimmed.strip_prefix("http://") {
        format!("https://{rest}")
    } else if trimmed.starts_with("https://") {
        trimmed.to_string()
    } else {
        host_kit::resolve_url(BASE_URL, trimmed).unwrap_or_default()
    }
}

fn parse_cards(html: &str) -> Vec<MediaCard> {
    let mut items = Vec::new();
    for card in host_kit::html_select_html(html, ".gallary_item") {
        let Some(href) = host_kit::html_select_first_attr(&card, ".title > a[href]", "href") else {
            continue;
        };
        let abs = host_kit::resolve_url(BASE_URL, &href).unwrap_or(href);
        let Some(aid) = extract_aid(&abs) else {
            continue;
        };
        if items.iter().any(|c: &MediaCard| c.id == aid) {
            continue;
        }
        let title = host_kit::html_select_first_text(&card, ".title > a")
            .filter(|s| !s.is_empty())
            .or_else(|| host_kit::html_select_first_attr(&card, ".title > a", "title"))
            .map(|t| host_kit::clean_text(&t))
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        let raw_cover = host_kit::html_select_first_attr(&card, "img", "src").unwrap_or_default();
        let cover_url = resolve_media(&raw_cover);
        let info = host_kit::html_select_first_text(&card, ".info_col").unwrap_or_default();
        let page_count = host_kit::regex_find(r"(\d[\d,]*)\s*[張张][圖图]片", &info, 1)
            .and_then(|s| s.replace(',', "").parse::<u32>().ok());
        let date = host_kit::regex_find(r"(\d{4}-\d{2}-\d{2})", &info, 1);

        items.push(MediaCard {
            site_id: SITE_ID.to_string(),
            id: aid.clone(),
            title,
            url: format!("{BASE_URL}/photos-index-aid-{aid}.html"),
            cover_url,
            kind: MediaKind::Comic,
            subtitle: date,
            duration_seconds: None,
            page_count,
            tags: Vec::new(),
            extra: Vec::new(),
        });
    }
    items
}

fn extract_image_urls(body: &str) -> Vec<String> {
    let mut urls = Vec::new();
    // 1. Slide format: mReader.initData({ ... "page_url": ["..."] ... })
    if let Some(init_obj) = host_kit::js_extract_brace_object(body, "mReader.initData(") {
        for raw in host_kit::json_get_array(&init_obj, "page_url") {
            let s = raw.trim().trim_matches('"').replace("\\/", "/");
            if s != FAVORITE_REMINDER_PATH && !s.is_empty() {
                let resolved = resolve_media(&s);
                if !resolved.is_empty() && !urls.contains(&resolved) {
                    urls.push(resolved);
                }
            }
        }
        if !urls.is_empty() {
            return urls;
        }
    }
    // 2. Legacy gallery format: var imglist = [{ url: fast_img_host + "//..." }, ...]
    let unpacked = body.replace("\\\"", "\"").replace("\\/", "/");
    for m in host_kit::regex_find_all(
        r#"(?:url|'url'|"url")\s*:\s*(?:fast_img_host\s*\+\s*)?['"]([^'"]+)['"]"#,
        &unpacked,
        1,
    ) {
        let s = m.trim();
        if s == FAVORITE_REMINDER_PATH || s.is_empty() {
            continue;
        }
        let resolved = resolve_media(s);
        if !resolved.is_empty() && !urls.contains(&resolved) {
            urls.push(resolved);
        }
    }
    urls
}

fn build_feed_url(req: &FeedRequest) -> String {
    let page = req.page.max(1);
    if let Some(q) = req.query.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        return format!(
            "{BASE_URL}/search/index.php?s=create_time_DESC&q={}&p={page}",
            url_encode_component(q)
        );
    }
    let section = req.section_id.trim();
    let section = if section == "16" { "2" } else { section };
    if matches!(section, "19" | "20") {
        return format!(
            "{BASE_URL}/albums-index-page-{page}-tag-{}.html",
            url_encode_component("韓漫")
        );
    }
    if !section.is_empty() && section.bytes().all(|b| b.is_ascii_digit()) {
        return format!("{BASE_URL}/albums-index-page-{page}-cate-{section}.html");
    }
    format!("{BASE_URL}/albums-index-page-{page}.html")
}

impl CoreGuest for WnacgPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "WNACG".to_string(),
            primary_kind: MediaKind::Comic,
            supported_kinds: vec![MediaKind::Comic],
            version: "1.0.0".to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: ALLOWED_HOSTS.iter().map(|s| (*s).to_string()).collect(),
            media_hosts: MEDIA_HOSTS.iter().map(|s| (*s).to_string()).collect(),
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
                burst: 3,
                rate_limit_cooldown_ms: 5_000,
                pace_media_requests: false,
                pace_image_hosts: false,
            },
        }
    }

    fn ping(input: String) -> String {
        format!("{SITE_ID}|{}", input.trim())
    }

    fn resolve_link(raw_url: String) -> Result<Option<ResolvedLink>, PluginError> {
        let Some(aid) = extract_aid(&raw_url) else {
            return Ok(None);
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Comic,
            target_id: aid.clone(),
            canonical_url: format!("{BASE_URL}/photos-index-aid-{aid}.html"),
        }))
    }
}

impl SourcesGuest for WnacgPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let page = Self::load_feed(FeedRequest {
            section_id: "latest".to_string(),
            query: None,
            sort: "newest".to_string(),
            page: 1,
            language: "all".to_string(),
            media_kind: Some(MediaKind::Comic),
            filters: Vec::new(),
        })?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "latest".to_string(),
                title: "最新画廊".to_string(),
                items: page.items,
            }],
            has_more: page.has_next,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let url = build_feed_url(&req);
        let html = http_get_text(&url, referer_header(BASE_URL), "page")?;
        let items = parse_cards(&html);
        if items.is_empty()
            && !html.contains("沒有找到")
            && !html.contains("没有找到")
        {
            return Err(parse_error("WNACG did not return recognizable gallery cards"));
        }
        let has_next =
            host_kit::html_select_first_attr(&html, "span.thispage + a[href]", "href").is_some();
        let cur = req.page.max(1);
        Ok(FeedPage {
            items,
            page: cur,
            has_next,
            next_cursor: has_next.then(|| (cur + 1).to_string()),
        })
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        Self::load_feed(req)
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let aid = extract_aid(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid WNACG gallery URL: {url}"),
            retry_after_secs: None,
        })?;
        let canonical = format!("{BASE_URL}/photos-index-aid-{aid}.html");
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let title = host_kit::html_select_first_text(&html, "h2")
            .filter(|s| !s.trim().is_empty())
            .ok_or_else(|| parse_error("WNACG missing gallery title"))?;
        let has_slide = !host_kit::html_select_attr(&html, "a[href*='photos-slide-aid-']", "href").is_empty();
        let reader_url = if has_slide {
            format!("{BASE_URL}/photos-slide-aid-{aid}.html")
        } else {
            format!("{BASE_URL}/photos-gallery-aid-{aid}.html")
        };
        let reader_html = http_get_text(&reader_url, referer_header(&canonical), "page")?;
        let mut img_urls = extract_image_urls(&reader_html);
        if has_slide && (img_urls.is_empty() || reader_html.contains("\"p_enc\"")) {
            let fallback_url = format!("{BASE_URL}/photos-gallery-aid-{aid}.html");
            if let Ok(fallback_html) = http_get_text(&fallback_url, referer_header(&canonical), "page") {
                let fallback_urls = extract_image_urls(&fallback_html);
                if fallback_urls.len() > img_urls.len() {
                    img_urls = fallback_urls;
                }
            }
        }
        if img_urls.is_empty() {
            return Err(parse_error("WNACG reader returned no image URLs"));
        }
        let tags: Vec<String> = host_kit::html_select_text(&html, ".addtags a.tagshow")
            .into_iter()
            .map(|t| host_kit::clean_text(&t))
            .filter(|t| !t.is_empty())
            .collect();
        let uploader = host_kit::html_select_first_text(&html, ".uwuinfo p")
            .filter(|s| !s.trim().is_empty());
        let cover_url = host_kit::html_select_first_attr(&html, ".uwthumb img", "src")
            .map(|s| resolve_media(&s))
            .filter(|s| !s.is_empty())
            .or_else(|| img_urls.first().cloned())
            .unwrap_or_default();
        let pages: Vec<GalleryPageRef> = img_urls
            .iter()
            .enumerate()
            .map(|(i, img)| GalleryPageRef {
                index: (i + 1) as u32,
                page_url: format!("{canonical}#{}", i + 1),
                thumbnail_url: Some(img.clone()),
            })
            .collect();
        let total_pages = pages.len() as u32;
        Ok(GalleryDetail {
            item: MediaCard {
                site_id: SITE_ID.to_string(),
                id: aid,
                title,
                url: canonical,
                cover_url,
                kind: MediaKind::Comic,
                subtitle: None,
                duration_seconds: None,
                page_count: Some(total_pages),
                tags,
                extra: Vec::new(),
            },
            description: String::new(),
            authors: uploader.into_iter().collect(),
            pages,
            total_pages,
            related: parse_cards(&html),
        })
    }

    fn load_gallery_page(
        page_url: String,
        _prefer_original: bool,
        _force_reload: bool,
    ) -> Result<GalleryPageInfo, PluginError> {
        let aid = extract_aid(&page_url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid WNACG page URL: {page_url}"),
            retry_after_secs: None,
        })?;
        let page_num = page_url
            .split_once('#')
            .and_then(|(_, f)| f.trim().parse::<u32>().ok())
            .filter(|&n| n > 0)
            .unwrap_or(1);
        let is_slide = page_url.contains("photos-slide-aid-");
        let reader_url = if is_slide {
            format!("{BASE_URL}/photos-slide-aid-{aid}.html")
        } else {
            format!("{BASE_URL}/photos-gallery-aid-{aid}.html")
        };
        let reader_html = http_get_text(&reader_url, referer_header(BASE_URL), "page")?;
        let mut imgs = extract_image_urls(&reader_html);
        if is_slide && (imgs.is_empty() || reader_html.contains("\"p_enc\"")) {
            let fallback_url = format!("{BASE_URL}/photos-gallery-aid-{aid}.html");
            if let Ok(fallback_html) = http_get_text(&fallback_url, referer_header(BASE_URL), "page") {
                let fallback_imgs = extract_image_urls(&fallback_html);
                if fallback_imgs.len() > imgs.len() {
                    imgs = fallback_imgs;
                }
            }
        }
        let image_url = imgs
            .get(page_num.saturating_sub(1) as usize)
            .cloned()
            .ok_or_else(|| parse_error(format!("WNACG page {page_num} out of range")))?;
        Ok(GalleryPageInfo {
            index: page_num,
            page_url,
            image_url: image_url.clone(),
            original_url: Some(image_url),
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

impl AuthGuest for WnacgPlugin {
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

impl MediaGuest for WnacgPlugin {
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

raven_shared_kit::export_raven_plugin!(WnacgPlugin with_types_in raven_shared_kit);
