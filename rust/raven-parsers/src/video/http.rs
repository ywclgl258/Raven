//! Site-level GET planning. Only status metadata and approved mirror names enter
//! these frames. The host checks account scope before this layer and owns all I/O.
use super::{indices, HashSet, Reader};
// Called only on 429. The second failure must preserve the original status and
// Retry-After metadata. A configured fallback delay is already in milliseconds.
pub(super) fn response(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let attempt = r.int().filter(|v| matches!(v, 1 | 2))?;
    let after = r.long().filter(|v| *v >= -1)?;
    let backoff = r.long()?;
    r.finish()?;
    let delay = match (attempt, after) {
        (2, _) => -1,
        (_, -1) => backoff.max(0),
        _ => after.min(120) * 1000,
    };
    Some(delay.to_be_bytes().to_vec())
}

pub(super) fn origins(mut r: Reader<'_>) -> Option<Vec<u8>> {
    // Slot zero is the leased origin. It need not appear in the candidate list.
    let hosts = r.strings()?;
    r.finish()?;
    let mut seen = HashSet::new();
    Some(indices(hosts.iter().enumerate().filter_map(
        |(i, &host)| (!host.trim().is_empty() && seen.insert(host)).then_some(i),
    )))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{put_int, put_text};

    #[test]
    fn preserves_lease_order_without_inventing_hosts() {
        let mut frame = Vec::new();
        put_int(&mut frame, 6);
        for host in ["b", "a", "", "b", "c", "a"] {
            put_text(&mut frame, host);
        }
        assert_eq!(origins(Reader(&frame)), Some(indices([0, 1, 4])));
        frame.push(0);
        assert!(origins(Reader(&frame)).is_none());
    }

    #[test]
    fn retry_once_preserves_final_status_and_caps_server_wait() {
        let run = |attempt, after: i64, backoff: i64| {
            let mut frame = Vec::new();
            put_int(&mut frame, attempt);
            frame.extend(after.to_be_bytes());
            frame.extend(backoff.to_be_bytes());
            let out = response(Reader(&frame))?;
            Reader(&out).long()
        };
        assert_eq!(run(1, i64::MAX, 0), Some(120_000));
        assert_eq!(run(1, 0, 700), Some(0));
        assert_eq!(run(1, -1, 700), Some(700));
        assert_eq!(run(1, -1, -700), Some(0));
        assert_eq!(run(2, 10, 100), Some(-1));
        assert!(run(3, 1, 0).is_none());
        assert!(run(1, -2, 0).is_none());
    }
}
