//! The Tokio file pumps share the platform's metered downlink estimate. A
//! missing estimate or unmetered connection disables pacing. Interactive
//! reads, playback and parsing do not consume this budget.
use super::https::{self, Event, Failure, Stream};
use crate::wire::Reader;
use std::{
    sync::{Arc, LazyLock, Mutex},
    time::{Duration, Instant},
};
use tokio::sync::mpsc;

static BUDGET: LazyLock<Mutex<Budget>> = LazyLock::new(Default::default);
const BURST: u64 = 64 * 1024;
const SLICE: Duration = Duration::from_millis(100);

#[derive(Default)]
struct Budget {
    bytes_per_second: u64,
    next: Option<Instant>,
    epoch: u64,
}

impl Budget {
    fn configure(&mut self, kbps: u32) {
        let rate = u64::from(kbps) * 125;
        if self.bytes_per_second != rate {
            self.epoch = self.epoch.wrapping_add(1);
            self.bytes_per_second = rate;
            self.next = None;
        }
    }

    // Reserve a small quantum of time in FIFO order across all active drains.
    // Cancellation leaves at most one quantum of unused credit.
    fn reserve(&mut self, now: Instant, remaining: usize) -> Option<(usize, Instant, u64)> {
        let rate = self.bytes_per_second;
        if rate == 0 {
            return None;
        }
        let amount = remaining.min((rate / 10).clamp(1, BURST) as usize);
        let charge = Duration::from_nanos((amount as u64 * 1_000_000_000).div_ceil(rate));
        let burst = Duration::from_nanos((BURST * 1_000_000_000 / rate).min(100_000_000));
        let start = self
            .next
            .unwrap_or(now)
            .max(now.checked_sub(burst).unwrap_or(now));
        let end = start + charge;
        self.next = Some(end);
        Some((amount, end, self.epoch))
    }
}

pub(super) fn configure(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let kbps = u32::try_from(r.int()?).ok()?;
    r.finish()?;
    BUDGET.lock().ok()?.configure(kbps);
    Some(1_i32.to_be_bytes().to_vec())
}

/// Exclusive consumer of an already authorized response. The stream stays in
/// the cancellation registry until the pump exits, including during rate waits.
pub(super) struct Pump {
    id: u64,
    stream: Arc<Stream>,
    receiver: mpsc::Receiver<Event>,
}

impl Pump {
    pub(super) fn take(id: u64) -> Option<Self> {
        let stream = https::streams().lock().ok()?.get(&id)?.clone();
        let receiver = stream.events.lock().ok()?.take()?;
        Some(Self {
            id,
            stream,
            receiver,
        })
    }

    fn active(&self) -> bool {
        https::streams()
            .lock()
            .is_ok_and(|streams| streams.contains_key(&self.id))
    }

    async fn pace(&self, mut remaining: usize) -> bool {
        while remaining > 0 {
            let slot = BUDGET
                .lock()
                .ok()
                .and_then(|mut b| b.reserve(Instant::now(), remaining));
            let Some((amount, deadline, epoch)) = slot else {
                break;
            };
            while let Some(wait) = deadline.checked_duration_since(Instant::now()) {
                tokio::time::sleep(wait.min(SLICE)).await;
                if !self.active() {
                    return false;
                }
                if BUDGET.lock().is_ok_and(|b| b.epoch != epoch) {
                    break;
                }
            }
            remaining -= amount;
        }
        self.active()
    }

    pub(super) async fn next(&mut self, wait_ms: u64, offline: bool) -> Event {
        let event = https::receive(&self.stream, &mut self.receiver, wait_ms).await;
        let valid = match &event {
            Event::Chunk(bytes) if offline => self.pace(bytes.len()).await,
            _ => self.active(),
        };
        if valid {
            event
        } else {
            Event::Failed(Failure::Cancelled)
        }
    }
}

impl Drop for Pump {
    fn drop(&mut self) {
        https::close_stream(self.id);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn shared_metered_rate_is_bounded_and_route_changes_drop_debt() {
        let now = Instant::now();
        let mut budget = Budget::default();
        assert!(budget.reserve(now, 1234).is_none());
        budget.configure(800);
        let (n, first, epoch) = budget.reserve(now, 65536).unwrap();
        assert_eq!((n, first), (10_000, now + SLICE));
        budget.configure(800);
        let (_, second, other) = budget.reserve(now, 5000).unwrap();
        assert_eq!(epoch, other);
        assert_eq!(second, first + Duration::from_millis(50));
        budget.configure(0);
        assert!(budget.reserve(now, 65536).is_none());
        budget.configure(80);
        let (n, deadline, next) = budget.reserve(now, 65536).unwrap();
        assert_eq!((n, deadline), (1000, now + SLICE));
        assert_ne!(epoch, next);
        let idle = now + Duration::from_secs(10);
        assert_eq!(budget.reserve(idle, 65536).unwrap().1, idle);
        assert_eq!(budget.reserve(idle, 65536).unwrap().1, idle + SLICE);
    }
}
