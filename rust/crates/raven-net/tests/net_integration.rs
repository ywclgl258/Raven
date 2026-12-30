use std::collections::HashMap;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, UNIX_EPOCH};

use bytes::Bytes;
use raven_crypto::SoftwareAesGcmVaultCipher;
use raven_net::{
    decode_cookie_at, encode_cookie, execute_with_redirect_guard, fetch_with_redirect_fallback,
    image_referer_for_target, is_credential_stripped_profile, join_dav_url, parse_propfind_xml,
    parse_retry_after, parse_set_cookie, sanitize_headers_for_profile, should_invalidate_and_retry,
    sort_ipv4_first, strip_sensitive_headers_on_cross_host_redirect,
    strip_sensitive_headers_with_allowed_hosts, AuthEpochTracker, ClientProfile, HostPacer,
    MediaRedirectCache, NetError, RavenHttpPool, SiteCookieJar, SiteCookiePolicy, SitePacingPolicy,
    WebDavClient, WebDavConfig, DEFAULT_MAX_REDIRECTS, DEFAULT_REDIRECT_CACHE_CAPACITY,
};
use reqwest::header::{HeaderMap, HeaderValue, AUTHORIZATION, COOKIE, REFERER};
use reqwest::Method;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::time::Instant;
use url::Url;

#[derive(Debug, Clone)]
struct RecordedRequest {
    method: String,
    path: String,
    headers: HashMap<String, String>,
    #[allow(dead_code)]
    body: String,
}

#[derive(Debug, Clone)]
struct MockResponse {
    status: u16,
    reason: &'static str,
    headers: Vec<(String, String)>,
    body: Vec<u8>,
}

impl MockResponse {
    fn ok_text(text: &str) -> Self {
        Self {
            status: 200,
            reason: "OK",
            headers: vec![("Content-Type".into(), "text/plain".into())],
            body: text.as_bytes().to_vec(),
        }
    }

    fn redirect(status: u16, location: String) -> Self {
        Self {
            status,
            reason: "Found",
            headers: vec![("Location".into(), location)],
            body: Vec::new(),
        }
    }

    fn with_header(mut self, k: impl Into<String>, v: impl Into<String>) -> Self {
        self.headers.push((k.into(), v.into()));
        self
    }
}

async fn read_http_request(stream: &mut tokio::net::TcpStream) -> Option<RecordedRequest> {
    let mut buf = Vec::with_capacity(4096);
    let mut chunk = [0u8; 1024];
    let header_end = loop {
        let n = stream.read(&mut chunk).await.ok()?;
        if n == 0 {
            return None;
        }
        buf.extend_from_slice(&chunk[..n]);
        if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
            break pos + 4;
        }
    };

    let head = String::from_utf8_lossy(&buf[..header_end]).to_string();
    let mut lines = head.lines();
    let request_line = lines.next()?;
    let mut parts = request_line.split_whitespace();
    let method = parts.next()?.to_string();
    let path = parts.next()?.to_string();

    let mut headers = HashMap::new();
    let mut content_length = 0usize;
    for line in lines {
        if line.is_empty() {
            continue;
        }
        if let Some((k, v)) = line.split_once(':') {
            let key = k.trim().to_ascii_lowercase();
            let val = v.trim().to_string();
            if key == "content-length" {
                content_length = val.parse().unwrap_or(0);
            }
            headers.insert(key, val);
        }
    }

    let mut body = buf[header_end..].to_vec();
    while body.len() < content_length {
        let n = stream.read(&mut chunk).await.ok()?;
        if n == 0 {
            break;
        }
        body.extend_from_slice(&chunk[..n]);
    }
    body.truncate(content_length);

    Some(RecordedRequest {
        method,
        path,
        headers,
        body: String::from_utf8_lossy(&body).to_string(),
    })
}

async fn write_http_response(stream: &mut tokio::net::TcpStream, resp: MockResponse) {
    let mut head = format!(
        "HTTP/1.1 {} {}\r\nContent-Length: {}\r\nConnection: close\r\n",
        resp.status,
        resp.reason,
        resp.body.len()
    );
    for (k, v) in resp.headers {
        head.push_str(&format!("{k}: {v}\r\n"));
    }
    head.push_str("\r\n");
    let _ = stream.write_all(head.as_bytes()).await;
    let _ = stream.write_all(&resp.body).await;
    let _ = stream.flush().await;
}

async fn spawn_mock_server<F>(
    handler: F,
) -> (SocketAddr, Arc<Mutex<Vec<RecordedRequest>>>, tokio::task::JoinHandle<()>)
where
    F: Fn(RecordedRequest, usize) -> MockResponse + Send + Sync + 'static,
{
    let listener = TcpListener::bind("127.0.0.1:0").await.expect("bind");
    let addr = listener.local_addr().expect("local_addr");
    let recorded = Arc::new(Mutex::new(Vec::new()));
    let recorded_clone = Arc::clone(&recorded);
    let handler = Arc::new(handler);
    let counter = Arc::new(AtomicUsize::new(0));

    let task = tokio::spawn(async move {
        loop {
            let Ok((mut stream, _)) = listener.accept().await else {
                break;
            };
            let recorded = Arc::clone(&recorded_clone);
            let handler = Arc::clone(&handler);
            let counter = Arc::clone(&counter);
            tokio::spawn(async move {
                if let Some(req) = read_http_request(&mut stream).await {
                    let idx = counter.fetch_add(1, Ordering::SeqCst);
                    recorded.lock().unwrap().push(req.clone());
                    let resp = handler(req, idx);
                    write_http_response(&mut stream, resp).await;
                }
            });
        }
    });

    (addr, recorded, task)
}

#[test]
fn dns_sort_ipv4_first_public_api() {
    let addrs = vec![
        SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), 443),
        SocketAddr::new(IpAddr::V4(Ipv4Addr::new(1, 1, 1, 1)), 443),
        SocketAddr::new(IpAddr::V6(Ipv6Addr::new(0x2606, 0x4700, 0, 0, 0, 0, 0, 1)), 443),
        SocketAddr::new(IpAddr::V4(Ipv4Addr::new(8, 8, 8, 8)), 443),
    ];
    let sorted = sort_ipv4_first(addrs);
    assert!(sorted[0].is_ipv4());
    assert!(sorted[1].is_ipv4());
    assert!(sorted[2].is_ipv6());
    assert!(sorted[3].is_ipv6());
    assert_eq!(sorted[0].ip(), IpAddr::V4(Ipv4Addr::new(1, 1, 1, 1)));
    assert_eq!(sorted[1].ip(), IpAddr::V4(Ipv4Addr::new(8, 8, 8, 8)));
}

#[test]
fn retry_after_parses_seconds_and_http_date() {
    let base = UNIX_EPOCH + Duration::from_secs(1_700_000_000);
    assert_eq!(parse_retry_after("42", base), Some(Duration::from_secs(42)));
    assert_eq!(parse_retry_after("  7  ", base), Some(Duration::from_secs(7)));
    assert_eq!(parse_retry_after("", base), None);
    assert_eq!(parse_retry_after("-5", base), None);
    assert_eq!(parse_retry_after("not-a-date", base), None);

    let future = base + Duration::from_secs(15);
    let formatted = httpdate::fmt_http_date(future);
    assert_eq!(
        parse_retry_after(&formatted, base),
        Some(Duration::from_secs(15))
    );

    let past = base - Duration::from_secs(10);
    let past_fmt = httpdate::fmt_http_date(past);
    assert_eq!(parse_retry_after(&past_fmt, base), Some(Duration::ZERO));
}

#[tokio::test]
async fn host_pacer_enforces_burst_spacing_and_cooldown() {
    let pacer = HostPacer::default();
    let policy = SitePacingPolicy {
        min_interval: Duration::from_millis(60),
        burst: 2,
        default_cooldown: Duration::from_millis(100),
        max_cooldown: Duration::from_millis(220),
    };

    let t0 = Instant::now();
    // Burst of 2 dispatches immediately without waiting min_interval.
    pacer.acquire("Example.COM", &policy).await;
    pacer.acquire("example.com", &policy).await;
    assert!(
        t0.elapsed() < Duration::from_millis(50),
        "burst should dispatch immediately, elapsed={:?}",
        t0.elapsed()
    );

    // 3rd request waits ~60ms.
    pacer.acquire("example.com", &policy).await;
    assert!(
        t0.elapsed() >= Duration::from_millis(50),
        "3rd request should be paced, elapsed={:?}",
        t0.elapsed()
    );

    // Cooldown from Retry-After=1s clamps to max_cooldown (220ms).
    let now_sys = UNIX_EPOCH + Duration::from_secs(1_700_000_000);
    let cd = pacer
        .record_rate_limit_at("example.com", Some("1"), &policy, now_sys)
        .await;
    assert_eq!(cd, Duration::from_millis(220));

    let t1 = Instant::now();
    pacer.acquire("example.com", &policy).await;
    assert!(
        t1.elapsed() >= Duration::from_millis(190),
        "cooldown request should sleep, elapsed={:?}",
        t1.elapsed()
    );

    // Excessive Retry-After is clamped to max_cooldown.
    let clamped = pacer
        .record_rate_limit_at("other.example", Some("999"), &policy, now_sys)
        .await;
    assert_eq!(clamped, Duration::from_millis(220));
}

#[test]
fn cookie_codec_jar_isolation_vault_roundtrip_and_epoch_checkpoints() {
    let now_ms = 1_700_000_000_000i64;
    let url_a = Url::parse("https://site-a.example/gallery/123").unwrap();
    let url_sub_a = Url::parse("https://sub.site-a.example/gallery/123").unwrap();
    let url_b = Url::parse("https://site-b.example/").unwrap();

    // Host-only vs Domain codec parity with v1 format prefixes.
    let host_only = parse_set_cookie(&url_a, "sid=secret1; Path=/; Secure; HttpOnly", now_ms).unwrap();
    assert!(host_only.host_only);
    let enc_host = encode_cookie(&host_only);
    assert!(enc_host.starts_with("h\u{0001}site-a.example\u{0001}"));
    let dec_host = decode_cookie_at(&enc_host, |h| h == "site-a.example", None, now_ms).unwrap();
    assert!(dec_host.host_only);
    assert_eq!(dec_host.name, "sid");
    assert!(dec_host.matches_url(&url_a));
    assert!(!dec_host.matches_url(&url_sub_a));

    let domain = parse_set_cookie(
        &url_a,
        "prefs=dark; Domain=.site-a.example; Path=/; Max-Age=3600; Secure",
        now_ms,
    )
    .unwrap();
    assert!(!domain.host_only);
    let enc_dom = encode_cookie(&domain);
    assert!(enc_dom.starts_with("d\u{0001}"));
    let dec_dom = decode_cookie_at(&enc_dom, |h| h == "site-a.example", None, now_ms).unwrap();
    assert!(!dec_dom.host_only);
    assert!(dec_dom.matches_url(&url_sub_a));
    assert!(decode_cookie_at(&enc_dom, |h| h == "evil.example", None, now_ms).is_none());

    // Jar domain isolation + default cookie injection + challenge exclusion.
    let epochs = Arc::new(AuthEpochTracker::new());
    let jar = SiteCookieJar::new(Arc::clone(&epochs));
    let mut policy_a = SiteCookiePolicy::new("site_a", vec!["site-a.example".into()]);
    policy_a.default_cookies.insert("nw".into(), "1".into());
    policy_a.manages_challenge = true;
    jar.register_site(policy_a);
    jar.register_site(SiteCookiePolicy::new("site_b", vec!["site-b.example".into()]));

    // Checkpoint 1: capture epoch before request.
    let tok_a = jar.begin_request("site_a").unwrap();
    assert!(jar.save_from_response(
        "site_a",
        &url_a,
        &[
            "sid=secret1; Path=/; Secure",
            "prefs=dark; Domain=site-a.example; Path=/; Max-Age=3600; Secure",
            "cf_clearance=ignored; Path=/; Secure",
            "evil=x; Domain=site-b.example; Path=/",
        ],
        &tok_a,
        now_ms,
    ));

    // site_a sees sid + prefs + default nw=1 (NOT cf_clearance, NOT evil).
    let header_a = jar.cookie_header_for_request("site_a", &url_a, &tok_a, now_ms).unwrap();
    assert!(header_a.contains("sid=secret1"));
    assert!(header_a.contains("prefs=dark"));
    assert!(header_a.contains("nw=1"));
    assert!(!header_a.contains("cf_clearance"));
    assert!(!header_a.contains("evil="));

    // site_b is completely isolated.
    let tok_b = jar.begin_request("site_b").unwrap();
    assert!(jar.cookie_header_for_request("site_b", &url_b, &tok_b, now_ms).is_none());

    // Encrypted vault roundtrip using SoftwareAesGcmVaultCipher.
    let cipher = SoftwareAesGcmVaultCipher::from_random();
    let sealed = jar.save_encrypted("site_a", &cipher).unwrap();
    assert!(!sealed.contains("secret1"));

    let restored_jar = SiteCookieJar::default();
    let mut restored_policy = SiteCookiePolicy::new("site_a", vec!["site-a.example".into()]);
    restored_policy.default_cookies.insert("nw".into(), "1".into());
    restored_jar.register_site(restored_policy);
    let count = restored_jar
        .load_encrypted("site_a", &sealed, &cipher, now_ms)
        .unwrap();
    assert_eq!(count, 2);
    let tok_restored = restored_jar.begin_request("site_a").unwrap();
    let restored_hdr = restored_jar
        .cookie_header_for_request("site_a", &url_a, &tok_restored, now_ms)
        .unwrap();
    assert!(restored_hdr.contains("sid=secret1"));
    assert!(restored_hdr.contains("prefs=dark"));

    // Checkpoint 2 & 3: stale epoch write-backs and commits are dropped and return false.
    let stale_tok = jar.begin_request("site_a").unwrap();
    assert!(epochs.before_cookie_writeback(&stale_tok));
    assert!(epochs.before_session_commit(&stale_tok));

    let _new_epoch = jar.clear_site("site_a");
    assert!(!epochs.before_cookie_writeback(&stale_tok));
    assert!(!epochs.before_session_commit(&stale_tok));
    assert!(!jar.save_from_response(
        "site_a",
        &url_a,
        &["sid=resurrected; Path=/; Secure"],
        &stale_tok,
        now_ms,
    ));
    assert!(!jar
        .commit_session_if_epoch("site_a", vec![host_only], &stale_tok, now_ms)
        .unwrap());
    let fresh_tok = jar.begin_request("site_a").unwrap();
    assert!(jar.load_for_request("site_a", &url_a, &fresh_tok, now_ms).len() == 1); // only default nw=1
}

#[tokio::test]
async fn credential_stripping_on_profiles_and_cross_host_redirects() {
    assert!(is_credential_stripped_profile(ClientProfile::Image));
    assert!(is_credential_stripped_profile(ClientProfile::Media));
    assert!(is_credential_stripped_profile(ClientProfile::ExternalApi));
    assert!(is_credential_stripped_profile(ClientProfile::ExternalDownload));
    assert!(!is_credential_stripped_profile(ClientProfile::Page));
    assert!(!is_credential_stripped_profile(ClientProfile::Api));

    let mut headers = HeaderMap::new();
    headers.insert(COOKIE, HeaderValue::from_static("sid=123"));
    headers.insert(AUTHORIZATION, HeaderValue::from_static("Bearer abc"));
    headers.insert(REFERER, HeaderValue::from_static("https://origin.example/g/1?token=s"));

    assert!(sanitize_headers_for_profile(ClientProfile::Image, &mut headers));
    assert!(!headers.contains_key(COOKIE));
    assert!(!headers.contains_key(AUTHORIZATION));
    assert!(headers.contains_key(REFERER));

    let origin = Url::parse("https://origin.example/page").unwrap();
    let cdn = Url::parse("https://cdn.other.example/file.mp4").unwrap();
    let alias = Url::parse("https://exhentai.org/g/1").unwrap();
    let eh = Url::parse("https://e-hentai.org/g/1").unwrap();

    let mut h2 = HeaderMap::new();
    h2.insert(COOKIE, HeaderValue::from_static("ipb_member_id=1"));
    h2.insert(AUTHORIZATION, HeaderValue::from_static("Basic xyz"));
    assert!(strip_sensitive_headers_on_cross_host_redirect(&origin, &cdn, &mut h2));
    assert!(h2.is_empty());

    let mut h3 = HeaderMap::new();
    h3.insert(COOKIE, HeaderValue::from_static("ipb_member_id=1"));
    assert!(!strip_sensitive_headers_with_allowed_hosts(
        &eh,
        &alias,
        &mut h3,
        &["e-hentai.org", "exhentai.org"]
    ));
    assert!(h3.contains_key(COOKIE));

    let safe_ref = image_referer_for_target("https://user:pass@origin.example/g/1?q=1#frag", &cdn).unwrap();
    assert_eq!(safe_ref, "https://origin.example/");

    // End-to-end mock redirect stripping across distinct origins (two loopback ports).
    let (target_addr, target_reqs, target_task) =
        spawn_mock_server(|_req, _idx| MockResponse::ok_text("reached target")).await;
    let target_url = format!("http://{target_addr}/final");

    let target_url_clone = target_url.clone();
    let (origin_addr, _origin_reqs, origin_task) =
        spawn_mock_server(move |_req, _idx| MockResponse::redirect(302, target_url_clone.clone()))
            .await;

    let pool = RavenHttpPool::new().expect("pool builds");
    let mut req_headers = HeaderMap::new();
    req_headers.insert(COOKIE, HeaderValue::from_static("sid=topsecret"));
    req_headers.insert(AUTHORIZATION, HeaderValue::from_static("Bearer topsecret"));

    let resp = execute_with_redirect_guard(
        &pool,
        ClientProfile::Page,
        Method::GET,
        &Url::parse(&format!("http://{origin_addr}/start")).unwrap(),
        req_headers,
        None,
        DEFAULT_MAX_REDIRECTS,
    )
    .await
    .expect("redirect succeeded");
    assert_eq!(resp.status().as_u16(), 200);
    assert_eq!(resp.text().await.unwrap(), "reached target");

    let captured = target_reqs.lock().unwrap();
    assert_eq!(captured.len(), 1);
    assert!(!captured[0].headers.contains_key("cookie"));
    assert!(!captured[0].headers.contains_key("authorization"));

    origin_task.abort();
    target_task.abort();
}

#[tokio::test]
async fn media_redirect_cache_lru_ttl_allowlist_and_invalidation_retry() {
    assert_eq!(DEFAULT_REDIRECT_CACHE_CAPACITY, 256);
    assert!(should_invalidate_and_retry(403));
    assert!(should_invalidate_and_retry(404));
    assert!(should_invalidate_and_retry(410));
    assert!(!should_invalidate_and_retry(200));
    assert!(!should_invalidate_and_retry(500));

    // Injectable clock for deterministic TTL expiry test.
    let base = Instant::now();
    let clock_offset = Arc::new(Mutex::new(Duration::ZERO));
    let offset_reader = Arc::clone(&clock_offset);
    let cache = MediaRedirectCache::with_options(
        vec!["cdn.allowed.example".into()],
        256,
        Duration::from_secs(30 * 60),
        Arc::new(move || base + *offset_reader.lock().unwrap()),
    );

    // Rejects unregistered host.
    assert!(!cache.put(
        "https://origin.example/v/1",
        "https://evil.unregistered.example/file.mp4"
    ));
    assert_eq!(cache.len(), 0);

    // Accepts registered host and evicts LRU entry at capacity 256.
    for i in 0..256 {
        assert!(cache.put(
            &format!("https://origin.example/v/{i}"),
            &format!("https://edge.cdn.allowed.example/f/{i}.mp4")
        ));
    }
    // Touch entry 0 so entry 1 becomes least recently used.
    assert!(cache.get("https://origin.example/v/0").is_some());
    assert!(cache.put(
        "https://origin.example/v/256",
        "https://cdn.allowed.example/f/256.mp4"
    ));
    assert_eq!(cache.len(), 256);
    assert!(cache.get("https://origin.example/v/0").is_some());
    assert!(cache.get("https://origin.example/v/1").is_none());

    // Advance past 30-minute TTL -> entries expire.
    *clock_offset.lock().unwrap() = Duration::from_secs(30 * 60 + 1);
    assert_eq!(cache.len(), 0);
    assert!(cache.get("https://origin.example/v/0").is_none());

    // Mock server test for 403/404/410 invalidation & origin retry.
    for reject_code in [403u16, 404, 410] {
        let (cdn_addr, cdn_reqs, cdn_task) = spawn_mock_server(move |req, _idx| {
            if req.path == "/stale" {
                MockResponse {
                    status: reject_code,
                    reason: "Rejected",
                    headers: vec![],
                    body: b"expired".to_vec(),
                }
            } else {
                MockResponse::ok_text("fresh-media-bytes")
            }
        })
        .await;

        let fresh_url = format!("http://{cdn_addr}/fresh");
        let fresh_url_clone = fresh_url.clone();
        let (origin_addr, origin_reqs, origin_task) = spawn_mock_server(move |_req, _idx| {
            MockResponse::redirect(302, fresh_url_clone.clone())
        })
        .await;

        let pool = RavenHttpPool::new().unwrap();
        let local_cache = MediaRedirectCache::new(vec!["127.0.0.1".into()]);
        let origin_url = Url::parse(&format!("http://{origin_addr}/get-file")).unwrap();
        let stale_url = format!("http://{cdn_addr}/stale");
        assert!(local_cache.put(origin_url.as_str(), &stale_url));

        let resp = fetch_with_redirect_fallback(
            &pool,
            ClientProfile::Media,
            &local_cache,
            &origin_url,
            HeaderMap::new(),
        )
        .await
        .unwrap();
        assert_eq!(resp.status().as_u16(), 200);
        assert_eq!(resp.text().await.unwrap(), "fresh-media-bytes");
        assert_eq!(cdn_reqs.lock().unwrap().len(), 2);
        assert_eq!(origin_reqs.lock().unwrap().len(), 1);
        assert_eq!(local_cache.get(origin_url.as_str()), Some(fresh_url));

        origin_task.abort();
        cdn_task.abort();
    }
}

#[tokio::test]
async fn media_dns_rejects_loopback_but_preserves_lan_and_explicit_system_proxy() {
    let (addr, requests, task) =
        spawn_mock_server(|_, _| MockResponse::ok_text("local fixture")).await;
    let pool = RavenHttpPool::new().expect("HTTP pool");
    let local = format!("http://localhost:{}/video", addr.port());

    for client in [
        pool.client(ClientProfile::Media),
        pool.no_redirect_client(ClientProfile::Media),
    ] {
        assert!(client
            .get(&local)
            .send()
            .await
            .expect_err("local DNS")
            .is_connect());
    }
    let headers = HeaderMap::from_iter([(
        reqwest::header::ACCEPT_ENCODING,
        HeaderValue::from_static("identity"),
    )]);
    assert!(execute_with_redirect_guard(
        &pool,
        ClientProfile::Media,
        Method::GET,
        &Url::parse(&local).expect("test URL"),
        headers,
        None,
        DEFAULT_MAX_REDIRECTS,
    )
    .await
    .is_err());
    assert!(requests.lock().expect("recordings").is_empty());

    pool.client(ClientProfile::Lan)
        .get(&local)
        .send()
        .await
        .expect("LAN");
    pool.set_system_proxy(
        Some(&format!("http://localhost:{}", addr.port())),
        vec!["localhost".into()],
    )
    .expect("system proxy");
    assert!(execute_with_redirect_guard(
        &pool,
        ClientProfile::Media,
        Method::GET,
        &Url::parse(&local).expect("test URL"),
        HeaderMap::new(),
        None,
        DEFAULT_MAX_REDIRECTS,
    )
    .await
    .is_err());
    pool.no_redirect_client(ClientProfile::Media)
        .get("http://media.invalid/video")
        .send()
        .await
        .expect("trusted proxy can be local");
    pool.set_system_proxy(None, Vec::new())
        .expect("clear proxy");
    assert!(pool
        .client(ClientProfile::Media)
        .get(&local)
        .send()
        .await
        .is_err());
    assert_eq!(requests.lock().expect("recordings").len(), 2);
    task.abort();
}

#[tokio::test]
async fn webdav_propfind_get_put_and_412_conflict() {
    // Rejects non-HTTPS by default.
    let insecure = WebDavConfig::new("http://dav.example.com/dav", "u", "p");
    assert!(matches!(insecure.validate(), Err(NetError::InvalidConfig(_))));

    // Proper URL path joining without double slash or losing base segments.
    let base = Url::parse("https://dav.example.com/remote.php/dav/files/alice/").unwrap();
    let joined = join_dav_url(&base, "/raven/sync.rvnbk").unwrap();
    assert_eq!(
        joined.as_str(),
        "https://dav.example.com/remote.php/dav/files/alice/raven/sync.rvnbk"
    );
    assert!(join_dav_url(&base, "../escape").is_err());

    // Direct XML prefix parsing test (`D:`, `d:`, `lp1:`, unprefixed).
    let sample_xml = r#"<?xml version="1.0" encoding="utf-8"?>
<D:multistatus xmlns:D="DAV:" xmlns:lp1="DAV:">
  <D:response>
    <d:href>/dav/raven/</d:href>
    <D:propstat><D:prop>
      <D:resourcetype><D:collection/></D:resourcetype>
      <lp1:getlastmodified>Mon, 01 Jan 2024 00:00:00 GMT</lp1:getlastmodified>
    </D:prop></D:propstat>
  </D:response>
  <response>
    <href>/dav/raven/backup.rvnbk</href>
    <propstat><prop>
      <getetag>"etag-123"</getetag>
      <getcontentlength>4096</getcontentlength>
      <resourcetype/>
    </prop></propstat>
  </response>
</D:multistatus>"#;
    let parsed = parse_propfind_xml(sample_xml).unwrap();
    assert_eq!(parsed.len(), 2);
    assert!(parsed[0].is_collection);
    assert_eq!(parsed[0].href, "/dav/raven/");
    assert!(!parsed[1].is_collection);
    assert_eq!(parsed[1].etag.as_deref(), Some("\"etag-123\""));
    assert_eq!(parsed[1].content_length, Some(4096));

    // Mock WebDAV server covering PROPFIND, GET, PUT, and If-Match 412 Conflict.
    let xml_body = sample_xml.to_string();
    let (addr, recorded, task) = spawn_mock_server(move |req, _idx| match req.method.as_str() {
        "PROPFIND" => MockResponse {
            status: 207,
            reason: "Multi-Status",
            headers: vec![("Content-Type".into(), "application/xml".into())],
            body: xml_body.as_bytes().to_vec(),
        },
        "GET" => MockResponse::ok_text("encrypted-backup-payload")
            .with_header("ETag", "\"etag-1\""),
        "PUT" => {
            if req.headers.get("if-match").map(String::as_str) == Some("\"stale-etag\"") {
                MockResponse {
                    status: 412,
                    reason: "Precondition Failed",
                    headers: vec![("ETag".into(), "\"etag-2\"".into())],
                    body: Vec::new(),
                }
            } else {
                MockResponse {
                    status: 201,
                    reason: "Created",
                    headers: vec![("ETag".into(), "\"etag-2\"".into())],
                    body: Vec::new(),
                }
            }
        }
        _ => MockResponse {
            status: 405,
            reason: "Method Not Allowed",
            headers: vec![],
            body: Vec::new(),
        },
    })
    .await;

    let mut cfg = WebDavConfig::new(format!("http://{addr}/dav"), "alice", "s3cr3t");
    cfg.allow_insecure_http_for_loopback = true;
    let pool = RavenHttpPool::new().unwrap();
    let client = WebDavClient::new(&pool, cfg).unwrap();

    let list = client.propfind("/raven", "1").await.unwrap();
    assert_eq!(list.len(), 2);

    let obj = client.get("/raven/backup.rvnbk").await.unwrap();
    assert_eq!(obj.bytes, Bytes::from_static(b"encrypted-backup-payload"));
    assert_eq!(obj.etag.as_deref(), Some("\"etag-1\""));

    let new_etag = client
        .put(
            "/raven/backup.rvnbk",
            Bytes::from_static(b"v2"),
            Some("\"etag-1\""),
        )
        .await
        .unwrap();
    assert_eq!(new_etag.as_deref(), Some("\"etag-2\""));

    let conflict = client
        .put(
            "/raven/backup.rvnbk",
            Bytes::from_static(b"v3"),
            Some("\"stale-etag\""),
        )
        .await;
    match conflict {
        Err(NetError::Conflict {
            status,
            remote_etag,
            ..
        }) => {
            assert_eq!(status, 412);
            assert_eq!(remote_etag.as_deref(), Some("\"etag-2\""));
        }
        other => panic!("expected Conflict, got {other:?}"),
    }

    // Verify Basic Auth was sent and zero Cookie header leaked.
    let reqs = recorded.lock().unwrap();
    assert_eq!(reqs.len(), 4);
    for r in reqs.iter() {
        assert!(r
            .headers
            .get("authorization")
            .is_some_and(|v| v.starts_with("Basic ")));
        assert!(!r.headers.contains_key("cookie"));
    }
    assert_eq!(reqs[0].headers.get("depth").map(String::as_str), Some("1"));

    task.abort();
}
