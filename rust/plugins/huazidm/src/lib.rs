use std::collections::HashSet;

use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::raven_shared_engine::{KitOps, ParsedCard, ParsedStream};
use raven_shared_kit::{
    host_matches, http_get_text, http_post_json, into_wit_media_card, into_wit_video_stream,
    parse_error, referer_header, unsupported_error, url_encode_component, url_path, AuthMode,
    AuthSessionInfo, CapabilityFlags, CommentPage, DirectoryPage, FeedPage, FeedRequest,
    GalleryDetail, GalleryPageInfo, HomeFeed, HomeSection, KvPair, MediaCard, MediaKind,
    NovelChapterContent, NovelDetail, PacingPolicy, PluginError, PluginErrorCode, ResolvedLink,
    SeriesDetail, SiteDescriptor, StripSlice, UnwrappedMedia, VideoDetail, WitHostKit,
};

const SITE_ID: &str = "huazidm";
const BASE_URL: &str = "https://www.huazidm.com";
const ALLOWED_HOSTS: &[&str] = &["www.huazidm.com", "huazidm.com"];
const PAGE_SIZE: u32 = 24;

struct HuaziPlugin;

#[derive(Clone)]
struct AnimeLink {
    series: String,
    source: String,
    ep: u32,
}

impl AnimeLink {
    fn id(&self) -> String {
        if self.source.is_empty() && self.ep == 1 {
            self.series.clone()
        } else {
            format!("{}:{}:{}", self.series, self.source, self.ep)
        }
    }

    fn url(&self) -> String {
        if self.source.is_empty() && self.ep == 1 {
            format!("{BASE_URL}/anime/{}", self.series)
        } else {
            format!(
                "{BASE_URL}/anime/{}?from={}&ep={}",
                self.series,
                url_encode_component(&self.source),
                self.ep
            )
        }
    }
}

fn parse_anime_link(raw_url: &str) -> Option<AnimeLink> {
    let candidate = if raw_url.starts_with('/') {
        format!("{BASE_URL}{raw_url}")
    } else {
        raw_url.trim().to_string()
    };
    if !host_matches(&candidate, ALLOWED_HOSTS) {
        return None;
    }
    let parts: Vec<&str> = url_path(&candidate)
        .trim_matches('/')
        .split('/')
        .filter(|s| !s.is_empty())
        .collect();
    if parts.len() != 2 || !matches!(parts[0], "anime" | "play" | "vod") {
        return None;
    }
    let series = parts[1];
    if series.is_empty() || !series.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    let query = candidate.split_once('?').map(|(_, q)| q.split('#').next().unwrap_or("")).unwrap_or("");
    let mut source = String::new();
    let mut ep: u32 = 1;
    for pair in query.split('&') {
        if let Some((k, v)) = pair.split_once('=') {
            if k == "from" {
                source = host_kit::decode_url_component(v);
            } else if k == "ep" {
                if let Ok(n) = v.parse::<u32>() {
                    if n > 0 {
                        ep = n;
                    }
                }
            }
        }
    }
    Some(AnimeLink {
        series: series.to_string(),
        source,
        ep,
    })
}

fn parse_card_json(kit: &dyn KitOps, obj: &str) -> Option<MediaCard> {
    let vod_id = kit.json_get_i64(obj, "vodId").filter(|&id| id > 0)?;
    let title = kit
        .json_get_string(obj, "vodName")
        .map(|s| kit.clean_text(&s))
        .filter(|s| !s.is_empty())?;
    let pic = kit
        .json_get_string(obj, "vodPic")
        .unwrap_or_default()
        .replace("http://", "https://");
    let cover_url = kit.resolve_url(BASE_URL, &pic).unwrap_or_default();
    let subtitle = kit
        .json_get_string(obj, "vodRemarks")
        .filter(|s| !s.trim().is_empty());
    let key = vod_id.to_string();
    Some(into_wit_media_card(
        ParsedCard {
            site_id: SITE_ID.to_string(),
            id: key.clone(),
            title,
            url: format!("{BASE_URL}/anime/{key}"),
            cover_url,
            subtitle,
            duration_seconds: None,
            page_count: None,
            tags: Vec::new(),
        },
        MediaKind::Video,
    ))
}

fn build_feed_url(req: &FeedRequest) -> String {
    let page = req.page.max(1);
    let query = req.query.as_deref().map(str::trim).unwrap_or("");
    if !query.is_empty() {
        return format!(
            "{BASE_URL}/api/catalog/query?q={}&page={page}&pageSize={PAGE_SIZE}",
            url_encode_component(query)
        );
    }
    let sec = req.section_id.trim();
    if !sec.is_empty() && sec.bytes().all(|b| b.is_ascii_digit()) {
        format!("{BASE_URL}/api/catalog/items?typeId={sec}&page={page}&pageSize={PAGE_SIZE}")
    } else {
        format!("{BASE_URL}/api/catalog/items?page={page}&pageSize={PAGE_SIZE}")
    }
}

fn run_feed(req: &FeedRequest) -> Result<FeedPage, PluginError> {
    let kit = WitHostKit;
    let body = http_get_text(&build_feed_url(req), referer_header(BASE_URL), "api")?;
    let page = req.page.max(1);
    let mut seen = HashSet::new();
    let mut items = Vec::new();
    for entry in kit.json_get_array(&body, "list") {
        if let Some(card) = parse_card_json(&kit, &entry) {
            if seen.insert(card.id.clone()) {
                items.push(card);
            }
        }
    }
    let total = kit.json_get_i64(&body, "total").unwrap_or(0).max(0) as u64;
    let size = kit.json_get_i64(&body, "pageSize").unwrap_or(PAGE_SIZE as i64).max(1) as u64;
    let has_next = (page as u64) * size < total;
    Ok(FeedPage {
        items,
        page,
        has_next,
        next_cursor: has_next.then(|| page.saturating_add(1).to_string()),
    })
}

impl CoreGuest for HuaziPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "花子动漫".to_string(),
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
        let Some(link) = parse_anime_link(&raw_url) else {
            return Ok(None);
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Video,
            target_id: link.id(),
            canonical_url: link.url(),
        }))
    }
}

impl SourcesGuest for HuaziPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let page = run_feed(&FeedRequest {
            section_id: "latest".to_string(),
            query: None,
            sort: "default".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        })?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "latest".to_string(),
                title: "最新更新".to_string(),
                items: page.items,
            }],
            has_more: page.has_next,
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
        let target = parse_anime_link(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::HostNotAllowed,
            detail: "Invalid HuaziDM anime URL".to_string(),
            retry_after_secs: None,
        })?;
        let item_body = http_get_text(
            &format!("{BASE_URL}/api/catalog/item/{}", target.series),
            referer_header(BASE_URL),
            "api",
        )?;
        let data = kit
            .js_extract_brace_object(&item_body, "\"data\"")
            .ok_or_else(|| parse_error("HuaziDM detail missing data object"))?;
        let base_item = parse_card_json(&kit, &data)
            .ok_or_else(|| parse_error("HuaziDM detail missing vod metadata"))?;
        let description = kit
            .json_get_string(&data, "vodContent")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| kit.json_get_string(&data, "vodBlurb"))
            .map(|s| kit.clean_text(&s))
            .unwrap_or_default();

        let mut related = Vec::new();
        let mut selected: Option<AnimeLink> = None;
        for src_obj in kit.json_get_array(&data, "playSources") {
            let code = kit.json_get_string(&src_obj, "sourceCode").unwrap_or_default();
            if code.is_empty() {
                continue;
            }
            let src_name = kit
                .json_get_string(&src_obj, "sourceName")
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| code.clone());
            for (idx, ep_obj) in kit.json_get_array(&src_obj, "episodes").into_iter().enumerate() {
                let ep_num = (idx as u32) + 1;
                let ep_name = kit
                    .json_get_string(&ep_obj, "name")
                    .filter(|s| !s.is_empty())
                    .unwrap_or_else(|| format!("第{ep_num}集"));
                let ep_link = AnimeLink {
                    series: target.series.clone(),
                    source: code.clone(),
                    ep: ep_num,
                };
                if ep_num == target.ep
                    && (target.source.is_empty() || target.source == code)
                    && selected.is_none()
                {
                    selected = Some(ep_link.clone());
                }
                related.push(MediaCard {
                    site_id: SITE_ID.to_string(),
                    id: ep_link.id(),
                    title: format!("{} · {ep_name}", base_item.title),
                    url: ep_link.url(),
                    cover_url: base_item.cover_url.clone(),
                    kind: MediaKind::Video,
                    subtitle: Some(src_name.clone()),
                    duration_seconds: None,
                    page_count: None,
                    tags: Vec::new(),
                    extra: vec![
                        KvPair {
                            key: "line".to_string(),
                            value: src_name.clone(),
                        },
                        KvPair {
                            key: "episode".to_string(),
                            value: ep_name,
                        },
                    ],
                });
            }
        }

        let active = selected.unwrap_or(target);
        let mut streams = Vec::new();
        if let Ok(vod_num) = active.series.parse::<i64>() {
            let payload = format!(
                r#"{{"vodId":{vod_num},"sourceCode":"{}","ep":{}}}"#,
                active.source, active.ep
            );
            if let Ok(open_resp) = http_post_json(
                &format!("{BASE_URL}/api/stream/open"),
                &payload,
                referer_header(BASE_URL),
                "api",
            ) {
                if host_kit::json_get_bool(&open_resp, "ok") == Some(true) {
                    if let Some(play_url) = kit
                        .json_get_string(&open_resp, "playUrl")
                        .and_then(|s| kit.resolve_url(BASE_URL, &s))
                    {
                        let kind = kit.json_get_string(&open_resp, "kind").unwrap_or_default();
                        let is_hls = kind.eq_ignore_ascii_case("m3u8")
                            || play_url.to_ascii_lowercase().contains(".m3u8");
                        streams.push(into_wit_video_stream(
                            ParsedStream {
                                label: if is_hls { "HLS".to_string() } else { "MP4".to_string() },
                                url: play_url,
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
                            },
                            referer_header(BASE_URL),
                        ));
                    }
                }
            }
        }

        Ok(VideoDetail {
            item: MediaCard {
                id: active.id(),
                url: active.url(),
                ..base_item
            },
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

impl AuthGuest for HuaziPlugin {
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

impl MediaGuest for HuaziPlugin {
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

raven_shared_kit::export_raven_plugin!(HuaziPlugin with_types_in raven_shared_kit);
