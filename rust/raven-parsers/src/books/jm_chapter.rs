//! Project the public chapter document in one pass. All image URLs are still
//! untrusted: the host validates the origin and chapter before using them.
use super::*;
use crate::dom::document;
use scraper::{ElementRef, Selector};

static DECLARATION: LazyLock<Regex> = LazyLock::new(|| {
    // Each candidate ends at its own semicolon. A declaration must start at
    // a statement boundary, and opening and closing quotes must match.
    Regex::new(r#"(?:\A|[\r\n])\s*(?:var|let|const)\s+(aid|speed|scramble_id)\s*=\s*(?:"([0-9]*)"|'([0-9]*)'|([0-9]*))\s*;\z"#).unwrap()
});

pub(super) fn parse(input: &[u8]) -> Option<Vec<u8>> {
    // A negative prefix cannot collide with the legacy UTF-8 chapter input.
    // Return raw notice links for the host's same-origin ComicUrl policy.
    if let Some(packet) = input.strip_prefix(&(-1i32).to_be_bytes()) {
        let mut r = Reader(packet);
        let doc = document(r.text()?)?;
        r.finish()?;
        let mut out = Vec::new();
        if doc
            .select(&Selector::parse(r#"img[id^="album_photo" i]"#).ok()?)
            .next()
            .is_none()
        {
            for link in doc.select(&Selector::parse(".scramble-page.thewayhome a[href]").ok()?) {
                put_text(&mut out, link.attr("href")?);
            }
        }
        return Some(out);
    }
    let packet = input.strip_prefix(&(-2i32).to_be_bytes());
    let html = if let Some(bytes) = packet {
        let mut r = Reader(bytes);
        let html = r.text()?;
        r.finish()?;
        html
    } else {
        std::str::from_utf8(input).ok()?
    };
    let doc = document(html)?;
    let title = doc
        .select(&Selector::parse(r#"h1[class~="pull-left" i]"#).ok()?)
        .next()
        .map_or_else(|| Some(String::new()), inline_text)?;
    let title = catalog::clean(&title);
    let images = Selector::parse(r#"img[id^="album_photo" i]"#).ok()?;

    let mut aid = None;
    let mut speed = false;
    let mut display_id = "";
    for script in doc.select(&Selector::parse("script:not([src])").ok()?) {
        for text in script.text() {
            for statement in text.split_inclusive(';') {
                let Some(m) = DECLARATION.captures(statement) else {
                    continue;
                };
                let value = m.get(2).or_else(|| m.get(3)).or_else(|| m.get(4))?.as_str();
                match &m[1] {
                    "aid" => aid = Some(value),
                    "speed" => speed = value == "1",
                    "scramble_id" => display_id = value,
                    _ => return None,
                }
            }
        }
    }
    let mut out = Vec::new();
    put_text(&mut out, &title);
    put_int(&mut out, aid.is_some().into());
    if let Some(id) = aid {
        put_text(&mut out, id);
    }
    put_int(&mut out, speed.into());
    put_text(&mut out, display_id);
    // Keep document order, including conflicting rows. The host validates each
    // source and its display parameters before comparing canonical pages.
    for img in doc.select(&images) {
        let parent = img.parent().and_then(ElementRef::wrap).filter(|el| {
            el.attr("class").is_some_and(|name| {
                name.split_ascii_whitespace()
                    .any(|s| s.eq_ignore_ascii_case("scramble-page"))
            })
        });
        let index = img.attr("data-page").unwrap_or_default();
        if packet.is_some() {
            put_text(&mut out, index);
        } else {
            put_int(&mut out, index.parse().unwrap_or(-1));
        }
        put_text(&mut out, img.attr("data-original").unwrap_or_default());
        let container = parent.map(|p| p.attr("id").unwrap_or_default());
        put_int(&mut out, container.is_some().into());
        if let Some(id) = container {
            put_text(&mut out, id);
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reader_uses_last_inline_declarations_and_preserves_image_metadata() {
        let html = r#"<h1 class="pull-left"><b>书名</b> 第１话</h1>
          <script>var aid=1;let aid='72'; const speed="1";
            var scramble_id=123;
            var aid="99'; fn(var aid=8; </script>
          <script src="/app.js">var aid=9;</script>
          <div class="extra scramble-page" id="02.gif"><img id="album_photo_1" data-page="1" data-original="/02.gif?a=1&amp;b=2"></div>
          <img id="album_photo_0" data-page="0" data-original="/01.jpg">
          <img id="album_photo_0" data-page="0" data-original="/01.jpg">"#;
        let out = parse(html.as_bytes()).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.text(), Some("书名 第１话"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("72"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("123"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("/02.gif?a=1&b=2"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("02.gif"));
        for _ in 0..2 {
            assert_eq!(r.int(), Some(0));
            assert_eq!(r.text(), Some("/01.jpg"));
            assert_eq!(r.int(), Some(0));
        }
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn notice_links_require_an_empty_reader_and_preserve_origin_for_host_checks() {
        let read = |html: &str| {
            let mut input = (-1i32).to_be_bytes().to_vec();
            put_text(&mut input, html);
            parse(&input).unwrap()
        };
        let html = "<a href='/payment'>unrelated</a><div class='scramble-page thewayhome'>
            <a href='https://other.invalid/payment'></a><span><a href='/payment?from=reader'></a></span></div>";
        let bytes = read(html);
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some("https://other.invalid/payment"));
        assert_eq!(r.text(), Some("/payment?from=reader"));
        r.finish().unwrap();
        assert!(read(&format!("{html}<img id=album_photo_0>")).is_empty());
        assert!(read("<a href='/payment'></a>").is_empty());
    }

    fn reader(html: &str) -> Vec<u8> {
        let mut input = (-2i32).to_be_bytes().to_vec();
        put_text(&mut input, html);
        parse(&input).unwrap()
    }

    #[test]
    fn duplicate_and_gapped_indices_keep_all_candidates_for_host_validation() {
        let mut html = String::from("<h1 class='pull-left'>Title</h1>");
        let rows = [("0", "a"), ("0", "a"), ("0", "b"), ("2", "c")];
        for (index, src) in rows {
            html.push_str(&format!(
                "<img id=album_photo_0 data-page='{index}' data-original='{src}'>"
            ));
        }
        let bytes = reader(&html);
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some("Title"));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some(""));
        for (index, src) in rows {
            assert_eq!(r.text(), Some(index));
            assert_eq!(r.text(), Some(src));
            assert_eq!(r.int(), Some(0));
        }
        r.finish().unwrap();
    }

    #[test]
    fn empty_reader_and_malformed_rows_are_distinguishable() {
        assert_eq!(reader(""), vec![0; 16]);
        let bytes = reader("<img id=album_photo_0><img id=album_photo_1 data-page=bad>");
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some(""));
        for index in ["", "bad"] {
            assert_eq!(r.text(), Some(index));
            assert_eq!(r.text(), Some(""));
            assert_eq!(r.int(), Some(0));
        }
        r.finish().unwrap();
    }
}
