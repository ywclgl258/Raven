use std::collections::HashSet;

use raven_shared_kit::raven::plugin::host_kit;
use raven_shared_kit::raven_shared_engine::comic::dedup_chapters_in_order;
use raven_shared_kit::raven_shared_engine::ParsedChapter;
use raven_shared_kit::{
    parse_error, unsupported_error, GalleryPageRef, KvPair, MediaCard, MediaKind, PluginError,
};

use crate::urls::{
    build_page_url, canonical_resource_url, is_valid_cover_url, parse_identity,
    parse_positive_u32, parse_sort_query_param, parse_strict_https, query_param,
    validate_media_url, ResourceKind, BASE_URL, CATEGORY_SLUGS, CHAPTERS_FRAGMENT, SEARCH_PATH,
    SITE_ID,
};

const EMPTY_SEARCH_MARKERS: &[&str] = &[
    "查无A漫",
    "查無A漫",
    "找不到",
    "没有找到",
    "沒有找到",
    "暂无",
    "暫無",
];

const COVER_ATTRS: &[&str] = &["data-original", "data-src", "src"];

const CARD_CONTAINER_SELECTOR: &str = ".list-col";
const RELATED_CONTAINER_SELECTOR: &str =
    "#related-block .list-col, .related-albums .list-col, .owl-carousel .list-col, #related_list .list-col";

pub struct ParsedAlbum {
    pub item: MediaCard,
    pub reading_id: String,
    pub episodes: Vec<ParsedChapter>,
    pub description: String,
    pub authors: Vec<String>,
    pub related: Vec<MediaCard>,
}

pub struct ParsedChapterData {
    pub title: String,
    pub referer: String,
    pub pages: Vec<ChapterPageEntry>,
    pub scramble_id: Option<String>,
}

pub struct ChapterPageEntry {
    pub page_index: u32,
    pub image_url: String,
    pub original_url: Option<String>,
    pub thumbnail_url: Option<String>,
}

pub fn build_media_card(
    kind: ResourceKind,
    id: &str,
    title: String,
    cover_url: String,
    subtitle: Option<String>,
    tags: Vec<String>,
) -> MediaCard {
    let media_id = match kind {
        ResourceKind::Album => id.to_string(),
        ResourceKind::Photo => format!("chapter-{id}"),
    };
    let media_kind = match kind {
        ResourceKind::Album => MediaKind::Comic,
        ResourceKind::Photo => MediaKind::SerialComic,
    };
    let url = canonical_resource_url(kind, id);
    MediaCard {
        site_id: SITE_ID.to_string(),
        id: media_id,
        title,
        url,
        cover_url,
        kind: media_kind,
        subtitle,
        duration_seconds: None,
        page_count: None,
        tags,
        extra: Vec::new(),
    }
}

fn extract_cover_url(base_url: &str, img_html: &str) -> String {
    for attr in COVER_ATTRS {
        let Some(raw) = host_kit::html_select_first_attr(img_html, "img", attr) else {
            continue;
        };
        if let Some(validated) = validate_media_url(base_url, &raw) {
            if is_valid_cover_url(&validated) {
                return validated;
            }
        }
    }
    String::new()
}

fn dedup_clean_labels(values: Vec<String>, strip_hash: bool) -> Vec<String> {
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for raw in values {
        let cleaned = host_kit::clean_text(&raw);
        let label = if strip_hash {
            cleaned.strip_prefix('#').unwrap_or(&cleaned).trim()
        } else {
            cleaned.trim()
        };
        if label.is_empty() {
            continue;
        }
        if seen.insert(label.to_ascii_lowercase()) {
            out.push(label.to_string());
        }
    }
    out
}

pub fn parse_cards(html: &str, base_url: &str, container_selector: &str) -> Vec<MediaCard> {
    let mut seen = HashSet::new();
    let mut items = Vec::new();
    for card_html in host_kit::html_select_html(html, container_selector) {
        let Some(overlay_html) =
            host_kit::html_select_html(&card_html, ".thumb-overlay-albums, .thumb-overlay")
                .into_iter()
                .next()
        else {
            continue;
        };
        let Some(href) = host_kit::html_select_first_attr(&overlay_html, "a[href]", "href") else {
            continue;
        };
        let Some(resolved) = host_kit::resolve_url(base_url, &href) else {
            continue;
        };
        let Some(identity) = parse_identity(&resolved) else {
            continue;
        };
        if identity.kind != ResourceKind::Album {
            continue;
        }
        let title = host_kit::html_select_first_text(&card_html, ".video-title")
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        if !seen.insert(identity.id.clone()) {
            continue;
        }
        let cover_url = extract_cover_url(base_url, &overlay_html);
        let tags = dedup_clean_labels(
            host_kit::html_select_text(&card_html, ".tags a, .label-tags a"),
            true,
        );
        let subtitle = host_kit::html_select_first_text(
            &card_html,
            ".title-truncate a[href*='/search/photos'], .author a, a[data-type=author]",
        )
        .filter(|s| !s.is_empty());

        items.push(build_media_card(
            ResourceKind::Album,
            &identity.id,
            title,
            cover_url,
            subtitle,
            tags,
        ));
    }
    items
}

pub fn has_empty_search_marker(html: &str) -> bool {
    let body_text = host_kit::html_select_first_text(html, "body").unwrap_or_default();
    EMPTY_SEARCH_MARKERS.iter().any(|m| body_text.contains(m))
}

#[derive(Debug, Clone, PartialEq, Eq)]
struct FeedSignature {
    path: String,
    sort: &'static str,
    query: Option<String>,
    main_tag: Option<String>,
    page: u32,
}

fn parse_feed_signature(raw_url: &str) -> Option<FeedSignature> {
    let parsed = parse_strict_https(raw_url)?;
    let page = match query_param(parsed.query, "page") {
        Some(raw) => parse_positive_u32(raw)?,
        None => 1,
    };
    let clean_path = parsed.path.trim_end_matches('/');
    if clean_path == SEARCH_PATH {
        let q = query_param(parsed.query, "search_query")
            .filter(|s| !s.is_empty())
            .map(host_kit::decode_url_component)?;
        let sort = parse_sort_query_param(query_param(parsed.query, "o"));
        let main_tag = query_param(parsed.query, "main_tag").map(str::to_string);
        return Some(FeedSignature {
            path: SEARCH_PATH.to_string(),
            sort,
            query: Some(q),
            main_tag,
            page,
        });
    }
    if clean_path == "/albums" {
        let sort_raw = query_param(parsed.query, "o");
        let sort = if sort_raw.is_none() {
            "mr"
        } else {
            parse_sort_query_param(sort_raw)
        };
        if sort.is_empty() {
            return None;
        }
        return Some(FeedSignature {
            path: "/albums".to_string(),
            sort,
            query: None,
            main_tag: None,
            page,
        });
    }
    if let Some(slug) = clean_path.strip_prefix("/albums/") {
        let lower = slug.to_ascii_lowercase();
        if !CATEGORY_SLUGS.contains(&lower.as_str()) {
            return None;
        }
        let sort_raw = query_param(parsed.query, "o");
        let sort = if sort_raw.is_none() {
            "mr"
        } else {
            parse_sort_query_param(sort_raw)
        };
        if sort.is_empty() {
            return None;
        }
        return Some(FeedSignature {
            path: format!("/albums/{lower}"),
            sort,
            query: None,
            main_tag: None,
            page,
        });
    }
    None
}

fn same_feed_pagination(target: &FeedSignature, expected: &FeedSignature) -> bool {
    if target == expected {
        return true;
    }
    // v1 treats default relevance ("") and newest ("mr") as pagination aliases.
    let sort_alias = (target.sort.is_empty() && expected.sort == "mr")
        || (target.sort == "mr" && expected.sort.is_empty());
    sort_alias
        && target.path == expected.path
        && target.query == expected.query
        && target.main_tag == expected.main_tag
        && target.page == expected.page
}

pub fn has_next_page(html: &str, base_url: &str, current_page: u32) -> bool {
    let Some(next_page) = current_page.checked_add(1) else {
        return false;
    };
    let Some(active) = parse_feed_signature(base_url) else {
        return false;
    };
    let mut expected = active;
    expected.page = next_page;

    let mut targets = host_kit::html_select_attr(html, ".pagination a[href]", "href");
    targets.extend(host_kit::html_select_attr(
        html,
        ".pagination option[value]",
        "value",
    ));
    for raw in targets {
        let Some(resolved) = host_kit::resolve_url(base_url, &raw) else {
            continue;
        };
        if let Some(sig) = parse_feed_signature(&resolved) {
            if same_feed_pagination(&sig, &expected) {
                return true;
            }
        }
    }
    false
}

pub fn parse_feed(
    html: &str,
    base_url: &str,
    page: u32,
    is_search: bool,
) -> Result<(Vec<MediaCard>, bool), PluginError> {
    let cards = parse_cards(html, base_url, CARD_CONTAINER_SELECTOR);
    let empty_search = is_search && (cards.is_empty() || has_empty_search_marker(html));
    if empty_search {
        return Ok((Vec::new(), false));
    }
    if cards.is_empty() {
        return Err(parse_error("JMComic returned no recognizable comic cards"));
    }
    let has_next = has_next_page(html, base_url, page);
    Ok((cards, has_next))
}

fn extract_chapter_id(base_url: &str, anchor_html: &str) -> Option<String> {
    let href = host_kit::html_select_first_attr(anchor_html, "a[href]", "href")?;
    let resolved = host_kit::resolve_url(base_url, &href)?;
    let identity = parse_identity(&resolved)?;
    (identity.kind == ResourceKind::Photo).then_some(identity.id)
}

pub fn parse_album(html: &str, base_url: &str, expected_id: &str) -> Result<ParsedAlbum, PluginError> {
    let title = host_kit::html_select_first_text(html, "#book-name").unwrap_or_default();
    if title.is_empty() {
        return Err(parse_error("JMComic returned no recognizable album title"));
    }
    let cover_url = host_kit::html_select_html(html, "img[itemprop=image]")
        .into_iter()
        .map(|img_html| extract_cover_url(base_url, &img_html))
        .find(|u| !u.is_empty())
        .unwrap_or_default();
    let description = host_kit::html_select_first_attr(html, "meta[name=description]", "content")
        .map(|s| host_kit::clean_text(&s))
        .unwrap_or_default();
    let tags = dedup_clean_labels(
        host_kit::html_select_text(
            html,
            "span[data-type=tags] a, #intro-block .tag-block a, .tag-block a[href*='/search/photos'], .tags a",
        ),
        true,
    );
    let authors = dedup_clean_labels(
        host_kit::html_select_text(html, "span[data-type=author] a, #intro-block .author-block a"),
        false,
    );

    let mut raw_episodes = Vec::new();
    for anchor_html in host_kit::html_select_html(html, "#episode-block .episode a[href]") {
        let Some(chapter_id) = extract_chapter_id(base_url, &anchor_html) else {
            continue;
        };
        let label = host_kit::html_select_first_text(&anchor_html, "a")
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| format!("章节 {chapter_id}"));
        let url = format!("{BASE_URL}/photo/{chapter_id}#album={expected_id}");
        raw_episodes.push(ParsedChapter {
            id: chapter_id,
            title: label,
            url,
            order: 0,
            updated_label: None,
        });
    }
    let episodes = dedup_chapters_in_order(raw_episodes);

    let reading_id = host_kit::html_select_html(html, "a.reading[href]")
        .into_iter()
        .find_map(|a| extract_chapter_id(base_url, &a))
        .or_else(|| episodes.first().map(|ep| ep.id.clone()))
        .or_else(|| {
            let selector = format!(".read-block .reading[data-aid={expected_id}]");
            host_kit::html_select_first_attr(html, &selector, "data-aid")?;
            host_kit::html_select_html(html, ".thumb-overlay > a[href]")
                .into_iter()
                .find_map(|a| {
                    extract_chapter_id(base_url, &a).filter(|id| id == expected_id)
                })
        })
        .ok_or_else(|| parse_error("JMComic album has no public reading entry"))?;

    let related = parse_cards(html, base_url, RELATED_CONTAINER_SELECTOR)
        .into_iter()
        .filter(|card| card.id != expected_id)
        .collect();

    let item = build_media_card(
        ResourceKind::Album,
        expected_id,
        title,
        cover_url,
        authors.first().cloned(),
        tags,
    );

    Ok(ParsedAlbum {
        item,
        reading_id,
        episodes,
        description,
        authors,
        related,
    })
}

fn extract_script_var(html: &str, name: &str) -> Option<String> {
    let pattern = format!(
        r#"(?:^|[;\r\n>])\s*(?:var|let|const)\s+{name}\s*=\s*['"]?([0-9]*)['"]?\s*;"#
    );
    for script_html in host_kit::html_select_html(html, "script:not([src])") {
        if let Some(val) = host_kit::regex_find(&pattern, &script_html, 1) {
            return Some(val);
        }
    }
    None
}

pub fn parse_chapter_pages(
    html: &str,
    base_url: &str,
    chapter_id: &str,
) -> Result<ParsedChapterData, PluginError> {
    let title = host_kit::html_select_first_text(html, "h1.pull-left").unwrap_or_default();
    let img_elements = host_kit::html_select_html(html, "img[id^=album_photo]");
    if img_elements.is_empty() {
        let is_paid = host_kit::html_select_attr(
            html,
            ".scramble-page.thewayhome a[href]",
            "href",
        )
        .into_iter()
        .any(|href| {
            host_kit::resolve_url(base_url, &href)
                .and_then(|u| parse_strict_https(&u).map(|p| p.path.to_string()))
                .as_deref()
                == Some("/payment")
        });
        if is_paid {
            return Err(unsupported_error(
                "paid chapter without public reading pages",
            ));
        }
        return Err(parse_error("JMComic returned no recognizable gallery pages"));
    }
    if title.is_empty() {
        return Err(parse_error("JMComic chapter title missing"));
    }

    let script_aid = extract_script_var(html, "aid");
    if let Some(ref aid) = script_aid {
        if !aid.is_empty() && aid != chapter_id {
            return Err(parse_error("JMComic script aid mismatches chapter ID"));
        }
    }
    let scramble_id = extract_script_var(html, "scramble_id").filter(|s| !s.is_empty());

    let mut pages = Vec::with_capacity(img_elements.len());
    let mut seen_idx = HashSet::new();
    for (fallback_idx, img_html) in img_elements.into_iter().enumerate() {
        let page_index = host_kit::html_select_first_attr(&img_html, "img", "data-page")
            .and_then(|s| s.parse::<u32>().ok())
            .unwrap_or(fallback_idx as u32);
        if !seen_idx.insert(page_index) {
            continue;
        }
        let raw_original = host_kit::html_select_first_attr(&img_html, "img", "data-original")
            .and_then(|s| validate_media_url(base_url, &s));
        let raw_src = host_kit::html_select_first_attr(&img_html, "img", "src")
            .and_then(|s| validate_media_url(base_url, &s));
        let Some(image_url) = raw_original.clone().or_else(|| raw_src.clone()) else {
            return Err(parse_error(format!(
                "JMComic page {} has no valid image URL",
                page_index + 1
            )));
        };
        let thumbnail_url = raw_src.filter(|s| s != &image_url);
        pages.push(ChapterPageEntry {
            page_index,
            image_url,
            original_url: raw_original,
            thumbnail_url,
        });
    }
    pages.sort_by_key(|p| p.page_index);

    Ok(ParsedChapterData {
        title,
        referer: base_url.to_string(),
        pages,
        scramble_id,
    })
}

pub fn build_page_refs(chapter_id: &str, pages: &[ChapterPageEntry]) -> Vec<GalleryPageRef> {
    pages
        .iter()
        .enumerate()
        .map(|(idx, entry)| GalleryPageRef {
            index: (idx as u32) + 1,
            page_url: build_page_url(chapter_id, (idx as u32) + 1),
            thumbnail_url: entry.thumbnail_url.clone(),
        })
        .collect()
}

pub fn build_detail_extras(
    album_id: Option<&str>,
    chapter: &ParsedChapterData,
    chapter_id: &str,
    has_multiple_chapters: bool,
) -> Vec<KvPair> {
    let mut extra = Vec::with_capacity(4);
    if let Some(aid) = album_id {
        extra.push(KvPair {
            key: "comicId".to_string(),
            value: aid.to_string(),
        });
        if has_multiple_chapters {
            extra.push(KvPair {
                key: "chaptersUrl".to_string(),
                value: format!("{BASE_URL}/album/{aid}#{CHAPTERS_FRAGMENT}"),
            });
        }
    }
    extra.push(KvPair {
        key: "chapterId".to_string(),
        value: chapter_id.to_string(),
    });
    extra.push(KvPair {
        key: "imageReferer".to_string(),
        value: chapter.referer.clone(),
    });
    if let Some(ref scramble_id) = chapter.scramble_id {
        extra.push(KvPair {
            key: "scrambleId".to_string(),
            value: scramble_id.clone(),
        });
    }
    extra
}
