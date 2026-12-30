use std::sync::{Arc, RwLock};
use std::time::Duration;

use bytes::Bytes;
use reqwest::header::{
    HeaderMap, HeaderName, HeaderValue, CONTENT_LENGTH, CONTENT_TYPE, LOCATION, REFERER,
};
use reqwest::redirect::Policy;
use reqwest::{Certificate, Client, Method, Proxy, Response};
use url::Url;

/// Runtime-updatable system HTTP proxy configuration (for Android `ConnectivityManager.getDefaultProxy()`
/// and Windows/VPN environments where env vars like `HTTPS_PROXY` are unset).
#[derive(Debug, Clone)]
pub struct DynamicProxyConfig {
    pub proxy_url: Url,
    pub bypass_hosts: Vec<String>,
}

pub(crate) fn is_proxy_domain(config: &RwLock<Option<DynamicProxyConfig>>, domain: &str) -> bool {
    config.read().is_ok_and(|proxy| {
        proxy
            .as_ref()
            .is_some_and(|p| p.proxy_url.domain() == Some(domain))
    })
}

/// Returns `true` when `host` matches any OS proxy bypass pattern (exact host, `*.domain` /
/// `*domain` suffix, `.domain` suffix, or IP prefix wildcard like `127.*` / `192.168.*`).
pub fn should_bypass_proxy(host: &str, patterns: &[String]) -> bool {
    let normalized = host.trim().trim_end_matches('.').to_ascii_lowercase();
    if normalized.is_empty() {
        return false;
    }
    patterns.iter().any(|raw| {
        let pat = raw.trim().to_ascii_lowercase();
        if pat.is_empty() {
            return false;
        }
        if let Some(prefix) = pat.strip_suffix('*') {
            return !prefix.is_empty() && normalized.starts_with(prefix);
        }
        if let Some(suffix) = pat.strip_prefix("*.") {
            return !suffix.is_empty()
                && (normalized == suffix || normalized.ends_with(&format!(".{suffix}")));
        }
        if let Some(suffix) = pat.strip_prefix('*') {
            return !suffix.is_empty() && normalized.ends_with(suffix);
        }
        if let Some(suffix) = pat.strip_prefix('.') {
            return !suffix.is_empty()
                && (normalized == suffix || normalized.ends_with(&format!(".{suffix}")));
        }
        normalized == pat
    })
}

use crate::dns::{Ipv4FirstResolver, MediaResolver};
use crate::error::NetError;

/// Embedded Let's Encrypt ISRG Root X1 certificate matching v1 `res/raw/isrg_root_x1.pem`.
pub const ISRG_ROOT_X1_PEM: &[u8] =
    include_bytes!("../../../../app/src/main/res/raw/isrg_root_x1.pem");

/// Default maximum redirect hops enforced by [`execute_with_redirect_guard`].
pub const DEFAULT_MAX_REDIRECTS: usize = 10;

/// Lowercased sensitive credential headers stripped on cross-host redirects and on
/// credential-stripped profiles, matching v1 `CrossHostCredentialGuardInterceptor`.
pub const CREDENTIAL_HEADERS: &[&str] = &[
    "authorization",
    "cookie",
    "proxy-authorization",
    "x-auth-token",
    "x-api-key",
    "x-access-token",
    "x-csrf-token",
];

/// Specialized HTTP client profiles matching v1 `RavenOkHttpPool` / `RavenOkHttpClientVariants`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum ClientProfile {
    Page,
    Api,
    Image,
    Media,
    Probe,
    Lan,
    ExternalApi,
    ExternalDownload,
}

/// Returns `true` for profiles that must NEVER carry site `Cookie` / `Authorization` headers.
pub fn is_credential_stripped_profile(profile: ClientProfile) -> bool {
    matches!(
        profile,
        ClientProfile::Image
            | ClientProfile::Media
            | ClientProfile::ExternalApi
            | ClientProfile::ExternalDownload
    )
}

/// Returns `true` when `name` is a credential header guarded by cross-host isolation.
pub fn is_credential_header(name: &str) -> bool {
    CREDENTIAL_HEADERS
        .iter()
        .any(|h| h.eq_ignore_ascii_case(name))
}

/// Removes all sensitive credential headers when `profile` is credential-stripped.
/// Returns `true` if at least one header was removed.
pub fn sanitize_headers_for_profile(profile: ClientProfile, headers: &mut HeaderMap) -> bool {
    if !is_credential_stripped_profile(profile) {
        return false;
    }
    strip_credential_headers(headers)
}

/// Removes all headers listed in [`CREDENTIAL_HEADERS`]. Returns `true` if any were removed.
pub fn strip_credential_headers(headers: &mut HeaderMap) -> bool {
    let mut removed = false;
    for &name in CREDENTIAL_HEADERS {
        if let Ok(header_name) = HeaderName::from_bytes(name.as_bytes()) {
            while headers.remove(&header_name).is_some() {
                removed = true;
            }
        }
    }
    removed
}

/// Returns `true` when two URLs share identical scheme, host (case-insensitive), and effective port.
pub fn same_origin(first: &Url, second: &Url) -> bool {
    first.scheme().eq_ignore_ascii_case(second.scheme())
        && normalized_host(first) == normalized_host(second)
        && first.port_or_known_default() == second.port_or_known_default()
}

fn normalized_host(url: &Url) -> Option<String> {
    url.host_str()
        .map(|h| h.trim_end_matches('.').to_ascii_lowercase())
}

/// Strips sensitive credential headers when redirecting across origins (or downgrading scheme).
/// Returns `true` if headers were removed.
pub fn strip_sensitive_headers_on_cross_host_redirect(
    origin_url: &Url,
    target_url: &Url,
    headers: &mut HeaderMap,
) -> bool {
    if same_origin(origin_url, target_url) {
        return false;
    }
    strip_credential_headers(headers)
}

/// Variant of [`strip_sensitive_headers_on_cross_host_redirect`] that allows keeping credentials
/// across explicitly listed hosts of the same account (e.g., aliased domains) as long as the
/// target remains on HTTPS.
pub fn strip_sensitive_headers_with_allowed_hosts(
    origin_url: &Url,
    target_url: &Url,
    headers: &mut HeaderMap,
    allowed_hosts: &[&str],
) -> bool {
    if same_origin(origin_url, target_url) {
        return false;
    }
    if origin_url.scheme().eq_ignore_ascii_case("https")
        && !target_url.scheme().eq_ignore_ascii_case("https")
    {
        return strip_credential_headers(headers);
    }
    let Some(target_host) = normalized_host(target_url) else {
        return strip_credential_headers(headers);
    };
    let origin_allowed = normalized_host(origin_url)
        .map(|h| host_in_list(&h, allowed_hosts))
        .unwrap_or(false);
    let target_allowed = host_in_list(&target_host, allowed_hosts);
    if origin_allowed && target_allowed {
        return false;
    }
    strip_credential_headers(headers)
}

fn host_in_list(host: &str, allowed: &[&str]) -> bool {
    allowed.iter().any(|entry| {
        let norm = entry.trim().trim_end_matches('.').to_ascii_lowercase();
        !norm.is_empty() && (host == norm || host.ends_with(&format!(".{norm}")))
    })
}

/// Mirrors v1 `imageRefererForTarget`: strips userinfo and fragment, and collapses path/query to
/// `/` when loading cross-origin so page query strings never leak to CDNs.
pub fn image_referer_for_target(referer: &str, target: &Url) -> Option<String> {
    let mut page = Url::parse(referer).ok()?;
    let _ = page.set_username("");
    let _ = page.set_password(None);
    page.set_fragment(None);
    if !same_origin(&page, target) {
        page.set_path("/");
        page.set_query(None);
    }
    Some(page.to_string())
}

struct ProfileConfig {
    connect_timeout: Duration,
    read_timeout: Duration,
    call_timeout: Option<Duration>,
    follow_redirects: bool,
    no_proxy: bool,
}

fn profile_config(profile: ClientProfile) -> ProfileConfig {
    match profile {
        ClientProfile::Page => ProfileConfig {
            connect_timeout: Duration::from_secs(10),
            read_timeout: Duration::from_secs(15),
            call_timeout: Some(Duration::from_secs(30)),
            follow_redirects: true,
            no_proxy: false,
        },
        ClientProfile::Api => ProfileConfig {
            connect_timeout: Duration::from_secs(10),
            read_timeout: Duration::from_secs(15),
            call_timeout: Some(Duration::from_secs(30)),
            follow_redirects: true,
            no_proxy: false,
        },
        ClientProfile::Image => ProfileConfig {
            connect_timeout: Duration::from_secs(5),
            read_timeout: Duration::from_secs(30),
            call_timeout: None,
            follow_redirects: true,
            no_proxy: false,
        },
        ClientProfile::Media => ProfileConfig {
            connect_timeout: Duration::from_secs(5),
            read_timeout: Duration::from_secs(30),
            call_timeout: None,
            follow_redirects: true,
            no_proxy: false,
        },
        ClientProfile::Probe => ProfileConfig {
            connect_timeout: Duration::from_secs(3),
            read_timeout: Duration::from_secs(4),
            call_timeout: Some(Duration::from_secs(5)),
            follow_redirects: false,
            no_proxy: false,
        },
        ClientProfile::Lan => ProfileConfig {
            connect_timeout: Duration::from_secs(3),
            read_timeout: Duration::from_secs(5),
            call_timeout: Some(Duration::from_secs(8)),
            follow_redirects: false,
            no_proxy: true,
        },
        ClientProfile::ExternalApi => ProfileConfig {
            connect_timeout: Duration::from_secs(5),
            read_timeout: Duration::from_secs(15),
            call_timeout: Some(Duration::from_secs(25)),
            follow_redirects: true,
            no_proxy: false,
        },
        ClientProfile::ExternalDownload => ProfileConfig {
            connect_timeout: Duration::from_secs(5),
            read_timeout: Duration::from_secs(30),
            call_timeout: None,
            follow_redirects: true,
            no_proxy: false,
        },
    }
}

fn build_client<R: reqwest::dns::Resolve + 'static>(
    cfg: ProfileConfig,
    isrg_cert: &Certificate,
    resolver: Arc<R>,
    dynamic_proxy: Arc<RwLock<Option<DynamicProxyConfig>>>,
    force_no_redirect: bool,
) -> Result<Client, NetError> {
    client_builder(cfg, isrg_cert, resolver, dynamic_proxy, force_no_redirect)
        .build()
        .map_err(|err| NetError::ClientBuild(err.to_string()))
}

fn client_builder<R: reqwest::dns::Resolve + 'static>(
    cfg: ProfileConfig,
    isrg_cert: &Certificate,
    resolver: Arc<R>,
    dynamic_proxy: Arc<RwLock<Option<DynamicProxyConfig>>>,
    force_no_redirect: bool,
) -> reqwest::ClientBuilder {
    let mut builder = Client::builder()
        .add_root_certificate(isrg_cert.clone())
        .dns_resolver(resolver)
        .connect_timeout(cfg.connect_timeout)
        .read_timeout(cfg.read_timeout)
        .redirect(if cfg.follow_redirects && !force_no_redirect {
            Policy::limited(DEFAULT_MAX_REDIRECTS)
        } else {
            Policy::none()
        });

    if let Some(total) = cfg.call_timeout {
        builder = builder.timeout(total);
    }
    if cfg.no_proxy {
        builder = builder.no_proxy();
    } else {
        builder = builder.proxy(Proxy::custom(move |url| {
            let guard = dynamic_proxy.read().ok()?;
            let proxy_cfg = guard.as_ref()?;
            let host = url.host_str().unwrap_or_default();
            if should_bypass_proxy(host, &proxy_cfg.bypass_hosts) {
                return None;
            }
            Some(proxy_cfg.proxy_url.clone())
        }));
    }

    builder
}

/// Pre-built pool of specialized `reqwest::Client` instances matching v1 `RavenOkHttpPool`.
///
/// Built once and reused across requests (never builds a client per request).
/// Note: `reqwest`'s built-in `cookies` feature is intentionally disabled in the workspace, so
/// cookie management is strictly owned by [`crate::cookie_jar::SiteCookieJar`].
#[derive(Clone)]
pub struct RavenHttpPool {
    dynamic_proxy: Arc<RwLock<Option<DynamicProxyConfig>>>,
    page: Client,
    api: Client,
    image: Client,
    media: Client,
    probe: Client,
    lan: Client,
    external_api: Client,
    external_download: Client,
    page_no_redirect: Client,
    api_no_redirect: Client,
    image_no_redirect: Client,
    media_identity: Client,
    media_no_redirect: Client,
    external_api_no_redirect: Client,
    external_download_no_redirect: Client,
}

impl RavenHttpPool {
    /// Builds all specialized client variants with embedded ISRG Root X1, IPv4-first DNS,
    /// dynamic system proxy support (except `Lan` which uses `no_proxy()`), and profile timeouts.
    pub fn new() -> Result<Self, NetError> {
        let isrg_cert = Certificate::from_pem(ISRG_ROOT_X1_PEM)
            .map_err(|err| NetError::Tls(format!("Failed to parse ISRG Root X1 PEM: {err}")))?;
        let resolver = Arc::new(Ipv4FirstResolver);
        let dynamic_proxy = Arc::new(RwLock::new(None));
        let media_resolver = Arc::new(MediaResolver(Arc::clone(&dynamic_proxy)));

        Ok(Self {
            page: build_client(profile_config(ClientProfile::Page), &isrg_cert, Arc::clone(&resolver), Arc::clone(&dynamic_proxy), false)?,
            api: build_client(profile_config(ClientProfile::Api), &isrg_cert, Arc::clone(&resolver), Arc::clone(&dynamic_proxy), false)?,
            image: build_client(profile_config(ClientProfile::Image), &isrg_cert, Arc::clone(&resolver), Arc::clone(&dynamic_proxy), false)?,
            media: build_client(profile_config(ClientProfile::Media), &isrg_cert, Arc::clone(&media_resolver), Arc::clone(&dynamic_proxy), false)?,
            probe: build_client(profile_config(ClientProfile::Probe), &isrg_cert, Arc::clone(&resolver), Arc::clone(&dynamic_proxy), true)?,
            lan: build_client(profile_config(ClientProfile::Lan), &isrg_cert, Arc::clone(&resolver), Arc::clone(&dynamic_proxy), true)?,
            external_api: build_client(profile_config(ClientProfile::ExternalApi), &isrg_cert, Arc::clone(&resolver), Arc::clone(&dynamic_proxy), false)?,
            external_download: build_client(profile_config(ClientProfile::ExternalDownload), &isrg_cert, Arc::clone(&resolver), Arc::clone(&dynamic_proxy), false)?,
            page_no_redirect: build_client(profile_config(ClientProfile::Page), &isrg_cert, Arc::clone(&resolver), Arc::clone(&dynamic_proxy), true)?,
            api_no_redirect: build_client(profile_config(ClientProfile::Api), &isrg_cert, Arc::clone(&resolver), Arc::clone(&dynamic_proxy), true)?,
            image_no_redirect: build_client(profile_config(ClientProfile::Image), &isrg_cert, Arc::clone(&resolver), Arc::clone(&dynamic_proxy), true)?,
            // A byte range and its strong validator refer to the wire representation.
            // Keep unexpected encodings visible so a download can refuse the response.
            media_identity: client_builder(
                profile_config(ClientProfile::Media),
                &isrg_cert,
                Arc::clone(&media_resolver),
                Arc::clone(&dynamic_proxy),
                true,
            )
            .no_gzip()
            .no_brotli()
            .no_deflate()
            .no_zstd()
            .build()
            .map_err(|err| NetError::ClientBuild(err.to_string()))?,
            media_no_redirect: build_client(profile_config(ClientProfile::Media), &isrg_cert, media_resolver, Arc::clone(&dynamic_proxy), true)?,
            external_api_no_redirect: build_client(profile_config(ClientProfile::ExternalApi), &isrg_cert, Arc::clone(&resolver), Arc::clone(&dynamic_proxy), true)?,
            external_download_no_redirect: build_client(profile_config(ClientProfile::ExternalDownload), &isrg_cert, Arc::clone(&resolver), Arc::clone(&dynamic_proxy), true)?,
            dynamic_proxy,
        })
    }

    /// Updates or clears the runtime OS proxy applied to all non-LAN clients without rebuilding them.
    pub fn set_system_proxy(
        &self,
        proxy_url: Option<&str>,
        bypass_hosts: Vec<String>,
    ) -> Result<(), NetError> {
        let next = match proxy_url.map(str::trim).filter(|s| !s.is_empty()) {
            Some(raw) => {
                let parsed = Url::parse(raw)
                    .map_err(|err| NetError::ClientBuild(format!("Invalid proxy URL '{raw}': {err}")))?;
                Some(DynamicProxyConfig {
                    proxy_url: parsed,
                    bypass_hosts,
                })
            }
            None => None,
        };
        let mut guard = self
            .dynamic_proxy
            .write()
            .map_err(|_| NetError::ClientBuild("Dynamic proxy lock poisoned".to_owned()))?;
        *guard = next;
        Ok(())
    }

    /// Returns the shared pre-built client for `profile`.
    pub fn client(&self, profile: ClientProfile) -> &Client {
        match profile {
            ClientProfile::Page => &self.page,
            ClientProfile::Api => &self.api,
            ClientProfile::Image => &self.image,
            ClientProfile::Media => &self.media,
            ClientProfile::Probe => &self.probe,
            ClientProfile::Lan => &self.lan,
            ClientProfile::ExternalApi => &self.external_api,
            ClientProfile::ExternalDownload => &self.external_download,
        }
    }

    /// Returns the shared pre-built no-redirect variant for `profile` (for manual redirect guards).
    pub fn no_redirect_client(&self, profile: ClientProfile) -> &Client {
        match profile {
            ClientProfile::Page => &self.page_no_redirect,
            ClientProfile::Api => &self.api_no_redirect,
            ClientProfile::Image => &self.image_no_redirect,
            ClientProfile::Media => &self.media_no_redirect,
            ClientProfile::Probe => &self.probe,
            ClientProfile::Lan => &self.lan,
            ClientProfile::ExternalApi => &self.external_api_no_redirect,
            ClientProfile::ExternalDownload => &self.external_download_no_redirect,
        }
    }
}

/// Executes an HTTP request with manual redirect following, enforcing profile-level credential
/// stripping and cross-origin sensitive-header stripping on every redirect hop.
pub async fn execute_with_redirect_guard(
    pool: &RavenHttpPool,
    profile: ClientProfile,
    method: Method,
    url: &Url,
    headers: HeaderMap,
    body: Option<Bytes>,
    max_redirects: usize,
) -> Result<Response, NetError> {
    execute_with_redirect_policy(pool, profile, method, url, headers, body, max_redirects, |_| true).await
}

/// Check the destination before the first request and before each redirect is sent.
pub async fn execute_with_redirect_policy(
    pool: &RavenHttpPool,
    profile: ClientProfile,
    method: Method,
    url: &Url,
    mut headers: HeaderMap,
    body: Option<Bytes>,
    max_redirects: usize,
    allow: impl Fn(&Url) -> bool,
) -> Result<Response, NetError> {
    sanitize_headers_for_profile(profile, &mut headers);

    let client = if profile == ClientProfile::Media
        && headers
            .get(reqwest::header::ACCEPT_ENCODING)
            .is_some_and(|v| v == "identity")
    {
        &pool.media_identity
    } else {
        pool.no_redirect_client(profile)
    };
    let origin_url = url.clone();
    let mut current_url = url.clone();
    let mut current_method = method;
    let mut current_body = body;
    let mut redirects_followed = 0usize;

    loop {
        // Only the configured proxy may use its own DNS exception. A bypass rule
        // must not turn that name into a direct media destination on any hop.
        let targets_proxy = profile == ClientProfile::Media
            && current_url.domain().is_some_and(|host| is_proxy_domain(&pool.dynamic_proxy, host));
        if targets_proxy || !allow(&current_url) {
            return Err(NetError::CredentialViolation("Download destination denied".into()));
        }
        let mut req = client
            .request(current_method.clone(), current_url.clone())
            .headers(headers.clone());
        if let Some(ref payload) = current_body {
            req = req.body(payload.clone());
        }

        let response = req.send().await?;
        let status = response.status().as_u16();
        if !matches!(status, 301 | 302 | 303 | 307 | 308) {
            return Ok(response);
        }

        if redirects_followed >= max_redirects {
            return Err(NetError::RedirectLimitExceeded {
                max_redirects,
                last_url: current_url.to_string(),
            });
        }

        let location = response
            .headers()
            .get(LOCATION)
            .and_then(|v| v.to_str().ok())
            .ok_or_else(|| NetError::RedirectMissingLocation {
                status,
                url: current_url.to_string(),
            })?;

        let next_url = current_url.join(location)?;
        if !matches!(next_url.scheme(), "http" | "https") {
            return Err(NetError::CredentialViolation(format!(
                "Disallowed redirect scheme: {}",
                next_url.scheme()
            )));
        }

        // Strip credentials once leaving the original origin or crossing hops.
        if !same_origin(&origin_url, &next_url) || !same_origin(&current_url, &next_url) {
            strip_sensitive_headers_on_cross_host_redirect(&origin_url, &next_url, &mut headers);
            strip_sensitive_headers_on_cross_host_redirect(&current_url, &next_url, &mut headers);
            if profile == ClientProfile::Image {
                let existing_referer = headers
                    .get(REFERER)
                    .and_then(|v| v.to_str().ok())
                    .map(str::to_owned);
                if let Some(existing) = existing_referer {
                    if let Some(safe) = image_referer_for_target(&existing, &next_url) {
                        if let Ok(val) = HeaderValue::from_str(&safe) {
                            headers.insert(REFERER, val);
                        }
                    } else {
                        headers.remove(REFERER);
                    }
                }
            }
        }

        match status {
            303 => {
                if current_method != Method::GET && current_method != Method::HEAD {
                    current_method = Method::GET;
                    current_body = None;
                    headers.remove(CONTENT_LENGTH);
                    headers.remove(CONTENT_TYPE);
                }
            }
            301 | 302 => {
                if current_method == Method::POST {
                    current_method = Method::GET;
                    current_body = None;
                    headers.remove(CONTENT_LENGTH);
                    headers.remove(CONTENT_TYPE);
                }
            }
            _ => {}
        }

        current_url = next_url;
        redirects_followed += 1;
    }
}

#[cfg(test)]
mod proxy_tests {
    use super::*;

    #[test]
    fn should_bypass_proxy_matches_exact_wildcard_and_ip_prefixes() {
        let patterns = vec![
            "localhost".to_owned(),
            "*.local".to_owned(),
            "*zhihu.com".to_owned(),
            "127.*".to_owned(),
            "192.168.*".to_owned(),
            ".internal.lan".to_owned(),
        ];
        assert!(should_bypass_proxy("localhost", &patterns));
        assert!(should_bypass_proxy("my-nas.local", &patterns));
        assert!(should_bypass_proxy("www.zhihu.com", &patterns));
        assert!(should_bypass_proxy("zhihu.com", &patterns));
        assert!(should_bypass_proxy("127.0.0.1", &patterns));
        assert!(should_bypass_proxy("192.168.1.20", &patterns));
        assert!(should_bypass_proxy("api.internal.lan", &patterns));
        assert!(!should_bypass_proxy("4kup.net", &patterns));
        assert!(!should_bypass_proxy("api.asmr-200.com", &patterns));
    }

    #[test]
    fn set_system_proxy_accepts_clears_and_rejects_invalid_url() {
        let pool = RavenHttpPool::new().expect("pool");
        pool.set_system_proxy(Some("http://127.0.0.1:7890"), vec!["localhost".to_owned()])
            .expect("set valid proxy");
        pool.set_system_proxy(None, Vec::new()).expect("clear proxy");
        assert!(pool.set_system_proxy(Some("not-a-valid-url"), Vec::new()).is_err());
    }
}
