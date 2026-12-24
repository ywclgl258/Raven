use crate::{put_int, put_text, wire::Reader, MAX_BYTES};
use regex::Regex;
use std::{collections::HashSet, sync::LazyLock};

pub(super) fn foam_empty_search(doc: &scraper::Html) -> Option<bool> {
    use super::wordpress::{inline, looks_empty, selector};
    static EMPTY_COUNT: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?i)(?:\ba total of 0\b|\b0 articles\b)").unwrap());
    for span in doc.select(&selector(".filter-tag .fl_list span")?) {
        if EMPTY_COUNT.is_match(&inline(span)?) {
            return Some(true);
        }
    }
    looks_empty(doc)
}

pub(super) fn foam_archive(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let page = r.int()?;
    let query = r.text()?;
    r.finish()?;
    let mut path = if page > 1 {
        format!("/page/{page}")
    } else {
        "/".to_owned()
    };
    if !query.is_empty() {
        path.push_str(&format!("?post_type=post&s={}", super::encoded(query)));
    }
    let mut out = Vec::new();
    put_text(&mut out, &path);
    Some(out)
}

pub(super) fn photo_count(title: &str) -> Option<i32> {
    static COUNT: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(
        r"(?i)(?:([0-9]+)\s*(?:photos?|pics?|images?|张|張)|(?:\[|\(|\s)([0-9]+)\s*P(?:\]|\)|\b))").unwrap()
    });
    let m = COUNT.captures(title)?;
    m.get(1)
        .or_else(|| m.get(2))?
        .as_str()
        .parse::<i32>()
        .ok()
        .filter(|n| *n > 0)
}

pub(super) fn card(mut r: Reader<'_>) -> Option<Vec<u8>> {
    static DATE: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"/(20[0-9]{2})/([0-9]{2})/([0-9]{2})/").unwrap());
    let mut out = Vec::new();
    put_int(&mut out, photo_count(r.text()?).unwrap_or(0));
    let date = DATE
        .captures(r.text()?)
        .map(|m| format!("{}-{}-{}", &m[1], &m[2], &m[3]));
    put_text(&mut out, date.as_deref().unwrap_or(""));
    let classes = r.strings()?;
    let links = (0..r.count()?)
        .map(|_| Some((r.text()?, r.text()?)))
        .collect::<Option<Vec<_>>>()?;
    r.finish()?;
    tags(classes, links, &mut out)?;
    Some(out)
}

pub(super) fn tags<'a>(
    classes: impl IntoIterator<Item = &'a str>,
    links: impl IntoIterator<Item = (&'a str, &'a str)>,
    out: &mut Vec<u8>,
) -> Option<i32> {
    let mut seen = HashSet::new();
    let mut add = |namespace: &'static str, slug: &str, label: &str| -> Option<()> {
        let slug = slug.trim().to_lowercase();
        if !slug.is_empty()
            && !label.trim().is_empty()
            && !seen.contains(&(namespace, slug.clone()))
        {
            if out.len() + 12 + namespace.len() + slug.len() + label.len() > MAX_BYTES {
                return None;
            }
            put_text(out, namespace);
            put_text(out, &slug);
            put_text(out, label);
            seen.insert((namespace, slug));
        }
        Some(())
    };
    for class in classes {
        let (namespace, slug) = if let Some(slug) = class.strip_prefix("tag-") {
            let slug = slug.trim();
            if matches!(slug, "cloud" | "link" | "list" | "links" | "item") {
                continue;
            }
            ("tag", slug)
        } else if let Some(slug) = class.strip_prefix("category-") {
            let slug = slug.trim();
            if slug.eq_ignore_ascii_case("uncategorized") {
                continue;
            }
            ("category", slug)
        } else {
            continue;
        };
        add(namespace, slug, &slug.replace('-', " "))?;
    }
    for (href, label) in links {
        let label = label.strip_prefix('#').unwrap_or(label).trim();
        let slug = href
            .split(['?', '#'])
            .next()?
            .trim_end_matches('/')
            .rsplit('/')
            .next()?
            .trim();
        add(
            "tag",
            if slug.is_empty() || slug.eq_ignore_ascii_case("tag") {
                label
            } else {
                slug
            },
            label,
        )?;
    }
    Some(seen.len() as i32)
}

pub(super) fn number(text: &str) -> Option<i32> {
    text.trim().replace(',', "").parse().ok()
}

pub(super) fn page_number(data: &str, href: &str, label: &str) -> Option<i32> {
    static PAGE: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r#"(?:page/|query-3-page=|paged="?)([0-9]+)"#).unwrap());
    data.trim()
        .parse::<i32>()
        .ok()
        .filter(|n| *n > 0)
        .or_else(|| PAGE.captures(href)?[1].parse().ok())
        .or_else(|| number(label))
}

/// Only links belonging to the active listing reach this function.
pub(super) fn listing_pages(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut last = 0;
    while !r.0.is_empty() {
        let data = r.text()?;
        let href = r.text()?;
        let label = r.text()?;
        let page = page_number(data, href, label);
        if let Some(page) = page {
            last = last.max(page);
        }
    }
    Some(last.to_be_bytes().to_vec())
}

pub(super) fn content_pages(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut last = 0;
    let mut keys = HashSet::new();
    for _ in 0..r.count()? {
        let label = r.text()?.trim();
        let nested = r.text()?;
        let anchor = r.text()?.trim();
        let href = r.text()?.trim();
        if let Some(n) = number(label).or_else(|| number(nested)) {
            last = last.max(n);
        }
        if let Some(key) = [anchor, href, label]
            .into_iter()
            .find(|key| !key.is_empty())
        {
            keys.insert(key);
        }
    }
    r.finish()?;
    if last == 0 {
        last = keys.len().max(1) as i32;
    }
    Some(last.to_be_bytes().to_vec())
}

pub(super) fn buondua_sizes(mut r: Reader<'_>) -> Option<Vec<u8>> {
    static COUNT: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?i)\(([0-9]+)\s+photos?").unwrap());
    static PAGES: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?i)\bPage\s+[0-9]+\s*/\s*([0-9]+)").unwrap());
    let title = r.text()?;
    let size = r.int()?;
    let first = r.int()?;
    r.finish()?;
    let mut out = Vec::new();
    if first != size || !(1..10_000).contains(&size) {
        return Some(out);
    }
    let total = COUNT.captures(title)?[1].parse::<i32>().ok()?;
    let pages = PAGES.captures(title)?[1].parse::<i32>().ok()?;
    if total > size && total <= 10_000 && (total - 1) / size + 1 == pages {
        for i in 0..pages {
            put_int(&mut out, (total - i * size).min(size));
        }
    }
    Some(out)
}

pub(super) fn pixibb_players(mut r: Reader<'_>) -> Option<Vec<u8>> {
    static PLAYER: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"^https://myvidplay\.com/e/[a-zA-Z0-9_-]+/?$").unwrap());
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for i in 0..r.count()? {
        let url = r.text()?;
        if seen.insert(url) && PLAYER.is_match(url) {
            put_int(&mut out, i as i32);
            put_int(&mut out, seen.len() as i32);
        }
    }
    r.finish()?;
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::gallery::run;

    fn fields(strings: &[&str]) -> Vec<u8> {
        let mut out = Vec::new();
        for item in strings {
            put_text(&mut out, item);
        }
        out
    }

    #[test]
    fn foam_empty_search_checks_each_counter_and_visible_notices() {
        for (notice, empty) in [
            ("A total of <b>0</b>", true),
            ("0&nbsp;ARTICLES", true),
            ("A total of 10 articles", false),
            ("<script>0 articles</script>", false),
            ("Nothing found", true),
        ] {
            let doc = scraper::Html::parse_document(&format!(
                "<div class=filter-tag><div class=fl_list><span>Query</span><span>{notice}</span></div></div>"
            ));
            assert_eq!(foam_empty_search(&doc), Some(empty), "{notice}");
        }
    }

    #[test]
    fn foam_query_encoding() {
        let mut body = 3i32.to_be_bytes().to_vec();
        put_text(&mut body, "A+B C");
        let data = run(212, &body).unwrap();
        assert_eq!(
            Reader(&data).text(),
            Some("/page/3?post_type=post&s=A%2BB+C")
        );
    }

    #[test]
    fn card_metadata_and_tag_precedence() {
        let mut body = fields(&["测试 (120P)", "/2020/12/09/foo/"]);
        put_int(&mut body, 4);
        body.extend(fields(&[
            "tag-Blue-Sky",
            "category-Blue-Sky",
            "category-uncategorized",
            "tag-list",
        ]));
        put_int(&mut body, 2);
        body.extend(fields(&[
            "/tag/blue-sky/?a",
            "#Blue",
            "/tag/person",
            "Person",
        ]));
        let data = run(213, &body).unwrap();
        let mut r = Reader(&data);
        assert_eq!(r.int(), Some(120));
        for expected in [
            "2020-12-09",
            "tag",
            "blue-sky",
            "Blue Sky",
            "category",
            "blue-sky",
            "Blue Sky",
            "tag",
            "person",
            "Person",
        ] {
            assert_eq!(r.text(), Some(expected));
        }
        assert_eq!(r.finish(), Some(()));
        assert_eq!(photo_count("标题 500张"), Some(500));
        assert_eq!(photo_count("album 24 Photos"), Some(24));
    }

    #[test]
    fn pager_prefers_declared_page_and_deduplicates_fallback_paths() {
        let data = fields(&[
            "2",
            "/page/80",
            "200",
            "",
            "?query-3-page=23",
            "50",
            "",
            "",
            "1,200",
        ]);
        assert_eq!(run(214, &data), Some(1200i32.to_be_bytes().to_vec()));
        let mut body = 3i32.to_be_bytes().to_vec();
        body.extend(fields(&[
            "prev", "", "/a", "", "link", "", "", "/a", "next", "", "/b", "",
        ]));
        assert_eq!(run(215, &body), Some(2i32.to_be_bytes().to_vec()));
    }

    #[test]
    fn uneven_buondua_last_page_and_pixibb_skipped_slot() {
        let mut args = fields(&["Name (46 photos) Page 1/3"]);
        put_int(&mut args, 20);
        put_int(&mut args, 20);
        let data = run(216, &args).unwrap();
        let mut r = Reader(&data);
        assert_eq!([r.int(), r.int(), r.int()], [Some(20), Some(20), Some(6)]);
        let mut slots = 4i32.to_be_bytes().to_vec();
        slots.extend(fields(&[
            "a",
            "a",
            "https://myvidplay.com/e/a",
            "https://myvidplay.com.evil/e/a",
        ]));
        let data = run(217, &slots).unwrap();
        let mut r = Reader(&data);
        assert_eq!((r.int(), r.int(), r.finish()), (Some(2), Some(2), Some(())));
    }
}
