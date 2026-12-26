use raven_shared_kit::exports::raven::plugin::auth::Guest as AuthGuest;
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::Guest as MediaGuest;
use raven_shared_kit::exports::raven::plugin::sources::Guest as SourcesGuest;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::{
    host_matches, http_get_text, parse_error, session_get, unsupported_error,
    url_encode_component, url_path, AuthMode, AuthSessionInfo, CapabilityFlags, CommentPage,
    DirectoryEntry, DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo, HomeFeed,
    HomeSection, KvPair, MediaCard, MediaKind, NovelChapterContent, NovelChapterRef, NovelDetail,
    NovelVolume, PacingPolicy, PluginError, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice,
    UnwrappedMedia, VideoDetail,
};

const SITE_ID: &str = "copynovel";
const ACCOUNT_BUCKET: &str = "mangacopy";
const BASE_URL: &str = "https://www.mangacopy.com";
const API_BASE: &str = "https://api.copy2000.online/api/v3";
const ALLOWED_HOSTS: &[&str] = &[
    "www.mangacopy.com",
    "mangacopy.com",
    "api.copy2000.online",
    "api.copymanga.site",
];
const PAGE_SIZE: u32 = 18;
const BOOK_PATH_RE: &str = r"^/book/([^/]+?)(?:/volume/([^/]+))?/?$";

struct CopynovelPlugin;

fn api_headers() -> Vec<KvPair> {
    let mut headers = vec![
        KvPair {
            key: "platform".to_string(),
            value: "3".to_string(),
        },
        KvPair {
            key: "Referer".to_string(),
            value: format!("{BASE_URL}/"),
        },
        KvPair {
            key: "Accept".to_string(),
            value: "application/json".to_string(),
        },
    ];
    if let Some(token) = session_get("token").filter(|t| !t.trim().is_empty()) {
        headers.push(KvPair {
            key: "Authorization".to_string(),
            value: format!("Token {token}"),
        });
    }
    headers
}

fn api_get(path_and_query: &str) -> Result<String, PluginError> {
    let sep = if path_and_query.contains('?') { '&' } else { '?' };
    let url = format!("{API_BASE}/{path_and_query}{sep}platform=3");
    http_get_text(&url, api_headers(), "api")
}

fn parse_book_link(raw_url: &str) -> Option<(String, Option<String>)> {
    if !host_matches(raw_url, ALLOWED_HOSTS) {
        return None;
    }
    let path = url_path(raw_url);
    let path_word = host_kit::regex_find(BOOK_PATH_RE, path, 1)?;
    let vol_seg = host_kit::regex_find(BOOK_PATH_RE, path, 2);
    Some((path_word, vol_seg))
}

fn split_volume_segment(seg: &str) -> (&str, Option<usize>, bool) {
    if let Some(base) = seg.strip_suffix("-last") {
        return (base, None, true);
    }
    if let Some((base, idx_str)) = seg.rsplit_once("-e") {
        if let Ok(idx) = idx_str.parse::<usize>() {
            return (base, Some(idx), false);
        }
    }
    (seg, None, false)
}

fn parse_tag_names(json: &str, key: &str) -> Vec<String> {
    host_kit::json_get_array(json, key)
        .into_iter()
        .filter_map(|el| host_kit::json_get_string(&el, "name"))
        .map(|s| host_kit::clean_text(&s))
        .filter(|s| !s.is_empty())
        .collect()
}

fn parse_book_card(node: &str) -> Option<MediaCard> {
    let book_json = if host_kit::json_get_string(node, "book.path_word").is_some() {
        let pw = host_kit::json_get_string(node, "book.path_word")?;
        let name = host_kit::json_get_string(node, "book.name")?;
        let cover = host_kit::json_get_string(node, "book.cover").unwrap_or_default();
        let tags = parse_tag_names(node, "book.theme");
        let subtitle = host_kit::json_get_string(node, "book.datetime_updated");
        return Some(MediaCard {
            site_id: SITE_ID.to_string(),
            id: pw.clone(),
            title: host_kit::clean_text(&name),
            url: format!("{BASE_URL}/book/{pw}"),
            cover_url: cover,
            kind: MediaKind::Novel,
            subtitle,
            duration_seconds: None,
            page_count: None,
            tags,
            extra: Vec::new(),
        });
    } else {
        node
    };
    let path_word = host_kit::json_get_string(book_json, "path_word")?;
    let name = host_kit::json_get_string(book_json, "name")?;
    let cover = host_kit::json_get_string(book_json, "cover").unwrap_or_default();
    let tags = parse_tag_names(book_json, "theme");
    let subtitle = host_kit::json_get_string(book_json, "datetime_updated");
    Some(MediaCard {
        site_id: SITE_ID.to_string(),
        id: path_word.clone(),
        title: host_kit::clean_text(&name),
        url: format!("{BASE_URL}/book/{path_word}"),
        cover_url: cover,
        kind: MediaKind::Novel,
        subtitle,
        duration_seconds: None,
        page_count: None,
        tags,
        extra: Vec::new(),
    })
}

fn fetch_books_page(ordering: &str, page: u32, theme: Option<&str>) -> Result<FeedPage, PluginError> {
    let page = page.max(1);
    let offset = (page - 1) * PAGE_SIZE;
    let mut query = format!("books?ordering={ordering}&limit={PAGE_SIZE}&offset={offset}");
    if let Some(t) = theme.filter(|s| !s.is_empty()) {
        query.push_str(&format!("&theme={}", url_encode_component(t)));
    }
    let body = api_get(&query)?;
    let items: Vec<MediaCard> = host_kit::json_get_array(&body, "results.list")
        .iter()
        .filter_map(|el| parse_book_card(el))
        .collect();
    let total = host_kit::json_get_i64(&body, "results.total").unwrap_or(0) as u64;
    let has_next = (offset as u64 + items.len() as u64) < total;
    Ok(FeedPage {
        items,
        page,
        has_next,
        next_cursor: None,
    })
}

fn build_volume_chapters(path_word: &str, vol_id: &str, vol_json: &str) -> Vec<NovelChapterRef> {
    let entries = host_kit::json_get_array(vol_json, "contents");
    let mut chapters = Vec::new();
    let mut i = 0;
    let mut text_ord = 0u32;
    while i < entries.len() {
        let entry = &entries[i];
        let content_type = host_kit::json_get_i64(entry, "content_type").unwrap_or(0);
        if content_type == 1 {
            text_ord += 1;
            let raw_name = host_kit::json_get_string(entry, "name").unwrap_or_default();
            let title = host_kit::clean_text(&raw_name);
            let title = if title.is_empty() {
                format!("第{text_ord}章")
            } else {
                title
            };
            let ch_id = format!("{vol_id}-e{i}");
            chapters.push(NovelChapterRef {
                id: ch_id.clone(),
                title,
                url: format!("{BASE_URL}/book/{path_word}/volume/{ch_id}"),
                order: chapters.len() as u32,
            });
            i += 1;
        } else if content_type == 2 {
            let start = i;
            let mut count = 0usize;
            while i < entries.len()
                && host_kit::json_get_i64(&entries[i], "content_type").unwrap_or(0) == 2
            {
                count += 1;
                i += 1;
            }
            let ch_id = format!("{vol_id}-e{start}");
            chapters.push(NovelChapterRef {
                id: ch_id.clone(),
                title: if count > 1 {
                    format!("插图 ({count}P)")
                } else {
                    "插图".to_string()
                },
                url: format!("{BASE_URL}/book/{path_word}/volume/{ch_id}"),
                order: chapters.len() as u32,
            });
        } else {
            i += 1;
        }
    }
    chapters
}

impl CoreGuest for CopynovelPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: "拷贝轻小说".to_string(),
            primary_kind: MediaKind::Novel,
            supported_kinds: vec![MediaKind::Novel],
            version: "1.0.0".to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: ALLOWED_HOSTS.iter().map(|s| s.to_string()).collect(),
            media_hosts: vec![
                "hi77-overseactic.mangafuna.xyz".to_string(),
                "copymanga.site".to_string(),
                "mangacopy.com".to_string(),
            ],
            account_bucket: ACCOUNT_BUCKET.to_string(),
            capabilities: CapabilityFlags {
                feed: true,
                video: false,
                gallery: false,
                novel: true,
                search: true,
                directory: true,
                series: false,
                comments: false,
                auth: true,
                media_unwrap: false,
                image_unscramble: false,
                link_resolve: true,
                account_write: false,
            },
            pacing: PacingPolicy {
                min_interval_ms: 800,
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
        let Some((path_word, vol_seg)) = parse_book_link(&raw_url) else {
            return Ok(None);
        };
        let canonical = match vol_seg {
            Some(v) => format!("{BASE_URL}/book/{path_word}/volume/{v}"),
            None => format!("{BASE_URL}/book/{path_word}"),
        };
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind: MediaKind::Novel,
            target_id: path_word,
            canonical_url: canonical,
        }))
    }
}

impl SourcesGuest for CopynovelPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let popular = fetch_books_page("-popular", 1, None)?;
        let latest = fetch_books_page("-datetime_updated", 1, None)?;
        let mut sections = Vec::new();
        if !popular.items.is_empty() {
            sections.push(HomeSection {
                id: "popular".to_string(),
                title: "人气热门".to_string(),
                items: popular.items,
            });
        }
        sections.push(HomeSection {
            id: "latest".to_string(),
            title: "最近更新".to_string(),
            items: latest.items,
        });
        Ok(HomeFeed {
            sections,
            has_more: latest.has_next,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let section = req.section_id.trim();
        let ordering = if section == "popular" || req.sort.eq_ignore_ascii_case("popular") {
            "-popular"
        } else {
            "-datetime_updated"
        };
        let theme = section.strip_prefix("theme_");
        fetch_books_page(ordering, req.page, theme)
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let query = req.query.as_deref().unwrap_or("").trim();
        if query.is_empty() {
            return Self::load_feed(req);
        }
        let page = req.page.max(1);
        let offset = (page - 1) * PAGE_SIZE;
        let path = format!(
            "search/books?q={}&q_type=&limit={PAGE_SIZE}&offset={offset}",
            url_encode_component(query)
        );
        let body = api_get(&path)?;
        let items: Vec<MediaCard> = host_kit::json_get_array(&body, "results.list")
            .iter()
            .filter_map(|el| parse_book_card(el))
            .collect();
        let total = host_kit::json_get_i64(&body, "results.total").unwrap_or(0) as u64;
        let has_next = (offset as u64 + items.len() as u64) < total;
        Ok(FeedPage {
            items,
            page,
            has_next,
            next_cursor: None,
        })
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
        let (path_word, _) = parse_book_link(&url)
            .ok_or_else(|| parse_error(format!("无法解析拷贝轻小说地址：{url}")))?;
        let detail_json = api_get(&format!("book/{path_word}?in_mainland=true"))?;
        let volumes_json = api_get(&format!("book/{path_word}/volumes"))?;

        let title = host_kit::json_get_string(&detail_json, "results.book.name")
            .map(|s| host_kit::clean_text(&s))
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| format!("轻小说 {path_word}"));
        let cover_url =
            host_kit::json_get_string(&detail_json, "results.book.cover").unwrap_or_default();
        let description =
            host_kit::json_get_string(&detail_json, "results.book.brief").unwrap_or_default();
        let authors = parse_tag_names(&detail_json, "results.book.author");
        let tags = parse_tag_names(&detail_json, "results.book.theme");

        let volumes: Vec<NovelVolume> = host_kit::json_get_array(&volumes_json, "results.list")
            .iter()
            .filter_map(|v| {
                let id = host_kit::json_get_string(v, "id")?;
                let vname = host_kit::json_get_string(v, "name")
                    .map(|s| host_kit::clean_text(&s))
                    .filter(|s| !s.is_empty())
                    .unwrap_or_else(|| format!("第 {id} 卷"));
                let chapters = build_volume_chapters(&path_word, &id, v);
                Some(NovelVolume {
                    id,
                    title: vname,
                    chapters,
                })
            })
            .collect();
        let total_chapters: u32 = volumes.iter().map(|v| v.chapters.len() as u32).sum();
        Ok(NovelDetail {
            item: MediaCard {
                site_id: SITE_ID.to_string(),
                id: path_word.clone(),
                title,
                url: format!("{BASE_URL}/book/{path_word}"),
                cover_url,
                kind: MediaKind::Novel,
                subtitle: None,
                duration_seconds: None,
                page_count: if total_chapters > 0 {
                    Some(total_chapters)
                } else {
                    None
                },
                tags,
                extra: Vec::new(),
            },
            description,
            authors,
            volumes,
        })
    }

    fn load_novel_chapter(chapter_url: String) -> Result<NovelChapterContent, PluginError> {
        let Some((path_word, Some(vol_seg))) = parse_book_link(&chapter_url) else {
            return Err(parse_error(format!("无法解析拷贝轻小说章节：{chapter_url}")));
        };
        let (vol_id, entry_idx, open_last) = split_volume_segment(&vol_seg);
        let vol_resp = api_get(&format!("book/{path_word}/volume/{vol_id}?in_mainland=true"))?;
        let entries = host_kit::json_get_array(&vol_resp, "results.volume.contents");
        if entries.is_empty() {
            return Err(parse_error("该卷暂无可阅读章节"));
        }
        let target_idx = if open_last {
            entries.len() - 1
        } else {
            entry_idx.unwrap_or(0).min(entries.len() - 1)
        };
        let entry = &entries[target_idx];
        let content_type = host_kit::json_get_i64(entry, "content_type").unwrap_or(1);
        let title = host_kit::json_get_string(entry, "name")
            .map(|s| host_kit::clean_text(&s))
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| "正文".to_string());

        let mut paragraphs = Vec::new();
        let mut image_urls = Vec::new();
        if content_type == 2 {
            let mut j = target_idx;
            while j < entries.len()
                && host_kit::json_get_i64(&entries[j], "content_type").unwrap_or(0) == 2
            {
                if let Some(u) = host_kit::json_get_string(&entries[j], "content") {
                    let trimmed = u.trim();
                    if trimmed.starts_with("http://") || trimmed.starts_with("https://") {
                        image_urls.push(trimmed.to_string());
                    }
                }
                j += 1;
            }
        } else if let Some(txt_addr) =
            host_kit::json_get_string(&vol_resp, "results.volume.txt_addr")
                .filter(|s| !s.trim().is_empty())
        {
            let text = http_get_text(txt_addr.trim(), api_headers(), "page")?;
            let lines: Vec<&str> = text.split('\n').collect();
            let start = host_kit::json_get_i64(entry, "start_lines")
                .unwrap_or(0)
                .max(0) as usize;
            let end = host_kit::json_get_i64(entry, "end_lines")
                .unwrap_or(lines.len() as i64)
                .max(start as i64) as usize;
            let clamped_end = end.min(lines.len());
            if start <= clamped_end {
                for line in &lines[start..clamped_end] {
                    let decoded = host_kit::decode_html_entities(line.trim_end_matches('\r'));
                    let clean = decoded.trim();
                    if !clean.is_empty() {
                        paragraphs.push(clean.to_string());
                    }
                }
            }
        }

        let prev_chapter_id = if target_idx > 0 {
            Some(format!("{vol_id}-e{}", target_idx - 1))
        } else {
            host_kit::json_get_string(&vol_resp, "results.volume.prev")
                .filter(|s| !s.is_empty())
                .map(|p| format!("{p}-last"))
        };
        let next_chapter_id = if target_idx + 1 < entries.len() {
            Some(format!("{vol_id}-e{}", target_idx + 1))
        } else {
            host_kit::json_get_string(&vol_resp, "results.volume.next").filter(|s| !s.is_empty())
        };

        Ok(NovelChapterContent {
            chapter_id: format!("{vol_id}-e{target_idx}"),
            title,
            paragraphs,
            image_urls,
            next_chapter_id,
            prev_chapter_id,
        })
    }

    fn load_directory(_scope: String, page: u32) -> Result<DirectoryPage, PluginError> {
        if page > 1 {
            return Ok(DirectoryPage {
                entries: Vec::new(),
                page,
                has_next: false,
            });
        }
        let body = api_get("theme/book/count?free_type=1&limit=500&offset=0")?;
        let entries: Vec<DirectoryEntry> = host_kit::json_get_array(&body, "results.list")
            .iter()
            .filter_map(|el| {
                let slug = host_kit::json_get_string(el, "path_word")?;
                let name = host_kit::json_get_string(el, "name")
                    .map(|s| host_kit::clean_text(&s))
                    .filter(|s| !s.is_empty())
                    .unwrap_or_else(|| slug.clone());
                let count = host_kit::json_get_i64(el, "count").and_then(|c| u32::try_from(c).ok());
                if count == Some(0) {
                    return None;
                }
                Some(DirectoryEntry {
                    id: slug.clone(),
                    name,
                    slug: slug.clone(),
                    url: format!("{BASE_URL}/books?theme={slug}"),
                    count,
                    cover_url: None,
                })
            })
            .collect();
        Ok(DirectoryPage {
            entries,
            page: 1,
            has_next: false,
        })
    }

    fn load_series(_url: String) -> Result<SeriesDetail, PluginError> {
        Err(unsupported_error("load-series"))
    }

    fn load_comments(_target_id: String, _page: u32) -> Result<CommentPage, PluginError> {
        Err(unsupported_error("load-comments"))
    }
}

impl AuthGuest for CopynovelPlugin {
    fn get_auth_mode() -> AuthMode {
        AuthMode::Jwt
    }
    fn default_cookies(_host: String) -> Vec<KvPair> {
        Vec::new()
    }
    fn validate_session() -> Result<AuthSessionInfo, PluginError> {
        let token = session_get("token").filter(|t| !t.trim().is_empty());
        Ok(AuthSessionInfo {
            logged_in: token.is_some(),
            account_label: session_get("username"),
            expires_at_ms: None,
        })
    }
    fn login_with_credentials(_u: String, _p: String) -> Result<AuthSessionInfo, PluginError> {
        Err(unsupported_error("login-with-credentials"))
    }
}

impl MediaGuest for CopynovelPlugin {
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

raven_shared_kit::export_raven_plugin!(CopynovelPlugin with_types_in raven_shared_kit);
