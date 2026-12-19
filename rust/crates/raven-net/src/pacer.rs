use std::collections::HashMap;
use std::sync::{Arc, Mutex as StdMutex};
use std::time::{Duration, SystemTime};

use tokio::sync::Mutex as AsyncMutex;
use tokio::time::Instant;

/// Per-site pacing policy controlling minimum spacing, burst allowance, and rate-limit cooldowns.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct SitePacingPolicy {
    pub min_interval: Duration,
    pub burst: u32,
    pub default_cooldown: Duration,
    pub max_cooldown: Duration,
}

impl Default for SitePacingPolicy {
    fn default() -> Self {
        Self {
            min_interval: Duration::from_millis(250),
            burst: 1,
            default_cooldown: Duration::from_secs(5),
            max_cooldown: Duration::from_secs(60),
        }
    }
}

struct HostState {
    tat: Option<Instant>,
    cooldown_until: Option<Instant>,
    cooldown_version: u64,
    last_used: Instant,
}

impl HostState {
    fn new(now: Instant) -> Self {
        Self {
            tat: None,
            cooldown_until: None,
            cooldown_version: 0,
            last_used: now,
        }
    }
}

fn reserve_slot(
    state: &mut HostState,
    now: Instant,
    interval: Duration,
    tolerance: Duration,
) -> Option<Instant> {
    if interval.is_zero() {
        return None;
    }
    let new_tat = state.tat.map(|t| t.max(now)).unwrap_or(now);
    let ahead = new_tat.saturating_duration_since(now);
    let wait = if ahead > tolerance {
        Some(now + (ahead - tolerance))
    } else {
        None
    };
    state.tat = Some(new_tat + interval);
    wait
}

/// Non-blocking async per-host rate pacer matching v1 `HostPacer`.
///
/// Guarantees:
/// - ZERO `std::thread::sleep` (strictly `tokio::time::sleep_until`).
/// - ZERO `MutexGuard` held across `.await`: locks are released immediately after computing
///   the target `Instant`.
/// - Rate-limit cooldown bumps `cooldown_version` so in-flight waiters immediately re-evaluate
///   and back off together.
pub struct HostPacer {
    slots: StdMutex<HashMap<String, Arc<AsyncMutex<HostState>>>>,
    max_slots: usize,
}

impl Default for HostPacer {
    fn default() -> Self {
        Self::new(Self::DEFAULT_MAX_SLOTS)
    }
}

impl HostPacer {
    pub const DEFAULT_MAX_SLOTS: usize = 256;

    pub fn new(max_slots: usize) -> Self {
        Self {
            slots: StdMutex::new(HashMap::new()),
            max_slots: max_slots.max(1),
        }
    }

    fn normalize_host(host: &str) -> String {
        host.trim().trim_end_matches('.').to_ascii_lowercase()
    }

    fn slot_for(&self, normalized_host: &str) -> Arc<AsyncMutex<HostState>> {
        let mut map = match self.slots.lock() {
            Ok(guard) => guard,
            Err(poisoned) => poisoned.into_inner(),
        };
        if let Some(existing) = map.get(normalized_host) {
            return Arc::clone(existing);
        }
        if map.len() >= self.max_slots {
            self.prune_idle_locked(&mut map, normalized_host, Instant::now());
        }
        let slot = Arc::new(AsyncMutex::new(HostState::new(Instant::now())));
        map.insert(normalized_host.to_owned(), Arc::clone(&slot));
        slot
    }

    fn prune_idle_locked(
        &self,
        map: &mut HashMap<String, Arc<AsyncMutex<HostState>>>,
        keep_host: &str,
        now: Instant,
    ) {
        let mut candidates: Vec<(String, Instant)> = map
            .iter()
            .filter(|(host, _)| host.as_str() != keep_host)
            .filter_map(|(host, slot)| {
                let guard = slot.try_lock().ok()?;
                let idle_tat = guard.tat.map(|t| t <= now).unwrap_or(true);
                let idle_cd = guard.cooldown_until.map(|t| t <= now).unwrap_or(true);
                if idle_tat && idle_cd {
                    Some((host.clone(), guard.last_used))
                } else {
                    None
                }
            })
            .collect();
        if candidates.is_empty() {
            return;
        }
        candidates.sort_by_key(|(_, last_used)| *last_used);
        let target_size = (self.max_slots * 3 / 4).max(1);
        for (host, _) in candidates {
            if map.len() < target_size {
                break;
            }
            map.remove(&host);
        }
    }

    /// Acquires the next dispatch slot for `host` according to `policy`.
    ///
    /// Computes `wait_until` while briefly holding the per-host async mutex, drops the mutex,
    /// and awaits `tokio::time::sleep_until(wait_until)` outside all locks.
    pub async fn acquire(&self, host: &str, policy: &SitePacingPolicy) -> Duration {
        let normalized = Self::normalize_host(host);
        if normalized.is_empty() {
            return Duration::ZERO;
        }
        let slot = self.slot_for(&normalized);
        let start_call = Instant::now();
        let interval = policy.min_interval;
        let tolerance = interval.saturating_mul(policy.burst.max(1).saturating_sub(1));

        loop {
            let (wait_until, captured_version, is_cooldown_wait) = {
                let mut state = slot.lock().await;
                let now = Instant::now();
                state.last_used = now;

                if let Some(cd) = state.cooldown_until {
                    if cd > now {
                        (Some(cd), state.cooldown_version, true)
                    } else {
                        state.cooldown_until = None;
                        let wait = reserve_slot(&mut state, now, interval, tolerance);
                        (wait, state.cooldown_version, false)
                    }
                } else {
                    let wait = reserve_slot(&mut state, now, interval, tolerance);
                    (wait, state.cooldown_version, false)
                }
            }; // MutexGuard dropped BEFORE awaiting!

            if let Some(deadline) = wait_until {
                tokio::time::sleep_until(deadline).await;
                if is_cooldown_wait {
                    continue;
                }
            }

            let current_version = {
                let state = slot.lock().await;
                state.cooldown_version
            };
            if current_version == captured_version {
                return Instant::now().saturating_duration_since(start_call);
            }
        }
    }

    /// Records an upstream rate-limit signal (e.g., HTTP 429/503/509) for `host`, parsing an
    /// optional `Retry-After` header (integer seconds or HTTP-date) and clamping the cooldown
    /// to `[policy.default_cooldown, policy.max_cooldown]`.
    pub async fn record_rate_limit(
        &self,
        host: &str,
        retry_after_header: Option<&str>,
        policy: &SitePacingPolicy,
    ) -> Duration {
        self.record_rate_limit_at(host, retry_after_header, policy, SystemTime::now())
            .await
    }

    /// Deterministic variant of [`Self::record_rate_limit`] accepting an explicit `now` timestamp.
    pub async fn record_rate_limit_at(
        &self,
        host: &str,
        retry_after_header: Option<&str>,
        policy: &SitePacingPolicy,
        now_system: SystemTime,
    ) -> Duration {
        let normalized = Self::normalize_host(host);
        let parsed = retry_after_header.and_then(|v| parse_retry_after(v, now_system));
        let raw = parsed.unwrap_or(policy.default_cooldown);
        let min_cd = policy.default_cooldown.min(policy.max_cooldown);
        let cooldown = raw.clamp(min_cd, policy.max_cooldown);

        if normalized.is_empty() || cooldown.is_zero() {
            return cooldown;
        }

        let slot = self.slot_for(&normalized);
        let mut state = slot.lock().await;
        let now = Instant::now();
        let target = now + cooldown;
        if state.cooldown_until.map(|c| target > c).unwrap_or(true) {
            state.cooldown_until = Some(target);
            state.tat = Some(target);
            state.cooldown_version = state.cooldown_version.wrapping_add(1);
        }
        state.last_used = now;
        cooldown
    }

    /// Clears all tracked host slots.
    pub fn reset(&self) {
        let mut map = match self.slots.lock() {
            Ok(guard) => guard,
            Err(poisoned) => poisoned.into_inner(),
        };
        map.clear();
    }
}

/// Parses an HTTP `Retry-After` header value in either delta-seconds (`"12"`) or HTTP-date
/// (`"Wed, 21 Oct 2015 07:28:00 GMT"`) form relative to `now`.
pub fn parse_retry_after(header_value: &str, now: SystemTime) -> Option<Duration> {
    let trimmed = header_value.trim();
    if trimmed.is_empty() {
        return None;
    }
    if let Ok(seconds) = trimmed.parse::<u64>() {
        return Some(Duration::from_secs(seconds));
    }
    if let Ok(target) = httpdate::parse_http_date(trimmed) {
        return Some(target.duration_since(now).unwrap_or(Duration::ZERO));
    }
    None
}
