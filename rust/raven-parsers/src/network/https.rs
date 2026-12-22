//! Public, uncached HTTPS reads. Android selects a direct route or an HTTP tunnel,
//! ordered addresses and its application trust roots. Redirects are never followed
//! here: each next hop must go through the host's origin and cookie guards.
use crate::{put_text, wire::Reader};
use jni::{
    objects::{JByteArray, JClass, JObject, JValue},
    sys::jbyteArray,
    JNIEnv,
};
use reqwest::{
    header::{HeaderMap, HeaderName, HeaderValue},
    Certificate, Client, Method, Url, Version,
};
use std::{
    collections::VecDeque,
    net::{IpAddr, SocketAddr},
    panic::{catch_unwind, AssertUnwindSafe},
    ptr::null_mut,
    sync::atomic::{AtomicU64, Ordering},
    sync::{Mutex, OnceLock},
    time::Duration,
};
use tokio::runtime::{Builder, Runtime};

const MAX_PACKET: usize = 256 * 1024;
const MAX_ROOTS: usize = 4 << 20;
static RUNTIME: OnceLock<Result<Runtime, std::io::Error>> = OnceLock::new();
static ROOTS: OnceLock<Vec<Certificate>> = OnceLock::new();
static POOL: Mutex<VecDeque<(Route, Client)>> = Mutex::new(VecDeque::new());
/// The network generation of the newest route the host resolved for us.
static CURRENT_GENERATION: AtomicU64 = AtomicU64::new(1);

fn current_generation() -> u64 {
    CURRENT_GENERATION.load(Ordering::SeqCst)
}

fn next_generation() -> u64 {
    CURRENT_GENERATION.fetch_add(1, Ordering::SeqCst) + 1
}

fn evict_older_generations() {
    let current = current_generation();
    if let Ok(mut pool) = POOL.lock() {
        pool.retain(|(route, _)| route.generation == current);
    }
}

#[derive(Debug, Clone, Eq, PartialEq)]
struct Route {
    host: String,
    proxy: Option<SocketAddr>,
    addresses: Vec<SocketAddr>,
    connect_ms: u64,
    generation: u64,
}

struct Read {
    method: Method,
    url: Url,
    headers: HeaderMap,
    route: Route,
    read_ms: u64,
    limit: usize,
    follow: bool,
    retry: bool,
}

fn public_header(name: &str) -> bool {
    matches!(
        name,
        "accept"
            | "accept-language"
            | "cache-control"
            | "pragma"
            | "if-none-match"
            | "if-modified-since"
            | "referer"
            | "origin"
            | "user-agent"
            | "sec-fetch-dest"
            | "sec-fetch-mode"
            | "sec-fetch-site"
            | "sec-fetch-user"
            | "sec-ch-ua"
            | "sec-ch-ua-mobile"
            | "sec-ch-ua-platform"
            | "upgrade-insecure-requests"
            | "x-requested-with"
            | "dnt"
            | "priority"
            | "sec-gpc"
    )
}

fn parse(mut input: Reader<'_>) -> Option<Read> {
    let raw = input.text()?;
    let url = Url::parse(raw).ok()?;
    if url.scheme() != "https"
        || url.as_str() != raw
        || !url.username().is_empty()
        || url.password().is_some()
        || url.fragment().is_some()
    {
        return None;
    }
    let method = match input.text()? {
        "GET" => Method::GET,
        "HEAD" => Method::HEAD,
        _ => return None,
    };
    let connect_ms = u64::try_from(input.int()?).ok()?;
    let read_ms = u64::try_from(input.int()?).ok()?;
    let limit = usize::try_from(input.int()?).ok()?;
    let follow = super::flag(&mut input)?;
    let retry = super::flag(&mut input)?;
    let generation = u64::try_from(input.long()?).ok()?;
    if connect_ms == 0 || read_ms == 0 || !(1..=32 << 20).contains(&limit) {
        return None;
    }
    let proxy = match input.text()? {
        "" => None,
        value => Some(value.parse::<SocketAddr>().ok()?),
    };
    let host = if proxy.is_none() {
        url.host_str()?.to_owned()
    } else {
        String::new()
    };
    let port = url.port_or_known_default()?;
    let addresses = input
        .strings()?
        .into_iter()
        .map(|s| Some(SocketAddr::new(s.parse::<IpAddr>().ok()?, port)))
        .collect::<Option<Vec<_>>>()?;
    if addresses.is_empty() != proxy.is_some() || proxy.is_some_and(|p| p.port() == 0) {
        return None;
    }
    let mut headers = HeaderMap::new();
    for _ in 0..input.count()? {
        let name = HeaderName::from_bytes(input.text()?.as_bytes()).ok()?;
        if !public_header(name.as_str()) {
            return None;
        }
        headers
            .try_append(name, HeaderValue::from_str(input.text()?).ok()?)
            .ok()?;
    }
    input.finish()?;
    // A route resolved before the last network change is stale: the host must resolve again.
    let newest = current_generation();
    if generation < newest {
        return None;
    }
    if generation > newest {
        CURRENT_GENERATION.store(generation, Ordering::SeqCst);
    }
    Some(Read {
        method,
        url,
        headers,
        route: Route {
            host,
            proxy,
            addresses,
            connect_ms,
            generation,
        },
        read_ms,
        limit,
        follow,
        retry,
    })
}

#[derive(Debug, PartialEq, Eq)]
enum Failure {
    Timeout,
    Cancelled,
    Limit,
    Network,
    /// The connection never produced a response, so a retry cannot replay a partial read.
    Connect,
    /// The certificate or the handshake was rejected. A permanent failure for this route.
    Tls,
    Setup,
}

fn network_error(error: reqwest::Error) -> Failure {
    if error.is_timeout() {
        Failure::Timeout
    } else if mentions_tls(&error) {
        Failure::Tls
    } else if error.is_connect() {
        Failure::Connect
    } else {
        Failure::Network
    }
}

/// A certificate or handshake failure is permanent for this route and must not be retried.
fn mentions_tls(error: &(dyn std::error::Error + 'static)) -> bool {
    let mut current = Some(error);
    while let Some(failure) = current {
        let text = failure.to_string().to_lowercase();
        if text.contains("certificate") || text.contains("handshake") || text.contains("tls") {
            return true;
        }
        current = failure.source();
    }
    false
}

fn load_roots(env: &mut JNIEnv<'_>, bridge: &JObject<'_>) -> Option<&'static [Certificate]> {
    if let Some(roots) = ROOTS.get() {
        return Some(roots);
    }
    let data = JByteArray::from(
        env.call_method(bridge, "trustAnchors", "()[B", &[])
            .ok()?
            .l()
            .ok()?,
    );
    if data.is_null() || !(1..=MAX_ROOTS as i32).contains(&env.get_array_length(&data).ok()?) {
        return None;
    }
    let encoded = env.convert_byte_array(data).ok()?;
    let mut input = Reader(&encoded);
    let mut anchors = Vec::new();
    while !input.0.is_empty() {
        let len = usize::try_from(input.int()?).ok()?;
        let (cert, tail) = input.0.split_at_checked(len)?;
        if cert.is_empty() {
            return None;
        }
        anchors.push(Certificate::from_der(cert).ok()?);
        input.0 = tail;
    }
    if anchors.is_empty() {
        return None;
    }
    Some(ROOTS.get_or_init(|| anchors))
}

fn client_for(route: &Route, roots: &[Certificate]) -> Result<Client, Failure> {
    let route = route.clone();
    let mut pool = POOL.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    if let Some(i) = pool.iter().position(|(key, _)| key == &route) {
        let item = pool.remove(i).ok_or(Failure::Setup)?;
        let client = item.1.clone();
        pool.push_front(item);
        return Ok(client);
    }
    let mut builder = Client::builder()
        .no_proxy()
        .https_only(true)
        .tls_built_in_root_certs(false)
        .redirect(reqwest::redirect::Policy::none())
        .retry(reqwest::retry::never())
        .connect_timeout(Duration::from_millis(route.connect_ms))
        .pool_idle_timeout(Duration::from_secs(90))
        .pool_max_idle_per_host(4);
    builder = match route.proxy {
        Some(endpoint) => builder.proxy(
            reqwest::Proxy::https(format!("http://{endpoint}")).map_err(|_| Failure::Setup)?,
        ),
        None => builder.resolve_to_addrs(&route.host, &route.addresses),
    };
    for cert in roots {
        builder = builder.add_root_certificate(cert.clone());
    }
    let client = builder.build().map_err(|_| Failure::Setup)?;
    pool.push_front((route, client.clone()));
    pool.truncate(24);
    Ok(client)
}

struct Response {
    code: u16,
    h2: bool,
    headers: Vec<u8>,
    body: Vec<u8>,
}

async fn send(client: &Client, read: &Read) -> Result<reqwest::Response, Failure> {
    let stall = Duration::from_millis(read.read_ms);
    let request = client
        .request(read.method.clone(), read.url.clone())
        .headers(read.headers.clone());
    match tokio::time::timeout(stall, request.send()).await {
        Err(_) => Err(Failure::Timeout),
        Ok(Err(error)) => Err(network_error(error)),
        Ok(Ok(response)) => Ok(response),
    }
}

/// A retry is allowed only when the request never received a response and the caller
/// permitted it. A read that already delivered bytes is never replayed.
fn should_retry(read: &Read, attempt: usize, failure: &Failure) -> bool {
    // A tunnel failure is never replayed: the proxy already saw this request once.
    attempt == 0 && read.retry && read.route.proxy.is_none() && matches!(failure, Failure::Connect)
}

/// Runs one attempt and retries only when the policy allows it.
async fn retry_loop<T, F, Fut>(read: &Read, mut attempt_once: F) -> Result<T, Failure>
where
    F: FnMut(usize) -> Fut,
    Fut: std::future::Future<Output = Result<T, Failure>>,
{
    let mut attempt = 0;
    loop {
        match attempt_once(attempt).await {
            Ok(value) => return Ok(value),
            // A connection that never produced a response may be retried once. A read that
            // already delivered bytes is never replayed.
            Err(failure) if should_retry(read, attempt, &failure) => {
                attempt += 1;
                continue;
            }
            Err(failure) => return Err(failure),
        }
    }
}

async fn exchange(client: Client, read: Read) -> Result<Response, Failure> {
    let head = read.method == Method::HEAD;
    let stall = Duration::from_millis(read.read_ms);
    let mut response = retry_loop(&read, |_| send(&client, &read)).await?;
    let code = response.status().as_u16();
    let mut headers = Vec::new();
    for (key, value) in response.headers() {
        put_text(&mut headers, key.as_str());
        let value = std::str::from_utf8(value.as_bytes()).map_err(|_| Failure::Network)?;
        put_text(&mut headers, value);
        if headers.len() > MAX_PACKET {
            return Err(Failure::Limit);
        }
    }
    let mut body = Vec::new();
    let redirect = read.follow
        && matches!(code, 300..=303 | 307 | 308)
        && response.headers().contains_key("location");
    if !head && !redirect && !matches!(code, 100..=199 | 204 | 205 | 304) {
        if response
            .content_length()
            .is_some_and(|size| size > read.limit as u64)
        {
            return Err(Failure::Limit);
        }
        while let Some(chunk) = tokio::time::timeout(stall, response.chunk())
            .await
            .map_err(|_| Failure::Timeout)?
            .map_err(network_error)?
        {
            if chunk.len() > read.limit - body.len() {
                return Err(Failure::Limit);
            }
            body.extend_from_slice(&chunk);
        }
    }
    Ok(Response {
        code,
        h2: response.version() == Version::HTTP_2,
        headers,
        body,
    })
}

async fn cancellable<T>(
    operation: impl std::future::Future<Output = Result<T, Failure>>,
    mut cancelled: impl FnMut() -> bool,
) -> Result<T, Failure> {
    let mut operation = std::pin::pin!(operation);
    loop {
        if cancelled() {
            return Err(Failure::Cancelled);
        }
        if let Ok(result) = tokio::time::timeout(Duration::from_millis(40), &mut operation).await {
            return result;
        }
    }
}

fn perform(env: &mut JNIEnv<'_>, bridge: &JObject<'_>, read: Read) -> Result<Response, Failure> {
    let roots = load_roots(env, bridge).ok_or(Failure::Setup)?;
    let runtime = RUNTIME
        .get_or_init(|| {
            Builder::new_multi_thread()
                .worker_threads(2)
                .thread_name("raven-https")
                .enable_all()
                .build()
        })
        .as_ref()
        .map_err(|_| Failure::Setup)?;
    // block_on polls the parent on this dispatcher thread. JNIEnv never crosses threads.
    runtime.block_on(async {
        let client = client_for(&read.route, roots)?;
        cancellable(exchange(client, read), || {
            !matches!(
                env.call_method(bridge, "cancelled", "()Z", &[])
                    .and_then(|v| v.z()),
                Ok(false)
            )
        })
        .await
    })
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_network_NativePublicHttp_evictV1(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) {
    next_generation();
    // Clients from older generations already built their TLS sessions against a previous
    // DNS answer or proxy; dropping them lets the next read rebuild both.
    evict_older_generations();
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_network_NativePublicHttp_readV1(
    mut env: JNIEnv<'_>,
    bridge: JObject<'_>,
    packet: JByteArray<'_>,
) -> jbyteArray {
    // A null without an exception means ineligible BEFORE dispatch. Every failure
    // after dispatch throws so a failed read cannot be silently issued twice.
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<_, Failure> {
        if bridge.is_null() || packet.is_null() || env.exception_check().unwrap_or(true) {
            return Err(Failure::Setup);
        }
        let length = env.get_array_length(&packet).map_err(|_| Failure::Setup)?;
        if !(1..=MAX_PACKET as i32).contains(&length) {
            return Ok(null_mut());
        }
        let bytes = env
            .convert_byte_array(&packet)
            .map_err(|_| Failure::Setup)?;
        let Some(read) = parse(Reader(&bytes)) else {
            return Ok(null_mut());
        };
        let response = perform(&mut env, &bridge, read);
        #[cfg(feature = "device-metrics")]
        {
            crate::device_metrics::record(811, response.is_ok());
            if let Err(error) = &response {
                let category = match error {
                    Failure::Cancelled => 812,
                    Failure::Timeout => 813,
                    Failure::Limit => 814,
                    Failure::Network | Failure::Connect | Failure::Tls => 815,
                    Failure::Setup => 816,
                };
                crate::device_metrics::record(category, false);
            }
        }
        let response = response?;
        let headers = env
            .byte_array_from_slice(&response.headers)
            .map_err(|_| Failure::Setup)?;
        env.call_method(
            &bridge,
            "received",
            "(IZ[B)V",
            &[
                JValue::Int(response.code.into()),
                JValue::Bool(response.h2.into()),
                JValue::Object(&headers),
            ],
        )
        .map_err(|_| Failure::Setup)?;
        Ok(env
            .byte_array_from_slice(&response.body)
            .map_err(|_| Failure::Setup)?
            .into_raw())
    }));
    let error = match result {
        Ok(Ok(bytes)) => return bytes,
        Ok(Err(error)) => error,
        Err(_) => Failure::Setup,
    };
    if matches!(env.exception_check(), Ok(false)) {
        let (class, message) = match error {
            Failure::Timeout => ("java/net/SocketTimeoutException", "HTTPS read timeout"),
            Failure::Cancelled => ("java/io/InterruptedIOException", "HTTPS request cancelled"),
            Failure::Limit => (
                "com/raven/app/core/common/ResponseLimitExceeded",
                "HTTPS response exceeds configured limit",
            ),
            Failure::Network | Failure::Connect => {
                ("java/io/IOException", "HTTPS transport failed")
            }
            Failure::Tls => ("javax/net/ssl/SSLException", "HTTPS TLS handshake failed"),
            Failure::Setup => ("java/io/IOException", "Cannot initialize HTTPS transport"),
        };
        let _ = env.throw_new(class, message);
    }
    null_mut()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_int;
    use std::io::{Read as _, Write as _};

    fn request(url: &str, method: &str, header: &str) -> Vec<u8> {
        let mut buf = Vec::new();
        put_text(&mut buf, url);
        put_text(&mut buf, method);
        for n in [1000, 1500, 8, 1, 1] {
            put_int(&mut buf, n);
        }
        buf.extend_from_slice(&current_generation().to_be_bytes());
        put_int(&mut buf, 0);
        put_int(&mut buf, 1);
        put_text(&mut buf, "127.0.0.1");
        put_int(&mut buf, 1);
        put_text(&mut buf, header);
        put_text(&mut buf, "public");
        buf
    }

    fn request_with_generation(url: &str, method: &str, header: &str, generation: u64) -> Vec<u8> {
        let mut buf = Vec::new();
        put_text(&mut buf, url);
        put_text(&mut buf, method);
        for n in [1000, 1500, 8, 1, 1] {
            put_int(&mut buf, n);
        }
        buf.extend_from_slice(&generation.to_be_bytes());
        put_int(&mut buf, 0);
        put_int(&mut buf, 1);
        put_text(&mut buf, "127.0.0.1");
        put_int(&mut buf, 1);
        put_text(&mut buf, header);
        put_text(&mut buf, "public");
        buf
    }

    #[test]
    fn rejects_unsafe_requests_before_network_access() {
        let url = "https://example.org/";
        let data = request(url, "GET", "Accept");
        assert!(parse(Reader(&data)).is_some());
        for i in 0..data.len() {
            assert!(parse(Reader(&data[..i])).is_none());
        }
        for header in [
            "COOKIE",
            "Authorization",
            "X-Key",
            "Proxy-Authorization",
            "Range",
            "Host",
        ] {
            assert!(parse(Reader(&request(url, "GET", header))).is_none());
        }
        // A conditional read stays anonymous and may be answered by the native transport.
        for header in ["If-None-Match", "If-Modified-Since"] {
            assert!(parse(Reader(&request(url, "GET", header))).is_some());
        }
        for invalid in [
            "http://example.org/",
            "https://u:p@example.org/",
            "https://example.org/#hash",
        ] {
            assert!(parse(Reader(&request(invalid, "GET", "Accept"))).is_none());
        }
        assert!(parse(Reader(&request(url, "POST", "Accept"))).is_none());
    }

    fn local(response: &'static [u8]) -> Result<Response, Failure> {
        local_with_limit(response, 8)
    }

    fn local_with_limit(response: &'static [u8], limit: usize) -> Result<Response, Failure> {
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let address = server.local_addr().unwrap();
        let remote = std::thread::spawn(move || {
            let (mut socket, _) = server.accept().unwrap();
            let mut input = [0; 4096];
            let n = socket.read(&mut input).unwrap();
            assert!(input[..n].starts_with(b"GET / "));
            socket.write_all(response).unwrap();
        });
        let runtime = Builder::new_current_thread().enable_all().build().unwrap();
        let result = runtime.block_on(async {
            let mut read =
                parse(Reader(&request("https://example.org/", "GET", "Accept"))).unwrap();
            read.limit = limit;
            read.url = Url::parse(&format!("http://{address}/")).unwrap();
            let client = Client::builder()
                .no_proxy()
                .redirect(reqwest::redirect::Policy::none())
                .build()
                .unwrap();
            exchange(client, read).await
        });
        remote.join().unwrap();
        result
    }

    #[test]
    fn actual_socket_handles_duplicate_headers_redirects_and_truncated_reads() {
        let response =
            local(b"HTTP/1.1 200 OK\r\nX-A: a\r\nX-A: b\r\nContent-Length: 4\r\n\r\nread").unwrap();
        assert_eq!(response.body, b"read");
        let mut headers = Reader(&response.headers);
        assert_eq!(
            [
                headers.text(),
                headers.text(),
                headers.text(),
                headers.text()
            ],
            [Some("x-a"), Some("a"), Some("x-a"), Some("b")]
        );
        let redirect =
            local(b"HTTP/1.1 302 Found\r\nLocation: /next\r\nContent-Length: 0\r\n\r\n").unwrap();
        assert_eq!(redirect.code, 302);
        assert!(matches!(
            local(b"HTTP/1.1 200 OK\r\nContent-Length: 6\r\n\r\ncut"),
            Err(Failure::Network)
        ));
        assert!(matches!(
            local(
                b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n9\r\n123456789\r\n0\r\n\r\n"
            ),
            Err(Failure::Limit)
        ));
        assert!(matches!(
            local(b"HTTP/1.1 200 OK\r\nContent-Length: 9\r\n\r\n123456789"),
            Err(Failure::Limit)
        ));
    }

    #[test]
    fn an_http_proxy_owns_destination_dns_and_a_failed_tunnel_is_not_replayed() {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let endpoint = listener.local_addr().unwrap();
        let remote = std::thread::spawn(move || {
            let (mut socket, _) = listener.accept().unwrap();
            let mut reader = std::io::BufReader::new(&socket);
            let mut line = String::new();
            std::io::BufRead::read_line(&mut reader, &mut line).unwrap();
            assert_eq!(line, "CONNECT proxy-test.invalid:443 HTTP/1.1\r\n");
            socket
                .write_all(b"HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n")
                .unwrap();
        });
        let mut data = Vec::new();
        put_text(&mut data, "https://proxy-test.invalid/");
        put_text(&mut data, "GET");
        for n in [1000, 1500, 8, 1, 1] {
            put_int(&mut data, n);
        }
        data.extend_from_slice(&current_generation().to_be_bytes());
        put_text(&mut data, &endpoint.to_string());
        put_int(&mut data, 0);
        put_int(&mut data, 0);
        let read = parse(Reader(&data)).unwrap();
        let runtime = Builder::new_current_thread().enable_all().build().unwrap();
        runtime.block_on(async {
            let client = client_for(&read.route, &[]).unwrap();
            assert!(matches!(
                exchange(client, read).await,
                Err(Failure::Connect)
            ));
        });
        remote.join().unwrap();
    }

    #[test]
    fn cancels_pending_reads_without_restarting_the_operation() {
        let runtime = Builder::new_current_thread().enable_all().build().unwrap();
        let mut calls = 0;
        let mut polls = 0;
        let result: Result<(), Failure> = runtime.block_on(cancellable(
            async {
                calls += 1;
                std::future::pending().await
            },
            || {
                polls += 1;
                polls > 1
            },
        ));
        assert_eq!(result, Err(Failure::Cancelled));
        assert_eq!(calls, 1);
    }

    #[test]
    fn a_route_from_an_older_generation_is_rejected() {
        let current = current_generation();
        let stale = request_with_generation(
            "https://example.org/",
            "GET",
            "Accept",
            current.saturating_sub(1),
        );
        assert!(parse(Reader(&stale)).is_none());
        let fresh = request_with_generation("https://example.org/", "GET", "Accept", current);
        assert!(parse(Reader(&fresh)).is_some());
    }

    #[test]
    fn the_retry_loop_attempts_once_more_for_a_connection_failure_only() {
        let mut read = parse(Reader(&request("https://example.org/", "GET", "Accept"))).unwrap();
        read.retry = true;
        let runtime = Builder::new_current_thread().enable_all().build().unwrap();

        let mut attempts = 0usize;
        let recovered: u32 = runtime
            .block_on(async {
                retry_loop(&read, |attempt| {
                    attempts += 1;
                    async move {
                        if attempt == 0 {
                            Err(Failure::Connect)
                        } else {
                            Ok(7u32)
                        }
                    }
                })
                .await
            })
            .unwrap();
        assert_eq!(7, recovered);
        assert_eq!(2, attempts);

        let mut attempts = 0usize;
        let failure = runtime
            .block_on(async {
                retry_loop::<u32, _, _>(&read, |_attempt| {
                    attempts += 1;
                    async { Err(Failure::Connect) }
                })
                .await
            })
            .unwrap_err();
        assert_eq!(Failure::Connect, failure);
        assert_eq!(2, attempts, "only one retry is allowed");

        let mut attempts = 0usize;
        let failure = runtime
            .block_on(async {
                retry_loop::<u32, _, _>(&read, |_attempt| {
                    attempts += 1;
                    async { Err(Failure::Network) }
                })
                .await
            })
            .unwrap_err();
        assert_eq!(Failure::Network, failure);
        assert_eq!(1, attempts, "a started read is never replayed");

        let mut forbidden =
            parse(Reader(&request("https://example.org/", "GET", "Accept"))).unwrap();
        forbidden.retry = false;
        let mut attempts = 0usize;
        let failure = runtime
            .block_on(async {
                retry_loop::<u32, _, _>(&forbidden, |_attempt| {
                    attempts += 1;
                    async { Err(Failure::Connect) }
                })
                .await
            })
            .unwrap_err();
        assert_eq!(Failure::Connect, failure);
        assert_eq!(1, attempts, "a request without retry stays single shot");
    }

    #[test]
    fn a_certificate_failure_is_never_a_retryable_connection() {
        #[derive(Debug)]
        struct TlsFailure;
        impl std::fmt::Display for TlsFailure {
            fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("invalid peer certificate: UnknownIssuer")
            }
        }
        impl std::error::Error for TlsFailure {}
        assert!(mentions_tls(&TlsFailure));

        #[derive(Debug)]
        struct Refused;
        impl std::fmt::Display for Refused {
            fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("connection refused")
            }
        }
        impl std::error::Error for Refused {}
        assert!(!mentions_tls(&Refused));
    }

    #[test]
    fn only_a_connection_failure_may_be_retried_once() {
        let mut read = parse(Reader(&request("https://example.org/", "GET", "Accept"))).unwrap();
        read.retry = true;
        assert!(should_retry(&read, 0, &Failure::Connect));
        assert!(!should_retry(&read, 1, &Failure::Connect));
        assert!(!should_retry(&read, 0, &Failure::Network));
        assert!(!should_retry(&read, 0, &Failure::Timeout));
        assert!(!should_retry(&read, 0, &Failure::Limit));

        let mut forbidden =
            parse(Reader(&request("https://example.org/", "GET", "Accept"))).unwrap();
        forbidden.retry = false;
        assert!(!should_retry(&forbidden, 0, &Failure::Connect));

        // A tunnel failure is never replayed: the proxy already received the request once.
        let mut tunnelled =
            parse(Reader(&request("https://example.org/", "GET", "Accept"))).unwrap();
        tunnelled.retry = true;
        tunnelled.route.proxy = Some("127.0.0.1:8080".parse().unwrap());
        assert!(!should_retry(&tunnelled, 0, &Failure::Connect));
    }

    #[test]
    fn gzip_encoded_bodies_are_decoded_by_the_native_read() {
        let raw: &'static [u8] = b"HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\nContent-Length: 31\r\n\r\n\x1f\x8b\x08\x00\x00\x00\x00\x00\x00\x0a\xcb\x48\xcd\xc9\xc9\xd7\x2d\xcf\x2f\xca\x49\x01\x00\x5b\x02\xd4\xb1\x0b\x00\x00\x00";
        let response = local_with_limit(raw, 1024).unwrap();
        assert_eq!(response.body, b"hello-world");
    }

    #[test]
    fn eviction_drops_clients_from_older_network_generations_and_rebuilds_them() {
        let route = |host: &str| Route {
            host: host.to_owned(),
            proxy: None,
            addresses: vec!["127.0.0.1:443".parse().unwrap()],
            connect_ms: 1000,
            generation: current_generation(),
        };
        let key = route("generation-a.example");
        let pooled = |host: &str| {
            POOL.lock()
                .unwrap()
                .iter()
                .filter(|(stored, _)| stored.host == host)
                .count()
        };
        let generations = |host: &str| -> Vec<u64> {
            POOL.lock()
                .unwrap()
                .iter()
                .filter(|(stored, _)| stored.host == host)
                .map(|(stored, _)| stored.generation)
                .collect()
        };
        let _first = client_for(&key, &[]).unwrap();
        let _reused = client_for(&key, &[]).unwrap();
        assert_eq!(pooled(&key.host), 1);
        let before = generations(&key.host);
        assert_eq!(before.len(), 1);

        // A newer generation evicts the old entry and the next read rebuilds one client.
        next_generation();
        evict_older_generations();
        assert_eq!(pooled(&key.host), 0);
        let _rebuilt = client_for(&route("generation-a.example"), &[]).unwrap();
        let after = generations(&key.host);
        assert_eq!(after.len(), 1);
        assert_ne!(before, after);
        let _again = client_for(&route("generation-a.example"), &[]).unwrap();
        assert_eq!(pooled(&key.host), 1);
    }
}
