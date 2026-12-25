use super::space;
use crate::{
    put_int,
    wire::{indices, Reader},
};
use std::cmp::Reverse;
use std::collections::{HashMap, HashSet};

fn flag(r: &mut Reader<'_>) -> Option<bool> {
    match r.int()? {
        0 => Some(false),
        1 => Some(true),
        _ => None,
    }
}

// Match keys identify a work in the library, whereas browse keys distinguish
// cards in the same feed (including video segments and media kinds).
pub(super) fn supplements(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let limit = usize::try_from(r.int()?).ok()?;
    let mut likes = HashSet::new();
    let mut sites = HashSet::new();
    let mut kinds = HashSet::new();
    for _ in 0..r.count()? {
        likes.insert(r.text()?);
        sites.insert(r.text()?);
        kinds.insert(r.text()?);
    }
    let mut seen: HashSet<_> = r.strings()?.into_iter().collect();
    let mut tiers = [Vec::new(), Vec::new(), Vec::new()];
    for i in 0..r.count()? {
        let key = r.text()?;
        let card = r.text()?;
        let site = r.text()?;
        let kind = r.text()?;
        if likes.contains(key) || !seen.insert(card) {
            continue;
        }
        let tier = if sites.contains(site) {
            0
        } else if kinds.contains(kind) {
            1
        } else {
            2
        };
        if tiers[tier].len() < limit {
            tiers[tier].push(i);
        }
    }
    r.finish()?;
    let mut out = Vec::new();
    for (tier, items) in tiers.into_iter().enumerate() {
        for i in items.into_iter().take(limit - out.len() / 8) {
            put_int(&mut out, i as i32);
            put_int(&mut out, tier as i32);
        }
    }
    Some(out)
}

fn tag_matches(r: &mut Reader<'_>, namespace: &str, selected: &str) -> Option<bool> {
    let ns = r.text()?;
    let slug = r.text()?.trim_matches(space);
    let label = r.text()?;
    if ns.trim_matches(space).to_lowercase() != namespace {
        return Some(false);
    }
    let raw = if slug.is_empty() {
        label.trim_matches(space)
    } else {
        slug
    };
    Some(!raw.is_empty() && crate::recommend::bare_tag(raw) == selected)
}

pub(super) fn interests(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let site = r.text()?;
    let kind = r.text()?;
    let section = if flag(&mut r)? { Some(r.text()?) } else { None };
    let target = if flag(&mut r)? {
        Some((r.text()?, r.text()?))
    } else {
        None
    };
    let home: HashSet<_> = r.strings()?.into_iter().collect();
    let mut seen = HashSet::new();
    let mut fresh = Vec::new();
    let mut existing = Vec::new();
    for i in 0..r.count()? {
        let candidate_site = r.text()?;
        let candidate_kind = r.text()?;
        let channel = if flag(&mut r)? { Some(r.text()?) } else { None };
        let valid = flag(&mut r)?;
        let work = r.text()?;
        let mut eligible = valid
            && candidate_site == site
            && kind == candidate_kind
            && (section.is_none() || section == channel);
        if let Some((ns, key)) = target {
            let mut matched = false;
            for _ in 0..r.count()? {
                if eligible && !matched {
                    matched = tag_matches(&mut r, ns, key)?;
                } else {
                    r.text()?;
                    r.text()?;
                    r.text()?;
                }
            }
            eligible &= matched;
        }
        if !eligible || !seen.insert(work) {
            continue;
        }
        let bucket = if home.contains(work) {
            &mut existing
        } else {
            &mut fresh
        };
        if bucket.len() < 6 {
            bucket.push(i);
        }
    }
    r.finish()?;
    if fresh.len() + existing.len() < 3 {
        return Some(indices([]));
    }
    Some(indices(fresh.into_iter().chain(existing).take(6)))
}

pub(super) fn unread(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut follows = HashMap::new();
    for _ in 0..r.count()? {
        let site = r.text()?;
        let id = r.text()?;
        follows.insert(format!("{site}:{id}"), site);
    }
    // Only retain the newest occurrence per card before selecting the first 12.
    let mut rows = HashMap::new();
    for i in 0..r.count()? {
        let read = flag(&mut r)?;
        let series = flag(&mut r)?;
        let source = r.text()?;
        let site = r.text()?;
        let key = r.text()?;
        let time = r.long()?;
        if !read && series && follows.get(source) == Some(&site) {
            let rank = (Reverse(time), i);
            let current = rows.entry(key).or_insert(rank);
            *current = (*current).min(rank);
        }
    }
    r.finish()?;
    let mut rows: Vec<_> = rows.into_values().collect();
    if rows.len() > 12 {
        rows.select_nth_unstable(12);
        rows.truncate(12);
    }
    rows.sort_unstable();
    Some(indices(rows.into_iter().map(|(_, i)| i)))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{put_text, search::run};
    #[test]
    fn supplements_keep_original_order_within_affinity_and_exclude_duplicates() {
        let mut data = Vec::new();
        put_int(&mut data, 3);
        put_int(&mut data, 1);
        for s in ["liked", "A", "video"] {
            put_text(&mut data, s);
        }
        put_int(&mut data, 1);
        put_text(&mut data, "matched");
        put_int(&mut data, 6);
        for row in [
            ["a", "other", "B", "photo"],
            ["b", "kind", "B", "video"],
            ["c", "matched", "A", "video"],
            ["liked", "seen", "A", "video"],
            ["d", "site", "A", "comic"],
            ["a", "other", "B", "photo"],
        ] {
            for s in row {
                put_text(&mut data, s);
            }
        }
        let out = run(29, &data).unwrap();
        let mut r = Reader(&out);
        for expected in [4, 0, 1, 1, 0, 2] {
            assert_eq!(r.int(), Some(expected));
        }
        assert!(r.finish().is_some());
        data.pop();
        assert!(run(29, &data).is_none());
    }

    #[test]
    fn interests_use_namespace_and_prioritize_unseen_works() {
        let mut data = Vec::new();
        put_text(&mut data, "A");
        put_text(&mut data, "photo");
        put_int(&mut data, 0);
        put_int(&mut data, 1);
        put_text(&mut data, "type");
        put_text(&mut data, "my tag");
        put_int(&mut data, 1);
        put_text(&mut data, "home");
        put_int(&mut data, 5);
        for (ns, work) in [
            ("TYPE", "home"),
            ("other", "filtered"),
            ("type", "x"),
            ("type", "x"),
            ("type", "y"),
        ] {
            put_text(&mut data, "A");
            put_text(&mut data, "photo");
            put_int(&mut data, 0);
            put_int(&mut data, 1);
            put_text(&mut data, work);
            put_int(&mut data, 1);
            for s in [ns, " MY__tag ", ""] {
                put_text(&mut data, s);
            }
        }
        assert_eq!(run(90, &data), Some(indices([2, 4, 0])));
        data.push(1);
        assert!(run(90, &data).is_none());
    }

    #[test]
    fn follow_deduplicates_after_time_order_and_rejects_stale_sites() {
        let mut data = Vec::new();
        put_int(&mut data, 1);
        put_text(&mut data, "a");
        put_text(&mut data, "series");
        put_int(&mut data, 5);
        for (read, site, key, time) in [
            (0, "a", "card", 1_i64),
            (1, "a", "read", 8),
            (0, "b", "foreign", 6),
            (0, "a", "next", 2),
            (0, "a", "card", 3),
        ] {
            put_int(&mut data, read);
            put_int(&mut data, 1);
            for s in ["a:series", site, key] {
                put_text(&mut data, s);
            }
            data.extend(time.to_be_bytes());
        }
        assert_eq!(run(93, &data), Some(indices([4, 3])));
    }
}
