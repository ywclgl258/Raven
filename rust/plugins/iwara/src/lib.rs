use std::collections::HashSet;

use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::raven_shared_engine::video::parse_quality_height;
use raven_shared_kit::raven_shared_engine::{KitOps, ParsedCard, ParsedStream};
use raven_shared_kit::{
    host_matches, http_get_text, http_post_json, into_wit_media_card, into_wit_video_stream,
    parse_error, referer_header, session_get, session_put, unsupported_error,
    url_encode_component, url_path, AuthMode, AuthSessionInfo, CapabilityFlags, CommentItem,
    CommentPage, DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo, HomeFeed,
    HomeSection, KvPair, MediaCard, MediaKind, NovelChapterContent, NovelDetail, PacingPolicy,
    PluginError, PluginErrorCode, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice,
    UnwrappedMedia, VideoDetail, WitHostKit,
};

const SITE_ID: &str = "iwara";
const BASE_URL: &str = "https://www.iwara.tv";
const API_BASE: &str = "https://api.iwara.tv";
const IMAGE_CDN: &str = "https://i.iwara.tv";
const DEFAULT_SALT: &str = "mSvL05GfEmeEmsEYfGCnVpEjYgTJraJN";
const ALLOWED_HOSTS: &[&str] = &["www.iwara.tv", "iwara.tv", "api.iwara.tv"];
const MEDIA_HOSTS: &[&str] = &["iwara.tv", "i.iwara.tv", "files.iwara.tv", "filesq.iwara.tv"];
const PAGE_LIMIT: u32 = 20;
const SECRET_JWT: &str = "iwara_jwt";
const SECRET_USER: &str = "iwara_user";

struct IwaraPlugin;

fn auth_headers(extra: &[(&str, &str)]) -> Vec<KvPair> {
    let mut headers = referer_header(BASE_URL);
    if let Some(tok) = session_get(SECRET_JWT).filter(|s| !s.trim().is_empty()) {
        headers.push(KvPair {
            key: "Authorization".to_string(),
            value: format!("Bearer {}", tok.trim()),
        });
    }
    for (k, v) in extra {
        headers.push(KvPair {
            key: (*k).to_string(),
            value: (*v).to_string(),
        });
    }
    headers
}

fn sha1_hex(input: &str) -> String {
    let mut msg = input.as_bytes().to_vec();
    let bit_len = (msg.len() as u64).wrapping_mul(8);
    msg.push(0x80);
    while (msg.len() % 64) != 56 {
        msg.push(0);
    }
    msg.extend_from_slice(&bit_len.to_be_bytes());

    let mut h: [u32; 5] = [
        0x67452301, 0xEFCDAB89, 0x98BADCFE, 0x10325476, 0xC3D2E1F0,
    ];
    for chunk in msg.chunks_exact(64) {
        let mut w = [0u32; 80];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([
                chunk[i * 4],
                chunk[i * 4 + 1],
                chunk[i * 4 + 2],
                chunk[i * 4 + 3],
            ]);
        }
        for i in 16..80 {
            w[i] = (w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]).rotate_left(1);
        }
        let [mut a, mut b, mut c, mut d, mut e] = h;
        for (i, &wi) in w.iter().enumerate() {
            let (f, k) = match i {
                0..=19 => ((b & c) | ((!b) & d), 0x5A827999u32),
                20..=39 => (b ^ c ^ d, 0x6ED9EBA1u32),
                40..=59 => ((b & c) | (b & d) | (c & d), 0x8F1BBCDCu32),
                _ => (b ^ c ^ d, 0xCA62C1D6u32),
            };
            let temp = a
                .rotate_left(5)
                .wrapping_add(f)
                .wrapping_add(e)
                .wrapping_add(k)
                .wrapping_add(wi);
            e = d;
            d = c;
            c = b.rotate_left(30);
            b = a;
            a = temp;
        }
        h[0] = h[0].wrapping_add(a);
        h[1] = h[1].wrapping_add(b);
        h[2] = h[2].wrapping_add(c);
        h[3] = h[3].wrapping_add(d);
        h[4] = h[4].wrapping_add(e);
    }
    let mut out = String::with_capacity(40);
    for word in h {
        out.push_str(&format!("{word:08x}"));
    }
    out
}

fn build_x_version(file_url: &str) -> Option<String> {
    let path = url_path(file_url);
    let file_id = path.trim_end_matches('/').rsplit('/').next().filter(|s| !s.is_empty())?;
    let query = file_url.split_once('?')?.1.split('#').next().unwrap_or("");
    let expires = query.split('&').find_map(|p| {
        let (k, v) = p.split_once('=')?;
        (k == "expires" && !v.is_empty() && v.bytes().all(|b| b.is_ascii_digit())).then_some(v)
    })?;
    Some(sha1_hex(&format!("{file_id}_{expires}_{DEFAULT_SALT}")))
}

fn extract_media_id(raw_url: &str, segment: &str) -> Option<String> {
    if !host_matches(raw_url, ALLOWED_HOSTS) {
        return None;
    }
    let path = url_path(raw_url);
    let parts: Vec<&str> = path.trim_matches('/').split('/').collect();
    if parts.len() >= 2 && parts[0].eq_ignore_ascii_case(segment) {
        let id = parts[1];
        if !id.is_empty()
            && id
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
        {
            return Some(id.to_string());
        }
    }
    None
}

fn parse_video_card(kit: &dyn KitOps, obj: &str) -> Option<MediaCard> {
    let id = kit.json_get_string(obj, "id").filter(|s| !s.is_empty())?;
    let title = kit
        .json_get_string(obj, "title")
        .map(|s| kit.clean_text(&s))
        .filter(|s| !s.is_empty())?;
    let slug = kit.json_get_string(obj, "slug").unwrap_or_default();
    let url = if slug.is_empty() {
        format!("{BASE_URL}/video/{id}")
    } else {
        format!("{BASE_URL}/video/{id}/{}", host_kit::encode_path_segment(&slug))
    };

    let cover_url = match (
        kit.json_get_string(obj, "customThumbnail.id").filter(|s| !s.is_empty()),
        kit.json_get_string(obj, "customThumbnail.name").filter(|s| !s.is_empty()),
    ) {
        (Some(cid), Some(cname)) => format!("{IMAGE_CDN}/image/thumbnail/{cid}/{cname}"),
        _ => kit
            .json_get_string(obj, "file.id")
            .filter(|s| !s.is_empty())
            .map(|fid| {
                let idx = kit.json_get_i64(obj, "thumbnail").unwrap_or(0).max(0);
                format!("{IMAGE_CDN}/image/thumbnail/{fid}/thumbnail-{idx:02}.jpg")
            })
            .unwrap_or_default(),
    };

    let duration_seconds = kit
        .json_get_i64(obj, "file.duration")
        .filter(|&d| d > 0)
        .map(|d| d as u32);
    let author = kit
        .json_get_string(obj, "user.name")
        .filter(|s| !s.is_empty())
        .or_else(|| kit.json_get_string(obj, "user.username").filter(|s| !s.is_empty()));
    let tags: Vec<String> = kit
        .json_get_array(obj, "tags")
        .into_iter()
        .filter_map(|t| kit.json_get_string(&t, "id").filter(|s| !s.is_empty()))
        .collect();

    Some(into_wit_media_card(
        ParsedCard {
            site_id: SITE_ID.to_string(),
            id,
            title,
            url,
            cover_url,
            subtitle: author,
            duration_seconds,
            page_count: None,
            tags,
        },
        MediaKind::Video,
    ))
}

fn build_feed_url(req: &FeedRequest) -> String {
    let page_idx = req.page.max(1).saturating_sub(1);
    let section = req.section_id.trim();
    let query = req.query.as_deref().map(str::trim).unwrap_or("");
    let scope = req
        .filters
        .iter()
        .find(|kv| kv.key.eq_ignore_ascii_case("scope"))
        .map(|kv| kv.value.trim().to_ascii_lowercase())
        .unwrap_or_default();

    match section {
        "subscriptions" => return format!("{API_BASE}/subscriptions/videos?page={page_idx}&limit={PAGE_LIMIT}"),
        "favorites" => return format!("{API_BASE}/favorites/videos?page={page_idx}&limit={PAGE_LIMIT}"),
        _ => {}
    }

    let is_search = scope != "tag" && scope != "author" && !query.is_empty();
    let endpoint = if is_search { "search" } else { "videos" };
    let mut params = vec![
        ("page".to_string(), page_idx.to_string()),
        ("limit".to_string(), PAGE_LIMIT.to_string()),
    ];
    if is_search {
        params.push(("type".to_string(), "videos".to_string()));
        params.push(("query".to_string(), query.to_string()));
    } else if scope == "tag" && !query.is_empty() {
        params.push(("tags".to_string(), query.to_string()));
    } else if scope == "author" && !query.is_empty() {
        params.push(("user".to_string(), query.to_string()));
    }

    let sort_api = match if !section.is_empty() && section != "latest" {
        section
    } else {
        req.sort.as_str()
    }
    .trim()
    .to_ascii_lowercase()
    .as_str()
    {
        "trending" => Some("trending"),
        "popular" => Some("popularity"),
        "views" => Some("views"),
        "likes" | "liked" | "rating" => Some("likes"),
        "newest" | "recent" | "latest" => Some("date"),
        _ if !is_search => Some("date"),
        _ => None,
    };
    if let Some(s) = sort_api {
        params.push(("sort".to_string(), s.to_string()));
    }

    let qs = params
        .into_iter()
        .map(|(k, v)| format!("{}={}", url_encode_component(&k), url_encode_component(&v)))
        .collect::<Vec<_>>()
        .join("&");
    format!("{API_BASE}/{endpoint}?{qs}")
}

fn run_feed(req: &FeedRequest) -> Result<FeedPage, PluginError> {
    let kit = WitHostKit;
    let url = build_feed_url(req);
    let body = http_get_text(&url, auth_headers(&[]), "api")?;
    let page = req.page.max(1);
    let rows = kit.json_get_array(&body, "results");
    let mut seen = HashSet::new();
    let mut items = Vec::with_capacity(rows.len());
    for row in rows {
        let nested = kit
            .js_extract_brace_object(&row, "\"video\"")
            .filter(|s| s.contains("\"id\""))
            .unwrap_or(row);
        if let Some(card) = parse_video_card(&kit, &nested) {
            if seen.insert(card.id.clone()) {
                items.push(card);
            }
        }
    }
    let count = kit.json_get_i64(&body, "count").unwrap_or(0).max(0) as u64;
    let limit = kit.json_get_i64(&body, "limit").unwrap_or(PAGE_LIMIT as i64).max(1) as u64;
    let has_next = (page as u64) * limit < count;
    Ok(FeedPage {
        items,
        page,
        has_next,
        next_cursor: has_next.then(|| page.saturating_add(1).to_string()),
    })
}

fn parse_sources(kit: &dyn KitOps, sources_json: &str, original_h: u32, download: bool) -> Vec<ParsedStream> {
    let rows = kit.json_get_array(sources_json, "");
    let mut streams = Vec::new();
    let mut seen = HashSet::new();
    for src_obj in rows {
        let name = kit.json_get_string(&src_obj, "name").unwrap_or_default();
        if name.eq_ignore_ascii_case("preview") {
            continue;
        }
        let is_source = name.eq_ignore_ascii_case("Source");
        let height = if is_source {
            (original_h > 0).then_some(original_h)
        } else {
            parse_quality_height(&name)
        };
        let dl_url = if download {
            kit.json_get_string(&src_obj, "src.download").unwrap_or_default()
        } else {
            String::new()
        };
        let raw = if !dl_url.is_empty() {
            dl_url
        } else {
            kit.json_get_string(&src_obj, "src.view").unwrap_or_default()
        };
        let trimmed = raw.trim();
        if trimmed.is_empty() {
            continue;
        }
        let normalized = if trimmed.starts_with("//") {
            format!("https:{trimmed}")
        } else {
            trimmed.to_string()
        };
        if !normalized.starts_with("https://") && !normalized.starts_with("http://") {
            continue;
        }
        if !seen.insert(normalized.clone()) {
            continue;
        }
        let is_hls = normalized
            .split('?')
            .next()
            .unwrap_or(&normalized)
            .to_ascii_lowercase()
            .ends_with(".m3u8");
        let label = if is_source {
            height.map(|h| format!("{h}p 原画")).unwrap_or_else(|| "原画".to_string())
        } else {
            height.map(|h| format!("{h}p")).unwrap_or(name)
        };
        streams.push(ParsedStream {
            label,
            url: normalized,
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
    streams.sort_by(|a, b| b.quality_height.unwrap_or(u32::MAX).cmp(&a.quality_height.unwrap_or(u32::MAX)));
    streams
}

fn parse_comments_json(kit: &dyn KitOps, body: &str) -> Vec<CommentItem> {
    kit.json_get_array(body, "results")
        .into_iter()
        .enumerate()
        .filter_map(|(idx, c)| {
            let text = kit
                .json_get_string(&c, "body")
                .map(|s| kit.clean_text(&s))
                .filter(|s| !s.is_empty())?;
            let author = kit
                .json_get_string(&c, "user.name")
                .filter(|s| !s.is_empty())
                .or_else(|| kit.json_get_string(&c, "user.username").filter(|s| !s.is_empty()))
                .unwrap_or_else(|| "User".to_string());
            let created_label = kit
                .json_get_string(&c, "createdAt")
                .map(|s| s.split('T').next().unwrap_or("").to_string())
                .unwrap_or_default();
            let id = kit
                .json_get_string(&c, "id")
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| format!("iwara-c-{idx}"));
            Some(CommentItem {
                id,
                author,
                body: text,
                created_label,
                likes: 0,
                parent_id: None,
            })
        })
        .collect()
}

impl CoreGuest for IwaraPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "Iwara".to_string(),
            primary_kind: MediaKind::Video,
            supported_kinds: vec![MediaKind::Video, MediaKind::Photo],
            version: "1.0.0".to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: ALLOWED_HOSTS.iter().map(|s| (*s).to_string()).collect(),
            media_hosts: MEDIA_HOSTS.iter().map(|s| (*s).to_string()).collect(),
            account_bucket: SITE_ID.to_string(),
            capabilities: CapabilityFlags {
                feed: true,
                video: true,
                gallery: false,
                novel: false,
                search: true,
                directory: false,
                series: false,
                comments: true,
                auth: true,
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
        if let Some(id) = extract_media_id(&raw_url, "video") {
            return Ok(Some(ResolvedLink {
                site_id: SITE_ID.to_string(),
                kind: MediaKind::Video,
                target_id: id.clone(),
                canonical_url: format!("{BASE_URL}/video/{id}"),
            }));
        }
        if let Some(id) = extract_media_id(&raw_url, "image") {
            return Ok(Some(ResolvedLink {
                site_id: SITE_ID.to_string(),
                kind: MediaKind::Photo,
                target_id: id.clone(),
                canonical_url: format!("{BASE_URL}/image/{id}"),
            }));
        }
        Ok(None)
    }
}

impl SourcesGuest for IwaraPlugin {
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
            title: "最新上传".to_string(),
            items: latest.items,
        }];
        if let Ok(trending) = run_feed(&FeedRequest {
            section_id: "trending".to_string(),
            query: None,
            sort: "trending".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        }) {
            if !trending.items.is_empty() {
                sections.push(HomeSection {
                    id: "trending".to_string(),
                    title: "趋势榜".to_string(),
                    items: trending.items,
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
        let id = extract_media_id(&url, "video")
            .ok_or_else(|| parse_error("Invalid Iwara video URL"))?;
        let endpoint = format!("{API_BASE}/video/{id}");
        let meta = http_get_text(&endpoint, auth_headers(&[]), "api")?;
        let item = parse_video_card(&kit, &meta)
            .ok_or_else(|| parse_error("Iwara detail missing video metadata"))?;
        let file_url = kit
            .json_get_string(&meta, "fileUrl")
            .filter(|s| !s.trim().is_empty())
            .ok_or_else(|| {
                if host_kit::json_get_bool(&meta, "private") == Some(true) {
                    PluginError {
                        code: PluginErrorCode::AuthRequired,
                        detail: "Iwara video requires authentication".to_string(),
                        retry_after_secs: None,
                    }
                } else {
                    parse_error("Iwara video missing fileUrl")
                }
            })?;

        let sig = build_x_version(&file_url).unwrap_or_default();
        let source_headers = if sig.is_empty() {
            auth_headers(&[])
        } else {
            auth_headers(&[("X-Version", &sig)])
        };
        let sources_body = http_get_text(&file_url, source_headers, "api")?;
        let original_h = kit.json_get_i64(&meta, "file.height").unwrap_or(0).max(0) as u32;
        let headers = referer_header(BASE_URL);
        let streams: Vec<_> = parse_sources(&kit, &sources_body, original_h, false)
            .into_iter()
            .map(|s| into_wit_video_stream(s, headers.clone()))
            .collect();
        if streams.is_empty() {
            return Err(parse_error("Iwara returned no playable video sources"));
        }
        let download_streams: Vec<_> = parse_sources(&kit, &sources_body, original_h, true)
            .into_iter()
            .map(|s| into_wit_video_stream(s, headers.clone()))
            .collect();
        let description = kit.json_get_string(&meta, "body").unwrap_or_default();
        let authors = item.subtitle.clone().into_iter().collect();

        let related = http_get_text(&format!("{endpoint}/related"), auth_headers(&[]), "api")
            .ok()
            .map(|rel_body| {
                kit.json_get_array(&rel_body, "results")
                    .into_iter()
                    .filter_map(|r| parse_video_card(&kit, &r))
                    .filter(|c| c.id != id)
                    .collect::<Vec<_>>()
            })
            .unwrap_or_default();

        Ok(VideoDetail {
            item,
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

    fn load_directory(_scope: String, _page: u32) -> Result<DirectoryPage, PluginError> {
        Err(unsupported_error("load-directory"))
    }

    fn load_series(_url: String) -> Result<SeriesDetail, PluginError> {
        Err(unsupported_error("load-series"))
    }

    fn load_comments(target_id: String, page: u32) -> Result<CommentPage, PluginError> {
        let kit = WitHostKit;
        let page = page.max(1);
        let id = extract_media_id(&target_id, "video").unwrap_or_else(|| target_id.trim().to_string());
        if id.is_empty() {
            return Ok(CommentPage {
                comments: Vec::new(),
                page,
                has_next: false,
            });
        }
        let url = format!("{API_BASE}/video/{id}/comments?limit=12&page={}", page - 1);
        let body = http_get_text(&url, auth_headers(&[]), "api")?;
        let comments = parse_comments_json(&kit, &body);
        let count = kit.json_get_i64(&body, "count").unwrap_or(0).max(0) as u64;
        let has_next = (page as u64) * 12 < count;
        Ok(CommentPage {
            comments,
            page,
            has_next,
        })
    }
}

impl AuthGuest for IwaraPlugin {
    fn get_auth_mode() -> AuthMode {
        AuthMode::Jwt
    }

    fn default_cookies(_host: String) -> Vec<KvPair> {
        Vec::new()
    }

    fn validate_session() -> Result<AuthSessionInfo, PluginError> {
        let tok = session_get(SECRET_JWT).filter(|s| !s.trim().is_empty());
        Ok(AuthSessionInfo {
            logged_in: tok.is_some(),
            account_label: tok.and_then(|_| session_get(SECRET_USER)),
            expires_at_ms: None,
        })
    }

    fn login_with_credentials(
        username: String,
        password: String,
    ) -> Result<AuthSessionInfo, PluginError> {
        let esc_user = username.replace('\\', "\\\\").replace('"', "\\\"");
        let esc_pass = password.replace('\\', "\\\\").replace('"', "\\\"");
        let payload = format!(r#"{{"email":"{esc_user}","password":"{esc_pass}"}}"#);
        let resp = http_post_json(
            &format!("{API_BASE}/user/login"),
            &payload,
            referer_header(BASE_URL),
            "api",
        )?;
        let kit = WitHostKit;
        let token = kit
            .json_get_string(&resp, "token")
            .filter(|s| !s.is_empty())
            .ok_or_else(|| PluginError {
                code: PluginErrorCode::AuthRequired,
                detail: "Iwara login did not return a JWT token".to_string(),
                retry_after_secs: None,
            })?;
        session_put(SECRET_JWT, &token)?;
        session_put(SECRET_USER, &username)?;
        Ok(AuthSessionInfo {
            logged_in: true,
            account_label: Some(username),
            expires_at_ms: None,
        })
    }
}

impl MediaGuest for IwaraPlugin {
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

raven_shared_kit::export_raven_plugin!(IwaraPlugin with_types_in raven_shared_kit);
