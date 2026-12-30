//! TLS intermediate-chain caching and bounded AIA (`caIssuers`) fetching.
//!
//! Some servers (e.g. nginx serving Let's Encrypt Gen-Y leaf certs without bundling the
//! intermediate chain) send only their end-entity certificate. `rustls`'s
//! `WebPkiServerVerifier` does not cache intermediates or chase AIA URLs, so handshakes
//! fail with `UnknownIssuer`.
//!
//! This module keeps verification strictly intact: cached and fetched certificates are
//! untrusted path-building hints only. Every chain must still verify cryptographically
//! through `WebPkiServerVerifier` against the caller's `RootCertStore`.

use super::https::Failure;
use base64::Engine as _;
use reqwest::{Client, Url};
use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use rustls::client::WebPkiServerVerifier;
use rustls::pki_types::{CertificateDer, ServerName, UnixTime};
use rustls::{
    CertificateError, ClientConfig, DigitallySignedStruct, Error as RustlsError, RootCertStore,
    SignatureScheme,
};
use std::collections::{HashMap, VecDeque};
use std::net::{IpAddr, SocketAddr};
use std::sync::{Arc, LazyLock, Mutex, RwLock};
use std::time::{Duration, Instant};

const MAX_CACHED_INTERMEDIATES: usize = 64;
const MAX_CERT_BYTES: usize = 16 * 1024;
const MAX_AIA_HINTS: usize = 32;
const MAX_AIA_URLS_PER_CERT: usize = 4;
const MAX_AIA_URL_LEN: usize = 512;
const MAX_AIA_HOPS: usize = 4;
const MAX_FETCHED_URLS: usize = 128;
const MAX_FAILED_URLS: usize = 64;
const AIA_FAILED_TTL: Duration = Duration::from_secs(5 * 60);
const AIA_TIMEOUT_MS: u64 = 3_000;

/// OID `1.3.6.1.5.5.7.1.1` (id-pe-authorityInfoAccess).
const OID_AIA: &[u8] = &[0x2b, 0x06, 0x01, 0x05, 0x05, 0x07, 0x01, 0x01];
/// OID `1.3.6.1.5.5.7.48.2` (id-ad-caIssuers).
const OID_CA_ISSUERS: &[u8] = &[0x2b, 0x06, 0x01, 0x05, 0x05, 0x07, 0x30, 0x02];

static INTERMEDIATE_CACHE: LazyLock<RwLock<VecDeque<CertificateDer<'static>>>> =
    LazyLock::new(|| RwLock::new(VecDeque::new()));

type AiaHintQueue = VecDeque<(String, Vec<String>)>;

static AIA_HINTS: LazyLock<Mutex<AiaHintQueue>> = LazyLock::new(|| Mutex::new(VecDeque::new()));

static AIA_FETCH_LOCK: LazyLock<tokio::sync::Mutex<()>> =
    LazyLock::new(|| tokio::sync::Mutex::new(()));

static AIA_FETCHED_URLS: LazyLock<Mutex<VecDeque<String>>> =
    LazyLock::new(|| Mutex::new(VecDeque::new()));

static AIA_FAILED_URLS: LazyLock<Mutex<HashMap<String, Instant>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));

fn record_intermediates(certs: &[CertificateDer<'_>]) {
    if certs.is_empty() {
        return;
    }
    let mut cache = INTERMEDIATE_CACHE
        .write()
        .unwrap_or_else(|p| p.into_inner());
    for cert in certs {
        let raw = cert.as_ref();
        if raw.is_empty() || raw.len() > MAX_CERT_BYTES {
            continue;
        }
        if cache.iter().any(|existing| existing.as_ref() == raw) {
            continue;
        }
        while cache.len() >= MAX_CACHED_INTERMEDIATES {
            cache.pop_front();
        }
        cache.push_back(CertificateDer::from(raw.to_vec()));
    }
}

fn cached_intermediates() -> Vec<CertificateDer<'static>> {
    let cache = INTERMEDIATE_CACHE.read().unwrap_or_else(|p| p.into_inner());
    cache.iter().cloned().collect()
}

fn record_aia_urls(host: &str, urls: Vec<String>) {
    if host.is_empty() || urls.is_empty() {
        return;
    }
    let key = host.to_ascii_lowercase();
    let mut hints = AIA_HINTS.lock().unwrap_or_else(|p| p.into_inner());
    hints.retain(|(existing, _)| existing != &key);
    while hints.len() >= MAX_AIA_HINTS {
        hints.pop_front();
    }
    hints.push_back((key, urls));
}

pub(super) fn take_aia_urls(host: &str) -> Vec<String> {
    let key = host.to_ascii_lowercase();
    let mut hints = AIA_HINTS.lock().unwrap_or_else(|p| p.into_inner());
    let Some(pos) = hints.iter().position(|(existing, _)| existing == &key) else {
        return Vec::new();
    };
    hints.remove(pos).map(|(_, urls)| urls).unwrap_or_default()
}

fn is_url_fetched(url: &str) -> bool {
    let fetched = AIA_FETCHED_URLS.lock().unwrap_or_else(|p| p.into_inner());
    fetched.iter().any(|u| u == url)
}

fn mark_url_fetched(url: &str) {
    let mut fetched = AIA_FETCHED_URLS.lock().unwrap_or_else(|p| p.into_inner());
    if fetched.iter().any(|u| u == url) {
        return;
    }
    while fetched.len() >= MAX_FETCHED_URLS {
        fetched.pop_front();
    }
    fetched.push_back(url.to_owned());
}

fn is_url_recently_failed(url: &str, now: Instant) -> bool {
    let mut failed = AIA_FAILED_URLS.lock().unwrap_or_else(|p| p.into_inner());
    failed.retain(|_, until| *until > now);
    failed.get(url).is_some_and(|until| *until > now)
}

fn mark_url_failed(url: &str, now: Instant) {
    let mut failed = AIA_FAILED_URLS.lock().unwrap_or_else(|p| p.into_inner());
    failed.retain(|_, until| *until > now);
    if failed.len() >= MAX_FAILED_URLS && !failed.contains_key(url) {
        if let Some(oldest) = failed
            .iter()
            .min_by_key(|(_, until)| *until)
            .map(|(k, _)| k.clone())
        {
            failed.remove(&oldest);
        }
    }
    failed.insert(url.to_owned(), now + AIA_FAILED_TTL);
}

#[derive(Debug)]
pub(super) struct ChainHealingVerifier {
    inner: Arc<WebPkiServerVerifier>,
}

impl ChainHealingVerifier {
    pub(super) fn new(inner: Arc<WebPkiServerVerifier>) -> Self {
        Self { inner }
    }
}

impl ServerCertVerifier for ChainHealingVerifier {
    fn verify_server_cert(
        &self,
        end_entity: &CertificateDer<'_>,
        intermediates: &[CertificateDer<'_>],
        server_name: &ServerName<'_>,
        ocsp_response: &[u8],
        now: UnixTime,
    ) -> Result<ServerCertVerified, RustlsError> {
        match self.inner.verify_server_cert(
            end_entity,
            intermediates,
            server_name,
            ocsp_response,
            now,
        ) {
            Ok(verified) => {
                if !intermediates.is_empty() {
                    record_intermediates(intermediates);
                }
                Ok(verified)
            }
            Err(orig_err @ RustlsError::InvalidCertificate(CertificateError::UnknownIssuer)) => {
                let extra = cached_intermediates();
                if !extra.is_empty() {
                    let mut merged: Vec<CertificateDer<'_>> =
                        Vec::with_capacity(intermediates.len() + extra.len());
                    merged.extend_from_slice(intermediates);
                    for candidate in &extra {
                        if !intermediates
                            .iter()
                            .any(|existing| existing.as_ref() == candidate.as_ref())
                        {
                            merged.push(candidate.as_ref().into());
                        }
                    }
                    if let Ok(verified) = self.inner.verify_server_cert(
                        end_entity,
                        &merged,
                        server_name,
                        ocsp_response,
                        now,
                    ) {
                        return Ok(verified);
                    }
                }
                if let ServerName::DnsName(dns) = server_name {
                    let mut urls = Vec::new();
                    for url in extract_ca_issuers_urls(end_entity.as_ref()) {
                        if !urls.contains(&url) && urls.len() < MAX_AIA_URLS_PER_CERT {
                            urls.push(url);
                        }
                    }
                    for inter in intermediates {
                        if urls.len() >= MAX_AIA_URLS_PER_CERT {
                            break;
                        }
                        for url in extract_ca_issuers_urls(inter.as_ref()) {
                            if !urls.contains(&url) && urls.len() < MAX_AIA_URLS_PER_CERT {
                                urls.push(url);
                            }
                        }
                    }
                    if !urls.is_empty() {
                        record_aia_urls(dns.as_ref(), urls);
                    }
                }
                Err(orig_err)
            }
            Err(err) => Err(err),
        }
    }

    fn verify_tls12_signature(
        &self,
        message: &[u8],
        cert: &CertificateDer<'_>,
        dss: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, RustlsError> {
        self.inner.verify_tls12_signature(message, cert, dss)
    }

    fn verify_tls13_signature(
        &self,
        message: &[u8],
        cert: &CertificateDer<'_>,
        dss: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, RustlsError> {
        self.inner.verify_tls13_signature(message, cert, dss)
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        self.inner.supported_verify_schemes()
    }
}

/// Build a `rustls::ClientConfig` backed by `ChainHealingVerifier` and the given trust anchors.
/// Fails with `Failure::Setup` if no valid root certificates are supplied.
#[allow(deprecated)]
pub(super) fn build_client_config(
    raw_roots: &[Vec<u8>],
    alpn: &[&[u8]],
) -> Result<ClientConfig, Failure> {
    let mut store = RootCertStore::empty();
    let mut added = 0usize;
    for der in raw_roots {
        if store.add(CertificateDer::from(der.as_slice())).is_ok() {
            added += 1;
        }
    }
    if added == 0 {
        return Err(Failure::Setup);
    }
    let provider = Arc::new(rustls::crypto::ring::default_provider());
    let inner = WebPkiServerVerifier::builder_with_provider(Arc::new(store), provider.clone())
        .build()
        .map_err(|_| Failure::Setup)?;
    let verifier = Arc::new(ChainHealingVerifier::new(inner));
    let mut config = ClientConfig::builder_with_provider(provider)
        .with_safe_default_protocol_versions()
        .map_err(|_| Failure::Setup)?
        .dangerous()
        .with_custom_certificate_verifier(verifier)
        .with_no_client_auth();
    config.alpn_protocols = alpn.iter().map(|p| (*p).to_vec()).collect();
    Ok(config)
}

/// Fetch missing intermediate certificates referenced by `http://` AIA `caIssuers` URLs.
///
/// Returns `true` if at least one intermediate was fetched into `INTERMEDIATE_CACHE`
/// (or all initial URLs were already fetched and cached), signaling the caller may retry
/// the TLS handshake once.
pub(super) async fn fetch_aia_intermediates(
    initial_urls: Vec<String>,
    proxy: Option<SocketAddr>,
    connect_ms: u64,
    deadline: Option<Instant>,
) -> bool {
    if initial_urls.is_empty() {
        return false;
    }
    let _guard = AIA_FETCH_LOCK.lock().await;
    let has_cached = !INTERMEDIATE_CACHE
        .read()
        .unwrap_or_else(|p| p.into_inner())
        .is_empty();
    if has_cached && initial_urls.iter().all(|u| is_url_fetched(u)) {
        return true;
    }

    let mut queue: VecDeque<String> = initial_urls.into_iter().collect();
    let mut fetched_any = false;
    let mut hops = 0usize;
    let base_timeout = Duration::from_millis(connect_ms.clamp(1, AIA_TIMEOUT_MS));

    while let Some(raw_url) = queue.pop_front() {
        if hops >= MAX_AIA_HOPS {
            break;
        }
        let now = Instant::now();
        if let Some(dl) = deadline {
            if now >= dl {
                break;
            }
        }
        if is_url_fetched(&raw_url) {
            continue;
        }
        if is_url_recently_failed(&raw_url, now) {
            continue;
        }
        let Ok(url) = validate_aia_url(&raw_url) else {
            mark_url_failed(&raw_url, now);
            continue;
        };
        let Some(host) = url.host_str() else {
            mark_url_failed(&raw_url, now);
            continue;
        };
        let host_clean = strip_ipv6_brackets(host);
        let port = url.port_or_known_default().unwrap_or(80);

        let hop_timeout = match deadline {
            Some(dl) => base_timeout.min(dl.saturating_duration_since(now)),
            None => base_timeout,
        };
        if hop_timeout.is_zero() {
            break;
        }

        let mut builder = Client::builder()
            .no_proxy()
            .redirect(reqwest::redirect::Policy::none())
            .retry(reqwest::retry::never())
            .connect_timeout(hop_timeout);

        if let Some(ep) = proxy {
            let Ok(p) = reqwest::Proxy::http(format!("http://{ep}")) else {
                mark_url_failed(&raw_url, now);
                continue;
            };
            builder = builder.proxy(p);
        } else if let Ok(ip) = host_clean.parse::<IpAddr>() {
            if !super::transport_v2::is_public_ip(ip) {
                mark_url_failed(&raw_url, now);
                continue;
            }
        } else {
            let resolved =
                tokio::time::timeout(hop_timeout, tokio::net::lookup_host((host_clean, port)))
                    .await;
            let public_addrs: Vec<SocketAddr> = match resolved {
                Ok(Ok(addrs)) => addrs
                    .filter(|a| super::transport_v2::is_public_ip(a.ip()))
                    .collect(),
                _ => {
                    mark_url_failed(&raw_url, now);
                    continue;
                }
            };
            if public_addrs.is_empty() {
                mark_url_failed(&raw_url, now);
                continue;
            }
            builder = builder.resolve_to_addrs(host_clean, &public_addrs);
        }

        let Ok(client) = builder.build() else {
            mark_url_failed(&raw_url, now);
            continue;
        };

        hops += 1;
        let fetch = async {
            let mut resp = client.get(url.clone()).send().await.ok()?;
            if resp.status() != reqwest::StatusCode::OK {
                return None;
            }
            if resp
                .content_length()
                .is_some_and(|len| len > MAX_CERT_BYTES as u64)
            {
                return None;
            }
            let mut body = Vec::new();
            while let Some(chunk) = resp.chunk().await.ok()? {
                if body.len().saturating_add(chunk.len()) > MAX_CERT_BYTES {
                    return None;
                }
                body.extend_from_slice(&chunk);
            }
            parse_aia_cert_body(&body)
        };

        let result = tokio::time::timeout(hop_timeout, fetch).await;
        match result {
            Ok(Some(cert_der)) => {
                let next_urls = extract_ca_issuers_urls(&cert_der);
                record_intermediates(&[CertificateDer::from(cert_der)]);
                mark_url_fetched(&raw_url);
                fetched_any = true;
                for next in next_urls {
                    if !is_url_fetched(&next) && !queue.iter().any(|q| q == &next) {
                        queue.push_back(next);
                    }
                }
            }
            _ => {
                mark_url_failed(&raw_url, Instant::now());
            }
        }
    }

    fetched_any
}

fn strip_ipv6_brackets(host: &str) -> &str {
    host.strip_prefix('[')
        .and_then(|s| s.strip_suffix(']'))
        .unwrap_or(host)
}

fn validate_aia_url(raw: &str) -> Result<Url, ()> {
    if raw.is_empty() || raw.len() > MAX_AIA_URL_LEN || !raw.is_ascii() {
        return Err(());
    }
    let url = Url::parse(raw).map_err(|_| ())?;
    if url.scheme() != "http"
        || !url.username().is_empty()
        || url.password().is_some()
        || url.fragment().is_some()
    {
        return Err(());
    }
    let host = url.host_str().filter(|h| !h.is_empty()).ok_or(())?;
    if let Ok(ip) = strip_ipv6_brackets(host).parse::<IpAddr>() {
        if !super::transport_v2::is_public_ip(ip) {
            return Err(());
        }
    }
    Ok(url)
}

/// Normalize an AIA response body (raw DER certificate or PEM block) into a single DER blob.
fn parse_aia_cert_body(body: &[u8]) -> Option<Vec<u8>> {
    if body.is_empty() || body.len() > MAX_CERT_BYTES {
        return None;
    }
    if body.first() == Some(&0x30) {
        let (tag, content, rest) = read_tlv(body)?;
        if tag == 0x30 && rest.is_empty() && !content.is_empty() {
            return Some(body.to_vec());
        }
        return None;
    }
    let text = std::str::from_utf8(body).ok()?;
    let begin = "-----BEGIN CERTIFICATE-----";
    let end = "-----END CERTIFICATE-----";
    let start_idx = text.find(begin)? + begin.len();
    let tail = &text[start_idx..];
    let end_idx = tail.find(end)?;
    let b64: String = tail[..end_idx]
        .chars()
        .filter(|c| !c.is_ascii_whitespace())
        .collect();
    let der = base64::engine::general_purpose::STANDARD.decode(b64).ok()?;
    if der.is_empty() || der.len() > MAX_CERT_BYTES {
        return None;
    }
    let (tag, content, rest) = read_tlv(&der)?;
    if tag == 0x30 && rest.is_empty() && !content.is_empty() {
        Some(der)
    } else {
        None
    }
}

/// Read one ASN.1 DER TLV returning `(tag, content, remaining)`.
fn read_tlv(input: &[u8]) -> Option<(u8, &[u8], &[u8])> {
    let (&tag, after_tag) = input.split_first()?;
    let (&len_byte, after_len_byte) = after_tag.split_first()?;
    let (len, content_start) = if len_byte & 0x80 == 0 {
        (usize::from(len_byte), after_len_byte)
    } else {
        let count = usize::from(len_byte & 0x7f);
        if count == 0 || count > 4 {
            return None;
        }
        let (len_bytes, rest) = after_len_byte.split_at_checked(count)?;
        let mut val = 0usize;
        for &b in len_bytes {
            val = val.checked_shl(8)?.checked_add(usize::from(b))?;
        }
        if val < 128 {
            return None;
        }
        (val, rest)
    };
    let (content, rest) = content_start.split_at_checked(len)?;
    Some((tag, content, rest))
}

/// Extract validated `http://` `id-ad-caIssuers` URLs from an X.509 DER certificate.
/// Never panics on malformed or truncated input.
pub(super) fn extract_ca_issuers_urls(cert_der: &[u8]) -> Vec<String> {
    let Some(urls) = parse_ca_issuers_inner(cert_der) else {
        return Vec::new();
    };
    urls
}

fn parse_ca_issuers_inner(cert_der: &[u8]) -> Option<Vec<String>> {
    let (cert_tag, cert_body, _) = read_tlv(cert_der)?;
    if cert_tag != 0x30 {
        return None;
    }
    let (tbs_tag, mut tbs, _) = read_tlv(cert_body)?;
    if tbs_tag != 0x30 {
        return None;
    }

    // Optional [0] EXPLICIT version
    if tbs.first() == Some(&0xa0) {
        let (_, _, rest) = read_tlv(tbs)?;
        tbs = rest;
    }
    // serialNumber, signature, issuer, validity, subject, subjectPublicKeyInfo
    for _ in 0..6 {
        let (_, _, rest) = read_tlv(tbs)?;
        tbs = rest;
    }
    // Optional [1] issuerUniqueID and [2] subjectUniqueID
    while matches!(tbs.first(), Some(0x81 | 0x82 | 0xa1 | 0xa2)) {
        let (_, _, rest) = read_tlv(tbs)?;
        tbs = rest;
    }
    // [3] EXPLICIT Extensions
    let (ext_wrap_tag, ext_wrap, _) = read_tlv(tbs)?;
    if ext_wrap_tag != 0xa3 {
        return None;
    }
    let (exts_tag, mut exts, _) = read_tlv(ext_wrap)?;
    if exts_tag != 0x30 {
        return None;
    }

    let mut urls = Vec::new();
    while !exts.is_empty() && urls.len() < MAX_AIA_URLS_PER_CERT {
        let (ext_tag, mut ext, next_exts) = read_tlv(exts)?;
        exts = next_exts;
        if ext_tag != 0x30 {
            continue;
        }
        let (oid_tag, oid_bytes, rest) = read_tlv(ext)?;
        if oid_tag != 0x06 || oid_bytes != OID_AIA {
            continue;
        }
        ext = rest;
        // Optional critical BOOLEAN
        if ext.first() == Some(&0x01) {
            let (_, _, after_bool) = read_tlv(ext)?;
            ext = after_bool;
        }
        let (val_tag, val_bytes, _) = read_tlv(ext)?;
        if val_tag != 0x04 {
            continue;
        }
        let (aia_tag, mut aia_seq, _) = read_tlv(val_bytes)?;
        if aia_tag != 0x30 {
            continue;
        }
        while !aia_seq.is_empty() && urls.len() < MAX_AIA_URLS_PER_CERT {
            let (ad_tag, ad_body, next_ad) = read_tlv(aia_seq)?;
            aia_seq = next_ad;
            if ad_tag != 0x30 {
                continue;
            }
            let (method_tag, method_oid, loc_bytes) = read_tlv(ad_body)?;
            if method_tag != 0x06 || method_oid != OID_CA_ISSUERS {
                continue;
            }
            let (loc_tag, loc_val, _) = read_tlv(loc_bytes)?;
            if loc_tag != 0x86 {
                continue;
            }
            if let Ok(raw) = std::str::from_utf8(loc_val) {
                if validate_aia_url(raw).is_ok() && !urls.iter().any(|u| u == raw) {
                    urls.push(raw.to_owned());
                }
            }
        }
    }
    Some(urls)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn der_len(len: usize) -> Vec<u8> {
        if len < 128 {
            vec![len as u8]
        } else if len <= 0xff {
            vec![0x81, len as u8]
        } else {
            vec![0x82, (len >> 8) as u8, (len & 0xff) as u8]
        }
    }

    fn tlv(tag: u8, content: &[u8]) -> Vec<u8> {
        let mut out = Vec::with_capacity(1 + 3 + content.len());
        out.push(tag);
        out.extend_from_slice(&der_len(content.len()));
        out.extend_from_slice(content);
        out
    }

    fn access_desc(method_oid: &[u8], uri: &str) -> Vec<u8> {
        let mut body = tlv(0x06, method_oid);
        body.extend_from_slice(&tlv(0x86, uri.as_bytes()));
        tlv(0x30, &body)
    }

    fn synthetic_cert(access_descs: &[Vec<u8>], critical: bool) -> Vec<u8> {
        let mut aia_seq = Vec::new();
        for ad in access_descs {
            aia_seq.extend_from_slice(ad);
        }
        let aia_val = tlv(0x04, &tlv(0x30, &aia_seq));
        let mut ext_body = tlv(0x06, OID_AIA);
        if critical {
            ext_body.extend_from_slice(&tlv(0x01, &[0xff]));
        }
        ext_body.extend_from_slice(&aia_val);
        let ext = tlv(0x30, &ext_body);
        let exts_wrap = tlv(0xa3, &tlv(0x30, &ext));

        let mut tbs = tlv(0xa0, &tlv(0x02, &[0x02])); // v3
        tbs.extend_from_slice(&tlv(0x02, &[0x01])); // serial
        tbs.extend_from_slice(&tlv(0x30, &[])); // sig alg
        tbs.extend_from_slice(&tlv(0x30, &[])); // issuer
        tbs.extend_from_slice(&tlv(0x30, &[])); // validity
        tbs.extend_from_slice(&tlv(0x30, &[])); // subject
        tbs.extend_from_slice(&tlv(0x30, &[])); // spki
        tbs.extend_from_slice(&exts_wrap);

        let mut cert = tlv(0x30, &tbs);
        cert.extend_from_slice(&tlv(0x30, &[]));
        cert.extend_from_slice(&tlv(0x03, &[0x00]));
        tlv(0x30, &cert)
    }

    #[test]
    fn extract_ca_issuers_filters_scheme_method_and_bounds() {
        let ocsp_oid = [0x2b, 0x06, 0x01, 0x05, 0x05, 0x07, 0x30, 0x01];
        let oversized = format!("http://example.com/{}", "a".repeat(600));
        let cert = synthetic_cert(
            &[
                access_desc(&ocsp_oid, "http://ocsp.example.com/"),
                access_desc(OID_CA_ISSUERS, "https://not-http.example.com/ca.cer"),
                access_desc(OID_CA_ISSUERS, "http://user:pass@example.com/ca.cer"),
                access_desc(OID_CA_ISSUERS, "http://127.0.0.1/local.cer"),
                access_desc(OID_CA_ISSUERS, &oversized),
                access_desc(OID_CA_ISSUERS, "http://ye1.i.lencr.org/"),
                access_desc(OID_CA_ISSUERS, "http://ye1.i.lencr.org/"),
            ],
            false,
        );
        assert_eq!(
            extract_ca_issuers_urls(&cert),
            vec!["http://ye1.i.lencr.org/".to_owned()]
        );

        let critical_cert = synthetic_cert(
            &[access_desc(OID_CA_ISSUERS, "http://ye.i.lencr.org/")],
            true,
        );
        assert_eq!(
            extract_ca_issuers_urls(&critical_cert),
            vec!["http://ye.i.lencr.org/".to_owned()]
        );
    }

    #[test]
    fn extract_ca_issuers_never_panics_on_malformed_der() {
        let valid = synthetic_cert(&[access_desc(OID_CA_ISSUERS, "http://x.example/")], false);
        for cut in 0..valid.len() {
            let _ = extract_ca_issuers_urls(&valid[..cut]);
        }
        assert!(extract_ca_issuers_urls(&[]).is_empty());
        assert!(extract_ca_issuers_urls(&[0xff, 0x84, 0xff, 0xff, 0xff, 0xff]).is_empty());
        assert!(extract_ca_issuers_urls(&[0x30, 0x80, 0x00, 0x00]).is_empty());
    }

    #[test]
    fn parse_aia_cert_body_accepts_der_and_pem_and_rejects_garbage() {
        let der = synthetic_cert(
            &[access_desc(OID_CA_ISSUERS, "http://ye1.i.lencr.org/")],
            false,
        );
        assert_eq!(parse_aia_cert_body(&der), Some(der.clone()));

        let mut trailing = der.clone();
        trailing.push(0x00);
        assert!(parse_aia_cert_body(&trailing).is_none());

        let b64 = base64::engine::general_purpose::STANDARD.encode(&der);
        let pem = format!("-----BEGIN CERTIFICATE-----\n{b64}\n-----END CERTIFICATE-----\n");
        assert_eq!(parse_aia_cert_body(pem.as_bytes()), Some(der));

        assert!(parse_aia_cert_body(b"<html>404</html>").is_none());
        assert!(parse_aia_cert_body(b"").is_none());
        assert!(parse_aia_cert_body(&vec![0x30; MAX_CERT_BYTES + 1]).is_none());
    }

    #[test]
    fn intermediate_cache_deduplicates_and_bounds_entries() {
        let before = cached_intermediates().len();
        let sample = vec![0x30, 0x03, 0xde, 0xad, 0xbe];
        record_intermediates(&[CertificateDer::from(sample.clone())]);
        record_intermediates(&[CertificateDer::from(sample.clone())]);
        let count_sample = cached_intermediates()
            .iter()
            .filter(|c| c.as_ref() == sample.as_slice())
            .count();
        assert_eq!(count_sample, 1);
        assert!(cached_intermediates().len() >= before.min(MAX_CACHED_INTERMEDIATES));

        for i in 0..(MAX_CACHED_INTERMEDIATES + 10) {
            let blob = vec![0x30, 0x04, (i >> 8) as u8, (i & 0xff) as u8, 0xca, 0xfe];
            record_intermediates(&[CertificateDer::from(blob)]);
        }
        assert!(cached_intermediates().len() <= MAX_CACHED_INTERMEDIATES);
    }

    #[test]
    fn aia_hints_round_trip_case_insensitively_and_negative_cache_expires() {
        record_aia_urls("CDN-Test.Example", vec!["http://a.example/ca.cer".into()]);
        assert_eq!(
            take_aia_urls("cdn-test.example"),
            vec!["http://a.example/ca.cer".to_owned()]
        );
        assert!(take_aia_urls("cdn-test.example").is_empty());

        let url = "http://failed-test.example/ca.cer";
        let now = Instant::now();
        mark_url_failed(url, now);
        assert!(is_url_recently_failed(url, now + Duration::from_secs(1)));
        assert!(!is_url_recently_failed(
            url,
            now + AIA_FAILED_TTL + Duration::from_secs(1)
        ));
    }
}
