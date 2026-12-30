//! Playback recovery receives Media3 codes and state, never addresses, headers or exception text.
use super::flag;
use crate::{put_int, put_text, wire::Reader};

// Media3 PlaybackException codes. Resource reclamation (4006) is not a format failure.
fn reason(code: i32, status: Option<i32>) -> &'static str {
    match status {
        Some(401) => "LOGIN",
        Some(403) => "FORBIDDEN",
        Some(404 | 410) => "EXPIRED",
        Some(429) => "RATE_LIMIT",
        Some(_) => "HTTP",
        None => match code {
            1003 | 2001 | 2002 => "NETWORK",
            2004 => "BAD_STATUS",
            2005 => "EXPIRED",
            3001 | 3003 | 3004 => "FORMAT",
            4001..=4005 => "DECODER",
            _ => "OTHER",
        },
    }
}

pub(super) fn run(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let event = r.text()?;
    let offline = flag(r)?;
    let local = flag(r)?;
    let online = !offline && !local;
    let mut steps = Vec::new();
    let problem = match event {
        "ERROR" => {
            let code = r.int()?;
            let status = if flag(r)? { Some(r.int()?) } else { None };
            if flag(r)? {
                steps.push("REMOVE_SUBTITLE");
            }
            steps.push("LOG");
            // An HTTP cause controls the terminal message, not the decoder retry.
            if online && reason(code, None) == "DECODER" {
                steps.push("SAME_TIER");
            }
            reason(code, status)
        }
        "UNSELECTED" => {
            steps.push("LOG");
            if online {
                steps.push("SAME_TIER");
            }
            steps.push("PAUSE");
            "UNSELECTED"
        }
        "NO_FRAME" => return watchdog(r, online),
        _ => return None,
    };
    let mut out = Vec::new();
    put_text(&mut out, problem);
    put_int(&mut out, steps.len() as i32);
    for step in steps {
        put_text(&mut out, step);
    }
    Some(out)
}

// A gap in presentation clears the timer, but only a new load resets the retry budget.
fn watchdog(r: &mut Reader<'_>, online: bool) -> Option<Vec<u8>> {
    let now = r.long()?;
    let mut since = r.long()?;
    let mut phase = r.text()?;
    let timeout = r.long()?;
    if now < 0 || since < -1 || timeout <= 0 || !matches!(phase, "INITIAL" | "REBOUND" | "SPENT") {
        return None;
    }
    let mut action = "WAIT";
    if since < 0 || now < since {
        since = now;
    } else if now - since >= timeout {
        since = now;
        match phase {
            "INITIAL" => {
                phase = "REBOUND";
                action = "REBIND";
            }
            "REBOUND" => {
                phase = "SPENT";
                if online {
                    action = "TRY_SAME_THEN_SUGGEST";
                }
            }
            _ => {}
        }
    }
    let mut out = since.to_be_bytes().to_vec();
    put_text(&mut out, phase);
    put_text(&mut out, action);
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn packet(event: &str, offline: bool, local: bool) -> Vec<u8> {
        let mut bytes = Vec::new();
        put_text(&mut bytes, event);
        put_int(&mut bytes, offline as i32);
        put_int(&mut bytes, local as i32);
        bytes
    }

    fn failure(bytes: &[u8]) -> (String, Vec<String>) {
        let result = crate::media::run(728, bytes).unwrap();
        let mut r = Reader(&result);
        let problem = r.text().unwrap().to_owned();
        let steps = r
            .strings()
            .unwrap()
            .into_iter()
            .map(str::to_owned)
            .collect();
        r.finish().unwrap();
        (problem, steps)
    }

    #[test]
    fn subtitle_retry_precedes_same_tier_and_http_preserves_the_reason() {
        for (offline, local) in [(false, false), (true, false), (false, true)] {
            let mut bytes = packet("ERROR", offline, local);
            for n in [4003, 1, 403, 1] {
                put_int(&mut bytes, n);
            }
            let (problem, steps) = failure(&bytes);
            assert_eq!(problem, "FORBIDDEN");
            let mut expected = vec!["REMOVE_SUBTITLE", "LOG"];
            if !offline && !local {
                expected.push("SAME_TIER");
            }
            assert_eq!(steps, expected);
            let (problem, steps) = failure(&packet("UNSELECTED", offline, local));
            assert_eq!(problem, "UNSELECTED");
            if offline || local {
                assert_eq!(steps, ["LOG", "PAUSE"]);
            } else {
                assert_eq!(steps, ["LOG", "SAME_TIER", "PAUSE"]);
            }
        }
    }

    #[test]
    fn only_decoder_failures_retry_and_unknown_codes_preserve_platform_detail() {
        for code in [
            1003, 2001, 2002, 2004, 2005, 3001, 3002, 3003, 3004, 4000, 4001, 4002, 4003, 4004,
            4005, 4006, 9999,
        ] {
            let mut bytes = packet("ERROR", false, false);
            for n in [code, 0, 0] {
                put_int(&mut bytes, n);
            }
            let (message, steps) = failure(&bytes);
            if (4001..=4005).contains(&code) {
                assert_eq!(steps, ["LOG", "SAME_TIER"]);
                assert_eq!(message, "DECODER");
            } else {
                assert_eq!(steps, ["LOG"]);
            }
            if matches!(code, 3002 | 4000 | 4006 | 9999) {
                assert_eq!(message, "OTHER");
            }
        }
    }

    fn tick(now: i64, since: i64, phase: &str, offline: bool) -> (i64, String, String) {
        let mut bytes = packet("NO_FRAME", offline, false);
        bytes.extend(now.to_be_bytes());
        bytes.extend(since.to_be_bytes());
        put_text(&mut bytes, phase);
        bytes.extend(3500_i64.to_be_bytes());
        let result = crate::media::run(728, &bytes).unwrap();
        let mut r = Reader(&result);
        let state = (
            r.long().unwrap(),
            r.text().unwrap().to_owned(),
            r.text().unwrap().to_owned(),
        );
        r.finish().unwrap();
        state
    }

    #[test]
    fn only_one_rebind_then_one_suggestion_even_after_clock_reset() {
        assert_eq!(tick(10, -1, "INITIAL", false).0, 10);
        assert_eq!(tick(3509, 10, "INITIAL", false).2, "WAIT");
        assert_eq!(
            tick(3510, 10, "INITIAL", false),
            (3510, "REBOUND".into(), "REBIND".into())
        );
        assert_eq!(
            tick(0, 3510, "REBOUND", false),
            (0, "REBOUND".into(), "WAIT".into())
        );
        assert_eq!(
            tick(3500, 0, "REBOUND", false),
            (3500, "SPENT".into(), "TRY_SAME_THEN_SUGGEST".into())
        );
        assert_eq!(tick(3500, 0, "REBOUND", true).2, "WAIT");
        assert_eq!(tick(i64::MAX, 3500, "SPENT", false).2, "WAIT");
    }

    #[test]
    fn rejects_partial_unknown_and_trailing_fields() {
        let mut bytes = packet("ERROR", false, false);
        for n in [4001, 1, 429, 0] {
            put_int(&mut bytes, n);
        }
        for end in 0..bytes.len() {
            assert!(crate::media::run(728, &bytes[..end]).is_none());
        }
        *bytes.last_mut().unwrap() = 2;
        assert!(crate::media::run(728, &bytes).is_none());
        *bytes.last_mut().unwrap() = 0;
        bytes.push(0);
        assert!(crate::media::run(728, &bytes).is_none());
        assert!(crate::media::run(728, &packet("PLAY", false, false)).is_none());
    }
}
