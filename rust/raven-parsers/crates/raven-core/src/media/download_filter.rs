//! Keep global group summaries separate from site-scoped counters and visible rows.
//! The caller applies free-text search to those rows locally so no URLs cross JNI.
use crate::{
    put_int,
    wire::{indices, Reader},
};
use std::collections::HashSet;

#[derive(Clone, Default)]
struct Group {
    count: i32,
    completed: i32,
    bytes: i64,
}

pub(super) fn project(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let tab = r.text()?;
    let kind_filter = r.text()?;
    let site_filter = r.text()?;
    let group_filter = r.int()?;
    let all_tags = r.int()? != 0;
    let selected: HashSet<_> = r.strings()?.into_iter().collect();
    let group_count = r.int()?;
    let size = r.count()?;
    if !matches!(tab, "ALL" | "IN_PROGRESS" | "COMPLETED" | "ATTENTION")
        || !(0..=size as i32).contains(&group_count)
        || !(-1..group_count).contains(&group_filter)
    {
        return None;
    }

    let mut groups = vec![Group::default(); group_count as usize];
    let mut visible = Vec::new();
    let (mut total, mut active, mut paused, mut failed, mut attention) = (0, 0, 0, 0, 0);
    let (mut completed, mut pinned) = (0, 0);
    let (mut completed_bytes, mut cleanable_bytes) = (0_i64, 0_i64);
    let mut storage_error = false;
    let mut matched = HashSet::new();
    for index in 0..size {
        let site = r.text()?;
        let kind = r.text()?;
        let group = r.int()?;
        let status = r.text()?;
        let keep = r.int()? != 0;
        let storage = r.int()? != 0;
        let bytes = r.long()?.max(0);
        matched.clear();
        if !selected.is_empty() {
            for _ in 0..r.count()? {
                let key = r.text()?;
                if selected.contains(key) {
                    matched.insert(key);
                }
            }
        }

        let done = status == "COMPLETED";
        if group != -1 {
            let g = groups.get_mut(usize::try_from(group).ok()?)?;
            g.count += 1;
            g.completed += i32::from(done);
            g.bytes = g.bytes.wrapping_add(bytes);
        }
        if !site_filter.is_empty() && site_filter != site {
            continue;
        }
        total += 1;
        let bucket = match status {
            "QUEUED" | "DOWNLOADING" | "RETRY_WAIT" => {
                active += 1;
                "IN_PROGRESS"
            }
            "PAUSED" => {
                paused += 1;
                "IN_PROGRESS"
            }
            "COMPLETED" => {
                completed += 1;
                completed_bytes = completed_bytes.wrapping_add(bytes);
                if keep {
                    pinned += 1;
                } else {
                    cleanable_bytes = cleanable_bytes.wrapping_add(bytes);
                }
                "COMPLETED"
            }
            "FAILED" | "CANCELLED" => {
                attention += 1;
                if status == "FAILED" {
                    failed += 1;
                    storage_error |= storage;
                }
                "ATTENTION"
            }
            _ => return None,
        };
        if (tab == "ALL" || tab == bucket)
            && (kind_filter.is_empty() || kind_filter == kind)
            && (group_filter == -1 || group_filter == group)
            && (selected.is_empty()
                || if all_tags {
                    matched.len() == selected.len()
                } else {
                    !matched.is_empty()
                })
        {
            visible.push(index);
        }
    }
    let mut out = indices(visible);
    for n in [
        total,
        active,
        paused,
        completed,
        pinned,
        attention,
        failed,
        i32::from(storage_error),
    ] {
        put_int(&mut out, n);
    }
    out.extend(completed_bytes.to_be_bytes());
    out.extend(cleanable_bytes.to_be_bytes());
    for g in groups {
        put_int(&mut out, g.count);
        put_int(&mut out, g.completed);
        out.extend(g.bytes.to_be_bytes());
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_text;

    #[test]
    fn tag_intersection_preserves_the_site_and_global_rollups() {
        let mut frame = Vec::new();
        for v in ["ALL", "", "a"] {
            put_text(&mut frame, v);
        }
        for v in [0, 1, 2] {
            put_int(&mut frame, v);
        }
        for v in ["x", "y"] {
            put_text(&mut frame, v);
        }
        put_int(&mut frame, 1);
        put_int(&mut frame, 3);
        for (site, state, tag) in [
            ("a", "FAILED", "x"),
            ("a", "COMPLETED", "y"),
            ("b", "COMPLETED", "y"),
        ] {
            put_text(&mut frame, site);
            put_text(&mut frame, "AUDIO");
            put_int(&mut frame, 0);
            put_text(&mut frame, state);
            put_int(&mut frame, 1);
            put_int(&mut frame, 1);
            frame.extend(5_i64.to_be_bytes());
            put_int(&mut frame, 2);
            put_text(&mut frame, "x");
            put_text(&mut frame, tag);
        }
        let mut expected = indices([1]);
        for v in [2, 0, 0, 1, 1, 1, 1, 1] {
            put_int(&mut expected, v);
        }
        expected.extend(5_i64.to_be_bytes());
        expected.extend(0_i64.to_be_bytes());
        put_int(&mut expected, 3);
        put_int(&mut expected, 2);
        expected.extend(15_i64.to_be_bytes());
        assert_eq!(super::super::run(707, &frame), Some(expected));
        frame.pop();
        assert!(super::super::run(707, &frame).is_none());
    }
}
