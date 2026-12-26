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

const SITE_ID: &str = "baozimh";
const BASE_URL: &str = "https://tw.webmota.com";
const COVER_STATIC_BASE: &str = "https://static-tw.baozimh.com/cover";
const ALLOWED_HOSTS: &[&str] = &["tw.webmota.com", "www.baozimh.com", "cn.baozimh.com"];
const MEDIA_HOSTS: &[&str] = &[
    "baozimh.com",
    "baozicdn.com",
    "bzcdn.net",
    "webmota.com",
    "twbzmg.com",
];
const PAGE_SIZE: u32 = 36;

struct BaozimhPlugin;

fn normalize_cover(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    if let Some(nested) = host_kit::regex_find(r"/cover/(https?://[^?]+)", trimmed, 1) {
        return nested;
    }
    if trimmed.starts_with("http://") || trimmed.starts_with("https://") {
        trimmed.to_string()
    } else if trimmed.starts_with("//") {
        format!("https:{trimmed}")
    } else {
        format!("{COVER_STATIC_BASE}/{}", trimmed.trim_start_matches('/'))
    }
}

fn parse_comic_id(url: &str) -> Option<String> {
    if !host_matches(url, ALLOWED_HOSTS) {
        return None;
    }
    let path = url_path(url);
    host_kit::regex_find(r"^/comic/chapter/([^/]+)/", path, 1)
        .or_else(|| host_kit::regex_find(r"^/comic/([^/?#]+)", path, 1))
}

fn parse_chapter_identity(url: &str) -> Option<(String, String)> {
    if !host_matches(url, ALLOWED_HOSTS) {
        return None;
    }
    let path = url_path(url);
    let comic_id = host_kit::regex_find(r"^/comic/chapter/([^/]+)/([^/.]+)\.html$", path, 1)?;
    let slot = host_kit::regex_find(r"^/comic/chapter/([^/]+)/([^/.]+)\.html$", path, 2)?;
    Some((comic_id, slot))
}

fn parse_amp_comic(obj: &str) -> Option<MediaCard> {
    let comic_id = host_kit::json_get_string(obj, "comic_id").filter(|s| !s.trim().is_empty())?;
    let name = host_kit::json_get_string(obj, "name")
        .map(|s| host_kit::clean_text(&s))
        .filter(|s| !s.is_empty())?;
    let topic_img = host_kit::json_get_string(obj, "topic_img").unwrap_or_default();
    let author = host_kit::json_get_string(obj, "author").filter(|s| !s.trim().is_empty());
    let tags: Vec<String> = host_kit::json_get_array(obj, "type_names")
        .into_iter()
        .map(|t| host_kit::clean_text(t.trim().trim_matches('"')))
        .filter(|t| !t.is_empty())
        .collect();
    Some(MediaCard {
        site_id: SITE_ID.to_string(),
        id: comic_id.clone(),
        title: name,
        url: format!("{BASE_URL}/comic/{comic_id}"),
        cover_url: normalize_cover(&topic_img),
        kind: MediaKind::SerialComic,
        subtitle: author,
        duration_seconds: None,
        page_count: None,
        tags,
        extra: Vec::new(),
    })
}

fn parse_html_cards(html: &str) -> Vec<MediaCard> {
    let mut items = Vec::new();
    for card in host_kit::html_select_html(html, "div.comics-card") {
        let Some(title) = host_kit::html_select_first_text(&card, ".comics-card__title")
            .filter(|s| !s.trim().is_empty() && !s.contains("{{"))
        else {
            continue;
        };
        let Some(href) = host_kit::html_select_first_attr(
            &card,
            "a.comics-card__poster, .comics-card__poster",
            "href",
        ) else {
            continue;
        };
        let abs = host_kit::resolve_url(BASE_URL, &href).unwrap_or(href);
        let Some(comic_id) = parse_comic_id(&abs) else {
            continue;
        };
        if items.iter().any(|c: &MediaCard| c.id == comic_id) {
            continue;
        }
        let raw_cover = host_kit::html_select_first_attr(&card, "amp-img, img", "data-src")
            .or_else(|| host_kit::html_select_first_attr(&card, "amp-img, img", "src"))
            .unwrap_or_default();
        items.push(MediaCard {
            site_id: SITE_ID.to_string(),
            id: comic_id.clone(),
            title: host_kit::clean_text(&title),
            url: format!("{BASE_URL}/comic/{comic_id}"),
            cover_url: normalize_cover(&raw_cover),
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
        "div.chapter-img img.comic-contain__item, .comic-contain img, amp-img.comic-contain__item",
        "data-src",
    )
    .into_iter()
    .chain(host_kit::html_select_attr(
        html,
        "div.chapter-img img.comic-contain__item, .comic-contain img, amp-img.comic-contain__item",
        "src",
    )) {
        let u = raw.trim();
        if u.starts_with("http") && !u.ends_with("/cover/404.jpg") && !urls.iter().any(|x| x == u) {
            urls.push(u.to_string());
        }
    }
    urls
}

impl CoreGuest for BaozimhPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "包子漫畫".to_string(),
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
                min_interval_ms: 500,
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
        if let Some((comic_id, slot)) = parse_chapter_identity(&raw_url) {
            return Ok(Some(ResolvedLink {
                site_id: SITE_ID.to_string(),
                kind: MediaKind::SerialComic,
                target_id: format!("{comic_id}:{slot}"),
                canonical_url: format!("{BASE_URL}/comic/chapter/{comic_id}/{slot}.html"),
            }));
        }
        let Some(comic_id) = parse_comic_id(&raw_url) else {
            return Ok(None);
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::SerialComic,
            target_id: comic_id.clone(),
            canonical_url: format!("{BASE_URL}/comic/{comic_id}"),
        }))
    }
}

impl SourcesGuest for BaozimhPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let page = Self::load_feed(FeedRequest {
            section_id: "popular".to_string(),
            query: None,
            sort: "popular".to_string(),
            page: 1,
            language: "all".to_string(),
            media_kind: Some(MediaKind::SerialComic),
            filters: Vec::new(),
        })?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "popular".to_string(),
                title: "热门漫画".to_string(),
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
        let url = format!(
            "{BASE_URL}/api/bzmhq/amp_comic_list?type=all&region=all&state=all&filter=*&page={page}&limit={PAGE_SIZE}&language=tw&__amp_source_origin={BASE_URL}"
        );
        let raw = http_get_text(&url, referer_header(BASE_URL), "api")?;
        let items: Vec<MediaCard> = host_kit::json_get_array(&raw, "items")
            .iter()
            .filter_map(|el| parse_amp_comic(el))
            .collect();
        let next_field = host_kit::json_get_string(&raw, "next").unwrap_or_default();
        let has_next = !items.is_empty() && (!next_field.is_empty() || items.len() >= PAGE_SIZE as usize);
        Ok(FeedPage {
            items,
            page,
            has_next,
            next_cursor: has_next.then(|| (page + 1).to_string()),
        })
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let q = req.query.as_deref().unwrap_or("").trim();
        let html = http_get_text(
            &format!("{BASE_URL}/search?q={}", url_encode_component(q)),
            referer_header(BASE_URL),
            "page",
        )?;
        Ok(FeedPage {
            items: parse_html_cards(&html),
            page: req.page.max(1),
            has_next: false,
            next_cursor: None,
        })
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let (comic_id, slot) = parse_chapter_identity(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid Baozimh chapter URL: {url}"),
            retry_after_secs: None,
        })?;
        let chapter_url = format!("{BASE_URL}/comic/chapter/{comic_id}/{slot}.html");
        let html = http_get_text(&chapter_url, referer_header(BASE_URL), "page")?;
        let imgs = extract_chapter_images(&html);
        if imgs.is_empty() {
            return Err(parse_error("Baozimh chapter returned no images"));
        }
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
                id: format!("{comic_id}:{slot}"),
                title: format!("{comic_id} · {slot}"),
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
        let (comic_id, slot) = parse_chapter_identity(&page_url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid Baozimh page URL: {page_url}"),
            retry_after_secs: None,
        })?;
        let page_num = page_url
            .split_once('#')
            .and_then(|(_, f)| f.trim().parse::<u32>().ok())
            .filter(|&n| n > 0)
            .unwrap_or(1);
        let chapter_url = format!("{BASE_URL}/comic/chapter/{comic_id}/{slot}.html");
        let html = http_get_text(&chapter_url, referer_header(BASE_URL), "page")?;
        let imgs = extract_chapter_images(&html);
        let image_url = imgs
            .get(page_num.saturating_sub(1) as usize)
            .cloned()
            .ok_or_else(|| parse_error(format!("Baozimh page {page_num} out of range")))?;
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
        let comic_id = parse_comic_id(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid Baozimh series URL: {url}"),
            retry_after_secs: None,
        })?;
        let canonical = format!("{BASE_URL}/comic/{comic_id}");
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let title = host_kit::html_select_first_text(&html, "h1.comics-detail__title")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| host_kit::html_select_first_attr(&html, "meta[property=og:title]", "content"))
            .unwrap_or_else(|| comic_id.clone());
        let cover_url = host_kit::html_select_first_attr(
            &html,
            "div.pure-g div > amp-img[src], .comics-detail__info amp-img[src], .comics-detail__info img[src]",
            "src",
        )
        .or_else(|| host_kit::html_select_first_attr(&html, "meta[property=og:image]", "content"))
        .map(|s| normalize_cover(&s))
        .unwrap_or_default();
        let authors: Vec<String> = host_kit::html_select_first_text(&html, "h2.comics-detail__author")
            .map(|s| {
                s.split([',', '、', '/'])
                    .map(|p| host_kit::clean_text(p))
                    .filter(|p| !p.is_empty())
                    .collect()
            })
            .unwrap_or_default();
        let raw_tags = host_kit::html_select_text(&html, "div.tag-list > span.tag");
        let is_completed = raw_tags.iter().any(|t| t.contains("完结") || t.contains("完結"));
        let description = host_kit::html_select_first_text(&html, "p.comics-detail__desc")
            .unwrap_or_default();

        let mut ch_blocks = host_kit::html_select_html(
            &html,
            "#chapter-items .comics-chapters, #chapters_other_list .comics-chapters",
        );
        if ch_blocks.is_empty() {
            ch_blocks = host_kit::html_select_html(&html, ".comics-chapters");
        }
        let mut chapters = Vec::new();
        for block in ch_blocks {
            let Some(href) = host_kit::html_select_first_attr(&block, "a[href]", "href") else {
                continue;
            };
            let abs = host_kit::resolve_url(BASE_URL, &href).unwrap_or(href);
            let Some((cid, slot)) = parse_chapter_identity(&abs) else {
                continue;
            };
            if chapters.iter().any(|c: &SeriesChapterRef| c.id == slot) {
                continue;
            }
            let cname = host_kit::html_select_first_text(&block, "a")
                .filter(|s| !s.trim().is_empty())
                .unwrap_or_else(|| slot.clone());
            chapters.push(SeriesChapterRef {
                id: slot.clone(),
                title: host_kit::clean_text(&cname),
                url: format!("{BASE_URL}/comic/chapter/{cid}/{slot}.html"),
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
                tags: raw_tags,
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

impl AuthGuest for BaozimhPlugin {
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

impl MediaGuest for BaozimhPlugin {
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

raven_shared_kit::export_raven_plugin!(BaozimhPlugin with_types_in raven_shared_kit);
