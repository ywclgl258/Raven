//! Stable reorder plans are expressed as source row indices. Unknown and duplicate
//! requested keys are ignored and unspecified rows keep their relative positions.
use crate::{put_int, wire::Reader};
use std::collections::{HashMap, HashSet};

pub(super) fn order(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let delta = r.int()?;
    let len = r.count()?;
    let mut keys = HashMap::new();
    let mut positions = Vec::new();
    for i in 0..len {
        if keys.insert((r.text()?, r.text()?), i).is_some() {
            return None;
        }
        positions.push(r.int()?);
    }
    let count = r.count()?;
    let mut order = Vec::with_capacity(len);
    let mut invalid_move = false;
    if delta != 0 {
        if count != 1 {
            return None;
        }
        let target = (r.text()?, r.text()?);
        let pair = keys.get(&target).and_then(|&from| {
            let to = from.checked_add_signed(delta as isize)?;
            (to < len).then_some((from, to))
        });
        if let Some((from, to)) = pair {
            order.extend(0..len);
            order.remove(from);
            order.insert(to, from);
        } else {
            invalid_move = true;
        }
    } else {
        let mut seen = vec![false; len];
        for _ in 0..count {
            let key = (r.text()?, r.text()?);
            if let Some(index) = keys.remove(&key) {
                seen[index] = true;
                order.push(index);
            }
        }
        order.extend((0..len).filter(|&i| !seen[i]));
    }
    r.finish()?;
    let mut result = vec![0; 4];
    if invalid_move {
        return Some((-1i32).to_be_bytes().to_vec());
    }
    for (i, &source) in order.iter().enumerate() {
        if positions[source] != i as i32 {
            put_int(&mut result, source as i32);
            put_int(&mut result, i as i32);
        }
    }
    let changes = (result.len() - 4) / 8;
    result[..4].copy_from_slice(&(changes as i32).to_be_bytes());
    Some(result)
}

// The search index only stores the single-site filter. Parse the multi-site
// filter on each row before counting it against the visible page size.
#[derive(serde::Deserialize)]
struct SiteFilter {
    #[serde(rename = "siteIds")]
    sites: Option<Vec<String>>,
}

pub(super) fn shelf_visible(hidden: &HashSet<&str>, single: &str, filter: &str) -> bool {
    let is_hidden = |site: &str| {
        let site = site.trim();
        !site.is_empty() && hidden.contains(site.to_lowercase().as_str())
    };
    // A damaged persisted filter cannot establish visibility while locked.
    hidden.is_empty()
        || (!is_hidden(single)
            && (filter.trim().is_empty()
                || serde_json::from_str::<SiteFilter>(filter)
                    .is_ok_and(|f| f.sites.into_iter().flatten().all(|s| !is_hidden(&s)))))
}

pub(super) fn visible(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let hidden: HashSet<&str> = r.strings()?.into_iter().collect();
    let count = r.count()?;
    let mut result = Vec::with_capacity(4 * (count + 1));
    put_int(&mut result, count as i32);
    for _ in 0..count {
        let single = r.text()?;
        let filter = r.text()?;
        let visible = shelf_visible(&hidden, single, filter);
        put_int(&mut result, i32::from(visible));
    }
    r.finish()?;
    Some(result)
}

#[derive(Default)]
struct Summary {
    total: i32,
    completed: i32,
    designated: bool,
    covers: Vec<i32>,
}

// Only ordinals and three flags cross JNI. URLs, private records and IDs stay
// in the host. Preserve the query's stable cover order even across tied rows.
pub(super) fn summaries(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let shelf_count = usize::try_from(r.int()?).ok()?;
    let count = r.count()?;
    let mut summaries = HashMap::<i32, Summary>::new();
    for row in 0..count {
        let key = r.int()?;
        let flags = r.int()?;
        if !(0..=7).contains(&flags) || key < -1 || (key >= 0 && key as usize >= shelf_count) {
            return None;
        }
        if key == -1 {
            continue;
        }
        let summary = summaries.entry(key).or_default();
        summary.total += 1;
        summary.completed += flags & 1;
        if flags & 2 == 0 || summary.designated {
            continue;
        }
        if flags & 4 != 0 {
            summary.designated = true;
            summary.covers.clear();
        }
        if summary.covers.len() < 3 {
            summary.covers.push(row as i32);
        }
    }
    r.finish()?;
    let mut result = Vec::new();
    // Do not depend on the iteration order of the hash table.
    let mut groups: Vec<_> = summaries.into_iter().collect();
    groups.sort_unstable_by_key(|(key, _)| *key);
    for (key, summary) in groups {
        put_int(&mut result, key);
        put_int(&mut result, summary.total);
        put_int(&mut result, summary.completed);
        put_int(&mut result, summary.covers.len() as i32);
        for index in summary.covers {
            put_int(&mut result, index);
        }
    }
    Some(result)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_text;

    fn plan(delta: i32, keys: &[&str]) -> Vec<i32> {
        let mut data = Vec::new();
        put_int(&mut data, delta);
        put_int(&mut data, 3);
        for (position, id) in ["a", "b", "c"].iter().enumerate() {
            put_text(&mut data, "s");
            put_text(&mut data, id);
            put_int(&mut data, position as i32);
        }
        put_int(&mut data, keys.len() as i32);
        for id in keys {
            put_text(&mut data, "s");
            put_text(&mut data, id);
        }
        order(Reader(&data))
            .unwrap()
            .as_chunks::<4>()
            .0
            .iter()
            .map(|s| i32::from_be_bytes(*s))
            .collect()
    }

    #[test]
    fn smart_shelf_visibility_checks_single_and_multi_site_filters_before_paging() {
        let mut input = Vec::new();
        put_int(&mut input, 1);
        put_text(&mut input, "private");
        let rows = [
            ("", ""),
            (" PrIvAtE ", "{}"),
            ("public", r#"{"siteIds":["public"," PRIVATE "]}"#),
            ("", r#"{"siteIds":[], "includeTags":["private"]}"#),
            ("", r#"{"siteIds":["public"]}"#),
            ("", r#"{"siteIds":["private"}"#),
            ("", r#"{"siteIds": [42]}"#),
        ];
        put_int(&mut input, rows.len() as i32);
        for (single, spec) in rows {
            put_text(&mut input, single);
            put_text(&mut input, spec);
        }
        let expected: Vec<u8> = [7i32, 1, 0, 0, 1, 1, 0, 0]
            .into_iter()
            .flat_map(i32::to_be_bytes)
            .collect();
        assert_eq!(visible(Reader(&input)), Some(expected));
        assert!(visible(Reader(&input[..input.len() - 1])).is_none());
        input.push(0);
        assert!(visible(Reader(&input)).is_none());
    }

    #[test]
    fn shelf_counts_and_previews_ignore_orphans_and_prefer_the_designated_cover() {
        let input = [2i32, 7, -1, 3, 1, 2, 1, 1, 0, 3, 0, 2, 0, 6, 0, 2];
        let encoded: Vec<u8> = input.into_iter().flat_map(i32::to_be_bytes).collect();
        let result = summaries(Reader(&encoded)).unwrap();
        let expected = [0i32, 4, 1, 1, 5, 1, 2, 1, 1, 1];
        assert_eq!(
            result,
            expected
                .into_iter()
                .flat_map(i32::to_be_bytes)
                .collect::<Vec<_>>()
        );
        assert!(summaries(Reader(&encoded[..encoded.len() - 1])).is_none());
        for bad in [[1i32, 1, 1, 0], [1, 1, -2, 0], [1, 1, 0, 8]] {
            let bytes: Vec<u8> = bad.into_iter().flat_map(i32::to_be_bytes).collect();
            assert!(summaries(Reader(&bytes)).is_none());
        }
    }

    #[test]
    fn stable_partial_reorder_and_delta_bounds() {
        assert_eq!(plan(0, &["b", "b", "invalid"]), [2, 1, 0, 0, 1]);
        assert_eq!(plan(2, &["a"]), [3, 1, 0, 2, 1, 0, 2]);
        assert_eq!(plan(-1, &["b"]), [2, 1, 0, 0, 1]);
        assert_eq!(plan(-1, &["a"]), [-1]);
        assert_eq!(plan(i32::MAX, &["b"]), [-1]);
        assert_eq!(plan(1, &["missing"]), [-1]);
        assert_eq!(plan(0, &[]), [0]);
    }
}
