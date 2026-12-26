//! CosWives listings and detail pages share the same post cards. All URL
//! references are passed through the Kotlin descriptor's existing ownership checks.
use super::{
    images,
    wordpress::{doc_for, image_groups, inline, selector},
};
use crate::{put_int, put_text, MAX_BYTES};
use scraper::{ElementRef, Html};

fn first_text(root: ElementRef<'_>, css: &str) -> Option<String> {
    match root.select(&selector(css)?).next() {
        Some(node) => inline(node),
        None => Some(String::new()),
    }
}

fn refs(root: ElementRef<'_>, css: &str, out: &mut Vec<u8>) -> Option<()> {
    let query = selector(css)?;
    let links = root.select(&query).collect::<Vec<_>>();
    put_int(out, links.len() as i32);
    for link in links {
        put_text(out, link.attr("href").unwrap_or_default());
        put_text(out, &inline(link)?);
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    Some(())
}

fn cards(doc: &Html, out: &mut Vec<u8>) -> Option<()> {
    let preferred = selector("a.card-title[href]")?;
    let fallback = selector("a[href^=/post/]")?;
    let cover = selector("a.card-thumb-link img")?;
    let img = selector("img")?;
    let person = selector("a.post-card-cosplayer[href^=/cosplayer/]")?;
    for card in doc.select(&selector("article.post-card")?) {
        let Some(link) = card
            .select(&preferred)
            .next()
            .or_else(|| card.select(&fallback).next())
        else {
            continue;
        };
        let thumb = card
            .select(&cover)
            .next()
            .or_else(|| card.select(&img).next());
        put_text(out, link.attr("href")?);
        put_text(out, &inline(link)?);
        put_text(
            out,
            thumb.and_then(|node| node.attr("alt")).unwrap_or_default(),
        );
        image_groups(thumb, out)?;
        if let Some(anchor) = card.select(&person).next() {
            put_text(out, anchor.attr("href")?);
            if let Some(title) = anchor.attr("title").filter(|s| !s.trim().is_empty()) {
                put_text(out, title);
            } else {
                put_text(out, &inline(anchor)?);
            }
        } else {
            put_text(out, "");
            put_text(out, "");
        }
        put_text(out, &first_text(card, "span.card-tag")?);
        refs(card, "a[href^=/character/]", out)?;
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    Some(())
}

fn detail(doc: &Html, source: &str, require_complete: bool, out: &mut Vec<u8>) -> Option<()> {
    let root = doc.root_element();
    put_text(out, &first_text(root, "h1")?);
    for key in ["og:title", "og:image"] {
        let content = doc
            .select(&selector(&format!(r#"meta[property="{key}"]"#))?)
            .next()
            .and_then(|meta| meta.attr("content"))
            .unwrap_or_default();
        put_text(out, content.trim());
    }
    refs(
        root,
        "a.post-hero-tag[href^=/cosplayer/], .post-hero-tag:not([href]), .post-hero-tag[href='']",
        out,
    )?;
    refs(root, r#"a.post-hero-tag[href*="?tag="]"#, out)?;
    refs(root, "span.chip:not(.chip-dark)", out)?;
    refs(root, "a.post-hero-tag[href^=/character/]", out)?;
    let scripts = doc
        .select(&selector("script")?)
        .map(|node| node.text().collect::<String>())
        .collect::<Vec<_>>()
        .join("\n");
    let images = match images::coswives(&scripts).filter(|frame| !frame.is_empty()) {
        Some(images) => {
            // If the host rejects every script URL, it retries op 209 against the
            // original document. Keep that document when its candidates differ.
            if require_complete && images::coswives(source).as_ref() != Some(&images) {
                return None;
            }
            images
        }
        None => images::coswives(source).filter(|frame| !frame.is_empty())?,
    };
    out.extend(images);
    put_text(out, "");
    Some(())
}

pub(super) fn parse(kind: i32, source: &str) -> Option<Vec<u8>> {
    Some(page(kind, source, false).unwrap_or_else(|| vec![0; 4]))
}

pub(super) fn complete_post(mut packet: crate::wire::Reader<'_>) -> Option<Vec<u8>> {
    let source = packet.text()?;
    packet.finish()?;
    page(226, source, true)
}

pub(super) fn last_page(doc: &Html) -> Option<i32> {
    let mut total = 1;
    for button in doc.select(&selector(
        "nav button, .pager button, [class*=pager] button, [class*=pagination] button, \
         div.flex.flex-wrap.justify-center.items-center > div.flex.items-center > button",
    )?) {
        if let Ok(page) = inline(button)?.parse::<i32>() {
            total = total.max(page);
        }
    }
    Some(total)
}

fn page(kind: i32, source: &str, require_complete: bool) -> Option<Vec<u8>> {
    let doc = doc_for(source)?;
    let mut out = Vec::new();
    put_int(&mut out, 1);
    if kind == 225 {
        put_int(&mut out, last_page(&doc)?);
    } else {
        detail(&doc, source, require_complete, &mut out)?;
    }
    let start = out.len();
    cards(&doc, &mut out)?;
    if kind == 225 && out.len() == start {
        let empty = doc
            .select(&selector("h1, h2, p, .no-results, .empty-state")?)
            .any(|node| {
                inline(node).is_some_and(|label| {
                    matches!(
                        label.trim_end_matches('.').to_ascii_lowercase().as_str(),
                        "no results" | "no results found" | "no posts found"
                    )
                })
            });
        if !empty {
            return None;
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wire::Reader;

    #[test]
    fn utility_pager_does_not_count_buttons_outside_the_page_controls() {
        let html = r#"<p>No results</p><button>998</button>
          <div class="flex flex-wrap justify-center items-center">
            <div class="flex gap-1.5 items-center"><button>1</button><button>157</button></div>
          </div>"#;
        let bytes = parse(225, html).unwrap();
        let mut frame = Reader(&bytes);
        assert_eq!(frame.int(), Some(1));
        assert_eq!(frame.int(), Some(157));
    }

    #[test]
    fn only_explicit_empty_searches_produce_an_empty_listing() {
        assert_eq!(
            parse(225, "<h1>No results</h1>"),
            Some([1_i32.to_be_bytes(); 2].concat())
        );
    }

    #[test]
    fn malformed_pages_only_emit_the_failure_flag() {
        for (kind, html) in [
            (225, "<html><body><h1>No cards</h1></body></html>"),
            (226, "<html><body><h1>No images</h1></body></html>"),
            (226, "<script>imagesArray=[]</script>"),
        ] {
            assert_eq!(parse(kind, html), Some(vec![0; 4]));
        }
    }

    #[test]
    fn reload_reads_complete_html_and_joins_flight_chunks_in_order() {
        let html = r#"<html><body><script>self.__next_f.push([1,"{\"imagesArray\":[\"a\","])</script>
            <script>self.__next_f.push([1,"\"b\",\"a\"]}"])</script></body></html>"#;
        let bytes = crate::gallery::run(209, html.as_bytes()).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some("a"));
        assert_eq!(r.text(), Some("b"));
        r.finish().unwrap();
    }

    #[test]
    fn complete_post_retains_document_when_script_and_document_disagree() {
        let project = |source: &str| {
            let mut input = (-1_i32).to_be_bytes().to_vec();
            put_text(&mut input, source);
            crate::gallery::run(226, &input)
        };
        let doc = r#"<div>imagesArray=["doc.jpg"]</div>"#;
        let script = r#"<script>imagesArray=["js.jpg"]</script>"#;
        for source in [doc, script] {
            let result = project(source).unwrap();
            assert_eq!(Some(result), parse(226, source));
        }
        assert_eq!(project(&format!("{doc}{script}")), None);
        assert_eq!(project("<h1>Missing images</h1>"), None);
    }

    #[test]
    fn detail_prefers_script_images_then_uses_document_arrays() {
        let doc = r#"<div>imagesArray=["doc\x2ejpg"]</div>"#;
        for (script, expected) in [
            (r#"imagesArray=[\"js\\x2ejpg\"]"#, "js.jpg"),
            ("imagesArray=[]", "doc.jpg"),
            ("unrelated()", "doc.jpg"),
        ] {
            let data = parse(226, &format!("{doc}<script>{script}</script>")).unwrap();
            let mut r = Reader(&data);
            assert_eq!(r.int(), Some(1));
            for _ in 0..3 {
                assert_eq!(r.text(), Some(""));
            }
            for _ in 0..4 {
                assert_eq!(r.int(), Some(0));
            }
            assert_eq!(r.text(), Some(expected));
            assert_eq!(r.text(), Some(""));
            assert_eq!(r.finish(), Some(()));
        }
    }

    #[test]
    fn listing_scope_and_author_and_characters() {
        let html = r#"<button>99</button><nav><button>7</button></nav>
        <article class=post-card><a href="/post/id" class=card-title>Title</a>
        <img alt="Photo" data-src="/cover">
        <a class=post-card-cosplayer href="/cosplayer/alice" title="Alice">A</a>
        <span class=card-tag>Nature</span><a href="/character/cloud">Cloud</a></article>"#;
        let data = parse(225, html).unwrap();
        let mut r = Reader(&data);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(7));
        for v in ["/post/id", "Title", "Photo"] {
            assert_eq!(r.text(), Some(v));
        }
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.strings(), Some(vec!["/cover"]));
        for v in ["/cosplayer/alice", "Alice", "Nature"] {
            assert_eq!(r.text(), Some(v));
        }
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/character/cloud"));
        assert_eq!(r.text(), Some("Cloud"));
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn read_only_script_image_data_and_scoped_tags() {
        let html = r#"<h1>Set</h1><meta property="og:image" content="cover.jpg">
        <script>let state={"imagesArray":["one","two","one"]}</script>
        <a class=post-hero-tag href="/?tag=foo">Foo</a>
        <span class="chip chip-dark">Ignore</span><span class="chip">Keep</span>"#;
        let data = parse(226, html).unwrap();
        let mut r = Reader(&data);
        assert_eq!(r.int(), Some(1));
        for v in ["Set", "", "cover.jpg"] {
            assert_eq!(r.text(), Some(v));
        }
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/?tag=foo"));
        assert_eq!(r.text(), Some("Foo"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.text(), Some("Keep"));
        assert_eq!(r.int(), Some(0));
        for v in ["one", "two", ""] {
            assert_eq!(r.text(), Some(v));
        }
        assert_eq!(r.finish(), Some(()));
    }
}
