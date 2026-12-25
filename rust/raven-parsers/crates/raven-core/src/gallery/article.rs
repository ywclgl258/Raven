//! First-page WordPress article. Compact metadata, media and related-work records.
//! The legacy frame keeps its original fragment format for existing plugin versions.
use super::{
    listing,
    wordpress::{dimension, epic_fields, hidden, image_groups, inline, selector},
};
use crate::{put_int, put_text, wire::Reader, MAX_BYTES};
use regex::Regex;
use scraper::{ElementRef, Html, Selector};
use std::sync::LazyLock;

fn value(node: ElementRef<'_>) -> String {
    node.text()
        .collect::<String>()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn page_count(doc: &Html, site: &str, pager: &str) -> Option<Vec<u8>> {
    static FOAM: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r"^(?:https://foamgirl\.net)?/[1-9][0-9]*_[1-9][0-9]*\.html$").unwrap()
    });
    if pager.is_empty() {
        return Some(1i32.to_be_bytes().to_vec());
    }
    let css = selector(if site == "foamgirl" {
        ".nav-links.page_imges a.page-numbers[href]"
    } else {
        pager
    })?;
    let rows = doc
        .select(&css)
        .filter(|node| site != "foamgirl" || FOAM.is_match(node.attr("href").unwrap_or("")))
        .collect::<Vec<_>>();
    let mut data = Vec::new();
    put_int(&mut data, rows.len() as i32);
    let anchor_css = selector("a")?;
    for node in rows {
        let anchor = if node.value().name() == "a" {
            Some(node)
        } else {
            node.select(&anchor_css).next()
        };
        put_text(&mut data, &value(node));
        put_text(&mut data, &anchor.map(value).unwrap_or_default());
        put_text(&mut data, anchor.and_then(|a| a.attr("href")).unwrap_or(""));
        put_text(&mut data, node.attr("href").unwrap_or(""));
        if data.len() > MAX_BYTES {
            return None;
        }
    }
    listing::content_pages(Reader(&data))
}

fn related(doc: &Html, site: &str, out: &mut Vec<u8>) -> Option<()> {
    let css = match site {
        "everia" => "#related-posts article, .related-posts article",
        "4kup" => ".related-articles .related-article",
        "4khd" => r#"#basicE a[href*="/content/" i]"#,
        "cosplaytele" => ".crp_related li a[href], .crp_related a.crp_link[href]",
        "galleryepic" => r#"a[href^="/en/cosplay/" i]"#,
        _ => {
            put_int(out, 0);
            return Some(());
        }
    };
    let links = selector("a[href]")?;
    let image = selector("img")?;
    let h3 = selector("h3 a[href]")?;
    let h2 = selector("h2 a[href]")?;
    let title_css = selector(if site == "4khd" { "p" } else { ".crp_title" })?;
    let small = selector("small")?;
    let start = out.len();
    put_int(out, 0);
    let mut count = 0i32;
    for card in doc.select(&selector(css)?) {
        let Some(link) = (match site {
            "everia" => card
                .select(&h3)
                .next()
                .or_else(|| card.select(&h2).next())
                .or_else(|| card.select(&links).next()),
            "4kup" => card.select(&links).next(),
            _ => Some(card),
        }) else {
            continue;
        };
        let img = card.select(&image).next();
        let alt = img.and_then(|i| i.attr("alt")).unwrap_or("");
        let label = link.attr("title").unwrap_or("");
        let mut date = String::new();
        let mut photos = None;
        let mut title = match site {
            "4kup" => card
                .select(&links)
                .map(value)
                .find(|s| !s.is_empty())
                .unwrap_or_default(),
            "4khd" => card
                .select(&title_css)
                .next()
                .map(value)
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| value(link)),
            "cosplaytele" => img
                .and_then(|i| i.attr("title"))
                .filter(|s| !s.trim().is_empty())
                .map(str::to_owned)
                .or_else(|| link.select(&title_css).next().map(value))
                .unwrap_or_default(),
            "galleryepic" => {
                let (mut name, d, p) = epic_fields(card)?;
                if name.is_empty() {
                    name = card
                        .select(&small)
                        .map(value)
                        .find(|s| !s.is_empty() && s != &d)
                        .unwrap_or_default();
                }
                date = d;
                photos = p;
                name
            }
            _ => inline(link)?,
        };
        if title.trim().is_empty() && !matches!(site, "4khd" | "galleryepic") {
            title = label.to_string();
        }
        if title.trim().is_empty() {
            title = alt.to_string();
        }
        if title.trim().is_empty() && site == "cosplaytele" {
            title = value(link);
        }
        if title.trim().is_empty() {
            continue;
        }
        put_text(out, link.attr("href")?);
        put_text(out, &title);
        put_text(out, &date);
        put_int(
            out,
            photos.or_else(|| listing::photo_count(&title)).unwrap_or(0),
        );
        for attr in ["width", "height"] {
            put_int(out, img.map_or(0, |i| dimension(i, attr)));
        }
        image_groups(img, out)?;
        if out.len() > MAX_BYTES {
            return None;
        }
        count += 1;
    }
    out[start..start + 4].copy_from_slice(&count.to_be_bytes());
    Some(())
}

fn metadata(doc: &Html, site: &str, excluded: &[Selector], out: &mut Vec<u8>) -> Option<()> {
    let main = doc
        .select(&selector("article")?)
        .next()
        .or_else(|| doc.select(&selector("main")?).next())
        .unwrap_or_else(|| doc.root_element());
    let selectors = [
        r#"a[rel*="category"], .cat-links a[href], .entry-categories a[href], .post-categories a[href], a[href*="/category/" i]"#,
        r#"a[rel="tag" i], .tags-links a[href], .entry-tags a[href], .post-tags a[href], a[href*="/tag/" i]"#,
        r#"a[rel="author" i], .author a[href], .byline a[href]"#,
    ];
    if !matches!(site, "foamgirl" | "galleryepic" | "cosplaytele") {
        for query in selectors {
            let items = main
                .select(&selector(query)?)
                .filter(|a| !hidden(*a, main, excluded))
                .collect::<Vec<_>>();
            put_int(out, items.len() as i32);
            for a in items {
                put_text(out, a.attr("href").unwrap_or(""));
                put_text(out, &inline(a)?);
                if out.len() > MAX_BYTES {
                    return None;
                }
            }
        }
    }
    Some(())
}

pub(super) fn details(
    doc: &Html,
    site: &str,
    pager: &str,
    excluded: &[Selector],
    operation: i32,
    out: &mut Vec<u8>,
) -> Option<()> {
    if !matches!(
        site,
        "everia" | "4kup" | "4khd" | "cosblay" | "cosplaytele" | "foamgirl" | "galleryepic"
    ) {
        return None;
    }
    out.extend(page_count(doc, site, pager)?);
    let heading = |css: &str| match doc.select(&selector(css)?).next() {
        Some(node) => inline(node),
        None => Some(String::new()),
    };
    let property = |css: &str, name: &str| -> Option<String> {
        Some(
            doc.select(&selector(css)?)
                .next()
                .and_then(|node| node.attr(name))
                .unwrap_or_default()
                .to_string(),
        )
    };
    put_text(out, &heading("title")?);
    let use_heading = matches!(site, "foamgirl" | "cosblay" | "galleryepic");
    let title = if use_heading {
        heading("h1")?
    } else {
        String::new()
    };
    put_text(out, &title);
    put_text(out, &property("meta[property=og:title]", "content")?);
    put_text(out, &property("meta[property=og:image]", "content")?);
    let mut published = property("time.published[datetime], time[datetime]", "datetime")?;
    if published.trim().is_empty() {
        published = property(
            "meta[property=article:published_time], meta[name=pubdate]",
            "content",
        )?;
    }
    put_text(out, &published.trim().chars().take(10).collect::<String>());
    if operation == 261 {
        tele_fields(doc, excluded, out)?;
    } else if operation == 236 {
        super::fields::extract(doc, site, excluded, false, out)?;
    } else {
        legacy_fragments(doc, site, excluded, out)?;
    }
    metadata(doc, site, excluded, out)?;
    related(doc, site, out)?;
    if site == "foamgirl" {
        put_int(out, 0);
        return Some(());
    }
    comments(doc, out)
}

fn tele_fields(doc: &Html, excluded: &[Selector], out: &mut Vec<u8>) -> Option<()> {
    let start = out.len();
    if super::fields::extract(doc, "cosplaytele", excluded, true, out).is_some() {
        return Some(());
    }
    // The shared extractor requires flat quotes. Normalize only the metadata
    // view so the original gallery, comments and related links stay intact.
    let quote = selector("blockquote")?;
    let mut cleaned = doc.clone();
    let mut changed = false;
    for node in doc.select(&selector("blockquote *")?) {
        if excluded.iter().any(|css| css.matches(&node)) {
            cleaned.tree.get_mut(node.id())?.detach();
            changed = true;
        } else if quote.matches(&node) {
            let mut target = cleaned.tree.get_mut(node.id())?;
            if let scraper::Node::Element(element) = target.value() {
                element.name.local = "p".into();
                changed = true;
            }
        }
    }
    if !changed {
        return None;
    }
    out.truncate(start);
    super::fields::extract(&cleaned, "cosplaytele", excluded, true, out)
}

fn legacy_fragments(
    doc: &Html,
    site: &str,
    excluded: &[Selector],
    out: &mut Vec<u8>,
) -> Option<()> {
    let mut extras = String::new();
    let mut append = |node: ElementRef<'_>| {
        extras.push_str(&node.html());
        (extras.len() <= MAX_BYTES).then_some(())
    };
    match site {
        "galleryepic" => {
            if let Some(desc) = doc.select(&selector("meta[name=description]")?).next() {
                append(desc)?;
            }
            for node in doc.select(&selector("dl")?) {
                append(node)?;
            }
        }
        "4khd" => {
            for node in doc.select(&selector("ul.page-links")?) {
                append(node)?;
            }
        }
        "4kup" => {
            if doc
                .select(&selector(
                    "a[href*=/category/ai-enhanced/], article.category-ai-enhanced",
                )?)
                .next()
                .is_some()
            {
                extras.push_str(r#"<article class="category-ai-enhanced"></article>"#);
            }
        }
        "cosplaytele" => {
            if let Some(title) = doc.select(&selector("title")?).next() {
                append(title)?;
            }
            let root = doc
                .select(&selector("article")?)
                .next()
                .unwrap_or_else(|| doc.root_element());
            let quote = selector("blockquote")?;
            let selected = selector(
                r#"blockquote, a[rel*="category"], .cat-links a[href], a[href*="/category/" i], a[rel="tag" i], .tags-links a[href], a[href*="/tag/" i]"#,
            )?;
            for node in root.select(&selected) {
                if hidden(node, root, excluded)
                    || node
                        .ancestors()
                        .filter_map(ElementRef::wrap)
                        .any(|n| quote.matches(&n))
                {
                    continue;
                }
                if node.value().name() == "a"
                    && node.attr("rel").is_none()
                    && !node.attr("href").unwrap_or("").contains("/tag/")
                    && !node.attr("href").unwrap_or("").contains("/category/")
                {
                    return None;
                }
                append(node)?;
            }
            let video = doc
                .select(&selector("article")?)
                .next()
                .or_else(|| doc.select(&selector("div.entry-content")?).next())
                .unwrap_or_else(|| doc.root_element());
            for frame in video.select(&selector("iframe")?) {
                append(frame)?;
            }
        }
        _ => {}
    }
    put_text(out, &extras);
    Some(())
}

pub(super) fn discussion(html: &str) -> Option<Vec<u8>> {
    let doc = crate::dom::document(html)?;
    // A base override cannot affect an empty discussion. Keep rejecting an
    // override without a post, or one that would change avatar resolution.
    if doc.select(&selector("base[href]")?).next().is_some() {
        let post = selector("main, article, #comments, .comments-area, ol.comment-list")?;
        if doc.select(&post).next().is_none()
            || doc
                .select(&selector("li.comment .comment-author img")?)
                .next()
                .is_some()
        {
            return None;
        }
    }
    let mut out = Vec::new();
    comments(&doc, &mut out)?;
    Some(out)
}

fn comments(doc: &Html, out: &mut Vec<u8>) -> Option<()> {
    let query =
        selector("ol.comment-list li.comment, #comments ol li.comment, .comments-area li.comment")?;
    let rows = doc.select(&query).collect::<Vec<_>>();
    if rows.is_empty() {
        put_int(out, 0);
        return Some(());
    }
    let body = selector(".comment-content")?;
    let author = selector(
        ".comment-author .fn, .comment-author b, .comment-author cite, .comment-author a",
    )?;
    let time = selector("time")?;
    let avatar = selector(".comment-author img")?;
    let article = selector("article, .comment-body")?;
    put_int(out, rows.len() as i32);
    for row in rows {
        let content = row
            .child_elements()
            .find(|n| article.matches(n))
            .unwrap_or(row);
        let stamp = content.select(&time).next();
        put_text(out, row.attr("id").unwrap_or(""));
        let text = |node| match node {
            Some(el) => inline(el),
            None => Some(String::new()),
        };
        put_text(out, &text(content.select(&body).next())?);
        put_text(out, &text(content.select(&author).next())?);
        put_text(out, stamp.and_then(|n| n.attr("datetime")).unwrap_or(""));
        put_text(out, &text(stamp)?);
        image_groups(content.select(&avatar).next(), out)?;
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    Some(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn article(site: &str, source: &str) -> Option<Vec<u8>> {
        article_frame(231, site, "main", source)
    }

    fn article_frame(operation: i32, site: &str, container: &str, source: &str) -> Option<Vec<u8>> {
        let mut input = Vec::new();
        put_text(&mut input, site);
        put_text(&mut input, ".page-links .page");
        put_int(&mut input, 1);
        put_text(&mut input, "aside");
        put_int(&mut input, 0);
        put_int(&mut input, 1);
        put_text(&mut input, container);
        put_text(&mut input, "img");
        put_int(&mut input, 1);
        put_text(&mut input, "aside");
        for _ in 0..2 {
            put_text(&mut input, "");
        }
        put_int(&mut input, 0);
        put_text(&mut input, source);
        crate::gallery::run(operation, &input)
    }

    #[test]
    fn tele_empty_article_has_complete_fields_without_a_title_or_embeds() {
        let doc = Html::parse_document("<article></article>");
        let mut out = Vec::new();
        details(&doc, "cosplaytele", "", &[], 261, &mut out).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(1));
        for _ in 0..6 {
            assert_eq!(r.text(), Some(""));
        }
        for _ in 0..4 {
            assert_eq!(r.int(), Some(0));
        }
        r.finish().unwrap();
    }

    #[test]
    fn tele_video_only_keeps_lazy_embeds_and_nested_metadata_without_a_title() {
        let url = "//cossora.stream/embed/33c3b905-5871-4657-9714-6fcfa42148e3";
        let html = format!(
            "<article><time datetime='2026-10-02T12:00'></time>
             <blockquote><aside>Ad</aside><blockquote>Character: Lily</blockquote></blockquote>
             <iframe data-lazy-src='{url}'></iframe><iframe src='{url}'></iframe></article>
             <footer><iframe src='other'></iframe><img src='unrelated.jpg'></footer>"
        );
        let out = article_frame(261, "cosplaytele", "div#gallery-1", &html).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(1));
        for field in ["", "", "", "", "2026-10-02", ""] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.int(), Some(1));
        for field in ["character", "Lily", ""] {
            assert_eq!(r.text(), Some(field));
        }
        assert_eq!(r.strings(), Some(vec![url]));
        // Related, comments, dimensions, current page and heading, then no media nodes.
        for _ in 0..5 {
            assert_eq!(r.int(), Some(0));
        }
        assert_eq!(r.text(), Some(""));
        r.finish().unwrap();
    }

    #[test]
    fn tele_photo_only_returns_no_embed_candidates() {
        let out = article_frame(
            261,
            "cosplaytele",
            "div#gallery-1",
            "<title>Lake</title><div id=gallery-1><img src='/lake.jpg'></div>",
        )
        .unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("Lake"));
        for _ in 0..5 {
            assert_eq!(r.text(), Some(""));
        }
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.strings(), Some(vec![]));
        for _ in 0..5 {
            assert_eq!(r.int(), Some(0));
        }
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.strings(), Some(vec!["/lake.jpg"]));
        r.finish().unwrap();
    }

    #[test]
    fn discussion_without_comments_returns_a_count_even_without_a_comments_container() {
        for html in [
            "<article><h1>Album</h1></article>",
            "<base href='/other/'><article>Album</article>",
            "<div id=comments><ol class=comment-list></ol></div>",
            "<li class=comment>Outside discussion</li>",
        ] {
            assert_eq!(crate::gallery::run(260, html.as_bytes()), Some(vec![0; 4]));
        }
    }

    #[test]
    fn comment_page_keeps_paragraphs_and_nested_replies_separate() {
        let html = r#"<ol class=comment-list><li class=comment id=comment-7>
            <article><div class=comment-author><b>A<br>B</b></div>
            <div class=comment-content><p>Thanks <i>Anna</i>!</p><p>Next<br>line &amp; more</p></div>
            <time>Mon<br>12:30</time></article>
            <ol><li class=comment id=comment-8><div class=comment-content>Hi!</div></li></ol></li></ol>"#;
        let frame = crate::gallery::run(260, html.as_bytes()).unwrap();
        let mut r = Reader(&frame);
        assert_eq!(r.int(), Some(2));
        for fields in [
            [
                "comment-7",
                "Thanks Anna! Next line & more",
                "A B",
                "",
                "Mon 12:30",
            ],
            ["comment-8", "Hi!", "", "", ""],
        ] {
            for field in fields {
                assert_eq!(r.text(), Some(field));
            }
            assert_eq!(r.int(), Some(0));
        }
        r.finish().unwrap();
        assert!(discussion(&"<".repeat(80_001)).is_none());
    }

    #[test]
    fn whole_article_keeps_header_related_comments_and_media_separate() {
        let html = r#"<title>Forest &amp; Sea</title>
            <meta property="og:title" content="Forest"><meta property="og:image" content="preview.jpg">
            <meta property="article:published_time" content="2025-03-08T13:01:00">
            <main><article><img width=800 height=1200 src="/first.jpg">
            <aside><a rel="tag" href="/tag/other">Other</a><img src="/ad.jpg"></aside>
            <a rel="tag" href="/tag/sea">Sea</a><a rel="author" href="/author/art">Art</a>
            <div class="page-links"><a class="page" href="/2/">2</a></div></article></main>
            <div id="related-posts"><article><h3><a href="/other">Waves [32P]</a></h3>
            <img src="/related.jpg"></article></div>
            <ol class="comment-list"><li class="comment" id="comment-3"><article>
            <div class="comment-author"><b>Reader</b></div>
            <div class="comment-content"><p>Nice</p></div></article></li></ol>"#;
        let result = article("everia", html).unwrap();
        let mut frame = Reader(&result);
        assert_eq!(frame.int(), Some(2));
        for label in [
            "Forest & Sea",
            "",
            "Forest",
            "preview.jpg",
            "2025-03-08",
            "",
        ] {
            assert_eq!(frame.text(), Some(label));
        }
        assert_eq!(frame.int(), Some(0));
        for (href, label) in [("/tag/sea", "Sea"), ("/author/art", "Art")] {
            assert_eq!(frame.int(), Some(1));
            assert_eq!(frame.text(), Some(href));
            assert_eq!(frame.text(), Some(label));
        }
        assert_eq!(frame.int(), Some(1));
        for label in ["/other", "Waves [32P]", ""] {
            assert_eq!(frame.text(), Some(label));
        }
        for n in [32, 0, 0, 1] {
            assert_eq!(frame.int(), Some(n));
        }
        assert_eq!(frame.strings(), Some(vec!["/related.jpg"]));
        assert_eq!(frame.int(), Some(1));
        for label in ["comment-3", "Nice", "Reader", "", ""] {
            assert_eq!(frame.text(), Some(label));
        }
        for n in [0, 800, 1200, 0] {
            assert_eq!(frame.int(), Some(n));
        }
        assert_eq!(frame.text(), Some(""));
        assert_eq!(frame.text(), Some(""));
        assert_eq!(frame.int(), Some(0));
        assert_eq!(frame.int(), Some(1));
        assert_eq!(frame.strings(), Some(vec!["/first.jpg"]));
        assert_eq!(frame.finish(), Some(()));
    }

    #[test]
    fn unknown_layout_or_base_override_delegate_but_comment_breaks_are_supported() {
        let html = "<main><img src='/one'></main>";
        assert!(article("other", html).is_none());
        assert!(article("4kup", &format!("<base href='/other/'>{html}")).is_none());
        assert!(discussion("<base href='/other/'>").is_none());
        assert!(discussion(
            "<base href='/other/'><ol class=comment-list><li class=comment>
             <div class=comment-author><img src='avatar.jpg'></div></li></ol>"
        )
        .is_none());
        let post = format!("{html}<ol class='comment-list'><li class='comment'><div class='comment-content'>one<br>two</div></li></ol>");
        let parsed = article("4kup", &post).unwrap();
        assert!(parsed.windows(7).any(|bytes| bytes == b"one two"));
    }
}
