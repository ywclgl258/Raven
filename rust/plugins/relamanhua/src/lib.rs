use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::{host_http, host_kit};
use raven_shared_kit::{
    host_matches, parse_error, referer_header, session_get, unsupported_error,
    url_encode_component, url_path, AuthMode, AuthSessionInfo, CapabilityFlags, CommentPage,
    DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo, GalleryPageRef, HomeFeed,
    HomeSection, HttpRequest, KvPair, MediaCard, MediaKind, NovelChapterContent, NovelDetail,
    PacingPolicy, PluginError, PluginErrorCode, ResolvedLink, SeriesChapterRef, SeriesDetail,
    SiteDescriptor, StripSlice, UnwrappedMedia, VideoDetail,
};

const SITE_ID: &str = "relamanhua";
const BASE_URL: &str = "https://m.relamanhua.org";
const API_BASE: &str = "https://mapi.hotmangasg.com/api/v3";
const WEB_COMIC_PREFIX: &str = "/v2h5/details/comic";
const ALLOWED_HOSTS: &[&str] = &[
    "m.relamanhua.org",
    "relamanhua.com",
    "2024manga.com",
    "manga2026.xyz",
    "mapi.hotmangasg.com",
];
const MEDIA_HOSTS: &[&str] = &[
    "mangafunb.fun",
    "mangafuna.xyz",
    "mangafunc.fun",
    "hotmangasg.com",
    "manga2026.xyz",
];
const PAGE_SIZE: u32 = 30;

struct RelamanhuaPlugin;

fn fetch_api(url: &str) -> Result<String, PluginError> {
    let mut headers = referer_header(BASE_URL);
    headers.push(KvPair {
        key: "platform".to_string(),
        value: "3".to_string(),
    });
    let resp = host_http::send(&HttpRequest {
        method: "GET".to_string(),
        url: url.to_string(),
        headers,
        body: None,
        profile: "api".to_string(),
        timeout_ms: Some(15_000),
    })?;
    match resp.status {
        200..=299 => Ok(String::from_utf8_lossy(&resp.body).into_owned()),
        401 | 403 => Err(PluginError {
            code: PluginErrorCode::AuthRequired,
            detail: format!("Relamanhua access denied (HTTP {})", resp.status),
            retry_after_secs: None,
        }),
        404 => Err(PluginError {
            code: PluginErrorCode::NotFound,
            detail: "Relamanhua resource not found".to_string(),
            retry_after_secs: None,
        }),
        429 => Err(PluginError {
            code: PluginErrorCode::RateLimited,
            detail: "Relamanhua rate limited".to_string(),
            retry_after_secs: None,
        }),
        s => Err(PluginError {
            code: PluginErrorCode::Network,
            detail: format!("Relamanhua HTTP {s}"),
            retry_after_secs: None,
        }),
    }
}

fn parse_path_word(url: &str) -> Option<String> {
    if !host_matches(url, ALLOWED_HOSTS) {
        return None;
    }
    let segs: Vec<&str> = url_path(url)
        .trim_matches('/')
        .split('/')
        .filter(|s| !s.is_empty())
        .collect();
    if let Some(idx) = segs.iter().position(|&s| s == "comic" || s == "comicContent") {
        return segs.get(idx + 1).map(|s| (*s).to_string());
    }
    None
}

fn parse_chapter_uuid(url: &str) -> Option<String> {
    if !host_matches(url, ALLOWED_HOSTS) {
        return None;
    }
    let segs: Vec<&str> = url_path(url)
        .trim_matches('/')
        .split('/')
        .filter(|s| !s.is_empty())
        .collect();
    if let Some(idx) = segs.iter().position(|&s| s == "comicContent") {
        return segs.get(idx + 2).map(|s| (*s).to_string());
    }
    if let Some(idx) = segs.iter().position(|&s| s == "chapter") {
        return segs.get(idx + 1).map(|s| (*s).to_string());
    }
    None
}

fn parse_summary_card(raw_obj: &str) -> Option<MediaCard> {
    let prefix = if host_kit::json_get_string(raw_obj, "comic.path_word").is_some() {
        "comic."
    } else {
        ""
    };
    let path_word = host_kit::json_get_string(raw_obj, &format!("{prefix}path_word"))?;
    let name = host_kit::json_get_string(raw_obj, &format!("{prefix}name"))?;
    if path_word.trim().is_empty() || name.trim().is_empty() {
        return None;
    }
    let cover_url = host_kit::json_get_string(raw_obj, &format!("{prefix}cover")).unwrap_or_default();
    let updated = host_kit::json_get_string(raw_obj, &format!("{prefix}datetime_updated"));
    let tags: Vec<String> = host_kit::json_get_array(raw_obj, &format!("{prefix}theme"))
        .into_iter()
        .filter_map(|t| host_kit::json_get_string(&t, "name"))
        .collect();

    Some(MediaCard {
        site_id: SITE_ID.to_string(),
        id: path_word.clone(),
        title: host_kit::clean_text(&name),
        url: format!("{BASE_URL}{WEB_COMIC_PREFIX}/{path_word}"),
        cover_url,
        kind: MediaKind::SerialComic,
        subtitle: updated,
        duration_seconds: None,
        page_count: None,
        tags,
        extra: Vec::new(),
    })
}

fn parse_feed(raw_json: &str, page: u32, offset: u32) -> FeedPage {
    let items: Vec<MediaCard> = host_kit::json_get_array(raw_json, "results.list")
        .iter()
        .filter_map(|el| parse_summary_card(el))
        .collect();
    let total = host_kit::json_get_i64(raw_json, "results.total").unwrap_or(items.len() as i64);
    let next_offset = (offset as i64) + (items.len() as i64);
    let has_next = !items.is_empty() && next_offset < total;
    let cur = page.max(1);
    FeedPage {
        items,
        page: cur,
        has_next,
        next_cursor: has_next.then(|| (cur + 1).to_string()),
    }
}

impl CoreGuest for RelamanhuaPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "热辣漫画".to_string(),
            primary_kind: MediaKind::SerialComic,
            supported_kinds: vec![MediaKind::SerialComic],
            version: "1.0.0".to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: ALLOWED_HOSTS.iter().map(|s| (*s).to_string()).collect(),
            media_hosts: MEDIA_HOSTS.iter().map(|s| (*s).to_string()).collect(),
            account_bucket: SITE_ID.to_string(),
            capabilities: CapabilityFlags {
                feed: true,
                video: false,
                gallery: true,
                novel: false,
                search: true,
                directory: false,
                series: true,
                comments: false,
                auth: true,
                media_unwrap: false,
                image_unscramble: false,
                link_resolve: true,
                account_write: false,
            },
            pacing: PacingPolicy {
                min_interval_ms: 500,
                image_interval_ms: 150,
                burst: 3,
                rate_limit_cooldown_ms: 5_000,
                pace_media_requests: false,
                pace_image_hosts: false,
            },
        }
    }

    fn ping(input: String) -> String {
        format!("{SITE_ID}|{}", input.trim())
    }

    fn resolve_link(raw_url: String) -> Result<Option<ResolvedLink>, PluginError> {
        let Some(path_word) = parse_path_word(&raw_url) else {
            return Ok(None);
        };
        if let Some(uuid) = parse_chapter_uuid(&raw_url) {
            return Ok(Some(ResolvedLink {
                site_id: SITE_ID.to_string(),
                kind: MediaKind::SerialComic,
                target_id: format!("{path_word}:{uuid}"),
                canonical_url: format!("{BASE_URL}/v2h5/comicContent/{path_word}/{uuid}"),
            }));
        }
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::SerialComic,
            target_id: path_word.clone(),
            canonical_url: format!("{BASE_URL}{WEB_COMIC_PREFIX}/{path_word}"),
        }))
    }
}

impl SourcesGuest for RelamanhuaPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let page = Self::load_feed(FeedRequest {
            section_id: "latest".to_string(),
            query: None,
            sort: "newest".to_string(),
            page: 1,
            language: "all".to_string(),
            media_kind: Some(MediaKind::SerialComic),
            filters: Vec::new(),
        })?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "latest".to_string(),
                title: "最近更新".to_string(),
                items: page.items,
            }],
            has_more: page.has_next,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        if req.query.as_deref().is_some_and(|q| !q.trim().is_empty()) {
            return Self::search(req);
        }
        let page = req.page.max(1);
        let offset = (page - 1).saturating_mul(PAGE_SIZE);
        let section = req.section_id.trim().to_ascii_lowercase();
        let url = if let Some(period) = section.strip_prefix("rank_") {
            format!(
                "{API_BASE}/ranks?type=1&date_type={period}&audience_type=male&limit={PAGE_SIZE}&offset={offset}&platform=3"
            )
        } else {
            let ordering = if req.sort.eq_ignore_ascii_case("popular") || section == "popular" {
                "-popular"
            } else {
                "-datetime_updated"
            };
            format!(
                "{API_BASE}/comics?free_type=1&ordering={ordering}&limit={PAGE_SIZE}&offset={offset}&platform=3"
            )
        };
        let raw = fetch_api(&url)?;
        Ok(parse_feed(&raw, page, offset))
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let query = req.query.as_deref().unwrap_or("").trim();
        let page = req.page.max(1);
        let offset = (page - 1).saturating_mul(PAGE_SIZE);
        let url = format!(
            "{API_BASE}/search/comic?format=json&platform=3&q={}&limit={PAGE_SIZE}&offset={offset}",
            url_encode_component(query)
        );
        let raw = fetch_api(&url)?;
        Ok(parse_feed(&raw, page, offset))
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let path_word = parse_path_word(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid Relamanhua URL: {url}"),
            retry_after_secs: None,
        })?;
        let uuid = parse_chapter_uuid(&url)
            .ok_or_else(|| parse_error("Relamanhua gallery URL missing chapter UUID"))?;
        let raw = fetch_api(&format!(
            "{API_BASE}/comic/{path_word}/chapter/{uuid}?platform=3"
        ))?;
        let imgs: Vec<String> = host_kit::json_get_array(&raw, "results.chapter.contents")
            .into_iter()
            .filter_map(|el| host_kit::json_get_string(&el, "url"))
            .filter(|u| !u.trim().is_empty())
            .collect();
        if imgs.is_empty() {
            return Err(parse_error("Relamanhua chapter returned no images"));
        }
        let title = host_kit::json_get_string(&raw, "results.chapter.name")
            .unwrap_or_else(|| uuid.clone());
        let pages: Vec<GalleryPageRef> = imgs
            .iter()
            .enumerate()
            .map(|(i, img)| GalleryPageRef {
                index: (i + 1) as u32,
                page_url: format!("{BASE_URL}/v2h5/comicContent/{path_word}/{uuid}#{}", i + 1),
                thumbnail_url: Some(img.clone()),
            })
            .collect();
        let total_pages = pages.len() as u32;
        Ok(GalleryDetail {
            item: MediaCard {
                site_id: SITE_ID.to_string(),
                id: format!("{path_word}:{uuid}"),
                title,
                url: format!("{BASE_URL}/v2h5/comicContent/{path_word}/{uuid}"),
                cover_url: imgs.first().cloned().unwrap_or_default(),
                kind: MediaKind::SerialComic,
                subtitle: None,
                duration_seconds: None,
                page_count: Some(total_pages),
                tags: Vec::new(),
                extra: Vec::new(),
            },
            description: String::new(),
            authors: Vec::new(),
            pages,
            total_pages,
            related: Vec::new(),
        })
    }

    fn load_gallery_page(
        page_url: String,
        _prefer_original: bool,
        _force_reload: bool,
    ) -> Result<GalleryPageInfo, PluginError> {
        let path_word = parse_path_word(&page_url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid Relamanhua page URL: {page_url}"),
            retry_after_secs: None,
        })?;
        let uuid = parse_chapter_uuid(&page_url)
            .ok_or_else(|| parse_error("Relamanhua page URL missing chapter UUID"))?;
        let page_num = page_url
            .split_once('#')
            .and_then(|(_, f)| f.trim().parse::<u32>().ok())
            .filter(|&n| n > 0)
            .unwrap_or(1);
        let raw = fetch_api(&format!(
            "{API_BASE}/comic/{path_word}/chapter/{uuid}?platform=3"
        ))?;
        let imgs: Vec<String> = host_kit::json_get_array(&raw, "results.chapter.contents")
            .into_iter()
            .filter_map(|el| host_kit::json_get_string(&el, "url"))
            .filter(|u| !u.trim().is_empty())
            .collect();
        let image_url = imgs
            .get(page_num.saturating_sub(1) as usize)
            .cloned()
            .ok_or_else(|| parse_error(format!("Relamanhua page {page_num} out of range")))?;
        Ok(GalleryPageInfo {
            index: page_num,
            page_url,
            image_url: image_url.clone(),
            original_url: Some(image_url),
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

    fn load_series(url: String) -> Result<SeriesDetail, PluginError> {
        let path_word = parse_path_word(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid Relamanhua series URL: {url}"),
            retry_after_secs: None,
        })?;
        let detail_raw = fetch_api(&format!("{API_BASE}/comic2/{path_word}?platform=3"))?;
        let title = host_kit::json_get_string(&detail_raw, "results.comic.name")
            .ok_or_else(|| parse_error("Relamanhua series missing comic.name"))?;
        let cover_url = host_kit::json_get_string(&detail_raw, "results.comic.cover")
            .unwrap_or_default();
        let brief = host_kit::json_get_string(&detail_raw, "results.comic.brief")
            .unwrap_or_default();
        let status = host_kit::json_get_string(&detail_raw, "results.comic.status.display")
            .unwrap_or_default();
        let authors: Vec<String> = host_kit::json_get_array(&detail_raw, "results.comic.author")
            .into_iter()
            .filter_map(|a| host_kit::json_get_string(&a, "name"))
            .collect();
        let tags: Vec<String> = host_kit::json_get_array(&detail_raw, "results.comic.theme")
            .into_iter()
            .filter_map(|t| host_kit::json_get_string(&t, "name"))
            .collect();

        let chap_raw = fetch_api(&format!(
            "{API_BASE}/comic/{path_word}/group/default/chapters?limit=100&offset=0"
        ))?;
        let chapters: Vec<SeriesChapterRef> = host_kit::json_get_array(&chap_raw, "results.list")
            .into_iter()
            .enumerate()
            .filter_map(|(i, c)| {
                let uuid = host_kit::json_get_string(&c, "uuid")?;
                let name = host_kit::json_get_string(&c, "name").unwrap_or_else(|| uuid.clone());
                let updated = host_kit::json_get_string(&c, "datetime_created");
                Some(SeriesChapterRef {
                    id: uuid.clone(),
                    title: name,
                    url: format!("{BASE_URL}/v2h5/comicContent/{path_word}/{uuid}"),
                    order: i as u32,
                    updated_label: updated,
                })
            })
            .collect();

        Ok(SeriesDetail {
            item: MediaCard {
                site_id: SITE_ID.to_string(),
                id: path_word.clone(),
                title: host_kit::clean_text(&title),
                url: format!("{BASE_URL}{WEB_COMIC_PREFIX}/{path_word}"),
                cover_url,
                kind: MediaKind::SerialComic,
                subtitle: (!status.is_empty()).then_some(status.clone()),
                duration_seconds: None,
                page_count: Some(chapters.len() as u32),
                tags,
                extra: Vec::new(),
            },
            description: brief,
            authors,
            chapters,
            is_completed: status.contains("完结") || status.contains("完結"),
        })
    }

    fn load_comments(_target_id: String, _page: u32) -> Result<CommentPage, PluginError> {
        Err(unsupported_error("load-comments"))
    }
}

impl AuthGuest for RelamanhuaPlugin {
    fn get_auth_mode() -> AuthMode {
        AuthMode::WebviewCookie
    }

    fn default_cookies(_host: String) -> Vec<KvPair> {
        Vec::new()
    }

    fn validate_session() -> Result<AuthSessionInfo, PluginError> {
        let token = session_get("token").unwrap_or_default();
        let logged_in = !token.trim().is_empty();
        Ok(AuthSessionInfo {
            logged_in,
            account_label: logged_in.then(|| "Cookie".to_string()),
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

impl MediaGuest for RelamanhuaPlugin {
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

raven_shared_kit::export_raven_plugin!(RelamanhuaPlugin with_types_in raven_shared_kit);
