//! Public request metadata only. The host keeps actual header values, PSL
//! lookups, site authorization, session isolation and credential checks.
use super::flag;
use crate::{put_int, put_text, wire::Reader};

const DOCUMENT: &str =
    "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8";
const API: &str = "application/json, text/plain, */*";
const IMAGE: &str = "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8";

pub(super) fn run(kind: i32, data: &[u8]) -> Option<Vec<u8>> {
    match kind {
        610 => shape(Reader(data)),
        611 => image_slot(Reader(data)),
        _ => None,
    }
}

fn shape(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let kind = r.text()?;
    if !matches!(kind, "PAGE" | "API" | "IMAGE" | "MEDIA" | "PROBE") {
        return None;
    }
    let known = flag(&mut r)?;
    let api_host = flag(&mut r)?;
    let image_path = flag(&mut r)?;
    let origin = flag(&mut r)?;
    let related = flag(&mut r)?;
    let custom_agent = flag(&mut r)?;
    let page_ref = flag(&mut r)?;
    let media_ref = flag(&mut r)?;
    let base = flag(&mut r)?;
    let timeout = r.long()?;
    let current = r.int().filter(|&n| n >= 0)?;
    r.finish()?;

    let media_hook = known && matches!(kind, "IMAGE" | "MEDIA");
    // Return source selectors, never header values supplied by sites.
    let referer = if !known {
        0
    } else if media_hook && media_ref {
        3
    } else if page_ref {
        2
    } else {
        i32::from(base)
    };
    let read_timeout = if kind == "PAGE" && timeout > i64::from(current) {
        timeout.min(40_000) as i32
    } else {
        0
    };
    let site = if known && origin {
        "same-origin"
    } else if known && related {
        "same-site"
    } else {
        "cross-site"
    };
    let media = kind == "MEDIA";
    let (accept, dest, mode, relation) = if media {
        ("*/*", "video", "no-cors", site)
    } else if !known {
        ("", "", "", "")
    } else if kind == "API" || api_host {
        (API, "empty", "cors", site)
    } else if kind == "IMAGE" || image_path {
        (IMAGE, "image", "no-cors", site)
    } else {
        (DOCUMENT, "document", "navigate", "same-origin")
    };

    let mut out = Vec::with_capacity(160);
    for field in [
        i32::from(known && custom_agent),
        referer,
        i32::from(media_hook),
        read_timeout,
        i32::from(known),
        i32::from(media),
        i32::from(dest == "document"),
    ] {
        put_int(&mut out, field);
    }
    for value in [accept, dest, mode, relation] {
        put_text(&mut out, value);
    }
    Some(out)
}

// Combine image pacing policy and the existing reservation in one call. Randomness
// comes from the host once per request, including re-reservations after a penalty.
fn image_slot(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let now = r.long()?;
    let next = r.long()?;
    let cooldown = r.long()?;
    let request_host = flag(&mut r)?;
    let media_host = flag(&mut r)?;
    let pace_images = flag(&mut r)?;
    let interval = r.long()?;
    let sample = f64::from_bits(r.long()? as u64);
    r.finish()?;
    if !(0.0..1.0).contains(&sample) {
        return None;
    }
    let base = if request_host || (media_host && pace_images) {
        interval.max(60)
    } else {
        45
    };
    let gap = (base as f64 * (0.75 + sample * 0.5)).round() as i64;
    super::reserve_slot(now, next, cooldown, gap, 1)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn media_overrides_api_host_and_uses_public_referer_selector() {
        let mut bytes = Vec::new();
        put_text(&mut bytes, "MEDIA");
        for flag in [1, 1, 1, 0, 1, 1, 1, 1, 1] {
            put_int(&mut bytes, flag);
        }
        bytes.extend(45_000i64.to_be_bytes());
        put_int(&mut bytes, 10_000);
        let reply = run(610, &bytes).unwrap();
        let mut reader = Reader(&reply);
        for n in [1, 3, 1, 0, 1, 1, 0] {
            assert_eq!(reader.int(), Some(n));
        }
        for text in ["*/*", "video", "no-cors", "same-site"] {
            assert_eq!(reader.text(), Some(text));
        }
        assert!(reader.finish().is_some());
        assert!(run(610, &bytes[..bytes.len() - 1]).is_none());
        bytes.push(0);
        assert!(run(610, &bytes).is_none());
    }

    #[test]
    fn shared_site_intervals_have_a_floor_and_external_images_keep_their_own_cadence() {
        for (site, media, opt_in, gap, want) in [
            (1, 0, 0, 0i64, 60i64),
            (0, 1, 0, 150, 45),
            (0, 1, 1, 150, 150),
            (0, 0, 1, 150, 45),
        ] {
            let mut bytes = Vec::new();
            for n in [10i64, 100, 100] {
                bytes.extend(n.to_be_bytes());
            }
            for n in [site, media, opt_in] {
                put_int(&mut bytes, n);
            }
            bytes.extend(gap.to_be_bytes());
            bytes.extend(0.5f64.to_be_bytes());
            let reply = run(611, &bytes).unwrap();
            let mut reader = Reader(&reply);
            assert_eq!(reader.long(), Some(90));
            assert_eq!(reader.long(), Some(100 + want));
            assert!(reader.finish().is_some());
            let pos = bytes.len() - 8;
            bytes[pos..].copy_from_slice(&f64::NAN.to_be_bytes());
            assert!(run(611, &bytes).is_none());
        }
    }
}
