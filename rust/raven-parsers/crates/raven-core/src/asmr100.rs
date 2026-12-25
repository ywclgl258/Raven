pub mod catalog;
pub mod feed;
pub mod track_tree;
pub mod works;

use crate::{
    put_int, put_text,
    wire::{indices, Reader},
};
use serde::Deserialize;
use std::collections::HashMap;

// The host supplies a snapshot of the origin list and interprets indices locally.
// Authentication failures stop immediately. A missing search can use a mirror.
pub fn next_origin(data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    let count = r.int()?;
    let preferred = r.int()?;
    let attempt = r.int()?;
    let search = r.int()?;
    let failure = r.int()?;
    r.finish()?;
    if !(0..count).contains(&preferred)
        || !(0..=count).contains(&attempt)
        || !matches!(search, 0 | 1)
    {
        return None;
    }
    let result = match failure {
        401 => -1,
        404 if search == 0 => -1,
        404 if attempt == count => -2,
        _ if attempt == count => -1,
        _ if attempt == 0 => preferred,
        _ if attempt <= preferred => attempt - 1,
        _ => attempt,
    };
    Some(result.to_be_bytes().to_vec())
}

#[test]
fn mirror_order_and_search_termination() {
    let pick = |i, search, status| {
        let data: Vec<u8> = [3, 2, i, search, status]
            .into_iter()
            .flat_map(i32::to_be_bytes)
            .collect();
        Reader(&next_origin(&data).unwrap()).int()
    };
    assert_eq!(
        (0..=3).map(|i| pick(i, 1, 404)).collect::<Vec<_>>(),
        [Some(2), Some(0), Some(1), Some(-2)]
    );
    assert_eq!(pick(1, 1, 401), Some(-1));
    assert_eq!(pick(1, 0, 404), Some(-1));
}

fn clean(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    let mut space = false;
    for c in raw.chars() {
        if matches!(c, '\u{200b}' | '\u{feff}') {
            continue;
        }
        if c.is_whitespace() {
            space = !out.is_empty();
        } else {
            if space {
                out.push(' ');
                space = false;
            }
            out.push(c);
        }
    }
    out
}

#[derive(Deserialize)]
struct Author {
    name: Option<String>,
    count: Option<i32>,
}

// A present response carries the operation's payload, including valid empty lists.
// An absent response ends after the flag. None is reserved for invalid packets or limits.
fn response(present: bool) -> Vec<u8> {
    i32::from(present).to_be_bytes().to_vec()
}

pub fn authors(input: &[u8], prefix: &str) -> Option<Vec<u8>> {
    let json = std::str::from_utf8(input).ok()?;
    let Ok(items) = serde_json::from_str::<Vec<Option<Author>>>(json) else {
        return Some(response(false));
    };
    let mut entries = Vec::with_capacity(items.len());
    for item in items.into_iter().flatten() {
        let Some(raw) = item.name else { continue };
        let name = clean(&raw);
        if name.is_empty() {
            continue;
        }
        // Match JVM/ART String.compareTo, including supplementary characters.
        let key = name.to_lowercase().encode_utf16().collect::<Vec<_>>();
        entries.push((item.count.filter(|n| *n >= 0).unwrap_or(-1), key, name));
    }
    entries.sort_by(|a, b| b.0.max(0).cmp(&a.0.max(0)).then_with(|| a.1.cmp(&b.1)));
    let encoded_prefix: String =
        form_urlencoded::byte_serialize(format!("${prefix}").as_bytes()).collect();
    let mut out = response(true);
    out.reserve(input.len());
    for (count, _, name) in entries {
        put_int(&mut out, count);
        put_text(&mut out, &name);
        let length_at = out.len();
        put_int(&mut out, 0);
        out.extend_from_slice(encoded_prefix.as_bytes());
        for part in form_urlencoded::byte_serialize(name.as_bytes()) {
            out.extend_from_slice(part.as_bytes());
        }
        out.extend_from_slice(b"%24");
        let len = i32::try_from(out.len() - length_at - 4).ok()?;
        out[length_at..length_at + 4].copy_from_slice(&len.to_be_bytes());
    }
    Some(out)
}

#[derive(Deserialize)]
#[serde(untagged)]
enum Translation {
    Object { name: Option<String> },
    Text(String),
}

fn localized(value: Option<Translation>) -> Option<String> {
    let label = match value? {
        Translation::Object { name } => name?,
        Translation::Text(s) if s != "null" => s,
        Translation::Text(_) => return None,
    };
    let label = clean(&label);
    (!label.is_empty()).then_some(label)
}

#[derive(Default, Deserialize)]
#[serde(rename_all = "kebab-case")]
struct Translations {
    zh_cn: Option<Translation>,
    zh_tw: Option<Translation>,
    ja_jp: Option<Translation>,
    en_us: Option<Translation>,
}

#[derive(Deserialize)]
struct DirectoryTag {
    name: Option<String>,
    count: Option<i32>,
    i18n: Option<Translations>,
}

impl DirectoryTag {
    fn labels(self) -> [Option<String>; 5] {
        let t = self.i18n.unwrap_or_default();
        [
            self.name.map(|s| clean(&s)).filter(|s| !s.is_empty()),
            localized(t.zh_cn),
            localized(t.zh_tw),
            localized(t.ja_jp),
            localized(t.en_us),
        ]
    }
}

fn display(keys: &[Option<String>; 5]) -> Option<usize> {
    [1, 2]
        .into_iter()
        .find(|&i| keys[i].is_some() && keys[i] != keys[3])
        .or_else(|| [0, 1, 2, 4, 3].into_iter().find(|&i| keys[i].is_some()))
}

pub fn tags(input: &[u8]) -> Option<Vec<u8>> {
    let json = std::str::from_utf8(input).ok()?;
    let Ok(rows) = serde_json::from_str::<Vec<Option<DirectoryTag>>>(json) else {
        return Some(response(false));
    };
    let mut entries = Vec::with_capacity(rows.len());
    for row in rows.into_iter().flatten() {
        let count = row.count.unwrap_or(-1).max(-1);
        let labels = row.labels();
        let Some(slug) = labels.iter().flatten().next() else {
            continue;
        };
        let keys = labels
            .each_ref()
            .map(|s| s.as_deref().map(str::to_lowercase));
        let best = display(&keys)?;
        let title = labels[best].as_ref()?;
        let mut subtitle = String::new();
        let mut previous = None;
        for i in [3, 4, 0] {
            let Some(key) = keys[i].as_ref() else {
                continue;
            };
            if keys[best].as_ref() == Some(key) || previous == Some(key) {
                continue;
            }
            if previous.is_some() {
                subtitle.push_str(" / ");
                subtitle.push_str(labels[i].as_ref()?);
                break;
            }
            subtitle.push_str(labels[i].as_ref()?);
            previous = Some(key);
        }
        entries.push((
            count,
            keys[best].as_ref()?.encode_utf16().collect::<Vec<_>>(),
            slug.clone(),
            title.clone(),
            subtitle,
        ));
    }
    entries.sort_by(|a, b| b.0.max(0).cmp(&a.0.max(0)).then_with(|| a.1.cmp(&b.1)));
    let mut out = response(true);
    for (count, _, slug, title, subtitle) in entries {
        put_int(&mut out, count);
        put_text(&mut out, &slug);
        put_text(&mut out, &title);
        put_text(&mut out, &subtitle);
        let token = format!("$tag:{slug}$");
        put_text(
            &mut out,
            &form_urlencoded::byte_serialize(token.as_bytes()).collect::<String>(),
        );
    }
    Some(out)
}

struct TrackSelection {
    stream: Vec<usize>,
    download: Vec<usize>,
    unique: Vec<bool>,
}

fn select_tracks<'a>(tracks: impl Iterator<Item = Option<[&'a str; 4]>>) -> Option<TrackSelection> {
    const STREAM: [&str; 7] = ["mp3", "m4a", "ogg", "opus", "flac", "wav", "aac"];
    const DOWNLOAD: [&str; 7] = ["flac", "wav", "mp3", "m4a", "ogg", "opus", "aac"];
    let rank = |list: &[&str], ext: &str| list.iter().position(|s| *s == ext).unwrap_or(list.len());
    let mut known = HashMap::new();
    let mut groups: Vec<Vec<(usize, &str, &str)>> = Vec::new();
    let mut stem_counts = HashMap::new();
    let mut stems = Vec::new();
    for (index, row) in tracks.enumerate() {
        let [folder, stem, encoding, native] = row?;
        let key = (folder, stem);
        let stem = key.1.to_lowercase();
        let group = *known.entry(key).or_insert_with(|| {
            *stem_counts.entry(stem.clone()).or_insert(0) += 1;
            groups.push(Vec::new());
            groups.len() - 1
        });
        stems.push(stem);
        groups[group].push((index, encoding, native));
    }
    let mut stream = Vec::new();
    let mut download = Vec::new();
    for group in groups {
        stream.push(group.iter().min_by_key(|t| rank(&STREAM, t.1))?.0);
        let mut native: Vec<_> = group.iter().filter(|t| !t.2.is_empty()).collect();
        if native.is_empty() {
            download.push(group.iter().min_by_key(|t| rank(&DOWNLOAD, t.1))?.0);
        } else {
            native.sort_by_key(|t| rank(&DOWNLOAD, t.2));
            download.extend(native.iter().map(|t| t.0));
        }
    }
    stream.sort_unstable();
    let unique = stems.iter().map(|s| stem_counts[s] == 1).collect();
    Some(TrackSelection {
        stream,
        download,
        unique,
    })
}

// Compatibility entry for callers supplying an already validated list of tracks.
pub fn tracks(input: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(input);
    let selection =
        select_tracks((0..r.count()?).map(|_| Some([r.text()?, r.text()?, r.text()?, r.text()?])))?;
    r.finish()?;
    let mut out = indices(selection.stream);
    out.extend(indices(selection.download));
    out.extend(indices(
        selection
            .unique
            .into_iter()
            .enumerate()
            .filter_map(|(i, unique)| unique.then_some(i)),
    ));
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn directory_frames_distinguish_empty_invalid_and_non_utf8() {
        for input in ["", "{broken", "{}", "null", r#"[{"count":"2"}]"#] {
            assert_eq!(tags(input.as_bytes()), Some(vec![0; 4]));
            for prefix in ["va:", "circle:"] {
                assert_eq!(authors(input.as_bytes(), prefix), Some(vec![0; 4]));
            }
        }
        assert_eq!(tags(b"[]"), Some(response(true)));
        assert_eq!(authors(b"[]", "va:"), Some(response(true)));
        assert_eq!(tags(&[255]), None);
        assert_eq!(authors(&[255], "circle:"), None);
    }

    #[test]
    fn tags_keep_slug_choose_translated_label_and_remove_duplicates() {
        let data = r#"[null, {}, {"name":"ABC","count":7,"i18n":{"zh-cn":{"name":"字幕"},"ja-jp":"abc","en-us":"Demo"}}]"#;
        let result = tags(data.as_bytes()).unwrap();
        let mut frame = Reader(&result);
        assert_eq!(frame.int(), Some(1));
        assert_eq!(frame.int(), Some(7));
        assert_eq!(frame.text(), Some("ABC"));
        assert_eq!(frame.text(), Some("字幕"));
        assert_eq!(frame.text(), Some("abc / Demo"));
        assert_eq!(frame.text(), Some("%24tag%3AABC%24"));
        assert!(frame.finish().is_some());
    }

    #[test]
    fn large_track_group_selects_the_last_stream_and_first_download() {
        let count = 100_001;
        let mut request = Vec::new();
        put_int(&mut request, count);
        for i in 0..count {
            let format = if i == count - 1 { "mp3" } else { "wav" };
            for field in ["0", "Intro", format, ""] {
                put_text(&mut request, field);
            }
        }
        assert!(request.len() > crate::MAX_TEXT && request.len() <= crate::MAX_BYTES);
        let n = count as usize;
        assert_eq!(
            tracks(&request),
            Some([indices([n - 1]), indices([0]), indices(0..n)].concat())
        );
    }

    #[test]
    fn empty_tracks_and_equal_rank_downloads_keep_input_order() {
        assert_eq!(tracks(&0_i32.to_be_bytes()), Some(vec![0; 12]));
        let mut request = 3_i32.to_be_bytes().to_vec();
        for row in [
            ["0", "a", "", "wav"],
            ["1", "b", "mp3", ""],
            ["0", "a", "mp3", "wav"],
        ] {
            for field in row {
                put_text(&mut request, field);
            }
        }
        assert_eq!(
            tracks(&request),
            Some([indices([1, 2]), indices([0, 2, 1]), indices([0, 1, 2])].concat())
        );
    }

    #[test]
    fn streams_and_downloads_prefer_different_formats_and_identify_ambiguous_stems() {
        let mut request = 4i32.to_be_bytes().to_vec();
        for row in [
            ["disc1", "A", "wav", "wav"],
            ["disc1", "A", "mp3", "mp3"],
            ["disc2", "a", "flac", ""],
            ["disc2", "B", "ogg", ""],
        ] {
            for field in row {
                put_text(&mut request, field);
            }
        }
        assert_eq!(
            tracks(&request),
            Some([indices([1, 2, 3]), indices([0, 1, 2, 3]), indices([3])].concat())
        );
        request.pop();
        assert!(tracks(&request).is_none());
    }

    #[test]
    fn stable_ties_whitespace_and_form_encoding() {
        let input = r#"[null,{},{"name":"Y"},{"name":"y","count":-2},{"name":" A\u00a0 B+\u200b","count":3}]"#;
        let mut expected = response(true);
        for (count, name, token) in [
            (3, "A B+", "%24va%3AA+B%2B%24"),
            (-1, "Y", "%24va%3AY%24"),
            (-1, "y", "%24va%3Ay%24"),
        ] {
            put_int(&mut expected, count);
            put_text(&mut expected, name);
            put_text(&mut expected, token);
        }
        assert_eq!(authors(input.as_bytes(), "va:"), Some(expected));
    }
}
