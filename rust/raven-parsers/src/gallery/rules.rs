use crate::{put_int, put_text, sites::clean_text, wire::Reader, MAX_BYTES};
use regex::Regex;
use reqwest::Url;
use scraper::{Html, Selector};
use std::{collections::BTreeMap, sync::LazyLock};

const SELECTORS: [&str; 6] = ["item", "link", "thumb", "container", "image", "pager"];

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

pub(super) fn photo(input: &[u8]) -> Option<Vec<u8>> {
    static SIMPLE: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"^[a-zA-Z0-9_.#-]+(?: [a-zA-Z0-9_.#-]+){0,4}$").unwrap());
    // Packet.bytes adds a length prefix (always below 2 MiB). Raw JSON cannot start with NUL.
    let json = if input.first() == Some(&0) {
        let mut packet = Reader(input);
        let json = packet.text()?;
        packet.finish()?;
        json
    } else {
        std::str::from_utf8(input).ok()?
    };
    let mut fields: BTreeMap<String, String> = serde_json::from_str(json).ok()?;
    let host = fields.remove("host")?;
    let name = fields.remove("name")?;
    let search = fields.remove("search");
    if fields.remove("engine")? != "wordpress-photo-v1"
        || !valid_host(&host)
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
    for key in SELECTORS {
        let selector = fields.remove(key);
        if let Some(css) = &selector {
            if css.len() > 96 || !SIMPLE.is_match(css) {
                return None;
            }
            Selector::parse(css).ok()?;
        }
        put_text(&mut out, selector.as_deref().unwrap_or_default());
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

pub(super) fn blockquote(mut input: Reader<'_>) -> Option<Vec<u8>> {
    static SEP: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?i)<br\s*/?>|</p>|</li>|\r?\n").unwrap());
    let html = input.text()?;
    let base = Url::parse(input.text()?).ok()?;
    input.finish()?;
    let anchor = Selector::parse("a[href]").ok()?;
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
            .select(&anchor)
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
