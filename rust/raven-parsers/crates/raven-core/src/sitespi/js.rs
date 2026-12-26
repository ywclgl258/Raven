use crate::{dom::balanced, put_text, wire::Reader};

// Match JsExtractor's JS escapes, including UTF-16 surrogate pairs. Invalid
// hex escapes retain their backslash, unknown escapes drop it.
pub(crate) fn unescape(raw: &str) -> String {
    if !raw.contains('\\') {
        return raw.to_owned();
    }
    let mut out = Vec::with_capacity(raw.len());
    append_unescaped(&mut out, raw);
    String::from_utf16_lossy(&out)
}

fn append_unescaped(out: &mut Vec<u16>, raw: &str) {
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
}

/// Returns the raw body and the tail after its matching unescaped quote.
pub(super) fn quoted(source: &str) -> Option<(&str, &str)> {
    let quote = *source.as_bytes().first()?;
    if !matches!(quote, b'"' | b'\'') {
        return None;
    }
    let body = &source[1..];
    let mut bytes = body.bytes().enumerate();
    while let Some((i, b)) = bytes.next() {
        if b == b'\\' {
            bytes.next()?;
        } else if b == quote {
            return Some((&body[..i], &body[i + 1..]));
        }
    }
    None
}

pub(crate) fn flight(mut source: &str) -> String {
    // A UTF-16 surrogate pair can span two pushes.
    let mut parts = Vec::new();
    while let Some((_, tail)) = source.split_once("self.__next_f.push([1,") {
        source = tail.trim_start_matches(super::whitespace);
        if source.starts_with('"') {
            let Some((body, rest)) = quoted(source) else {
                break;
            };
            append_unescaped(&mut parts, body);
            source = rest;
        }
    }
    String::from_utf16_lossy(&parts)
}

fn variable(source: &str, name: &str) -> Option<String> {
    let word = |c: char| c == '_' || c.is_alphanumeric();
    for (start, _) in source.match_indices(name) {
        let tail = &source[start + name.len()..];
        if source[..start].ends_with(word) == name.starts_with(word)
            || name.ends_with(word) == tail.starts_with(word)
        {
            continue;
        }
        let Some(rhs) = tail.trim_start().strip_prefix('=') else {
            continue;
        };
        if let Some((body, _)) = quoted(rhs.trim_start()) {
            return Some(unescape(body));
        }
    }
    None
}

// JS offsets come from Kotlin String.indexOf and count UTF-16 code units.
fn suffix(source: &str, index: i32) -> Option<&str> {
    let mut units = usize::try_from(index).ok()?;
    let mut chars = source.chars();
    while units > 0 {
        units = units.checked_sub(chars.next()?.len_utf16())?;
    }
    Some(chars.as_str())
}

pub(super) fn extract(mode: i32, r: &mut Reader<'_>, out: &mut Vec<u8>) -> Option<()> {
    let input = r.text()?;
    match mode {
        0 => {
            let marker = r.text()?;
            let from = r.int()?.max(0);
            // An index between a surrogate pair can only match a marker after the pair.
            let tail = suffix(input, from).or_else(|| suffix(input, from.saturating_add(1)));
            if let Some(object) = tail
                .and_then(|s| s.split_once(marker))
                .and_then(|(_, s)| balanced(s, '{', '}'))
            {
                put_text(out, object);
            }
        }
        1 => {
            let index = r.int()?;
            let open = char::from_u32(r.int()? as u32)?;
            let close = char::from_u32(r.int()? as u32)?;
            if let Some(region) = suffix(input, index)
                .filter(|s| s.starts_with(open))
                .and_then(|s| balanced(s, open, close))
            {
                put_text(out, region);
            }
        }
        2 => {
            if let Some(value) = variable(input, r.text()?) {
                put_text(out, &value);
            }
        }
        3 => put_text(out, &unescape(input)),
        4 => put_text(out, &flight(input)),
        _ => return None,
    }
    Some(())
}
