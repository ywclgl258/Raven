use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::raven_shared_engine::{parse_wp_feed, WordPressSiteConfig};
use raven_shared_kit::{
    host_matches, http_get_text, into_wit_media_card, parse_error, referer_header,
    unsupported_error, url_encode_component, url_path, AuthMode, AuthSessionInfo, CapabilityFlags,
    CommentPage, DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo,
    GalleryPageRef, HomeFeed, HomeSection, KvPair, MediaCard, MediaKind, NovelChapterContent,
    NovelDetail, PacingPolicy, PluginError, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice,
    UnwrappedMedia, VideoDetail, WitHostKit,
};

const SITE_ID: &str = "foamgirl";
const BASE_URL: &str = "https://foamgirl.net";
const ALLOWED_HOSTS: &[&str] = &["foamgirl.net", "www.foamgirl.net"];
const POST_PATH_RE: &str = r"^/([1-9][0-9]*)(?:_([1-9][0-9]*))?\.html/?$";

struct FoamGirlPlugin;

fn wp_cfg() -> WordPressSiteConfig<'static> {
    WordPressSiteConfig {
        site_id: SITE_ID,
        base_url: BASE_URL,
        card_selector: "#index_ajax_list > li.i_list, li.i_list",
        title_selector: ".case_info a.meta-title, a.meta-title",
        link_selector: ".case_info a.meta-title[href], a.meta-title[href]",
        image_selector: "a.thumb-srcbox img, img",
        content_image_selector: "#image_div img, div.content_left img",
        next_page_selector: "nav.navigation.pagination a.next.page-numbers, a.next.page-numbers",
        pagination_link_selector: ".nav-links.page_imges a.page-numbers",
        ignored_url_substrings: &["avatar", "gravatar", "logo", "emoji", "smilies", "data:image"],
    }
}

fn parse_post_link(raw_url: &str) -> Option<(String, String)> {
    if !host_matches(raw_url, ALLOWED_HOSTS) {
        return None;
    }
    let id = host_kit::regex_find(POST_PATH_RE, url_path(raw_url), 1)?;
    Some((id.clone(), format!("{BASE_URL}/{id}.html")))
}

fn load_feed_url(url: &str, page: u32) -> Result<FeedPage, PluginError> {
    let html = http_get_text(url, referer_header(BASE_URL), "page")?;
    let kit = WitHostKit;
    let parsed = parse_wp_feed(&kit, &wp_cfg(), &html, page.max(1));
    let items = parsed
        .items
        .into_iter()
        .map(|mut card| {
            if let Some((id, canonical)) = parse_post_link(&card.url) {
                card.id = id;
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

fn extract_pages(html: &str, canonical: &str) -> Vec<GalleryPageRef> {
    let raw_urls = {
        let anchors = host_kit::html_select_attr(
            html,
            "#image_div a.imageclick-imgbox[href], div.content_left a.imageclick-imgbox[href], a.imageclick-imgbox[href]",
            "href",
        );
        if !anchors.is_empty() {
            anchors
        } else {
            host_kit::html_select_attr(html, "#image_div img, div.content_left img", "src")
        }
    };
    let mut seen = Vec::new();
    let mut pages = Vec::new();
    for raw in raw_urls {
        let Some(resolved) = host_kit::resolve_url(canonical, raw.trim()) else {
            continue;
        };
        if !seen.iter().any(|u: &String| u == &resolved) {
            let idx = pages.len() as u32;
            seen.push(resolved.clone());
            pages.push(GalleryPageRef {
                index: idx,
                page_url: resolved.clone(),
                thumbnail_url: Some(resolved),
            });
        }
    }
    pages
}

impl CoreGuest for FoamGirlPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "FoamGirl".to_string(),
            primary_kind: MediaKind::Photo,
            supported_kinds: vec![MediaKind::Photo],
            version: "1.0.0".to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: ALLOWED_HOSTS.iter().map(|s| s.to_string()).collect(),
            media_hosts: vec!["cdn.foamgirl.net".to_string()],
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
        let Some((id, canonical)) = parse_post_link(&raw_url) else {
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

impl SourcesGuest for FoamGirlPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let latest = load_feed_url(&format!("{BASE_URL}/"), 1)?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "latest".to_string(),
                title: "最新写真".to_string(),
                items: latest.items,
            }],
            has_more: latest.has_next,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let page = req.page.max(1);
        let url = if page <= 1 {
            format!("{BASE_URL}/")
        } else {
            format!("{BASE_URL}/page/{page}")
        };
        load_feed_url(&url, page)
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let query = req.query.as_deref().unwrap_or("").trim();
        if query.is_empty() {
            return Self::load_feed(req);
        }
        let page = req.page.max(1);
        let enc = url_encode_component(query);
        let url = if page <= 1 {
            format!("{BASE_URL}/?post_type=post&s={enc}")
        } else {
            format!("{BASE_URL}/page/{page}?post_type=post&s={enc}")
        };
        load_feed_url(&url, page)
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let (id, canonical) = parse_post_link(&url)
            .ok_or_else(|| parse_error(format!("无效 FoamGirl 地址：{url}")))?;
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let title = host_kit::html_select_first_text(&html, "h1")
            .map(|t| host_kit::clean_text(&host_kit::decode_html_entities(&t)))
            .filter(|t| !t.is_empty())
            .unwrap_or_else(|| format!("FoamGirl {id}"));
        let pages = extract_pages(&html, &canonical);
        let cover_url = pages
            .first()
            .map(|p| p.page_url.clone())
            .unwrap_or_default();
        let total = pages.len() as u32;
        Ok(GalleryDetail {
            item: MediaCard {
                site_id: SITE_ID.to_string(),
                id,
                title,
                url: canonical,
                cover_url,
                kind: MediaKind::Photo,
                subtitle: None,
                duration_seconds: None,
                page_count: Some(total),
                tags: Vec::new(),
                extra: Vec::new(),
            },
            description: String::new(),
            authors: Vec::new(),
            pages,
            total_pages: total,
            related: Vec::new(),
        })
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

impl AuthGuest for FoamGirlPlugin {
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

impl MediaGuest for FoamGirlPlugin {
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

raven_shared_kit::export_raven_plugin!(FoamGirlPlugin with_types_in raven_shared_kit);
