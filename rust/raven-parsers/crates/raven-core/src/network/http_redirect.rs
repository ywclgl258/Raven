//! HTTP follow-up decisions. The host resolves Location and retains all header values.
use super::{flag, response::is_redirect};
use crate::{put_text, wire::Reader};

const MAX_HOPS: i32 = 20;

pub(super) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    match r.text()? {
        "MEDIA" => {
            let method = r.text()?;
            let follow = flag(&mut r)?;
            let isolated = flag(&mut r)?;
            r.finish()?;
            let lookup = matches!(method, "GET" | "HEAD") && follow && !isolated;
            Some(i32::from(lookup).to_be_bytes().to_vec())
        }
        "HOP" => {
            let code = r.int()?;
            let method = r.text()?;
            let hops = r.int()?;
            let target = r.text()?;
            if !(300..400).contains(&code)
                || !(0..=MAX_HOPS).contains(&hops)
                || !matches!(target, "ABSENT" | "INVALID" | "HTTP" | "HTTPS")
            {
                return None;
            }
            let secure = flag(&mut r)?;
            let cached = flag(&mut r)?;
            let follow = flag(&mut r)?;
            let change_scheme = flag(&mut r)?;
            let image_guard = flag(&mut r)?;
            let no_image_redirects = flag(&mut r)?;
            let single_exchange = flag(&mut r)?;
            let outside_direct_route = flag(&mut r)?;
            r.finish()?;
            let downgrade = secure && target == "HTTP";
            let action = match code {
                304 if cached => "REVALIDATE",
                _ if !is_redirect(code) => "CHECK_CACHE",
                _ if image_guard && no_image_redirects => "REJECT_IMAGE",
                _ if image_guard && downgrade => "REJECT_IMAGE_DOWNGRADE",
                _ if single_exchange => "RETURN",
                _ if outside_direct_route => "REJECT_DIRECT",
                _ if target == "ABSENT" || !follow => "CHECK_CACHE",
                _ if target == "INVALID" => "RETURN",
                _ if !change_scheme && secure != (target == "HTTPS") => "RETURN",
                _ if downgrade => "REJECT_DOWNGRADE",
                _ if hops == MAX_HOPS => "LIMIT",
                307 | 308 => "FOLLOW",
                _ if matches!(method, "GET" | "HEAD") => "FOLLOW",
                _ => "FOLLOW_GET",
            };
            let mut out = Vec::new();
            put_text(&mut out, action);
            Some(out)
        }
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_int;

    fn hop(code: i32, method: &str, hops: i32, target: &str, flags: [i32; 8]) -> Vec<u8> {
        let mut data = Vec::new();
        put_text(&mut data, "HOP");
        put_int(&mut data, code);
        put_text(&mut data, method);
        put_int(&mut data, hops);
        put_text(&mut data, target);
        data.extend(flags.into_iter().flat_map(i32::to_be_bytes));
        data
    }

    const DEFAULT: [i32; 8] = [1, 0, 1, 1, 0, 0, 0, 0];

    fn check(data: Vec<u8>, expected: &str) {
        let mut out = Vec::new();
        put_text(&mut out, expected);
        assert_eq!(crate::network::run(656, &data), Some(out));
    }

    #[test]
    fn redirects_keep_head_and_only_replay_writes_for_307_and_308() {
        for code in [300, 301, 302, 303, 307, 308] {
            for method in ["GET", "HEAD", "POST", "PUT", "DELETE"] {
                let action = if matches!(method, "GET" | "HEAD") || code >= 307 {
                    "FOLLOW"
                } else {
                    "FOLLOW_GET"
                };
                check(hop(code, method, 19, "HTTPS", DEFAULT), action);
                check(hop(code, method, 20, "HTTPS", DEFAULT), "LIMIT");
            }
        }
    }

    #[test]
    fn restrictions_apply_before_replay_and_cache_revalidation_is_separate() {
        for (code, target, flags, expected) in [
            (304, "ABSENT", [1, 1, 1, 1, 0, 0, 0, 0], "REVALIDATE"),
            (304, "ABSENT", DEFAULT, "CHECK_CACHE"),
            (305, "HTTPS", DEFAULT, "CHECK_CACHE"),
            (302, "ABSENT", DEFAULT, "CHECK_CACHE"),
            (302, "INVALID", DEFAULT, "RETURN"),
            (302, "HTTP", DEFAULT, "REJECT_DOWNGRADE"),
            (302, "HTTP", [1, 0, 1, 0, 0, 0, 0, 0], "RETURN"),
            (302, "HTTPS", [1, 0, 0, 1, 0, 0, 0, 0], "CHECK_CACHE"),
            (302, "HTTPS", [1, 0, 0, 1, 0, 0, 0, 1], "REJECT_DIRECT"),
            (307, "HTTPS", [1, 0, 1, 1, 0, 0, 1, 0], "RETURN"),
            (307, "ABSENT", [1, 0, 0, 1, 1, 1, 1, 0], "REJECT_IMAGE"),
            (
                307,
                "HTTP",
                [1, 0, 1, 1, 1, 0, 1, 0],
                "REJECT_IMAGE_DOWNGRADE",
            ),
        ] {
            check(hop(code, "POST", 0, target, flags), expected);
        }
    }

    #[test]
    fn media_cache_only_serves_redirectable_nonisolated_reads() {
        for method in ["GET", "HEAD", "POST", "PUT", "DELETE"] {
            for (follow, isolated) in [(0, 0), (1, 0), (0, 1), (1, 1)] {
                let mut data = Vec::new();
                put_text(&mut data, "MEDIA");
                put_text(&mut data, method);
                put_int(&mut data, follow);
                put_int(&mut data, isolated);
                let allowed = follow == 1 && isolated == 0 && matches!(method, "GET" | "HEAD");
                assert_eq!(
                    run(Reader(&data)).unwrap(),
                    i32::from(allowed).to_be_bytes()
                );
                data.push(0);
                assert_eq!(run(Reader(&data)), None);
            }
        }
    }

    #[test]
    fn malformed_frames_cannot_request_another_hop() {
        let mut data = hop(302, "POST", 0, "HTTPS", DEFAULT);
        for end in 0..data.len() {
            assert_eq!(run(Reader(&data[..end])), None);
        }
        data.push(0);
        assert_eq!(run(Reader(&data)), None);
        let mut invalid = DEFAULT;
        invalid[0] = 2;
        for data in [
            hop(302, "GET", 0, "HTTPS", invalid),
            hop(302, "GET", -1, "HTTP", DEFAULT),
            hop(302, "GET", 0, "UNKNOWN", DEFAULT),
        ] {
            assert_eq!(run(Reader(&data)), None);
        }
    }
}
