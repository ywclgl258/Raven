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

const SITE_ID: &str = "hipmh";
const BASE_URL: &str = "https://m.hipmh.com";
const READER_BASE: &str = "https://reader.hipmh.top";
const API_BASE: &str = "https://hipapi1.s3file.top";
const COVER_BASE: &str = "https://cover.s3imgs.top";
const ALLOWED_HOSTS: &[&str] = &[
    "m.hipmh.com",
    "hipmh.com",
    "reader.hipmh.top",
    "hipapi1.s3file.top",
];
const MEDIA_HOSTS: &[&str] = &["s3imgs.top", "s3file.top", "hipmh.top", "hipmh.com"];
const PAGE_SIZE: u32 = 18;
const ENCODED_ALPHABET: &[u8] = b"_-9876543210abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
const DECODED_ALPHABET: &[u8] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

struct HipmhPlugin;

fn normalize_cover(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    if trimmed.starts_with("http://") || trimmed.starts_with("https://") {
        trimmed.to_string()
    } else {
        format!("{COVER_BASE}/{}", trimmed.trim_start_matches('/'))
    }
}

fn parse_work_mid(url: &str) -> Option<String> {
    if !host_matches(url, ALLOWED_HOSTS) {
        return None;
    }
    host_kit::regex_find(r"^/works/([^/?#]+)", url_path(url), 1)
}

fn parse_chapter_hid(url: &str) -> Option<String> {
    if !host_matches(url, ALLOWED_HOSTS) {
        return None;
    }
    host_kit::regex_find(r"^/chapter/([^/?#]+)", url_path(url), 1)
}

fn parse_manga_summary(obj: &str, id_key: &str) -> Option<MediaCard> {
    let mid = host_kit::json_get_string(obj, id_key)
        .filter(|s| !s.trim().is_empty())
        .or_else(|| host_kit::json_get_string(obj, "mid").filter(|s| !s.trim().is_empty()))?;
    let title = host_kit::json_get_string(obj, "title")
        .map(|s| host_kit::clean_text(&s))
        .filter(|s| !s.is_empty())?;
    let cover = host_kit::json_get_string(obj, "vertical_image_url")
        .filter(|s| !s.is_empty())
        .or_else(|| host_kit::json_get_string(obj, "cover_image_url").filter(|s| !s.is_empty()))
        .or_else(|| host_kit::json_get_string(obj, "cover_url"))
        .unwrap_or_default();
    let updated = host_kit::json_get_string(obj, "updated_at")
        .or_else(|| host_kit::json_get_string(obj, "last_update"));
    let tags: Vec<String> = host_kit::json_get_array(obj, "tags")
        .into_iter()
        .filter_map(|t| {
            host_kit::json_get_string(&t, "name")
                .or_else(|| Some(t.trim().trim_matches('"').to_string()))
                .filter(|s| !s.is_empty())
        })
        .collect();
    Some(MediaCard {
        site_id: SITE_ID.to_string(),
        id: mid.clone(),
        title,
        url: format!("{BASE_URL}/works/{mid}"),
        cover_url: normalize_cover(&cover),
        kind: MediaKind::SerialComic,
        subtitle: updated,
        duration_seconds: None,
        page_count: None,
        tags,
        extra: Vec::new(),
    })
}

fn decode_obfuscated_images(encoded: &str) -> Vec<String> {
    if !encoded.starts_with("qM9") || !encoded.ends_with("Z7") || encoded.len() <= 10 {
        return Vec::new();
    }
    let body = &encoded[3..encoded.len() - 2];
    if body.len() < 6 {
        return Vec::new();
    }
    let tail_len = (body.len() - 5) / 3;
    let head_len = (body.len() - 5 - tail_len) / 2;
    if tail_len == 0 || head_len == 0 || head_len + 2 >= body.len() - 3 - tail_len {
        return Vec::new();
    }
    let head = &body[..head_len];
    let mid = &body[head_len + 2..body.len() - 3 - tail_len];
    let tail = &body[body.len() - tail_len..];
    let combined = format!("{tail}{head}{mid}");
    let mut unchunked = String::with_capacity(combined.len());
    for (idx, chunk) in combined.as_bytes().chunks(7).enumerate() {
        if idx % 2 == 1 {
            for &b in chunk.iter().rev() {
                unchunked.push(b as char);
            }
        } else {
            for &b in chunk {
                unchunked.push(b as char);
            }
        }
    }
    let mut b64 = String::with_capacity(unchunked.len());
    for b in unchunked.bytes() {
        if let Some(pos) = ENCODED_ALPHABET.iter().position(|&c| c == b) {
            let mapped = DECODED_ALPHABET[pos];
            b64.push(match mapped {
                b'-' => '+',
                b'_' => '/',
                other => other as char,
            });
        }
    }
    while b64.len() % 4 != 0 {
        b64.push('=');
    }
    let Some(bytes) = host_kit::base64_decode(&b64) else {
        return Vec::new();
    };
    let json = String::from_utf8_lossy(&bytes);
    host_kit::json_get_array(&json, "")
        .into_iter()
        .map(|s| s.trim().trim_matches('"').to_string())
        .filter(|s| !s.is_empty())
        .collect()
}

fn fetch_chapter_images(hid: &str) -> Result<(String, Vec<String>), PluginError> {
    let raw = http_get_text(
        &format!("{API_BASE}/v2/chapter?hid={}", url_encode_component(hid)),
        referer_header(READER_BASE),
        "api",
    )?;
    let title = host_kit::json_get_string(&raw, "data.chapter_title")
        .unwrap_or_else(|| format!("章节 {hid}"));
    let line = host_kit::json_get_i64(&raw, "data.line").unwrap_or(1);
    let cdn = match line {
        2 => "https://hip-cf-1.s3imgs.top",
        9 => "https://hip-tx-s1.s3imgs.top",
        _ => "https://hip-tx-1.s3imgs.top",
    };
    let raw_imgs: Vec<String> = {
        let arr = host_kit::json_get_array(&raw, "data.images");
        if !arr.is_empty() {
            arr.into_iter()
                .map(|s| s.trim().trim_matches('"').to_string())
                .filter(|s| !s.is_empty())
                .collect()
        } else {
            host_kit::json_get_string(&raw, "data.images")
                .map(|s| decode_obfuscated_images(&s))
                .unwrap_or_default()
        }
    };
    let imgs = raw_imgs
        .into_iter()
        .map(|p| {
            if p.starts_with("http://") || p.starts_with("https://") {
                p
            } else {
                format!("{cdn}/{}", p.trim_start_matches('/'))
            }
        })
        .collect();
    Ok((title, imgs))
}

impl CoreGuest for HipmhPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "嬉皮漫畫".to_string(),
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
        if let Some(hid) = parse_chapter_hid(&raw_url) {
            return Ok(Some(ResolvedLink {
                site_id: SITE_ID.to_string(),
                kind: MediaKind::SerialComic,
                target_id: hid.clone(),
                canonical_url: format!("{READER_BASE}/chapter/{hid}"),
            }));
        }
        let Some(mid) = parse_work_mid(&raw_url) else {
            return Ok(None);
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::SerialComic,
            target_id: mid.clone(),
            canonical_url: format!("{BASE_URL}/works/{mid}"),
        }))
    }
}

impl SourcesGuest for HipmhPlugin {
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
            "popular"
        } else {
            "latest"
        };
        let raw = http_get_text(
            &format!("{API_BASE}/v1/mangas?page={page}&page_size={PAGE_SIZE}&sort={sort}"),
            referer_header(BASE_URL),
            "api",
        )?;
        let items: Vec<MediaCard> = host_kit::json_get_array(&raw, "data.items")
            .iter()
            .filter_map(|el| parse_manga_summary(el, "mid"))
            .collect();
        let total_pages = host_kit::json_get_i64(&raw, "data.total_pages").unwrap_or(1) as u32;
        let has_next = !items.is_empty() && page < total_pages;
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
        let raw = http_get_text(
            &format!(
                "{API_BASE}/v1/search?q={}&page={page}&page_size=20",
                url_encode_component(q)
            ),
            referer_header(BASE_URL),
            "api",
        )?;
        let items: Vec<MediaCard> = host_kit::json_get_array(&raw, "data.items")
            .iter()
            .filter_map(|el| parse_manga_summary(el, "id"))
            .collect();
        let total_pages = host_kit::json_get_i64(&raw, "data.total_pages").unwrap_or(1) as u32;
        let has_next = !items.is_empty() && page < total_pages;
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
        let hid = parse_chapter_hid(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid HipMH chapter URL: {url}"),
            retry_after_secs: None,
        })?;
        let (title, imgs) = fetch_chapter_images(&hid)?;
        if imgs.is_empty() {
            return Err(parse_error("HipMH chapter returned no images"));
        }
        let chapter_url = format!("{READER_BASE}/chapter/{hid}");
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
                id: hid,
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
        let hid = parse_chapter_hid(&page_url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid HipMH page URL: {page_url}"),
            retry_after_secs: None,
        })?;
        let page_num = page_url
            .split_once('#')
            .and_then(|(_, f)| f.trim().parse::<u32>().ok())
            .filter(|&n| n > 0)
            .unwrap_or(1);
        let (_, imgs) = fetch_chapter_images(&hid)?;
        let image_url = imgs
            .get(page_num.saturating_sub(1) as usize)
            .cloned()
            .ok_or_else(|| parse_error(format!("HipMH page {page_num} out of range")))?;
        Ok(GalleryPageInfo {
            index: page_num,
            page_url,
            image_url: image_url.clone(),
            original_url: Some(image_url),
            headers: referer_header(READER_BASE),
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
        let mid = parse_work_mid(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid HipMH series URL: {url}"),
            retry_after_secs: None,
        })?;
        let canonical = format!("{BASE_URL}/works/{mid}");
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let title = host_kit::html_select_first_attr(&html, "meta[property=og:title]", "content")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| host_kit::html_select_first_text(&html, "h1"))
            .unwrap_or_else(|| format!("作品 {mid}"));
        let cover_url = host_kit::html_select_first_attr(&html, "meta[property=og:image]", "content")
            .map(|s| normalize_cover(&s))
            .unwrap_or_default();
        let config_mid = host_kit::html_select_first_attr(&html, "#chapters-config[data-mid]", "data-mid")
            .filter(|s| !s.trim().is_empty());
        let short_mid = config_mid
            .as_deref()
            .unwrap_or_else(|| mid.split('-').next().unwrap_or(&mid));
        let chap_raw = http_get_text(
            &format!(
                "{API_BASE}/v1/manga/chapters?mid={}&page=1&per_page=100&order=asc",
                url_encode_component(short_mid)
            ),
            referer_header(BASE_URL),
            "api",
        )?;
        let chapters: Vec<SeriesChapterRef> = host_kit::json_get_array(&chap_raw, "data.items")
            .into_iter()
            .enumerate()
            .filter_map(|(i, c)| {
                let hid = host_kit::json_get_string(&c, "hid")?;
                let ctitle = host_kit::json_get_string(&c, "title")
                    .unwrap_or_else(|| format!("章节 {}", i + 1));
                Some(SeriesChapterRef {
                    id: hid.clone(),
                    title: host_kit::clean_text(&ctitle),
                    url: format!("{READER_BASE}/chapter/{hid}"),
                    order: i as u32,
                    updated_label: None,
                })
            })
            .collect();
        let authors: Vec<String> = host_kit::html_select_text(&html, "a[href^='/author/']");
        let tags: Vec<String> =
            host_kit::html_select_text(&html, "#d-tab-info a[href^='/tag/'], #d-tab-info a[href^='/genre/']");
        let description = host_kit::html_select_text(&html, "#d-info-content p").join("\n\n");
        let is_completed = html.contains("已完結") || html.contains("已完结");

        Ok(SeriesDetail {
            item: MediaCard {
                site_id: SITE_ID.to_string(),
                id: mid,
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

impl AuthGuest for HipmhPlugin {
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

impl MediaGuest for HipmhPlugin {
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

raven_shared_kit::export_raven_plugin!(HipmhPlugin with_types_in raven_shared_kit);
