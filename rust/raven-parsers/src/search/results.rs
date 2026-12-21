//! Ranking and result projections return only tag summaries or offsets into host-owned cards.
use super::space;
use crate::{
    put_int, put_text,
    wire::{indices, Reader},
};
use std::collections::{HashMap, HashSet};

struct Tag<'a> {
    slug: &'a str,
    label: &'a str,
    namespace: &'a str,
    count: i32,
    observed: bool,
}

impl<'a> Tag<'a> {
    fn read(r: &mut Reader<'a>, weight: i32, observed: bool) -> Option<Self> {
        let slug = r.text()?.trim_matches(space);
        let label = r.text()?;
        let namespace = r.text()?;
        Some(Self {
            slug,
            label: if label.trim_matches(space).is_empty() {
                slug
            } else {
                label
            },
            namespace: if namespace.trim_matches(space).is_empty() {
                ""
            } else {
                namespace
            },
            count: weight,
            observed,
        })
    }
}

fn observe<'a>(r: &mut Reader<'a>, tags: &mut HashMap<String, Tag<'a>>, weight: i32) -> Option<()> {
    for _ in 0..r.count()? {
        let tag = Tag::read(r, weight, true)?;
        if tag.slug.is_empty() {
            continue;
        }
        let key = tag.slug.to_lowercase();
        if let Some(first) = tags.get_mut(&key) {
            first.count = first.count.checked_add(weight)?;
            if first.namespace.is_empty() {
                first.namespace = tag.namespace;
            }
        } else {
            tags.insert(key, tag);
        }
    }
    Some(())
}

pub(super) fn trending(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let limit = usize::try_from(r.int()?).ok()?;
    let mut tags = HashMap::new();
    // A cached tag on a hot work carries both its work rank and the site's cache weight.
    for weight in (1..=r.count()?).rev() {
        observe(&mut r, &mut tags, weight as i32)?;
    }
    for _ in 0..r.count()? {
        observe(&mut r, &mut tags, 2)?;
    }
    let fallback = r.count()?;
    if fallback > limit {
        return None;
    }
    for i in 0..fallback {
        let tag = Tag::read(&mut r, (limit - i) as i32, false)?;
        if !tag.slug.is_empty() && tags.len() < limit {
            tags.entry(tag.slug.to_lowercase()).or_insert(tag);
        }
    }
    r.finish()?;

    let mut rows: Vec<_> = tags.into_iter().collect();
    let cmp = |(a, x): &(String, Tag), (b, y): &(String, Tag)| {
        y.observed
            .cmp(&x.observed)
            .then_with(|| y.count.cmp(&x.count))
            .then_with(|| a.encode_utf16().cmp(b.encode_utf16()))
    };
    if rows.len() > limit {
        rows.select_nth_unstable_by(limit, cmp);
        rows.truncate(limit);
    }
    rows.sort_unstable_by(cmp);
    let mut out = Vec::new();
    put_int(&mut out, rows.len() as i32);
    for (_, tag) in rows {
        put_text(&mut out, tag.slug);
        put_text(&mut out, tag.label);
        put_text(&mut out, tag.namespace);
        put_int(&mut out, tag.count);
    }
    Some(out)
}

// Only already-visible items are candidates. The arrival list may still name filtered out
// items or older credential epochs, and repeated keys resolve to the last matching card.
pub(super) fn visible_order(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut visible = HashMap::new();
    for index in 0..r.count()? {
        visible.insert(r.text()?, index);
    }
    let mut order = Vec::new();
    for _ in 0..r.count()? {
        if let Some(&index) = visible.get(r.text()?) {
            order.push(index);
        }
    }
    r.finish()?;
    Some(indices(order))
}

// A plugin-filtered empty page can advance by page number. A page consisting solely of
// repeats may advance only if the cursor changed. The cursor itself never crosses JNI.
pub(super) fn page(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let requested = r.int()?;
    let next = r.int()?;
    let more = r.int()?;
    let cursor_changed = r.int()?;
    if !matches!(more, 0 | 1) || !matches!(cursor_changed, 0 | 1) {
        return None;
    }
    let mut seen = HashSet::new();
    for _ in 0..r.count()? {
        seen.insert(r.text()?);
    }
    let size = r.count()?;
    let mut added = Vec::new();
    for index in 0..size {
        if seen.insert(r.text()?) {
            added.push(index);
        }
    }
    r.finish()?;
    let empty_next = size == 0 && next > requested;
    let progressed = !added.is_empty() || empty_next || cursor_changed == 1;
    let mut out = Vec::new();
    put_int(&mut out, i32::from(more == 1 && progressed));
    put_int(&mut out, i32::from(empty_next));
    out.extend(indices(added));
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::search::run;

    fn strings(out: &mut Vec<u8>, items: &[&str]) {
        put_int(out, items.len() as i32);
        for item in items {
            put_text(out, item);
        }
    }

    #[test]
    fn ranks_observations_above_dictionary_and_preserves_first_case_and_namespace() {
        let mut data = Vec::new();
        put_int(&mut data, 4);
        put_int(&mut data, 1);
        fn group(data: &mut Vec<u8>, values: &[(&str, &str, &str)]) {
            put_int(data, values.len() as i32);
            for &(slug, label, namespace) in values {
                for s in [slug, label, namespace] {
                    put_text(data, s);
                }
            }
        }
        group(
            &mut data,
            &[
                (" Alpha ", "First", " "),
                ("\u{e001}", "", ""),
                ("🦉", "", ""),
                (" ", "", ""),
            ],
        );
        put_int(&mut data, 1);
        group(&mut data, &[("alpha", "Later", "artist")]);
        group(
            &mut data,
            &[("built-in", "Fallback", ""), ("alpha", "", "")],
        );
        let out = run(26, &data).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.int(), Some(4));
        for (slug, label, ns, count) in [
            ("Alpha", "First", "artist", 3),
            ("🦉", "🦉", "", 1),
            ("\u{e001}", "\u{e001}", "", 1),
            ("built-in", "Fallback", "", 4),
        ] {
            assert_eq!(r.text(), Some(slug));
            assert_eq!(r.text(), Some(label));
            assert_eq!(r.text(), Some(ns));
            assert_eq!(r.int(), Some(count));
        }
        assert!(r.finish().is_some());
        data.pop();
        assert!(run(26, &data).is_none());
    }

    #[test]
    fn projects_only_visible_cards_in_arrival_order() {
        let mut data = Vec::new();
        strings(&mut data, &["a", "b", "a"]);
        strings(&mut data, &["gone", "b", "a", "a", "a"]);
        assert_eq!(run(27, &data), Some(indices([1, 2, 2, 2])));
        data.push(0);
        assert!(run(27, &data).is_none());
    }

    #[test]
    fn page_requires_real_progress_and_never_replaces_existing_cards() {
        for (incoming, changed, more, expected, empty_next) in [
            (&["a", "a"][..], 0, 0, &[][..], 0),
            (&["a"], 1, 1, &[], 0),
            (&[], 0, 1, &[], 1),
            (&["b", "a", "b", "c"], 0, 1, &[0, 3], 0),
        ] {
            let mut data = Vec::new();
            for n in [1, 2, 1, changed] {
                put_int(&mut data, n);
            }
            strings(&mut data, &["a"]);
            strings(&mut data, incoming);
            let out = run(28, &data).unwrap();
            let mut r = Reader(&out);
            assert_eq!(r.int(), Some(more));
            assert_eq!(r.int(), Some(empty_next));
            assert_eq!(r.0, indices(expected.iter().copied()));
            data.pop();
            assert!(run(28, &data).is_none());
        }
    }
}
