//! Recovery policy over request capabilities, never session/credential values.
//! Android retains origin checks, compare-and-clear and cancellation.
use super::flag;
use crate::{put_int, put_text, wire::Reader};

pub(super) fn browser_plan(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let kind = r.text()?;
    let method = r.text()?;
    let permitted = flag(&mut r)?;
    let retry = flag(&mut r)?;
    let redirects = flag(&mut r)?;
    let html = flag(&mut r)?;
    let api = flag(&mut r)?;
    let preferred = flag(&mut r)?;
    r.finish()?;
    let body = matches!(kind, "PAGE" | "API");
    let eligible = permitted
        && retry
        && redirects
        && match (kind, method) {
            ("PAGE", "GET") => html,
            ("API", "GET" | "POST") => api,
            _ => false,
        };
    let mut out = Vec::new();
    put_int(&mut out, body.into());
    put_int(&mut out, (eligible && preferred).into());
    put_int(&mut out, eligible.into());
    put_int(&mut out, (eligible && kind == "PAGE" && !api).into());
    Some(out)
}

// Browser rejection and unavailable transport are distinct. Only an actual
// challenge invalidates a session; a missing preferred transport falls back
// to native without sending the same browser request twice.
pub(super) fn recovery(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let source = r.text()?;
    let received = flag(&mut r)?;
    let rejected = flag(&mut r)?;
    let retry = flag(&mut r)?;
    let current = flag(&mut r)?;
    r.finish()?;
    let action = match (source, received, rejected) {
        (_, false, true) | ("NATIVE", false, _) => return None,
        ("PREFERRED", false, false) => "NATIVE",
        ("FALLBACK", false, false) if current => "CLEAR",
        ("FALLBACK", true, false) if current => "PIN",
        ("NATIVE", true, true) if retry && current => "BROWSER",
        ("NATIVE" | "PREFERRED" | "FALLBACK", true, true) if current => "CLEAR",
        ("NATIVE" | "PREFERRED" | "FALLBACK", _, _) => "KEEP",
        _ => return None,
    };
    let mut out = Vec::new();
    put_text(&mut out, action);
    Some(out)
}

pub(super) fn redirect(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let code = r.int()?;
    let retry = flag(&mut r)?;
    let current = flag(&mut r)?;
    let cancelled = flag(&mut r)?;
    r.finish()?;
    let rejected = matches!(code, 403 | 404 | 410);
    let mut out = Vec::new();
    put_int(&mut out, rejected.into());
    put_int(
        &mut out,
        (rejected && retry && current && !cancelled).into(),
    );
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    fn browser(kind: &str, method: &str, flags: [i32; 6]) -> Vec<i32> {
        let mut packet = Vec::new();
        put_text(&mut packet, kind);
        put_text(&mut packet, method);
        for v in flags {
            put_int(&mut packet, v);
        }
        let bytes = browser_plan(Reader(&packet)).unwrap();
        let mut r = Reader(&bytes);
        (0..4).map(|_| r.int().unwrap()).collect()
    }
    #[test]
    fn browser_eligibility_depends_on_method_profile_and_retry_permission() {
        assert_eq!(browser("PAGE", "GET", [1, 1, 1, 1, 0, 1]), [1, 1, 1, 1]);
        assert_eq!(browser("PAGE", "POST", [1; 6]), [1, 0, 0, 0]);
        assert_eq!(browser("API", "POST", [1; 6]), [1, 1, 1, 0]);
        for idx in [0, 1, 2, 4] {
            let mut bits = [1; 6];
            bits[idx] = 0;
            assert_eq!(browser("API", "POST", bits), [1, 0, 0, 0]);
        }
        assert_eq!(browser("MEDIA", "GET", [1; 6]), [0, 0, 0, 0]);
    }

    #[test]
    fn challenge_recovery_cannot_mutate_replaced_sessions() {
        for (source, bits, expected) in [
            ("PREFERRED", [0, 0, 1, 1], "NATIVE"),
            ("PREFERRED", [1, 1, 1, 1], "CLEAR"),
            ("NATIVE", [1, 1, 1, 1], "BROWSER"),
            ("NATIVE", [1, 1, 1, 0], "KEEP"),
            ("FALLBACK", [1, 0, 1, 1], "PIN"),
            ("FALLBACK", [1, 0, 1, 0], "KEEP"),
            ("FALLBACK", [0, 0, 1, 1], "CLEAR"),
        ] {
            let mut req = Vec::new();
            put_text(&mut req, source);
            for v in bits {
                put_int(&mut req, v);
            }
            let out = recovery(Reader(&req)).unwrap();
            assert_eq!(Reader(&out).text(), Some(expected));
        }
    }

    #[test]
    fn stale_redirect_is_evicted_even_if_retry_is_forbidden() {
        for code in [200, 403, 404, 410, 429, 500] {
            for mask in 0..8 {
                let mut req = Vec::new();
                for v in [code, mask & 1, (mask >> 1) & 1, (mask >> 2) & 1] {
                    put_int(&mut req, v);
                }
                let out = redirect(Reader(&req)).unwrap();
                let mut r = Reader(&out);
                let reject = matches!(code, 403 | 404 | 410);
                assert_eq!(r.int(), Some(reject.into()));
                assert_eq!(r.int(), Some((reject && mask == 3).into()));
            }
        }
    }
}
