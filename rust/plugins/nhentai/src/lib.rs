use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::{host_http, host_kit};
use raven_shared_kit::{
    parse_error, referer_header, unsupported_error, url_encode_component, url_path, AuthMode,
    AuthSessionInfo, CapabilityFlags, CommentPage, DirectoryPage, FeedPage, FeedRequest,
    GalleryDetail, GalleryPageInfo, GalleryPageRef, HomeFeed, HomeSection, HttpRequest, KvPair,
    MediaCard, MediaKind, NovelChapterContent, NovelDetail, PacingPolicy, PluginError,
    PluginErrorCode, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice, UnwrappedMedia,
    VideoDetail,
};

const SITE_ID: &str = "nhentai";
const BASE_URL: &str = "https://nhentai.net";
const ALLOWED_HOSTS: &[&str] = &["nhentai.net", "www.nhentai.net"];
const MEDIA_HOSTS: &[&str] = &[
    "t.nhentai.net",
    "i.nhentai.net",
    "t1.nhentai.net",
    "i1.nhentai.net",
];
const DEFAULT_THUMB_SERVER: &str = "https://t.nhentai.net";
const DEFAULT_IMAGE_SERVER: &str = "https://i.nhentai.net";

struct NhentaiPlugin;

fn fetch_json(url: &str) -> Result<String, PluginError> {
    let resp = host_http::send(&HttpRequest {
        method: "GET".to_string(),
        url: url.to_string(),
        headers: referer_header(BASE_URL),
        body: None,
        profile: "api".to_string(),
        timeout_ms: Some(15_000),
    })?;
    match resp.status {
        200..=299 => Ok(String::from_utf8_lossy(&resp.body).into_owned()),
        401 => Err(PluginError {
            code: PluginErrorCode::AuthRequired,
            detail: "nhentai authentication required (HTTP 401)".to_string(),
            retry_after_secs: None,
        }),
        403 | 503 => {
            let body = String::from_utf8_lossy(&resp.body);
            let is_challenge = body.contains("cf-challenge")
                || body.contains("Just a moment")
                || body.contains("DDoS-Guard");
            Err(PluginError {
                code: if is_challenge {
                    PluginErrorCode::ChallengeRequired
                } else {
                    PluginErrorCode::Network
                },
                detail: format!("nhentai rejected request (HTTP {})", resp.status),
                retry_after_secs: None,
            })
        }
        404 => Err(PluginError {
            code: PluginErrorCode::NotFound,
            detail: "nhentai gallery not found (HTTP 404)".to_string(),
            retry_after_secs: None,
        }),
        429 => Err(PluginError {
            code: PluginErrorCode::RateLimited,
            detail: "nhentai rate limited (HTTP 429)".to_string(),
            retry_after_secs: None,
        }),
        s => Err(PluginError {
            code: PluginErrorCode::Network,
            detail: format!("nhentai HTTP {s}"),
            retry_after_secs: None,
        }),
    }
}

fn is_valid_cdn_host(url: &str) -> bool {
    let trimmed = url.trim().trim_end_matches('/');
    host_kit::regex_find(r"^https://[it]\d*\.nhentai\.net$", trimmed, 0).is_some()
}

fn fetch_cdn_servers() -> (Vec<String>, Vec<String>) {
    if let Ok(raw) = fetch_json(&format!("{BASE_URL}/api/v2/cdn")) {
        let images: Vec<String> = host_kit::json_get_array(&raw, "image_servers")
            .into_iter()
            .filter_map(|v| {
                let s = v.trim().trim_matches('"').trim_end_matches('/').to_string();
                is_valid_cdn_host(&s).then_some(s)
            })
            .collect();
        let thumbs: Vec<String> = host_kit::json_get_array(&raw, "thumb_servers")
            .into_iter()
            .filter_map(|v| {
                let s = v.trim().trim_matches('"').trim_end_matches('/').to_string();
                is_valid_cdn_host(&s).then_some(s)
            })
            .collect();
        if !images.is_empty() && !thumbs.is_empty() {
            return (images, thumbs);
        }
    }
    (
        vec![DEFAULT_IMAGE_SERVER.to_string()],
        vec![DEFAULT_THUMB_SERVER.to_string()],
    )
}

fn build_media_url(server: &str, raw_path: &str, media_id: &str) -> Option<String> {
    let trimmed = raw_path.trim().trim_start_matches('/');
    let cleaned = host_kit::deduplicate_image_ext(trimmed);
    let found_mid = host_kit::regex_find(
        r"(?i)^galleries/(\d+)/[A-Za-z0-9_.-]+\.(?:webp|jpg|jpeg|png|gif)$",
        &cleaned,
        1,
    )?;
    if found_mid != media_id {
        return None;
    }
    Some(format!("{}/{cleaned}", server.trim_end_matches('/')))
}

fn is_digits(s: &str) -> bool {
    !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit())
}

fn parse_gallery_id_and_page(url: &str) -> Option<(String, Option<u32>)> {
    if !raven_shared_kit::host_matches(url, ALLOWED_HOSTS) {
        return None;
    }
    let path = url_path(url);
    let mut segs = path.trim_matches('/').split('/');
    if segs.next()? != "g" {
        return None;
    }
    let gid = segs.next()?.to_string();
    if !is_digits(&gid) {
        return None;
    }
    match segs.next() {
        None => Some((gid, None)),
        Some(p) if segs.next().is_none() => {
            let page = p.parse::<u32>().ok().filter(|&n| n > 0)?;
            Some((gid, Some(page)))
        }
        _ => None,
    }
}

fn parse_card(obj: &str, thumb_server: &str) -> Option<MediaCard> {
    let id = host_kit::json_get_string(obj, "id")
        .or_else(|| host_kit::json_get_i64(obj, "id").map(|n| n.to_string()))?;
    let media_id = host_kit::json_get_string(obj, "media_id")
        .or_else(|| host_kit::json_get_i64(obj, "media_id").map(|n| n.to_string()))?;
    if !is_digits(&id) || !is_digits(&media_id) {
        return None;
    }
    let title = host_kit::json_get_string(obj, "english_title")
        .filter(|s| !s.trim().is_empty())
        .or_else(|| host_kit::json_get_string(obj, "title.english").filter(|s| !s.trim().is_empty()))
        .or_else(|| host_kit::json_get_string(obj, "japanese_title").filter(|s| !s.trim().is_empty()))
        .or_else(|| host_kit::json_get_string(obj, "title.japanese").filter(|s| !s.trim().is_empty()))
        .or_else(|| host_kit::json_get_string(obj, "title.pretty").filter(|s| !s.trim().is_empty()))
        .map(|t| host_kit::clean_text(&t))?;
    let thumb_path = host_kit::json_get_string(obj, "thumbnail.path")
        .or_else(|| host_kit::json_get_string(obj, "thumbnail"))
        .unwrap_or_default();
    let cover_url = build_media_url(thumb_server, &thumb_path, &media_id).unwrap_or_default();
    let page_count = host_kit::json_get_i64(obj, "num_pages")
        .filter(|&n| n > 0)
        .map(|n| n as u32);
    let tags = parse_tags_from_json(obj).0;

    Some(MediaCard {
        site_id: SITE_ID.to_string(),
        id: id.clone(),
        title,
        url: format!("{BASE_URL}/g/{id}/"),
        cover_url,
        kind: MediaKind::Comic,
        subtitle: page_count.map(|p| format!("{p} pages")),
        duration_seconds: None,
        page_count,
        tags,
        extra: Vec::new(),
    })
}

fn parse_tags_from_json(obj: &str) -> (Vec<String>, Vec<String>) {
    let mut tags = Vec::new();
    let mut authors = Vec::new();
    for entry in host_kit::json_get_array(obj, "tags") {
        let t_type = host_kit::json_get_string(&entry, "type")
            .unwrap_or_default()
            .to_ascii_lowercase();
        let name = host_kit::json_get_string(&entry, "name").unwrap_or_default();
        if name.trim().is_empty() {
            continue;
        }
        let formatted = if t_type.is_empty() {
            name.clone()
        } else {
            format!("{t_type}:{name}")
        };
        if !tags.contains(&formatted) {
            tags.push(formatted);
        }
        if matches!(t_type.as_str(), "artist" | "group") && !authors.contains(&name) {
            authors.push(name);
        }
    }
    (tags, authors)
}

fn parse_feed_json(raw: &str, page: u32, thumb_server: &str) -> Result<FeedPage, PluginError> {
    let entries = host_kit::json_get_array(raw, "result");
    let items: Vec<MediaCard> = entries
        .iter()
        .filter_map(|e| parse_card(e, thumb_server))
        .collect();
    if items.is_empty() && !entries.is_empty() {
        return Err(parse_error("nhentai gallery items failed to parse"));
    }
    let total_pages = host_kit::json_get_i64(raw, "num_pages").unwrap_or(1).max(1) as u32;
    let cur = page.max(1);
    let has_next = cur < total_pages && !items.is_empty();
    Ok(FeedPage {
        items,
        page: cur,
        has_next,
        next_cursor: has_next.then(|| (cur + 1).to_string()),
    })
}

fn build_feed_url(req: &FeedRequest) -> String {
    let page = req.page.max(1);
    let section = req.section_id.trim().to_ascii_lowercase();
    let mut terms = Vec::new();
    if let Some(q) = req.query.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        terms.push(q.to_string());
    }
    match req.language.trim().to_ascii_lowercase().as_str() {
        "zh" | "zh-cn" | "zh-tw" | "chinese" => terms.push("language:chinese".to_string()),
        "ja" | "jp" | "japanese" => terms.push("language:japanese".to_string()),
        "en" | "english" => terms.push("language:english".to_string()),
        _ => {}
    }
    if matches!(
        section.as_str(),
        "doujinshi" | "manga" | "artistcg" | "gamecg" | "western" | "imageset" | "cosplay"
    ) {
        let cat = match section.as_str() {
            "artistcg" => "\"artist cg\"",
            "gamecg" => "\"game cg\"",
            "imageset" => "\"image set\"",
            other => other,
        };
        terms.push(format!("category:{cat}"));
    }
    if section == "popular" && terms.is_empty() {
        return format!("{BASE_URL}/api/v2/galleries/popular");
    }
    if !terms.is_empty()
        || section == "popular_week"
        || req.sort.eq_ignore_ascii_case("popular")
    {
        let sort = match section.as_str() {
            "popular_week" => "popular-week",
            "popular" => "popular-today",
            _ if req.sort.eq_ignore_ascii_case("popular") => "popular",
            _ => "date",
        };
        let query = if terms.is_empty() {
            "pages:>0".to_string()
        } else {
            terms.join(" ")
        };
        return format!(
            "{BASE_URL}/api/v2/search?query={}&sort={sort}&page={page}",
            url_encode_component(&query)
        );
    }
    format!("{BASE_URL}/api/v2/galleries?page={page}")
}

impl CoreGuest for NhentaiPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "nhentai".to_string(),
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
                min_interval_ms: 1_000,
                image_interval_ms: 300,
                burst: 2,
                rate_limit_cooldown_ms: 60_000,
                pace_media_requests: true,
                pace_image_hosts: true,
            },
        }
    }

    fn ping(input: String) -> String {
        format!("{SITE_ID}|{}", input.trim())
    }

    fn resolve_link(raw_url: String) -> Result<Option<ResolvedLink>, PluginError> {
        let Some((gid, page)) = parse_gallery_id_and_page(&raw_url) else {
            return Ok(None);
        };
        let canonical_url = match page {
            Some(p) => format!("{BASE_URL}/g/{gid}/{p}/"),
            None => format!("{BASE_URL}/g/{gid}/"),
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Comic,
            target_id: gid,
            canonical_url,
        }))
    }
}

impl SourcesGuest for NhentaiPlugin {
    fn load_home(language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let page = Self::load_feed(FeedRequest {
            section_id: "latest".to_string(),
            query: None,
            sort: "newest".to_string(),
            page: 1,
            language,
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
        let raw = fetch_json(&url)?;
        let (_, thumbs) = fetch_cdn_servers();
        let thumb_server = thumbs
            .first()
            .map(String::as_str)
            .unwrap_or(DEFAULT_THUMB_SERVER);
        parse_feed_json(&raw, req.page, thumb_server)
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        Self::load_feed(req)
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let (gid, _) = parse_gallery_id_and_page(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid nhentai gallery URL: {url}"),
            retry_after_secs: None,
        })?;
        let raw = fetch_json(&format!("{BASE_URL}/api/v2/galleries/{gid}"))?;
        let (images, thumbs) = fetch_cdn_servers();
        let thumb_server = thumbs
            .first()
            .map(String::as_str)
            .unwrap_or(DEFAULT_THUMB_SERVER);
        let mut item =
            parse_card(&raw, thumb_server).ok_or_else(|| parse_error("Invalid nhentai gallery"))?;
        let media_id = host_kit::json_get_string(&raw, "media_id")
            .or_else(|| host_kit::json_get_i64(&raw, "media_id").map(|n| n.to_string()))
            .ok_or_else(|| parse_error("nhentai gallery missing media_id"))?;
        let (tags, authors) = parse_tags_from_json(&raw);
        item.tags = tags;

        let page_objs = host_kit::json_get_array(&raw, "pages");
        if page_objs.is_empty() {
            return Err(parse_error("nhentai gallery has no pages"));
        }
        let mut pages = Vec::with_capacity(page_objs.len());
        for (idx, p) in page_objs.iter().enumerate() {
            let num = host_kit::json_get_i64(p, "number").unwrap_or((idx + 1) as i64) as u32;
            let path = host_kit::json_get_string(p, "path").unwrap_or_default();
            let server = images
                .get(idx % images.len())
                .map(String::as_str)
                .unwrap_or(DEFAULT_IMAGE_SERVER);
            let thumb_url = build_media_url(server, &path, &media_id);
            pages.push(GalleryPageRef {
                index: num,
                page_url: format!("{BASE_URL}/g/{gid}/{num}/"),
                thumbnail_url: thumb_url,
            });
        }
        let total_pages = pages.len() as u32;
        item.page_count = Some(total_pages);
        let jp_title = host_kit::json_get_string(&raw, "japanese_title")
            .or_else(|| host_kit::json_get_string(&raw, "title.japanese"))
            .unwrap_or_default();
        Ok(GalleryDetail {
            item,
            description: jp_title,
            authors,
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
        let (gid, maybe_page) = parse_gallery_id_and_page(&page_url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid nhentai page URL: {page_url}"),
            retry_after_secs: None,
        })?;
        let page_num = maybe_page.unwrap_or(1);
        let raw = fetch_json(&format!("{BASE_URL}/api/v2/galleries/{gid}"))?;
        let (images, _) = fetch_cdn_servers();
        let media_id = host_kit::json_get_string(&raw, "media_id")
            .or_else(|| host_kit::json_get_i64(&raw, "media_id").map(|n| n.to_string()))
            .ok_or_else(|| parse_error("nhentai gallery missing media_id"))?;
        let page_objs = host_kit::json_get_array(&raw, "pages");
        let idx = page_num.saturating_sub(1) as usize;
        let p = page_objs
            .get(idx)
            .ok_or_else(|| parse_error(format!("nhentai page {page_num} out of range")))?;
        let path = host_kit::json_get_string(p, "path")
            .ok_or_else(|| parse_error("nhentai page missing path"))?;
        let server = images
            .get(idx % images.len())
            .map(String::as_str)
            .unwrap_or(DEFAULT_IMAGE_SERVER);
        let image_url = build_media_url(server, &path, &media_id)
            .ok_or_else(|| parse_error(format!("Invalid nhentai image path: {path}")))?;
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

impl AuthGuest for NhentaiPlugin {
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

impl MediaGuest for NhentaiPlugin {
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

raven_shared_kit::export_raven_plugin!(NhentaiPlugin with_types_in raven_shared_kit);
