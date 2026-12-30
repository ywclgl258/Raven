//! Unified Rust HTTP/HTTPS streaming transport (V2) shared by `:core:network` and `:tools:site-canary`.
//!
//! Modes:
//! - `0`: `PUBLIC_HTTPS` (anonymous GET/HEAD, public header allowlist, HTTPS only)
//! - `1`: `EXTERNAL_EXCHANGE` (no cookies, explicit Authorization/write headers, HTTPS only)
//! - `2`: `SITE_AUTH_HTTPS` (allows Cookie/Authorization marked sensitive + safe site headers, HTTPS only)
//! - `3`: `SIGNED_ORIGIN_ISOLATED` (no proxy, no redirect, no retry, public IPs only, isolated pool, HTTPS only)
//! - `4`: `LAN_OR_LOOPBACK_HTTP` (allows `http://` only to loopback or LAN/link-local IPs without proxy; HTTPS allowed too)

use super::header_policy::{forbidden_hop_header, public_header};
use super::https::{
    blocks, close_stream, encode_event, network_error, next_event, runtime, send_event, streams,
    Event, Failure, Finish, Stream, MAX_BODY, MAX_PACKET, MAX_ROOTS, NEXT_STREAM_ID, ROOTS,
    STREAM_QUEUE, STREAM_WAIT_LIMIT_MS,
};
use crate::{put_text, wire::Reader};
use reqwest::{
    header::{HeaderMap, HeaderName, HeaderValue},
    Certificate, Client, Method, Url, Version,
};
use std::{
    collections::{hash_map::DefaultHasher, HashMap, VecDeque},
    hash::{Hash, Hasher},
    net::{IpAddr, SocketAddr},
    sync::{atomic::Ordering, Arc, LazyLock, Mutex, RwLock},
    time::Duration,
};
use tokio::sync::mpsc;

const MODE_PUBLIC_HTTPS: i32 = 0;
const MODE_EXTERNAL_EXCHANGE: i32 = 1;
const MODE_SITE_AUTH_HTTPS: i32 = 2;
const MODE_SIGNED_ORIGIN_ISOLATED: i32 = 3;
const MODE_LAN_OR_LOOPBACK_HTTP: i32 = 4;

static CURRENT_GENERATION_V2: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);
static POOL_V2: Mutex<VecDeque<(RouteV2, Client)>> = Mutex::new(VecDeque::new());
type RootBundle = (u64, Arc<Vec<Vec<u8>>>);
static DEFAULT_ROOTS: RwLock<Option<RootBundle>> = RwLock::new(None);

/// Register the platform's default DER root certificates once so callers can omit
/// re-sending the root bundle on every request.
pub fn install_default_roots(der_list: &[u8]) -> bool {
    if !(1..=MAX_ROOTS).contains(&der_list.len()) {
        return false;
    }
    let hash = hash_bytes(der_list);
    if DEFAULT_ROOTS
        .read()
        .unwrap_or_else(|p| p.into_inner())
        .as_ref()
        .is_some_and(|(existing_hash, _)| *existing_hash == hash)
    {
        return true;
    }
    let Some(decoded) = decode_der_list(der_list) else {
        return false;
    };
    for der in &decoded {
        if Certificate::from_der(der).is_err() {
            return false;
        }
    }
    let mut guard = DEFAULT_ROOTS.write().unwrap_or_else(|p| p.into_inner());
    *guard = Some((hash, Arc::new(decoded)));
    true
}

fn default_roots() -> Option<RootBundle> {
    DEFAULT_ROOTS
        .read()
        .unwrap_or_else(|p| p.into_inner())
        .clone()
}

pub(super) fn current_generation_v2() -> u64 {
    CURRENT_GENERATION_V2.load(Ordering::SeqCst)
}

fn next_generation_v2() -> u64 {
    CURRENT_GENERATION_V2.fetch_add(1, Ordering::SeqCst) + 1
}

fn evict_v2_older() {
    let current = current_generation_v2();
    if let Ok(mut pool) = POOL_V2.lock() {
        pool.retain(|(route, _)| route.generation == current);
    }
}

#[derive(Debug, Clone, Eq, PartialEq)]
struct RouteV2 {
    host: String,
    proxy: Option<SocketAddr>,
    addresses: Vec<SocketAddr>,
    connect_ms: u64,
    generation: u64,
    isolated: bool,
    lan_http: bool,
    roots_hash: u64,
    network_handle: i64,
}

struct ReadV2 {
    method: Method,
    url: Url,
    headers: HeaderMap,
    body: Vec<u8>,
    route: RouteV2,
    read_ms: u64,
    limit: usize,
    follow: bool,
    retry: bool,
    total_ms: u64,
    raw_roots: Option<Arc<Vec<Vec<u8>>>>,
    cached_client: Option<Client>,
}

pub(super) fn is_public_ip(addr: IpAddr) -> bool {
    match addr {
        IpAddr::V4(v4) => {
            let o = v4.octets();
            if v4.is_unspecified()
                || v4.is_loopback()
                || v4.is_link_local()
                || v4.is_private()
                || v4.is_multicast()
                || v4.is_broadcast()
            {
                return false;
            }
            let (first, second, third) = (o[0], o[1], o[2]);
            (1..=223).contains(&first)
                && !(first == 100 && (64..=127).contains(&second))
                && !(first == 192 && second == 0 && (third == 0 || third == 2))
                && !(first == 192 && second == 88 && third == 99)
                && !(first == 198
                    && ((18..=19).contains(&second) || (second == 51 && third == 100)))
                && !(first == 203 && second == 0 && third == 113)
        }
        IpAddr::V6(v6) => {
            if v6.is_unspecified() || v6.is_loopback() || v6.is_multicast() {
                return false;
            }
            if let Some(v4) = v6.to_ipv4_mapped() {
                return is_public_ip(IpAddr::V4(v4));
            }
            let s = v6.octets();
            let first = s[0];
            let second = s[1];
            (0x20..=0x3f).contains(&first)
                && !(first == 0x20 && second == 0x02)
                && !(first == 0x20
                    && second == 0x01
                    && (s[2] <= 1 || (s[2] == 0x0d && s[3] == 0xb8)))
        }
    }
}

fn is_local_or_lan_ip(addr: IpAddr) -> bool {
    match addr {
        IpAddr::V4(v4) => v4.is_loopback() || v4.is_private() || v4.is_link_local(),
        IpAddr::V6(v6) => {
            if v6.is_loopback() {
                return true;
            }
            if let Some(v4) = v6.to_ipv4_mapped() {
                return is_local_or_lan_ip(IpAddr::V4(v4));
            }
            let s = v6.octets();
            // fc00::/7 (ULA) or fe80::/10 (link-local)
            (s[0] & 0xfe) == 0xfc || (s[0] == 0xfe && (s[1] & 0xc0) == 0x80)
        }
    }
}

fn signed_header(name: &str) -> bool {
    matches!(
        name,
        "accept" | "accept-language" | "user-agent" | "referer" | "origin" | "range"
    )
}

fn hash_bytes(bytes: &[u8]) -> u64 {
    if bytes.is_empty() {
        return 0;
    }
    let mut hasher = DefaultHasher::new();
    bytes.hash(&mut hasher);
    hasher.finish().max(1)
}

fn decode_der_list(encoded: &[u8]) -> Option<Vec<Vec<u8>>> {
    let mut input = Reader(encoded);
    let mut certs = Vec::new();
    while !input.0.is_empty() {
        let len = usize::try_from(input.int()?).ok()?;
        let (cert, tail) = input.0.split_at_checked(len)?;
        if cert.is_empty() {
            return None;
        }
        certs.push(cert.to_vec());
        input.0 = tail;
    }
    if certs.is_empty() {
        None
    } else {
        Some(certs)
    }
}

fn parse_v2(
    mut input: Reader<'_>,
    body: Vec<u8>,
    roots_hash: u64,
    raw_roots: Option<Arc<Vec<Vec<u8>>>>,
) -> Option<ReadV2> {
    if input.0.len() > MAX_PACKET || body.len() > MAX_BODY {
        return None;
    }
    let mode = input.int()?;
    if !(MODE_PUBLIC_HTTPS..=MODE_LAN_OR_LOOPBACK_HTTP).contains(&mode) {
        return None;
    }
    let raw = input.text()?;
    let url = Url::parse(raw).ok()?;
    let scheme = url.scheme();
    if url.as_str() != raw
        || !url.username().is_empty()
        || url.password().is_some()
        || url.fragment().is_some()
    {
        return None;
    }
    let is_http = match scheme {
        "https" => false,
        "http" if mode == MODE_LAN_OR_LOOPBACK_HTTP => true,
        _ => return None,
    };
    let method_str = input.text()?;
    let method = match method_str {
        "GET" => Method::GET,
        "HEAD" => Method::HEAD,
        "POST" if mode != MODE_PUBLIC_HTTPS && mode != MODE_SIGNED_ORIGIN_ISOLATED => Method::POST,
        "PUT"
            if matches!(
                mode,
                MODE_EXTERNAL_EXCHANGE | MODE_SITE_AUTH_HTTPS | MODE_LAN_OR_LOOPBACK_HTTP
            ) =>
        {
            Method::PUT
        }
        "DELETE"
            if matches!(
                mode,
                MODE_EXTERNAL_EXCHANGE | MODE_SITE_AUTH_HTTPS | MODE_LAN_OR_LOOPBACK_HTTP
            ) =>
        {
            Method::DELETE
        }
        "PATCH" if matches!(mode, MODE_SITE_AUTH_HTTPS | MODE_LAN_OR_LOOPBACK_HTTP) => {
            Method::PATCH
        }
        "OPTIONS" if matches!(mode, MODE_SITE_AUTH_HTTPS | MODE_LAN_OR_LOOPBACK_HTTP) => {
            Method::OPTIONS
        }
        "PROPFIND"
            if matches!(
                mode,
                MODE_EXTERNAL_EXCHANGE | MODE_SITE_AUTH_HTTPS | MODE_LAN_OR_LOOPBACK_HTTP
            ) =>
        {
            Method::from_bytes(b"PROPFIND").ok()?
        }
        _ => return None,
    };
    let connect_ms = u64::try_from(input.int()?).ok()?;
    let read_ms = u64::try_from(input.int()?).ok()?;
    let limit = usize::try_from(input.int()?).ok()?;
    let follow = super::flag(&mut input)?;
    let retry = super::flag(&mut input)?;
    let is_read = method == Method::GET || method == Method::HEAD;
    if (is_read && !body.is_empty()) || (!is_read && retry) {
        return None;
    }
    if mode == MODE_SIGNED_ORIGIN_ISOLATED && (follow || retry) {
        return None;
    }
    let generation = u64::try_from(input.long()?).ok()?;
    let network_handle = input.long()?;
    let isolated = super::flag(&mut input)?;
    if mode == MODE_SIGNED_ORIGIN_ISOLATED && !isolated {
        return None;
    }
    if connect_ms == 0 || read_ms == 0 || limit > (32 << 20) {
        return None;
    }
    let proxy = match input.text()? {
        "" => None,
        value => Some(value.parse::<SocketAddr>().ok()?),
    };
    if (is_http || mode == MODE_SIGNED_ORIGIN_ISOLATED || network_handle != 0) && proxy.is_some() {
        return None;
    }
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
    if is_http && !addresses.iter().all(|a| is_local_or_lan_ip(a.ip())) {
        return None;
    }
    if mode == MODE_SIGNED_ORIGIN_ISOLATED && !addresses.iter().all(|a| is_public_ip(a.ip())) {
        return None;
    }
    let mut headers = HeaderMap::new();
    for _ in 0..input.count()? {
        let raw_name = input.text()?;
        let name = HeaderName::from_bytes(raw_name.as_bytes()).ok()?;
        let mut value = HeaderValue::from_str(input.text()?).ok()?;
        let key = name.as_str();
        if forbidden_hop_header(key) {
            return None;
        }
        if key == "accept-encoding" && !value.as_bytes().eq_ignore_ascii_case(b"identity") {
            return None;
        }
        let allowed = match mode {
            MODE_PUBLIC_HTTPS => public_header(key),
            MODE_EXTERNAL_EXCHANGE => {
                public_header(key)
                    || matches!(
                        key,
                        "authorization"
                            | "content-type"
                            | "depth"
                            | "if-match"
                            | "if-unmodified-since"
                    )
            }
            MODE_SIGNED_ORIGIN_ISOLATED => signed_header(key),
            MODE_SITE_AUTH_HTTPS | MODE_LAN_OR_LOOPBACK_HTTP => true,
            _ => false,
        };
        if !allowed {
            return None;
        }
        if matches!(
            key,
            "range" | "if-range" | "accept-encoding" | "authorization" | "content-type"
        ) && headers.contains_key(&name)
        {
            return None;
        }
        if matches!(key, "authorization" | "cookie") {
            value.set_sensitive(true);
        }
        headers.try_append(name, value).ok()?;
    }
    if headers.contains_key("if-range") && !headers.contains_key("range") {
        return None;
    }
    let total_ms = u64::try_from(input.int()?).ok()?;
    input.finish()?;
    let newest = current_generation_v2();
    if generation < newest {
        return None;
    }
    if generation > newest {
        CURRENT_GENERATION_V2.store(generation, Ordering::SeqCst);
    }
    Some(ReadV2 {
        method,
        url,
        headers,
        body,
        route: RouteV2 {
            host,
            proxy,
            addresses,
            connect_ms,
            generation,
            isolated: isolated || mode == MODE_SIGNED_ORIGIN_ISOLATED,
            lan_http: mode == MODE_LAN_OR_LOOPBACK_HTTP,
            roots_hash,
            network_handle,
        },
        read_ms,
        limit,
        follow,
        retry,
        total_ms,
        raw_roots,
        cached_client: None,
    })
}

fn pool_get(route: &RouteV2) -> Option<Client> {
    let mut pool = POOL_V2.lock().unwrap_or_else(|p| p.into_inner());
    let i = pool.iter().position(|(k, _)| k == route)?;
    let item = pool.remove(i)?;
    let client = item.1.clone();
    pool.push_front(item);
    Some(client)
}

fn client_v2_for(route: &RouteV2, raw_roots: Option<&[Vec<u8>]>) -> Result<Client, Failure> {
    if let Some(client) = pool_get(route) {
        return Ok(client);
    }
    // Build TLS roots and reqwest::Client outside POOL_V2 so concurrent requests never block.
    let mut builder = Client::builder()
        .no_proxy()
        .tls_built_in_root_certs(false)
        .redirect(reqwest::redirect::Policy::none())
        .retry(reqwest::retry::never())
        .connect_timeout(Duration::from_millis(route.connect_ms))
        .pool_idle_timeout(Duration::from_secs(90))
        .pool_max_idle_per_host(4);
    if !route.lan_http {
        builder = builder.https_only(true);
    }
    builder = match route.proxy {
        Some(endpoint) => builder.proxy(
            reqwest::Proxy::https(format!("http://{endpoint}")).map_err(|_| Failure::Setup)?,
        ),
        None => builder.resolve_to_addrs(&route.host, &route.addresses),
    };
    if let Some(certs) = raw_roots.filter(|c| !c.is_empty()) {
        let tls = super::tls_chain::build_client_config(certs, &[b"h2", b"http/1.1"])?;
        builder = builder.use_preconfigured_tls(tls);
    } else if let Some(certs) = ROOTS.get() {
        for cert in certs {
            builder = builder.add_root_certificate(cert.clone());
        }
    }
    let client = builder.build().map_err(|_| Failure::Setup)?;
    let mut pool = POOL_V2.lock().unwrap_or_else(|p| p.into_inner());
    if let Some(i) = pool.iter().position(|(k, _)| k == route) {
        if let Some(item) = pool.remove(i) {
            let existing = item.1.clone();
            pool.push_front(item);
            return Ok(existing);
        }
    }
    pool.push_front((route.clone(), client.clone()));
    pool.truncate(32);
    Ok(client)
}

fn encode_response_headers(headers: &HeaderMap) -> Result<Vec<u8>, Failure> {
    let mut out = Vec::new();
    for (key, value) in headers {
        put_text(&mut out, key.as_str());
        let text = std::str::from_utf8(value.as_bytes()).map_err(|_| Failure::Network)?;
        put_text(&mut out, text);
        if out.len() > MAX_PACKET {
            return Err(Failure::Limit);
        }
    }
    Ok(out)
}

async fn produce_reqwest(mut read: ReadV2, tx: &mpsc::Sender<Event>) -> Result<(), Failure> {
    let client = match read.cached_client.take() {
        Some(client) => client,
        None => client_v2_for(&read.route, read.raw_roots.as_deref().map(Vec::as_slice))?,
    };
    let total_ms = read.total_ms;
    let read_ms = read.read_ms;
    let deadline =
        (total_ms > 0).then(|| std::time::Instant::now() + Duration::from_millis(total_ms));
    let stall = Duration::from_millis(read_ms);
    let head_request = read.method == Method::HEAD;

    let open = async {
        let mut attempt = 0;
        let mut aia_attempted = false;
        loop {
            let req = client
                .request(read.method.clone(), read.url.clone())
                .headers(read.headers.clone());
            let req = if read.body.is_empty() {
                req
            } else {
                req.body(read.body.clone())
            };
            match tokio::time::timeout(stall, req.send()).await {
                Err(_) => return Err(Failure::Timeout),
                Ok(Ok(resp)) => return Ok(resp),
                Ok(Err(err)) => {
                    let failure = network_error(err);
                    if failure == Failure::Tls
                        && !aia_attempted
                        && !read.route.isolated
                        && !read.route.lan_http
                    {
                        aia_attempted = true;
                        if let Some(host) = read.url.host_str() {
                            let urls = super::tls_chain::take_aia_urls(host);
                            if !urls.is_empty()
                                && super::tls_chain::fetch_aia_intermediates(
                                    urls,
                                    read.route.proxy,
                                    read.route.connect_ms,
                                    deadline,
                                )
                                .await
                            {
                                continue;
                            }
                        }
                    }
                    if attempt == 0
                        && read.retry
                        && read.route.proxy.is_none()
                        && matches!(failure, Failure::Connect)
                    {
                        attempt += 1;
                        continue;
                    }
                    return Err(failure);
                }
            }
        }
    };

    let mut response = if let Some(dl) = deadline {
        let remaining = dl
            .checked_duration_since(std::time::Instant::now())
            .ok_or(Failure::Cancelled)?;
        if total_ms < read_ms {
            tokio::time::timeout(remaining, open)
                .await
                .map_err(|_| Failure::Cancelled)??
        } else {
            open.await?
        }
    } else {
        open.await?
    };

    if deadline.is_some_and(|dl| std::time::Instant::now() >= dl) {
        return Err(Failure::Cancelled);
    }

    let code = response.status().as_u16();
    let h2 = response.version() == Version::HTTP_2;
    let peer = response
        .remote_addr()
        .map(|a| a.to_string())
        .unwrap_or_default();
    let headers = encode_response_headers(response.headers())?;
    let redirect = read.follow
        && crate::network::response::is_redirect(i32::from(code))
        && response.headers().contains_key("location");
    let no_body = head_request || redirect || matches!(code, 100..=199 | 204 | 205 | 304);
    if !no_body
        && read.limit > 0
        && response
            .content_length()
            .is_some_and(|size| size > read.limit as u64)
    {
        return Err(Failure::Limit);
    }
    send_event(
        tx,
        Event::HeadV2 {
            code,
            h2,
            peer,
            headers,
        },
        deadline,
    )
    .await?;
    if no_body {
        return Ok(());
    }
    let mut total_read = 0usize;
    loop {
        let mut wait = stall;
        if let Some(dl) = deadline {
            let now = std::time::Instant::now();
            if now >= dl {
                return Err(Failure::Cancelled);
            }
            wait = wait.min(dl - now);
        }
        let chunk = tokio::time::timeout(wait, response.chunk())
            .await
            .map_err(|_| match deadline {
                Some(dl) if std::time::Instant::now() >= dl => Failure::Cancelled,
                _ => Failure::Timeout,
            })?
            .map_err(network_error)?;
        let Some(bytes) = chunk else { break };
        if read.limit > 0 && bytes.len() > read.limit - total_read {
            return Err(Failure::Limit);
        }
        total_read += bytes.len();
        for block in blocks(&bytes) {
            send_event(tx, Event::Chunk(block.to_vec()), deadline).await?;
        }
    }
    Ok(())
}

#[cfg(target_os = "android")]
mod android_bound {
    use super::*;
    use http_body_util::{BodyExt, Full};
    use hyper::body::Bytes;
    use hyper::Request as HyperRequest;
    use hyper_util::rt::TokioIo;
    use rustls::pki_types::ServerName;
    use std::os::fd::AsRawFd;
    use tokio::net::TcpSocket;
    use tokio_rustls::TlsConnector;

    #[link(name = "android")]
    extern "C" {
        fn android_setsocknetwork(network: u64, fd: std::ffi::c_int) -> std::ffi::c_int;
    }

    fn build_tls_connector(raw_roots: Option<&[Vec<u8>]>) -> Result<TlsConnector, Failure> {
        let certs = raw_roots.filter(|c| !c.is_empty()).ok_or(Failure::Setup)?;
        let config = super::super::tls_chain::build_client_config(certs, &[b"http/1.1"])?;
        Ok(TlsConnector::from(Arc::new(config)))
    }

    async fn connect_bound(read: &ReadV2) -> Result<(tokio::net::TcpStream, SocketAddr), Failure> {
        let connect_timeout = Duration::from_millis(read.route.connect_ms);
        let mut last = Failure::Connect;
        for addr in &read.route.addresses {
            let socket = if addr.is_ipv4() {
                TcpSocket::new_v4()
            } else {
                TcpSocket::new_v6()
            }
            .map_err(|_| Failure::Connect)?;
            let rc = unsafe {
                android_setsocknetwork(read.route.network_handle as u64, socket.as_raw_fd())
            };
            if rc != 0 {
                last = Failure::Connect;
                continue;
            }
            match tokio::time::timeout(connect_timeout, socket.connect(*addr)).await {
                Ok(Ok(stream)) => return Ok((stream, *addr)),
                Ok(Err(_)) => last = Failure::Connect,
                Err(_) => last = Failure::Timeout,
            }
        }
        Err(last)
    }

    pub(super) async fn produce_bound(
        read: ReadV2,
        tx: &mpsc::Sender<Event>,
    ) -> Result<(), Failure> {
        let deadline = (read.total_ms > 0)
            .then(|| std::time::Instant::now() + Duration::from_millis(read.total_ms));
        let stall = Duration::from_millis(read.read_ms);
        let is_https = read.url.scheme() == "https";
        let host = read.url.host_str().ok_or(Failure::Setup)?.to_owned();
        let port = read.url.port_or_known_default().ok_or(Failure::Setup)?;
        let head_request = read.method == Method::HEAD;

        let (tcp, peer_addr) = connect_bound(&read).await?;
        let authority = match port {
            443 if is_https => host.clone(),
            80 if !is_https => host.clone(),
            _ if host.contains(':') => format!("[{host}]:{port}"),
            _ => format!("{host}:{port}"),
        };
        let path_and_query = match read.url.query() {
            Some(q) => format!("{}?{q}", read.url.path()),
            None => read.url.path().to_owned(),
        };

        let mut builder = HyperRequest::builder()
            .method(read.method.clone())
            .uri(&path_and_query)
            .header("host", &authority);
        for (name, value) in &read.headers {
            builder = builder.header(name, value);
        }
        if !read.body.is_empty() {
            builder = builder.header("content-length", read.body.len());
        }
        let req = builder
            .body(Full::new(Bytes::from(read.body.clone())))
            .map_err(|_| Failure::Setup)?;

        let resp = if is_https {
            let connector = build_tls_connector(read.raw_roots.as_deref().map(Vec::as_slice))?;
            let server_name = ServerName::try_from(host).map_err(|_| Failure::Setup)?;
            let tls = tokio::time::timeout(stall, connector.connect(server_name, tcp))
                .await
                .map_err(|_| Failure::Timeout)?
                .map_err(|_| Failure::Tls)?;
            let (mut sender, conn) = hyper::client::conn::http1::handshake(TokioIo::new(tls))
                .await
                .map_err(|_| Failure::Network)?;
            tokio::spawn(async move {
                let _ = conn.await;
            });
            tokio::time::timeout(stall, sender.send_request(req))
                .await
                .map_err(|_| Failure::Timeout)?
                .map_err(|_| Failure::Network)?
        } else {
            let (mut sender, conn) = hyper::client::conn::http1::handshake(TokioIo::new(tcp))
                .await
                .map_err(|_| Failure::Network)?;
            tokio::spawn(async move {
                let _ = conn.await;
            });
            tokio::time::timeout(stall, sender.send_request(req))
                .await
                .map_err(|_| Failure::Timeout)?
                .map_err(|_| Failure::Network)?
        };

        let code = resp.status().as_u16();
        let headers = encode_response_headers(resp.headers())?;
        let redirect = read.follow
            && crate::network::response::is_redirect(i32::from(code))
            && resp.headers().contains_key("location");
        let no_body = head_request || redirect || matches!(code, 100..=199 | 204 | 205 | 304);
        send_event(
            tx,
            Event::HeadV2 {
                code,
                h2: false,
                peer: peer_addr.to_string(),
                headers,
            },
            deadline,
        )
        .await?;
        if no_body {
            return Ok(());
        }
        let mut body = resp.into_body();
        let mut total_read = 0usize;
        while let Some(frame_res) = {
            let mut wait = stall;
            if let Some(dl) = deadline {
                let now = std::time::Instant::now();
                if now >= dl {
                    return Err(Failure::Cancelled);
                }
                wait = wait.min(dl - now);
            }
            tokio::time::timeout(wait, body.frame())
                .await
                .map_err(|_| match deadline {
                    Some(dl) if std::time::Instant::now() >= dl => Failure::Cancelled,
                    _ => Failure::Timeout,
                })?
        } {
            let frame = frame_res.map_err(|_| Failure::Network)?;
            if let Some(data) = frame.data_ref() {
                if read.limit > 0 && data.len() > read.limit - total_read {
                    return Err(Failure::Limit);
                }
                total_read += data.len();
                for block in blocks(data) {
                    send_event(tx, Event::Chunk(block.to_vec()), deadline).await?;
                }
            }
        }
        Ok(())
    }
}

fn spawn_v2(read: ReadV2) -> Result<u64, Failure> {
    let runtime = runtime()?;
    let (tx, rx) = mpsc::channel::<Event>(STREAM_QUEUE);
    let terminal = Arc::new(Mutex::new(None));
    let slot = terminal.clone();
    let finish = Finish::new();
    let task = runtime.spawn(async move {
        let result = {
            #[cfg(target_os = "android")]
            if read.route.network_handle != 0 {
                android_bound::produce_bound(read, &tx).await
            } else {
                produce_reqwest(read, &tx).await
            }
            #[cfg(not(target_os = "android"))]
            {
                produce_reqwest(read, &tx).await
            }
        };
        let outcome = match result {
            Ok(()) => Event::Done,
            Err(failure) => Event::Failed(failure),
        };
        *slot.lock().unwrap_or_else(|p| p.into_inner()) = Some(outcome);
        finish.record(result);
    });
    let id = NEXT_STREAM_ID.fetch_add(1, Ordering::SeqCst);
    streams().lock().unwrap_or_else(|p| p.into_inner()).insert(
        id,
        Arc::new(Stream {
            events: Mutex::new(Some(rx)),
            terminal,
            task,
        }),
    );
    Ok(id)
}

/// Only independently approved public GETs can participate in a mirror plan.
/// Never replay credentials, range reads, automatic redirects or signed-origin traffic.
pub(super) fn mirror_request(packet: &[u8]) -> Option<Url> {
    let mode = Reader(packet).int()?;
    if !matches!(mode, MODE_PUBLIC_HTTPS | MODE_LAN_OR_LOOPBACK_HTTP) {
        return None;
    }
    let read = parse_v2(Reader(packet), Vec::new(), 0, None)?;
    if read.method != Method::GET
        || read.follow
        || read.retry
        || read
            .headers
            .keys()
            .any(|key| !public_header(key.as_str()) || matches!(key.as_str(), "range" | "if-range"))
    {
        return None;
    }
    if mode == MODE_LAN_OR_LOOPBACK_HTTP {
        if read.url.host_str()? != "127.0.0.1"
            || !read.route.addresses.iter().all(|a| a.ip().is_loopback())
        {
            return None;
        }
    } else if !read.route.addresses.iter().all(|a| is_public_ip(a.ip())) {
        return None;
    }
    Some(read.url)
}

/// Parse one V2 transport packet and start its streaming read. Zero means ineligible.
pub fn open_transport(packet: &[u8], roots: &[u8], body: Vec<u8>) -> Result<u64, Failure> {
    let (roots_hash, raw_roots) = if roots.is_empty() {
        if let Some((hash, certs)) = default_roots() {
            (hash, Some(certs))
        } else {
            (0, None)
        }
    } else {
        let hash = hash_bytes(roots);
        let certs = default_roots()
            .filter(|(default_hash, _)| *default_hash == hash)
            .map(|(_, certs)| certs);
        (hash, certs)
    };
    let Some(mut read) = parse_v2(Reader(packet), body, roots_hash, raw_roots) else {
        return Ok(0);
    };
    if !roots.is_empty() && read.raw_roots.is_none() {
        if read.route.network_handle == 0 {
            if let Some(client) = pool_get(&read.route) {
                read.cached_client = Some(client);
            } else {
                let parsed = decode_der_list(roots).ok_or(Failure::Setup)?;
                read.raw_roots = Some(Arc::new(parsed));
            }
        } else {
            let parsed = decode_der_list(roots).ok_or(Failure::Setup)?;
            read.raw_roots = Some(Arc::new(parsed));
        }
    }
    #[cfg(target_os = "android")]
    if read.route.network_handle != 0 && read.url.scheme() == "https" && read.raw_roots.is_none() {
        // Host must pass DER trust anchors for bound direct TLS sockets.
        return Err(Failure::Setup);
    }
    spawn_v2(read)
}

#[derive(Default)]
struct ReadState {
    chunk: Vec<u8>,
    offset: usize,
    stashed: Option<Event>,
}

static READ_STATES: LazyLock<Mutex<HashMap<u64, Arc<Mutex<ReadState>>>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));

fn read_states() -> &'static Mutex<HashMap<u64, Arc<Mutex<ReadState>>>> {
    &READ_STATES
}

fn read_state(handle: u64) -> Arc<Mutex<ReadState>> {
    read_states()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
        .entry(handle)
        .or_insert_with(|| Arc::new(Mutex::new(ReadState::default())))
        .clone()
}

fn remove_read_state(handle: u64) {
    read_states()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
        .remove(&handle);
}

fn take_stashed(handle: u64) -> Option<Event> {
    let state = read_states()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
        .get(&handle)
        .cloned()?;
    let mut guard = state
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    guard.stashed.take()
}

/// Copy the next body bytes of one V2 stream into `dst` without allocating per read.
///
/// Returns the number of bytes written (`> 0`), `0` at end of stream, `-1` when no data
/// arrived within `wait_ms`, `-2` for an invalid, closed or non-chunk stream state (an
/// unconsumed HEAD, for example), and `-(10 + code)` when the producer failed with `Failure`.
pub fn read_into_slice(handle: u64, dst: &mut [u8], wait_ms: i32) -> i32 {
    if handle == 0 {
        return -2;
    }
    if dst.is_empty() {
        return 0;
    }
    let state = read_state(handle);
    let mut guard = state
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    if guard.stashed.is_some() {
        return -2;
    }
    let remaining = guard.chunk.len() - guard.offset;
    if remaining > 0 {
        let take = remaining.min(dst.len());
        dst[..take].copy_from_slice(&guard.chunk[guard.offset..guard.offset + take]);
        guard.offset += take;
        if guard.offset == guard.chunk.len() {
            guard.chunk.clear();
            guard.offset = 0;
        }
        return take as i32;
    }
    let wait = u64::try_from(wait_ms)
        .unwrap_or(0)
        .min(STREAM_WAIT_LIMIT_MS);
    loop {
        let Some(event) = next_event(handle, wait) else {
            drop(guard);
            remove_read_state(handle);
            return -2;
        };
        match event {
            Event::Pending => return -1,
            Event::Chunk(bytes) if bytes.is_empty() => continue,
            Event::Chunk(bytes) => {
                let take = bytes.len().min(dst.len());
                dst[..take].copy_from_slice(&bytes[..take]);
                if take < bytes.len() {
                    guard.chunk = bytes;
                    guard.offset = take;
                }
                return take as i32;
            }
            Event::Done => {
                drop(guard);
                remove_read_state(handle);
                return 0;
            }
            Event::Failed(failure) => {
                drop(guard);
                remove_read_state(handle);
                return -(10 + i32::from(failure.code()));
            }
            Event::Head { .. } | Event::HeadV2 { .. } => {
                guard.stashed = Some(event);
                return -2;
            }
        }
    }
}

/// Pull the next encoded event from one V2 stream.
pub fn next_frame(handle: u64, wait_ms: i32) -> Option<Vec<u8>> {
    if let Some(event) = take_stashed(handle) {
        return Some(encode_event(&event));
    }
    let wait = u64::try_from(wait_ms)
        .unwrap_or(0)
        .min(STREAM_WAIT_LIMIT_MS);
    let event = next_event(handle, wait)?;
    if event.terminal() {
        remove_read_state(handle);
    }
    Some(encode_event(&event))
}

/// Release one V2 stream handle and abort its background read.
pub fn close_transport(handle: u64) {
    close_stream(handle);
    remove_read_state(handle);
}

/// Advance both transport generations and evict clients from older generations.
pub fn evict() {
    next_generation_v2();
    super::https::evict_older_generations();
    evict_v2_older();
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_int;

    #[allow(clippy::too_many_arguments)]
    fn packet(
        mode: i32,
        url: &str,
        method: &str,
        addrs: &[&str],
        headers: &[(&str, &str)],
        follow: bool,
        retry: bool,
        isolated: bool,
    ) -> Vec<u8> {
        let mut buf = Vec::new();
        put_int(&mut buf, mode);
        put_text(&mut buf, url);
        put_text(&mut buf, method);
        for n in [1000, 1500, 0, i32::from(follow), i32::from(retry)] {
            put_int(&mut buf, n);
        }
        buf.extend_from_slice(&current_generation_v2().to_be_bytes());
        buf.extend_from_slice(&0i64.to_be_bytes());
        put_int(&mut buf, i32::from(isolated));
        put_text(&mut buf, "");
        put_int(&mut buf, addrs.len() as i32);
        for a in addrs {
            put_text(&mut buf, a);
        }
        put_int(&mut buf, headers.len() as i32);
        for (k, v) in headers {
            put_text(&mut buf, k);
            put_text(&mut buf, v);
        }
        put_int(&mut buf, 0);
        buf
    }

    #[test]
    fn site_auth_allows_cookie_and_custom_headers_but_blocks_hop_headers() {
        let p = packet(
            MODE_SITE_AUTH_HTTPS,
            "https://example.org/api",
            "GET",
            &["93.184.216.34"],
            &[("Cookie", "sid=abc"), ("X-Site", "1")],
            true,
            true,
            false,
        );
        let parsed = parse_v2(Reader(&p), Vec::new(), 0, None).unwrap();
        assert!(parsed.headers["cookie"].is_sensitive());
        assert_eq!(parsed.headers["x-site"], "1");

        let bad = packet(
            MODE_SITE_AUTH_HTTPS,
            "https://example.org/",
            "GET",
            &["93.184.216.34"],
            &[("Host", "evil.example")],
            true,
            true,
            false,
        );
        assert!(parse_v2(Reader(&bad), Vec::new(), 0, None).is_none());
    }

    #[test]
    fn lan_http_allows_loopback_and_lan_but_rejects_public_cleartext() {
        for addr in ["127.0.0.1", "192.168.1.5", "10.0.0.2", "::1"] {
            let p = packet(
                MODE_LAN_OR_LOOPBACK_HTTP,
                "http://local.test/",
                "GET",
                &[addr],
                &[],
                false,
                false,
                false,
            );
            assert!(
                parse_v2(Reader(&p), Vec::new(), 0, None).is_some(),
                "expected allow for {addr}"
            );
        }
        let pub_p = packet(
            MODE_LAN_OR_LOOPBACK_HTTP,
            "http://example.org/",
            "GET",
            &["93.184.216.34"],
            &[],
            false,
            false,
            false,
        );
        assert!(parse_v2(Reader(&pub_p), Vec::new(), 0, None).is_none());
    }

    #[test]
    fn signed_origin_requires_isolation_public_ip_and_no_redirect_or_retry() {
        let ok = packet(
            MODE_SIGNED_ORIGIN_ISOLATED,
            "https://cdn.example.org/1.jpg",
            "GET",
            &["93.184.216.34"],
            &[("Referer", "https://example.org/")],
            false,
            false,
            true,
        );
        assert!(parse_v2(Reader(&ok), Vec::new(), 0, None).is_some());

        // Loopback rejected
        let bad_ip = packet(
            MODE_SIGNED_ORIGIN_ISOLATED,
            "https://cdn.example.org/1.jpg",
            "GET",
            &["127.0.0.1"],
            &[],
            false,
            false,
            true,
        );
        assert!(parse_v2(Reader(&bad_ip), Vec::new(), 0, None).is_none());

        // Cookie rejected
        let bad_hdr = packet(
            MODE_SIGNED_ORIGIN_ISOLATED,
            "https://cdn.example.org/1.jpg",
            "GET",
            &["93.184.216.34"],
            &[("Cookie", "a=1")],
            false,
            false,
            true,
        );
        assert!(parse_v2(Reader(&bad_hdr), Vec::new(), 0, None).is_none());
    }

    #[test]
    fn head_v2_encodes_peer_address_and_headers() {
        let mut hdrs = Vec::new();
        put_text(&mut hdrs, "x-test");
        put_text(&mut hdrs, "ok");
        let encoded = encode_event(&Event::HeadV2 {
            code: 200,
            h2: true,
            peer: "127.0.0.1:443".into(),
            headers: hdrs.clone(),
        });
        assert_eq!(encoded[0], 5);
        assert_eq!(
            i32::from_be_bytes([encoded[1], encoded[2], encoded[3], encoded[4]]),
            200
        );
        assert_eq!(encoded[5], 1);
        let peer_len =
            i32::from_be_bytes([encoded[6], encoded[7], encoded[8], encoded[9]]) as usize;
        assert_eq!(&encoded[10..10 + peer_len], b"127.0.0.1:443");
        assert_eq!(&encoded[10 + peer_len..], &hdrs[..]);
    }

    fn test_stream() -> (u64, mpsc::Sender<Event>) {
        let (tx, rx) = mpsc::channel::<Event>(16);
        let task = runtime().unwrap().spawn(async {});
        let id = NEXT_STREAM_ID.fetch_add(1, Ordering::SeqCst);
        streams()
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
            .insert(
                id,
                Arc::new(Stream {
                    events: Mutex::new(Some(rx)),
                    terminal: Arc::new(Mutex::new(None)),
                    task,
                }),
            );
        (id, tx)
    }

    #[test]
    fn read_into_slice_preserves_chunk_remainder_and_reports_eof() {
        let (id, tx) = test_stream();
        tx.try_send(Event::Chunk(b"hello world".to_vec())).unwrap();
        tx.try_send(Event::Chunk(b"!".to_vec())).unwrap();
        tx.try_send(Event::Done).unwrap();
        let mut first = [0u8; 5];
        assert_eq!(read_into_slice(id, &mut first, 0), 5);
        assert_eq!(&first, b"hello");
        let mut second = [0u8; 3];
        assert_eq!(read_into_slice(id, &mut second, 50), 3);
        assert_eq!(&second, b" wo");
        let mut rest = [0u8; 16];
        assert_eq!(read_into_slice(id, &mut rest, 50), 3);
        assert_eq!(&rest[..3], b"rld");
        assert_eq!(read_into_slice(id, &mut rest, 50), 1);
        assert_eq!(&rest[..1], b"!");
        assert_eq!(read_into_slice(id, &mut rest, 50), 0);
        assert_eq!(read_into_slice(id, &mut rest, 50), -2);
    }

    #[test]
    fn read_into_slice_reports_pending_until_data_arrives() {
        let (id, tx) = test_stream();
        let mut dst = [0u8; 8];
        assert_eq!(read_into_slice(id, &mut dst, 10), -1);
        tx.try_send(Event::Chunk(vec![7, 8])).unwrap();
        tx.try_send(Event::Done).unwrap();
        assert_eq!(read_into_slice(id, &mut dst, 10), 2);
        assert_eq!(&dst[..2], &[7, 8]);
        assert_eq!(read_into_slice(id, &mut dst, 10), 0);
    }

    #[test]
    fn read_into_slice_rejects_invalid_handle() {
        let mut dst = [0u8; 4];
        assert_eq!(read_into_slice(0, &mut dst, 0), -2);
        assert_eq!(read_into_slice(u64::MAX, &mut dst, 0), -2);
    }

    #[test]
    fn read_into_slice_maps_terminal_failures() {
        let (id, tx) = test_stream();
        tx.try_send(Event::Failed(Failure::Timeout)).unwrap();
        let mut dst = [0u8; 8];
        assert_eq!(read_into_slice(id, &mut dst, 50), -10);
        assert_eq!(read_into_slice(id, &mut dst, 50), -2);

        let (setup_id, setup_tx) = test_stream();
        setup_tx.try_send(Event::Failed(Failure::Setup)).unwrap();
        assert_eq!(read_into_slice(setup_id, &mut dst, 50), -15);
    }

    #[test]
    fn read_into_slice_exposes_unconsumed_head_for_next_frame() {
        let (id, tx) = test_stream();
        tx.try_send(Event::HeadV2 {
            code: 200,
            h2: false,
            peer: "127.0.0.1:443".into(),
            headers: Vec::new(),
        })
        .unwrap();
        tx.try_send(Event::Chunk(vec![1, 2, 3])).unwrap();
        tx.try_send(Event::Done).unwrap();
        let mut dst = [0u8; 8];
        assert_eq!(read_into_slice(id, &mut dst, 50), -2);
        assert_eq!(read_into_slice(id, &mut dst, 50), -2);
        let head = next_frame(id, 50).expect("stashed head");
        assert_eq!(head[0], 5);
        assert_eq!(read_into_slice(id, &mut dst, 50), 3);
        assert_eq!(&dst[..3], &[1, 2, 3]);
        assert_eq!(read_into_slice(id, &mut dst, 50), 0);
    }
}
