//! Tag dictionary batches have no database or runtime state. They carry only keys,
//! source-independent flags, timestamps and (for the reverse index) localized text.
//! The import path strips markup in batches before Room receives any rows.
use crate::{put_int, put_text, wire::Reader};
use std::{
    collections::{HashMap, HashSet},
    sync::LazyLock,
};
mod cache;
#[cfg(feature = "sqlite")]
pub(crate) use cache::{cached_keys, write_cached_tags};
mod native_store;

pub fn run(kind: i32, input: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(input);
    let out = match kind {
        70 => community(&mut r),
        71 => layer(&mut r),
        72 => reverse(&mut r),
        73 => markdown_entries(&mut r),
        74 => cache::merge(&mut r),
        75 => cache::decode(&mut r),
        76 => native_store::community_index(&mut r),
        77 => native_store::translate_batch(&mut r),
        78 => native_store::prefix_suggestion(&mut r),
        79 => native_store::reverse_english(&mut r),
        _ => None,
    }?;
    r.finish()?;
    Some(out)
}

fn trim_tag(raw: &str) -> &str {
    raw.trim_matches(|c: char| {
        matches!(c, '\u{1c}'..='\u{1f}') || c.is_whitespace() && c != '\u{85}'
    })
}

fn clean(raw: &str) -> &str {
    let s = trim_tag(raw);
    trim_tag(s.strip_prefix('-').unwrap_or(s))
}

// Kotlin's embedded namespace grammar tests UTF-16 Char values, not Unicode
// code points. Supplementary characters therefore cannot be namespace letters.
pub(crate) fn split(raw: &str) -> (String, &str) {
    static NAMESPACE: LazyLock<regex::Regex> =
        LazyLock::new(|| regex::Regex::new(r"\A[\p{L}\p{Nd}_-]+\z").expect("namespace grammar"));
    let value = clean(raw);
    if let Some((prefix, rest)) = value.split_once(':') {
        let prefix = trim_tag(prefix);
        let rest = trim_tag(rest);
        if !prefix.is_empty() && !rest.is_empty() {
            let ns = prefix.to_lowercase();
            let valid = if ns.is_ascii() {
                ns.bytes()
                    .all(|ch| ch.is_ascii_alphanumeric() || matches!(ch, b'_' | b'-'))
            } else {
                ns.chars().all(|ch| ch.len_utf16() == 1) && NAMESPACE.is_match(&ns)
            };
            if valid {
                return (ns, rest);
            }
        }
    }
    (String::new(), value)
}

#[test]
fn namespace_uses_lowercased_utf16_letters_digits_and_separators() {
    assert_eq!(split("作者２-_: A"), ("作者２-_".into(), "A"));
    for item in ["书 名: A", "𠀀: A", "İ: A", "Ⅳ: A", "标签: "] {
        assert_eq!(split(item), (String::new(), item.trim()));
    }
    assert_eq!(
        normalized("a\u{3000}b", true).unwrap(),
        if cfg!(target_os = "android") {
            "a b"
        } else {
            "a\u{3000}b"
        }
    );
}

// The host's \s expression uses ICU whitespace on Android and ASCII on desktop.
pub(crate) fn normalized(value: &str, slug: bool) -> Option<String> {
    let mut out = String::with_capacity(value.len());
    let mut gap = false;
    for ch in value.chars() {
        if !slug
            && (ch.is_whitespace() && !matches!(ch, ' ' | '\t'..='\r')
                || matches!(ch, '\u{1c}'..='\u{1f}'))
        {
            return None;
        }
        let space = if cfg!(target_os = "android") {
            ch.is_whitespace()
        } else {
            matches!(ch, ' ' | '\t'..='\r')
        };
        if space || (slug && matches!(ch, '_' | '-')) {
            gap = !out.is_empty();
        } else {
            if gap {
                out.push(' ');
                gap = false;
            }
            out.push(ch);
        }
    }
    if slug && trim_tag(&out).len() != out.len() {
        return Some(trim_tag(&out).to_lowercase());
    }
    if out.is_ascii() {
        out.make_ascii_lowercase();
        Some(out)
    } else {
        Some(out.to_lowercase())
    }
}

fn key(r: &mut Reader<'_>, split_namespace: bool) -> Option<(String, String)> {
    let raw = r.text()?;
    let simplified = r.text()?;
    // Older hosts may supply a converted string. Preserve the original namespace.
    let converted = if simplified.is_empty() {
        raw
    } else {
        simplified
    };
    let (namespace, bare) = if split_namespace {
        let (ns, rest) = split(raw);
        if simplified.is_empty() {
            (ns, rest)
        } else if ns.is_empty() {
            (ns, clean(converted))
        } else {
            let value = clean(converted);
            (ns, value.split_once(':').map_or(value, |(_, rest)| rest))
        }
    } else {
        (String::new(), converted)
    };
    let key = if simplified.is_empty() {
        normalized(&crate::text::simplify(clean(bare)), true)?
    } else {
        normalized(clean(bare), true)?
    };
    Some((namespace, key))
}

fn community(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let now = r.long()?;
    let mut winners = Vec::new();
    let mut positions = HashMap::new();
    for index in 0..r.count()? {
        let updated = r.long()?;
        let valid = r.int()? != 0;
        let explicit = trim_tag(r.text()?);
        let (embedded, slug) = key(r, true)?;
        if !valid || slug.is_empty() {
            continue;
        }
        let ns = if explicit.is_empty() {
            embedded
        } else {
            explicit.to_lowercase()
        };
        let entry = (ns, slug);
        let row = (index, if updated > 0 { updated } else { now });
        if let Some(&at) = positions.get(&entry) {
            winners[at] = row;
        } else {
            positions.insert(entry, winners.len());
            winners.push(row);
        }
    }
    // LinkedHashMap semantics: the most recent value at the first insertion position.
    let mut keys = Vec::with_capacity(winners.len());
    keys.resize_with(winners.len(), || None);
    for (key, position) in positions {
        keys[position] = Some(key);
    }
    let mut out = Vec::new();
    for (key, (index, updated)) in keys.into_iter().zip(winners) {
        let (ns, slug) = key?;
        put_int(&mut out, index as i32);
        put_text(&mut out, &ns);
        put_text(&mut out, &slug);
        out.extend(updated.to_be_bytes());
    }
    Some(out)
}

fn layer(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let scoped = r.int()? != 0;
    let community = r.int()? != 0;
    let creators = r.strings()?;
    if creators.len() > 64 {
        return None;
    }
    let mut out = Vec::new();
    for index in 0..r.count()? {
        let (ns, bare) = key(r, scoped)?;
        if bare.is_empty() {
            continue;
        }
        let fallback = community && !ns.is_empty() && !creators.contains(&ns.as_str());
        put_int(&mut out, index as i32);
        put_int(&mut out, i32::from(fallback));
        put_text(&mut out, &bare);
        put_text(&mut out, &ns);
    }
    Some(out)
}

fn reverse(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let scoped = r.int()? != 0;
    let excluded = r.strings()?;
    if excluded.len() > 64 {
        return None;
    }
    let mut groups: HashMap<String, Vec<&str>> = HashMap::new();
    for _ in 0..r.count()? {
        let raw = r.text()?;
        let value = r.text()?;
        let (ns, slug) = if scoped {
            raw.split_once(':').unwrap_or(("", raw))
        } else {
            ("", raw)
        };
        if slug.is_empty() || (scoped && excluded.contains(&ns)) {
            continue;
        }
        let localized = normalized(&crate::text::simplify(value.trim()), false)?;
        if !localized.is_empty() {
            groups.entry(localized).or_default().push(slug);
        }
    }
    let mut out = Vec::new();
    for (zh, slugs) in groups {
        put_text(&mut out, &zh);
        if let [only] = slugs.as_slice() {
            put_int(&mut out, 1);
            put_text(&mut out, only);
            continue;
        }
        let mut seen = HashSet::new();
        let start = out.len();
        put_int(&mut out, 0);
        for slug in slugs {
            if seen.insert(slug) {
                put_text(&mut out, slug);
            }
        }
        out[start..start + 4].copy_from_slice(&(seen.len() as i32).to_be_bytes());
    }
    Some(out)
}

fn clean_markdown(raw: &str, unicode_space: bool) -> String {
    use regex::Regex;
    use std::sync::LazyLock;
    static IMAGE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"!\[[^\]]*\]\([^)]*\)").unwrap());
    static LINK: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"\[([^\]]+)\]\([^)]*\)").unwrap());
    static HTML: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"<[^>]+>").unwrap());
    static SPACE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"\s+").unwrap());
    static ASCII: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?-u:\s+)").unwrap());
    if trim_tag(raw).is_empty() {
        return String::new();
    }
    let without_images = IMAGE.replace_all(raw, "");
    let links = LINK.replace_all(&without_images, "$1");
    let plain = HTML.replace_all(&links, "");
    let spaces = if unicode_space { &*SPACE } else { &*ASCII };
    trim_tag(&spaces.replace_all(&plain, " ")).to_owned()
}

fn markdown_entries(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let unicode_space = r.int()? != 0;
    let mut out = Vec::new();
    for _ in 0..r.count()? {
        let slug = normalized(clean(r.text()?), true)?;
        let name = clean_markdown(r.text()?, unicode_space);
        let intro = r.text()?;
        if slug.is_empty() || name.is_empty() {
            continue;
        }
        put_text(&mut out, &slug);
        put_text(&mut out, &name);
        put_text(&mut out, &clean_markdown(intro, unicode_space));
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn markdown_preserves_text_after_large_images_and_matches_kotlin_trim() {
        let intro = format!("![icon]({})[visible](url)\u{1c}", "x".repeat(1_799_900));
        assert_eq!(clean_markdown(&intro, false), "visible");
        assert_eq!(clean_markdown("\u{85}label", false), "\u{85}label");
    }

    #[test]
    fn markdown_rows_keep_source_order_and_remove_empty_labels() {
        let mut data = Vec::new();
        put_int(&mut data, 0);
        put_int(&mut data, 3);
        for field in [
            "Blue__sky",
            " ![icon](a) [天空](b) ",
            "<b>Blue</b>\t  Sky",
            "empty",
            "![icon](a)",
            "ignored",
            "Dark-Clouds",
            "云",
            " [text](b) ",
        ] {
            put_text(&mut data, field);
        }
        let out = run(73, &data).unwrap();
        let mut r = Reader(&out);
        for value in ["blue sky", "天空", "Blue Sky", "dark clouds", "云", "text"] {
            assert_eq!(r.text(), Some(value));
        }
        assert_eq!(r.finish(), Some(()));
        assert_eq!(clean_markdown("A\u{3000}B", false), "A\u{3000}B");
        assert_eq!(clean_markdown("A\u{3000}B", true), "A B");
    }

    fn pair(data: &mut Vec<u8>, raw: &str, simplified: &str) {
        put_text(data, raw);
        put_text(data, simplified);
    }

    #[test]
    fn community_keeps_namespace_when_conversion_drops_the_colon() {
        let mut args = 42_i64.to_be_bytes().to_vec();
        put_int(&mut args, 5);
        for (ns, raw, simplified, valid) in [
            ("\u{1c}\u{3000}", "Artist: 畫__Sky", " 画 \t Sky ", 1),
            ("\u{1f} A  B\u{a0}", "other: Blue", "", 1),
            ("artist", "畫-Sky", "画-Sky", 1),
            ("artist", "画 sky", "", 0),
            ("", "Artist: 畫", " -__ ", 1),
        ] {
            args.extend(0_i64.to_be_bytes());
            put_int(&mut args, valid);
            put_text(&mut args, ns);
            pair(&mut args, raw, simplified);
        }
        let data = run(70, &args).unwrap();
        let mut r = Reader(&data);
        for (index, ns, slug) in [(2, "artist", "画 sky"), (1, "a  b", "blue")] {
            assert_eq!(r.int(), Some(index));
            assert_eq!(r.text(), Some(ns));
            assert_eq!(r.text(), Some(slug));
            assert_eq!(r.long(), Some(42));
        }
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn community_keeps_order_but_last_valid_value_and_explicit_namespace_win() {
        let mut args = 100i64.to_be_bytes().to_vec();
        put_int(&mut args, 5);
        for (ns, raw, simplified, valid, stamp) in [
            ("", "- female: Blue__Sky", "", 1, 1i64),
            ("", "Artist: 繪畫", "Artist: 繪画", 1, 3),
            (" Female ", "other:  BLUE -- Sky ", "", 1, -1),
            ("", "female:blue_sky", "", 0, 10),
            ("", "__--- ", "", 1, 12),
        ] {
            args.extend(stamp.to_be_bytes());
            put_int(&mut args, valid);
            put_text(&mut args, ns);
            pair(&mut args, raw, simplified);
        }
        let data = run(70, &args).unwrap();
        let mut r = Reader(&data);
        assert_eq!(
            (r.int(), r.text(), r.text(), r.long()),
            (Some(2), Some("female"), Some("blue sky"), Some(100))
        );
        assert_eq!(
            (r.int(), r.text(), r.text(), r.long()),
            (Some(1), Some("artist"), Some("繪画"), Some(3))
        );
        assert_eq!(r.finish(), Some(()));
        args.pop();
        assert!(run(70, &args).is_none());
    }

    #[test]
    fn layer_protects_creator_names_and_preserves_unqualified_colons() {
        let mut args = Vec::new();
        for x in [1, 1, 1] {
            put_int(&mut args, x);
        }
        put_text(&mut args, "artist");
        put_int(&mut args, 3);
        for raw in ["artist:Sky", "category: Sky", "not a namespace:sky"] {
            pair(&mut args, raw, "");
        }
        let data = run(71, &args).unwrap();
        let mut r = Reader(&data);
        for expected in [
            (0, 0, "sky", "artist"),
            (1, 1, "sky", "category"),
            (2, 0, "not a namespace:sky", ""),
        ] {
            assert_eq!(
                (
                    r.int().unwrap(),
                    r.int().unwrap(),
                    r.text().unwrap(),
                    r.text().unwrap()
                ),
                expected
            );
        }
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn reverse_preserves_order_and_excludes_creator_collisions() {
        let mut args = Vec::new();
        for x in [1, 1] {
            put_int(&mut args, x);
        }
        put_text(&mut args, "artist");
        put_int(&mut args, 4);
        for raw in ["female:one", "male:one", "artist:name", "other:two"] {
            pair(&mut args, raw, " Test   例 ");
        }
        let data = run(72, &args).unwrap();
        let mut r = Reader(&data);
        assert_eq!(r.text(), Some("test 例"));
        assert_eq!(r.strings(), Some(vec!["one", "two"]));
        assert_eq!(r.finish(), Some(()));
        args.push(0);
        assert!(run(72, &args).is_none());
    }
}
