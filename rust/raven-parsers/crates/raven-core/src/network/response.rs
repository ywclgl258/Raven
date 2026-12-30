//! Decide the fate of a response without transferring private response headers,
//! cookies, body text or account data. The host only inspects a body when asked.
use super::flag;
use crate::{put_int, put_text, wire::Reader};

#[derive(Debug, PartialEq, Eq)]
struct Decision {
    error: &'static str,
    inspect: bool,
    raise: bool,
    report: bool,
    penalize: bool,
}

fn decide(code: i32, checked: bool, inspect_success: bool, reporter: bool) -> Decision {
    let should_map = checked || (code >= 400 && reporter);
    let success = (200..=299).contains(&code);
    let error = if !should_map || success {
        "OK"
    } else {
        match code {
            401 => "AUTH",
            403 => "FORBIDDEN",
            404 => "MISSING",
            429 => "RATE_LIMIT",
            509 => "QUOTA",
            _ => "NETWORK",
        }
    };
    let inspect = should_map && (matches!(code, 403 | 503) || (success && inspect_success));
    let possible_error = error != "OK" || inspect;
    Decision {
        error,
        inspect,
        raise: possible_error && checked,
        report: possible_error && reporter,
        penalize: code == 429,
    }
}

pub(super) fn plan(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let code = r.int()?;
    let checked = flag(&mut r)?;
    let inspect = flag(&mut r)?;
    let reporter = flag(&mut r)?;
    r.finish()?;
    if !checked && inspect {
        return None;
    }
    let action = decide(code, checked, inspect, reporter);
    let mut out = Vec::with_capacity(32);
    put_text(&mut out, action.error);
    for v in [action.inspect, action.raise, action.report, action.penalize] {
        put_int(&mut out, v.into());
    }
    Some(out)
}

pub(super) fn is_redirect(code: i32) -> bool {
    matches!(code, 300..=303 | 307 | 308)
}

// A non-following range probe needs bytes of the target representation only.
// A redirect's HTML is unrelated to that byte range, even when it has a length.
pub(super) fn should_read(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let code = r.int()?;
    let head = flag(&mut r)?;
    let media = flag(&mut r)?;
    let ranged = flag(&mut r)?;
    let follow = flag(&mut r)?;
    r.finish()?;
    let redirect = is_redirect(code);
    let skip = head
        || matches!(code, 100..=199 | 204 | 205 | 304)
        || (media && ranged && !follow && redirect);
    Some(i32::from(!skip).to_be_bytes().to_vec())
}

// Only observations are projected. No cookies, header values or raw HTML
// (which could contain login forms or credentials) enter this policy.
pub(super) fn challenge(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let success = flag(&mut r)?;
    let declared_html = flag(&mut r)?;
    let looks_html = flag(&mut r)?;
    let json = flag(&mut r)?;
    let title = flag(&mut r)?;
    let widget = flag(&mut r)?;
    let provider = flag(&mut r)?;
    let blocked = flag(&mut r)?;
    let content = flag(&mut r)?;
    r.finish()?;
    let eligible = !success || (!json && (declared_html || looks_html));
    let detected = eligible && !content && (title || widget || (provider && blocked));
    Some(i32::from(detected).to_be_bytes().to_vec())
}

use regex::Regex;
use std::sync::LazyLock;

static STRICT: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new("(?i)cf-challenge|just a moment|checking your browser|cf-mitigated").unwrap()
});
static PASSIVE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new("(?i)ddos-guard|challenge-platform|cf-chl").unwrap());
static RATE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(concat!(
        "(?i)error 1015|too many requests|429 too many|rate[ -]limit exceeded|rate limited|",
        "request limit exceeded|too many connections|temporarily blocked|ip has been temporarily|",
        "access temporarily restricted|please slow down"
    ))
    .unwrap()
});

pub(super) fn blocked(body: &str) -> bool {
    STRICT.is_match(body) || PASSIVE.is_match(body) || RATE.is_match(body)
}

// Extra markers are literal site-specific phrases, never regexes.
pub(super) fn markers(kind: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    let body = r.text()?;
    let extra = r.strings()?;
    let valid = r.strings()?;
    r.finish()?;
    let lower = std::cell::OnceCell::new();
    let any = |markers: &[&str]| {
        markers.iter().any(|m| {
            lower
                .get_or_init(|| body.to_lowercase())
                .contains(&m.to_lowercase())
        })
    };
    let matched = !body.trim().is_empty()
        && if kind == 644 {
            STRICT.is_match(body) || any(&extra) || (PASSIVE.is_match(body) && !any(&valid))
        } else {
            (RATE.is_match(body) || any(&extra)) && !any(&valid)
        };
    Some(i32::from(matched).to_be_bytes().to_vec())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn range_probe_drops_only_redirect_documents() {
        for code in [200, 204, 206, 301, 302, 303, 304, 307, 308, 403, 416] {
            for mask in 0..16 {
                let packet: Vec<_> = [
                    code,
                    mask & 1,
                    (mask >> 1) & 1,
                    (mask >> 2) & 1,
                    (mask >> 3) & 1,
                ]
                .into_iter()
                .flat_map(i32::to_be_bytes)
                .collect();
                let expected = mask & 1 == 0
                    && !matches!(code, 204 | 304)
                    && !(mask == 6 && (300..400).contains(&code));
                assert_eq!(
                    should_read(Reader(&packet)),
                    Some(i32::from(expected).to_be_bytes().to_vec())
                );
            }
        }
    }

    #[test]
    fn content_and_json_take_priority_over_passive_browser_scripts() {
        for (bits, expected) in [
            ([1, 1, 0, 0, 1, 0, 0, 0, 0], true),
            ([1, 0, 1, 0, 0, 1, 0, 0, 1], false),
            ([1, 1, 1, 1, 1, 1, 1, 1, 0], false),
            ([1, 0, 0, 0, 0, 1, 0, 0, 0], false),
            ([0, 0, 0, 0, 0, 0, 1, 0, 0], false),
            ([0, 0, 0, 0, 0, 0, 1, 1, 0], true),
        ] {
            let mut packet = Vec::new();
            for bit in bits {
                put_int(&mut packet, bit);
            }
            assert_eq!(
                challenge(Reader(&packet)),
                Some(i32::from(expected).to_be_bytes().to_vec())
            );
        }
    }

    #[test]
    fn unchecked_responses_still_back_off_and_may_notify_the_reporter() {
        let rate = decide(429, false, false, false);
        assert_eq!(rate.error, "OK");
        assert!(rate.penalize);
        assert!(!rate.raise && !rate.report);
        let reported = decide(429, false, false, true);
        assert_eq!(reported.error, "RATE_LIMIT");
        assert!(reported.report && reported.penalize && !reported.raise);
        assert_eq!(decide(302, false, false, true).error, "OK");
        assert_eq!(decide(302, true, false, true).error, "NETWORK");
    }

    #[test]
    fn opt_in_content_inspection_is_limited_to_expected_statuses() {
        for code in [200, 204, 299] {
            let checked = decide(code, true, true, true);
            assert!(checked.inspect && checked.report && checked.raise);
            assert_eq!(checked.error, "OK");
            assert!(!decide(code, true, false, false).inspect);
        }
        for code in [403, 503] {
            assert!(decide(code, false, false, true).inspect);
            assert!(decide(code, true, false, false).inspect);
            assert!(!decide(code, false, false, false).inspect);
        }
        for code in [300, 401, 404, 429, 500, 509] {
            assert!(!decide(code, true, true, true).inspect);
        }
    }
}
