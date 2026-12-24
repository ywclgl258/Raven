//! Media3 owns its application thread and the actual transfer objects. Each
//! request is a fresh snapshot; no Android object or reservation is retained.
use super::compare_downloads;
use crate::{
    put_int, put_text,
    wire::{indices, Reader},
};
use std::collections::HashSet;

// Media3 Download.STATE_* values, also covered by tests using the actual constants.
pub(super) const QUEUED: i32 = 0;
pub(super) const STOPPED: i32 = 1;
const DOWNLOADING: i32 = 2;
pub(super) const COMPLETED: i32 = 3;
pub(super) const FAILED: i32 = 4;
const REMOVING: i32 = 5;
const RESTARTING: i32 = 7;

pub(super) fn active(state: i32) -> bool {
    matches!(state, DOWNLOADING | QUEUED | RESTARTING)
}

fn state_name(state: i32, reason: i32, waiting: i32) -> &'static str {
    match state {
        COMPLETED => "COMPLETED",
        DOWNLOADING => "DOWNLOADING",
        FAILED => "FAILED",
        STOPPED if reason != waiting => "PAUSED",
        REMOVING => "CANCELLED",
        _ => "QUEUED",
    }
}

// Mode 0 releases eligible slots. Modes 1/2 re-rank the *whole* waiting queue
// before doing any I/O. Empty order with found=true is a no-op, not a missing ID.
pub(super) fn schedule(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let mode = r.int()?;
    let target = r.text()?;
    let delta = r.int()?;
    let max = usize::try_from(r.int()?).ok()?;
    let mut occupied = usize::try_from(r.int()?).ok()?;
    let waiting = r.int()?;
    if !(0..=2).contains(&mode) || waiting == 0 {
        return None;
    }
    let mut candidates = Vec::new();
    let mut seen = HashSet::new();
    for i in 0..r.count()? {
        let state = r.int()?;
        let reason = r.int()?;
        let blocked = match r.int()? {
            0 => false,
            1 => true,
            _ => return None,
        };
        let priority = r.int()?;
        let created = r.long()?;
        let id = r.text()?;
        if active(state) {
            occupied += 1;
        }
        if state == STOPPED && reason == waiting && !blocked && seen.insert(id) {
            candidates.push((i, priority, created, Some(id)));
        }
    }
    candidates.sort_by(compare_downloads);
    let mut found = true;
    if mode == 0 {
        candidates.truncate(max.saturating_sub(occupied));
    } else if let Some(from) = candidates.iter().position(|row| row.3 == Some(target)) {
        let to = if mode == 2 {
            0
        } else {
            (from as i64 - i64::from(delta)).clamp(0, candidates.len() as i64 - 1) as usize
        };
        if from == to {
            candidates.clear();
        } else {
            let row = candidates.remove(from);
            candidates.insert(to, row);
        }
    } else {
        found = false;
        candidates.clear();
    }
    let mut out = i32::from(found).to_be_bytes().to_vec();
    out.extend(indices(candidates.into_iter().map(|entry| entry.0)));
    Some(out)
}

#[derive(Copy, Clone)]
struct Transfer {
    state: i32,
    reason: i32,
    percent: f32,
    bytes: i64,
    length: i64,
}

impl Transfer {
    fn fraction(&self, fallback: f32) -> f32 {
        if self.state == COMPLETED {
            1.0
        } else if self.percent >= 0.0 && self.percent.is_finite() {
            (self.percent / 100.0).clamp(0.0, 1.0)
        } else if self.length > 0 && self.bytes > 0 {
            (self.bytes as f32 / self.length as f32).clamp(0.0, 0.99)
        } else if fallback.is_finite() {
            fallback.clamp(0.0, 1.0)
        } else {
            0.0
        }
    }
    fn display_percent(&self) -> i32 {
        if self.percent >= 0.0 && self.percent.is_finite() {
            self.percent.round().clamp(0.0, 100.0) as i32
        } else if self.length > 0 && self.bytes > 0 {
            (self.bytes as f64 / self.length as f64 * 100.0)
                .round()
                .clamp(0.0, 99.0) as i32
        } else {
            -1
        }
    }
}

// The same projection drives foreground selection and persistent progress.
// A byte-derived estimate never claims completion while the transfer is live.
pub(super) fn project(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let waiting = r.int()?;
    let fallback = f32::from_bits(r.int()? as u32);
    let previous_total = match r.int()? {
        0 => None,
        1 => Some(r.long()?),
        _ => return None,
    };
    let mut primary: Option<(usize, Transfer)> = None;
    let mut active_count = 0;
    for i in 0..r.count()? {
        let row = Transfer {
            state: r.int()?,
            reason: r.int()?,
            percent: f32::from_bits(r.int()? as u32),
            bytes: r.long()?,
            length: r.long()?,
        };
        if active(row.state) {
            active_count += 1;
        }
        if primary.is_none_or(|(_, p)| p.state != DOWNLOADING && row.state == DOWNLOADING) {
            primary = Some((i, row));
        }
    }
    let (idx, row) = primary?;
    let status = state_name(row.state, row.reason, waiting);
    let prior = if matches!(status, "DOWNLOADING" | "PAUSED") {
        fallback
    } else {
        0.0
    };
    let fraction = row.fraction(prior);
    let total = (row.length > 0).then_some(row.length).or(previous_total);
    let mut out = Vec::new();
    put_int(&mut out, idx as i32);
    put_int(&mut out, active_count);
    put_text(&mut out, status);
    put_int(&mut out, fraction.to_bits() as i32);
    out.extend(row.bytes.max(0).to_be_bytes());
    put_int(&mut out, i32::from(total.is_some()));
    if let Some(value) = total {
        out.extend(value.to_be_bytes());
    }
    put_int(&mut out, row.display_percent());
    put_int(&mut out, (fraction * 100.0).round() as i32);
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn dispatch_reserves_unacknowledged_slots_and_skips_blocked_transfers() {
        let mut request = Vec::new();
        put_int(&mut request, 0);
        put_text(&mut request, "");
        for v in [0, 4, 1, 2, 7] {
            put_int(&mut request, v);
        }
        for (id, state, reason, blocked, priority) in [
            ("a", STOPPED, 2, 0, 3),
            ("b", QUEUED, 0, 0, 0),
            ("c", RESTARTING, 0, 0, 0),
            ("d", STOPPED, 2, 1, 9),
            ("e", STOPPED, 1, 0, 12),
            ("z", STOPPED, 2, 0, 5),
            ("f", STOPPED, 2, 0, 5),
        ] {
            for v in [state, reason, blocked, priority] {
                put_int(&mut request, v);
            }
            request.extend(1i64.to_be_bytes());
            put_text(&mut request, id);
        }
        let result = crate::media::run(711, &request).unwrap();
        let mut r = Reader(&result);
        assert_eq!((r.int(), r.int(), r.int()), (Some(1), Some(1), Some(6)));
        assert!(r.finish().is_some());
        request.pop();
        assert!(crate::media::run(711, &request).is_none());
    }
    #[test]
    fn duplicate_waiters_release_only_one_slot_per_id() {
        let mut req = Vec::new();
        put_int(&mut req, 0);
        put_text(&mut req, "");
        for n in [0, 2, 0, 2, 3] {
            put_int(&mut req, n);
        }
        for id in ["a", "a", "b"] {
            for n in [STOPPED, 2, 0, 0] {
                put_int(&mut req, n);
            }
            req.extend(1_i64.to_be_bytes());
            put_text(&mut req, id);
        }
        let out = crate::media::run(711, &req).unwrap();
        let mut r = Reader(&out);
        assert_eq!((r.int(), r.count()), (Some(1), Some(2)));
        assert_eq!((r.int(), r.int()), (Some(0), Some(2)));
        assert!(r.finish().is_some());
    }

    #[test]
    fn projected_bytes_follow_the_current_snapshot_without_inferring_completion() {
        for (state, bytes, length, status, active, percent, total) in [
            (DOWNLOADING, 25_i64, 100_i64, "DOWNLOADING", 1, 25, 100),
            (RESTARTING, 0, -1, "QUEUED", 1, -1, 200),
            (FAILED, 25, 100, "FAILED", 0, 25, 100),
            (DOWNLOADING, 100, 100, "DOWNLOADING", 1, 99, 100),
            (COMPLETED, 100, 100, "COMPLETED", 0, 99, 100),
        ] {
            let mut req = Vec::new();
            for n in [2, 0.75_f32.to_bits() as i32, 1] {
                put_int(&mut req, n);
            }
            req.extend(200_i64.to_be_bytes());
            for n in [1, state, 0, (-1_f32).to_bits() as i32] {
                put_int(&mut req, n);
            }
            req.extend(bytes.to_be_bytes());
            req.extend(length.to_be_bytes());
            let out = crate::media::run(712, &req).unwrap();
            let mut r = Reader(&out);
            assert_eq!(
                (r.int(), r.int(), r.text()),
                (Some(0), Some(active), Some(status))
            );
            let progress = if state == COMPLETED {
                100
            } else {
                percent.max(0)
            };
            assert_eq!(r.int(), Some((progress as f32 / 100.0).to_bits() as i32));
            assert_eq!(
                (r.long(), r.int(), r.long()),
                (Some(bytes), Some(1), Some(total))
            );
            assert_eq!((r.int(), r.int()), (Some(percent), Some(progress)));
            assert!(r.finish().is_some());
            req.pop();
            assert!(crate::media::run(712, &req).is_none());
        }
    }

    #[test]
    fn state_and_progress_keep_manual_pause_distinct_from_queued() {
        assert_eq!(state_name(STOPPED, 1, 2), "PAUSED");
        assert_eq!(state_name(STOPPED, 2, 2), "QUEUED");
        let mut row = Transfer {
            state: DOWNLOADING,
            reason: 0,
            percent: f32::NAN,
            bytes: 110,
            length: 100,
        };
        assert_eq!((row.fraction(0.1), row.display_percent()), (0.99, 99));
        row.length = -1;
        assert_eq!((row.fraction(0.67), row.display_percent()), (0.67, -1));
        row.state = COMPLETED;
        assert_eq!(row.fraction(0.5), 1.0);
    }
}
