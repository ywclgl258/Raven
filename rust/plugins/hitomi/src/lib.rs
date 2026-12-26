use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::{host_http, host_kit};
use raven_shared_kit::{
    host_matches, parse_error, referer_header, unsupported_error, url_path, AuthMode,
    AuthSessionInfo, CapabilityFlags, CommentPage, DirectoryPage, FeedPage, FeedRequest,
    GalleryDetail, GalleryPageInfo, GalleryPageRef, HomeFeed, HomeSection, HttpRequest, KvPair,
    MediaCard, MediaKind, NovelChapterContent, NovelDetail, PacingPolicy, PluginError,
    PluginErrorCode, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice, UnwrappedMedia,
    VideoDetail,
};

const SITE_ID: &str = "hitomi";
const BASE_URL: &str = "https://hitomi.la";
const CDN_BASE: &str = "https://ltn.gold-usergeneratedcontent.net";
const ALLOWED_HOSTS: &[&str] = &[
    "hitomi.la",
    "ltn.hitomi.la",
    "ltn.gold-usergeneratedcontent.net",
];
const MEDIA_HOSTS: &[&str] = &["gold-usergeneratedcontent.net"];
const PAGE_SIZE: usize = 12;

struct HitomiPlugin;

fn fetch_bytes(url: &str, profile: &str) -> Result<Vec<u8>, PluginError> {
    let resp = host_http::send(&HttpRequest {
        method: "GET".to_string(),
        url: url.to_string(),
        headers: referer_header(BASE_URL),
        body: None,
        profile: profile.to_string(),
        timeout_ms: Some(15_000),
    })?;
    match resp.status {
        200..=299 => Ok(resp.body),
        404 => Err(PluginError {
            code: PluginErrorCode::NotFound,
            detail: format!("Hitomi resource not found: {url}"),
            retry_after_secs: None,
        }),
        429 => Err(PluginError {
            code: PluginErrorCode::RateLimited,
            detail: "Hitomi rate limited (HTTP 429)".to_string(),
            retry_after_secs: None,
        }),
        s => Err(PluginError {
            code: PluginErrorCode::Network,
            detail: format!("Hitomi HTTP {s}"),
            retry_after_secs: None,
        }),
    }
}

fn fetch_text(url: &str, profile: &str) -> Result<String, PluginError> {
    Ok(String::from_utf8_lossy(&fetch_bytes(url, profile)?).into_owned())
}

fn extract_gallery_id(url: &str) -> Option<String> {
    if !host_matches(url, ALLOWED_HOSTS) {
        return None;
    }
    let path = url_path(url);
    host_kit::regex_find(r"^/galleries/(\d+)\.(?:html|js)$", path, 1)
        .or_else(|| host_kit::regex_find(r"^/reader/(\d+)\.html$", path, 1))
        .or_else(|| {
            host_kit::regex_find(
                r"^/(?:doujinshi|manga|cg|gamecg|artistcg|imageset)/[^/]+-(\d+)\.html$",
                path,
                1,
            )
        })
}

fn extract_page_fragment(url: &str) -> u32 {
    url.split_once('#')
        .and_then(|(_, frag)| frag.trim().parse::<u32>().ok())
        .filter(|&n| n > 0)
        .unwrap_or(1)
}

fn parse_galleryinfo_json(script: &str) -> Result<String, PluginError> {
    let trimmed = script.trim();
    let json = if let Some(rest) = host_kit::regex_find(r"^var\s+galleryinfo\s*=\s*([\s\S]+?)\s*;?\s*$", trimmed, 1) {
        rest.trim().trim_end_matches(';').trim().to_string()
    } else if trimmed.starts_with('{') {
        trimmed.trim_end_matches(';').trim().to_string()
    } else {
        return Err(parse_error("Hitomi galleryinfo format unrecognized"));
    };
    Ok(json)
}

fn bucket_from_hash(hash: &str) -> Option<u32> {
    if hash.len() < 3 || !hash.bytes().all(|b| b.is_ascii_hexdigit()) {
        return None;
    }
    let tail = &hash[hash.len() - 3..];
    let b = tail.as_bytes();
    let reordered = format!("{}{}{}", b[2] as char, b[0] as char, b[1] as char);
    u32::from_str_radix(&reordered, 16).ok()
}

fn image_url_for_hash(hash: &str, prefix: &str, default_server: u32) -> Option<String> {
    let bucket = bucket_from_hash(hash)?;
    let server = 1 + default_server;
    Some(format!(
        "https://w{server}.gold-usergeneratedcontent.net/{prefix}{bucket}/{hash}.webp"
    ))
}

fn thumb_url_for_hash(hash: &str, default_server: u32) -> Option<String> {
    if hash.len() < 3 || !hash.bytes().all(|b| b.is_ascii_hexdigit()) {
        return None;
    }
    let tail = &hash[hash.len() - 3..];
    let b = tail.as_bytes();
    let server_char = (b'a' + (default_server.min(25) as u8)) as char;
    Some(format!(
        "https://{server_char}tn.gold-usergeneratedcontent.net/webpbigtn/{}/{}{}/{hash}.webp",
        b[2] as char, b[0] as char, b[1] as char
    ))
}

fn parse_gg_defaults(script: &str) -> (String, u32) {
    let prefix = host_kit::regex_find(r#"\bb\s*:\s*['"]([0-9]+/)['"]"#, script, 1)
        .unwrap_or_else(|| "1/".to_string());
    let default_server = host_kit::regex_find(r"var\s+o\s*=\s*([01])\s*;", script, 1)
        .and_then(|v| v.parse::<u32>().ok())
        .unwrap_or(0);
    (prefix, default_server)
}

fn load_routing_defaults() -> (String, u32) {
    fetch_text(&format!("{CDN_BASE}/gg.js"), "api")
        .map(|s| parse_gg_defaults(&s))
        .unwrap_or_else(|_| ("1/".to_string(), 0))
}

fn parse_taxonomy(json: &str) -> (Vec<String>, Vec<String>) {
    let mut tags = Vec::new();
    let mut authors = Vec::new();
    for (arr_key, prop, ns, is_author) in [
        ("artists", "artist", "artist", true),
        ("groups", "group", "group", true),
        ("parodys", "parody", "series", false),
        ("characters", "character", "character", false),
        ("tags", "tag", "tag", false),
    ] {
        for entry in host_kit::json_get_array(json, arr_key) {
            let Some(name) = host_kit::json_get_string(&entry, prop)
                .map(|s| host_kit::clean_text(&s))
                .filter(|s| !s.is_empty())
            else {
                continue;
            };
            let final_ns = if arr_key == "tags" {
                if host_kit::json_get_string(&entry, "female").as_deref() == Some("1")
                    || host_kit::json_get_i64(&entry, "female") == Some(1)
                {
                    "female"
                } else if host_kit::json_get_string(&entry, "male").as_deref() == Some("1")
                    || host_kit::json_get_i64(&entry, "male") == Some(1)
                {
                    "male"
                } else {
                    ns
                }
            } else {
                ns
            };
            let slug = format!("{final_ns}:{}", name.replace(' ', "_"));
            if !tags.contains(&slug) {
                tags.push(slug);
            }
            if is_author && !authors.contains(&name) {
                authors.push(name);
            }
        }
    }
    (tags, authors)
}

fn fetch_gallery_card(gid: u32, default_server: u32) -> Result<MediaCard, PluginError> {
    let script = fetch_text(&format!("{CDN_BASE}/galleries/{gid}.js"), "api")?;
    let json = parse_galleryinfo_json(&script)?;
    let title = host_kit::json_get_string(&json, "title")
        .filter(|s| !s.trim().is_empty())
        .or_else(|| host_kit::json_get_string(&json, "japanese_title").filter(|s| !s.trim().is_empty()))
        .map(|s| host_kit::clean_text(&s))
        .unwrap_or_else(|| format!("Gallery {gid}"));
    let files = host_kit::json_get_array(&json, "files");
    let cover_url = files
        .first()
        .and_then(|f| host_kit::json_get_string(f, "hash"))
        .and_then(|h| thumb_url_for_hash(&h, default_server))
        .unwrap_or_default();
    let (tags, _) = parse_taxonomy(&json);
    let g_type = host_kit::json_get_string(&json, "type").unwrap_or_default();
    Ok(MediaCard {
        site_id: SITE_ID.to_string(),
        id: gid.to_string(),
        title,
        url: format!("{BASE_URL}/galleries/{gid}.html"),
        cover_url,
        kind: MediaKind::Comic,
        subtitle: (!g_type.is_empty()).then_some(g_type),
        duration_seconds: None,
        page_count: Some(files.len() as u32),
        tags,
        extra: Vec::new(),
    })
}

fn decode_nozomi_ids(bytes: &[u8]) -> Vec<u32> {
    bytes
        .chunks_exact(4)
        .filter_map(|c| {
            let id = u32::from_be_bytes([c[0], c[1], c[2], c[3]]);
            (id > 0).then_some(id)
        })
        .collect()
}

fn nozomi_url_for_request(req: &FeedRequest) -> String {
    let lang = match req.language.trim().to_ascii_lowercase().as_str() {
        "zh" | "zh-cn" | "zh-tw" | "chinese" => "chinese",
        "ja" | "jp" | "japanese" => "japanese",
        "en" | "english" => "english",
        _ => "all",
    };
    let section = req.section_id.trim().to_ascii_lowercase();
    match section.as_str() {
        "popular_today" => format!("{CDN_BASE}/popular/today-{lang}.nozomi"),
        "popular_week" => format!("{CDN_BASE}/popular/week-{lang}.nozomi"),
        "popular_month" => format!("{CDN_BASE}/popular/month-{lang}.nozomi"),
        "popular" => format!("{CDN_BASE}/popular/year-{lang}.nozomi"),
        "doujinshi" | "manga" | "artistcg" | "gamecg" | "imageset" => {
            format!("{CDN_BASE}/type/{section}-{lang}.nozomi")
        }
        _ => format!("{CDN_BASE}/index-{lang}.nozomi"),
    }
}

impl CoreGuest for HitomiPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "Hitomi".to_string(),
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
        let Some(gid) = extract_gallery_id(&raw_url) else {
            return Ok(None);
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Comic,
            target_id: gid.clone(),
            canonical_url: format!("{BASE_URL}/galleries/{gid}.html"),
        }))
    }
}

impl SourcesGuest for HitomiPlugin {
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
        let bytes = fetch_bytes(&nozomi_url_for_request(&req), "api")?;
        let ids = decode_nozomi_ids(&bytes);
        let cur = req.page.max(1);
        let start = ((cur - 1) as usize).saturating_mul(PAGE_SIZE);
        let slice = ids.get(start..).unwrap_or(&[]);
        let has_next = slice.len() > PAGE_SIZE;
        let (_, default_server) = load_routing_defaults();
        let items: Vec<MediaCard> = slice
            .iter()
            .take(PAGE_SIZE)
            .filter_map(|&gid| fetch_gallery_card(gid, default_server).ok())
            .collect();
        Ok(FeedPage {
            items,
            page: cur,
            has_next,
            next_cursor: has_next.then(|| (cur + 1).to_string()),
        })
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let q = req.query.as_deref().unwrap_or("").trim();
        if let Some((field, val)) = q.split_once(':') {
            let f = field.trim().to_ascii_lowercase();
            let v = val.trim().replace(' ', "_");
            if matches!(f.as_str(), "artist" | "group" | "series" | "character" | "tag" | "type") {
                let lang = match req.language.trim().to_ascii_lowercase().as_str() {
                    "zh" | "zh-cn" | "zh-tw" | "chinese" => "chinese",
                    "ja" | "jp" | "japanese" => "japanese",
                    "en" | "english" => "english",
                    _ => "all",
                };
                let url = format!("{CDN_BASE}/{f}/{v}-{lang}.nozomi");
                let bytes = fetch_bytes(&url, "api")?;
                let ids = decode_nozomi_ids(&bytes);
                let cur = req.page.max(1);
                let start = ((cur - 1) as usize).saturating_mul(PAGE_SIZE);
                let slice = ids.get(start..).unwrap_or(&[]);
                let has_next = slice.len() > PAGE_SIZE;
                let (_, default_server) = load_routing_defaults();
                let items = slice
                    .iter()
                    .take(PAGE_SIZE)
                    .filter_map(|&gid| fetch_gallery_card(gid, default_server).ok())
                    .collect();
                return Ok(FeedPage {
                    items,
                    page: cur,
                    has_next,
                    next_cursor: has_next.then(|| (cur + 1).to_string()),
                });
            }
        }
        Self::load_feed(req)
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let gid = extract_gallery_id(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid Hitomi gallery URL: {url}"),
            retry_after_secs: None,
        })?;
        let script = fetch_text(&format!("{CDN_BASE}/galleries/{gid}.js"), "api")?;
        let json = parse_galleryinfo_json(&script)?;
        if host_kit::json_get_i64(&json, "blocked") == Some(1) {
            return Err(PluginError {
                code: PluginErrorCode::AuthRequired,
                detail: "Hitomi gallery is blocked".to_string(),
                retry_after_secs: None,
            });
        }
        let title = host_kit::json_get_string(&json, "title")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| host_kit::json_get_string(&json, "japanese_title").filter(|s| !s.trim().is_empty()))
            .map(|s| host_kit::clean_text(&s))
            .unwrap_or_else(|| format!("Gallery {gid}"));
        let jp_title = host_kit::json_get_string(&json, "japanese_title").unwrap_or_default();
        let files = host_kit::json_get_array(&json, "files");
        if files.is_empty() {
            return Err(parse_error("Hitomi gallery has no files"));
        }
        let (_, default_server) = load_routing_defaults();
        let pages: Vec<GalleryPageRef> = files
            .iter()
            .enumerate()
            .filter_map(|(i, f)| {
                let hash = host_kit::json_get_string(f, "hash")?;
                let page_num = (i + 1) as u32;
                Some(GalleryPageRef {
                    index: page_num,
                    page_url: format!("{BASE_URL}/reader/{gid}.html#{page_num}"),
                    thumbnail_url: thumb_url_for_hash(&hash, default_server),
                })
            })
            .collect();
        let cover_url = pages
            .first()
            .and_then(|p| p.thumbnail_url.clone())
            .unwrap_or_default();
        let (tags, authors) = parse_taxonomy(&json);
        let total_pages = pages.len() as u32;
        Ok(GalleryDetail {
            item: MediaCard {
                site_id: SITE_ID.to_string(),
                id: gid.clone(),
                title,
                url: format!("{BASE_URL}/galleries/{gid}.html"),
                cover_url,
                kind: MediaKind::Comic,
                subtitle: host_kit::json_get_string(&json, "type"),
                duration_seconds: None,
                page_count: Some(total_pages),
                tags,
                extra: Vec::new(),
            },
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
        let gid = extract_gallery_id(&page_url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid Hitomi reader URL: {page_url}"),
            retry_after_secs: None,
        })?;
        let page_num = extract_page_fragment(&page_url);
        let script = fetch_text(&format!("{CDN_BASE}/galleries/{gid}.js"), "api")?;
        let json = parse_galleryinfo_json(&script)?;
        let files = host_kit::json_get_array(&json, "files");
        let file = files
            .get(page_num.saturating_sub(1) as usize)
            .ok_or_else(|| parse_error(format!("Hitomi page {page_num} out of range")))?;
        let hash = host_kit::json_get_string(file, "hash")
            .ok_or_else(|| parse_error("Hitomi file missing hash"))?;
        let (prefix, default_server) = load_routing_defaults();
        let image_url = image_url_for_hash(&hash, &prefix, default_server)
            .ok_or_else(|| parse_error("Invalid Hitomi image hash"))?;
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

impl AuthGuest for HitomiPlugin {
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

impl MediaGuest for HitomiPlugin {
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

raven_shared_kit::export_raven_plugin!(HitomiPlugin with_types_in raven_shared_kit);
