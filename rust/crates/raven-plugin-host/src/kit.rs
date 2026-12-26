use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Nonce};
use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use hmac::{Hmac, Mac};
use md5::Md5;
use regex::Regex;
use scraper::{Html, Selector};
use serde_json::Value;
use sha2::{Digest, Sha256};
use url::Url;

pub const MAX_REGEX_PATTERN_BYTES: usize = 4 * 1024;
pub const MAX_REGEX_INPUT_BYTES: usize = 2 * 1024 * 1024;
pub const MAX_REGEX_MATCHES: usize = 10_000;
pub const MAX_CSS_RESULTS: usize = 10_000;

const BASE62_DIGITS: &[u8] = b"0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
const EVAL_MARKER: &str = "eval(function(p,a,c,k,e,";

pub fn normalize_url(raw: &str) -> String {
    let trimmed = raw.trim();
    match Url::parse(trimmed) {
        Ok(mut parsed) => {
            parsed.set_fragment(None);
            parsed.to_string()
        }
        Err(_) => trimmed.to_string(),
    }
}

pub fn resolve_url(base: &str, relative: &str) -> Option<String> {
    let base_url = Url::parse(base.trim()).ok()?;
    let mut joined = base_url.join(relative.trim()).ok()?;
    joined.set_fragment(None);
    Some(joined.to_string())
}

pub fn clean_text(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    let mut pending_space = false;
    for ch in raw.chars() {
        if ch == '\u{200b}' || ch == '\u{feff}' {
            continue;
        }
        if ch == '\u{00a0}' || ch.is_whitespace() {
            if !out.is_empty() {
                pending_space = true;
            }
            continue;
        }
        if pending_space {
            out.push(' ');
            pending_space = false;
        }
        out.push(ch);
    }
    out
}

pub fn decode_html_entities(raw: &str) -> String {
    if !raw.contains('&') {
        return raw.to_string();
    }
    let mut text = raw
        .replace("&nbsp;", " ")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", "&GT_SENTINEL;");
    if let Ok(re) = Regex::new(r"&#(\d+);") {
        text = re
            .replace_all(&text, |caps: &regex::Captures<'_>| {
                caps.get(1)
                    .and_then(|m| m.as_str().parse::<u32>().ok())
                    .and_then(char::from_u32)
                    .map(|c| c.to_string())
                    .unwrap_or_else(|| caps[0].to_string())
            })
            .into_owned();
    }
    if let Ok(re) = Regex::new(r"&#[xX]([0-9a-fA-F]+);") {
        text = re
            .replace_all(&text, |caps: &regex::Captures<'_>| {
                caps.get(1)
                    .and_then(|m| u32::from_str_radix(m.as_str(), 16).ok())
                    .and_then(char::from_u32)
                    .map(|c| c.to_string())
                    .unwrap_or_else(|| caps[0].to_string())
            })
            .into_owned();
    }
    text.replace("&GT_SENTINEL;", ">").replace("&amp;", "&")
}

pub fn encode_query_param(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for &b in raw.as_bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'*' => {
                out.push(b as char);
            }
            b' ' => out.push('+'),
            _ => {
                out.push('%');
                out.push_str(&format!("{b:02X}"));
            }
        }
    }
    out
}

pub fn encode_path_segment(raw: &str) -> String {
    match raw {
        "." => "%2E".to_string(),
        ".." => "%2E%2E".to_string(),
        _ => encode_query_param(raw).replace('+', "%20"),
    }
}

pub fn decode_url_component(raw: &str) -> String {
    let bytes = raw.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'+' => {
                out.push(b' ');
                i += 1;
            }
            b'%' if i + 2 < bytes.len() => {
                if let (Some(hi), Some(lo)) = (hex_val(bytes[i + 1]), hex_val(bytes[i + 2])) {
                    out.push((hi << 4) | lo);
                    i += 3;
                } else {
                    out.push(b'%');
                    i += 1;
                }
            }
            b => {
                out.push(b);
                i += 1;
            }
        }
    }
    String::from_utf8(out).unwrap_or_else(|_| raw.to_string())
}

fn hex_val(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(10 + b - b'a'),
        b'A'..=b'F' => Some(10 + b - b'A'),
        _ => None,
    }
}

pub fn deduplicate_image_ext(raw: &str) -> String {
    let (path, suffix) = match raw.find('?') {
        Some(idx) => (&raw[..idx], &raw[idx..]),
        None => (raw, ""),
    };
    let Ok(re) = Regex::new(r"(?i)\.(webp|jpg|jpeg|png|gif|avif)\.(webp|jpg|jpeg|png|gif|avif)+$")
    else {
        return raw.to_string();
    };
    let mut current = path.to_string();
    if let Ok(same_re) = Regex::new(r"(?i)(\.(?:webp|jpg|jpeg|png|gif|avif))(?:$|\.)") {
        if let Some(m) = re.find(path) {
            if let Some(first_ext) = same_re
                .captures(&path[m.start()..])
                .and_then(|c| c.get(1))
                .map(|g| g.as_str().to_string())
            {
                let suffix_part = &path[m.start()..];
                let first_lower = first_ext.to_ascii_lowercase();
                let all_same = suffix_part
                    .split('.')
                    .filter(|s| !s.is_empty())
                    .all(|s| format!(".{}", s.to_ascii_lowercase()) == first_lower);
                if all_same {
                    current = format!("{}{}", &path[..m.start()], first_ext);
                }
            }
        }
    }
    format!("{current}{suffix}")
}

pub fn strip_fragment(raw: &str) -> String {
    raw.split('#').next().unwrap_or(raw).to_string()
}

pub fn html_select_text(html: &str, selector: &str) -> Vec<String> {
    let Ok(sel) = Selector::parse(selector) else {
        return Vec::new();
    };
    let doc = Html::parse_document(html);
    doc.select(&sel)
        .take(MAX_CSS_RESULTS)
        .map(|el| clean_text(&el.text().collect::<String>()))
        .collect()
}

pub fn html_select_attr(html: &str, selector: &str, attr: &str) -> Vec<String> {
    let Ok(sel) = Selector::parse(selector) else {
        return Vec::new();
    };
    let doc = Html::parse_document(html);
    doc.select(&sel)
        .filter_map(|el| el.value().attr(attr).map(str::to_string))
        .take(MAX_CSS_RESULTS)
        .collect()
}

pub fn html_select_html(html: &str, selector: &str) -> Vec<String> {
    let Ok(sel) = Selector::parse(selector) else {
        return Vec::new();
    };
    let doc = Html::parse_document(html);
    doc.select(&sel)
        .take(MAX_CSS_RESULTS)
        .map(|el| el.html())
        .collect()
}

pub fn html_select_first_text(html: &str, selector: &str) -> Option<String> {
    let sel = Selector::parse(selector).ok()?;
    let doc = Html::parse_document(html);
    doc.select(&sel)
        .next()
        .map(|el| clean_text(&el.text().collect::<String>()))
}

pub fn html_select_first_attr(html: &str, selector: &str, attr: &str) -> Option<String> {
    let sel = Selector::parse(selector).ok()?;
    let doc = Html::parse_document(html);
    doc.select(&sel)
        .find_map(|el| el.value().attr(attr).map(str::to_string))
}

fn compile_safe_regex(pattern: &str, input: &str) -> Option<Regex> {
    if pattern.is_empty()
        || pattern.len() > MAX_REGEX_PATTERN_BYTES
        || input.len() > MAX_REGEX_INPUT_BYTES
    {
        return None;
    }
    regex::RegexBuilder::new(pattern)
        .size_limit(1024 * 1024)
        .dfa_size_limit(1024 * 1024)
        .build()
        .ok()
}

pub fn regex_find(pattern: &str, input: &str, group: u32) -> Option<String> {
    let re = compile_safe_regex(pattern, input)?;
    let caps = re.captures(input)?;
    caps.get(group as usize).map(|m| m.as_str().to_string())
}

pub fn regex_find_all(pattern: &str, input: &str, group: u32) -> Vec<String> {
    let Some(re) = compile_safe_regex(pattern, input) else {
        return Vec::new();
    };
    re.captures_iter(input)
        .filter_map(|caps| caps.get(group as usize).map(|m| m.as_str().to_string()))
        .take(MAX_REGEX_MATCHES)
        .collect()
}

pub fn regex_replace_all(pattern: &str, input: &str, replacement: &str) -> String {
    let Some(re) = compile_safe_regex(pattern, input) else {
        return input.to_string();
    };
    re.replace_all(input, replacement).into_owned()
}

pub fn encode_base_token(value: usize, base: usize) -> Option<String> {
    if !(2..=62).contains(&base) {
        return None;
    }
    if value == 0 {
        return Some("0".to_string());
    }
    let mut remaining = value;
    let mut out = Vec::new();
    while remaining > 0 {
        out.push(BASE62_DIGITS[remaining % base] as char);
        remaining /= base;
    }
    out.reverse();
    Some(out.into_iter().collect())
}

pub fn base62_unpack(source: &str) -> String {
    let Some(open) = source.find("}(") else {
        return source.to_string();
    };
    decode_packed(source, open + 2).unwrap_or_else(|| source.to_string())
}

pub fn base62_unpack_all(html: &str) -> Vec<String> {
    let mut results = Vec::new();
    let mut from = 0;
    while from < html.len() {
        let Some(rel) = html[from..].find(EVAL_MARKER) else {
            break;
        };
        let start = from + rel;
        let slice = &html[start..];
        if let Some(open) = slice.find("}(") {
            if let Some(unpacked) = decode_packed(slice, open + 2) {
                results.push(unpacked);
            }
        }
        from = start + EVAL_MARKER.len();
    }
    results
}

fn decode_packed(source: &str, start: usize) -> Option<String> {
    let bytes = source.as_bytes();
    let mut idx = start;
    let payload = read_quoted(bytes, &mut idx)?;
    let base = read_number(bytes, &mut idx)?;
    let count = read_number(bytes, &mut idx)?;
    skip_to_quote(bytes, &mut idx);
    let words_raw = read_quoted(bytes, &mut idx)?;
    let words: Vec<&str> = words_raw.split('|').collect();
    if !(2..=62).contains(&base) || words.len() < count {
        return None;
    }
    let mut dict = std::collections::HashMap::with_capacity(count);
    for (i, word) in words.iter().enumerate().take(count) {
        if word.is_empty() {
            continue;
        }
        if let Some(tok) = encode_base_token(i, base) {
            dict.insert(tok, *word);
        }
    }
    let re = Regex::new(r"\b[0-9A-Za-z]+\b").ok()?;
    Some(
        re.replace_all(&payload, |caps: &regex::Captures<'_>| {
            let key = &caps[0];
            dict.get(key).copied().unwrap_or(key).to_string()
        })
        .into_owned(),
    )
}

fn read_quoted(bytes: &[u8], idx: &mut usize) -> Option<String> {
    while *idx < bytes.len() && bytes[*idx].is_ascii_whitespace() {
        *idx += 1;
    }
    let quote = *bytes.get(*idx)?;
    if quote != b'\'' && quote != b'"' {
        return None;
    }
    *idx += 1;
    let mut out = Vec::new();
    while *idx < bytes.len() {
        let b = bytes[*idx];
        if b == b'\\' {
            *idx += 1;
            let escaped = *bytes.get(*idx)?;
            out.push(escaped);
            *idx += 1;
            continue;
        }
        if b == quote {
            *idx += 1;
            return String::from_utf8(out).ok();
        }
        out.push(b);
        *idx += 1;
    }
    None
}

fn read_number(bytes: &[u8], idx: &mut usize) -> Option<usize> {
    while *idx < bytes.len() && !bytes[*idx].is_ascii_digit() {
        if bytes[*idx] == b'\'' || bytes[*idx] == b'"' {
            return None;
        }
        *idx += 1;
    }
    let start = *idx;
    while *idx < bytes.len() && bytes[*idx].is_ascii_digit() {
        *idx += 1;
    }
    std::str::from_utf8(&bytes[start..*idx]).ok()?.parse().ok()
}

fn skip_to_quote(bytes: &[u8], idx: &mut usize) {
    while *idx < bytes.len() && bytes[*idx] != b'\'' && bytes[*idx] != b'"' {
        *idx += 1;
    }
}

pub fn js_extract_brace_object(source: &str, marker: &str) -> Option<String> {
    let marker_idx = source.find(marker)?;
    let brace_rel = source[marker_idx + marker.len()..].find('{')?;
    let start = marker_idx + marker.len() + brace_rel;
    extract_balanced(source, start, '{', '}')
}

fn extract_balanced(source: &str, start: usize, open_ch: char, close_ch: char) -> Option<String> {
    let slice = source.get(start..)?;
    let mut depth = 0usize;
    let mut quote: Option<char> = None;
    let mut escaped = false;
    for (offset, ch) in slice.char_indices() {
        if let Some(q) = quote {
            if escaped {
                escaped = false;
            } else if ch == '\\' {
                escaped = true;
            } else if ch == q {
                quote = None;
            }
            continue;
        }
        match ch {
            '\'' | '"' | '`' => quote = Some(ch),
            c if c == open_ch => depth += 1,
            c if c == close_ch => {
                depth = depth.checked_sub(1)?;
                if depth == 0 {
                    let end = start + offset + ch.len_utf8();
                    return Some(source[start..end].to_string());
                }
            }
            _ => {}
        }
    }
    None
}

pub fn js_extract_string_var(source: &str, var_name: &str) -> Option<String> {
    let escaped = regex::escape(var_name);
    let single_pat = format!(r"(?:var|let|const)?\s*\b{escaped}\b\s*=\s*'((?:\\.|[^'\\])*)'");
    if let Some(val) = regex_find(&single_pat, source, 1) {
        return Some(js_unescape_string(&val));
    }
    let double_pat = format!(r#"(?:var|let|const)?\s*\b{escaped}\b\s*=\s*"((?:\\.|[^"\\])*)""#);
    regex_find(&double_pat, source, 1).map(|v| js_unescape_string(&v))
}

pub fn js_unescape_string(raw: &str) -> String {
    if !raw.contains('\\') {
        return raw.to_string();
    }
    let chars: Vec<char> = raw.chars().collect();
    let mut out = String::with_capacity(raw.len());
    let mut i = 0;
    while i < chars.len() {
        if chars[i] == '\\' && i + 1 < chars.len() {
            match chars[i + 1] {
                '\\' => {
                    out.push('\\');
                    i += 2;
                }
                '"' => {
                    out.push('"');
                    i += 2;
                }
                '\'' => {
                    out.push('\'');
                    i += 2;
                }
                '/' => {
                    out.push('/');
                    i += 2;
                }
                'n' => {
                    out.push('\n');
                    i += 2;
                }
                'r' => {
                    out.push('\r');
                    i += 2;
                }
                't' => {
                    out.push('\t');
                    i += 2;
                }
                'b' => {
                    out.push('\u{0008}');
                    i += 2;
                }
                'f' => {
                    out.push('\u{000C}');
                    i += 2;
                }
                'u' if i + 5 < chars.len() => {
                    let hex_str: String = chars[i + 2..i + 6].iter().collect();
                    if let Some(ch) = u32::from_str_radix(&hex_str, 16)
                        .ok()
                        .and_then(char::from_u32)
                    {
                        out.push(ch);
                        i += 6;
                    } else {
                        out.push('\\');
                        i += 1;
                    }
                }
                'x' if i + 3 < chars.len() => {
                    let hex_str: String = chars[i + 2..i + 4].iter().collect();
                    if let Some(ch) = u32::from_str_radix(&hex_str, 16)
                        .ok()
                        .and_then(char::from_u32)
                    {
                        out.push(ch);
                        i += 4;
                    } else {
                        out.push('\\');
                        i += 1;
                    }
                }
                next => {
                    out.push(next);
                    i += 2;
                }
            }
        } else {
            out.push(chars[i]);
            i += 1;
        }
    }
    out
}

fn json_resolve<'a>(root: &'a Value, path: &str) -> Option<&'a Value> {
    let trimmed = path.trim();
    if trimmed.is_empty() || trimmed == "$" {
        return Some(root);
    }
    if trimmed.starts_with('/') {
        return root.pointer(trimmed);
    }
    let mut cur = root;
    for seg in trimmed.split('.') {
        if seg.is_empty() {
            continue;
        }
        if let Ok(idx) = seg.parse::<usize>() {
            cur = cur.get(idx)?;
        } else {
            cur = cur.get(seg)?;
        }
    }
    Some(cur)
}

pub fn json_get_string(json: &str, path: &str) -> Option<String> {
    let root: Value = serde_json::from_str(json).ok()?;
    let val = json_resolve(&root, path)?;
    match val {
        Value::String(s) => Some(s.clone()),
        Value::Number(n) => Some(n.to_string()),
        Value::Bool(b) => Some(b.to_string()),
        _ => None,
    }
}

pub fn json_get_i64(json: &str, path: &str) -> Option<i64> {
    let root: Value = serde_json::from_str(json).ok()?;
    let val = json_resolve(&root, path)?;
    val.as_i64()
        .or_else(|| val.as_str().and_then(|s| s.parse().ok()))
}

pub fn json_get_bool(json: &str, path: &str) -> Option<bool> {
    let root: Value = serde_json::from_str(json).ok()?;
    let val = json_resolve(&root, path)?;
    val.as_bool()
}

pub fn json_get_array(json: &str, path: &str) -> Vec<String> {
    let Ok(root) = serde_json::from_str::<Value>(json) else {
        return Vec::new();
    };
    let Some(Value::Array(items)) = json_resolve(&root, path) else {
        return Vec::new();
    };
    items
        .iter()
        .map(|v| match v {
            Value::String(s) => s.clone(),
            other => other.to_string(),
        })
        .collect()
}

pub fn md5_hex(input: &str) -> String {
    hex::encode(Md5::digest(input.as_bytes()))
}

pub fn sha256_hex(input: &str) -> String {
    hex::encode(Sha256::digest(input.as_bytes()))
}

pub fn hmac_sha256_hex(key: &str, input: &str) -> String {
    type HmacSha256 = Hmac<Sha256>;
    let Ok(mut mac) = <HmacSha256 as Mac>::new_from_slice(key.as_bytes()) else {
        return String::new();
    };
    mac.update(input.as_bytes());
    hex::encode(mac.finalize().into_bytes())
}

pub fn base64_encode(input: &[u8]) -> String {
    STANDARD.encode(input)
}

pub fn base64_decode(input: &str) -> Option<Vec<u8>> {
    STANDARD.decode(input.trim()).ok()
}

pub fn aes256_gcm_decrypt(key: &[u8], nonce: &[u8], ciphertext: &[u8], aad: &[u8]) -> Option<Vec<u8>> {
    if key.len() != 32 || nonce.len() != 12 || ciphertext.len() < 16 {
        return None;
    }
    let cipher = Aes256Gcm::new_from_slice(key).ok()?;
    let n = Nonce::from_slice(nonce);
    cipher
        .decrypt(
            n,
            Payload {
                msg: ciphertext,
                aad,
            },
        )
        .ok()
}
