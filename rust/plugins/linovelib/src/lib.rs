mod parsers;

use parsers::{BASE_URL, SITE_ID};
use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::{host_http, host_kit};
use raven_shared_kit::{
    parse_error, unsupported_error, AuthMode, AuthSessionInfo, CapabilityFlags, CommentPage,
    DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo, HomeFeed, HomeSection,
    HttpRequest, KvPair, MediaKind, NovelChapterContent, NovelDetail, PacingPolicy, PluginError,
    PluginErrorCode, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice, UnwrappedMedia,
    VideoDetail, WitHostKit,
};

const DESKTOP_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36";
const PAGE_THRESHOLD: usize = 20;
const MAX_SUBPAGES: usize = 20;

struct SectionSpec {
    id: &'static str,
    title: &'static str,
    default_sort: &'static str,
}

const SECTIONS: &[SectionSpec] = &[
    SectionSpec {
        id: "lastupdate",
        title: "最近更新",
        default_sort: "newest",
    },
    SectionSpec {
        id: "postdate",
        title: "最新入库",
        default_sort: "newest",
    },
    SectionSpec {
        id: "newhot",
        title: "新书榜",
        default_sort: "trending",
    },
    SectionSpec {
        id: "weekvisit",
        title: "周点击榜",
        default_sort: "views_week",
    },
    SectionSpec {
        id: "monthvisit",
        title: "月点击榜",
        default_sort: "views_month",
    },
    SectionSpec {
        id: "goodnum",
        title: "收藏榜",
        default_sort: "likes",
    },
    SectionSpec {
        id: "weekvote",
        title: "周推荐榜",
        default_sort: "default",
    },
    SectionSpec {
        id: "monthvote",
        title: "月推荐榜",
        default_sort: "default",
    },
    SectionSpec {
        id: "weekflower",
        title: "周鲜花榜",
        default_sort: "default",
    },
    SectionSpec {
        id: "monthflower",
        title: "月鲜花榜",
        default_sort: "default",
    },
    SectionSpec {
        id: "weekegg",
        title: "周鸡蛋榜",
        default_sort: "default",
    },
    SectionSpec {
        id: "monthegg",
        title: "月鸡蛋榜",
        default_sort: "default",
    },
    SectionSpec {
        id: "full",
        title: "完结精选",
        default_sort: "popular",
    },
];

const HOME_SHELVES: &[&str] = &["monthvisit", "weekvisit", "full"];

struct LinovelibPlugin;

fn default_headers() -> Vec<KvPair> {
    vec![
        KvPair {
            key: "User-Agent".to_string(),
            value: DESKTOP_UA.to_string(),
        },
        KvPair {
            key: "Referer".to_string(),
            value: format!("{BASE_URL}/"),
        },
        KvPair {
            key: "Accept-Language".to_string(),
            value: "zh-CN,zh;q=0.9".to_string(),
        },
    ]
}

fn find_header<'a>(headers: &'a [KvPair], name: &str) -> Option<&'a str> {
    headers
        .iter()
        .find(|kv| kv.key.eq_ignore_ascii_case(name))
        .map(|kv| kv.value.as_str())
}

fn is_challenge_html(html: &str, content_markers: &[&str]) -> bool {
    let lower = html.to_ascii_lowercase();
    lower.contains("just a moment")
        || lower.contains("checking your browser")
        || lower.contains("cf-mitigated")
        || lower.contains("cf-challenge")
        || (["challenge-platform", "cf-chl", "ddos-guard"]
            .iter()
            .any(|marker| lower.contains(marker))
            && !content_markers.iter().any(|marker| lower.contains(marker)))
}

fn get_page_text(url: &str, content_markers: &[&str]) -> Result<String, PluginError> {
    let resp = host_http::send(&HttpRequest {
        method: "GET".to_string(),
        url: url.to_string(),
        headers: default_headers(),
        body: None,
        profile: "page".to_string(),
        timeout_ms: Some(15_000),
    })?;
    let html = String::from_utf8_lossy(&resp.body).into_owned();
    let challenge = find_header(&resp.headers, "cf-mitigated")
        .is_some_and(|value| value.eq_ignore_ascii_case("challenge"))
        || is_challenge_html(&html, content_markers);
    if !(200..300).contains(&resp.status) {
        let (code, detail, retry_after_secs) = match resp.status {
            403 if challenge => (
                PluginErrorCode::ChallengeRequired,
                "哔哩轻小说触发人机验证 (HTTP 403)".to_string(),
                None,
            ),
            403 => (
                PluginErrorCode::Network,
                "哔哩轻小说拒绝访问 (HTTP 403)".to_string(),
                None,
            ),
            404 => (
                PluginErrorCode::NotFound,
                "轻小说页面不存在 (HTTP 404)".to_string(),
                None,
            ),
            429 => (
                PluginErrorCode::RateLimited,
                "哔哩轻小说请求过于频繁 (HTTP 429)".to_string(),
                find_header(&resp.headers, "retry-after")
                    .and_then(|v| v.trim().parse::<u64>().ok()),
            ),
            503 => (
                PluginErrorCode::Network,
                "哔哩轻小说服务暂不可用 (HTTP 503)".to_string(),
                None,
            ),
            status => (
                PluginErrorCode::Network,
                format!("哔哩轻小说请求失败 (HTTP {status})"),
                None,
            ),
        };
        return Err(PluginError {
            code,
            detail,
            retry_after_secs,
        });
    }
    if challenge {
        return Err(PluginError {
            code: PluginErrorCode::ChallengeRequired,
            detail: "哔哩轻小说触发人机验证，请稍后重试".to_string(),
            retry_after_secs: None,
        });
    }
    Ok(html)
}

fn resolve_section(section_id: &str, sort: &str) -> &'static SectionSpec {
    let sort_norm = sort.trim().to_ascii_lowercase();
    let section_id = if section_id == "allvisit" {
        "monthvisit"
    } else {
        section_id
    };
    if let Some(selected) = SECTIONS.iter().find(|s| s.id == section_id) {
        if sort_norm.is_empty()
            || sort_norm == "default"
            || selected.default_sort == "default"
            || sort_norm == selected.default_sort
            || (sort_norm == "newest" && matches!(selected.id, "lastupdate" | "postdate" | "full"))
        {
            return selected;
        }
    }
    let sort = if sort_norm == "views" {
        "views_month"
    } else {
        &sort_norm
    };
    SECTIONS
        .iter()
        .find(|s| sort != "default" && s.default_sort == sort)
        .unwrap_or(&SECTIONS[0])
}

fn section_path(section_id: &str, sort: &str, page: u32) -> String {
    if let Some(id @ (1..=15 | 17 | 18)) = section_id
        .strip_prefix("wenku_")
        .and_then(|s| s.parse::<u8>().ok())
    {
        return format!("/modules/article/toplist.php?order=lastupdate&sortid={id}&page={page}");
    }
    match resolve_section(section_id, sort).id {
        "full" => format!("/topfull/allvisit/{page}.html"),
        id => format!("/top/{id}/{page}.html"),
    }
}

fn load_section_page(section_id: &str, sort: &str, page: u32) -> Result<FeedPage, PluginError> {
    let page = page.max(1);
    let path = section_path(section_id, sort, page);
    let html = get_page_text(&format!("{BASE_URL}{path}"), &["rank_d_b_name"])?;
    let kit = WitHostKit;
    let items = parsers::parse_top_list(&kit, &html);
    if items.is_empty() {
        return Err(parse_error("轻小说排行榜解析失败"));
    }
    let has_next =
        parsers::has_next_page_link(&kit, &html, page).unwrap_or(items.len() >= PAGE_THRESHOLD);
    Ok(FeedPage {
        items,
        page,
        has_next,
        next_cursor: None,
    })
}

impl CoreGuest for LinovelibPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "哔哩轻小说".to_string(),
            primary_kind: MediaKind::Novel,
            supported_kinds: vec![MediaKind::Novel],
            version: "1.0.0".to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: vec!["www.linovelib.com".to_string(), "linovelib.com".to_string()],
            media_hosts: vec![
                "linovelib.com".to_string(),
                "readpai.com".to_string(),
                "img3.readpai.com".to_string(),
                "img.linovelib.com".to_string(),
            ],
            account_bucket: SITE_ID.to_string(),
            capabilities: CapabilityFlags {
                feed: true,
                video: false,
                gallery: false,
                novel: true,
                search: false,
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
                min_interval_ms: 350,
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
        let Some(canonical) = parsers::canonicalize_url(&raw_url) else {
            return Ok(None);
        };
        let path = canonical.strip_prefix(BASE_URL).unwrap_or("");
        let Some((novel_id, chapter_id)) = parsers::parse_novel_path(path) else {
            return Ok(None);
        };
        let canonical_url = if chapter_id.is_some() {
            canonical
        } else {
            format!("{BASE_URL}/novel/{novel_id}.html")
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Novel,
            target_id: novel_id,
            canonical_url,
        }))
    }
}

impl SourcesGuest for LinovelibPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let latest = load_section_page("lastupdate", "newest", 1)?;
        let mut sections = vec![HomeSection {
            id: "lastupdate".to_string(),
            title: "最近更新".to_string(),
            items: latest.items,
        }];
        for shelf_id in HOME_SHELVES {
            if let Some(spec) = SECTIONS.iter().find(|s| s.id == *shelf_id) {
                if let Ok(page) = load_section_page(spec.id, spec.default_sort, 1) {
                    if !page.items.is_empty() {
                        sections.push(HomeSection {
                            id: spec.id.to_string(),
                            title: spec.title.to_string(),
                            items: page.items.into_iter().take(10).collect(),
                        });
                    }
                }
            }
        }
        Ok(HomeFeed {
            sections,
            has_more: latest.has_next,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        load_section_page(&req.section_id, &req.sort, req.page)
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let query = req.query.as_deref().unwrap_or("").trim();
        if query.is_empty() {
            return Self::load_feed(req);
        }
        Err(unsupported_error("原站搜索需要图形验证码"))
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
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

    fn load_novel_detail(url: String) -> Result<NovelDetail, PluginError> {
        let canonical = parsers::canonicalize_url(&url)
            .ok_or_else(|| parse_error(format!("无法解析轻小说 ID：{url}")))?;
        let path = canonical.strip_prefix(BASE_URL).unwrap_or("");
        let (novel_id, _) = parsers::parse_novel_path(path)
            .ok_or_else(|| parse_error(format!("无法解析轻小说 ID：{url}")))?;
        let detail_html = get_page_text(
            &format!("{BASE_URL}/novel/{novel_id}.html"),
            &["og:novel:book_name", "book-name"],
        )?;
        let catalog_html = get_page_text(
            &format!("{BASE_URL}/novel/{novel_id}/catalog"),
            &["chapter-list"],
        )?;
        let kit = WitHostKit;
        Ok(parsers::parse_novel_detail(
            &kit,
            &novel_id,
            &detail_html,
            &catalog_html,
        ))
    }

    fn load_novel_chapter(chapter_url: String) -> Result<NovelChapterContent, PluginError> {
        let canonical = parsers::canonicalize_url(&chapter_url)
            .ok_or_else(|| parse_error(format!("无效章节地址：{chapter_url}")))?;
        let start_path = canonical
            .strip_prefix(BASE_URL)
            .ok_or_else(|| parse_error(format!("无效章节地址：{chapter_url}")))?
            .to_string();
        let (novel_id, chapter_id_opt) = parsers::parse_novel_path(&start_path)
            .ok_or_else(|| parse_error(format!("无法解析章节 ID：{chapter_url}")))?;
        let chapter_id =
            chapter_id_opt.ok_or_else(|| parse_error(format!("无法解析章节 ID：{chapter_url}")))?;

        let kit = WitHostKit;
        let mut paragraphs = Vec::new();
        let mut image_urls = Vec::new();
        let mut visited: Vec<String> = Vec::new();
        let mut current_path = Some(start_path);
        let mut title = String::new();
        let mut prev_chapter_id = None;
        let mut next_chapter_id = None;

        while let Some(path) = current_path.take() {
            if visited.len() >= MAX_SUBPAGES || visited.iter().any(|v| v == &path) {
                return Err(parse_error("轻小说章节内容不完整"));
            }
            visited.push(path.clone());
            let html = get_page_text(
                &format!("{BASE_URL}{path}"),
                &["id=\"textcontent\"", "id='textcontent'"],
            )?;
            let parsed = parsers::parse_chapter_page(&kit, &html);
            if title.is_empty() {
                title = parsed.title;
            }
            if visited.len() == 1 {
                if let Some(prev_href) = parsed.prev_href.as_deref() {
                    if !parsers::is_same_chapter_subpage(&novel_id, &chapter_id, Some(prev_href)) {
                        prev_chapter_id =
                            parsers::parse_novel_path(prev_href).and_then(|(_, cid)| cid);
                    }
                }
            }
            paragraphs.extend(parsed.paragraphs);
            image_urls.extend(parsed.image_urls);

            if let Some(next_href) = parsed.next_href {
                if parsers::is_same_chapter_subpage(&novel_id, &chapter_id, Some(&next_href)) {
                    current_path = Some(next_href);
                } else {
                    next_chapter_id =
                        parsers::parse_novel_path(&next_href).and_then(|(_, cid)| cid);
                }
            }
        }

        if paragraphs.is_empty() && image_urls.is_empty() {
            return Err(parse_error("轻小说章节内容不完整"));
        }
        if title.is_empty() {
            title = "正文".to_string();
        }

        Ok(NovelChapterContent {
            chapter_id,
            title,
            paragraphs,
            image_urls,
            next_chapter_id,
            prev_chapter_id,
        })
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

impl AuthGuest for LinovelibPlugin {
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

    fn login_with_credentials(
        _username: String,
        _password: String,
    ) -> Result<AuthSessionInfo, PluginError> {
        Err(unsupported_error("login-with-credentials"))
    }
}

impl MediaGuest for LinovelibPlugin {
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

raven_shared_kit::export_raven_plugin!(LinovelibPlugin with_types_in raven_shared_kit);

#[test]
fn passive_script_is_allowed_only_with_the_expected_page_content() {
    let markers = &["rank_d_b_name"];
    assert!(!is_challenge_html(
        "rank_d_b_name challenge-platform",
        markers
    ));
    assert!(is_challenge_html(
        "chapter-list challenge-platform",
        markers
    ));
    assert!(is_challenge_html("rank_d_b_name Just a moment", markers));
}

#[test]
fn navigation_preserves_imprints_and_maps_retired_ranking_aliases() {
    assert_eq!(
        section_path("allvisit", "views", 1),
        "/top/monthvisit/1.html"
    );
    assert_eq!(
        section_path("weekvote", "newest", 2),
        "/top/weekvote/2.html"
    );
    assert_eq!(section_path("", "default", 1), "/top/lastupdate/1.html");
    assert_eq!(
        section_path("wenku_17", "newest", 2),
        "/modules/article/toplist.php?order=lastupdate&sortid=17&page=2",
    );
}
