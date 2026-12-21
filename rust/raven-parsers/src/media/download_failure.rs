//! Failure classification uses only typed facts. Neither exception messages
//! nor request/response headers are included in the packet.
use super::flag;
use crate::{put_int, put_text, wire::Reader};

pub(super) fn classify(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let cause = r.text()?;
    let original = flag(r)?;
    let commit = flag(r)?;
    let handshake = flag(r)?;
    let security = flag(r)?;
    let interrupted = flag(r)?;
    let now = r.long()?;
    let max_wait = r.long()?;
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
    let retry = !original && matches!(category, "RATE_LIMITED" | "NETWORK");
    let deadline = retry_seconds
        .filter(|_| retry && cause == "LIMIT")
        .map(|seconds| now.saturating_add(seconds.clamp(0, max_wait / 1000) * 1000));
    let mut out = Vec::new();
    put_text(&mut out, category);
    put_int(&mut out, i32::from(retry));
    put_int(&mut out, i32::from(deadline.is_some()));
    if let Some(t) = deadline {
        out.extend(t.to_be_bytes());
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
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
