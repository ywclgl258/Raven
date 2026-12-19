use std::collections::HashSet;

use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::raven_shared_engine::video::{
    extract_stream_urls_from_html_or_packed, looks_like_png_wrapped_media, parse_duration_seconds,
};
use raven_shared_kit::raven_shared_engine::{KitOps, ParsedCard, ParsedStream};
use raven_shared_kit::{
    host_matches, http_get_text, into_wit_media_card, into_wit_video_stream, parse_error,
    referer_header, unsupported_error, url_encode_component, url_path, AuthMode, AuthSessionInfo,
    CapabilityFlags, CommentPage, DirectoryPage, FeedPage, FeedRequest, GalleryDetail,
    GalleryPageInfo, HomeFeed, HomeSection, KvPair, MediaCard, MediaKind, NovelChapterContent,
    NovelDetail, PacingPolicy, PluginError, PluginErrorCode, ResolvedLink, SeriesDetail,
    SiteDescriptor, StripSlice, UnwrappedMedia, VideoDetail, WitHostKit,
};

const SITE_ID: &str = "rouvideo";
const BASE_URL: &str = "https://rou.video";
const ALLOWED_HOSTS: &[&str] = &["rou.video", "www.rou.video"];
const PNG_MAGIC_LEN: usize = 8;
const VIDEO_PATH_RE: &str = r"^/v/([A-Za-z0-9_-]+)$";
const PAGE_PARAM_RE: &str = r"[?&]page=(\d+)";
const EV_RE: &str = r#"\{d:"([A-Za-z0-9+/=]{20,})",k:(\d+)\}"#;

struct RouvideoPlugin;

fn canonical_video_url(raw: &str) -> Option<(String, String)> {
    let candidate = if raw.starts_with('/') {
        format!("{BASE_URL}{raw}")
    } else {
        raw.trim().to_string()
    };
    if !host_matches(&candidate, ALLOWED_HOSTS) {
        return None;
    }
    let path = url_path(&candidate).trim_end_matches('/');
    let id = path.strip_prefix("/v/")?;
    if id.is_empty()
        || !id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
    {
        return None;
    }
    Some((id.to_string(), format!("{BASE_URL}/v/{id}")))
}

fn append_page(url: &str, page: u32) -> String {
    if page <= 1 {
        return url.to_string();
    }
    let sep = if url.contains('?') { '&' } else { '?' };
    format!("{url}{sep}page={page}")
}

fn build_feed_url(req: &FeedRequest) -> String {
    let page = req.page.max(1);
    let query = req.query.as_deref().map(str::trim).unwrap_or("");
    let section = req.section_id.trim();
    let scope = req
        .filters
        .iter()
        .find(|kv| kv.key.eq_ignore_ascii_case("scope"))
        .map(|kv| kv.value.trim().to_ascii_lowercase())
        .unwrap_or_default();

    if !query.is_empty() {
        return if scope == "tag" {
            append_page(&format!("{BASE_URL}/v?tag={}", url_encode_component(query)), page)
        } else {
            append_page(&format!("{BASE_URL}/search?q={}", url_encode_component(query)), page)
        };
    }
    let route = if section.is_empty() { "home" } else { section.trim_matches('/') };
    append_page(&format!("{BASE_URL}/{route}"), page)
}

fn parse_cards(kit: &dyn KitOps, html: &str, exclude_id: Option<&str>) -> Vec<MediaCard> {
    let anchors = kit.html_select_html(html, "a[href^='/v/']");
    let mut seen = HashSet::new();
    let mut items = Vec::with_capacity(anchors.len());
    for anchor in anchors {
        let Some(href) = kit.html_select_first_attr(&anchor, "a", "href") else {
            continue;
        };
        let Some((id, canonical)) = canonical_video_url(&href) else {
            continue;
        };
        if exclude_id == Some(id.as_str()) || !seen.insert(id.clone()) {
            continue;
        }
        let title = kit
            .html_select_first_text(&anchor, "h3")
            .filter(|s| !s.is_empty())
            .or_else(|| kit.html_select_first_attr(&anchor, "img", "alt").map(|s| kit.clean_text(&s)))
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        let thumb = kit
            .html_select_first_attr(&anchor, "img", "src")
            .or_else(|| kit.html_select_first_attr(&anchor, "img", "data-src"))
            .unwrap_or_default();
        let cover_url = kit.resolve_url(BASE_URL, &thumb).unwrap_or_default();
        let duration_seconds = kit
            .html_select_text(&anchor, "span")
            .into_iter()
            .find_map(|s| parse_duration_seconds(&s));
        items.push(into_wit_media_card(
            ParsedCard {
                site_id: SITE_ID.to_string(),
                id,
                title,
                url: canonical,
                cover_url,
                subtitle: None,
                duration_seconds,
                page_count: None,
                tags: Vec::new(),
            },
            MediaKind::Video,
        ));
    }
    items
}

fn parse_has_next(kit: &dyn KitOps, html: &str, current_page: u32) -> bool {
    kit.html_select_attr(html, r#"a[href*="page="]"#, "href")
        .into_iter()
        .filter_map(|h| kit.regex_find(PAGE_PARAM_RE, &h, 1))
        .filter_map(|s| s.parse::<u32>().ok())
        .max()
        .is_some_and(|last| current_page < last)
}

fn decode_ev_payload(kit: &dyn KitOps, html: &str) -> Option<String> {
    let encoded = kit.regex_find(EV_RE, html, 1)?;
    let offset: u8 = kit.regex_find(EV_RE, html, 2)?.parse::<u32>().ok()? as u8;
    let bytes = host_kit::base64_decode(&encoded)?;
    let decoded: Vec<u8> = bytes.into_iter().map(|b| b.wrapping_sub(offset)).collect();
    String::from_utf8(decoded).ok()
}

fn sniff_content_type(bytes: &[u8]) -> Option<String> {
    let trimmed = if bytes.len() >= 3 && bytes[0] == 0xEF && bytes[1] == 0xBB && bytes[2] == 0xBF {
        &bytes[3..]
    } else {
        bytes
    };
    if trimmed.starts_with(b"#EXTM3U") {
        return Some("application/vnd.apple.mpegurl".to_string());
    }
    if trimmed.len() >= 188 && trimmed[0] == 0x47 && (trimmed.len() < 189 || trimmed[188] == 0x47) {
        return Some("video/mp2t".to_string());
    }
    if trimmed.len() >= 8 && &trimmed[4..8] == b"ftyp" {
        return Some("video/mp4".to_string());
    }
    Some("application/octet-stream".to_string())
}

fn unwrap_png_media(payload: &[u8]) -> Result<UnwrappedMedia, PluginError> {
    if !looks_like_png_wrapped_media(payload) {
        return Err(parse_error("Payload does not start with PNG signature"));
    }
    let mut index = PNG_MAGIC_LEN;
    while index + 8 <= payload.len() {
        let len_bytes = [
            payload[index],
            payload[index + 1],
            payload[index + 2],
            payload[index + 3],
        ];
        let chunk_len = u32::from_be_bytes(len_bytes) as usize;
        let chunk_type = &payload[index + 4..index + 8];
        let data_start = index + 8;
        let Some(data_end) = data_start.checked_add(chunk_len) else {
            return Err(parse_error("PNG chunk length overflow"));
        };
        let Some(chunk_end) = data_end.checked_add(4) else {
            return Err(parse_error("PNG chunk CRC overflow"));
        };
        if chunk_end > payload.len() {
            return Err(parse_error("Truncated PNG chunk"));
        }
        if chunk_type == b"roUd" && chunk_len > 1 {
            let flag = payload[data_start];
            if flag & 1 == 0 {
                let inner = payload[data_start + 1..data_end].to_vec();
                let content_type = sniff_content_type(&inner);
                return Ok(UnwrappedMedia {
                    payload: inner,
                    content_type,
                });
            }
        }
        if chunk_type == b"IEND" {
            if chunk_end < payload.len() {
                let trailing = payload[chunk_end..].to_vec();
                let content_type = sniff_content_type(&trailing);
                return Ok(UnwrappedMedia {
                    payload: trailing,
                    content_type,
                });
            }
            return Err(parse_error("PNG container has no trailing media payload or raw roUd chunk"));
        }
        index = chunk_end;
    }
    Err(parse_error("PNG container missing IEND chunk"))
}

fn run_feed(req: &FeedRequest) -> Result<FeedPage, PluginError> {
    let kit = WitHostKit;
    let url = build_feed_url(req);
    let html = http_get_text(&url, referer_header(BASE_URL), "page")?;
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

impl CoreGuest for RouvideoPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "RouVideo".to_string(),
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
                directory: false,
                series: false,
                comments: false,
                auth: false,
                media_unwrap: true,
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
        let Some((id, canonical)) = canonical_video_url(&raw_url) else {
            return Ok(None);
        };
        let kit = WitHostKit;
        if kit.regex_find(VIDEO_PATH_RE, url_path(&canonical), 1).is_none() {
            return Ok(None);
        }
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Video,
            target_id: id,
            canonical_url: canonical,
        }))
    }
}

impl SourcesGuest for RouvideoPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let home = run_feed(&FeedRequest {
            section_id: "home".to_string(),
            query: None,
            sort: "default".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        })?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "home".to_string(),
                title: "全部影片".to_string(),
                items: home.items,
            }],
            has_more: home.has_next,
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
        let (id, canonical) = canonical_video_url(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::HostNotAllowed,
            detail: "Invalid RouVideo URL".to_string(),
            retry_after_secs: None,
        })?;
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let mut parsed_streams: Vec<ParsedStream> = Vec::new();
        if let Some(ev_json) = decode_ev_payload(&kit, &html) {
            if let Some(video_url) = kit
                .json_get_string(&ev_json, "videoUrl")
                .or_else(|| kit.json_get_string(&ev_json, "video.videoUrl"))
                .and_then(|s| kit.resolve_url(BASE_URL, &s))
            {
                let is_hls = video_url.to_ascii_lowercase().contains(".m3u8")
                    || video_url.contains("/api/hls/");
                parsed_streams.push(ParsedStream {
                    label: if is_hls { "HLS".to_string() } else { "MP4".to_string() },
                    url: video_url,
                    quality_height: None,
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
        }
        if parsed_streams.is_empty() {
            parsed_streams = extract_stream_urls_from_html_or_packed(&kit, &html, BASE_URL);
        }
        if parsed_streams.is_empty() {
            return Err(parse_error("RouVideo detail has no playable streams"));
        }

        let headers = referer_header(BASE_URL);
        let streams = parsed_streams
            .into_iter()
            .map(|s| into_wit_video_stream(s, headers.clone()))
            .collect();
        let title = kit
            .html_select_first_text(&html, "h1")
            .filter(|s| !s.is_empty())
            .or_else(|| {
                kit.html_select_first_attr(&html, r#"meta[property="og:title"]"#, "content")
                    .map(|s| kit.clean_text(&s))
            })
            .unwrap_or_else(|| format!("Video {id}"));
        let cover_url = kit
            .html_select_first_attr(&html, r#"meta[property="og:image"]"#, "content")
            .and_then(|s| kit.resolve_url(BASE_URL, &s))
            .unwrap_or_default();
        let duration_seconds = kit
            .html_select_first_attr(&html, r#"meta[property="og:video:duration"]"#, "content")
            .and_then(|s| parse_duration_seconds(&s));
        let description = kit
            .html_select_first_attr(&html, r#"meta[property="og:description"]"#, "content")
            .map(|s| kit.clean_text(&s))
            .unwrap_or_default();
        let tags: Vec<String> = kit
            .html_select_text(&html, r#"a[href*="/v?tag="], a[href*="series?tag="], a[href^="/s/"]"#)
            .into_iter()
            .map(|s| kit.clean_text(&s))
            .filter(|s| !s.is_empty())
            .collect();
        let related = parse_cards(&kit, &html, Some(&id));

        Ok(VideoDetail {
            item: into_wit_media_card(
                ParsedCard {
                    site_id: SITE_ID.to_string(),
                    id,
                    title,
                    url: canonical,
                    cover_url,
                    subtitle: None,
                    duration_seconds,
                    page_count: None,
                    tags,
                },
                MediaKind::Video,
            ),
            description,
            authors: Vec::new(),
            streams,
            download_streams: Vec::new(),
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

    fn load_comments(_target_id: String, _page: u32) -> Result<CommentPage, PluginError> {
        Err(unsupported_error("load-comments"))
    }
}

impl AuthGuest for RouvideoPlugin {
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

impl MediaGuest for RouvideoPlugin {
    fn probe_media_bytes() -> u32 {
        PNG_MAGIC_LEN as u32
    }

    fn should_buffer_media(prefix: Vec<u8>, _content_length: Option<u64>) -> bool {
        looks_like_png_wrapped_media(&prefix)
    }

    fn unwrap_media(payload: Vec<u8>) -> Result<UnwrappedMedia, PluginError> {
        unwrap_png_media(&payload)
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

raven_shared_kit::export_raven_plugin!(RouvideoPlugin with_types_in raven_shared_kit);
