//! Public v2 responses only. Kotlin binds validated CDN authorities after
//! extracting these records, including on a cached page retry.
use super::*;
use serde_json::Value;

fn text(value: &Value) -> std::borrow::Cow<'_, str> {
    match value {
        Value::String(s) => s.as_str().into(),
        _ => catalog::primitive(value).into(),
    }
}

fn number(value: &Value) -> Option<i64> {
    value.as_i64().or_else(|| value.as_str()?.parse().ok())
}
fn int(value: &Value) -> i32 {
    number(value)
        .and_then(|v| v.try_into().ok())
        .unwrap_or_default()
}

pub(super) fn comments(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let gallery = r.long()?;
    let page = r.int()?;
    let body = r.text()?;
    r.finish()?;
    Some(comment_page(gallery, page, body).unwrap_or_default())
}

// A valid page always carries next-page and total, even without comments.
fn comment_page(gallery: i64, page: i32, body: &str) -> Option<Vec<u8>> {
    let root: Value = serde_json::from_str(body).ok()?;
    let rows = root["result"].as_array()?;
    let pages = int(&root["num_pages"]);
    let total = number(&root["total"])
        .and_then(|n| i32::try_from(n).ok())
        .filter(|n| *n >= 0)
        .unwrap_or(-1);
    if gallery <= 0 || page <= 0 || rows.len() > 100 || (!rows.is_empty() && pages < page) {
        return None;
    }
    let mut out = Vec::new();
    put_int(
        &mut out,
        if page < pages && !rows.is_empty() {
            page
        } else {
            0
        },
    );
    put_int(&mut out, total);
    let mut seen = std::collections::HashSet::new();
    for row in rows {
        if number(&row["gallery_id"]) != Some(gallery) {
            continue;
        }
        let Some(id) = number(&row["id"]).filter(|n| *n > 0) else {
            continue;
        };
        let body = catalog::clean(&catalog::primitive(&row["body"]));
        if body.is_empty() || !seen.insert(id) {
            continue;
        }
        let name = catalog::clean(&catalog::primitive(&row["poster"]["username"]));
        let epoch = number(&row["post_date"])
            .filter(|v| (1..=253402300799).contains(v))
            .unwrap_or_default();
        out.extend(id.to_be_bytes());
        put_text(&mut out, if name.is_empty() { "匿名" } else { &name });
        put_text(&mut out, &body);
        out.extend(epoch.to_be_bytes());
    }
    if seen.is_empty() && (!rows.is_empty() || (page == 1 && total > 0)) {
        return None;
    }
    Some(out)
}

#[test]
fn invalid_discussions_are_distinct_from_an_empty_page() {
    let frame = |body: &str| {
        let mut data = 7i64.to_be_bytes().to_vec();
        put_int(&mut data, 1);
        put_text(&mut data, body);
        comments(Reader(&data))
    };
    for body in [
        "<html>",
        "{}",
        r#"{"result":[],"total":1}"#,
        r#"{"result":[{"gallery_id":8,"id":1,"body":"x"}],"num_pages":1}"#,
    ] {
        assert_eq!(frame(body), Some(Vec::new()));
    }
    assert_eq!(frame(r#"{"result":[],"total":0}"#), Some(vec![0; 8]));
    assert!(comments(Reader(&[])).is_none());
}

#[test]
fn discussion_excludes_cross_gallery_and_duplicate_comment_ids() {
    let mut data = 7i64.to_be_bytes().to_vec();
    put_int(&mut data, 1);
    put_text(
        &mut data,
        r#"{"num_pages":2,"result":[{"gallery_id":8,"id":1,"body":"X"},{"gallery_id":7,"id":1,"body":"A"},{"gallery_id":7,"id":1,"body":"B"}]}"#,
    );
    let bytes = comments(Reader(&data)).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.int(), Some(1));
    assert_eq!(r.int(), Some(-1));
    assert_eq!(r.long(), Some(1));
    assert_eq!(r.text(), Some("匿名"));
    assert_eq!(r.text(), Some("A"));
    assert_eq!(r.long(), Some(0));
    assert_eq!(r.finish(), Some(()));
}
fn first<'a>(values: impl IntoIterator<Item = &'a Value>) -> std::borrow::Cow<'a, str> {
    values
        .into_iter()
        .map(text)
        .find(|s| !s.trim().is_empty())
        .unwrap_or_default()
}

fn card(out: &mut Vec<u8>, row: &Value, detail: bool) {
    let id = text(&row["id"]);
    let media = text(&row["media_id"]);
    let title = &row["title"];
    let japanese = first([&row["japanese_title"], &title["japanese"]]);
    let name = first([
        &row["english_title"],
        &title["english"],
        &row["japanese_title"],
        &title["japanese"],
        &title["pretty"],
    ]);
    // Gallery retries use the media ID and page even when summary metadata is incomplete.
    if !detail
        && (name.is_empty()
            || [&id, &media]
                .iter()
                .any(|s| s.is_empty() || !s.bytes().all(|b| b.is_ascii_digit())))
    {
        return;
    }
    put_text(out, &id);
    put_text(out, &media);
    put_text(out, &name);
    put_text(out, &japanese);
    let thumb = &row["thumbnail"];
    put_text(
        out,
        &text(if thumb.is_object() {
            &thumb["path"]
        } else {
            thumb
        }),
    );
    for key in ["width", "height"] {
        let n = int(&row[format!("thumbnail_{key}")]);
        put_int(out, if n > 0 { n } else { int(&thumb[key]) });
    }
    put_int(out, int(&row["num_pages"]));
    let favorites = number(&row["num_favorites"]);
    put_int(out, favorites.is_some().into());
    if let Some(n) = favorites {
        out.extend(n.to_be_bytes());
    }
    out.extend(
        number(&row["upload_date"])
            .unwrap_or_default()
            .to_be_bytes(),
    );
}

pub(super) fn parse(input: &[u8], detail: bool) -> Option<Vec<u8>> {
    // Domain errors are complete frames, never a request to run a legacy decoder.
    let Ok(root) = serde_json::from_slice::<Value>(input) else {
        return Some(1i32.to_be_bytes().to_vec());
    };
    if !root.is_object() && (detail || !root.is_array()) {
        return Some(2i32.to_be_bytes().to_vec());
    }
    let mut out = Vec::new();
    put_int(&mut out, 0);
    if !detail {
        let Some(rows) = root.as_array().or_else(|| root["result"].as_array()) else {
            return Some(3i32.to_be_bytes().to_vec());
        };
        put_int(&mut out, int(&root["num_pages"]).max(1));
        put_int(&mut out, rows.len() as i32);
        for row in rows {
            if row.is_object() {
                card(&mut out, row, false);
            }
        }
        return Some(out);
    }
    card(&mut out, &root, true);
    let pages = root["pages"].as_array();
    put_int(&mut out, pages.is_some().into());
    if let Some(pages) = pages {
        put_int(&mut out, pages.len() as i32);
        for page in pages {
            put_int(&mut out, page.is_object().into());
            if !page.is_object() {
                continue;
            }
            put_int(&mut out, int(&page["number"]));
            put_text(&mut out, &text(&page["path"]));
            put_text(&mut out, &first([&page["thumbnail"], &page["thumb_path"]]));
            put_int(&mut out, int(&page["width"]));
            put_int(&mut out, int(&page["height"]));
        }
    }
    let offset = out.len();
    put_int(&mut out, 0);
    let mut count = 0i32;
    if let Some(tags) = root["tags"].as_array() {
        for tag in tags {
            let name = text(&tag["name"]);
            if name.trim().is_empty() {
                continue;
            }
            put_text(&mut out, &text(&tag["type"]).to_lowercase());
            put_text(&mut out, &name);
            put_int(&mut out, int(&tag["count"]));
            count += 1;
        }
    }
    out[offset..offset + 4].copy_from_slice(&count.to_be_bytes());
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    const ROW: &str = r#"{"id":12,"media_id":"90","title":{"english":"Main","japanese":"Alt"},
    "thumbnail":{"path":"galleries/90/t.webp","width":110,"height":200},"thumbnail_width":99,
    "num_pages":"1","num_favorites":3865520072,"upload_date":100,
    "pages":[{"number":1,"path":"galleries/90/1.jpg","thumb_path":"t","width":300,"height":600}],
    "tags":[{"name":"Group","type":"GROUP","count":8}]}"#;
    fn read_card(r: &mut Reader<'_>) {
        for field in ["12", "90", "Main", "Alt", "galleries/90/t.webp"] {
            assert_eq!(r.text(), Some(field));
        }
        for n in [99, 200, 1, 1] {
            assert_eq!(r.int(), Some(n));
        }
        assert_eq!(r.long(), Some(3865520072));
        assert_eq!(r.long(), Some(100));
    }
    #[test]
    fn listing_handles_related_arrays_and_paged_envelopes() {
        for (html, n) in [
            (format!("[{ROW}]"), 1),
            (format!(r#"{{"result":[{ROW}],"num_pages":"5"}}"#), 5),
        ] {
            let data = parse(html.as_bytes(), false).unwrap();
            let mut r = Reader(&data);
            assert_eq!(r.int(), Some(0));
            assert_eq!(r.int(), Some(n));
            assert_eq!(r.int(), Some(1));
            read_card(&mut r);
            assert!(r.finish().is_some());
        }
    }
    #[test]
    fn listing_skips_bad_rows_without_partial_card_fields() {
        for bad in [
            r#"{"id":"bad"}"#,
            r#"{"id":1}"#,
            r#"{"id":1,"media_id":2}"#,
            "false",
        ] {
            let body = format!(r#"{{"num_pages":5,"result":[{ROW},{bad},{ROW}]}}"#);
            let data = parse(body.as_bytes(), false).unwrap();
            let mut r = Reader(&data);
            assert_eq!(r.int(), Some(0));
            assert_eq!(r.int(), Some(5));
            assert_eq!(r.int(), Some(3));
            read_card(&mut r);
            read_card(&mut r);
            assert_eq!(r.finish(), Some(()));
        }
    }

    #[test]
    fn listing_distinguishes_empty_from_corrupt_responses() {
        for (body, count) in [
            ("[]", 0),
            (r#"{"result":[]}"#, 0),
            ("[false,null]", 2),
            (r#"{"result":[{"id":1}]}"#, 1),
        ] {
            let data = parse(body.as_bytes(), false).unwrap();
            let mut r = Reader(&data);
            assert_eq!((r.int(), r.int(), r.int()), (Some(0), Some(1), Some(count)));
            assert_eq!(r.finish(), Some(()));
        }
    }

    #[test]
    fn format_errors_have_explicit_status_frames() {
        for (body, detail, status) in [
            ("{", false, 1i32),
            ("null", false, 2),
            ("{}", false, 3),
            (r#"{"result":{}}"#, false, 3),
            ("{", true, 1),
            ("[]", true, 2),
        ] {
            assert_eq!(
                parse(body.as_bytes(), detail).unwrap(),
                status.to_be_bytes()
            );
        }
    }

    #[test]
    fn detail_distinguishes_missing_and_empty_pages() {
        for present in [false, true] {
            let mut root: Value = serde_json::from_str(ROW).unwrap();
            root.as_object_mut().unwrap().remove("tags");
            if present {
                root["pages"] = serde_json::json!([]);
            } else {
                root.as_object_mut().unwrap().remove("pages");
            }
            let data = parse(root.to_string().as_bytes(), true).unwrap();
            let mut r = Reader(&data);
            assert_eq!(r.int(), Some(0));
            read_card(&mut r);
            assert_eq!(r.int(), Some(present.into()));
            if present {
                assert_eq!(r.int(), Some(0));
            }
            assert_eq!(r.int(), Some(0));
            assert_eq!(r.finish(), Some(()));
        }
    }

    #[test]
    fn detail_preserves_reported_numbers_and_null_slots_for_retries() {
        for (body, count, number) in [
            (ROW.to_owned(), 1, 1),
            (
                ROW.replace(r#"[{"number":1"#, r#"[false,{"number":7"#),
                2,
                7,
            ),
        ] {
            let data = parse(body.as_bytes(), true).unwrap();
            let mut r = Reader(&data);
            assert_eq!(r.int(), Some(0));
            read_card(&mut r);
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.int(), Some(count));
            if count == 2 {
                assert_eq!(r.int(), Some(0));
            }
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.int(), Some(number));
            assert_eq!(r.text(), Some("galleries/90/1.jpg"));
            assert_eq!(r.text(), Some("t"));
            assert_eq!(r.int(), Some(300));
            assert_eq!(r.int(), Some(600));
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.text(), Some("group"));
            assert_eq!(r.text(), Some("Group"));
            assert_eq!(r.int(), Some(8));
            assert!(r.finish().is_some());
        }
    }
}
