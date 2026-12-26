//! Failure classification uses only typed facts. Neither exception messages
//! nor request/response headers are included in the packet.
use super::flag;
use crate::{put_int, put_text, wire::Reader};

const MAX_ATTEMPTS: i32 = 3;
const MAX_AUTO_WAIT_MS: i64 = 30_000;
const MAX_RETRY_AFTER_MS: i64 = 7 * 24 * 60 * 60 * 1_000;

pub(super) enum Retry {
    Stop,
    Defer,
    Inline { next: i32, wait: i64 },
}

fn backoff(attempt: i32) -> i64 {
    1_000_i64 << (attempt.clamp(1, 3) - 1)
}

pub(super) fn retry(
    attempt: i32,
    max: i32,
    allowed: bool,
    now: i64,
    limit: i64,
    deadline: Option<i64>,
) -> Retry {
    if !allowed || attempt < 1 || max < 1 || limit < 0 {
        return Retry::Stop;
    }
    let wait = deadline.map(|t| t.saturating_sub(now).max(0));
    if wait.is_some_and(|ms| ms > limit) {
        return Retry::Defer;
    }
    if attempt >= max {
        return Retry::Stop;
    }
    Retry::Inline {
        next: attempt + 1,
        wait: wait.unwrap_or_else(|| backoff(attempt)),
    }
}

fn seconds_ms(seconds: i64, limit: i64) -> i64 {
    seconds.clamp(0, limit / 1_000) * 1_000
}

pub(super) fn timing(command: &str, r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let ms = match command {
        "LIMITS" => {
            let mut out = Vec::new();
            put_int(&mut out, MAX_ATTEMPTS);
            out.extend(MAX_AUTO_WAIT_MS.to_be_bytes());
            out.extend(MAX_RETRY_AFTER_MS.to_be_bytes());
            return Some(out);
        }
        "BACKOFF" => backoff(r.int()?),
        "INLINE" => {
            let allowed = flag(r)?;
            let now = r.long()?;
            let wait = if flag(r)? {
                r.long()?.saturating_sub(now).max(0)
            } else {
                0
            };
            if allowed && wait <= MAX_AUTO_WAIT_MS {
                wait
            } else {
                -1
            }
        }
        "SECONDS" => seconds_ms(r.long()?, MAX_RETRY_AFTER_MS),
        "DATE" => r
            .long()?
            .saturating_sub(r.long()?)
            .clamp(0, MAX_RETRY_AFTER_MS),
        "DEADLINE" => r
            .long()?
            .saturating_add(seconds_ms(r.long()?, MAX_RETRY_AFTER_MS)),
        "TIMER" => r.long()?.saturating_sub(r.long()?).max(0),
        _ => return None,
    };
    Some(ms.to_be_bytes().to_vec())
}

pub(super) fn classify(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    decide(r, None)
}

pub(super) fn classify_and_retry(r: &mut Reader<'_>, file: bool) -> Option<Vec<u8>> {
    let attempt = r.int()?;
    if !(1..=MAX_ATTEMPTS).contains(&attempt) {
        return None;
    }
    decide(r, Some((attempt, file)))
}

fn decide(r: &mut Reader<'_>, transfer: Option<(i32, bool)>) -> Option<Vec<u8>> {
    let cause = r.text()?;
    let original = flag(r)?;
    let commit = flag(r)?;
    let handshake = flag(r)?;
    let security = flag(r)?;
    let interrupted = flag(r)?;
    let now = r.long()?;
    let max_wait = if transfer.is_some() {
        MAX_RETRY_AFTER_MS
    } else {
        r.long()?
    };
    if max_wait < 0 {
        return None;
    }
    let retry_seconds = if flag(r)? { Some(r.long()?) } else { None };
    let transient = interrupted && !security;
    let category = match cause {
        "NETWORK" => "NETWORK",
        "LIMIT" | "CHALLENGE" => "RATE_LIMITED",
        "AUTH" | "DENIED" => "AUTH_REQUIRED",
        "NOT_FOUND" => "NOT_FOUND",
        "QUOTA" => "QUOTA_EXCEEDED",
        "SOURCE" => "SOURCE_CHANGED",
        "CANCEL" => "UNKNOWN",
        "TLS" if transient => "NETWORK",
        "TLS" => "TLS",
        "STORAGE" => "STORAGE",
        "IO" | "OTHER" if commit => "STORAGE",
        "IO" | "OTHER" if security || handshake && !transient => "TLS",
        "IO" | "OTHER" if handshake && transient => "NETWORK",
        "IO" => "NETWORK",
        "OTHER" => "UNKNOWN",
        _ => return None,
    };
    // A failed original-image request may already have consumed quota.
    let retryable = !original && matches!(category, "RATE_LIMITED" | "NETWORK");
    let deadline = retry_seconds
        .filter(|_| retryable && cause == "LIMIT")
        .map(|seconds| now.saturating_add(seconds_ms(seconds, max_wait)));
    let mut out = Vec::new();
    put_text(&mut out, category);
    put_int(&mut out, i32::from(retryable));
    put_int(&mut out, i32::from(deadline.is_some()));
    if let Some(t) = deadline {
        out.extend(t.to_be_bytes());
    }
    if let Some((attempt, file)) = transfer {
        // A raw IO error from a file source may be a local write failure. Only the
        // explicit network/limit signals from that source authorize a replay.
        let allowed = retryable && (!file || matches!(cause, "NETWORK" | "LIMIT"));
        match retry(
            attempt,
            MAX_ATTEMPTS,
            allowed,
            now,
            MAX_AUTO_WAIT_MS,
            deadline,
        ) {
            Retry::Stop => put_text(&mut out, "FAIL"),
            Retry::Defer => put_text(&mut out, "DEFER"),
            Retry::Inline { next, wait } => {
                put_text(&mut out, "RETRY");
                put_int(&mut out, next);
                out.extend(wait.to_be_bytes());
                put_int(&mut out, i32::from(category == "RATE_LIMITED"));
            }
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    fn check_ms(command: &str, fields: &[u8], expected: i64) {
        let mut data = Vec::new();
        put_text(&mut data, command);
        data.extend(fields);
        assert_eq!(
            crate::media::run(727, &data).unwrap(),
            expected.to_be_bytes()
        );
    }

    #[test]
    fn retry_limits_and_backoff_match_gallery_decisions() {
        let mut data = Vec::new();
        put_text(&mut data, "LIMITS");
        let out = crate::media::run(727, &data).unwrap();
        let mut r = Reader(&out);
        assert_eq!(
            (r.int(), r.long(), r.long()),
            (Some(3), Some(30_000), Some(604_800_000))
        );
        assert!(r.finish().is_some());
        for (attempt, ms) in [
            (i32::MIN, 1_000),
            (0, 1_000),
            (1, 1_000),
            (2, 2_000),
            (3, 4_000),
            (i32::MAX, 4_000),
        ] {
            check_ms("BACKOFF", &attempt.to_be_bytes(), ms);
            if (1..=3).contains(&attempt) {
                let mut gallery = Vec::new();
                for n in [attempt, 4, 1] {
                    put_int(&mut gallery, n);
                }
                gallery.extend(0_i64.to_be_bytes());
                gallery.extend(MAX_AUTO_WAIT_MS.to_be_bytes());
                put_int(&mut gallery, 0);
                assert_eq!(crate::media::run(703, &gallery).unwrap(), ms.to_be_bytes());
            }
        }
    }

    #[test]
    fn inline_wait_distinguishes_absent_expired_and_deferred_deadlines() {
        for (allowed, deadline, ms) in [
            (0, None, -1),
            (1, None, 0),
            (1, Some(i64::MIN), 0),
            (1, Some(30_001), 30_000),
            (1, Some(30_002), -1),
            (0, Some(2), -1),
        ] {
            let mut fields = Vec::new();
            put_int(&mut fields, allowed);
            fields.extend(1_i64.to_be_bytes());
            put_int(&mut fields, i32::from(deadline.is_some()));
            if let Some(t) = deadline {
                fields.extend(t.to_be_bytes());
            }
            check_ms("INLINE", &fields, ms);
        }
    }

    #[test]
    fn server_wait_is_bounded_but_timer_keeps_the_full_remaining_duration() {
        for (seconds, ms) in [(-1_i64, 0), (60, 60_000), (i64::MAX, 604_800_000)] {
            check_ms("SECONDS", &seconds.to_be_bytes(), ms);
        }
        for (command, first, second, expected) in [
            ("DATE", i64::MAX, i64::MIN, 604_800_000),
            ("DATE", 1, 2, 0),
            ("DEADLINE", i64::MAX - 1, 10, i64::MAX),
            ("TIMER", i64::MAX, i64::MIN, i64::MAX),
            ("TIMER", 99, 10, 89),
            ("TIMER", 1, 2, 0),
        ] {
            check_ms(
                command,
                &[first.to_be_bytes(), second.to_be_bytes()].concat(),
                expected,
            );
        }
    }

    #[test]
    fn certificate_failures_and_originals_are_not_automatically_retried() {
        for (key, original, security, expected, retry) in [
            ("LIMIT", 1, 0, "RATE_LIMITED", 0),
            ("LIMIT", 0, 0, "RATE_LIMITED", 1),
            ("IO", 0, 1, "TLS", 0),
            ("IO", 0, 0, "NETWORK", 1),
        ] {
            let mut data = Vec::new();
            put_text(&mut data, key);
            for n in [original, 0, 1, security, 1] {
                put_int(&mut data, n);
            }
            data.extend(1_000_i64.to_be_bytes());
            data.extend(10_000_i64.to_be_bytes());
            put_int(&mut data, 1);
            data.extend(i64::MAX.to_be_bytes());
            let out = crate::media::run(720, &data).unwrap();
            let mut r = Reader(&out);
            assert_eq!((r.text(), r.int()), (Some(expected), Some(retry)));
            if key == "LIMIT" && retry == 1 {
                assert_eq!((r.int(), r.long()), (Some(1), Some(11_000)));
            } else {
                assert_eq!(r.int(), Some(0));
            }
            assert!(r.finish().is_some());
        }
    }
}
