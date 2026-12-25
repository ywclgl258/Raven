//! The platform resolver supplies addresses. Only family flags and timestamps cross JNI.
use super::flag;
use crate::wire::{indices, Reader};

pub(super) fn order(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut v4 = Vec::new();
    let mut other = Vec::new();
    for row in 0..r.count()? {
        if flag(&mut r)? {
            v4.push(row)
        } else {
            other.push(row)
        }
    }
    r.finish()?;
    Some(indices(v4.into_iter().chain(other)))
}

// Called on insertion into a full cache. Discard expired records first, then
// make room for the incoming entry even for a single-entry cache.
pub(super) fn evict(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let now = r.long()?;
    let ttl = r.long().filter(|v| *v > 0)?;
    let capacity = usize::try_from(r.int()?).ok().filter(|v| *v > 0)?;
    let mut expired = Vec::new();
    let mut live = Vec::new();
    for index in 0..r.count()? {
        let at = r.long()?;
        if now < at || now.saturating_sub(at) >= ttl {
            expired.push(index);
        } else {
            live.push((at, index));
        }
    }
    r.finish()?;
    if live.len() >= capacity {
        live.sort_unstable();
        let keep = capacity * 3 / 4;
        expired.extend(live.iter().take(live.len() - keep).map(|row| row.1));
    }
    Some(indices(expired))
}

#[cfg(test)]
mod tests {
    use super::*;
    fn removals(cap: i32, times: &[i64]) -> Option<Vec<u8>> {
        let mut packet = 100i64.to_be_bytes().to_vec();
        packet.extend(50i64.to_be_bytes());
        packet.extend(cap.to_be_bytes());
        packet.extend((times.len() as i32).to_be_bytes());
        packet.extend(times.iter().flat_map(|v| v.to_be_bytes()));
        evict(Reader(&packet))
    }
    #[test]
    fn stable_family_order_and_no_invalid_rows() {
        let bytes: Vec<_> = [5i32, 0, 1, 1, 0, 1]
            .into_iter()
            .flat_map(i32::to_be_bytes)
            .collect();
        assert_eq!(order(Reader(&bytes)), Some(indices([1, 2, 4, 0, 3])));
        assert!(order(Reader(&bytes[..23])).is_none());
    }
    #[test]
    fn bounded_across_expiry_and_clock_resets() {
        assert_eq!(removals(1, &[99]), Some(indices([0])));
        assert_eq!(removals(4, &[51, 50, 101, 99]), Some(indices([1, 2])));
        assert_eq!(removals(4, &[61, 51, 52, 99]), Some(indices([1])));
        assert_eq!(removals(1, &[i64::MIN]), Some(indices([0])));
        assert!(removals(0, &[99]).is_none());
    }
}
