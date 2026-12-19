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

const SITE_ID: &str = "xxcosplay";
const BASE_URL: &str = "https://xxcosplay.com";
const ALLOWED_HOSTS: &[&str] = &["xxcosplay.com", "www.xxcosplay.com"];
const ALBUM_PATH_RE: &str = r"^/albums/([^/]+)/?$";

struct XxCosplayPlugin;

fn parse_album_link(raw_url: &str) -> Option<(String, String)> {
    if !host_matches(raw_url, ALLOWED_HOSTS) {
        return None;
    }
    let slug = host_kit::regex_find(ALBUM_PATH_RE, url_path(raw_url), 1)?;
    if slug.is_empty() || slug == "." || slug == ".." {
        return None;
    }
    Some((slug.clone(), format!("{BASE_URL}/albums/{slug}")))
}

fn parse_cards(html: &str) -> Vec<MediaCard> {
    let mut seen = Vec::new();
    let mut items = Vec::new();
    for card_html in host_kit::html_select_html(html, "main a.break-inside-avoid[href]") {
        let Some(href) = host_kit::html_select_first_attr(&card_html, "a[href]", "href") else {
            continue;
        };
        let Some(abs_url) = host_kit::resolve_url(BASE_URL, &href) else {
            continue;
        };
        let Some((id, canonical)) = parse_album_link(&abs_url) else {
            continue;
        };
        if seen.iter().any(|s: &String| s == &id) {
            continue;
        }
        let title = host_kit::html_select_first_text(&card_html, "h3")
            .map(|t| host_kit::clean_text(&host_kit::decode_html_entities(&t)))
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        let cover_url = host_kit::html_select_first_attr(&card_html, "img", "data-src")
            .or_else(|| host_kit::html_select_first_attr(&card_html, "img", "src"))
            .and_then(|s| host_kit::resolve_url(BASE_URL, &s))
            .unwrap_or_default();
        seen.push(id.clone());
        items.push(MediaCard {
            site_id: SITE_ID.to_string(),
            id,
            title,
            url: canonical,
            cover_url,
            kind: MediaKind::Photo,
            subtitle: None,
            duration_seconds: None,
            page_count: None,
            tags: Vec::new(),
            extra: Vec::new(),
        });
    }
    items
}

fn append_page(base: &str, page: u32) -> String {
    if page <= 1 {
        base.to_string()
    } else if base.contains('?') {
        format!("{base}&page={page}")
    } else {
        format!("{base}?page={page}")
    }
}

fn load_feed_url(url: &str, page: u32) -> Result<FeedPage, PluginError> {
    let html = http_get_text(url, referer_header(BASE_URL), "page")?;
    let items = parse_cards(&html);
    let next_marker = format!("page={}", page.max(1) + 1);
    let has_next = html.contains(&next_marker);
    Ok(FeedPage {
        items,
        page: page.max(1),
        has_next,
        next_cursor: None,
    })
}

impl CoreGuest for XxCosplayPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "XXCosplay".to_string(),
            primary_kind: MediaKind::Photo,
            supported_kinds: vec![MediaKind::Photo],
            version: "1.0.0".to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: ALLOWED_HOSTS.iter().map(|s| s.to_string()).collect(),
            media_hosts: vec!["media.xxcosplay.com".to_string()],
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

impl SourcesGuest for XxCosplayPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let latest = load_feed_url(&format!("{BASE_URL}/"), 1)?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "latest".to_string(),
                title: "最新作品".to_string(),
                items: latest.items,
            }],
            has_more: latest.has_next,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let page = req.page.max(1);
        load_feed_url(&append_page(&format!("{BASE_URL}/"), page), page)
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let query = req.query.as_deref().unwrap_or("").trim();
        if query.is_empty() {
            return Self::load_feed(req);
        }
        let page = req.page.max(1);
        let url = append_page(
            &format!("{BASE_URL}/search?q={}", url_encode_component(query)),
            page,
        );
        load_feed_url(&url, page)
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let (id, canonical) = parse_album_link(&url)
            .ok_or_else(|| parse_error(format!("无效 XXCosplay 地址：{url}")))?;
        let html = http_get_text(&canonical, referer_header(BASE_URL), "page")?;
        let title = host_kit::html_select_first_text(&html, "main article > header h1, h1")
            .map(|t| host_kit::clean_text(&host_kit::decode_html_entities(&t)))
            .filter(|t| !t.is_empty())
            .unwrap_or_else(|| id.clone());

        let raw_imgs = {
            let ds = host_kit::html_select_attr(
                &html,
                "main article > [data-controller=\"lightbox\"] a[data-src]",
                "data-src",
            );
            if !ds.is_empty() {
                ds
            } else {
                host_kit::html_select_attr(&html, "main article img", "src")
            }
        };
        let mut seen = Vec::new();
        let mut pages = Vec::new();
        for raw in raw_imgs {
            let Some(resolved) = host_kit::resolve_url(&canonical, raw.trim()) else {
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
        let cover_url = host_kit::html_select_first_attr(&html, "meta[property=\"og:image\"]", "content")
            .filter(|s| !s.is_empty())
            .or_else(|| pages.first().map(|p| p.page_url.clone()))
            .unwrap_or_default();
        let authors = host_kit::html_select_text(&html, "main article > header a[href^=\"/artists/\"]")
            .into_iter()
            .map(|s| host_kit::clean_text(&s))
            .filter(|s| !s.is_empty())
            .collect();
        let tags = host_kit::html_select_text(&html, "main article > header a[href^=\"/tags/\"]")
            .into_iter()
            .map(|s| host_kit::clean_text(&s))
            .filter(|s| !s.is_empty())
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
            description: String::new(),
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
        let section = if scope == "tags" { "tags" } else { "artists" };
        let url = append_page(&format!("{BASE_URL}/{section}"), page);
        let html = http_get_text(&url, referer_header(BASE_URL), "page")?;
        let sel = if section == "artists" {
            "main article a.break-inside-avoid[href]"
        } else {
            "main article .grid a[href]"
        };
        let mut entries = Vec::new();
        for node in host_kit::html_select_html(&html, sel) {
            let Some(href) = host_kit::html_select_first_attr(&node, "a[href]", "href") else {
                continue;
            };
            let Some(abs_url) = host_kit::resolve_url(BASE_URL, &href) else {
                continue;
            };
            let name = host_kit::html_select_first_text(&node, "p")
                .map(|t| host_kit::clean_text(&t))
                .unwrap_or_default();
            if name.is_empty() {
                continue;
            }
            let slug = abs_url
                .trim_end_matches('/')
                .rsplit('/')
                .next()
                .unwrap_or("")
                .to_string();
            entries.push(DirectoryEntry {
                id: slug.clone(),
                name,
                slug,
                url: abs_url,
                count: None,
                cover_url: host_kit::html_select_first_attr(&node, "img", "src"),
            });
        }
        Ok(DirectoryPage {
            entries,
            page,
            has_next: html.contains(&format!("page={}", page + 1)),
        })
    }

    fn load_series(_url: String) -> Result<SeriesDetail, PluginError> {
        Err(unsupported_error("load-series"))
    }

    fn load_comments(_target_id: String, _page: u32) -> Result<CommentPage, PluginError> {
        Err(unsupported_error("load-comments"))
    }
}

impl AuthGuest for XxCosplayPlugin {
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

impl MediaGuest for XxCosplayPlugin {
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

raven_shared_kit::export_raven_plugin!(XxCosplayPlugin with_types_in raven_shared_kit);
