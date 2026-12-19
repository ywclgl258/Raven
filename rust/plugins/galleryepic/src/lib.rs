use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::{
    host_matches, http_get_text, parse_error, referer_header, unsupported_error,
    url_encode_component, url_path, AuthMode, AuthSessionInfo, CapabilityFlags, CommentPage,
    DirectoryEntry, DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo,
    GalleryPageRef, HomeFeed, HomeSection, KvPair, MediaCard, MediaKind, NovelChapterContent,
    NovelDetail, PacingPolicy, PluginError, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice,
    UnwrappedMedia, VideoDetail,
};

const SITE_ID: &str = "galleryepic";
const BASE_URL: &str = "https://galleryepic.com";
const ALLOWED_HOSTS: &[&str] = &["galleryepic.com", "www.galleryepic.com"];
const COSPLAY_PATH_RE: &str = r"^/en/cosplay/(\d+)/?$";
const CDN_IMG_RE: &str = r"https://static\.galleryepic\.xyz/image/[0-9a-fA-F-]+";
const UUID_RE: &str = r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
const PAGE_COUNT_RE: &str = r"(\d+)\s*P\b";

struct GalleryEpicPlugin;

fn parse_cosplay_link(raw_url: &str) -> Option<(String, String)> {
    if !host_matches(raw_url, ALLOWED_HOSTS) {
        return None;
    }
    let id = host_kit::regex_find(COSPLAY_PATH_RE, url_path(raw_url), 1)?;
    Some((id.clone(), format!("{BASE_URL}/en/cosplay/{id}")))
}

fn parse_cards(html: &str) -> Vec<MediaCard> {
    let mut seen = Vec::new();
    let mut items = Vec::new();
    for card_html in host_kit::html_select_html(html, "a[href^=\"/en/cosplay/\"]") {
        let Some(href) = host_kit::html_select_first_attr(&card_html, "a[href]", "href") else {
            continue;
        };
        let Some(abs_url) = host_kit::resolve_url(BASE_URL, &href) else {
            continue;
        };
        let Some((id, canonical)) = parse_cosplay_link(&abs_url) else {
            continue;
        };
        if seen.iter().any(|s: &String| s == &id) {
            continue;
        }
        let heading = host_kit::html_select_first_text(&card_html, "h3")
            .map(|t| host_kit::clean_text(&host_kit::decode_html_entities(&t)))
            .unwrap_or_default();
        let subtitle = host_kit::html_select_first_text(&card_html, "p")
            .map(|t| host_kit::clean_text(&host_kit::decode_html_entities(&t)))
            .filter(|t| !t.is_empty() && !t.contains('P'));
        let title = match (heading.is_empty(), subtitle.as_deref()) {
            (false, Some(sub)) => format!("{heading} – {sub}"),
            (false, None) => heading,
            (true, _) => host_kit::html_select_first_attr(&card_html, "img", "alt")
                .map(|t| host_kit::clean_text(&t))
                .unwrap_or_default(),
        };
        if title.is_empty() {
            continue;
        }
        let cover_url = host_kit::html_select_first_attr(&card_html, "img[src*=\"static.galleryepic.xyz\"], img", "src")
            .or_else(|| host_kit::html_select_first_attr(&card_html, "img", "data-src"))
            .and_then(|s| host_kit::resolve_url(BASE_URL, &s))
            .unwrap_or_default();
        let page_count = host_kit::regex_find(PAGE_COUNT_RE, &card_html, 1)
            .and_then(|n| n.parse::<u32>().ok())
            .filter(|&n| n > 0);
        seen.push(id.clone());
        items.push(MediaCard {
            site_id: SITE_ID.to_string(),
            id,
            title,
            url: canonical,
            cover_url,
            kind: MediaKind::Photo,
            subtitle,
            duration_seconds: None,
            page_count,
            tags: Vec::new(),
            extra: Vec::new(),
        });
    }
    items
}

fn load_feed_url(url: &str, page: u32) -> Result<FeedPage, PluginError> {
    let html = http_get_text(url, referer_header(BASE_URL), "page")?;
    let items = parse_cards(&html);
    let next_path = format!("/en/cosplays/{}", page.max(1) + 1);
    let has_next = html.contains(&next_path);
    Ok(FeedPage {
        items,
        page: page.max(1),
        has_next,
        next_cursor: None,
    })
}

fn extract_detail_images(html: &str) -> Vec<String> {
    let mut urls = Vec::new();
    for m in host_kit::regex_find_all(CDN_IMG_RE, html, 0) {
        if !urls.iter().any(|u: &String| u == &m) {
            urls.push(m);
        }
    }
    for script in host_kit::html_select_text(html, "script") {
        if script.contains("static.galleryepic.xyz") || script.contains("__next_f") {
            for uuid in host_kit::regex_find_all(UUID_RE, &script, 0) {
                let u = format!("https://static.galleryepic.xyz/image/{uuid}");
                if !urls.iter().any(|existing: &String| existing == &u) {
                    urls.push(u);
                }
            }
        }
    }
    urls
}

impl CoreGuest for GalleryEpicPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "GalleryEpic".to_string(),
            primary_kind: MediaKind::Photo,
            supported_kinds: vec![MediaKind::Photo],
            version: "1.0.0".to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: ALLOWED_HOSTS.iter().map(|s| s.to_string()).collect(),
            media_hosts: vec!["static.galleryepic.xyz".to_string()],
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
        let Some((id, canonical)) = parse_cosplay_link(&raw_url) else {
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

impl SourcesGuest for GalleryEpicPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let latest = load_feed_url(&format!("{BASE_URL}/en/cosplays/1"), 1)?;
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
        load_feed_url(&format!("{BASE_URL}/en/cosplays/{page}"), page)
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let query = req.query.as_deref().unwrap_or("").trim();
        if query.is_empty() {
            return Self::load_feed(req);
        }
        let page = req.page.max(1);
        let url = format!(
            "{BASE_URL}/en/cosplays/{page}?keyword={}",
            url_encode_component(query)
        );
        load_feed_url(&url, page)
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let (id, canonical) = parse_cosplay_link(&url)
            .ok_or_else(|| parse_error(format!("无效 GalleryEpic 地址：{url}")))?;
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let title = host_kit::html_select_first_text(&html, "h1")
            .map(|t| host_kit::clean_text(&host_kit::decode_html_entities(&t)))
            .filter(|t| !t.is_empty())
            .unwrap_or_else(|| format!("GalleryEpic {id}"));
        let image_urls = extract_detail_images(&html);
        let cover_url = host_kit::html_select_first_attr(&html, "meta[property=\"og:image\"]", "content")
            .filter(|s| !s.is_empty())
            .or_else(|| image_urls.first().cloned())
            .unwrap_or_default();
        let authors = host_kit::html_select_text(&html, "a[href^=\"/en/coser/\"]")
            .into_iter()
            .map(|s| host_kit::clean_text(&s))
            .filter(|s| !s.is_empty())
            .collect();
        let tags = host_kit::html_select_text(&html, "a[href^=\"/en/character/\"], a[href^=\"/en/parody/\"]")
            .into_iter()
            .map(|s| host_kit::clean_text(&s))
            .filter(|s| !s.is_empty())
            .collect();
        let description = host_kit::html_select_first_attr(&html, "meta[name=\"description\"]", "content")
            .map(|s| host_kit::clean_text(&s))
            .unwrap_or_default();
        let pages: Vec<GalleryPageRef> = image_urls
            .into_iter()
            .enumerate()
            .map(|(i, img)| GalleryPageRef {
                index: i as u32,
                page_url: img.clone(),
                thumbnail_url: Some(img),
            })
            .collect();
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
                tags,
                extra: Vec::new(),
            },
            description,
            authors,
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

    fn load_directory(scope: String, page: u32) -> Result<DirectoryPage, PluginError> {
        let page = page.max(1);
        let (path, href_prefix) = match scope.as_str() {
            "parodies" => (format!("{BASE_URL}/en/parodies"), "/en/parody/"),
            "characters" => (format!("{BASE_URL}/en/characters/{page}"), "/en/character/"),
            _ => (format!("{BASE_URL}/en/cosers/{page}"), "/en/coser/"),
        };
        let html = http_get_text(&path, referer_header(BASE_URL), "page")?;
        let sel = format!("a[href^=\"{href_prefix}\"]");
        let mut seen = Vec::new();
        let mut entries = Vec::new();
        for node in host_kit::html_select_html(&html, &sel) {
            let Some(href) = host_kit::html_select_first_attr(&node, "a[href]", "href") else {
                continue;
            };
            let Some(url) = host_kit::resolve_url(BASE_URL, &href) else {
                continue;
            };
            let slug = url
                .trim_end_matches('/')
                .rsplit('/')
                .next()
                .unwrap_or("")
                .to_string();
            let name = host_kit::html_select_first_text(&node, "a")
                .map(|t| host_kit::clean_text(&t))
                .unwrap_or_default();
            if name.is_empty() || seen.iter().any(|u: &String| u == &url) {
                continue;
            }
            seen.push(url.clone());
            entries.push(DirectoryEntry {
                id: slug.clone(),
                name,
                slug,
                url,
                count: None,
                cover_url: host_kit::html_select_first_attr(&node, "img", "src"),
            });
        }
        Ok(DirectoryPage {
            entries,
            page,
            has_next: html.contains(&format!("/en/{}/{}/", scope, page + 1))
                || html.contains(&format!("/en/{}/{}", scope, page + 1)),
        })
    }

    fn load_series(_url: String) -> Result<SeriesDetail, PluginError> {
        Err(unsupported_error("load-series"))
    }

    fn load_comments(_target_id: String, _page: u32) -> Result<CommentPage, PluginError> {
        Err(unsupported_error("load-comments"))
    }
}

impl AuthGuest for GalleryEpicPlugin {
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

impl MediaGuest for GalleryEpicPlugin {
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

raven_shared_kit::export_raven_plugin!(GalleryEpicPlugin with_types_in raven_shared_kit);
