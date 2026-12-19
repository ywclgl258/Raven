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
    PluginError, PluginErrorCode, ResolvedLink, SeriesChapterRef, SeriesDetail, SiteDescriptor,
    StripSlice, UnwrappedMedia, VideoDetail,
};

const SITE_ID: &str = "guazimanhua";
const BASE_URL: &str = "https://www.guazimanhua.com";
const ALLOWED_HOSTS: &[&str] = &["www.guazimanhua.com", "guazimanhua.com"];
const MEDIA_HOSTS: &[&str] = &["img.guazicdn.com"];

struct GuazimanhuaPlugin;

fn query_id(url: &str) -> Option<String> {
    host_kit::regex_find(r"[?&]id=(\d+)", url, 1)
}

fn is_comic_url(url: &str) -> bool {
    host_matches(url, ALLOWED_HOSTS) && url_path(url) == "/comic.php"
}

fn is_chapter_url(url: &str) -> bool {
    host_matches(url, ALLOWED_HOSTS) && url_path(url) == "/chapter.php"
}

fn parse_cards(html: &str) -> Vec<MediaCard> {
    let mut items = Vec::new();
    for anchor in host_kit::html_select_html(html, "a[href*='comic.php?id=']") {
        let Some(href) = host_kit::html_select_first_attr(&anchor, "a", "href") else {
            continue;
        };
        let abs = host_kit::resolve_url(BASE_URL, &href).unwrap_or(href);
        let Some(id) = query_id(&abs) else {
            continue;
        };
        if items.iter().any(|c: &MediaCard| c.id == id) {
            continue;
        }
        let title = host_kit::html_select_first_text(&anchor, ".title, .comic-title, h2, h3, h4, a")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| host_kit::html_select_first_attr(&anchor, "a", "title"))
            .or_else(|| host_kit::html_select_first_attr(&anchor, "img", "alt"))
            .map(|s| host_kit::clean_text(&s))
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        let raw_cover = host_kit::html_select_first_attr(&anchor, "img", "data-src")
            .or_else(|| host_kit::html_select_first_attr(&anchor, "img", "data-original"))
            .or_else(|| host_kit::html_select_first_attr(&anchor, "img", "src"))
            .unwrap_or_default();
        let cover_url = if let Some(rest) = raw_cover.strip_prefix("//") {
            format!("https:{rest}")
        } else {
            raw_cover
        };
        items.push(MediaCard {
            site_id: SITE_ID.to_string(),
            id: id.clone(),
            title,
            url: format!("{BASE_URL}/comic.php?id={id}"),
            cover_url,
            kind: MediaKind::SerialComic,
            subtitle: None,
            duration_seconds: None,
            page_count: None,
            tags: Vec::new(),
            extra: Vec::new(),
        });
    }
    items
}

fn extract_chapter_images(html: &str) -> Vec<String> {
    let mut urls = Vec::new();
    for raw in host_kit::html_select_attr(
        html,
        ".comic-page-stream img.reading-image, .reader-images img, .chapter-images img",
        "data-src",
    )
    .into_iter()
    .chain(host_kit::html_select_attr(
        html,
        ".comic-page-stream img.reading-image, .reader-images img, .chapter-images img",
        "data-original",
    ))
    .chain(host_kit::html_select_attr(
        html,
        ".comic-page-stream img.reading-image, .reader-images img, .chapter-images img",
        "src",
    )) {
        let trimmed = raw.trim();
        let normalized = if let Some(rest) = trimmed.strip_prefix("//") {
            format!("https:{rest}")
        } else {
            trimmed.to_string()
        };
        if normalized.starts_with("https://")
            && host_matches(&normalized, MEDIA_HOSTS)
            && !urls.contains(&normalized)
        {
            urls.push(normalized);
        }
    }
    if urls.is_empty() {
        for m in host_kit::regex_find_all(
            r#"https://img\.guazicdn\.com/th/comics/chapters/[^\s"'<>\\]+"#,
            html,
            0,
        ) {
            let cleaned = m.replace("&amp;", "&");
            if !urls.contains(&cleaned) {
                urls.push(cleaned);
            }
        }
    }
    urls
}

impl CoreGuest for GuazimanhuaPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "瓜子漫画".to_string(),
            primary_kind: MediaKind::SerialComic,
            supported_kinds: vec![MediaKind::SerialComic],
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
                series: true,
                comments: false,
                auth: false,
                media_unwrap: false,
                image_unscramble: false,
                link_resolve: true,
                account_write: false,
            },
            pacing: PacingPolicy {
                min_interval_ms: 400,
                image_interval_ms: 120,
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
        if is_chapter_url(&raw_url) {
            if let Some(id) = query_id(&raw_url) {
                return Ok(Some(ResolvedLink {
                    site_id: SITE_ID.to_string(),
                    kind: MediaKind::SerialComic,
                    target_id: format!("chapter:{id}"),
                    canonical_url: format!("{BASE_URL}/chapter.php?id={id}"),
                }));
            }
        }
        if is_comic_url(&raw_url) {
            if let Some(id) = query_id(&raw_url) {
                return Ok(Some(ResolvedLink {
                    site_id: SITE_ID.to_string(),
                    kind: MediaKind::SerialComic,
                    target_id: id.clone(),
                    canonical_url: format!("{BASE_URL}/comic.php?id={id}"),
                }));
            }
        }
        Ok(None)
    }
}

impl SourcesGuest for GuazimanhuaPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let page = Self::load_feed(FeedRequest {
            section_id: "latest".to_string(),
            query: None,
            sort: "newest".to_string(),
            page: 1,
            language: "all".to_string(),
            media_kind: Some(MediaKind::SerialComic),
            filters: Vec::new(),
        })?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "latest".to_string(),
                title: "最近更新".to_string(),
                items: page.items,
            }],
            has_more: page.has_next,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        if req.query.as_deref().is_some_and(|q| !q.trim().is_empty()) {
            return Self::search(req);
        }
        let page = req.page.max(1);
        let sort = if req.section_id == "popular" || req.sort.eq_ignore_ascii_case("popular") {
            "hits"
        } else {
            "update"
        };
        let url = format!("{BASE_URL}/category.php?sort={sort}&page={page}");
        let html = http_get_text(&url, referer_header(BASE_URL), "page")?;
        let items = parse_cards(&html);
        if items.is_empty() && !html.contains("暂无") && !html.contains("没有找到") {
            return Err(parse_error("Guazimanhua returned no recognizable comic cards"));
        }
        let has_next = html.contains(&format!("page={}", page + 1));
        Ok(FeedPage {
            items,
            page,
            has_next,
            next_cursor: has_next.then(|| (page + 1).to_string()),
        })
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let q = req.query.as_deref().unwrap_or("").trim();
        let page = req.page.max(1);
        let url = format!(
            "{BASE_URL}/category.php?keyword={}&sort=hits&page={page}",
            url_encode_component(q)
        );
        let html = http_get_text(&url, referer_header(BASE_URL), "page")?;
        let items = parse_cards(&html);
        let has_next = !items.is_empty() && html.contains(&format!("page={}", page + 1));
        Ok(FeedPage {
            items,
            page,
            has_next,
            next_cursor: has_next.then(|| (page + 1).to_string()),
        })
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let chapter_id = if is_chapter_url(&url) {
            query_id(&url)
        } else {
            None
        }
        .ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid Guazimanhua chapter URL: {url}"),
            retry_after_secs: None,
        })?;
        let chapter_url = format!("{BASE_URL}/chapter.php?id={chapter_id}");
        let html = http_get_text(&chapter_url, referer_header(BASE_URL), "page")?;
        let imgs = extract_chapter_images(&html);
        if imgs.is_empty() {
            return Err(parse_error("Guazimanhua chapter returned no images"));
        }
        let title = host_kit::html_select_first_text(&html, "title")
            .map(|t| t.split("漫画在线阅读").next().unwrap_or(&t).trim().to_string())
            .filter(|t| !t.is_empty())
            .unwrap_or_else(|| format!("章节 {chapter_id}"));
        let pages: Vec<GalleryPageRef> = imgs
            .iter()
            .enumerate()
            .map(|(i, img)| GalleryPageRef {
                index: (i + 1) as u32,
                page_url: format!("{chapter_url}#{}", i + 1),
                thumbnail_url: Some(img.clone()),
            })
            .collect();
        let total_pages = pages.len() as u32;
        Ok(GalleryDetail {
            item: MediaCard {
                site_id: SITE_ID.to_string(),
                id: chapter_id,
                title,
                url: chapter_url,
                cover_url: imgs.first().cloned().unwrap_or_default(),
                kind: MediaKind::SerialComic,
                subtitle: None,
                duration_seconds: None,
                page_count: Some(total_pages),
                tags: Vec::new(),
                extra: Vec::new(),
            },
            description: String::new(),
            authors: Vec::new(),
            pages,
            total_pages,
            related: Vec::new(),
        })
    }

    fn load_gallery_page(
        page_url: String,
        _prefer_original: bool,
        _force_reload: bool,
    ) -> Result<GalleryPageInfo, PluginError> {
        let chapter_id = if is_chapter_url(&page_url) {
            query_id(&page_url)
        } else {
            None
        }
        .ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid Guazimanhua page URL: {page_url}"),
            retry_after_secs: None,
        })?;
        let page_num = page_url
            .split_once('#')
            .and_then(|(_, f)| f.trim().parse::<u32>().ok())
            .filter(|&n| n > 0)
            .unwrap_or(1);
        let chapter_url = format!("{BASE_URL}/chapter.php?id={chapter_id}");
        let html = http_get_text(&chapter_url, referer_header(BASE_URL), "page")?;
        let imgs = extract_chapter_images(&html);
        let image_url = imgs
            .get(page_num.saturating_sub(1) as usize)
            .cloned()
            .ok_or_else(|| parse_error(format!("Guazimanhua page {page_num} out of range")))?;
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

    fn load_series(url: String) -> Result<SeriesDetail, PluginError> {
        let comic_id = if is_comic_url(&url) {
            query_id(&url)
        } else {
            None
        }
        .ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid Guazimanhua series URL: {url}"),
            retry_after_secs: None,
        })?;
        let canonical = format!("{BASE_URL}/comic.php?id={comic_id}");
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let title = host_kit::html_select_first_text(&html, "h1")
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(|| format!("漫画 {comic_id}"));
        let cover_url = host_kit::html_select_first_attr(&html, ".comic-cover img, img", "src")
            .unwrap_or_default();
        let description = host_kit::html_select_first_text(
            &html,
            ".comic-intro, .intro, .comic-desc, .summary, p.description",
        )
        .or_else(|| host_kit::html_select_first_attr(&html, "meta[name=description]", "content"))
        .unwrap_or_default();
        let authors: Vec<String> =
            host_kit::html_select_text(&html, ".comic-author a, .author a, a[href*='author']");
        let tags: Vec<String> =
            host_kit::html_select_text(&html, "a[href*='category.php?cid='], a[href*='category.php?tid=']");
        let is_completed = html.contains("已完结") || html.contains("已完結");

        let mut chapters = Vec::new();
        for anchor in host_kit::html_select_html(&html, "a[href*='chapter.php?id=']") {
            let Some(href) = host_kit::html_select_first_attr(&anchor, "a", "href") else {
                continue;
            };
            let Some(cid) = query_id(&href) else {
                continue;
            };
            if chapters.iter().any(|c: &SeriesChapterRef| c.id == cid) {
                continue;
            }
            let ctitle = host_kit::html_select_first_text(&anchor, "a")
                .filter(|s| !s.trim().is_empty())
                .or_else(|| host_kit::html_select_first_attr(&anchor, "a", "title"))
                .unwrap_or_else(|| format!("第 {} 话", chapters.len() + 1));
            chapters.push(SeriesChapterRef {
                id: cid.clone(),
                title: host_kit::clean_text(&ctitle),
                url: format!("{BASE_URL}/chapter.php?id={cid}"),
                order: chapters.len() as u32,
                updated_label: None,
            });
        }

        Ok(SeriesDetail {
            item: MediaCard {
                site_id: SITE_ID.to_string(),
                id: comic_id,
                title: host_kit::clean_text(&title),
                url: canonical,
                cover_url,
                kind: MediaKind::SerialComic,
                subtitle: None,
                duration_seconds: None,
                page_count: Some(chapters.len() as u32),
                tags,
                extra: Vec::new(),
            },
            description,
            authors,
            chapters,
            is_completed,
        })
    }

    fn load_comments(_target_id: String, _page: u32) -> Result<CommentPage, PluginError> {
        Err(unsupported_error("load-comments"))
    }
}

impl AuthGuest for GuazimanhuaPlugin {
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

impl MediaGuest for GuazimanhuaPlugin {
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

raven_shared_kit::export_raven_plugin!(GuazimanhuaPlugin with_types_in raven_shared_kit);
