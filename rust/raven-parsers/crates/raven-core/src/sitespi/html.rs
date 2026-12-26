use super::whitespace;
use crate::{put_text, wire::Reader, MAX_BYTES};
use regex::{Captures, Regex};
use std::{borrow::Cow, sync::LazyLock};

fn clean(raw: &str) -> String {
    let mut text = String::with_capacity(raw.len());
    let mut space = false;
    for c in raw.trim_matches(whitespace).chars() {
        if matches!(c, '\u{200b}' | '\u{feff}') {
            continue;
        }
        // Android's ICU \s includes Unicode separators and NEL. On desktop
        // Pattern defaults to the six ASCII space characters.
        if c == '\u{a0}'
            || if cfg!(target_os = "android") {
                c.is_whitespace()
            } else {
                matches!(c, ' ' | '\t'..='\r')
            }
        {
            space = true;
        } else {
            if space && !text.is_empty() {
                text.push(' ');
            }
            text.push(c);
            space = false;
        }
    }
    text.trim_matches(whitespace).to_owned()
}

fn entities(raw: &str) -> String {
    static DECIMAL: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"&#([0-9]+);").unwrap());
    static HEX: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"&#x([0-9A-Fa-f]+);").unwrap());
    let mut text = Cow::Borrowed(raw);
    for (name, value) in [
        ("&nbsp;", " "),
        ("&quot;", "\""),
        ("&apos;", "'"),
        ("&#39;", "'"),
        ("&lt;", "<"),
        ("&gt;", ">"),
    ] {
        if text.contains(name) {
            text = Cow::Owned(text.replace(name, value));
        }
    }
    for (pattern, radix) in [(&*DECIMAL, 10), (&*HEX, 16)] {
        let decoded = pattern.replace_all(&text, |m: &Captures<'_>| {
            u32::from_str_radix(&m[1], radix)
                .ok()
                .and_then(char::from_u32)
                .map(|c| c.to_string())
                .unwrap_or_else(|| m[0].to_owned())
        });
        if let Cow::Owned(decoded) = decoded {
            text = Cow::Owned(decoded);
        }
    }
    text.replace("&amp;", "&")
}

pub(crate) fn encoded(value: &str) -> String {
    form_urlencoded::byte_serialize(value.as_bytes()).collect()
}

pub(crate) fn segment(value: &str) -> String {
    match value {
        "." => "%2E".into(),
        ".." => "%2E%2E".into(),
        _ => encoded(value).replace('+', "%20"),
    }
}

fn decode(raw: &str, plus_as_space: bool) -> Cow<'_, str> {
    if !raw.contains('%') && (!plus_as_space || !raw.contains('+')) {
        return Cow::Borrowed(raw);
    }
    let mut bytes = Vec::with_capacity(raw.len());
    let mut iter = raw.bytes();
    while let Some(b) = iter.next() {
        match b {
            b'+' if plus_as_space => bytes.push(b' '),
            b'%' => {
                let mut digit = || iter.next().and_then(|c| (c as char).to_digit(16));
                let (Some(high), Some(low)) = (digit(), digit()) else {
                    return Cow::Borrowed(raw);
                };
                bytes.push((high * 16 + low) as u8);
            }
            _ => bytes.push(b),
        }
    }
    Cow::Owned(
        String::from_utf8(bytes)
            .unwrap_or_else(|e| String::from_utf8_lossy(e.as_bytes()).into_owned()),
    )
}

fn deduplicate(raw: &str) -> String {
    let (path, query) = raw.split_at(raw.find('?').unwrap_or(raw.len()));
    let Some((_, ext)) = path.rsplit_once('.') else {
        return raw.to_owned();
    };
    if !["webp", "jpg", "jpeg", "png", "gif", "avif"]
        .iter()
        .any(|s| ext.eq_ignore_ascii_case(s))
    {
        return raw.to_owned();
    }
    let mut end = path.len();
    while let Some((before, current)) = path[..end].rsplit_once('.') {
        if !current.eq_ignore_ascii_case(ext) {
            break;
        }
        end = before.len();
    }
    format!("{}{query}", &path[..end + 1 + ext.len()])
}

pub(super) fn extract(mode: i32, r: &mut Reader<'_>, out: &mut Vec<u8>) -> Option<()> {
    let raw = r.text()?;
    match mode {
        0 => put_text(out, &clean(raw)),
        1 => put_text(out, &entities(raw)),
        2 => put_text(out, &segment(raw)),
        3 => put_text(out, &encoded(raw)),
        4 | 5 => put_text(out, &decode(raw, mode == 4)),
        6 => {
            for pair in raw.split('&').filter(|s| !s.is_empty()) {
                let (key, value) = pair.split_once('=').unwrap_or((pair, ""));
                put_text(out, &decode(key, true));
                put_text(out, &decode(value, true));
                if out.len() > MAX_BYTES {
                    return None;
                }
            }
        }
        7 | 8 => {
            for item in raw.split('/').filter(|s| !s.is_empty()) {
                put_text(out, &decode(item, mode == 8));
                if out.len() > MAX_BYTES {
                    return None;
                }
            }
        }
        9 => put_text(out, &deduplicate(raw)),
        10 => put_text(out, raw.split_once('#').map_or(raw, |(url, _)| url)),
        _ => return None,
    }
    Some(())
}
