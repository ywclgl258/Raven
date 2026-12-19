use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use reqwest::header::HeaderMap;
use reqwest::{Method, Response};
use tokio::time::Instant;
use url::Url;

use crate::client::{
    execute_with_redirect_guard, same_origin, strip_sensitive_headers_on_cross_host_redirect,
    ClientProfile, RavenHttpPool, DEFAULT_MAX_REDIRECTS,
};
use crate::error::NetError;

/// Default TTL for cached media redirects (30 minutes), matching v1 `MediaRedirectCache`.
pub const DEFAULT_REDIRECT_CACHE_TTL: Duration = Duration::from_secs(30 * 60);

/// Default maximum LRU capacity (256 entries), matching v1 `MediaRedirectCache`.
pub const DEFAULT_REDIRECT_CACHE_CAPACITY: usize = 256;

/// HTTP status codes that trigger immediate cache invalidation and a single origin retry.
pub const INVALIDATION_STATUS_CODES: &[u16] = &[403, 404, 410];

/// Returns `true` for HTTP 403, 404, or 410 (expired signed CDN URL / anti-hotlink rejection).
pub fn should_invalidate_and_retry(status_code: u16) -> bool {
    matches!(status_code, 403 | 404 | 410)
}

#[derive(Clone)]
struct CacheEntry {
    target_url: String,
    expires_at: Instant,
    last_used_seq: u64,
}

struct CacheInner {
    entries: HashMap<String, CacheEntry>,
    seq: u64,
}

/// Bounded 30-minute TTL LRU cache for site-origin -> CDN media redirects with host allowlist
/// enforcement, matching v1 `MediaRedirectCache`.
pub struct MediaRedirectCache {
    inner: Mutex<CacheInner>,
    capacity: usize,
    ttl: Duration,
    allowed_hosts: Vec<String>,
    allow_all_hosts: bool,
    clock: Arc<dyn Fn() -> Instant + Send + Sync>,
}

impl MediaRedirectCache {
    /// Creates a cache enforcing `allowed_hosts` with default 256 capacity and 30-minute TTL.
    /// An empty `allowed_hosts` list denies caching all hosts (fail-closed).
    pub fn new(allowed_hosts: Vec<String>) -> Self {
        Self::with_options(
            allowed_hosts,
            DEFAULT_REDIRECT_CACHE_CAPACITY,
            DEFAULT_REDIRECT_CACHE_TTL,
            Arc::new(Instant::now),
        )
    }

    /// Creates a cache with custom allowlist, capacity, TTL, and injectable monotonic clock.
    pub fn with_options(
        allowed_hosts: Vec<String>,
        capacity: usize,
        ttl: Duration,
        clock: Arc<dyn Fn() -> Instant + Send + Sync>,
    ) -> Self {
        Self {
            inner: Mutex::new(CacheInner {
                entries: HashMap::new(),
                seq: 0,
            }),
            capacity: capacity.max(1),
            ttl,
            allowed_hosts: allowed_hosts
                .into_iter()
                .map(|h| normalize_host(&h))
                .filter(|h| !h.is_empty())
                .collect(),
            allow_all_hosts: false,
            clock,
        }
    }

    /// Explicitly creates an unrestricted cache (intended for tests or caller-vetted flows).
    pub fn allow_any_host(
        capacity: usize,
        ttl: Duration,
        clock: Arc<dyn Fn() -> Instant + Send + Sync>,
    ) -> Self {
        Self {
            inner: Mutex::new(CacheInner {
                entries: HashMap::new(),
                seq: 0,
            }),
            capacity: capacity.max(1),
            ttl,
            allowed_hosts: Vec::new(),
            allow_all_hosts: true,
            clock,
        }
    }

    /// Checks whether `host` is permitted by this cache's allowlist.
    pub fn is_host_allowed(&self, host: &str) -> bool {
        if self.allow_all_hosts {
            return true;
        }
        let norm = normalize_host(host);
        if norm.is_empty() {
            return false;
        }
        self.allowed_hosts
            .iter()
            .any(|allowed| norm == *allowed || norm.ends_with(&format!(".{allowed}")))
    }

    /// Looks up a non-expired cached redirect URL for `origin_url`, refreshing LRU recency.
    pub fn get(&self, origin_url: &str) -> Option<String> {
        let now = (self.clock)();
        let mut inner = self.lock_inner();
        let expired = inner
            .entries
            .get(origin_url)
            .map(|e| e.expires_at <= now)
            .unwrap_or(false);
        if expired {
            inner.entries.remove(origin_url);
            return None;
        }
        inner.seq = inner.seq.wrapping_add(1);
        let next_seq = inner.seq;
        let entry = inner.entries.get_mut(origin_url)?;
        entry.last_used_seq = next_seq;
        Some(entry.target_url.clone())
    }

    /// Caches `origin_url -> target_url` if both are valid HTTP(S) URLs and the target host is
    /// allowed by the registered-host allowlist. Returns `true` when stored.
    pub fn put(&self, origin_url: &str, target_url: &str) -> bool {
        let Ok(origin) = Url::parse(origin_url) else {
            return false;
        };
        let Ok(target) = Url::parse(target_url) else {
            return false;
        };
        if !matches!(origin.scheme(), "http" | "https")
            || !matches!(target.scheme(), "http" | "https")
        {
            return false;
        }
        let Some(target_host) = target.host_str() else {
            return false;
        };
        if !self.is_host_allowed(target_host) {
            return false;
        }

        let now = (self.clock)();
        let mut inner = self.lock_inner();
        inner.entries.retain(|_, v| v.expires_at > now);

        if !inner.entries.contains_key(origin_url) && inner.entries.len() >= self.capacity {
            if let Some(lru_key) = inner
                .entries
                .iter()
                .min_by_key(|(_, v)| v.last_used_seq)
                .map(|(k, _)| k.clone())
            {
                inner.entries.remove(&lru_key);
            }
        }

        inner.seq = inner.seq.wrapping_add(1);
        let seq = inner.seq;
        inner.entries.insert(
            origin_url.to_owned(),
            CacheEntry {
                target_url: target_url.to_owned(),
                expires_at: now + self.ttl,
                last_used_seq: seq,
            },
        );
        true
    }

    /// Invalidates any cached entry for `origin_url`.
    pub fn invalidate(&self, origin_url: &str) {
        let mut inner = self.lock_inner();
        inner.entries.remove(origin_url);
    }

    /// Drops all cached entries.
    pub fn clear(&self) {
        let mut inner = self.lock_inner();
        inner.entries.clear();
    }

    /// Returns the number of currently active (non-expired) entries.
    pub fn len(&self) -> usize {
        let now = (self.clock)();
        let mut inner = self.lock_inner();
        inner.entries.retain(|_, v| v.expires_at > now);
        inner.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.len() == 0
    }

    fn lock_inner(&self) -> std::sync::MutexGuard<'_, CacheInner> {
        match self.inner.lock() {
            Ok(g) => g,
            Err(p) => p.into_inner(),
        }
    }
}

fn normalize_host(host: &str) -> String {
    host.trim().trim_end_matches('.').to_ascii_lowercase()
}

/// Fetches a media URL using `cache`:
/// - On cache hit, requests the cached target URL directly (stripping sensitive headers if cross-origin).
/// - If the cached target returns HTTP 403, 404, or 410, invalidates the cache entry and retries
///   the original URL once.
/// - On a successful origin fetch that resolved to a different URL, backfills the cache (subject
///   to the cache's host allowlist).
pub async fn fetch_with_redirect_fallback(
    pool: &RavenHttpPool,
    profile: ClientProfile,
    cache: &MediaRedirectCache,
    origin_url: &Url,
    headers: HeaderMap,
) -> Result<Response, NetError> {
    let origin_key = origin_url.as_str();

    if let Some(cached_target) = cache.get(origin_key) {
        if let Ok(target_url) = Url::parse(&cached_target) {
            let mut direct_headers = headers.clone();
            if !same_origin(origin_url, &target_url) {
                strip_sensitive_headers_on_cross_host_redirect(
                    origin_url,
                    &target_url,
                    &mut direct_headers,
                );
            }
            let direct_resp = execute_with_redirect_guard(
                pool,
                profile,
                Method::GET,
                &target_url,
                direct_headers,
                None,
                DEFAULT_MAX_REDIRECTS,
            )
            .await?;

            if !should_invalidate_and_retry(direct_resp.status().as_u16()) {
                return Ok(direct_resp);
            }
            cache.invalidate(origin_key);
        } else {
            cache.invalidate(origin_key);
        }
    }

    let response = execute_with_redirect_guard(
        pool,
        profile,
        Method::GET,
        origin_url,
        headers,
        None,
        DEFAULT_MAX_REDIRECTS,
    )
    .await?;

    if response.status().is_success() && response.url().as_str() != origin_key {
        cache.put(origin_key, response.url().as_str());
    }

    Ok(response)
}
