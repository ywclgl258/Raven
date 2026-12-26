use super::flag;
use crate::{put_int, wire::Reader};

pub(super) fn select(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let now = r.long()?;
    let lease = r.int()?;
    let expires = r.long()?;
    let count = r.count()?;
    if count == 0 || count > 4096 || lease < -1 || lease >= count as i32 {
        return None;
    }
    let mut healthy = Vec::with_capacity(count);
    let mut cooling = Vec::new();
    let mut active = -1;
    for index in 0..count as i32 {
        if r.long()? > now {
            cooling.push(index);
        } else {
            if index == lease && expires > now {
                active = index;
            }
            healthy.push(index);
        }
    }
    r.finish()?;
    let mut out = Vec::with_capacity(8 + 4 * count);
    put_int(&mut out, active);
    put_int(&mut out, count as i32);
    for index in healthy.into_iter().chain(cooling) {
        put_int(&mut out, index);
    }
    Some(out)
}

pub(super) fn transition(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let now = r.long()?;
    let lease_ms = r.long()?;
    let cooldown_ms = r.long()?;
    let success = flag(&mut r)?;
    let matches_lease = flag(&mut r)?;
    r.finish()?;
    let duration = if success { lease_ms } else { cooldown_ms };
    let mut out = now.saturating_add(duration).to_be_bytes().to_vec();
    put_int(&mut out, i32::from(!success && matches_lease));
    Some(out)
}
