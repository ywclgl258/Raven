//! Pure HTML and URL parsers for Linovelib (`www.linovelib.com`), backed solely by `KitOps`.

use raven_shared_kit::raven_shared_engine::KitOps;
use raven_shared_kit::{KvPair, MediaCard, MediaKind, NovelChapterRef, NovelDetail, NovelVolume};

pub const SITE_ID: &str = "linovelib";
pub const BASE_URL: &str = "https://www.linovelib.com";
const PLACEHOLDER_COVER: &str = "book-cover-no.svg";
const PAGINATION_SELECTORS: &[&str] = &[
    "div.pages",
    "div.page",
    "div.pagination",
    "ul.pagination",
    "div#page",
    "div.pagelist",
    "div.page_box",
];
const PUBLICATION_STATES: &[(&str, &str)] = &[
    ("连载", "连载中"),
    ("连载中", "连载中"),
    ("完结", "已完结"),
    ("已完结", "已完结"),
    ("連載", "连载中"),
    ("連載中", "连载中"),
    ("完結", "已完结"),
    ("已完結", "已完结"),
];

pub struct ParsedChapterFragment {
    pub title: String,
    pub paragraphs: Vec<String>,
    pub image_urls: Vec<String>,
    pub prev_href: Option<String>,
    pub next_href: Option<String>,
}

/// Normalizes a linovelib URL or rooted path into a query/fragment-free rooted path.
pub fn normalize_path(href: &str) -> Option<String> {
    let raw = href.trim();
    if raw.is_empty() {
        return None;
    }
    let path = if raw.starts_with('/') {
        raw
    } else {
        strip_allowed_origin(raw)?
    };
    let without_frag = path.split('#').next().unwrap_or(path);
    let clean = without_frag.split('?').next().unwrap_or(without_frag);
    if clean.starts_with('/') {
        Some(clean.to_string())
    } else {
        None
    }
}

/// Canonicalizes a full http/https linovelib URL to `https://www.linovelib.com<path>`.
pub fn canonicalize_url(raw_url: &str) -> Option<String> {
    let raw = raw_url.trim();
    let rest = strip_allowed_origin(raw)?;
    let without_frag = rest.split('#').next().unwrap_or(rest);
    let path = without_frag.split('?').next().unwrap_or(without_frag);
    parse_novel_path(path)?;
    Some(format!("{BASE_URL}{path}"))
}

fn strip_allowed_origin(raw: &str) -> Option<&str> {
    let prefixes = [
        "https://www.linovelib.com",
        "http://www.linovelib.com",
        "https://linovelib.com",
        "http://linovelib.com",
    ];
    for prefix in prefixes {
        if raw.len() > prefix.len()
            && raw
                .get(..prefix.len())
                .is_some_and(|head| head.eq_ignore_ascii_case(prefix))
            && raw.as_bytes().get(prefix.len()) == Some(&b'/')
        {
            return raw.get(prefix.len()..);
        }
    }
    None
}

fn is_ascii_digits(s: &str) -> bool {
    !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit())
}

/// Matches `/novel/<id>.html`.
pub fn parse_exact_novel_id(path: &str) -> Option<String> {
    let inner = path.strip_prefix("/novel/")?.strip_suffix(".html")?;
    is_ascii_digits(inner).then(|| inner.to_string())
}

/// Matches `/novel/<id>/<cid>.html`.
pub fn parse_exact_chapter(path: &str) -> Option<(String, String)> {
    let inner = path.strip_prefix("/novel/")?.strip_suffix(".html")?;
    let (nid, cid) = inner.split_once('/')?;
    if is_ascii_digits(nid) && is_ascii_digits(cid) {
        Some((nid.to_string(), cid.to_string()))
    } else {
        None
    }
}

/// Matches `/novel/<id>/<cid>_<sub>.html`.
pub fn parse_chapter_subpage(path: &str) -> Option<(String, String)> {
    let inner = path.strip_prefix("/novel/")?.strip_suffix(".html")?;
    let (nid, rest) = inner.split_once('/')?;
    let (cid, sub) = rest.split_once('_')?;
    if is_ascii_digits(nid) && is_ascii_digits(cid) && is_ascii_digits(sub) {
        Some((nid.to_string(), cid.to_string()))
    } else {
        None
    }
}

/// Parses `/novel/<id>.html`, `/novel/<id>/catalog[/]`, `/novel/<id>/<cid>.html`,
/// or `/novel/<id>/<cid>_<sub>.html`.
pub fn parse_novel_path(path: &str) -> Option<(String, Option<String>)> {
    if let Some(nid) = parse_exact_novel_id(path) {
        return Some((nid, None));
    }
    if let Some(inner) = path.strip_prefix("/novel/") {
        if let Some(nid) = inner
            .strip_suffix("/catalog/")
            .or_else(|| inner.strip_suffix("/catalog"))
        {
            if is_ascii_digits(nid) {
                return Some((nid.to_string(), None));
            }
        }
    }
    if let Some((nid, cid)) = parse_exact_chapter(path) {
        return Some((nid, Some(cid)));
    }
    if let Some((nid, cid)) = parse_chapter_subpage(path) {
        return Some((nid, Some(cid)));
    }
    None
}

pub fn is_same_chapter_subpage(novel_id: &str, chapter_id: &str, path: Option<&str>) -> bool {
    let Some(p) = path else {
        return false;
    };
    parse_chapter_subpage(p)
        .is_some_and(|(nid, cid)| nid == novel_id && cid == chapter_id)
}

pub fn parse_top_list<K: KitOps>(kit: &K, html: &str) -> Vec<MediaCard> {
    let mut items = Vec::new();
    for card in kit.html_select_html(html, "div.rank_d_list") {
        let Some(href) = kit.html_select_first_attr(&card, "div.rank_d_b_name a[href]", "href")
        else {
            continue;
        };
        let Some(path) = normalize_path(&href) else {
            continue;
        };
        let Some(novel_id) = parse_exact_novel_id(&path) else {
            continue;
        };
        let title = kit
            .html_select_first_text(&card, "div.rank_d_b_name a[href]")
            .map(|t| kit.clean_text(&t))
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        let cover_url = resolve_image_attr(kit, &card, "div.rank_d_book_img img");
        let cate_texts: Vec<String> = kit
            .html_select_text(&card, "div.rank_d_b_cate a")
            .into_iter()
            .map(|t| kit.clean_text(&t))
            .collect();
        let author_name = cate_texts.first().cloned().unwrap_or_default();
        let tags: Vec<String> = cate_texts
            .into_iter()
            .skip(1)
            .filter(|label| !label.is_empty())
            .collect();
        let summary = kit
            .html_select_first_text(&card, "div.rank_d_b_info")
            .map(|t| kit.clean_text(&t))
            .unwrap_or_default();

        let mut extra = Vec::new();
        if !summary.is_empty() {
            extra.push(KvPair {
                key: "summary".to_string(),
                value: summary,
            });
        }
        if !author_name.is_empty() {
            extra.push(KvPair {
                key: "author".to_string(),
                value: author_name.clone(),
            });
        }
        if let Some(imprint) = tags
            .iter()
            .find(|label| label.ends_with("文库") || label.ends_with("文庫"))
        {
            extra.push(KvPair {
                key: "filter.文库".to_string(),
                value: imprint.clone(),
            });
        }
        if let Some(status) = tags.iter().find_map(|label| publication_state(label)) {
            extra.push(KvPair {
                key: "status".to_string(),
                value: status.to_string(),
            });
        }

        items.push(MediaCard {
            site_id: SITE_ID.to_string(),
            id: novel_id,
            title,
            url: format!("{BASE_URL}{path}"),
            cover_url,
            kind: MediaKind::Novel,
            subtitle: (!author_name.is_empty()).then_some(author_name),
            duration_seconds: None,
            page_count: None,
            tags,
            extra,
        });
    }
    items
}

pub fn parse_novel_detail<K: KitOps>(
    kit: &K,
    novel_id: &str,
    detail_html: &str,
    catalog_html: &str,
) -> NovelDetail {
    let title = kit
        .html_select_first_text(detail_html, "h1.book-name")
        .map(|t| kit.clean_text(&t))
        .filter(|t| !t.is_empty())
        .or_else(|| {
            kit.html_select_first_attr(detail_html, "meta[property=og:novel:book_name]", "content")
                .map(|t| t.trim().to_string())
                .filter(|t| !t.is_empty())
        })
        .unwrap_or_else(|| format!("轻小说 {novel_id}"));
    let cover_url = resolve_image_attr(kit, detail_html, "div.book-img img");
    let author_name = kit
        .html_select_first_attr(detail_html, "meta[property=og:novel:author]", "content")
        .map(|t| t.trim().to_string())
        .unwrap_or_default();
    let author_url = kit
        .html_select_first_attr(detail_html, "meta[property=og:novel:author_link]", "content")
        .map(|t| t.trim().to_string())
        .unwrap_or_default();
    let status_label = kit
        .html_select_first_text(detail_html, "div.book-label a.state")
        .map(|t| kit.clean_text(&t))
        .filter(|t| !t.is_empty())
        .or_else(|| {
            kit.html_select_first_attr(detail_html, "meta[property=og:novel:status]", "content")
                .map(|t| t.trim().to_string())
        })
        .unwrap_or_default();
    let imprint = kit
        .html_select_first_text(detail_html, "div.book-label a.label")
        .map(|t| kit.clean_text(&t))
        .unwrap_or_default();
    let tags = parse_detail_tags(kit, detail_html);

    let description = kit
        .html_select_html(detail_html, "div.book-dec p")
        .into_iter()
        .filter(|p_html| !root_has_class(kit, p_html, "backupname"))
        .filter_map(|p_html| {
            let text = kit
                .html_select_first_text(&p_html, "body > *")
                .map(|t| kit.clean_text(&t))
                .unwrap_or_default();
            (!text.is_empty()).then_some(text)
        })
        .collect::<Vec<_>>()
        .join("\n");

    let volumes = parse_catalog(kit, novel_id, catalog_html);
    let chapter_count = volumes.iter().map(|v| v.chapters.len()).sum::<usize>();
    let mut extra = Vec::new();
    if !status_label.is_empty() {
        extra.push(KvPair {
            key: "status".to_string(),
            value: status_label,
        });
    }
    if !imprint.is_empty() {
        extra.push(KvPair {
            key: "imprint".to_string(),
            value: imprint,
        });
    }
    if !author_url.is_empty() {
        extra.push(KvPair {
            key: "author_url".to_string(),
            value: author_url,
        });
    }

    let authors = if author_name.is_empty() {
        Vec::new()
    } else {
        vec![author_name.clone()]
    };

    NovelDetail {
        item: MediaCard {
            site_id: SITE_ID.to_string(),
            id: novel_id.to_string(),
            title,
            url: format!("{BASE_URL}/novel/{novel_id}.html"),
            cover_url,
            kind: MediaKind::Novel,
            subtitle: (!author_name.is_empty()).then_some(author_name),
            duration_seconds: None,
            page_count: Some(chapter_count as u32),
            tags,
            extra,
        },
        description,
        authors,
        volumes,
    }
}

pub fn parse_catalog<K: KitOps>(kit: &K, novel_id: &str, catalog_html: &str) -> Vec<NovelVolume> {
    let mut volumes = Vec::new();
    let mut order: u32 = 0;
    for (idx, vol_html) in kit
        .html_select_html(catalog_html, "div#volume-list div.volume")
        .into_iter()
        .enumerate()
    {
        let volume_title = kit
            .html_select_first_text(&vol_html, "h2.v-line")
            .map(|t| kit.clean_text(&t))
            .unwrap_or_default();
        let mut chapters = Vec::new();
        for a_html in kit.html_select_html(&vol_html, "ul.chapter-list li a[href]") {
            let Some(href) = kit.html_select_first_attr(&a_html, "body > *", "href") else {
                continue;
            };
            let Some(path) = normalize_path(&href) else {
                continue;
            };
            let Some((target_nid, chapter_id)) = parse_exact_chapter(&path) else {
                continue;
            };
            if target_nid != novel_id {
                continue;
            }
            let chapter_title = kit
                .html_select_first_text(&a_html, "body > *")
                .map(|t| kit.clean_text(&t))
                .unwrap_or_default();
            if chapter_title.is_empty() {
                continue;
            }
            chapters.push(NovelChapterRef {
                id: chapter_id,
                title: chapter_title,
                url: format!("{BASE_URL}{path}"),
                order,
            });
            order = order.saturating_add(1);
        }
        if !chapters.is_empty() {
            volumes.push(NovelVolume {
                id: format!("vol-{}", idx + 1),
                title: volume_title,
                chapters,
            });
        }
    }
    volumes
}

pub fn parse_chapter_page<K: KitOps>(kit: &K, html: &str) -> ParsedChapterFragment {
    let title = kit
        .html_select_first_text(html, "h1")
        .map(|t| kit.clean_text(&t))
        .filter(|t| !t.is_empty())
        .or_else(|| {
            kit.html_select_first_text(html, "div.mlfy_main_sz h1")
                .map(|t| kit.clean_text(&t))
        })
        .unwrap_or_default();

    let mut paragraphs = Vec::new();
    let mut image_urls = Vec::new();
    for child in kit.html_select_html(html, "div#TextContent > *") {
        let tag = leading_tag_name(&child);
        if tag.eq_ignore_ascii_case("p") {
            collect_images(kit, &child, &mut image_urls);
            let text = kit
                .html_select_first_text(&child, "body > *")
                .map(|t| kit.clean_text(&t))
                .unwrap_or_default();
            if !text.is_empty() && !is_broken_notice(&text) {
                paragraphs.push(text);
            }
        } else if tag.eq_ignore_ascii_case("img") {
            let url = resolve_image_attr(kit, &child, "img");
            if !url.is_empty() {
                image_urls.push(url);
            }
        } else {
            let id = kit
                .html_select_first_attr(&child, "body > *", "id")
                .unwrap_or_default();
            if id == "show-more-images" || root_has_class(kit, &child, "index-gox") {
                continue;
            }
            collect_images(kit, &child, &mut image_urls);
        }
    }

    let mut prev_href = None;
    let mut next_href = None;
    for a_html in kit.html_select_html(html, "div.mlfy_page a[href]") {
        let text = kit
            .html_select_first_text(&a_html, "body > *")
            .unwrap_or_default();
        let href = kit
            .html_select_first_attr(&a_html, "body > *", "href")
            .and_then(|raw| normalize_path(&raw));
        if prev_href.is_none() && text.contains("上一") {
            prev_href = href;
        } else if next_href.is_none() && text.contains("下一") {
            next_href = href;
        }
    }

    ParsedChapterFragment {
        title,
        paragraphs,
        image_urls,
        prev_href,
        next_href,
    }
}

/// Returns `Some(true/false)` when pagination markup exists, or `None` when absent.
pub fn has_next_page_link<K: KitOps>(kit: &K, html: &str, current_page: u32) -> Option<bool> {
    if html.trim().is_empty() {
        return None;
    }
    let container = PAGINATION_SELECTORS
        .iter()
        .find_map(|sel| kit.html_select_html(html, sel).into_iter().next())?;
    let anchors = kit.html_select_html(&container, "a[href]");
    if anchors.is_empty() {
        return if container.contains("rank_d_pagesize") {
            None
        } else {
            Some(false)
        };
    }
    let has_next = anchors.into_iter().any(|a_html| {
        let text = kit
            .html_select_first_text(&a_html, "body > *")
            .map(|t| kit.clean_text(&t))
            .unwrap_or_default();
        if text.contains("下一页")
            || text.contains("下一頁")
            || matches!(text.as_str(), ">" | "›" | "»")
        {
            return true;
        }
        kit.html_select_first_attr(&a_html, "body > *", "href")
            .and_then(|href| extract_trailing_page_number(&href))
            .is_some_and(|num| num > current_page)
    });
    Some(has_next)
}

fn parse_detail_tags<K: KitOps>(kit: &K, html: &str) -> Vec<String> {
    let mut result = Vec::new();
    for raw in kit.html_select_text(html, "div.book-label span a") {
        push_unique(&mut result, kit.clean_text(&raw));
    }
    if result.is_empty() {
        if let Some(raw) =
            kit.html_select_first_attr(html, "meta[property=og:novel:tags]", "content")
        {
            for part in raw.split(|c: char| c == ',' || c.is_whitespace()) {
                push_unique(&mut result, part.trim().to_string());
            }
        }
    }
    result
}

fn push_unique(out: &mut Vec<String>, value: String) {
    if !value.is_empty() && !out.iter().any(|existing| existing == &value) {
        out.push(value);
    }
}

fn collect_images<K: KitOps>(kit: &K, html: &str, out: &mut Vec<String>) {
    for img_html in kit.html_select_html(html, "img") {
        let url = resolve_image_attr(kit, &img_html, "img");
        if !url.is_empty() {
            out.push(url);
        }
    }
}

fn resolve_image_attr<K: KitOps>(kit: &K, html: &str, selector: &str) -> String {
    for attr in ["data-original", "data-src", "src"] {
        let Some(raw) = kit.html_select_first_attr(html, selector, attr) else {
            continue;
        };
        let cleaned = raw.trim();
        if cleaned.is_empty()
            || cleaned.starts_with("data:")
            || cleaned.contains(PLACEHOLDER_COVER)
        {
            continue;
        }
        if cleaned.starts_with("https://") || cleaned.starts_with("http://") {
            return cleaned.to_string();
        }
        if cleaned.starts_with("//") {
            return format!("https:{cleaned}");
        }
        if cleaned.starts_with('/') {
            return format!("{BASE_URL}{cleaned}");
        }
        return String::new();
    }
    String::new()
}

fn root_has_class<K: KitOps>(kit: &K, fragment: &str, class_name: &str) -> bool {
    kit.html_select_first_attr(fragment, "body > *", "class")
        .is_some_and(|cls| cls.split_whitespace().any(|tok| tok == class_name))
}

fn leading_tag_name(fragment: &str) -> &str {
    let trimmed = fragment.trim_start();
    let Some(rest) = trimmed.strip_prefix('<') else {
        return "";
    };
    let end = rest
        .find(|c: char| c.is_ascii_whitespace() || c == '>' || c == '/')
        .unwrap_or(rest.len());
    rest.get(..end).unwrap_or("")
}

fn extract_trailing_page_number(href: &str) -> Option<u32> {
    let without_frag = href.split('#').next().unwrap_or(href);
    let without_query = without_frag.split('?').next().unwrap_or(without_frag);
    let stem = without_query.strip_suffix(".html")?;
    let digits = stem.rsplit('/').next()?;
    if !is_ascii_digits(digits) {
        return None;
    }
    digits.parse::<u32>().ok()
}

fn is_broken_notice(text: &str) -> bool {
    text.contains("內容加載失敗") || text.contains("内容加载失败")
}

fn publication_state(label: &str) -> Option<&'static str> {
    PUBLICATION_STATES
        .iter()
        .find_map(|(k, v)| (*k == label).then_some(*v))
}
