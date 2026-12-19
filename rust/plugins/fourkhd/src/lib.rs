use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::raven_shared_engine::{parse_wp_feed, WordPressSiteConfig};
use raven_shared_kit::{
    build_wp_gallery_detail, host_matches, http_get_text, into_wit_media_card, parse_error,
    referer_header, unsupported_error, url_encode_component, url_path, AuthMode, AuthSessionInfo,
    CapabilityFlags, CommentPage, DirectoryPage, FeedPage, FeedRequest, GalleryDetail,
    GalleryPageInfo, HomeFeed, HomeSection, KvPair, MediaKind, NovelChapterContent, NovelDetail,
    PacingPolicy, PluginError, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice,
    UnwrappedMedia, VideoDetail, WitHostKit,
};

const SITE_ID: &str = "4khd";
const BASE_URL: &str = "https://www.4khd.com";
const ALLOWED_HOSTS: &[&str] = &["www.4khd.com", "4khd.com"];
const CONTENT_PATH_RE: &str = r"^/content/(\d+)/([^/]+)\.html(?:/(\d+))?/?$";

struct FourKhdPlugin;

fn wp_cfg() -> WordPressSiteConfig<'static> {
    WordPressSiteConfig {
        site_id: SITE_ID,
        base_url: BASE_URL,
        card_selector: "li.wp-block-post, li.post",
        title_selector: "h2.wp-block-post-title a, h2 a",
        link_selector: "h2.wp-block-post-title a[href], a[href*=\"/content/\"]",
        image_selector: "figure img, img",
        content_image_selector: "div.entry-content img",
        next_page_selector: "a.next.page-numbers, a[rel=\"next\"]",
        pagination_link_selector: "ul.page-links li.numpages a, .page-links a",
        ignored_url_substrings: &["avatar", "gravatar", "logo", "emoji", "smilies", "data:image"],
    }
}

fn parse_content_link(raw_url: &str) -> Option<(String, String)> {
    if !host_matches(raw_url, ALLOWED_HOSTS) {
        return None;
    }
    let path = url_path(raw_url);
    let num = host_kit::regex_find(CONTENT_PATH_RE, path, 1)?;
    let slug = host_kit::regex_find(CONTENT_PATH_RE, path, 2)?;
    Some((slug.clone(), format!("{BASE_URL}/content/{num}/{slug}.html")))
}

fn load_feed_url(url: &str, page: u32) -> Result<FeedPage, PluginError> {
    let html = http_get_text(url, referer_header(BASE_URL), "page")?;
    let kit = WitHostKit;
    let parsed = parse_wp_feed(&kit, &wp_cfg(), &html, page.max(1));
    let items = parsed
        .items
        .into_iter()
        .map(|mut card| {
            if let Some((slug, canonical)) = parse_content_link(&card.url) {
                card.id = slug;
                card.url = canonical;
            }
            into_wit_media_card(card, MediaKind::Photo)
        })
        .collect();
    Ok(FeedPage {
        items,
        page: parsed.page,
        has_next: parsed.has_next,
        next_cursor: None,
    })
}

fn append_page_param(base: &str, page: u32) -> String {
    if page <= 1 {
        base.to_string()
    } else if base.contains('?') {
        format!("{base}&query-3-page={page}")
    } else {
        format!("{base}?query-3-page={page}")
    }
}

impl CoreGuest for FourKhdPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "4KHD".to_string(),
            primary_kind: MediaKind::Photo,
            supported_kinds: vec![MediaKind::Photo],
            version: "1.0.0".to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: ALLOWED_HOSTS.iter().map(|s| s.to_string()).collect(),
            media_hosts: vec!["i0.wp.com".to_string(), "pic.4khd.com".to_string()],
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
        let Some((slug, canonical)) = parse_content_link(&raw_url) else {
            return Ok(None);
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Photo,
            target_id: slug,
            canonical_url: canonical,
        }))
    }
}

impl SourcesGuest for FourKhdPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let latest = load_feed_url(&format!("{BASE_URL}/"), 1)?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "latest".to_string(),
                title: "最新更新".to_string(),
                items: latest.items,
            }],
            has_more: latest.has_next,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let page = req.page.max(1);
        let base = match req.section_id.as_str() {
            "popular" => format!("{BASE_URL}/pages/popular"),
            "cosplay" => format!("{BASE_URL}/pages/cosplay"),
            "album" => format!("{BASE_URL}/pages/album"),
            _ if req.sort.eq_ignore_ascii_case("popular") => format!("{BASE_URL}/pages/popular"),
            _ => format!("{BASE_URL}/"),
        };
        load_feed_url(&append_page_param(&base, page), page)
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let query = req.query.as_deref().unwrap_or("").trim();
        if query.is_empty() {
            return Self::load_feed(req);
        }
        let page = req.page.max(1);
        let url = append_page_param(
            &format!("{BASE_URL}/search/{}", url_encode_component(query)),
            page,
        );
        load_feed_url(&url, page)
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let (slug, canonical) =
            parse_content_link(&url).ok_or_else(|| parse_error(format!("无效 4KHD 地址：{url}")))?;
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let kit = WitHostKit;
        let mut detail = build_wp_gallery_detail(&kit, &wp_cfg(), &canonical, &html);
        detail.item.id = slug;
        detail.item.title = detail
            .item
            .title
            .trim_end_matches(" - 4KHD")
            .trim_end_matches(" | 4KHD")
            .trim()
            .to_string();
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

impl AuthGuest for FourKhdPlugin {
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

impl MediaGuest for FourKhdPlugin {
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

raven_shared_kit::export_raven_plugin!(FourKhdPlugin with_types_in raven_shared_kit);
