//! The host owns all credentials. Only facts about the current hop cross this boundary.
use super::flag;
use crate::{put_int, wire::Reader};

pub(super) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    match r.text()? {
        "SCOPE" => {
            let isolated = flag(&mut r)?;
            let cookies = flag(&mut r)?;
            let probe = flag(&mut r)?;
            let request_host = flag(&mut r)?;
            put_int(
                &mut out,
                (!isolated && cookies && !probe && request_host).into(),
            );
        }
        "DECORATE" => {
            let isolated = flag(&mut r)?;
            let tagged = flag(&mut r)?;
            let media_host = flag(&mut r)?;
            let request_host = flag(&mut r)?;
            let probe = flag(&mut r)?;
            let image = flag(&mut r)?;
            let auth_gate = flag(&mut r)?;
            let decorate = !isolated && (tagged || media_host);
            let credentials = decorate && tagged && request_host && !probe && (!image || auth_gate);
            put_int(&mut out, decorate.into());
            put_int(&mut out, credentials.into());
        }
        "HOP" => {
            let tagged = flag(&mut r)?;
            let origin = flag(&mut r)?;
            let source = flag(&mut r)?;
            let destination = flag(&mut r)?;
            let shared_account = flag(&mut r)?;
            let isolated = flag(&mut r)?;
            let current = flag(&mut r)?;
            let managed = flag(&mut r)?;
            let probe = flag(&mut r)?;
            let media_host = flag(&mut r)?;
            let https = flag(&mut r)?;
            // An isolated login may carry its own candidate cookie. It never borrows a session.
            let allow = if tagged {
                source && (destination || shared_account) && (isolated || current)
            } else {
                origin
            };
            let clean = tagged && managed && !isolated;
            let lookup = clean && current && origin && !probe && media_host && https;
            put_int(&mut out, allow.into());
            put_int(&mut out, clean.into());
            put_int(&mut out, lookup.into());
        }
        _ => return None,
    }
    r.finish()?;
    Some(out)
}

#[cfg(test)]
mod tests {
    use crate::{put_int, put_text};

    fn plan(event: &str, flags: &[i32]) -> Option<Vec<i32>> {
        let mut input = Vec::new();
        put_text(&mut input, event);
        for &v in flags {
            put_int(&mut input, v);
        }
        let out = crate::network::run(657, &input)?;
        Some(
            out.as_chunks::<4>()
                .0
                .iter()
                .map(|&b| i32::from_be_bytes(b))
                .collect(),
        )
    }

    #[test]
    fn scope_and_decoration_keep_candidate_and_probe_requests_out_of_the_vault() {
        for mask in 0..16 {
            let bits: Vec<_> = (0..4).map(|i| (mask >> i) & 1).collect();
            assert_eq!(plan("SCOPE", &bits), Some(vec![(mask == 10).into()]));
        }
        for mask in 0..128 {
            let bits: Vec<_> = (0..7).map(|i| (mask >> i) & 1).collect();
            let [isolated, tagged, media, registered, probe, image, gate] = bits[..] else {
                unreachable!()
            };
            let decorate = isolated == 0 && tagged + media > 0;
            let allow =
                isolated == 0 && tagged == 1 && registered == 1 && probe == 0 && image <= gate;
            assert_eq!(
                plan("DECORATE", &bits),
                Some(vec![decorate.into(), allow.into()])
            );
        }
    }

    #[test]
    fn challenge_lookups_never_cross_account_origin_or_probe_boundaries() {
        let active = [1, 1, 1, 1, 0, 0, 1, 1, 0, 1, 1];
        assert_eq!(plan("HOP", &active), Some(vec![1, 1, 1]));
        for i in [0, 1, 5, 6, 7, 8, 9, 10] {
            let mut flags = active;
            flags[i] ^= 1;
            assert_eq!(plan("HOP", &flags).unwrap()[2], 0, "bit {i}");
        }
        assert_eq!(
            plan("HOP", &[1, 1, 1, 1, 0, 0, 0, 1, 0, 1, 1]),
            Some(vec![0, 1, 0])
        );
        assert_eq!(
            plan("HOP", &[1, 1, 1, 1, 0, 1, 0, 1, 0, 1, 1]),
            Some(vec![1, 0, 0])
        );
    }

    #[test]
    fn allow_only_the_same_untagged_origin_or_registered_account_destinations() {
        for (tagged, origin, src, dest, shared, allow) in [
            (0, 1, 0, 0, 0, 1),
            (0, 0, 0, 0, 0, 0),
            (1, 0, 1, 0, 1, 1),
            (1, 0, 1, 0, 0, 0),
            (1, 1, 0, 0, 0, 0),
            (1, 0, 0, 1, 0, 0),
            (1, 1, 1, 1, 0, 1),
        ] {
            let facts = [tagged, origin, src, dest, shared, 0, 1, 0, 0, 1, 1];
            assert_eq!(plan("HOP", &facts), Some(vec![allow, 0, 0]));
        }
        assert_eq!(plan("HOP", &[1; 10]), None);
        assert_eq!(plan("SCOPE", &[0, 1, 0, 1, 1]), None);
        assert_eq!(plan("DECORATE", &[2; 7]), None);
    }
}
