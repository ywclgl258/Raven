//! Download snapshots use only batch-local indices, timestamps and flags.
//! Live eligibility, files and platform operations remain outside this module.
use crate::{
    put_int,
    wire::{indices, Reader},
};
use std::cmp::Reverse;
use std::collections::HashSet;

struct Chapter {
    updated: i64,
    created: i64,
    protected: bool,
    finished: bool,
}

pub(super) fn cleanup(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let keep = usize::try_from(r.int()?).ok()?;
    let expired = r.count()?;
    let mut selected = Vec::new();
    for index in 0..expired {
        selected.push((r.long()?, index));
    }
    let count = r.count()?;
    if count > r.0.len() / 24 {
        return None;
    }
    let mut groups: Vec<Vec<usize>> = Vec::new();
    let mut rows = Vec::with_capacity(count);
    for index in 0..count {
        let group = r.int()?;
        if group != -1 {
            let group = usize::try_from(group).ok()?;
            if group == groups.len() {
                groups.push(Vec::new());
            }
            groups.get_mut(group)?.push(index);
        }
        let flags = r.int()?;
        if flags & !3 != 0 {
            return None;
        }
        rows.push(Chapter {
            updated: r.long()?,
            created: r.long()?,
            protected: flags & 1 != 0,
            finished: flags & 2 != 0,
        });
    }
    r.finish()?;
    if keep > 0 {
        for mut group in groups {
            if group.len() <= keep {
                continue;
            }
            // Pinned and already-expired rows still occupy positions in the retained series.
            let newest = |&index: &usize| Reverse((rows[index].updated, rows[index].created));
            group.sort_unstable_by_key(newest);
            // Final ties depend on a private string ID. Delegate those batches.
            if group
                .windows(2)
                .any(|pair| newest(&pair[0]) == newest(&pair[1]))
            {
                return None;
            }
            for index in group.into_iter().skip(keep) {
                let row = &mut rows[index];
                if !row.protected {
                    selected.push((row.updated, expired + index));
                    row.protected = true;
                }
            }
        }
    }
    for (index, row) in rows.into_iter().enumerate() {
        if row.finished && !row.protected {
            selected.push((row.updated, expired + index));
        }
    }
    // Equal timestamps retain the expiry, series, then completed-chapter insertion order.
    selected.sort_by_key(|entry| entry.0);
    Some(indices(selected.into_iter().map(|entry| entry.1)))
}

pub(super) fn queue(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let count = r.count()?;
    if count > r.0.len() / 12 {
        return None;
    }
    let mut rows = Vec::with_capacity(count);
    for index in 0..count {
        rows.push((Reverse(r.int()?), r.long()?, index));
    }
    r.finish()?;
    rows.sort_unstable();
    Some(indices(rows.into_iter().map(|row| row.2)))
}

pub(super) fn pages(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let count = r.count()?;
    let mut pages = Vec::with_capacity(count);
    for index in 0..count {
        pages.push((r.int()?, index));
    }
    r.finish()?;
    pages.sort_unstable();
    pages.dedup_by_key(|page| page.0);
    Some(indices(pages.into_iter().map(|p| p.1)))
}

// Explicit protocol codes, independent of Room's enum serialization and Kotlin ordinals.
const QUEUED: i32 = 1;
const DOWNLOADING: i32 = 2;
const PAUSED: i32 = 3;
const RETRY_WAIT: i32 = 4;
const COMPLETED: i32 = 5;
const FAILED: i32 = 6;
const CANCELLED: i32 = 7;

pub(super) fn snapshot(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let count = r.count()?;
    let mut running = None;
    let mut storage = None;
    let mut runnable = 0;
    let mut retry = Vec::new();
    let mut first = None;
    for index in 0..count {
        let state = r.int()?;
        if !(QUEUED..=CANCELLED).contains(&state) {
            return None;
        }
        let key = (Reverse(r.int()?), r.long()?, index);
        match r.int()? {
            1 => {
                storage.get_or_insert(index);
            }
            0 => {}
            _ => return None,
        }
        if state == DOWNLOADING {
            running.get_or_insert(index);
        }
        if state == RETRY_WAIT {
            retry.push(index);
        }
        if matches!(state, QUEUED | DOWNLOADING) {
            runnable += 1;
            if first.is_none_or(|k| key < k) {
                first = Some(key);
            }
        }
    }
    r.finish()?;
    let mut out = Vec::new();
    put_int(&mut out, runnable);
    put_int(&mut out, running.or(storage).map_or(-1, |i| i as i32));
    put_int(&mut out, first.map_or(-1, |k| k.2 as i32));
    out.extend(indices(retry));
    Some(out)
}

pub(super) fn move_priority(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let target = usize::try_from(r.int()?).ok()?;
    let delta = r.int()?;
    let count = r.count()?;
    if target >= count || count > r.0.len() / 16 {
        return None;
    }
    let mut order = Vec::with_capacity(count);
    for index in 0..count {
        let state = r.int()?;
        if !(QUEUED..=CANCELLED).contains(&state) {
            return None;
        }
        let entry = (Reverse(r.int()?), r.long()?, index);
        if !matches!(state, COMPLETED | CANCELLED) {
            order.push(entry);
        }
    }
    r.finish()?;
    order.sort_unstable();
    let Some(from) = order.iter().position(|entry| entry.2 == target) else {
        return Some(indices([]));
    };
    let Some(to) = from
        .checked_add_signed(delta as isize)
        .filter(|&i| i < order.len() && i != from)
    else {
        return Some(indices([]));
    };
    let moved = order.remove(from);
    order.insert(to, moved);
    Some(indices(order.into_iter().map(|row| row.2)))
}

fn page_list(r: &mut Reader<'_>) -> Option<Vec<i32>> {
    (0..r.count()?).map(|_| r.int()).collect()
}

fn ordered(mut pages: Vec<i32>) -> Vec<i32> {
    pages.sort_unstable();
    pages.dedup();
    pages
}

fn disk_status(name: &str) -> Option<i32> {
    Some(match name {
        "" => 0,
        "DOWNLOADING" => DOWNLOADING,
        "QUEUED" => QUEUED,
        "PAUSED" => PAUSED,
        "RETRY_WAIT" => RETRY_WAIT,
        "COMPLETED" => COMPLETED,
        "FAILED" => FAILED,
        "CANCELLED" => CANCELLED,
        _ => return None,
    })
}

fn result(state: i32, completed: i32, pages: Vec<i32>) -> Vec<u8> {
    let mut out = Vec::new();
    crate::put_text(
        &mut out,
        match state {
            QUEUED => "QUEUED",
            DOWNLOADING => "DOWNLOADING",
            RETRY_WAIT => "RETRY_WAIT",
            COMPLETED => "COMPLETED",
            _ => "PAUSED",
        },
    );
    put_int(&mut out, completed);
    put_int(&mut out, pages.len() as i32);
    for page in pages {
        put_int(&mut out, page);
    }
    out
}

/// A complete book supersedes a partial selection. A pending whole-book request
/// stays open until all pages have been verified, even after a partial import.
pub(super) fn reconcile(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let state = disk_status(r.text()?)?;
    let existing = disk_status(r.text()?)?;
    if state == 0 {
        return None;
    }
    let total = r.int()?;
    let saved = r.int()?;
    let mut declared = page_list(&mut r)?;
    let intact = page_list(&mut r)?;
    let previous = page_list(&mut r)?;
    let verified = page_list(&mut r)?;
    r.finish()?;
    if state == COMPLETED && intact.is_empty() && total > 0 && saved == total {
        return Some(result(COMPLETED, saved, Vec::new()));
    }
    let pending = !matches!(existing, 0 | COMPLETED | CANCELLED);
    let selection = if pending && previous.is_empty() {
        Vec::new()
    } else {
        declared.extend_from_slice(&intact);
        declared.extend(previous);
        ordered(declared)
    };
    let completed = if selection.is_empty() {
        saved
    } else {
        let valid: HashSet<_> = verified.into_iter().chain(intact).collect();
        selection.iter().filter(|&n| valid.contains(n)).count() as i32
    };
    let next = if !selection.is_empty() && completed as usize == selection.len() {
        COMPLETED
    } else if matches!(existing, DOWNLOADING | QUEUED | RETRY_WAIT) {
        existing
    } else {
        PAUSED
    };
    Some(result(next, completed, selection))
}

/// Preserve a user's selective request even if other pages on disk are corrupt.
pub(super) fn repair(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let complete = match r.int()? {
        1 => true,
        0 => false,
        _ => return None,
    };
    let selection = ordered(page_list(&mut r)?);
    let mut damage = page_list(&mut r)?;
    damage.extend(page_list(&mut r)?);
    let valid = page_list(&mut r)?;
    r.finish()?;
    if selection.is_empty() && !complete && !damage.is_empty() {
        return Some(result(QUEUED, 0, ordered(damage)));
    }
    let verified: HashSet<_> = valid.into_iter().collect();
    let ready = selection.iter().all(|p| verified.contains(p));
    Some(result(if ready { COMPLETED } else { QUEUED }, 0, selection))
}

#[cfg(test)]
mod tests {
    use super::{result, CANCELLED, COMPLETED, DOWNLOADING, FAILED, PAUSED, QUEUED, RETRY_WAIT};
    use crate::{gallery::run, put_int, put_text, wire::indices};

    fn ints(data: &mut Vec<u8>, values: &[i32]) {
        for &value in values {
            put_int(data, value);
        }
    }

    #[test]
    fn snapshot_prioritizes_running_notification_but_recovers_retries_in_order() {
        let mut data = Vec::new();
        put_int(&mut data, 7);
        for (state, priority, time, storage) in [
            (FAILED, 0, 0i64, 1),
            (DOWNLOADING, -1, 12, 0),
            (RETRY_WAIT, i32::MAX, 13, 0),
            (COMPLETED, i32::MAX, 0, 0),
            (QUEUED, 8, i64::MIN, 0),
            (QUEUED, 8, i64::MIN, 0),
            (RETRY_WAIT, 1, 9, 0),
        ] {
            ints(&mut data, &[state, priority]);
            data.extend(time.to_be_bytes());
            put_int(&mut data, storage);
        }
        let mut expected = Vec::new();
        ints(&mut expected, &[3, 1, 4, 2, 2, 6]);
        assert_eq!(run(250, &data), Some(expected));
        assert!(run(250, &data[..data.len() - 1]).is_none());
    }

    #[test]
    fn moving_skips_terminal_rows_and_ignores_out_of_bounds_requests() {
        let mut data = Vec::new();
        ints(&mut data, &[3, -2, 5]);
        for (state, priority) in [
            (COMPLETED, 9),
            (PAUSED, 3),
            (QUEUED, 3),
            (RETRY_WAIT, 1),
            (CANCELLED, 8),
        ] {
            ints(&mut data, &[state, priority]);
            data.extend(1i64.to_be_bytes());
        }
        assert_eq!(run(251, &data), Some(indices([3, 1, 2])));
        data[4..8].copy_from_slice(&i32::MAX.to_be_bytes());
        assert_eq!(run(251, &data), Some(indices([])));
        data[..4].copy_from_slice(&0i32.to_be_bytes());
        data[4..8].copy_from_slice(&1i32.to_be_bytes());
        assert_eq!(run(251, &data), Some(indices([])));
    }

    #[test]
    fn selective_import_merges_verified_pages_without_closing_a_whole_request() {
        let scan = |state: &str, previous: &[i32]| {
            let mut data = Vec::new();
            put_text(&mut data, "COMPLETED");
            put_text(&mut data, state);
            ints(&mut data, &[7, 3, 3, 5, 2, 5, 1, 4, previous.len() as i32]);
            ints(&mut data, previous);
            ints(&mut data, &[2, 2, 5]);
            run(252, &data)
        };
        assert_eq!(scan("", &[]), Some(result(COMPLETED, 3, vec![2, 4, 5])));
        assert_eq!(scan("RETRY_WAIT", &[]), Some(result(RETRY_WAIT, 3, vec![])));
        assert_eq!(
            scan("RETRY_WAIT", &[3, 4, 5]),
            Some(result(RETRY_WAIT, 3, vec![2, 3, 4, 5]))
        );
        assert_eq!(
            scan("FAILED", &[3]),
            Some(result(PAUSED, 3, vec![2, 3, 4, 5]))
        );
        assert_eq!(scan("UNKNOWN", &[]), None);
    }

    #[test]
    fn repair_retains_selective_scope_even_with_unrelated_damage() {
        let audit = |selection: &[i32]| {
            let mut data = Vec::new();
            ints(&mut data, &[0, selection.len() as i32]);
            ints(&mut data, selection);
            ints(&mut data, &[2, 4, 3, 2, 5, 4, 3, 1, 2, 6]);
            run(253, &data)
        };
        assert_eq!(audit(&[]), Some(result(QUEUED, 0, vec![3, 4, 5])));
        assert_eq!(audit(&[1, 5]), Some(result(QUEUED, 0, vec![1, 5])));
        assert_eq!(audit(&[1, 6]), Some(result(COMPLETED, 0, vec![1, 6])));
    }

    fn cleanup_data(rows: &[(i32, i32, i64, i64)]) -> Vec<u8> {
        let mut args = Vec::new();
        put_int(&mut args, 1);
        put_int(&mut args, 1);
        args.extend(14i64.to_be_bytes());
        put_int(&mut args, rows.len() as i32);
        for &(group, flags, updated, created) in rows {
            put_int(&mut args, group);
            put_int(&mut args, flags);
            args.extend(updated.to_be_bytes());
            args.extend(created.to_be_bytes());
        }
        args
    }

    #[test]
    fn expired_and_series_and_read_rules_are_stable() {
        let args = cleanup_data(&[
            (0, 1, 21, 1), // pinned newest row counts towards retention
            (0, 2, 14, 2), // excess and finished is emitted once
            (0, 1, 9, 8),  // protected excess
            (1, 0, 10, 2),
            (1, 0, 10, 3), // newest by creation time
            (-1, 2, 14, 4),
            (-1, 3, 2, 1),
        ]);
        assert_eq!(run(240, &args), Some(indices([4, 0, 2, 6])));
        assert!(run(240, &args[..args.len() - 1]).is_none());
    }

    #[test]
    fn private_id_ties_delegate_without_transmitting_ids() {
        assert!(run(240, &cleanup_data(&[(0, 0, 1, 1), (0, 0, 1, 1)])).is_none());
        assert!(run(240, &cleanup_data(&[(1, 0, 1, 1)])).is_none());
    }

    #[test]
    fn priority_descending_then_oldest_then_input_order() {
        let mut args = Vec::new();
        put_int(&mut args, 5);
        for (priority, created) in [(0, 10i64), (7, 55), (7, 55), (7, 12), (i32::MIN, i64::MIN)] {
            put_int(&mut args, priority);
            args.extend(created.to_be_bytes());
        }
        assert_eq!(run(241, &args), Some(indices([3, 1, 2, 0, 4])));
        args.push(0);
        assert!(run(241, &args).is_none());
    }

    #[test]
    fn page_selection_preserves_original_page_values() {
        let mut args = Vec::new();
        for value in [6, 7, 1, 7, -1, 2, 1] {
            put_int(&mut args, value);
        }
        assert_eq!(run(242, &args), Some(indices([3, 1, 4, 0])));
    }
}
