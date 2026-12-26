//! Decisions use a fresh persisted row, never the task captured by an old timer.
//! Host jobs and Android wakeups carry only an ID and the expected retry deadline.
use super::{download_failure, flag};
use crate::{put_text, wire::Reader};

pub(super) fn run(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let event = r.text()?;
    if matches!(event, "FILE_ERROR" | "GALLERY_ERROR") {
        return download_failure::classify_and_retry(r, event == "FILE_ERROR");
    }
    let kind = r.text()?;
    let status = r.text()?;
    let now = r.long()?;
    let deadline = if flag(r)? { Some(r.long()?) } else { None };
    let active = flag(r)?;
    let online = flag(r)?;
    let writable = flag(r)?;
    let expected = if event == "TIMER" {
        Some(r.long()?)
    } else {
        None
    };
    let file = matches!(kind, "AUDIO" | "NOVEL");
    let gallery = matches!(kind, "COMIC" | "PHOTO");
    let waiting = status == "RETRY_WAIT";
    let pending = file && matches!(status, "QUEUED" | "DOWNLOADING" | "RETRY_WAIT");
    let wait = deadline
        .filter(|_| waiting)
        .map_or(0, |at| at.saturating_sub(now).max(0));
    let allowed = online && writable;
    let action = match event {
        "PAUSE" if pending => "PAUSE",
        "INTERRUPT" if pending && !waiting => "QUEUE",
        "PAUSE" | "INTERRUPT" => "IGNORE",
        "CHECK" => {
            if pending {
                "RETRY_LATER"
            } else {
                "IGNORE"
            }
        }
        "WAKE" if !pending => "IGNORE",
        "WAKE" if !allowed || wait > 0 => "RETRY_LATER",
        "WAKE" if active => "JOIN",
        "WAKE" => "START",
        "RECOVER" if !pending || active || !allowed => "IGNORE",
        "RECOVER" if wait > 0 => "WAIT",
        "RECOVER" => "START",
        "RESUME" | "RETRY" => {
            let eligible =
                status == "FAILED" || (event == "RESUME" && matches!(status, "PAUSED" | "QUEUED"));
            if !file || !eligible || active {
                "IGNORE"
            } else if online {
                "START"
            } else {
                "QUEUE"
            }
        }
        "TIMER" if !waiting || deadline != expected || !(file || gallery) => "IGNORE",
        "TIMER" if wait > 0 => "WAIT",
        "TIMER" if gallery => "QUEUE",
        "TIMER" if allowed => "START",
        "TIMER" => "IGNORE",
        "CLAIM" if pending && allowed && wait == 0 => "CLAIM",
        "CONTINUE" if file && allowed && status == "DOWNLOADING" => "CLAIM",
        "CLAIM" | "CONTINUE" => "IGNORE",
        _ => return None,
    };
    let mut out = Vec::new();
    put_text(&mut out, action);
    if action == "WAIT" {
        out.extend(wait.to_be_bytes());
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{media::run, put_int};

    fn plan(
        event: &str,
        kind: &str,
        status: &str,
        deadline: Option<i64>,
        expected: Option<i64>,
        flags: [i32; 3],
    ) -> Option<(String, i64)> {
        let mut req = Vec::new();
        for value in [event, kind, status] {
            put_text(&mut req, value);
        }
        req.extend(1_000_i64.to_be_bytes());
        put_int(&mut req, i32::from(deadline.is_some()));
        if let Some(deadline) = deadline {
            req.extend(deadline.to_be_bytes());
        }
        req.extend(flags.into_iter().flat_map(i32::to_be_bytes));
        if let Some(expected) = expected {
            req.extend(expected.to_be_bytes());
        }
        let bytes = run(858, &req)?;
        let mut result = Reader(&bytes);
        let action = result.text()?.to_owned();
        let wait = if action == "WAIT" { result.long()? } else { 0 };
        result.finish()?;
        Some((action, wait))
    }

    #[test]
    fn restoration_rechecks_ownership_deadlines_and_manual_pauses() {
        for (event, status, deadline, flags, action) in [
            ("WAKE", "DOWNLOADING", None, [0, 1, 1], "START"),
            ("WAKE", "DOWNLOADING", None, [1, 1, 1], "JOIN"),
            ("WAKE", "RETRY_WAIT", Some(1001), [0, 1, 1], "RETRY_LATER"),
            ("WAKE", "RETRY_WAIT", Some(1000), [0, 1, 1], "START"),
            ("WAKE", "QUEUED", None, [0, 0, 1], "RETRY_LATER"),
            ("WAKE", "QUEUED", None, [0, 1, 0], "RETRY_LATER"),
            ("CHECK", "QUEUED", None, [0, 0, 0], "RETRY_LATER"),
            ("CHECK", "COMPLETED", None, [0, 0, 0], "IGNORE"),
            ("INTERRUPT", "RETRY_WAIT", Some(1001), [0, 0, 1], "IGNORE"),
            ("PAUSE", "RETRY_WAIT", Some(1001), [0, 0, 1], "PAUSE"),
            ("INTERRUPT", "DOWNLOADING", None, [0, 0, 1], "QUEUE"),
            ("RECOVER", "DOWNLOADING", None, [1, 1, 1], "IGNORE"),
            ("RECOVER", "RETRY_WAIT", Some(1001), [0, 1, 1], "WAIT"),
            ("RECOVER", "RETRY_WAIT", None, [0, 1, 1], "START"),
            ("CLAIM", "RETRY_WAIT", Some(1001), [1, 1, 1], "IGNORE"),
            ("CLAIM", "DOWNLOADING", None, [1, 1, 1], "CLAIM"),
            ("CONTINUE", "QUEUED", None, [1, 1, 1], "IGNORE"),
            ("RESUME", "PAUSED", None, [0, 0, 1], "QUEUE"),
            ("RESUME", "FAILED", None, [0, 1, 1], "START"),
            ("RETRY", "PAUSED", None, [0, 1, 1], "IGNORE"),
        ] {
            let reply = plan(event, "NOVEL", status, deadline, None, flags).unwrap();
            assert_eq!(reply.0, action, "{event}, {status}");
        }
        for event in ["WAKE", "RECOVER", "CLAIM", "CONTINUE"] {
            for status in ["PAUSED", "FAILED", "COMPLETED", "CANCELLED"] {
                assert_eq!(
                    plan(event, "AUDIO", status, None, None, [0, 1, 1])
                        .unwrap()
                        .0,
                    "IGNORE"
                );
            }
        }
    }

    #[test]
    fn timers_require_the_original_deadline_and_current_wall_clock() {
        for kind in ["AUDIO", "NOVEL", "COMIC", "PHOTO"] {
            let timer =
                |at, expected| plan("TIMER", kind, "RETRY_WAIT", Some(at), expected, [1, 1, 1]);
            assert_eq!(timer(1002, Some(1002)), Some(("WAIT".into(), 2)));
            assert_eq!(timer(1000, Some(999)), Some(("IGNORE".into(), 0)));
            let due = if matches!(kind, "AUDIO" | "NOVEL") {
                "START"
            } else {
                "QUEUE"
            };
            assert_eq!(timer(999, Some(999)), Some((due.into(), 0)));
            assert!(timer(1000, None).is_none());
        }
        assert!(plan("WAKE", "AUDIO", "QUEUED", None, Some(10), [1, 1, 1]).is_none());
        assert!(plan("WAKE", "AUDIO", "QUEUED", None, None, [2, 1, 1]).is_none());
    }

    #[test]
    fn one_failure_frame_returns_replay_policy_and_attempt_budget() {
        for (event, cause, attempt, original, seconds, expected, wait) in [
            ("FILE_ERROR", "NETWORK", 1, 0, None, "RETRY", 1000),
            ("FILE_ERROR", "NETWORK", 2, 0, None, "RETRY", 2000),
            ("FILE_ERROR", "NETWORK", 3, 0, None, "FAIL", 0),
            ("FILE_ERROR", "IO", 1, 0, None, "FAIL", 0),
            ("GALLERY_ERROR", "IO", 1, 0, None, "RETRY", 1000),
            ("GALLERY_ERROR", "AUTH", 1, 0, None, "FAIL", 0),
            ("GALLERY_ERROR", "LIMIT", 1, 1, Some(120_i64), "FAIL", 0),
            ("GALLERY_ERROR", "LIMIT", 1, 0, Some(30), "RETRY", 30000),
            ("FILE_ERROR", "LIMIT", 3, 0, Some(31), "DEFER", 0),
            ("FILE_ERROR", "LIMIT", 1, 0, Some(0), "RETRY", 0),
        ] {
            let mut data = Vec::new();
            put_text(&mut data, event);
            put_int(&mut data, attempt);
            put_text(&mut data, cause);
            put_int(&mut data, original);
            data.extend([0; 16]);
            data.extend(42_i64.to_be_bytes());
            put_int(&mut data, i32::from(seconds.is_some()));
            if let Some(s) = seconds {
                data.extend(s.to_be_bytes());
            }
            let bytes = run(858, &data).unwrap();
            let mut result = Reader(&bytes);
            result.text().unwrap();
            flag(&mut result).unwrap();
            if flag(&mut result).unwrap() {
                assert_eq!(result.long(), Some(42 + seconds.unwrap() * 1000));
            }
            assert_eq!(result.text(), Some(expected));
            if expected == "RETRY" {
                assert_eq!(result.int(), Some(attempt + 1));
                assert_eq!(result.long(), Some(wait));
                assert_eq!(flag(&mut result), Some(cause == "LIMIT"));
            }
            result.finish().unwrap();
            data.pop();
            assert!(run(858, &data).is_none());
        }
    }
}
