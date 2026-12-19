use std::collections::{BTreeMap, HashMap};
use std::net::IpAddr;
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use raven_crypto::{open_utf8, seal_utf8, session_aad, OsVaultCipher};
use url::Url;

use crate::error::NetError;

/// Secret key used in v1 `SiteCookieCodec` / `SessionVault` for the rich cookie jar blob.
pub const JAR_SECRET_KEY: &str = "__raven_okhttp_cookie_jar_v1";

/// Standard challenge clearance cookie name excluded from ordinary session jars.
pub const CHALLENGE_COOKIE_NAME: &str = "cf_clearance";

/// Upper bound matching OkHttp's `MAX_DATE` (9999-12-31T23:59:59.999Z).
pub const MAX_COOKIE_EXPIRES_AT_MS: i64 = 253_402_300_799_999;

const HOST_ONLY_PREFIX: &str = "h\u{0001}";
const DOMAIN_PREFIX: &str = "d\u{0001}";

/// Returns current wall-clock time in Unix epoch milliseconds.
pub fn current_time_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis().min(i64::MAX as u128) as i64)
        .unwrap_or(0)
}

/// RFC 6265 cookie representation with explicit host-only vs domain scoping.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SiteCookie {
    pub name: String,
    pub value: String,
    /// Lowercased domain without leading dot.
    pub domain: String,
    pub path: String,
    pub host_only: bool,
    pub secure: bool,
    pub http_only: bool,
    /// Unix epoch milliseconds; `MAX_COOKIE_EXPIRES_AT_MS` represents a persistent session cookie.
    pub expires_at_ms: i64,
}

impl SiteCookie {
    /// Identity check matching v1 `SiteCookieCodec.sameCookieIdentity`.
    pub fn same_identity(&self, other: &Self) -> bool {
        self.name == other.name
            && self.domain.eq_ignore_ascii_case(&other.domain)
            && self.path == other.path
    }

    /// Returns `true` when this cookie matches `url` per RFC 6265 host/path/secure rules.
    pub fn matches_url(&self, url: &Url) -> bool {
        let Some(raw_host) = url.host_str() else {
            return false;
        };
        let host = normalize_host(raw_host);
        let domain_matches = if self.host_only {
            host == self.domain
        } else {
            rfc6265_domain_match(&host, &self.domain)
        };
        if !domain_matches {
            return false;
        }
        if !rfc6265_path_match(url.path(), &self.path) {
            return false;
        }
        if self.secure && !url.scheme().eq_ignore_ascii_case("https") {
            return false;
        }
        true
    }

    /// Formats the cookie in `Set-Cookie` wire form matching OkHttp's `Cookie.toString()`.
    pub fn to_set_cookie_header(&self) -> String {
        let mut out = format!("{}={}", self.name, self.value);
        if self.expires_at_ms <= 0 {
            out.push_str("; expires=Thu, 01 Jan 1970 00:00:00 GMT");
        } else if self.expires_at_ms < MAX_COOKIE_EXPIRES_AT_MS {
            let sys = UNIX_EPOCH + Duration::from_millis(self.expires_at_ms as u64);
            out.push_str("; expires=");
            out.push_str(&httpdate::fmt_http_date(sys));
        }
        if !self.host_only {
            out.push_str("; domain=");
            out.push_str(&self.domain);
        }
        out.push_str("; path=");
        out.push_str(&self.path);
        if self.secure {
            out.push_str("; secure");
        }
        if self.http_only {
            out.push_str("; httponly");
        }
        out
    }
}

/// Encodes a cookie preserving host-only vs domain-wide scope explicitly:
/// - Host-only: `h\u{0001}<host>\u{0001}<raw>`
/// - Domain: `d\u{0001}<raw>`
pub fn encode_cookie(cookie: &SiteCookie) -> String {
    let raw = cookie.to_set_cookie_header();
    if cookie.host_only {
        format!("{HOST_ONLY_PREFIX}{}\u{0001}{raw}", cookie.domain)
    } else {
        format!("{DOMAIN_PREFIX}{raw}")
    }
}

/// Returns `true` when `raw` carries an explicit v1 host-only or domain scope marker.
pub fn looks_encoded(raw: &str) -> bool {
    raw.starts_with(HOST_ONLY_PREFIX) || raw.starts_with(DOMAIN_PREFIX)
}

/// Decodes an encoded cookie record using current wall-clock time for `Max-Age`.
pub fn decode_cookie(
    raw: &str,
    accepts_host: impl Fn(&str) -> bool,
    default_base_url: Option<&str>,
) -> Option<SiteCookie> {
    decode_cookie_at(raw, accepts_host, default_base_url, current_time_ms())
}

/// Decodes an encoded cookie record and validates its domain against `accepts_host`.
pub fn decode_cookie_at(
    raw: &str,
    accepts_host: impl Fn(&str) -> bool,
    default_base_url: Option<&str>,
    now_ms: i64,
) -> Option<SiteCookie> {
    if let Some(rest) = raw.strip_prefix(HOST_ONLY_PREFIX) {
        let (host_raw, header) = rest.split_once('\u{0001}')?;
        let host = normalize_host(host_raw);
        if host.is_empty() || !accepts_host(&host) {
            return None;
        }
        let url = Url::parse(&format!("https://{host}/")).ok()?;
        let cookie = parse_set_cookie(&url, header, now_ms)?;
        return (cookie.host_only && cookie.domain == host).then_some(cookie);
    }

    let (marked_domain, header) = match raw.strip_prefix(DOMAIN_PREFIX) {
        Some(rest) => (true, rest),
        None => (false, raw),
    };

    let domain_attr = header
        .split(';')
        .skip(1)
        .filter_map(|attr| {
            let (k, v) = attr.split_once('=')?;
            k.trim()
                .eq_ignore_ascii_case("domain")
                .then(|| normalize_host(v.trim().trim_start_matches('.')))
        })
        .last()
        .filter(|d| !d.is_empty());

    match domain_attr {
        None => {
            if marked_domain {
                return None;
            }
            let base = default_base_url.filter(|s| !s.trim().is_empty())?;
            let url = Url::parse(base).ok()?;
            let cookie = parse_set_cookie(&url, header, now_ms)?;
            cookie.host_only.then_some(cookie)
        }
        Some(domain) => {
            if !accepts_host(&domain) {
                return None;
            }
            let url = Url::parse(&format!("https://{domain}/")).ok()?;
            let cookie = parse_set_cookie(&url, header, now_ms)?;
            (!cookie.host_only && cookie.domain == domain).then_some(cookie)
        }
    }
}

/// Parses a single `Set-Cookie` header value relative to `url` per RFC 6265.
pub fn parse_set_cookie(url: &Url, header: &str, now_ms: i64) -> Option<SiteCookie> {
    let url_host = normalize_host(url.host_str()?);
    let mut parts = header.split(';');
    let pair = parts.next()?.trim();
    let (raw_name, raw_value) = pair.split_once('=')?;
    let name = raw_name.trim();
    if name.is_empty() {
        return None;
    }
    let value = raw_value.trim();

    let mut expires_at_ms = MAX_COOKIE_EXPIRES_AT_MS;
    let mut max_age_ms: Option<i64> = None;
    let mut domain_attr: Option<String> = None;
    let mut path_attr: Option<String> = None;
    let mut secure = false;
    let mut http_only = false;

    for raw_attr in parts {
        let attr = raw_attr.trim();
        if attr.is_empty() {
            continue;
        }
        match attr.split_once('=') {
            Some((k, v)) => {
                let key = k.trim();
                let val = v.trim();
                if key.eq_ignore_ascii_case("domain") {
                    let normalized = normalize_host(val.trim_start_matches('.'));
                    if !normalized.is_empty() {
                        domain_attr = Some(normalized);
                    }
                } else if key.eq_ignore_ascii_case("path") {
                    if val.starts_with('/') {
                        path_attr = Some(val.to_owned());
                    }
                } else if key.eq_ignore_ascii_case("expires") {
                    if let Ok(parsed) = httpdate::parse_http_date(val) {
                        expires_at_ms = parsed
                            .duration_since(UNIX_EPOCH)
                            .map(|d| d.as_millis().min(MAX_COOKIE_EXPIRES_AT_MS as u128) as i64)
                            .unwrap_or(0);
                    }
                } else if key.eq_ignore_ascii_case("max-age") {
                    if let Ok(secs) = val.parse::<i64>() {
                        max_age_ms = Some(if secs <= 0 {
                            0
                        } else {
                            now_ms
                                .saturating_add(secs.saturating_mul(1000))
                                .min(MAX_COOKIE_EXPIRES_AT_MS)
                        });
                    }
                }
            }
            None => {
                if attr.eq_ignore_ascii_case("secure") {
                    secure = true;
                } else if attr.eq_ignore_ascii_case("httponly") {
                    http_only = true;
                }
            }
        }
    }

    if let Some(ma) = max_age_ms {
        expires_at_ms = ma;
    }

    let (domain, host_only) = match domain_attr {
        Some(d) => {
            if !rfc6265_domain_match(&url_host, &d) {
                return None;
            }
            (d, false)
        }
        None => (url_host, true),
    };

    let path = path_attr.unwrap_or_else(|| default_cookie_path(url.path()));

    Some(SiteCookie {
        name: name.to_owned(),
        value: value.to_owned(),
        domain,
        path,
        host_only,
        secure,
        http_only,
        expires_at_ms,
    })
}

fn normalize_host(host: &str) -> String {
    host.trim().trim_end_matches('.').to_ascii_lowercase()
}

fn rfc6265_domain_match(host: &str, domain: &str) -> bool {
    if host == domain {
        return true;
    }
    if host.parse::<IpAddr>().is_ok() {
        return false;
    }
    host.len() > domain.len()
        && host.ends_with(domain)
        && host.as_bytes().get(host.len() - domain.len() - 1) == Some(&b'.')
}

fn rfc6265_path_match(request_path: &str, cookie_path: &str) -> bool {
    if request_path == cookie_path {
        return true;
    }
    request_path.starts_with(cookie_path)
        && (cookie_path.ends_with('/')
            || request_path.as_bytes().get(cookie_path.len()) == Some(&b'/'))
}

fn default_cookie_path(url_path: &str) -> String {
    if !url_path.starts_with('/') {
        return "/".to_owned();
    }
    match url_path.rfind('/') {
        Some(0) | None => "/".to_owned(),
        Some(idx) => url_path[..idx].to_owned(),
    }
}

fn host_matches_allowed(allowed_hosts: &[String], candidate: &str) -> bool {
    let norm = normalize_host(candidate);
    if norm.is_empty() {
        return false;
    }
    allowed_hosts.iter().any(|allowed| {
        let a = normalize_host(allowed);
        !a.is_empty() && rfc6265_domain_match(&norm, &a)
    })
}

/// Site-scoped cookie policy controlling domain isolation and default cookies.
#[derive(Debug, Clone)]
pub struct SiteCookiePolicy {
    pub site_id: String,
    /// Account bucket id (equal to `site_id` for standalone sites; shared for EH/EX).
    pub account_id: String,
    pub allowed_hosts: Vec<String>,
    /// Default cookies injected on matching HTTPS hosts (e.g., `nw=1` for E-Hentai/ExHentai).
    pub default_cookies: BTreeMap<String, String>,
    /// When `true`, `cf_clearance` is excluded from ordinary session cookie storage.
    pub manages_challenge: bool,
    pub default_base_url: Option<String>,
}

impl SiteCookiePolicy {
    pub fn new(site_id: impl Into<String>, allowed_hosts: Vec<String>) -> Self {
        let id = site_id.into();
        Self {
            account_id: id.clone(),
            site_id: id,
            allowed_hosts: allowed_hosts.into_iter().map(|h| normalize_host(&h)).collect(),
            default_cookies: BTreeMap::new(),
            manages_challenge: false,
            default_base_url: None,
        }
    }

    fn matches_host(&self, host: &str) -> bool {
        host_matches_allowed(&self.allowed_hosts, host)
    }

    fn is_challenge_clearance(&self, name: &str) -> bool {
        self.manages_challenge && name.eq_ignore_ascii_case(CHALLENGE_COOKIE_NAME)
    }
}

/// Captured account authentication epoch token used across the 3-checkpoint staleness guard.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AuthEpochToken {
    pub account_id: String,
    pub epoch: u64,
}

/// Tracks monotonically increasing `auth_epoch` per account bucket with 3 named checkpoints
/// matching v1 `SiteCookieEpochInterceptor` and `SiteCookiePersistence`.
#[derive(Debug, Default)]
pub struct AuthEpochTracker {
    epochs: Mutex<HashMap<String, u64>>,
}

impl AuthEpochTracker {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn current_epoch(&self, account_id: &str) -> u64 {
        let map = match self.epochs.lock() {
            Ok(g) => g,
            Err(p) => p.into_inner(),
        };
        map.get(account_id).copied().unwrap_or(0)
    }

    /// Atomically increments the account epoch and returns the new epoch.
    pub fn bump_epoch(&self, account_id: &str) -> u64 {
        let mut map = match self.epochs.lock() {
            Ok(g) => g,
            Err(p) => p.into_inner(),
        };
        let entry = map.entry(account_id.to_owned()).or_insert(0);
        *entry = entry.wrapping_add(1);
        *entry
    }

    /// Checkpoint 1: capture account epoch immediately before dispatching a request.
    pub fn before_request(&self, account_id: &str) -> AuthEpochToken {
        AuthEpochToken {
            account_id: account_id.to_owned(),
            epoch: self.current_epoch(account_id),
        }
    }

    /// Checkpoint 2: verify epoch before writing response `Set-Cookie` headers into the jar.
    pub fn before_cookie_writeback(&self, token: &AuthEpochToken) -> bool {
        self.current_epoch(&token.account_id) == token.epoch
    }

    /// Checkpoint 3: verify epoch before committing a session snapshot to encrypted storage.
    pub fn before_session_commit(&self, token: &AuthEpochToken) -> bool {
        self.current_epoch(&token.account_id) == token.epoch
    }
}

#[derive(Default)]
struct JarState {
    policies: HashMap<String, SiteCookiePolicy>,
    /// Partitioned strictly by `account_id`.
    buckets: HashMap<String, Vec<SiteCookie>>,
}

/// Domain-isolated, epoch-guarded cookie jar matching v1 `SiteCookieJar` / `SiteCookieCodec`.
pub struct SiteCookieJar {
    state: Mutex<JarState>,
    epochs: Arc<AuthEpochTracker>,
}

impl Default for SiteCookieJar {
    fn default() -> Self {
        Self::new(Arc::new(AuthEpochTracker::new()))
    }
}

impl SiteCookieJar {
    pub fn new(epochs: Arc<AuthEpochTracker>) -> Self {
        Self {
            state: Mutex::new(JarState::default()),
            epochs,
        }
    }

    pub fn epoch_tracker(&self) -> Arc<AuthEpochTracker> {
        Arc::clone(&self.epochs)
    }

    pub fn register_site(&self, policy: SiteCookiePolicy) {
        let mut guard = self.lock_state();
        guard.policies.insert(policy.site_id.clone(), policy);
    }

    /// Checkpoint 1 helper: captures the `AuthEpochToken` for `site_id`'s account bucket.
    pub fn begin_request(&self, site_id: &str) -> Option<AuthEpochToken> {
        let account_id = {
            let guard = self.lock_state();
            guard.policies.get(site_id)?.account_id.clone()
        };
        Some(self.epochs.before_request(&account_id))
    }

    /// Saves `Set-Cookie` headers from a response if the URL host belongs to `site_id` and
    /// `token` matches the current `auth_epoch`. Returns `false` if dropped (stale epoch,
    /// mismatched account, or unregistered site/host).
    pub fn save_from_response(
        &self,
        site_id: &str,
        url: &Url,
        set_cookie_headers: &[&str],
        token: &AuthEpochToken,
        now_ms: i64,
    ) -> bool {
        let Some(url_host) = url.host_str() else {
            return false;
        };

        let mut guard = self.lock_state();
        let Some(policy) = guard.policies.get(site_id).cloned() else {
            return false;
        };
        if !policy.matches_host(url_host) || token.account_id != policy.account_id {
            return false;
        }
        // Checkpoint 2: atomic epoch verification paired with bucket mutation lock.
        if !self.epochs.before_cookie_writeback(token) {
            return false;
        }
        if set_cookie_headers.is_empty() {
            return true;
        }

        let bucket = guard.buckets.entry(policy.account_id.clone()).or_default();
        bucket.retain(|c| c.expires_at_ms > now_ms);

        for raw in set_cookie_headers {
            let Some(cookie) = parse_set_cookie(url, raw, now_ms) else {
                continue;
            };
            if !policy.matches_host(&cookie.domain) || policy.is_challenge_clearance(&cookie.name) {
                continue;
            }
            if cookie.expires_at_ms <= now_ms {
                bucket.retain(|existing| !existing.same_identity(&cookie));
                continue;
            }
            bucket.retain(|existing| {
                !existing.same_identity(&cookie)
                    && (policy.matches_host(&existing.domain) || existing.name != cookie.name)
            });
            bucket.push(cookie);
        }
        true
    }

    /// Loads matching, non-expired cookies for `url`, injecting HTTPS `default_cookies`.
    /// Returns an empty list for unregistered sites/hosts or stale epoch tokens.
    pub fn load_for_request(
        &self,
        site_id: &str,
        url: &Url,
        token: &AuthEpochToken,
        now_ms: i64,
    ) -> Vec<SiteCookie> {
        let Some(url_host) = url.host_str() else {
            return Vec::new();
        };

        let guard = self.lock_state();
        let Some(policy) = guard.policies.get(site_id) else {
            return Vec::new();
        };
        if !policy.matches_host(url_host)
            || token.account_id != policy.account_id
            || !self.epochs.before_cookie_writeback(token)
        {
            return Vec::new();
        }

        let stored = guard
            .buckets
            .get(&policy.account_id)
            .map(Vec::as_slice)
            .unwrap_or(&[]);

        let mut matched: Vec<SiteCookie> = stored
            .iter()
            .filter(|c| {
                c.expires_at_ms > now_ms
                    && !policy.is_challenge_clearance(&c.name)
                    && policy.matches_host(&c.domain)
                    && c.matches_url(url)
            })
            .cloned()
            .collect();

        if !url.scheme().eq_ignore_ascii_case("https") || policy.default_cookies.is_empty() {
            return matched;
        }

        matched.retain(|c| !policy.default_cookies.contains_key(&c.name));
        let host = normalize_host(url_host);
        for (name, value) in &policy.default_cookies {
            if policy.is_challenge_clearance(name) {
                continue;
            }
            matched.push(SiteCookie {
                name: name.clone(),
                value: value.clone(),
                domain: host.clone(),
                path: "/".to_owned(),
                host_only: true,
                secure: true,
                http_only: false,
                expires_at_ms: MAX_COOKIE_EXPIRES_AT_MS,
            });
        }
        matched
    }

    /// Formats matching request cookies as a `Cookie` header value.
    pub fn cookie_header_for_request(
        &self,
        site_id: &str,
        url: &Url,
        token: &AuthEpochToken,
        now_ms: i64,
    ) -> Option<String> {
        let cookies = self.load_for_request(site_id, url, token, now_ms);
        if cookies.is_empty() {
            return None;
        }
        Some(
            cookies
                .into_iter()
                .map(|c| format!("{}={}", c.name, c.value))
                .collect::<Vec<_>>()
                .join("; "),
        )
    }

    /// Checkpoint 3: atomically commits a session cookie snapshot only if `token` is still current.
    /// Returns `Ok(false)` when dropped due to a stale epoch.
    pub fn commit_session_if_epoch(
        &self,
        site_id: &str,
        cookies: Vec<SiteCookie>,
        token: &AuthEpochToken,
        now_ms: i64,
    ) -> Result<bool, NetError> {
        let mut guard = self.lock_state();
        let policy = guard
            .policies
            .get(site_id)
            .cloned()
            .ok_or_else(|| NetError::Cookie(format!("Unknown site_id: {site_id}")))?;
        if token.account_id != policy.account_id || !self.epochs.before_session_commit(token) {
            return Ok(false);
        }
        for c in &cookies {
            if !policy.matches_host(&c.domain) {
                return Err(NetError::Cookie(format!(
                    "Cookie domain '{}' is outside site '{site_id}' hosts",
                    c.domain
                )));
            }
        }
        let active: Vec<SiteCookie> = cookies
            .into_iter()
            .filter(|c| c.expires_at_ms > now_ms && !policy.is_challenge_clearance(&c.name))
            .collect();
        guard.buckets.insert(policy.account_id, active);
        Ok(true)
    }

    /// Atomically replaces all cookies for `site_id`'s account bucket and bumps its auth epoch.
    pub fn replace_site_cookies(
        &self,
        site_id: &str,
        cookies: Vec<SiteCookie>,
        now_ms: i64,
    ) -> Result<u64, NetError> {
        let mut guard = self.lock_state();
        let policy = guard
            .policies
            .get(site_id)
            .cloned()
            .ok_or_else(|| NetError::Cookie(format!("Unknown site_id: {site_id}")))?;
        for c in &cookies {
            if !policy.matches_host(&c.domain) {
                return Err(NetError::Cookie(format!(
                    "Cookie domain '{}' is outside site '{site_id}' hosts",
                    c.domain
                )));
            }
        }
        let active: Vec<SiteCookie> = cookies
            .into_iter()
            .filter(|c| c.expires_at_ms > now_ms && !policy.is_challenge_clearance(&c.name))
            .collect();
        let account_id = policy.account_id.clone();
        guard.buckets.insert(account_id.clone(), active);
        Ok(self.epochs.bump_epoch(&account_id))
    }

    /// Clears ONLY `site_id`'s account bucket and bumps its auth epoch.
    pub fn clear_site(&self, site_id: &str) -> u64 {
        let mut guard = self.lock_state();
        let account_id = guard
            .policies
            .get(site_id)
            .map(|p| p.account_id.clone())
            .unwrap_or_else(|| site_id.to_owned());
        guard.buckets.remove(&account_id);
        self.epochs.bump_epoch(&account_id)
    }

    /// Serializes and encrypts `site_id`'s account cookie bucket via `OsVaultCipher`.
    pub fn save_encrypted(
        &self,
        site_id: &str,
        cipher: &dyn OsVaultCipher,
    ) -> Result<String, NetError> {
        let (account_id, encoded_blob) = {
            let guard = self.lock_state();
            let policy = guard
                .policies
                .get(site_id)
                .ok_or_else(|| NetError::Cookie(format!("Unknown site_id: {site_id}")))?;
            let lines = guard
                .buckets
                .get(&policy.account_id)
                .map(|list| {
                    list.iter()
                        .map(encode_cookie)
                        .collect::<Vec<_>>()
                        .join("\n")
                })
                .unwrap_or_default();
            (policy.account_id.clone(), lines)
        };
        let aad = session_aad(&account_id);
        let sealed = seal_utf8(cipher, &encoded_blob, &aad)?;
        Ok(sealed)
    }

    /// Decrypts and restores `site_id`'s account cookie bucket via `OsVaultCipher`.
    /// Validates every decoded cookie against the account's registered hosts.
    pub fn load_encrypted(
        &self,
        site_id: &str,
        sealed_b64: &str,
        cipher: &dyn OsVaultCipher,
        now_ms: i64,
    ) -> Result<usize, NetError> {
        let (policy, account_hosts) = {
            let guard = self.lock_state();
            let policy = guard
                .policies
                .get(site_id)
                .cloned()
                .ok_or_else(|| NetError::Cookie(format!("Unknown site_id: {site_id}")))?;
            let hosts: Vec<String> = guard
                .policies
                .values()
                .filter(|p| p.account_id == policy.account_id)
                .flat_map(|p| p.allowed_hosts.iter().cloned())
                .collect();
            (policy, hosts)
        };

        let aad = session_aad(&policy.account_id);
        let plaintext = open_utf8(cipher, sealed_b64, &aad)?;
        let default_base = policy.default_base_url.as_deref();

        let mut loaded = Vec::new();
        for line in plaintext.lines() {
            if line.trim().is_empty() {
                continue;
            }
            if let Some(cookie) = decode_cookie_at(
                line,
                |host| host_matches_allowed(&account_hosts, host),
                default_base,
                now_ms,
            ) {
                if cookie.expires_at_ms > now_ms && !policy.is_challenge_clearance(&cookie.name) {
                    loaded.push(cookie);
                }
            }
        }
        let count = loaded.len();

        let mut guard = self.lock_state();
        guard.buckets.insert(policy.account_id.clone(), loaded);
        self.epochs.bump_epoch(&policy.account_id);
        Ok(count)
    }

    fn lock_state(&self) -> std::sync::MutexGuard<'_, JarState> {
        match self.state.lock() {
            Ok(g) => g,
            Err(p) => p.into_inner(),
        }
    }
}
