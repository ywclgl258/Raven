mod parser;

use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::{
    http_get_text, session_get, unsupported_error, AuthMode, AuthSessionInfo, CapabilityFlags,
    CommentPage, DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo, HomeFeed,
    HomeSection, KvPair, MediaKind, NovelChapterContent, NovelDetail, PacingPolicy, PluginError,
    PluginErrorCode, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice, UnwrappedMedia,
    VideoDetail, WitHostKit,
};

pub const SITE_ID: &str = "hanime1";
pub const BASE_URL: &str = "https://hanime1.me";

const ALLOWED_HOSTS: &[&str] = &["hanime1.me", "www.hanime1.me", "hanimeone.me", "www.hanimeone.me"];
const MEDIA_HOSTS: &[&str] = &["hanime1.me", "hanimeone.me", "vdownload.hembed.com", "1497203185.rsc.cdn77.org"];
const SESSION_MARKER_KEY: &str = "hanime_session_ok";
const USER_ID_KEY: &str = "hanime_user_id";
const ACCOUNT_EMAIL_KEY: &str = "hanime_account_email";

const GENRE_KEYS: &[&str] = &[
    "裏番",
    "泡麵番",
    "Motion Anime",
    "3DCG",
    "2.5D",
    "2D動畫",
    "AI生成",
    "MMD",
    "Cosplay",
    "新番預告",
];

struct Hanime1Plugin;

pub(crate) fn default_headers() -> Vec<KvPair> {
    vec![KvPair {
        key: "Referer".to_string(),
        value: format!("{BASE_URL}/"),
    }]
}

fn is_hanime_host(url: &str) -> bool {
    let trimmed = url.trim();
    let rest = if let Some(r) = trimmed.strip_prefix("https://") {
        r
    } else if let Some(r) = trimmed.strip_prefix("http://") {
        r
    } else {
        return false;
    };
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    let host = authority
        .rsplit('@')
        .next()
        .unwrap_or(authority)
        .split(':')
        .next()
        .unwrap_or("")
        .to_ascii_lowercase();
    if host.is_empty() {
        return false;
    }
    ALLOWED_HOSTS.iter().any(|allowed| {
        host == *allowed
            || (host.len() > allowed.len()
                && host.ends_with(allowed)
                && host.as_bytes()[host.len() - allowed.len() - 1] == b'.')
    })
}

fn extract_path(url: &str) -> &str {
    let trimmed = url.trim();
    let rest = trimmed
        .strip_prefix("https://")
        .or_else(|| trimmed.strip_prefix("http://"))
        .unwrap_or(trimmed);
    let after_host = match rest.find('/') {
        Some(idx) => &rest[idx..],
        None => "/",
    };
    after_host.split(['?', '#']).next().unwrap_or("/")
}

fn sort_key_to_param(key: &str) -> Option<&'static str> {
    match key.trim().to_ascii_lowercase().as_str() {
        "recent" => Some("最新上市"),
        "upload" | "newest" => Some("最新上傳"),
        "today" | "views_today" | "popular" => Some("本日排行"),
        "week" | "views_week" => Some("本週排行"),
        "month" | "views_month" => Some("本月排行"),
        "views" => Some("觀看次數"),
        "liked" | "likes" | "rating" => Some("讚好比例"),
        "longest" | "duration" => Some("時長最長"),
        "watching" | "trending" => Some("他們在看"),
        _ => None,
    }
}

fn push_param(pairs: &mut Vec<(String, String)>, key: &str, value: &str) {
    if !pairs.iter().any(|(k, _)| k == key) {
        pairs.push((key.to_string(), value.to_string()));
    }
}

fn build_feed_url(req: &FeedRequest) -> Result<String, PluginError> {
    let page = req.page.max(1);
    let section = req.section_id.trim();

    let account_path = match section {
        "my_likes" => Some("likes"),
        "my_saves" => Some("saves"),
        "my_subscriptions" => Some("SL"),
        _ => None,
    };
    if let Some(path) = account_path {
        let uid = session_get(USER_ID_KEY)
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit()))
            .ok_or_else(|| PluginError {
                code: PluginErrorCode::AuthRequired,
                detail: "请先登录 Hanime1 账号以查看该分区".to_string(),
                retry_after_secs: None,
            })?;
        return if page > 1 {
            Ok(format!("{BASE_URL}/user/{uid}/{path}?page={page}"))
        } else {
            Ok(format!("{BASE_URL}/user/{uid}/{path}"))
        };
    }

    let mut params: Vec<(String, String)> = Vec::new();
    let mut tags: Vec<String> = Vec::new();

    let scope = req
        .filters
        .iter()
        .find(|kv| kv.key.eq_ignore_ascii_case("scope"))
        .map(|kv| kv.value.trim().to_ascii_lowercase())
        .unwrap_or_default();

    if let Some(q) = req.query.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        match scope.as_str() {
            "tag" => tags.push(q.to_string()),
            "author" | "brand" => push_param(&mut params, "brands[]", q),
            _ => push_param(&mut params, "query", q),
        }
    }

    if GENRE_KEYS.contains(&section) {
        push_param(&mut params, "genre", section);
    } else if let Some(s) = sort_key_to_param(section) {
        push_param(&mut params, "sort", s);
    }

    for kv in &req.filters {
        let val = kv.value.trim();
        if val.is_empty() {
            continue;
        }
        match kv.key.trim().to_ascii_lowercase().as_str() {
            "category" | "genre" => push_param(&mut params, "genre", val),
            "brand" | "brands[]" => push_param(&mut params, "brands[]", val),
            "tag" | "tags[]" => {
                if !tags.iter().any(|t| t == val) {
                    tags.push(val.to_string());
                }
            }
            "include_tags" => {
                for t in val.split(',').map(str::trim).filter(|s| !s.is_empty()) {
                    if !tags.iter().any(|existing| existing == t) {
                        tags.push(t.to_string());
                    }
                }
            }
            "year" => push_param(&mut params, "year", &format!("{val} 年")),
            "month" => push_param(&mut params, "month", &format!("{val} 月")),
            "duration" => push_param(&mut params, "duration", val),
            _ => {}
        }
    }

    if let Some(mapped) = sort_key_to_param(&req.sort) {
        if req.sort != "default" && req.sort != "relevance" {
            if let Some((_, existing)) = params.iter_mut().find(|(k, _)| k == "sort") {
                *existing = mapped.to_string();
            } else {
                params.push(("sort".to_string(), mapped.to_string()));
            }
        }
    }

    let has_filter = params.iter().any(|(k, _)| matches!(k.as_str(), "genre" | "query" | "sort"));
    if !has_filter && tags.is_empty() {
        params.push(("sort".to_string(), "最新上市".to_string()));
    }
    if page > 1 {
        params.push(("page".to_string(), page.to_string()));
    }
    for tag in tags {
        params.push(("tags[]".to_string(), tag));
    }

    let encoded = params
        .into_iter()
        .map(|(k, v)| {
            format!(
                "{}={}",
                host_kit::encode_query_param(&k),
                host_kit::encode_query_param(&v)
            )
        })
        .collect::<Vec<_>>()
        .join("&");
    Ok(format!("{BASE_URL}/search?{encoded}"))
}

fn fetch_page(url: &str) -> Result<String, PluginError> {
    let html = http_get_text(url, default_headers(), "page")?;
    if parser::is_challenge_html(&html) {
        return Err(PluginError {
            code: PluginErrorCode::ChallengeRequired,
            detail: "Hanime1 页面受 Cloudflare 安全验证保护，请先完成验证".to_string(),
            retry_after_secs: None,
        });
    }
    Ok(html)
}

fn run_feed(req: &FeedRequest) -> Result<FeedPage, PluginError> {
    let kit = WitHostKit;
    let url = build_feed_url(req)?;
    let html = fetch_page(&url)?;
    let page = req.page.max(1);
    let items = parser::parse_cards(&kit, &html, BASE_URL);
    let has_next = parser::parse_has_next(&kit, &html, page);
    Ok(FeedPage {
        items,
        page,
        has_next,
        next_cursor: if has_next {
            Some(page.saturating_add(1).to_string())
        } else {
            None
        },
    })
}

impl CoreGuest for Hanime1Plugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "Hanime1".to_string(),
            primary_kind: MediaKind::Video,
            supported_kinds: vec![MediaKind::Video],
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
        let normalized = host_kit::normalize_url(&input);
        format!("{SITE_ID}:{normalized}")
    }

    fn resolve_link(raw_url: String) -> Result<Option<ResolvedLink>, PluginError> {
        if !is_hanime_host(&raw_url) {
            return Ok(None);
        }
        let path = extract_path(&raw_url).trim_end_matches('/');
        if path != "/watch" {
            return Ok(None);
        }
        let kit = WitHostKit;
        let Some(id) = parser::extract_video_id(&kit, &raw_url) else {
            return Ok(None);
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Video,
            canonical_url: format!("{BASE_URL}/watch?v={id}"),
            target_id: id,
        }))
    }
}

impl SourcesGuest for Hanime1Plugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let recent_req = FeedRequest {
            section_id: "recent".to_string(),
            query: None,
            sort: "default".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        };
        let recent = run_feed(&recent_req)?;
        let mut sections = vec![HomeSection {
            id: "recent".to_string(),
            title: "最新上市".to_string(),
            items: recent.items,
        }];

        let today_req = FeedRequest {
            section_id: "today".to_string(),
            query: None,
            sort: "popular".to_string(),
            page: 1,
            language: String::new(),
            media_kind: Some(MediaKind::Video),
            filters: Vec::new(),
        };
        if let Ok(today) = run_feed(&today_req) {
            if !today.items.is_empty() {
                sections.push(HomeSection {
                    id: "today".to_string(),
                    title: "本日排行".to_string(),
                    items: today.items,
                });
            }
        }

        Ok(HomeFeed {
            sections,
            has_more: recent.has_next,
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
        let target = host_kit::resolve_url(BASE_URL, &url)
            .filter(|resolved| is_hanime_host(resolved))
            .ok_or_else(|| PluginError {
                code: PluginErrorCode::HostNotAllowed,
                detail: "无法识别 Hanime1 视频地址".to_string(),
                retry_after_secs: None,
            })?;
        let html = fetch_page(&target)?;
        parser::parse_detail(&kit, &html, &target, BASE_URL)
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
        let page = page.max(1);
        if page > 1 {
            return Ok(CommentPage {
                comments: Vec::new(),
                page,
                has_next: false,
            });
        }
        let trimmed = target_id.trim();
        let watch_url = if is_hanime_host(trimmed) {
            trimmed.to_string()
        } else if !trimmed.is_empty() && trimmed.bytes().all(|b| b.is_ascii_digit()) {
            format!("{BASE_URL}/watch?v={trimmed}")
        } else {
            return Ok(CommentPage {
                comments: Vec::new(),
                page,
                has_next: false,
            });
        };
        let html = fetch_page(&watch_url)?;
        let kit = WitHostKit;
        let comments = parser::parse_comments(&kit, &html);
        Ok(CommentPage {
            comments,
            page,
            has_next: false,
        })
    }
}

impl AuthGuest for Hanime1Plugin {
    fn get_auth_mode() -> AuthMode {
        AuthMode::WebviewCookie
    }

    fn default_cookies(_host: String) -> Vec<KvPair> {
        Vec::new()
    }

    fn validate_session() -> Result<AuthSessionInfo, PluginError> {
        let marker_ok = session_get(SESSION_MARKER_KEY).as_deref() == Some("1");
        let uid = session_get(USER_ID_KEY).filter(|s| !s.trim().is_empty());
        let email = session_get(ACCOUNT_EMAIL_KEY).filter(|s| !s.trim().is_empty());
        let logged_in = marker_ok && (uid.is_some() || email.is_some());
        let account_label = if logged_in {
            email.or_else(|| uid.map(|id| format!("UID {id}")))
        } else {
            None
        };
        Ok(AuthSessionInfo {
            logged_in,
            account_label,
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

impl MediaGuest for Hanime1Plugin {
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

raven_shared_kit::export_raven_plugin!(Hanime1Plugin with_types_in raven_shared_kit);
