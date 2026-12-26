//! Historical CosersLove HTML. Album identity comes from the cover, not the video link.
use crate::{
    dom::{css, document, plain_text, rich_text},
    put_int, put_text,
    wire::Reader,
    MAX_BYTES,
};
use regex::Regex;
use reqwest::Url;
use scraper::{ElementRef, Html, Selector};
use std::{collections::HashSet, sync::LazyLock};

const BASE: &str = "https://coserslove.com";
const UUID: &str = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
static IMAGE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(&format!(
        r"^https://img\.coserslove\.com/pic/({UUID})/{UUID}/(?:md|lg|xl)\.avif$"
    ))
    .unwrap()
});
static ALBUM: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(&format!(r"^/album/({UUID})(?:/([0-9]+))?/?$")).unwrap());

fn first<'a>(doc: &'a Html, selector: &Selector) -> Option<ElementRef<'a>> {
    doc.select(selector).next()
}

fn next_page(doc: &Html) -> bool {
    first(doc, css!("a[rel=next i], a[aria-label='Next page' i]")).is_some()
}

fn heading(doc: &Html) -> String {
    first(doc, css!("h1"))
        .and_then(rich_text)
        .unwrap_or_default()
}

fn base_url(doc: &Html) -> Option<Url> {
    let base = Url::parse(BASE).ok()?;
    Some(
        first(doc, css!("base[href]"))
            .and_then(|el| base.join(el.attr("href")?).ok())
            .unwrap_or(base),
    )
}

// Preserve explicit authorities so URL normalization cannot hide a port or credentials.
fn absolute(base: &Url, value: &str) -> String {
    let value = value.trim();
    if value.starts_with("//") {
        format!("{}:{value}", base.scheme())
    } else if value.contains("://") {
        value.to_owned()
    } else {
        base.join(value)
            .map(String::from)
            .unwrap_or_else(|_| value.to_owned())
    }
}

fn reference<'a>(link: ElementRef<'a>, prefix: &str) -> Option<(&'a str, String)> {
    let href = link.attr("href")?;
    let id = href.strip_prefix(prefix).unwrap_or(href).trim_matches('/');
    let name = rich_text(link)?;
    (!id.trim().is_empty() && !name.is_empty()).then_some((id, name))
}

fn put_author(out: &mut Vec<u8>, scope: ElementRef<'_>, css: &Selector) {
    if let Some((id, name)) = scope
        .select(css)
        .next()
        .and_then(|el| reference(el, "/coser/"))
    {
        put_text(out, &name);
        put_text(out, id);
        put_text(out, &format!("{BASE}/coser/{id}"));
    } else {
        for _ in 0..3 {
            put_text(out, "");
        }
    }
}

fn put_cards(out: &mut Vec<u8>, doc: &Html, base: &Url, current: Option<&str>) -> Option<()> {
    let image = css!("img[src*='img.coserslove.com/pic/' i]");
    let author = css!("a[href^='/coser/' i]");
    let mut seen = HashSet::new();
    let offset = out.len();
    put_int(out, 0);
    for card in doc.select(css!("article.masonry-item")) {
        let Some(img) = card.select(image).next() else {
            continue;
        };
        let cover = absolute(base, img.attr("src")?);
        let Some(captures) = IMAGE.captures(&cover) else {
            continue;
        };
        let id = &captures[1];
        if current == Some(id) || seen.contains(id) {
            continue;
        }
        let title = match img.attr("alt").unwrap_or_default().trim() {
            "" => rich_text(card)?,
            alt => alt.to_owned(),
        };
        if title.is_empty() {
            continue;
        }
        seen.insert(id.to_owned());
        for field in [id, &title, &cover] {
            put_text(out, field);
        }
        put_author(out, card, author);
        if out.len() > MAX_BYTES {
            return None;
        }
        if current.is_some() && seen.len() == 24 {
            break;
        }
    }
    out[offset..offset + 4].copy_from_slice(&(seen.len() as i32).to_be_bytes());
    Some(())
}

pub(super) fn cards(html: &str) -> Option<Vec<u8>> {
    let doc = document(html)?;
    let mut out = Vec::new();
    put_int(&mut out, i32::from(next_page(&doc)));
    put_text(&mut out, &heading(&doc));
    put_cards(&mut out, &doc, &base_url(&doc)?, None)?;
    Some(out)
}

fn album_path(path: &str) -> Option<(&str, Option<&str>)> {
    let path = path.split(['?', '#']).next()?;
    let captures = ALBUM.captures(path)?;
    Some((
        captures.get(1)?.as_str(),
        captures.get(2).map(|m| m.as_str()),
    ))
}

fn last_page(doc: &Html, base: &Url, album: &str) -> i32 {
    // Nonpositive values distinguish missing and malformed pagination on Android.
    let Some(last) = first(doc, css!("a[aria-label='Last page' i]")) else {
        return i32::from(!next_page(doc));
    };
    let Some(href) = last.attr("href").filter(|href| !href.is_empty()) else {
        return -1;
    };
    let link = absolute(base, href);
    link.strip_prefix(BASE)
        .or_else(|| link.strip_prefix("https://www.coserslove.com"))
        .and_then(album_path)
        .filter(|(id, _)| *id == album)
        .and_then(|(_, page)| page?.parse::<i32>().ok())
        .filter(|&page| page > 0)
        .unwrap_or(-1)
}

pub(super) fn album_meta(mut input: Reader<'_>) -> Option<Vec<u8>> {
    let album = input.text()?;
    let html = input.text()?;
    input.finish()?;
    static ID: LazyLock<Regex> = LazyLock::new(|| Regex::new(&format!("^{UUID}$")).unwrap());
    if !ID.is_match(album) {
        return None;
    }
    let doc = document(html)?;
    let base = base_url(&doc)?;
    let mut out = Vec::new();
    let last = last_page(&doc, &base, album);
    put_int(&mut out, last);
    if last <= 0 {
        return Some(out);
    }
    let mut title = heading(&doc);
    if title.is_empty() {
        let fallback = first(&doc, css!("title"))
            .and_then(plain_text)
            .unwrap_or_default();
        title = fallback.split(" - ").next()?.trim().to_owned();
    }
    put_text(&mut out, if title.is_empty() { album } else { &title });
    let needle = format!("img.coserslove.com/pic/{album}/");
    let cover = doc
        .select(css!("img[src*='img.coserslove.com/pic/' i]"))
        .find(|img| {
            img.attr("src")
                .is_some_and(|src| src.to_ascii_lowercase().contains(&needle))
        })
        .and_then(|img| img.attr("src"))
        .map(|src| absolute(&base, src));
    put_text(&mut out, cover.as_deref().unwrap_or_default());
    let lang = doc
        .root_element()
        .attr("lang")
        .unwrap_or_default()
        .split('-')
        .next()?
        .to_ascii_lowercase();
    put_text(
        &mut out,
        match lang.as_str() {
            "en" | "ja" => &lang,
            _ => "zh",
        },
    );
    let mut seen = HashSet::new();
    let tags = doc
        .select(css!("a[href^='/tag/' i]"))
        .filter_map(|link| reference(link, "/tag/"))
        .filter(|(slug, _)| seen.insert(*slug))
        .collect::<Vec<_>>();
    put_int(&mut out, tags.len() as i32);
    for (slug, label) in tags {
        put_text(&mut out, slug);
        put_text(&mut out, &label);
    }
    put_author(&mut out, doc.root_element(), css!("a[href^='/coser/' i]"));
    let description =
        first(&doc, css!("meta[name=description i]")).and_then(|el| el.attr("content"));
    put_text(&mut out, description.unwrap_or_default());
    put_cards(&mut out, &doc, &base, Some(album))?;
    Some(out)
}

pub(super) fn album_link(html: &str) -> Option<Vec<u8>> {
    let doc = document(html)?;
    let id = first(&doc, css!("a[href^='/album/' i]")).and_then(|a| album_path(a.attr("href")?));
    let mut out = Vec::new();
    put_text(&mut out, id.map_or("", |(id, _)| id));
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::gallery::run;

    const A: &str = "7efee96a-7835-5cca-94a5-c250f39b4510";
    const B: &str = "b33d3a2e-df1d-556c-a396-8db37397ae04";

    fn card(src: &str, alt: &str, body: &str) -> String {
        format!("<article class='masonry-item'><img src='{src}' alt='{alt}'>{body}</article>")
    }

    fn meta(html: &str) -> Vec<u8> {
        let mut input = Vec::new();
        put_text(&mut input, A);
        put_text(&mut input, html);
        run(266, &input).unwrap()
    }

    fn fields(reader: &mut Reader<'_>, expected: &[&str]) {
        for field in expected {
            assert_eq!(reader.text(), Some(*field));
        }
    }

    #[test]
    fn cards_keep_first_valid_album_and_decode_both_title_sources() {
        let src = format!("//img.coserslove.com/pic/{A}/{B}/md.avif");
        let other = format!("https://img.coserslove.com/pic/{B}/{A}/xl.avif");
        let html = [
            "<h1>Artist &amp; Co</h1><a rel='next'></a>".to_owned(),
            card(&src, " ", ""),
            card(&src, " Album ", "<a href='/coser/luna/'>Luna<br>Sun</a>"),
            card(&src, "Duplicate", ""),
            card(&other, "", "Second <b>Work</b>"),
        ]
        .concat();
        let data = run(265, html.as_bytes()).unwrap();
        let mut r = Reader(&data);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("Artist & Co"));
        assert_eq!(r.int(), Some(2));
        fields(
            &mut r,
            &[
                A,
                "Album",
                &format!("https:{src}"),
                "Luna Sun",
                "luna",
                "https://coserslove.com/coser/luna",
            ],
        );
        fields(&mut r, &[B, "Second Work", &other, "", "", ""]);
        r.finish().unwrap();
    }

    #[test]
    fn cards_reject_invalid_origins_ids_variants_and_suffixes() {
        let good = format!("https://img.coserslove.com/pic/{A}/{B}/lg.avif");
        let html = [
            good.replace("https:", "http:"),
            good.replace("img.", "other.img."),
            good.replace(A, "invalid"),
            good.replace(B, &B.to_uppercase()),
            good.replace("lg.", "sm."),
            format!("{good}?query"),
            format!("/pic/{A}/{B}/lg.avif"),
        ]
        .iter()
        .map(|src| card(src, "Invalid", ""))
        .collect::<String>();
        let data = run(265, html.as_bytes()).unwrap();
        let mut r = Reader(&data);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(0));
        r.finish().unwrap();
        let data = run(265, b"<a aria-label='Next page'></a>").unwrap();
        assert_eq!(Reader(&data).int(), Some(1));
    }

    #[test]
    fn album_metadata_preserves_locale_tags_author_and_related_order() {
        let src = format!("//img.coserslove.com/pic/{A}/{B}/lg.avif");
        let other = format!("https://img.coserslove.com/pic/{B}/{A}/md.avif");
        let current = card(&src, "Current", "");
        let related = card(&other, "Other", "");
        let data = meta(&format!(
            "<html lang='JA-jp'><title>Fallback - Site</title>
            <meta name='description' content=' A &amp; B '><h1>My <b>Album</b></h1>
            <a href='/coser/star/'>Star</a><a href='/tag/a/'>雷姆</a>
            <a href='/tag/a'>Duplicate</a><a href='/tag/b'> </a><a href='/tag/'>Empty</a>
            <a aria-label='Last page' href='/album/{A}/8/?lang=ja'></a>
            {related}{current}{related}"
        ));
        let mut r = Reader(&data);
        assert_eq!(r.int(), Some(8));
        fields(&mut r, &["My Album", &format!("https:{src}"), "ja"]);
        assert_eq!(r.int(), Some(1));
        fields(
            &mut r,
            &[
                "a",
                "雷姆",
                "Star",
                "star",
                "https://coserslove.com/coser/star",
                " A & B ",
            ],
        );
        assert_eq!(r.int(), Some(1));
        fields(&mut r, &[B, "Other", &other, "", "", ""]);
        r.finish().unwrap();
    }

    #[test]
    fn related_limit_counts_only_unique_other_albums() {
        let mut html = card(
            &format!("//img.coserslove.com/pic/{A}/{B}/lg.avif"),
            "Current",
            "",
        );
        for index in 0..26 {
            let id = format!("00000000-0000-0000-0000-{index:012}");
            let src = format!("//img.coserslove.com/pic/{id}/{B}/md.avif");
            html.push_str(&card(&src, "Related", "").repeat(2));
        }
        let data = meta(&html);
        let mut r = Reader(&data);
        assert_eq!(r.int(), Some(1));
        fields(
            &mut r,
            &[
                A,
                &format!("https://img.coserslove.com/pic/{A}/{B}/lg.avif"),
                "zh",
            ],
        );
        assert_eq!(r.int(), Some(0));
        fields(&mut r, &["", "", "", ""]);
        assert_eq!(r.int(), Some(24));
        for index in 0..24 {
            let id = format!("00000000-0000-0000-0000-{index:012}");
            let src = format!("https://img.coserslove.com/pic/{id}/{B}/md.avif");
            fields(&mut r, &[&id, "Related", &src, "", "", ""]);
        }
        r.finish().unwrap();
    }

    #[test]
    fn empty_album_and_document_title_fallback() {
        for (html, title) in [
            ("", A),
            ("<title>Example - Site</title><h1> </h1>", "Example"),
        ] {
            let data = meta(html);
            let mut r = Reader(&data);
            assert_eq!(r.int(), Some(1));
            fields(&mut r, &[title, "", "zh"]);
            assert_eq!(r.int(), Some(0));
            fields(&mut r, &["", "", "", ""]);
            assert_eq!(r.int(), Some(0));
            r.finish().unwrap();
        }
    }

    #[test]
    fn pagination_errors_do_not_silently_allow_partial_albums() {
        assert_eq!(meta("<a rel='next'></a>"), 0_i32.to_be_bytes());
        for href in [
            format!("/album/{B}/2"),
            format!("/album/{A}/0"),
            format!("https://evil.test/album/{A}/2"),
            format!("https://coserslove.com:443/album/{A}/2"),
        ] {
            assert_eq!(
                meta(&format!("<a aria-label='Last page' href='{href}'></a>")),
                (-1_i32).to_be_bytes()
            );
        }
    }

    #[test]
    fn album_link_returns_only_the_first_relative_album_identity() {
        for (html, id) in [
            (format!("<a href='/album/{A}/3/?q=1'>Album</a>"), A),
            (
                format!("<a href='/album/bad'></a><a href='/album/{A}'></a>"),
                "",
            ),
            (format!("<a href='{BASE}/album/{A}'></a>"), ""),
            (String::new(), ""),
        ] {
            let data = run(267, html.as_bytes()).unwrap();
            let mut r = Reader(&data);
            assert_eq!(r.text(), Some(id));
            r.finish().unwrap();
        }
    }
}
