mod parsers;
mod urls;

use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_http;
use raven_shared_kit::{
    parse_error, session_get, unsupported_error, AuthMode, AuthSessionInfo, CapabilityFlags,
    CommentPage, DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo, HomeFeed,
    HomeSection, HttpRequest, KvPair, MediaKind, NovelChapterContent, NovelDetail, PacingPolicy,
    PluginError, PluginErrorCode, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice,
    UnwrappedMedia, VideoDetail,
};

struct ExhentaiPlugin;

fn header_value<'a>(headers: &'a [KvPair], name: &str) -> Option<&'a str> {
    headers
        .iter()
        .find(|kv| kv.key.eq_ignore_ascii_case(name))
        .map(|kv| kv.value.as_str())
}

fn fetch_html(url: &str, force_reload: bool) -> Result<(String, String), PluginError> {
    let mut headers = vec![KvPair {
        key: "Referer".to_string(),
        value: format!("{}/", urls::BASE_URL),
    }];
    if force_reload {
        headers.push(KvPair {
            key: "Cache-Control".to_string(),
            value: "no-cache".to_string(),
        });
    }
    let resp = host_http::send(&HttpRequest {
        method: "GET".to_string(),
        url: url.to_string(),
        headers,
        body: None,
        profile: "page".to_string(),
        timeout_ms: Some(15_000),
    })?;
    if header_value(&resp.headers, "cf-mitigated")
        .is_some_and(|v| v.eq_ignore_ascii_case("challenge"))
    {
        return Err(PluginError {
            code: PluginErrorCode::ChallengeRequired,
            detail: "ExHentai requires browser challenge verification".to_string(),
            retry_after_secs: None,
        });
    }
    match resp.status {
        200..=299 => {
            let final_url = if resp.final_url.is_empty() {
                url.to_string()
            } else {
                resp.final_url
            };
            Ok((String::from_utf8_lossy(&resp.body).into_owned(), final_url))
        }
        401 | 403 => Err(PluginError {
            code: PluginErrorCode::AuthRequired,
            detail: format!("ExHentai access denied (HTTP {})", resp.status),
            retry_after_secs: None,
        }),
        404 | 410 => Err(PluginError {
            code: PluginErrorCode::NotFound,
            detail: format!("ExHentai resource not found (HTTP {})", resp.status),
            retry_after_secs: None,
        }),
        429 => Err(PluginError {
            code: PluginErrorCode::RateLimited,
            detail: "ExHentai rate limited (HTTP 429)".to_string(),
            retry_after_secs: header_value(&resp.headers, "retry-after")
                .and_then(|v| v.trim().parse::<u64>().ok()),
        }),
        status => Err(PluginError {
            code: PluginErrorCode::Network,
            detail: format!("ExHentai request failed with HTTP {status}"),
            retry_after_secs: None,
        }),
    }
}

fn is_valid_pass_hash(raw: &str) -> bool {
    let trimmed = raw.trim();
    (16..=128).contains(&trimmed.len())
        && trimmed
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

impl CoreGuest for ExhentaiPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: urls::SITE_ID.to_string(),
            name: "ExHentai".to_string(),
            primary_kind: MediaKind::Comic,
            supported_kinds: vec![MediaKind::Comic],
            version: "1.0.0".to_string(),
            base_url: urls::BASE_URL.to_string(),
            allowed_hosts: urls::ALLOWED_HOSTS.iter().map(|s| (*s).to_string()).collect(),
            media_hosts: urls::MEDIA_HOSTS.iter().map(|s| (*s).to_string()).collect(),
            account_bucket: urls::ACCOUNT_BUCKET.to_string(),
            capabilities: CapabilityFlags {
                feed: true,
                video: false,
                gallery: true,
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
        format!("exhentai|{}", input.trim())
    }

    fn resolve_link(raw_url: String) -> Result<Option<ResolvedLink>, PluginError> {
        Ok(urls::resolve_link(&raw_url))
    }
}

impl SourcesGuest for ExhentaiPlugin {
    fn load_home(language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let page = Self::load_feed(FeedRequest {
            section_id: "latest".to_string(),
            query: None,
            sort: "newest".to_string(),
            page: 1,
            language,
            media_kind: Some(MediaKind::Comic),
            filters: Vec::new(),
        })?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "latest".to_string(),
                title: "最新画廊".to_string(),
                items: page.items,
            }],
            has_more: page.has_next,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let url = urls::build_feed_url(&req)?;
        let (html, final_url) = fetch_html(&url, false)?;
        parsers::parse_feed(&html, &final_url, req.page)
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        Self::load_feed(req)
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let (_, _, canonical) = urls::canonical_gallery_url(&url).ok_or_else(|| PluginError {
            code: PluginErrorCode::InvalidInput,
            detail: format!("Invalid ExHentai gallery URL: {url}"),
            retry_after_secs: None,
        })?;
        let (html, _) = fetch_html(&canonical, false)?;
        parsers::parse_gallery_detail(&html, &canonical)
    }

    fn load_gallery_page(
        page_url: String,
        prefer_original: bool,
        force_reload: bool,
    ) -> Result<GalleryPageInfo, PluginError> {
        let index = urls::extract_page_index(&page_url)
            .ok_or_else(|| parse_error(format!("Unrecognized gallery page URL: {page_url}")))?;
        let (html, final_url) = fetch_html(&page_url, force_reload)?;
        parsers::parse_gallery_page(&html, &final_url, index, prefer_original)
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
        let (_, _, canonical) = urls::canonical_gallery_from_target(&target_id).ok_or_else(|| {
            PluginError {
                code: PluginErrorCode::InvalidInput,
                detail: format!("Expected gallery id 'gid/token' or URL, got: {target_id}"),
                retry_after_secs: None,
            }
        })?;
        let (html, _) = fetch_html(&canonical, true)?;
        parsers::parse_comments(&html, page)
    }
}

impl AuthGuest for ExhentaiPlugin {
    fn get_auth_mode() -> AuthMode {
        AuthMode::WebviewCookie
    }

    fn default_cookies(host: String) -> Vec<KvPair> {
        if urls::matches_auth_host(&host) {
            vec![KvPair {
                key: "nw".to_string(),
                value: "1".to_string(),
            }]
        } else {
            Vec::new()
        }
    }

    fn validate_session() -> Result<AuthSessionInfo, PluginError> {
        let member_id = session_get("ipb_member_id").unwrap_or_default();
        let pass_hash = session_get("ipb_pass_hash").unwrap_or_default();
        let parsed_id = member_id.trim().parse::<u64>().unwrap_or(0);
        let logged_in = parsed_id > 0 && is_valid_pass_hash(&pass_hash);
        Ok(AuthSessionInfo {
            logged_in,
            account_label: logged_in.then(|| format!("UID {parsed_id}")),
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

impl MediaGuest for ExhentaiPlugin {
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

    fn reload_url_on_error(page_url: String, status_code: u16) -> Option<String> {
        urls::reload_url_on_error(&page_url, status_code)
    }
}

raven_shared_kit::export_raven_plugin!(ExhentaiPlugin with_types_in raven_shared_kit);
