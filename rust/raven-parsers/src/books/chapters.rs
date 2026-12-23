use super::*;
use std::collections::HashSet;

pub(super) fn slot_key(slot: &str) -> (i32, i32) {
    let (group, chapter) = slot.split_once('_').unwrap_or((slot, ""));
    let number = |s: &str| s.parse::<i32>().unwrap_or(i32::MAX);
    (number(group), number(chapter))
}

pub fn run(kind: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    match kind {
        // Manwa reads the raw JSON chapter array/envelope directly (no host pre-parse),
        // keeping the lowest sortId for each ID and preserving the first entry on ties.
        303 => manwa2_chapters(r),
        // Guazi JSON-LD entries take precedence. The caller still checks for a
        // truncated catalog and joins lock flags from BOTH sources.
        304 => {
            let mut ids = HashSet::new();
            let mut rows = Vec::new();
            for (i, id) in r.strings()?.into_iter().enumerate() {
                if !id.is_ascii() {
                    return None;
                }
                if ids.insert(id) {
                    rows.push((i, id.parse::<i64>().unwrap_or(i64::MAX)));
                }
            }
            r.finish()?;
            rows.sort_by_key(|row| row.1);
            Some(indices(rows.into_iter().map(|row| row.0)))
        }
        305 => {
            let mut rows = Vec::new();
            for (i, slot) in r.strings()?.into_iter().enumerate() {
                if !slot.is_ascii() {
                    return None;
                }
                rows.push((i, slot_key(slot)));
            }
            r.finish()?;
            rows.sort_by_key(|row| row.1);
            Some(indices(rows.into_iter().map(|row| row.0)))
        }
        306 => hipmh_page(r),
        _ => None,
    }
}

// Fast path for the public Hipmh chapter endpoint. Nonstandard fields (including
// numeric strings or missing IDs) defer to the compatibility parser and its errors.
fn hipmh_page(mut r: Reader<'_>) -> Option<Vec<u8>> {
    use serde_json::Value;
    let page = r.int()?;
    let root: Value = serde_json::from_str(r.text()?).ok()?;
    r.finish()?;
    let data = root.get("data")?;
    fn number(field: Option<&Value>, default: i32) -> Option<i32> {
        match field {
            Some(v) => i32::try_from(v.as_i64()?).ok(),
            None => Some(default),
        }
    }
    if number(root.get("code"), 200)? != 200 || number(data.get("page"), page)? != page {
        return None;
    }
    let items = data.get("items")?.as_array()?;
    let mut out = Vec::new();
    put_int(&mut out, number(data.get("total_pages"), 0)?);
    put_int(&mut out, number(data.get("total"), 0)?);
    put_int(&mut out, items.len() as i32);
    let mut seen = HashSet::new();
    for item in items {
        let id = item.get("hid")?.as_str()?.trim();
        if id.is_empty() {
            return None;
        }
        if !seen.insert(id) {
            continue;
        }
        let title = match item.get("title") {
            None | Some(Value::Null) => "",
            Some(value) => value.as_str()?.trim(),
        };
        put_text(&mut out, id);
        put_text(&mut out, if title.is_empty() { "章节" } else { title });
    }
    Some(out)
}

fn manwa2_chapters(mut r: Reader<'_>) -> Option<Vec<u8>> {
    use serde_json::Value;
    let raw = r.text()?;
    r.finish()?;
    let root: Value = serde_json::from_str(raw).ok()?;
    let items: &[Value] = match &root {
        Value::Array(arr) => arr.as_slice(),
        Value::Object(obj) => obj
            .get("list")
            .and_then(Value::as_array)
            .or_else(|| obj.get("chapters").and_then(Value::as_array))
            .map_or(&[], Vec::as_slice),
        _ => &[],
    };
    fn json_string(value: Option<&Value>) -> String {
        match value {
            Some(Value::String(s)) => s.clone(),
            Some(Value::Number(n)) => n.to_string(),
            Some(Value::Bool(b)) => b.to_string(),
            _ => String::new(),
        }
    }
    let mut rows = Vec::with_capacity(items.len());
    for el in items {
        let Some(obj) = el.as_object() else { continue };
        let id = match obj.get("id") {
            Some(Value::Number(n)) => n
                .as_i64()
                .and_then(|v| i32::try_from(v).ok())
                .map(|v| v.to_string())
                .unwrap_or_else(|| json_string(obj.get("id"))),
            other => json_string(other),
        };
        if id.trim().is_empty() {
            continue;
        }
        let raw_title = [json_string(obj.get("title")), json_string(obj.get("name"))]
            .into_iter()
            .find(|s| !s.trim().is_empty())
            .unwrap_or_else(|| format!("章节 {id}"));
        let title = catalog::clean(&raw_title);
        let sort_id = json_string(obj.get("sortId"))
            .trim()
            .parse::<f64>()
            .unwrap_or(f64::MAX);
        let date = [
            json_string(obj.get("createTime")),
            json_string(obj.get("updateTime")),
            json_string(obj.get("updatedAt")),
        ]
        .into_iter()
        .find(|s| !s.trim().is_empty())
        .unwrap_or_default();
        rows.push((id, title, sort_id, date));
    }
    rows.sort_by(|a, b| a.2.total_cmp(&b.2));
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for (id, title, sort_id, date) in rows {
        if !seen.insert(id.clone()) {
            continue;
        }
        put_text(&mut out, &id);
        put_text(&mut out, &title);
        out.extend_from_slice(&(sort_id.to_bits() as i64).to_be_bytes());
        put_text(&mut out, &date);
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn sort_then_deduplicate() {
        let mut req = Vec::new();
        put_text(
            &mut req,
            r#"[{"id":"a","title":"A late","sortId":"3"},{"id":"b","title":"B","sortId":2},{"id":"a","title":"A first","sortId":"1","createTime":"2026-01-01"},{"id":"c","sortId":2}]"#,
        );
        let bytes = super::super::run(303, &req).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.text(), Some("a"));
        assert_eq!(r.text(), Some("A first"));
        assert_eq!(r.long().map(|b| f64::from_bits(b as u64)), Some(1.0));
        assert_eq!(r.text(), Some("2026-01-01"));
        assert_eq!(r.text(), Some("b"));
        assert_eq!(r.text(), Some("B"));
        assert_eq!(r.long().map(|b| f64::from_bits(b as u64)), Some(2.0));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.text(), Some("c"));
        assert_eq!(r.text(), Some("章节 c"));
        assert_eq!(r.long().map(|b| f64::from_bits(b as u64)), Some(2.0));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.finish(), Some(()));
        for (opcode, keys, expected) in [
            (304, ["10", "2", "2", "1"], vec![3, 1, 0]),
            (305, ["2_1", "1_10", "1_2", "1"], vec![2, 1, 3, 0]),
        ] {
            req.clear();
            put_int(&mut req, 4);
            for key in keys {
                put_text(&mut req, key);
            }
            assert_eq!(super::super::run(opcode, &req), Some(indices(expected)));
        }
    }
    #[test]
    fn hipmh_page_validates_pagination_and_preserves_raw_count() {
        let mut req = Vec::new();
        put_int(&mut req, 1);
        put_text(
            &mut req,
            r#"{"data":{"page":1,"total_pages":2,"items":[{"hid":"1"},{"hid":"1","title":"duplicate"}]}}"#,
        );
        let bytes = hipmh_page(Reader(&req)).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!([r.int(), r.int(), r.int()], [Some(2), Some(0), Some(2)]);
        assert_eq!(r.text(), Some("1"));
        assert_eq!(r.text(), Some("章节"));
        assert_eq!(r.finish(), Some(()));
        req[3] = 2;
        assert_eq!(hipmh_page(Reader(&req)), None);
    }
}
