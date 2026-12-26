//! Directory routes and link labels. Keep canonical host checks with the plugin.
use super::{
    segment,
    wordpress::{doc_for, empty_listing, image_groups, inline, looks_empty, selector},
};
use crate::{put_int, put_text, wire::Reader, MAX_BYTES};
use regex::Regex;
use std::sync::LazyLock;

/// Extract only named links from the archive body. The plugin checks origin,
/// path depth and decoded slug before turning each link into a feed.
pub(super) fn archive_links(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let section = r.text()?;
    let doc = doc_for(r.text()?)?;
    r.finish()?;
    let (css, pages) = match section {
        "cosplayer" | "character" => (
            "article.post-card a.card-title[href]",
            super::coswives::last_page(&doc)?,
        ),
        "models" => ("main li a[href]", 1),
        "best-cosplayer" | "explore-categories" => ("main p a[href]", 1),
        "top-search" => ("main strong a[href]", 1),
        _ => return None,
    };
    let mut out = Vec::new();
    put_int(&mut out, pages);
    for link in doc.select(&selector(css)?) {
        let title = inline(link)?;
        if title.is_empty() {
            continue;
        }
        put_text(&mut out, link.attr("href")?.trim());
        put_text(&mut out, &title);
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    Some(out)
}

fn epic_path(section: &str, page: i32, query: &str) -> Option<String> {
    let requested = i64::from(page.max(1));
    let section = section.trim();
    let page_from =
        |s: &str| i64::from(s.parse::<i32>().ok().filter(|&n| n > 0).unwrap_or(1)) + requested - 1;
    if let Some(value) = section
        .strip_prefix("series:")
        .or_else(|| section.strip_prefix("parody:"))
    {
        let id = value.trim();
        if requested != 1
            || id.is_empty()
            || id.starts_with('0')
            || !id.bytes().all(|b| b.is_ascii_digit())
        {
            return None;
        }
        return Some(format!("/en/parody/{id}"));
    }
    if section.eq_ignore_ascii_case("parodies") {
        return (requested == 1).then(|| "/en/parodies".to_owned());
    }
    if section.eq_ignore_ascii_case("characters") {
        return Some(format!("/en/characters/{requested}"));
    }
    if let Some(start) = section.strip_prefix("characters:") {
        return Some(format!("/en/characters/{}", page_from(start.trim())));
    }
    let query = query.trim();
    let (start, name) = if section.is_empty() || section.eq_ignore_ascii_case("cosers") {
        (requested, query)
    } else {
        let (start, name) = section.strip_prefix("cosers:")?.split_once(':')?;
        (
            page_from(start),
            if query.is_empty() { name.trim() } else { query },
        )
    };
    let mut path = format!("/en/cosers/{start}");
    if !name.is_empty() {
        path.push_str("?coserName=");
        path.push_str(&segment(name));
    }
    Some(path)
}

pub(super) fn route(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let section = r.text()?;
    let page = r.int()?;
    let query = r.text()?;
    r.finish()?;
    let mut out = Vec::new();
    put_text(
        &mut out,
        &epic_path(section, page, query).unwrap_or_default(),
    );
    Some(out)
}

pub(super) fn epic(mut r: Reader<'_>) -> Option<Vec<u8>> {
    // Invalid links must not suppress an explicit empty marker. The plugin
    // still checks ownership and canonical IDs after resolving each URL.
    static ENTRY: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r"^/en/(?:coser/[0-9]+/[0-9]+|(?:parody|character)/[0-9]+)/?(?:[?#]|$)").unwrap()
    });
    static SETS: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)(\d+)\s*Sets?\b").unwrap());
    static SUFFIX: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?i)\s*[·•]\s*\d+\s*Sets?\s*$").unwrap());
    let path = r.text()?;
    let doc = doc_for(r.text()?)?;
    r.finish()?;
    let (prefix, title) = if path.starts_with("/en/parodies") {
        ("/en/parody/", "p")
    } else if path.starts_with("/en/parody/") || path.starts_with("/en/characters") {
        ("/en/character/", "p")
    } else {
        ("/en/coser/", "h3")
    };
    let targets = selector(&format!(r#"a[href^="{prefix}" i]"#))?;
    let caption = selector(title)?;
    let img = selector("img")?;
    let mut out = Vec::new();
    let links = selector("a[href]")?;
    let nav = doc.select(&links);
    put_int(&mut out, nav.clone().count() as i32);
    for a in nav {
        put_text(&mut out, a.attr("href")?);
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    let start = out.len();
    for a in doc.select(&targets) {
        let href = a.attr("href")?.trim();
        if !ENTRY.is_match(href) {
            continue;
        }
        let raw = match a.select(&caption).next() {
            Some(title) => inline(title)?,
            None => String::new(),
        };
        let raw = if raw.is_empty() { inline(a)? } else { raw };
        let label = SUFFIX.replace(&raw, "");
        if label.trim().is_empty() {
            continue;
        }
        put_text(&mut out, href);
        put_text(&mut out, label.trim());
        put_int(
            &mut out,
            SETS.captures(&raw)
                .and_then(|c| c[1].parse().ok())
                .unwrap_or(0),
        );
        image_groups(a.select(&img).next(), &mut out)?;
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    if start == out.len() && looks_empty(&doc)? {
        empty_listing(out)
    } else {
        Some(out)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn directory_url_handles_embedded_query_and_overflow() {
        assert_eq!(
            epic_path("cosers:4:x+y:z", 2, "").unwrap(),
            "/en/cosers/5?coserName=x%2By%3Az"
        );
        assert_eq!(
            epic_path("characters:7", i32::MAX, "").unwrap(),
            "/en/characters/2147483653"
        );
        assert!(epic_path("series:01", 1, "").is_none());
        assert!(epic_path("parodies", 2, "").is_none());
    }

    #[test]
    fn filters_distinguish_visible_no_data_from_a_missing_results_layout() {
        for (html, marker) in [
            ("<div>No <strong>data</strong></div>", -2),
            (
                "<script>const msg = 'No data'</script><div>Unexpected layout</div>",
                0,
            ),
        ] {
            let mut data = Vec::new();
            put_text(&mut data, "/en/cosers/1");
            put_text(&mut data, html);
            assert_eq!(Reader(&epic(Reader(&data)).unwrap()).int(), Some(marker));
        }
    }

    #[test]
    fn every_directory_section_retains_navigation_on_explicit_empty_pages() {
        for (path, target, caption) in [
            ("/en/cosers/1", "/en/coser/12/1", "h3"),
            ("/en/characters/2", "/en/character/12", "p"),
            ("/en/parodies", "/en/parody/12", "p"),
            ("/en/parody/17", "/en/character/12", "p"),
        ] {
            let parse = |href: &str| {
                let mut request = Vec::new();
                put_text(&mut request, path);
                put_text(
                    &mut request,
                    &format!(
                        "<div class=no-results></div><a href='{href}'><{caption}>Name · 2 Sets</{caption}></a>"
                    ),
                );
                epic(Reader(&request)).unwrap()
            };
            let invalid = format!("{target}/invalid");
            let empty = parse(&invalid);
            let mut r = Reader(&empty);
            assert_eq!(r.int(), Some(-2));
            assert_eq!(r.strings().unwrap(), [invalid.as_str()]);
            r.finish().unwrap();

            let valid = parse(target);
            let mut r = Reader(&valid);
            assert_eq!(r.strings().unwrap(), [target]);
            assert_eq!(r.text(), Some(target));
            assert_eq!(r.text(), Some("Name"));
            assert_eq!(r.int(), Some(2));
            assert_eq!(r.int(), Some(0));
            r.finish().unwrap();
        }
    }

    #[test]
    fn clean_labels_and_preserve_all_pagination_links() {
        let mut request = Vec::new();
        put_text(&mut request, "/en/cosers/1");
        put_text(
            &mut request,
            r#"<a href="/en/coser/23/1"><h3>Name • 34 Sets</h3></a><a href="/en/cosers/2">Next</a>"#,
        );
        let out = epic(Reader(&request)).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.strings().unwrap(), ["/en/coser/23/1", "/en/cosers/2"]);
        assert_eq!(r.text(), Some("/en/coser/23/1"));
        assert_eq!(r.text(), Some("Name"));
        assert_eq!(r.int(), Some(34));
        assert_eq!(r.int(), Some(0));
        assert!(r.finish().is_some());
    }
}
