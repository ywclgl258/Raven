use super::{js::quoted, whitespace};
use crate::{put_text, wire::Reader, MAX_BYTES};
use regex::Regex;
use std::{borrow::Cow, sync::LazyLock};

const DIGITS: &[u8] = b"0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
const MARKER: &str = "eval(function(p,a,c,k,e,";

fn encode(value: i32, base: i32) -> Option<String> {
    if !(2..=62).contains(&base) || value < 0 {
        return None;
    }
    let mut digits = Vec::new();
    let mut n = value;
    loop {
        digits.push(DIGITS[(n % base) as usize] as char);
        n /= base;
        if n == 0 {
            return Some(digits.into_iter().rev().collect());
        }
    }
}

fn token_index(token: &str, base: usize) -> Option<usize> {
    if token.len() > 1 && token.starts_with('0') {
        return None;
    }
    token.bytes().try_fold(0usize, |n, b| {
        let digit = DIGITS.iter().position(|&d| d == b)?;
        if digit >= base {
            return None;
        }
        n.checked_mul(base)?.checked_add(digit)
    })
}

// The packer's quoting layer removes backslashes literally, without JS escapes.
fn literal(s: &str) -> Cow<'_, str> {
    if !s.contains('\\') {
        return Cow::Borrowed(s);
    }
    let mut chars = s.chars();
    let mut result = String::with_capacity(s.len());
    while let Some(c) = chars.next() {
        result.push(if c == '\\' {
            chars.next().unwrap_or(c)
        } else {
            c
        });
    }
    Cow::Owned(result)
}

fn number(source: &str) -> Option<(usize, &str)> {
    let start = source.find(|c: char| c.is_ascii_digit() || matches!(c, '\'' | '"'))?;
    let text = &source[start..];
    let len = text.bytes().take_while(u8::is_ascii_digit).count();
    Some((text[..len].parse().ok()?, &text[len..]))
}

fn unpack(args: &str, budget: usize) -> Option<String> {
    static TOKEN: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"\b[0-9A-Za-z]+\b").unwrap());
    let (body, tail) = quoted(args.trim_start_matches(whitespace))?;
    let (base, tail) = number(tail)?;
    let (count, tail) = number(tail)?;
    let (dict, _) = quoted(&tail[tail.find(['\'', '"'])?..])?;
    if !(2..=62).contains(&base)
        || count > dict.len() + 1
        || count > MAX_BYTES / std::mem::size_of::<&str>()
    {
        return None;
    }
    let dict = literal(dict);
    let words: Vec<_> = dict.split('|').take(count).collect();
    if words.len() != count {
        return None;
    }
    let payload = literal(body);
    let mut out = String::new();
    let mut start = 0;
    for token in TOKEN.find_iter(&payload) {
        let replacement = token_index(token.as_str(), base)
            .and_then(|index| words.get(index).copied())
            .filter(|s| !s.is_empty())
            .unwrap_or(token.as_str());
        let prefix = &payload[start..token.start()];
        if out.len() + prefix.len() + replacement.len() > budget {
            return None;
        }
        out.push_str(prefix);
        out.push_str(replacement);
        start = token.end();
    }
    if out.len() + payload.len() - start > budget {
        return None;
    }
    out.push_str(&payload[start..]);
    Some(out)
}

pub(super) fn extract(mode: i32, r: &mut Reader<'_>, out: &mut Vec<u8>) -> Option<()> {
    match mode {
        0 => {
            if let Some(value) = r
                .text()?
                .split_once("}(")
                .and_then(|(_, args)| unpack(args, MAX_BYTES - 4))
            {
                put_text(out, &value);
            }
        }
        1 => {
            let mut html = r.text()?;
            while let Some((_, rest)) = html.split_once(MARKER) {
                let Some((prefix, args)) = rest.split_once("}(") else {
                    break;
                };
                let budget = MAX_BYTES.checked_sub(out.len() + 4)?;
                if let Some(value) = unpack(args, budget) {
                    // Multiple markers can reference the same argument list.
                    for _ in 0..=prefix.matches(MARKER).count() {
                        if out.len() + 4 + value.len() > MAX_BYTES {
                            return None;
                        }
                        put_text(out, &value);
                    }
                }
                html = args;
            }
        }
        2 => {
            if let Some(value) = encode(r.int()?, r.int()?) {
                put_text(out, &value);
            }
        }
        _ => return None,
    }
    Some(())
}
