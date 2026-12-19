use std::collections::HashMap;
use std::sync::{Arc, RwLock};
use std::time::Duration;

use http::{HeaderMap, HeaderName, HeaderValue, Method};
use raven_net::{ClientProfile, HostPacer, RavenHttpPool, SitePacingPolicy};
use url::Url;

/// Shared account bucket mapping matching v1 `SiteId` contract.
pub fn resolve_account_bucket(site_id: &str, declared_bucket: &str) -> String {
    match site_id.trim().to_ascii_lowercase().as_str() {
        "exhentai" => "ehentai".to_string(),
        "copynovel" => "mangacopy".to_string(),
        _ => {
            let trimmed = declared_bucket.trim();
            if trimmed.is_empty() {
                site_id.trim().to_ascii_lowercase()
            } else {
                trimmed.to_ascii_lowercase()
            }
        }
    }
}

/// Checks whether `target_url`'s host matches one of the plugin's declared hosts
/// (exact host or subdomain suffix, never wildcard or empty).
pub fn is_host_allowed(target_url: &str, allowed_hosts: &[String], media_hosts: &[String]) -> bool {
    let Ok(parsed) = Url::parse(target_url.trim()) else {
        return false;
    };
    match parsed.scheme() {
        "http" | "https" => {}
        _ => return false,
    }
    let Some(host) = parsed.host_str().map(|h| h.to_ascii_lowercase()) else {
        return false;
    };
    if host.is_empty() {
        return false;
    }
    allowed_hosts
        .iter()
        .chain(media_hosts.iter())
        .any(|pattern| host_matches_pattern(&host, pattern))
}

fn host_matches_pattern(host: &str, pattern: &str) -> bool {
    let pat = pattern.trim().trim_start_matches('.').to_ascii_lowercase();
    if pat.is_empty() {
        return false;
    }
    host == pat || (host.len() > pat.len() && host.ends_with(&pat) && host.as_bytes()[host.len() - pat.len() - 1] == b'.')
}

#[derive(Debug, Clone)]
pub struct HostHttpRequest {
    pub method: String,
    pub url: String,
    pub headers: Vec<(String, String)>,
    pub body: Option<Vec<u8>>,
    pub profile: String,
    pub timeout_ms: Option<u64>,
}

#[derive(Debug, Clone)]
pub struct HostHttpResponse {
    pub status: u16,
    pub final_url: String,
    pub headers: Vec<(String, String)>,
    pub body: Vec<u8>,
}

#[derive(Debug, Clone)]
pub enum TransportError {
    Network(String),
    RateLimited { detail: String, retry_after_secs: Option<u64> },
    InvalidInput(String),
}

pub trait PluginHttpTransport: Send + Sync {
    fn send(&self, req: &HostHttpRequest) -> Result<HostHttpResponse, TransportError>;
}

pub trait PluginSessionVault: Send + Sync {
    fn get_secret(&self, bucket: &str, key: &str) -> Option<String>;
    fn put_secret(&self, bucket: &str, key: &str, value: &str) -> Result<(), String>;
    fn delete_secret(&self, bucket: &str, key: &str) -> Result<(), String>;
}

/// Default in-memory session vault isolated per account bucket.
#[derive(Default)]
pub struct InMemoryPluginSessionVault {
    entries: RwLock<HashMap<(String, String), String>>,
}

impl PluginSessionVault for InMemoryPluginSessionVault {
    fn get_secret(&self, bucket: &str, key: &str) -> Option<String> {
        let guard = self.entries.read().ok()?;
        guard.get(&(bucket.to_string(), key.to_string())).cloned()
    }

    fn put_secret(&self, bucket: &str, key: &str, value: &str) -> Result<(), String> {
        let mut guard = self
            .entries
            .write()
            .map_err(|_| "Session vault lock poisoned".to_string())?;
        guard.insert((bucket.to_string(), key.to_string()), value.to_string());
        Ok(())
    }

    fn delete_secret(&self, bucket: &str, key: &str) -> Result<(), String> {
        let mut guard = self
            .entries
            .write()
            .map_err(|_| "Session vault lock poisoned".to_string())?;
        guard.remove(&(bucket.to_string(), key.to_string()));
        Ok(())
    }
}

/// Production HTTP transport delegating to `raven-net`'s shared `RavenHttpPool` and `HostPacer`.
pub struct RavenNetPluginTransport {
    pool: Arc<RavenHttpPool>,
    pacer: Arc<HostPacer>,
    runtime: tokio::runtime::Runtime,
}

impl RavenNetPluginTransport {
    pub fn new(pool: Arc<RavenHttpPool>, pacer: Arc<HostPacer>) -> Result<Self, String> {
        let runtime = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .map_err(|e| format!("Failed to create plugin HTTP runtime: {e}"))?;
        Ok(Self {
            pool,
            pacer,
            runtime,
        })
    }

    fn parse_profile(raw: &str) -> ClientProfile {
        match raw.trim().to_ascii_lowercase().as_str() {
            "api" => ClientProfile::Api,
            "image" => ClientProfile::Image,
            "media" => ClientProfile::Media,
            "probe" => ClientProfile::Probe,
            "lan" => ClientProfile::Lan,
            _ => ClientProfile::Page,
        }
    }
}

impl PluginHttpTransport for RavenNetPluginTransport {
    fn send(&self, req: &HostHttpRequest) -> Result<HostHttpResponse, TransportError> {
        let method = Method::from_bytes(req.method.trim().as_bytes())
            .map_err(|e| TransportError::InvalidInput(format!("Invalid HTTP method: {e}")))?;
        let parsed_url = Url::parse(req.url.trim())
            .map_err(|e| TransportError::InvalidInput(format!("Invalid URL: {e}")))?;
        let host = parsed_url.host_str().unwrap_or_default().to_string();
        let profile = Self::parse_profile(&req.profile);
        let mut headers = HeaderMap::new();
        for (k, v) in &req.headers {
            if let (Ok(name), Ok(val)) = (HeaderName::from_bytes(k.as_bytes()), HeaderValue::from_str(v)) {
                headers.append(name, val);
            }
        }
        raven_net::sanitize_headers_for_profile(profile, &mut headers);

        let client = self.pool.client(profile).clone();
        let pacer = Arc::clone(&self.pacer);
        let policy = SitePacingPolicy::default();
        let body = req.body.clone();
        let timeout = req.timeout_ms.map(Duration::from_millis);

        self.runtime.block_on(async move {
            if !host.is_empty() {
                pacer.acquire(&host, &policy).await;
            }
            let mut builder = client.request(method, parsed_url).headers(headers);
            if let Some(b) = body {
                builder = builder.body(b);
            }
            if let Some(t) = timeout {
                builder = builder.timeout(t);
            }
            let resp = builder
                .send()
                .await
                .map_err(|e| TransportError::Network(e.to_string()))?;
            let status = resp.status().as_u16();
            if status == 429 || status == 503 {
                let retry_hdr = resp
                    .headers()
                    .get(http::header::RETRY_AFTER)
                    .and_then(|v| v.to_str().ok())
                    .map(str::to_string);
                let delay = pacer
                    .record_rate_limit(&host, retry_hdr.as_deref(), &policy)
                    .await;
                return Err(TransportError::RateLimited {
                    detail: format!("HTTP {status} from {host}"),
                    retry_after_secs: Some(delay.as_secs()),
                });
            }
            let final_url = resp.url().to_string();
            let resp_headers = resp
                .headers()
                .iter()
                .filter_map(|(k, v)| v.to_str().ok().map(|s| (k.as_str().to_string(), s.to_string())))
                .collect();
            let bytes = resp
                .bytes()
                .await
                .map_err(|e| TransportError::Network(e.to_string()))?
                .to_vec();
            Ok(HostHttpResponse {
                status,
                final_url,
                headers: resp_headers,
                body: bytes,
            })
        })
    }
}
