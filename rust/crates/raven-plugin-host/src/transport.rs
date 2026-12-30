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

    fn send_for_site(&self, _id: Option<&str>, req: &HostHttpRequest) -> Result<HostHttpResponse, TransportError> {
        self.send(req)
    }
}

// Session headers are added after the guest boundary. Never put these fields in a Debug request.
#[derive(PartialEq, Eq)]
pub struct PageSession {
    pub generation: i64,
    pub header_value: String,
}

pub trait PageSessionSource: Send + Sync {
    fn page_session(&self, site: &str, url: &Url, api: bool) -> Result<Option<PageSession>, TransportError>;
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

/// Default browser User-Agent matching v1 `SiteNetworkProfile.DEFAULT_MOBILE_UA` / desktop UA.
#[cfg(target_os = "android")]
const DEFAULT_BROWSER_UA: &str =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36";
#[cfg(not(target_os = "android"))]
const DEFAULT_BROWSER_UA: &str =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36";

const DEFAULT_ACCEPT_LANGUAGE: &str = "zh-CN,zh;q=0.9,en-US;q=0.8,en;q=0.7";
const DEFAULT_ACCEPT_PAGE: &str =
    "text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,*/*;q=0.8";
const DEFAULT_ACCEPT_API: &str = "application/json, text/plain, */*";

/// Joins an error and its full `source()` chain so transport failures retain actionable root causes.
pub fn format_error_chain(err: &(dyn std::error::Error + 'static)) -> String {
    let mut parts = vec![err.to_string()];
    let mut current = err.source();
    while let Some(cause) = current {
        let text = cause.to_string();
        if !text.is_empty() && parts.last().map(String::as_str) != Some(text.as_str()) {
            parts.push(text);
        }
        current = cause.source();
    }
    parts.join(": ")
}

/// Inserts browser default headers only when absent (case-insensitive via `HeaderMap::contains_key`).
pub fn apply_default_browser_headers(headers: &mut HeaderMap, profile: ClientProfile) {
    if !headers.contains_key(http::header::USER_AGENT) {
        headers.insert(
            http::header::USER_AGENT,
            HeaderValue::from_static(DEFAULT_BROWSER_UA),
        );
    }
    if !headers.contains_key(http::header::ACCEPT) {
        let accept = match profile {
            ClientProfile::Api => DEFAULT_ACCEPT_API,
            _ => DEFAULT_ACCEPT_PAGE,
        };
        headers.insert(http::header::ACCEPT, HeaderValue::from_static(accept));
    }
    if !headers.contains_key(http::header::ACCEPT_LANGUAGE) {
        headers.insert(
            http::header::ACCEPT_LANGUAGE,
            HeaderValue::from_static(DEFAULT_ACCEPT_LANGUAGE),
        );
    }
}

/// Production HTTP transport delegating to `raven-net`'s shared `RavenHttpPool` and `HostPacer`.
pub struct RavenNetPluginTransport {
    sessions: Option<Arc<dyn PageSessionSource>>,
    pool: Arc<RavenHttpPool>,
    pacer: Arc<HostPacer>,
    runtime: tokio::runtime::Runtime,
}

impl RavenNetPluginTransport {
    pub fn new(pool: Arc<RavenHttpPool>, pacer: Arc<HostPacer>) -> Result<Self, String> {
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()
            .map_err(|e| format!("Failed to create plugin HTTP runtime: {e}"))?;
        Ok(Self {
            sessions: None,
            pool,
            pacer,
            runtime,
        })
    }

    pub fn with_page_sessions(mut self, sessions: Arc<dyn PageSessionSource>) -> Self {
        self.sessions = Some(sessions);
        self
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
        self.send_for_site(None, req)
    }

    fn send_for_site(&self, site_id: Option<&str>, req: &HostHttpRequest) -> Result<HostHttpResponse, TransportError> {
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
        apply_default_browser_headers(&mut headers, profile);

        let scoped = site_id.zip(self.sessions.as_ref()).filter(|_| {
            matches!(req.profile.as_str(), "page" | "api") && method == Method::GET && req.body.is_none()
                && parsed_url.scheme() == "https" && parsed_url.port().is_none()
                && parsed_url.username().is_empty() && parsed_url.password().is_none()
        });
        let account = || match scoped {
            Some((site, source)) => source.page_session(site, &parsed_url, req.profile == "api"),
            None => Ok(None),
        };
        let session = account()?;
        let authenticated = session.as_ref().is_some_and(|s| !s.header_value.is_empty());
        let client = if authenticated {
            raven_net::strip_credential_headers(&mut headers);
            headers.remove(http::header::HOST);
            if let Some(s) = &session {
                let mut value = HeaderValue::from_str(&s.header_value)
                    .map_err(|_| TransportError::InvalidInput("Invalid account header".into()))?;
                value.set_sensitive(true);
                let name = if req.profile == "api" { http::header::AUTHORIZATION } else { http::header::COOKIE };
                headers.insert(name, value);
            }
            self.pool.no_redirect_client(profile).clone()
        } else {
            self.pool.client(profile).clone()
        };
        let verify = || {
            if account()? != session {
                return Err(TransportError::Network("Account changed during request".into()));
            }
            Ok(())
        };
        let pacer = Arc::clone(&self.pacer);
        let policy = SitePacingPolicy::default();
        let body = req.body.clone();
        let timeout = req.timeout_ms.map(Duration::from_millis);

        let request_url = parsed_url.clone();
        self.runtime.block_on(async move {
            if !host.is_empty() {
                pacer.acquire(&host, &policy).await;
            }
            verify()?;
            let mut builder = client.request(method, request_url).headers(headers);
            if let Some(b) = body {
                builder = builder.body(b);
            }
            if let Some(t) = timeout {
                builder = builder.timeout(t);
            }
            let resp = builder
                .send()
                .await
                .map_err(|e| TransportError::Network(format_error_chain(&e)))?;
            let status = resp.status().as_u16();
            if authenticated && resp.status().is_redirection() {
                return Err(TransportError::Network("Account page redirected".into()));
            }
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
                .filter(|(k, _)| !authenticated || *k != http::header::SET_COOKIE)
                .filter_map(|(k, v)| v.to_str().ok().map(|s| (k.as_str().to_string(), s.to_string())))
                .collect();
            let bytes = resp
                .bytes()
                .await
                .map_err(|e| TransportError::Network(format_error_chain(&e)))?
                .to_vec();
            verify()?;
            Ok(HostHttpResponse {
                status,
                final_url,
                headers: resp_headers,
                body: bytes,
            })
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fmt;

    #[derive(Debug)]
    struct NestedErr {
        msg: &'static str,
        cause: Option<Box<dyn std::error::Error + 'static>>,
    }

    impl fmt::Display for NestedErr {
        fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
            f.write_str(self.msg)
        }
    }

    impl std::error::Error for NestedErr {
        fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
            self.cause.as_deref()
        }
    }

    #[test]
    fn format_error_chain_joins_sources() {
        let root = NestedErr {
            msg: "connection reset by peer",
            cause: None,
        };
        let outer = NestedErr {
            msg: "error sending request for url (https://4kup.net/)",
            cause: Some(Box::new(root)),
        };
        assert_eq!(
            format_error_chain(&outer),
            "error sending request for url (https://4kup.net/): connection reset by peer"
        );
    }

    #[test]
    fn apply_default_browser_headers_fills_missing_without_overriding() {
        let mut headers = HeaderMap::new();
        apply_default_browser_headers(&mut headers, ClientProfile::Page);
        assert!(headers.contains_key(http::header::USER_AGENT));
        assert_eq!(
            headers.get(http::header::ACCEPT).and_then(|v| v.to_str().ok()),
            Some(DEFAULT_ACCEPT_PAGE)
        );
        assert!(headers.contains_key(http::header::ACCEPT_LANGUAGE));

        let mut custom = HeaderMap::new();
        custom.insert(http::header::USER_AGENT, HeaderValue::from_static("CustomUA/1.0"));
        apply_default_browser_headers(&mut custom, ClientProfile::Api);
        assert_eq!(
            custom.get(http::header::USER_AGENT).and_then(|v| v.to_str().ok()),
            Some("CustomUA/1.0")
        );
        assert_eq!(
            custom.get(http::header::ACCEPT).and_then(|v| v.to_str().ok()),
            Some(DEFAULT_ACCEPT_API)
        );
    }
}
