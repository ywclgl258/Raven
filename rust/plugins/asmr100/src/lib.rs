//! `asmr100` (ASMR Online) thin WASM site plugin for Raven v2 (WP-2.3).
//!
//! All HTML/JSON/URL operations delegate to `raven-shared-kit`'s `host_kit` imports so the
//! compiled component stays lean with zero heavy crate dependencies.

mod constants;
mod parsers;
mod parsers_tracks;
mod query;
mod transport;

use constants::{
    API_BASE, AUTH_LOGIN_PATH, BASE_URL, DIR_CIRCLES, DIR_TAGS, DIR_VAS, PAGE_SIZE,
    RELATED_PAGE_SIZE, SECRET_BEARER_TOKEN, SECRET_RECOMMENDER_UUID, SECRET_USERNAME, SITE_ID,
};
use parsers::{
    build_work_description, extract_work_id, parse_directory_page, parse_feed_page,
    parse_related_editions, parse_work_tags, resolve_share_link, voice_actors_from,
    work_item_from_json,
};
use parsers_tracks::parse_track_tree;
use query::{
    build_feed_plan, popular_request_body, sanitize_dsl_value, search_request_body, FeedPlan,
};
use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::{
    parse_error, session_get, session_put, unsupported_error, AuthMode, AuthSessionInfo,
    CommentPage, DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo, HomeFeed,
    HomeSection, KvPair, MediaCard, MediaKind, NovelChapterContent, NovelDetail, PluginError,
    PluginErrorCode, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice, UnwrappedMedia,
    VideoDetail,
};
use transport::{get_api_json, json_escape, post_api_json};

struct Asmr100Plugin;

fn is_empty_search_payload(text: &str) -> bool {
    let works = host_kit::json_get_array(text, "works");
    if !works.is_empty() {
        return false;
    }
    let total = host_kit::json_get_i64(text, "pagination.totalCount").unwrap_or(0);
    total == 0 && text.contains("\"works\"")
}

fn execute_feed_request(req: &FeedRequest) -> Result<FeedPage, PluginError> {
    let page = req.page.max(1);
    let recommender_uuid = session_get(SECRET_RECOMMENDER_UUID).unwrap_or_default();
    let response_text = match build_feed_plan(req, &recommender_uuid) {
        FeedPlan::Empty => {
            return Ok(FeedPage {
                items: Vec::new(),
                page,
                has_next: false,
                next_cursor: None,
            });
        }
        FeedPlan::WorksGet(url) => get_api_json(&url)?,
        FeedPlan::PopularPost(body) => post_api_json("/api/recommender/popular", &body, true)?,
        FeedPlan::RecommendForUserPost(body) => {
            post_api_json("/api/recommender/recommend-for-user", &body, true)?
        }
        FeedPlan::SearchPost {
            body,
            author_circle_fallback_body,
        } => {
            let primary = post_api_json("/api/search/", &body, true)?;
            if let Some(fallback_body) = author_circle_fallback_body {
                if page == 1 && is_empty_search_payload(&primary) {
                    if let Ok(fallback) = post_api_json("/api/search/", &fallback_body, true) {
                        if !is_empty_search_payload(&fallback) {
                            return parse_feed_page(&fallback, page).map_err(parse_error);
                        }
                    }
                }
            }
            primary
        }
    };
    parse_feed_page(&response_text, page).map_err(parse_error)
}

fn resolve_numeric_work_id(work_id: &str) -> Result<i64, PluginError> {
    let normalized = work_id.to_ascii_uppercase();
    let body = search_request_body(&normalized, 1, "release", "desc", false, PAGE_SIZE, None);
    let text = post_api_json("/api/search/", &body, true)?;
    for node in host_kit::json_get_array(&text, "works") {
        let matches = host_kit::json_get_string(&node, "source_id")
            .is_some_and(|s| s.eq_ignore_ascii_case(&normalized));
        if matches {
            if let Some(numeric_id) = host_kit::json_get_i64(&node, "id") {
                return Ok(numeric_id);
            }
        }
    }
    Err(PluginError {
        code: PluginErrorCode::NotFound,
        detail: format!("未在 ASMR Online 索引中找到 {normalized}，可能已下架"),
        retry_after_secs: None,
    })
}

fn load_related_works(
    current_work_id: &str,
    primary_va: Option<&str>,
    circle_name: Option<&str>,
) -> Vec<MediaCard> {
    let keyword = primary_va
        .and_then(sanitize_dsl_value)
        .map(|va| format!("$va:{va}$"))
        .or_else(|| {
            circle_name
                .and_then(sanitize_dsl_value)
                .map(|c| format!("$circle:{c}$"))
        });
    let Some(keyword) = keyword else {
        return Vec::new();
    };
    let body = search_request_body(
        &keyword,
        1,
        "dl_count",
        "desc",
        false,
        RELATED_PAGE_SIZE,
        None,
    );
    let Ok(text) = post_api_json("/api/search/", &body, true) else {
        return Vec::new();
    };
    let mut out = Vec::new();
    for node in host_kit::json_get_array(&text, "works") {
        if let Some((card, _)) = work_item_from_json(&node, false) {
            if !card.id.eq_ignore_ascii_case(current_work_id)
                && !out.iter().any(|existing: &MediaCard| existing.id == card.id)
            {
                out.push(card);
            }
        }
    }
    out
}

impl CoreGuest for Asmr100Plugin {
    fn descriptor() -> SiteDescriptor {
        constants::descriptor()
    }

    fn ping(input: String) -> String {
        format!("{SITE_ID}:{}", host_kit::normalize_url(&input))
    }

    fn resolve_link(raw_url: String) -> Result<Option<ResolvedLink>, PluginError> {
        Ok(resolve_share_link(&raw_url))
    }
}

impl SourcesGuest for Asmr100Plugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let mut sections: Vec<HomeSection> = Vec::new();
        let mut last_err: Option<PluginError> = None;

        let popular_body = popular_request_body(1, " ", false, PAGE_SIZE);
        match post_api_json("/api/recommender/popular", &popular_body, true)
            .and_then(|json| parse_feed_page(&json, 1).map_err(parse_error))
        {
            Ok(page) if !page.items.is_empty() => sections.push(HomeSection {
                id: "recommender".to_string(),
                title: "热门作品".to_string(),
                items: page.items,
            }),
            Ok(_) => {}
            Err(err) => last_err = Some(err),
        }

        let latest_url =
            format!("{API_BASE}/api/works?order=release&sort=desc&page=1&pageSize={PAGE_SIZE}");
        match get_api_json(&latest_url)
            .and_then(|json| parse_feed_page(&json, 1).map_err(parse_error))
        {
            Ok(page) if !page.items.is_empty() => sections.push(HomeSection {
                id: "latest".to_string(),
                title: "最新音声".to_string(),
                items: page.items,
            }),
            Ok(_) => {}
            Err(err) => last_err = Some(err),
        }

        let subtitled_url = format!(
            "{API_BASE}/api/works?order=release&sort=desc&page=1&pageSize={PAGE_SIZE}&subtitle=1"
        );
        match get_api_json(&subtitled_url)
            .and_then(|json| parse_feed_page(&json, 1).map_err(parse_error))
        {
            Ok(page) if !page.items.is_empty() => sections.push(HomeSection {
                id: "subtitled".to_string(),
                title: "带字幕".to_string(),
                items: page.items,
            }),
            Ok(_) => {}
            Err(err) => last_err = Some(err),
        }

        if sections.is_empty() {
            if let Some(err) = last_err {
                return Err(err);
            }
        }
        Ok(HomeFeed {
            sections,
            has_more: true,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        execute_feed_request(&req)
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        execute_feed_request(&req)
    }

    fn load_video_detail(url: String) -> Result<VideoDetail, PluginError> {
        let work_id = extract_work_id(&url)
            .ok_or_else(|| parse_error(format!("无法识别音声作品地址：{url}")))?;
        let numeric_id = resolve_numeric_work_id(&work_id)?;

        let work_json = get_api_json(&format!("{API_BASE}/api/work/{numeric_id}"))?;
        let tracks_json = get_api_json(&format!("{API_BASE}/api/tracks/{numeric_id}?v=2"))?;

        let root_nodes = if tracks_json.trim_start().starts_with('{') {
            vec![tracks_json]
        } else {
            host_kit::json_get_array(&tracks_json, "")
        };
        let summary = parse_track_tree(&root_nodes);
        let image_only = summary.image_count > 0
            && !root_nodes.is_empty()
            && root_nodes.iter().all(|n| {
                host_kit::json_get_string(n, "type").is_some_and(|t| t.eq_ignore_ascii_case("image"))
            });
        if summary.streams.is_empty() && !image_only {
            return Err(parse_error("作品没有可播放的音轨，可能已下架或为空"));
        }

        let mut item = work_item_from_json(&work_json, true)
            .map(|(card, _)| card)
            .unwrap_or_else(|| MediaCard {
                site_id: SITE_ID.to_string(),
                id: work_id.clone(),
                title: format!("音声 {work_id}"),
                url: format!("{BASE_URL}/work/{work_id}"),
                cover_url: format!("{API_BASE}/api/cover/{numeric_id}.jpg?type=main"),
                kind: MediaKind::Audio,
                subtitle: None,
                duration_seconds: None,
                page_count: None,
                tags: parse_work_tags(&work_json),
                extra: Vec::new(),
            });
        item.id = work_id.clone();
        item.url = format!("{BASE_URL}/work/{work_id}");
        if item.duration_seconds.is_none() && summary.total_duration_seconds > 0 {
            item.duration_seconds = Some(summary.total_duration_seconds);
        }
        if !item.extra.iter().any(|kv| kv.key == "apiId") {
            item.extra.push(KvPair {
                key: "apiId".to_string(),
                value: numeric_id.to_string(),
            });
        }
        if summary.subtitle_count > 0 {
            item.extra.push(KvPair {
                key: "subtitleCount".to_string(),
                value: summary.subtitle_count.to_string(),
            });
        }
        if summary.script_count > 0 {
            item.extra.push(KvPair {
                key: "scriptCount".to_string(),
                value: summary.script_count.to_string(),
            });
        }
        if summary.image_count > 0 {
            item.extra.push(KvPair {
                key: "imageCount".to_string(),
                value: summary.image_count.to_string(),
            });
        }

        let authors = voice_actors_from(&work_json);
        let description = build_work_description(&work_json, &work_id, &summary);
        let mut related = parse_related_editions(&work_json, &work_id);
        let fetched_related = load_related_works(
            &work_id,
            authors.first().map(String::as_str),
            item.subtitle.as_deref(),
        );
        for candidate in fetched_related {
            if !related.iter().any(|existing| existing.id == candidate.id) {
                related.push(candidate);
            }
            if related.len() >= RELATED_PAGE_SIZE as usize {
                break;
            }
        }
        related.truncate(RELATED_PAGE_SIZE as usize);

        Ok(VideoDetail {
            item,
            description,
            authors,
            streams: summary.streams,
            download_streams: summary.download_streams,
            subtitles: summary.subtitles,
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

    fn load_directory(scope: String, page: u32) -> Result<DirectoryPage, PluginError> {
        let normalized_scope = scope.trim().to_ascii_lowercase();
        let path = match normalized_scope.as_str() {
            DIR_TAGS => "/api/tags/",
            DIR_VAS => "/api/vas/",
            DIR_CIRCLES => "/api/circles/",
            _ => return Err(unsupported_error("load-directory")),
        };
        let json = get_api_json(&format!("{API_BASE}{path}"))?;
        Ok(parse_directory_page(&json, &normalized_scope, page))
    }

    fn load_series(_url: String) -> Result<SeriesDetail, PluginError> {
        Err(unsupported_error("load-series"))
    }

    fn load_comments(_target_id: String, _page: u32) -> Result<CommentPage, PluginError> {
        Err(unsupported_error("load-comments"))
    }
}

impl AuthGuest for Asmr100Plugin {
    fn get_auth_mode() -> AuthMode {
        AuthMode::Jwt
    }

    fn default_cookies(_host: String) -> Vec<KvPair> {
        Vec::new()
    }

    fn validate_session() -> Result<AuthSessionInfo, PluginError> {
        let token = session_get(SECRET_BEARER_TOKEN).filter(|t| !t.trim().is_empty());
        let logged_in = token.is_some();
        let account_label = if logged_in {
            session_get(SECRET_USERNAME).filter(|u| !u.trim().is_empty())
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
        username: String,
        password: String,
    ) -> Result<AuthSessionInfo, PluginError> {
        let trimmed = username.trim();
        if trimmed.is_empty() || password.is_empty() {
            return Err(PluginError {
                code: PluginErrorCode::AuthRequired,
                detail: "请填写用户名和密码".to_string(),
                retry_after_secs: None,
            });
        }
        let body = format!(
            "{{\"name\":{},\"password\":{}}}",
            json_escape(trimmed),
            json_escape(&password)
        );
        let text = post_api_json(AUTH_LOGIN_PATH, &body, false)?;
        let token = host_kit::json_get_string(&text, "token")
            .map(|t| t.trim().to_string())
            .filter(|t| !t.is_empty())
            .ok_or_else(|| parse_error("登录响应缺少令牌，请稍后重试"))?;
        let resolved_name = host_kit::json_get_string(&text, "user.name")
            .map(|n| n.trim().to_string())
            .filter(|n| !n.is_empty())
            .unwrap_or_else(|| trimmed.to_string());

        session_put(SECRET_BEARER_TOKEN, &token)?;
        session_put(SECRET_USERNAME, &resolved_name)?;
        if !resolved_name.eq_ignore_ascii_case("guest") {
            if let Some(uuid) = host_kit::json_get_string(&text, "user.recommenderUuid")
                .map(|u| u.trim().to_string())
                .filter(|u| !u.is_empty())
            {
                let _ = session_put(SECRET_RECOMMENDER_UUID, &uuid);
            }
        }
        Ok(AuthSessionInfo {
            logged_in: true,
            account_label: Some(resolved_name),
            expires_at_ms: None,
        })
    }
}

impl MediaGuest for Asmr100Plugin {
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

raven_shared_kit::export_raven_plugin!(Asmr100Plugin with_types_in raven_shared_kit);
