//! Lease transitions use candidate indices. The optional 635 batch accepts only
//! independently approved public transport packets and never rewrites a URL.
use super::flag;
use crate::{put_int, wire::Reader};
use std::{collections::BTreeSet, sync::Mutex};

// Only cancelled calls occupy a slot. Cancellation can arrive before the IO
// thread enters JNI. The host removes its token when that call has returned.
static CANCELLED: Mutex<BTreeSet<i64>> = Mutex::new(BTreeSet::new());

pub(super) struct Probe {
    id: i64,
    generation: u64,
    pub(super) interrupted_body: bool,
}

impl Probe {
    pub(super) fn cancelled(&self) -> bool {
        self.generation != super::transport_v2::current_generation_v2()
            || CANCELLED.lock().map_or(true, |ids| ids.contains(&self.id))
    }
}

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

/// The -1 discriminator cannot be a V1 packet length. The whole list is validated
/// before opening a stream. Never synthesize a mirror by copying origin headers.
pub(super) fn fetch(mut input: Reader<'_>) -> Option<Vec<u8>> {
    // Negative lengths distinguish cancellation and cancellable probes from
    // the original selection packet without changing its on-wire format.
    if input.0.starts_with(&(-1_i32).to_be_bytes()) {
        input.int()?;
        let id = input.long()?;
        let cancel = flag(&mut input)?;
        input.finish()?;
        if id <= 0 {
            return None;
        }
        let mut ids = CANCELLED.lock().ok()?;
        if cancel {
            ids.insert(id);
        } else {
            ids.remove(&id);
        }
        return Some(1_i32.to_be_bytes().to_vec());
    }
    let mut probe = if input.0.starts_with(&(-2_i32).to_be_bytes()) {
        input.int()?;
        let id = input.long()?;
        if id <= 0 {
            return None;
        }
        Some(Probe {
            id,
            generation: super::transport_v2::current_generation_v2(),
            interrupted_body: false,
        })
    } else {
        None
    };
    let selection = select(Reader(input.bytes()?))?;
    let mut plan = Reader(&selection);
    let active = plan.int()?;
    let count = plan.count()?;
    if count > 8 {
        return None;
    }
    let mut order = (0..count).map(|_| plan.int()).collect::<Option<Vec<_>>>()?;
    if let Some(index) = order.iter().position(|i| *i == active) {
        order[..=index].rotate_right(1);
    }
    let mut candidates = Vec::with_capacity(count);
    let mut origins = std::collections::HashSet::new();
    let mut identity = None;
    for _ in 0..count {
        let request = input.bytes()?;
        let url = super::transport_v2::mirror_request(request)?;
        let key = (
            url.scheme().to_owned(),
            url.path().to_owned(),
            url.query().map(str::to_owned),
        );
        if identity.as_ref().is_some_and(|prior| prior != &key) || !origins.insert(url.origin()) {
            return None;
        }
        identity = Some(key);
        candidates.push(request);
    }
    let roots = input.bytes()?;
    let mut attempts = vec![0; 4];
    for (i, index) in order.into_iter().enumerate() {
        let frame = super::pipeline::execute(
            candidates[index as usize],
            roots,
            &[],
            Reader(input.0),
            probe.as_mut(),
        )?;
        put_int(&mut attempts, index);
        if i + 1 == count
            || probe.as_ref().is_some_and(|p| p.interrupted_body)
            || !retryable(Reader(&frame))?
        {
            attempts[..4].copy_from_slice(&((i + 1) as i32).to_be_bytes());
            attempts.extend(frame);
            return Some(attempts);
        }
    }
    None
}

fn retryable(mut reply: Reader<'_>) -> Option<bool> {
    use super::stream_file::{FAILURE_TIMEOUT, FAILURE_TRANSPORT};
    if !flag(&mut reply)? {
        return Some(matches!(reply.int()?, FAILURE_TIMEOUT | FAILURE_TRANSPORT));
    }
    // Preserve 429, challenge, authentication, cookie and server backoff responses.
    if !matches!(reply.int()?, 502 | 504) {
        return Some(false);
    }
    flag(&mut reply)?;
    reply.text()?;
    let mut headers = Reader(reply.bytes()?);
    while !headers.0.is_empty() {
        let key = headers.text()?;
        headers.bytes()?;
        if [
            "retry-after",
            "set-cookie",
            "cf-mitigated",
            "x-gatekeeper-challenge",
        ]
        .iter()
        .any(|name| key.eq_ignore_ascii_case(name))
        {
            return Some(false);
        }
    }
    if !flag(&mut reply)? && reply.bytes()?.is_empty() && !reply.0.is_empty() {
        // An upstream gateway can return an interstitial instead of a plain
        // 502/504. Invalid text is not evidence that a retry is safe.
        return Some(
            reply
                .text()
                .is_some_and(|body| !super::response::blocked(body)),
        );
    }
    Some(true)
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

#[test]
fn only_failure_on_matching_route_revokes_lease() {
    for (success, matches, until, invalidate) in [(0, 0, 15, 0), (0, 1, 15, 1), (1, 1, 110, 0)] {
        let mut packet = 10_i64.to_be_bytes().to_vec();
        packet.extend(100_i64.to_be_bytes());
        packet.extend(5_i64.to_be_bytes());
        put_int(&mut packet, success);
        put_int(&mut packet, matches);
        let result = transition(Reader(&packet)).unwrap();
        let mut r = Reader(&result);
        assert_eq!(r.long(), Some(until));
        assert_eq!(r.int(), Some(invalidate));
        r.finish().unwrap();
    }
}
