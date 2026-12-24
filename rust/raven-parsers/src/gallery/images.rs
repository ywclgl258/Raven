use crate::{put_int, put_text, wire::Reader, MAX_BYTES};
use regex::Regex;
use std::{collections::HashSet, sync::LazyLock};

fn score(descriptor: &str) -> f64 {
    static SIZE: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"^([0-9]+)[wW]$|^([0-9]+(?:\.[0-9]+)?)[xX]$").unwrap());
    let Some(size) = SIZE.captures(descriptor) else {
        return 1.;
    };
    if let Some(width) = size.get(1) {
        width.as_str().parse().unwrap_or(1.)
    } else {
        size[2].parse::<f64>().unwrap_or(0.001) * 1000.
    }
}

/// Rank raw candidates, keeping equal sizes stable. The caller resolves URLs and
/// may reject an invalid higher-ranked candidate without losing the next one.
pub(super) fn ranked_srcset(source: &str) -> Option<Vec<(&str, f64)>> {
    // Embedded image groups are decoded by Frame.imageSources with a 65536-row limit.
    rank(source, 65536)
}

fn whitespace(c: char) -> bool {
    // Kotlin Char.isWhitespace combines Java isWhitespace and isSpaceChar.
    (c.is_whitespace() && c != '\u{85}') || matches!(c, '\u{1c}'..='\u{1f}')
}

fn rank(mut source: &str, limit: usize) -> Option<Vec<(&str, f64)>> {
    let mut urls = Vec::new();
    loop {
        source = source.trim_start_matches(|c: char| c == ',' || whitespace(c));
        if source.is_empty() {
            break;
        }
        let end = source.find(whitespace).unwrap_or(source.len());
        let (token, tail) = source.split_at(end);
        source = tail;
        let (url, weight) = if token.ends_with(',') {
            (token.trim_end_matches(','), 1.)
        } else {
            let (descriptor, rest) = source.split_once(',').unwrap_or((source, ""));
            source = rest;
            (token, score(descriptor.trim_matches(whitespace)))
        };
        if urls.len() == limit {
            return None;
        }
        urls.push((url, weight));
    }
    urls.sort_by(|a, b| b.1.total_cmp(&a.1));
    Some(urls)
}

pub(super) fn srcset(source: &str) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    for (url, _) in rank(source, crate::MAX_TEXT)? {
        put_text(&mut out, url);
    }
    Some(out)
}

// Match JsExtractor's JS escapes, including UTF-16 surrogate pairs. Invalid
// hex escapes retain their backslash, unknown escapes drop it.
fn unescape(raw: &str) -> String {
    if !raw.contains('\\') {
        return raw.to_owned();
    }
    let mut out = Vec::with_capacity(raw.len());
    let mut chars = raw.chars();
    while let Some(mut c) = chars.next() {
        if c == '\\' {
            c = match chars.next() {
                Some(kind @ ('x' | 'u')) => {
                    let len = if kind == 'x' { 2 } else { 4 };
                    let mut tail = chars.as_str();
                    if let Some(hex) = tail
                        .get(..len)
                        .filter(|s| s.bytes().all(|b| b.is_ascii_hexdigit()))
                    {
                        if let Ok(unit) = u16::from_str_radix(hex, 16) {
                            out.push(unit);
                            tail = &tail[len..];
                            chars = tail.chars();
                            continue;
                        }
                    }
                    out.push(b'\\' as u16);
                    kind
                }
                Some('n') => '\n',
                Some('r') => '\r',
                Some('t') => '\t',
                Some('b') => '\x08',
                Some('f') => '\x0c',
                Some(other) => other,
                None => '\\',
            };
        }
        out.extend_from_slice(c.encode_utf16(&mut [0; 2]));
    }
    String::from_utf16_lossy(&out)
}

fn flight(mut source: &str) -> String {
    let mut parts = String::new();
    while let Some((_, tail)) = source.split_once("self.__next_f.push([1,") {
        source = tail.trim_start();
        let Some(body) = source.strip_prefix('"') else {
            continue;
        };
        let mut bytes = body.bytes().enumerate();
        while let Some((i, b)) = bytes.next() {
            match b {
                b'\\' => {
                    bytes.next();
                }
                b'"' => {
                    parts.push_str(&unescape(&body[..i]));
                    break;
                }
                _ => {}
            }
        }
        source = &body[body.len() - bytes.len()..];
    }
    parts
}

fn array<'a>(mut source: &'a str, key: &str) -> Option<&'a str> {
    while let Some((_, tail)) = source.split_once(key) {
        source = tail.trim_start_matches(|c: char| c == ':' || c.is_whitespace());
        let Some(body) = source.strip_prefix('[') else {
            continue;
        };
        let mut depth = 1;
        for (i, b) in body.bytes().enumerate() {
            match b {
                b'[' => depth += 1,
                b']' if depth == 1 => return Some(&body[..i]),
                b']' => depth -= 1,
                _ => {}
            }
        }
        return None;
    }
    None
}

pub(super) fn epic_uuids(source: &str) -> Option<Vec<u8>> {
    const UUID: &str = r"[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}";
    static ID: LazyLock<Regex> = LazyLock::new(|| Regex::new(&format!("(?i){UUID}")).unwrap());
    static URL: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(&format!(
            r"(?i)https?://static\.galleryepic\.xyz/image/{UUID}"
        ))
        .unwrap()
    });
    let decoded = flight(source);
    let images = array(&decoded, "\"images\"")
        .or_else(|| array(source, "\\\"images\\\""))
        .or_else(|| array(source, "\"images\""));
    let (pattern, text) = images.map_or((&*URL, source), |body| (&*ID, body));
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for item in pattern.find_iter(text) {
        let id = item.as_str().rsplit('/').next()?.to_ascii_lowercase();
        if !seen.contains(&id) {
            put_text(&mut out, &id);
            seen.insert(id);
        }
    }
    // A stray closing delimiter without an image payload is malformed Flight.
    if images.is_none() && out.is_empty() && decoded.trim_start().starts_with(']') {
        return None;
    }
    Some(out)
}

pub(super) fn coswives(source: &str) -> Option<Vec<u8>> {
    use crate::dom::balanced;
    static IMAGE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r#""((?:\\.|[^"\\])*)""#).unwrap());
    let decoded = flight(source);
    let raw;
    let body = if let Some(array) = decoded
        .split_once("\"imagesArray\"")
        .and_then(|(_, tail)| balanced(tail, b'[', b']'))
    {
        array
    } else {
        let tail = source.split_once("imagesArray")?.1;
        let tail = &tail[tail.find('[')?..];
        // Raw HTML can contain escaped delimiters as well as escaped URL data.
        raw = unescape(balanced(tail, b'[', b']').unwrap_or(tail));
        balanced(&raw, b'[', b']')?
    };
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for capture in IMAGE.captures_iter(body) {
        let image = unescape(&capture[1]);
        if !image.is_empty() && !seen.contains(&image) {
            put_text(&mut out, &image);
            seen.insert(image);
        }
    }
    (!out.is_empty() || body[1..body.len() - 1].trim().is_empty()).then_some(out)
}

pub(super) fn page_table(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    // A negative header carries the starting content page of a continuation.
    // Positive counts keep the original complete-table request format.
    let (first, mut index, first_offset) = if r.0.first().is_some_and(|b| *b >= 128) {
        let first = r.int()?.checked_neg()?;
        let index = r.int()?;
        let offset = r.int()?;
        if index < offset || offset < 0 || index < first - 1 {
            return None;
        }
        (first, index, offset)
    } else {
        (1, 0, 0)
    };
    let page_count = r.count()?;
    if page_count == 0 {
        return None;
    }
    for row in 0..page_count {
        let page = first.checked_add(row as i32)?;
        let start = if row == 0 { first_offset } else { 0 };
        let count = usize::try_from(r.int()?).ok()?;
        let url = r.text()?;
        // Validate the expansion before iterating untrusted remote page counts.
        if count == 0 || count > (MAX_BYTES - out.len()) / (url.len() + 45) {
            return None;
        }
        for i in 0..count {
            let offset = start.checked_add(i as i32)?;
            index = index.checked_add(1)?;
            put_int(&mut out, page);
            put_int(&mut out, offset);
            put_text(&mut out, &format!("{url}#{index}-{page}-{offset}"));
        }
    }
    r.finish()?;
    Some(out)
}

pub(super) fn decode_page(fragment: &str) -> Option<Vec<u8>> {
    // Flat indices are one-based. Zero alone declines the entire fragment.
    Some(page_coordinates(fragment).unwrap_or_else(|| vec![0; 4]))
}

fn page_coordinates(fragment: &str) -> Option<Vec<u8>> {
    let mut parts = fragment.split('-');
    let mut out = Vec::new();
    for minimum in [1, 1, 0] {
        let token = parts.next()?;
        if !token.bytes().all(|b| b.is_ascii_digit()) {
            return None;
        }
        let value = token.parse::<i32>().ok()?;
        if value < minimum {
            return None;
        }
        put_int(&mut out, value);
    }
    parts.next().is_none().then_some(out)
}

fn non_content(host: &str, path: &str, blocked: &[&str]) -> bool {
    static AD: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(concat!(
        r"(?i)\.(?:svg|ico)(?:$|[?#])|",
        r"(?:^|/)(?:wp-includes|themes|plugins|emoji|smilies|favicon|ads|advert|banner|banners)/|",
        r"(?:^|[/_.-])(?:site-logo|favicon|spacer|blank|pixel|1x1|doubleclick|adsense)(?:[/_.-]|\.[a-z0-9]+$)|",
        r"(?:^|/)(?:logo|avatar|banner|icon)(?:[_-](?:author|site|ad|ads|small|thumb|header|footer|\d+))*\.[a-z0-9]+$"
    )).unwrap()
    });
    let host = host.trim_end_matches('.').to_ascii_lowercase();
    blocked
        .iter()
        .any(|name| host == *name || host.strip_suffix(name).is_some_and(|p| p.ends_with('.')))
        || AD.is_match(path)
}

/// Each group is a single DOM element with candidates in source-priority order.
/// Duplicate originals suppress the group; a duplicate is never replaced by a
/// lower-priority thumbnail.
pub(super) fn dom_selection(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let allowed_count = r.count()?;
    if allowed_count > 64 {
        return None;
    }
    let allowed = (0..allowed_count)
        .map(|_| r.text().map(str::to_ascii_lowercase))
        .collect::<Option<Vec<_>>>()?;
    let blocked = r.strings()?;
    if blocked.len() > 64 {
        return None;
    }
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for _ in 0..r.count()? {
        let mut choice = None;
        for position in 0..r.count()? {
            let url = r.text()?;
            if url.is_empty() {
                continue;
            }
            let host = r.text()?;
            let path = r.text()?;
            if choice.is_some() || non_content(host, path, &blocked) {
                continue;
            }
            if !allowed.is_empty() {
                let lower = url.to_ascii_lowercase();
                if !allowed.iter().any(|part| lower.contains(part)) {
                    continue;
                }
            }
            choice = Some(if seen.insert(url) {
                position as i32
            } else {
                -1
            });
        }
        put_int(&mut out, choice.unwrap_or(-1));
    }
    r.finish()?;
    Some(out)
}

#[cfg(test)]
mod tests {
    use crate::{gallery::run, wire::Reader};

    #[test]
    fn gallery_selection_omits_bad_hosts_ads_and_duplicate_groups() {
        use crate::{put_int, put_text};
        let mut body = Vec::new();
        put_int(&mut body, 1);
        put_text(&mut body, "/Uploads/");
        put_int(&mut body, 1);
        put_text(&mut body, "gravatar.com");
        put_int(&mut body, 3);
        for row in [
            vec!["/a.jpg", "/uploads/pixel.png", "/uploads/1.jpg"],
            vec!["/uploads/1.jpg", "/uploads/1-small.jpg"],
            vec![
                "/uploads/icon_32.jpg",
                "/uploads/x.svg",
                "/uploads/blocked.jpg",
            ],
        ] {
            put_int(&mut body, row.len() as i32);
            for path in row {
                let host = if path.ends_with("blocked.jpg") {
                    "a.gravatar.com."
                } else {
                    "test.invalid"
                };
                put_text(&mut body, &format!("https://{host}{path}"));
                put_text(&mut body, host);
                put_text(&mut body, path);
            }
        }
        let bytes = run(218, &body).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!([r.int(), r.int(), r.int()], [Some(2), Some(-1), Some(-1)]);
        body.pop();
        assert!(run(218, &body).is_none());
    }

    #[test]
    fn js_escapes_include_hex_unknown_controls_and_surrogates() {
        assert_eq!(
            super::unescape(r#"\\\"\'\/\n\r\t\b\f\z\x41\uD83D\uDE00"#),
            "\\\"'/\n\r\t\x08\x0czA😀"
        );
        assert_eq!(super::unescape(r"\xZZ\u12"), r"\xZZ\u12");
    }

    #[test]
    fn epic_reads_js_escaped_chunks_without_promoting_unrelated_ids() {
        let id = "abcdabcd-1111-2222-3333-abcdabcdabcd";
        let raw = r#"self.__next_f.push([1,"\'\x22ima"])self.__next_f.push([1,"ges\x22:\x5b\"\x61bcdabcd-1111-2222-3333-abcdabcdabcd\"\x5d"])"#;
        assert_eq!(result(208, raw), [id]);
        assert!(result(208, &format!(r#"self.__next_f.push([1,"\x41{id}"])"#)).is_empty());
    }

    #[test]
    fn coswives_decodes_raw_and_flight_layers_before_deduplication() {
        for source in [
            r#"imagesArray=[\"a\\x2fb]\",\"a/b]\", \"c\"]"#,
            r#"imagesArray=["a\/b]","a/b]", "c",]"#,
            r#"self.__next_f.push([1,"\x22imagesArray\x22:[\"a\\u002fb]\",\"a/b]\",\"c\"]"])"#,
        ] {
            assert_eq!(result(209, source), ["a/b]", "c"]);
        }
        assert!(run(209, br#"imagesArray=["incomplete""#).is_none());
    }

    #[test]
    fn repeated_coswives_images_keep_their_first_position() {
        let raw =
            r#"self.__next_f.push([1,"{\"imagesArray\":[\"test]a\",\"testb\",\"test]a\"]}"])"#;
        assert_eq!(result(209, raw), ["test]a", "testb"]);
        assert!(run(209, br#""imagesArray":[42]"#).is_none());
    }

    #[test]
    fn uneven_page_table_roundtrip_and_invalid_expansion() {
        use crate::{put_int, put_text};
        let mut args = Vec::new();
        put_int(&mut args, 3);
        for (size, url) in [(2, "a"), (1, "b"), (3, "c")] {
            put_int(&mut args, size);
            put_text(&mut args, url);
        }
        let data = run(210, &args).unwrap();
        let mut frame = Reader(&data);
        for (index, expected) in [
            "a#1-1-0", "a#2-1-1", "b#3-2-0", "c#4-3-0", "c#5-3-1", "c#6-3-2",
        ]
        .iter()
        .enumerate()
        {
            let (page, offset) = (frame.int().unwrap(), frame.int().unwrap());
            assert_eq!(frame.text(), Some(*expected));
            let decoded = run(211, &expected.as_bytes()[2..]).unwrap();
            let mut coords = Reader(&decoded);
            assert_eq!(coords.int(), Some(index as i32 + 1));
            assert_eq!(coords.int(), Some(page));
            assert_eq!(coords.int(), Some(offset));
        }
        assert_eq!(frame.finish(), Some(()));
        args[4..8].copy_from_slice(&i32::MAX.to_be_bytes());
        assert!(run(210, &args).is_none());
    }

    #[test]
    fn invalid_fragments_never_return_partial_coordinates() {
        for bad in [
            "",
            "1-1",
            "1-1--1",
            "0-1-1",
            "+1-2-1",
            "1-2-1-1",
            "1-1-2147483648",
        ] {
            assert_eq!(run(211, bad.as_bytes()), Some(vec![0; 4]));
        }
    }

    fn result(kind: i32, source: &str) -> Vec<String> {
        let data = run(kind, source.as_bytes()).unwrap();
        let mut frame = Reader(&data);
        let mut items = Vec::new();
        while !frame.0.is_empty() {
            items.push(frame.text().unwrap().to_owned());
        }
        items
    }

    #[test]
    fn standalone_srcset_accepts_empty_unicode_malformed_and_large_lists() {
        assert_eq!(run(207, b""), Some(vec![]));
        assert_eq!(run(207, b", ,  ,"), Some(vec![]));
        assert_eq!(
            result(
                207,
                "星.webp\u{a0}1.5x, b\u{1c}1500w, c 1.2w, d .5x, e 0x, f 2x extra"
            ),
            ["星.webp", "b", "c", "d", "f", "e"]
        );
        let source = "a, ".repeat(65536) + "last 2x";
        let ranked = result(207, &source);
        assert_eq!(ranked.len(), 65537);
        assert_eq!(ranked[0], "last");
    }

    #[test]
    fn page_continuation_preserves_flat_index_and_resets_offset_on_next_page() {
        use crate::{put_int, put_text};
        let mut args = Vec::new();
        for n in [-2, 50000, 49000, 2, 1] {
            put_int(&mut args, n);
        }
        put_text(&mut args, "b");
        put_int(&mut args, 1);
        put_text(&mut args, "c");
        let bytes = run(210, &args).unwrap();
        let mut r = Reader(&bytes);
        for (page, offset, url) in [(2, 49000, "b#50001-2-49000"), (3, 0, "c#50002-3-0")] {
            assert_eq!(r.int(), Some(page));
            assert_eq!(r.int(), Some(offset));
            assert_eq!(r.text(), Some(url));
        }
        assert_eq!(r.finish(), Some(()));
        args[4..8].copy_from_slice(&i32::MAX.to_be_bytes());
        assert!(run(210, &args).is_none());
    }

    #[test]
    fn selection_handles_empty_and_rejected_candidates_in_large_batches() {
        use crate::{put_int, put_text};
        let mut args = Vec::new();
        for n in [0, 0, 65537] {
            put_int(&mut args, n);
        }
        for _ in 0..65536 {
            put_int(&mut args, 0);
        }
        put_int(&mut args, 2);
        for text in ["", "https://cdn.example/星.jpg", "cdn.example", "/星.jpg"] {
            put_text(&mut args, text);
        }
        let bytes = run(218, &args).unwrap();
        let mut r = Reader(&bytes);
        assert!((0..65536).all(|_| r.int() == Some(-1)));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn srcset_compares_density_and_width_with_stable_ties() {
        assert_eq!(
            result(207, "a, b?q=1,2 1200W, c 1.2x, data:x,y 2X, d 3.xx, e"),
            ["data:x,y", "b?q=1,2", "c", "a", "d", "e"]
        );
    }

    #[test]
    fn epic_reassembles_chunks_before_matching_nested_arrays() {
        let raw = r#"self.__next_f.push([1,"\"ima"])self.__next_f.push([1,"ges\":[[\"ABCDABCD-1111-2222-3333-ABCDABCDABCD\"],\"abcdabcd-1111-2222-3333-abcdabcdabcd\"]"])"#;
        assert_eq!(result(208, raw), ["abcdabcd-1111-2222-3333-abcdabcdabcd"]);
        assert!(run(208, br#"self.__next_f.push([1,"\x5d"])"#).is_none());
    }

    #[test]
    fn epic_uses_only_approved_host_if_no_array() {
        let id = "11111111-1111-2222-3333-444444444444";
        let fallback = format!("https://static.galleryepic.xyz/image/{id}");
        assert_eq!(result(208, &fallback), [id]);
        assert!(result(208, &fallback.replace(".xyz", ".invalid")).is_empty());
        assert!(result(208, &format!(r#""images":[] {fallback}"#)).is_empty());
    }
}
