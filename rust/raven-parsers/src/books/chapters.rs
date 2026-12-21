use super::*;
use std::collections::HashSet;

pub(super) fn slot_key(slot: &str) -> (i32, i32) {
    let (group, chapter) = slot.split_once('_').unwrap_or((slot, ""));
    let number = |s: &str| s.parse::<i32>().unwrap_or(i32::MAX);
    (number(group), number(chapter))
}

pub fn run(kind: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    match kind {
        // Manwa keeps the lowest sortId for each ID, preserving the first entry on ties.
        303 => {
            let mut rows = (0..r.count()?)
                .map(|i| Some((i, r.text()?, f64::from_bits(r.long()? as u64))))
                .collect::<Option<Vec<_>>>()?;
            r.finish()?;
            rows.sort_by(|a, b| a.2.total_cmp(&b.2));
            let mut ids = HashSet::new();
            Some(indices(
                rows.into_iter()
                    .filter(|row| ids.insert(row.1))
                    .map(|row| row.0),
            ))
        }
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

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn sort_then_deduplicate() {
        let mut req = Vec::new();
        put_int(&mut req, 4);
        for (id, n) in [("a", 3.0_f64), ("b", 2.), ("a", 1.), ("c", 2.)] {
            put_text(&mut req, id);
            req.extend_from_slice(&n.to_be_bytes());
        }
        assert_eq!(super::super::run(303, &req), Some(indices([2, 1, 3])));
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
