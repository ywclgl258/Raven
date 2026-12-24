//! Whole-page gallery parsers. Selectors come from the active site template.
//! The caller owns URL resolution and rechecks all post, pagination and media hosts.
use super::{images, listing};
pub(super) use crate::dom::rich_text as inline;
use crate::{dom::document, put_int, put_text, wire::Reader, MAX_BYTES};
use regex::Regex;
use scraper::{ElementRef, Html, Selector};
use std::{collections::HashSet, sync::LazyLock};

const BLOCKS: i32 = 1;
const TELE: i32 = 2;
const FOAM: i32 = 3;
const EPIC: i32 = 4;
const INVALID_LISTING: i32 = -3;

pub(super) fn selector(css: &str) -> Option<Selector> {
    // Jsoup permits unquoted attribute values with slashes and dots.
    static BARE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r#"(=)([^"'\]\s]+)\]"#).unwrap());
    let normalized = BARE.replace_all(css, r#"="$2" i]"#);
    Selector::parse(&normalized).ok()
}

fn selectors(r: &mut Reader<'_>) -> Option<Vec<Selector>> {
    let count = r.count()?;
    if count > 64 {
        return None;
    }
    (0..count).map(|_| selector(r.text()?)).collect()
}

pub(super) fn album_selector(css: &str) -> Option<Selector> {
    // Jsoup matches BuonDua's quoted alt substring case-insensitively too.
    selector(&css.replace("[alt*=' photo ']", "[alt*=' photo ' i]"))
}

fn first<'a>(root: ElementRef<'a>, options: &[Selector]) -> Option<ElementRef<'a>> {
    options.iter().find_map(|s| root.select(s).next())
}

pub(super) fn doc_for(source: &str) -> Option<Html> {
    let doc = document(source)?;
    if doc.select(&selector("base[href]")?).next().is_some() {
        return None;
    }
    Some(doc)
}

pub(super) fn dimension(img: ElementRef<'_>, key: &str) -> i32 {
    img.attr(key)
        .and_then(|v| v.trim().parse().ok())
        .unwrap_or(0)
}

pub(super) fn image_groups(img: Option<ElementRef<'_>>, out: &mut Vec<u8>) -> Option<()> {
    let start = out.len();
    put_int(out, 0);
    let Some(img) = img else {
        return Some(());
    };
    let mut groups = 0i32;
    for key in [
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
        "src",
    ] {
        let Some(value) = img.attr(key).map(str::trim).filter(|v| !v.is_empty()) else {
            continue;
        };
        if key.ends_with("srcset") {
            let urls = images::ranked_srcset(value)?;
            put_int(out, urls.len() as i32);
            for (url, _) in urls {
                put_text(out, url);
            }
        } else {
            put_int(out, 1);
            put_text(out, value);
        }
        groups += 1;
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    out[start..start + 4].copy_from_slice(&groups.to_be_bytes());
    Some(())
}

fn eye_views(card: ElementRef<'_>) -> Option<i64> {
    static DIGITS: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[0-9][0-9,]*").unwrap());
    let Some(eye) = card.select(&selector(".eyeicon")?).next() else {
        return Some(-1);
    };
    let digits = |text: &str| {
        DIGITS
            .find(text)
            .and_then(|m| m.as_str().replace(',', "").parse::<i64>().ok())
    };
    if let Some(node) = eye.next_sibling() {
        if let Some(text) = node.value().as_text() {
            if let Some(value) = digits(text) {
                return Some(value);
            }
        } else if let Some(element) = ElementRef::wrap(node) {
            if let Some(value) = digits(&element.html()) {
                return Some(value);
            }
        }
    }
    let parent = ElementRef::wrap(eye.parent()?)?;
    let own = parent
        .children()
        .filter_map(|node| node.value().as_text().map(|s| s.to_string()))
        .collect::<Vec<_>>()
        .join(" ");
    Some(
        digits(&own)
            .or_else(|| digits(&parent.text().collect::<Vec<_>>().join(" ")))
            .unwrap_or(-1),
    )
}

fn video_badge(card: ElementRef<'_>, title: &str) -> Option<bool> {
    static VIDEOS: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?i)\b([0-9]+)\s+videos?\b").unwrap());
    let has_count = |value: &str| {
        VIDEOS
            .captures_iter(value)
            .any(|m| m[1].parse::<i32>().is_ok_and(|n| n > 0))
    };
    if has_count(title) || card.select(&selector("i.icon-play")?).next().is_some() {
        return Some(true);
    }
    let labels = card
        .select(&selector("a[aria-label]")?)
        .filter_map(|a| a.attr("aria-label"))
        .collect::<Vec<_>>()
        .join(" ");
    Some(has_count(&labels))
}

pub(super) fn epic_fields(card: ElementRef<'_>) -> Option<(String, String, Option<i32>)> {
    static DATE: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"\b[0-9]{1,2}/[0-9]{1,2}/[0-9]{4}\b").unwrap());
    static COUNT: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"([0-9]+)\s*P\b").unwrap());
    let text = inline(card)?;
    let date = DATE.find(&text).map_or("", |m| m.as_str()).to_owned();
    let count = COUNT
        .captures(&text)
        .and_then(|m| m[1].parse::<i32>().ok())
        .filter(|&n| n > 0);
    let Some(heading) = card.select(&selector("h3")?).next() else {
        return Some((String::new(), date, count));
    };
    let caption = ElementRef::wrap(heading.parent()?)?;
    let mut title = inline(heading)?;
    if let Some(sub) = caption.select(&selector("p")?).next() {
        let subtitle = inline(sub)?;
        if !title.is_empty() && !subtitle.is_empty() {
            title.push_str(" – ");
        }
        title.push_str(&subtitle);
    }
    Some((title, date, count))
}

// Keep the navigation payload on an explicitly empty archive. -1 is reserved
// for FoamGirl search results, which ignore even suggested albums and navigation.
pub(super) fn empty_listing(out: Vec<u8>) -> Option<Vec<u8>> {
    if out.len() > MAX_BYTES - 4 {
        return None;
    }
    let mut marked = Vec::with_capacity(out.len() + 4);
    put_int(&mut marked, -2);
    marked.extend(out);
    Some(marked)
}

pub(super) fn looks_empty(doc: &Html) -> Option<bool> {
    let marker =
        selector(".wp-block-query-no-results, .no-results, .search-no-results, .nothing-found")?;
    if doc.select(&marker).next().is_some() {
        return Some(true);
    }
    let body = inline(doc.root_element())?.to_ascii_lowercase();
    Some(
        [
            "nothing found",
            "no posts were found",
            "no results",
            "no data",
            "sorry, but nothing matched",
            "没有找到",
            "沒有找到",
            "找不到",
        ]
        .iter()
        .any(|needle| body.contains(needle)),
    )
}

pub(super) fn feed(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let raw_mode = r.int()?;
    let foam_search = raw_mode == 5;
    let mode = if foam_search { FOAM } else { raw_mode };
    if !(0..=EPIC).contains(&mode) {
        return None;
    }
    let container = r.text()?;
    let items = selectors(&mut r)?;
    let links = selectors(&mut r)?;
    let thumbs = selectors(&mut r)?;
    let require_thumb = r.int()? != 0;
    let date_css = r.text()?;
    let date = if date_css.trim().is_empty() {
        None
    } else {
        Some(selector(date_css)?)
    };
    let pager = selector(r.text()?)?;
    let html = r.text()?;
    r.finish()?;
    let Some(doc) = doc_for(html) else {
        return Some(INVALID_LISTING.to_be_bytes().to_vec());
    };
    if foam_search && listing::foam_empty_search(&doc)? {
        return Some((-1i32).to_be_bytes().to_vec());
    }
    let scope = if container.is_empty() {
        doc.root_element()
    } else {
        doc.select(&selector(container)?)
            .next()
            .unwrap_or_else(|| doc.root_element())
    };
    let tags = selector(r#"a[rel*="tag"], a[href*="/tag/" i]"#)?;
    let fallback_img = selector("img")?;
    let mut out = Vec::new();
    let nav = doc.select(&pager).collect::<Vec<_>>();
    put_int(&mut out, nav.len() as i32);
    for link in nav {
        let href = link.attr("href").unwrap_or_default();
        let n = match mode {
            EPIC | FOAM => None,
            BLOCKS => listing::number(&inline(link)?),
            _ => listing::page_number(link.attr("data-paged").unwrap_or(""), href, &inline(link)?),
        };
        put_text(&mut out, href);
        put_int(&mut out, n.unwrap_or(0));
    }
    let mut visited = HashSet::new();
    let mut rows = 0;
    for css in items {
        for card in scope.select(&css) {
            if !visited.insert(card.id()) {
                continue;
            }
            let link = if links.is_empty() && card.value().name() == "a" {
                card
            } else {
                let Some(node) = first(card, &links) else {
                    continue;
                };
                node
            };
            let thumb = first(card, &thumbs);
            if require_thumb && thumb.is_none() {
                continue;
            }
            let img = thumb.or_else(|| card.select(&fallback_img).next());
            let (title, date_label, declared) = if mode == EPIC {
                epic_fields(card)?
            } else {
                let link_text = inline(link)?;
                let title = [
                    &link_text,
                    link.attr("title").unwrap_or(""),
                    link.attr("aria-label").unwrap_or(""),
                    img.and_then(|i| i.attr("alt")).unwrap_or(""),
                ]
                .into_iter()
                .find(|s| !s.trim().is_empty())
                .unwrap_or("")
                .to_owned();
                let label = match date.as_ref().and_then(|css| card.select(css).next()) {
                    Some(node) => inline(node)?,
                    None => String::new(),
                };
                let declared = if mode == FOAM {
                    card.select(&selector(".postlist-imagenum > span")?)
                        .next()
                        .and_then(|node| inline(node)?.parse::<i32>().ok())
                        .filter(|&n| n > 0)
                } else {
                    None
                };
                (title, label, declared)
            };
            if title.is_empty() {
                continue;
            }
            let count = declared
                .or_else(|| listing::photo_count(&title))
                .unwrap_or(0);
            let views = if mode == BLOCKS { eye_views(card)? } else { -1 };
            let badge = mode == TELE && video_badge(card, &title)?;
            put_text(&mut out, link.attr("href").unwrap_or(""));
            put_text(&mut out, &title);
            put_text(&mut out, &date_label);
            put_int(&mut out, count);
            out.extend(views.to_be_bytes());
            put_int(&mut out, i32::from(badge));
            for key in ["width", "height"] {
                put_int(&mut out, img.map_or(0, |i| dimension(i, key)));
            }
            image_groups(img, &mut out)?;
            let labels = card
                .select(&tags)
                .map(|a| Some((a.attr("href").unwrap_or(""), inline(a)?)))
                .collect::<Option<Vec<_>>>()?;
            let start = out.len();
            put_int(&mut out, 0);
            let n = listing::tags(
                card.attr("class").unwrap_or("").split_whitespace(),
                labels.iter().map(|(href, label)| (*href, label.as_str())),
                &mut out,
            )?;
            out[start..start + 4].copy_from_slice(&n.to_be_bytes());
            if out.len() > MAX_BYTES {
                return None;
            }
            rows += 1;
        }
    }
    if rows > 0 {
        Some(out)
    } else if looks_empty(&doc)? {
        empty_listing(out)
    } else {
        Some(INVALID_LISTING.to_be_bytes().to_vec())
    }
}

pub(super) fn hidden<'a>(
    node: ElementRef<'a>,
    root: ElementRef<'a>,
    excluded: &[Selector],
) -> bool {
    std::iter::once(node)
        .chain(node.ancestors().filter_map(ElementRef::wrap))
        .take_while(|el| *el != root)
        .any(|el| excluded.iter().any(|css| css.matches(&el)))
}

fn current_page(doc: &Html, css: &str) -> Option<i32> {
    if css.is_empty() {
        return Some(0);
    }
    let query = selector(css)?;
    let mut current = doc.select(&query).filter(|e| {
        e.attr("class")
            .unwrap_or_default()
            .split_whitespace()
            .any(|c| c.eq_ignore_ascii_case("current"))
    });
    let value = inline(current.next()?)?.trim().parse().ok()?;
    current.next().is_none().then_some(value)
}

fn epic_images(doc: &Html, html: &str) -> Option<Vec<u8>> {
    let script_text = doc
        .select(&selector("script")?)
        .map(|s| s.text().collect::<String>())
        .collect::<Vec<_>>()
        .join("\n");
    if !script_text.is_empty() {
        let urls = images::epic_uuids(&script_text)?;
        if !urls.is_empty() {
            return Some(urls);
        }
    }
    images::epic_uuids(html).filter(|urls| !urls.is_empty())
}

/// Extract ordered media candidates without serializing the full DOM back to
/// Android. No URL is accepted here; the descriptor still decides that.
pub(super) fn detail(mut r: Reader<'_>, operation: i32) -> Option<Vec<u8>> {
    let whole = operation != 223;
    let site = if whole { r.text()? } else { "" };
    let pager = if whole { r.text()? } else { "" };
    let meta_excludes = if whole {
        selectors(&mut r)?
    } else {
        Vec::new()
    };
    let mode = r.int()?;
    if !(0..=3).contains(&mode) {
        return None;
    }
    let containers = selectors(&mut r)?;
    let media = if mode >= 2 {
        album_selector(r.text()?)?
    } else {
        selector(r.text()?)?
    };
    let excluded = selectors(&mut r)?;
    let original = r.text()?;
    let original = if original.is_empty() {
        None
    } else {
        Some(selector(original)?)
    };
    let current = r.text()?;
    let chrome = r.strings()?;
    if chrome.len() > 32 {
        return None;
    }
    let html = r.text()?;
    r.finish()?;
    let tele = operation == 261;
    if tele && site != "cosplaytele" {
        return None;
    }
    // Only the current article frames reserve page count zero for a declined page.
    // Continuations and legacy articles retain their original missing-frame contract.
    let no_article = || matches!(operation, 236 | 261).then(|| 0i32.to_be_bytes().to_vec());
    let Some(doc) = doc_for(html) else {
        return no_article();
    };
    let image_root = if containers.is_empty() {
        Some(doc.root_element())
    } else {
        first(doc.root_element(), &containers)
    };
    // A video-only article has no gallery. Never substitute the document root
    // for missing #gallery-1 or sidebar thumbnails would leak into the set.
    let root = match image_root {
        Some(root) => root,
        None if tele => doc.root_element(),
        None => return no_article(),
    };
    let img_css = selector("img")?;
    let mut out = Vec::new();
    if whole {
        // Rule-defined sites can have a gallery without a built-in metadata layout.
        if super::article::details(&doc, site, pager, &meta_excludes, operation, &mut out).is_none()
        {
            return if operation == 236 { no_article() } else { None };
        }
        if site == "galleryepic" {
            let Some(urls) = epic_images(&doc, html) else {
                return no_article();
            };
            out.extend(urls);
            return Some(out);
        }
        let first = image_root.and_then(|images| images.select(&img_css).next());
        for attr in ["width", "height"] {
            put_int(&mut out, first.map_or(0, |img| dimension(img, attr)));
        }
    }
    put_int(&mut out, current_page(&doc, current)?);
    let heading = if mode == 3 {
        match doc.select(&selector("h1")?).next() {
            Some(h) => inline(h)?,
            None => String::new(),
        }
    } else {
        String::new()
    };
    put_text(&mut out, &heading);
    let start = out.len();
    for el in root.select(&media).take_while(|_| image_root.is_some()) {
        if hidden(el, root, &excluded) {
            continue;
        }
        if mode == 1 {
            static FULL: LazyLock<Regex> = LazyLock::new(|| {
                Regex::new(r"(?i)^https://cdn\.foamgirl\.net/wp-content/uploads/[^?#\s]+\.(?:jpe?g|png|webp)$").unwrap()
            });
            if !FULL.is_match(el.attr("href").unwrap_or_default()) {
                continue;
            }
        }
        let img = if el.value().name() == "img" {
            Some(el)
        } else {
            el.select(&img_css)
                .find(|node| !hidden(*node, root, &excluded))
        };
        if let Some(image) = img {
            let tiny = (1..=48).contains(&dimension(image, "width"))
                && (1..=48).contains(&dimension(image, "height"));
            let alt = image.attr("alt").unwrap_or_default().trim();
            if tiny || chrome.iter().any(|value| alt.eq_ignore_ascii_case(value)) {
                continue;
            }
        }
        let anchor = std::iter::once(el)
            .chain(el.ancestors().filter_map(ElementRef::wrap))
            .take_while(|node| *node != root)
            .find(|node| node.value().name() == "a");
        let href = anchor.and_then(|a| a.attr("href")).unwrap_or_default();
        if img.is_none() && href.is_empty() {
            continue;
        }
        put_text(&mut out, href);
        let full = anchor.is_some_and(|a| original.as_ref().is_some_and(|s| s.matches(&a)));
        put_int(&mut out, i32::from(full));
        image_groups(img, &mut out)?;
        if out.len() > MAX_BYTES {
            return None;
        }
    }
    // A continuation with a recognized container can be an empty footer.
    // Preserve its current-page marker and heading even if every image was filtered.
    (!whole
        || out.len() > start
        || (tele
            && doc
                .select(&selector(
                    "iframe[src], iframe[data-src], iframe[data-lazy-src]",
                )?)
                .next()
                .is_some()))
    .then_some(out)
    .or_else(no_article)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn options(out: &mut Vec<u8>, list: &[&str]) {
        put_int(out, list.len() as i32);
        for v in list {
            put_text(out, v);
        }
    }

    #[test]
    fn declined_articles_use_zero_pages_only_for_current_operations() {
        let request = |site: &str, html: &str| {
            let mut data = Vec::new();
            put_text(&mut data, site);
            put_text(&mut data, "");
            options(&mut data, &[]);
            put_int(&mut data, 0);
            options(&mut data, &["main"]);
            put_text(&mut data, "img");
            options(&mut data, &[]);
            put_text(&mut data, "");
            put_text(&mut data, "");
            options(&mut data, &[]);
            put_text(&mut data, html);
            data
        };
        for (op, site) in [(236, "everia"), (261, "cosplaytele")] {
            for html in [
                "<base href='/other/'><main><img src='photo.jpg'></main>",
                "<aside><img src='sidebar.jpg'></aside>",
                "<main><img width=24 height=24 src='icon.png'></main>",
            ] {
                let mut data = request(site, html);
                assert_eq!(crate::gallery::run(op, &data), Some(vec![0; 4]));
                assert!(crate::gallery::run(231, &data).is_none());
                data.pop();
                assert!(crate::gallery::run(op, &data).is_none());
            }
            let data = request(site, "<main><img src='photo.jpg'></main>");
            let out = crate::gallery::run(op, &data).unwrap();
            assert_eq!(Reader(&out).int(), Some(1));
        }
        let data = request("galleryepic", "<main></main>");
        assert_eq!(crate::gallery::run(236, &data), Some(vec![0; 4]));
        let data = request("newphoto", "<main><img src='photo.jpg'></main>");
        assert_eq!(crate::gallery::run(236, &data), Some(vec![0; 4]));
        assert!(crate::gallery::run(231, &data).is_none());
    }

    fn listing(mode: i32, html: &str) -> Option<Vec<u8>> {
        let mut body = Vec::new();
        put_int(&mut body, mode);
        put_text(&mut body, "#main, main");
        options(&mut body, &["article.post", "main article"]);
        options(&mut body, &["h2 a[href]", "a[href*=/content/]"]);
        options(&mut body, &["img[data-src*=static.galleryepic.xyz]", "img"]);
        put_int(&mut body, 0);
        put_text(&mut body, "time");
        put_text(
            &mut body,
            "a[href*=page/], a[href*=query-3-page=], a.page-numbers, a.page-number, a[data-paged]",
        );
        put_text(&mut body, html);
        crate::gallery::run(222, &body)
    }

    #[test]
    fn rich_card_titles_and_svg_pagers_preserve_rows() {
        let html = r#"<main><article class="post"><h2><a href="/content/x">
            <svg><path d="M0 0"></path></svg>Part<br><strong>One</strong>
            </a></h2><time>January<br>15</time></article>
            <a class="page-numbers" href="/page/2/"><svg><path d="M0 0"></path></svg>2</a>
            </main>"#;
        let body = listing(0, html).unwrap();
        let mut r = Reader(&body);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/page/2/"));
        assert_eq!(r.int(), Some(2));
        for value in ["/content/x", "Part One", "January 15"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.long(), Some(-1));
        for _ in 0..5 {
            assert_eq!(r.int(), Some(0));
        }
        assert!(r.finish().is_some());
    }

    #[test]
    fn scopes_cards_and_preserves_metadata_and_image_priority() {
        let html = r#"<article class=post><h2><a href="/ad">Sidebar</a></h2></article>
            <main><article class="post tag-sun category-Studio">
            <h2><a href="/content/post">Summer &amp; Fall (54P)</a></h2><time>2024-01-25</time>
            <i class="eyeicon"></i>1,234
            <img width=300 height=500 srcset="low.jpg 1x, high.jpg 2x" src="small.jpg">
            <a href="/tag/sun/">Sun</a></article><a href="/page/4/">4</a></main>"#;
        let data = listing(BLOCKS, html).unwrap();
        let mut r = Reader(&data);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/page/4/"));
        assert_eq!(r.int(), Some(4));
        for text in ["/content/post", "Summer & Fall (54P)", "2024-01-25"] {
            assert_eq!(r.text(), Some(text));
        }
        assert_eq!(r.int(), Some(54));
        assert_eq!(r.long(), Some(1234));
        for n in [0, 300, 500, 2, 2] {
            assert_eq!(r.int(), Some(n));
        }
        assert_eq!(r.text(), Some("high.jpg"));
        assert_eq!(r.text(), Some("low.jpg"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("small.jpg"));
        assert_eq!(r.int(), Some(2));
        for tag in ["tag", "sun", "sun", "category", "studio", "Studio"] {
            assert_eq!(r.text(), Some(tag));
        }
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn invalid_listing_is_distinct_from_an_empty_search() {
        for html in [
            "",
            "<base href='https://example.invalid'><main>No results</main>",
            "<main>Unexpected layout</main>",
            "<script>var notice = 'No results'</script>",
        ] {
            assert_eq!(listing(0, html), Some((-3_i32).to_be_bytes().to_vec()));
        }
    }

    #[test]
    fn explicit_empty_pages_preserve_navigation_and_exclude_script_text() {
        for marker in [
            "<main>no results</main>",
            "<section class=search-no-results></section>",
            "<h1>Nothing <em>Found</em></h1>",
            "<div>沒有找到</div>",
        ] {
            let body = listing(
                0,
                &format!(r#"{marker}<a class="page-numbers" href="/page/3/">3</a>"#),
            )
            .unwrap();
            let mut r = Reader(&body);
            assert_eq!(r.int(), Some(-2));
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.text(), Some("/page/3/"));
            assert_eq!(r.int(), Some(3));
            assert!(r.finish().is_some());
        }
        assert_eq!(
            listing(5, "<p>No <b>data</b></p>"),
            Some((-1i32).to_be_bytes().to_vec())
        );
    }

    #[test]
    fn badges_and_epic_overlay_are_distinct_from_caption() {
        let html = r#"<main><article class=post><h2><a href="/content/x" aria-label="2 videos">Title</a></h2><p>22P / 3S</p><div><h3>Name</h3><p>Series</p></div><time>1/1/2025</time></article></main>"#;
        let tele = listing(TELE, html).unwrap();
        let mut r = Reader(&tele);
        assert_eq!(r.int(), Some(0));
        for value in ["/content/x", "Title", "1/1/2025"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.long(), Some(-1));
        assert_eq!(r.int(), Some(1));
        let epic = listing(EPIC, html).unwrap();
        let mut r = Reader(&epic);
        assert_eq!(r.int(), Some(0));
        for value in ["/content/x", "Name – Series", "1/1/2025"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.int(), Some(22));
    }

    #[test]
    fn album_continuations_keep_lazy_sources_anchors_and_empty_headings() {
        let parse = |mode, css: &str, html: &str| {
            let mut data = Vec::new();
            put_int(&mut data, mode);
            options(&mut data, &[]);
            put_text(&mut data, css);
            options(&mut data, &[]);
            put_text(&mut data, "");
            put_text(&mut data, "");
            options(&mut data, &[]);
            put_text(&mut data, html);
            crate::gallery::run(223, &data).unwrap()
        };
        let css = "img[alt*=' photo '], .article-fulltext img, .article-content img, [itemprop=articleBody] img";
        let bytes = parse(
            3,
            css,
            r#"<h1>Page <b>2</b> / 3</h1><img src="sidebar.jpg">
            <a href="full.jpg"><img alt="Set Photo 2" data-original="lazy.jpg"
            data-srcset="small.jpg 1x, big.jpg 2x" src="thumb.jpg"></a>
            <div itemprop="articleBody"><img data-lazy-src="next.jpg"></div>"#,
        );
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("Page 2 / 3"));
        assert_eq!(r.text(), Some("full.jpg"));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(3));
        assert_eq!(r.strings(), Some(vec!["lazy.jpg"]));
        assert_eq!(r.strings(), Some(vec!["big.jpg", "small.jpg"]));
        assert_eq!(r.strings(), Some(vec!["thumb.jpg"]));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.strings(), Some(vec!["next.jpg"]));
        r.finish().unwrap();

        let empty = parse(3, css, "<h1>Page 1 / 2</h1><img src='unrelated.jpg'>");
        let mut r = Reader(&empty);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("Page 1 / 2"));
        r.finish().unwrap();
        assert_eq!(
            parse(
                2,
                ".entry-content figure img, .entry-content p > img",
                "<div class=entry-content><p><img width=48 height=48 src='tiny.jpg'></p></div>"
            ),
            vec![0; 8]
        );
    }

    #[test]
    fn foam_zero_count_suppresses_suggestions_only_during_search() {
        let html = r#"<div class=filter-tag><div class=fl_list><span>Search</span>
            <span>0 articles</span></div></div><main><article class=post>
            <h2><a href="/123.html">Suggested</a></h2></article></main>"#;
        assert_eq!(listing(5, html), Some((-1i32).to_be_bytes().to_vec()));
        assert_eq!(Reader(&listing(FOAM, html).unwrap()).int(), Some(0));
    }

    #[test]
    fn empty_wordpress_continuations_require_the_configured_container() {
        for mode in [0, 1] {
            let parse = |html: &str| {
                let mut data = Vec::new();
                put_int(&mut data, mode);
                options(&mut data, &[".entry-content"]);
                put_text(&mut data, "img");
                options(&mut data, &["aside"]);
                put_text(&mut data, "");
                put_text(&mut data, ".pager span");
                options(&mut data, &[]);
                put_text(&mut data, html);
                crate::gallery::run(223, &data)
            };
            let pager = "<div class=pager><span class=current>5</span></div>";
            assert!(parse(pager).is_none());
            assert!(parse("<div class=entry-content></div>").is_none());
            let data = parse(&format!(
                "{pager}<div class=entry-content><aside><img src='ad.jpg'></aside></div>"
            ))
            .unwrap();
            let mut r = Reader(&data);
            assert_eq!(r.int(), Some(5));
            assert_eq!(r.text(), Some(""));
            assert_eq!(r.finish(), Some(()));
        }
    }

    #[test]
    fn detail_drops_excluded_zones_icons_and_wrong_current_page() {
        let html = r#"<div id="gallery"><aside><img src="aside.jpg"></aside>
        <img width="24" height="28" src="icon.jpg"><img alt="Logo" src="logo.png">
        <a class="full" href="original.jpg"><img data-original="photo.jpg"></a></div>
        <div class="pager"><span class="current">3</span></div>"#;
        let mut data = Vec::new();
        put_int(&mut data, 0);
        options(&mut data, &["div#gallery"]);
        put_text(&mut data, "img");
        options(&mut data, &["aside"]);
        put_text(&mut data, "a.full[href]");
        put_text(&mut data, "div.pager span");
        options(&mut data, &["logo"]);
        put_text(&mut data, html);
        let out = crate::gallery::run(223, &data).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(3));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.text(), Some("original.jpg"));
        for value in [1, 1, 1] {
            assert_eq!(r.int(), Some(value));
        }
        assert_eq!(r.text(), Some("photo.jpg"));
        assert_eq!(r.finish(), Some(()));
        data.pop();
        assert!(crate::gallery::run(223, &data).is_none());
    }
}
