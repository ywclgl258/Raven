use std::collections::HashMap;
use std::sync::{Arc, Mutex, MutexGuard};

use tokio::sync::watch;

struct InFlightRemoval {
    active_count: usize,
    tx: watch::Sender<bool>,
}

struct GuardState {
    generations: HashMap<String, u64>,
    in_flight: HashMap<String, InFlightRemoval>,
    global_generation: u64,
}

/// Prevents stale scans, URL refreshes, or background downloads from resurrecting a deleted
/// download record, matching v1 `DeletionGenerationGuard`.
///
/// Uses short-lived `std::sync::Mutex` critical sections (never held across `.await`) and
/// `tokio::sync::watch` channels so waiters never suffer missed wakeups.
#[derive(Clone, Default)]
pub struct DeletionGenerationGuard {
    state: Arc<Mutex<GuardState>>,
}

impl Default for GuardState {
    fn default() -> Self {
        Self {
            generations: HashMap::new(),
            in_flight: HashMap::new(),
            global_generation: 0,
        }
    }
}

impl DeletionGenerationGuard {
    pub fn new() -> Self {
        Self::default()
    }

    fn lock_state(&self) -> MutexGuard<'_, GuardState> {
        match self.state.lock() {
            Ok(guard) => guard,
            Err(poisoned) => poisoned.into_inner(),
        }
    }

    /// Returns the global monotonically increasing removal counter.
    pub fn global_generation(&self) -> u64 {
        self.lock_state().global_generation
    }

    /// Captures the current per-item generation before starting an async operation.
    pub fn capture_generation(&self, download_id: &str) -> u64 {
        self.lock_state()
            .generations
            .get(download_id)
            .copied()
            .unwrap_or(0)
    }

    /// Captures an immutable snapshot of all known per-item generations for long-running scans.
    pub fn snapshot_generations(&self) -> HashMap<String, u64> {
        self.lock_state().generations.clone()
    }

    /// Returns `true` when at least one removal is currently in flight for `download_id`.
    pub fn is_removing(&self, download_id: &str) -> bool {
        self.lock_state().in_flight.contains_key(download_id)
    }

    /// Increments the generation for `download_id` and marks a removal as in flight until the
    /// returned [`RemovalGuard`] is dropped.
    pub fn begin_removal(&self, download_id: &str) -> RemovalGuard {
        let mut state = self.lock_state();
        let gen = state.generations.entry(download_id.to_owned()).or_insert(0);
        *gen = gen.saturating_add(1);
        state.global_generation = state.global_generation.saturating_add(1);

        let entry = state
            .in_flight
            .entry(download_id.to_owned())
            .or_insert_with(|| {
                let (tx, _rx) = watch::channel(true);
                InFlightRemoval {
                    active_count: 0,
                    tx,
                }
            });
        entry.active_count = entry.active_count.saturating_add(1);
        let _ = entry.tx.send(true);

        RemovalGuard {
            state: Arc::clone(&self.state),
            download_id: download_id.to_owned(),
        }
    }

    /// Returns `true` iff `download_id` is still at `captured_gen` AND no removal is in flight.
    pub fn can_commit(&self, download_id: &str, captured_gen: u64) -> bool {
        let state = self.lock_state();
        let current = state.generations.get(download_id).copied().unwrap_or(0);
        current == captured_gen && !state.in_flight.contains_key(download_id)
    }

    /// Awaits completion of any in-flight removal for `download_id` before allowing a
    /// subsequent re-download or mutation.
    pub async fn wait_for_removal(&self, download_id: &str) {
        loop {
            let rx = {
                let state = self.lock_state();
                state
                    .in_flight
                    .get(download_id)
                    .map(|entry| entry.tx.subscribe())
            };
            let Some(mut rx) = rx else {
                return;
            };
            // `watch::Receiver::wait_for` returns immediately if the value already flipped to false.
            let _ = rx.wait_for(|&removing| !removing).await;
        }
    }
}

/// RAII token representing an active removal fence for a single `download_id`.
///
/// Dropping this guard decrements the in-flight reference count and wakes all tasks awaiting
/// [`DeletionGenerationGuard::wait_for_removal`] once the last active removal finishes.
pub struct RemovalGuard {
    state: Arc<Mutex<GuardState>>,
    download_id: String,
}

impl Drop for RemovalGuard {
    fn drop(&mut self) {
        let to_notify = {
            let mut state = match self.state.lock() {
                Ok(guard) => guard,
                Err(poisoned) => poisoned.into_inner(),
            };
            let mut completed_tx = None;
            if let Some(entry) = state.in_flight.get_mut(&self.download_id) {
                entry.active_count = entry.active_count.saturating_sub(1);
                if entry.active_count == 0 {
                    if let Some(removed) = state.in_flight.remove(&self.download_id) {
                        completed_tx = Some(removed.tx);
                    }
                }
            }
            completed_tx
        };
        if let Some(tx) = to_notify {
            let _ = tx.send(false);
        }
    }
}
