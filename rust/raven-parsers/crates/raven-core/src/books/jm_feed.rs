//! Public list/search HTML returned by the site's cookie-free transport.
use super::*;
use crate::dom::{css, document};
use scraper::{ElementRef, Html, Selector};
use std::collections::HashSet;

fn first<'a>(node: ElementRef<'a>, selector: &Selector) -> Option<ElementRef<'a>> {
    if selector.matches(&node) {
        Some(node)
    } else {
        node.select(selector).next()
    }
}

fn field(node: ElementRef<'_>, selector: &Selector) -> Option<String> {
    first(node, selector).map_or_else(|| Some(String::new()), inline_text)
}

fn cards(doc: &Html, out: &mut Vec<u8>, related: bool) -> Option<()> {
    let container = if related {
        css!("#related-block .list-col, .related-albums .list-col, .owl-carousel .list-col, #related_list .list-col")
    } else {
        css!(".list-col")
    };
    let overlay = css!(".thumb-overlay-albums, .thumb-overlay");
    let anchor = css!("a[href]");
    let heading = css!(".video-title");
    let tags = css!(".tags a, .label-tags a");
    let author =
        css!(r#".title-truncate a[href*="/search/photos" i], .author a, a[data-type="author" i]"#);
    let likes = css!(r#".label-loveicon span, .love-count, span[id^="albim_likes_" i]"#);
    let image = css!("img");
    for card in doc.select(container) {
        if card
            .ancestors()
            .filter_map(ElementRef::wrap)
            .any(|parent| container.matches(&parent))
        {
            // Avoid repeating the same subtree for nested card wrappers.
            continue;
        }
        let Some(layer) = first(card, overlay) else {
            continue;
        };
        let Some(link) = first(layer, anchor) else {
            continue;
        };
        let title = field(card, heading)?;
        if title.is_empty() {
            continue;
        }
        let img = first(layer, image);
        let attr = |key| img.and_then(|el| el.attr(key)).unwrap_or_default();
        for value in [
            link.attr("href")?,
            &title,
            attr("data-original"),
            attr("data-src"),
            attr("src"),
            &field(card, author)?,
            &field(card, likes)?,
        ] {
            put_text(out, value);
        }
        let mut labels = Vec::new();
        let mut seen = HashSet::new();
        for node in card.select(tags) {
            let text = catalog::clean(&inline_text(node)?);
            let label = text.strip_prefix('#').unwrap_or(&text).trim();
            if !label.is_empty() && seen.insert(label.to_lowercase()) {
                labels.push(label.to_owned());
            }
        }
        put_int(out, labels.len() as i32);
        for label in labels {
            put_text(out, &label);
        }
    }
    Some(())
}

// Match Jsoup's getElementsContainingOwnText outside .list-col. An album
// title or a script containing a search notice is not an empty result.
fn empty_notice(doc: &Html, markers: &[&str]) -> Option<bool> {
    let markers: Vec<_> = markers.iter().map(|s| s.to_lowercase()).collect();
    if markers.is_empty() {
        return Some(false);
    }
    let card = css!(".list-col");
    let mut own = String::new();
    for raw_node in doc.tree.nodes() {
        let Some(node) = ElementRef::wrap(raw_node) else {
            continue;
        };
        if matches!(node.value().name(), "script" | "style") {
            continue;
        }
        if !node.children().any(|child| {
            child.value().as_text().is_some_and(|t| {
                t.chars()
                    .any(|ch| !matches!(ch, '\u{200b}' | '\u{ad}') && !ch.is_whitespace())
            })
        }) {
            continue;
        }
        own.clear();
        for child in node.children() {
            if let Some(text) = child.value().as_text() {
                for ch in text.chars() {
                    if !matches!(ch, '\u{200b}' | '\u{ad}') {
                        own.extend(ch.to_lowercase());
                    }
                }
            } else if child.value().as_element().is_some_and(|e| e.name() == "br") {
                own.push(' ');
            }
        }
        if own.is_empty() {
            continue;
        }
        if markers.iter().any(|m| own.contains(m))
            && !card.matches(&node)
            && !node
                .ancestors()
                .filter_map(ElementRef::wrap)
                .any(|p| card.matches(&p))
        {
            return Some(true);
        }
    }
    Some(false)
}

pub(super) fn listing(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let markers = r.strings()?;
    let html = r.text()?;
    r.finish()?;
    Some(listing_page(html, &markers).unwrap_or_default())
}

// Empty search results still include a pagination count. A rejected page has no header.
fn listing_page(html: &str, markers: &[&str]) -> Option<Vec<u8>> {
    let doc = document(html)?;
    let search = !markers.is_empty();
    if search && empty_notice(&doc, markers)? {
        // Recommendations below a search notice are not search results.
        return Some(vec![0; 4]);
    }
    let pages: Vec<_> = doc
        .select(css!(".pagination a[href], .pagination option[value]"))
        .collect();
    let mut out = Vec::new();
    put_int(&mut out, pages.len() as i32);
    for node in pages {
        let key = if node.value().name() == "option" {
            "value"
        } else {
            "href"
        };
        put_text(&mut out, node.attr(key)?);
    }
    let header = out.len();
    cards(&doc, &mut out, false)?;
    (search || out.len() > header).then_some(out)
}

// Album identity and each episode link have already been checked by the
// host. Do not accept raw account fields, links, or reader state here.
pub(super) fn album(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    let mut ids = HashSet::new();
    let mut episodes = Vec::new();
    for _ in 0..r.count()? {
        let id = r.text()?;
        let name = r.text()?;
        if id.is_empty() || !id.bytes().all(|c| c.is_ascii_digit()) {
            return None;
        }
        if ids.insert(id) {
            episodes.push((id, name));
        }
    }
    put_int(&mut out, episodes.len() as i32);
    for (id, name) in episodes {
        put_text(&mut out, id);
        if name.trim().is_empty() {
            put_text(&mut out, &format!("章节 {id}"));
        } else {
            put_text(&mut out, name);
        }
    }
    for is_author in [false, true, false] {
        write_labels(&mut out, r.strings()?, is_author);
    }
    r.finish()?;
    Some(out)
}

fn write_labels<S: AsRef<str>>(out: &mut Vec<u8>, labels: Vec<S>, is_author: bool) {
    let start = out.len();
    put_int(out, 0);
    let mut seen = HashSet::new();
    for raw in labels {
        let raw = raw.as_ref();
        let name = if is_author {
            raw.trim()
        } else {
            raw.strip_prefix('#').unwrap_or(raw).trim()
        };
        let key = if is_author {
            name.to_string()
        } else {
            name.to_lowercase()
        };
        if !name.is_empty() && seen.insert(key) {
            put_text(out, name);
        }
    }
    out[start..start + 4].copy_from_slice(&(seen.len() as i32).to_be_bytes());
}

// Only cookie-free, access-checked public pages use this entry. Never resolve
// episode links here: host aliases and allowed image origins remain in the app.
pub(super) fn album_page(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let id = r.text()?;
    if id.is_empty() || !id.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    let html = r.text()?;
    r.finish()?;
    // Keep the DOM expansion guard. A rejected document has no usable title
    // and must take the same mirror retry path as an unrecognisable album.
    let doc = document(html).unwrap_or_else(|| Html::parse_document(""));
    let root = doc.root_element();
    let value = |selector: &Selector| field(root, selector);
    let title = catalog::clean(&value(css!("#book-name"))?);
    let description = doc
        .select(css!(r#"meta[name="description" i]"#))
        .next()
        .and_then(|m| m.attr("content"))
        .unwrap_or_default();
    let exact_likes_id = format!("albim_likes_{id}");
    let likes = doc
        .select(css!(r#"[id^="albim_likes_" i]"#))
        .find(|el| {
            el.attr("id") == Some(exact_likes_id.as_str())
                || el.value().name().eq_ignore_ascii_case("span")
        })
        .map_or_else(|| Some(String::new()), inline_text)?;
    let views = value(css!(r#"span[itemprop="interactionCount" i]"#))?;
    let mut date = value(css!(r#"span[itemprop="dateModified" i]"#))?;
    if date.trim().is_empty() {
        date = value(css!(r#"span[itemprop="datePublished" i]"#))?;
    }
    let mut out = Vec::new();
    for s in [
        &title,
        &catalog::clean(description),
        &likes,
        &views,
        &catalog::clean(&date),
    ] {
        put_text(&mut out, s);
    }
    let covers: Vec<_> = doc.select(css!(r#"img[itemprop="image" i]"#)).collect();
    put_int(&mut out, covers.len() as i32);
    for cover in covers {
        for attr in ["data-original", "data-src", "src"] {
            put_text(&mut out, cover.attr(attr).unwrap_or_default());
        }
    }
    let has_menu = doc
        .select(css!(".read-block .reading[data-aid]"))
        .any(|el| el.attr("data-aid") == Some(id));
    for (index, selector) in [
        css!("#episode-block .episode a[href]"),
        css!("a.reading[href]"),
        css!(".thumb-overlay > a[href]"),
    ]
    .into_iter()
    .enumerate()
    {
        if index == 2 && !has_menu {
            put_int(&mut out, 0);
            continue;
        }
        let links: Vec<_> = doc.select(selector).collect();
        put_int(&mut out, links.len() as i32);
        for a in links {
            put_text(&mut out, a.attr("href")?);
            if index == 0 {
                put_text(&mut out, &catalog::clean(&inline_text(a)?));
            }
        }
    }
    for (author, selector) in [
        (
            false,
            css!(
                r#"span[data-type="tags" i] a, #intro-block .tag-block a, .tag-block a[href*="/search/photos" i], .tags a"#
            ),
        ),
        (
            true,
            css!(r#"span[data-type="author" i] a, #intro-block .author-block a"#),
        ),
        (
            false,
            css!(r#"span[data-type="actor" i] a, span[data-type="works" i] a"#),
        ),
    ] {
        let labels = doc
            .select(selector)
            .map(|a| Some(catalog::clean(&inline_text(a)?)))
            .collect::<Option<Vec<_>>>()?;
        write_labels(&mut out, labels, author);
    }
    write_comments(&doc, &mut out)?;
    cards(&doc, &mut out, true)?;
    Some(out)
}

fn write_comments(doc: &Html, out: &mut Vec<u8>) -> Option<()> {
    let rows = css!(
        "#comment-block .timeline-item, .panel-body .comment-item, .comment-list .comment-item"
    );
    let content = css!(".timeline-content, .comment-content, .comment-text, p");
    let author = css!(".timeline-username, .comment-author, .username, a");
    let date = css!(".timeline-date, .comment-time, time, .date");
    let start = out.len();
    put_int(out, 0);
    let mut count = 0i32;
    for (index, row) in doc.select(rows).enumerate() {
        let body = catalog::clean(&field(row, content)?);
        if body.is_empty() {
            continue;
        }
        let name = catalog::clean(&field(row, author)?);
        let fallback = format!("jm-c-{}", index + 1);
        let id = ["data-cid", "id"]
            .into_iter()
            .filter_map(|k| row.attr(k))
            .find(|s| !s.trim().is_empty())
            .unwrap_or(&fallback);
        put_text(out, id);
        put_text(out, if name.is_empty() { "匿名" } else { &name });
        put_text(out, &body);
        put_text(out, &catalog::clean(&field(row, date)?));
        count += 1;
    }
    out[start..start + 4].copy_from_slice(&count.to_be_bytes());
    Some(())
}

#[test]
fn album_keeps_episode_order_and_facet_specific_case_rules() {
    let mut input = Vec::new();
    put_int(&mut input, 3);
    for field in ["11", "", "10", "Second", "11", "Other"] {
        put_text(&mut input, field);
    }
    for pair in [["#One", "one"], ["A", "a"], ["#X", "x"]] {
        put_int(&mut input, 2);
        for value in pair {
            put_text(&mut input, value);
        }
    }
    let bytes = album(Reader(&input)).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.int(), Some(2));
    for value in ["11", "章节 11", "10", "Second"] {
        assert_eq!(r.text(), Some(value));
    }
    assert_eq!(r.strings(), Some(vec!["One"]));
    assert_eq!(r.strings(), Some(vec!["A", "a"]));
    assert_eq!(r.strings(), Some(vec!["X"]));
    assert!(r.finish().is_some());
}

#[test]
fn search_distinguishes_empty_pages_from_titles_scripts_and_catalogue_failures() {
    let read = |html: &str, search: bool| {
        let mut input = Vec::new();
        put_int(&mut input, search.into());
        if search {
            put_text(&mut input, "查无A漫");
        }
        put_text(&mut input, html);
        listing(Reader(&input))
    };
    for html in ["<div class=searchtext>查无a漫</div>", "<main></main>"] {
        assert_eq!(read(html, true), Some(vec![0; 4]));
        assert_eq!(read(html, false), Some(Vec::new()));
    }
    let card = "<script>查无A漫</script><div class=list-col><a class=thumb-overlay href='/album/9'></a><div class=video-title>查无A漫</div></div>";
    let bytes = read(card, true).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(
        (r.int(), r.text(), r.text()),
        (Some(0), Some("/album/9"), Some("查无A漫"))
    );
}

#[test]
fn large_catalogue_card_is_suppressed_only_for_a_search_notice() {
    let html = format!(
        "<!--{}--><p>暂无</p><div class=list-col><a class=thumb-overlay href='/album/3'></a><b class=video-title>Book</b></div>",
        " ".repeat(3 << 20)
    );
    let mut catalogue = Vec::new();
    put_int(&mut catalogue, 0);
    put_text(&mut catalogue, &html);
    let bytes = listing(Reader(&catalogue)).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.int(), Some(0));
    assert_eq!(r.text(), Some("/album/3"));
    assert_eq!(r.text(), Some("Book"));

    let mut search = Vec::new();
    put_int(&mut search, 1);
    put_text(&mut search, "暂无");
    put_text(&mut search, &html);
    assert_eq!(listing(Reader(&search)), Some(vec![0; 4]));
}

#[test]
fn list_contains_raw_links_deduplicated_tags_and_ordered_media_candidates() {
    fn parse(html: &str) -> Option<Vec<u8>> {
        let mut req = Vec::new();
        put_int(&mut req, 1);
        put_text(&mut req, "没有找到");
        put_text(&mut req, html);
        listing(Reader(&req))
    }
    let body = r#"<div class="list-col"><a class="thumb-overlay" href="/album/3">
      <img data-original="//cover" src="placeholder"></a><div class="video-title">Series</div>
      <span class="tags"><a>#tag</a><a>TAG</a></span><a data-type="author">By</a>
      <span class="love-count">2.4K</span></div><div class="pagination"><option value="/next">2</option></div>"#;
    let bytes = parse(body).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.strings(), Some(vec!["/next"]));
    for field in [
        "/album/3",
        "Series",
        "//cover",
        "",
        "placeholder",
        "By",
        "2.4K",
    ] {
        assert_eq!(r.text(), Some(field));
    }
    assert_eq!(r.strings(), Some(vec!["tag"]));
    assert!(r.finish().is_some());
    assert_eq!(parse(&format!("<p>没有找到</p>{body}")), Some(vec![0; 4]));
}

#[test]
fn album_keeps_related_cards_with_invisible_tag_characters() {
    let html = "<h1 id=book-name>Album</h1><a class=reading href='/photo/9'></a>
        <div id=related-block><div class=list-col><a class=thumb-overlay href='/album/2'></a>
        <span class=video-title>Related</span><div class=tags><a>#One\u{feff}</a><a>ONE</a></div></div></div>";
    let mut input = Vec::new();
    put_text(&mut input, "9");
    put_text(&mut input, html);
    let bytes = album_page(Reader(&input)).unwrap();
    let mut suffix = Vec::new();
    put_int(&mut suffix, 1);
    put_text(&mut suffix, "One");
    assert!(bytes.ends_with(&suffix));
}

#[test]
fn album_document_reads_all_sections_and_keeps_original_comment_positions() {
    let read = |html: &str| {
        let mut input = Vec::new();
        put_text(&mut input, "9");
        put_text(&mut input, html);
        album_page(Reader(&input))
    };
    let html = r#"<meta name="description" content="One &amp; Two"><h1 id="book-name">A<b>B</b></h1>
        <span id="albim_likes_9">1.2K</span><span itemprop="interactionCount">42</span>
        <span itemprop="datePublished">2025</span><img itemprop="image" data-src="cover">
        <div id="episode-block"><div class="episode"><a href="/photo/20">Title</a></div></div>
        <a class="reading" href="/photo/21">Read</a>
        <div class="read-block"><div class="reading" data-aid="9"></div></div>
        <div class="thumb-overlay"><a href="/photo/9">Cover</a></div>
        <span data-type="tags"><a>#One</a><a>ONE</a></span><span data-type="author"><a>author</a></span>
        <span data-type="actor"><a>name</a></span>
        <div class="panel-body"><div class="comment-item"></div><div class="comment-item"><p>body</p><time>date</time></div></div>
        <aside class="related-albums"><div class="list-col"><a class="thumb-overlay" href="/album/3"></a>
        <b class="video-title">related</b></div></aside>"#;
    let bytes = read(html).unwrap();
    let mut r = Reader(&bytes);
    for field in ["AB", "One & Two", "1.2K", "42", "2025"] {
        assert_eq!(r.text(), Some(field));
    }
    assert_eq!(r.int(), Some(1));
    for field in ["", "cover", ""] {
        assert_eq!(r.text(), Some(field));
    }
    assert_eq!(r.int(), Some(1));
    assert_eq!(r.text(), Some("/photo/20"));
    assert_eq!(r.text(), Some("Title"));
    for field in ["/photo/21", "/photo/9", "One", "author", "name"] {
        assert_eq!(r.strings(), Some(vec![field]));
    }
    assert_eq!(r.int(), Some(1));
    for field in [
        "jm-c-2", "匿名", "body", "date", "/album/3", "related", "", "", "", "", "",
    ] {
        assert_eq!(r.text(), Some(field));
    }
    assert_eq!(r.int(), Some(0));
    assert!(r.finish().is_some());
}

#[test]
fn album_preserves_missing_titles_and_untrusted_reading_links() {
    for (html, title, links) in [
        ("<h1>verify</h1>", "", vec![]),
        ("<h1 id=book-name>  </h1>", "", vec![]),
        ("<h1 id=book-name>Book</h1>", "Book", vec![]),
        (
            "<h1 id=book-name>Book</h1><a class=reading href='https://other.invalid/photo/9'></a>",
            "Book",
            vec!["https://other.invalid/photo/9"],
        ),
    ] {
        let mut input = Vec::new();
        put_text(&mut input, "9");
        put_text(&mut input, html);
        let bytes = album_page(Reader(&input)).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some(title));
        for _ in 0..4 {
            assert_eq!(r.text(), Some(""));
        }
        assert_eq!(r.int(), Some(0)); // covers
        assert_eq!(r.int(), Some(0)); // episodes
        assert_eq!(r.strings(), Some(links));
        for _ in 0..5 {
            assert_eq!(r.int(), Some(0)); // menu, tags, authors, characters, comments
        }
        r.finish().unwrap();
    }
}
