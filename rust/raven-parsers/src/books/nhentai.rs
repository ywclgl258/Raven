//! Public v2 responses only. Kotlin binds validated CDN authorities after
//! extracting these records, including on a cached page retry.
use super::*;
use serde_json::Value;

fn text(value: &Value) -> &str {
    value.as_str().unwrap_or_default()
}

fn digits(value: &Value) -> Option<String> {
    match value {
        Value::String(s) if !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit()) => {
            Some(s.clone())
        }
        Value::Number(n) => Some(n.as_u64()?.to_string()),
        _ => None,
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
    let root: Value = serde_json::from_str(r.text()?).ok()?;
    r.finish()?;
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
fn first<'a>(values: impl IntoIterator<Item = &'a Value>) -> &'a str {
    values
        .into_iter()
        .map(text)
        .find(|s| !s.trim().is_empty())
        .unwrap_or_default()
}

fn card(out: &mut Vec<u8>, row: &Value) -> Option<()> {
    put_text(out, &digits(&row["id"])?);
    put_text(out, &digits(&row["media_id"])?);
    let title = &row["title"];
    let english = first([&row["english_title"], &title["english"]]);
    let japanese = first([&row["japanese_title"], &title["japanese"]]);
    let name = if !english.is_empty() {
        english
    } else if !japanese.is_empty() {
        japanese
    } else {
        text(&title["pretty"])
    };
    if name.trim().is_empty() {
        return None;
    }
    put_text(out, name);
    put_text(out, japanese);
    let thumb = &row["thumbnail"];
    put_text(
        out,
        if thumb.is_object() {
            text(&thumb["path"])
        } else {
            text(thumb)
        },
    );
    for key in ["width", "height"] {
        let n = int(&row[format!("thumbnail_{key}")]);
        put_int(out, if n > 0 { n } else { int(&thumb[key]).max(0) });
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
    Some(())
}

pub(super) fn parse(input: &[u8], detail: bool) -> Option<Vec<u8>> {
    let root: Value = serde_json::from_slice(input).ok()?;
    let mut out = Vec::new();
    if !detail {
        let rows = if let Some(items) = root.as_array() {
            items
        } else {
            root["result"].as_array()?
        };
        put_int(&mut out, int(&root["num_pages"]).max(1));
        let header_len = out.len();
        for row in rows {
            let start = out.len();
            if card(&mut out, row).is_none() {
                out.truncate(start);
            }
        }
        if !rows.is_empty() && out.len() == header_len {
            return None;
        }
        return Some(out);
    }
    card(&mut out, &root)?;
    let pages = root["pages"].as_array()?;
    let expected = int(&root["num_pages"]);
    if pages.is_empty() || (expected > 0 && expected as usize != pages.len()) {
        return None;
    }
    put_int(&mut out, pages.len() as i32);
    for (idx, page) in pages.iter().enumerate() {
        // Delegate mismatches so the site's specific error and single-page
        // retry behaviour remain identical.
        if int(&page["number"]) as usize != idx + 1 {
            return None;
        }
        put_text(&mut out, text(&page["path"]));
        put_text(&mut out, first([&page["thumbnail"], &page["thumb_path"]]));
        put_int(&mut out, int(&page["width"]).max(0));
        put_int(&mut out, int(&page["height"]).max(0));
    }
    if let Some(tags) = root["tags"].as_array() {
        for tag in tags {
            let name = text(&tag["name"]);
            if name.trim().is_empty() {
                continue;
            }
            put_text(&mut out, &text(&tag["type"]).to_lowercase());
            put_text(&mut out, name);
            put_int(&mut out, int(&tag["count"]).max(0));
        }
    }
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
            assert_eq!(r.int(), Some(n));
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
            assert_eq!(r.int(), Some(5));
            read_card(&mut r);
            read_card(&mut r);
            assert_eq!(r.finish(), Some(()));
        }
        let mixed = format!("[{ROW},false]");
        assert_eq!(
            parse(mixed.as_bytes(), false),
            parse(format!("[{ROW}]").as_bytes(), false)
        );
    }
    #[test]
    fn listing_distinguishes_empty_from_corrupt_responses() {
        for body in ["[]", r#"{"result":[]}"#] {
            assert_eq!(
                parse(body.as_bytes(), false),
                Some(1i32.to_be_bytes().to_vec())
            );
        }
        for body in [
            "{",
            "{}",
            r#"{"result":{}}"#,
            "[false,null]",
            r#"{"result":[{"id":1}]}"#,
        ] {
            assert!(parse(body.as_bytes(), false).is_none());
        }
    }
    #[test]
    fn detail_refuses_incomplete_or_malformed_responses() {
        for body in ["{", r#"{"id":1}"#] {
            assert!(parse(body.as_bytes(), true).is_none());
        }
        let mismatch = ROW.replace(r#""num_pages":"1""#, r#""num_pages":2"#);
        assert!(parse(mismatch.as_bytes(), true).is_none());
    }
    #[test]
    fn detail_validates_order_and_extracts_pages_tags() {
        let data = parse(ROW.as_bytes(), true).unwrap();
        let mut r = Reader(&data);
        read_card(&mut r);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("galleries/90/1.jpg"));
        assert_eq!(r.text(), Some("t"));
        assert_eq!(r.int(), Some(300));
        assert_eq!(r.int(), Some(600));
        assert_eq!(r.text(), Some("group"));
        assert_eq!(r.text(), Some("Group"));
        assert_eq!(r.int(), Some(8));
        assert!(r.finish().is_some());
        assert!(parse(ROW.replace("\"number\":1", "\"number\":2").as_bytes(), true).is_none());
    }
}
