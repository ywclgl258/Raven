//! Portable backup reconciliation. Keys are opaque integers allocated within a
//! single invocation. Record text, names, queries, URLs and credentials never enter
//! these routines. Return source indices and the few changed scalar fields.
use crate::{
    put_int,
    wire::{indices, Reader},
};
use std::cmp::Reverse;
use std::collections::{HashMap, HashSet};

mod collections;

pub fn run(kind: i32, input: &[u8]) -> Option<Vec<u8>> {
    let mut reader = Reader(input);
    let limit = usize::try_from(reader.int()?).ok()?;
    match kind {
        60 | 61 | 69 => recent(reader, limit, kind),
        62 => keep_local(reader, limit),
        63 => sessions(reader, limit),
        64 => annotations(reader, limit),
        65 => shelf(reader, limit),
        66 => searches(reader, limit),
        67 => bookmarks(reader),
        68 => progress(reader, limit),
        400..=419 => collections::run(kind, reader, limit),
        _ => None,
    }
}

fn flag(reader: &mut Reader<'_>) -> Option<bool> {
    match reader.int()? {
        0 => Some(false),
        1 => Some(true),
        _ => None,
    }
}

fn counts(reader: &mut Reader<'_>) -> Option<(usize, usize)> {
    let local = reader.count()?;
    let total = reader.count()?;
    (local <= total).then_some((local, total))
}

fn min_positive(a: i64, b: i64) -> i64 {
    if a <= 0 {
        b.max(0)
    } else if b > 0 {
        a.min(b)
    } else {
        a
    }
}

fn newer(now: i64, previous: i64, incoming: bool) -> bool {
    now > previous || (incoming && now == previous)
}

#[derive(Clone, Copy)]
struct Recent {
    row: usize,
    site: i32,
    stamp: i64,
    read: bool,
}

fn recent(mut reader: Reader<'_>, limit: usize, kind: i32) -> Option<Vec<u8>> {
    let (local, total) = counts(&mut reader)?;
    let mut slots = HashMap::new();
    let mut rows = Vec::<Recent>::new();
    for row in 0..total {
        let key = reader.int()?;
        let site = if kind == 61 { 0 } else { reader.int()? };
        let stamp = reader.long()?;
        let read = kind == 61 && flag(&mut reader)?;
        let slot = *slots.entry(key).or_insert(rows.len());
        if slot == rows.len() {
            rows.push(Recent {
                row,
                site,
                stamp,
                read,
            });
        } else {
            let item = &mut rows[slot];
            if kind == 69 {
                item.stamp = min_positive(item.stamp, stamp);
            } else {
                if newer(stamp, item.stamp, row >= local) {
                    item.stamp = stamp;
                    item.row = row;
                }
                item.read |= read;
            }
        }
    }
    reader.finish()?;
    // Preserve original key order on timestamp ties, and site encounter order for
    // records with equal times across sites. Blocked terms use site lexical rank.
    if kind == 69 {
        rows.sort_by_key(|r| (r.site, Reverse(r.stamp)));
    } else {
        rows.sort_by_key(|r| (Reverse(r.stamp), r.site));
    }
    let mut counts = HashMap::new();
    let retained = rows.into_iter().filter(|r| {
        let count = counts.entry(r.site).or_insert(0);
        *count += 1;
        *count <= limit
    });
    if kind == 60 {
        return Some(indices(retained.map(|r| r.row)));
    }
    let mut out = Vec::new();
    for item in retained {
        put_int(&mut out, item.row as i32);
        if kind == 61 {
            put_int(&mut out, i32::from(item.read));
        } else {
            out.extend_from_slice(&item.stamp.to_be_bytes());
        }
    }
    Some(out)
}

fn keep_local(mut r: Reader<'_>, limit: usize) -> Option<Vec<u8>> {
    let mut local = Vec::new();
    let mut incoming = Vec::new();
    for row in 0..r.count()? {
        if flag(&mut r)? {
            local.push(row)
        } else {
            incoming.push(row)
        }
    }
    r.finish()?;
    Some(indices(local.into_iter().chain(incoming).take(limit)))
}

fn sessions(mut r: Reader<'_>, limit: usize) -> Option<Vec<u8>> {
    let mut seen = HashSet::new();
    let mut selected = Vec::new();
    for row in 0..r.count()? {
        let key = r.int()?;
        let time = r.long()?;
        if seen.insert(key) {
            selected.push((row, time))
        }
    }
    r.finish()?;
    selected.sort_by_key(|pair| Reverse(pair.1));
    Some(indices(selected.into_iter().take(limit).map(|pair| pair.0)))
}

#[derive(Clone, Copy)]
struct Annotation {
    id: i64,
    index: usize,
    updated: i64,
}

fn annotations(mut r: Reader<'_>, limit: usize) -> Option<Vec<u8>> {
    let (local, n) = counts(&mut r)?;
    let mut slots = HashMap::new();
    let mut anchors = HashMap::new();
    let mut legacy = HashSet::new();
    let mut rows = Vec::<Annotation>::new();
    let mut next = 1_i64;
    for index in 0..n {
        let id = r.long()?;
        let anchor = r.int()?;
        let legacy_key = r.int()?;
        let assign = flag(&mut r)?;
        let updated = r.long()?;
        let unique = legacy_key < 0 || legacy.insert(legacy_key);
        if index < local {
            let slot = *slots.entry(id).or_insert(rows.len());
            let entry = Annotation { id, index, updated };
            if slot == rows.len() {
                rows.push(entry)
            } else {
                rows[slot] = entry
            }
            anchors.insert(anchor, slot);
            continue;
        }
        if index == local {
            next = slots.keys().copied().max().unwrap_or(0).wrapping_add(1);
        }
        if !unique {
            continue;
        }
        if let Some(&slot) = anchors.get(&anchor) {
            let current = &mut rows[slot];
            if updated > current.updated {
                current.index = index;
                current.updated = updated;
            }
        } else {
            let id = if (1..i64::MAX).contains(&id) && !slots.contains_key(&id) {
                id
            } else {
                if next <= 0 || next >= i64::MAX - limit as i64 {
                    next = 1
                }
                while slots.contains_key(&next) {
                    next = next.checked_add(1)?;
                }
                let allocated = next;
                next = next.checked_add(1)?;
                allocated
            };
            let slot = rows.len();
            rows.push(Annotation { id, index, updated });
            slots.insert(id, slot);
            if assign {
                anchors.insert(anchor, slot);
            }
        }
    }
    r.finish()?;
    rows.sort_by_key(|a| Reverse(a.updated));
    let mut out = Vec::new();
    for row in rows.into_iter().take(limit) {
        put_int(&mut out, row.index as i32);
        out.extend_from_slice(&row.id.to_be_bytes());
    }
    Some(out)
}

#[derive(Clone, Copy)]
struct Item {
    key: i32,
    index: i32,
    position: i32,
    added: i64,
    completed: bool,
    changed: Option<i64>,
}

fn shelf(mut r: Reader<'_>, limit: usize) -> Option<Vec<u8>> {
    let (local, total) = counts(&mut r)?;
    let local_changed = r.long()?;
    let incoming_changed = r.long()?;
    let mut items = Vec::new();
    for i in 0..total {
        let key = r.int()?;
        let position = r.int()?;
        let added = r.long()?;
        let completed = flag(&mut r)?;
        let changed = if flag(&mut r)? { Some(r.long()?) } else { None };
        items.push(Item {
            key,
            index: i as i32,
            position,
            added,
            completed,
            changed,
        });
    }
    r.finish()?;
    let mut slots = HashMap::new();
    let mut pairs = Vec::<(Item, Option<Item>)>::new();
    let (left, right) = items.split_at_mut(local);
    for side in [left, right] {
        side.sort_by_key(|item| (item.position, item.added));
        let mut seen = HashSet::new();
        for &item in side.iter() {
            if !seen.insert(item.key) {
                continue;
            }
            let slot = *slots.entry(item.key).or_insert(pairs.len());
            if slot == pairs.len() {
                pairs.push((item, None))
            } else {
                pairs[slot].1 = Some(item)
            }
        }
    }
    let mut out = Vec::new();
    for (first, second) in pairs.into_iter().take(limit) {
        let mut winner = first;
        let mut other = -1;
        if let Some(second) = second {
            let recency = incoming_changed
                .cmp(&local_changed)
                .then_with(|| second.added.cmp(&first.added));
            if recency.is_lt() {
                other = second.index
            } else {
                winner = second;
                other = first.index
            }
            winner.added = min_positive(first.added, second.added);
            winner.changed = first.changed.max(second.changed);
            winner.completed = match winner.changed {
                Some(_) if winner.changed == first.changed => first.completed,
                Some(_) => second.completed,
                None if recency.is_eq() => first.completed || second.completed,
                None => winner.completed,
            };
        }
        put_int(&mut out, winner.index);
        put_int(&mut out, other);
        out.extend_from_slice(&winner.added.to_be_bytes());
        put_int(&mut out, i32::from(winner.completed));
        put_int(&mut out, i32::from(winner.changed.is_some()));
        if let Some(time) = winner.changed {
            out.extend_from_slice(&time.to_be_bytes())
        }
    }
    Some(out)
}

struct Search {
    index: usize,
    created: i64,
    checked: Option<i64>,
    local: bool,
}

fn searches(mut r: Reader<'_>, limit: usize) -> Option<Vec<u8>> {
    let (local, total) = counts(&mut r)?;
    let mut slots = HashMap::new();
    let mut rows = Vec::new();
    for index in 0..total {
        let key = r.int()?;
        let created = r.long()?;
        let checked = if flag(&mut r)? { Some(r.long()?) } else { None };
        let slot = *slots.entry(key).or_insert(rows.len());
        let item = Search {
            index,
            created,
            checked,
            local: index < local,
        };
        if slot == rows.len() {
            rows.push(item)
        } else if index < local {
            rows[slot] = item;
        } else {
            let old = &mut rows[slot];
            if checked.unwrap_or(created) >= old.checked.unwrap_or(old.created) {
                old.index = index;
            }
            old.created = min_positive(old.created, created);
            old.checked = old.checked.max(checked);
        }
    }
    r.finish()?;
    let over = rows.len() > limit;
    rows.sort_by_key(|entry| (over && !entry.local, Reverse(entry.created)));
    let mut out = Vec::new();
    for item in rows.into_iter().take(limit) {
        put_int(&mut out, item.index as i32);
        out.extend_from_slice(&item.created.to_be_bytes());
        put_int(&mut out, i32::from(item.checked.is_some()));
        if let Some(time) = item.checked {
            out.extend_from_slice(&time.to_be_bytes())
        }
    }
    Some(out)
}

#[derive(Clone, Copy)]
struct Bookmark {
    index: i32,
    time: i64,
    fields: [i32; 3],
    mask: i32,
    extent: i64,
}

impl Bookmark {
    fn combine(mut self, other: Self) -> Self {
        for (field, source) in self.fields.iter_mut().enumerate() {
            if self.mask & (1 << field) == 0 {
                *source = other.fields[field];
            }
        }
        self.mask |= other.mask;
        self.extent = self.extent.max(other.extent);
        self
    }

    fn write_sources(self, out: &mut Vec<u8>) {
        put_int(out, self.index);
        for source in self.fields {
            put_int(out, source);
        }
    }
}

fn bookmarks(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let (local, total) = counts(&mut r)?;
    let mut slots = HashMap::new();
    let mut rows = Vec::new();
    for i in 0..total {
        let key = r.int()?;
        let time = r.long()?;
        let mask = r.int()?;
        let extent = r.long()?;
        let item = Bookmark {
            index: i as i32,
            time,
            fields: [i as i32; 3],
            mask,
            extent,
        };
        let slot = *slots.entry(key).or_insert(rows.len());
        if slot == rows.len() {
            rows.push(item);
            continue;
        }
        let old = rows[slot];
        rows[slot] = if newer(time, old.time, i >= local) {
            item.combine(old)
        } else {
            old.combine(item)
        };
    }
    r.finish()?;
    let mut out = Vec::new();
    for item in rows {
        item.write_sources(&mut out);
        out.extend_from_slice(&item.extent.to_be_bytes());
    }
    Some(out)
}

#[derive(Clone, Copy)]
struct Progress {
    row: i32,
    site: i32,
    stamp: i64,
    work: i32,
    series: bool,
    fields: [i32; 3],
    merged: bool,
}

fn progress(mut r: Reader<'_>, limit: usize) -> Option<Vec<u8>> {
    let (local, n) = counts(&mut r)?;
    let mut slots = HashMap::new();
    let mut items = Vec::new();
    for i in 0..n {
        let key = r.int()?;
        let site = r.int()?;
        let stamp = r.long()?;
        let work = r.int()?;
        let mask = r.int()?;
        let fields = std::array::from_fn(|bit| if mask & (1 << bit) == 0 { -1 } else { i as i32 });
        let item = Progress {
            row: i as i32,
            site,
            stamp,
            work,
            series: mask & 1 != 0,
            fields,
            merged: false,
        };
        let slot = *slots.entry(key).or_insert(items.len());
        if slot == items.len() {
            items.push(item);
            continue;
        }
        let old = items[slot];
        let (mut winner, other) = if newer(stamp, old.stamp, i >= local) {
            (item, old)
        } else {
            (old, item)
        };
        if !winner.series || !other.series || winner.work == other.work {
            for (field, source) in winner.fields.iter_mut().enumerate() {
                if *source < 0 {
                    *source = other.fields[field];
                }
            }
            if !winner.series && other.series {
                winner.series = true;
                winner.work = other.work;
            }
            winner.merged = true;
        }
        items[slot] = winner;
    }
    r.finish()?;
    // Cap works, not chapters. Lexical work ordinals are prepared by the host.
    let mut latest = HashMap::<(i32, i32), i64>::new();
    for item in &items {
        let stamp = latest.entry((item.site, item.work)).or_insert(item.stamp);
        *stamp = (*stamp).max(item.stamp);
    }
    let mut groups: Vec<_> = latest.into_iter().collect();
    groups.sort_unstable_by_key(|&((site, work), stamp)| (site, Reverse(stamp), work));
    let mut kept = HashSet::new();
    for site in groups.chunk_by(|a, b| a.0 .0 == b.0 .0) {
        kept.extend(site.iter().take(limit).map(|row| row.0));
    }
    items.retain(|item| kept.contains(&(item.site, item.work)));
    items.sort_by_key(|item| (Reverse(item.stamp), item.site));
    let mut out = Vec::new();
    for item in items {
        put_int(&mut out, item.row);
        put_int(&mut out, i32::from(item.merged));
        if item.merged {
            for source in item.fields {
                put_int(&mut out, source)
            }
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ints(out: &mut Vec<u8>, values: &[i32]) {
        for &n in values {
            put_int(out, n);
        }
    }
    fn stamp(out: &mut Vec<u8>, time: i64) {
        out.extend_from_slice(&time.to_be_bytes());
    }
    fn packet(header: &[i32]) -> Vec<u8> {
        let mut bytes = Vec::new();
        ints(&mut bytes, header);
        bytes
    }

    #[test]
    fn subscriptions_keep_local_order_and_enrich_blank_labels_and_urls() {
        let mut data = packet(&[2, 2, 4, 0]);
        for (key, site, order, mask, time) in [
            (0, 1, 8, 4, 5),
            (0, 1, 1, 0, 9),
            (0, 0, 2, 7, 6),
            (0, 1, 3, 7, 3),
        ] {
            ints(&mut data, &[key, site, order, mask]);
            stamp(&mut data, time);
            ints(&mut data, &[0, 0, 0]);
        }
        let mut expected = packet(&[1, 3, 3, 0]);
        stamp(&mut expected, 3);
        ints(&mut expected, &[0, 0, 0, 2, 2, 2, 0]);
        stamp(&mut expected, 6);
        ints(&mut expected, &[0, 0, 0]);
        assert_eq!(run(400, &data), Some(expected));
    }

    #[test]
    fn series_joins_chapters_by_identity_before_capping_and_keeps_update_schedule() {
        let mut data = packet(&[1, 1, 2, 2]);
        ints(&mut data, &[0, 1, 0, 1]);
        stamp(&mut data, 12);
        ints(&mut data, &[0, 1]);
        stamp(&mut data, 30);
        ints(&mut data, &[0, 0, 2, 2, 2, 0, 1, 0, 6]);
        stamp(&mut data, 3);
        ints(&mut data, &[1]);
        stamp(&mut data, 99);
        ints(&mut data, &[0, 0, 1, 3, 2, 3, 4]);
        let mut expected = packet(&[0, 0, 1, 1]);
        stamp(&mut expected, 3);
        ints(&mut expected, &[1]);
        stamp(&mut expected, 99);
        ints(&mut expected, &[1]);
        stamp(&mut expected, 30);
        ints(&mut expected, &[0, 1, 2, 0, 3]);
        assert_eq!(run(401, &data), Some(expected));
        data.pop();
        assert!(run(401, &data).is_none());
    }

    #[test]
    fn image_merge_reserves_only_surviving_local_ids() {
        let mut data = packet(&[3, 2, 5]);
        for (key, id, stamp_ms, mask, retained) in [
            (0, 0, 3, 7, 1),
            (0, 1, 6, 6, 1),
            (0, 2, 6, 4, 1),
            (1, 1, 8, 7, 0),
            (2, 0, 4, 7, 0),
        ] {
            ints(&mut data, &[key, id]);
            stamp(&mut data, stamp_ms);
            ints(&mut data, &[mask, retained]);
        }
        assert_eq!(
            run(402, &data),
            Some(packet(&[3, 3, 3, 3, -1, 2, 0, 1, 2, 1, 4, 4, 4, 4, 4]))
        );
        data[..4].copy_from_slice(&1_i32.to_be_bytes());
        assert_eq!(run(402, &data), Some(packet(&[2, 0, 1, 2, 1])));
    }

    #[test]
    fn translations_prefer_incoming_on_ties_and_reject_older_entries() {
        let mut data = packet(&[5, 2, 5]);
        for (key, time) in [(0, 3), (0, 3), (0, 3), (1, 5), (0, 1)] {
            put_int(&mut data, key);
            stamp(&mut data, time);
        }
        assert_eq!(run(403, &data), Some(indices([3, 2])));
    }

    #[test]
    fn preference_overrides_keep_first_key_order_and_reject_invalid_tokens() {
        assert_eq!(
            run(407, &packet(&[5, 0, 1, 0, 2, 1])),
            Some(indices([2, 4, 3]))
        );
        assert!(run(407, &packet(&[1, 1])).is_none());
        assert!(run(407, &packet(&[1, -1])).is_none());
    }

    #[test]
    fn legacy_bookmarks_preserve_distinct_named_rows_before_removing_anonymous_duplicates() {
        let mut data = packet(&[3, 2, 6]);
        for (key, time, local) in [
            (1, 1, 1),
            (1, 5, 0),
            (1, 9, 0),
            (2, 3, 0),
            (2, 10, 0),
            (3, 4, 0),
        ] {
            put_int(&mut data, key);
            stamp(&mut data, time);
            put_int(&mut data, local);
        }
        assert_eq!(run(406, &data), Some(indices([0, 1, 5])));
        data[..4].copy_from_slice(&4_i32.to_be_bytes());
        assert_eq!(run(406, &data), Some(indices([1, 5, 3, 0])));
    }

    #[test]
    fn smart_shelf_last_definition_keeps_local_priority_on_overflow() {
        let mut data = packet(&[2, 1, 4]);
        for (key, time, pinned) in [(0, 12, 1), (1, 9, 1), (0, 1, 0), (2, 2, 0)] {
            put_int(&mut data, key);
            stamp(&mut data, time);
            put_int(&mut data, pinned);
        }
        assert_eq!(run(404, &data), Some(indices([2, 1])));
    }

    #[test]
    fn shelves_preserve_imported_customization_and_reserve_system_space() {
        let mut data = packet(&[2, 2, 4]);
        for (info, created, modified) in [
            ([0, 1, 1, 0, 0, 0], 100, 100),
            ([1, 0, 0, 0, 0, 0], 20, 20),
            ([0, 1, 0, 1, 0, 1], 2, 3),
            ([2, 0, 0, 1, 0, 0], 55, 55),
        ] {
            ints(&mut data, &info);
            stamp(&mut data, created);
            stamp(&mut data, modified);
        }
        let mut expected = packet(&[2, 1, 1, 1]);
        stamp(&mut expected, 2);
        stamp(&mut expected, 100);
        ints(&mut expected, &[1, 0, 0, 0]);
        stamp(&mut expected, 20);
        stamp(&mut expected, 20);
        assert_eq!(run(405, &data), Some(expected));
        data[..4].copy_from_slice(&1_i32.to_be_bytes());
        assert!(run(405, &data).is_none());
    }

    #[test]
    fn per_site_cap_and_timestamp_ties() {
        let mut data = packet(&[2, 4, 6]);
        for (key, site, time) in [
            (1, 0, 4),
            (2, 1, 4),
            (1, 0, 4),
            (3, 0, 4),
            (4, 0, 8),
            (3, 0, 4),
        ] {
            ints(&mut data, &[key, site]);
            stamp(&mut data, time);
        }
        assert_eq!(run(60, &data), Some(indices([4, 0, 1])));
        data[..4].copy_from_slice(&3_i32.to_be_bytes());
        assert_eq!(run(60, &data), Some(indices([4, 0, 5, 1])));
        data.pop();
        assert!(run(60, &data).is_none());
    }

    #[test]
    fn inbox_keeps_read_and_original_order_on_ties() {
        let mut data = packet(&[4, 1, 3]);
        for (key, read) in [(2, 1), (1, 0), (2, 0)] {
            put_int(&mut data, key);
            stamp(&mut data, 12);
            put_int(&mut data, read);
        }
        assert_eq!(run(61, &data), Some(packet(&[2, 1, 1, 0])));
    }

    #[test]
    fn local_items_have_priority_when_full() {
        let data = packet(&[3, 5, 0, 1, 0, 1, 0]);
        assert_eq!(run(62, &data), Some(indices([1, 3, 0])));
        assert!(run(62, &packet(&[1, 1, 2])).is_none());
    }

    #[test]
    fn sessions_distinct_before_sort_and_limit() {
        let mut data = packet(&[3, 5]);
        for (key, time) in [(0, 3), (1, 8), (0, 3), (2, 8), (3, 1)] {
            put_int(&mut data, key);
            stamp(&mut data, time);
        }
        assert_eq!(run(63, &data), Some(indices([1, 3, 0])));
    }

    #[test]
    fn annotation_local_ids_survive_edits_and_legacy_duplicates() {
        let mut data = packet(&[100, 1, 5]);
        for (id, key, legacy, updated) in [
            (7, 1, -1, 1),
            (8, 1, -1, 4),
            (7, 2, -1, 3),
            (0, 3, 0, 2),
            (0, 3, 0, 2),
        ] {
            stamp(&mut data, id);
            ints(&mut data, &[key, legacy, i32::from(id > 0)]);
            stamp(&mut data, updated);
        }
        let bytes = run(64, &data).unwrap();
        let mut r = Reader(&bytes);
        for (row, id) in [(1, 7), (2, 8), (3, 9)] {
            assert_eq!(r.int(), Some(row));
            assert_eq!(r.long(), Some(id));
        }
        assert!(r.finish().is_some());
    }

    #[test]
    fn shelf_order_explicit_completion_and_earliest_added() {
        let mut data = packet(&[20, 2, 3]);
        stamp(&mut data, 2);
        stamp(&mut data, 3);
        for (key, pos, time, completed, changed) in
            [(1, 2, 4, 1, 10), (2, 1, 5, 0, 3), (1, 0, 6, 0, 9)]
        {
            ints(&mut data, &[key, pos]);
            stamp(&mut data, time);
            ints(&mut data, &[completed, 1]);
            stamp(&mut data, changed);
        }
        let bytes = run(65, &data).unwrap();
        let mut r = Reader(&bytes);
        for (winner, other, added, done, changed) in [(1, -1, 5, 0, 3), (2, 0, 4, 1, 10)] {
            assert_eq!(r.int(), Some(winner));
            assert_eq!(r.int(), Some(other));
            assert_eq!(r.long(), Some(added));
            assert_eq!(r.int(), Some(done));
            assert_eq!(r.int(), Some(1));
            assert_eq!(r.long(), Some(changed));
        }
        assert!(r.finish().is_some());
    }

    #[test]
    fn saved_search_overflow_does_not_evict_local_entries() {
        let mut data = packet(&[1, 1, 3]);
        for (key, time, checked) in [(0, 2, 4), (1, 100, 101), (0, 1, 5)] {
            put_int(&mut data, key);
            stamp(&mut data, time);
            put_int(&mut data, 1);
            stamp(&mut data, checked);
        }
        let bytes = run(66, &data).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(r.int(), Some(2));
        assert_eq!(r.long(), Some(1));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.long(), Some(5));
        assert!(r.finish().is_some());
    }

    #[test]
    fn bookmarks_inherit_missing_text_and_largest_extent() {
        let mut data = packet(&[3, 1, 3]);
        for (time, fields, total) in [(1, 1, 30), (2, 2, 10), (3, 4, 20)] {
            put_int(&mut data, 1);
            stamp(&mut data, time);
            put_int(&mut data, fields);
            stamp(&mut data, total);
        }
        let mut expected = packet(&[2, 0, 1, 2]);
        stamp(&mut expected, 30);
        assert_eq!(run(67, &data), Some(expected));
    }

    #[test]
    fn reading_keeps_all_chapters_of_selected_work_and_inherits_metadata() {
        let mut data = packet(&[1, 2, 4]);
        for (key, stamp_ms, work, mask) in [(0, 4, 2, 3), (1, 6, 2, 1), (0, 8, 0, 4), (2, 7, 1, 0)]
        {
            ints(&mut data, &[key, 0]);
            stamp(&mut data, stamp_ms);
            ints(&mut data, &[work, mask]);
        }
        assert_eq!(run(68, &data), Some(packet(&[2, 1, 0, 0, 2, 1, 0])));
    }

    #[test]
    fn blocked_term_keeps_earliest_positive_time_and_lexical_site_order() {
        let mut data = packet(&[1, 0, 4]);
        for (key, site, time) in [(0, 1, 4), (1, 0, 0), (1, 0, 3), (1, 0, 2)] {
            ints(&mut data, &[key, site]);
            stamp(&mut data, time);
        }
        let mut expected = packet(&[1]);
        stamp(&mut expected, 2);
        put_int(&mut expected, 0);
        stamp(&mut expected, 4);
        assert_eq!(run(69, &data), Some(expected));
    }

    #[test]
    fn malformed_frames_fall_back_without_partial_decisions() {
        for kind in 60..=69 {
            assert!(run(kind, &[]).is_none());
            assert!(run(kind, &packet(&[-1, 1, 0])).is_none());
            assert!(run(kind, &packet(&[1, 0, i32::MAX])).is_none());
        }
    }
}
