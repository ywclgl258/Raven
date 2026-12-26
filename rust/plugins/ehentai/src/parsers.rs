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
    "nothing found",
    "found 0 results",
];

const COMMENTS_PER_PAGE: usize = 20;

pub fn check_access(html: &str) -> Result<(), PluginError> {
    let lower = html.to_ascii_lowercase();
    if lower.contains("image view limit exceeded") {
        return Err(PluginError {
            code: PluginErrorCode::RateLimited,
            detail: "E-Hentai image view limit exceeded".to_string(),
            retry_after_secs: None,
        });
    }
    if lower.contains("temporarily banned") || lower.contains("excessive pageloads") {
        return Err(PluginError {
            code: PluginErrorCode::RateLimited,
            detail: "E-Hentai rate limited / temporarily banned".to_string(),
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
    if lower.contains("id=\"cf-challenge\"")
        || lower.contains("id=\"challenge-form\"")
        || lower.contains("/cdn-cgi/challenge-platform/")
    {
        return Err(PluginError {
            code: PluginErrorCode::ChallengeRequired,
            detail: "E-Hentai requires browser challenge verification".to_string(),
            retry_after_secs: None,
        });
    }
    Ok(())
}

fn wrap_row_fragment(fragment: &str) -> String {
    let trimmed = fragment.trim_start();
    if trimmed
        .get(..3)
        .map_or(false, |prefix| prefix.eq_ignore_ascii_case("<tr"))
    {
        format!("<table><tbody>{fragment}</tbody></table>")
    } else {
        fragment.to_string()
    }
}

fn parse_u32_with_commas(raw: &str) -> Option<u32> {
    let cleaned: String = raw.chars().filter(|c| c.is_ascii_digit()).collect();
    if cleaned.is_empty() {
        None
    } else {
        cleaned.parse::<u32>().ok()
    }
}

fn parse_listing_tags(row_doc: &str, category_text: &str) -> Vec<String> {
    let mut tags = Vec::new();
    for raw in host_kit::html_select_attr(row_doc, ".gt[title], .gtl[title]", "title") {
        let trimmed = raw.trim();
        if trimmed.is_empty() {
            continue;
        }
        let tag = trimmed.to_string();
        if !tags.iter().any(|t: &String| t.eq_ignore_ascii_case(&tag)) {
            tags.push(tag);
        }
    }
    if !category_text.is_empty() {
        let cat_tag = format!("category:{}", category_text.to_ascii_lowercase());
        if !tags.iter().any(|t: &String| t.eq_ignore_ascii_case(&cat_tag)) {
            tags.push(cat_tag);
        }
    }
    tags
}

fn parse_feed_row(row_html: &str, base_url: &str) -> Option<MediaCard> {
    let doc = wrap_row_fragment(row_html);
    let href = host_kit::html_select_first_attr(&doc, ".glname a[href*='/g/'], a[href*='/g/']", "href")?;
    let abs_href = urls::resolve_https(&href, base_url);
    let (gid, token, canonical) = urls::canonical_gallery_url(&abs_href)?;

    let title = host_kit::html_select_first_text(&doc, ".glink")
        .filter(|s| !s.is_empty())
        .or_else(|| {
            host_kit::html_select_first_attr(&doc, ".glname a[href*='/g/'], a[href*='/g/']", "title")
                .map(|s| host_kit::clean_text(&s))
                .filter(|s| !s.is_empty())
        })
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
    let tags = parse_listing_tags(&doc, &category_text);
    let date_label = host_kit::html_select_first_text(&doc, "div[id^='posted_']")
        .filter(|s| !s.is_empty());
    let uploader = host_kit::html_select_first_text(&doc, "a[href*='/uploader/']")
        .filter(|s| !s.is_empty());

    let mut extra = Vec::new();
    if !category_text.is_empty() {
        extra.push(KvPair {
            key: "category".to_string(),
            value: category_text.clone(),
        });
    }
    if let Some(ref up) = uploader {
        extra.push(KvPair {
            key: "uploader".to_string(),
            value: up.clone(),
        });
    }
    if let Some(ref dt) = date_label {
        extra.push(KvPair {
            key: "posted".to_string(),
            value: dt.clone(),
        });
    }
    if let Some(lang) = host_kit::html_select_attr(&doc, "[title^='language:']", "title")
        .into_iter()
        .filter_map(|t| t.split_once(':').map(|(_, v)| v.trim().to_ascii_lowercase()))
        .find(|l| !l.is_empty() && l != "translated")
    {
        extra.push(KvPair {
            key: "language".to_string(),
            value: lang,
        });
    }

    let subtitle = match (&category_text, &date_label) {
        (cat, Some(dt)) if !cat.is_empty() => Some(format!("{cat} · {dt}")),
        (cat, None) if !cat.is_empty() => Some(cat.clone()),
        (_, Some(dt)) => Some(dt.clone()),
        _ => uploader,
    };

    Some(MediaCard {
        site_id: urls::SITE_ID.to_string(),
        id: format!("{gid}/{token}"),
        title,
        url: canonical,
        cover_url,
        kind: MediaKind::Comic,
        subtitle,
        duration_seconds: None,
        page_count,
        tags,
        extra,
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
        let is_empty_notice = EMPTY_NOTICE_MARKERS.iter().any(|m| lower.contains(m));
        if !is_empty_notice {
            return Err(parse_error("E-Hentai did not return a recognizable gallery list"));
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

pub fn parse_preview_links(html: &str, base_url: &str) -> Vec<GalleryPageRef> {
    let mut pages = Vec::new();
    for anchor_html in host_kit::html_select_html(html, "#gdt a[href]") {
        let Some(href) = host_kit::html_select_first_attr(&anchor_html, "a", "href") else {
            continue;
        };
        let resolved = urls::resolve_https(&href, base_url);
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
        let thumbnail_url = {
            let norm = urls::normalize_thumb_url(&thumb_raw, &resolved);
            if norm.is_empty() {
                None
            } else {
                Some(norm)
            }
        };
        pages.push(GalleryPageRef {
            index,
            page_url: resolved,
            thumbnail_url,
        });
    }
    pages.sort_by_key(|p| p.index);
    pages
}

fn parse_info_table(html: &str) -> Vec<(String, String)> {
    let mut out = Vec::new();
    for row in host_kit::html_select_html(html, "#gdd tr") {
        let doc = wrap_row_fragment(&row);
        let cells = host_kit::html_select_text(&doc, "td");
        if cells.len() >= 2 {
            let key = cells[0].trim().trim_end_matches(':').to_string();
            let val = cells[1].trim().to_string();
            if !key.is_empty() {
                out.push((key, val));
            }
        }
    }
    out
}

fn find_info<'a>(info: &'a [(String, String)], key: &str) -> Option<&'a str> {
    info.iter()
        .find(|(k, _)| k.eq_ignore_ascii_case(key))
        .map(|(_, v)| v.as_str())
        .filter(|v| !v.is_empty())
}

fn parse_detail_taxonomy(html: &str, canonical_url: &str) -> (Vec<String>, Vec<String>) {
    let mut tags = Vec::new();
    let mut authors = Vec::new();

    if let Some(uploader) = host_kit::html_select_first_text(html, "#gdn a")
        .filter(|s| !s.is_empty())
    {
        authors.push(uploader);
    }

    for anchor_html in host_kit::html_select_html(html, "#taglist a[href]") {
        let href = match host_kit::html_select_first_attr(&anchor_html, "a", "href") {
            Some(h) => urls::resolve_https(&h, canonical_url),
            None => continue,
        };
        let Some((_, _, path, _)) = urls::split_url(&href) else {
            continue;
        };
        let Some(tag_part) = path.strip_prefix("/tag/") else {
            continue;
        };
        let decoded = host_kit::decode_url_component(tag_part)
            .replace('+', " ")
            .trim()
            .to_string();
        if decoded.is_empty() {
            continue;
        }
        if !tags.iter().any(|t: &String| t.eq_ignore_ascii_case(&decoded)) {
            tags.push(decoded.clone());
        }
        if let Some((ns, label)) = decoded.split_once(':') {
            let ns_lower = ns.trim().to_ascii_lowercase();
            let name = label.trim();
            if (ns_lower == "artist" || ns_lower == "group")
                && !name.is_empty()
                && !authors.iter().any(|a: &String| a.eq_ignore_ascii_case(name))
            {
                authors.push(name.to_string());
            }
        }
    }

    (tags, authors)
}

pub fn parse_gallery_detail(html: &str, canonical_url: &str) -> Result<GalleryDetail, PluginError> {
    check_access(html)?;
    let (gid, token, canonical) = urls::canonical_gallery_url(canonical_url)
        .ok_or_else(|| parse_error(format!("Invalid gallery URL: {canonical_url}")))?;

    let title = host_kit::html_select_first_text(html, "h1#gn, #gn")
        .filter(|s| !s.is_empty())
        .or_else(|| host_kit::html_select_first_text(html, "h1#gj, #gj"))
        .filter(|s| !s.is_empty())
        .ok_or_else(|| parse_error("E-Hentai did not return gallery detail title"))?;
    let japanese_title = host_kit::html_select_first_text(html, "h1#gj, #gj")
        .unwrap_or_default();

    let info = parse_info_table(html);
    let pages = parse_preview_links(html, &canonical);
    let total_pages = find_info(&info, "Length")
        .and_then(|s| host_kit::regex_find(r"([\d,]+)", s, 1))
        .and_then(|s| parse_u32_with_commas(&s))
        .or_else(|| pages.last().map(|p| p.index))
        .unwrap_or(0);

    if total_pages == 0 && pages.is_empty() {
        return Err(parse_error("Gallery has no readable pages"));
    }

    let (tags, authors) = parse_detail_taxonomy(html, &canonical);

    let cover_url = host_kit::html_select_first_attr(html, "#gd1 [style]", "style")
        .and_then(|style| host_kit::regex_find(r#"url\(\s*['"]?([^)'"\s]+)"#, &style, 1))
        .map(|u| urls::normalize_thumb_url(&u, &canonical))
        .filter(|u| !u.is_empty())
        .or_else(|| pages.first().and_then(|p| p.thumbnail_url.clone()))
        .unwrap_or_default();

    let category = host_kit::html_select_first_text(html, "#gdc .cn, #gdc .cs")
        .unwrap_or_default();
    let posted = find_info(&info, "Posted").unwrap_or("").to_string();
    let file_size = find_info(&info, "File Size").unwrap_or("").to_string();
    let language = find_info(&info, "Language").unwrap_or("").to_string();
    let rating_label = host_kit::html_select_first_text(html, "#rating_label")
        .unwrap_or_default();
    let favorites = host_kit::html_select_first_text(html, "#favcount")
        .or_else(|| find_info(&info, "Favorited").map(|s| s.to_string()))
        .unwrap_or_default();

    let mut desc_lines = Vec::new();
    if !japanese_title.is_empty() && japanese_title != title {
        desc_lines.push(japanese_title.clone());
    }
    let mut meta_parts = Vec::new();
    if !category.is_empty() {
        meta_parts.push(category.clone());
    }
    if !posted.is_empty() {
        meta_parts.push(posted.clone());
    }
    if !file_size.is_empty() {
        meta_parts.push(file_size.clone());
    }
    if !favorites.is_empty() {
        meta_parts.push(favorites.clone());
    }
    if !meta_parts.is_empty() {
        desc_lines.push(meta_parts.join(" · "));
    }
    let description = desc_lines.join("\n");

    let mut extra = Vec::new();
    if !japanese_title.is_empty() {
        extra.push(KvPair {
            key: "japaneseTitle".to_string(),
            value: japanese_title,
        });
    }
    if !category.is_empty() {
        extra.push(KvPair {
            key: "category".to_string(),
            value: category.clone(),
        });
    }
    if !language.is_empty() {
        extra.push(KvPair {
            key: "language".to_string(),
            value: language,
        });
    }
    if !rating_label.is_empty() {
        extra.push(KvPair {
            key: "ratingLabel".to_string(),
            value: rating_label,
        });
    }
    if !file_size.is_empty() {
        extra.push(KvPair {
            key: "fileSize".to_string(),
            value: file_size,
        });
    }

    let subtitle = if !category.is_empty() && !posted.is_empty() {
        Some(format!("{category} · {posted}"))
    } else if !category.is_empty() {
        Some(category)
    } else if !posted.is_empty() {
        Some(posted)
    } else {
        None
    };

    let item = MediaCard {
        site_id: urls::SITE_ID.to_string(),
        id: format!("{gid}/{token}"),
        title,
        url: canonical,
        cover_url,
        kind: MediaKind::Comic,
        subtitle,
        duration_seconds: None,
        page_count: Some(total_pages),
        tags,
        extra,
    };

    Ok(GalleryDetail {
        item,
        description,
        authors,
        pages,
        total_pages,
        related: Vec::new(),
    })
}

pub fn find_gallery_backlink(html: &str, page_url: &str, expected_gid: &str) -> Option<String> {
    for href in host_kit::html_select_attr(html, "a[href*='/g/']", "href") {
        let resolved = urls::resolve_https(&href, page_url);
        if let Some((gid, _, canonical)) = urls::canonical_gallery_url(&resolved) {
            if gid == expected_gid {
                return Some(canonical);
            }
        }
    }
    None
}

pub fn parse_gallery_page(
    html: &str,
    page_url: &str,
    expected_index: u32,
    prefer_original: bool,
) -> Result<GalleryPageInfo, PluginError> {
    check_access(html)?;

    let raw_src = host_kit::html_select_first_attr(html, "img#img", "src")
        .ok_or_else(|| parse_error("E-Hentai did not return img#img src"))?;
    let display_url = urls::resolve_https(&raw_src, page_url);
    let lower_src = display_url.to_ascii_lowercase();
    if lower_src.contains("509.gif") || lower_src.contains("509s.gif") {
        return Err(PluginError {
            code: PluginErrorCode::RateLimited,
            detail: "E-Hentai image view limit exceeded (509)".to_string(),
            retry_after_secs: None,
        });
    }
    if display_url.is_empty() {
        return Err(parse_error("E-Hentai returned empty or non-HTTPS image URL"));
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

pub fn has_expandable_comments(html: &str, canonical_url: &str) -> bool {
    for href in host_kit::html_select_attr(html, "#cdiv a[href]", "href") {
        let resolved = urls::resolve_https(&href, canonical_url);
        if let Some((_, _, canonical)) = urls::canonical_gallery_url(&resolved) {
            if canonical == canonical_url {
                if let Some((_, _, _, query)) = urls::split_url(&resolved) {
                    if urls::parse_query_params(&query)
                        .iter()
                        .any(|(k, v)| k == "hc" && v == "1")
                    {
                        return true;
                    }
                }
            }
        }
    }
    false
}

fn replace_br_with_newline(raw_html: &str) -> String {
    host_kit::regex_replace_all(r"(?i)<br\s*/?>", raw_html, "\n")
}

pub fn parse_comments(html: &str, page: u32) -> Result<CommentPage, PluginError> {
    check_access(html)?;

    let mut blocks = host_kit::html_select_html(html, "#cdiv .c1");
    if blocks.is_empty() {
        blocks = host_kit::html_select_html(html, "div.c1");
    }

    let mut all_comments = Vec::new();
    for (idx, block_html) in blocks.iter().enumerate() {
        let Some(body_html) = host_kit::html_select_html(block_html, ".c6").into_iter().next() else {
            continue;
        };
        let body_with_breaks = replace_br_with_newline(&body_html);
        let body = body_with_breaks
            .split('\n')
            .map(|line| {
                host_kit::html_select_first_text(line, "div, body")
                    .unwrap_or_else(|| host_kit::clean_text(line))
            })
            .filter(|l| !l.is_empty())
            .collect::<Vec<_>>()
            .join("\n");
        let body = if body.is_empty() {
            host_kit::html_select_first_text(&body_html, ".c6").unwrap_or_default()
        } else {
            body
        };
        if body.is_empty() {
            continue;
        }

        let header_text = host_kit::html_select_first_text(block_html, ".c3").unwrap_or_default();
        let author = host_kit::html_select_first_text(block_html, ".c3 a")
            .filter(|s| !s.is_empty())
            .or_else(|| {
                header_text
                    .split_once("by:")
                    .map(|(_, after)| host_kit::clean_text(after))
                    .filter(|s| !s.is_empty())
            })
            .unwrap_or_else(|| "匿名".to_string());

        let created_label = host_kit::regex_find(r"(?i)Posted\s+on\s+(.+?)\s+by:", &header_text, 1)
            .map(|s| host_kit::clean_text(&s))
            .unwrap_or_default();

        let score_text = host_kit::html_select_first_text(block_html, ".c5 span[id^='comment_score_'], .c5 span")
            .unwrap_or_default();
        let likes = host_kit::regex_find(r"[+-]?\d+", &score_text, 0)
            .and_then(|s| s.parse::<i64>().ok())
            .map(|n| if n > 0 { n as u32 } else { 0 })
            .unwrap_or(0);

        let id = host_kit::html_select_first_attr(block_html, ".c6", "id")
            .map(|raw| raw.strip_prefix("comment_").unwrap_or(&raw).to_string())
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| format!("c{}", idx + 1));

        all_comments.push(CommentItem {
            id,
            author,
            body,
            created_label,
            likes,
            parent_id: None,
        });
    }

    let current_page = page.max(1);
    let total = all_comments.len();
    let start = ((current_page - 1) as usize).saturating_mul(COMMENTS_PER_PAGE);
    if start >= total {
        return Ok(CommentPage {
            comments: Vec::new(),
            page: current_page,
            has_next: false,
        });
    }
    let has_next = start.saturating_add(COMMENTS_PER_PAGE) < total;
    let comments = all_comments
        .into_iter()
        .skip(start)
        .take(COMMENTS_PER_PAGE)
        .collect();

    Ok(CommentPage {
        comments,
        page: current_page,
        has_next,
    })
}
