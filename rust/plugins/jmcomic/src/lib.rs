mod parser;
mod urls;

use raven_shared_kit::exports::raven::plugin::auth::{
    AuthMode, AuthSessionInfo, Guest as AuthGuest,
};
use raven_shared_kit::exports::raven::plugin::core::Guest as CoreGuest;
use raven_shared_kit::exports::raven::plugin::media::{
    Guest as MediaGuest, StripSlice, UnwrappedMedia,
};
use raven_shared_kit::exports::raven::plugin::sources::{
    CommentPage, DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo,
    Guest as SourcesGuest, HomeFeed, NovelChapterContent, NovelDetail, SeriesDetail, VideoDetail,
};
use raven_shared_kit::raven::plugin::host_http;
use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::raven_shared_engine::comic::{
    compute_jm_strip_count, plan_jm_strip_slices, JM_DEFAULT_SCRAMBLE_ID,
};
use raven_shared_kit::raven_shared_engine::ParsedChapter;
use raven_shared_kit::{
    into_wit_series_chapter, into_wit_strip_slice, parse_error, unsupported_error,
    CapabilityFlags, HomeSection, HttpRequest, KvPair, MediaKind, PacingPolicy, PluginError,
    PluginErrorCode, ResolvedLink, SiteDescriptor, WitHostKit,
};

use parser::{
    build_detail_extras, build_media_card, build_page_refs, parse_album, parse_chapter_pages,
    parse_feed,
};
use urls::{
    build_feed_url, build_search_url, bump_reload_url, canonical_resource_url, is_valid_id,
    parse_cdn_offset, parse_identity, parse_page_fragment, rotate_cdn_host, ResourceKind,
    ALL_HOSTS, BASE_URL, MEDIA_DOMAINS, SITE_ID, SITE_NAME, VERSION,
};

struct JmcomicPlugin;

fn referer_header(referer: &str) -> Vec<KvPair> {
    vec![KvPair {
        key: "Referer".to_string(),
        value: referer.to_string(),
    }]
}

fn fetch_html(url: &str, referer: &str) -> Result<(String, String), PluginError> {
    let resp = host_http::send(&HttpRequest {
        method: "GET".to_string(),
        url: url.to_string(),
        headers: referer_header(referer),
        body: None,
        profile: "page".to_string(),
        timeout_ms: Some(15_000),
    })?;
    let final_url = if resp.final_url.trim().is_empty() {
        url.to_string()
    } else {
        resp.final_url
    };
    let html = String::from_utf8_lossy(&resp.body).into_owned();
    Ok((final_url, html))
}

fn invalid_input(detail: impl Into<String>) -> PluginError {
    PluginError {
        code: PluginErrorCode::InvalidInput,
        detail: detail.into(),
        retry_after_secs: None,
    }
}

impl CoreGuest for JmcomicPlugin {
    fn descriptor() -> SiteDescriptor {
        SiteDescriptor {
            id: SITE_ID.to_string(),
            name: SITE_NAME.to_string(),
            primary_kind: MediaKind::Comic,
            supported_kinds: vec![MediaKind::Comic, MediaKind::SerialComic],
            version: VERSION.to_string(),
            base_url: BASE_URL.to_string(),
            allowed_hosts: ALL_HOSTS.iter().map(|s| (*s).to_string()).collect(),
            media_hosts: MEDIA_DOMAINS.iter().map(|s| (*s).to_string()).collect(),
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
                auth: false,
                media_unwrap: false,
                image_unscramble: true,
                link_resolve: true,
                account_write: false,
            },
            pacing: PacingPolicy {
                min_interval_ms: 500,
                image_interval_ms: 150,
                burst: 3,
                rate_limit_cooldown_ms: 10_000,
                pace_media_requests: false,
                pace_image_hosts: true,
            },
        }
    }

    fn ping(input: String) -> String {
        format!("{SITE_ID}|{}", host_kit::normalize_url(&input))
    }

    fn resolve_link(raw_url: String) -> Result<Option<ResolvedLink>, PluginError> {
        let Some(identity) = parse_identity(&raw_url) else {
            return Ok(None);
        };
        let kind = match identity.kind {
            ResourceKind::Album => MediaKind::Comic,
            ResourceKind::Photo => MediaKind::SerialComic,
        };
        let canonical_url = canonical_resource_url(identity.kind, &identity.id);
        Ok(Some(ResolvedLink {
            site_id: SITE_ID.to_string(),
            kind,
            target_id: identity.id,
            canonical_url,
        }))
    }
}

impl SourcesGuest for JmcomicPlugin {
    fn load_home(_language: String, _media_kind: Option<String>) -> Result<HomeFeed, PluginError> {
        let url = format!("{BASE_URL}/albums?o=mr");
        let (final_url, html) = fetch_html(&url, &format!("{BASE_URL}/"))?;
        let (items, has_more) = parse_feed(&html, &final_url, 1, false)?;
        Ok(HomeFeed {
            sections: vec![HomeSection {
                id: "latest".to_string(),
                title: "最新漫画".to_string(),
                items,
            }],
            has_more,
        })
    }

    fn load_feed(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let query = req.query.as_deref().map(str::trim).unwrap_or("");
        if !query.is_empty() {
            return Self::search(req);
        }
        let page = req.page.max(1);
        let url = build_feed_url(&req)?;
        let (final_url, html) = fetch_html(&url, &format!("{BASE_URL}/"))?;
        let (items, has_next) = parse_feed(&html, &final_url, page, false)?;
        let next_cursor = has_next.then(|| page.saturating_add(1).to_string());
        Ok(FeedPage {
            items,
            page,
            has_next,
            next_cursor,
        })
    }

    fn search(req: FeedRequest) -> Result<FeedPage, PluginError> {
        let query = req.query.as_deref().map(str::trim).unwrap_or("");
        if query.is_empty() {
            return Err(invalid_input("Search query must not be empty"));
        }
        let page = req.page.max(1);
        let url = build_search_url(&req, query, page);
        let (final_url, html) = fetch_html(&url, &format!("{BASE_URL}/"))?;

        // JMComic redirects numeric ID searches straight to /album/<id>.
        if is_valid_id(query) {
            if let Some(identity) = parse_identity(&final_url) {
                if identity.kind == ResourceKind::Album {
                    let album = parse_album(&html, &final_url, &identity.id)?;
                    return Ok(FeedPage {
                        items: vec![album.item],
                        page,
                        has_next: false,
                        next_cursor: None,
                    });
                }
            }
        }

        let (items, has_next) = parse_feed(&html, &final_url, page, true)?;
        let next_cursor = has_next.then(|| page.saturating_add(1).to_string());
        Ok(FeedPage {
            items,
            page,
            has_next,
            next_cursor,
        })
    }

    fn load_video_detail(_url: String) -> Result<VideoDetail, PluginError> {
        Err(unsupported_error("load-video-detail"))
    }

    fn load_gallery_detail(url: String) -> Result<GalleryDetail, PluginError> {
        let identity =
            parse_identity(&url).ok_or_else(|| invalid_input(format!("Invalid JMComic URL: {url}")))?;
        let root_referer = format!("{BASE_URL}/");

        match identity.kind {
            ResourceKind::Album => {
                let album_url = canonical_resource_url(ResourceKind::Album, &identity.id);
                let (album_final_url, album_html) = fetch_html(&album_url, &root_referer)?;
                let mut album = parse_album(&album_html, &album_final_url, &identity.id)?;

                let chapter_url = canonical_resource_url(ResourceKind::Photo, &album.reading_id);
                let (chapter_final_url, chapter_html) = fetch_html(&chapter_url, &album_final_url)?;
                let chapter = parse_chapter_pages(&chapter_html, &chapter_final_url, &album.reading_id)?;

                let pages = build_page_refs(&album.reading_id, &chapter.pages);
                let total_pages = pages.len() as u32;
                album.item.page_count = Some(total_pages);
                album.item.extra = build_detail_extras(
                    Some(&identity.id),
                    &chapter,
                    &album.reading_id,
                    album.episodes.len() > 1,
                );

                Ok(GalleryDetail {
                    item: album.item,
                    description: album.description,
                    authors: album.authors,
                    pages,
                    total_pages,
                    related: album.related,
                })
            }
            ResourceKind::Photo => {
                let chapter_url = canonical_resource_url(ResourceKind::Photo, &identity.id);
                let (chapter_final_url, chapter_html) = fetch_html(&chapter_url, &root_referer)?;
                let chapter = parse_chapter_pages(&chapter_html, &chapter_final_url, &identity.id)?;

                let pages = build_page_refs(&identity.id, &chapter.pages);
                let total_pages = pages.len() as u32;
                let mut item = build_media_card(
                    ResourceKind::Photo,
                    &identity.id,
                    chapter.title.clone(),
                    String::new(),
                    None,
                    Vec::new(),
                );
                item.page_count = Some(total_pages);
                item.extra = build_detail_extras(None, &chapter, &identity.id, false);

                Ok(GalleryDetail {
                    item,
                    description: String::new(),
                    authors: Vec::new(),
                    pages,
                    total_pages,
                    related: Vec::new(),
                })
            }
        }
    }

    fn load_gallery_page(
        page_url: String,
        prefer_original: bool,
        _force_reload: bool,
    ) -> Result<GalleryPageInfo, PluginError> {
        let identity = parse_identity(&page_url)
            .ok_or_else(|| invalid_input(format!("Invalid JMComic page URL: {page_url}")))?;
        if identity.kind != ResourceKind::Photo {
            return Err(invalid_input("Gallery page URL must point to /photo/<id>"));
        }
        let page_num = parse_page_fragment(&page_url)?;
        let cdn_offset = parse_cdn_offset(&page_url);
        let chapter_url = canonical_resource_url(ResourceKind::Photo, &identity.id);
        let (final_url, html) = fetch_html(&chapter_url, &format!("{BASE_URL}/"))?;
        let chapter = parse_chapter_pages(&html, &final_url, &identity.id)?;

        let zero_idx = page_num.saturating_sub(1);
        let entry = chapter
            .pages
            .iter()
            .find(|p| p.page_index == zero_idx)
            .or_else(|| chapter.pages.get(zero_idx as usize))
            .ok_or_else(|| {
                parse_error(format!(
                    "Page {page_num} out of range (total {})",
                    chapter.pages.len()
                ))
            })?;

        let raw_image = if prefer_original {
            entry
                .original_url
                .as_deref()
                .unwrap_or(&entry.image_url)
        } else {
            &entry.image_url
        };
        let image_url = rotate_cdn_host(raw_image, cdn_offset);
        let original_url = entry
            .original_url
            .as_deref()
            .map(|u| rotate_cdn_host(u, cdn_offset));

        Ok(GalleryPageInfo {
            index: page_num,
            page_url,
            image_url,
            original_url,
            headers: referer_header(&chapter.referer),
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
        let identity =
            parse_identity(&url).ok_or_else(|| invalid_input(format!("Invalid JMComic URL: {url}")))?;
        if identity.kind != ResourceKind::Album {
            return Err(invalid_input("Series URL must point to /album/<id>"));
        }
        let album_url = canonical_resource_url(ResourceKind::Album, &identity.id);
        let (final_url, html) = fetch_html(&album_url, &format!("{BASE_URL}/"))?;
        let album = parse_album(&html, &final_url, &identity.id)?;

        let chapters = if album.episodes.is_empty() {
            vec![ParsedChapter {
                id: album.reading_id.clone(),
                title: album.item.title.clone(),
                url: format!("{BASE_URL}/photo/{}#album={}", album.reading_id, identity.id),
                order: 0,
                updated_label: None,
            }]
        } else {
            album.episodes
        };

        Ok(SeriesDetail {
            item: album.item,
            description: album.description,
            authors: album.authors,
            chapters: chapters.into_iter().map(into_wit_series_chapter).collect(),
            is_completed: false,
        })
    }

    fn load_comments(_target_id: String, _page: u32) -> Result<CommentPage, PluginError> {
        Err(unsupported_error("load-comments"))
    }
}

impl AuthGuest for JmcomicPlugin {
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

impl MediaGuest for JmcomicPlugin {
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
        chapter_id: i64,
        filename_stem: String,
        width: u32,
        height: u32,
    ) -> Vec<StripSlice> {
        if width == 0 || height == 0 {
            return Vec::new();
        }
        let kit = WitHostKit;
        let strip_count =
            compute_jm_strip_count(&kit, chapter_id, JM_DEFAULT_SCRAMBLE_ID, &filename_stem);
        if strip_count == 0 {
            return vec![StripSlice {
                source_top: 0,
                destination_top: 0,
                height,
            }];
        }
        plan_jm_strip_slices(width, height, strip_count)
            .into_iter()
            .map(into_wit_strip_slice)
            .collect()
    }

    fn reload_url_on_error(page_url: String, status_code: u16) -> Option<String> {
        if matches!(status_code, 403 | 404 | 429 | 500..=599) {
            bump_reload_url(&page_url)
        } else {
            None
        }
    }
}

raven_shared_kit::export_raven_plugin!(JmcomicPlugin with_types_in raven_shared_kit);
