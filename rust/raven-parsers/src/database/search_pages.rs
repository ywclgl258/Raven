//! Keep titles and URLs in Room. Only the row order and smart-shelf visibility
//! fields are needed to drive the two search passes and their keyset pagination.
use super::{page_query, prefix_terms, shelves::shelf_visible};
use crate::{
    put_int, put_text,
    wire::{indices, Reader},
};
use std::collections::HashSet;

const START: i32 = 0;
const PREFIX: i32 = 1;
const INFIX: i32 = 2;

pub(super) fn next(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let fragment = r.text()?;
    let limit = r.int()?.clamp(0, 200) as usize;
    // Four of SQLite's 999 bindings are reserved. page_query also checks
    // the remaining budget once the prefix exclusions are known.
    let site_count = r.count()?;
    if site_count > 995 {
        return None;
    }
    let hidden = (0..site_count)
        .map(|_| r.text())
        .collect::<Option<HashSet<_>>>()?;
    let pass = r.int()?;
    let excluded = r.int()?;
    let accepted = usize::try_from(r.int()?).ok()?;
    let ceiling = r.long()?;
    let rows = r.count()?;
    if accepted > limit
        || !(0..=accepted as i32).contains(&excluded)
        || !matches!(pass, START | PREFIX | INFIX)
        || (pass == START && (rows != 0 || accepted != 0))
        || (pass != INFIX && excluded != 0)
    {
        return None;
    }
    let page_size = |n: usize| if hidden.is_empty() { n } else { n.max(32) };
    if rows > page_size(limit - accepted) {
        return None;
    }
    let mut selected = Vec::new();
    let mut max_id = Some(ceiling);
    for index in 0..rows {
        let row_id = r.long()?;
        if row_id > max_id? {
            return None;
        }
        max_id = row_id.checked_sub(1);
        let visible = match r.int()? {
            0 => true,
            1 => shelf_visible(&hidden, r.text()?, r.text()?),
            // A disappeared smart shelf cannot establish its privacy policy.
            2 => hidden.is_empty(),
            _ => return None,
        };
        if visible && accepted + selected.len() < limit {
            selected.push(index);
        }
    }
    r.finish()?;
    let total = accepted + selected.len();
    let mut output = indices(selected);
    let more = rows == page_size(limit - accepted) && max_id.is_some();
    let (next_pass, exclude, cursor) = match pass {
        START => (PREFIX, 0, i64::MAX),
        PREFIX | INFIX if more => (pass, excluded, max_id?),
        PREFIX => (INFIX, total as i32, i64::MAX),
        _ => (0, 0, 0),
    };
    let term = if next_pass == PREFIX {
        prefix_terms(fragment)
    } else {
        fragment.to_owned()
    };
    if total == limit || next_pass == 0 || term.is_empty() {
        put_int(&mut output, 0);
        return Some(output);
    }
    put_int(&mut output, next_pass);
    put_int(&mut output, exclude);
    put_text(&mut output, &term);
    output.extend(cursor.to_be_bytes());
    put_int(&mut output, page_size(limit - total) as i32);
    output.extend(page_query(
        if next_pass == PREFIX { -1 } else { exclude },
        site_count as i32,
        true,
        true,
    )?);
    Some(output)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn request(pass: i32, accepted: i32, rows: i32) -> Vec<u8> {
        let mut data = Vec::new();
        put_text(&mut data, "Orbit");
        put_int(&mut data, 2);
        put_int(&mut data, 1);
        put_text(&mut data, "private");
        put_int(&mut data, pass);
        put_int(&mut data, i32::from(pass == INFIX));
        put_int(&mut data, accepted);
        data.extend(60_i64.to_be_bytes());
        put_int(&mut data, rows);
        for i in 0..rows {
            data.extend((60 - i as i64).to_be_bytes());
            put_int(&mut data, 1);
            put_text(&mut data, "");
            put_text(
                &mut data,
                match i {
                    0 => "",
                    1 => "broken",
                    _ => r#"{"siteIds":["public","PRIVATE"]}"#,
                },
            );
        }
        next(Reader(&data)).unwrap()
    }

    #[test]
    fn large_filters_and_missing_shelves_keep_the_visibility_policy() {
        let mut data = Vec::new();
        put_text(&mut data, "Orbit");
        put_int(&mut data, 200);
        put_int(&mut data, 1);
        put_text(&mut data, "private");
        for value in [INFIX, 0, 0] {
            put_int(&mut data, value);
        }
        data.extend(200_i64.to_be_bytes());
        put_int(&mut data, 200);
        let padding = " ".repeat(12_000);
        let filter = format!(r#"{{"siteIds":[{padding}"private"]}}"#);
        for id in (1_i64..=200).rev() {
            data.extend(id.to_be_bytes());
            if id == 2 {
                put_int(&mut data, 2);
            } else {
                put_int(&mut data, 1);
                put_text(&mut data, "");
                put_text(&mut data, if id == 1 { "{}" } else { &filter });
            }
        }
        assert!(data.len() > 2 << 20);
        let page = next(Reader(&data)).unwrap();
        let mut output = Reader(&page);
        assert_eq!(output.int(), Some(1));
        assert_eq!(output.int(), Some(199));
        assert_eq!(output.int(), Some(INFIX));
        assert_eq!(output.int(), Some(0));
        assert_eq!(output.text(), Some("Orbit"));
        assert_eq!(output.long(), Some(0));
        assert_eq!(output.int(), Some(199));
        data.pop();
        assert!(next(Reader(&data)).is_none());
    }

    #[test]
    fn prefix_exclusions_share_the_sqlite_binding_budget_with_hidden_sites() {
        for count in [994, 995, 996] {
            let mut data = Vec::new();
            put_text(&mut data, "Orbit");
            put_int(&mut data, 2);
            put_int(&mut data, count);
            for id in 0..count {
                put_text(&mut data, &id.to_string());
            }
            for value in [PREFIX, 0, 1] {
                put_int(&mut data, value);
            }
            data.extend(60_i64.to_be_bytes());
            put_int(&mut data, 0);
            assert_eq!(next(Reader(&data)).is_some(), count == 994);
        }
    }

    #[test]
    fn hidden_shelves_do_not_consume_the_page_limit_or_end_the_prefix_pass() {
        let page = request(PREFIX, 0, 32);
        let mut output = Reader(&page);
        assert_eq!(output.int(), Some(1));
        assert_eq!(output.int(), Some(0));
        assert_eq!(output.int(), Some(PREFIX));
        assert_eq!(output.int(), Some(0));
        assert_eq!(output.text(), Some("search_text:orbit*"));
        assert_eq!(output.long(), Some(28));
        assert_eq!(output.int(), Some(32));
        assert!(output.text().unwrap().contains("AS shelf_filter"));
        assert_eq!(output.finish(), Some(()));
    }

    #[test]
    fn infix_restarts_at_the_top_and_excludes_only_visible_prefix_rows() {
        let page = request(PREFIX, 0, 3);
        let mut output = Reader(&page);
        assert_eq!(output.int(), Some(1));
        assert_eq!(output.int(), Some(0));
        assert_eq!(output.int(), Some(INFIX));
        assert_eq!(output.int(), Some(1));
        assert_eq!(output.text(), Some("Orbit"));
        assert_eq!(output.long(), Some(i64::MAX));
        assert_eq!(output.int(), Some(32));
        assert!(output.text().unwrap().contains("rowid NOT IN (?)"));
        let done = request(INFIX, 1, 1);
        assert_eq!(done, [1_i32, 0, 0].map(i32::to_be_bytes).concat());
    }
}
