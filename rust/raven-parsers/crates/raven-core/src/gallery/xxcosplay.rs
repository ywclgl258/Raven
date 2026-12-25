//! XXCosplay feed and directory frames. URL resolution and site-domain checks
//! are shared with the compatibility parser at the Android boundary.
use super::wordpress::{dimension, image_groups, inline, selector};
use crate::{dom::document, put_int, put_text, MAX_BYTES};
use scraper::{ElementRef, Html, Selector};

fn count(label: Option<&str>) -> Option<i32> {
    let label = label?.split(' ').next()?.replace(',', "");
    label.parse::<i32>().ok()
}

// Jsoup ownText excludes descendants, except that a direct <br> separates words.
fn no_results(p: ElementRef<'_>) -> bool {
    let mut own = String::new();
    for child in p.children() {
        if let Some(raw) = child.value().as_text() {
            own.push_str(raw);
        } else if ElementRef::wrap(child).is_some_and(|el| el.value().name() == "br") {
            own.push(' ');
        }
    }
    own.replace(['\u{200b}', '\u{ad}'], "")
        .split([' ', '\r', '\n', '\t', '\u{c}', '\u{a0}'])
        .filter(|word| !word.is_empty())
        .collect::<Vec<_>>()
        .join(" ")
        .to_ascii_lowercase()
        .contains("no results")
}

fn detail(doc: &Html, header: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let caption = doc
        .select(&selector(
            "main article > footer [data-controller=truncate]",
        )?)
        .next();
    if let Some(node) = caption {
        put_text(out, &inline(node)?);
    } else {
        put_text(out, "");
    }
    let og = doc
        .select(&Selector::parse(r#"meta[property="og:image" i]"#).ok()?)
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
    let photo_css = selector("main article > [data-controller=lightbox] a[data-src]")?;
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
    let player_css = selector("main article [data-controller=video-player], main article video")?;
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
    let base = doc
        .select(&selector("base[href]")?)
        .next()
        .and_then(|el| el.attr("href"));
    if !directory {
        put_text(&mut out, base.unwrap_or(""));
    } else if let Some(base) = base {
        put_text(&mut out, "");
        put_text(&mut out, base);
    }
    let (row, title) = match kind {
        219 => ("main a.break-inside-avoid[href]", "h3"),
        220 => ("main article a.break-inside-avoid[href]", "p"),
        221 => ("main article .grid a[href]", "p"),
        224 => {
            // An empty title terminates the frame before any media rows.
            let header = doc.select(&selector("main article > header")?).next();
            let heading = selector("h1")?;
            let Some((header, h1)) = header.and_then(|h| h.select(&heading).next().map(|t| (h, t)))
            else {
                put_text(&mut out, "");
                return Some(out);
            };
            let title = inline(h1)?;
            put_text(&mut out, &title);
            if title.is_empty() {
                return Some(out);
            }
            detail(&doc, header, &mut out)?;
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
        let empty = h1.is_some() || doc.select(&selector("main > p")?).any(no_results);
        put_int(&mut out, i32::from(empty));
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
    let images = selector("span[aria-label$=images], span[aria-label$=image]")?;
    let video = selector("span[aria-label$=videos], span[aria-label$=video]")?;
    let albums = Selector::parse("span, p + p").ok()?;
    let mut found = !directory;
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
            let image = card.select(&img).next();
            image_groups(image, &mut out)?;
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
            let video_only =
                videos.unwrap_or(0) > 0 && (photo_label.is_none() || photos == Some(0));
            for n in [
                image.map_or(0, |el| dimension(el, "width")),
                image.map_or(0, |el| dimension(el, "height")),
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
    // Even unknown feeds carry flags so the caller can reject them after URL validation.
    found.then_some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wire::Reader;

    #[test]
    fn empty_feed_markers_require_main_heading_or_direct_paragraph_text() {
        for (body, heading, recognized) in [
            ("<main><p>NO&nbsp;results found</p></main>", None, 1),
            ("<main><p>No<br>results</p></main>", None, 1),
            (
                "<main><h1>Luna</h1><p>No albums yet</p></main>",
                Some("Luna"),
                1,
            ),
            ("<main><h1></h1></main>", Some(""), 1),
            ("<main><p><span>No results</span></p></main>", None, 0),
            ("<main><section><p>No results</p></section></main>", None, 0),
            ("<h1>Unknown</h1>", None, 0),
            ("", None, 0),
        ] {
            let bytes = parse(219, body).unwrap();
            let mut r = Reader(&bytes);
            assert_eq!(r.text(), Some(""));
            assert_eq!(r.int(), Some(i32::from(heading.is_some())));
            if heading.is_some() {
                assert_eq!(r.text(), heading);
            }
            assert_eq!(r.int(), Some(recognized), "{body}");
            assert_eq!(r.int(), Some(0));
            assert_eq!(r.finish(), Some(()));
        }
    }

    #[test]
    fn missing_title_is_distinct_from_titled_album_without_media() {
        for header in [
            "<h1>Outside</h1>",
            "<header></header>",
            "<header><h1> </h1></header>",
        ] {
            let bytes = parse(
                224,
                &format!("<main><article>{header}<video src='x.mp4'></video></article></main>"),
            )
            .unwrap();
            let mut r = Reader(&bytes);
            assert_eq!(r.text(), Some(""));
            assert_eq!(r.text(), Some(""));
            assert_eq!(r.finish(), Some(()));
        }
        let bytes = parse(
            224,
            "<main><article><header><h1>Empty</h1></header></article></main>",
        )
        .unwrap();
        let mut r = Reader(&bytes);
        for value in ["", "Empty", "", ""] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!([r.int(), r.int(), r.int()], [Some(0); 3]);
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn video_only_album_keeps_base_metadata_poster_and_lazy_related_cover() {
        let bytes = parse(224, r#"<base href="https://media.xxcosplay.com/"><meta property="og:image" content="cover.jpg">
            <main><article><header><h1>Movie</h1><a href="/artists/luna">Luna</a></header>
            <div><img src="poster.webp"><video src="movie.mp4"><source src=" "></video></div>
            <section><a class="break-inside-avoid" href="/albums/next"><h3>Next</h3>
            <img data-src="lazy.jpg" srcset="a 1x, b 2x"></a></section></article></main>"#).unwrap();
        let mut r = Reader(&bytes);
        for value in ["https://media.xxcosplay.com/", "Movie", "", "cover.jpg"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/artists/luna"));
        assert_eq!(r.text(), Some("Luna"));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(1));
        for value in ["movie.mp4", "", "poster.webp", "/albums/next", "Next"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(2));
        assert_eq!(r.strings(), Some(vec!["lazy.jpg"]));
        assert_eq!(r.strings(), Some(vec!["b", "a"]));
        for value in [0, 0, -1, -1, 0] {
            assert_eq!(r.int(), Some(value));
        }
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn caption_including_a_truncation_button_is_not_an_unknown_album() {
        let html = r#"<main><article><header><h1>Work</h1></header>
            <footer><div data-controller="truncate"><span>A<br>B</span>
            <button><span>More</span></button></div></footer>
            <video src="/sample.mp4"></video></article></main>"#;
        let bytes = parse(224, html).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some(""));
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
        let based = parse(224, &format!("<base href='/other/'>{html}")).unwrap();
        assert_eq!(Reader(&based).text(), Some("/other/"));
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
        for value in ["", "Work", "", ""] {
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
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("A & B"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(1));
        for text in ["/?q=1&page=2", "/albums/test", "Title"] {
            assert_eq!(r.text(), Some(text));
        }
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.strings(), Some(vec!["/cover.webp"]));
        for value in [400, 600, -1, 1200, 1] {
            assert_eq!(r.int(), Some(value));
        }
        assert_eq!(r.finish(), Some(()));
        assert_eq!(
            parse(219, &html.replace("img src", "img srcset")).as_ref(),
            Some(&bytes)
        );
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
