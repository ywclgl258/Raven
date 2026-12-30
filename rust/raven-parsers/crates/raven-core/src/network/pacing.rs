//! Updates to a host reservation. The caller serializes changes to the per-host slot.
use super::flag;
use crate::{put_int, wire::Reader};

pub(super) fn request(mut r: Reader<'_>, burst: Option<bool>) -> Option<Vec<u8>> {
    let kind = r.text()?;
    let request_host = flag(&mut r)?;
    let media_host = flag(&mut r)?;
    let image = flag(&mut r)? || kind == "IMAGE";
    let pace_images = flag(&mut r)?;
    let pace_media = flag(&mut r)?;
    let can_burst = match burst {
        Some(allowed) => allowed,
        None => flag(&mut r)?,
    };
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

pub(super) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let result = match r.text()? {
        "REQUEST" => {
            let method = r.text()?;
            let scoped = flag(&mut r)?;
            let credentials = flag(&mut r)?;
            let anonymous_read = matches!(method, "GET" | "HEAD") && !scoped && !credentials;
            return request(r, Some(anonymous_read));
        }
        "PENALTY" => {
            let now = r.long()?;
            let current = r.long()?;
            let delay = r.long()?.max(0);
            if delay == 0 {
                current
            } else {
                current.max(now.saturating_add(delay))
            }
        }
        "JITTER" => {
            let gap = r.long()?;
            let fraction = f64::from_bits(r.long()? as u64).clamp(0.0, 0.5);
            let sample = f64::from_bits(r.long()? as u64);
            if gap <= 0 || fraction.is_nan() || !(0.0..1.0).contains(&sample) {
                return None;
            }
            let factor = 1.0 - fraction + sample * (2.0 * fraction);
            ((gap as f64 * factor).round() as i64).max(1)
        }
        _ => return None,
    };
    r.finish()?;
    Some(result.to_be_bytes().to_vec())
}

#[cfg(test)]
mod tests {
    use crate::put_text;

    fn decide(event: &str, values: &[i64]) -> Option<i64> {
        let mut bytes = Vec::new();
        put_text(&mut bytes, event);
        for value in values {
            bytes.extend(value.to_be_bytes());
        }
        Some(i64::from_be_bytes(
            crate::network::run(658, &bytes)?.try_into().ok()?,
        ))
    }

    #[test]
    fn burst_is_limited_to_anonymous_page_and_api_reads() {
        use crate::put_int;
        for method in ["GET", "HEAD", "POST", "PUT", "DELETE"] {
            for kind in ["PAGE", "API", "IMAGE", "MEDIA", "PROBE"] {
                for account in 0..4 {
                    let mut data = Vec::new();
                    for word in ["REQUEST", method] {
                        put_text(&mut data, word);
                    }
                    put_int(&mut data, account & 1);
                    put_int(&mut data, account >> 1);
                    put_text(&mut data, kind);
                    for flag in [1, 0, 0, 1, 1] {
                        put_int(&mut data, flag);
                    }
                    data.extend(400_i64.to_be_bytes());
                    data.extend(150_i64.to_be_bytes());
                    let reply = crate::network::run(658, &data).unwrap();
                    let mut r = crate::wire::Reader(&reply);
                    let gap = match kind {
                        "PROBE" => 0,
                        "IMAGE" => 150,
                        _ => 400,
                    };
                    assert_eq!(r.long(), Some(gap));
                    let burst = account == 0
                        && matches!(kind, "PAGE" | "API")
                        && matches!(method, "GET" | "HEAD");
                    assert_eq!(r.int(), Some(if burst { 3 } else { 1 }));
                    assert!(r.finish().is_some());
                }
            }
        }
    }

    #[test]
    fn a_penalty_only_extends_the_current_window_and_cannot_overflow() {
        for (now, current, delay, end) in [
            (50, 100, 1, 100),
            (50, 100, 50, 100),
            (50, 100, 51, 101),
            (200, 100, 0, 100),
            (200, 100, -1, 100),
            (i64::MAX - 1, 0, 100, i64::MAX),
        ] {
            assert_eq!(decide("PENALTY", &[now, current, delay]), Some(end));
        }
        assert_eq!(decide("PENALTY", &[1, 2]), None);
        assert_eq!(decide("PENALTY", &[1, 2, 3, 4]), None);
    }

    #[test]
    fn bounded_jitter_uses_a_single_valid_sample() {
        let gap =
            |n, f: f64, s: f64| decide("JITTER", &[n, f.to_bits() as i64, s.to_bits() as i64]);
        assert_eq!(gap(400, 0.25, 0.0), Some(300));
        assert_eq!(gap(400, 0.25, 0.5), Some(400));
        assert_eq!(gap(400, 1.0, 0.75), Some(500));
        assert_eq!(gap(400, -1.0, 0.75), Some(400));
        assert_eq!(gap(1, 0.5, 0.0), Some(1));
        assert_eq!(gap(1, f64::NAN, 0.0), None);
        assert_eq!(gap(1, 0.5, 1.0), None);
    }
}
