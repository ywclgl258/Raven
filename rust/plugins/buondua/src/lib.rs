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

const SITE_ID: &str = "buondua";
const BASE_URL: &str = "https://buondua.com";
const ALLOWED_HOSTS: &[&str] = &["buondua.com", "www.buondua.com"];
const ALBUM_ID_RE: &str = r"-(\d+)$";
const PHOTO_COUNT_RE: &str = r"\((\d+)\s+photos?";
const LIST_SIZE: u32 = 20;

struct BuonDuaPlugin;

fn wp_cfg() -> WordPressSiteConfig<'static> {
    WordPressSiteConfig {
        site_id: SITE_ID,
        base_url: BASE_URL,
        card_selector: ".items-row, article, .item",
        title_selector: "h2 a, h3 a",
        link_selector: "h2 a[href], h3 a[href], a[href]",
        image_selector: "img",
        content_image_selector: ".article-fulltext img, .article-content img, [itemprop=\"articleBody\"] img, img",
        next_page_selector: "a.pagination-next, a[rel=\"next\"], a[title=\"Next\"]",
        pagination_link_selector: ".pagination a",
        ignored_url_substrings: &["avatar", "gravatar", "logo", "emoji", "smilies", "data:image"],
    }
}

fn parse_album_link(raw_url: &str) -> Option<(String, String)> {
    if !host_matches(raw_url, ALLOWED_HOSTS) {
        return None;
    }
    let trimmed = url_path(raw_url).trim_matches('/');
    if trimmed.is_empty() || trimmed.contains('/') {
        return None;
    }
    let id = host_kit::regex_find(ALBUM_ID_RE, trimmed, 1)?;
    Some((id, format!("{BASE_URL}/{trimmed}")))
}

fn append_start(url: &str, page: u32) -> String {
    let offset = page.saturating_sub(1) * LIST_SIZE;
    if offset == 0 {
        url.to_string()
    } else if url.contains('?') {
        format!("{url}&start={offset}")
    } else {
        format!("{url}?start={offset}")
    }
}

fn load_feed_url(url: &str, page: u32) -> Result<FeedPage, PluginError> {
    let html = http_get_text(url, referer_header(BASE_URL), "page")?;
    let kit = WitHostKit;
    let parsed = parse_wp_feed(&kit, &wp_cfg(), &html, page.max(1));
    let items = parsed
        .items
        .into_iter()
        .map(|mut card| {
            if let Some((id, canonical)) = parse_album_link(&card.url) {
                card.id = id;
                card.url = canonical;
            }
            if card.page_count.is_none() {
                card.page_count = host_kit::regex_find(PHOTO_COUNT_RE, &card.title, 1)
                    .and_then(|n| n.parse::<u32>().ok());
            }
            into_wit_media_card(card, MediaKind::Photo)
        })
        .collect();
    let next_offset = page.max(1) * LIST_SIZE;
    let has_next = parsed.has_next || html.contains(&format!("start={next_offset}"));
    Ok(FeedPage {
        items,
        page: parsed.page,
        has_next,
        next_cursor: None,
    })
}

impl CoreGuest for BuonDuaPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "BuonDua".to_string(),
            primary_kind: MediaKind::Photo,
            supported_kinds: vec![MediaKind::Photo],
            version: "1.0.0".to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: ALLOWED_HOSTS.iter().map(|s| s.to_string()).collect(),
            media_hosts: vec!["buondua.com".to_string()],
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
                min_interval_ms: 450,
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
        let Some((id, canonical)) = parse_album_link(&raw_url) else {
            return Ok(None);
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Photo,
            target_id: id,
            canonical_url: canonical,
        }))
    }
}

impl SourcesGuest for BuonDuaPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let hot = load_feed_url(&format!("{BASE_URL}/hot"), 1)?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "hot".to_string(),
                title: "热门写真".to_string(),
                items: hot.items,
            }],
            has_more: hot.has_next,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let page = req.page.max(1);
        let base = if req.section_id == "latest" {
            format!("{BASE_URL}/")
        } else {
            format!("{BASE_URL}/hot")
        };
        load_feed_url(&append_start(&base, page), page)
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let query = req.query.as_deref().unwrap_or("").trim();
        if query.is_empty() {
            return Self::load_feed(req);
        }
        let page = req.page.max(1);
        let url = append_start(
            &format!("{BASE_URL}/?search={}", url_encode_component(query)),
            page,
        );
        load_feed_url(&url, page)
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let (id, canonical) =
            parse_album_link(&url).ok_or_else(|| parse_error(format!("无效 BuonDua 地址：{url}")))?;
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let kit = WitHostKit;
        let mut detail = build_wp_gallery_detail(&kit, &wp_cfg(), &canonical, &html);
        detail.item.id = id;
        detail.item.tags = host_kit::html_select_text(&html, ".article-tags a[href]")
            .into_iter()
            .map(|t| host_kit::clean_text(&t))
            .filter(|t| !t.is_empty())
            .collect();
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

impl AuthGuest for BuonDuaPlugin {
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

impl MediaGuest for BuonDuaPlugin {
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

raven_shared_kit::export_raven_plugin!(BuonDuaPlugin with_types_in raven_shared_kit);
