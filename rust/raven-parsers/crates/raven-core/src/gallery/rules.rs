use crate::{dom::css, put_int, put_text, sites::clean_text, wire::Reader, MAX_BYTES};
use regex::Regex;
use reqwest::Url;
use scraper::{ElementRef, Html, Selector};
use std::{
    collections::{HashMap, HashSet},
    sync::LazyLock,
};

const SELECTORS: [&str; 6] = ["item", "link", "thumb", "container", "image", "pager"];
const MAX_RULE_BYTES: usize = 4096;

fn valid_path(path: &str) -> bool {
    path.len() <= 96
        && path.split('.').count() <= 5
        && path.split('.').all(|part| {
            !part.is_empty()
                && part
                    .bytes()
                    .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'_' | b'-'))
        })
}

// Mirror SiteOrigin.validatedOriginHost without URL normalization of signed input.
fn valid_host(host: &str) -> bool {
    let Some((_, suffix)) = host.rsplit_once('.') else {
        return false;
    };
    host.len() <= 253
        && suffix.bytes().all(|b| b.is_ascii_lowercase())
        && !matches!(suffix, "localhost" | "local" | "internal" | "lan" | "onion")
        && host.split('.').all(|label| {
            (1..=63).contains(&label.len())
                && !label.starts_with('-')
                && !label.ends_with('-')
                && label
                    .bytes()
                    .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-')
        })
}

fn valid_selector(css: &str) -> Option<Selector> {
    static SIMPLE: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"^[a-zA-Z0-9_.#-]+(?: [a-zA-Z0-9_.#-]+){0,4}$").unwrap());
    if css.len() > 96 || !SIMPLE.is_match(css) {
        return None;
    }
    Selector::parse(css).ok()
}

pub(super) fn photo(input: &[u8]) -> Option<Vec<u8>> {
    // Packet.bytes adds a length prefix (always below 2 MiB). Raw JSON cannot start with NUL.
    let json = if input.first() == Some(&0) {
        let mut packet = Reader(input);
        let json = packet.text()?;
        packet.finish()?;
        json
    } else {
        std::str::from_utf8(input).ok()?
    };
    if json.len() > MAX_RULE_BYTES {
        return None;
    }
    let mut fields: HashMap<String, String> = crate::wire::unique_object(json.as_bytes())?;
    let host = fields.remove("host")?;
    let name = fields.remove("name")?;
    let search = fields.remove("search");
    let is_json = match fields.remove("engine")?.as_str() {
        "wordpress-photo-v1" => false,
        "json-photo-v1" => true,
        _ => return None,
    };
    let dated = host == "everia.club";
    if !valid_host(&host)
        || dated && (is_json || search.is_some())
        || name.trim().is_empty()
        || name.encode_utf16().count() > 48
        || name.chars().any(char::is_control)
        || search.as_deref().is_some_and(|s| s != "s")
    {
        return None;
    }

    let mut out = Vec::new();
    put_text(&mut out, &host);
    put_text(&mut out, &name);
    put_int(&mut out, i32::from(search.is_some()));
    if is_json
        && !["item", "link", "container", "title"]
            .iter()
            .all(|key| fields.contains_key(*key))
    {
        return None;
    }
    for key in SELECTORS.into_iter().chain(is_json.then_some("title")) {
        let selector = fields.remove(key);
        if let Some(css) = &selector {
            if is_json {
                if !valid_path(css) {
                    return None;
                }
            } else {
                valid_selector(css)?;
            }
        }
        put_text(&mut out, selector.as_deref().unwrap_or_default());
    }
    if dated {
        // Keep the six-selector and JSON title layouts stable for existing hosts.
        put_text(&mut out, "");
        for key in ["archive", "contentPager"] {
            let selector = fields.remove(key);
            if let Some(css) = &selector {
                valid_selector(css)?;
            }
            put_text(&mut out, selector.as_deref().unwrap_or_default());
        }
    }
    fields.is_empty().then_some(out)
}

fn resolve(base: &Url, href: &str) -> Option<Url> {
    let href = href.trim();
    if href.is_empty() || href.starts_with('#') {
        return None;
    }
    let url = base.join(href).ok()?;
    (matches!(url.scheme(), "http" | "https")
        && url.username().is_empty()
        && url.password().is_none())
    .then_some(url)
}

fn rule_url(base: &Url, value: &str, media_host: Option<&str>) -> Option<Url> {
    if value.contains('\\') || value.trim().chars().any(char::is_control) {
        return None;
    }
    let mut url = resolve(base, value)?;
    if url.scheme() != "https" || url.port().is_some() {
        return None;
    }
    let host = url.host_str()?;
    let allowed = match media_host {
        None => host == base.host_str()?,
        Some("") => true,
        Some(domain) => {
            host == domain
                || host
                    .strip_suffix(domain)
                    .is_some_and(|prefix| prefix.ends_with('.'))
        }
    };
    if !allowed || !valid_host(host) {
        return None;
    }
    url.set_fragment(None);
    Some(url)
}

fn image_src(img: ElementRef<'_>, base: &Url, host: Option<&str>) -> Option<Url> {
    ["data-src", "data-lazy-src", "data-original", "src"]
        .into_iter()
        .find_map(|key| rule_url(base, img.attr(key)?, host))
}

fn album_url(node: ElementRef<'_>, base: &Url, host: &str, img: &Selector) -> Option<Url> {
    let anchor = std::iter::once(node)
        .chain(node.ancestors().filter_map(ElementRef::wrap))
        .find(|el| el.value().name() == "a");
    if let Some(url) = anchor.and_then(|a| rule_url(base, a.attr("href")?, Some(host))) {
        let path = url.path().to_ascii_lowercase();
        if node.value().name() == "a"
            || path.rsplit_once('.').is_some_and(|(_, ext)| {
                matches!(
                    ext,
                    "jpg" | "jpeg" | "png" | "webp" | "avif" | "gif" | "bmp"
                )
            })
        {
            return Some(url);
        }
    }
    let image = if img.matches(&node) {
        node
    } else {
        node.select(img).next()?
    };
    image_src(image, base, Some(host))
}

// Counted rows of length-prefixed strings. Bound expansion from repeated relative URLs.
fn rows<const N: usize>(
    out: &mut Vec<u8>,
    values: impl Iterator<Item = [String; N]>,
) -> Option<()> {
    let start = out.len();
    if start + 4 > MAX_BYTES {
        return None;
    }
    put_int(out, 0);
    let mut count = 0i32;
    for row in values {
        for field in row {
            if out.len() + 4 + field.len() > MAX_BYTES {
                return None;
            }
            put_text(out, &field);
        }
        count += 1;
    }
    out[start..start + 4].copy_from_slice(&count.to_be_bytes());
    Some(())
}

fn field<'a>(value: &'a serde_json::Value, path: &str) -> Option<&'a serde_json::Value> {
    if path.is_empty() {
        return None;
    }
    path.split('.')
        .try_fold(value, |node, part| node.as_object()?.get(part))
}

/// Data-only projections. No scripts, recursion, wildcard expansion or URL templates.
fn json_page(mode: i32, base: &Url, body: &str, mut input: Reader<'_>) -> Option<Vec<u8>> {
    let document: serde_json::Value = serde_json::from_str(body).ok()?;
    let root = input.text()?;
    let title = input.text()?;
    if !valid_path(root) || !valid_path(title) {
        return None;
    }
    let entries = field(&document, root)?.as_array()?;
    if entries.len() > 4096 {
        return None;
    }
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    if mode == 2 {
        let link = input.text()?;
        let thumb = input.text()?;
        let pager = input.text()?;
        input.finish()?;
        if !valid_path(link)
            || [thumb, pager]
                .iter()
                .any(|p| !p.is_empty() && !valid_path(p))
        {
            return None;
        }
        rows(
            &mut out,
            entries.iter().filter_map(|entry| {
                let href = rule_url(base, field(entry, link)?.as_str()?, None)?;
                let label = clean_text(field(entry, title)?.as_str()?);
                if label.is_empty() || !seen.insert(href.clone()) {
                    return None;
                }
                let cover = field(entry, thumb).and_then(|v| rule_url(base, v.as_str()?, None));
                Some([
                    href.into(),
                    label,
                    cover.map(String::from).unwrap_or_default(),
                ])
            }),
        )?;
        let pages = field(&document, pager)
            .and_then(|p| p.as_array())
            .map_or(&[][..], Vec::as_slice);
        if pages.len() > 4096 {
            return None;
        }
        rows(
            &mut out,
            pages
                .iter()
                .filter_map(|page| Some([rule_url(base, page.as_str()?, None)?.into()])),
        )?;
    } else {
        let image = input.text()?;
        input.finish()?;
        if !image.is_empty() && !valid_path(image) {
            return None;
        }
        put_text(
            &mut out,
            &field(&document, title)
                .and_then(|v| v.as_str())
                .map(clean_text)
                .unwrap_or_default(),
        );
        rows(
            &mut out,
            entries.iter().filter_map(|entry| {
                let src = if image.is_empty() {
                    entry
                } else {
                    field(entry, image)?
                };
                let url = rule_url(base, src.as_str()?, base.host_str())?;
                seen.insert(url.clone()).then(|| [url.into()])
            }),
        )?;
    }
    Some(out)
}

/// FEED returns (href, title, cover) rows followed by pager URLs. DETAIL returns image URLs.
pub(super) fn execute(mut input: Reader<'_>) -> Option<Vec<u8>> {
    let mode = input.int()?;
    let raw = input.text()?;
    let base = Url::parse(raw).ok()?;
    let authority = raw
        .strip_prefix("https://")?
        .split(['/', '?', '#'])
        .next()?;
    if authority.is_empty()
        || authority.contains('@')
        || !valid_host(base.host_str()?)
        || base.port().is_some()
        || !base.username().is_empty()
        || base.password().is_some()
        || raw.contains('\\')
        || raw.chars().any(|c| c.is_control() || c.is_whitespace())
    {
        return None;
    }
    let html = input.text()?;
    if matches!(mode, 2 | 3) {
        return json_page(mode, &base, html, input);
    }
    let root = valid_selector(input.text()?)?;
    let target = valid_selector(input.text()?)?;
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    match mode {
        0 => {
            let thumb = valid_selector(input.text()?)?;
            let pager = valid_selector(input.text()?)?;
            input.finish()?;
            let doc = super::wordpress::doc_for(html)?;
            rows(
                &mut out,
                doc.select(&root).filter_map(|card| {
                    let link = if target.matches(&card) {
                        card
                    } else {
                        card.select(&target).next()?
                    };
                    let href = rule_url(&base, link.attr("href")?, None)?;
                    let image = card.select(&thumb).next();
                    let text = crate::dom::rich_text(link)?;
                    let title = [
                        Some(text.as_str()),
                        link.attr("title"),
                        link.attr("aria-label"),
                        image.and_then(|i| i.attr("alt")),
                    ]
                    .into_iter()
                    .flatten()
                    .map(clean_text)
                    .find(|s| !s.is_empty())?;
                    if !seen.insert(href.clone()) {
                        return None;
                    }
                    let cover = image.and_then(|i| image_src(i, &base, None));
                    Some([
                        href.into(),
                        title,
                        cover.map(String::from).unwrap_or_default(),
                    ])
                }),
            )?;
            rows(
                &mut out,
                doc.select(&pager)
                    .filter_map(|a| Some([rule_url(&base, a.attr("href")?, None)?.into()])),
            )?;
        }
        1 => {
            let host = input.text()?;
            input.finish()?;
            if !host.is_empty() && !valid_host(host) {
                return None;
            }
            let doc = super::wordpress::doc_for(html)?;
            let img = css!("img");
            rows(
                &mut out,
                doc.select(&root)
                    .flat_map(|el| el.select(&target))
                    .filter_map(|node| {
                        let url = album_url(node, &base, host, img)?;
                        seen.insert(url.clone()).then(|| [url.into()])
                    }),
            )?;
        }
        _ => return None,
    }
    Some(out)
}

pub(super) fn blockquote(mut input: Reader<'_>) -> Option<Vec<u8>> {
    static SEP: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?i)<br\s*/?>|</p>|</li>|\r?\n").unwrap());
    let html = input.text()?;
    let base = Url::parse(input.text()?).ok()?;
    input.finish()?;
    let anchor = css!("a[href]");
    let mut out = Vec::new();
    for line in SEP.split(html).filter(|line| !line.trim().is_empty()) {
        let fragment = Html::parse_fragment(line);
        let text = clean_text(&fragment.root_element().text().collect::<String>());
        let Some((key, value)) = text.split_once([':', '：']) else {
            continue;
        };
        let value = value.trim();
        if value.is_empty() {
            continue;
        }
        let role = match key.trim().to_ascii_lowercase().as_str() {
            "cosplayer" => "cosplayer",
            "character" => "character",
            "appear in" | "appearin" | "series" => "series",
            "file size" | "filesize" => "file",
            _ => continue,
        };
        let url = fragment
            .select(anchor)
            .next()
            .and_then(|a| resolve(&base, a.attr("href")?));
        for field in [role, value, url.as_ref().map_or("", Url::as_str)] {
            if out.len() + 4 + field.len() > MAX_BYTES {
                return None;
            }
            put_text(&mut out, field);
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    const RULE: &str = r#"{"engine":"wordpress-photo-v1","host":"photos.example","name":"Photo"}"#;

    const BASE: &str = "https://photos.example/archive/";
    const FEED: [&str; 4] = ["div.changed", "h2 a", "img.cover", "a.next"];
    const DETAIL: [&str; 3] = ["section.album", "img.photo", "photos.example"];

    fn request(mode: i32, base: &str, html: &str, fields: &[&str]) -> Vec<u8> {
        let mut packet = Vec::new();
        put_int(&mut packet, mode);
        for value in [base, html].iter().chain(fields) {
            put_text(&mut packet, value);
        }
        packet
    }

    #[test]
    fn dated_archive_overrides_are_bounded_and_bound_to_the_template() {
        let json = r#"{"engine":"wordpress-photo-v1","host":"everia.club","name":"Everia","archive":"main.list","contentPager":"div.pages a"}"#;
        let frame = photo(json.as_bytes()).unwrap();
        let mut r = Reader(&frame);
        assert_eq!(r.text(), Some("everia.club"));
        assert_eq!(r.text(), Some("Everia"));
        assert_eq!(r.int(), Some(0));
        for _ in SELECTORS {
            assert_eq!(r.text(), Some(""));
        }
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.text(), Some("main.list"));
        assert_eq!(r.text(), Some("div.pages a"));
        r.finish().unwrap();
        for invalid in [
            json.replace("everia.club", "photos.example"),
            json.replace("main.list", "main a b c d e"),
            json.replace("div.pages a", "//foreign.example"),
            json.replace("div.pages a", "a[href]"),
            json.replace('}', r#","search":"s"}"#),
            json.replace('}', r#","mediaHost":"foreign.example"}"#),
            json.replace('}', r#","\u0061rchive":"main"}"#),
            format!("{}{}", RULE, " ".repeat(4097 - RULE.len())),
        ] {
            assert!(photo(invalid.as_bytes()).is_none(), "{invalid}");
        }
        assert!(photo(format!("{}{}", RULE, " ".repeat(4096 - RULE.len())).as_bytes()).is_some());
    }

    #[test]
    fn json_paths_are_bounded_and_data_only() {
        let rule = r#"{"engine":"json-photo-v1","host":"photos.example","name":"Photo","item":"data.items","link":"url","title":"title","container":"images"}"#;
        assert!(photo(rule.as_bytes()).is_some());
        for path in ["a.b.c.d.e.f", "a..b", "a[*]", "$", "/", ""] {
            assert!(photo(rule.replace("data.items", path).as_bytes()).is_none());
        }
        let detail = r#"{"title":" Test ","images":["/a.jpg","/a.jpg","//evil.example/b.jpg","http://photos.example/c"]}"#;
        let bytes = execute(Reader(&request(3, BASE, detail, &["images", "title", ""]))).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some("Test"));
        assert_eq!(r.strings().unwrap(), ["https://photos.example/a.jpg"]);
        r.finish().unwrap();
        assert!(execute(Reader(&request(3, BASE, "{}", &["images", "title", ""]))).is_none());
    }

    #[test]
    fn feed_resolves_cards_and_pagers_in_document_order() {
        let html = r#"
            <article><h2><a href="/ignored">Other</a></h2></article>
            <div class=changed><h2><a href="../1.html"> One &amp; <b>Two</b></a></h2>
              <img class=cover data-src="covers/a.jpg" src="placeholder"></div>
            <div class=changed><h2><a href="/1.html#top">Duplicate</a></h2></div>
            <div class=changed><h2><a href="2.html"></a></h2>
              <img class=cover alt="Second" src="//other.example/b.jpg"></div>
            <div class=changed><h2><a href="//other.example/">Foreign</a></h2></div>
            <a class=next href="page/2"></a><a class=next href="/archive/page/4"></a>
            <a class=next href="http://photos.example/page/5"></a>
            <a class=next href="//evil.example/page/6"></a>"#;
        let out = crate::gallery::run(264, &request(0, BASE, html, &FEED)).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(2));
        for value in [
            "https://photos.example/1.html",
            "One & Two",
            "https://photos.example/archive/covers/a.jpg",
            "https://photos.example/archive/2.html",
            "Second",
            "",
        ] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(
            r.strings().unwrap(),
            [
                "https://photos.example/archive/page/2",
                "https://photos.example/archive/page/4"
            ]
        );
        r.finish().unwrap();
        assert_eq!(
            crate::gallery::run(264, &request(0, BASE, "", &FEED)),
            Some(vec![0; 8])
        );
    }

    #[test]
    fn detail_prefers_full_size_and_checks_domain_boundaries() {
        let html = r#"<img class=photo src="outside.jpg"><section class=album>
            <a href="../full.JPG?v=1"><img class=photo src="data:image/png,0"></a>
            <img class=photo data-src="data:," data-lazy-src="//img.photos.example/b.jpg">
            <img class=photo data-original="/full.JPG?v=1" src="thumb.jpg">
            <img class=photo src="https://badphotos.example/c.jpg">
            <img class=photo src="https://photos.example.evil.example/c.jpg">
            <img class=photo src="https://user@photos.example/c.jpg">
            <img class=photo src="http://photos.example/c.jpg">
            <img class=photo src="data:,"><img src="ignore.jpg">
            </section><section class=album><img class=photo data-original="c.jpg"></section>"#;
        let out = crate::gallery::run(264, &request(1, BASE, html, &DETAIL)).unwrap();
        let mut r = Reader(&out);
        assert_eq!(
            r.strings().unwrap(),
            [
                "https://photos.example/full.JPG?v=1",
                "https://img.photos.example/b.jpg",
                "https://photos.example/archive/c.jpg"
            ]
        );
        r.finish().unwrap();
        let packet = request(
            1,
            BASE,
            "<main><a href='//cdn.example/full.webp'></a></main>",
            &["main", "a", ""],
        );
        let out = crate::gallery::run(264, &packet).unwrap();
        assert_eq!(
            Reader(&out).strings().unwrap(),
            ["https://cdn.example/full.webp"]
        );
    }

    #[test]
    fn execution_rejects_invalid_frames_origins_and_selectors() {
        for base in [
            "invalid",
            "https:///photos.example",
            "https://@photos.example",
            "http://photos.example",
            "https://user@photos.example",
            "https://photos.example:8443",
        ] {
            assert!(execute(Reader(&request(0, base, "", &FEED))).is_none());
        }
        assert!(execute(Reader(&request(2, BASE, "", &DETAIL))).is_none());
        for (mode, fields) in [(0, FEED.as_slice()), (1, DETAIL.as_slice())] {
            let packet = request(mode, BASE, "", fields);
            for len in 0..packet.len() {
                assert!(execute(Reader(&packet[..len])).is_none());
            }
            let mut trailing = packet;
            trailing.push(0);
            assert!(execute(Reader(&trailing)).is_none());
            assert!(execute(Reader(&request(
                mode,
                BASE,
                "<base href='https://evil.example/'>",
                fields
            )))
            .is_none());
            for index in 0..fields.len() {
                let mut bad = fields.to_vec();
                bad[index] = ":matches(.*)";
                assert!(execute(Reader(&request(mode, BASE, "", &bad))).is_none());
            }
        }
    }

    #[test]
    fn photo_frame_preserves_order_and_packet_bytes() {
        let json = r##"{"engine":"wordpress-photo-v1","host":"4k.photos.example","name":"图集",
            "search":"s","pager":"a.next","image":"img","container":"#main .post",
            "thumb":"img.cover","link":"a","item":"div.changed"}"##;
        let mut packet = Vec::new();
        put_text(&mut packet, json);
        let frame = photo(json.as_bytes()).unwrap();
        assert_eq!(photo(&packet), Some(frame.clone()));
        packet.push(0);
        assert!(photo(&packet).is_none());
        let mut r = Reader(&frame);
        assert_eq!(r.text(), Some("4k.photos.example"));
        assert_eq!(r.text(), Some("图集"));
        assert_eq!(r.int(), Some(1));
        for css in [
            "div.changed",
            "a",
            "img.cover",
            "#main .post",
            "img",
            "a.next",
        ] {
            assert_eq!(r.text(), Some(css));
        }
        r.finish().unwrap();

        let frame = photo(RULE.as_bytes()).unwrap();
        let mut r = Reader(&frame);
        assert_eq!(r.text(), Some("photos.example"));
        assert_eq!(r.text(), Some("Photo"));
        assert_eq!(r.int(), Some(0));
        for _ in SELECTORS {
            assert_eq!(r.text(), Some(""));
        }
        r.finish().unwrap();
    }

    #[test]
    fn rejects_invalid_encoding_schema_and_names() {
        let mut invalid = RULE.as_bytes().to_vec();
        invalid[RULE.find("Photo").unwrap()] = 0xff;
        assert!(photo(&invalid).is_none());
        for json in [
            "[]",
            "null",
            "{}",
            "{",
            r#"{"engine":"wordpress-photo-v1"}"#,
        ] {
            assert!(photo(json.as_bytes()).is_none());
        }
        for bad in [
            RULE.replace("wordpress-photo-v1", "wordpress-photo-v2"),
            RULE.replace("Photo", "  "),
            RULE.replace("Photo", r"bad\u0085name"),
            RULE.replace("Photo", r"bad\nname"),
            RULE.replace("Photo", &"x".repeat(49)),
            RULE.replace("Photo", &"😀".repeat(25)),
            RULE.replace('}', r#","other":"x"}"#),
            RULE.replace('}', r#","item":null}"#),
            RULE.replace('}', r#","search":true}"#),
            RULE.replace('}', r#","search":"q"}"#),
        ] {
            assert!(photo(bad.as_bytes()).is_none(), "{bad}");
        }
    }

    #[test]
    fn rejects_noncanonical_and_reserved_origins() {
        for host in [
            "Photos.example",
            "https://photos.example",
            "photos.example:443",
            "photos.example/",
            "user@photos.example",
            "photos.example?x",
            "photos.example#x",
            "photos.example ",
            "photos..example",
            "-photos.example",
            "photos-.example",
            "photos.example.",
            "photos",
            "127.0.0.1",
            "photos.localhost",
            "photos.local",
            "photos.internal",
            "photos.lan",
            "photos.onion",
            "photos_1.example",
        ] {
            assert!(
                photo(RULE.replace("photos.example", host).as_bytes()).is_none(),
                "{host}"
            );
        }
        assert!(!valid_host(&format!("{}.example", "a".repeat(64))));
        assert!(!valid_host(&["a".repeat(63).as_str(); 4].join(".")));
    }

    #[test]
    fn selectors_require_simple_grammar_and_valid_css() {
        let mut rule: serde_json::Value = serde_json::from_str(RULE).unwrap();
        for key in SELECTORS {
            for css in [
                "",
                ":matches(.*)",
                "a  b",
                "a b c d e f",
                "a.",
                "#",
                "a>b",
                &"a".repeat(97),
            ] {
                rule[key] = css.into();
                assert!(photo(rule.to_string().as_bytes()).is_none(), "{key} {css}");
            }
            rule[key] = "a b c d e".into();
        }
        assert!(photo(rule.to_string().as_bytes()).is_some());
    }

    #[test]
    fn quote_keeps_order_normalizes_labels_and_resolves_first_link() {
        let mut packet = Vec::new();
        put_text(
            &mut packet,
            r#"<p><strong>Cosplayer: <a href="../category/machi/">Machi馬吉</a></strong><br />
            Character： Cyrene&nbsp; &amp; Star</p><li>Appear In: <a href="/tag/rail/">Honkai:Star Rail</a></li>
            File Size: 420MB
            Series: <a href="//example.org/a b">A</a> <a href="/b">B</a><BR>Photos: 3
            CHARACTER: <a href="javascript:void(0)">Sample</a><br>Series: "#,
        );
        put_text(&mut packet, "https://cosplaytele.com/article/");
        let frame = blockquote(Reader(&packet)).unwrap();
        let mut r = Reader(&frame);
        for field in [
            "cosplayer",
            "Machi馬吉",
            "https://cosplaytele.com/category/machi/",
            "character",
            "Cyrene & Star",
            "",
            "series",
            "Honkai:Star Rail",
            "https://cosplaytele.com/tag/rail/",
            "file",
            "420MB",
            "",
            "series",
            "A B",
            "https://example.org/a%20b",
            "character",
            "Sample",
            "",
        ] {
            assert_eq!(r.text(), Some(field));
        }
        r.finish().unwrap();
        packet.push(0);
        assert!(blockquote(Reader(&packet)).is_none());
    }
}
