//! Request policy contains no URL, headers, payloads or credential material.
//! Android supplies route, trust and session facts. Public HTTPS uses a Rust socket pool.
use crate::{put_int, put_text, wire::Reader};
mod cookies;
mod dns;
pub mod exchange;
mod failure;
mod file_flow;
mod header_policy;
mod headers;
mod host_router;
mod http_cache;
pub mod https;
mod pipeline;
mod recovery;
mod redirect_cache;
mod response;
pub(crate) mod stream_file;
mod sync_policy;
pub mod transport_v2;
mod webdav;

pub fn flag(r: &mut Reader<'_>) -> Option<bool> {
    match r.int()? {
        0 => Some(false),
        1 => Some(true),
        _ => None,
    }
}

#[derive(Debug, PartialEq, Eq)]
pub struct Plan<'a> {
    pub method: &'a str,
    pub variant: String,
    pub single: bool,
    pub no_store: bool,
    pub has_body: bool,
    pub one_shot: bool,
    pub limit: i64,
    pub timeout: i64,
    pub public_read: bool,
    pub allow_range: bool,
}

pub fn policy(mut r: Reader<'_>) -> Option<Plan<'_>> {
    let kind = r.text()?;
    let method = r.text()?;
    let site = flag(&mut r)?;
    let allow_cookies = flag(&mut r)?;
    let follow = flag(&mut r)?;
    let retry = flag(&mut r)?;
    let cache = flag(&mut r)?;
    let scoped = flag(&mut r)?;
    let active = flag(&mut r)?;
    let challenge = flag(&mut r)?;
    let requested = if flag(&mut r)? { Some(r.long()?) } else { None };
    let timeout = r.long()?.max(0);
    r.finish()?;

    let use_cookies = site && allow_cookies;
    let no_store = !cache || scoped || site && (challenge || allow_cookies && active);
    let has_body = match method {
        "GET" | "HEAD" => false,
        "POST" | "PUT" | "DELETE" => true,
        _ => return None,
    };
    let variant = match kind {
        "PROBE" if follow => "probeFollowRedirects".to_owned(),
        "PROBE" => "probe".to_owned(),
        "IMAGE" if follow && retry => "image".to_owned(),
        "IMAGE" if follow => "imageNoRetry".to_owned(),
        "IMAGE" => "imageNoRedirect".to_owned(),
        "PAGE" | "API" | "MEDIA" => {
            let cookies = if use_cookies { "" } else { "NoCookie" };
            let transport = if !follow {
                "NoRedirect"
            } else if !retry {
                "NoRetry"
            } else {
                ""
            };
            format!("{}{cookies}{transport}", kind.to_ascii_lowercase())
        }
        _ => return None,
    };
    let max = if matches!(kind, "IMAGE" | "MEDIA") {
        32 << 20
    } else {
        16 << 20
    };
    let limit = requested.map_or(max, |v| v.clamp(1, 32 << 20));
    Some(Plan {
        method,
        variant,
        single: kind == "API" && !follow && !retry,
        no_store,
        has_body,
        one_shot: has_body && !retry,
        limit,
        timeout,
        public_read: site
            && !scoped
            && !active
            && !challenge
            && !has_body
            && matches!(kind, "PAGE" | "API" | "PROBE" | "IMAGE" | "MEDIA"),
        allow_range: matches!(kind, "IMAGE" | "MEDIA"),
    })
}

fn plan(r: Reader<'_>) -> Option<Vec<u8>> {
    let p = policy(r)?;
    let mut out = Vec::new();
    put_text(&mut out, &p.variant);
    for bit in [p.no_store, p.single, p.has_body, p.one_shot] {
        put_int(&mut out, i32::from(bit));
    }
    out.extend(p.limit.to_be_bytes());
    out.extend(p.timeout.to_be_bytes());
    Some(out)
}

fn pacing(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let kind = r.text()?;
    let request_host = flag(&mut r)?;
    let media_host = flag(&mut r)?;
    let image = flag(&mut r)? || kind == "IMAGE";
    let pace_images = flag(&mut r)?;
    let pace_media = flag(&mut r)?;
    let can_burst = flag(&mut r)?;
    let page_gap = r.long()?;
    let image_gap = r.long()?;
    r.finish()?;
    let enabled = kind != "PROBE"
        && (request_host || image && pace_images && media_host)
        && (kind != "MEDIA" || pace_media);
    let gap = if !enabled {
        0
    } else if image && kind != "MEDIA" {
        image_gap
    } else {
        page_gap
    };
    let burst = if !can_burst || image || !matches!(kind, "PAGE" | "API") || gap >= 1000 {
        1
    } else if gap > 500 {
        2
    } else {
        3
    };
    let mut out = gap.max(0).to_be_bytes().to_vec();
    put_int(&mut out, burst);
    Some(out)
}

fn reserve(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let now = r.long()?;
    let next = r.long()?;
    let cooldown = r.long()?;
    let gap = r.long()?;
    let burst = r.int()?;
    r.finish()?;
    reserve_slot(now, next, cooldown, gap, burst)
}

fn reserve_slot(now: i64, next: i64, cooldown: i64, gap: i64, burst: i32) -> Option<Vec<u8>> {
    let burst = burst.max(1);
    if gap <= 0 {
        return None;
    }
    let allowance = if now < cooldown.saturating_add(60_000) {
        0
    } else {
        gap.saturating_mul(i64::from(burst - 1))
    };
    let start = next.max(now);
    let wait = start.saturating_sub(allowance).saturating_sub(now).max(0);
    let mut out = wait.to_be_bytes().to_vec();
    out.extend(start.saturating_add(gap).to_be_bytes());
    Some(out)
}

fn cooldown(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let default = r.long()?;
    let delay = if flag(&mut r)? {
        r.long()?.max(0).saturating_mul(1000)
    } else if default > 0 {
        default
    } else {
        5000
    };
    r.finish()?;
    Some(delay.min(900_000).to_be_bytes().to_vec())
}

pub fn run(kind: i32, data: &[u8]) -> Option<Vec<u8>> {
    match kind {
        40 => plan(Reader(data)),
        41 => pacing(Reader(data)),
        42 => reserve(Reader(data)),
        43 => cooldown(Reader(data)),
        600 => response::plan(Reader(data)),
        601 => failure::classify(Reader(data)),
        602 => recovery::browser_plan(Reader(data)),
        603 => recovery::recovery(Reader(data)),
        604 => recovery::redirect(Reader(data)),
        605 => response::challenge(Reader(data)),
        606 => cookies::reconcile(Reader(data)),
        607 => cookies::select(Reader(data)),
        608 => dns::order(Reader(data)),
        609 => dns::evict(Reader(data)),
        610..=611 => headers::run(kind, data),
        612 => response::should_read(Reader(data)),
        620..=623 => http_cache::run(kind, data),
        624..=628 => redirect_cache::run(kind, data),
        630 => stream_file::run(Reader(data)),
        631 => sync_policy::update(Reader(data)),
        632 => sync_policy::webdav_redirect(Reader(data)),
        635 if data.starts_with(&(-1_i32).to_be_bytes()) => host_router::fetch(Reader(&data[4..])),
        635 => pipeline::run(Reader(data)),
        636 => stream_file::decrypt(Reader(data)),
        637 => file_flow::configure(Reader(data)),
        638..=640 => webdav::run(kind, Reader(data)),
        642 => host_router::select(Reader(data)),
        643 => host_router::transition(Reader(data)),
        644..=645 => response::markers(kind, Reader(data)),
        650 | 653..=655 => crate::sites::catalog_sync::run(kind, Reader(data)),
        651 => sync_policy::channel_digest(data),
        652 => sync_policy::apk(Reader(data)),
        _ => None,
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn host_selection_expires_at_boundary_and_preserves_order() {
        let mut packet = 100i64.to_be_bytes().to_vec();
        put_int(&mut packet, 1);
        packet.extend(100i64.to_be_bytes());
        put_int(&mut packet, 4);
        for until in [101_i64, 0, 100, 140] {
            packet.extend(until.to_be_bytes());
        }
        let result = run(642, &packet).expect("selection");
        let mut r = Reader(&result);
        assert_eq!(r.int(), Some(-1));
        assert_eq!(r.int(), Some(4));
        for index in [1, 2, 0, 3] {
            assert_eq!(r.int(), Some(index));
        }
        r.finish().unwrap();
        packet[19] = 105;
        let result = run(642, &packet).unwrap();
        assert_eq!(Reader(&result).int(), Some(1));
        packet.pop();
        assert!(run(642, &packet).is_none());
    }

    #[test]
    fn response_markers_honor_extra_and_valid_content() {
        for (op, body, expected) in [
            (644, "DDoS-Guard", 1),
            (644, "DDoS-Guard valid", 0),
            (644, "Just a moment valid", 1),
            (644, "CUSTOM valid", 1),
            (645, "CUSTOM valid", 0),
            (645, "429 TOO MANY", 1),
            (645, "rate limit exceeded valid", 0),
        ] {
            let mut packet = vec![];
            put_text(&mut packet, body);
            put_int(&mut packet, 1);
            put_text(&mut packet, "custom");
            put_int(&mut packet, 1);
            put_text(&mut packet, "valid");
            assert_eq!(run(op, &packet), Some(i32::to_be_bytes(expected).to_vec()));
        }
    }

    #[test]
    fn every_isolated_route_uses_a_cookie_free_transport() {
        for kind in ["PAGE", "API", "IMAGE", "MEDIA", "PROBE"] {
            for mask in 0..8 {
                let mut packet = Vec::new();
                put_text(&mut packet, kind);
                put_text(&mut packet, "POST");
                for x in [0, mask & 1, (mask >> 1) & 1, (mask >> 2) & 1, 1, 1, 0, 0, 0] {
                    put_int(&mut packet, x);
                }
                packet.extend(0i64.to_be_bytes());
                let output = run(40, &packet).unwrap();
                let mut r = Reader(&output);
                let name = r.text().unwrap();
                assert!(matches!(kind, "IMAGE" | "PROBE") || name.contains("NoCookie"));
                assert_eq!(r.int(), Some(1));
                packet.push(0);
                assert!(run(40, &packet).is_none());
            }
        }
    }

    #[test]
    fn pending_reservation_respects_cooldown_and_saturates() {
        let mut input = Vec::new();
        for n in [20i64, 400, 400, 50] {
            input.extend(n.to_be_bytes());
        }
        put_int(&mut input, 3);
        let output = run(42, &input).unwrap();
        let mut r = Reader(&output);
        assert_eq!(r.long(), Some(380));
        assert_eq!(r.long(), Some(450));
        let mut input = 0i64.to_be_bytes().to_vec();
        put_int(&mut input, 1);
        input.extend(i64::MAX.to_be_bytes());
        assert_eq!(Reader(&run(43, &input).unwrap()).long(), Some(900_000));
    }
}
