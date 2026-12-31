//! BuonDua and PixiBB expose title links separately from their cover images.
//! References are joined by the final absolute URL on the Android side.
use super::wordpress::{album_selector, doc_for, image_groups, inline, selector};
use crate::{put_int, put_text, wire::Reader, MAX_BYTES};
use regex::Regex;
use scraper::{ElementRef, Selector};
use std::sync::LazyLock;

fn image(node: Option<ElementRef<'_>>, out: &mut Vec<u8>) -> Option<()> {
    let valid = node.filter(|img| {
        let small = |attr| {
            img.attr(attr)
                .and_then(|v| v.trim().parse::<i32>().ok())
                .is_some_and(|n| (1..=48).contains(&n))
        };
        !(small("width") && small("height"))
    });
    image_groups(valid, out)
}

fn cover(
    root: ElementRef<'_>,
    img: &Selector,
    style: Option<&Selector>,
    out: &mut Vec<u8>,
) -> Option<()> {
    static BG: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r#"(?i)url\(\s*['"]?([^'")]+)"#).unwrap());
    image(root.select(img).next(), out)?;
    let raw = style
        .and_then(|s| {
            let styled = if s.matches(&root) {
                root
            } else {
                root.select(s).next()?
            };
            BG.captures(styled.attr("style").unwrap_or_default())
                .and_then(|m| m.get(1).map(|v| v.as_str()))
                .or_else(|| styled.attr("data-bg").filter(|v| !v.trim().is_empty()))
                .or_else(|| styled.attr("data-background"))
        })
        .unwrap_or_default();
    put_text(out, raw);
    Some(())
}

fn refs(root: ElementRef<'_>, query: &Selector, out: &mut Vec<u8>) -> Option<()> {
    let links = root.select(query).collect::<Vec<_>>();
    put_int(out, links.len() as i32);
    for item in links {
        put_text(out, item.attr("href")?);
        put_text(out, &inline(item)?);
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    Some(())
}

fn title(link: ElementRef<'_>) -> Option<String> {
    let title = inline(link)?;
    if !title.trim().is_empty() {
        return Some(title);
    }
    Some(link.attr("title").unwrap_or_default().to_owned())
}

fn empty_pixibb(root: ElementRef<'_>) -> Option<bool> {
    Some(
        root.select(&selector(".no-results, .wp-block-query-no-results")?)
            .next()
            .is_some()
            || (root
                .select(&selector(".featured__post.magezix-main-blog-wrap")?)
                .next()
                .is_some()
                && root
                    .select(&selector(".featured__post-single")?)
                    .next()
                    .is_none()),
    )
}

fn pixibb(root: ElementRef<'_>, out: &mut Vec<u8>) -> Option<()> {
    let link_css = selector(".post-title a[href]")?;
    let img = selector(".post-thumb img, img.wp-post-image")?;
    let heading = selector(".post-title")?;
    for card in root.select(&selector(".featured__post-single, article")?) {
        if card.select(&heading).next().is_none() {
            continue;
        }
        let Some(link) = card.select(&link_css).next() else {
            continue;
        };
        put_text(out, link.attr("href")?);
        put_text(out, &title(link)?);
        cover(card, &img, None, out)?;
        put_int(out, -1);
        put_int(out, 0);
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    Some(())
}

pub(super) fn pixibb_archive(html: &str, video: bool) -> Option<Vec<u8>> {
    let doc = doc_for(html)?;
    let root = doc.root_element();
    let mut out = Vec::new();
    if video {
        let heading = root
            .select(&selector("h1.pixibb-videos-heading, h1.post-main-title")?)
            .next()
            .map(inline)
            .unwrap_or(Some(String::new()))?;
        if heading.is_empty() {
            put_text(&mut out, "");
            return Some(out);
        }
        put_text(&mut out, &heading);
        let poster = root
            .select(&selector("meta[property=og:image]")?)
            .next()
            .and_then(|e| e.attr("content"))
            .unwrap_or_default();
        put_text(&mut out, poster);
        refs(root, &selector(".post-information a[href]")?, &mut out)?;
        let mut slots = root
            .select(&selector(".pixibb-video-card[data-embed]")?)
            .filter_map(|e| e.attr("data-embed").filter(|value| !value.is_empty()))
            .collect::<Vec<_>>();
        if let Some(frame) = root
            .select(&selector("iframe#pixibb-player-iframe")?)
            .next()
        {
            slots.push(frame.attr("src").unwrap_or_default());
        }
        put_int(&mut out, slots.len() as i32);
        for slot in slots {
            put_text(&mut out, slot);
        }
    }
    pixibb(root, &mut out)?;
    if !video && out.is_empty() && !empty_pixibb(root)? && !super::wordpress::looks_empty(&doc)? {
        return None;
    }
    Some(out)
}

fn buondua(
    root: ElementRef<'_>,
    img: &Selector,
    style: &Selector,
    out: &mut Vec<u8>,
) -> Option<()> {
    static COUNT: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?i)\(([0-9]+)\s+photos?").unwrap());
    let primary = selector(".items-row h2 a[href]")?;
    let fallback = selector("h2 a[href], h3 a[href]")?;
    let headings = if root.select(&primary).next().is_some() {
        primary
    } else {
        fallback
    };
    let container = selector(".items-row, article, .item, .post, .blog-item, .thumbnail")?;
    let tags = selector(".item-tags a[href]")?;
    for link in root.select(&headings) {
        let card = std::iter::once(link)
            .chain(link.ancestors().filter_map(ElementRef::wrap))
            .find(|node| container.matches(node))
            .or_else(|| link.parent()?.parent().and_then(ElementRef::wrap))?;
        let title = title(link)?;
        let count = COUNT
            .captures(&title)
            .and_then(|m| m[1].parse::<i32>().ok())
            .unwrap_or(-1);
        put_text(out, link.attr("href")?);
        put_text(out, &title);
        cover(card, img, Some(style), out)?;
        put_int(out, count);
        refs(card, &tags, out)?;
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    Some(())
}

pub(super) fn parse(kind: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    let is_buondua = matches!(kind, 228 | 230);
    let detail = kind >= 229;
    let media = r.text()?;
    let html = r.text()?;
    // Older callers resolve against the HTTP location and cannot handle a base override.
    let with_base = !r.0.is_empty();
    if with_base && r.int()? != 1 {
        return None;
    }
    r.finish()?;
    let doc = if with_base {
        crate::dom::document(html)?
    } else {
        doc_for(html)?
    };
    let root = doc.root_element();
    let mut out = Vec::new();
    if with_base {
        let base = root
            .select(&selector("base[href]")?)
            .next()
            .and_then(|e| e.attr("href"))
            .unwrap_or_default();
        put_text(&mut out, base);
    }
    // Candidates can all be rejected by the host after URL validation.
    if !detail && explicit_empty(root, is_buondua)? {
        put_int(&mut out, -2);
    }
    let img = selector("img")?;
    let style = selector("[style*=url], [data-bg], [data-background]")?;
    if detail {
        let heading = |css: &str| -> Option<String> {
            match root.select(&selector(css)?).next() {
                Some(node) => inline(node),
                None => Some(String::new()),
            }
        };
        let mut title = heading("h1, .page-header h2, .article-header h2")?;
        if title.is_empty() {
            title = heading("title")?;
        }
        put_text(&mut out, &title);
        put_text(&mut out, &heading("h1")?);
        let headings = root
            .select(&selector("h1,h2,title")?)
            .map(inline)
            .collect::<Option<Vec<_>>>()?
            .join(" ");
        put_text(&mut out, &headings);
        let meta = if is_buondua {
            ".article-tags a[href]"
        } else {
            ".post-information a[href]"
        };
        refs(root, &selector(meta)?, &mut out)?;
        let media_css = album_selector(media)?;
        let excluded = if is_buondua {
            Some(selector(
                ".bottom-articles, .items-row, .footer, footer, .popular-item, .item-image",
            )?)
        } else {
            None
        };
        let images = root
            .select(&media_css)
            .filter(|node| {
                excluded.as_ref().is_none_or(|exc| {
                    !node
                        .ancestors()
                        .filter_map(ElementRef::wrap)
                        .any(|ancestor| exc.matches(&ancestor))
                })
            })
            .collect::<Vec<_>>();
        put_int(&mut out, images.len() as i32);
        for node in images {
            image(Some(node), &mut out)?;
        }
    }
    let links = if detail && !is_buondua {
        "a.post-page-numbers[href], .page-links a[href]"
    } else {
        "a[href]"
    };
    let links_css = selector(links)?;
    let nav = root.select(&links_css).collect::<Vec<_>>();
    put_int(&mut out, nav.len() as i32);
    for link in nav {
        put_text(&mut out, link.attr("href")?);
        if is_buondua {
            cover(link, &img, Some(&style), &mut out)?;
        }
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    if is_buondua {
        buondua(root, &img, &style, &mut out)?;
    } else {
        pixibb(root, &mut out)?;
    }
    (out.len() <= MAX_BYTES).then_some(out)
}

fn explicit_empty(root: ElementRef<'_>, is_buondua: bool) -> Option<bool> {
    let explicit = if is_buondua {
        let notice = root
            .select(&selector(".view-list pre, #system-message, .alert")?)
            .next()
            .map(inline)
            .unwrap_or(Some(String::new()))?
            .to_ascii_lowercase();
        notice.starts_with("no item")
            || notice.contains("no results")
            || inline(root)?.to_ascii_lowercase().contains("no item found")
    } else {
        empty_pixibb(root)?
    };
    Some(explicit)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn parse_body(kind: i32, html: &str) -> Vec<u8> {
        let mut data = Vec::new();
        put_text(&mut data, ".entry-content img");
        put_text(&mut data, html);
        crate::gallery::run(kind, &data).unwrap()
    }

    #[test]
    fn models_distinguish_empty_directories_from_unrecognized_markup() {
        let run = |html: &str| crate::gallery::run(234, html.as_bytes());
        assert_eq!(run("<main class=no-results></main>"), Some(vec![]));
        assert_eq!(run("<main>No results</main>"), Some(vec![]));
        assert_eq!(
            run("<div class='featured__post magezix-main-blog-wrap'></div>"),
            Some(vec![])
        );
        assert!(run("<main>Unexpected layout</main>").is_none());
        let data = run(
            "<article><div class=post-title><a href='/model/blue/' title='Blue'></a></div>
             <img class=wp-post-image data-src='/cover.jpg'></article>",
        )
        .unwrap();
        let mut r = Reader(&data);
        assert_eq!(r.text(), Some("/model/blue/"));
        assert_eq!(r.text(), Some("Blue"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.strings(), Some(vec!["/cover.jpg"]));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(-1));
        assert_eq!(r.int(), Some(0));
        r.finish().unwrap();
    }

    #[test]
    fn video_keeps_slot_order_and_distinguishes_site_player_from_missing_title() {
        let run = |html: &str| crate::gallery::run(235, html.as_bytes()).unwrap();
        assert_eq!(run("<main>Missing</main>"), vec![0; 4]);
        for (html, slots) in [
            ("<iframe src='ad'></iframe>", vec![]),
            (
                "<iframe id=pixibb-player-iframe src='player'></iframe>
                 <div class=pixibb-video-card data-embed=''></div>
                 <div class=pixibb-video-card data-embed='foreign'></div>
                 <div class=pixibb-video-card data-embed='second'></div>",
                vec!["foreign", "second", "player"],
            ),
        ] {
            let bytes = run(&format!(
                "<h1 class=post-main-title>Part<br>One</h1><meta property='og:image' content='/a.jpg'>{html}"
            ));
            let mut r = Reader(&bytes);
            assert_eq!(r.text(), Some("Part One"));
            assert_eq!(r.text(), Some("/a.jpg"));
            assert_eq!(r.int(), Some(0));
            assert_eq!(r.strings(), Some(slots));
            r.finish().unwrap();
        }
    }

    #[test]
    fn archives_distinguish_a_valid_empty_page_from_an_unknown_layout() {
        for (kind, html) in [
            (227, "<div class=no-results></div>"),
            (
                227,
                "<div class='featured__post magezix-main-blog-wrap'></div>",
            ),
            (228, "<div class=alert>No results</div>"),
            (228, "<p>No item found</p>"),
        ] {
            let bytes = parse_body(kind, html);
            let mut r = Reader(&bytes);
            assert_eq!(r.int(), Some(-2));
            assert_eq!(r.int(), Some(0));
            assert!(r.finish().is_some());
            assert_eq!(
                parse_body(kind, "<main>Unexpected layout</main>"),
                vec![0; 4]
            );
        }
    }

    #[test]
    fn album_details_keep_missing_titles_and_empty_media_distinct() {
        for kind in [229, 230] {
            assert_eq!(parse_body(kind, "<main></main>"), vec![0; 24]);
            let bytes = parse_body(kind, "<title>Lake</title><h2>Part 2</h2>");
            let mut r = Reader(&bytes);
            for field in ["Lake", "", "Lake Part 2"] {
                assert_eq!(r.text(), Some(field));
            }
            for _ in 0..3 {
                assert_eq!(r.int(), Some(0));
            }
            r.finish().unwrap();
        }
    }

    #[test]
    fn base_aware_empty_archive_keeps_navigation() {
        let mut data = Vec::new();
        put_text(&mut data, "img");
        put_text(
            &mut data,
            "<base href='/home/'><main class=no-results></main><a href='page/2/'>2</a>",
        );
        assert!(crate::gallery::run(227, &data).is_none());
        put_int(&mut data, 1);
        let bytes = crate::gallery::run(227, &data).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some("/home/"));
        assert_eq!(r.int(), Some(-2));
        assert_eq!(r.strings(), Some(vec!["page/2/"]));
        r.finish().unwrap();
    }

    #[test]
    fn pixibb_listing_preserves_nested_link_text_and_skips_empty_cards() {
        let html = r#"<article><h2 class="post-title">
            <a href="/a/"><svg><path d="M0 0"></path></svg>Part<br>One</a>
            </h2></article><article></article>"#;
        let bytes = parse_body(227, html);
        let mut r = Reader(&bytes);
        assert_eq!(r.strings(), Some(vec!["/a/"]));
        assert_eq!(r.text(), Some("/a/"));
        assert_eq!(r.text(), Some("Part One"));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(-1));
        assert_eq!(r.int(), Some(0));
        assert!(r.finish().is_some());
    }

    #[test]
    fn pixibb_detail_extracts_page_links_metadata_and_media() {
        let html = r#"<h1>Name</h1><p class="post-information"><a href="/tag/x">X</a></p>
            <div class="entry-content"><img src="/first.png"></div><img src="/other.png">
            <div class="page-links"><a href="/album/2/">2</a></div>"#;
        let bytes = parse_body(229, html);
        let mut r = Reader(&bytes);
        for s in ["Name", "Name", "Name"] {
            assert_eq!(r.text(), Some(s));
        }
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/tag/x"));
        assert_eq!(r.text(), Some("X"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.strings(), Some(vec!["/first.png"]));
        assert_eq!(r.strings(), Some(vec!["/album/2/"]));
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn buondua_cover_is_joined_to_heading_by_href() {
        let html = r#"<div class="items-row"><a href="/set-1" style="background:url('cover.jpg')"></a>
            <h2><a href="/set-1">Test (24 Photos)</a></h2></div>"#;
        let bytes = parse_body(228, html);
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(2));
        for cover in ["cover.jpg", ""] {
            assert_eq!(r.text(), Some("/set-1"));
            assert_eq!(r.int(), Some(0));
            assert_eq!(r.text(), Some(cover));
        }
        assert_eq!(r.text(), Some("/set-1"));
        assert_eq!(r.text(), Some("Test (24 Photos)"));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("cover.jpg"));
        assert_eq!(r.int(), Some(24));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn buondua_detail_keeps_body_and_bare_photo_imgs_while_excluding_footer_cards() {
        let html = r#"<h1>Sample (2 photos)</h1>
            <div class="article-fulltext"><img src="/body.jpg"></div>
            <img alt="Sample photo 2" src="/bare.jpg">
            <div class="footer is-full">
                <div class="popular-item"><div class="item-image">
                    <a class="popunder" href="/related-1">
                        <img alt="DJAWA Photo - Related (130 photos)" src="/footer.jpg">
                    </a>
                </div></div>
            </div>
            <div class="bottom-articles"><div class="items-row">
                <img alt="DJAWA Photo - Bottom (20 photos)" src="/bottom.jpg">
            </div></div>"#;
        let mut data = Vec::new();
        put_text(
            &mut data,
            "img[alt*=' photo '], .article-fulltext img, .article-content img, [itemprop=articleBody] img",
        );
        put_text(&mut data, html);
        let bytes = crate::gallery::run(230, &data).unwrap();
        let mut r = Reader(&bytes);
        for _ in 0..3 {
            r.text().unwrap();
        }
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(2));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.strings(), Some(vec!["/body.jpg"]));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.strings(), Some(vec!["/bare.jpg"]));
    }
}
