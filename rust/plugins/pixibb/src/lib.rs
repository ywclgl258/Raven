use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::raven_shared_engine::{parse_wp_feed, WordPressSiteConfig};
use raven_shared_kit::{
    build_wp_gallery_detail, host_matches, http_get_text, into_wit_media_card, parse_error,
    referer_header, unsupported_error, url_encode_component, url_path, AuthMode, AuthSessionInfo,
    CapabilityFlags, CommentPage, DirectoryEntry, DirectoryPage, FeedPage, FeedRequest,
    GalleryDetail, GalleryPageInfo, HomeFeed, HomeSection, KvPair, MediaKind, NovelChapterContent,
    NovelDetail, PacingPolicy, PluginError, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice,
    UnwrappedMedia, VideoDetail, WitHostKit,
};

const SITE_ID: &str = "pixibb";
const HUB_HOST: &str = "hub.pixibb.com";
const BASE_URL: &str = "https://hub.pixibb.com";
const PUBLISHERS: &[&str] = &["cosplay.pixibb.com", "sexy.pixibb.com", "www.pixieugirls.com"];
const ALLOWED_HOSTS: &[&str] = &[
    "hub.pixibb.com",
    "cosplay.pixibb.com",
    "sexy.pixibb.com",
    "www.pixieugirls.com",
];
const EXCLUDED_SLUGS: &[&str] = &[
    "home", "albums", "videos", "models", "model", "tag", "page", "login", "register", "about",
    "contact", "feed", "wp-admin",
];

struct PixiBBPlugin;

fn wp_cfg() -> WordPressSiteConfig<'static> {
    WordPressSiteConfig {
        site_id: SITE_ID,
        base_url: BASE_URL,
        card_selector: ".featured__post-single, article",
        title_selector: ".post-title a, h2 a, h3 a",
        link_selector: ".post-title a[href], a[href]",
        image_selector: ".post-thumb img, img.wp-post-image, img",
        content_image_selector: ".entry-content .wp-block-image img, .entry-content figure img, .entry-content img",
        next_page_selector: "a.next.page-numbers, a[rel=\"next\"]",
        pagination_link_selector: "a.post-page-numbers, .page-links a",
        ignored_url_substrings: &["avatar", "gravatar", "logo", "emoji", "smilies", "data:image"],
    }
}

fn extract_host(url: &str) -> Option<String> {
    let rest = url
        .trim()
        .strip_prefix("https://")
        .or_else(|| url.trim().strip_prefix("http://"))?;
    let authority = rest.split(['/', '?', '#']).next()?;
    let host = authority
        .rsplit('@')
        .next()
        .unwrap_or(authority)
        .split(':')
        .next()
        .unwrap_or("")
        .to_ascii_lowercase();
    if host.is_empty() {
        None
    } else {
        Some(host)
    }
}

fn resolve_work_link(raw_url: &str) -> Option<ResolvedLink> {
    if !host_matches(raw_url, ALLOWED_HOSTS) {
        return None;
    }
    let host = extract_host(raw_url)?;
    let segments: Vec<&str> = url_path(raw_url)
        .trim_matches('/')
        .split('/')
        .filter(|s| !s.is_empty())
        .collect();
    if host == HUB_HOST {
        return None;
    }
    if !PUBLISHERS.iter().any(|p| *p == host) {
        return None;
    }
    let slug = *segments.first()?;
    if segments.len() > 2 || EXCLUDED_SLUGS.iter().any(|e| slug.eq_ignore_ascii_case(e)) {
        return None;
    }
    let canonical = format!("https://{host}/{slug}/");
    if segments.len() == 2 && segments[1] == "videos" {
        return Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Video,
            target_id: format!("{host}:{slug}:videos"),
            canonical_url: format!("{canonical}videos/"),
        });
    }
    if segments.len() == 2 && segments[1].parse::<u32>().unwrap_or(0) < 2 {
        return None;
    }
    Some(ResolvedLink {
        site_id: SITE_ID.to_string(),
        kind: MediaKind::Photo,
        target_id: format!("{host}:{slug}"),
        canonical_url: canonical,
    })
}

fn page_path(page: u32) -> String {
    if page <= 1 {
        String::new()
    } else {
        format!("page/{page}/")
    }
}

fn load_feed_url(url: &str, page: u32) -> Result<FeedPage, PluginError> {
    let html = http_get_text(url, referer_header(BASE_URL), "page")?;
    let kit = WitHostKit;
    let parsed = parse_wp_feed(&kit, &wp_cfg(), &html, page.max(1));
    let items = parsed
        .items
        .into_iter()
        .filter_map(|mut card| {
            let link = resolve_work_link(&card.url)?;
            card.id = link.target_id;
            card.url = link.canonical_url;
            Some(into_wit_media_card(card, link.kind))
        })
        .collect();
    Ok(FeedPage {
        items,
        page: parsed.page,
        has_next: parsed.has_next,
        next_cursor: None,
    })
}

impl CoreGuest for PixiBBPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "PixiBB".to_string(),
            primary_kind: MediaKind::Photo,
            supported_kinds: vec![MediaKind::Photo, MediaKind::Video],
            version: "1.0.0".to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: ALLOWED_HOSTS.iter().map(|s| s.to_string()).collect(),
            media_hosts: vec!["pixibb.com".to_string(), "pixieugirls.com".to_string()],
            account_bucket: SITE_ID.to_string(),
            capabilities: CapabilityFlags {
                feed: true,
                video: false,
                gallery: true,
                novel: false,
                search: true,
                directory: true,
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
        format!("{SITE_ID}:{}", host_kit::clean_text(&input))
    }

    fn resolve_link(raw_url: String) -> Result<Option<ResolvedLink>, PluginError> {
        Ok(resolve_work_link(&raw_url))
    }
}

impl SourcesGuest for PixiBBPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let home = load_feed_url(&format!("{BASE_URL}/home/"), 1)?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "home".to_string(),
                title: "首页".to_string(),
                items: home.items,
            }],
            has_more: home.has_next,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let page = req.page.max(1);
        let section = match req.section_id.as_str() {
            "albums" | "videos" | "home" => req.section_id.as_str(),
            _ => "home",
        };
        load_feed_url(&format!("{BASE_URL}/{section}/{}", page_path(page)), page)
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let query = req.query.as_deref().unwrap_or("").trim();
        if query.is_empty() {
            return Self::load_feed(req);
        }
        let page = req.page.max(1);
        let url = format!(
            "{BASE_URL}/{}?s={}",
            page_path(page),
            url_encode_component(query)
        );
        load_feed_url(&url, page)
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let link = resolve_work_link(&url)
            .ok_or_else(|| parse_error(format!("无效 PixiBB 图集地址：{url}")))?;
        let html = http_get_text(&link.canonical_url, referer_header(BASE_URL), "page")?;
        let kit = WitHostKit;
        let mut detail = build_wp_gallery_detail(&kit, &wp_cfg(), &link.canonical_url, &html);
        detail.item.id = link.target_id;
        Ok(detail)
    }

    fn load_gallery_page(
        page_url: String,
        _prefer_original: bool,
        _force_reload: bool,
    ) -> Result<GalleryPageInfo, PluginError> {
        Ok(GalleryPageInfo {
            index: 0,
            page_url: page_url.clone(),
            image_url: page_url.clone(),
            original_url: Some(page_url),
            headers: referer_header(BASE_URL),
        })
    }

    fn load_novel_detail(_url: String) -> Result<NovelDetail, PluginError> {
        Err(unsupported_error("load-novel-detail"))
    }

    fn load_novel_chapter(_chapter_url: String) -> Result<NovelChapterContent, PluginError> {
        Err(unsupported_error("load-novel-chapter"))
    }

    fn load_directory(_scope: String, page: u32) -> Result<DirectoryPage, PluginError> {
        let page = page.max(1);
        let url = format!("{BASE_URL}/models/{}", page_path(page));
        let html = http_get_text(&url, referer_header(BASE_URL), "page")?;
        let kit = WitHostKit;
        let parsed = parse_wp_feed(&kit, &wp_cfg(), &html, page);
        let entries = parsed
            .items
            .into_iter()
            .filter_map(|card| {
                let slug = card
                    .url
                    .trim_end_matches('/')
                    .rsplit('/')
                    .next()?
                    .to_string();
                if slug.is_empty() {
                    return None;
                }
                Some(DirectoryEntry {
                    id: slug.clone(),
                    name: card.title,
                    slug,
                    url: card.url,
                    count: None,
                    cover_url: if card.cover_url.is_empty() {
                        None
                    } else {
                        Some(card.cover_url)
                    },
                })
            })
            .collect();
        Ok(DirectoryPage {
            entries,
            page,
            has_next: parsed.has_next,
        })
    }

    fn load_series(_url: String) -> Result<SeriesDetail, PluginError> {
        Err(unsupported_error("load-series"))
    }

    fn load_comments(_target_id: String, _page: u32) -> Result<CommentPage, PluginError> {
        Err(unsupported_error("load-comments"))
    }
}

impl AuthGuest for PixiBBPlugin {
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
    fn login_with_credentials(_u: String, _p: String) -> Result<AuthSessionInfo, PluginError> {
        Err(unsupported_error("login-with-credentials"))
    }
}

impl MediaGuest for PixiBBPlugin {
    fn probe_media_bytes() -> u32 {
        0
    }
    fn should_buffer_media(_prefix: Vec<u8>, _content_length: Option<u64>) -> bool {
        false
    }
    fn unwrap_media(_payload: Vec<u8>) -> Result<UnwrappedMedia, PluginError> {
        Err(unsupported_error("unwrap-media"))
    }
    fn plan_unscramble(_c: i64, _f: String, _w: u32, _h: u32) -> Vec<StripSlice> {
        Vec::new()
    }
    fn reload_url_on_error(_page_url: String, _status_code: u16) -> Option<String> {
        None
    }
}

raven_shared_kit::export_raven_plugin!(PixiBBPlugin with_types_in raven_shared_kit);
