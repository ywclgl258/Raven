use super::*;
use crate::dom::document;
use scraper::{ElementRef, Selector};
use std::collections::HashSet;

pub(super) fn parse(input: &[u8]) -> Option<Vec<u8>> {
    let doc = document(std::str::from_utf8(input).ok()?)?;
    let first = |pattern: &str| doc.select(&Selector::parse(pattern).ok()?).next();
    if first("base[href]").is_some() {
        return None;
    }
    let attr = |pattern: &str, key: &str| {
        first(pattern)
            .and_then(|el| el.attr(key))
            .unwrap_or_default()
            .trim()
    };
    let mut title = attr(r#"meta[property="og:title" i]"#, "content").to_string();
    if title.is_empty() {
        title = inline_text(first("h1")?)?;
    }
    if title.is_empty() {
        return None;
    }
    let mut cover = attr(r#"meta[property="og:image" i]"#, "content");
    if cover.is_empty() {
        cover = attr("[data-cover]", "data-cover");
    }
    let status = if first(
        r#"a[href="/ongoing" i][title="連載中"], a[href="/status/ongoing" i][title="連載中"]"#,
    )
    .is_some()
    {
        "連載中"
    } else if first(
        r#"a[href="/completed" i][title="完結"], a[href="/status/completed" i][title="完結"]"#,
    )
    .is_some()
    {
        "已完結"
    } else {
        ""
    };
    let mut out = Vec::new();
    for value in [
        &title,
        cover,
        status,
        attr("#chapters-config[data-mid]", "data-mid"),
    ] {
        put_text(&mut out, value);
    }
    for (i, s) in [
        r#"a[href^="/author/" i]"#,
        r#"#d-tab-info a[href^="/tag/" i], #d-tab-info a[href^="/genre/" i]"#,
        "[data-alt-title-list] > [title]",
        "#d-info-content p",
    ]
    .iter()
    .enumerate()
    {
        let rows: Vec<_> = doc.select(&Selector::parse(s).ok()?).collect();
        put_int(&mut out, rows.len() as i32);
        for row in rows {
            if i == 2 {
                put_text(&mut out, row.attr("title")?);
            } else {
                put_text(&mut out, &inline_text(row)?);
            }
            if i < 2 {
                put_text(&mut out, row.attr("href")?);
            }
        }
    }
    write_cards(&doc, &mut out, false)?;
    Some(out)
}

pub(super) fn archive(mut input: Reader<'_>) -> Option<Vec<u8>> {
    let key = match input.text()? {
        "genre" => "data-genre-id",
        "tag" => "data-tag-id",
        "author" => "data-author-id",
        _ => return None,
    };
    let doc = document(input.text()?)?;
    input.finish()?;
    let mut out = Vec::new();
    if let Some(container) = doc
        .select(&Selector::parse("#manga-list-container").ok()?)
        .next()
    {
        let id: i32 = container.attr(key)?.parse().ok()?;
        if id <= 0 {
            return None;
        }
        put_int(&mut out, id);
        put_text(
            &mut out,
            container.attr("data-page-title").unwrap_or_default(),
        );
        return Some(out);
    }
    if key != "data-author-id"
        || doc
            .select(&Selector::parse("base[href]").ok()?)
            .next()
            .is_some()
    {
        return None;
    }
    put_int(&mut out, 0);
    let links: Vec<_> = doc
        .select(&Selector::parse(r#"a[href*="page=" i]"#).ok()?)
        .collect();
    put_int(&mut out, links.len() as i32);
    for link in links {
        put_text(&mut out, link.attr("href")?);
    }
    let start = out.len();
    write_cards(&doc, &mut out, true)?;
    // Empty archives need the exact site copy check before being accepted.
    (out.len() > start).then_some(out)
}

fn write_cards(doc: &scraper::Html, out: &mut Vec<u8>, author_only: bool) -> Option<()> {
    let container = Selector::parse(
        "a.manga-card-link, article, li, .comic-card, .manga-item, .work-card, div",
    )
    .ok()?;
    let heading = Selector::parse("h3, h4, .title, .name").ok()?;
    let image = Selector::parse("img").ok()?;
    let mut seen = HashSet::new();
    let selector = if author_only {
        r#"a.manga-card-link[href^="/works/" i]"#
    } else {
        r#"a[href^="/works/" i]"#
    };
    for anchor in doc.select(&Selector::parse(selector).ok()?) {
        let block = std::iter::once(anchor)
            .chain(anchor.ancestors().filter_map(ElementRef::wrap))
            .find(|el| container.matches(el))
            .unwrap_or(anchor);
        if !seen.insert(block.id()) {
            return None;
        }
        let name = match anchor.attr("title").filter(|s| !s.trim().is_empty()) {
            Some(s) => s.to_owned(),
            None => {
                let el = if heading.matches(&block) {
                    block
                } else {
                    block.select(&heading).next().unwrap_or(anchor)
                };
                let name = inline_text(el)?;
                if name.is_empty() {
                    inline_text(anchor)?
                } else {
                    name
                }
            }
        };
        let cover = block
            .select(&image)
            .next()
            .and_then(|img| {
                img.attr("data-src")
                    .filter(|s| !s.trim().is_empty())
                    .or_else(|| img.attr("src"))
            })
            .unwrap_or_default();
        put_text(out, anchor.attr("href")?);
        put_text(out, &name);
        put_text(out, cover);
        if out.len() > crate::MAX_BYTES {
            return None;
        }
    }
    Some(())
}

#[test]
fn archives_select_the_requested_id_and_exclude_sidebar_cards() {
    let parse = |kind: &str, html: &str| {
        let mut req = Vec::new();
        put_text(&mut req, kind);
        put_text(&mut req, html);
        archive(Reader(&req))
    };
    let html = r#"<div id="manga-list-container" data-genre-id="23" data-page-title="Name"></div>"#;
    assert!(parse("tag", html).is_none());
    let bytes = parse("genre", html).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.int(), Some(23));
    assert_eq!(r.text(), Some("Name"));
    let html = r#"<a href="/works/3">Sidebar</a><a href="?page=2">Next</a>
        <a class="manga-card-link" href="/works/1" title="Test"><img src="/cover"></a>"#;
    let bytes = parse("author", html).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.int(), Some(0));
    assert_eq!(r.strings(), Some(vec!["?page=2"]));
    for value in ["/works/1", "Test", "/cover"] {
        assert_eq!(r.text(), Some(value));
    }
    assert_eq!(r.finish(), Some(()));
}

#[test]
fn work_metadata_and_related_covers_keep_original_order() {
    let body = r#"<meta property="og:title" content="Book"><div data-cover="cover"></div>
      <a href="/author/1">A</a><div id="d-tab-info"><a href="/tag/2">#Adventure</a></div>
      <a href="/ongoing" title="連載中">Status</a><div id="chapters-config" data-mid="88"></div>
      <div id="d-info-content"><p>Part one</p></div>
      <article><a href="/works/book"><img data-src="pic"></a><h3>Next</h3></article>"#;
    let bytes = parse(body.as_bytes()).unwrap();
    let mut r = Reader(&bytes);
    for field in ["Book", "cover", "連載中", "88"] {
        assert_eq!(r.text(), Some(field));
    }
    for (name, url) in [("A", "/author/1"), ("#Adventure", "/tag/2")] {
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some(name));
        assert_eq!(r.text(), Some(url));
    }
    assert_eq!(r.int(), Some(0));
    assert_eq!(r.strings(), Some(vec!["Part one"]));
    for field in ["/works/book", "Next", "pic"] {
        assert_eq!(r.text(), Some(field));
    }
    assert!(r.finish().is_some());
}
