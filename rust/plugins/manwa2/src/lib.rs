use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::{
    host_matches, http_get_text, http_post_json, parse_error, referer_header, unsupported_error,
    url_encode_component, url_path, AuthMode, AuthSessionInfo, CapabilityFlags, CommentPage,
    DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo, GalleryPageRef, HomeFeed,
    HomeSection, KvPair, MediaCard, MediaKind, NovelChapterContent, NovelDetail, PacingPolicy,
    PluginError, PluginErrorCode, ResolvedLink, SeriesChapterRef, SeriesDetail, SiteDescriptor,
    StripSlice, UnwrappedMedia, VideoDetail,
};

const SITE_ID: &str = "manwa2";
const BASE_URL: &str = "https://manwauu.cc";
const ALLOWED_HOSTS: &[&str] = &[
    "manwauu.cc",
    "www.manwauu.cc",
    "www.mwli.cc",
    "mwli.cc",
    "www.manwack.cc",
    "manwack.cc",
];
const MEDIA_HOSTS: &[&str] = &[
    "tu.mwzu.cc",
    "svip.mwtt.cc",
    "fm.mwtt.cc",
    "mg.mwre.cc",
    "mwzu.cc",
    "mwtt.cc",
    "mwre.cc",
    "mwtusi.cc",
];
const DEFAULT_CDN: &str = "https://tu.mwzu.cc";
const PAGE_SIZE: u32 = 20;

struct Manwa2Plugin;

fn rewrite_image(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    if trimmed.starts_with('/') {
        return format!("{DEFAULT_CDN}{trimmed}");
    }
    let path = url_path(trimmed);
    let query = trimmed
        .split_once('?')
        .map(|(_, q)| format!("?{}", q.split('#').next().unwrap_or(q)))
        .unwrap_or_default();
    format!("{DEFAULT_CDN}{path}{query}")
}

fn parse_comic_and_chapter_ids(url: &str) -> Option<(String, Option<String>)> {
    if !host_matches(url, ALLOWED_HOSTS) {
        return None;
    }
    let segs: Vec<&str> = url_path(url)
        .trim_matches('/')
        .split('/')
        .filter(|s| !s.is_empty())
        .collect();
    if let Some(idx) = segs.iter().position(|&s| s == "comic") {
        let comic_id = segs.get(idx + 1).filter(|s| **s != "image")?;
        let chapter_id = segs
            .get(idx + 2)
            .filter(|s| **s != "chapters")
            .map(|s| (*s).to_string());
        return Some(((*comic_id).to_string(), chapter_id));
    }
    if let Some(idx) = segs.iter().position(|&s| s == "book") {
        let comic_id = segs.get(idx + 1)?;
        return Some(((*comic_id).to_string(), None));
    }
    None
}

fn parse_tags(raw: &str) -> Vec<String> {
    raw.split([',', '，', ' '])
        .map(|s| host_kit::clean_text(s))
        .filter(|s| !s.is_empty())
        .collect()
}

fn parse_api_comic(obj: &str) -> Option<MediaCard> {
    let id = host_kit::json_get_i64(obj, "id")
        .map(|n| n.to_string())
        .or_else(|| host_kit::json_get_string(obj, "id"))?;
    let title = host_kit::json_get_string(obj, "title")
        .map(|s| host_kit::clean_text(&s))
        .filter(|s| !s.is_empty())?;
    let raw_cover = host_kit::json_get_string(obj, "pic")
        .filter(|s| !s.is_empty())
        .or_else(|| host_kit::json_get_string(obj, "cover"))
        .unwrap_or_default();
    let tags = host_kit::json_get_string(obj, "tags")
        .map(|s| parse_tags(&s))
        .unwrap_or_default();
    let status = match host_kit::json_get_i64(obj, "status") {
        Some(1) => Some("连载中".to_string()),
        Some(2) => Some("已完结".to_string()),
        _ => None,
    };

    Some(MediaCard {
        site_id: SITE_ID.to_string(),
        id: id.clone(),
        title,
        url: format!("{BASE_URL}/comic/{id}"),
        cover_url: rewrite_image(&raw_cover),
        kind: MediaKind::SerialComic,
        subtitle: status,
        duration_seconds: None,
        page_count: None,
        tags,
        extra: Vec::new(),
    })
}

fn detect_image_mime(bytes: &[u8]) -> Option<&'static str> {
    if bytes.len() >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8 && bytes[2] == 0xFF {
        return Some("image/jpeg");
    }
    if bytes.len() >= 4 && &bytes[0..4] == b"\x89PNG" {
        return Some("image/png");
    }
    if bytes.len() >= 4 && &bytes[0..4] == b"GIF8" {
        return Some("image/gif");
    }
    if bytes.len() >= 12 && &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        return Some("image/webp");
    }
    None
}

impl CoreGuest for Manwa2Plugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "漫蛙2".to_string(),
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
                media_unwrap: true,
                image_unscramble: false,
                link_resolve: true,
                account_write: false,
            },
            pacing: PacingPolicy {
                min_interval_ms: 450,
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
        let Some((comic_id, chapter_id)) = parse_comic_and_chapter_ids(&raw_url) else {
            return Ok(None);
        };
        if let Some(ch) = chapter_id {
            return Ok(Some(ResolvedLink {
                site_id: SITE_ID.to_string(),
                kind: MediaKind::SerialComic,
                target_id: format!("{comic_id}:{ch}"),
                canonical_url: format!("{BASE_URL}/comic/{comic_id}/{ch}"),
            }));
        }
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::SerialComic,
            target_id: comic_id.clone(),
            canonical_url: format!("{BASE_URL}/comic/{comic_id}"),
        }))
    }
}

impl SourcesGuest for Manwa2Plugin {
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
        let sort_code = if req.section_id == "popular" || req.sort.eq_ignore_ascii_case("popular") {
            1
        } else {
            2
        };
        let status_code = match req.section_id.as_str() {
            "ongoing" => 1,
            "completed" => 2,
            _ => 0,
        };
        let area_id = match req.section_id.as_str() {
            "area_kr" => 1,
            "area_jp" => 2,
            "area_cn" => 3,
            _ => 0,
        };
        let payload = format!(
            r#"{{"page":{{"page":{page},"pageSize":{PAGE_SIZE}}},"category":"comic","sort":{sort_code},"comic":{{"status":{status_code},"areaId":{area_id},"tag":"","typeId":1,"level":0,"day":0}},"video":{{}},"novel":{{}}}}"#
        );
        if let Ok(raw) = http_post_json(
            &format!("{BASE_URL}/api/cate"),
            &payload,
            referer_header(BASE_URL),
            "api",
        ) {
            let items: Vec<MediaCard> = host_kit::json_get_array(&raw, "data.list")
                .iter()
                .filter_map(|el| parse_api_comic(el))
                .collect();
            if !items.is_empty() {
                let total = host_kit::json_get_i64(&raw, "data.total").unwrap_or(items.len() as i64);
                let has_next = (page as i64) * (PAGE_SIZE as i64) < total;
                return Ok(FeedPage {
                    items,
                    page,
                    has_next,
                    next_cursor: has_next.then(|| (page + 1).to_string()),
                });
            }
        }
        // HTML fallback: /cate?page=N
        let html = http_get_text(
            &format!("{BASE_URL}/cate?page={page}"),
            referer_header(BASE_URL),
            "page",
        )?;
        let mut items = Vec::new();
        for anchor in host_kit::html_select_html(&html, "a[href*='/comic/']") {
            let Some(href) = host_kit::html_select_first_attr(&anchor, "a", "href") else {
                continue;
            };
            let abs = host_kit::resolve_url(BASE_URL, &href).unwrap_or(href);
            let Some((comic_id, _)) = parse_comic_and_chapter_ids(&abs) else {
                continue;
            };
            if items.iter().any(|c: &MediaCard| c.id == comic_id) {
                continue;
            }
            let title = host_kit::html_select_first_attr(&anchor, "a", "title")
                .filter(|s| !s.is_empty())
                .or_else(|| host_kit::html_select_first_text(&anchor, "h3, h4, p, .title, a"))
                .map(|s| host_kit::clean_text(&s))
                .unwrap_or_default();
            if title.is_empty() {
                continue;
            }
            let cover = host_kit::html_select_first_attr(&anchor, "img", "data-src")
                .or_else(|| host_kit::html_select_first_attr(&anchor, "img", "src"))
                .unwrap_or_default();
            items.push(MediaCard {
                site_id: SITE_ID.to_string(),
                id: comic_id.clone(),
                title,
                url: format!("{BASE_URL}/comic/{comic_id}"),
                cover_url: rewrite_image(&cover),
                kind: MediaKind::SerialComic,
                subtitle: None,
                duration_seconds: None,
                page_count: None,
                tags: Vec::new(),
                extra: Vec::new(),
            });
        }
        if items.is_empty() {
            return Err(parse_error("Manwa2 returned no recognizable comics"));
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
        let query = req.query.as_deref().unwrap_or("").trim();
        let page = req.page.max(1);
        let raw = http_get_text(
            &format!(
                "{BASE_URL}/api/search?type=mh&page={page}&pageSize={PAGE_SIZE}&keyword={}",
                url_encode_component(query)
            ),
            referer_header(BASE_URL),
            "api",
        )?;
        let items: Vec<MediaCard> = host_kit::json_get_array(&raw, "data.list")
            .iter()
            .filter_map(|el| parse_api_comic(el))
            .collect();
        let total = host_kit::json_get_i64(&raw, "data.total").unwrap_or(items.len() as i64);
        let has_next = !items.is_empty() && (page as i64) * (PAGE_SIZE as i64) < total;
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
        let (comic_id, Some(chapter_id)) =
            parse_comic_and_chapter_ids(&url).ok_or_else(|| PluginError {
                code: PluginErrorCode::InvalidInput,
                detail: format!("Invalid Manwa2 URL: {url}"),
                retry_after_secs: None,
            })?
        else {
            return Err(parse_error("Manwa2 gallery URL missing chapter ID"));
        };
        let raw = http_get_text(
            &format!("{BASE_URL}/api/comic/image/{chapter_id}?page=1&page_size=9999"),
            referer_header(BASE_URL),
            "api",
        )?;
        let imgs: Vec<String> = host_kit::json_get_array(&raw, "data.images")
            .into_iter()
            .filter_map(|el| host_kit::json_get_string(&el, "url"))
            .map(|u| rewrite_image(&u))
            .filter(|u| !u.is_empty())
            .collect();
        if imgs.is_empty() {
            return Err(parse_error("Manwa2 chapter returned no images"));
        }
        let pages: Vec<GalleryPageRef> = imgs
            .iter()
            .enumerate()
            .map(|(i, img)| GalleryPageRef {
                index: (i + 1) as u32,
                page_url: format!("{BASE_URL}/comic/{comic_id}/{chapter_id}#{}", i + 1),
                thumbnail_url: Some(img.clone()),
            })
            .collect();
        let total_pages = pages.len() as u32;
        Ok(GalleryDetail {
            item: MediaCard {
                site_id: SITE_ID.to_string(),
                id: format!("{comic_id}:{chapter_id}"),
                title: format!("章节 {chapter_id}"),
                url: format!("{BASE_URL}/comic/{comic_id}/{chapter_id}"),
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
        let (_, Some(chapter_id)) =
            parse_comic_and_chapter_ids(&page_url).ok_or_else(|| PluginError {
                code: PluginErrorCode::InvalidInput,
                detail: format!("Invalid Manwa2 page URL: {page_url}"),
                retry_after_secs: None,
            })?
        else {
            return Err(parse_error("Manwa2 page URL missing chapter ID"));
        };
        let page_num = page_url
            .split_once('#')
            .and_then(|(_, f)| f.trim().parse::<u32>().ok())
            .filter(|&n| n > 0)
            .unwrap_or(1);
        let raw = http_get_text(
            &format!("{BASE_URL}/api/comic/image/{chapter_id}?page=1&page_size=9999"),
            referer_header(BASE_URL),
            "api",
        )?;
        let imgs: Vec<String> = host_kit::json_get_array(&raw, "data.images")
            .into_iter()
            .filter_map(|el| host_kit::json_get_string(&el, "url"))
            .map(|u| rewrite_image(&u))
            .filter(|u| !u.is_empty())
            .collect();
        let image_url = imgs
            .get(page_num.saturating_sub(1) as usize)
            .cloned()
            .ok_or_else(|| parse_error(format!("Manwa2 page {page_num} out of range")))?;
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
        let (comic_id, _) = parse_comic_and_chapter_ids(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid Manwa2 series URL: {url}"),
            retry_after_secs: None,
        })?;
        let detail_raw = http_get_text(
            &format!("{BASE_URL}/api/comic/{comic_id}"),
            referer_header(BASE_URL),
            "api",
        )?;
        let title = host_kit::json_get_string(&detail_raw, "data.title")
            .unwrap_or_else(|| format!("漫画 {comic_id}"));
        let raw_cover = host_kit::json_get_string(&detail_raw, "data.cover")
            .or_else(|| host_kit::json_get_string(&detail_raw, "data.pic"))
            .unwrap_or_default();
        let intro = host_kit::json_get_string(&detail_raw, "data.intro")
            .or_else(|| host_kit::json_get_string(&detail_raw, "data.description"))
            .unwrap_or_default();
        let status_code = host_kit::json_get_i64(&detail_raw, "data.status").unwrap_or(0);
        let authors: Vec<String> = host_kit::json_get_string(&detail_raw, "data.author")
            .map(|s| {
                s.split([',', '、', '/'])
                    .map(|p| host_kit::clean_text(p))
                    .filter(|p| !p.is_empty())
                    .collect()
            })
            .unwrap_or_default();
        let tags: Vec<String> = host_kit::json_get_string(&detail_raw, "data.tags")
            .map(|s| parse_tags(&s))
            .unwrap_or_default();

        let chap_raw = http_get_text(
            &format!("{BASE_URL}/api/comic/{comic_id}/chapters"),
            referer_header(BASE_URL),
            "api",
        )?;
        let mut ch_arr = host_kit::json_get_array(&chap_raw, "data.list");
        if ch_arr.is_empty() {
            ch_arr = host_kit::json_get_array(&chap_raw, "data");
        }
        let chapters: Vec<SeriesChapterRef> = ch_arr
            .into_iter()
            .enumerate()
            .filter_map(|(i, c)| {
                let cid = host_kit::json_get_i64(&c, "id")
                    .map(|n| n.to_string())
                    .or_else(|| host_kit::json_get_string(&c, "id"))?;
                let cname = host_kit::json_get_string(&c, "title")
                    .or_else(|| host_kit::json_get_string(&c, "name"))
                    .unwrap_or_else(|| format!("章节 {cid}"));
                let updated = host_kit::json_get_string(&c, "updateTime")
                    .or_else(|| host_kit::json_get_string(&c, "createTime"));
                Some(SeriesChapterRef {
                    id: cid.clone(),
                    title: host_kit::clean_text(&cname),
                    url: format!("{BASE_URL}/comic/{comic_id}/{cid}"),
                    order: i as u32,
                    updated_label: updated,
                })
            })
            .collect();

        Ok(SeriesDetail {
            item: MediaCard {
                site_id: SITE_ID.to_string(),
                id: comic_id.clone(),
                title: host_kit::clean_text(&title),
                url: format!("{BASE_URL}/comic/{comic_id}"),
                cover_url: rewrite_image(&raw_cover),
                kind: MediaKind::SerialComic,
                subtitle: match status_code {
                    1 => Some("连载中".to_string()),
                    2 => Some("已完结".to_string()),
                    _ => None,
                },
                duration_seconds: None,
                page_count: Some(chapters.len() as u32),
                tags,
                extra: Vec::new(),
            },
            description: intro,
            authors,
            chapters,
            is_completed: status_code == 2,
        })
    }

    fn load_comments(_target_id: String, _page: u32) -> Result<CommentPage, PluginError> {
        Err(unsupported_error("load-comments"))
    }
}

impl AuthGuest for Manwa2Plugin {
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

impl MediaGuest for Manwa2Plugin {
    fn probe_media_bytes() -> u32 {
        16
    }

    fn should_buffer_media(prefix: Vec<u8>, _content_length: Option<u64>) -> bool {
        // Plain JPEG/PNG/GIF/WebP payloads never need buffering.
        detect_image_mime(&prefix).is_none()
    }

    /// NOTE: `ManwaImageAesProtocol.kt` uses AES-256-CBC/PKCS5Padding (and legacy
    /// AES-128-CBC/NoPadding for `?v=20220724`). WIT v1.0 `host-kit` currently exposes
    /// only `aes256-gcm-decrypt`, NOT AES-CBC. To keep WIT v1.0 intact and avoid
    /// bundling a heavy crypto crate into the `.wasm` binary, this hook performs
    /// idempotent MIME detection and returns a clean `UnwrappedMedia` passthrough.
    fn unwrap_media(payload: Vec<u8>) -> Result<UnwrappedMedia, PluginError> {
        let content_type = detect_image_mime(&payload).map(|s| s.to_string());
        Ok(UnwrappedMedia {
            payload,
            content_type,
        })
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

raven_shared_kit::export_raven_plugin!(Manwa2Plugin with_types_in raven_shared_kit);
