use super::*;
use crate::dom::document;
use reqwest::Url;
use scraper::{ElementRef, Html, Selector};

fn page_base(doc: &Html, canonical: &str) -> Option<Url> {
    let page = Url::parse(canonical).ok();
    let href = doc
        .select(&Selector::parse("base[href]").ok()?)
        .next()
        .and_then(|el| el.attr("href"));
    href.and_then(|href| {
        Url::options()
            .base_url(page.as_ref())
            .parse(href.trim())
            .ok()
    })
    .or(page)
}

fn put_link(out: &mut Vec<u8>, base: Option<&Url>, href: &str) -> Option<()> {
    match base {
        Some(url) => {
            let resolved = url.join(href.trim()).ok();
            put_text(out, resolved.as_ref().map(Url::as_str).unwrap_or_default());
        }
        None => put_text(out, href),
    }
    (out.len() <= crate::MAX_BYTES).then_some(())
}

pub(super) fn parse(input: &[u8]) -> Option<Vec<u8>> {
    // Legacy callers send raw HTML. The bounded URL length prefix starts with zero.
    let (canonical, mid, html) = if input.first() == Some(&0) {
        let mut r = Reader(input);
        let fields = (r.text()?, r.text()?, r.text()?);
        r.finish()?;
        fields
    } else {
        ("", "", std::str::from_utf8(input).ok()?)
    };
    let doc = document(html)?;
    let base = page_base(&doc, canonical);
    let first = |pattern: &str| doc.select(&Selector::parse(pattern).ok()?).next();
    let attr = |pattern: &str, key: &str| {
        first(pattern)
            .and_then(|el| el.attr(key))
            .unwrap_or_default()
            .trim()
    };
    let mut title = attr(r#"meta[property="og:title" i]"#, "content").to_string();
    if title.is_empty() {
        title = first("h1").and_then(inline_text).unwrap_or_default();
    }
    if title.is_empty() {
        let full = first("title").and_then(inline_text).unwrap_or_default();
        let normalized = full.split_whitespace().collect::<Vec<_>>().join(" ");
        title = normalized.split(" - ").next()?.to_owned();
    }
    if title.is_empty() && !mid.is_empty() {
        title = format!("作品 {mid}");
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
                put_link(&mut out, base.as_ref(), row.attr("href")?)?;
            }
        }
    }
    write_cards(&doc, &mut out, false)?;
    Some(out)
}

pub(super) fn archive(mut input: Reader<'_>) -> Option<Vec<u8>> {
    let kind = input.text()?;
    let html = input.text()?;
    let (url, page) = if input.0.is_empty() {
        ("", 1)
    } else {
        (input.text()?, input.int()?)
    };
    input.finish()?;
    Some(archive_page(kind, html, url, page).unwrap_or_default())
}

fn archive_page(kind: &str, html: &str, url: &str, page: i32) -> Option<Vec<u8>> {
    let key = match kind {
        "genre" => "data-genre-id",
        "tag" => "data-tag-id",
        "author" => "data-author-id",
        _ => return None,
    };
    let doc = document(html)?;
    let mut out = Vec::new();
    if let Some(container) = doc
        .select(&Selector::parse("#manga-list-container").ok()?)
        .next()
    {
        let id = container
            .attr(key)
            .and_then(|v| v.parse::<i32>().ok())
            .filter(|id| *id > 0);
        let Some(id) = id else {
            // Distinguish a malformed API container from a missing author listing.
            if key == "data-author-id" {
                put_int(&mut out, -1);
                return Some(out);
            }
            return None;
        };
        put_int(&mut out, id);
        put_text(
            &mut out,
            container.attr("data-page-title").unwrap_or_default(),
        );
        return Some(out);
    }
    if key != "data-author-id" {
        return None;
    }
    let base = page_base(&doc, url);
    put_int(&mut out, 0);
    let links: Vec<_> = doc
        .select(&Selector::parse(r#"a[href*="page=" i]"#).ok()?)
        .collect();
    put_int(&mut out, links.len() as i32);
    for link in links {
        put_link(&mut out, base.as_ref(), link.attr("href")?)?;
    }
    let start = out.len();
    write_cards(&doc, &mut out, true)?;
    if out.len() == start {
        if page != 1 {
            return None;
        }
        let text = inline_text(doc.root_element())?.to_ascii_lowercase();
        if !["暫無", "暂无", "沒有", "没有", "no results"]
            .iter()
            .any(|marker| text.contains(marker))
        {
            return None;
        }
        // No works means there are no author pagination links.
        out.clear();
        put_int(&mut out, 0);
        put_int(&mut out, 0);
    }
    Some(out)
}

fn write_cards(doc: &Html, out: &mut Vec<u8>, author_only: bool) -> Option<()> {
    let container = Selector::parse(
        "a.manga-card-link, article, li, .comic-card, .manga-item, .work-card, div",
    )
    .ok()?;
    let heading = Selector::parse("h3, h4, .title, .name").ok()?;
    let image = Selector::parse("img").ok()?;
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
        if name.trim().is_empty() {
            continue;
        }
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
    assert_eq!(parse("tag", html), Some(Vec::new()));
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

#[test]
fn work_title_fallbacks_and_base_links_use_request_context() {
    for (heading, title) in [
        ("<title>Book - Site</title>", "Book"),
        ("<title>Other - Site</title><h1>Heading</h1>", "Heading"),
        ("", "作品 work"),
    ] {
        let mut req = Vec::new();
        put_text(&mut req, "https://m.hipmh.com/works/work");
        put_text(&mut req, "work");
        put_text(
            &mut req,
            &format!(r#"{heading}<base href="//www.hipmh.com/root/"><a href="/author/a">A</a>"#),
        );
        let bytes = parse(&req).unwrap();
        let mut r = Reader(&bytes);
        for field in [title, "", "", ""] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("A"));
        assert_eq!(r.text(), Some("https://www.hipmh.com/author/a"));
    }
}

#[test]
fn empty_author_requires_visible_copy_on_page_one() {
    let author = |html: &str, page| {
        let mut req = Vec::new();
        put_text(&mut req, "author");
        put_text(&mut req, html);
        put_text(&mut req, "https://m.hipmh.com/author/a");
        put_int(&mut req, page);
        archive(Reader(&req))
    };
    for marker in ["暫無", "暂无", "沒有", "没有", "No   RESULTS"] {
        let html = format!("<div>{marker}</div><a href='?page=2'>Next</a>");
        assert_eq!(author(&html, 1), Some(vec![0; 8]));
        assert_eq!(author(&html, 2), Some(Vec::new()));
    }
    assert_eq!(
        author(
            "<script>暂无</script><style>沒有</style><!-- no results -->",
            1
        ),
        Some(Vec::new())
    );
    assert_eq!(author("<main>unknown</main>", 1), Some(Vec::new()));
    let bytes = author("<base href='/author/b'><a href='?page=2'>Next</a><a class=manga-card-link href='/works/x'>X</a>", 1).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.int(), Some(0));
    assert_eq!(
        r.strings(),
        Some(vec!["https://m.hipmh.com/author/b?page=2"])
    );
}
