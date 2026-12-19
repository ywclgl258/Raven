use std::collections::HashMap;
use std::future::Future;
use std::pin::Pin;
use std::sync::{Arc, Mutex};

use tokio::sync::Notify;

use crate::error::ProxyError;

/// Boxed `Send` future used so [`StreamUrlRefresher`] avoids extra proc-macro dependencies.
pub type BoxFuture<'a, T> = Pin<Box<dyn Future<Output = T> + Send + 'a>>;

/// Fresh upstream playback URL and non-credential headers returned by a [`StreamUrlRefresher`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RefreshedStreamTarget {
    pub url: String,
    pub headers: Vec<(String, String)>,
}

/// Callback invoked when an upstream media URL expires (`403` or `410`).
pub trait StreamUrlRefresher: Send + Sync {
    fn refresh(
        &self,
        stream_id: &str,
        failed_url: &str,
        status: u16,
    ) -> BoxFuture<'_, Result<RefreshedStreamTarget, ProxyError>>;
}

/// Returns `true` for upstream statuses that indicate an expired/forbidden signed media URL.
pub fn should_refresh_on_status(status: u16) -> bool {
    matches!(status, 403 | 410)
}

#[derive(Hash, PartialEq, Eq, Clone)]
struct RefreshKey {
    stream_id: String,
    failed_url: String,
}

struct InFlightRefresh {
    notify: Notify,
    outcome: Mutex<Option<Result<RefreshedStreamTarget, String>>>,
}

struct InFlightGuard {
    map: Arc<Mutex<HashMap<RefreshKey, Arc<InFlightRefresh>>>>,
    key: RefreshKey,
    in_flight: Arc<InFlightRefresh>,
    completed: bool,
}

impl Drop for InFlightGuard {
    fn drop(&mut self) {
        if !self.completed {
            {
                let mut outcome = match self.in_flight.outcome.lock() {
                    Ok(g) => g,
                    Err(p) => p.into_inner(),
                };
                if outcome.is_none() {
                    *outcome = Some(Err("In-flight stream refresh was cancelled".to_owned()));
                }
            }
            {
                let mut map = match self.map.lock() {
                    Ok(g) => g,
                    Err(p) => p.into_inner(),
                };
                map.remove(&self.key);
            }
            self.in_flight.notify.notify_waiters();
        }
    }
}

/// Coalesces concurrent refresh attempts for the same `(stream_id, failed_url)` pair so the
/// upstream refresher is called only once while requests are in flight.
#[derive(Clone, Default)]
pub struct RefreshCoordinator {
    in_flight: Arc<Mutex<HashMap<RefreshKey, Arc<InFlightRefresh>>>>,
}

impl RefreshCoordinator {
    pub fn new() -> Self {
        Self::default()
    }

    pub async fn refresh_once(
        &self,
        stream_id: &str,
        failed_url: &str,
        status: u16,
        refresher: &dyn StreamUrlRefresher,
    ) -> Result<RefreshedStreamTarget, ProxyError> {
        let key = RefreshKey {
            stream_id: stream_id.to_owned(),
            failed_url: failed_url.to_owned(),
        };

        let slot = {
            let mut map = self.lock_map();
            if let Some(entry) = map.get(&key) {
                Err(Arc::clone(entry))
            } else {
                let entry = Arc::new(InFlightRefresh {
                    notify: Notify::new(),
                    outcome: Mutex::new(None),
                });
                map.insert(key.clone(), Arc::clone(&entry));
                Ok(entry)
            }
        };

        let in_flight = match slot {
            Ok(entry) => entry,
            Err(shared) => {
                // Register waiter before checking outcome to prevent lost wakeups.
                loop {
                    let notified = shared.notify.notified();
                    let maybe_outcome = match shared.outcome.lock() {
                        Ok(g) => g.clone(),
                        Err(p) => p.into_inner().clone(),
                    };
                    if let Some(outcome) = maybe_outcome {
                        return outcome.map_err(ProxyError::RefreshFailed);
                    }
                    notified.await;
                }
            }
        };

        let mut guard = InFlightGuard {
            map: Arc::clone(&self.in_flight),
            key: key.clone(),
            in_flight: Arc::clone(&in_flight),
            completed: false,
        };

        let result = refresher.refresh(stream_id, failed_url, status).await;
        let stored = result.as_ref().map(Clone::clone).map_err(ToString::to_string);

        {
            let mut outcome = match in_flight.outcome.lock() {
                Ok(g) => g,
                Err(p) => p.into_inner(),
            };
            *outcome = Some(stored);
        }
        {
            let mut map = self.lock_map();
            map.remove(&key);
        }
        guard.completed = true;
        in_flight.notify.notify_waiters();

        result
    }

    fn lock_map(&self) -> std::sync::MutexGuard<'_, HashMap<RefreshKey, Arc<InFlightRefresh>>> {
        match self.in_flight.lock() {
            Ok(g) => g,
            Err(p) => p.into_inner(),
        }
    }
}

#[cfg(test)]
mod tests {
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::time::Duration;

    use super::*;

    struct SlowRefresher {
        calls: AtomicUsize,
    }

    impl StreamUrlRefresher for SlowRefresher {
        fn refresh(
            &self,
            _stream_id: &str,
            _failed_url: &str,
            _status: u16,
        ) -> BoxFuture<'_, Result<RefreshedStreamTarget, ProxyError>> {
            Box::pin(async move {
                self.calls.fetch_add(1, Ordering::SeqCst);
                tokio::time::sleep(Duration::from_millis(30)).await;
                Ok(RefreshedStreamTarget {
                    url: "http://127.0.0.1/fresh.mp4".to_owned(),
                    headers: vec![],
                })
            })
        }
    }

    #[test]
    fn status_check_matches_403_and_410_only() {
        assert!(should_refresh_on_status(403));
        assert!(should_refresh_on_status(410));
        assert!(!should_refresh_on_status(200));
        assert!(!should_refresh_on_status(404));
        assert!(!should_refresh_on_status(500));
    }

    #[tokio::test]
    async fn coordinator_deduplicates_concurrent_refreshes() {
        let coordinator = RefreshCoordinator::new();
        let refresher = Arc::new(SlowRefresher {
            calls: AtomicUsize::new(0),
        });

        let c1 = coordinator.clone();
        let r1 = Arc::clone(&refresher);
        let c2 = coordinator.clone();
        let r2 = Arc::clone(&refresher);

        let (res1, res2) = tokio::join!(
            c1.refresh_once("s1", "http://127.0.0.1/expired", 403, r1.as_ref()),
            c2.refresh_once("s1", "http://127.0.0.1/expired", 403, r2.as_ref()),
        );

        assert_eq!(refresher.calls.load(Ordering::SeqCst), 1);
        assert_eq!(res1.unwrap().url, "http://127.0.0.1/fresh.mp4");
        assert_eq!(res2.unwrap().url, "http://127.0.0.1/fresh.mp4");
    }
}
