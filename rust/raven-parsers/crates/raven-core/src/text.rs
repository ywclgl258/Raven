//! Text operations shared with the resident tag dictionary.
mod time;
use crate::{put_int, put_text, wire::Reader};
use std::{collections::HashMap, sync::LazyLock};

const CHINESE: &str = include_str!("text/resources/raven-chinese.txt");
static SCRIPTS: LazyLock<[HashMap<char, char>; 2]> = LazyLock::new(|| {
    let mut simple = HashMap::new();
    let mut traditional = HashMap::new();
    for pair in CHINESE.lines().next().unwrap().split_whitespace() {
        let mut chars = pair.chars();
        let from = chars.next().unwrap();
        let to = chars.next().unwrap();
        simple.insert(from, to);
        traditional.entry(to).or_insert(from);
    }
    [simple, traditional]
});

pub(crate) fn script(input: &str, traditional: bool) -> String {
    if input.is_ascii() {
        return input.to_owned();
    }
    let mut value = std::borrow::Cow::Borrowed(input);
    if traditional {
        for phrase in CHINESE.lines().skip(1) {
            let (from, to) = phrase.split_once('=').unwrap();
            if value.contains(from) {
                value = std::borrow::Cow::Owned(value.replace(from, to));
            }
        }
    }
    let map = &SCRIPTS[traditional as usize];
    value
        .chars()
        .map(|c| map.get(&c).copied().unwrap_or(c))
        .collect()
}

pub(crate) fn simplify(input: &str) -> String {
    script(input, false)
}

// Keep path escapes, query order, dot segments and fragments byte-for-byte.
// The Android host also requires java.net.URI host validation before using a result.
fn https(raw: &str, preserve: bool) -> Option<String> {
    if raw.encode_utf16().count() > 4096 || raw.contains(['\\', '\r', '\n', '\t', ' ']) {
        return None;
    }
    let (scheme, rest) = raw.split_once("://")?;
    if !scheme.eq_ignore_ascii_case("https") && !scheme.eq_ignore_ascii_case("http") {
        return None;
    }
    let end = rest.find(['/', '?', '#']).unwrap_or(rest.len());
    let (authority, tail) = rest.split_at(end);
    if authority.contains('@') || !authority.is_ascii() {
        return None;
    }
    let base = reqwest::Url::parse(raw).ok()?;
    let host = base.host_str()?;
    let mut result = format!("https://{host}");
    if let Some(port) = base.port().filter(|p| !matches!(p, 0 | 80 | 443)) {
        result.push_str(&format!(":{port}"));
    }
    if !tail.starts_with('/') {
        result.push('/');
    }
    result.push_str(if preserve {
        tail
    } else {
        tail.split('#').next()?
    });
    (result.encode_utf16().count() <= 4096).then_some(result)
}

fn candidates(raw: &str, window: std::ops::Range<usize>) -> Vec<u8> {
    static LINK: LazyLock<regex::Regex> = LazyLock::new(|| {
        regex::Regex::new(r#"(?i)https?://[^\s<>"'（）【】《》「」『』，。！？；：、]+"#).unwrap()
    });
    let mut seen = std::collections::HashSet::new();
    let mut out = vec![0; 4];
    let mut previous = 0;
    let mut start = 0;
    for m in LINK.find_iter(raw) {
        if window.end != usize::MAX {
            start += raw[previous..m.start()].encode_utf16().count();
            previous = m.start();
            if start >= window.end {
                break;
            }
            if start < window.start {
                continue;
            }
        }
        let link = m.as_str().trim_end_matches([
            '.', ',', '。', ')', '）', ']', '】', '>', '!', '！', ';', '；',
        ]);
        if link.encode_utf16().count() <= 4096 && seen.insert(link) {
            put_text(&mut out, link);
        }
    }
    out[..4].copy_from_slice(&(seen.len() as i32).to_be_bytes());
    out
}

pub fn run(kind: i32, data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    let mut out = Vec::new();
    match kind {
        840 => {
            let flag = r.int()?;
            if !matches!(flag, 0 | 1) {
                return None;
            }
            put_text(&mut out, &script(r.text()?, flag == 1));
        }
        841 | 842 | 844 => {
            let value = match kind {
                841 => {
                    let now = r.long()?;
                    time::label(r.text()?, now)
                }
                842 => time::duration(r.text()?),
                _ => time::iso(r.text()?),
            };
            put_int(&mut out, i32::from(value.is_some()));
            if let Some(v) = value {
                out.extend_from_slice(&v.to_be_bytes());
            }
        }
        843 => out = time::spans(r.text()?)?,
        845 => {
            let preserve = match r.int()? {
                0 => false,
                1 => true,
                _ => return None,
            };
            put_text(&mut out, &https(r.text()?, preserve).unwrap_or_default());
        }
        846 => {
            let raw = r.text()?;
            let window = if r.0.is_empty() {
                0..usize::MAX
            } else {
                let from = usize::try_from(r.int()?).ok()?;
                let until = usize::try_from(r.int()?).ok()?;
                if from > until || until > raw.len() {
                    return None;
                }
                from..until
            };
            out = candidates(raw, window);
        }
        _ => return None,
    }
    r.finish()?;
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn url_rules_preserve_raw_components_and_trim_share_punctuation() {
        let mut data = 1_i32.to_be_bytes().to_vec();
        put_text(&mut data, "http://EXAMPLE.org:80/a%2Fb?q=1#x");
        assert_eq!(
            Reader(&run(845, &data).unwrap()).text(),
            Some("https://example.org/a%2Fb?q=1#x")
        );
        data.truncate(4);
        put_text(&mut data, "https://user@example.org/");
        assert_eq!(Reader(&run(845, &data).unwrap()).text(), Some(""));
        data.clear();
        put_text(
            &mut data,
            "请看 https://example.org/a。 https://example.org/a!",
        );
        let out = run(846, &data).unwrap();
        assert_eq!(Reader(&out).strings(), Some(vec!["https://example.org/a"]));
    }

    #[test]
    fn script_mapping_keeps_preferred_forms_and_compounds() {
        assert_eq!(script("这里的头发和台湾", true), "這裡的頭髮和臺灣");
        assert_eq!(simplify("畫冊🌟"), "画册🌟");
        assert_eq!(script("发", true), "髮");
        assert!(run(840, &[0; 7]).is_none());
    }

    #[test]
    fn text_frames_reject_invalid_calendar_dates_and_keep_utf16_offsets() {
        let mut data = 100_i64.to_be_bytes().to_vec();
        put_text(&mut data, "2 weeks ago");
        let out = run(841, &data).unwrap();
        let mut result = Reader(&out);
        assert_eq!(result.int(), Some(1));
        assert_eq!(result.long(), Some(86));
        data.truncate(8);
        put_text(&mut data, "2023-02-29 yesterday");
        assert_eq!(run(841, &data), Some(vec![0; 4]));
        data.clear();
        put_text(&mut data, "🎬 1:02 0:62 1:62:34");
        let out = run(843, &data).unwrap();
        let mut result = Reader(&out);
        assert_eq!(result.int(), Some(1));
        assert_eq!(result.int(), Some(3));
        assert_eq!(result.int(), Some(7));
        assert_eq!(result.long(), Some(62000));
    }
}
