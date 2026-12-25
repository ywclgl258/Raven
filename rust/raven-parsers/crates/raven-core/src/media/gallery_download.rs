//! Gallery work planning and state transitions. The host owns the worker jobs,
//! file commits and repository lock. No callback runs before frame validation.
use crate::{put_int, put_text, wire::Reader, MAX_BYTES};
use std::collections::HashSet;

// A suspension point returns an outcome instead of retaining a JNIEnv or a
// coroutine reference across workers. Keep that outcome through FLUSH so a
// cancelled or unclaimed transfer cannot become a successful commit.
pub(super) fn worker(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let command = r.text()?;
    let outcome = r.text()?;
    if !matches!(
        command,
        "CLAIM"
            | "PREPARE"
            | "BEGIN"
            | "TRANSFER"
            | "FLUSH"
            | "COMMIT"
            | "RECOVERY"
            | "COMPLETE"
            | "NOTIFY"
    ) {
        return None;
    }
    let next = match (command, outcome) {
        ("TRANSFER", "OK" | "STALE" | "WAIT" | "CANCELLED" | "ERROR") => "FLUSH",
        (_, "CANCELLED") => "REQUEUE",
        (_, "WAIT") => "RETRY",
        (_, "ERROR") => "FAIL",
        ("CLAIM" | "BEGIN" | "FLUSH" | "COMPLETE", "STALE") => "DONE",
        ("CLAIM", "OK") => "PREPARE",
        ("PREPARE", "OK") => "BEGIN",
        ("BEGIN", "OK") => "TRANSFER",
        ("FLUSH", "OK") => "COMMIT",
        ("COMMIT", "OK") => "RECOVERY",
        ("COMMIT", "PARTIAL") | ("RECOVERY", "OK") => "COMPLETE",
        ("COMPLETE", "OK") => "NOTIFY",
        ("NOTIFY", "OK") => "DONE",
        _ => return None,
    };
    let mut out = Vec::new();
    put_text(&mut out, next);
    Some(out)
}

fn list(r: &mut Reader<'_>) -> Option<Vec<i32>> {
    (0..r.count()?).map(|_| r.int()).collect()
}

pub(super) fn plan(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let total = r.int()?;
    let configured = r.int()?;
    let cap = r.int()?;
    let stagger = r.long()?;
    let mut selection = list(r)?;
    if cap < 1 || stagger < 0 {
        return None;
    }
    if total <= 0 || selection.iter().any(|page| !(1..=total).contains(page)) {
        return Some(0i32.to_be_bytes().to_vec());
    }
    selection.sort_unstable();
    selection.dedup();
    // An empty selection represents a full book. Don't expand the contiguous
    // range on both sides of JNI, particularly for long serials.
    let length = if selection.is_empty() {
        total
    } else {
        selection.len() as i32
    };
    let workers = configured.clamp(1, cap).min(length);
    if 12 + selection.len() as u64 * 4 + workers as u64 * 8 > MAX_BYTES as u64 {
        return None;
    }
    let mut out = 1i32.to_be_bytes().to_vec();
    put_int(&mut out, selection.len() as i32);
    for page in selection {
        put_int(&mut out, page);
    }
    put_int(&mut out, workers);
    for i in 0..workers {
        out.extend(stagger.checked_mul(i64::from(i))?.to_be_bytes());
    }
    Some(out)
}

pub(super) fn transition(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let event = r.int()?;
    let status = r.text()?;
    let mut done = r.int()?;
    let mut total = r.int()?;
    let mut fraction = f32::from_bits(r.int()? as u32);
    let mut bytes = r.long()?;
    let mut session = 0_i64;
    let mut clear_selection = false;
    let mut keep_errors = false;
    // Read the full event before checking its precondition so a legitimate
    // late callback is distinguishable from a truncated or unsupported packet.
    let next = match event {
        0 => matches!(status, "QUEUED" | "DOWNLOADING").then_some("DOWNLOADING"),
        1 => {
            total = r.int()?;
            done = 0;
            fraction = 0.0;
            keep_errors = true;
            (total > 0 && status == "DOWNLOADING").then_some("DOWNLOADING")
        }
        2 => {
            let previous = r.long()?;
            let size = r.long()?;
            session = previous.max(0).saturating_add(size.max(0));
            bytes = bytes.max(session);
            let valid = status == "DOWNLOADING" && (0..total).contains(&done);
            if valid {
                done += 1;
                fraction = (done as f32 / total as f32).clamp(0.0, 1.0);
            }
            valid.then_some("DOWNLOADING")
        }
        3 => {
            let selected = match r.int()? {
                0 => false,
                1 => true,
                _ => return None,
            };
            let count = r.int()?;
            bytes = r.long()?;
            let requested = list(r)?;
            let valid: HashSet<_> = list(r)?.into_iter().collect();
            let complete = count > 0 && valid.len() == count as usize;
            clear_selection = complete;
            total = if selected && !complete {
                requested.len() as i32
            } else {
                count
            };
            done = if selected && !complete {
                requested.len() as i32
            } else {
                valid.len() as i32
            };
            fraction = if total > 0 {
                (done as f32 / total as f32).clamp(0.0, 1.0)
            } else {
                1.0
            };
            let saved = bytes > 0
                && (selected || complete)
                && !requested.is_empty()
                && requested.iter().all(|p| valid.contains(p))
                && valid.iter().all(|p| (1..=count).contains(p));
            (status == "DOWNLOADING" && saved).then_some("COMPLETED")
        }
        4 => (status == "DOWNLOADING").then_some("RETRY_WAIT"),
        5 => (status == "DOWNLOADING").then_some("FAILED"),
        6 => {
            keep_errors = true;
            (status == "DOWNLOADING").then_some("QUEUED")
        }
        7 => matches!(status, "QUEUED" | "DOWNLOADING" | "RETRY_WAIT").then_some("PAUSED"),
        8 => matches!(status, "PAUSED" | "FAILED" | "RETRY_WAIT").then_some("QUEUED"),
        9 => matches!(status, "FAILED" | "CANCELLED").then_some("QUEUED"),
        10 => {
            let deadline = match r.int()? {
                0 => None,
                1 => Some(r.long()?),
                _ => return None,
            };
            let expected = r.long()?;
            (status == "RETRY_WAIT" && deadline == Some(expected)).then_some("QUEUED")
        }
        _ => return None,
    };
    let Some(next) = next else {
        return Some(0i32.to_be_bytes().to_vec());
    };
    let mut out = 1i32.to_be_bytes().to_vec();
    put_text(&mut out, next);
    for n in [done, total, fraction.to_bits() as i32] {
        put_int(&mut out, n);
    }
    out.extend(bytes.to_be_bytes());
    out.extend(session.to_be_bytes());
    put_int(&mut out, i32::from(clear_selection));
    put_int(&mut out, i32::from(keep_errors));
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::media::run;

    #[test]
    fn a_stale_or_cancelled_transfer_flushes_once_and_never_commits() {
        fn next(op: &str, result: &str) -> Option<String> {
            let mut req = Vec::new();
            put_text(&mut req, op);
            put_text(&mut req, result);
            let out = run(724, &req)?;
            let mut reply = Reader(&out);
            let next = reply.text()?.to_owned();
            reply.finish()?;
            Some(next)
        }
        for (result, action) in [
            ("OK", "COMMIT"),
            ("STALE", "DONE"),
            ("CANCELLED", "REQUEUE"),
            ("WAIT", "RETRY"),
            ("ERROR", "FAIL"),
        ] {
            assert_eq!(next("TRANSFER", result).as_deref(), Some("FLUSH"));
            assert_eq!(next("FLUSH", result).as_deref(), Some(action));
        }
        assert_eq!(next("COMMIT", "PARTIAL").as_deref(), Some("COMPLETE"));
        assert_eq!(next("COMMIT", "ERROR").as_deref(), Some("FAIL"));
        assert_eq!(next("COMMIT", "WAIT").as_deref(), Some("RETRY"));
        assert_eq!(next("COMMIT", "CANCELLED").as_deref(), Some("REQUEUE"));
        assert_eq!(next("COMMIT", "OK").as_deref(), Some("RECOVERY"));
        assert_eq!(next("COMPLETE", "STALE").as_deref(), Some("DONE"));
        assert!(next("CLAIM", "PARTIAL").is_none());
        assert!(next("DONE", "OK").is_none());
    }

    #[test]
    fn oversized_worker_lists_are_rejected_before_allocation() {
        let mut req = Vec::new();
        for n in [1 << 29, 1 << 29, 1 << 29] {
            put_int(&mut req, n);
        }
        req.extend(0_i64.to_be_bytes());
        put_int(&mut req, 0);
        assert!(run(713, &req).is_none());
    }

    #[test]
    fn selected_pages_validate_before_any_workers_start() {
        let mut req = Vec::new();
        for v in [8, 7, 3] {
            put_int(&mut req, v);
        }
        req.extend(80_i64.to_be_bytes());
        for v in [3, 7, 3, 7] {
            put_int(&mut req, v);
        }
        let bytes = run(713, &req).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(
            (r.int(), list(&mut r), r.int(), r.long(), r.long()),
            (Some(1), Some(vec![3, 7]), Some(2), Some(0), Some(80))
        );
        assert!(r.finish().is_some());
        *req.last_mut().unwrap() = 9;
        assert_eq!(run(713, &req).unwrap(), [0; 4]);
    }

    fn event(code: i32, status: &str) -> Vec<u8> {
        let mut data = code.to_be_bytes().to_vec();
        put_text(&mut data, status);
        for n in [1, 2, 0.5f32.to_bits() as i32] {
            put_int(&mut data, n);
        }
        data.extend(500_i64.to_be_bytes());
        data
    }

    #[test]
    fn late_work_and_expired_timers_cannot_revive_paused_rows() {
        for n in [0, 4, 5, 6, 7, 9] {
            assert_eq!(run(714, &event(n, "PAUSED")).unwrap(), [0; 4]);
        }
        let mut timer = event(10, "RETRY_WAIT");
        put_int(&mut timer, 1);
        timer.extend(43_i64.to_be_bytes());
        timer.extend(42_i64.to_be_bytes());
        assert_eq!(run(714, &timer).unwrap(), [0; 4]);
        timer.pop();
        assert!(run(714, &timer).is_none());
    }

    #[test]
    fn retry_pause_and_resume_preserve_verified_progress() {
        for (code, status, next) in [
            (4, "DOWNLOADING", "RETRY_WAIT"),
            (10, "RETRY_WAIT", "QUEUED"),
            (7, "RETRY_WAIT", "PAUSED"),
            (8, "PAUSED", "QUEUED"),
            (0, "QUEUED", "DOWNLOADING"),
            (5, "DOWNLOADING", "FAILED"),
            (9, "FAILED", "QUEUED"),
        ] {
            let mut req = event(code, status);
            if code == 10 {
                put_int(&mut req, 1);
                req.extend(42_i64.to_be_bytes());
                req.extend(42_i64.to_be_bytes());
            }
            let out = run(714, &req).unwrap();
            let mut r = Reader(&out);
            assert_eq!((r.int(), r.text()), (Some(1), Some(next)));
            assert_eq!((r.int(), r.int()), (Some(1), Some(2)));
            assert_eq!(r.int(), Some(0.5_f32.to_bits() as i32));
            assert_eq!((r.long(), r.long()), (Some(500), Some(0)));
            assert_eq!((r.int(), r.int()), (Some(0), Some(0)));
            assert!(r.finish().is_some());
        }
    }

    #[test]
    fn audit_must_verify_every_requested_page_before_commit() {
        // Only structurally verified pages enter the host's valid list.
        let commit = |selected: bool, bytes: i64, requested: &[i32], valid: &[i32]| {
            let mut req = event(3, "DOWNLOADING");
            put_int(&mut req, i32::from(selected));
            put_int(&mut req, 3);
            req.extend(bytes.to_be_bytes());
            for pages in [requested, valid] {
                put_int(&mut req, pages.len() as i32);
                for &page in pages {
                    put_int(&mut req, page);
                }
            }
            run(714, &req).unwrap()
        };
        let all = [1, 2, 3];
        assert_eq!(commit(false, 500, &all, &[1, 3]), [0; 4]);
        assert_eq!(commit(false, 500, &[1, 3], &[1, 3]), [0; 4]);
        assert_eq!(commit(true, 500, &[2], &[1, 3]), [0; 4]);
        assert_eq!(commit(true, 0, &[2], &[]), [0; 4]);
        assert_eq!(commit(true, 0, &[2], &[2]), [0; 4]);
        assert_eq!(commit(true, 500, &[2], &[1, 2, 4]), [0; 4]);

        let out = commit(true, 640, &[2], &[1, 2]);
        let mut r = Reader(&out);
        assert_eq!((r.int(), r.text()), (Some(1), Some("COMPLETED")));
        assert_eq!((r.int(), r.int()), (Some(1), Some(1)));
        assert_eq!(r.int(), Some(1_f32.to_bits() as i32));
        assert_eq!((r.long(), r.long()), (Some(640), Some(0)));
        assert_eq!((r.int(), r.int()), (Some(0), Some(0)));
        assert!(r.finish().is_some());
    }

    #[test]
    fn last_repaired_page_converts_selection_to_whole_book() {
        let mut commit = event(3, "DOWNLOADING");
        put_int(&mut commit, 1);
        put_int(&mut commit, 4);
        commit.extend(3200i64.to_be_bytes());
        for value in [1, 2, 4, 1, 2, 3, 4] {
            put_int(&mut commit, value);
        }
        let bytes = run(714, &commit).unwrap();
        let mut r = Reader(&bytes);
        assert_eq!(
            (r.int(), r.text(), r.int(), r.int()),
            (Some(1), Some("COMPLETED"), Some(4), Some(4))
        );
        assert_eq!(
            (r.int(), r.long(), r.long(), r.int(), r.int()),
            (
                Some(1f32.to_bits() as i32),
                Some(3200),
                Some(0),
                Some(1),
                Some(0)
            )
        );
        assert!(r.finish().is_some());
    }
}
