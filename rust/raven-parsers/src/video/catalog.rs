use super::{indices, HashSet, LazyLock, Reader, Regex};
use crate::{dom::balanced, put_int, put_text, MAX_BYTES};
use std::collections::{BTreeMap, HashMap};

pub(super) fn rouvideo(rows: &str) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    visit_rouvideo(rows, |fields| write_rou_fields(&mut out, fields))?;
    Some(out)
}

fn write_rou_fields(out: &mut Vec<u8>, fields: BTreeMap<&str, &str>) -> Option<()> {
    put_int(out, fields.len() as i32);
    for (name, value) in fields {
        put_text(out, name);
        put_text(out, value);
    }
    (out.len() <= MAX_BYTES).then_some(())
}

fn rou_fields(row: &str) -> Option<BTreeMap<&str, &str>> {
    let mut fields = BTreeMap::new();
    let field = pattern!(
        r#"\b(id|nameZh|name|duration|viewCount|createdAt|coverImageUrl):\s*(?:"((?:[^"\\]|\\.)*)"|([0-9]+(?:\.[0-9]+)?))"#
    );
    for c in field.captures_iter(row) {
        fields.insert(c.get(1)?.as_str(), c.get(2).or_else(|| c.get(3))?.as_str());
    }
    Some(fields)
}

pub(super) fn rou_metadata(out: &mut Vec<u8>, script: &str) -> Option<()> {
    let Some(marker) = pattern!(r"\bvideo:\s*\$R\[[0-9]+\]=\{").find(script) else {
        put_int(out, 0);
        return Some(());
    };
    let row = balanced(&script[marker.end() - 1..], b'{', b'}')?;
    write_rou_fields(out, rou_fields(row)?)
}

pub(super) fn rou_list_start(script: &str) -> Option<usize> {
    Some(
        pattern!(r"\b(?:latestVideos|videos|relatedVideos):\s*\$R\[[0-9]+\]=\[")
            .find(script)?
            .end()
            - 1,
    )
}

pub(super) fn rou_catalog(
    script: &str,
    mut emit: impl FnMut(BTreeMap<&str, &str>) -> Option<()>,
) -> Option<bool> {
    let start = rou_list_start(script)?;
    let rows = balanced(&script[start..], b'[', b']')?;
    visit_rouvideo(rows, &mut emit)?;
    Some(rows[1..rows.len() - 1].trim().is_empty())
}

fn visit_rouvideo(
    rows: &str,
    mut visit: impl FnMut(BTreeMap<&str, &str>) -> Option<()>,
) -> Option<()> {
    // Scan each string and brace once. Keep rows in opening order, merging the
    // last value of each child field into its parent when the child closes.
    let tokens = pattern!(
        r#"\$R\[[0-9]+\]=\{|[{}]|"(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*'|`(?:[^`\\]|\\.)*`|["'`]"#
    );
    let mut depth = 0usize;
    let mut open: Vec<(usize, usize)> = Vec::new();
    let mut pending: Vec<BTreeMap<&str, &str>> = Vec::new();
    let mut cursor = 0;
    for token in tokens.find_iter(rows) {
        match token.as_str() {
            "{" => depth += 1,
            "}" => {
                if let Some(&(level, index)) = open.last() {
                    if level == depth {
                        pending[index].extend(rou_fields(&rows[cursor..token.start()])?);
                        cursor = token.end();
                        open.pop();
                        if let Some(&(_, parent)) = open.last() {
                            let (parents, child) = pending.split_at_mut(index);
                            parents[parent].extend(&child[0]);
                        } else {
                            for fields in pending.drain(..) {
                                visit(fields)?;
                            }
                        }
                    }
                }
                depth = depth.checked_sub(1)?;
            }
            marker if marker.starts_with('$') => {
                if let Some(&(_, parent)) = open.last() {
                    pending[parent].extend(rou_fields(&rows[cursor..token.start()])?);
                }
                depth += 1;
                open.push((depth, pending.len()));
                pending.push(BTreeMap::new());
                cursor = token.end();
            }
            quote if quote.len() == 1 => return None,
            _ => (),
        }
    }
    open.is_empty().then_some(())
}

pub(super) fn archive(script: &str) -> Vec<u8> {
    let mut order = Vec::new();
    let mut fields = HashMap::new();
    for c in pattern!(r#"\b(video_(?:alt_)?url[0-9]*(?:_text)?)['"]?\s*:\s*['"]([^'"]+)['"]"#)
        .captures_iter(script)
    {
        if let (Some(key), Some(value)) = (c.get(1), c.get(2)) {
            let key = key.as_str();
            if fields.insert(key, value.as_str()).is_none() && !key.ends_with("_text") {
                order.push(key);
            }
        }
    }
    let mut out = Vec::new();
    for key in order {
        let label = format!("{key}_text");
        put_text(&mut out, fields[key]);
        put_text(
            &mut out,
            fields.get(label.as_str()).copied().unwrap_or_default(),
        );
    }
    out
}

pub(super) fn episode(
    out: &mut Vec<u8>,
    index: i32,
    code: &str,
    line: &str,
    title: &str,
) -> Option<()> {
    let default;
    let title = if title.is_empty() {
        default = format!("第{index}集");
        &default
    } else {
        title
    };
    // A single source name applies to many episodes. Check the expanded size before
    // copying it, including the three string length prefixes and the episode number.
    if out.len() + 16 + code.len() + line.len() + title.len() > MAX_BYTES {
        return None;
    }
    put_int(out, index);
    put_text(out, code);
    put_text(out, line);
    put_text(out, title);
    Some(())
}

pub(super) fn huazi(mut reader: Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    // A negative sentinel distinguishes a single chunk from the original source count.
    // Named episodes reference the host's string by position, avoiding repeated metadata.
    if reader.0.starts_with(&(-1_i32).to_be_bytes()) {
        reader.int()?;
        let offset = reader.int()?;
        let count = i32::try_from(reader.count()?).ok()?;
        if offset < 0 || offset.checked_add(count).is_none() {
            return None;
        }
        for slot in 1..=count {
            let number = offset + slot;
            let title = match reader.int()? {
                0 => continue,
                1 => format!("第{number}集"),
                2 => String::new(),
                _ => return None,
            };
            put_int(&mut out, number);
            put_text(&mut out, &title);
        }
        reader.finish()?;
        return Some(out);
    }
    let mut seen = HashMap::new();
    for _ in 0..reader.count()? {
        let code = reader.text()?;
        let source = reader.text()?;
        let line = if source.is_empty() { code } else { source };
        let numbers = seen.entry(code).or_insert_with(HashSet::new);
        for index in 1..=reader.count()? {
            match reader.int()? {
                0 => continue,
                1 => (),
                _ => return None,
            }
            let name = reader.text()?;
            if code.is_empty() || !numbers.insert(index) {
                continue;
            }
            episode(&mut out, index as i32, code, line, name)?;
        }
    }
    reader.finish()?;
    Some(out)
}

// LeakGallery cards must have one unambiguous video record. Never infer a file from a preview.
pub(super) fn public_videos(mut reader: Reader<'_>) -> Option<Vec<u8>> {
    let mut videos = HashMap::new();
    for index in 0..reader.count()? {
        let id = reader.text()?;
        let video = reader.int()? == 1;
        if id.is_empty() {
            continue;
        }
        videos
            .entry(id)
            .and_modify(|value| *value = None)
            .or_insert(video.then_some(index));
    }
    reader.finish()?;
    let mut selected: Vec<_> = videos.into_values().flatten().collect();
    selected.sort_unstable();
    Some(indices(selected))
}

// Kotlin toIntOrNull consumes UTF-16 chars. Each BMP decimal block starts at zero.
fn mx_number(raw: &str) -> Option<i32> {
    if raw.is_ascii() {
        return raw.parse().ok();
    }
    const ZEROS: &[u32] = &[
        0x30, 0x660, 0x6f0, 0x7c0, 0x966, 0x9e6, 0xa66, 0xae6, 0xb66, 0xbe6, 0xc66, 0xce6, 0xd66,
        0xde6, 0xe50, 0xed0, 0xf20, 0x1040, 0x1090, 0x17e0, 0x1810, 0x1946, 0x19d0, 0x1a80, 0x1a90,
        0x1b50, 0x1bb0, 0x1c40, 0x1c50, 0xa620, 0xa8d0, 0xa900, 0xa9d0, 0xa9f0, 0xaa50, 0xabf0,
        0xff10,
    ];
    raw.strip_prefix('+')
        .unwrap_or(raw)
        .chars()
        .try_fold(0_i32, |n, c| {
            let code = u32::from(c);
            let index = ZEROS.partition_point(|&zero| zero <= code).checked_sub(1)?;
            let digit = code - ZEROS[index];
            if digit >= 10 {
                return None;
            }
            n.checked_mul(10)?.checked_add(digit as i32)
        })
}

pub(super) fn mxfuns(mut reader: Reader<'_>) -> Option<Vec<u8>> {
    let key = reader.text()?;
    let mut names = HashMap::new();
    for _ in 0..reader.count()? {
        let id = reader.text()?;
        let name = reader.text()?;
        if let Some(track) = mx_number(id) {
            names.insert(track, name);
        }
    }
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for _ in 0..reader.count()? {
        let path = reader.strings()?;
        let title = reader.text()?;
        let ["anime", raw_id, "play", line, file] = path.as_slice() else {
            continue;
        };
        let Some(number) = file.strip_suffix(".html") else {
            continue;
        };
        let (Some(n), Some(track)) = (mx_number(number), mx_number(line)) else {
            continue;
        };
        if n <= 0
            || track <= 0
            || title == "立即播放"
            || raw_id.strip_suffix(".html").unwrap_or(raw_id) != key
            || !key.bytes().all(|b| b.is_ascii_alphanumeric())
            || key.is_empty()
            || !seen.insert((n, track))
        {
            continue;
        }
        let id = track.to_string();
        let default;
        let name = if let Some(line) = names.get(&track).filter(|s| !s.trim().is_empty()) {
            *line
        } else {
            default = format!("线路 {id}");
            &default
        };
        let title = if title.trim().is_empty() { "" } else { title };
        episode(&mut out, n, &id, name, title)?;
    }
    reader.finish()?;
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn catalog_quotes_and_nested_rows() {
        let data =
            rouvideo(r#"[$R[1]={id:3,name:"a\"}b",extra:{count:7}},$R[2]={id:"4"}]"#).unwrap();
        let mut r = Reader(&data);
        assert_eq!(r.int(), Some(2));
        let fields: HashMap<_, _> = (0..2)
            .map(|_| (r.text().unwrap(), r.text().unwrap()))
            .collect();
        assert_eq!(fields["name"], r#"a\"}b"#);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("id"));
        assert_eq!(r.text(), Some("4"));
        assert!(r.finish().is_some());
        let nested = rouvideo("$R[1]={x:$R[2]={id:1}}").unwrap();
        let mut r = Reader(&nested);
        for _ in 0..2 {
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.text(), Some("id"));
            assert_eq!(r.text(), Some("1"));
        }
        assert!(r.finish().is_some());
        assert!(rouvideo("$R[1]={id:1").is_none());
    }

    #[test]
    fn nested_loader_scans_large_padding_once_and_preserves_opening_order() {
        let rows = format!(
            r#"[{}id:1,pad:"{}$R[99]={{"{} ,id:2}},$R[3]={{id:3}}]"#,
            "$R[1]={x:".repeat(10),
            "x".repeat(2 << 20),
            "}".repeat(9),
        );
        let data = rouvideo(&rows).unwrap();
        let mut r = Reader(&data);
        for id in ["2"].into_iter().chain(["1"; 9]).chain(["3"]) {
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.text(), Some("id"));
            assert_eq!(r.text(), Some(id));
        }
        r.finish().unwrap();
    }

    #[test]
    fn archive_matches_labels_after_reassignment() {
        let data = archive("video_url:'x', video_url_text:'HD',video_alt_url:'alt', video_url:'y'");
        let mut r = Reader(&data);
        for s in ["y", "HD", "alt", ""] {
            assert_eq!(r.text(), Some(s));
        }
        assert!(r.finish().is_some());
    }

    #[test]
    fn huazi_chunk_preserves_absolute_numbers_and_title_references() {
        let packet = |offset| {
            [-1, offset, 3, 0, 1, 2]
                .into_iter()
                .flat_map(i32::to_be_bytes)
                .collect::<Vec<_>>()
        };
        let data = huazi(Reader(&packet(600_000))).unwrap();
        let mut r = Reader(&data);
        assert_eq!(r.int(), Some(600_002));
        assert_eq!(r.text(), Some("第600002集"));
        assert_eq!(r.int(), Some(600_003));
        assert_eq!(r.text(), Some(""));
        r.finish().unwrap();
        assert!(huazi(Reader(&packet(i32::MAX))).is_none());
        assert!(huazi(Reader(&packet(-1))).is_none());
    }

    #[test]
    fn episodes_retain_gaps_and_first_duplicate() {
        let mut req = Vec::new();
        put_int(&mut req, 2);
        for name in ["", "duplicate"] {
            put_text(&mut req, "A");
            put_text(&mut req, "");
            put_int(&mut req, 2);
            put_int(&mut req, 0);
            put_int(&mut req, 1);
            put_text(&mut req, name);
        }
        let data = huazi(Reader(&req)).unwrap();
        let mut r = Reader(&data);
        assert_eq!(r.int(), Some(2));
        for s in ["A", "A", "第2集"] {
            assert_eq!(r.text(), Some(s));
        }
        assert!(r.finish().is_some());
    }

    #[test]
    fn mxfuns_normalizes_decimal_tracks_and_skips_invalid_numbers() {
        let mut req = Vec::new();
        put_text(&mut req, "AB");
        put_int(&mut req, 1);
        put_text(&mut req, "２");
        put_text(&mut req, "HD");
        put_int(&mut req, 5);
        for (line, file) in [
            ("²", "1.html"),
            ("2", "２147483648.html"),
            ("０", "1.html"),
            ("+０٢", "१3.html"),
            ("2", "13.html"),
        ] {
            put_int(&mut req, 5);
            for field in ["anime", "AB", "play", line, file, ""] {
                put_text(&mut req, field);
            }
        }
        let data = mxfuns(Reader(&req)).unwrap();
        let mut r = Reader(&data);
        assert_eq!(r.int(), Some(13));
        for field in ["2", "HD", "第13集"] {
            assert_eq!(r.text(), Some(field));
        }
        r.finish().unwrap();
    }

    #[test]
    fn mxfuns_restricts_series_and_preserves_preferred_line() {
        let mut req = Vec::new();
        put_text(&mut req, "AB");
        put_int(&mut req, 1);
        put_text(&mut req, "1");
        put_text(&mut req, "优质");
        put_int(&mut req, 4);
        for (key, title) in [
            ("AB", "立即播放"),
            ("AB2", "x"),
            ("AB", ""),
            ("AB", "duplicate"),
        ] {
            put_int(&mut req, 5);
            for s in ["anime", key, "play", "01", "3.html", title] {
                put_text(&mut req, s);
            }
        }
        let data = mxfuns(Reader(&req)).unwrap();
        let mut result = Reader(&data);
        assert_eq!(result.int(), Some(3));
        for s in ["1", "优质", "第3集"] {
            assert_eq!(result.text(), Some(s));
        }
        assert!(result.finish().is_some());
    }

    #[test]
    fn omit_conflicting_non_video_and_missing_ids() {
        let mut req = Vec::new();
        put_int(&mut req, 5);
        for (id, is_video) in [("1", 1), ("2", 1), ("3", 0), ("1", 0), ("", 1)] {
            put_text(&mut req, id);
            put_int(&mut req, is_video);
        }
        assert_eq!(public_videos(Reader(&req)), Some(indices([1])));
    }
}
