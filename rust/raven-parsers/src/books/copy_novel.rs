//! Discovery, book and volume metadata. Authentication, protected chapter downloads
//! and API envelope errors stay with the host.
use super::catalog::{field, primitive};
use super::*;
use serde_json::Value;

// Keep raw line bounds rather than decoding or retaining every chapter string.
// Server [start_lines, end_lines) counts include empty lines and trailing separators.
pub(super) fn line_index(input: &[u8]) -> Option<Vec<u8>> {
    // Even an empty valid volume has one line, so zero denotes an unusable index.
    if std::str::from_utf8(input).is_err() {
        return Some(vec![0; 4]);
    }
    let mut start = if input.starts_with(b"\xef\xbb\xbf") {
        3
    } else {
        0
    };
    let mut out = vec![0; 4];
    let mut i = start;
    loop {
        while i < input.len() && !matches!(input[i], b'\r' | b'\n') {
            i += 1;
        }
        if out.len() + 8 > crate::MAX_BYTES {
            return Some(vec![0; 4]);
        }
        put_int(&mut out, start as i32);
        put_int(&mut out, i as i32);
        if i == input.len() {
            break;
        }
        i += if input[i..].starts_with(b"\r\n") {
            2
        } else {
            1
        };
        start = i;
    }
    let count = (out.len() - 4) / 8;
    out[..4].copy_from_slice(&(count as i32).to_be_bytes());
    Some(out)
}

#[test]
fn lines_preserve_blank_rows_lone_cr_crlf_and_interior_bom() {
    let bytes = "\u{feff}甲\r\n\n\u{feff}乙\r末尾\n".as_bytes();
    let out = super::run(323, bytes).unwrap();
    let mut r = Reader(&out);
    assert_eq!(r.int(), Some(5));
    for expected in ["甲", "", "\u{feff}乙", "末尾", ""] {
        let start = r.int().unwrap() as usize;
        let end = r.int().unwrap() as usize;
        assert_eq!(&bytes[start..end], expected.as_bytes());
    }
    assert!(r.finish().is_some());
}

#[test]
fn invalid_utf8_has_no_line_ranges() {
    assert_eq!(super::run(323, &[0xf0, 0x9f]), Some(vec![0; 4]));
    let bytes = super::run(323, b"").unwrap();
    let mut r = Reader(&bytes);
    assert_eq!((r.int(), r.int(), r.int()), (Some(1), Some(0), Some(0)));
    r.finish().unwrap();
}

// Plan public catalog endpoints together, preserving the author's two fallbacks.
// Only the host resolves dynamic theme names and attaches headers or credentials.
pub(super) fn requests(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let limit = r.int()?;
    let offset = r.long()?;
    let ordering = r.text()?;
    let theme = r.text()?;
    let query = r.text()?;
    let scope = r.text()?;
    let tag = r.text()?;
    r.finish()?;
    if limit < 1 || offset < 0 || !matches!(ordering, "-datetime_updated" | "-popular") {
        return None;
    }
    let mut out = Vec::new();
    let size = limit.to_string();
    let start = offset.to_string();
    let mut add = |search: bool, mode: &str, category: &str| {
        put_int(&mut out, i32::from(search));
        let mut params = Vec::new();
        if search {
            params.push(("q", query));
            params.push(("q_type", mode));
            if !category.is_empty() {
                params.push(("theme", category));
            }
        } else {
            params.push(("ordering", ordering));
        }
        params.push(("limit", size.as_str()));
        params.push(("offset", start.as_str()));
        if !search {
            if !category.is_empty() {
                params.push(("theme", category));
            }
            if mode == "author" {
                params.push(("author", query));
            }
        }
        put_int(&mut out, params.len() as i32);
        for (key, value) in params {
            put_text(&mut out, key);
            put_text(&mut out, value);
        }
    };
    if query.is_empty() {
        add(false, "", theme);
    } else {
        if scope == "AUTHOR" {
            add(false, "author", theme);
            add(true, "author", theme);
        } else if scope == "TAG" && !tag.is_empty() {
            add(false, "", tag);
        }
        add(true, "", theme);
    }
    Some(out)
}

#[test]
fn ranked_author_requests_include_keyword_fallback_and_long_offsets() {
    let mut data = Vec::new();
    put_int(&mut data, 18);
    data.extend_from_slice(&5_000_000_000_i64.to_be_bytes());
    for field in ["-popular", "books", "Name", "AUTHOR", ""] {
        put_text(&mut data, field);
    }
    let bytes = super::run(326, &data).unwrap();
    let mut r = Reader(&bytes);
    for (search, pairs) in [
        (
            0,
            [
                "ordering",
                "-popular",
                "limit",
                "18",
                "offset",
                "5000000000",
                "theme",
                "books",
                "author",
                "Name",
            ],
        ),
        (
            1,
            [
                "q",
                "Name",
                "q_type",
                "author",
                "theme",
                "books",
                "limit",
                "18",
                "offset",
                "5000000000",
            ],
        ),
        (
            1,
            [
                "q",
                "Name",
                "q_type",
                "",
                "theme",
                "books",
                "limit",
                "18",
                "offset",
                "5000000000",
            ],
        ),
    ] {
        assert_eq!(r.int(), Some(search));
        assert_eq!(r.count(), Some(pairs.len() / 2));
        for field in pairs {
            assert_eq!(r.text(), Some(field));
        }
    }
    assert!(r.finish().is_some());
    data.pop();
    assert!(super::run(326, &data).is_none());
}

fn number(value: &Value) -> Option<i32> {
    primitive(value).parse().ok()
}

/// Reuse the exact grouping rules of the chapter list, but emit only the
/// chosen entry and its two neighbours when opening a chapter. The volume is
/// read from raw JSON (`id`/`prev`/`next`/`name`/`contents`).
pub(super) fn selected_chapter(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let target = r.int()?;
    let last = r.int()?;
    if !(0..=1).contains(&last) {
        return None;
    }
    let volume: Value = serde_json::from_str(r.text()?).ok()?;
    r.finish()?;
    let id = primitive(&volume["id"]);
    let prev = primitive(&volume["prev"]);
    let next = primitive(&volume["next"]);
    let mut previous = None;
    let mut selected = None;
    let mut following = None;
    let mut group = Vec::new();
    volume_groups(&volume, |index, title, urls| {
        if selected.is_none() || last == 1 || index <= target {
            previous = selected.replace(index);
            group.clear();
            write_group(&mut group, index, title, urls);
        } else if following.is_none() {
            following = Some(index);
        }
    })?;
    let mut out = Vec::new();
    put_int(&mut out, i32::from(selected.is_some()));
    if selected.is_some() {
        let prior = match previous {
            Some(n) => format!("{id}-e{n}"),
            None if !prev.is_empty() => format!("{prev}-last"),
            None => String::new(),
        };
        let after = following.map_or_else(|| next.clone(), |n| format!("{id}-e{n}"));
        put_text(&mut out, &prior);
        put_text(&mut out, &after);
        out.extend(group);
    }
    Some(out)
}

#[test]
fn open_enclosing_image_and_last_entry_without_shipping_the_whole_volume() {
    let volume = r#"{"id":"7","name":"Volume","prev":"6","next":"8","contents":[
        {"name":"Volume Start","content_type":1},
        {"name":"Illustration","content_type":2,"content":"invalid"},
        {"name":"","content_type":2,"content":"http://example.invalid/i"},
        {"name":"Final","content_type":1}]}"#;
    let open = |target: i32, last: i32| {
        let mut input = Vec::new();
        put_int(&mut input, target);
        put_int(&mut input, last);
        put_text(&mut input, volume);
        super::run(334, &input).unwrap()
    };
    for (target, last, prev, next, index, title) in [
        (0, 0, "6-last", "7-e1", 0, "Start"),
        (2, 0, "7-e0", "7-e3", 1, "Illustration"),
        (0, 1, "7-e1", "8", 3, "Final"),
        (100, 0, "7-e1", "8", 3, "Final"),
    ] {
        let bytes = open(target, last);
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some(prev));
        assert_eq!(r.text(), Some(next));
        assert_eq!(r.int(), Some(index));
        assert_eq!(r.int(), Some(i32::from(index == 1)));
        assert_eq!(r.text(), Some(title));
        if index == 1 {
            assert_eq!(r.text(), Some("https://example.invalid/i"));
        }
        r.finish().unwrap();
    }
}

/// A direct author/theme match takes precedence over the text fallback even
/// when every hit is removed by a local category filter. Search endpoints
/// instead decide whether to retry using the filtered set.
pub(super) fn search_page(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let direct = r.int()?;
    let last = r.int()?;
    if !matches!(direct, 0 | 1) || !matches!(last, 0 | 1) {
        return None;
    }
    let total = r.int()?;
    let theme = r.text()?;
    let raw = r.text()?.trim();
    let category = raw.strip_prefix("theme_").unwrap_or(raw);
    let keys: Vec<_> = [theme, category]
        .into_iter()
        .filter(|s| !s.trim().is_empty())
        .map(str::to_lowercase)
        .collect();
    let count = r.count()?;
    let mut selected = Vec::new();
    for index in 0..count {
        let mut keep = keys.is_empty();
        for _ in 0..r.count()? {
            let slug = r.text()?;
            let label = r.text()?;
            if !keep {
                keep = keys.contains(&slug.to_lowercase()) || keys.contains(&label.to_lowercase());
            }
        }
        if keep {
            selected.push(index);
        }
    }
    r.finish()?;
    let accept = last == 1
        || total > 0
        || if direct == 1 {
            count > 0
        } else {
            !selected.is_empty()
        };
    let mut out = Vec::new();
    put_int(&mut out, i32::from(accept));
    out.extend(indices(selected));
    Some(out)
}

#[test]
fn retries_depend_on_the_route_and_filtered_rows() {
    let select = |direct: i32, last: i32, total: i32, slug: &str| {
        let mut packet = Vec::new();
        for v in [direct, last, total] {
            put_int(&mut packet, v);
        }
        put_text(&mut packet, "fiction");
        put_text(&mut packet, "theme_奇幻");
        put_int(&mut packet, 2);
        put_int(&mut packet, 0);
        put_int(&mut packet, 1);
        put_text(&mut packet, slug);
        put_text(&mut packet, "other");
        super::run(399, &packet).unwrap()
    };
    for (direct, last, total, slug, accept, expected) in [
        (0, 0, 0, "none", 0, vec![]),
        (1, 0, 0, "none", 1, vec![]),
        (0, 1, 0, "none", 1, vec![]),
        (0, 0, 9, "none", 1, vec![]),
        (0, 0, 0, "FICTION", 1, vec![1]),
        (0, 0, 0, "奇幻", 1, vec![1]),
    ] {
        let bytes = select(direct, last, total, slug);
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(accept));
        assert_eq!(r.0, indices(expected));
    }
    assert!(super::run(399, &[0; 4]).is_none());
}

fn tags(out: &mut Vec<u8>, values: &Value) {
    let tags = values.as_array().map(Vec::as_slice).unwrap_or_default();
    let offset = out.len();
    put_int(out, 0);
    let mut count = 0_i32;
    for tag in tags {
        let name = field(tag, &["name"]);
        if name.is_empty() {
            continue;
        }
        put_text(out, &field(tag, &["path_word"]));
        put_text(out, &name);
        count += 1;
    }
    out[offset..offset + 4].copy_from_slice(&count.to_be_bytes());
}

pub fn catalog(input: &[u8], themes: bool) -> Option<Vec<u8>> {
    // Only op 361 has a validity flag. Theme pagination (362) keeps its original header.
    match catalog_page(input, themes) {
        None if !themes => Some(0_i32.to_be_bytes().to_vec()),
        page => page,
    }
}

fn catalog_page(input: &[u8], themes: bool) -> Option<Vec<u8>> {
    let root: Value = serde_json::from_slice(input).ok()?;
    if !root["code"].is_null() && number(&root["code"]) != Some(200) {
        return None;
    }
    let results = root.get("results")?;
    let list = results["list"].as_array()?;
    let mut out = Vec::new();
    if !themes {
        put_int(&mut out, 1);
    }
    put_int(&mut out, number(&results["total"]).unwrap_or(0));
    let offset = number(&results["offset"]);
    if offset.is_some_and(|n| n < 0) {
        return None;
    }
    put_int(&mut out, offset.unwrap_or(-1));
    if themes {
        put_int(&mut out, list.len() as i32);
    }
    let header = out.len();
    for item in list {
        let obj = if !themes && item["book"].is_object() {
            &item["book"]
        } else {
            item
        };
        let slug = field(obj, &["path_word"]);
        let name = field(obj, &["name"]);
        if slug.is_empty() || (!themes && name.is_empty()) {
            continue;
        }
        put_text(&mut out, &slug);
        put_text(&mut out, &name);
        if themes {
            let count = number(&obj["count"]);
            if count.is_some_and(|n| n < 0) {
                return None;
            }
            put_int(&mut out, count.unwrap_or(-1));
        } else {
            for key in ["cover", "datetime_updated", "brief"] {
                put_text(&mut out, &field(obj, &[key]));
            }
            let popular = primitive(&obj["popular"])
                .parse::<i64>()
                .unwrap_or_default();
            out.extend_from_slice(&popular.max(0).to_be_bytes());
            tags(&mut out, &obj["author"]);
            tags(&mut out, &obj["theme"]);
        }
    }
    (list.is_empty() || out.len() > header).then_some(out)
}

#[test]
fn catalog_error_flag_is_distinct_from_an_empty_page() {
    for body in [
        "",
        "[]",
        "{}",
        r#"{"results":{"list":null}}"#,
        r#"{"results":{"list":[],"offset":-1}}"#,
        r#"<html>no data</html>"#,
        r#"{"code":403,"results":{"list":[]}}"#,
        r#"{"code":200,"results":{}}"#,
        r#"{"code":200,"results":{"list":[{"unknown":"value"}]}}"#,
    ] {
        let bytes = super::run(361, body.as_bytes()).unwrap();
        assert_eq!(bytes, 0_i32.to_be_bytes());
        assert!(super::run(362, body.as_bytes()).is_none());
    }
    let bytes = super::run(361, br#"{"code":200,"results":{"list":[]}}"#).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!((r.int(), r.int(), r.int()), (Some(1), Some(0), Some(-1)));
    r.finish().unwrap();
}

fn write_volume(out: &mut Vec<u8>, row: &Value) -> Option<bool> {
    let id = primitive(&row["id"]);
    if id.is_empty() {
        return Some(false);
    }
    put_text(out, &id);
    for key in ["name", "prev", "next"] {
        put_text(out, &primitive(&row[key]));
    }
    let contents = row["contents"]
        .as_array()
        .map(Vec::as_slice)
        .unwrap_or_default();
    put_int(out, contents.len() as i32);
    // Empty rows are intentional. Dropping them would change subsequent deep-link indices.
    for entry in contents {
        put_text(out, &primitive(&entry["name"]));
        put_int(out, number(&entry["content_type"]).unwrap_or(0));
        put_text(out, &primitive(&entry["content"]));
        put_int(out, number(&entry["start_lines"]).unwrap_or(-1));
        put_int(out, number(&entry["end_lines"]).unwrap_or(-1));
        if out.len() > crate::MAX_BYTES {
            return None;
        }
    }
    Some(true)
}

pub fn volume(input: &[u8]) -> Option<Vec<u8>> {
    // Only standalone volumes reserve an empty id for invalid data.
    let Ok(entry) = serde_json::from_slice(input) else {
        return Some(vec![0; 4]);
    };
    let mut out = Vec::new();
    if !write_volume(&mut out, &entry)? {
        put_text(&mut out, "");
    }
    Some(out)
}

pub fn book(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let book: Value = serde_json::from_str(r.text()?).ok()?;
    let volumes: Value = serde_json::from_str(r.text()?).ok()?;
    r.finish()?;
    if !book.is_object() {
        return None;
    }
    let mut out = Vec::new();
    for key in ["name", "cover", "brief", "datetime_updated"] {
        put_text(&mut out, &primitive(&book[key]));
    }
    let popularity = primitive(&book["popular"])
        .parse::<i64>()
        .unwrap_or_default()
        .max(0);
    out.extend_from_slice(&popularity.to_be_bytes());
    for key in ["status", "region"] {
        put_text(&mut out, &primitive(&book[key]["display"]));
    }
    for key in ["author", "theme", "parodies"] {
        tags(&mut out, &book[key]);
    }
    for row in volumes.as_array()? {
        write_volume(&mut out, row)?;
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn preserves_empty_slots_and_does_not_echo_download_parameters() {
        let bytes=volume(br#"{"id":3,"contents":[null,{"content_type":"1","name":"C","start_lines":" 1 ","end_lines":4}],"txt_addr":"omitted"}"#).unwrap();
        let mut r = Reader(&bytes);
        for expected in ["3", "", "", ""] {
            assert_eq!(r.text(), Some(expected));
        }
        assert_eq!(r.int(), Some(2));
        for expected in [("", 0, "", -1, -1), ("C", 1, "", 1, 4)] {
            let row = (
                r.text().unwrap(),
                r.int().unwrap(),
                r.text().unwrap(),
                r.int().unwrap(),
                r.int().unwrap(),
            );
            assert_eq!(row, expected);
        }
        r.finish().unwrap();
    }

    #[test]
    fn malformed_or_unidentified_volume_returns_only_an_empty_id() {
        for body in ["", "{", "null", r#"{"name":"missing id"}"#, r#"{"id":""}"#] {
            assert_eq!(volume(body.as_bytes()), Some(vec![0; 4]));
        }
    }
    #[test]
    fn books_unwrap_nested_hits_and_ignore_non_book_rows() {
        let body=br#"{"code":200,"results":{"list":[null,{},{"book":{"name":"book","path_word":"b","brief":"desc","popular":"99","author":[{"name":"a"}],"theme":[{"path_word":"s","name":"tag"}]}}],"offset":18,"total":"30"}}"#;
        let bytes = catalog(body, false).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(30));
        assert_eq!(r.int(), Some(18));
        for s in ["b", "book", "", "", "desc"] {
            assert_eq!(r.text(), Some(s));
        }
        assert_eq!(r.long(), Some(99));
        for (slug, name) in [("", "a"), ("s", "tag")] {
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.text(), Some(slug));
            assert_eq!(r.text(), Some(name));
        }
        assert_eq!(r.finish(), Some(()));
        assert_eq!(
            catalog(br#"{"code":210,"results":{"list":[]}}"#, false),
            Some(0_i32.to_be_bytes().to_vec())
        );
        assert_eq!(
            catalog(br#"{"code":"401","results":{"list":[]}}"#, true),
            None
        );
    }
    #[test]
    fn themes_use_unfiltered_row_count_for_the_next_offset() {
        let bytes = catalog(
            br#"{"results":{"list":[null,{"path_word":"one","count":"22"}],"total":3}}"#,
            true,
        )
        .unwrap();
        let mut r = Reader(&bytes);
        for n in [3, -1, 2] {
            assert_eq!(r.int(), Some(n));
        }
        assert_eq!(r.text(), Some("one"));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.int(), Some(22));
        assert_eq!(r.finish(), Some(()));
    }
}
