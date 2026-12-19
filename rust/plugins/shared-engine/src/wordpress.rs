use std::collections::HashSet;

use crate::kit_ops::{KitOps, ParsedCard, ParsedGalleryPages, ParsedPage};

/// Declarative configuration for a WordPress-based photo/cosplay site.
#[derive(Debug, Clone)]
pub struct WordPressSiteConfig<'a> {
    pub site_id: &'a str,
    pub base_url: &'a str,
    pub card_selector: &'a str,
    pub title_selector: &'a str,
    pub link_selector: &'a str,
    pub image_selector: &'a str,
    pub content_image_selector: &'a str,
    pub next_page_selector: &'a str,
    pub pagination_link_selector: &'a str,
    pub ignored_url_substrings: &'a [&'a str],
}

impl<'a> WordPressSiteConfig<'a> {
    pub fn standard(site_id: &'a str, base_url: &'a str) -> Self {
        Self {
            site_id,
            base_url,
            card_selector: "article",
            title_selector: "h2 a, h3 a, .entry-title a",
            link_selector: "h2 a, h3 a, .entry-title a, a",
            image_selector: "img",
            content_image_selector: ".entry-content img, .post-content img, article img",
            next_page_selector: "a.next.page-numbers, a[rel=\"next\"]",
            pagination_link_selector: ".page-links a, .post-page-numbers",
            ignored_url_substrings: &["avatar", "gravatar", "logo", "emoji", "smilies", "data:image"],
        }
    }
}

fn is_ignored_url(url: &str, ignored: &[&str]) -> bool {
    let lower = url.to_ascii_lowercase();
    ignored.iter().any(|needle| lower.contains(&needle.to_ascii_lowercase()))
}

fn extract_best_image_attr(kit: &dyn KitOps, html: &str, selector: &str) -> Option<String> {
    for attr in ["data-lazy-src", "data-original", "data-src", "src"] {
        if let Some(raw) = kit.html_select_first_attr(html, selector, attr) {
            let trimmed = raw.trim();
            if !trimmed.is_empty() && !trimmed.starts_with("data:") {
                return Some(trimmed.to_string());
            }
        }
    }
    None
}

fn derive_wp_id(url: &str) -> String {
    let no_query = url.split('?').next().unwrap_or(url);
    let trimmed = no_query.trim_end_matches('/');
    trimmed
        .rsplit('/')
        .find(|seg| !seg.is_empty())
        .unwrap_or(trimmed)
        .to_string()
}

pub fn parse_wp_feed(
    kit: &dyn KitOps,
    cfg: &WordPressSiteConfig<'_>,
    html: &str,
    page: u32,
) -> ParsedPage {
    let card_fragments = kit.html_select_html(html, cfg.card_selector);
    let mut seen = HashSet::new();
    let mut items = Vec::new();

    for card_html in card_fragments {
        let Some(raw_href) = kit.html_select_first_attr(&card_html, cfg.link_selector, "href")
        else {
            continue;
        };
        let Some(url) = kit.resolve_url(cfg.base_url, &raw_href) else {
            continue;
        };
        if !seen.insert(url.clone()) {
            continue;
        }
        let raw_title = kit
            .html_select_first_text(&card_html, cfg.title_selector)
            .or_else(|| kit.html_select_first_attr(&card_html, cfg.image_selector, "alt"))
            .unwrap_or_default();
        let title = kit.clean_text(&kit.decode_html_entities(&raw_title));
        if title.is_empty() {
            continue;
        }
        let cover_url = extract_best_image_attr(kit, &card_html, cfg.image_selector)
            .and_then(|raw| kit.resolve_url(cfg.base_url, &raw))
            .map(|u| kit.deduplicate_image_ext(&u))
            .filter(|u| !is_ignored_url(u, cfg.ignored_url_substrings))
            .unwrap_or_default();

        items.push(ParsedCard {
            site_id: cfg.site_id.to_string(),
            id: derive_wp_id(&url),
            title,
            url,
            cover_url,
            subtitle: None,
            duration_seconds: None,
            page_count: None,
            tags: Vec::new(),
        });
    }

    let has_next = kit
        .html_select_first_attr(html, cfg.next_page_selector, "href")
        .is_some();

    ParsedPage {
        items,
        page,
        has_next,
    }
}

pub fn parse_wp_gallery_pages(
    kit: &dyn KitOps,
    cfg: &WordPressSiteConfig<'_>,
    html: &str,
    page_url: &str,
) -> ParsedGalleryPages {
    let mut seen_imgs = HashSet::new();
    let mut image_urls = Vec::new();
    let img_nodes = kit.html_select_html(html, cfg.content_image_selector);

    for img_html in img_nodes {
        if let Some(raw) = extract_best_image_attr(kit, &img_html, "img") {
            if let Some(resolved) = kit.resolve_url(page_url, &raw) {
                let cleaned = kit.deduplicate_image_ext(&kit.strip_fragment(&resolved));
                if !is_ignored_url(&cleaned, cfg.ignored_url_substrings)
                    && seen_imgs.insert(cleaned.clone())
                {
                    image_urls.push(cleaned);
                }
            }
        }
    }

    let mut seen_pages = HashSet::new();
    let mut pagination_urls = Vec::new();
    for raw_href in kit.html_select_attr(html, cfg.pagination_link_selector, "href") {
        if let Some(resolved) = kit.resolve_url(page_url, &raw_href) {
            let norm = kit.normalize_url(&resolved);
            if norm != kit.normalize_url(page_url) && seen_pages.insert(norm.clone()) {
                pagination_urls.push(norm);
            }
        }
    }

    ParsedGalleryPages {
        image_urls,
        pagination_urls,
    }
}

pub fn parse_wp_tags(kit: &dyn KitOps, html: &str, tag_selector: &str) -> Vec<String> {
    let mut seen = HashSet::new();
    kit.html_select_text(html, tag_selector)
        .into_iter()
        .map(|raw| kit.clean_text(&kit.decode_html_entities(&raw)))
        .filter(|tag| !tag.is_empty() && seen.insert(tag.to_ascii_lowercase()))
        .collect()
}
