//! Batch processing for read history and series follow snapshots.
//! Room keeps the current transaction. Plans reference the original rows by
//! position so titles, cover URLs and resume URLs never leave the host.
use crate::{
    put_int,
    wire::{indices, Reader},
};
use std::collections::{HashMap, HashSet};

pub fn run(kind: i32, input: &[u8]) -> Option<Vec<u8>> {
    let r = Reader(input);
    match kind {
        80 => catalog(r),
        81 => schedule(r),
        82 => distinct(r),
        83 => history(r),
        84 => annotations(r),
        85 => sessions(r),
        86..=88 => stats_query(kind, r),
        _ => None,
    }
}

// Keep the first row for each ID. Empty IDs from an older stored baseline
// survive round trips but never contribute to catalogue integrity.
fn catalog(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let stored = r.strings()?;
    let incoming = r.strings()?;
    r.finish()?;
    let mut seen = HashSet::new();
    let baseline: Vec<_> = stored
        .iter()
        .enumerate()
        .filter_map(|(i, &id)| seen.insert(id).then_some(i))
        .collect();
    let known: Vec<_> = baseline
        .iter()
        .map(|&i| stored[i])
        .filter(|id| !id.is_empty())
        .collect();
    let mut returned = HashSet::new();
    let mut order = Vec::new();
    let mut added = Vec::new();
    let mut has_new_id = false;
    for (i, id) in incoming.into_iter().enumerate() {
        if returned.insert(id) {
            // Integrity ignores empty IDs, but a complete snapshot still
            // appends their first occurrence in the original chapter order.
            if !id.is_empty() {
                order.push(id);
            }
            if !seen.contains(id) {
                added.push(i);
                has_new_id |= !id.is_empty();
            }
        }
    }
    let missing = known
        .iter()
        .filter(|id| !returned.contains(**id))
        .take(2)
        .count();
    let status = if order.is_empty() {
        3 // Empty
    } else if known.len() < 2 {
        0
    } else if !has_new_id && missing == 0 {
        i32::from(order != known) // 1 means the same IDs were reordered
    } else if !has_new_id || missing > 1 {
        2 // Truncated
    } else {
        0
    };
    let mut out = Vec::new();
    put_int(&mut out, status);
    if status == 0 {
        out.extend(indices(baseline));
        out.extend(indices(added));
    }
    Some(out)
}

fn distinct(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut seen = HashSet::new();
    let ids = r.strings()?;
    r.finish()?;
    Some(indices(
        ids.into_iter()
            .enumerate()
            .filter_map(|(i, id)| seen.insert(id).then_some(i)),
    ))
}

fn nullable(r: &mut Reader<'_>) -> Option<Option<i64>> {
    match r.int()? {
        0 => Some(None),
        1 => Some(Some(r.long()?)),
        _ => None,
    }
}

// SeriesUpdateSchedule uses Long on the JVM. Preserve signed wrapping and
// truncation even when restoring an out-of-range legacy timestamp.
fn schedule(mut r: Reader<'_>) -> Option<Vec<u8>> {
    const MIN: i64 = 6 * 3_600_000;
    const DEFAULT: i64 = 12 * 3_600_000;
    const MAX: i64 = 14 * 86_400_000;
    let last = nullable(&mut r)?;
    let previous = nullable(&mut r)?;
    let discovered = r.int()?;
    let now = r.long()?;
    r.finish()?;
    let (avg, delay) = if discovered > 0 {
        let observed = match last {
            Some(t) if now > t => now.wrapping_sub(t),
            _ => previous.unwrap_or(DEFAULT),
        }
        .clamp(MIN, MAX);
        let avg = previous
            .filter(|n| *n > 0)
            .map_or(observed, |n| n.wrapping_mul(2).wrapping_add(observed) / 3)
            .clamp(MIN, MAX);
        (Some(avg), avg * 85 / 100)
    } else {
        let base = previous
            .filter(|n| *n > 0)
            .unwrap_or(DEFAULT)
            .clamp(MIN, MAX);
        (previous, base * 125 / 100)
    };
    let mut out = Vec::new();
    put_int(&mut out, avg.is_some().into());
    if let Some(n) = avg {
        out.extend_from_slice(&n.to_be_bytes());
    }
    out.extend_from_slice(&now.wrapping_add(delay.clamp(MIN, MAX)).to_be_bytes());
    Some(out)
}

#[derive(Clone, Copy)]
struct Work<'a> {
    latest: i32,
    media: &'a str,
    updated: i64,
    set_series: bool,
    // Explicit or inherited series metadata precedes chapter-derived metadata.
    title: Option<i32>,
    url: Option<i32>,
    fallback_title: Option<i32>,
    fallback_url: Option<i32>,
    cover: i32,
    has_cover: bool,
}

impl Work<'_> {
    fn merge(&mut self, mut other: Self) {
        if other.updated > self.updated
            || (other.updated == self.updated
                && other
                    .media
                    .encode_utf16()
                    .cmp(self.media.encode_utf16())
                    .is_gt())
        {
            std::mem::swap(self, &mut other);
        }
        self.set_series = true;
        self.title = self
            .title
            .or(other.title)
            .or(self.fallback_title)
            .or(other.fallback_title);
        self.url = self
            .url
            .or(other.url)
            .or(self.fallback_url)
            .or(other.fallback_url);
        if !self.has_cover {
            self.cover = other.cover;
            self.has_cover = other.has_cover;
        }
    }
}

fn history(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut by_key = HashMap::new();
    let mut work: Vec<Work<'_>> = Vec::new();
    for i in 0..r.count()? {
        let site = r.text()?;
        let key = r.text()?;
        let media = r.text()?;
        let updated = r.long()?;
        let flags = r.int()?;
        if !(0..32).contains(&flags) {
            return None;
        }
        let index = i as i32;
        let row = Work {
            latest: index,
            media,
            updated,
            set_series: flags & 1 != 0 && key != media,
            title: (flags & 2 != 0).then_some(index),
            url: (flags & 4 != 0).then_some(index),
            fallback_title: (flags & 8 != 0).then_some(index),
            fallback_url: (media == key).then_some(index),
            cover: index,
            has_cover: flags & 16 != 0,
        };
        let pos = *by_key.entry((site, key)).or_insert(work.len());
        if pos == work.len() {
            work.push(row);
        } else {
            work[pos].merge(row);
        }
    }
    r.finish()?;
    // Match stable Kotlin ordering across different works with equal timestamps.
    work.sort_by_key(|entry| std::cmp::Reverse(entry.updated));
    let mut out = Vec::new();
    for row in work {
        for value in [
            row.latest,
            row.set_series.into(),
            row.title.unwrap_or(-1),
            row.url.unwrap_or(-1),
            row.cover,
        ] {
            put_int(&mut out, value);
        }
    }
    Some(out)
}

// Caller sends only UTF-16 trim boundaries, never excerpts, notes, book
// identifiers or URLs. Match Kotlin's take() even at a surrogate boundary.
fn bounded_span(r: &mut Reader<'_>, out: &mut Vec<u8>, limit: i32) -> Option<()> {
    let start = r.int()?;
    let end = r.int()?;
    if start < 0 || end < start || limit < 0 {
        return None;
    }
    put_int(out, start);
    put_int(out, end.min(start.saturating_add(limit)));
    Some(())
}

fn annotations(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let limits = [r.int()?, r.int()?, r.int()?, r.int()?];
    let mut out = Vec::new();
    for _ in 0..r.count()? {
        out.extend_from_slice(&r.long()?.max(0).to_be_bytes());
        for floor in [0, 0, -1, -1] {
            put_int(&mut out, r.int()?.max(floor));
        }
        for _ in 0..2 {
            out.extend_from_slice(&r.long()?.max(0).to_be_bytes());
        }
        for max in limits {
            bounded_span(&mut r, &mut out, max)?;
        }
    }
    r.finish()?;
    Some(out)
}

fn sessions(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let title_limit = r.int()?;
    let mut out = Vec::new();
    for _ in 0..r.count()? {
        bounded_span(&mut r, &mut out, title_limit)?;
        let kind = r.text()?;
        // Keep locale-sensitive Unicode mapping on the Android runtime.
        if !kind.is_ascii() {
            return None;
        }
        crate::put_text(&mut out, &kind[..kind.len().min(32)].to_ascii_uppercase());
        for _ in 0..2 {
            out.extend_from_slice(&r.long()?.max(0).to_be_bytes());
        }
        put_int(&mut out, r.int()?.max(0));
    }
    r.finish()?;
    Some(out)
}

#[test]
fn annotation_and_session_batches_clamp_without_transmitting_private_text() {
    let mut req = Vec::new();
    for value in [512, 500, 1000, 32, 1] {
        put_int(&mut req, value);
    }
    req.extend_from_slice(&(-9_i64).to_be_bytes());
    for value in [-5, 4, -200, -1] {
        put_int(&mut req, value);
    }
    req.extend_from_slice(&(-1_i64).to_be_bytes());
    req.extend_from_slice(&8_i64.to_be_bytes());
    for value in [0, 700, 2, 2000, 0, 0, 3, 20] {
        put_int(&mut req, value);
    }
    let bytes = run(84, &req).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.long(), Some(0));
    for value in [0, 4, -1, -1] {
        assert_eq!(r.int(), Some(value));
    }
    assert_eq!(r.long(), Some(0));
    assert_eq!(r.long(), Some(8));
    for value in [0, 512, 2, 502, 0, 0, 3, 20] {
        assert_eq!(r.int(), Some(value));
    }
    assert_eq!(r.finish(), Some(()));
    assert!(run(84, &req[..req.len() - 1]).is_none());
    req.clear();
    for value in [512, 1, 2, 700] {
        put_int(&mut req, value);
    }
    crate::put_text(&mut req, "comic");
    req.extend_from_slice(&(-3_i64).to_be_bytes());
    req.extend_from_slice(&33_i64.to_be_bytes());
    put_int(&mut req, -1);
    let bytes = run(85, &req).unwrap();
    let mut r = Reader(&bytes);
    assert_eq!(r.int(), Some(2));
    assert_eq!(r.int(), Some(514));
    assert_eq!(r.text(), Some("COMIC"));
    assert_eq!(r.long(), Some(0));
    assert_eq!(r.long(), Some(33));
    assert_eq!(r.int(), Some(0));
    assert_eq!(r.finish(), Some(()));
}

// Return SQL only. All values (including the kind) are bound by Room.
// Omitting the nullable-OR branch allows SQLite to use the kind/time index.
// Restrict the correlated title lookup to the already limited work set.
fn stats_query(kind: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    let filtered = match r.int()? {
        0 => false,
        1 => true,
        _ => return None,
    };
    r.finish()?;
    let filter = if filtered { "media_kind = ? AND " } else { "" };
    let title_filter = if filtered {
        "latest.media_kind = ? AND "
    } else {
        ""
    };
    let sql = match kind {
        86 => {
            if filtered {
                "SELECT COALESCE(SUM(duration_ms), 0) FROM reading_sessions WHERE media_kind = ?"
                    .to_owned()
            } else {
                "SELECT COALESCE(SUM(duration_ms), 0) FROM reading_sessions".to_owned()
            }
        }
        87 => format!(
            r#"SELECT works.site_id AS siteId, works.media_id AS mediaId, works.totalDurationMs,
            COALESCE((SELECT latest.media_title FROM reading_sessions AS latest
                      WHERE latest.site_id = works.site_id AND latest.media_id = works.media_id
                        AND {title_filter}latest.started_at >= ? AND latest.media_title <> ''
                      ORDER BY latest.started_at DESC, latest.id DESC LIMIT 1), '') AS mediaTitle
            FROM (SELECT site_id, media_id, SUM(duration_ms) AS totalDurationMs
                  FROM reading_sessions WHERE {filter}started_at >= ?
                  GROUP BY site_id, media_id ORDER BY totalDurationMs DESC LIMIT ?) AS works
            ORDER BY works.totalDurationMs DESC"#
        ),
        88 if !filtered => {
            r#"SELECT site_id AS siteId, media_id AS mediaId, media_kind AS mediaKind,
            ((started_at / ?) * ?) AS dayStartMs, COALESCE(SUM(duration_ms), 0) AS durationMs,
            COALESCE(SUM(pages_read), 0) AS pagesRead
            FROM reading_sessions WHERE media_kind IN ('COMIC', 'NOVEL') AND started_at >= ?
            GROUP BY site_id, media_id, media_kind, dayStartMs
            ORDER BY dayStartMs ASC, site_id ASC, media_id ASC"#
                .to_owned()
        }
        _ => return None,
    };
    let mut out = Vec::new();
    crate::put_text(&mut out, &sql);
    Some(out)
}

#[test]
fn stats_queries_only_use_bound_parameters() {
    for (op, filtered, expected) in [
        (86, 0_i32, 0),
        (86, 1, 1),
        (87, 0, 3),
        (87, 1, 5),
        (88, 0, 3),
    ] {
        let bytes = run(op, &filtered.to_be_bytes()).unwrap();
        let sql = Reader(&bytes).text().unwrap();
        assert_eq!(sql.matches('?').count(), expected);
        assert!(sql.starts_with("SELECT "));
        assert!(!sql.contains(';'));
    }
    assert_eq!(run(87, &2_i32.to_be_bytes()), None);
    assert_eq!(run(88, &1_i32.to_be_bytes()), None);
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_text;
    fn strings(data: &mut Vec<u8>, values: &[&str]) {
        put_int(data, values.len() as i32);
        for s in values {
            put_text(data, s);
        }
    }
    #[test]
    fn integrity_accepts_one_missing_anchor_only_with_new_ids() {
        for (stored, incoming, status) in [
            (&["a", "b", "c"][..], &["a", "c"][..], 2),
            (&["a", "b", "c"], &["b", "a", "c"], 1),
            (&["a", "b", "c"], &["x", "a"], 2),
            (&["a", "b", "c"], &["x", "a", "c"], 0),
            (&["a", "b"], &[], 3),
            (&["a"], &["x"], 0),
        ] {
            let mut req = Vec::new();
            strings(&mut req, stored);
            strings(&mut req, incoming);
            let output = run(80, &req).unwrap();
            assert_eq!(Reader(&output).int(), Some(status));
            if status != 0 {
                assert_eq!(output.len(), 4);
            }
        }
        let mut req = Vec::new();
        strings(&mut req, &["a", "", "a", "b"]);
        strings(&mut req, &["b", "x", "x", "a", "y"]);
        let mut expected = vec![0; 4];
        expected.extend(indices([0, 1, 3]));
        expected.extend(indices([1, 4]));
        assert_eq!(run(80, &req), Some(expected));
    }
    #[test]
    fn empty_ids_only_participate_in_complete_writes() {
        for (incoming, status) in [
            (&["", ""][..], 3),
            (&["", "甲"], 2),
            (&["乙", "", "甲"], 1),
            (&["甲", "", "甲", "", "٣"], 0),
        ] {
            let mut req = Vec::new();
            strings(&mut req, &["甲", "乙"]);
            strings(&mut req, incoming);
            let mut expected = Vec::new();
            put_int(&mut expected, status);
            if status == 0 {
                expected.extend(indices([0, 1]));
                expected.extend(indices([1, 4]));
            }
            assert_eq!(run(80, &req), Some(expected));
        }
    }

    #[test]
    fn distinct_and_history_accept_empty_batches_and_unicode_ids() {
        assert_eq!(run(82, &[0; 4]), Some(indices([])));
        assert_eq!(run(83, &[0; 4]), Some(Vec::new()));
        let mut req = Vec::new();
        strings(&mut req, &["", "章😀", "", "章😀", "章２"]);
        assert_eq!(run(82, &req), Some(indices([0, 1, 4])));
    }

    #[test]
    fn catalog_and_distinct_keep_first_indices_at_the_packet_limit() {
        const LIMIT: usize = 16 << 20;
        const REPEATS: usize = 65_536;
        for op in [80, 82] {
            let mut req = Vec::with_capacity(LIMIT);
            let mut expected = Vec::new();
            if op == 80 {
                strings(&mut req, &["a", "a", "b"]);
                put_int(&mut expected, 0);
                expected.extend(indices([0, 2]));
            }
            put_int(&mut req, (REPEATS + 2) as i32);
            for _ in 0..REPEATS {
                put_text(&mut req, "");
            }
            put_text(&mut req, "a");
            let length = LIMIT - req.len() - 4;
            put_int(&mut req, length as i32);
            req.resize(LIMIT, b'x');
            if op == 80 {
                expected.extend(indices([0, REPEATS + 1]));
            } else {
                expected.extend(indices([0, REPEATS, REPEATS + 1]));
            }
            assert_eq!(run(op, &req), Some(expected));
            assert!(run(op, &req[..LIMIT - 1]).is_none());
        }
    }

    #[test]
    fn large_history_inherits_metadata_and_keeps_first_exact_tie() {
        const LAST: i32 = 100_000;
        let mut req = Vec::new();
        put_int(&mut req, LAST + 1);
        for i in 0..=LAST {
            let (site, media, time, flags) = match i {
                0 => ("A", "w", 0_i64, 1 | 16),
                1 => ("B", "w", 1, 1),
                2 => ("A", "w:a", 0, 2),
                _ => ("A", "w:b", i64::from(i >= LAST - 1), 1),
            };
            for s in [site, "w", media] {
                put_text(&mut req, s);
            }
            req.extend_from_slice(&time.to_be_bytes());
            put_int(&mut req, flags);
        }
        assert!((2 << 20..=16 << 20).contains(&req.len()));
        let bytes = run(83, &req).unwrap();
        let mut r = Reader(&bytes);
        // Explicit title equal to the work ID, inherited work URL and cover.
        for value in [LAST - 1, 1, 2, 0, 0, 1, 0, -1, -1, 1] {
            assert_eq!(r.int(), Some(value));
        }
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn schedule_clamps_observations_and_preserves_absent_average() {
        const H: i64 = 3_600_000;
        for (last, avg, n, target, next) in [
            (None, None, 0, None, 15 * H),
            (Some(19 * H), None, 1, Some(6 * H), 6 * H),
            (Some(8 * H), Some(9 * H), 1, Some(10 * H), H * 85 / 10),
            (None, Some(14 * 24 * H), 0, Some(14 * 24 * H), 14 * 24 * H),
        ] {
            let mut req = Vec::new();
            for value in [last, avg] {
                put_int(&mut req, value.is_some().into());
                if let Some(v) = value {
                    req.extend_from_slice(&v.to_be_bytes());
                }
            }
            put_int(&mut req, n);
            req.extend_from_slice(&(20 * H).to_be_bytes());
            let bytes = run(81, &req).unwrap();
            let mut r = Reader(&bytes);
            assert_eq!(nullable(&mut r), Some(target));
            assert_eq!(r.long(), Some(20 * H + next));
            assert_eq!(r.finish(), Some(()));
        }
    }

    #[test]
    fn history_preserves_site_boundaries_metadata_and_utf16_ties() {
        let mut req = Vec::new();
        put_int(&mut req, 5);
        for (site, work, media, time, flags) in [
            ("A", "w", "w", 5_i64, 16 | 8),
            ("B", "w", "w", 7, 0),
            ("A", "w", "w:x", 6, 2),
            ("A", "w", "\u{e000}", 7, 1),
            ("A", "w", "😀", 7, 1),
        ] {
            for s in [site, work, media] {
                put_text(&mut req, s);
            }
            req.extend_from_slice(&time.to_be_bytes());
            put_int(&mut req, flags);
        }
        let bytes = run(83, &req).unwrap();
        let mut r = Reader(&bytes);
        for v in [3, 1, 2, 0, 0, 1, 0, -1, -1, 1] {
            assert_eq!(r.int(), Some(v));
        }
        assert_eq!(r.finish(), Some(()));
    }
}
