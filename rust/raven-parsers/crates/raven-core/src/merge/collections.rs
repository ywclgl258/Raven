use super::{
    counts, flag, indices, min_positive, newer, put_int, Bookmark, HashMap, HashSet, Reader,
    Reverse,
};

pub(super) fn run(kind: i32, reader: Reader<'_>, limit: usize) -> Option<Vec<u8>> {
    match kind {
        400 | 401 => subscriptions(reader, limit, kind == 401),
        402 => images(reader, limit),
        403 | 404 => ranked(reader, limit, kind == 403),
        405 => shelves(reader, limit),
        406 => legacy_time_bookmarks(reader, limit),
        407 => preferences(reader, limit),
        _ => None,
    }
}

fn optional(r: &mut Reader<'_>) -> Option<Option<i64>> {
    Some(if flag(r)? { Some(r.long()?) } else { None })
}

struct Subscription {
    row: i32,
    key: i32,
    site: i32,
    order: i32,
    created: i64,
    checked: Option<i64>,
    interval: Option<i64>,
    next: Option<i64>,
    fields: [i32; 3],
    present: i32,
    auto_download: bool,
    chapters: Vec<(i32, usize)>,
    collided: bool,
}

impl Subscription {
    fn merge(&mut self, other: Self, series: bool) {
        self.created = min_positive(self.created, other.created);
        self.checked = self.checked.max(other.checked).filter(|&v| v > 0);
        self.interval = self.interval.or(other.interval);
        self.next = self.next.or(other.next);
        for (field, source) in self.fields.iter_mut().enumerate() {
            if self.present & (1 << field) == 0 {
                *source = other.fields[field];
            }
        }
        // A blank label on a collision falls back to the original slug. Both
        // blank and slug labels can still be replaced by a later real label.
        if !series && self.present & 1 == 0 && other.present & 4 == 0 {
            self.fields[0] = -1;
        }
        self.present |= other.present;
        self.auto_download |= other.auto_download;
        self.chapters.extend(other.chapters);
        self.collided = true;
    }
}

fn subscriptions(mut r: Reader<'_>, limit: usize, series: bool) -> Option<Vec<u8>> {
    let (local, total) = counts(&mut r)?;
    let chapter_limit = usize::try_from(r.int()?).ok()?;
    let mut rows = Vec::new();
    let mut chapter_index = 0;
    for i in 0..total {
        let key = r.int()?;
        let site = r.int()?;
        let order = r.int()?;
        let present = r.int()?;
        let created = r.long()?;
        let checked = optional(&mut r)?;
        let interval = optional(&mut r)?;
        let next = optional(&mut r)?;
        let auto_download = series && flag(&mut r)?;
        let mut chapters = Vec::new();
        if series {
            for _ in 0..r.count()? {
                chapters.push((r.int()?, chapter_index));
                chapter_index += 1;
            }
        }
        rows.push(Subscription {
            row: i as i32,
            key,
            site,
            order,
            created,
            checked,
            interval,
            next,
            fields: [i as i32; 3],
            present,
            auto_download,
            chapters,
            collided: false,
        });
    }
    r.finish()?;
    if !series {
        let (first, second) = rows.split_at_mut(local);
        for side in [first, second] {
            side.sort_by_key(|v| (v.site, v.order, v.created));
        }
    }
    let mut slots = HashMap::new();
    let mut merged = Vec::<Subscription>::new();
    for row in rows {
        let slot = *slots.entry((row.site, row.key)).or_insert(merged.len());
        if slot == merged.len() {
            merged.push(row);
        } else if row.row as usize >= local {
            merged[slot].merge(row, series);
        } else if series {
            merged[slot] = row;
        }
    }
    let mut sites = HashMap::new();
    let mut groups: Vec<Vec<Subscription>> = Vec::new();
    for item in merged {
        let slot = *sites.entry(item.site).or_insert(groups.len());
        if slot == groups.len() {
            groups.push(Vec::new());
        }
        if groups[slot].len() < limit {
            groups[slot].push(item);
        }
    }
    let mut out = Vec::new();
    for group in groups {
        for (position, item) in group.into_iter().enumerate() {
            put_int(&mut out, item.row);
            put_int(&mut out, item.fields[0]);
            put_int(&mut out, item.fields[1]);
            put_int(
                &mut out,
                if series {
                    item.fields[2]
                } else {
                    position as i32
                },
            );
            out.extend_from_slice(&item.created.to_be_bytes());
            for time in [item.checked, item.interval, item.next] {
                put_int(&mut out, i32::from(time.is_some()));
                if let Some(time) = time {
                    out.extend_from_slice(&time.to_be_bytes());
                }
            }
            if series {
                put_int(&mut out, i32::from(item.auto_download));
                let mut seen = HashSet::new();
                let selected = item
                    .chapters
                    .into_iter()
                    .filter(|(id, _)| !item.collided || seen.insert(*id))
                    .take(chapter_limit)
                    .map(|(_, index)| index);
                out.extend(indices(selected));
            }
        }
    }
    Some(out)
}

struct Image {
    data: Bookmark,
    id: i32,
    id_source: i32,
    retained: bool,
}

fn images(mut r: Reader<'_>, limit: usize) -> Option<Vec<u8>> {
    let (local, total) = counts(&mut r)?;
    let mut slots = HashMap::new();
    let mut rows = Vec::<Image>::new();
    let mut reserved = HashSet::new();
    for i in 0..total {
        // Only surviving local IDs are reserved, after resolving duplicate pages.
        if i == local {
            reserved.extend(rows.iter().map(|v| v.id).filter(|&id| id >= 0));
        }
        let page = r.int()?;
        let id = r.int()?;
        let data = Bookmark {
            index: i as i32,
            time: r.long()?,
            mask: r.int()?,
            fields: [i as i32; 3],
            extent: 0,
        };
        let id_source = if reserved.contains(&id) { -1 } else { i as i32 };
        let next = Image {
            data,
            id: if id_source < 0 { -1 } else { id },
            id_source,
            retained: flag(&mut r)?,
        };
        let slot = *slots.entry(page).or_insert(rows.len());
        if slot == rows.len() {
            rows.push(next);
            continue;
        }
        let current = &mut rows[slot];
        if newer(data.time, current.data.time, i >= local) {
            if !reserved.contains(&current.id) {
                current.id = next.id;
                current.id_source = next.id_source;
            }
            current.data = data.combine(current.data);
        } else {
            current.data = current.data.combine(data);
        }
    }
    r.finish()?;
    let over = rows.len() > limit;
    rows.sort_by_key(|v| (over && !v.retained, Reverse(v.data.time)));
    let mut out = Vec::new();
    for item in rows.into_iter().take(limit) {
        item.data.write_sources(&mut out);
        put_int(&mut out, item.id_source);
    }
    Some(out)
}

struct Ranked {
    row: usize,
    pinned: bool,
    stamp: i64,
    local: bool,
}

fn ranked(mut r: Reader<'_>, limit: usize, translation: bool) -> Option<Vec<u8>> {
    let (local, total) = counts(&mut r)?;
    let mut slots = HashMap::new();
    let mut rows = Vec::<Ranked>::new();
    for row in 0..total {
        let key = r.int()?;
        let stamp = r.long()?;
        let pinned = !translation && flag(&mut r)?;
        let slot = *slots.entry(key).or_insert(rows.len());
        if slot == rows.len() {
            rows.push(Ranked {
                row,
                pinned,
                stamp,
                local: row < local,
            });
        } else if !translation || newer(stamp, rows[slot].stamp, row >= local) {
            let item = &mut rows[slot];
            item.row = row;
            item.pinned = pinned;
            item.stamp = stamp;
        }
    }
    r.finish()?;
    // Translation text stays on the host, which also breaks ties by namespace and slug.
    let over = rows.len() > limit;
    rows.sort_by_key(|v| (over && !v.local, !v.pinned, Reverse(v.stamp)));
    Some(indices(rows.into_iter().take(limit).map(|v| v.row)))
}

struct Shelf {
    row: i32,
    required: bool,
    pristine: bool,
    pinned: bool,
    system: bool,
    hidden: bool,
    created: i64,
    modified: i64,
    collided: bool,
}

fn shelves(mut r: Reader<'_>, limit: usize) -> Option<Vec<u8>> {
    let (local, total) = counts(&mut r)?;
    let mut slots = HashMap::new();
    let mut rows = Vec::<Shelf>::new();
    for i in 0..total {
        let key = r.int()?;
        let watch_later = flag(&mut r)?;
        let mut next = Shelf {
            row: i as i32,
            required: i < local || watch_later,
            pristine: flag(&mut r)?,
            pinned: flag(&mut r)?,
            system: flag(&mut r)? || watch_later,
            hidden: flag(&mut r)?,
            created: r.long()?,
            modified: r.long()?,
            collided: false,
        };
        let slot = *slots.entry(key).or_insert(rows.len());
        if slot == rows.len() {
            rows.push(next);
            continue;
        }
        let current = &mut rows[slot];
        // Each side is already indexed by ID for resolving child item timestamps.
        if i < local || current.collided {
            return None;
        }
        if !current.pristine && current.modified >= next.modified {
            next.row = current.row;
            next.pinned = current.pinned;
        }
        next.required = true;
        next.collided = true;
        next.hidden |= current.hidden;
        next.system |= current.system;
        next.created = min_positive(current.created, next.created);
        next.modified = current.modified.max(next.modified);
        *current = next;
    }
    r.finish()?;
    rows.sort_by_key(|v| (!v.pinned, Reverse(v.modified)));
    if rows.len() > limit {
        // A favorite or history entry may rely solely on membership in an
        // imported hidden shelf for its privacy. Never discard that shelf.
        let (mut required, extra): (Vec<_>, Vec<_>) =
            rows.into_iter().partition(|v| v.required || v.hidden);
        let budget = limit.checked_sub(required.len())?;
        required.extend(extra.into_iter().take(budget));
        required.sort_by_key(|v| (!v.pinned, Reverse(v.modified)));
        rows = required;
    }
    let mut out = Vec::new();
    for v in rows {
        put_int(&mut out, v.row);
        for bit in [v.collided, v.system, v.hidden] {
            put_int(&mut out, i32::from(bit));
        }
        out.extend_from_slice(&v.created.to_be_bytes());
        out.extend_from_slice(&v.modified.to_be_bytes());
    }
    Some(out)
}

// Different named bookmarks may share a position and label. Anonymous legacy
// rows, however, only survive if their portable identity hasn't been seen.
fn legacy_time_bookmarks(mut r: Reader<'_>, limit: usize) -> Option<Vec<u8>> {
    let (named, total) = counts(&mut r)?;
    let mut seen = HashSet::new();
    let mut rows = Vec::new();
    for row in 0..total {
        let key = r.int()?;
        let stamp = r.long()?;
        let retained = flag(&mut r)?;
        if seen.insert(key) || row < named {
            rows.push((row, stamp, retained));
        }
    }
    r.finish()?;
    let over = rows.len() > limit;
    rows.sort_by_key(|&(_, stamp, retained)| (over && !retained, Reverse(stamp)));
    Some(indices(rows.into_iter().take(limit).map(|v| v.0)))
}

// The host assigns each distinct preference key a dense encounter-order token.
// Keep that order when overriding values, and sanitize only selected records.
fn preferences(mut r: Reader<'_>, count: usize) -> Option<Vec<u8>> {
    let mut winners = Vec::new();
    for row in 0..count {
        let slot = usize::try_from(r.int()?).ok()?;
        if slot == winners.len() {
            winners.push(row);
        } else {
            *winners.get_mut(slot)? = row;
        }
    }
    r.finish()?;
    Some(indices(winners))
}
