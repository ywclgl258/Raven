//! Page-level admission. A gallery's small opaque frame belongs to its coroutine
//! scope. A cancelled transfer cannot leave a global cursor for its successor.
use crate::{put_int, wire::Reader};
use std::collections::HashSet;

struct Gallery {
    total: i32,
    cursor: i32,
    blocked_until: i64,
    slots: Vec<i32>,
}

fn pages(r: &mut Reader<'_>) -> Option<Vec<i32>> {
    (0..r.count()?).map(|_| r.int()).collect()
}

fn write_pages(out: &mut Vec<u8>, numbers: &[i32]) {
    put_int(out, numbers.len() as i32);
    for &number in numbers {
        put_int(out, number);
    }
}

impl Gallery {
    fn decode(mut r: Reader<'_>) -> Option<Self> {
        let state = Self {
            total: r.int()?,
            cursor: r.int()?,
            blocked_until: r.long()?,
            slots: pages(&mut r)?,
        };
        r.finish()?;
        if !(0..=state.total).contains(&state.cursor)
            || state.blocked_until < 0
            || !(1..=3).contains(&state.slots.len())
            || state.slots.len() as i32 > state.total
            || state
                .slots
                .iter()
                .any(|&i| !(-1..state.cursor).contains(&i))
        {
            return None;
        }
        Some(state)
    }

    fn result(&self, index: i32, wait: i64) -> (Vec<u8>, i32, i64, bool) {
        let mut out = Vec::with_capacity(20 + 4 * self.slots.len());
        put_int(&mut out, self.total);
        put_int(&mut out, self.cursor);
        out.extend(self.blocked_until.to_be_bytes());
        write_pages(&mut out, &self.slots);
        let done = self.cursor == self.total && self.slots.iter().all(|&i| i < 0);
        (out, index, wait, done)
    }
}

pub(crate) fn gallery(
    frame: &[u8],
    event: &str,
    worker: i32,
    index: i32,
    now: i64,
    delay: i64,
) -> Option<(Vec<u8>, i32, i64, bool)> {
    let worker = usize::try_from(worker).ok()?;
    if now < 0 || delay < 0 {
        return None;
    }
    if event == "OPEN" && frame.is_empty() && (1..=3).contains(&worker) && index >= worker as i32 {
        return Some(
            Gallery {
                total: index,
                cursor: 0,
                blocked_until: 0,
                slots: vec![-1; worker],
            }
            .result(-1, 0),
        );
    }
    let mut state = Gallery::decode(Reader(frame))?;
    let slot = state.slots.get_mut(worker)?;
    let mut answer = -1;
    let mut wait = 0;
    match event {
        "TAKE" => {
            if *slot >= 0 || state.cursor < state.total {
                wait = (state.blocked_until - now).max(0);
                if wait == 0 {
                    if *slot < 0 {
                        *slot = state.cursor;
                        state.cursor += 1;
                    }
                    answer = *slot;
                }
            }
        }
        "LIMIT" if *slot >= 0 => {
            state.blocked_until = state.blocked_until.max(now.saturating_add(delay))
        }
        "SAVED" if *slot >= 0 && *slot == index => *slot = -1,
        _ => return None,
    }
    Some(state.result(answer, wait))
}

// The host only supplies the small neighborhood and live bitmap sizes.
// Page IDs need not be contiguous. Distance is measured in reading order.
pub(super) fn reader(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let anchor = usize::try_from(r.int()?).ok()?;
    let behind = usize::try_from(r.int()?).ok()?;
    let ahead = usize::try_from(r.int()?).ok()?;
    let capacity = usize::try_from(r.int()?).ok()?;
    let budget = r.long()?;
    let neighbors = pages(r)?;
    let current = *neighbors.get(anchor)?;
    let next = neighbors.get(anchor + 1).copied();
    let window = &neighbors[anchor.saturating_sub(behind)
        ..neighbors
            .len()
            .min(anchor.saturating_add(ahead).saturating_add(1))];
    let visible = pages(r)?;
    let mut keep = window.to_vec();
    let mut retained: HashSet<_> = window.iter().copied().collect();
    keep.extend(visible.iter().copied().filter(|p| retained.insert(*p)));
    let mut active: HashSet<_> = pages(r)?
        .into_iter()
        .filter(|p| retained.contains(p))
        .collect();
    let free = capacity.saturating_sub(active.len());
    // A cancelled load occupies no permit but waits for an explicit retry or window change.
    active.extend(pages(r)?);
    let errors = pages(r)?;
    let mut resolved = HashSet::new();
    let evicted: HashSet<_> = pages(r)?.into_iter().collect();
    let onscreen: HashSet<_> = visible.iter().copied().collect();
    let mut candidates = Vec::new();
    for _ in 0..r.count()? {
        let page = r.int()?;
        if !resolved.insert(page) {
            return None;
        }
        let distance = r.int()?.unsigned_abs();
        let bytes = r.long()?.max(0);
        if current != page
            && !onscreen.contains(&page)
            && (capacity == 0 || retained.contains(&page))
        {
            candidates.push((Some(page) != next, distance, page, bytes));
        }
    }
    resolved.extend(errors);
    let mut request = Vec::new();
    let ready = resolved.contains(&current);
    let prefetch = window
        .iter()
        .copied()
        .filter(|p| ready && !evicted.contains(p));
    for page in std::iter::once(current).chain(visible).chain(prefetch) {
        if request.len() == free {
            break;
        }
        if !resolved.contains(&page) && active.insert(page) {
            request.push(page);
        }
    }
    candidates.sort_unstable();
    let mut used = 0i64;
    let mut drop = Vec::new();
    for (optional, _, page, bytes) in candidates {
        if optional && (used > budget || bytes > budget - used) {
            drop.push(page);
        } else {
            used += bytes;
        }
    }
    let mut out = used.to_be_bytes().to_vec();
    write_pages(&mut out, &keep);
    write_pages(&mut out, &drop);
    write_pages(&mut out, &request);
    Some(out)
}
