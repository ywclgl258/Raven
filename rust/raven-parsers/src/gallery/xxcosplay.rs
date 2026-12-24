//! XXCosplay feed and directory frames. URL resolution and site-domain checks
//! are shared with the compatibility parser at the Android boundary.
use super::wordpress::{image_groups, inline};
use crate::{dom::document, put_int, put_text, MAX_BYTES};
use scraper::{ElementRef, Html, Selector};

fn count(label: Option<&str>) -> Option<i32> {
    let label = label?.split(' ').next()?.replace(',', "");
    label.parse::<i32>().ok()
}

fn cover<'a>(card: ElementRef<'a>, img: &Selector) -> Option<(&'a str, i32, i32)> {
    let Some(image) = card.select(img).next() else {
        return Some(("", 0, 0));
    };
    if [
        "data-orig-file",
        "data-large-file",
        "data-full-url",
        "data-original",
        "data-lazy-src",
        "data-src",
        "data-url",
        "data-lazy-srcset",
        "data-srcset",
        "srcset",
    ]
    .iter()
    .any(|key| image.attr(key).is_some_and(|s| !s.trim().is_empty()))
    {
        // Image selection for alternate and lazy sources is shared with the DOM path.
        return None;
    }
    let size = |key| {
        image
            .attr(key)
            .and_then(|n| n.trim().parse::<i32>().ok())
            .unwrap_or(0)
    };
    Some((
        image.attr("src").unwrap_or(""),
        size("width"),
        size("height"),
    ))
}

fn detail(doc: &Html, out: &mut Vec<u8>) -> Option<()> {
    let header = doc
        .select(&Selector::parse("main article > header").ok()?)
        .next()?;
    let title = inline(header.select(&Selector::parse("h1").ok()?).next()?)?;
    if title.is_empty() {
        return None;
    }
    put_text(out, &title);
    let caption = doc
        .select(&Selector::parse("main article > footer [data-controller=truncate]").ok()?)
        .next();
    if let Some(node) = caption {
        put_text(out, &inline(node)?);
    } else {
        put_text(out, "");
    }
    let og = doc
        .select(&Selector::parse(r#"meta[property="og:image"]"#).ok()?)
        .next()
        .and_then(|el| el.attr("content"));
    put_text(out, og.unwrap_or(""));
    let reference_css = Selector::parse("a[href]").ok()?;
    let refs = header.select(&reference_css).collect::<Vec<_>>();
    put_int(out, refs.len() as i32);
    for item in refs {
        put_text(out, item.attr("href")?);
        put_text(out, &inline(item)?);
    }
    let photo_css =
        Selector::parse("main article > [data-controller=lightbox] a[data-src]").ok()?;
    let photos = doc.select(&photo_css).collect::<Vec<_>>();
    let img = Selector::parse("img").ok()?;
    put_int(out, photos.len() as i32);
    for link in photos {
        put_text(out, link.attr("data-src")?);
        put_text(out, link.attr("href").unwrap_or(""));
        let thumb = link.select(&img).next();
        for key in ["width", "height"] {
            let n = thumb
                .and_then(|el| el.attr(key))
                .and_then(|n| n.parse::<i32>().ok())
                .unwrap_or(0);
            put_int(out, n);
        }
        image_groups(thumb, out)?;
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    let player_css =
        Selector::parse("main article [data-controller=video-player], main article video").ok()?;
    let poster_css = Selector::parse("img[src]").ok()?;
    let source_css = Selector::parse("source[src]").ok()?;
    let players = doc.select(&player_css).collect::<Vec<_>>();
    put_int(out, players.len() as i32);
    for node in players {
        let (src, poster, container) = if node.attr("data-controller") == Some("video-player") {
            (node.attr("data-video-player-src-value"), None, Some(node))
        } else {
            let src = node
                .select(&source_css)
                .next()
                .and_then(|source| source.attr("src"))
                .filter(|s| !s.trim().is_empty())
                .or_else(|| node.attr("src"));
            (
                src,
                node.attr("poster"),
                node.parent().and_then(ElementRef::wrap),
            )
        };
        let secondary = container
            .and_then(|el| el.select(&poster_css).next())
            .and_then(|img| img.attr("src"));
        for value in [src, poster, secondary] {
            put_text(out, value.unwrap_or(""));
        }
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    Some(())
}

pub(super) fn parse(kind: i32, source: &str) -> Option<Vec<u8>> {
    let doc = document(source)?;
    let mut out = Vec::new();
    let directory = matches!(kind, 220 | 221);
    if let Some(base) = doc.select(&Selector::parse("base[href]").ok()?).next() {
        if !directory {
            return None;
        }
        // Empty href prefixes the optional document base. Real rows require a link.
        put_text(&mut out, "");
        put_text(&mut out, base.attr("href")?);
    }
    let (row, title) = match kind {
        219 => ("main a.break-inside-avoid[href]", "h3"),
        220 => ("main article a.break-inside-avoid[href]", "p"),
        221 => ("main article .grid a[href]", "p"),
        224 => {
            detail(&doc, &mut out)?;
            ("main article > section a.break-inside-avoid[href]", "h3")
        }
        _ => return None,
    };
    if kind == 219 {
        let h1 = doc.select(&Selector::parse("main h1").ok()?).next();
        put_int(&mut out, i32::from(h1.is_some()));
        if let Some(h1) = h1 {
            put_text(&mut out, &inline(h1)?);
        }
        let nav = Selector::parse("main nav.pagy.series-nav a[href]").ok()?;
        let links: Vec<_> = doc.select(&nav).filter_map(|a| a.attr("href")).collect();
        put_int(&mut out, links.len() as i32);
        for href in links {
            put_text(&mut out, href);
        }
    }
    let row = Selector::parse(row).ok()?;
    let title = Selector::parse(title).ok()?;
    let img = Selector::parse("img").ok()?;
    let images = Selector::parse("span[aria-label$=images], span[aria-label$=image]").ok()?;
    let video = Selector::parse("span[aria-label$=videos], span[aria-label$=video]").ok()?;
    let albums = Selector::parse("span, p + p").ok()?;
    let mut found = kind == 224;
    for card in doc.select(&row) {
        let Some(heading) = card.select(&title).next() else {
            continue;
        };
        let label = inline(heading)?;
        if label.is_empty() {
            continue;
        }
        let href = card.attr("href")?;
        if directory && href.trim().is_empty() {
            continue;
        }
        found = true;
        put_text(&mut out, href);
        put_text(&mut out, &label);
        if !directory {
            let (url, w, h) = cover(card, &img)?;
            put_text(&mut out, url);
            let photo_label = card
                .select(&images)
                .next()
                .and_then(|node| node.attr("aria-label"));
            let photos = count(photo_label);
            let videos = count(
                card.select(&video)
                    .next()
                    .and_then(|node| node.attr("aria-label")),
            );
            if photos.is_some_and(|n| n < 0) || videos.is_some_and(|n| n < 0) {
                return None;
            }
            let video_only =
                videos.unwrap_or(0) > 0 && (photo_label.is_none() || photos == Some(0));
            for n in [
                w,
                h,
                photos.unwrap_or(-1),
                videos.unwrap_or(-1),
                i32::from(video_only),
            ] {
                put_int(&mut out, n);
            }
        } else {
            image_groups(card.select(&img).next(), &mut out)?;
            let items = match card.select(&albums).next() {
                Some(node) => count(Some(&inline(node)?)),
                None => None,
            };
            if items.is_some_and(|n| n < 0) {
                return None;
            }
            put_int(&mut out, items.unwrap_or(-1));
        }
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    // Empty and unknown markup follows the existing site-specific error path.
    found.then_some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wire::Reader;

    #[test]
    fn caption_including_a_truncation_button_is_not_an_unknown_album() {
        let html = r#"<main><article><header><h1>Work</h1></header>
            <footer><div data-controller="truncate"><span>A<br>B</span>
            <button><span>More</span></button></div></footer>
            <video src="/sample.mp4"></video></article></main>"#;
        let bytes = parse(224, html).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some("Work"));
        assert_eq!(r.text(), Some("A B More"));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(1));
        for value in ["/sample.mp4", "", ""] {
            assert_eq!(r.text(), Some(value));
        }
        assert!(r.finish().is_some());
        assert!(parse(224, &format!("<base href='/other/'>{html}")).is_none());
    }

    #[test]
    fn detail_ignores_unrelated_photos_and_keeps_both_video_forms() {
        let html = r#"<main><article><header><h1>Work</h1><a href="/tags/rose">Rose</a></header>
            <div data-controller="lightbox"><a data-src="/full.jpg" href="/backup.jpg"><img width="500" height="600" src="/thumb.jpg"></a></div>
            <a data-src="/outside.jpg"></a>
            <div data-controller="video-player" data-video-player-src-value="/clip.m3u8"><img src="/poster.webp"></div>
            <section><video poster="/video.jpg"><source src="/movie.mp4"></video></section></article></main>"#;
        let data = parse(224, html).unwrap();
        let mut r = Reader(&data);
        for value in ["Work", "", ""] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/tags/rose"));
        assert_eq!(r.text(), Some("Rose"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/full.jpg"));
        assert_eq!(r.text(), Some("/backup.jpg"));
        for n in [500, 600, 1, 1] {
            assert_eq!(r.int(), Some(n));
        }
        assert_eq!(r.text(), Some("/thumb.jpg"));
        assert_eq!(r.int(), Some(2));
        for value in [
            "/clip.m3u8",
            "",
            "/poster.webp",
            "/movie.mp4",
            "/video.jpg",
            "",
        ] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn feed_preserves_order_counts_and_pager_query() {
        let html = r#"<main><h1>A &amp; B</h1>
            <a href="/albums/test" class="break-inside-avoid">
            <img src="/cover.webp" width="400" height="600"><h3>Title</h3>
            <span aria-label="1,200 videos"></span></a>
            <nav class="series-nav pagy"><a href="/?q=1&amp;page=2"></a></nav></main>"#;
        let bytes = parse(219, html).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("A & B"));
        assert_eq!(r.int(), Some(1));
        for text in ["/?q=1&page=2", "/albums/test", "Title", "/cover.webp"] {
            assert_eq!(r.text(), Some(text));
        }
        for value in [400, 600, -1, 1200, 1] {
            assert_eq!(r.int(), Some(value));
        }
        assert_eq!(r.finish(), Some(()));
        assert!(parse(219, &html.replace("img src", "img srcset")).is_none());
        assert_eq!(
            parse(219, &html.replace("Title", "<b>Title</b>")),
            Some(bytes)
        );
    }

    #[test]
    fn directories_keep_base_lazy_priority_and_ranked_srcsets() {
        let source = r#"<base href="/artists/"><main><article><div class="grid">
            <a class="break-inside-avoid" href="luna"><p>Luna</p>
            <img data-lazy-src="lazy.jpg" data-srcset="small.jpg 240w, large.jpg 2x" src="thumb.jpg">
            <span>12 albums</span></a></div></article></main>"#;
        for kind in [220, 221] {
            let bytes = parse(kind, source).unwrap();
            let mut r = Reader(&bytes);
            for s in ["", "/artists/", "luna", "Luna"] {
                assert_eq!(r.text(), Some(s));
            }
            assert_eq!(r.int(), Some(3));
            assert_eq!(r.strings(), Some(vec!["lazy.jpg"]));
            assert_eq!(r.strings(), Some(vec!["large.jpg", "small.jpg"]));
            assert_eq!(r.strings(), Some(vec!["thumb.jpg"]));
            assert_eq!(r.int(), Some(12));
            assert_eq!(r.finish(), Some(()));
        }
    }

    #[test]
    fn directories_limit_rows_to_matching_containers() {
        let source = r#"<main><article><div class="grid"><a href="/tags/rose"><p>Rose</p><p>4 albums</p></a></div></article></main>"#;
        assert!(parse(220, source).is_none());
        let bytes = parse(221, source).unwrap();
        let mut r = Reader(&bytes);
        for s in ["/tags/rose", "Rose", ""] {
            assert_eq!(r.text(), Some(s));
        }
        assert_eq!(r.int(), Some(4));
    }
}
