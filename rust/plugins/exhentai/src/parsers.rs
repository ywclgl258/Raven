use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::{
    parse_error, CommentItem, CommentPage, FeedPage, GalleryDetail, GalleryPageInfo,
    GalleryPageRef, KvPair, MediaCard, MediaKind, PluginError, PluginErrorCode,
};

use crate::urls;

const EMPTY_NOTICE_MARKERS: &[&str] = &[
    "no hits found",
    "no unfiltered results",
    "you do not have any favorites",
    "no results found",
];

pub fn check_access(html: &str) -> Result<(), PluginError> {
    let lower = html.to_ascii_lowercase();
    if html.trim().is_empty() || lower.contains("sadpanda") {
        return Err(PluginError {
            code: PluginErrorCode::AuthRequired,
            detail: "ExHentai requires valid authenticated cookies (ipb_member_id/ipb_pass_hash/igneous)".to_string(),
            retry_after_secs: None,
        });
    }
    if lower.contains("image view limit exceeded") || lower.contains("temporarily banned") {
        return Err(PluginError {
            code: PluginErrorCode::RateLimited,
            detail: "ExHentai rate limited".to_string(),
            retry_after_secs: None,
        });
    }
    if lower.contains("this gallery has been removed") || lower.contains("pining for the fjords") {
        return Err(PluginError {
            code: PluginErrorCode::NotFound,
            detail: "Gallery has been removed".to_string(),
            retry_after_secs: None,
        });
    }
    if lower.contains("id=\"cf-challenge\"") || lower.contains("/cdn-cgi/challenge-platform/") {
        return Err(PluginError {
            code: PluginErrorCode::ChallengeRequired,
            detail: "ExHentai requires browser challenge verification".to_string(),
            retry_after_secs: None,
        });
    }
    Ok(())
}

fn wrap_row_fragment(fragment: &str) -> String {
    let trimmed = fragment.trim_start();
    if trimmed.get(..3).is_some_and(|p| p.eq_ignore_ascii_case("<tr")) {
        format!("<table><tbody>{fragment}</tbody></table>")
    } else {
        fragment.to_string()
    }
}

fn parse_u32_with_commas(raw: &str) -> Option<u32> {
    let cleaned: String = raw.chars().filter(|c| c.is_ascii_digit()).collect();
    cleaned.parse::<u32>().ok()
}

fn parse_feed_row(row_html: &str, base_url: &str) -> Option<MediaCard> {
    let doc = wrap_row_fragment(row_html);
    let href = host_kit::html_select_first_attr(&doc, ".glname a[href*='/g/'], a[href*='/g/']", "href")?;
    let abs_href = urls::resolve_https(&href, base_url);
    let (gid, token, canonical) = urls::canonical_gallery_url(&abs_href)?;

    let title = host_kit::html_select_first_text(&doc, ".glink")
        .filter(|s| !s.is_empty())
        .or_else(|| host_kit::html_select_first_text(&doc, ".glname a[href*='/g/'], a[href*='/g/']"))
        .unwrap_or_default();
    if title.is_empty() {
        return None;
    }

    let raw_cover = host_kit::html_select_first_attr(&doc, ".glthumb img, .gl3t img, img", "data-src")
        .filter(|s| !s.trim().is_empty())
        .or_else(|| host_kit::html_select_first_attr(&doc, ".glthumb img, .gl3t img, img", "src"))
        .unwrap_or_default();
    let cover_url = urls::normalize_thumb_url(&raw_cover, base_url);

    let row_text = host_kit::html_select_first_text(&doc, "tr, .gl1t")
        .unwrap_or_else(|| host_kit::clean_text(&doc));
    let page_count = host_kit::regex_find(r"(?i)([\d,]+)\s+pages?", &row_text, 1)
        .and_then(|s| parse_u32_with_commas(&s));
    let category_text = host_kit::html_select_first_text(&doc, ".cn, .cs").unwrap_or_default();
    let mut tags = host_kit::html_select_attr(&doc, ".gt[title], .gtl[title]", "title")
        .into_iter()
        .map(|t| t.trim().to_string())
        .filter(|t| !t.is_empty())
        .collect::<Vec<_>>();
    if !category_text.is_empty() {
        tags.push(format!("category:{}", category_text.to_ascii_lowercase()));
    }

    Some(MediaCard {
        site_id: urls::SITE_ID.to_string(),
        id: format!("{gid}/{token}"),
        title,
        url: canonical,
        cover_url,
        kind: MediaKind::Comic,
        subtitle: (!category_text.is_empty()).then_some(category_text),
        duration_seconds: None,
        page_count,
        tags,
        extra: Vec::new(),
    })
}

pub fn parse_feed(html: &str, base_url: &str, page: u32) -> Result<FeedPage, PluginError> {
    check_access(html)?;
    let mut rows = host_kit::html_select_html(html, "table.itg tr");
    rows.extend(host_kit::html_select_html(html, ".itg .gl1t"));
    let mut items = Vec::new();
    for row in rows {
        if let Some(card) = parse_feed_row(&row, base_url) {
            if !items.iter().any(|existing: &MediaCard| existing.id == card.id) {
                items.push(card);
            }
        }
    }
    if items.is_empty() {
        let lower = html.to_ascii_lowercase();
        if !EMPTY_NOTICE_MARKERS.iter().any(|m| lower.contains(m)) {
            return Err(parse_error("ExHentai did not return a recognizable gallery list"));
        }
    }
    let next_cursor = urls::extract_next_cursor(html, base_url);
    Ok(FeedPage {
        items,
        page: page.max(1),
        has_next: next_cursor.is_some(),
        next_cursor,
    })
}

pub fn parse_gallery_detail(html: &str, canonical_url: &str) -> Result<GalleryDetail, PluginError> {
    check_access(html)?;
    let (gid, token, canonical) = urls::canonical_gallery_url(canonical_url)
        .ok_or_else(|| parse_error(format!("Invalid gallery URL: {canonical_url}")))?;
    let title = host_kit::html_select_first_text(html, "h1#gn, #gn")
        .filter(|s| !s.is_empty())
        .or_else(|| host_kit::html_select_first_text(html, "h1#gj, #gj"))
        .filter(|s| !s.is_empty())
        .ok_or_else(|| parse_error("ExHentai did not return gallery title"))?;
    let japanese_title = host_kit::html_select_first_text(html, "h1#gj, #gj").unwrap_or_default();

    let mut pages = Vec::new();
    for anchor_html in host_kit::html_select_html(html, "#gdt a[href]") {
        let Some(href) = host_kit::html_select_first_attr(&anchor_html, "a", "href") else {
            continue;
        };
        let resolved = urls::resolve_https(&href, &canonical);
        let Some(index) = urls::extract_page_index(&resolved) else {
            continue;
        };
        if pages.iter().any(|p: &GalleryPageRef| p.index == index) {
            continue;
        }
        let thumb_raw = host_kit::html_select_first_attr(&anchor_html, "img", "data-src")
            .filter(|s| !s.trim().is_empty())
            .or_else(|| host_kit::html_select_first_attr(&anchor_html, "img", "src"))
            .unwrap_or_default();
        let norm = urls::normalize_thumb_url(&thumb_raw, &resolved);
        pages.push(GalleryPageRef {
            index,
            page_url: resolved,
            thumbnail_url: (!norm.is_empty()).then_some(norm),
        });
    }
    pages.sort_by_key(|p| p.index);

    let total_pages = host_kit::html_select_text(html, "#gdd td.gdt2")
        .into_iter()
        .find_map(|s| host_kit::regex_find(r"(?i)([\d,]+)\s+pages?", &s, 1))
        .and_then(|s| parse_u32_with_commas(&s))
        .or_else(|| pages.last().map(|p| p.index))
        .unwrap_or(0);
    if total_pages == 0 && pages.is_empty() {
        return Err(parse_error("Gallery has no readable pages"));
    }

    let mut authors = Vec::new();
    if let Some(uploader) = host_kit::html_select_first_text(html, "#gdn a").filter(|s| !s.is_empty()) {
        authors.push(uploader);
    }
    let mut tags = Vec::new();
    for href in host_kit::html_select_attr(html, "#taglist a[href]", "href") {
        let resolved = urls::resolve_https(&href, &canonical);
        if let Some((_, _, path, _)) = urls::split_url(&resolved) {
            if let Some(raw_tag) = path.strip_prefix("/tag/") {
                let decoded = host_kit::decode_url_component(raw_tag).replace('+', " ");
                if !decoded.is_empty() && !tags.contains(&decoded) {
                    if let Some((ns, val)) = decoded.split_once(':') {
                        if (ns == "artist" || ns == "group") && !authors.iter().any(|a| a == val) {
                            authors.push(val.to_string());
                        }
                    }
                    tags.push(decoded);
                }
            }
        }
    }

    let cover_url = host_kit::html_select_first_attr(html, "#gd1 [style]", "style")
        .and_then(|style| host_kit::regex_find(r#"url\(\s*['"]?([^)'"\s]+)"#, &style, 1))
        .map(|u| urls::normalize_thumb_url(&u, &canonical))
        .filter(|u| !u.is_empty())
        .or_else(|| pages.first().and_then(|p| p.thumbnail_url.clone()))
        .unwrap_or_default();

    Ok(GalleryDetail {
        item: MediaCard {
            site_id: urls::SITE_ID.to_string(),
            id: format!("{gid}/{token}"),
            title,
            url: canonical,
            cover_url,
            kind: MediaKind::Comic,
            subtitle: host_kit::html_select_first_text(html, "#gdc .cn, #gdc .cs"),
            duration_seconds: None,
            page_count: Some(total_pages),
            tags,
            extra: Vec::new(),
        },
        description: japanese_title,
        authors,
        pages,
        total_pages,
        related: Vec::new(),
    })
}

pub fn parse_gallery_page(
    html: &str,
    page_url: &str,
    expected_index: u32,
    prefer_original: bool,
) -> Result<GalleryPageInfo, PluginError> {
    check_access(html)?;
    let raw_src = host_kit::html_select_first_attr(html, "img#img", "src")
        .ok_or_else(|| parse_error("ExHentai did not return img#img src"))?;
    let display_url = urls::resolve_https(&raw_src, page_url);
    if display_url.to_ascii_lowercase().contains("509.gif")
        || display_url.to_ascii_lowercase().contains("509s.gif")
    {
        return Err(PluginError {
            code: PluginErrorCode::RateLimited,
            detail: "ExHentai image view limit exceeded (509)".to_string(),
            retry_after_secs: None,
        });
    }
    let original_url = host_kit::html_select_first_attr(html, "a[href*='fullimg']", "href")
        .map(|h| urls::resolve_https(&h, page_url))
        .filter(|u| !u.is_empty());
    let reload_token = host_kit::regex_find(r#"nl\(['"]([A-Za-z0-9-]+)['"]\)"#, html, 1)
        .filter(|t| !t.is_empty());

    let image_url = if prefer_original {
        original_url.clone().unwrap_or(display_url)
    } else {
        display_url
    };

    let mut headers = vec![KvPair {
        key: "Referer".to_string(),
        value: format!("{}/", urls::BASE_URL),
    }];
    if let Some(token) = reload_token {
        headers.push(KvPair {
            key: "x-eh-nl".to_string(),
            value: token,
        });
    }
    Ok(GalleryPageInfo {
        index: expected_index,
        page_url: page_url.to_string(),
        image_url,
        original_url,
        headers,
    })
}

pub fn parse_comments(html: &str, page: u32) -> Result<CommentPage, PluginError> {
    check_access(html)?;
    let blocks = host_kit::html_select_html(html, "#cdiv .c1, div.c1");
    let comments = blocks
        .into_iter()
        .enumerate()
        .filter_map(|(idx, block_html)| {
            let body = host_kit::html_select_first_text(&block_html, ".c6")?;
            if body.is_empty() {
                return None;
            }
            let header = host_kit::html_select_first_text(&block_html, ".c3").unwrap_or_default();
            let author = host_kit::html_select_first_text(&block_html, ".c3 a")
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| "匿名".to_string());
            let created_label = host_kit::regex_find(r"(?i)Posted\s+on\s+(.+?)\s+by:", &header, 1)
                .map(|s| host_kit::clean_text(&s))
                .unwrap_or_default();
            let id = host_kit::html_select_first_attr(&block_html, ".c6", "id")
                .map(|s| s.strip_prefix("comment_").unwrap_or(&s).to_string())
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| format!("c{}", idx + 1));
            Some(CommentItem {
                id,
                author,
                body,
                created_label,
                likes: 0,
                parent_id: None,
            })
        })
        .collect();
    Ok(CommentPage {
        comments,
        page: page.max(1),
        has_next: false,
    })
}
